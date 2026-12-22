package com.yu.omitless.generation.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.generation.agent.AgentClient;
import com.yu.omitless.generation.agent.AgentSseListener;
import com.yu.omitless.generation.config.ThreadPoolConfig;
import com.yu.omitless.generation.enums.GenerationAttemptStatus;
import com.yu.omitless.generation.properties.GenerationProperties;
import com.yu.omitless.generation.service.GenerationAttemptService;
import com.yu.omitless.plan.domain.dto.agent.AgentRecommendationDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.service.PackingPlanService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.Closeable;
import java.io.IOException;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证生成链路的语义、尝试状态与并发名额
 *
 * @author elonlo
 * @since 0.1.0
 */
class GenerationServiceImplTest {
    /**
     * 尝试记录替身返回的记录 ID
     */
    private static final long ATTEMPT_ID = 7L;
    /**
     * 构造与解析测试事件的 JSON 数据
     */
    private final ObjectMapper objectMapper = new ObjectMapper();
    /**
     * Agent 客户端替身, 由各测试决定回调顺序
     */
    private final AgentClient agentClient = mock(AgentClient.class);
    /**
     * 计划服务替身
     */
    private final PackingPlanService planService = mock(PackingPlanService.class);
    /**
     * 尝试记录与每日额度替身
     */
    private final GenerationAttemptService attemptService = mock(GenerationAttemptService.class);
    /**
     * 心跳调度替身, 心跳任务由测试手动触发
     */
    private final ScheduledExecutorService heartbeatExecutor = mock(ScheduledExecutorService.class);
    /**
     * 最近一次调度的心跳任务
     */
    private final AtomicReference<Runnable> heartbeat = new AtomicReference<>();
    /**
     * 发往浏览器的事件, 每项为 SSE 帧文本, 并发测试中由多个工作线程写入
     */
    private final List<String> events = Collections.synchronizedList(new ArrayList<>());
    /**
     * 各 SSE 连接构造时传入的超时毫秒数
     */
    private final List<Object> emitterTimeouts = new ArrayList<>();
    /**
     * 最近创建的 SSE 连接上登记的完成回调, 调用它模拟浏览器断开
     */
    private final AtomicReference<Runnable> completion = new AtomicReference<>();
    /**
     * 最近创建的 SSE 连接上登记的超时回调
     */
    private final AtomicReference<Runnable> timeout = new AtomicReference<>();
    /**
     * 拦截 SseEmitter 构造, 记录事件与回调
     */
    private MockedConstruction<SseEmitter> emitters;

    @BeforeEach
    void setUp() {
        when(attemptService.start(anyLong(), any())).thenReturn(ATTEMPT_ID);
        doAnswer(invocation -> {
            heartbeat.set(invocation.getArgument(0));
            return mock(ScheduledFuture.class);
        }).when(heartbeatExecutor).scheduleAtFixedRate(any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS));
        emitters = mockConstruction(SseEmitter.class, (emitter, context) -> {
            emitterTimeouts.add(context.arguments().get(0));
            doAnswer(invocation -> {
                events.add(invocation.<SseEmitter.SseEventBuilder>getArgument(0).build().stream()
                        .map(part -> part.getData().toString()).collect(Collectors.joining()));
                return null;
            }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
            doAnswer(invocation -> {
                completion.set(invocation.getArgument(0));
                return null;
            }).when(emitter).onCompletion(any(Runnable.class));
            doAnswer(invocation -> {
                timeout.set(invocation.getArgument(0));
                return null;
            }).when(emitter).onTimeout(any(Runnable.class));
        });
    }

    @AfterEach
    void tearDown() {
        emitters.close();
    }

    @Test
    void sendsResultOnlyAfterThePlanIsSavedAndRecordsSuccess() throws Exception {
        agentAnswers(listener -> {
            listener.onOpen(mock(Closeable.class));
            listener.onResult(result());
        });
        when(planService.saveGenerated(eq(1L), any(), any(AgentRecommendationDTO.class), any())).thenAnswer(invocation -> {
            assertTrue(events.stream().noneMatch(event -> event.startsWith("event:result")));
            return savedPlan();
        });

        AgentRequestDTO request = request();
        service(inlineExecutor()).generate(user(1L), request);

        var order = inOrder(planService, attemptService);
        order.verify(planService).saveGenerated(eq(1L), eq(request), any(AgentRecommendationDTO.class), any());
        order.verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.SUCCEEDED, null, 42L);
        assertEquals(1, events.stream().filter(event -> event.startsWith("event:result")).count());
    }

    @Test
    void resultEventCarriesTheSavedPlanAndTheParsedRequestId() throws Exception {
        agentAnswers(listener -> {
            listener.onOpen(mock(Closeable.class));
            listener.onResult(result());
        });
        when(planService.saveGenerated(eq(1L), any(), any(AgentRecommendationDTO.class), any())).thenReturn(savedPlan());

        AgentRequestDTO request = request();
        service(inlineExecutor()).generate(user(1L), request);

        JsonNode payload = payload("result");
        assertEquals(request.getRequestId().toString(), payload.path("requestId").asText());
        assertEquals("42", payload.path("plan").path("id").asText());
        assertEquals("UMBRELLA", payload.path("plan").path("items").get(0).path("category").asText());
    }

    @Test
    void agentErrorIsForwardedAndRecordedWithItsCode() throws Exception {
        agentAnswers(listener -> {
            listener.onOpen(mock(Closeable.class));
            listener.onError(objectMapper.createObjectNode().put("code", "KNOWLEDGE_UNAVAILABLE").put("message", "x"));
        });

        service(inlineExecutor()).generate(user(1L), request());

        verify(planService, never()).saveGenerated(any(), any(), any(), any());
        assertEquals("KNOWLEDGE_UNAVAILABLE", payload("error").path("code").asText());
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.FAILED, "KNOWLEDGE_UNAVAILABLE", null);
    }

    @Test
    void disconnectionClosesTheAgentResponseAndSkipsSaving() throws Exception {
        Closeable response = mock(Closeable.class);
        agentAnswers(listener -> {
            listener.onOpen(response);
            completion.get().run();
            listener.onResult(result());
        });

        service(inlineExecutor()).generate(user(1L), request());

        verify(response).close();
        verify(planService, never()).saveGenerated(any(), any(), any(), any());
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.CANCELLED, null, null);
    }

    @Test
    void disconnectionBeforeTheConnectionOpensClosesTheResponseOnceItArrives() throws Exception {
        Closeable response = mock(Closeable.class);
        agentAnswers(listener -> {
            completion.get().run();
            listener.onOpen(response);
        });

        service(inlineExecutor()).generate(user(1L), request());

        verify(response).close();
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.CANCELLED, null, null);
    }

    @Test
    void disconnectionBeforeCommitReachesTheTransactionAndSendsNoResult() throws Exception {
        agentAnswers(listener -> {
            listener.onOpen(mock(Closeable.class));
            listener.onResult(result());
        });
        when(planService.saveGenerated(eq(1L), any(), any(AgentRecommendationDTO.class), any())).thenAnswer(invocation -> {
            completion.get().run();
            assertTrue(invocation.<BooleanSupplier>getArgument(3).getAsBoolean());
            // saveGenerated 在提交前看到取消标记会抛异常回滚, 见 PackingPlanServiceImplTest
            throw new IllegalStateException("generation cancelled");
        });

        service(inlineExecutor()).generate(user(1L), request());

        assertTrue(events.stream().noneMatch(event -> event.startsWith("event:result")));
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.CANCELLED, null, null);
    }

    @Test
    void timeoutSendsAnErrorEventCancelsTheAgentAndRecordsFailure() throws Exception {
        Closeable response = mock(Closeable.class);
        agentAnswers(listener -> {
            listener.onOpen(response);
            timeout.get().run();
            listener.onResult(result());
        });

        service(inlineExecutor()).generate(user(1L), request());

        verify(response).close();
        verify(planService, never()).saveGenerated(any(), any(), any(), any());
        assertEquals("生成超时，请稍后重试", payload("error").path("message").asText());
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.FAILED, "TIMEOUT", null);
    }

    @Test
    void unreachableAgentIsRecordedAsUnavailable() throws Exception {
        doThrow(new ConnectException("refused")).when(agentClient).stream(any(), any());

        service(inlineExecutor()).generate(user(1L), request());

        assertEquals("生成服务暂不可用，请稍后重试", payload("error").path("message").asText());
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.AGENT_UNAVAILABLE, null, null);
    }

    @Test
    void failuresAfterTheAgentAnsweredAreRecordedAsFailed() throws Exception {
        agentAnswers(listener -> {
            listener.onOpen(mock(Closeable.class));
            throw new IOException("stream broken");
        });
        service(inlineExecutor()).generate(user(1L), request());
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.FAILED, "AGENT_FAILED", null);

        agentAnswers(listener -> listener.onOpen(mock(Closeable.class)));
        service(inlineExecutor()).generate(user(2L), request());
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.FAILED, "AGENT_EOF", null);

        agentAnswers(listener -> {
            listener.onOpen(mock(Closeable.class));
            listener.onResult(result());
        });
        when(planService.saveGenerated(any(), any(), any(AgentRecommendationDTO.class), any()))
                .thenThrow(new IllegalStateException("database down"));
        service(inlineExecutor()).generate(user(3L), request());
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.FAILED, "SAVE_FAILED", null);
        assertTrue(events.get(events.size() - 1).contains("暂时无法保存，请稍后重试"));
    }

    @Test
    void heartbeatFailureCancelsWithoutWaitingForTheContainer() throws Exception {
        Closeable response = mock(Closeable.class);
        agentAnswers(listener -> {
            listener.onOpen(response);
            doThrow(new IOException("broken pipe")).when(emitters.constructed().get(0))
                    .send(any(SseEmitter.SseEventBuilder.class));
            heartbeat.get().run();
        });

        service(inlineExecutor()).generate(user(1L), request());

        verify(response).close();
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.CANCELLED, null, null);
    }

    @Test
    void sameUserCannotRunTwoGenerationsAtOnce() {
        List<Runnable> tasks = new ArrayList<>();
        GenerationServiceImpl service = service(deferredExecutor(tasks));
        service.generate(user(1L), request());

        BusinessException error = assertThrows(BusinessException.class, () -> service.generate(user(1L), request()));

        assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, error.getErrorCode());
        assertEquals("同一账号同时只能生成一个行李计划", error.getUserTip());
        verify(attemptService, times(1)).start(anyLong(), any());
        tasks.get(0).run();
        assertDoesNotThrow(() -> service.generate(user(1L), request()));
    }

    @Test
    void fullGlobalConcurrencyRejectsImmediatelyUntilATaskExits() {
        List<Runnable> tasks = new ArrayList<>();
        GenerationProperties properties = new GenerationProperties();
        properties.setGlobalConcurrency(1);
        GenerationServiceImpl service = service(deferredExecutor(tasks), properties);
        service.generate(user(1L), request());

        BusinessException error = assertThrows(BusinessException.class, () -> service.generate(user(2L), request()));

        assertEquals(ErrorCodeEnum.SERVICE_BUSY, error.getErrorCode());
        assertEquals("当前生成任务较多，请稍后重试", error.getUserTip());
        tasks.get(0).run();
        assertDoesNotThrow(() -> service.generate(user(2L), request()));
    }

    @Test
    void disconnectionWhileQueuedReleasesBothSlotsAndRecordsCancellation() throws Exception {
        List<Runnable> tasks = new ArrayList<>();
        GenerationProperties properties = new GenerationProperties();
        properties.setGlobalConcurrency(1);
        GenerationServiceImpl service = service(deferredExecutor(tasks), properties);
        service.generate(user(1L), request());

        // 任务还在队列里时浏览器断开, 被取消的 FutureTask 出队后不会再执行
        completion.get().run();

        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.CANCELLED, null, null);
        assertDoesNotThrow(() -> service.generate(user(1L), request()));
        tasks.get(0).run();
        verify(agentClient, never()).stream(any(), any());
        verify(attemptService, times(1)).finish(eq(ATTEMPT_ID), any(), any(), any());
    }

    @Test
    void timeoutWhileQueuedRecordsFailureAndReleasesSlots() throws Exception {
        List<Runnable> tasks = new ArrayList<>();
        GenerationProperties properties = new GenerationProperties();
        properties.setGlobalConcurrency(1);
        GenerationServiceImpl service = service(deferredExecutor(tasks), properties);
        service.generate(user(1L), request());

        timeout.get().run();

        assertEquals("生成超时，请稍后重试", payload("error").path("message").asText());
        verify(attemptService).finish(ATTEMPT_ID, GenerationAttemptStatus.FAILED, "TIMEOUT", null);
        assertDoesNotThrow(() -> service.generate(user(2L), request()));
        tasks.get(0).run();
        verify(agentClient, never()).stream(any(), any());
    }

    @Test
    void quotaRejectionReleasesBothSlots() {
        GenerationProperties properties = new GenerationProperties();
        properties.setGlobalConcurrency(1);
        GenerationServiceImpl service = service(deferredExecutor(new ArrayList<>()), properties);
        when(attemptService.start(eq(1L), any()))
                .thenThrow(new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "今日生成次数已达上限，请明天再试"))
                .thenReturn(ATTEMPT_ID);

        assertThrows(BusinessException.class, () -> service.generate(user(1L), request()));

        assertDoesNotThrow(() -> service.generate(user(1L), request()));
    }

    @Test
    void tasksUpToTheConcurrencyLimitRunInParallelInsteadOfQueueing() throws Exception {
        GenerationProperties properties = new GenerationProperties();
        properties.setGlobalConcurrency(3);
        ExecutorService executor = new ThreadPoolConfig().generationExecutor(properties);
        CountDownLatch allRunning = new CountDownLatch(3);
        CountDownLatch release = new CountDownLatch(1);
        agentAnswers(listener -> {
            allRunning.countDown();
            release.await(5, TimeUnit.SECONDS);
        });
        try {
            GenerationServiceImpl service = service(executor, properties);
            for (long userId = 1; userId <= 3; userId++) {
                service.generate(user(userId), request());
            }
            assertTrue(allRunning.await(5, TimeUnit.SECONDS), "三个任务应同时进入 Agent 调用");
        } finally {
            release.countDown();
            executor.shutdown();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void sseTimeoutComesFromGenerationProperties() {
        GenerationProperties properties = new GenerationProperties();
        service(deferredExecutor(new ArrayList<>()), properties).generate(user(1L), request());
        properties.setSseTimeoutSeconds(7);
        service(deferredExecutor(new ArrayList<>()), properties).generate(user(1L), request());

        assertEquals(List.of(270_000L, 7_000L), emitterTimeouts);
    }

    /**
     * Agent 回调脚本, 可抛出读取或转发异常
     */
    private interface AgentScript {
        void run(AgentSseListener listener) throws Exception;
    }

    /**
     * 让 Agent 客户端替身按脚本回调
     */
    private void agentAnswers(AgentScript script) throws Exception {
        doAnswer(invocation -> {
            script.run(invocation.getArgument(1));
            return null;
        }).when(agentClient).stream(any(), any());
    }

    /**
     * 在提交线程上立即执行任务, 断言发生在任务结束之后
     */
    private ExecutorService inlineExecutor() {
        ExecutorService executor = mock(ExecutorService.class);
        doAnswer(invocation -> {
            invocation.<Runnable>getArgument(0).run();
            return mock(Future.class);
        }).when(executor).submit(any(Runnable.class));
        return executor;
    }

    /**
     * 只收下任务不执行, 由测试决定任务何时退出
     */
    private ExecutorService deferredExecutor(List<Runnable> tasks) {
        ExecutorService executor = mock(ExecutorService.class);
        doAnswer(invocation -> {
            tasks.add(invocation.getArgument(0));
            return mock(Future.class);
        }).when(executor).submit(any(Runnable.class));
        return executor;
    }

    private GenerationServiceImpl service(ExecutorService executor) {
        return service(executor, new GenerationProperties());
    }

    private GenerationServiceImpl service(ExecutorService executor, GenerationProperties properties) {
        return new GenerationServiceImpl(agentClient, planService, attemptService, objectMapper, executor,
                heartbeatExecutor, properties);
    }

    /**
     * 取出唯一一个指定名称的事件数据
     */
    private JsonNode payload(String name) throws IOException {
        List<String> matched = events.stream().filter(event -> event.startsWith("event:" + name + "\n")).toList();
        assertEquals(1, matched.size(), String.join("\n", events));
        String event = matched.get(0);
        return objectMapper.readTree(event.substring(event.indexOf("data:") + 5).trim());
    }

    private UserPrincipal user(long userId) {
        return new UserPrincipal(userId, "user" + userId);
    }

    private AgentRequestDTO request() {
        AgentRequestDTO request = new AgentRequestDTO();
        request.setRequestId(UUID.randomUUID());
        return request;
    }

    /**
     * 构造包含计划数据的 Agent 结果事件
     */
    private JsonNode result() {
        return objectMapper.createObjectNode().set("plan", objectMapper.createObjectNode());
    }

    /**
     * 已提交的计划
     */
    private PackingPlanVO savedPlan() {
        PackingItemVO item = new PackingItemVO();
        item.setId("7");
        item.setName("雨伞");
        item.setCategory("UMBRELLA");
        PackingPlanVO plan = new PackingPlanVO();
        plan.setId("42");
        plan.setItems(List.of(item));
        return plan;
    }
}
