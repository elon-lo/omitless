package com.yu.omitless.assistant.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.yu.omitless.assistant.properties.AssistantProperties;
import com.yu.omitless.assistant.tool.PlanEditTools;
import com.yu.omitless.plan.enums.SectionType;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证助手配置与 OpenAI 协议下的工具调用
 *
 * @author elonlo
 * @since 0.1.0
 */
class AssistantConfigTest {
    /**
     * 第一次回复: 调用工具
     */
    private static final String TOOL_CALL_RESPONSE = """
            {"id":"r1","object":"chat.completion","created":0,"model":"deepseek-flash",
             "choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
               "tool_calls":[{"id":"call_1","type":"function",
                 "function":{"name":"pickSection","arguments":"{\\"section\\":\\"WEARABLE\\"}"}}]}}],
             "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
            """;
    /**
     * 第二次回复: 最终文本
     */
    private static final String FINAL_RESPONSE = """
            {"id":"r2","object":"chat.completion","created":0,"model":"deepseek-flash",
             "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"好的"}}],
             "usage":{"prompt_tokens":20,"completion_tokens":3,"total_tokens":23}}
            """;
    /**
     * 假服务收到的请求体, 按到达顺序
     */
    private final List<JsonNode> requests = new ArrayList<>();
    /**
     * 本机假的 OpenAI 兼容服务
     */
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            synchronized (requests) {
                requests.add(mapper.readTree(exchange.getRequestBody()));
            }
            byte[] body = (requests.size() == 1 ? TOOL_CALL_RESPONSE : FINAL_RESPONSE).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsThinkingDisabledAndEnumSchemaThroughTheToolLoop() {
        AssistantProperties properties = new AssistantProperties();
        properties.setApiKey("test-key");
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        ChatModel model = new AssistantConfig().assistantChatModel(properties);
        ProbeTools tools = new ProbeTools();
        Probe probe = AiServices.builder(Probe.class).chatModel(model).tools(tools).build();

        Result<String> result = probe.chat("放到身上穿戴");

        assertEquals("好的", result.content());
        assertEquals(List.of(SectionType.WEARABLE), tools.picked);
        assertEquals(30, result.tokenUsage().inputTokenCount());
        assertEquals(2, requests.size());
        JsonNode first = requests.get(0);
        assertEquals("disabled", first.path("thinking").path("type").asText());
        assertEquals("deepseek-flash", first.path("model").asText());
        assertEquals(0.2, first.path("temperature").asDouble());
        JsonNode section = first.path("tools").get(0).path("function").path("parameters").path("properties").path("section");
        List<String> allowed = new ArrayList<>();
        section.path("enum").forEach(value -> allowed.add(value.asText()));
        assertEquals(List.of("ESSENTIAL_CARRY", "WEARABLE", "IN_LUGGAGE"), allowed);
        // 第二次请求带回工具结果, 说明工具结果消息也能正确序列化
        JsonNode toolMessage = requests.get(1).path("messages").get(2);
        assertEquals("tool", toolMessage.path("role").asText());
        assertEquals("call_1", toolMessage.path("tool_call_id").asText());
    }

    @Test
    void extraBodyFallsBackToTheDefaultWhenBlankAndRejectsNonObjects() {
        assertEquals(Map.of("thinking", Map.of("type", "disabled")), AssistantConfig.extraBody(" "));
        assertEquals(Map.of("enable_thinking", false), AssistantConfig.extraBody("{\"enable_thinking\":false}"));
        assertEquals(Map.of(), AssistantConfig.extraBody("{}"));
        assertThrows(IllegalStateException.class, () -> AssistantConfig.extraBody("[]"));
        assertThrows(IllegalStateException.class, () -> AssistantConfig.extraBody("not json"));
    }

    @Test
    void modelBeansFollowTheEnabledSwitchAndEnablingWithoutAKeyFailsStartup() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
                .withUserConfiguration(AssistantProperties.class, PlanEditTools.class, AssistantConfig.class);

        // 关闭时不创建 Bean, 也不要求 Key
        runner.withPropertyValues("omitless.assistant.enabled=false")
                .run(context -> {
                    assertFalse(context.containsBean("assistantChatModel"));
                    assertFalse(context.containsBean("planAssistant"));
                });
        // 启用却没配 Key 时启动失败, 不静默关闭; 空白 Key 同样算没配
        runner.withPropertyValues("omitless.assistant.enabled=true")
                .run(context -> assertTrue(rootCause(context.getStartupFailure()).getMessage().contains("api-key")));
        runner.withPropertyValues("omitless.assistant.enabled=true", "omitless.assistant.api-key= ")
                .run(context -> assertTrue(rootCause(context.getStartupFailure()).getMessage().contains("api-key")));
        runner.withPropertyValues("omitless.assistant.enabled=true", "omitless.assistant.api-key=test-key")
                .run(context -> {
                    assertTrue(context.containsBean("assistantChatModel"));
                    assertTrue(context.containsBean("assistantChatMemoryProvider"));
                    assertTrue(context.containsBean("planAssistant"));
                });
    }

    /**
     * 配置校验失败被 Bean 创建异常层层包裹, 校验消息只在最里层
     */
    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    @Test
    void memoryKeepsOnlyTheLatestSystemMessageAtTheFront() {
        AssistantProperties properties = new AssistantProperties();
        ChatMemoryProvider provider = new AssistantConfig().assistantChatMemoryProvider(properties);
        ChatMemory memory = provider.get("1:2:a");
        memory.add(SystemMessage.from("快照一"));
        memory.add(UserMessage.from("第一轮"));
        memory.add(SystemMessage.from("快照二"));

        assertEquals(List.of(SystemMessage.from("快照二"), UserMessage.from("第一轮")), memory.messages());
        assertEquals(memory.messages(), provider.get("1:2:a").messages());
        assertTrue(provider.get("1:2:b").messages().isEmpty());
    }

    @Test
    void clearingAnyMemoryObjectClearsTheMessagesTheSdkHolds() {
        ChatMemoryProvider provider = new AssistantConfig().assistantChatMemoryProvider(new AssistantProperties());
        // SDK 按会话 ID 缓存第一次拿到的记忆对象, 失败清理时再从 Provider 拿到的可能是另一个对象
        ChatMemory held = provider.get("1:2:a");
        held.add(UserMessage.from("第一轮"));

        provider.get("1:2:a").clear();

        assertTrue(held.messages().isEmpty());
    }

    /**
     * 测试用 AI Service
     */
    interface Probe {
        /**
         * 发送一条用户消息
         *
         * @param message 用户消息
         * @return 模型回复与调用明细
         */
        Result<String> chat(String message);
    }

    /**
     * 带枚举参数的测试工具
     */
    static class ProbeTools {
        /**
         * 工具收到的分区, 按调用顺序
         */
        private final List<SectionType> picked = new ArrayList<>();

        /**
         * 记录模型选择的分区
         */
        @Tool("选择清单分区")
        String pickSection(@P("清单分区") SectionType section) {
            picked.add(section);
            return "已选择";
        }
    }
}
