-- =============================================================================
-- V2.3 自动化脚本的平台适配补充
--
-- 背景：V2.0 种子脚本均为 SHELL，Windows 探针执行时会被显式拒绝
--       （探针侧 checkPlatform 校验，属于预期行为）。为了让混合平台环境有可用模板，
--       补充一个 PowerShell 只读脚本。
--
-- 说明：当前脚本不携带「适用平台」字段，选择脚本仍需人工判断目标平台，
--       属已知限制，已记录在 server/README 的遗留项；后续按需求确认后再加平台约束。
-- =============================================================================

INSERT IGNORE INTO automation_script
    (code, name, script_type, content, params_json, risk_level, target_types, timeout_sec, remark, created_by)
VALUES
('WIN-DISK-TOP', '查看磁盘占用（Windows）', 'POWERSHELL',
 'Get-PSDrive -PSProvider FileSystem | Sort-Object Used -Descending | Select-Object -First ${top_n} Name,Used,Free | Format-Table -AutoSize',
 JSON_ARRAY(JSON_OBJECT('name','top_n','label','显示条数','required',true,'default','5','pattern','^[0-9]{1,2}$')),
 'LOW', 'HOST', 60, '只读命令，无需审批；供 Windows 探针使用', 1);
