package com.yu.omitless.auth.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.auth.jwt.JwtTokenProvider;
import com.yu.omitless.auth.properties.JwtProperties;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.common.result.Result;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * JWT 认证过滤器
 *
 * @author elonlo
 * @since 0.1.0
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /**
     * 未认证响应的媒体类型与编码
     */
    private static final String UNAUTHORIZED_CONTENT_TYPE = MediaType.APPLICATION_JSON_VALUE + ";charset=UTF-8";

    /**
     * 登录用户信息的请求属性键, 使用类名避免键冲突
     */
    public static final String PRINCIPAL_ATTRIBUTE = JwtAuthenticationFilter.class.getName() + ".principal";

    /**
     * 无需登录即可访问的路径
     */
    private static final Set<String> ANONYMOUS_PATHS = Set.of(
            "/api/auth/register",
            "/api/auth/login",
            "/api/auth/logout",
            "/api/cities",
            "/actuator/health");

    private final JwtTokenProvider tokenProvider;
    private final JwtProperties properties;
    private final ObjectMapper objectMapper;

    public JwtAuthenticationFilter(JwtTokenProvider tokenProvider, JwtProperties properties, ObjectMapper objectMapper) {
        this.tokenProvider = tokenProvider;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /**
     * 放行匿名路径, 其余路径校验令牌并保存登录用户信息
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        if (ANONYMOUS_PATHS.contains(request.getRequestURI())) {
            filterChain.doFilter(request, response);
            return;
        }
        String token = cookieValue(request, properties.getCookieName());
        if (null == token) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(UNAUTHORIZED_CONTENT_TYPE);
            response.getWriter().write(objectMapper.writeValueAsString(Result.fail(ErrorCodeEnum.USER_UNAUTHORIZED, "请先登录")));
            return;
        }
        try {
            // 解析时一并校验签名与有效期, 校验通过后才记录登录用户
            UserPrincipal principal = tokenProvider.parsePrincipal(token);
            request.setAttribute(PRINCIPAL_ATTRIBUTE, principal);
        } catch (RuntimeException error) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(UNAUTHORIZED_CONTENT_TYPE);
            response.getWriter().write(objectMapper.writeValueAsString(Result.fail(ErrorCodeEnum.USER_UNAUTHORIZED, "登录凭证无效或已过期")));
            return;
        }
        filterChain.doFilter(request, response);
    }

    /**
     * 按名称读取 Cookie 值, 不存在时返回 null
     */
    private String cookieValue(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (null == cookies) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
