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
import java.util.function.Supplier;

/**
 * 按客户端 IP 限制注册成功的次数
 *
 * @author elonlo
 * @since 0.1.0
 */
@Component
public class RegistrationLimiter {

    private static final Logger log = LoggerFactory.getLogger(RegistrationLimiter.class);

    /**
     * 同一 IP 在窗口内允许成功注册的账号数
     */
    private final int limit;

    /**
     * 注册计数的滑动窗口时长
     */
    private final Duration window;

    /**
     * 各 IP 的注册记录, 闲置超过一个窗口即淘汰, 并限制总条数, 防止大量来源 IP 撑大内存
     */
    private final Cache<String, SlidingWindow> registrations;

    public RegistrationLimiter(AuthProperties properties) {
        this.limit = properties.getRegisterLimit();
        this.window = Duration.ofMinutes(properties.getRegisterWindowMinutes());
        this.registrations = CacheBuilder.newBuilder().maximumSize(50_000).expireAfterAccess(window).build();
    }

    /**
     * 先占用一次计数再注册, 只有注册成功保留这次计数; 判断与占用在同一把锁内完成
     *
     * @param clientIp 客户端 IP
     * @param register 创建账号的过程
     * @return 注册结果
     */
    public <T> T attempt(String clientIp, Supplier<T> register) {
        SlidingWindow counter = registrations.asMap().computeIfAbsent(clientIp, ignored -> new SlidingWindow());
        if (!counter.tryAcquire(limit, window)) {
            log.warn("注册被限流 reason=TOO_MANY_REGISTRATIONS clientIp={}", clientIp);
            throw new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "注册过于频繁，请稍后再试");
        }
        boolean registered = false;
        try {
            T result = register.get();
            registered = true;
            return result;
        } finally {
            counter.release(registered);
        }
    }
}
