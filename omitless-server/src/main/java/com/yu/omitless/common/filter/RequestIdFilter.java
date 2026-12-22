package com.yu.omitless.common.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 把请求 ID 放进日志 MDC, 每条请求日志都带上它
 *
 * @author elonlo
 * @since 0.1.0
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    /**
     * 前端生成的请求 ID 请求头, 响应也带回同一个值
     */
    public static final String HEADER_REQUEST_ID = "X-Request-Id";

    /**
     * MDC 中请求 ID 的键, 输出格式见 application.yml 的 logging.pattern.console
     */
    public static final String MDC_REQUEST_ID = "requestId";

    /**
     * 请求头缺失或不是 UUID 时由服务端生成一个, 请求结束后清掉
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        String requestId = resolve(request.getHeader(HEADER_REQUEST_ID));
        MDC.put(MDC_REQUEST_ID, requestId);
        response.setHeader(HEADER_REQUEST_ID, requestId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_REQUEST_ID);
        }
    }

    /**
     * 只接受 UUID, 免得任意请求头内容原样写进日志
     */
    private String resolve(String header) {
        if (header != null) {
            try {
                return UUID.fromString(header.trim()).toString();
            } catch (IllegalArgumentException ignored) {
                // 按缺失处理
            }
        }
        return UUID.randomUUID().toString();
    }
}
