package com.yu.omitless.auth.config;

import com.yu.omitless.auth.jwt.JwtSecretLoader;
import com.yu.omitless.auth.jwt.JwtTokenProvider;
import com.yu.omitless.auth.properties.JwtProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.file.Path;

/**
 * 安全与认证配置
 *
 * @author elonlo
 * @since 0.1.0
 */
@Configuration
public class SecurityConfig {

    /**
     * 配置基于 HS256 对称密钥的令牌签发与解析器, 未配置密钥时使用密钥文件中自动生成的密钥
     */
    @Bean
    public JwtTokenProvider jwtTokenProvider(JwtProperties properties) {
        String secret = JwtSecretLoader.load(properties.getSecret(), Path.of(properties.getSecretFile()));
        return new JwtTokenProvider(properties, secret);
    }

    /**
     * 配置 BCrypt 密码哈希与校验
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
