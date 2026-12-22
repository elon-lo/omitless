package com.yu.omitless.plan.domain.dto.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.yu.omitless.plan.enums.ItemAudience;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.enums.SectionType;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * Agent 返回的单个推荐清单项
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class GeneratedItemDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 清单分区, 必填
     */
    private SectionType section;

    /**
     * 物品名称, 必填, 不超过 80 字
     */
    private String name;

    /**
     * 物品类别, 为空时按 OTHER 保存
     */
    private ItemCategory category;

    /**
     * 数量, 取值 1-99
     */
    private Integer quantity;

    /**
     * 推荐说明, 可为空, 不超过 600 字
     */
    private String recommendationNote;

    /**
     * 适用人群, 必填, ALL 或本次出行人群的组合
     */
    private List<ItemAudience> audience;

    /**
     * 引用来源 JSON 数组, 每项指向本次检索到的官方知识条目
     */
    private JsonNode citations;
}
