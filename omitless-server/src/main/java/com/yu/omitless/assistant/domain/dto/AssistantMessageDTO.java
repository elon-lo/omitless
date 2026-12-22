package com.yu.omitless.assistant.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.util.UUID;

/**
 * 发给清单助手的消息
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class AssistantMessageDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 用户指令
     */
    @NotBlank
    @Size(max = 200)
    private String message;

    /**
     * 请求 UUID, 前端每条消息新建一个
     */
    @NotNull
    private UUID requestId;

    /**
     * 会话 UUID, 前端每次打开助手面板新建一个, 记忆按它隔离
     */
    @NotNull
    private UUID conversationId;
}
