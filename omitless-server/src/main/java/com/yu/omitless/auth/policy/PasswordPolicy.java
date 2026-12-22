package com.yu.omitless.auth.policy;

import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 注册密码策略
 *
 * @author elonlo
 * @since 0.1.0
 */
@Component
public class PasswordPolicy {

    /**
     * BCrypt 只计算前 72 个字节, 超出部分会被忽略, 按 UTF-8 字节而不是字符计数
     */
    public static final int MAX_BYTES = 72;

    /**
     * 重复片段的最大长度, 不超过这个长度的片段重复组成的密码视为弱密码
     */
    private static final int MAX_REPEAT_UNIT = 4;

    /**
     * 常见弱密码, 小写; 内容与仓库根目录 contracts/weak-passwords.txt 一致
     */
    private final Set<String> weakPasswords = load();

    /**
     * 检查注册密码, 不通过时抛出参数无效错误, 前端据此把提示显示在密码框下方
     *
     * @param username 用户名
     * @param password 明文密码
     */
    public void check(String username, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw invalid("密码太长了，请缩短一些（一个汉字按 3 个字符计算）");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (weakPasswords.contains(lower) || isRepeated(lower) || isSequential(lower)) {
            throw invalid("这个密码太常见，容易被猜到，换一个吧");
        }
        if (lower.contains(username.trim().toLowerCase(Locale.ROOT))) {
            throw invalid("密码不能包含用户名");
        }
    }

    /**
     * 是否由不超过 4 个字符的片段重复组成, 如 11111111、12121212、abcdabcd
     */
    private boolean isRepeated(String password) {
        for (int unit = 1; unit <= MAX_REPEAT_UNIT; unit++) {
            int i = unit;
            while (i < password.length() && password.charAt(i) == password.charAt(i - unit)) {
                i++;
            }
            if (i == password.length()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 是否整体为连续递增或递减的字符, 如 12345678、87654321、abcdefgh
     */
    private boolean isSequential(String password) {
        int step = password.charAt(1) - password.charAt(0);
        if (Math.abs(step) != 1) {
            return false;
        }
        for (int i = 2; i < password.length(); i++) {
            if (password.charAt(i) - password.charAt(i - 1) != step) {
                return false;
            }
        }
        return true;
    }

    private static BusinessException invalid(String tip) {
        return new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, tip);
    }

    /**
     * 读取弱密码名单, 跳过空行与 # 开头的说明
     */
    private static Set<String> load() {
        try (InputStream input = PasswordPolicy.class.getResourceAsStream("/auth/weak-passwords.txt")) {
            if (input == null) {
                throw new IllegalStateException("缺少弱密码名单 /auth/weak-passwords.txt");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).lines()
                .map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .collect(Collectors.toUnmodifiableSet());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
