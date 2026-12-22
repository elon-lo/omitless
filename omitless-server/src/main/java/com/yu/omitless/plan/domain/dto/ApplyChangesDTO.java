package com.yu.omitless.plan.domain.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 批量应用清单修改入参
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class ApplyChangesDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 一次批量应用的条数上限, 清单助手单轮的提议上限不能超过它
     */
    public static final int MAX_CHANGES = 20;

    /**
     * 新增的清单项, 来源记为 USER
     */
    @NotNull @Size(max = MAX_CHANGES)
    private List<@NotNull @Valid AddPackingItemDTO> adds = List.of();

    /**
     * 修改的清单项
     */
    @NotNull @Size(max = MAX_CHANGES)
    private List<@NotNull @Valid PackingItemEditDTO> edits = List.of();
}
