package com.yu.omitless.auth.controller;

import com.yu.omitless.auth.domain.dto.LoginDTO;
import com.yu.omitless.auth.domain.dto.RegisterDTO;
import com.yu.omitless.auth.domain.vo.UserVO;
import com.yu.omitless.auth.jwt.JwtTokenProvider;
import com.yu.omitless.auth.limiter.LoginLimiter;
import com.yu.omitless.auth.limiter.RegistrationLimiter;
import com.yu.omitless.auth.properties.JwtProperties;
import com.yu.omitless.auth.service.AuthService;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.common.result.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

/**
 * 认证控制器
 *
 * @author elonlo
 * @since 0.1.0
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    private final JwtTokenProvider tokenProvider;

    private final JwtProperties jwtProperties;

    private final LoginLimiter loginLimiter;

    private final RegistrationLimiter registrationLimiter;

    public AuthController(AuthService authService, JwtTokenProvider tokenProvider, JwtProperties jwtProperties,
                          LoginLimiter loginLimiter, RegistrationLimiter registrationLimiter) {
        this.authService = authService;
        this.tokenProvider = tokenProvider;
        this.jwtProperties = jwtProperties;
        this.loginLimiter = loginLimiter;
        this.registrationLimiter = registrationLimiter;
    }

    /**
     * 注册, 按客户端 IP 限制注册成功的次数; 成功后直接签发 JWT 写入 HttpOnly Cookie, 不用再登录一次
     */
    @PostMapping("/register")
    public Result<UserVO> register(@Valid @RequestBody RegisterDTO dto, HttpServletRequest request,
                                   HttpServletResponse response) {
        UserPrincipal principal = registrationLimiter.attempt(request.getRemoteAddr(), () -> authService.register(dto));
        setAuthCookie(response, tokenProvider.generate(principal), jwtProperties.getExpireMillis());
        return Result.success(UserVO.from(principal));
    }

    /**
     * 登录, 成功签发 JWT 写入 HttpOnly Cookie, 凭证错误时按用户名累计失败次数
     */
    @PostMapping("/login")
    public Result<UserVO> login(@Valid @RequestBody LoginDTO dto, HttpServletResponse response) {
        UserPrincipal principal = loginLimiter.attempt(dto.getUsername(), () -> authService.authenticate(dto));
        setAuthCookie(response, tokenProvider.generate(principal), jwtProperties.getExpireMillis());
        return Result.success(UserVO.from(principal));
    }

    /**
     * 退出登录并清除认证 Cookie
     */
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletResponse response) {
        setAuthCookie(response, "", 0);
        return Result.success(null);
    }

    /**
     * 查询当前登录用户, 供前端恢复登录状态
     */
    @GetMapping("/me")
    public Result<UserVO> getCurrentUser(UserPrincipal principal) {
        return Result.success(UserVO.from(authService.getCurrent(principal.getUserId())));
    }

    /**
     * 设置认证 Cookie 及有效期, 通过 HttpOnly 禁止前端脚本读取令牌
     */
    private void setAuthCookie(HttpServletResponse response, String value, long maxAgeMillis) {
        ResponseCookie cookie = ResponseCookie.from(jwtProperties.getCookieName(), value)
                .httpOnly(true)
                .secure(jwtProperties.isSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAgeMillis == 0 ? Duration.ZERO : Duration.ofMillis(maxAgeMillis))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
