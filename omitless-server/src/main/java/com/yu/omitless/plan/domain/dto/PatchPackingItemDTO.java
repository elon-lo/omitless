package com.yu.omitless.plan.domain.dto;

import com.yu.omitless.plan.enums.ItemAudience;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.enums.PackingItemState;
import com.yu.omitless.plan.enums.SectionType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 部分更新清单项入参, 只更新非空字段
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class PatchPackingItemDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 物品名称, 变更后来源切换为 USER_EDITED
     */
    @Size(max = 80)
    private String name;

    /**
     * 清单分区, 变更后来源切换为 USER_EDITED
     */
    private SectionType section;

    /**
     * 数量
     */
    @Min(1) @Max(99)
    private Integer quantity;

    /**
     * 推荐说明, 空字符串表示清空
     */
    @Size(max = 600)
    private String recommendationNote;

    /**
     * 适用人群, ALL 或本次出行人群的组合, null 保留原值
     */
    private List<ItemAudience> audience;

    /**
     * 清单项状态, SKIPPED 表示跳过
     */
    private PackingItemState state;

    /**
     * 物品类别, null 保留原值
     */
    private ItemCategory category;
}
