package com.yu.omitless.generation.enums;

import lombok.Getter;

/**
 * 向浏览器发送的 SSE 事件类型
 *
 * @author elonlo
 * @since 0.1.0
 */
@Getter
public enum SseEvent {

    /**
     * 生成进度事件, 一次生成过程中可发送多次
     */
    PROGRESS("progress"),

    /**
     * 生成成功事件, 计划保存成功后发送并结束连接
     */
    RESULT("result"),

    /**
     * 生成失败事件, 发送后结束连接
     */
    ERROR("error");


    /**
     * SSE 协议 event: 行中的事件名
     */
    private final String wireName;

    SseEvent(String wireName) {
        this.wireName = wireName;
    }

}
