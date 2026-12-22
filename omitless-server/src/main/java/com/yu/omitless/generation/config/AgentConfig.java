package com.yu.omitless.generation.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.generation.agent.AgentClient;
import com.yu.omitless.generation.agent.HttpAgentClient;
import com.yu.omitless.generation.properties.AgentProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Agent 通信客户端配置
 *
 * @author elonlo
 * @since 0.1.0
 */
@Configuration
public class AgentConfig {

    /**
     * 构建 HTTP 实现的 Agent 客户端, 以 SSE 长连接方式与 Python Agent 通信
     */
    @Bean
    public AgentClient agentClient(ObjectMapper objectMapper, AgentProperties properties) {
        return new HttpAgentClient(objectMapper, properties);
    }
}
