package com.yu.omitless.assistant.service;

import com.yu.omitless.assistant.domain.dto.AssistantMessageDTO;
import com.yu.omitless.assistant.domain.vo.AssistantReplyVO;

/**
 * 清单助手服务
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface AssistantService {

    /**
     * 处理一条用户指令, 提议不写库, 用户确认后走批量应用接口
     *
     * @param userId 用户 ID
     * @param planId 计划 ID, 不存在或不是自己的按资源不存在处理
     * @param dto    用户消息、请求 ID 和会话 ID
     * @return 助手回复和本轮提议
     */
    AssistantReplyVO chat(Long userId, Long planId, AssistantMessageDTO dto);
}
