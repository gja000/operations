-- =============================================================================
-- V2.0 自动化运维（P6，FR-OM-21~23）
--
-- 属主：Java（Spring Cloud，OM 自动化域）。任务下发经 Go 网关 TaskDispatch
--       （ce_task 属主为网关），本脚本不建跨栈表（AGENTS.md §0.9）。
--
-- 铁律 IR-04：高危脚本、批量变更、关键配置修改必须审批通过后才可执行，
--       审批与执行记录一并归档。因此：
--         1) 脚本带 risk_level，是否必需审批由配置 zmonit.automation.approval-required-risks 决定；
--         2) 审批未通过时服务层直接拒绝，网关侧另做 approval_no 兜底校验；
--         3) 执行记录必须带 approval_no，缺失即数据不完整，不允许存在"无审批痕迹"的执行。
--
-- 方言：按 ASM-009 未决状态只提供 MySQL 实现，方言隔离层保留。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 脚本库：参数模板 + 适用对象
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS automation_script (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    code          VARCHAR(64)  NOT NULL                COMMENT '脚本编码，业务唯一',
    name          VARCHAR(128) NOT NULL                COMMENT '脚本名称',
    script_type   VARCHAR(16)  NOT NULL DEFAULT 'SHELL' COMMENT 'SHELL / POWERSHELL',
    content       TEXT         NOT NULL                COMMENT '脚本正文；参数以 ${name} 占位',
    params_json   JSON         NOT NULL                COMMENT '参数模板：[{name,label,required,default,pattern}]',
    risk_level    VARCHAR(8)   NOT NULL DEFAULT 'HIGH'  COMMENT 'HIGH / MEDIUM / LOW，决定是否需要审批',
    target_types  VARCHAR(128) NOT NULL DEFAULT ''      COMMENT '适用资产类型，逗号分隔；空表示不限',
    timeout_sec   INT          NOT NULL DEFAULT 120     COMMENT '单目标执行超时（秒）',
    enabled       TINYINT      NOT NULL DEFAULT 1       COMMENT '1 启用 / 0 停用',
    remark        VARCHAR(255) NOT NULL DEFAULT '',
    created_by    BIGINT       NULL,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_script_code (code),
    KEY idx_script_enabled (enabled, risk_level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化脚本库';

-- -----------------------------------------------------------------------------
-- 审批单（IR-04）：高危执行的前置凭据
--
-- approval_no 是执行时回填给网关的唯一凭据，也是审计追溯的关键字段。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS automation_approval (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    approval_no   VARCHAR(40)  NOT NULL                COMMENT '审批单号，业务唯一',
    script_id     BIGINT       NOT NULL                COMMENT '脚本 ID',
    target_ci_nos JSON         NOT NULL                COMMENT '目标资产编号数组',
    params_json   JSON         NOT NULL                COMMENT '本次执行的参数取值',
    status        VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / APPROVED / REJECTED / CANCELLED',
    applicant_id  BIGINT       NOT NULL                COMMENT '申请人',
    approver_id   BIGINT       NULL                    COMMENT '审批人',
    opinion       VARCHAR(500) NOT NULL DEFAULT ''     COMMENT '审批意见',
    applied_at    DATETIME     NOT NULL                COMMENT '申请时间（UTC）',
    decided_at    DATETIME     NULL                    COMMENT '审批时间（UTC）',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_approval_no (approval_no),
    KEY idx_approval_status (status, applied_at),
    KEY idx_approval_script (script_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化执行审批单';

-- -----------------------------------------------------------------------------
-- 执行记录（FR-OM-23）：与审批单号一并归档
--
-- exec_id 格式 <approval_no>-<ci_no>，唯一键保证重复执行不会产生重复记录；
-- task_id 与网关 ce_task.task_id 同值，作为结果的跨栈关联键。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS automation_execution (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    exec_id        VARCHAR(128) NOT NULL                COMMENT '执行标识，业务唯一',
    approval_no    VARCHAR(40)  NOT NULL                COMMENT '关联审批单号（IR-04 留痕必需）',
    script_id      BIGINT       NOT NULL                COMMENT '脚本 ID',
    task_id        VARCHAR(96)  NOT NULL                COMMENT '网关任务标识',
    ci_no          VARCHAR(64)  NOT NULL                COMMENT '目标资产编号',
    probe_id       VARCHAR(64)  NOT NULL                COMMENT '执行探针',
    status         VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / RUNNING / SUCCESS / FAILED / REJECTED',
    result_summary VARCHAR(512) NOT NULL DEFAULT ''     COMMENT '结果摘要',
    operator_id    BIGINT       NULL                    COMMENT '执行人',
    started_at     DATETIME     NOT NULL                COMMENT '下发时间（UTC）',
    finished_at    DATETIME     NULL                    COMMENT '结束时间（UTC）',
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_exec_id (exec_id),
    KEY idx_exec_approval (approval_no),
    KEY idx_exec_ci (ci_no, started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化执行记录';

-- -----------------------------------------------------------------------------
-- 种子：两个演示脚本
--
-- 均为只读查询类，避免种子数据本身就构成高危操作；真实脚本由管理端录入。
-- -----------------------------------------------------------------------------
INSERT IGNORE INTO automation_script
    (code, name, script_type, content, params_json, risk_level, target_types, timeout_sec, remark, created_by)
VALUES
('SYS-DISK-TOP', '查看磁盘占用 Top N', 'SHELL',
 'df -h | sort -k5 -r | head -n ${top_n}',
 JSON_ARRAY(JSON_OBJECT('name','top_n','label','显示条数','required',true,'default','5','pattern','^[0-9]{1,2}$')),
 'LOW', 'HOST', 30, '只读命令，无需审批', 1),
('SYS-SVC-RESTART', '重启指定服务', 'SHELL',
 'systemctl restart ${service_name} && systemctl is-active ${service_name}',
 JSON_ARRAY(JSON_OBJECT('name','service_name','label','服务名','required',true,'default','','pattern','^[a-zA-Z0-9_.@-]+$')),
 'HIGH', 'HOST', 120, '高危：会中断业务，必须审批', 1);
