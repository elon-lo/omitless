package com.yu.omitless.assistant.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.yu.omitless.assistant.properties.AssistantProperties;
import com.yu.omitless.assistant.service.PlanAssistant;
import com.yu.omitless.assistant.tool.PlanEditTools;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import dev.langchain4j.service.tool.ToolExecutionErrorHandler;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 清单助手配置
 *
 * @author elonlo
 * @since 0.1.0
 */
@Configuration
@ConditionalOnProperty(prefix = AssistantProperties.PREFIX, name = "enabled", havingValue = "true")
public class AssistantConfig {

    /**
     * 最多同时保留多少个会话的记忆, 超出后淘汰最久没用的
     */
    private static final long MAX_CONVERSATIONS = 1000;

    /**
     * 采样温度, 如接入不接受这个字段的厂商, 改成可空配置、留空不发送
     */
    private static final double TEMPERATURE = 0.2;

    /**
     * SDK 不重试: 重试会让单次耗时翻倍, 超出 AssistantProperties.timeoutSeconds 注释里的 135 秒预算
     */
    private static final int MAX_RETRIES = 0;

    /**
     * 创建对话模型, 走 OpenAI 兼容接口, 厂商专有参数按配置合进请求体
     */
    @Bean
    public ChatModel assistantChatModel(AssistantProperties properties) {
        return OpenAiChatModel.builder()
            .baseUrl(properties.getBaseUrl())
            .apiKey(properties.getApiKey())
            .modelName(properties.getModel())
            .temperature(TEMPERATURE)
            .timeout(Duration.ofSeconds(properties.getTimeoutSeconds()))
            .maxRetries(MAX_RETRIES)
            .customParameters(extraBody(properties.getExtraBody()))
            .build();
    }

    /**
     * 解析厂商专有参数, 留空用默认值; 不是 JSON 对象就启动失败
     */
    static Map<String, Object> extraBody(String json) {
        String value = StringUtils.hasText(json) ? json : AssistantProperties.DEFAULT_EXTRA_BODY;
        try {
            return new ObjectMapper().readValue(value, new TypeReference<>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(AssistantProperties.PREFIX + ".extra-body 必须是 JSON 对象", e);
        }
    }

    /**
     * 每个会话一份滑动窗口记忆, 消息放在进程内缓存里, 太久没用或数量超限就淘汰;
     * SDK 会按会话 ID 自己缓存记忆对象且从不淘汰, 所以缓存的是消息而不是记忆对象, 不管拿到哪个记忆对象读写的都是同一份消息;
     * 计划快照放在系统消息里, 必须开 alwaysKeepSystemMessageFirst, 否则新快照会排在旧对话后面
     */
    @Bean
    public ChatMemoryProvider assistantChatMemoryProvider(AssistantProperties properties) {
        Cache<Object, List<ChatMessage>> messages = CacheBuilder.newBuilder()
            .expireAfterAccess(properties.getMemoryExpireMinutes(), TimeUnit.MINUTES)
            .maximumSize(MAX_CONVERSATIONS)
            .build();
        ChatMemoryStore store = new ChatMemoryStore() {
            @Override
            public List<ChatMessage> getMessages(Object memoryId) {
                List<ChatMessage> stored = messages.getIfPresent(memoryId);
                return stored == null ? List.of() : stored;
            }

            @Override
            public void updateMessages(Object memoryId, List<ChatMessage> updated) {
                messages.put(memoryId, List.copyOf(updated));
            }

            @Override
            public void deleteMessages(Object memoryId) {
                messages.invalidate(memoryId);
            }
        };
        return memoryId -> MessageWindowChatMemory.builder()
            .id(memoryId)
            .maxMessages(properties.getMemoryMessages())
            .alwaysKeepSystemMessageFirst(true)
            .chatMemoryStore(store)
            .build();
    }

    /**
     * 创建助手 AI Service, 挂上工具、记忆和工具往返上限;
     * 参数错误、工具拒绝、调了不存在的工具都回传给模型让它改, 其他异常直接让本轮失败, 免得把内部错误发给模型
     */
    @Bean
    public PlanAssistant planAssistant(ChatModel assistantChatModel, ChatMemoryProvider assistantChatMemoryProvider,
                                       PlanEditTools planEditTools, AssistantProperties properties) {
        return AiServices.builder(PlanAssistant.class)
            .chatModel(assistantChatModel)
            .chatMemoryProvider(assistantChatMemoryProvider)
            .tools(planEditTools)
            .maxToolCallingRoundTrips(properties.getMaxToolRounds())
            .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
            .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocationUnlessVisibleToLlm())
            .hallucinatedToolNameStrategy(request -> ToolExecutionResultMessage.from(request,
                "没有名为 " + request.name() + " 的工具，只能使用 proposeAddItem 或 proposeEditItem"))
            .build();
    }
}
