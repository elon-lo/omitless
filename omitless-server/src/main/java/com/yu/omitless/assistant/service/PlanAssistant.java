package com.yu.omitless.assistant.service;

import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.service.*;

/**
 * 清单助手 AI Service
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface PlanAssistant {

    /**
     * 处理一条用户指令, 模型可以多次调工具提议, 最后给文字回复
     *
     * @param memoryId   会话记忆键, 格式 userId:planId:conversationId
     * @param plan       当前计划快照 JSON, 填进系统消息, 每轮传最新的
     * @param message    用户指令
     * @param parameters 本轮调用参数, 带提议台账, 模型看不到
     * @return 文字回复、工具执行记录和 tokens 用量
     */
    @SystemMessage(fromResource = "/prompts/plan-assistant-system.md")
    Result<String> chat(@MemoryId String memoryId, @V("plan") String plan, @UserMessage String message,
                        InvocationParameters parameters);
}
