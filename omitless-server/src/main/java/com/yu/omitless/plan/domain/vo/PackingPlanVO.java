package com.yu.omitless.plan.domain.vo;

import com.fasterxml.jackson.databind.JsonNode;
import com.yu.omitless.plan.domain.entity.PackingItem;
import com.yu.omitless.plan.domain.entity.PackingPlan;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 行李计划详情
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class PackingPlanVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 计划 ID, 字符串形式
     */
    private String id;

    /**
     * 出发城市的和风城市标识, 回填不到的旧计划不返回该字段
     */
    private String departureLocationId;

    /**
     * 出发城市显示名称, 生成时固化
     */
    private String departureCityName;

    /**
     * 目的地城市的和风城市标识, 回填不到的旧计划不返回该字段
     */
    private String destinationLocationId;

    /**
     * 目的地城市显示名称, 生成时固化
     */
    private String destinationCityName;

    /**
     * 出行目的, 取值为 TripPurpose 枚举名
     */
    private String tripPurpose;

    /**
     * 成人人数
     */
    private Integer adultCount;

    /**
     * 儿童人数
     */
    private Integer childCount;

    /**
     * 婴儿人数
     */
    private Integer infantCount;

    /**
     * 老人人数
     */
    private Integer elderlyCount;

    /**
     * 住宿条件, 取值为 Accommodation 枚举名, 可为空
     */
    private String accommodation;

    /**
     * 活动标签 JSON 数组, 原样返回保存的取值
     */
    private JsonNode activityTags;

    /**
     * 特殊需求标签 JSON 数组, 原样返回保存的取值
     */
    private JsonNode specialNeeds;

    /**
     * 用户补充说明, 可为空
     */
    private String note;

    /**
     * 出发日期
     */
    private LocalDate startDate;

    /**
     * 行程天数
     */
    private Integer travelDays;

    /**
     * 交通方式, 取值为 Transportation 枚举名
     */
    private String transportation;

    /**
     * 航司代码 (IATA 代码), 非航空出行或未选择航司时为空
     */
    private String airline;

    /**
     * 行李方式, 取值为 BaggageMode 枚举名, 非航空出行或未选择时为空
     */
    private String baggageMode;

    /**
     * 生成时的目的地 WeatherContext v3 快照（逐日预报与预警）, 后续不更新, 没有天气数据时不返回该字段
     */
    private JsonNode weather;

    /**
     * 合规提示 JSON 数组, 每条附官方引用
     */
    private JsonNode complianceNotices;

    /**
     * 打包建议 JSON 字符串数组
     */
    private JsonNode packingTips;

    /**
     * 生成计划所依据的官方知识来源 JSON 数组
     */
    private JsonNode sources;

    /**
     * 降级码 JSON 数组, 空数组表示无降级
     */
    private JsonNode degradationCodes;

    /**
     * 生成元数据 JSON 对象, 包含模型与耗时
     */
    private JsonNode generationMeta;

    /**
     * 创建时间, 使用 UTC
     */
    private OffsetDateTime createdAt;

    /**
     * 最后更新时间, 使用 UTC
     */
    private OffsetDateTime updatedAt;

    /**
     * 计划下的全部清单项, 包含已跳过项
     */
    private List<PackingItemVO> items;

    /**
     * 从计划实体与清单项列表构建详情出参
     *
     * @param plan 计划实体
     * @param items 清单项实体列表
     * @return 计划详情出参
     */
    public static PackingPlanVO from(PackingPlan plan, List<PackingItem> items) {
        if (plan == null) {
            return null;
        }
        PackingPlanVO vo = new PackingPlanVO();
        vo.setId(String.valueOf(plan.getId()));
        vo.setDepartureLocationId(plan.getDepartureLocationId());
        vo.setDepartureCityName(plan.getDepartureCityName());
        vo.setDestinationLocationId(plan.getDestinationLocationId());
        vo.setDestinationCityName(plan.getDestinationCityName());
        vo.setTripPurpose(plan.getTripPurpose());
        vo.setAdultCount(plan.getAdultCount());
        vo.setChildCount(plan.getChildCount());
        vo.setInfantCount(plan.getInfantCount());
        vo.setElderlyCount(plan.getElderlyCount());
        vo.setAccommodation(plan.getAccommodation());
        vo.setActivityTags(plan.getActivityTags());
        vo.setSpecialNeeds(plan.getSpecialNeeds());
        vo.setNote(plan.getNote());
        vo.setStartDate(plan.getStartDate());
        vo.setTravelDays(plan.getTravelDays());
        vo.setTransportation(plan.getTransportation());
        vo.setAirline(plan.getAirline());
        vo.setBaggageMode(plan.getBaggageMode());
        vo.setWeather(plan.getWeather());
        vo.setComplianceNotices(plan.getComplianceNotices());
        vo.setPackingTips(plan.getPackingTips());
        vo.setSources(plan.getSources());
        vo.setDegradationCodes(plan.getDegradationCodes());
        vo.setGenerationMeta(plan.getGenerationMeta());
        vo.setCreatedAt(plan.getCreateTime());
        vo.setUpdatedAt(plan.getUpdateTime());
        vo.setItems(items == null ? List.of() : items.stream().map(PackingItemVO::from).toList());
        return vo;
    }
}
