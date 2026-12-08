-- =============================================================================
-- ZMONIT 一体化运维平台 - 登录会话（分端登录）
-- 版本：V1.2    日期：2026-12-04
-- 目标库：operations（MySQL 8.0+，utf8mb4）
-- 依据：AGENTS.md §4 角色可访问模块、§8.3 最小权限；FR-OM-27 用户角色
-- FR：FR-OM-27（用户与角色）、FR-OM-29（登录审计埋点）
-- 属主：权限审计域（Spring Cloud / zmonit-cmdb）
--
-- 设计说明：
--   1. 采用服务端不透明令牌而非 JWT：SSO 协议与身份源待 ASM-007 确认，
--      此处只做内部会话，令牌可即时撤销，不绑定任何未定稿协议。
--   2. 令牌明文只在登录响应中出现一次，库内仅存 SHA-256 摘要。
--   3. 会话按端（portal）隔离：OM 运维管理端 / ES 员工自助端 / CE 采集执行端，
--      同一用户在不同端的会话互不影响，满足「不同端独立登录页」的隔离要求。
-- =============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

CREATE TABLE IF NOT EXISTS sys_session (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id      BIGINT UNSIGNED NOT NULL                COMMENT '所属用户',
    token_hash   CHAR(64)        NOT NULL                COMMENT '令牌 SHA-256 摘要（hex），禁存明文',
    portal       VARCHAR(8)      NOT NULL                COMMENT '端：OM / ES / CE',
    client_ip    VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '登录来源 IP（审计埋点）',
    user_agent   VARCHAR(255)    NOT NULL DEFAULT ''     COMMENT '客户端标识（审计埋点）',
    issued_at    DATETIME        NOT NULL                COMMENT '签发时间（UTC）',
    expires_at   DATETIME        NOT NULL                COMMENT '过期时间（UTC）',
    revoked_at   DATETIME        NULL                    COMMENT '撤销时间（登出），非空即失效',
    PRIMARY KEY (id),
    UNIQUE KEY uk_token_hash (token_hash),
    KEY idx_session_user (user_id),
    KEY idx_session_expire (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '登录会话（属主：权限审计域）';

-- 登录失败计数用于限流防爆破，按 username+ip 维度短周期统计，过期即失效。
CREATE TABLE IF NOT EXISTS sys_login_attempt (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    username    VARCHAR(64)     NOT NULL                COMMENT '尝试登录的用户名',
    client_ip   VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '来源 IP',
    portal      VARCHAR(8)      NOT NULL DEFAULT ''     COMMENT '端',
    success     TINYINT         NOT NULL DEFAULT 0      COMMENT '1 成功 / 0 失败',
    reason      VARCHAR(128)    NOT NULL DEFAULT ''     COMMENT '失败原因，成功为空',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间（UTC）',
    PRIMARY KEY (id),
    KEY idx_attempt_user_time (username, created_at),
    KEY idx_attempt_ip_time (client_ip, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '登录尝试记录（属主：权限审计域）';
