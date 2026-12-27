package pkqb.config;

import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import pkqb.common.Result;

import java.util.stream.Collectors;

/**
 * 全局异常处理器
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    /** 乐观锁、重复操作和状态流转冲突，客户端应保存草稿后刷新。 */
    public static class ConflictException extends RuntimeException {
        /** 传入可以直接展示的冲突原因。 */
        public ConflictException(String reason) {
            super(reason);
        }
    }

    /** 返回业务冲突和 HTTP 409，避免并发更新被误报为服务器失败。 */
    @ExceptionHandler(ConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<Void> conflict(ConflictException ex) {
        return Result.error(409, ex.getMessage());
    }

    /** 有界的异步处理池已满，客户端可在稍后重试。 */
    @ExceptionHandler(org.springframework.core.task.TaskRejectedException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Result<Void> handleTaskRejected() {
        return Result.error(503, "服务繁忙，请稍后重试");
    }

    /**
     * 处理业务异常（参数错误等）
     */
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleIllegalArgumentException(IllegalArgumentException e) {
        log.warn("参数错误，异常类型={}", e.getClass().getSimpleName());
        return Result.error(400, e.getMessage());
    }

    /**
     * 处理资源不存在异常
     */
    @ExceptionHandler(ResourceNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<Void> handleNotFoundException(ResourceNotFoundException e) {
        log.warn("资源不存在，异常类型={}", e.getClass().getSimpleName());
        return Result.error(404, e.getMessage());
    }

    /**
     * 处理权限不足异常
     */
    @ExceptionHandler(PermissionDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public Result<Void> handlePermissionDeniedException(PermissionDeniedException e) {
        log.warn("权限不足，异常类型={}", e.getClass().getSimpleName());
        return Result.error(403, e.getMessage());
    }

    /**
     * 处理认证失败异常
     */
    @ExceptionHandler(AuthenticationException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public Result<Void> handleAuthenticationException(AuthenticationException e) {
        log.warn("认证失败，异常类型={}", e.getClass().getSimpleName());
        return Result.error(401, e.getMessage());
    }

    /**
     * 上传文件超过 multipart 大小限制：给出明确业务提示，避免用户只看到 500
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
    public Result<Void> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException e) {
        log.warn("上传文件超过大小限制，异常类型={}", e.getClass().getSimpleName());
        return Result.error(413, "上传文件超过 50MB 上限，请拆分后上传");
    }

    /**
     * 处理其他 RuntimeException（通用业务异常）
     */
    @ExceptionHandler(RuntimeException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleRuntimeException(RuntimeException e) {
        logUnexpected(e);
        return Result.error(500, "服务器内部错误");
    }

    /**
     * 处理其他所有异常
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleException(Exception e) {
        logUnexpected(e);
        return Result.error(500, "服务器内部错误");
    }

    /** 记录意外异常的类型和业务代码位置，避免将第三方响应或请求正文写入日志。 */
    private void logUnexpected(Exception error) {
        var location = java.util.Arrays.stream(error.getStackTrace())
                .filter(frame -> frame.getClassName().startsWith("pkqb."))
                .findFirst().map(StackTraceElement::toString).orElse("外部组件");
        log.error("请求处理异常，类型={}，位置={}", error.getClass().getName(), location);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleMethodArgumentNotValidException(MethodArgumentNotValidException e) {
        log.warn("参数校验失败，异常类型={}", e.getClass().getSimpleName());
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return Result.error(400, message);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleConstraintViolationException(ConstraintViolationException e) {
        log.warn("参数约束违反，异常类型={}", e.getClass().getSimpleName());
        String message = e.getConstraintViolations().stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .collect(Collectors.joining("; "));
        return Result.error(400, message);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleMethodArgumentTypeMismatchException(MethodArgumentTypeMismatchException e) {
        log.warn("参数类型不匹配，异常类型={}", e.getClass().getSimpleName());
        return Result.error(400, "参数类型错误: " + e.getName());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleMissingServletRequestParameterException(MissingServletRequestParameterException e) {
        log.warn("缺少请求参数，异常类型={}", e.getClass().getSimpleName());
        return Result.error(400, "缺少参数: " + e.getParameterName());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败，异常类型={}", e.getClass().getSimpleName());
        return Result.error(400, "请求体格式错误");
    }

    @ExceptionHandler(BindException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleBindException(BindException e) {
        log.warn("参数绑定失败，异常类型={}", e.getClass().getSimpleName());
        String message = e.getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return Result.error(400, message);
    }

    // ==================== 自定义异常类 ====================

    /**
     * 资源不存在异常
     */
    public static class ResourceNotFoundException extends RuntimeException {
        public ResourceNotFoundException(String message) {
            super(message);
        }
    }

    /**
     * 权限不足异常
     */
    public static class PermissionDeniedException extends RuntimeException {
        public PermissionDeniedException(String message) {
            super(message);
        }
    }

    /**
     * 认证失败异常
     */
    public static class AuthenticationException extends RuntimeException {
        public AuthenticationException(String message) {
            super(message);
        }
    }
}
