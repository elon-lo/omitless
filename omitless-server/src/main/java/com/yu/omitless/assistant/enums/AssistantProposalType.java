package com.yu.omitless.assistant.enums;

/**
 * 清单助手提议类型
 *
 * @author elonlo
 * @since 0.1.0
 */
public enum AssistantProposalType {

    /**
     * 新增清单项
     */
    ADD,

    /**
     * 修改已有清单项, 不带某件物品就是把状态改成 SKIPPED
     */
    EDIT
}
