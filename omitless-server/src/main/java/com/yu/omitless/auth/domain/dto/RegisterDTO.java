package com.yu.omitless.auth.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/**
 * 注册入参
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class RegisterDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 用户名, 4–20 位, 字母开头, 其余为字母、数字或下划线, 首尾空白由服务层统一去除, 查重不区分大小写
     */
    @NotBlank(message = "请输入用户名")
    @Pattern(regexp = "\\s*[A-Za-z][A-Za-z0-9_]{3,19}\\s*", message = "用户名须为 4–20 位，以字母开头，可用字母、数字和下划线")
    private String username;

    /**
     * 明文密码, 保存前进行 BCrypt 散列; 字节上限与弱密码由 PasswordPolicy 检查, 这里的上限只挡超大请求体
     */
    @NotBlank
    @Size(min = 8, max = 256, message = "密码至少 8 位")
    private String password;
}
