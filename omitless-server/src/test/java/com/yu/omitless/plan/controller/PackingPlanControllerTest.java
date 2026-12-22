package com.yu.omitless.plan.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.common.domain.dto.PageQueryDTO;
import com.yu.omitless.common.model.PageResult;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.common.result.Result;
import com.yu.omitless.plan.domain.dto.ApplyChangesDTO;
import com.yu.omitless.plan.domain.entity.PackingItem;
import com.yu.omitless.plan.domain.entity.PackingPlan;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.service.PackingPlanService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证计划分页查询与详情序列化
 *
 * @author elonlo
 * @since 0.1.0
 */
class PackingPlanControllerTest {
    /**
     * 计划服务替身
     */
    private final PackingPlanService planService = mock(PackingPlanService.class);
    /**
     * 被测计划控制器
     */
    private final PackingPlanController controller = new PackingPlanController(planService);

    @Test
    void listDefaultsToSixPlansPerPage() {
        UserPrincipal principal = new UserPrincipal(1L, "user");
        when(planService.page(1L, 1, 6)).thenReturn(new PageResult<>(List.of(), 0, 1, 6));

        var result = controller.list(new PageQueryDTO(), principal);

        assertEquals(6L, result.getData().getPageSize());
        assertEquals(1L, result.getData().getPageNo());
        verify(planService).page(1L, 1, 6);
    }

    @Test
    void detailSerializesSavedItems() throws Exception {
        PackingPlan plan = new PackingPlan();
        plan.setId(42L);
        plan.setAdultCount(1);
        plan.setChildCount(0);
        plan.setElderlyCount(0);
        PackingItem item = new PackingItem();
        item.setId(7L);
        item.setName("雨伞");
        item.setCategory("UMBRELLA");
        item.setAudience(List.of("ALL"));
        when(planService.get(1L, 42L)).thenReturn(PackingPlanVO.from(plan, List.of(item)));
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

        JsonNode response = mapper.readTree(mapper.writeValueAsString(
                controller.get(42L, new UserPrincipal(1L, "user"))));

        JsonNode items = response.path("data").path("items");
        assertEquals(1, items.size());
        assertEquals("7", items.get(0).path("id").asText());
        assertEquals("UMBRELLA", items.get(0).path("category").asText());
        assertEquals("ALL", items.get(0).path("audience").get(0).asText());
        verify(planService).get(1L, 42L);
    }

    @Test
    void batchDelegatesWithTheCurrentUserAndReturnsThePlan() {
        ApplyChangesDTO dto = new ApplyChangesDTO();
        PackingPlanVO plan = new PackingPlanVO();
        when(planService.applyChanges(1L, 42L, dto)).thenReturn(plan);

        Result<PackingPlanVO> result = controller.applyChanges(42L, dto, new UserPrincipal(1L, "user"));

        assertSame(plan, result.getData());
        verify(planService).applyChanges(1L, 42L, dto);
    }

    @Test
    void listReturnsPaginatedPlans() {
        UserPrincipal principal = new UserPrincipal(1L, "user");
        PageQueryDTO query = new PageQueryDTO();
        query.setPageNo(2L);
        query.setPageSize(10L);
        when(planService.page(1L, 2, 10)).thenReturn(new PageResult<>(List.of(), 0, 2, 10));

        Result<?> result = controller.list(query, principal);

        assertNotNull(result);
        verify(planService).page(1L, 2, 10);
    }
}
