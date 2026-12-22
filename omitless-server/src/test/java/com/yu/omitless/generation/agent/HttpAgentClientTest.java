package com.yu.omitless.generation.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.generation.properties.AgentProperties;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证 Agent SSE 客户端
 *
 * @author elonlo
 * @since 0.1.0
 */
class HttpAgentClientTest {
    /**
     * 请求数据
     */
    private final AgentRequestDTO request = new AgentRequestDTO();
    /**
     * HTTP 客户端替身, 不连接网络
     */
    private final HttpClient http = mock(HttpClient.class);
    /**
     * 事件回调替身
     */
    private final AgentSseListener listener = mock(AgentSseListener.class);
    /**
     * 被测客户端
     */
    private HttpAgentClient client;

    @BeforeEach
    void setup() {
        request.setRequestId(UUID.randomUUID());
        AgentProperties properties = new AgentProperties();
        properties.setBaseUrl("http://agent");
        properties.setServiceToken("token");
        client = new HttpAgentClient(new ObjectMapper(), properties);
        ReflectionTestUtils.setField(client, "client", http);
    }

    @Test
    void nonSuccessResponseFailsBeforeOpeningAndClosesTheBody() throws Exception {
        InputStream body = response(503, "unavailable");

        assertThrows(IOException.class, () -> client.stream(request, listener));

        verifyNoInteractions(listener);
        verify(body).close();
    }

    @Test
    void handsTheResponseToTheCallerThenDispatchesFramesInOrder() throws Exception {
        InputStream body = response(200, "event: progress\ndata: {\"stage\":\"STARTED\"}\n\n"
                + "event: ignored\ndata: not-json\n\n"
                + "event: result\ndata: {\"plan\":\ndata: {}}\n\n");

        client.stream(request, listener);

        InOrder order = inOrder(listener);
        ArgumentCaptor<Closeable> opened = ArgumentCaptor.forClass(Closeable.class);
        order.verify(listener).onOpen(opened.capture());
        order.verify(listener).onProgress(any(JsonNode.class));
        ArgumentCaptor<JsonNode> result = ArgumentCaptor.forClass(JsonNode.class);
        order.verify(listener).onResult(result.capture());
        assertSame(body, opened.getValue());
        assertTrue(result.getValue().path("plan").isObject());
        verify(listener, never()).onError(any());
        verify(body).close();
    }

    @Test
    void errorEventIsDispatched() throws Exception {
        response(200, "event: error\ndata: {\"code\":\"GENERATION_FAILED\"}\n\n");

        client.stream(request, listener);

        ArgumentCaptor<JsonNode> error = ArgumentCaptor.forClass(JsonNode.class);
        verify(listener).onError(error.capture());
        assertEquals("GENERATION_FAILED", error.getValue().path("code").asText());
    }

    @Test
    void malformedEventDataFails() throws Exception {
        response(200, "event: result\ndata: {broken\n\n");

        assertThrows(JsonProcessingException.class, () -> client.stream(request, listener));
    }

    @Test
    void sendsTheServiceTokenAndAcceptsEventStream() throws Exception {
        response(200, "");

        client.stream(request, listener);

        ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(sent.capture(), any());
        assertEquals("Bearer token", sent.getValue().headers().firstValue("Authorization").orElseThrow());
        assertEquals("text/event-stream", sent.getValue().headers().firstValue("Accept").orElseThrow());
        assertEquals("http://agent/internal/v1/recommendations/stream", sent.getValue().uri().toString());
    }

    /**
     * 使用内存响应体代替网络响应, 返回可校验关闭的响应体
     */
    private InputStream response(int status, String body) throws Exception {
        InputStream stream = spy(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(stream);
        doReturn(response).when(http).send(any(), any());
        return stream;
    }
}
