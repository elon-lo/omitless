package com.yu.omitless.city.domain.vo;

import lombok.Data;

import java.io.Serializable;

/**
 * 城市选择项, 坐标由服务端查库使用
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class GeoCityVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 行政区划代码
     */
    private String code;

    /**
     * 中文名称
     */
    private String name;

    /**
     * 和风城市标识
     */
    private String locationId;

    /**
     * 省级名称
     */
    private String provinceName;

    /**
     * 地级名称
     */
    private String prefectureName;
}
