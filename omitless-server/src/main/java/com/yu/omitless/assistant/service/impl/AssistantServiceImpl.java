package com.yu.omitless.assistant.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yu.omitless.assistant.domain.dto.AssistantMessageDTO;
import com.yu.omitless.assistant.domain.entity.AssistantTurn;
import com.yu.omitless.assistant.domain.vo.AssistantProposalVO;
import com.yu.omitless.assistant.domain.vo.AssistantReplyVO;
import com.yu.omitless.assistant.enums.AssistantFailureReason;
import com.yu.omitless.assistant.enums.AssistantTurnStatus;
import com.yu.omitless.assistant.properties.AssistantProperties;
import com.yu.omitless.assistant.service.AssistantService;
import com.yu.omitless.assistant.service.AssistantTurnService;
import com.yu.omitless.assistant.service.PlanAssistant;
import com.yu.omitless.assistant.tool.ProposalLedger;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.filter.RequestIdFilter;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.service.PackingPlanService;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.ToolExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 清单助手服务实现
 *
 * @author elonlo
 * @since 0.1.0
 */
@Service
public class AssistantServiceImpl implements AssistantService {
    private static final Logger log = LoggerFactory.getLogger(AssistantServiceImpl.class);

    /**
     * LangChain4j 超过工具往返上限时抛的是普通 RuntimeException, 只能靠消息里的配置名认出来
     */
    private static final String ROUNDS_EXCEEDED_MARKER = "maxToolCallingRoundTrips";

    private final ObjectProvider<PlanAssistant> assistantProvider;
    private final ObjectProvider<ChatMemoryProvider> memoryProvider;
    private final PackingPlanService planService;
    private final AssistantTurnService turnService;
    private final AssistantProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 正在等回复的用户, 一个用户同时只能有一次调用
     */
    private final Set<Long> runningUsers = ConcurrentHashMap.newKeySet();

    /**
     * 额度检查和登记要串行, 不然并发请求会同时通过检查
     */
    private final Object quotaLock = new Object();

    public AssistantServiceImpl(ObjectProvider<PlanAssistant> assistantProvider,
                                ObjectProvider<ChatMemoryProvider> memoryProvider, PackingPlanService planService,
                                AssistantTurnService turnService, AssistantProperties properties,
                                ObjectMapper objectMapper) {
        this.assistantProvider = assistantProvider;
        this.memoryProvider = memoryProvider;
        this.planService = planService;
        this.turnService = turnService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public AssistantReplyVO chat(Long userId, Long planId, AssistantMessageDTO dto) {
        // 助手关闭时没有这个 Bean
        PlanAssistant assistant = assistantProvider.getIfAvailable();
        if (assistant == null) {
            throw new BusinessException(ErrorCodeEnum.THIRD_PARTY_ERROR, "助手未启用");
        }
        // 日志用落库的请求 ID, 前端没带请求头时两者会不一样; RequestIdFilter 在请求结束时清掉
        MDC.put(RequestIdFilter.MDC_REQUEST_ID, dto.getRequestId().toString());
        PackingPlanVO plan = planService.get(userId, planId);
        if (!runningUsers.add(userId)) {
            log.info("助手请求被限流 reason=USER_CONCURRENCY");
            throw new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "上一条消息还在处理中，请稍候");
        }
        try {
            Long turnId;
            // 锁要包住整个事务方法, 放进方法里的话事务提交发生在释放锁之后
            synchronized (quotaLock) {
                turnId = turnService.start(userId, planId, dto.getRequestId());
            }
            return converse(assistant, userId, plan, turnId, dto);
        } finally {
            runningUsers.remove(userId);
        }
    }

    /**
     * 调模型并记录本轮; 失败时清空会话记忆并转成第三方错误:
     * 失败可能卡在工具循环中间, 记忆里会留下没有结果的工具请求, 之后每轮都会被接口拒绝, 所以整段清掉
     */
    private AssistantReplyVO converse(PlanAssistant assistant, Long userId, PackingPlanVO plan, Long turnId,
                                      AssistantMessageDTO dto) {
        String memoryId = userId + ":" + plan.getId() + ":" + dto.getConversationId();
        ProposalLedger ledger = new ProposalLedger(plan, properties.getMaxProposals());
        AssistantTurn turn = new AssistantTurn();
        turn.setId(turnId);
        long started = System.nanoTime();
        Result<String> result;
        try {
            result = assistant.chat(memoryId, snapshot(plan), dto.getMessage().trim(),
                InvocationParameters.from(ProposalLedger.PARAMETER_KEY, ledger));
        } catch (RuntimeException error) {
            boolean timeout = causedBy(error, TimeoutException.class, HttpTimeoutException.class);
            AssistantFailureReason reason = timeout ? null : failureReason(error);
            turn.setStatus((timeout ? AssistantTurnStatus.TIMEOUT : AssistantTurnStatus.FAILED).name());
            turn.setErrorCode(timeout ? null : reason.name());
            turn.setDurationMs(elapsedMillis(started));
            // 先清记忆、记模型错误, 记录写库失败不能跳过清理, 也不能盖掉模型错误
            memoryProvider.getObject().get(memoryId).clear();
            // 超时、限流、工具往返超限是预期内的失败, 一行原因就够; 其余原因不明, 带堆栈
            if (reason == AssistantFailureReason.MODEL_ERROR) {
                log.warn("助手对话失败 userId={} planId={} status={} errorCode={} durationMs={}", userId, plan.getId(),
                    turn.getStatus(), turn.getErrorCode(), turn.getDurationMs(), error);
            } else {
                log.warn("助手对话失败 userId={} planId={} status={} errorCode={} durationMs={} errorType={}", userId,
                    plan.getId(), turn.getStatus(), timeout ? "-" : turn.getErrorCode(), turn.getDurationMs(),
                    error.getClass().getSimpleName());
            }
            try {
                turnService.finish(turn);
            } catch (RuntimeException recordError) {
                log.error("助手对话记录写入失败 turnId={}", turnId, recordError);
            }
            // 记忆已清空, 所以提示用户重新描述需求
            throw new BusinessException(ErrorCodeEnum.THIRD_PARTY_ERROR,
                timeout ? "助手响应超时，请重新描述需求" : reason.getUserTip());
        }
        List<ToolExecution> executions = result.toolExecutions();
        List<AssistantProposalVO> proposals = executions.stream().map(ToolExecution::resultObject)
            .filter(AssistantProposalVO.class::isInstance).map(AssistantProposalVO.class::cast).toList();
        TokenUsage usage = result.tokenUsage();
        turn.setStatus(AssistantTurnStatus.SUCCEEDED.name());
        turn.setProposalCount(proposals.size());
        turn.setToolCallCount(executions.size());
        // 没产出提议对象的调用都算被拒: 参数解析失败、校验不通过、调了不存在的工具
        turn.setRejectedToolCallCount(executions.size() - proposals.size());
        turn.setInputTokens(usage == null ? null : usage.inputTokenCount());
        turn.setOutputTokens(usage == null ? null : usage.outputTokenCount());
        turn.setDurationMs(elapsedMillis(started));
        turnService.finish(turn);
        log.info("助手对话结束 userId={} planId={} proposals={} toolCalls={} rejected={} inputTokens={} outputTokens={} durationMs={}",
            userId, plan.getId(), turn.getProposalCount(), turn.getToolCallCount(), turn.getRejectedToolCallCount(),
            turn.getInputTokens(), turn.getOutputTokens(), turn.getDurationMs());
        AssistantReplyVO reply = new AssistantReplyVO();
        reply.setReply(result.content());
        reply.setProposals(proposals);
        return reply;
    }

    /**
     * 给模型的计划快照: 出行信息、提醒标题和清单项, 不带推荐说明和引用, 省 tokens 也免得模型照着复述规则数字
     */
    private String snapshot(PackingPlanVO plan) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode trip = root.putObject("trip");
        trip.put("departure", plan.getDepartureCityName());
        trip.put("destination", plan.getDestinationCityName());
        trip.put("startDate", String.valueOf(plan.getStartDate()));
        trip.put("travelDays", plan.getTravelDays());
        trip.put("transportation", plan.getTransportation());
        trip.put("airline", plan.getAirline());
        trip.put("baggageMode", plan.getBaggageMode());
        trip.put("tripPurpose", plan.getTripPurpose());
        trip.put("adultCount", plan.getAdultCount());
        trip.put("childCount", plan.getChildCount());
        trip.put("infantCount", plan.getInfantCount());
        trip.put("elderlyCount", plan.getElderlyCount());
        trip.put("accommodation", plan.getAccommodation());
        trip.set("activityTags", plan.getActivityTags());
        trip.set("specialNeeds", plan.getSpecialNeeds());
        trip.put("note", plan.getNote());
        ArrayNode notices = root.putArray("complianceNoticeTitles");
        if (plan.getComplianceNotices() != null) {
            int index = 1;
            for (JsonNode notice : plan.getComplianceNotices()) {
                // 早期计划的提醒没有标题, 和前端一样缺失或空白时按序号叫
                String title = notice.path("title").asText("").trim();
                notices.add(title.isEmpty() ? "合规提醒 " + index : title);
                index++;
            }
        }
        ArrayNode items = root.putArray("items");
        for (PackingItemVO item : plan.getItems()) {
            ObjectNode node = items.addObject();
            node.put("id", item.getId());
            node.put("name", item.getName());
            node.put("section", item.getSection());
            node.put("quantity", item.getQuantity());
            ArrayNode audience = node.putArray("audience");
            item.getAudience().forEach(audience::add);
            node.put("state", item.getState());
            node.put("category", item.getCategory());
            node.put("origin", item.getOrigin());
        }
        return root.toString();
    }

    /**
     * 判断非超时失败的原因
     */
    private static AssistantFailureReason failureReason(RuntimeException error) {
        if (causedBy(error, RateLimitException.class)) {
            return AssistantFailureReason.RATE_LIMITED;
        }
        if (String.valueOf(error.getMessage()).contains(ROUNDS_EXCEEDED_MARKER)) {
            return AssistantFailureReason.TOOL_ROUNDS_EXCEEDED;
        }
        return AssistantFailureReason.MODEL_ERROR;
    }

    /**
     * 沿异常链找有没有指定类型的异常
     */
    @SafeVarargs
    private static boolean causedBy(Throwable error, Class<? extends Throwable>... types) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            for (Class<? extends Throwable> type : types) {
                if (type.isInstance(current)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 从 started 到现在的毫秒数
     */
    private long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
