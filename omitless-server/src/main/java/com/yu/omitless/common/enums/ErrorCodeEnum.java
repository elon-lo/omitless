package com.yu.omitless.common.enums;

import lombok.Getter;

/**
 * 统一业务响应码
 *
 * @author elonlo
 * @since 0.1.0
 */
@Getter
public enum ErrorCodeEnum {

    /**
     * 请求处理成功
     */
    OK("200", "一切正常"),

    /**
     * 请求参数缺失、格式错误或取值不合法
     */
    USER_REQUEST_INVALID("10001", "请求参数缺失或无效"),

    /**
     * 请求频次、生成并发数或每日生成次数超限
     */
    USER_RATE_LIMITED("10002", "请求频次超限"),

    /**
     * 身份认证失败, 包括未携带有效令牌或登录密码错误
     */
    USER_UNAUTHORIZED("10003", "未登录或登录已过期"),

    /**
     * 无权访问, 目前只用于登录时账号已停用, 资源归属校验统一使用 RESOURCE_NOT_FOUND
     */
    USER_FORBIDDEN("10004", "无权访问该资源"),

    /**
     * 资源不存在或不属于当前用户, 避免泄露他人资源是否存在; 登录时表示用户名未注册
     */
    RESOURCE_NOT_FOUND("10005", "资源不存在"),

    /**
     * 全站生成并发已满, 稍后重试即可, 区别于单个用户的频次或额度超限
     */
    SERVICE_BUSY("10006", "服务繁忙"),

    /**
     * 未预期的系统异常, 不向用户暴露内部错误详情
     */
    SYSTEM_ERROR("500", "系统执行出错"),

    /**
     * 第三方服务调用失败
     */
    THIRD_PARTY_ERROR("30001", "调用第三方服务出错"),

    /**
     * 业务规则不满足, 如用户名已存在, 区别于参数格式错误
     */
    BUSINESS_INVALID("40001", "业务校验不通过");


    /**
     * 业务响应码, 供调用方判断处理结果
     */
    private final String code;

    /**
     * 错误类型的固定描述, 具体用户提示由调用方提供
     */
    private final String message;

    ErrorCodeEnum(String code, String message) {
        this.code = code;
        this.message = message;
    }
}
