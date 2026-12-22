package com.yu.omitless.generation.properties;

import jakarta.validation.constraints.Min;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * 生成额度、并发与超时配置
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@Component
@Validated
@ConfigurationProperties(prefix = GenerationProperties.PREFIX)
public class GenerationProperties {

    /**
     * 生成配置项的统一前缀
     */
    public static final String PREFIX = "omitless.generation";

    /**
     * 全站每日生成尝试上限, 按北京时间自然日统计, 0 表示不限制
     */
    @Min(0)
    private int globalDailyLimit = 100;

    /**
     * 单用户每日生成尝试上限, 按北京时间自然日统计
     */
    @Min(1)
    private int userDailyLimit = 10;

    /**
     * 当前实例同时进行的生成任务上限, 生成线程池也按此大小创建
     */
    @Min(1)
    private int globalConcurrency = 2;

    /**
     * 浏览器 SSE 连接超时, 单位秒; 须大于 Agent 最坏耗时 (天气 8 秒 + 两次模型调用各 120 秒 + 保存, 约 255 秒),
     * 并小于前端等待时间 (285 秒), 调整任一环节时同步检查整条预算
     */
    @Min(1)
    private int sseTimeoutSeconds = 270;
}
