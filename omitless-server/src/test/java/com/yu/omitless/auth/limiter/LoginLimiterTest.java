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
 * 验证登录失败限流
 *
 * @author elonlo
 * @since 0.1.0
 */
class LoginLimiterTest {

    @Test
    void locksTheUsernameAfterTheConfiguredFailures() {
        LoginLimiter limiter = limiter(2);

        assertThrows(BusinessException.class, () -> limiter.attempt("Tester", this::wrongPassword));
        assertThrows(BusinessException.class, () -> limiter.attempt(" tester ", this::wrongPassword));

        AtomicInteger checked = new AtomicInteger();
        BusinessException error = assertThrows(BusinessException.class,
                () -> limiter.attempt("TESTER", checked::incrementAndGet));
        assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, error.getErrorCode());
        assertEquals(0, checked.get());
        assertEquals("ok", limiter.attempt("other", () -> "ok"));
    }

    @Test
    void defaultsAllowFiveFailures() {
        LoginLimiter limiter = new LoginLimiter(new AuthProperties());
        for (int i = 0; i < 5; i++) {
            BusinessException error = assertThrows(BusinessException.class,
                    () -> limiter.attempt("tester", this::wrongPassword));
            assertEquals(ErrorCodeEnum.USER_UNAUTHORIZED, error.getErrorCode());
        }
        BusinessException error = assertThrows(BusinessException.class, () -> limiter.attempt("tester", () -> "ok"));
        assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, error.getErrorCode());
    }

    @Test
    void successAndOtherErrorsDoNotCount() {
        LoginLimiter limiter = limiter(1);

        assertEquals("ok", limiter.attempt("tester", () -> "ok"));
        assertThrows(BusinessException.class, () -> limiter.attempt("tester", () -> {
            throw new BusinessException(ErrorCodeEnum.USER_FORBIDDEN, "该账号已停用");
        }));
        assertThrows(BusinessException.class, () -> limiter.attempt("tester", () -> {
            throw new BusinessException(ErrorCodeEnum.RESOURCE_NOT_FOUND, "该用户名还没有注册");
        }));
        assertThrows(IllegalStateException.class, () -> limiter.attempt("tester", () -> {
            throw new IllegalStateException("database down");
        }));

        assertEquals("ok", limiter.attempt("tester", () -> "ok"));
    }

    @Test
    void concurrentAttemptCannotPassWhileTheLastAllowedOneIsCheckingThePassword() throws Exception {
        LoginLimiter limiter = limiter(1);
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> {
            try {
                limiter.attempt("tester", () -> {
                    checking.countDown();
                    await(finish);
                    return wrongPassword();
                });
            } catch (BusinessException ignored) {
                // 第一次请求按凭证错误结束
            }
        });
        try {
            assertTrue(checking.await(5, TimeUnit.SECONDS));

            AtomicInteger checked = new AtomicInteger();
            BusinessException error = assertThrows(BusinessException.class,
                    () -> limiter.attempt("tester", checked::incrementAndGet));

            assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, error.getErrorCode());
            assertEquals(0, checked.get());
        } finally {
            finish.countDown();
            first.get(5, TimeUnit.SECONDS);
        }
    }

    private LoginLimiter limiter(int limit) {
        AuthProperties properties = new AuthProperties();
        properties.setLoginFailureLimit(limit);
        return new LoginLimiter(properties);
    }

    /**
     * 模拟凭证错误的登录
     */
    private String wrongPassword() {
        throw new BusinessException(ErrorCodeEnum.USER_UNAUTHORIZED, "密码错误，请重新输入");
    }

    private void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }
}
