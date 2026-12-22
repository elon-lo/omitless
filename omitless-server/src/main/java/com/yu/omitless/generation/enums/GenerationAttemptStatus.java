package com.yu.omitless.generation.enums;

/**
 * 生成尝试状态
 *
 * @author elonlo
 * @since 0.1.0
 */
public enum GenerationAttemptStatus {

    /**
     * 已发往 Agent, 尚未结束
     */
    IN_PROGRESS,

    /**
     * 计划已保存
     */
    SUCCEEDED,

    /**
     * Agent 返回错误、超时或保存失败
     */
    FAILED,

    /**
     * 浏览器取消或断开连接
     */
    CANCELLED,

    /**
     * 没有连上 Agent 或 Agent 未返回 200, 没有产生模型调用, 不计入额度
     */
    AGENT_UNAVAILABLE
}
