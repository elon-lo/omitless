package com.yu.omitless.generation.agent;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.Closeable;
import java.io.IOException;

/**
 * Agent SSE 事件回调
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface AgentSseListener {

    /**
     * Agent 返回 200 后、读取事件前回调; 阻塞读取不响应线程中断, 取消时须关闭该响应流才能让读取立即结束,
     * Agent 随之感知断开并停止生成
     *
     * @param response Agent 响应流
     */
    void onOpen(Closeable response);

    /**
     * 处理进度事件
     *
     * @param data 事件数据
     * @throws IOException 转发失败
     */
    void onProgress(JsonNode data) throws IOException;

    /**
     * 处理结果事件, 调用方在此完成落库后再向前端发送 result
     *
     * @param data 事件数据, plan 节点为推荐结果
     * @throws IOException 解析或转发失败
     */
    void onResult(JsonNode data) throws IOException;

    /**
     * 处理 Agent 返回的 error 事件
     *
     * @param data 事件数据, 携带 code 与 retryable
     * @throws IOException 转发失败
     */
    void onError(JsonNode data) throws IOException;
}
