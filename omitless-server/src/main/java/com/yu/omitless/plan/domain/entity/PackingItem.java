package com.yu.omitless.plan.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.yu.omitless.common.domain.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 清单项实体, 状态与来源按枚举名存储
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "packing_item", autoResultMap = true)
public class PackingItem extends BaseEntity {
    /**
     * 主键 ID, 雪花算法生成, 避免自增值暴露业务量
     */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 所属行李计划 ID, 关联 packing_plan 表
     */
    private Long planId;

    /**
     * 清单分区, 取值为 SectionType 枚举名
     */
    private String section;

    /**
     * 物品名称, 最长 80 字
     */
    private String name;

    /**
     * 物品类别, 取值为 ItemCategory 枚举名
     */
    private String category;

    /**
     * 数量, 取值 1-99
     */
    private Integer quantity;

    /**
     * 推荐说明, 可为空
     */
    private String recommendationNote;

    /**
     * 适用人群 JSON 数组, 只含 ALL 或成人、儿童、婴儿、老人的 ItemAudience 枚举名组合
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> audience;

    /**
     * 清单项状态, 取值为 PackingItemState 枚举名, SKIPPED 表示跳过
     */
    private String state;

    /**
     * 清单项来源, 名称、人群、说明或分区变更后标记为 USER_EDITED
     */
    private String origin;

    /**
     * 引用的官方知识条目 JSON 数组, 无引用时为空数组
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private JsonNode citations;

    /**
     * 计划内展示顺序, 新增项排在末尾
     */
    private Integer sortOrder;
}
