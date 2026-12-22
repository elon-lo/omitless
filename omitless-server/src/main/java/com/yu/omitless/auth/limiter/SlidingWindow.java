package com.yu.omitless.auth.limiter;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 时间滑动窗口计数器
 *
 * @author elonlo
 * @since 0.1.0
 */
public class SlidingWindow {

    /**
     * 按记录顺序保存的事件时间戳, 单位为毫秒
     */
    private final Deque<Long> timestamps = new ArrayDeque<>();

    /**
     * 已占用、尚未结束的事件数
     */
    private int pending;

    /**
     * 窗口内事件数加进行中的事件数未达上限时占用一个名额
     *
     * @return 是否占用成功
     */
    synchronized boolean tryAcquire(int limit, Duration window) {
        long cutoff = System.currentTimeMillis() - window.toMillis();
        while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
            timestamps.removeFirst();
        }
        if (timestamps.size() + pending >= limit) {
            return false;
        }
        pending++;
        return true;
    }

    /**
     * 归还占用的名额, counted 为 true 时按当前时间记一次事件
     */
    synchronized void release(boolean counted) {
        pending--;
        if (counted) {
            timestamps.addLast(System.currentTimeMillis());
        }
    }
}
