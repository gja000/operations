-- =============================================================================
-- V2.5 员工自助端服务目录：表单模板 + 目录/知识库种子
--
-- 背景：FR-ES-04/05 要求「申请模板 + 审批流」，FR-ES-10/11 要求「知识库检索 +
--       服务目录与 SLA 说明」。V1.7 已建表但未落目录与知识条目，前端只能展示空列表，
--       表单字段也写死为「用途/备注」两个自由文本，不构成模板。
--
-- 说明：
--   1. form_json 为字段模板数组 [{name,label,type,required,placeholder,options}]，
--      提交时后端按模板校验必填与未知字段，前端按模板渲染，避免前后端各写一套字段；
--   2. sla_note 不写具体承诺时限——服务目录级 SLA 需求未定义（沿用 ASM-003 精神：
--      禁止虚构日期/时限），只说明「以工单 SLA 策略为准」，待需求确认后回填；
--   3. 脚本可重复执行：ALTER 仅首次有效，其余 INSERT 均为 INSERT IGNORE。
-- =============================================================================

-- 表单模板列；MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，重复执行会报 1060，属预期
ALTER TABLE es_service_catalog
    ADD COLUMN form_json JSON NULL COMMENT '申请表单字段模板；空表示仅收集用途与备注';

INSERT IGNORE INTO es_service_catalog
    (code, name, category, description, sla_note, need_approval, enabled, sort_no, form_json)
VALUES
('ACCOUNT-CREATE', '账号开通', '账号',
 '为新同事或项目组开通系统账号，审批通过后进入工单排队。',
 '响应时限以工单 SLA 策略（ticket_sla_policy）为准，审批通过后进入工单中心排队。',
 1, 1, 10,
 JSON_ARRAY(
   JSON_OBJECT('name','system','label','目标系统','type','text','required',true,'placeholder','如：运维平台'),
   JSON_OBJECT('name','account','label','账号名','type','text','required',true,'placeholder','建议使用工号'),
   JSON_OBJECT('name','reason','label','申请原因','type','textarea','required',true,'placeholder','说明用途与使用范围')
 )),
('SOFTWARE-INSTALL', '软件安装', '软件',
 '在指定终端安装办公或运维软件，需说明版本与用途。',
 '响应时限以工单 SLA 策略（ticket_sla_policy）为准，审批通过后进入工单中心排队。',
 1, 1, 20,
 JSON_ARRAY(
   JSON_OBJECT('name','software','label','软件名称','type','text','required',true,'placeholder','如：数据库客户端'),
   JSON_OBJECT('name','version','label','版本要求','type','text','required',false,'placeholder','不填则由运维选择稳定版'),
   JSON_OBJECT('name','target','label','安装终端','type','text','required',true,'placeholder','资产编号或主机名'),
   JSON_OBJECT('name','reason','label','申请原因','type','textarea','required',true,'placeholder','说明业务用途')
 )),
('RESOURCE-EXPAND', '资源扩容', '资源',
 '为业务系统申请 CPU / 内存 / 磁盘扩容，需指明资产与规格。',
 '响应时限以工单 SLA 策略（ticket_sla_policy）为准，审批通过后进入工单中心排队。',
 1, 1, 30,
 JSON_ARRAY(
   JSON_OBJECT('name','ci_no','label','资产编号','type','text','required',true,'placeholder','如：AUTO-HOST-192-168-100-199'),
   JSON_OBJECT('name','spec','label','扩容规格','type','text','required',true,'placeholder','如：CPU 8C / 内存 32G / 磁盘 +200G'),
   JSON_OBJECT('name','reason','label','扩容原因','type','textarea','required',true,'placeholder','说明当前瓶颈与预期效果')
 )),
('PERMISSION-GRANT', '权限开通', '账号',
 '申请系统角色或数据范围权限，遵循最小权限原则。',
 '响应时限以工单 SLA 策略（ticket_sla_policy）为准，审批通过后进入工单中心排队。',
 1, 1, 40,
 JSON_ARRAY(
   JSON_OBJECT('name','system','label','目标系统','type','text','required',true,'placeholder','如：运维平台'),
   JSON_OBJECT('name','role','label','申请角色','type','text','required',true,'placeholder','如：值班人员'),
   JSON_OBJECT('name','reason','label','申请原因','type','textarea','required',true,'placeholder','说明需要该权限的业务场景')
 )),
('PASSWORD-RESET', '密码重置', '账号',
 '重置系统登录口令，重置结果由审批人线下告知本人。',
 '响应时限以工单 SLA 策略（ticket_sla_policy）为准，审批通过后进入工单中心排队。',
 1, 1, 50,
 JSON_ARRAY(
   JSON_OBJECT('name','system','label','目标系统','type','text','required',true,'placeholder','如：运维平台'),
   JSON_OBJECT('name','account','label','账号名','type','text','required',true,'placeholder','需重置的账号'),
   JSON_OBJECT('name','reason','label','申请原因','type','textarea','required',true,'placeholder','如：口令遗忘/疑似泄露')
 ));

-- -----------------------------------------------------------------------------
-- 知识条目（FR-ES-10）：内容只描述系统内真实可走通的路径，不写未经确认的时限与承诺
-- -----------------------------------------------------------------------------

INSERT IGNORE INTO es_kb_article (code, title, category, content, enabled) VALUES
('KB-REPORT-FAULT', '如何提交故障报障', '报障',
 '1. 进入「员工自助 → 故障报障」；\n2. 选择故障类型（类型由管理员维护，停用类型不可选）；\n3. 填写故障描述与联系电话，描述越具体处理越快；\n4. 提交后页面返回工单号与预计响应时间，可在「我的工单」查看进度。\n\n注意：报障与告警工单进同一队列排队，不要重复提交同一故障。',
 1),
('KB-TICKET-TRACK', '如何查看工单进度与催办', '工单',
 '1. 进入「员工自助 → 我的工单」，列表只显示本人提交的单据；\n2. 点击单据可查看状态时间线与处理人；\n3. 进度停滞时可点击「催办」，同一单据在催办窗口内只能催一次（窗口由管理员配置）；\n4. 处理完成后可在单据详情提交「完成确认与评价」，评价一经提交不可修改。',
 1),
('KB-ACCEPTANCE', '完成确认与满意度评价', '工单',
 '工单进入「待验收」后，提单人需完成确认与评价：\n1. 打开「我的工单」中状态为待验收的单据；\n2. 选择是否满意，可填写评分（1-5）与评价内容；\n3. 确认后工单才允许关闭——未确认的单据运维侧无法关闭。\n\n评价只能由提单人本人提交，不可代填。',
 1),
('KB-SERVICE-REQUEST', '如何申请账号、软件与资源', '服务申请',
 '1. 进入「员工自助 → 服务申请」，从服务目录选择需要的服务；\n2. 按表单模板填写字段（带 * 为必填），不同目录字段不同；\n3. 选择审批人并提交，申请单状态为「审批中」；\n4. 审批通过后自动生成工单进入处理队列，审批驳回则申请关闭，需重新提交。\n\n申请单状态与工单状态是两条线，页面并列展示，不要混看。',
 1),
('KB-SLA-NOTE', '响应时限与 SLA 说明', 'SLA',
 '响应时限由工单优先级对应的 SLA 策略决定（P0-P4），策略由管理员在工单中心维护并在报表中可查。\n\n口径说明：\n- 响应时限：从建单到首次接单的时间；\n- 解决时限：仅当策略表为该级别配置了解决时限时才计时；\n- 挂起期间解决时限顺延，响应时限不受影响。\n\n页面展示的「预计响应时间」取自当前策略，策略调整后新建单据按新策略计算。',
 1);
