package com.yu.omitless.plan.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;

/**
 * 航司
 *
 * @author elonlo
 * @since 0.1.0
 */
@Getter
public enum Airline {

    /**
     * 中国国际航空
     */
    AIR_CHINA("CA", "中国国际航空"),

    /**
     * 中国东方航空
     */
    CHINA_EASTERN("MU", "中国东方航空"),

    /**
     * 中国南方航空
     */
    CHINA_SOUTHERN("CZ", "中国南方航空"),

    /**
     * 海南航空
     */
    HAINAN_AIRLINES("HU", "海南航空"),

    /**
     * 春秋航空
     */
    SPRING_AIRLINES("9C", "春秋航空"),

    /**
     * 四川航空
     */
    SICHUAN_AIRLINES("3U", "四川航空"),

    /**
     * 深圳航空
     */
    SHENZHEN_AIRLINES("ZH", "深圳航空"),

    /**
     * 厦门航空
     */
    XIAMEN_AIRLINES("MF", "厦门航空"),

    /**
     * 山东航空
     */
    SHANDONG_AIRLINES("SC", "山东航空");

    /**
     * 航司二字代码 (IATA 代码), 也是接口与数据库中的取值
     */
    @JsonValue
    private final String code;

    /**
     * 航司中文名称
     */
    private final String name;

    Airline(String code, String name) {
        this.code = code;
        this.name = name;
    }

    /**
     * 按航司代码或枚举名解析, 也是 JSON 反序列化入口, 未收录的取值抛出异常, 由全局异常处理返回 400
     */
    @JsonCreator
    public static Airline fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (Airline airline : values()) {
            if (airline.code.equalsIgnoreCase(code) || airline.name().equalsIgnoreCase(code)) {
                return airline;
            }
        }
        throw new IllegalArgumentException("unknown airline: " + code);
    }
}
