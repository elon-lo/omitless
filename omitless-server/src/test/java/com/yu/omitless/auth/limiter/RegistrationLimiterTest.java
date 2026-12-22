package com.yu.omitless.auth.limiter;

import com.yu.omitless.auth.properties.AuthProperties;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证注册限流
 *
 * @author elonlo
 * @since 0.1.0
 */
class RegistrationLimiterTest {

    @Test
    void rejectsAnIpAfterTheConfiguredRegistrations() {
        RegistrationLimiter limiter = limiter(2);
        limiter.attempt("203.0.113.9", () -> "first");
        limiter.attempt("203.0.113.9", () -> "second");

        AtomicInteger created = new AtomicInteger();
        BusinessException error = assertThrows(BusinessException.class,
                () -> limiter.attempt("203.0.113.9", created::incrementAndGet));

        assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, error.getErrorCode());
        assertEquals(0, created.get());
        assertEquals("ok", limiter.attempt("198.51.100.4", () -> "ok"));
    }

    @Test
    void defaultsAllowFiveRegistrationsPerIp() {
        RegistrationLimiter limiter = new RegistrationLimiter(new AuthProperties());
        for (int i = 0; i < 5; i++) {
            limiter.attempt("203.0.113.9", () -> "ok");
        }
        assertThrows(BusinessException.class, () -> limiter.attempt("203.0.113.9", () -> "ok"));
    }

    @Test
    void failedRegistrationsDoNotCount() {
        RegistrationLimiter limiter = limiter(1);
        for (int i = 0; i < 3; i++) {
            assertThrows(BusinessException.class, () -> limiter.attempt("203.0.113.9", () -> {
                throw new BusinessException(ErrorCodeEnum.BUSINESS_INVALID, "用户名已存在");
            }));
        }

        assertEquals("ok", limiter.attempt("203.0.113.9", () -> "ok"));
    }

    @Test
    void concurrentRegistrationCannotPassWhileTheLastAllowedOneIsRunning() throws Exception {
        RegistrationLimiter limiter = limiter(1);
        CountDownLatch registering = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> limiter.attempt("203.0.113.9", () -> {
            registering.countDown();
            await(finish);
            return "first";
        }));
        try {
            assertTrue(registering.await(5, TimeUnit.SECONDS));

            BusinessException error = assertThrows(BusinessException.class,
                    () -> limiter.attempt("203.0.113.9", () -> "second"));

            assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, error.getErrorCode());
        } finally {
            finish.countDown();
            assertEquals("first", first.get(5, TimeUnit.SECONDS));
        }
    }

    /**
     * 构造每个 IP 允许注册指定次数的限制器
     */
    private RegistrationLimiter limiter(int limit) {
        AuthProperties properties = new AuthProperties();
        properties.setRegisterLimit(limit);
        return new RegistrationLimiter(properties);
    }

    /**
     * 等待门闩放行, 超时视为测试失败
     */
    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }
}
