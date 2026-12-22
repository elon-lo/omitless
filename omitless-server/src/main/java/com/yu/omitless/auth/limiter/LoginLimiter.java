package com.yu.omitless.auth.limiter;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.yu.omitless.auth.properties.AuthProperties;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * 按用户名的登录失败限流器
 *
 * @author elonlo
 * @since 0.1.0
 */
@Component
public class LoginLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginLimiter.class);

    /**
     * 窗口内的登录失败上限
     */
    private final int limit;

    /**
     * 登录失败计数的滑动窗口时长
     */
    private final Duration window;

    /**
     * 各用户名的失败记录, 闲置超过一个窗口即淘汰, 并限制总条数, 防止随机用户名撑大内存
     */
    private final Cache<String, SlidingWindow> failures;

    public LoginLimiter(AuthProperties properties) {
        this.limit = properties.getLoginFailureLimit();
        this.window = Duration.ofMinutes(properties.getLoginWindowMinutes());
        this.failures = CacheBuilder.newBuilder().maximumSize(50_000).expireAfterAccess(window).build();
    }

    /**
     * 先占用一次计数再执行登录, 只有凭证错误保留这次计数; 判断与占用在同一把锁内完成
     *
     * @param username 登录用户名
     * @param login    校验凭证的登录过程
     * @return 登录结果
     */
    public <T> T attempt(String username, Supplier<T> login) {
        SlidingWindow counter = window(username);
        if (!counter.tryAcquire(limit, window)) {
            log.warn("登录被限流 reason=TOO_MANY_FAILURES username={}", mask(username));
            throw new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "登录失败次数过多，请稍后再试");
        }
        boolean failed = false;
        try {
            return login.get();
        } catch (BusinessException error) {
            // 计数回滚需要区分异常类型, 判断后原样重抛
            failed = error.getErrorCode() == ErrorCodeEnum.USER_UNAUTHORIZED;
            throw error;
        } finally {
            counter.release(failed);
        }
    }

    /**
     * 获取用户名的失败窗口, 与账号唯一约束一致忽略大小写和首尾空格
     */
    private SlidingWindow window(String username) {
        String key = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        return failures.asMap().computeIfAbsent(key, ignored -> new SlidingWindow());
    }

    /**
     * 用户名只留首尾各一个字符, 用户把密码误填进用户名框时不会原样进日志
     */
    private static String mask(String username) {
        String value = username == null ? "" : username.trim();
        return value.length() <= 2 ? "***" : value.charAt(0) + "***" + value.charAt(value.length() - 1);
    }
}
