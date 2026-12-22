package com.yu.omitless.generation.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yu.omitless.common.domain.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.OffsetDateTime;

/**
 * 生成尝试记录, createTime 即开始时间
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("generation_attempt")
public class GenerationAttempt extends BaseEntity {

    /**
     * 主键 ID, 雪花算法生成, 避免自增值暴露业务量
     */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 发起用户
     */
    private Long userId;

    /**
     * 前端生成的请求 UUID, 数据库唯一
     */
    private String requestId;

    /**
     * 尝试状态, GenerationAttemptStatus 枚举名
     */
    private String status;

    /**
     * 失败原因, 成功或进行中为空
     */
    private String errorCode;

    /**
     * 成功时保存的计划 ID
     */
    private Long planId;

    /**
     * 结束时间, 进行中为空
     */
    private OffsetDateTime finishTime;
}
