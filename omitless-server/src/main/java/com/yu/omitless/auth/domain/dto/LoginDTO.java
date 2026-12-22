package com.yu.omitless.auth.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/**
 * 登录入参
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class LoginDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 用户名, 格式与注册一致, 首尾空白由服务层统一去除
     */
    @NotBlank(message = "请输入用户名")
    @Pattern(regexp = "\\s*[A-Za-z][A-Za-z0-9_]{3,19}\\s*", message = "用户名须为 4–20 位，以字母开头，可用字母、数字和下划线")
    private String username;

    /**
     * 明文密码, 仅用于认证; 不设最短长度限制, 让服务层先检查用户名是否存在
     */
    @NotBlank(message = "请输入密码")
    @Size(max = 256, message = "密码太长了，请缩短一些")
    private String password;
}
