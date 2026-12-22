package com.yu.omitless.auth.service;

import com.yu.omitless.auth.domain.dto.LoginDTO;
import com.yu.omitless.auth.domain.dto.RegisterDTO;
import com.yu.omitless.common.model.UserPrincipal;

/**
 * 用户认证服务
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface AuthService {

    /**
     * 注册新用户, 用户名已存在时抛出业务校验异常
     *
     * @param dto 注册入参
     * @return 新用户的主体, 供注册后直接登录
     */
    UserPrincipal register(RegisterDTO dto);

    /**
     * 校验用户名与密码, 未注册、密码错误、账号停用时分别抛出资源不存在、未登录、无权访问异常
     *
     * @param dto 登录入参
     * @return 认证通过的用户主体
     */
    UserPrincipal authenticate(LoginDTO dto);

    /**
     * 重新加载当前用户, 用户不存在或被禁用时抛出未登录异常
     *
     * @param userId 用户 ID
     * @return 用户主体
     */
    UserPrincipal getCurrent(Long userId);
}
