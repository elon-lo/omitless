package com.yu.omitless.auth.config;

import com.yu.omitless.auth.resolver.UserPrincipalArgumentResolver;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Web MVC 配置, 注册当前登录用户的参数解析器
 *
 * @author elonlo
 * @since 0.1.0
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final UserPrincipalArgumentResolver resolver;

    public WebMvcConfig(UserPrincipalArgumentResolver resolver) {
        this.resolver = resolver;
    }

    /**
     * 注册解析器, 支持 Controller 通过参数获取当前登录用户
     */
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(resolver);
    }
}
