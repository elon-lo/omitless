package com.yu.omitless.plan.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.yu.omitless.common.domain.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 行李计划实体
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "packing_plan", autoResultMap = true)
public class PackingPlan extends BaseEntity {

    /**
     * 主键 ID, 雪花算法生成, 避免自增值暴露业务量
     */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 所属用户 ID, 关联 app_user 表
     */
    private Long userId;

    /**
     * 出发城市的和风城市标识, 对应 geo_city.location_id, 回填不到的旧计划为空
     */
    private String departureLocationId;

    /**
     * 出发城市显示名称, 生成时固化
     */
    private String departureCityName;

    /**
     * 目的地城市的和风城市标识, 对应 geo_city.location_id, 回填不到的旧计划为空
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
     * 成人人数, 四类人数合计须为 1-20
     */
    private Integer adultCount;

    /**
     * 儿童人数, 四类人数合计须为 1-20
     */
    private Integer childCount;

    /**
     * 婴儿人数, 四类人数合计须为 1-20
     */
    private Integer infantCount;

    /**
     * 老人人数, 四类人数合计须为 1-20 且成人与老人合计至少 1
     */
    private Integer elderlyCount;

    /**
     * 住宿条件, 取值为 Accommodation 枚举名, 可为空
     */
    private String accommodation;

    /**
     * 活动标签 JSON 数组, 生成时按 ActivityTag 校验, 读取时原样返回
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode activityTags;

    /**
     * 特殊需求标签 JSON 数组, 生成时按 SpecialNeed 校验, 读取时原样返回
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode specialNeeds;

    /**
     * 用户补充说明, 生成入参原文
     */
    private String note;

    /**
     * 出发日期
     */
    private LocalDate startDate;

    /**
     * 行程天数, 取值 1-30
     */
    private Integer travelDays;

    /**
     * 交通方式, 取值为 Transportation 枚举名
     */
    private String transportation;

    /**
     * 航司代码 (IATA 代码, 如 CA, 9C, 3U), 仅航空出行时选填
     */
    private String airline;

    /**
     * 行李方式, 取值为 BaggageMode 枚举名, 仅航空出行时选填
     */
    private String baggageMode;

    /**
     * 生成时的目的地 WeatherContext v3 快照（逐日预报与预警）, 后续不更新, 没有天气数据时为空
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode weather;

    /**
     * 合规提示 JSON 数组, Agent 生成, 每条附官方引用
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode complianceNotices;

    /**
     * 打包建议 JSON 字符串数组, Agent 生成
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode packingTips;

    /**
     * 生成计划所依据的官方知识来源 JSON 数组, 由 Agent 随结果返回
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode sources;

    /**
     * 降级码 JSON 数组, 空数组表示无降级
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode degradationCodes;

    /**
     * 生成元数据 JSON 对象, 包含模型与耗时
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode generationMeta;
}
