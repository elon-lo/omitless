package com.yu.omitless.plan.domain.dto;

import com.yu.omitless.plan.enums.Accommodation;
import com.yu.omitless.plan.enums.ActivityTag;
import com.yu.omitless.plan.enums.Airline;
import com.yu.omitless.plan.enums.BaggageMode;
import com.yu.omitless.plan.enums.SpecialNeed;
import com.yu.omitless.plan.enums.Transportation;
import com.yu.omitless.plan.enums.TripPurpose;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 生成行李计划入参
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class GeneratePlanDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 出发城市, 须与目的地不同
     */
    @NotNull @Valid
    private CityInfoDTO departureCity;

    /**
     * 目的地城市
     */
    @NotNull @Valid
    private CityInfoDTO destinationCity;

    /**
     * 出行目的
     */
    @NotNull
    private TripPurpose tripPurpose;

    /**
     * 成人人数
     */
    @NotNull @Min(value = 0, message = "出行人数不能为负数") private Integer adultCount;

    /**
     * 儿童人数, 儿童指 2-14 周岁
     */
    @NotNull @Min(value = 0, message = "出行人数不能为负数") private Integer childCount;

    /**
     * 婴儿人数, 婴儿指未满 2 周岁
     */
    @NotNull @Min(value = 0, message = "出行人数不能为负数") private Integer infantCount;

    /**
     * 老人人数
     */
    @NotNull @Min(value = 0, message = "出行人数不能为负数") private Integer elderlyCount;

    /**
     * 出发日期, 不能早于北京时间今天
     */
    @NotNull
    private LocalDate startDate;

    /**
     * 行程天数
     */
    @NotNull @Min(value = 1, message = "出行天数须为 1–30 天") @Max(value = 30, message = "出行天数须为 1–30 天")
    private Integer travelDays;

    /**
     * 交通方式
     */
    @NotNull
    private Transportation transportation;

    /**
     * 航司, JSON 中为 IATA 代码 (如 CA, 9C, 3U), 航空出行选填, 为空表示未确定或未收录, 其他交通方式不得填写
     */
    private Airline airline;

    /**
     * 行李方式, 航空出行选填, 其他交通方式不得填写
     */
    private BaggageMode baggageMode;

    /**
     * 住宿条件, 选填
     */
    private Accommodation accommodation;

    /**
     * 活动标签
     */
    @Size(max = 4)
    private List<ActivityTag> activityTags = new ArrayList<>();

    /**
     * 特殊需求标签
     */
    @Size(max = 4)
    private List<SpecialNeed> specialNeeds = new ArrayList<>();

    /**
     * 用户补充说明
     */
    @Size(max = 200)
    private String note;
}
