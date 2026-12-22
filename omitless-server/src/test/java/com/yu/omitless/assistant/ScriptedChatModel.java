package com.yu.omitless.assistant;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * 按预定顺序回复的对话模型替身
 *
 * @author elonlo
 * @since 0.1.0
 */
public class ScriptedChatModel implements ChatModel {

    /**
     * 每次回复的输入 tokens
     */
    public static final int INPUT_TOKENS = 100;

    /**
     * 每次回复的输出 tokens
     */
    public static final int OUTPUT_TOKENS = 20;

    /**
     * 待执行的回复步骤
     */
    private final Deque<Function<ChatRequest, ChatResponse>> script = new ArrayDeque<>();

    /**
     * 收到的请求, 按到达顺序
     */
    private final List<ChatRequest> requests = new CopyOnWriteArrayList<>();

    /**
     * 追加一次回复
     */
    public ScriptedChatModel then(AiMessage message) {
        return thenAnswer(request -> response(message));
    }

    /**
     * 追加一次自定义回复, 可以在其中抛出异常或阻塞
     */
    public synchronized ScriptedChatModel thenAnswer(Function<ChatRequest, ChatResponse> step) {
        script.add(step);
        return this;
    }

    /**
     * 收到的请求
     */
    public List<ChatRequest> requests() {
        return requests;
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        requests.add(request);
        Function<ChatRequest, ChatResponse> step;
        synchronized (this) {
            step = script.poll();
        }
        if (step == null) {
            throw new AssertionError("脚本已用完, 多出的请求: " + request.messages());
        }
        return step.apply(request);
    }

    /**
     * 构造带固定 tokens 用量的回复
     */
    public static ChatResponse response(AiMessage message) {
        return ChatResponse.builder().aiMessage(message).tokenUsage(new TokenUsage(INPUT_TOKENS, OUTPUT_TOKENS)).build();
    }

    /**
     * 构造一次工具调用回复, 参数为 JSON 字符串
     */
    public static AiMessage toolCalls(ToolExecutionRequest... requests) {
        return AiMessage.from(requests);
    }

    /**
     * 构造一个工具调用请求
     */
    public static ToolExecutionRequest call(String id, String name, String arguments) {
        return ToolExecutionRequest.builder().id(id).name(name).arguments(arguments).build();
    }
}
