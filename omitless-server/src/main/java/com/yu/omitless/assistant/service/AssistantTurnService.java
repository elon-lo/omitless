package com.yu.omitless.assistant.service;

import com.yu.omitless.assistant.domain.entity.AssistantTurn;

import java.util.UUID;

/**
 * 清单助手对话记录服务
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface AssistantTurnService {

    /**
     * 检查用户和全站当天额度, 通过后登记一轮进行中的对话
     *
     * @param userId    用户 ID
     * @param planId    计划 ID
     * @param requestId 请求 ID
     * @return 对话记录 ID
     */
    Long start(Long userId, Long planId, UUID requestId);

    /**
     * 记录本轮的结束状态和统计, 结束时间由服务填
     *
     * @param turn 带记录 ID 的结束信息, 只更新非空字段
     */
    void finish(AssistantTurn turn);
}
