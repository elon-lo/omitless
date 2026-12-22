package com.yu.omitless.generation.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.generation.properties.AgentProperties;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 通过 HTTP 调用 Agent 并消费 SSE 响应
 *
 * @author elonlo
 * @since 0.1.0
 */
public class HttpAgentClient implements AgentClient {

    /**
     * 内部推荐流式端点路径
     */
    private static final String RECOMMENDATIONS_STREAM_PATH = "/internal/v1/recommendations/stream";

    /**
     * SSE 事件名前缀
     */
    private static final String SSE_EVENT_PREFIX = "event:";

    /**
     * SSE 数据行前缀
     */
    private static final String SSE_DATA_PREFIX = "data:";

    private final ObjectMapper objectMapper;
    private final AgentProperties properties;
    private final HttpClient client;

    public HttpAgentClient(ObjectMapper objectMapper, AgentProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
        // 固定 HTTP/1.1, 避免 h2c 升级与 Agent 服务的兼容问题
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(properties.getConnectTimeoutSeconds()))
                .build();
    }

    /**
     * 按空行分帧解析 SSE 响应, 同一帧的多行 data 用换行拼接
     */
    @Override
    public void stream(AgentRequestDTO request, AgentSseListener listener) throws IOException, InterruptedException {
        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(properties.getBaseUrl() + RECOMMENDATIONS_STREAM_PATH))
                .timeout(Duration.ofSeconds(properties.getReadTimeoutSeconds()))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getServiceToken())
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(request)))
                .build();
        HttpResponse<InputStream> response = client.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) {
                throw new IOException("agent returned HTTP " + response.statusCode());
            }
            listener.onOpen(body);
            BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
            String event = null;
            StringBuilder data = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith(SSE_EVENT_PREFIX)) {
                    event = line.substring(SSE_EVENT_PREFIX.length()).trim();
                } else if (line.startsWith(SSE_DATA_PREFIX)) {
                    if (!data.isEmpty()) {
                        data.append('\n');
                    }
                    data.append(line.substring(SSE_DATA_PREFIX.length()).trim());
                } else if (line.isBlank() && event != null && !data.isEmpty()) {
                    dispatch(event, data.toString(), listener);
                    event = null;
                    data.setLength(0);
                }
            }
        }
    }

    /**
     * 按事件名调用对应回调, 忽略未知事件
     */
    private void dispatch(String event, String data, AgentSseListener listener) throws IOException {
        switch (event) {
            case "progress" -> listener.onProgress(objectMapper.readTree(data));
            case "result" -> listener.onResult(objectMapper.readTree(data));
            case "error" -> listener.onError(objectMapper.readTree(data));
            default -> {
            }
        }
    }
}
