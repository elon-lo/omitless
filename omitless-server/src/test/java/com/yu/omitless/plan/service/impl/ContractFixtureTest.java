package com.yu.omitless.plan.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.plan.enums.Airline;
import com.yu.omitless.plan.enums.BaggageMode;
import com.yu.omitless.plan.enums.ItemAudience;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.enums.SectionType;
import com.yu.omitless.plan.enums.Transportation;
import com.yu.omitless.plan.enums.TripPurpose;
import com.yu.omitless.plan.domain.dto.GeneratePlanDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRecommendationDTO;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证三端共用契约样例的解析、关键约束及枚举与共享词表一致
 *
 * @author elonlo
 * @since 0.1.0
 */
class ContractFixtureTest {
    /**
     * 测试数据的 JSON 转换器
     */
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    /**
     * 用于校验契约样例的计划服务
     */
    private final PackingPlanServiceImpl service = new PackingPlanServiceImpl(null, objectMapper);

    @Test
    void javaValidatesSharedGenerateInputFixture() throws IOException {
        GeneratePlanDTO request = objectMapper.readValue(fixture("generate-input.json").toFile(), GeneratePlanDTO.class);
        // 样例的出发日期是固定值, 迟早会过期; 不早于今天的判断由 PackingPlanServiceImplTest 覆盖
        request.setStartDate(LocalDate.now(ZoneId.of("Asia/Shanghai")));
        service.validate(request);
        assertEquals(Transportation.AIR, request.getTransportation());
        assertEquals(TripPurpose.TOURISM, request.getTripPurpose());
        assertEquals(Airline.AIR_CHINA, request.getAirline());
        assertEquals(1, request.getInfantCount());
        assertEquals(BaggageMode.CHECKED, request.getBaggageMode());
    }

    @Test
    void javaParsesSharedRecommendationOutputFixture() throws IOException {
        AgentRecommendationDTO recommendation = objectMapper.readValue(fixture("recommendation-output.json").toFile(), AgentRecommendationDTO.class);
        assertEquals(SectionType.ESSENTIAL_CARRY, recommendation.getItems().get(0).getSection());
        assertEquals(ItemCategory.ID_CARD, recommendation.getItems().get(0).getCategory());
        assertEquals(List.of(ItemAudience.ADULT), recommendation.getItems().get(0).getAudience());
        assertEquals("充电宝与锂电池携带限制", recommendation.getComplianceNotices().get(0).getTitle());
        assertEquals(Boolean.TRUE, recommendation.getComplianceNotices().get(0).getVerified());
        assertEquals(Boolean.FALSE, recommendation.getComplianceNotices().get(1).getVerified());
        assertEquals("每位成人1张，用于铁路或航空出行身份核验", recommendation.getItems().get(0).getRecommendationNote());
        assertEquals(3, recommendation.getWeather().path("schemaVersion").asInt());
        assertEquals("SUCCESS", recommendation.getWeather().path("daily").path("status").asText());
        assertTrue(recommendation.getWeather().path("daily").path("data").isArray());
        assertEquals("SUCCESS", recommendation.getWeather().path("alerts").path("status").asText());
    }

    @Test
    void javaValidatesSharedSseFixture() throws IOException {
        List<String> stages = new ArrayList<>();
        for (String line : Files.readAllLines(fixture("sse-events.ndjson"))) {
            JsonNode event = objectMapper.readTree(line);
            String eventName = event.path("event").asText();
            JsonNode data = event.get("data");
            assertTrue(Set.of("progress", "result", "error").contains(eventName));
            assertNotNull(data);
            assertEquals("00000000-0000-0000-0000-000000000001", data.path("requestId").asText());
            if (eventName.equals("progress")) {
                stages.add(data.path("stage").asText());
            } else if (eventName.equals("result")) {
                assertTrue(data.has("plan"));
                assertEquals("ID_CARD", data.path("plan").path("items").get(0).path("category").asText());
                assertEquals("ADULT", data.path("plan").path("items").get(0).path("audience").get(0).asText());
            } else {
                assertTrue(data.hasNonNull("code"));
                assertTrue(data.hasNonNull("retryable"));
            }
        }
        assertEquals(List.of("STARTED", "WEATHER", "KNOWLEDGE", "GENERATING", "SAVING"), stages);
    }

    @Test
    void enumsMatchTheSharedVocabulary() throws IOException {
        JsonNode vocabulary = objectMapper.readTree(fixture("vocabulary.json").toFile());
        assertEquals(names(vocabulary.path("itemCategories")),
                Arrays.stream(ItemCategory.values()).map(Enum::name).toList());
        assertEquals(names(vocabulary.path("itemAudiences")),
                Arrays.stream(ItemAudience.values()).map(Enum::name).toList());
    }

    /**
     * 读取 JSON 字符串数组
     */
    private List<String> names(JsonNode array) {
        List<String> names = new ArrayList<>();
        array.forEach(value -> names.add(value.asText()));
        return names;
    }

    /**
     * 定位仓库根目录 contracts/ 下的契约样例, 兼容仓库根目录与模块目录
     */
    private Path fixture(String name) {
        Path fromRoot = Path.of("contracts", name);
        if (Files.exists(fromRoot)) {
            return fromRoot;
        }
        return Path.of("..", "contracts", name);
    }
}
