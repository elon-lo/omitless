package com.yu.omitless.common.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import lombok.Data;

import java.io.Serializable;
import java.time.OffsetDateTime;

/**
 * 实体公共字段, 包含逻辑删除标记与创建、更新时间
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public abstract class BaseEntity implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 逻辑删除标记, 0 未删除, 1 已删除
     */
    @TableLogic(value = "0", delval = "1")
    @TableField(fill = FieldFill.INSERT)
    private Integer deleted;

    /**
     * 创建时间, 插入时自动填充, 使用 UTC
     */
    @TableField(fill = FieldFill.INSERT)
    private OffsetDateTime createTime;

    /**
     * 更新时间, 插入与更新时自动填充, 使用 UTC
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private OffsetDateTime updateTime;
}
