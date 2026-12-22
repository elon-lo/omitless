package com.yu.omitless.generation.properties;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * Python Agent 连接与认证配置
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@Component
@Validated
@ConfigurationProperties(prefix = AgentProperties.PREFIX)
public class AgentProperties {

    /**
     * Agent 配置前缀
     */
    public static final String PREFIX = "omitless.agent";

    /**
     * Python Agent 服务基础地址
     */
    private String baseUrl;

    /**
     * 内部服务 Bearer 令牌, 从环境变量或 Secret 文件读取
     */
    @NotBlank
    private String serviceToken;

    /**
     * 连接 Agent 的超时时间, 单位秒
     */
    private int connectTimeoutSeconds = 5;

    /**
     * 等待 Agent 返回响应头的超时时间, 单位秒, 不约束流式响应体的读取
     */
    private int readTimeoutSeconds = 120;
}
