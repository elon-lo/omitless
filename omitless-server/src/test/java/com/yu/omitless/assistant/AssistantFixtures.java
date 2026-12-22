package com.yu.omitless.assistant;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 清单助手测试共用的计划夹具
 *
 * @author elonlo
 * @since 0.1.0
 */
public final class AssistantFixtures {

    private AssistantFixtures() {
    }

    /**
     * 构造夹具计划, 每次返回新对象, 测试可以随意修改
     */
    public static PackingPlanVO plan() {
        PackingPlanVO plan = new PackingPlanVO();
        plan.setId("1");
        plan.setDepartureCityName("北京");
        plan.setDestinationCityName("三亚");
        plan.setStartDate(LocalDate.of(2026, 11, 1));
        plan.setTravelDays(5);
        plan.setTransportation("AIR");
        plan.setAirline("CZ");
        plan.setBaggageMode("CHECKED");
        plan.setTripPurpose("TOURISM");
        plan.setAdultCount(2);
        plan.setChildCount(1);
        plan.setInfantCount(0);
        plan.setElderlyCount(0);
        plan.setActivityTags(JsonNodeFactory.instance.arrayNode().add("BEACH"));
        plan.setSpecialNeeds(JsonNodeFactory.instance.arrayNode());
        ArrayNode notices = JsonNodeFactory.instance.arrayNode();
        notices.addObject().put("title", "充电宝随身携带").put("text", "正文");
        notices.addObject().put("text", "早期计划没有标题");
        plan.setComplianceNotices(notices);
        List<PackingItemVO> items = new ArrayList<>();
        items.add(item("2", "充电宝", "ESSENTIAL_CARRY", "POWERBANK", 1, List.of("ALL")));
        items.add(item("3", "防晒霜", "IN_LUGGAGE", "SKINCARE", 1, List.of("ALL")));
        items.add(item("4", "上衣", "IN_LUGGAGE", "TOP", 3, List.of("ADULT")));
        plan.setItems(items);
        return plan;
    }

    /**
     * 构造一件 AI 来源的待准备清单项
     */
    public static PackingItemVO item(String id, String name, String section, String category, int quantity,
                                     List<String> audience) {
        PackingItemVO item = new PackingItemVO();
        item.setId(id);
        item.setName(name);
        item.setSection(section);
        item.setCategory(category);
        item.setQuantity(quantity);
        item.setAudience(audience);
        item.setState("TO_PACK");
        item.setOrigin("AI");
        item.setRecommendationNote("模型说明，不应进入快照");
        return item;
    }
}
