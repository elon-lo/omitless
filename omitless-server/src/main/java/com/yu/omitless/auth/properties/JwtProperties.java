package com.yu.omitless.auth.properties;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * JWT 签发、校验及认证 Cookie 配置
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@Component
@Validated
@ConfigurationProperties(prefix = JwtProperties.PREFIX)
public class JwtProperties {

    /**
     * JWT 配置项的统一前缀
     */
    public static final String PREFIX = "omitless.jwt";

    /**
     * 签名密钥字符串, 至少 32 字节, 从外部配置读取且无默认值; 留空时使用 secretFile 中的密钥
     */
    private String secret;

    /**
     * 未配置 secret 时保存自动生成密钥的文件, 首次启动生成, 之后每次读取; 相对路径按进程工作目录解析
     */
    @NotBlank
    private String secretFile;

    /**
     * 令牌有效期, 单位毫秒, 同时用于设置认证 Cookie 的有效期
     */
    private long expireMillis;

    /**
     * 令牌签发方标识, 校验时必须匹配
     */
    private String issuer;

    /**
     * 认证 Cookie 是否仅经 HTTPS 传输, 生产环境必须开启
     */
    private boolean secure;

    /**
     * 存放 JWT 的 Cookie 名称
     */
    private String cookieName = "OMITLESS_JWT";
}
