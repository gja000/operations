package io.zmonit.cmdb.common;

/**
 * 统一响应体。对外错误码尚未定稿（ASM-002 待确认），因此只暴露内部分层错误码，
 * 不返回异常栈（AGENTS.md §0.11 ⑦）。
 */
public record ApiResponse<T>(int code, String message, T data) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data);
    }

    public static <T> ApiResponse<T> fail(int code, String message) {
        return new ApiResponse<>(code, message, null);
    }
}
