package com.yu.omitless.common.handler;

import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.result.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 将接口异常转换为统一错误响应
 *
 * @author elonlo
 * @since 0.1.0
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 兜底异常的用户提示, 不回显异常消息
     */
    private static final String SYSTEM_BUSY_TIP = "系统繁忙，请稍后重试";

    /**
     * 请求格式类错误的用户提示; 正常操作界面不会触发, 不向用户解释请求头、媒体类型等技术细节
     */
    private static final String INVALID_REQUEST_TIP = "请求有误，请刷新页面后重试";

    /**
     * 根据业务错误码返回 HTTP 状态和用户提示
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> business(BusinessException error) {
        return ResponseEntity.status(status(error.getErrorCode())).contentType(MediaType.APPLICATION_JSON)
            .body(Result.fail(error.getErrorCode(), error.getUserTip()));
    }

    /**
     * 必需请求头缺失按参数无效处理
     */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Result<Void>> missingHeader(MissingRequestHeaderException error) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
            .body(Result.fail(ErrorCodeEnum.USER_REQUEST_INVALID, INVALID_REQUEST_TIP));
    }

    /**
     * 将约束校验失败转换为统一参数错误提示
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<Void>> constraint(ConstraintViolationException error) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
            .body(Result.fail(ErrorCodeEnum.USER_REQUEST_INVALID, INVALID_REQUEST_TIP));
    }

    /**
     * 记录未处理异常并返回统一错误提示, 避免泄露内部信息
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> other(Exception error, HttpServletRequest request) {
        log.error("系统出现未捕获异常 method={} uri={}", request.getMethod(), request.getRequestURI(), error);
        return ResponseEntity.internalServerError().contentType(MediaType.APPLICATION_JSON)
            .body(Result.fail(ErrorCodeEnum.SYSTEM_ERROR, SYSTEM_BUSY_TIP));
    }

    /**
     * 请求体或查询参数校验失败时返回第一个字段错误提示
     */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException error, HttpHeaders headers,
                                                                  HttpStatusCode status, WebRequest request) {
        String message = error.getBindingResult().getFieldErrors().stream()
            .findFirst()
            .map(DefaultMessageSourceResolvable::getDefaultMessage)
            .orElse(INVALID_REQUEST_TIP);
        return ResponseEntity.status(status).headers(headers).contentType(MediaType.APPLICATION_JSON)
            .body(Result.fail(ErrorCodeEnum.USER_REQUEST_INVALID, message));
    }

    /**
     * 框架判定为服务端错误的异常同样记录完整堆栈, 其余框架异常属于客户端请求问题, 不记录
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception error, Object body, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        // SSE 超时由父类映射为 503 且响应已提交, 父类直接忽略, 不按系统错误记录
        if (status.value() == HttpStatus.INTERNAL_SERVER_ERROR.value()) {
            log.error("系统出现未捕获异常 {}", request.getDescription(false), error);
        }
        return super.handleExceptionInternal(error, body, headers, status, request);
    }

    /**
     * 保留父类给出的 HTTP 状态码与响应头, 响应体由 ProblemDetail 换成 Result
     */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
                                                          WebRequest request) {
        return ResponseEntity.status(status).headers(headers).contentType(MediaType.APPLICATION_JSON)
            .body(frameworkResult(status));
    }

    /**
     * 将框架异常的 HTTP 状态码映射为响应码与用户提示
     */
    private Result<Void> frameworkResult(HttpStatusCode status) {
        if (status.is5xxServerError()) {
            return Result.fail(ErrorCodeEnum.SYSTEM_ERROR, SYSTEM_BUSY_TIP);
        }
        // 405、406、415 等的区别已体现在 HTTP 状态码上, 用户提示统一
        if (status.value() == HttpStatus.NOT_FOUND.value()) {
            return Result.fail(ErrorCodeEnum.RESOURCE_NOT_FOUND, "内容不存在或已被删除");
        }
        return Result.fail(ErrorCodeEnum.USER_REQUEST_INVALID, INVALID_REQUEST_TIP);
    }

    /**
     * 将业务错误码映射为 HTTP 状态码
     */
    private HttpStatus status(ErrorCodeEnum code) {
        return switch (code) {
            case USER_UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case USER_FORBIDDEN -> HttpStatus.FORBIDDEN;
            case RESOURCE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case USER_RATE_LIMITED, SERVICE_BUSY -> HttpStatus.TOO_MANY_REQUESTS;
            case THIRD_PARTY_ERROR -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.BAD_REQUEST;
        };
    }
}
