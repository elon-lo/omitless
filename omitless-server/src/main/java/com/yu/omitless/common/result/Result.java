package com.yu.omitless.common.result;

import com.yu.omitless.common.enums.ErrorCodeEnum;
import lombok.Data;

import java.io.Serializable;

/**
 * 接口统一响应体
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class Result<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 业务响应码, 取值见 ErrorCodeEnum, 不等同于 HTTP 状态码
     */
    private String errorCode;

    /**
     * 错误类型描述, 用于排查问题, 成功时为空字符串
     */
    private String errorMessage;

    /**
     * 面向用户的具体提示, 成功时为空字符串
     */
    private String userTip;

    /**
     * 业务数据, 失败时为 null
     */
    private T data;

    /**
     * 构建携带业务数据的成功响应
     */
    public static <T> Result<T> success(T data) {
        Result<T> result = new Result<>();
        result.errorCode = ErrorCodeEnum.OK.getCode();
        result.errorMessage = "";
        result.userTip = "";
        result.data = data;
        return result;
    }

    /**
     * 根据错误类型和用户提示构建失败响应
     */
    public static <T> Result<T> fail(ErrorCodeEnum code, String userTip) {
        Result<T> result = new Result<>();
        result.errorCode = code.getCode();
        result.errorMessage = code.getMessage();
        result.userTip = userTip;
        return result;
    }
}
