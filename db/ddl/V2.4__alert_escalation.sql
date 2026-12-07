-- =============================================================================
-- V2.4 告警未响应升级（FR-OM-08，需求 §7.1）
--
-- 判定口径（本脚本不写死，实现见 AlertEscalationService）：
--   1. 起点取告警「通知完成时刻」notified_at，不取告警发生时刻——没通知出去就谈不上未响应；
--   2. 「已响应」= 该告警关联工单存在首次响应记录（ticket.first_response_at 非空），
--      或工单已关闭/已取消（真实闭环或误报撤销，无需升级）；
--   3. 超过 after_minutes 仍未响应 → 升级通知策略表指定的负责人角色，并落 alert_escalation；
--   4. after_minutes = 0 表示立即升级（P0「立即升级负责人」），-1 表示不升级（P4「不强制升级」）。
--
-- 数值来源：需求 §7.1 建议值（P0 立即、P1 30min、P2 1h、P3 4h、P4 不强制）。
-- ASM-005「P0-P4 时限是否项目化调整」仍待确认，因此时限一律落表且可用配置兜底，
-- 禁止在代码内写死（AGENTS.md §0.11 ①、IR-02）。
-- =============================================================================

CREATE TABLE IF NOT EXISTS alert_escalation_policy (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    level          TINYINT         NOT NULL                COMMENT '级别 0=P0 .. 4=P4（§7.1）',
    after_minutes  INT             NOT NULL                COMMENT '通知后多少分钟未响应触发升级；0=立即，-1=不升级',
    escalate_roles VARCHAR(128)    NOT NULL DEFAULT ''      COMMENT '升级接收角色码，逗号分隔；空表示用配置兜底',
    enabled        TINYINT         NOT NULL DEFAULT 1       COMMENT '1 启用 / 0 停用（停用等同不升级）',
    remark         VARCHAR(255)    NOT NULL DEFAULT ''      COMMENT '口径说明，便于运维核对',
    created_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_escalation_level (level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='告警未响应升级策略（FR-OM-08）';

CREATE TABLE IF NOT EXISTS alert_escalation (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    alert_no      VARCHAR(32)     NOT NULL                COMMENT '被升级的告警号',
    level         TINYINT         NOT NULL                COMMENT '升级时告警级别',
    ticket_no     VARCHAR(32)     NULL                    COMMENT '关联工单号；空表示升级时尚未成单',
    notified_at   DATETIME(3)     NULL                    COMMENT '告警首次通知时刻（升级计时起点）',
    deadline_at   DATETIME        NOT NULL                COMMENT '未响应判定截止时刻 = notified_at + after_minutes',
    escalated_at  DATETIME        NOT NULL                COMMENT '实际升级时刻（UTC）',
    escalate_roles VARCHAR(128)   NOT NULL DEFAULT ''      COMMENT '本次升级通知的角色码',
    channels      VARCHAR(64)     NOT NULL DEFAULT ''      COMMENT '实际送达渠道；NONE 表示全部未送达',
    outcome       VARCHAR(16)     NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING 占用中 / NOTIFIED 已送达 / FAILED 未送达',
    reason        VARCHAR(255)    NOT NULL DEFAULT ''      COMMENT '升级原因，供审计与复盘',
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    -- 一条告警只升级一次：重复扫描、并发扫描都靠该唯一键拦停（IR-09）
    UNIQUE KEY uk_escalation_alert (alert_no),
    KEY idx_escalation_time (escalated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='告警升级记录（FR-OM-08 留痕）';

INSERT IGNORE INTO alert_escalation_policy (level, after_minutes, escalate_roles, enabled, remark) VALUES
(0,   0, 'OPS_MANAGER,SYS_ADMIN', 1, 'P0 致命：立即升级负责人（§7.1 建议值）'),
(1,  30, 'OPS_MANAGER',           1, 'P1 严重：30 分钟未响应升级'),
(2,  60, 'OPS_MANAGER',           1, 'P2 一般：1 小时未响应升级'),
(3, 240, 'OPS_MANAGER',           1, 'P3 轻微：4 小时未响应升级'),
(4,  -1, '',                      1, 'P4 提示：不强制升级');
