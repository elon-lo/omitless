package com.yu.omitless.auth.service.impl;

import com.yu.omitless.auth.domain.dto.LoginDTO;
import com.yu.omitless.auth.domain.entity.AppUser;
import com.yu.omitless.auth.mapper.AppUserMapper;
import com.yu.omitless.auth.policy.PasswordPolicy;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证登录时未注册、密码错误、账号停用分别提示
 *
 * @author elonlo
 * @since 0.1.0
 */
class AuthServiceImplTest {
    /**
     * 测试用密码哈希器, 强度调低加快测试
     */
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    /**
     * 用户表替身
     */
    private final AppUserMapper mapper = mock(AppUserMapper.class);

    @Test
    void unknownUsernameIsReportedAsNotRegisteredEvenWithShortOrOverlongPassword() {
        for (String password : new String[]{"123", "pack-light-2026", "行".repeat(25)}) {
            BusinessException error = assertThrows(BusinessException.class,
                    () -> service().authenticate(login(password)));

            assertEquals(ErrorCodeEnum.RESOURCE_NOT_FOUND, error.getErrorCode());
            assertEquals("该用户名还没有注册", error.getUserTip());
        }
    }

    @Test
    void passwordExceedingBcryptByteLimitDoesNotMatchTruncatedPrefix() {
        String maxBytesPassword = "行".repeat(24);
        AppUser boundaryUser = new AppUser();
        boundaryUser.setId(8L);
        boundaryUser.setUsername("tester");
        boundaryUser.setPasswordHash(encoder.encode(maxBytesPassword));
        boundaryUser.setEnabled(true);
        when(mapper.selectOne(any())).thenReturn(boundaryUser);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service().authenticate(login(maxBytesPassword + "多")));

        assertEquals(ErrorCodeEnum.USER_UNAUTHORIZED, error.getErrorCode());
        assertEquals("tester", service().authenticate(login(maxBytesPassword)).getUsername());
    }

    @Test
    void wrongPasswordIsReportedAsWrongPassword() {
        when(mapper.selectOne(any())).thenReturn(user(true));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service().authenticate(login("wrong-password")));

        assertEquals(ErrorCodeEnum.USER_UNAUTHORIZED, error.getErrorCode());
        assertEquals("密码错误，请重新输入", error.getUserTip());
        assertEquals("tester", service().authenticate(login("pack-light-2026")).getUsername());
    }

    @Test
    void disabledAccountIsRevealedOnlyAfterTheRightPassword() {
        when(mapper.selectOne(any())).thenReturn(user(false));

        BusinessException wrong = assertThrows(BusinessException.class,
                () -> service().authenticate(login("wrong-password")));
        BusinessException right = assertThrows(BusinessException.class,
                () -> service().authenticate(login("pack-light-2026")));

        assertEquals(ErrorCodeEnum.USER_UNAUTHORIZED, wrong.getErrorCode());
        assertEquals(ErrorCodeEnum.USER_FORBIDDEN, right.getErrorCode());
        assertEquals("该账号已停用", right.getUserTip());
    }

    private AuthServiceImpl service() {
        AuthServiceImpl service = new AuthServiceImpl(encoder, new PasswordPolicy());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        return service;
    }

    /**
     * 构造密码为 pack-light-2026 的用户
     */
    private AppUser user(boolean enabled) {
        AppUser user = new AppUser();
        user.setId(7L);
        user.setUsername("tester");
        user.setPasswordHash(encoder.encode("pack-light-2026"));
        user.setEnabled(enabled);
        return user;
    }

    private LoginDTO login(String password) {
        LoginDTO dto = new LoginDTO();
        dto.setUsername("tester");
        dto.setPassword(password);
        return dto;
    }
}
