package com.yu.omitless.common.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * 分页查询入参
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class PageQueryDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 页码, 从 1 开始
     */
    @NotNull(message = "请求有误，请刷新页面后重试")
    @Min(value = 1, message = "请求有误，请刷新页面后重试")
    private Long pageNo;

    /**
     * 每页条数
     */
    @NotNull(message = "请求有误，请刷新页面后重试")
    @Min(value = 1, message = "请求有误，请刷新页面后重试")
    @Max(value = 100, message = "请求有误，请刷新页面后重试")
    private Long pageSize;

    public PageQueryDTO() {
        this.pageNo = 1L;
        this.pageSize = 6L;
    }
}
