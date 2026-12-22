package com.yu.omitless.plan.domain.dto;

import com.yu.omitless.plan.enums.ItemAudience;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.enums.SectionType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 手工新增清单项入参
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class AddPackingItemDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 物品名称
     */
    @NotBlank @Size(max = 80)
    private String name;

    /**
     * 清单分区
     */
    @NotNull
    private SectionType section;

    /**
     * 物品类别, 为空时按 OTHER 保存
     */
    private ItemCategory category;

    /**
     * 数量
     */
    @NotNull @Min(1) @Max(99)
    private Integer quantity;

    /**
     * 推荐说明, 包含数量依据与适用条件
     */
    @Size(max = 600)
    private String recommendationNote;

    /**
     * 适用人群, ALL 或本次出行人群的组合
     */
    @NotEmpty
    private List<ItemAudience> audience;
}
