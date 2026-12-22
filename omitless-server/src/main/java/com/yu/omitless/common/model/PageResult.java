package com.yu.omitless.common.model;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 分页查询结果
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class PageResult<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 当前页的数据列表
     */
    private List<T> items;

    /**
     * 符合查询条件的总记录数, 非当前页条数
     */
    private Long total;

    /**
     * 当前页码, 从 1 开始
     */
    private Long pageNo;

    /**
     * 分页查询指定的每页条数
     */
    private Long pageSize;

    public PageResult(List<T> items, long total, long pageNo, long pageSize) {
        this.items = items;
        this.total = total;
        this.pageNo = pageNo;
        this.pageSize = pageSize;
    }
}
