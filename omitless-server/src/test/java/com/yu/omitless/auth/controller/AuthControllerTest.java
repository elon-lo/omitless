package com.yu.omitless.auth.controller;

import com.yu.omitless.auth.domain.dto.LoginDTO;
import com.yu.omitless.auth.domain.dto.RegisterDTO;
import com.yu.omitless.auth.domain.vo.UserVO;
import com.yu.omitless.auth.jwt.JwtTokenProvider;
import com.yu.omitless.auth.limiter.LoginLimiter;
import com.yu.omitless.auth.limiter.RegistrationLimiter;
import com.yu.omitless.auth.properties.AuthProperties;
import com.yu.omitless.auth.properties.JwtProperties;
import com.yu.omitless.auth.service.AuthService;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.model.UserPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证认证接口
 *
 * @author elonlo
 * @since 0.1.0
 */
class AuthControllerTest {
    /**
     * 认证服务替身
     */
    private final AuthService authService = mock(AuthService.class);
    /**
     * 令牌签发替身
     */
    private final JwtTokenProvider tokenProvider = mock(JwtTokenProvider.class);
    /**
     * 登录失败限制替身
     */
    private final LoginLimiter loginLimiter = mock(LoginLimiter.class);
    /**
     * 被测认证控制器, 每个 IP 只允许注册 1 个账号
     */
    private final AuthController controller = new AuthController(authService, tokenProvider,
            new JwtProperties(), loginLimiter, new RegistrationLimiter(oneRegistrationPerIp()));

    @Test
    void registrationSignsInWithoutCountingAsALoginAttempt() {
        RegisterDTO dto = register();
        when(authService.register(dto)).thenReturn(new UserPrincipal(7L, "tester"));
        when(tokenProvider.generate(any())).thenReturn("token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        UserVO user = controller.register(dto, client("203.0.113.9"), response).getData();

        assertEquals("7", user.getId());
        assertEquals("tester", user.getUsername());
        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).startsWith("OMITLESS_JWT=token;"));
        verifyNoInteractions(loginLimiter);
    }

    @Test
    void loginReturnsUserIdAndUsernameAndSetsCookie() {
        LoginDTO dto = login();
        when(loginLimiter.attempt(eq("tester"), any()))
                .thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(authService.authenticate(dto)).thenReturn(new UserPrincipal(7L, "tester"));
        when(tokenProvider.generate(any())).thenReturn("token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        UserVO user = controller.login(dto, response).getData();

        assertEquals("7", user.getId());
        assertEquals("tester", user.getUsername());
        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).startsWith("OMITLESS_JWT=token;"));
    }

    @Test
    void registrationOverTheIpLimitIsRejectedBeforeCreatingTheAccount() {
        RegisterDTO dto = register();
        when(authService.register(dto)).thenReturn(new UserPrincipal(7L, "tester"));
        when(tokenProvider.generate(any())).thenReturn("token");
        controller.register(dto, client("203.0.113.9"), new MockHttpServletResponse());

        BusinessException error = assertThrows(BusinessException.class,
                () -> controller.register(dto, client("203.0.113.9"), new MockHttpServletResponse()));

        assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, error.getErrorCode());
        verify(authService, times(1)).register(dto);
        assertDoesNotThrow(() -> controller.register(dto, client("198.51.100.4"), new MockHttpServletResponse()));
    }

    @Test
    void passwordIsCheckedInsideTheLimiter() {
        LoginDTO dto = login();
        when(loginLimiter.attempt(eq("tester"), any()))
                .thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(1).get());
        when(authService.authenticate(dto)).thenThrow(new BusinessException(ErrorCodeEnum.USER_UNAUTHORIZED, "密码错误，请重新输入"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> controller.login(dto, mock(HttpServletResponse.class)));

        assertEquals(ErrorCodeEnum.USER_UNAUTHORIZED, error.getErrorCode());
        verify(loginLimiter).attempt(eq("tester"), any());
        verify(authService).authenticate(dto);
    }

    @Test
    void lockedUsernameIsRejectedBeforeCheckingThePassword() {
        LoginDTO dto = login();
        when(loginLimiter.attempt(eq("tester"), any()))
                .thenThrow(new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "请求过于频繁，请稍后重试"));

        assertThrows(BusinessException.class, () -> controller.login(dto, mock(HttpServletResponse.class)));

        verify(authService, never()).authenticate(dto);
    }

    @Test
    void currentUserReturnsIdAndUsername() {
        when(authService.getCurrent(7L)).thenReturn(new UserPrincipal(7L, "tester"));

        UserVO user = controller.getCurrentUser(new UserPrincipal(7L, "tester")).getData();

        assertEquals("7", user.getId());
        assertEquals("tester", user.getUsername());
    }

    /**
     * 构造登录请求体
     */
    private LoginDTO login() {
        LoginDTO dto = new LoginDTO();
        dto.setUsername("tester");
        dto.setPassword("wrong-password");
        return dto;
    }

    /**
     * 构造注册请求体
     */
    private RegisterDTO register() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername("tester");
        dto.setPassword("password123");
        return dto;
    }

    /**
     * 构造来自指定客户端 IP 的请求
     */
    private MockHttpServletRequest client(String ip) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(ip);
        return request;
    }

    /**
     * 每个 IP 只允许注册 1 个账号的限制配置
     */
    private static AuthProperties oneRegistrationPerIp() {
        AuthProperties properties = new AuthProperties();
        properties.setRegisterLimit(1);
        return properties;
    }
}
