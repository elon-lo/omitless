package com.yu.omitless.generation.agent;

import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;

import java.io.IOException;

/**
 * Python Agent 流式调用接口
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface AgentClient {

    /**
     * 发起流式推荐请求, 事件通过回调分发, 读到流结束才返回; 取消方式见 AgentSseListener.onOpen
     *
     * @param request 已校验的 Agent 请求
     * @param listener SSE 事件回调
     * @throws IOException 连接失败、Agent 返回非 200、协议错误或回调失败
     * @throws InterruptedException 等待响应头时线程被中断
     */
    void stream(AgentRequestDTO request, AgentSseListener listener) throws IOException, InterruptedException;
}
