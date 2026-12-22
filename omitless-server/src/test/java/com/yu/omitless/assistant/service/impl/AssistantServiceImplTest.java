package com.yu.omitless.assistant.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.yu.omitless.assistant.AssistantFixtures;
import com.yu.omitless.assistant.ScriptedChatModel;
import com.yu.omitless.assistant.config.AssistantConfig;
import com.yu.omitless.assistant.domain.dto.AssistantMessageDTO;
import com.yu.omitless.assistant.domain.entity.AssistantTurn;
import com.yu.omitless.assistant.domain.vo.AssistantReplyVO;
import com.yu.omitless.assistant.properties.AssistantProperties;
import com.yu.omitless.assistant.service.AssistantTurnService;
import com.yu.omitless.assistant.service.PlanAssistant;
import com.yu.omitless.assistant.tool.PlanEditTools;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.enums.PackingItemState;
import com.yu.omitless.plan.service.PackingPlanService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.yu.omitless.assistant.ScriptedChatModel.call;
import static com.yu.omitless.assistant.ScriptedChatModel.toolCalls;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证清单助手服务
 *
 * @author elonlo
 * @since 0.1.0
 */
class AssistantServiceImplTest {
    /**
     * 脚本化模型
     */
    private final ScriptedChatModel model = new ScriptedChatModel();
    /**
     * 默认助手配置, 工具往返上限 3 次
     */
    private final AssistantProperties properties = new AssistantProperties();
    /**
     * 计划服务替身
     */
    private final PackingPlanService planService = mock(PackingPlanService.class);
    /**
     * 对话记录服务替身
     */
    private final AssistantTurnService turnService = mock(AssistantTurnService.class);
    /**
     * 会话记忆
     */
    private ChatMemoryProvider memories;
    /**
     * 被测服务
     */
    private AssistantServiceImpl service;
    /**
     * planService 当前返回的计划, 测试中可替换以模拟计划被修改
     */
    private PackingPlanVO plan = AssistantFixtures.plan();

    @BeforeEach
    void setUp() {
        AssistantConfig config = new AssistantConfig();
        memories = config.assistantChatMemoryProvider(properties);
        PlanAssistant assistant = config.planAssistant(model, memories, new PlanEditTools(), properties);
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("planAssistant", assistant);
        beans.registerSingleton("assistantChatMemoryProvider", memories);
        service = service(beans);
        when(planService.get(anyLong(), anyLong())).thenAnswer(invocation -> plan);
        when(turnService.start(anyLong(), anyLong(), any())).thenReturn(7L);
    }

    @Test
    void rejectedToolCallIsCorrectedByTheModelAndOnlyTheValidProposalIsReturned() {
        model.then(toolCalls(call("c1", "proposeEditItem", "{\"itemId\":999,\"state\":\"SKIPPED\",\"reason\":\"不带防晒\"}")))
                .then(toolCalls(call("c2", "proposeEditItem", "{\"itemId\":3,\"state\":\"SKIPPED\",\"reason\":\"不带防晒\"}")))
                .then(AiMessage.from("已提议不带防晒霜，请在下方勾选确认。"));
        AssistantMessageDTO dto = message("防晒的都不带了", UUID.randomUUID());

        AssistantReplyVO reply = service.chat(1L, 1L, dto);

        assertEquals("已提议不带防晒霜，请在下方勾选确认。", reply.getReply());
        assertEquals(1, reply.getProposals().size());
        assertEquals("3", reply.getProposals().get(0).getItemId());
        assertEquals(PackingItemState.SKIPPED, reply.getProposals().get(0).getEdit().getState());
        ChatMessage rejection = last(model.requests().get(1).messages());
        assertTrue(((ToolExecutionResultMessage) rejection).text().contains("清单里没有 itemId=999"));
        verify(turnService).start(1L, 1L, dto.getRequestId());
        AssistantTurn turn = finishedTurn();
        assertEquals(7L, turn.getId());
        assertEquals("SUCCEEDED", turn.getStatus());
        assertNull(turn.getErrorCode());
        assertEquals(1, turn.getProposalCount());
        assertEquals(2, turn.getToolCallCount());
        assertEquals(1, turn.getRejectedToolCallCount());
        assertEquals(3 * ScriptedChatModel.INPUT_TOKENS, turn.getInputTokens());
        assertEquals(3 * ScriptedChatModel.OUTPUT_TOKENS, turn.getOutputTokens());
        assertNotNull(turn.getDurationMs());
    }

    @Test
    void invalidArgumentsAndUnknownToolsAreSentBackInsteadOfFailingTheTurn() {
        model.then(toolCalls(call("c1", "proposeEditItem", "{\"itemId\":3,\"section\":\"BAG\",\"reason\":\"放包里\"}"),
                        call("c2", "removeItem", "{\"itemId\":3}")))
                .then(AiMessage.from("没有可提议的修改。"));

        AssistantReplyVO reply = service.chat(1L, 1L, message("把防晒放包里", UUID.randomUUID()));

        assertTrue(reply.getProposals().isEmpty());
        List<ChatMessage> secondRequest = model.requests().get(1).messages();
        List<String> results = secondRequest.stream().filter(ToolExecutionResultMessage.class::isInstance)
                .map(message -> ((ToolExecutionResultMessage) message).text()).toList();
        assertEquals(2, results.size());
        assertTrue(results.get(1).contains("没有名为 removeItem 的工具"), results.get(1));
        AssistantTurn turn = finishedTurn();
        assertEquals(2, turn.getToolCallCount());
        assertEquals(2, turn.getRejectedToolCallCount());
    }

    @Test
    void snapshotCarriesTripNoticeTitlesAndItemsButNoNotes() {
        model.then(AiMessage.from("好的"));

        service.chat(1L, 1L, message("看看清单", UUID.randomUUID()));

        String system = ((SystemMessage) model.requests().get(0).messages().get(0)).text();
        assertTrue(system.contains("\"id\":\"3\",\"name\":\"防晒霜\",\"section\":\"IN_LUGGAGE\""), system);
        assertTrue(system.contains("\"adultCount\":2,\"childCount\":1"), system);
        assertTrue(system.contains("充电宝随身携带"), system);
        assertTrue(system.contains("合规提醒 2"), system);
        assertFalse(system.contains("模型说明"), system);
        assertFalse(system.contains("{{plan}}"), system);
    }

    @Test
    void blankNoticeTitleFallsBackToItsIndexLikeTheWebPage() {
        ArrayNode notices = (ArrayNode) plan.getComplianceNotices();
        notices.addObject().put("title", "  ").put("text", "空白标题");
        notices.addObject().putNull("title").put("text", "标题为 null");
        model.then(AiMessage.from("好的"));

        service.chat(1L, 1L, message("看看清单", UUID.randomUUID()));

        String system = ((SystemMessage) model.requests().get(0).messages().get(0)).text();
        assertTrue(system.contains("\"complianceNoticeTitles\":[\"充电宝随身携带\",\"合规提醒 2\",\"合规提醒 3\",\"合规提醒 4\"]"),
                system);
    }

    @Test
    void memoryCarriesEarlierTurnsWithOneLatestSnapshotAndDoesNotReadoptOldProposals() {
        UUID conversation = UUID.randomUUID();
        model.then(toolCalls(call("c1", "proposeEditItem", "{\"itemId\":3,\"state\":\"SKIPPED\",\"reason\":\"不带防晒\"}")))
                .then(AiMessage.from("已提议不带防晒霜。"))
                .then(AiMessage.from("好的，上衣保持不变。"));
        service.chat(1L, 1L, message("防晒的都不带了", conversation));
        // 用户应用了提议, 下一轮读到的计划已更新
        plan = AssistantFixtures.plan();
        plan.getItems().get(1).setState("SKIPPED");

        AssistantReplyVO second = service.chat(1L, 1L, message("上衣呢", conversation));

        assertTrue(second.getProposals().isEmpty());
        List<ChatMessage> messages = model.requests().get(2).messages();
        assertEquals(1, messages.stream().filter(SystemMessage.class::isInstance).count());
        String system = ((SystemMessage) messages.get(0)).text();
        assertTrue(system.contains("\"name\":\"防晒霜\",\"section\":\"IN_LUGGAGE\",\"quantity\":1,\"audience\":[\"ALL\"],\"state\":\"SKIPPED\""), system);
        assertTrue(messages.contains(UserMessage.from("防晒的都不带了")));
        assertTrue(messages.contains(AiMessage.from("已提议不带防晒霜。")));
        assertEquals(UserMessage.from("上衣呢"), last(messages));
    }

    @Test
    void conversationsAreIsolatedByConversationIdAndUser() {
        UUID conversation = UUID.randomUUID();
        model.then(AiMessage.from("好的")).then(AiMessage.from("好的")).then(AiMessage.from("好的"));
        service.chat(1L, 1L, message("第一句", conversation));

        service.chat(1L, 1L, message("新会话", UUID.randomUUID()));
        service.chat(2L, 1L, message("别的用户", conversation));

        for (int index = 1; index <= 2; index++) {
            List<ChatMessage> messages = model.requests().get(index).messages();
            assertFalse(messages.contains(UserMessage.from("第一句")), messages.toString());
            assertEquals(2, messages.size(), messages.toString());
        }
    }

    @Test
    void timeoutIsRecordedAndClearsTheConversation() {
        UUID conversation = UUID.randomUUID();
        model.then(AiMessage.from("好的"))
                .thenAnswer(request -> {
                    throw new TimeoutException(new HttpTimeoutException("request timed out"));
                });
        service.chat(1L, 1L, message("第一句", conversation));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.chat(1L, 1L, message("第二句", conversation)));

        assertEquals(ErrorCodeEnum.THIRD_PARTY_ERROR, error.getErrorCode());
        assertEquals("助手响应超时，请重新描述需求", error.getUserTip());
        ArgumentCaptor<AssistantTurn> turns = ArgumentCaptor.forClass(AssistantTurn.class);
        verify(turnService, times(2)).finish(turns.capture());
        AssistantTurn timedOut = turns.getAllValues().get(1);
        assertEquals("TIMEOUT", timedOut.getStatus());
        assertNull(timedOut.getErrorCode());
        assertNull(timedOut.getInputTokens());
        assertNotNull(timedOut.getDurationMs());
        assertTrue(memories.get("1:1:" + conversation).messages().isEmpty());
    }

    @Test
    void rateLimitIsRecordedSeparatelyWithItsOwnTip() {
        UUID conversation = UUID.randomUUID();
        model.thenAnswer(request -> {
            throw new RateLimitException("too many requests");
        });

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.chat(1L, 1L, message("都不带了", conversation)));

        assertEquals(ErrorCodeEnum.THIRD_PARTY_ERROR, error.getErrorCode());
        assertEquals("当前请求较多，请稍等一分钟后重新描述需求", error.getUserTip());
        AssistantTurn turn = finishedTurn();
        assertEquals("FAILED", turn.getStatus());
        assertEquals("RATE_LIMITED", turn.getErrorCode());
        assertTrue(memories.get("1:1:" + conversation).messages().isEmpty());
    }

    @Test
    void recordFailureStillClearsTheConversationAndKeepsTheModelError() {
        UUID conversation = UUID.randomUUID();
        model.then(AiMessage.from("好的"))
                .thenAnswer(request -> {
                    throw new RateLimitException("too many requests");
                });
        service.chat(1L, 1L, message("第一句", conversation));
        doThrow(new IllegalStateException("数据库连接失败")).when(turnService).finish(any());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.chat(1L, 1L, message("第二句", conversation)));

        assertEquals(ErrorCodeEnum.THIRD_PARTY_ERROR, error.getErrorCode());
        assertEquals("当前请求较多，请稍等一分钟后重新描述需求", error.getUserTip());
        assertTrue(memories.get("1:1:" + conversation).messages().isEmpty());
    }

    @Test
    void exceedingTheToolRoundLimitFailsTheTurn() {
        for (int round = 0; round <= properties.getMaxToolRounds(); round++) {
            model.then(toolCalls(call("c" + round, "proposeEditItem", "{\"itemId\":999,\"state\":\"SKIPPED\",\"reason\":\"不带\"}")));
        }

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.chat(1L, 1L, message("都不带了", UUID.randomUUID())));

        assertEquals("助手暂时无法回复，请稍后重新描述需求", error.getUserTip());
        AssistantTurn turn = finishedTurn();
        assertEquals("FAILED", turn.getStatus());
        assertEquals("TOOL_ROUNDS_EXCEEDED", turn.getErrorCode());
    }

    @Test
    void sameUserCannotSendTwoMessagesAtOnce() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        model.thenAnswer(request -> {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return ScriptedChatModel.response(AiMessage.from("好的"));
        }).then(AiMessage.from("第二条"));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<AssistantReplyVO> first = executor.submit(() -> service.chat(1L, 1L, message("第一条", UUID.randomUUID())));
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            BusinessException error = assertThrows(BusinessException.class,
                    () -> service.chat(1L, 1L, message("插队", UUID.randomUUID())));

            assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, error.getErrorCode());
            assertEquals("上一条消息还在处理中，请稍候", error.getUserTip());
            verify(turnService, times(1)).start(anyLong(), anyLong(), any());
            release.countDown();
            assertEquals("好的", first.get(5, TimeUnit.SECONDS).getReply());
            assertEquals("第二条", service.chat(1L, 1L, message("第二条", UUID.randomUUID())).getReply());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void quotaRejectionReleasesTheUserSlot() {
        when(turnService.start(anyLong(), anyLong(), any()))
                .thenThrow(new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "今日助手次数已达上限，请明天再试"))
                .thenReturn(8L);
        model.then(AiMessage.from("好的"));

        assertThrows(BusinessException.class, () -> service.chat(1L, 1L, message("第一条", UUID.randomUUID())));

        assertEquals("好的", service.chat(1L, 1L, message("第二条", UUID.randomUUID())).getReply());
        assertEquals(1, model.requests().size());
    }

    @Test
    void foreignPlanIsTreatedAsMissingBeforeUsingTheQuota() {
        when(planService.get(2L, 1L)).thenThrow(new BusinessException(ErrorCodeEnum.RESOURCE_NOT_FOUND, "行李计划不存在"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.chat(2L, 1L, message("不带防晒", UUID.randomUUID())));

        assertEquals(ErrorCodeEnum.RESOURCE_NOT_FOUND, error.getErrorCode());
        verify(turnService, never()).start(anyLong(), anyLong(), any());
        assertTrue(model.requests().isEmpty());
    }

    @Test
    void assistantWithoutApiKeyIsReportedAsDisabled() {
        AssistantServiceImpl disabled = service(new DefaultListableBeanFactory());

        BusinessException error = assertThrows(BusinessException.class,
                () -> disabled.chat(1L, 1L, message("不带防晒", UUID.randomUUID())));

        assertEquals(ErrorCodeEnum.THIRD_PARTY_ERROR, error.getErrorCode());
        assertEquals("助手未启用", error.getUserTip());
        verifyNoInteractions(planService, turnService);
    }

    /**
     * 用给定容器中的助手 Bean 构造被测服务, 容器为空时模拟未配置 API Key
     */
    private AssistantServiceImpl service(DefaultListableBeanFactory beans) {
        return new AssistantServiceImpl(beans.getBeanProvider(PlanAssistant.class),
                beans.getBeanProvider(ChatMemoryProvider.class), planService, turnService, properties, new ObjectMapper());
    }

    /**
     * 构造一条用户消息, 每次新建请求 ID
     */
    private static AssistantMessageDTO message(String text, UUID conversationId) {
        AssistantMessageDTO dto = new AssistantMessageDTO();
        dto.setMessage(text);
        dto.setRequestId(UUID.randomUUID());
        dto.setConversationId(conversationId);
        return dto;
    }

    /**
     * 唯一一次结束记录
     */
    private AssistantTurn finishedTurn() {
        ArgumentCaptor<AssistantTurn> turn = ArgumentCaptor.forClass(AssistantTurn.class);
        verify(turnService).finish(turn.capture());
        return turn.getValue();
    }

    /**
     * 列表最后一个元素
     */
    private static ChatMessage last(List<ChatMessage> messages) {
        return messages.get(messages.size() - 1);
    }
}
