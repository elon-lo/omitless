package com.yu.omitless.plan.enums;

/**
 * 行李方式, 仅在交通方式为 AIR 时使用
 *
 * @author elonlo
 * @since 0.1.0
 */
public enum BaggageMode {

    /**
     * 有托运行李
     */
    CHECKED,

    /**
     * 仅随身行李, 不办理托运
     */
    CARRY_ON_ONLY
}
