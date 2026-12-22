package com.yu.omitless.auth.properties;

import jakarta.validation.constraints.Min;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * 登录失败与注册频次限制配置
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@Component
@Validated
@ConfigurationProperties(prefix = AuthProperties.PREFIX)
public class AuthProperties {

    /**
     * 认证配置项的统一前缀
     */
    public static final String PREFIX = "omitless.auth";

    /**
     * 同一用户名在窗口内的登录失败上限, 达到后拒绝登录
     */
    @Min(1)
    private int loginFailureLimit = 5;

    /**
     * 登录失败计数的滑动窗口时长, 单位分钟
     */
    @Min(1)
    private int loginWindowMinutes = 10;

    /**
     * 同一客户端 IP 在窗口内允许成功注册的账号数, 达到后拒绝注册
     */
    @Min(1)
    private int registerLimit = 5;

    /**
     * 注册计数的滑动窗口时长, 单位分钟, 默认一天
     */
    @Min(1)
    private int registerWindowMinutes = 1440;
}
