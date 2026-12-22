package com.yu.omitless.common.model;

import lombok.Getter;

import java.io.Serializable;

/**
 * 用户身份信息
 *
 * @author elonlo
 * @since 0.1.0
 */
@Getter
public class UserPrincipal implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 用户 ID, 必须为正数
     */
    private final Long userId;

    /**
     * 用户名
     */
    private final String username;

    public UserPrincipal(Long userId, String username) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("userId must be positive");
        }
        this.userId = userId;
        this.username = username;
    }
}
