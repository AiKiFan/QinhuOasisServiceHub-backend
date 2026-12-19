package com.qinhu.oasis.common.exception;

import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.idempotent.IdempotentInterceptor;
import com.qinhu.oasis.common.result.Result;
import com.qinhu.oasis.common.result.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.stream.Collectors;

/**
 * 全局异常统一处理器，将各类异常转换为统一 {@link Result} 响应格式
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    private final I18nUtil i18nUtil;

    /**
     * 处理业务异常
     *
     * @param e 业务异常
     * @return 失败响应
     */
    @ExceptionHandler(BizException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleBizException(BizException e) {
        log.warn("Business exception: code={}, msg={}", e.getResultCode().getCode(), e.getI18nMessage());
        markRequestFailed();
        return Result.fail(e.getResultCode(), e.getI18nMessage());
    }

    /**
     * 处理参数校验异常（@Valid 触发）
     *
     * @param e 参数校验异常
     * @return 失败响应，消息为所有字段错误的拼接
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleValidException(MethodArgumentNotValidException e) {
        BindingResult br = e.getBindingResult();
        String msg = br.getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));
        // 字段错误消息已经是 i18n 翻译后的文本（Controller 在入参中注入 Locale 或 LocaleContext），直接返回
        markRequestFailed();
        return Result.fail(ResultCode.PARAM_ERROR, msg);
    }

    /**
     * 处理上传文件超过 multipart 大小限制
     *
     * @param e 超限异常
     * @return 失败响应
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        log.warn("Upload rejected: file size exceeds multipart limit ({} bytes)", e.getMaxUploadSize());
        markRequestFailed();
        return Result.fail(ResultCode.FILE_TOO_LARGE, i18nUtil.msg(ResultCode.FILE_TOO_LARGE));
    }

    /**
     * 处理数据库唯一约束冲突
     *
     * <p>业务层已做前置校验，但并发下（含幂等令牌过期后重放）仍可能两个请求
     * 同时通过校验并撞上唯一索引。此时不应把数据库异常暴露给用户。</p>
     *
     * <p>订单表带有条件唯一索引 {@code uk_order_active_booking}，
     * 命中时说明是同一用户对同一译员的相同时段重复下单。</p>
     *
     * @param e 唯一约束冲突异常
     * @return 失败响应
     */
    @ExceptionHandler(DuplicateKeyException.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleDuplicateKey(DuplicateKeyException e) {
        log.warn("Duplicate key rejected by database constraint", e);
        markRequestFailed();
        String message = String.valueOf(e.getMessage());
        ResultCode rc = message.contains("uk_order_active_booking")
                ? ResultCode.ORDER_DUPLICATE_BOOKING
                : ResultCode.DUPLICATE_SUBMIT;
        return Result.fail(rc, i18nUtil.msg(rc));
    }

    /**
     * 处理未捕获的系统异常
     *
     * @param e 系统异常
     * @return 失败响应
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.OK)
    public Result<Void> handleException(Exception e) {
        // 完整堆栈只保留在服务端日志，避免把 SQL / SMTP 等内部实现细节返回给客户端
        log.error("Unexpected exception", e);
        markRequestFailed();
        return Result.fail(ResultCode.SERVER_ERROR, i18nUtil.msg(ResultCode.SERVER_ERROR));
    }

    /**
     * 标记当前请求处理失败
     *
     * <p>业务异常统一被转换为 <b>HTTP 200 + 业务错误码</b>，HTTP 状态层面看不出失败。
     * 幂等拦截器需要在请求结束后判断是否释放幂等键，只能靠这个标记。</p>
     *
     * <p>取不到当前请求时静默忽略（例如异常发生在非 Web 线程，如定时任务）。</p>
     */
    private void markRequestFailed() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null) {
            attributes.setAttribute(IdempotentInterceptor.ATTR_FAILED, Boolean.TRUE,
                    RequestAttributes.SCOPE_REQUEST);
        }
    }
}
