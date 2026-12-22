package com.yu.omitless.plan.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/**
 * 城市信息, 由编码、名称和和风城市标识组成
 *
 * @author elonlo
 *
 * @since 0.1.0
 */
@Data
public class CityInfoDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 城市行政区划代码
     */
    @NotBlank
    @Size(max = 16)
    private String code;

    /**
     * 城市显示名称
     */
    @NotBlank
    @Size(max = 64)
    private String name;

    /**
     * 和风城市标识, 服务端按它查库定位城市
     */
    @NotBlank
    @Size(max = 16)
    private String locationId;
}
