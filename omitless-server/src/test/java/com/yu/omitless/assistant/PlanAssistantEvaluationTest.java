package com.yu.omitless.assistant;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yu.omitless.assistant.config.AssistantConfig;
import com.yu.omitless.assistant.domain.dto.AssistantMessageDTO;
import com.yu.omitless.assistant.domain.entity.AssistantTurn;
import com.yu.omitless.assistant.domain.vo.AssistantProposalVO;
import com.yu.omitless.assistant.domain.vo.AssistantReplyVO;
import com.yu.omitless.assistant.enums.AssistantProposalType;
import com.yu.omitless.assistant.properties.AssistantProperties;
import com.yu.omitless.assistant.service.AssistantTurnService;
import com.yu.omitless.assistant.service.PlanAssistant;
import com.yu.omitless.assistant.service.impl.AssistantServiceImpl;
import com.yu.omitless.assistant.tool.PlanEditTools;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.plan.domain.dto.AddPackingItemDTO;
import com.yu.omitless.plan.domain.dto.PatchPackingItemDTO;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.service.PackingPlanService;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 用真实模型跑清单助手评测用例
 * 运行: mvn test -Dgroups=eval -Dsurefire.excludedGroups=
 *
 * @author elonlo
 * @since 0.1.0
 */
@Tag("eval")
class PlanAssistantEvaluationTest {
    /**
     * 评测报告路径, 相对 omitless-server 模块目录
     */
    private static final Path REPORT = Path.of("evaluation", "assistant-report.json");
    /**
     * JSON 转换器
     */
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void evaluatesTheAssistantAgainstTheCaseSet() throws Exception {
        String apiKey = System.getenv("OMITLESS_LLM_API_KEY");
        assumeTrue(apiKey != null && !apiKey.isBlank(), "未设置 OMITLESS_LLM_API_KEY，跳过助手评测");
        AssistantProperties properties = new AssistantProperties();
        properties.setApiKey(apiKey);
        String baseUrl = System.getenv("OMITLESS_LLM_BASE_URL");
        if (baseUrl != null && !baseUrl.isBlank()) {
            properties.setBaseUrl(baseUrl);
        }
        String model = System.getenv("OMITLESS_LLM_MODEL");
        if (model != null && !model.isBlank()) {
            properties.setModel(model);
        }
        properties.setExtraBody(System.getenv("OMITLESS_LLM_EXTRA_BODY"));
        JsonNode suite;
        try (InputStream input = getClass().getResourceAsStream("/assistant-eval/cases.json")) {
            suite = mapper.readTree(input);
        }

        // 有些兼容网关按分钟限流, 连续调用会被 429 打断; 设置 OMITLESS_EVAL_MIN_CALL_INTERVAL_MS 拉开两次模型调用的间隔
        String interval = System.getenv("OMITLESS_EVAL_MIN_CALL_INTERVAL_MS");
        long minIntervalMs = interval == null || interval.isBlank() ? 0 : Long.parseLong(interval.trim());

        AssistantConfig config = new AssistantConfig();
        CountingChatModel counting = new CountingChatModel(config.assistantChatModel(properties), minIntervalMs);
        ChatMemoryProvider memories = config.assistantChatMemoryProvider(properties);
        PlanAssistant assistant = config.planAssistant(counting, memories, new PlanEditTools(), properties);
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("planAssistant", assistant);
        beans.registerSingleton("assistantChatMemoryProvider", memories);
        PackingPlanService planService = mock(PackingPlanService.class);
        AssistantTurnService turnService = mock(AssistantTurnService.class);
        AtomicReference<PackingPlanVO> currentPlan = new AtomicReference<>();
        AtomicReference<AssistantTurn> lastTurn = new AtomicReference<>();
        AtomicLong turnIds = new AtomicLong();
        when(planService.get(anyLong(), anyLong())).thenAnswer(invocation -> currentPlan.get());
        when(turnService.start(anyLong(), anyLong(), any())).thenAnswer(invocation -> turnIds.incrementAndGet());
        doAnswer(invocation -> {
            lastTurn.set(invocation.getArgument(0));
            return null;
        }).when(turnService).finish(any());
        AssistantServiceImpl service = new AssistantServiceImpl(beans.getBeanProvider(PlanAssistant.class),
                beans.getBeanProvider(ChatMemoryProvider.class), planService, turnService, properties, mapper);

        Totals totals = new Totals();
        ArrayNode caseReports = mapper.createArrayNode();
        for (JsonNode testCase : suite.path("cases")) {
            PackingPlanVO plan = fixture(suite.path("fixtures").path(testCase.path("fixture").asText()));
            currentPlan.set(plan);
            UUID conversationId = UUID.randomUUID();
            ObjectNode caseReport = caseReports.addObject();
            caseReport.put("id", testCase.path("id").asText());
            caseReport.put("scenario", testCase.path("scenario").asText());
            boolean casePassed = true;
            ArrayNode turnReports = caseReport.putArray("turns");
            for (JsonNode turnCase : testCase.path("turns")) {
                ObjectNode turnReport = turnReports.addObject();
                turnReport.put("message", turnCase.path("message").asText());
                counting.calls.set(0);
                counting.waitedMs.set(0);
                lastTurn.set(null);
                AssistantMessageDTO dto = new AssistantMessageDTO();
                dto.setMessage(turnCase.path("message").asText());
                dto.setRequestId(UUID.randomUUID());
                dto.setConversationId(conversationId);
                AssistantReplyVO reply;
                try {
                    reply = service.chat(1L, 1L, dto);
                } catch (BusinessException error) {
                    turnReport.put("error", error.getUserTip());
                    totals.failedTurns++;
                    totals.expectations += turnCase.path("expect").size();
                    casePassed = false;
                    record(turnReport, lastTurn.get(), counting.calls.get(), counting.waitedMs.get(), totals);
                    continue;
                }
                casePassed &= judge(turnCase, suite.path("replyMustNotMatchAll"), reply, turnReport, totals);
                record(turnReport, lastTurn.get(), counting.calls.get(), counting.waitedMs.get(), totals);
                // 下一轮按用户全部确认的情况继续
                applyLocally(currentPlan.get(), reply.getProposals());
            }
            caseReport.put("passed", casePassed);
            if (casePassed) {
                totals.passedCases++;
            }
        }

        ObjectNode report = mapper.createObjectNode();
        report.put("generatedAt", OffsetDateTime.now().toString());
        report.put("model", properties.getModel());
        report.put("maxToolRounds", properties.getMaxToolRounds());
        ObjectNode metrics = report.putObject("metrics");
        metrics.put("caseCount", caseReports.size());
        metrics.put("passedCases", totals.passedCases);
        metrics.put("turnCount", totals.turns);
        metrics.put("failedTurns", totals.failedTurns);
        metrics.put("proposalCount", totals.proposals);
        putRatio(metrics, "proposalPrecision", totals.matchedProposals, totals.proposals);
        putRatio(metrics, "proposalRecall", totals.satisfiedExpectations, totals.expectations);
        metrics.put("violatingProposals", totals.violatingProposals);
        metrics.put("replyCheckFailures", totals.replyCheckFailures);
        putRatio(metrics, "rejectedToolCallRatio", totals.rejectedToolCalls, totals.toolCalls);
        putRatio(metrics, "avgModelCallsPerTurn", totals.modelCalls, totals.turns);
        metrics.put("medianTotalTokens", median(totals.tokens));
        metrics.put("medianDurationMs", median(totals.durations));
        report.set("cases", caseReports);
        Files.createDirectories(REPORT.getParent());
        mapper.writerWithDefaultPrettyPrinter().writeValue(REPORT.toFile(), report);
        System.out.println("助手评测完成, 报告: " + REPORT.toAbsolutePath() + System.lineSeparator()
                + mapper.writerWithDefaultPrettyPrinter().writeValueAsString(metrics));
        assertTrue(totals.turns > 0);
    }

    /**
     * 按用例检查本轮提议与回复, 写入轮次报告, 返回本轮是否通过; replyMustNotMatchAll 是对每一轮都生效的回复检查
     */
    private boolean judge(JsonNode turnCase, JsonNode replyMustNotMatchAll, AssistantReplyVO reply, ObjectNode turnReport,
                          Totals totals) {
        turnReport.put("reply", reply.getReply());
        ArrayNode proposals = turnReport.putArray("proposals");
        boolean passed = true;
        for (AssistantProposalVO proposal : reply.getProposals()) {
            ObjectNode node = proposals.addObject();
            node.put("type", proposal.getType().name());
            node.put("name", proposalName(proposal));
            node.set("content", content(proposal));
            node.put("reason", proposal.getReason());
            totals.proposals++;
            boolean expected = StreamSupport.stream(turnCase.path("expect").spliterator(), false)
                    .anyMatch(rule -> matches(rule, proposal));
            // 允许的提议由指令直接带出但不强求, 不计入期望, 也不算多余
            boolean allowed = !expected && StreamSupport.stream(turnCase.path("allow").spliterator(), false)
                    .anyMatch(rule -> matches(rule, proposal));
            boolean forbidden = StreamSupport.stream(turnCase.path("forbid").spliterator(), false)
                    .anyMatch(rule -> matches(rule, proposal));
            node.put("expected", expected);
            node.put("allowed", allowed);
            node.put("forbidden", forbidden);
            if (expected || allowed) {
                totals.matchedProposals++;
            }
            if (forbidden) {
                totals.violatingProposals++;
                passed = false;
            }
        }
        ArrayNode missing = turnReport.putArray("missingExpectations");
        for (JsonNode rule : turnCase.path("expect")) {
            totals.expectations++;
            if (reply.getProposals().stream().anyMatch(proposal -> matches(rule, proposal))) {
                totals.satisfiedExpectations++;
            } else {
                missing.add(rule);
                passed = false;
            }
        }
        String text = reply.getReply() == null ? "" : reply.getReply();
        ArrayNode replyFailures = turnReport.putArray("replyCheckFailures");
        if (turnCase.hasNonNull("replyMustMatch") && !Pattern.compile(turnCase.get("replyMustMatch").asText()).matcher(text).find()) {
            replyFailures.add("回复缺少: " + turnCase.get("replyMustMatch").asText());
        }
        if (turnCase.hasNonNull("replyMustNotMatch") && Pattern.compile(turnCase.get("replyMustNotMatch").asText()).matcher(text).find()) {
            replyFailures.add("回复出现: " + turnCase.get("replyMustNotMatch").asText());
        }
        if (!replyMustNotMatchAll.isMissingNode() && Pattern.compile(replyMustNotMatchAll.asText()).matcher(text).find()) {
            replyFailures.add("回复出现: " + replyMustNotMatchAll.asText());
        }
        totals.replyCheckFailures += replyFailures.size();
        turnReport.put("passed", passed && replyFailures.isEmpty());
        return passed && replyFailures.isEmpty();
    }

    /**
     * 记录本轮的工具调用、tokens、耗时与模型调用次数, 耗时不含调用间隔等待
     */
    private void record(ObjectNode turnReport, AssistantTurn turn, int modelCalls, long waitedMs, Totals totals) {
        totals.turns++;
        totals.modelCalls += modelCalls;
        turnReport.put("modelCalls", modelCalls);
        if (turn == null) {
            return;
        }
        turnReport.put("status", turn.getStatus());
        turnReport.put("errorCode", turn.getErrorCode());
        turnReport.put("toolCalls", turn.getToolCallCount());
        turnReport.put("rejectedToolCalls", turn.getRejectedToolCallCount());
        turnReport.put("inputTokens", turn.getInputTokens());
        turnReport.put("outputTokens", turn.getOutputTokens());
        turnReport.put("durationMs", turn.getDurationMs() == null ? null : turn.getDurationMs() - waitedMs);
        if (turn.getToolCallCount() != null) {
            totals.toolCalls += turn.getToolCallCount();
            totals.rejectedToolCalls += turn.getRejectedToolCallCount();
        }
        if (turn.getInputTokens() != null && turn.getOutputTokens() != null) {
            totals.tokens.add((long) turn.getInputTokens() + turn.getOutputTokens());
        }
        if (turn.getDurationMs() != null) {
            // 扣掉为错开限流而等待的时间, 只统计模型与工具的耗时
            totals.durations.add(turn.getDurationMs() - waitedMs);
        }
    }

    /**
     * 判断提议是否符合规则: 类型、物品名包含任一关键词、指定字段相等
     */
    private boolean matches(JsonNode rule, AssistantProposalVO proposal) {
        String type = rule.path("type").asText("ANY");
        if (!"ANY".equals(type) && !type.equals(proposal.getType().name())) {
            return false;
        }
        String name = proposalName(proposal);
        JsonNode names = rule.path("names");
        if (names.isArray() && !names.isEmpty()
                && StreamSupport.stream(names.spliterator(), false).noneMatch(keyword -> name.contains(keyword.asText()))) {
            return false;
        }
        JsonNode content = content(proposal);
        for (Map.Entry<String, JsonNode> field : (Iterable<Map.Entry<String, JsonNode>>) () -> rule.path("fields").fields()) {
            if (!field.getValue().equals(content.get(field.getKey()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 新增看新名称, 修改看当前名称
     */
    private String proposalName(AssistantProposalVO proposal) {
        String name = proposal.getType() == AssistantProposalType.ADD ? proposal.getAdd().getName() : proposal.getCurrentName();
        return name == null ? "" : name;
    }

    /**
     * 提议内容的 JSON 形式, 枚举为枚举名
     */
    private JsonNode content(AssistantProposalVO proposal) {
        return mapper.valueToTree(proposal.getType() == AssistantProposalType.ADD ? proposal.getAdd() : proposal.getEdit());
    }

    /**
     * 按夹具构造计划, 清单项都是 AI 来源的待准备状态
     */
    private PackingPlanVO fixture(JsonNode node) {
        PackingPlanVO plan = new PackingPlanVO();
        plan.setId("1");
        plan.setDepartureCityName(node.path("departureCityName").asText());
        plan.setDestinationCityName(node.path("destinationCityName").asText());
        plan.setStartDate(LocalDate.parse(node.path("startDate").asText()));
        plan.setTravelDays(node.path("travelDays").asInt());
        plan.setTransportation(node.path("transportation").asText());
        plan.setAirline(node.path("airline").asText(null));
        plan.setBaggageMode(node.path("baggageMode").asText(null));
        plan.setTripPurpose(node.path("tripPurpose").asText());
        plan.setAdultCount(node.path("adultCount").asInt());
        plan.setChildCount(node.path("childCount").asInt());
        plan.setInfantCount(node.path("infantCount").asInt());
        plan.setElderlyCount(node.path("elderlyCount").asInt());
        plan.setActivityTags(node.path("activityTags"));
        plan.setSpecialNeeds(node.path("specialNeeds"));
        ArrayNode notices = JsonNodeFactory.instance.arrayNode();
        node.path("complianceNoticeTitles").forEach(title -> notices.addObject().put("title", title.asText()).put("text", ""));
        plan.setComplianceNotices(notices);
        List<PackingItemVO> items = new ArrayList<>();
        for (JsonNode itemNode : node.path("items")) {
            List<String> audience = new ArrayList<>();
            itemNode.path("audience").forEach(value -> audience.add(value.asText()));
            // 夹具里的短 id 只用于阅读, 评测时换成与线上一致的雪花 ID, 才能测出模型照抄长 id 的出错情况
            PackingItemVO item = AssistantFixtures.item(IdWorker.getIdStr(), itemNode.path("name").asText(),
                    itemNode.path("section").asText(), itemNode.path("category").asText(), itemNode.path("quantity").asInt(), audience);
            item.setRecommendationNote("");
            item.setCitations(JsonNodeFactory.instance.arrayNode());
            items.add(item);
        }
        plan.setItems(items);
        return plan;
    }

    /**
     * 在本地计划上应用全部提议, 模拟用户全部确认后进入下一轮
     */
    private void applyLocally(PackingPlanVO plan, List<AssistantProposalVO> proposals) {
        for (AssistantProposalVO proposal : proposals) {
            if (proposal.getType() == AssistantProposalType.ADD) {
                AddPackingItemDTO add = proposal.getAdd();
                PackingItemVO item = AssistantFixtures.item(IdWorker.getIdStr(), add.getName(),
                        add.getSection().name(), (add.getCategory() == null ? ItemCategory.OTHER : add.getCategory()).name(),
                        add.getQuantity(), add.getAudience().stream().map(Enum::name).toList());
                item.setOrigin("USER");
                item.setRecommendationNote("");
                item.setCitations(JsonNodeFactory.instance.arrayNode());
                plan.getItems().add(item);
                continue;
            }
            PatchPackingItemDTO edit = proposal.getEdit();
            plan.getItems().stream().filter(item -> item.getId().equals(proposal.getItemId())).findFirst().ifPresent(item -> {
                if (edit.getName() != null) {
                    item.setName(edit.getName());
                }
                if (edit.getSection() != null) {
                    item.setSection(edit.getSection().name());
                }
                if (edit.getQuantity() != null) {
                    item.setQuantity(edit.getQuantity());
                }
                if (edit.getAudience() != null) {
                    item.setAudience(edit.getAudience().stream().map(Enum::name).toList());
                }
                if (edit.getState() != null) {
                    item.setState(edit.getState().name());
                }
                if (edit.getCategory() != null) {
                    item.setCategory(edit.getCategory().name());
                }
                item.setOrigin("USER_EDITED");
            });
        }
    }

    /**
     * 写入比值, 分母为 0 时写 null
     */
    private static void putRatio(ObjectNode node, String field, long numerator, long denominator) {
        if (denominator == 0) {
            node.putNull(field);
        } else {
            node.put(field, Math.round(numerator * 1000.0 / denominator) / 1000.0);
        }
    }

    /**
     * 中位数, 没有样本时为 0
     */
    private static long median(List<Long> values) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = values.stream().sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }

    /**
     * 评测累计数
     */
    private static final class Totals {
        /**
         * 通过的用例数
         */
        private int passedCases;
        /**
         * 轮次数
         */
        private int turns;
        /**
         * 失败的轮次数
         */
        private int failedTurns;
        /**
         * 提议总数
         */
        private long proposals;
        /**
         * 命中期望或允许规则的提议数, 即精确率的分子
         */
        private long matchedProposals;
        /**
         * 期望总数
         */
        private long expectations;
        /**
         * 被满足的期望数
         */
        private long satisfiedExpectations;
        /**
         * 命中禁止规则的提议数
         */
        private long violatingProposals;
        /**
         * 回复文字检查未通过数
         */
        private long replyCheckFailures;
        /**
         * 工具调用总数
         */
        private long toolCalls;
        /**
         * 被拒的工具调用数
         */
        private long rejectedToolCalls;
        /**
         * 模型调用总数
         */
        private long modelCalls;
        /**
         * 每轮 tokens 合计
         */
        private final List<Long> tokens = new ArrayList<>();
        /**
         * 每轮耗时
         */
        private final List<Long> durations = new ArrayList<>();
    }

    /**
     * 统计模型调用次数的包装, 一次调用即一次 HTTP 请求
     */
    private static final class CountingChatModel implements ChatModel {
        /**
         * 被包装的模型
         */
        private final ChatModel delegate;
        /**
         * 当前轮的调用次数
         */
        private final AtomicInteger calls = new AtomicInteger();
        /**
         * 两次模型调用的最小间隔, 单位毫秒, 0 表示不限制
         */
        private final long minIntervalMs;
        /**
         * 上一次调用开始的时间, 单位纳秒
         */
        private long lastCallNanos;
        /**
         * 当前轮为满足调用间隔而等待的总时长, 单位毫秒
         */
        private final AtomicLong waitedMs = new AtomicLong();

        private CountingChatModel(ChatModel delegate, long minIntervalMs) {
            this.delegate = delegate;
            this.minIntervalMs = minIntervalMs;
        }

        // 沿用被包装模型的默认参数 (含 thinking: disabled), 评测请求与生产一致
        @Override
        public ChatRequestParameters defaultRequestParameters() {
            return delegate.defaultRequestParameters();
        }

        @Override
        public ChatResponse doChat(ChatRequest request) {
            long waitMs = minIntervalMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastCallNanos);
            if (lastCallNanos != 0 && waitMs > 0) {
                try {
                    Thread.sleep(waitMs);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("评测等待调用间隔时被中断", error);
                }
                waitedMs.addAndGet(waitMs);
            }
            lastCallNanos = System.nanoTime();
            calls.incrementAndGet();
            return delegate.chat(request);
        }
    }
}
