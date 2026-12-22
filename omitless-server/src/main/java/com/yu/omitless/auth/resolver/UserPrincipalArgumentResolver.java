package com.yu.omitless.auth.resolver;

import com.yu.omitless.auth.filter.JwtAuthenticationFilter;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.model.UserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * 登录用户参数解析器
 *
 * @author elonlo
 * @since 0.1.0
 */
@Component
public class UserPrincipalArgumentResolver implements HandlerMethodArgumentResolver {

    /**
     * 只解析 UserPrincipal 类型参数
     */
    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return UserPrincipal.class.isAssignableFrom(parameter.getParameterType());
    }

    /**
     * 获取当前登录用户, 未登录时抛出异常
     */
    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer, NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        UserPrincipal principal = request == null ? null : (UserPrincipal) request.getAttribute(JwtAuthenticationFilter.PRINCIPAL_ATTRIBUTE);
        if (principal == null) {
            throw new BusinessException(ErrorCodeEnum.USER_UNAUTHORIZED, "请先登录");
        }
        return principal;
    }
}
