package com.yu.omitless.assistant.enums;

/**
 * 清单助手对话状态
 *
 * @author elonlo
 * @since 0.1.0
 */
public enum AssistantTurnStatus {

    /**
     * 已登记, 模型调用中
     */
    IN_PROGRESS,

    /**
     * 模型给出回复, 提议已返回前端
     */
    SUCCEEDED,

    /**
     * 模型调用或工具循环失败
     */
    FAILED,

    /**
     * 模型请求超时
     */
    TIMEOUT
}
