package io.zmonit.cmdb.common;

import org.springframework.http.HttpStatus;

/**
 * 业务异常，携带内部分层错误码（参数 / 权限 / 状态冲突 / 依赖失败 / 系统异常）。
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final int code;

    public ApiException(HttpStatus status, int code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, 40001, message);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, 40101, message);
    }

    public static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.FORBIDDEN, 40301, message);
    }

    public static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, 40401, message);
    }

    public static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, 40901, message);
    }

    /**
     * 依赖失败：下游服务不可用或超时（AGENTS.md §0.11 ⑦ 内部错误分层）。
     * 用于跨栈 gRPC 调用失败，避免把下游异常直接暴露成系统异常。
     */
    public static ApiException dependencyFailure(String message) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, 50301, message);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public int getCode() {
        return code;
    }
}
