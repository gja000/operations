-- =============================================================================
-- ZMONIT 一体化运维平台 - P2 采集执行端（CE）探针台账与上报底座
-- 版本：V1.1    日期：2026-12-04
-- 目标库：operations（MySQL 8.0+，utf8mb4）
-- 依据：需求文档 §5.2 采集链路、§8.3 传输安全；AGENTS.md §0.8 CE 探针管理、
--      §0.7 P2 门禁（未授权探针无法上报 / 断网恢复补传不重复 / 心跳缺失产生离线告警）
-- FR：FR-CE-07 注册密钥认证、FR-CE-08 心跳与离线阈值、FR-CE-10 双向认证、
--     FR-CE-11 一次性凭据防重放、FR-CE-12 本地缓存与补传去重
-- 属主：采集网关（go-zero）。本组表仅由 Go 侧写入，Java 侧不得直连（AGENTS.md §0.9）。
-- 说明：本阶段只建探针侧四表；采集指标、日志、拓扑明细按 P3 各自 DDL 增量创建。
-- =============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- -----------------------------------------------------------------------------
-- 一、探针台账（FR-CE-07 / FR-CE-08）
-- 注册以 probe_key 哈希比对，网关侧不存明文密钥；离线判定依据 last_heartbeat_at。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ce_probe (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键，不可变不复用',
    probe_id            VARCHAR(64)     NOT NULL                COMMENT '网关分配的探针唯一标识',
    probe_key_hash      VARCHAR(128)    NOT NULL                COMMENT '注册密钥哈希（含盐），禁存明文',
    hostname            VARCHAR(255)    NOT NULL DEFAULT ''     COMMENT '主机名，用于与 CMDB 台账比对',
    ip                  VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '探针上报的本机 IP',
    os                  VARCHAR(32)     NOT NULL DEFAULT ''     COMMENT '操作系统',
    arch                VARCHAR(32)     NOT NULL DEFAULT ''     COMMENT 'CPU 架构',
    agent_version       VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '探针版本，供远程升级判定（FR-CE-09）',
    group_name          VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '探针分组（FR-CE-08）',
    tags                JSON            NULL                    COMMENT '标签键值，纳管与筛选',
    status              TINYINT         NOT NULL DEFAULT 0      COMMENT '0 离线/未激活 1 在线',
    last_heartbeat_at   DATETIME        NULL                    COMMENT '最近一次心跳时间（UTC）',
    offline_notified_at DATETIME        NULL                    COMMENT '本次离线周期已告警时间，保证只告警一次',
    registered_at       DATETIME        NOT NULL                COMMENT '首次注册时间（UTC）',
    created_at          DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
    updated_at          DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_probe_id (probe_id),
    KEY idx_probe_heartbeat (last_heartbeat_at),
    KEY idx_probe_group (group_name),
    KEY idx_probe_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '探针台账（属主：采集网关）';

-- -----------------------------------------------------------------------------
-- 二、探针短期凭据（FR-CE-11 一次性凭据防重放）
-- 注册成功后下发；心跳与上报必须携带且未过期。仅存哈希，支持吊销。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ce_probe_credential (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    probe_id        VARCHAR(64)     NOT NULL                COMMENT '所属探针',
    credential_hash VARCHAR(128)    NOT NULL                COMMENT '凭据哈希，禁存明文',
    issued_at       DATETIME        NOT NULL                COMMENT '签发时间（UTC）',
    expires_at      DATETIME        NOT NULL                COMMENT '过期时间（UTC），到期必须重新注册',
    revoked_at      DATETIME        NULL                    COMMENT '吊销时间，非空即失效',
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_credential_hash (credential_hash),
    KEY idx_cred_probe (probe_id),
    KEY idx_cred_expire (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '探针短期凭据（属主：采集网关）';

-- -----------------------------------------------------------------------------
-- 三、注册 nonce 防重放（FR-CE-11）
-- 注册请求携带 nonce，重放同一 nonce 必须被拒。过期记录由归档任务迁移，不做物理删除。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ce_probe_nonce (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    nonce       VARCHAR(128)    NOT NULL                COMMENT '一次性随机串',
    probe_id    VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '关联探针，注册前可为空',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_nonce (nonce),
    KEY idx_nonce_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '注册防重放 nonce（属主：采集网关）';

-- -----------------------------------------------------------------------------
-- 四、采集上报落库（FR-CE-04 任务标识、FR-CE-12 补传去重、IR-09 幂等）
-- dedup_key 唯一约束是补传不重复的唯一依据，禁止以「先查再插」实现幂等。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ce_collect_report (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    probe_id     VARCHAR(64)     NOT NULL                COMMENT '上报探针',
    task_id      VARCHAR(64)     NOT NULL                COMMENT '任务标识，缺失即拒收（FR-CE-04）',
    target_id    VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '目标资产标识',
    collect_type VARCHAR(32)     NOT NULL                COMMENT '采集类型：metric/log/topology/process',
    payload      MEDIUMTEXT      NOT NULL                COMMENT '采集结果原文；解析失败保留原始片段',
    dedup_key    VARCHAR(160)    NOT NULL                COMMENT '幂等键：probe_id+task_id+采集时刻',
    batch_id     VARCHAR(64)     NOT NULL DEFAULT ''     COMMENT '批次标识，批量与灰度场景（FR-CE-05）',
    from_cache   TINYINT         NOT NULL DEFAULT 0      COMMENT '1 表示断网缓存补传',
    collected_at DATETIME        NOT NULL                COMMENT '采集时刻（UTC）',
    received_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '网关接收时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_report_dedup (dedup_key),
    KEY idx_report_probe_time (probe_id, collected_at),
    KEY idx_report_task (task_id),
    KEY idx_report_type_time (collect_type, collected_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '采集上报原文（属主：采集网关）';

-- -----------------------------------------------------------------------------
-- 五、P2 门禁自测（可复现）
-- -----------------------------------------------------------------------------
-- 1) 未授权探针无法上报：ce_probe 无记录或凭据过期时网关拒绝（应用层校验，见 gateway）
-- 2) 补传不重复：同一 dedup_key 第二次 INSERT 命中 uk_report_dedup，网关返回 duplicated=true
-- 3) 心跳缺失产生离线告警：last_heartbeat_at 早于阈值且 offline_notified_at 为空 → 置位并仅通知一次
--    SELECT probe_id, hostname, last_heartbeat_at FROM ce_probe
--    WHERE status = 1 AND last_heartbeat_at < :threshold AND offline_notified_at IS NULL;
