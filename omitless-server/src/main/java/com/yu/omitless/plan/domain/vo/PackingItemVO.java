package com.yu.omitless.plan.domain.vo;

import com.fasterxml.jackson.databind.JsonNode;
import com.yu.omitless.plan.domain.entity.PackingItem;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 清单项出参
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class PackingItemVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 清单项 ID
     */
    private String id;

    /**
     * 清单分区, 取值为 SectionType 枚举名
     */
    private String section;

    /**
     * 物品名称
     */
    private String name;

    /**
     * 物品类别, 取值为 ItemCategory 枚举名
     */
    private String category;

    /**
     * 数量
     */
    private Integer quantity;

    /**
     * 推荐说明, 可为空
     */
    private String recommendationNote;

    /**
     * 适用人群, ItemAudience 枚举名数组
     */
    private List<String> audience;

    /**
     * 清单项状态, 取值为 PackingItemState 枚举名
     */
    private String state;

    /**
     * 清单项来源, 取值为 PackingItemOrigin 枚举名
     */
    private String origin;

    /**
     * 引用的官方知识条目 JSON 数组
     */
    private JsonNode citations;

    /**
     * 计划内展示顺序, 新增项排在末尾
     */
    private Integer sortOrder;

    /**
     * 从清单项实体构建出参, ID 转为字符串
     *
     * @param item 清单项实体
     * @return 清单项出参
     */
    public static PackingItemVO from(PackingItem item) {
        if (item == null) {
            return null;
        }
        PackingItemVO vo = new PackingItemVO();
        vo.setId(String.valueOf(item.getId()));
        vo.setSection(item.getSection());
        vo.setName(item.getName());
        vo.setCategory(item.getCategory());
        vo.setQuantity(item.getQuantity());
        vo.setRecommendationNote(item.getRecommendationNote());
        vo.setAudience(item.getAudience());
        vo.setState(item.getState());
        vo.setOrigin(item.getOrigin());
        vo.setCitations(item.getCitations());
        vo.setSortOrder(item.getSortOrder());
        return vo;
    }
}
