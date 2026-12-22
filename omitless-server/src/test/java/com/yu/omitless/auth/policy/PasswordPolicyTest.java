package com.yu.omitless.auth.policy;

import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 验证注册密码策略
 *
 * @author elonlo
 * @since 0.1.0
 */
class PasswordPolicyTest {
    /**
     * 被测密码策略
     */
    private final PasswordPolicy policy = new PasswordPolicy();

    @ParameterizedTest
    @ValueSource(strings = {"pack-light-2026", "correcthorsebattery", "行李别漏带了2026", "Tr4vel!ng"})
    void acceptsPasswordsWithoutCompositionRules(String password) {
        assertDoesNotThrow(() -> policy.check("tester", password));
    }

    @ParameterizedTest
    @ValueSource(strings = {"password123", "PASSWORD123", "1qaz2wsx", "woaini1314", "11111111", "12121212",
            "abcdabcd", "12345678", "87654321", "abcdefgh"})
    void rejectsCommonRepeatedAndSequentialPasswords(String password) {
        assertEquals("这个密码太常见，容易被猜到，换一个吧", reject("tester", password).getUserTip());
    }

    @Test
    void rejectsPasswordsContainingTheUsernameIgnoringCase() {
        assertEquals("密码不能包含用户名", reject("Tester", "my-tester-2026").getUserTip());
    }

    @Test
    void countsTheLimitInUtf8BytesBecauseBcryptIgnoresTheRest() {
        // 24 个汉字是 72 字节, 再多一个就会被 BCrypt 截掉
        assertDoesNotThrow(() -> policy.check("tester", "行".repeat(23) + "李"));
        BusinessException error = reject("tester", "行".repeat(24) + "李");

        assertEquals(ErrorCodeEnum.USER_REQUEST_INVALID, error.getErrorCode());
        assertEquals("密码太长了，请缩短一些（一个汉字按 3 个字符计算）", error.getUserTip());
    }

    @Test
    void bundledWeakPasswordListMatchesTheSharedContract() throws IOException {
        try (InputStream bundled = PasswordPolicy.class.getResourceAsStream("/auth/weak-passwords.txt")) {
            assertEquals(Files.readString(contract(), StandardCharsets.UTF_8),
                    new String(bundled.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /**
     * 断言密码被拒绝并返回参数无效错误
     */
    private BusinessException reject(String username, String password) {
        BusinessException error = assertThrows(BusinessException.class, () -> policy.check(username, password));
        assertEquals(ErrorCodeEnum.USER_REQUEST_INVALID, error.getErrorCode());
        return error;
    }

    /**
     * 定位仓库根目录 contracts/ 下的弱密码名单, 兼容仓库根目录与模块目录
     */
    private Path contract() {
        Path fromRoot = Path.of("contracts", "weak-passwords.txt");
        return Files.exists(fromRoot) ? fromRoot : Path.of("..", "contracts", "weak-passwords.txt");
    }
}
