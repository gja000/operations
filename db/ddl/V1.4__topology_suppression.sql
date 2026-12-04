-- =============================================================================
-- V1.4 拓扑级依赖抑制的验证数据
--
-- 依据：《ZMONIT 一体化运维平台需求文档》V1.0 §7.6 收敛规则第三项
--       「上游故障抑制下游衍生告警」
-- 决策：docs/adr/ADR-001-ASM-015-topology-suppression.md（通道：gRPC 只读快照）
-- 阶段门禁：P4「未收敛不外发不成单」（IR-01）
--
-- 为什么需要这条数据：
--   拓扑抑制按「告警来源 IP → CMDB 资产 → 沿 from→to 可达的上游资产」关联。
--   V1.0 种子里的应用资产 APP-trade 没有 IP（多实例部署，告警落在主机上），
--   该链路无法按 IP 关联到应用侧资产，导致「应用告警被上游数据库故障抑制」不可复现。
--   这里补一条应用侧 VIP 资产（真实场景即负载均衡/服务 VIP），
--   并登记它到主机与数据库的依赖，形成「VIP → 主机 / 数据库」的上游链。
--
-- 依赖方向（易错）：cmdb_ci_relation 为 from DEPENDS_ON to，from 依赖 to，
--   to 是被依赖方（故障根因侧）。故 6→3 表示 VIP 依赖数据库，
--   数据库故障时 VIP 的告警属于下游衍生，应被抑制。
--
-- 幂等：全部 INSERT IGNORE，可重复执行。
-- 适用范围：本地与联调环境；生产环境由 CMDB 正常录入，不依赖本脚本。
-- =============================================================================

SET time_zone = '+00:00';

INSERT IGNORE INTO cmdb_ci
    (id, ci_no, ci_type, name, model, ip, os_type, dept_id, biz_id, idc_id,
     owner_user_id, level, status, health_score, source, locked_fields)
VALUES
    (6, 'APP-trade-vip', 'APPLICATION', '交易核心服务对外 VIP',
     'Go 1.25 / 8 实例（VIP）', '10.20.3.10', '', 2, 1, 1, 1, 1, 'RUNNING', 96, 'MANUAL', 'name');

INSERT IGNORE INTO cmdb_ci_relation (from_ci_id, to_ci_id, relation_type, source) VALUES
    (6, 2, 'RUNS_ON',    'MANUAL'),
    (6, 3, 'DEPENDS_ON', 'MANUAL');
