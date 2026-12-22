package com.yu.omitless.auth.domain.dto;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证登录与注册的用户名格式一致, 以及登录不提前按密码最短长度拦截
 *
 * @author elonlo
 * @since 0.1.0
 */
class UsernameValidationTest {

    @ParameterizedTest
    @ValueSource(strings = {"test", "Tester_2026", "abcdefghijklmnopqrst", "  Tester_2026  "})
    void loginAndRegistrationAcceptTheSameUsernames(String username) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (Class<?> type : List.of(LoginDTO.class, RegisterDTO.class)) {
                assertTrue(validator.validateValue(type, "username", username).isEmpty(), type.getSimpleName());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"   ", "abc", "1tester", "test-er", "abcdefghijklmnopqrstu"})
    void loginAndRegistrationRejectTheSameUsernames(String username) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (Class<?> type : List.of(LoginDTO.class, RegisterDTO.class)) {
                assertFalse(validator.validateValue(type, "username", username).isEmpty(), type.getSimpleName());
            }
        }
    }

    @Test
    void loginAllowsShortNonEmptyPasswordSoUserExistenceCheckRunsFirst() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validateValue(LoginDTO.class, "password", "1").isEmpty());
            assertTrue(validator.validateValue(LoginDTO.class, "password", "123456").isEmpty());
            assertFalse(validator.validateValue(LoginDTO.class, "password", "").isEmpty());
            assertFalse(validator.validateValue(LoginDTO.class, "password", "   ").isEmpty());
            assertFalse(validator.validateValue(LoginDTO.class, "password", "a".repeat(257)).isEmpty());
        }
    }
}
