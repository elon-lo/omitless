package com.yu.omitless.generation.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.filter.RequestIdFilter;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.generation.agent.AgentClient;
import com.yu.omitless.generation.agent.AgentSseListener;
import com.yu.omitless.generation.enums.GenerationAttemptStatus;
import com.yu.omitless.generation.enums.GenerationStage;
import com.yu.omitless.generation.enums.SseEvent;
import com.yu.omitless.generation.properties.GenerationProperties;
import com.yu.omitless.generation.service.GenerationAttemptService;
import com.yu.omitless.generation.service.GenerationService;
import com.yu.omitless.plan.domain.dto.agent.AgentRecommendationDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.service.PackingPlanService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.Closeable;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 协调额度、Agent 调用、计划保存与 SSE 事件
 *
 * @author elonlo
 * @since 0.1.0
 */
@Service
public class GenerationServiceImpl implements GenerationService {
    private static final Logger log = LoggerFactory.getLogger(GenerationServiceImpl.class);

    /**
     * 心跳间隔, 单位秒
     */
    private static final long HEARTBEAT_SECONDS = 15;

    private final AgentClient agentClient;
    private final PackingPlanService planService;
    private final GenerationAttemptService attemptService;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;
    private final ScheduledExecutorService heartbeatExecutor;
    private final GenerationProperties properties;

    /**
     * 正在生成的用户, 每个用户同时只能有一个生成任务
     */
    private final Set<Long> runningUsers = ConcurrentHashMap.newKeySet();

    /**
     * 全局并发名额, 任务退出或排队时被取消才归还
     */
    private final Semaphore globalSlots;

    /**
     * 串行化额度检查与尝试登记, 避免并发请求同时通过检查
     */
    private final Object quotaLock = new Object();

    public GenerationServiceImpl(AgentClient agentClient, PackingPlanService planService,
                                 GenerationAttemptService attemptService, ObjectMapper objectMapper,
                                 @Qualifier("generationExecutor") ExecutorService executor,
                                 @Qualifier("sseHeartbeatExecutor") ScheduledExecutorService heartbeatExecutor,
                                 GenerationProperties properties) {
        this.agentClient = agentClient;
        this.planService = planService;
        this.attemptService = attemptService;
        this.objectMapper = objectMapper;
        this.executor = executor;
        this.heartbeatExecutor = heartbeatExecutor;
        this.properties = properties;
        this.globalSlots = new Semaphore(properties.getGlobalConcurrency());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SseEmitter generate(UserPrincipal principal, AgentRequestDTO request) {
        Long userId = principal.getUserId();
        if (!runningUsers.add(userId)) {
            log.info("生成请求被限流 reason=USER_CONCURRENCY");
            throw new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "同一账号同时只能生成一个行李计划");
        }
        if (!globalSlots.tryAcquire()) {
            runningUsers.remove(userId);
            log.info("生成请求被限流 reason=GLOBAL_CONCURRENCY");
            // 与用户自身的并发、额度限制用不同的响应码, 前端据此排队重试
            throw new BusinessException(ErrorCodeEnum.SERVICE_BUSY, "当前生成任务较多，请稍后重试");
        }
        try {
            Long attemptId;
            // 锁要包住整个事务方法, 锁放进 Service 方法内部时, 事务提交发生在释放锁之后
            synchronized (quotaLock) {
                attemptId = attemptService.start(userId, request.getRequestId());
            }
            Generation generation = new Generation(userId, attemptId, request);
            generation.task = executor.submit(generation::run);
            return generation.emitter;
        } catch (RuntimeException error) {
            releaseSlots(userId);
            throw error;
        }
    }

    /**
     * 归还用户名额与全局名额
     */
    private void releaseSlots(Long userId) {
        globalSlots.release();
        runningUsers.remove(userId);
    }

    /**
     * 单次生成, 状态由请求线程、工作线程、心跳线程和容器回调共享, 自身即 Agent 事件回调
     */
    private final class Generation implements AgentSseListener {
        /**
         * 发起用户
         */
        private final Long userId;
        /**
         * 生成尝试记录 ID
         */
        private final Long attemptId;
        /**
         * Agent 请求
         */
        private final AgentRequestDTO request;
        /**
         * 浏览器 SSE 连接
         */
        private final SseEmitter emitter;
        /**
         * 浏览器断开、超时或心跳失败后置位, 保存事务据此回滚
         */
        private final AtomicBoolean cancelled = new AtomicBoolean();
        /**
         * 已发送 result 或 error, 保证终态事件只发一次
         */
        private final AtomicBoolean terminal = new AtomicBoolean();
        /**
         * 收尾权, 工作线程开始执行与排队时被取消两者谁先置位谁记录结束状态并归还名额
         */
        private final AtomicBoolean claimed = new AtomicBoolean();
        /**
         * Agent 响应流, 取消时关闭
         */
        private final AtomicReference<Closeable> agentResponse = new AtomicReference<>();
        /**
         * 生成任务句柄
         */
        private volatile Future<?> task;
        /**
         * Agent 已返回 200, 在此之前的失败按 Agent 不可用处理
         */
        private volatile boolean opened;
        /**
         * 是否因 SSE 超时结束
         */
        private volatile boolean timedOut;
        /**
         * 失败原因, 随处理阶段推进更新
         */
        private volatile String errorCode = "AGENT_FAILED";
        /**
         * 已提交的计划 ID
         */
        private volatile Long planId;

        private Generation(Long userId, Long attemptId, AgentRequestDTO request) {
            this.userId = userId;
            this.attemptId = attemptId;
            this.request = request;
            this.emitter = new SseEmitter(TimeUnit.SECONDS.toMillis(properties.getSseTimeoutSeconds()));
            // 正常结束前已进入终态, 其余情况的完成回调都表示连接被关闭
            emitter.onCompletion(() -> {
                if (!terminal.get()) {
                    cancel();
                }
            });
            emitter.onError(error -> cancel());
            emitter.onTimeout(() -> {
                timedOut = true;
                sendError("生成超时，请稍后重试");
                cancel();
            });
        }

        /**
         * 工作线程入口, 记录尝试的结束状态后归还名额; 排队时已被取消一侧收尾的任务直接返回
         */
        private void run() {
            if (!claimed.compareAndSet(false, true)) {
                return;
            }
            MDC.put(RequestIdFilter.MDC_REQUEST_ID, request.getRequestId().toString());
            long started = System.nanoTime();
            try {
                execute();
                finish(started);
            } catch (RuntimeException error) {
                // 工作线程的异常没有全局处理器兜底, 不记录就会被线程池吞掉
                log.error("生成任务异常退出 userId={}", userId, error);
            } finally {
                releaseSlots(userId);
                MDC.remove(RequestIdFilter.MDC_REQUEST_ID);
            }
        }

        /**
         * 任务还在队列里就被取消时由取消一侧收尾: 被取消的 FutureTask 出队后不会执行 run, 不在这里收尾名额就永久丢失
         */
        private void finishQueued() {
            MDC.put(RequestIdFilter.MDC_REQUEST_ID, request.getRequestId().toString());
            try {
                finish(System.nanoTime());
            } catch (RuntimeException error) {
                // 取消回调所在的容器线程同样没有全局处理器兜底
                log.error("排队任务取消后收尾失败 userId={}", userId, error);
            } finally {
                releaseSlots(userId);
                MDC.remove(RequestIdFilter.MDC_REQUEST_ID);
            }
        }

        /**
         * 按处理结果记录尝试的结束状态
         */
        private void finish(long started) {
            GenerationAttemptStatus status = resolveStatus();
            String code = null;
            if (status == GenerationAttemptStatus.FAILED) {
                code = timedOut ? "TIMEOUT" : errorCode;
            }
            attemptService.finish(attemptId, status, code, planId);
            log.info("生成任务结束 userId={} status={} errorCode={} planId={} durationMs={}", userId, status,
                    code == null ? "-" : code, planId == null ? "-" : planId,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        }

        /**
         * 计划已保存即为成功, 否则依次按超时、取消、未连上 Agent 判断, 其余为失败
         */
        private GenerationAttemptStatus resolveStatus() {
            if (planId != null) {
                return GenerationAttemptStatus.SUCCEEDED;
            }
            if (timedOut) {
                return GenerationAttemptStatus.FAILED;
            }
            if (cancelled.get()) {
                return GenerationAttemptStatus.CANCELLED;
            }
            return opened ? GenerationAttemptStatus.FAILED : GenerationAttemptStatus.AGENT_UNAVAILABLE;
        }

        /**
         * 调用 Agent 并处理各种结束情况, 失败时向浏览器发送错误事件
         */
        private void execute() {
            ScheduledFuture<?> heartbeat = heartbeatExecutor.scheduleAtFixedRate(this::heartbeat,
                    HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
            try {
                if (!cancelled.get()) {
                    agentClient.stream(request, this);
                }
                if (!cancelled.get() && !terminal.get()) {
                    errorCode = "AGENT_EOF";
                    sendError("生成连接已关闭，请重试");
                }
            } catch (Exception error) {
                if (cancelled.get()) {
                    return;
                }
                if (!opened) {
                    // 连不上或非 200 是预期内的故障, 一行原因就够, 不打印堆栈
                    log.warn("Agent 不可用 errorType={} error={}", error.getClass().getSimpleName(), error.getMessage());
                    sendError("生成服务暂不可用，请稍后重试");
                } else {
                    log.error("生成处理失败 errorCode={}", errorCode, error);
                    sendError("SAVE_FAILED".equals(errorCode) ? "暂时无法保存，请稍后重试" : "暂时无法生成，请稍后重试");
                }
            } finally {
                heartbeat.cancel(false);
                // 取消时任务可能已被中断, 清除中断标记, 免得影响随后记录尝试状态的写库
                Thread.interrupted();
            }
        }

        @Override
        public void onOpen(Closeable response) {
            opened = true;
            agentResponse.set(response);
            // 取消发生在连接建立期间时 cancel 拿不到响应流, 由这里补关
            if (cancelled.get()) {
                closeAgentResponse();
            }
        }

        @Override
        public void onProgress(JsonNode data) throws IOException {
            if (!cancelled.get() && !terminal.get()) {
                send(SseEvent.PROGRESS, data);
            }
        }

        /**
         * 保存推荐结果, 事务提交后才发送 result; 保存期间断开时 saveGenerated 中止并回滚
         */
        @Override
        public void onResult(JsonNode data) throws IOException {
            if (cancelled.get() || terminal.get()) {
                return;
            }
            send(SseEvent.PROGRESS, event().put("stage", GenerationStage.SAVING.name()).put("message", "正在保存行李计划"));
            AgentRecommendationDTO recommendation = objectMapper.treeToValue(data.get("plan"), AgentRecommendationDTO.class);
            errorCode = "SAVE_FAILED";
            PackingPlanVO plan = planService.saveGenerated(userId, request, recommendation, cancelled::get);
            planId = Long.valueOf(plan.getId());
            log.info("计划已保存 planId={} itemCount={}", planId, plan.getItems() == null ? 0 : plan.getItems().size());
            if (terminal.compareAndSet(false, true)) {
                send(SseEvent.RESULT, event().set("plan", objectMapper.valueToTree(plan)));
                emitter.complete();
            }
        }

        /**
         * 转发 Agent 错误事件, 只记录短错误码, 不记录远端错误文案
         */
        @Override
        public void onError(JsonNode data) throws IOException {
            if (!cancelled.get() && terminal.compareAndSet(false, true)) {
                String code = data.path("code").asText();
                errorCode = code.matches("[A-Z_]{1,64}") ? code : "UNKNOWN";
                send(SseEvent.ERROR, data);
                emitter.complete();
            }
        }

        /**
         * 取消生成: 关闭 Agent 响应流并中断任务, 任务还没开始时由这里收尾;
         * 不能用 Future.cancel 的返回值判断任务是否开始, 运行中的任务同样返回 true
         */
        private void cancel() {
            cancelled.set(true);
            closeAgentResponse();
            if (claimed.compareAndSet(false, true)) {
                finishQueued();
            }
            Future<?> current = task;
            if (current != null) {
                current.cancel(true);
            }
        }

        /**
         * 原子取走并关闭 Agent 响应流, 取消与登记交错时只关闭一次
         */
        private void closeAgentResponse() {
            Closeable response = agentResponse.getAndSet(null);
            if (response != null) {
                try {
                    response.close();
                } catch (IOException error) {
                    log.warn("关闭 Agent 响应流失败", error);
                }
            }
        }

        /**
         * 发送注释心跳, 发送失败说明浏览器已断开, 不等容器回调直接取消
         */
        private void heartbeat() {
            if (!terminal.get()) {
                try {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                } catch (IOException | IllegalStateException error) {
                    cancel();
                }
            }
        }

        /**
         * 尚未进入终态时发送错误事件并结束连接, 浏览器已断开时错误事件无处可送, 发送失败不再处理
         */
        private void sendError(String message) {
            if (terminal.compareAndSet(false, true)) {
                try {
                    send(SseEvent.ERROR, event().put("code", "GENERATION_FAILED").put("message", message).put("retryable", true));
                    emitter.complete();
                } catch (IOException | IllegalStateException ignored) {
                    // 连接已断开或已结束
                }
            }
        }

        /**
         * 构造带请求 ID 的事件数据
         */
        private ObjectNode event() {
            return objectMapper.createObjectNode().put("requestId", request.getRequestId().toString());
        }

        /**
         * 序列化并发送 SSE 事件
         */
        private void send(SseEvent event, JsonNode data) throws IOException {
            emitter.send(SseEmitter.event().name(event.getWireName()).data(objectMapper.writeValueAsString(data)));
        }
    }
}
