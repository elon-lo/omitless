package com.yu.omitless.generation.config;

import com.yu.omitless.generation.properties.GenerationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 生成任务与 SSE 心跳的线程池配置
 *
 * @author elonlo
 * @since 0.1.0
 */
@Configuration
public class ThreadPoolConfig {

    /**
     * 生成任务执行线程池, 线程数取并发上限; 任务先拿名额再提交, 无界队列不会堆积
     */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService generationExecutor(GenerationProperties properties) {
        int threads = properties.getGlobalConcurrency();
        return new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
                namedThreadFactory("generation-worker"));
    }

    /**
     * SSE 心跳调度线程池
     */
    @Bean(destroyMethod = "shutdown")
    public ScheduledExecutorService sseHeartbeatExecutor() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(
                1,
                namedThreadFactory("sse-heartbeat"),
                new ThreadPoolExecutor.AbortPolicy()
        );
        // 及时移除已取消的心跳任务, 避免继续占用调度队列
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /**
     * 创建按前缀和递增序号命名线程的工厂
     */
    private static ThreadFactory namedThreadFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable);
            thread.setName(prefix + "-" + counter.getAndIncrement());
            return thread;
        };
    }
}
