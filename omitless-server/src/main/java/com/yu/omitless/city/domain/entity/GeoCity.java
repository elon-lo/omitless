package com.yu.omitless.city.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yu.omitless.common.domain.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 城市基础数据及天气查询坐标
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("geo_city")
public class GeoCity extends BaseEntity {

    /**
     * 城市主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 行政区划代码, 部分地区多条记录共用
     */
    private String adCode;

    /**
     * 和风城市标识
     */
    private String locationId;

    /**
     * 中文名称
     */
    private String nameZh;

    /**
     * 省级名称
     */
    private String provinceName;

    /**
     * 地级名称
     */
    private String prefectureName;

    /**
     * 纬度
     */
    private BigDecimal latitude;

    /**
     * 经度
     */
    private BigDecimal longitude;
}
