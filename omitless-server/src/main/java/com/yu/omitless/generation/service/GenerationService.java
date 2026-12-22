package com.yu.omitless.generation.service;

import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 行李计划流式生成
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface GenerationService {

    /**
     * 检查并发与每日额度并登记尝试, 然后在后台调用 Agent, 通过 SSE 返回进度、结果或错误;
     * 额度不足时直接抛出业务异常, 不建立 SSE
     *
     * @param principal 当前用户
     * @param request 已校验的 Agent 请求
     * @return SSE 连接
     */
    SseEmitter generate(UserPrincipal principal, AgentRequestDTO request);
}
