package com.yu.omitless.plan.domain.vo;

import com.yu.omitless.plan.domain.entity.PackingPlan;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 行李计划列表项出参
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class PackingPlanSummaryVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 计划 ID, 字符串形式
     */
    private String id;

    /**
     * 出发城市显示名称
     */
    private String departureCityName;

    /**
     * 当前清单总项数
     */
    private Integer totalCount = 0;

    /**
     * 已装好项数
     */
    private Integer packedCount = 0;

    /**
     * 已略过项数
     */
    private Integer skippedCount = 0;

    /**
     * 目的地城市显示名称
     */
    private String destinationCityName;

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
     * 航司代码 (IATA 代码), 非航空出行时为空
     */
    private String airline;

    /**
     * 创建时间, 使用 UTC
     */
    private OffsetDateTime createdAt;

    /**
     * 从计划实体构建列表摘要出参
     *
     * @param plan 计划实体
     * @return 列表摘要出参
     */
    public static PackingPlanSummaryVO from(PackingPlan plan) {
        if (plan == null) {
            return null;
        }
        PackingPlanSummaryVO vo = new PackingPlanSummaryVO();
        vo.setId(String.valueOf(plan.getId()));
        vo.setDepartureCityName(plan.getDepartureCityName());
        vo.setDestinationCityName(plan.getDestinationCityName());
        vo.setStartDate(plan.getStartDate());
        vo.setTravelDays(plan.getTravelDays());
        vo.setTransportation(plan.getTransportation());
        vo.setAirline(plan.getAirline());
        vo.setCreatedAt(plan.getCreateTime());
        return vo;
    }
}
