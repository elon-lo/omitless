package com.yu.omitless.common.exception;

import com.yu.omitless.common.enums.ErrorCodeEnum;
import lombok.Getter;

/**
 * 业务异常, 携带错误类型和用户提示
 *
 * @author elonlo
 * @since 0.1.0
 */
@Getter
public class BusinessException extends RuntimeException {

    /**
     * 业务错误类型, 用于生成响应码和错误描述
     */
    private final ErrorCodeEnum errorCode;

    /**
     * 本次失败的具体提示, 用于向用户说明原因
     */
    private final String userTip;

    public BusinessException(ErrorCodeEnum errorCode, String userTip) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.userTip = userTip;
    }
}
