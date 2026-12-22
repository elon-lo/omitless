package com.yu.omitless.auth.domain.vo;

import com.yu.omitless.common.model.UserPrincipal;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.io.Serializable;

/**
 * 当前登录用户信息
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@AllArgsConstructor
public class UserVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 用户 ID, 字符串形式
     */
    private String id;

    /**
     * 用户名
     */
    private String username;

    /**
     * 从登录用户主体构建出参
     *
     * @param principal 登录用户主体
     * @return 用户出参
     */
    public static UserVO from(UserPrincipal principal) {
        if (principal == null) {
            return null;
        }
        return new UserVO(String.valueOf(principal.getUserId()), principal.getUsername());
    }
}
