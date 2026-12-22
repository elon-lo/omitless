package com.yu.omitless.plan.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.model.PageResult;
import com.yu.omitless.plan.domain.dto.*;
import com.yu.omitless.plan.domain.dto.agent.AgentRecommendationDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import com.yu.omitless.plan.domain.dto.agent.GeneratedItemDTO;
import com.yu.omitless.plan.domain.entity.PackingItem;
import com.yu.omitless.plan.domain.entity.PackingPlan;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanSummaryVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.enums.*;
import com.yu.omitless.plan.mapper.PackingItemMapper;
import com.yu.omitless.plan.mapper.PackingPlanMapper;
import com.yu.omitless.plan.service.PackingPlanService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * 行李计划校验、保存、查询与清单项维护
 *
 * @author elonlo
 * @since 0.1.0
 */
@Service
public class PackingPlanServiceImpl extends ServiceImpl<PackingPlanMapper, PackingPlan> implements PackingPlanService {

    /**
     * 判断出发日期用的时区, 按北京时间自然日计算
     */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final PackingItemMapper itemMapper;
    private final ObjectMapper objectMapper;

    public PackingPlanServiceImpl(PackingItemMapper itemMapper, ObjectMapper objectMapper) {
        this.itemMapper = itemMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 校验出发日期, 以及出行人数与交通方式的跨字段约束, 枚举取值由反序列化校验, 同城判断在城市解析时按 locationId 完成
     */
    @Override
    public void validate(GeneratePlanDTO dto) {
        // 不用 @FutureOrPresent: 它按 JVM 默认时区取今天, 容器里是 UTC, 北京 0–8 点会放行昨天
        if (dto.getStartDate().isBefore(LocalDate.now(BUSINESS_ZONE))) {
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "出发日期不能早于今天");
        }
        int total = dto.getAdultCount() + dto.getChildCount() + dto.getInfantCount() + dto.getElderlyCount();
        if (total < 1 || total > 20 || dto.getAdultCount() + dto.getElderlyCount() < 1) {
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "出行人数须为 1–20 人，且至少有 1 位成人或老人");
        }
        // 航空出行的航司可不选, 未选时只适用民航统一规则
        if (dto.getTransportation() != Transportation.AIR && dto.getAirline() != null) {
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "非航空出行不能填写航司");
        }
        if (dto.getTransportation() != Transportation.AIR && dto.getBaggageMode() != null) {
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "非航空出行不能填写行李方式");
        }
    }

    /**
     * 保存 Agent 推荐结果, 保存前后都检查取消标记, 已取消则中止落库让事务回滚
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PackingPlanVO saveGenerated(Long userId, AgentRequestDTO request, AgentRecommendationDTO recommendation,
                                       BooleanSupplier cancelled) {
        // 保存前后各检查一次取消标记, 抛出异常让事务回滚, 已写入的计划与清单项不会残留
        if (cancelled.getAsBoolean()) {
            throw new IllegalStateException("generation cancelled");
        }
        if (recommendation == null) {
            throw new BusinessException(ErrorCodeEnum.BUSINESS_INVALID, "推荐结果为空");
        }
        PackingPlan plan = new PackingPlan();
        plan.setUserId(userId);
        plan.setDepartureLocationId(request.getDepartureCity().getLocationId());
        plan.setDepartureCityName(request.getDepartureCity().getName());
        plan.setDestinationLocationId(request.getDestinationCity().getLocationId());
        plan.setDestinationCityName(request.getDestinationCity().getName());
        plan.setTripPurpose(request.getTripPurpose().name());
        plan.setAdultCount(request.getAdultCount());
        plan.setChildCount(request.getChildCount());
        plan.setInfantCount(request.getInfantCount());
        plan.setElderlyCount(request.getElderlyCount());
        plan.setAccommodation(request.getAccommodation() == null ? null : request.getAccommodation().name());
        plan.setActivityTags(json(request.getActivityTags()));
        plan.setSpecialNeeds(json(request.getSpecialNeeds()));
        plan.setNote(request.getNote());
        plan.setStartDate(request.getStartDate());
        plan.setTravelDays(request.getTravelDays());
        plan.setTransportation(request.getTransportation().name());
        plan.setAirline(request.getAirline() == null ? null : request.getAirline().getCode());
        plan.setBaggageMode(request.getBaggageMode() == null ? null : request.getBaggageMode().name());
        // 天气是对象快照, 没有天气数据时存 NULL, 不用空数组冒充
        // Agent 显式传 null 时 Jackson 给的是 NullNode, 同样按没有天气处理
        JsonNode weather = recommendation.getWeather();
        plan.setWeather(weather == null || weather.isNull() ? null : weather);
        plan.setComplianceNotices(orEmpty(objectMapper.valueToTree(recommendation.getComplianceNotices())));
        plan.setPackingTips(orEmpty(recommendation.getPackingTips()));
        plan.setSources(orEmpty(recommendation.getSources()));
        plan.setDegradationCodes(orEmpty(recommendation.getDegradationCodes()));
        plan.setGenerationMeta(orObject(recommendation.getGenerationMeta()));
        baseMapper.insert(plan);
        List<PackingItem> items = new ArrayList<>();
        int order = 0;
        for (GeneratedItemDTO generated : recommendation.getItems() == null ? List.<GeneratedItemDTO>of() : recommendation.getItems()) {
            // 清单项逐条校验, 任一不合法即抛异常, 让整批插入随事务一起回滚
            if (generated == null || generated.getSection() == null
                || generated.getName() == null || generated.getName().isBlank()
                || generated.getQuantity() == null || generated.getQuantity() < 1 || generated.getQuantity() > 99
                || generated.getRecommendationNote() != null && generated.getRecommendationNote().length() > 600) {
                throw new BusinessException(ErrorCodeEnum.BUSINESS_INVALID, "推荐清单项无效");
            }
            PackingItem item = new PackingItem();
            item.setPlanId(plan.getId());
            item.setSection(generated.getSection().name());
            item.setName(generated.getName());
            item.setCategory(categoryOrOther(generated.getCategory()));
            item.setQuantity(generated.getQuantity());
            item.setRecommendationNote(generated.getRecommendationNote() == null ? "" : generated.getRecommendationNote().trim());
            item.setAudience(normalizeAudience(generated.getAudience(), plan));
            item.setState(PackingItemState.TO_PACK.name());
            item.setOrigin(PackingItemOrigin.AI.name());
            item.setCitations(orEmpty(generated.getCitations()));
            item.setSortOrder(order++);
            itemMapper.insert(item);
            items.add(item);
        }
        if (cancelled.getAsBoolean()) {
            throw new IllegalStateException("generation cancelled");
        }
        return PackingPlanVO.from(plan, items);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public PageResult<PackingPlanSummaryVO> page(Long userId, long pageNo, long pageSize) {
        Page<PackingPlan> page = new Page<>(pageNo, pageSize);
        // 列表只取摘要字段, 避免拉取天气与合规来源等大 JSONB 触发无谓的 TOAST 解压和反序列化
        var result = baseMapper.selectPage(page, new LambdaQueryWrapper<PackingPlan>()
            .select(
                PackingPlan::getId,
                PackingPlan::getDepartureCityName,
                PackingPlan::getDestinationCityName,
                PackingPlan::getStartDate,
                PackingPlan::getTravelDays,
                PackingPlan::getTransportation,
                PackingPlan::getAirline,
                PackingPlan::getCreateTime
            )
            .eq(PackingPlan::getUserId, userId)
            .orderByDesc(PackingPlan::getCreateTime)
            .orderByDesc(PackingPlan::getId));
        List<PackingPlanSummaryVO> summaries = result.getRecords().stream().map(PackingPlanSummaryVO::from).toList();
        if (!summaries.isEmpty()) {
            Map<Long, PackingPlanSummaryVO> byId = summaries.stream()
                .collect(Collectors.toMap(summary -> Long.valueOf(summary.getId()), summary -> summary));
            List<PackingItem> items = itemMapper.selectList(new LambdaQueryWrapper<PackingItem>()
                .select(PackingItem::getPlanId, PackingItem::getState)
                .in(PackingItem::getPlanId, byId.keySet()));
            for (PackingItem item : items) {
                PackingPlanSummaryVO summary = byId.get(item.getPlanId());
                summary.setTotalCount(summary.getTotalCount() + 1);
                if (PackingItemState.PACKED.name().equals(item.getState())) {
                    summary.setPackedCount(summary.getPackedCount() + 1);
                } else if (PackingItemState.SKIPPED.name().equals(item.getState())) {
                    summary.setSkippedCount(summary.getSkippedCount() + 1);
                }
            }
        }
        return new PageResult<>(summaries, result.getTotal(), pageNo, pageSize);
    }

    /**
     * 查询计划详情
     */
    @Override
    public PackingPlanVO get(Long userId, Long planId) {
        PackingPlan plan = ownedPlan(userId, planId);
        return PackingPlanVO.from(plan, itemMapper.selectList(new LambdaQueryWrapper<PackingItem>().eq(PackingItem::getPlanId, planId).orderByAsc(PackingItem::getSortOrder).orderByAsc(PackingItem::getId)));
    }

    /**
     * 新增用户来源的清单项, 排到清单末尾
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PackingItemVO addItem(Long userId, Long planId, AddPackingItemDTO dto) {
        return doAdd(ownedPlan(userId, planId), dto, itemCount(planId));
    }

    /**
     * 新增清单项
     */
    private PackingItemVO doAdd(PackingPlan plan, AddPackingItemDTO dto, int sortOrder) {
        PackingItem item = new PackingItem();
        item.setPlanId(plan.getId());
        item.setName(dto.getName().trim());
        item.setSection(dto.getSection().name());
        item.setCategory(categoryOrOther(dto.getCategory()));
        item.setQuantity(dto.getQuantity());
        item.setRecommendationNote(dto.getRecommendationNote() == null ? "" : dto.getRecommendationNote().trim());
        item.setAudience(normalizeAudience(dto.getAudience(), plan));
        item.setState(PackingItemState.TO_PACK.name());
        item.setOrigin(PackingItemOrigin.USER.name());
        item.setCitations(JsonNodeFactory.instance.arrayNode());
        item.setSortOrder(sortOrder);
        itemMapper.insert(item);
        return PackingItemVO.from(item);
    }

    /**
     * 计划当前的清单项条数
     */
    private int itemCount(Long planId) {
        return itemMapper.selectCount(new LambdaQueryWrapper<PackingItem>().eq(PackingItem::getPlanId, planId)).intValue();
    }

    /**
     * 部分更新清单项: 名称、说明、分区、人群任一变化都清空引用并标记 USER_EDITED, 改名同时清空旧说明;
     * 只改数量或状态时保留来源与引用, 单改类别只标记 USER_EDITED
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PackingItemVO editItem(Long userId, Long planId, Long itemId, PatchPackingItemDTO dto) {
        return doEdit(ownedPlan(userId, planId), itemId, dto);
    }

    /**
     * 部分更新清单项, 只回写改动的字段
     */
    private PackingItemVO doEdit(PackingPlan plan, Long itemId, PatchPackingItemDTO dto) {
        PackingItem item = itemMapper.selectOne(new LambdaQueryWrapper<PackingItem>().eq(PackingItem::getId, itemId).eq(PackingItem::getPlanId, plan.getId()));
        if (item == null) {
            throw new BusinessException(ErrorCodeEnum.RESOURCE_NOT_FOUND, "清单项不存在");
        }
        // 人群先校验, 非法时在修改任何字段之前拒绝
        List<String> audience = dto.getAudience() == null ? null : normalizeAudience(dto.getAudience(), plan);
        boolean contentChanged = false;
        // 名称去首尾空格后再比较, 助手查重用的也是去空格的名称
        String name = dto.getName() == null ? null : dto.getName().trim();
        if (name != null && name.isEmpty()) {
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "物品名称不能为空");
        }
        PackingItem patch = new PackingItem();
        patch.setId(item.getId());
        if (name != null && !name.equals(item.getName())) {
            item.setName(name);
            patch.setName(name);
            item.setRecommendationNote("");
            patch.setRecommendationNote("");
            contentChanged = true;
        }
        if (dto.getSection() != null && !dto.getSection().name().equals(item.getSection())) {
            item.setSection(dto.getSection().name());
            patch.setSection(item.getSection());
            contentChanged = true;
        }
        if (audience != null && !audience.equals(item.getAudience())) {
            item.setAudience(audience);
            patch.setAudience(audience);
            contentChanged = true;
        }
        if (dto.getRecommendationNote() != null) {
            String note = dto.getRecommendationNote().trim();
            if (!note.equals(Objects.requireNonNullElse(item.getRecommendationNote(), ""))) {
                contentChanged = true;
            }
            if (!note.equals(item.getRecommendationNote())) {
                item.setRecommendationNote(note);
                patch.setRecommendationNote(note);
            }
        }
        if (contentChanged) {
            item.setOrigin(PackingItemOrigin.USER_EDITED.name());
            patch.setOrigin(item.getOrigin());
            item.setCitations(JsonNodeFactory.instance.arrayNode());
            patch.setCitations(item.getCitations());
        }
        if (dto.getQuantity() != null && !dto.getQuantity().equals(item.getQuantity())) {
            item.setQuantity(dto.getQuantity());
            patch.setQuantity(dto.getQuantity());
        }
        if (dto.getState() != null && !dto.getState().name().equals(item.getState())) {
            // 移除清单项也走这里, 通过切换为 SKIPPED 表达, 不做物理删除
            item.setState(dto.getState().name());
            patch.setState(item.getState());
        }
        if (dto.getCategory() != null && !dto.getCategory().name().equals(item.getCategory())) {
            item.setCategory(dto.getCategory().name());
            patch.setCategory(item.getCategory());
            item.setOrigin(PackingItemOrigin.USER_EDITED.name());
            patch.setOrigin(item.getOrigin());
        }
        itemMapper.updateById(patch);
        return PackingItemVO.from(item);
    }

    /**
     * 批量应用用户勾选的修改, 先改后增, 任一条抛出异常整批回滚
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PackingPlanVO applyChanges(Long userId, Long planId, ApplyChangesDTO dto) {
        int total = dto.getAdds().size() + dto.getEdits().size();
        if (total < 1 || total > ApplyChangesDTO.MAX_CHANGES) {
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "一次可应用 1 至 20 条修改");
        }
        PackingPlan plan = ownedPlan(userId, planId);
        for (PackingItemEditDTO change : dto.getEdits()) {
            doEdit(plan, change.getItemId(), change.getEdit());
        }
        int sortOrder = itemCount(planId);
        for (AddPackingItemDTO add : dto.getAdds()) {
            doAdd(plan, add, sortOrder++);
        }
        return get(userId, planId);
    }

    /**
     * 在保存边界校验人群, 防止模型或客户端写入任意文本
     */
    private List<String> normalizeAudience(List<ItemAudience> value, PackingPlan plan) {
        try {
            return ItemAudience.normalize(value, plan.getAdultCount(), plan.getChildCount(), plan.getInfantCount(),
                plan.getElderlyCount());
        } catch (IllegalArgumentException error) {
            throw new BusinessException(ErrorCodeEnum.BUSINESS_INVALID, "请选择本次出行中存在的适用人群");
        }
    }

    /**
     * 未指定类别时归为 OTHER
     */
    private String categoryOrOther(ItemCategory category) {
        return (category == null ? ItemCategory.OTHER : category).name();
    }

    /**
     * 校验计划归属, 统一按资源不存在处理以防止资源探测
     */
    private PackingPlan ownedPlan(Long userId, Long planId) {
        PackingPlan plan = baseMapper.selectById(planId);
        if (plan == null || !userId.equals(plan.getUserId())) {
            throw new BusinessException(ErrorCodeEnum.RESOURCE_NOT_FOUND, "行李计划不存在");
        }
        return plan;
    }

    /**
     * 将值转换为 JSON 节点, Java null 转为空数组
     */
    private JsonNode json(Object value) {
        return value == null ? JsonNodeFactory.instance.arrayNode() : objectMapper.valueToTree(value);
    }

    /**
     * 将 Java null 转为空 JSON 数组, 其他节点原样返回
     */
    private JsonNode orEmpty(JsonNode value) {
        return value == null ? JsonNodeFactory.instance.arrayNode() : value;
    }

    /**
     * 将 Java null 转为空 JSON 对象, 其他节点原样返回
     */
    private JsonNode orObject(JsonNode value) {
        return value == null ? JsonNodeFactory.instance.objectNode() : value;
    }

}
