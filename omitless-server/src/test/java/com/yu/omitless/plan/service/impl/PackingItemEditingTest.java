package com.yu.omitless.plan.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.plan.domain.dto.AddPackingItemDTO;
import com.yu.omitless.plan.domain.dto.ApplyChangesDTO;
import com.yu.omitless.plan.domain.dto.PackingItemEditDTO;
import com.yu.omitless.plan.domain.dto.PatchPackingItemDTO;
import com.yu.omitless.plan.domain.entity.PackingItem;
import com.yu.omitless.plan.domain.entity.PackingPlan;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.enums.ItemAudience;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.enums.PackingItemState;
import com.yu.omitless.plan.enums.SectionType;
import com.yu.omitless.plan.mapper.PackingItemMapper;
import com.yu.omitless.plan.mapper.PackingPlanMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证清单项编辑规则、人群校验、新增持久化与批量应用
 *
 * @author elonlo
 * @since 0.1.0
 */
class PackingItemEditingTest {
    /**
     * 编辑前的说明
     */
    private static final String ORIGINAL_NOTE = "每人一件\n备用换洗";
    /**
     * 当前计划
     */
    private PackingPlan plan;
    /**
     * 模拟持久化记录
     */
    private PackingItem item;
    private PackingItemMapper itemMapper;
    private PackingPlanServiceImpl service;

    @BeforeEach
    void setup() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "edit-test"), PackingItem.class);
        plan = new PackingPlan();
        plan.setId(1L);
        plan.setUserId(1L);
        plan.setAdultCount(2);
        plan.setChildCount(1);
        plan.setInfantCount(0);
        plan.setElderlyCount(0);
        item = new PackingItem();
        item.setId(2L);
        item.setName("上衣");
        item.setAudience(List.of("ALL"));
        item.setSection("IN_LUGGAGE");
        item.setCategory("TOP");
        item.setQuantity(3);
        item.setState("TO_PACK");
        item.setRecommendationNote(ORIGINAL_NOTE);
        item.setOrigin("AI");
        item.setCitations(JsonNodeFactory.instance.arrayNode().add("original-reference"));
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        when(planMapper.selectById(1L)).thenReturn(plan);
        itemMapper = mock(PackingItemMapper.class);
        when(itemMapper.selectOne(any())).thenReturn(item);
        service = new PackingPlanServiceImpl(itemMapper, new ObjectMapper());
        ReflectionTestUtils.setField(service, "baseMapper", planMapper);
    }

    /**
     * 编辑规则用例表: 场景, 编辑前调整, 提交内容, 预期来源, 预期引用数, 预期说明, 预期类别
     */
    static Stream<Arguments> editRules() {
        Consumer<PackingItem> unchanged = item -> { };
        return Stream.of(
                arguments("改名清空旧说明并保留类别", unchanged,
                        patch(p -> p.setName("雨伞")), "USER_EDITED", 0, "", "TOP"),
                arguments("改名时同次填写的说明和类别照常写入", unchanged,
                        patch(p -> {
                            p.setName("雨伞");
                            p.setRecommendationNote("午后多阵雨");
                            p.setCategory(ItemCategory.UMBRELLA);
                        }), "USER_EDITED", 0, "午后多阵雨", "UMBRELLA"),
                arguments("改说明", unchanged,
                        patch(p -> p.setRecommendationNote("每人两件")), "USER_EDITED", 0, "每人两件", "TOP"),
                arguments("清空说明", unchanged,
                        patch(p -> p.setRecommendationNote("")), "USER_EDITED", 0, "", "TOP"),
                arguments("换分区保留说明", unchanged,
                        patch(p -> p.setSection(SectionType.WEARABLE)), "USER_EDITED", 0, ORIGINAL_NOTE, "TOP"),
                arguments("改人群", unchanged,
                        patch(p -> p.setAudience(List.of(ItemAudience.ADULT))), "USER_EDITED", 0, ORIGINAL_NOTE, "TOP"),
                arguments("只改数量和状态", unchanged,
                        patch(p -> {
                            p.setQuantity(4);
                            p.setState(PackingItemState.PACKED);
                        }), "AI", 1, ORIGINAL_NOTE, "TOP"),
                arguments("提交与原值相同的内容", unchanged,
                        patch(p -> {
                            p.setName("上衣");
                            p.setSection(SectionType.IN_LUGGAGE);
                            p.setAudience(List.of(ItemAudience.CHILD, ItemAudience.ADULT));
                            p.setRecommendationNote(ORIGINAL_NOTE);
                            p.setCategory(ItemCategory.TOP);
                        }), "AI", 1, ORIGINAL_NOTE, "TOP"),
                arguments("名称只多了首尾空格", unchanged,
                        patch(p -> p.setName(" 上衣 ")), "AI", 1, ORIGINAL_NOTE, "TOP"),
                arguments("原本没有说明时提交空说明", (Consumer<PackingItem>) item -> item.setRecommendationNote(null),
                        patch(p -> p.setRecommendationNote("")), "AI", 1, "", "TOP"),
                arguments("只改类别保留说明与引用", unchanged,
                        patch(p -> p.setCategory(ItemCategory.UMBRELLA)), "USER_EDITED", 1, ORIGINAL_NOTE, "UMBRELLA"),
                arguments("只改数量时保留词表外的旧类别", (Consumer<PackingItem>) item -> item.setCategory("FUTURE_CATEGORY"),
                        patch(p -> p.setQuantity(4)), "AI", 1, ORIGINAL_NOTE, "FUTURE_CATEGORY"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("editRules")
    void appliesTheEditRule(String scenario, Consumer<PackingItem> given, PatchPackingItemDTO patch,
                            String origin, int citations, String note, String category) {
        given.accept(item);

        PackingItemVO saved = service.editItem(1L, 1L, 2L, patch);

        assertEquals(origin, item.getOrigin());
        assertEquals(citations, item.getCitations().size());
        assertEquals(note, saved.getRecommendationNote());
        assertEquals(category, saved.getCategory());
        if (patch.getQuantity() != null) {
            assertEquals(patch.getQuantity(), item.getQuantity());
        }
        if (patch.getState() != null) {
            assertEquals(patch.getState().name(), item.getState());
        }
        if (patch.getSection() != null) {
            assertEquals(patch.getSection().name(), item.getSection());
        }
        verify(itemMapper).updateById(any(PackingItem.class));
    }

    @Test
    void updateWritesOnlyTheChangedColumns() {
        service.editItem(1L, 1L, 2L, patch(p -> {
            p.setState(PackingItemState.PACKED);
            p.setQuantity(3);
        }));

        ArgumentCaptor<PackingItem> written = ArgumentCaptor.forClass(PackingItem.class);
        verify(itemMapper).updateById(written.capture());
        PackingItem expected = new PackingItem();
        expected.setId(2L);
        expected.setState("PACKED");
        assertEquals(expected, written.getValue());
    }

    @Test
    void batchChecksPlanOwnershipOnce() {
        ApplyChangesDTO dto = new ApplyChangesDTO();
        dto.setEdits(List.of(edit(2L, patch(p -> p.setQuantity(4))), edit(2L, patch(p -> p.setQuantity(5)))));
        dto.setAdds(List.of(add("雨伞", List.of(ItemAudience.ALL)), add("拖鞋", List.of(ItemAudience.ALL))));
        PackingPlanMapper planMapper = (PackingPlanMapper) ReflectionTestUtils.getField(service, "baseMapper");

        service.applyChanges(1L, 1L, dto);

        verify(planMapper, times(2)).selectById(1L);
        ArgumentCaptor<PackingItem> inserted = ArgumentCaptor.forClass(PackingItem.class);
        verify(itemMapper, times(2)).insert(inserted.capture());
        assertEquals(List.of(0, 1), inserted.getAllValues().stream().map(PackingItem::getSortOrder).toList());
    }

    @Test
    void normalizesCombinationsAndRejectsMissingOrUnknownGroups() {
        assertEquals(List.of("ALL"), ItemAudience.normalize(List.of(ItemAudience.CHILD, ItemAudience.ADULT), 2, 1, 0, 0));
        assertEquals(List.of("ALL"), ItemAudience.normalize(List.of(ItemAudience.ALL), 2, 1, 0, 0));
        assertEquals(List.of("ADULT", "ELDERLY"),
                ItemAudience.normalize(List.of(ItemAudience.ELDERLY, ItemAudience.ADULT), 2, 1, 0, 1));
        assertEquals(List.of("CHILD", "INFANT"),
                ItemAudience.normalize(List.of(ItemAudience.INFANT, ItemAudience.CHILD), 2, 1, 1, 1));
        assertEquals(List.of("ADULT"), ItemAudience.normalize(List.of(ItemAudience.ADULT, ItemAudience.ADULT), 2, 1, 0, 0));
        for (List<ItemAudience> invalid : List.of(List.of(ItemAudience.ELDERLY), List.of(ItemAudience.INFANT),
                List.of(ItemAudience.ALL, ItemAudience.ADULT), List.<ItemAudience>of())) {
            assertThrows(IllegalArgumentException.class, () -> ItemAudience.normalize(invalid, 2, 1, 0, 0), invalid.toString());
        }
        assertThrows(IllegalArgumentException.class, () -> ItemAudience.normalize(null, 2, 1, 0, 0));
    }

    @Test
    void invalidAudienceIsRejectedBeforeUpdatingItem() {
        PatchPackingItemDTO patch = patch(p -> p.setAudience(List.of(ItemAudience.ELDERLY)));
        assertThrows(BusinessException.class, () -> service.editItem(1L, 1L, 2L, patch));
        assertEquals(List.of("ALL"), item.getAudience());
        verify(itemMapper, never()).updateById(any(PackingItem.class));
    }

    @Test
    void blankNameIsRejectedBeforeUpdatingItem() {
        PatchPackingItemDTO patch = patch(p -> p.setName("   "));
        assertThrows(BusinessException.class, () -> service.editItem(1L, 1L, 2L, patch));
        assertEquals("上衣", item.getName());
        verify(itemMapper, never()).updateById(any(PackingItem.class));
    }

    @Test
    void readsRecommendationNoteAndSavedAudience() {
        assertEquals(ORIGINAL_NOTE, PackingItemVO.from(item).getRecommendationNote());
        assertEquals(List.of("ALL"), PackingItemVO.from(item).getAudience());
    }

    @Test
    void addPersistsUnifiedNoteAndCanonicalAudience() {
        AddPackingItemDTO dto = new AddPackingItemDTO();
        dto.setName(" 充电器 ");
        dto.setSection(SectionType.IN_LUGGAGE);
        dto.setQuantity(1);
        dto.setAudience(List.of(ItemAudience.CHILD, ItemAudience.ADULT));
        dto.setRecommendationNote("全组共享，需确认接口兼容");
        PackingItemVO result = service.addItem(1L, 1L, dto);
        assertEquals("充电器", result.getName());
        assertEquals("OTHER", result.getCategory());
        assertEquals(List.of("ALL"), result.getAudience());
        assertEquals(dto.getRecommendationNote(), result.getRecommendationNote());
        dto.setCategory(ItemCategory.CHARGER);
        assertEquals("CHARGER", service.addItem(1L, 1L, dto).getCategory());
        dto.setAudience(List.of(ItemAudience.ELDERLY));
        assertThrows(BusinessException.class, () -> service.addItem(1L, 1L, dto));
    }

    @Test
    void batchAppliesEditsThenAddsWithTheSingleItemRules() {
        ApplyChangesDTO dto = new ApplyChangesDTO();
        dto.setEdits(List.of(edit(2L, patch(p -> p.setSection(SectionType.ESSENTIAL_CARRY)))));
        dto.setAdds(List.of(add("雨伞", List.of(ItemAudience.ALL))));

        PackingPlanVO result = service.applyChanges(1L, 1L, dto);

        assertEquals("1", result.getId());
        assertEquals("ESSENTIAL_CARRY", item.getSection());
        assertEquals("USER_EDITED", item.getOrigin());
        assertEquals(0, item.getCitations().size());
        ArgumentCaptor<PackingItem> inserted = ArgumentCaptor.forClass(PackingItem.class);
        InOrder order = inOrder(itemMapper);
        order.verify(itemMapper).updateById(any(PackingItem.class));
        order.verify(itemMapper).insert(inserted.capture());
        assertEquals("USER", inserted.getValue().getOrigin());
        assertEquals("雨伞", inserted.getValue().getName());
    }

    @Test
    void batchStopsAtTheFirstInvalidChangeSoTheTransactionRollsBack() throws Exception {
        ApplyChangesDTO dto = new ApplyChangesDTO();
        dto.setEdits(List.of(edit(2L, patch(p -> p.setAudience(List.of(ItemAudience.ELDERLY))))));
        dto.setAdds(List.of(add("雨伞", List.of(ItemAudience.ALL))));

        assertThrows(BusinessException.class, () -> service.applyChanges(1L, 1L, dto));

        verify(itemMapper, never()).updateById(any(PackingItem.class));
        verify(itemMapper, never()).insert(any(PackingItem.class));
        // 已写入的条目靠事务回滚撤销, 单元测试没有数据库, 只能锁住注解本身
        Transactional transactional = PackingPlanServiceImpl.class
                .getMethod("applyChanges", Long.class, Long.class, ApplyChangesDTO.class).getAnnotation(Transactional.class);
        assertArrayEquals(new Class<?>[] {Exception.class}, transactional.rollbackFor());
    }

    @Test
    void batchRejectsEmptyOversizedAndForeignPlans() {
        assertThrows(BusinessException.class, () -> service.applyChanges(1L, 1L, new ApplyChangesDTO()));
        ApplyChangesDTO oversized = new ApplyChangesDTO();
        oversized.setAdds(Collections.nCopies(11, add("雨伞", List.of(ItemAudience.ALL))));
        oversized.setEdits(Collections.nCopies(10, edit(2L, patch(p -> p.setQuantity(1)))));
        assertThrows(BusinessException.class, () -> service.applyChanges(1L, 1L, oversized));
        ApplyChangesDTO single = new ApplyChangesDTO();
        single.setAdds(List.of(add("雨伞", List.of(ItemAudience.ALL))));
        BusinessException foreign = assertThrows(BusinessException.class, () -> service.applyChanges(2L, 1L, single));
        assertEquals(ErrorCodeEnum.RESOURCE_NOT_FOUND, foreign.getErrorCode());
        verify(itemMapper, never()).insert(any(PackingItem.class));
    }

    /**
     * 构造新增请求
     */
    private static AddPackingItemDTO add(String name, List<ItemAudience> audience) {
        AddPackingItemDTO dto = new AddPackingItemDTO();
        dto.setName(name);
        dto.setSection(SectionType.IN_LUGGAGE);
        dto.setQuantity(1);
        dto.setAudience(audience);
        return dto;
    }

    /**
     * 构造批量中的单条修改
     */
    private static PackingItemEditDTO edit(Long itemId, PatchPackingItemDTO patch) {
        PackingItemEditDTO dto = new PackingItemEditDTO();
        dto.setItemId(itemId);
        dto.setEdit(patch);
        return dto;
    }

    /**
     * 构造部分更新请求
     */
    private static PatchPackingItemDTO patch(Consumer<PatchPackingItemDTO> fields) {
        PatchPackingItemDTO patch = new PatchPackingItemDTO();
        fields.accept(patch);
        return patch;
    }
}
