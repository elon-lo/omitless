package com.yu.omitless.plan.enums;

import java.util.*;

/**
 * 清单适用人群
 *
 * @author elonlo
 * @since 0.1.0
 */
public enum ItemAudience {

    /**
     * 全员, 只能单独出现
     */
    ALL,

    /**
     * 成人
     */
    ADULT,

    /**
     * 儿童, 2-14 周岁
     */
    CHILD,

    /**
     * 婴儿, 未满 2 周岁
     */
    INFANT,

    /**
     * 老人
     */
    ELDERLY;

    /**
     * 校验人群只来自本次出行, 按成人、儿童、婴儿、老人的固定顺序去重排列, 覆盖全部出行人群时归一为 ALL
     *
     * @return 规范化后的枚举名数组
     * @throws IllegalArgumentException 为空、ALL 与其他人群混用或含本次出行没有的人群
     */
    public static List<String> normalize(List<ItemAudience> value, Integer adults, Integer children, Integer infants,
                                         Integer elderly) {
        // List.of 构造的不可变列表 contains(null) 会抛空指针, 用流判断
        if (value == null || value.isEmpty() || value.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("请选择适用人群");
        }
        Set<ItemAudience> selected = EnumSet.copyOf(value);
        if (selected.contains(ALL)) {
            if (selected.size() > 1) {
                throw new IllegalArgumentException("全员不能与其他人群组合");
            }
            return List.of(ALL.name());
        }
        Integer[] counts = {adults, children, infants, elderly};
        List<ItemAudience> available = Arrays.stream(values()).filter(group -> group != ALL)
            .filter(group -> counts[group.ordinal() - 1] != null && counts[group.ordinal() - 1] > 0).toList();
        if (!available.containsAll(selected)) {
            throw new IllegalArgumentException("适用人群必须来自本次出行的成人、儿童、婴儿或老人");
        }
        if (selected.containsAll(available)) {
            return List.of(ALL.name());
        }
        return selected.stream().map(Enum::name).toList();
    }
}
