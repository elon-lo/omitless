package com.yu.omitless.assistant.enums;

import lombok.Getter;

/**
 * 清单助手对话失败原因
 *
 * @author elonlo
 * @since 0.1.0
 */
@Getter
public enum AssistantFailureReason {

    /**
     * 模型服务返回 429
     */
    RATE_LIMITED("当前请求较多，请稍等一分钟后重新描述需求"),

    /**
     * 工具往返超过上限
     */
    TOOL_ROUNDS_EXCEEDED("助手暂时无法回复，请稍后重新描述需求"),

    /**
     * 其他模型调用失败
     */
    MODEL_ERROR("助手暂时无法回复，请稍后重新描述需求");

    /**
     * 返回给用户的提示
     */
    private final String userTip;

    AssistantFailureReason(String userTip) {
        this.userTip = userTip;
    }
}
