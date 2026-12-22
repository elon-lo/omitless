package com.yu.omitless.plan.enums;

/**
 * 清单项的打包状态
 *
 * @author elonlo
 * @since 0.1.0
 */
public enum PackingItemState {

    /**
     * 待打包
     */
    TO_PACK,

    /**
     * 已打包
     */
    PACKED,

    /**
     * 已跳过, 表示本次不携带, 保留记录而非物理删除
     */
    SKIPPED
}
