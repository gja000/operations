package io.zmonit.cmdb.api;

import jakarta.validation.constraints.NotBlank;

/**
 * 登录请求。
 *
 * @param username 用户名
 * @param password 口令（明文传输依赖 TLS，禁止记录到日志）
 * @param portal   端标识：OM 运维管理端 / ES 员工自助端 / CE 采集执行端
 */
public record LoginRequest(
        @NotBlank(message = "用户名不可为空") String username,
        @NotBlank(message = "口令不可为空") String password,
        @NotBlank(message = "端标识不可为空") String portal
) {
}
