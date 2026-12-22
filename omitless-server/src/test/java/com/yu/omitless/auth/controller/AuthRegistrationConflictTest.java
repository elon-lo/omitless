package com.yu.omitless.auth.controller;

import com.yu.omitless.auth.domain.entity.AppUser;
import com.yu.omitless.auth.jwt.JwtTokenProvider;
import com.yu.omitless.auth.limiter.LoginLimiter;
import com.yu.omitless.auth.limiter.RegistrationLimiter;
import com.yu.omitless.auth.mapper.AppUserMapper;
import com.yu.omitless.auth.policy.PasswordPolicy;
import com.yu.omitless.auth.properties.AuthProperties;
import com.yu.omitless.auth.properties.JwtProperties;
import com.yu.omitless.auth.service.impl.AuthServiceImpl;
import com.yu.omitless.common.handler.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证同名并发注册的冲突处理
 *
 * @author elonlo
 * @since 0.1.0
 */
class AuthRegistrationConflictTest {

    @Test
    void uniqueIndexConflictReturnsUsernameExists() throws Exception {
        // 查询时用户名还不存在, 插入时并发的另一次注册已先写入
        AppUserMapper mapper = mock(AppUserMapper.class);
        when(mapper.insert(any(AppUser.class))).thenThrow(new DuplicateKeyException("uk_app_user_username_lower"));
        AuthServiceImpl authService = new AuthServiceImpl(new BCryptPasswordEncoder(), new PasswordPolicy());
        ReflectionTestUtils.setField(authService, "baseMapper", mapper);
        AuthController controller = new AuthController(authService, mock(JwtTokenProvider.class),
                new JwtProperties(), mock(LoginLimiter.class), new RegistrationLimiter(new AuthProperties()));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tester\",\"password\":\"pack-light-2026\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("40001"))
                .andExpect(jsonPath("$.userTip").value("该用户名已被注册，换一个试试"));
    }
}
