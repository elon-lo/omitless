package com.yu.omitless.plan.enums;

/**
 * 清单项来源, 仅修改数量、数量说明或状态时保持原来源
 *
 * @author elonlo
 * @since 0.1.0
 */
public enum PackingItemOrigin {

    /**
     * AI 生成的清单项
     */
    AI,

    /**
     * 用户手动新增的清单项
     */
    USER,

    /**
     * 用户修改过名称或分区的清单项, 不限于 AI 来源
     */
    USER_EDITED
}
