package com.yu.omitless.assistant.domain.vo;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 清单助手的回复
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class AssistantReplyVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 助手的文字回复
     */
    private String reply;

    /**
     * 本轮采纳的修改提议, 按工具调用顺序
     */
    private List<AssistantProposalVO> proposals;
}
