package com.yu.omitless.assistant.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yu.omitless.common.domain.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.OffsetDateTime;

/**
 * 清单助手对话记录, 一轮一行
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("assistant_turn")
public class AssistantTurn extends BaseEntity {

    /**
     * 主键ID
     */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 发起用户
     */
    private Long userId;

    /**
     * 所属计划
     */
    private Long planId;

    /**
     * 前端生成的请求 UUID, 数据库唯一
     */
    private String requestId;

    /**
     * 本轮状态, AssistantTurnStatus 枚举名
     */
    private String status;

    /**
     * 失败原因, 成功、超时或进行中为空
     */
    private String errorCode;

    /**
     * 采纳的提议数, 未成功时为空
     */
    private Integer proposalCount;

    /**
     * 工具调用次数, 未成功时为空
     */
    private Integer toolCallCount;

    /**
     * 被拒的工具调用次数, 未成功时为空
     */
    private Integer rejectedToolCallCount;

    /**
     * 输入 tokens 合计, 未成功时为空
     */
    private Integer inputTokens;

    /**
     * 输出 tokens 合计, 未成功时为空
     */
    private Integer outputTokens;

    /**
     * 模型调用耗时, 单位毫秒
     */
    private Long durationMs;

    /**
     * 结束时间, 进行中为空
     */
    private OffsetDateTime finishTime;
}
