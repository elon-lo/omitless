package com.yu.omitless.plan.domain.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * 批量应用中的单条清单项修改, 编辑规则与单项编辑接口一致
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class PackingItemEditDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 清单项 ID
     */
    @NotNull
    private Long itemId;

    /**
     * 部分更新内容, 只处理非空字段
     */
    @NotNull @Valid
    private PatchPackingItemDTO edit;
}
