package com.yu.omitless.generation.enums;

/**
 * 行李计划生成阶段
 *
 * @author elonlo
 * @since 0.1.0
 */
public enum GenerationStage {

    /**
     * 开始处理生成请求
     */
    STARTED,

    /**
     * 查询目的地天气
     */
    WEATHER,

    /**
     * 检索出行法规与行李规则
     */
    KNOWLEDGE,

    /**
     * 生成行李推荐清单
     */
    GENERATING,

    /**
     * 保存计划与清单项
     */
    SAVING
}
