/* 全部为前端演示数据，后续接 go-zero 接口时按同名结构替换即可 */

export const overviewKpis = [
  {
    label: '监控对象',
    value: '12,680',
    unit: '台',
    icon: 'monitor',
    tone: 'blue',
    delta: '',
    foot: '覆盖度 99.4%',
    to: '/monitor',
  },
  {
    label: '活动告警',
    value: '18',
    unit: '条',
    icon: 'bell',
    tone: 'danger',
    delta: '较昨日 -23.4%',
    deltaTone: 'down',
    foot: '',
    to: '/alerts',
  },
  {
    label: '待处理工单',
    value: '7',
    unit: '条',
    icon: 'ticket',
    tone: 'violet',
    foot: 'SLA 达成 96.8%',
    to: '/tickets',
  },
  {
    label: '今日巡检',
    value: '42',
    unit: '次',
    icon: 'clipboard',
    tone: 'ok',
    foot: '异常项 14.6%',
    to: '/inspection',
  },
]

export const flowSteps = [
  { no: 1, label: '神策采集', caption: 'Agent 部署', icon: 'cpu', from: '#5ea8ff', to: '#1a6fe8', chain: '采集执行链' },
  { no: 2, label: '实时监测', caption: '流式中心', icon: 'monitor', from: '#4d9cfd', to: '#1668e0', chain: '采集执行链' },
  { no: 3, label: '告警分级', caption: '收敛降噪', icon: 'bell', from: '#7b7bf7', to: '#4f46e5', chain: '智能运营链' },
  { no: 4, label: '工单处置', caption: '统一池', icon: 'ticket', from: '#a07bfb', to: '#7a5af5', chain: '智能运营链' },
  { no: 5, label: '巡检自动化', caption: '例行任务', icon: 'clipboard', from: '#34d399', to: '#0f9d58', chain: '智能运营链' },
  { no: 6, label: 'CMDB 打通', caption: '关联与追溯', icon: 'database', from: '#2dd4bf', to: '#0a9c9c', chain: '智能运营链' },
  { no: 7, label: '员工自助', caption: 'IT 入口', icon: 'user', from: '#4ade80', to: '#16a34a', chain: '员工自助链' },
  { no: 8, label: '复盘统计', caption: '指标闭环', icon: 'chart', from: '#fbbf24', to: '#d98300', chain: '智能运营链' },
  { no: 9, label: '优化反馈', caption: '持续改进', icon: 'refresh', from: '#fb7185', to: '#e11d48', chain: '智能运营链' },
]

export const flowDetails = {
  1: { title: '神策采集', desc: '2,846 台执行端在线，按 15s 周期上报指标与事件，支持边缘聚合后回传。', metricLabel: '上报成功率', metricValue: '99.8%' },
  2: { title: '实时监测', desc: '流式引擎对指标做窗口聚合与基线对比，异常事件在 800ms 内进入判断队列。', metricLabel: '处理时延', metricValue: '0.8s' },
  3: { title: '告警分级', desc: '按影响面 P0-P4 分级，通过降噪规则、静默期与聚合策略降低重复告警干扰。', metricLabel: '收敛率', metricValue: '68.4%' },
  4: { title: '工单处置', desc: '统一工单池按技能路由派单，支持协同处理、SLA 计时与升级策略。', metricLabel: '一次解决率', metricValue: '91.2%' },
  5: { title: '巡检自动化', desc: '例行巡检剧本按计划执行，异常项自动转工单并回写资产健康分。', metricLabel: '自动化率', metricValue: '86.5%' },
  6: { title: 'CMDB 打通', desc: '告警与工单自动关联应用、集群、主机与负责人，实现影响面追溯。', metricLabel: '关联覆盖', metricValue: '97.1%' },
  7: { title: '员工自助', desc: '员工通过自助入口提交报障与服务申请，处理进度全程可见并可评价。', metricLabel: '自助解决率', metricValue: '74.8%' },
  8: { title: '复盘统计', desc: '按周复盘 MTTR、告警密度与重复告警占比，形成可对比的运营指标。', metricLabel: 'MTTR', metricValue: '42min' },
  9: { title: '优化反馈', desc: '将复盘结论回流到阈值、剧本与知识库，驱动下一轮闭环优化。', metricLabel: '优化项落地', metricValue: '23 项' },
}

export const trendLabels = ['00:00', '02:00', '04:00', '06:00', '08:00', '10:00', '12:00', '14:00', '16:00', '18:00', '20:00', '22:00']
export const trendValues = [26, 31, 24, 38, 33, 44, 36, 52, 41, 47, 56, 43]

export const healthItems = [
  { label: '核心业务可用性', value: 92, status: '运行稳定', tone: 'var(--ok)' },
  { label: 'SLA 达成率', value: 99, status: '运行稳定', tone: 'var(--brand)' },
]

export const realtimeAlerts = [
  {
    title: '核心交易集群可用性异常',
    meta: 'trade-cluster-01 · 2 分钟前',
    level: 'P1',
    status: '处理中',
    tone: 'blue',
    sev: 'danger',
  },
  {
    title: 'Oracle 数据库连接池使用率 > 90%',
    meta: 'db-prod-oracle-02 · 5 分钟前',
    level: 'P2',
    status: '已确认',
    tone: 'ok',
    sev: 'warn',
  },
  {
    title: '核心交换机接口错误包率持续升高',
    meta: 'switch-core-07 · 10 分钟前',
    level: 'P3',
    status: '待确认',
    tone: 'gray',
    sev: 'violet',
  },
]

export const employeeKpis = [
  { label: '我的待办', value: '3', foot: '待确认 1 条', icon: 'clipboard', tone: 'blue', to: '/tickets' },
  { label: '处理中', value: '2', foot: '预计今日返单', icon: 'clock', tone: 'violet', to: '/tickets' },
  { label: '本月已完成', value: '12', foot: '平均 4.6 小时', icon: 'check', tone: 'ok', to: '/tickets' },
  { label: '已解决', value: '8', foot: '本月满意度 100%', icon: 'spark', tone: 'blue', to: '/tickets' },
]

export const selfServices = [
  { title: '自助报障', desc: '提交故障 · 进度跟踪 · 服务评价', icon: 'clipboard', tone: 'blue', to: '/tickets' },
  { title: '服务申请', desc: '申请账号 · 软件安装 · 权限开通', icon: 'file', tone: 'violet', to: '/tickets' },
  { title: '进度查询', desc: '工单进度 · 处理反馈 · 完成确认', icon: 'target', tone: 'ok', to: '/tickets' },
  { title: '帮助中心', desc: '知识库 · FAQ · 使用指南', icon: 'book', tone: 'warn', to: '/reports' },
]

export const myTickets = [
  { title: 'VPN 权限申请', group: '网络与安全', status: '审核中', tone: 'warn', owner: '王磊' },
  { title: '办公网络无法连接', group: '员工自助', status: '处理中', tone: 'blue', owner: '李静' },
  { title: 'Visio 软件安装', group: '桌面运维', status: '待确认', tone: 'gray', owner: '赵敏' },
]

export const agentKpis = [
  { label: '在线统计', value: '2,840', foot: '覆盖 52 个机房', icon: 'send', tone: 'blue' },
  { label: '采集指标', value: '1.28', unit: '亿', foot: '今日上报', icon: 'chart', tone: 'violet' },
  { label: '执行任务', value: '126', foot: '失败率 0.8%', icon: 'zap', tone: 'ok' },
  { label: '已回包', value: '42', foot: '平均 14.6 小时', icon: 'check', tone: 'blue' },
]

export const probes = [
  { id: 'agent-sb-001', zone: '上海核心机房', status: '在线', tone: 'ok', beat: '1 秒钟' },
  { id: 'agent-bj-027', zone: '北京云资源池', status: '在线', tone: 'ok', beat: '3 秒钟' },
  { id: 'agent-gz-014', zone: '广州灾备中心', status: '升级中', tone: 'blue', beat: '12 秒钟' },
  { id: 'agent-cd-006', zone: '成都办公网', status: '在线', tone: 'ok', beat: '5 秒钟' },
]

export const taskQueue = [
  { title: '服务拉活 · trade-api', status: '执行中', tone: 'blue', progress: '46 / 126 条', percent: 36 },
  { title: '数据核对 · db-prod', status: '已完成', tone: 'ok', progress: '46 / 46 条', percent: 100 },
  { title: '探针版本升级', status: '等待中', tone: 'gray', progress: '320 台待调度', percent: 8 },
]

/* ---------- 告警中心 ---------- */
export const alertRows = [
  { id: 'AL-2026-0912', title: '核心交易集群可用性异常', obj: 'trade-cluster-01', level: 'P1', status: '处理中', tone: 'blue', time: '2 分钟前', owner: '陈曦', source: '实时监测' },
  { id: 'AL-2026-0911', title: 'Oracle 数据库连接池使用率 > 90%', obj: 'db-prod-oracle-02', level: 'P2', status: '已确认', tone: 'ok', time: '5 分钟前', owner: '李静', source: '数据库探针' },
  { id: 'AL-2026-0910', title: '核心交换机接口错误包率持续升高', obj: 'switch-core-07', level: 'P3', status: '待确认', tone: 'gray', time: '10 分钟前', owner: '王磊', source: '网络探针' },
  { id: 'AL-2026-0909', title: '订单服务 P99 延迟超过 800ms', obj: 'order-service', level: 'P2', status: '处理中', tone: 'blue', time: '18 分钟前', owner: '赵敏', source: 'APM' },
  { id: 'AL-2026-0908', title: 'Redis 内存使用率 > 85%', obj: 'redis-cache-03', level: 'P3', status: '已恢复', tone: 'ok', time: '34 分钟前', owner: '系统', source: '中间件探针' },
  { id: 'AL-2026-0907', title: 'K8s 节点 NotReady', obj: 'k8s-node-12', level: 'P1', status: '已恢复', tone: 'ok', time: '1 小时前', owner: '陈曦', source: '容器平台' },
  { id: 'AL-2026-0906', title: '备份任务执行失败', obj: 'backup-job-04', level: 'P4', status: '待确认', tone: 'gray', time: '2 小时前', owner: '王磊', source: '自动化' },
]

/* ---------- 工单中心 ---------- */
export const ticketColumns = [
  {
    name: '待受理',
    tone: 'gray',
    items: [
      { id: 'TK-3201', title: 'Visio 软件安装', group: '桌面运维', priority: '低', owner: '赵敏' },
      { id: 'TK-3202', title: '新员工账号开通', group: '账号权限', priority: '中', owner: '待分配' },
    ],
  },
  {
    name: '处理中',
    tone: 'blue',
    items: [
      { id: 'TK-3198', title: '办公网络无法连接', group: '员工自助', priority: '高', owner: '李静' },
      { id: 'TK-3195', title: '核心交易集群扩容', group: '容量管理', priority: '高', owner: '陈曦' },
      { id: 'TK-3190', title: '数据库慢查询优化', group: '数据库', priority: '中', owner: '王磊' },
    ],
  },
  {
    name: '待确认',
    tone: 'warn',
    items: [
      { id: 'TK-3186', title: 'VPN 权限申请', group: '网络与安全', priority: '中', owner: '王磊' },
      { id: 'TK-3184', title: '会议室投屏故障', group: '桌面运维', priority: '低', owner: '赵敏' },
    ],
  },
  {
    name: '已完成',
    tone: 'ok',
    items: [
      { id: 'TK-3178', title: '邮箱容量扩容', group: '账号权限', priority: '低', owner: '李静' },
      { id: 'TK-3175', title: '监控 Agent 补装', group: '可观测', priority: '中', owner: '陈曦' },
    ],
  },
]

/* ---------- 巡检中心 ---------- */
export const inspectionPlans = [
  { name: '数据库例行巡检', scope: 'Oracle / MySQL 共 42 实例', cron: '每日 02:00', status: '启用', tone: 'ok', last: '今日 02:00 · 通过' },
  { name: '网络设备健康巡检', scope: '核心/汇聚交换机 86 台', cron: '每日 03:30', status: '启用', tone: 'ok', last: '今日 03:30 · 2 项异常' },
  { name: '主机基线核查', scope: 'Linux 主机 1,240 台', cron: '每周一 01:00', status: '启用', tone: 'ok', last: '11-30 01:00 · 通过' },
  { name: '备份完整性校验', scope: '备份任务 36 个', cron: '每日 05:00', status: '暂停', tone: 'gray', last: '12-01 05:00 · 1 项失败' },
]

export const inspectionRecords = [
  { name: '数据库例行巡检', time: '今日 02:00', result: '通过', tone: 'ok', cost: '3m12s', items: '42/42' },
  { name: '网络设备健康巡检', time: '今日 03:30', result: '2 项异常', tone: 'warn', cost: '5m48s', items: '84/86' },
  { name: '容器节点巡检', time: '今日 06:00', result: '通过', tone: 'ok', cost: '1m36s', items: '24/24' },
  { name: '备份完整性校验', time: '昨日 05:00', result: '1 项失败', tone: 'danger', cost: '8m02s', items: '35/36' },
]

/* ---------- CMDB ---------- */
export const cmdbGroups = [
  { label: '业务应用', count: 128, tone: 'blue', icon: 'grid' },
  { label: '主机服务器', count: '6,420', tone: 'violet', icon: 'server' },
  { label: '数据库', count: 96, tone: 'ok', icon: 'database' },
  { label: '网络设备', count: 342, tone: 'warn', icon: 'wifi' },
]

export const cmdbAssets = [
  { id: 'APP-trade', name: '交易核心服务', type: '业务应用', owner: '陈曦', zone: '上海核心机房', status: '运行中', tone: 'ok', level: 'A' },
  { id: 'HOST-10.20.3.11', name: 'trade-app-01', type: '主机', owner: '王磊', zone: '上海核心机房', status: '运行中', tone: 'ok', level: 'A' },
  { id: 'DB-ora-02', name: 'db-prod-oracle-02', type: '数据库', owner: '李静', zone: '北京云资源池', status: '告警中', tone: 'warn', level: 'A' },
  { id: 'NET-sw-07', name: 'switch-core-07', type: '网络设备', owner: '赵敏', zone: '广州灾备中心', status: '运行中', tone: 'ok', level: 'B' },
  { id: 'APP-order', name: '订单服务', type: '业务应用', owner: '陈曦', zone: '上海核心机房', status: '运行中', tone: 'ok', level: 'B' },
]

/* ---------- 自动化运维 ---------- */
export const playbooks = [
  { name: '服务重启（灰度）', desc: '按实例分批重启并做健康检查，失败自动回滚', runs: 128, success: '99.2%', icon: 'refresh', tone: 'blue' },
  { name: '日志清理', desc: '清理 7 天前日志并压缩归档到对象存储', runs: 96, success: '100%', icon: 'file', tone: 'violet' },
  { name: '探针批量升级', desc: '按机房批次升级 Agent 并校验心跳', runs: 42, success: '97.6%', icon: 'send', tone: 'ok' },
  { name: '数据库主备切换演练', desc: '演练脚本自动执行并输出切换耗时报告', runs: 12, success: '100%', icon: 'database', tone: 'warn' },
]

export const automationRuns = [
  { name: '服务重启（灰度）', target: 'trade-api · 8 实例', status: '执行成功', tone: 'ok', cost: '1m20s', time: '10 分钟前' },
  { name: '探针批量升级', target: '广州灾备中心 · 42 台', status: '执行中', tone: 'blue', cost: '3m11s', time: '进行中' },
  { name: '日志清理', target: '上海核心机房 · 36 台', status: '执行成功', tone: 'ok', cost: '6m04s', time: '1 小时前' },
  { name: '数据库主备切换演练', target: 'db-prod-oracle-02', status: '执行失败', tone: 'danger', cost: '2m38s', time: '3 小时前' },
]

/* ---------- 报表 ---------- */
export const reportCards = [
  { name: '运维月度报告', desc: '告警、工单、巡检与 SLA 综合月报', updated: '今日 08:00', tone: 'blue', icon: 'chart' },
  { name: '告警质量分析', desc: '收敛率、误报率与重复告警占比', updated: '今日 08:00', tone: 'violet', icon: 'bell' },
  { name: '工单 SLA 达成', desc: '按团队与优先级统计响应/解决时长', updated: '昨日 20:00', tone: 'ok', icon: 'ticket' },
  { name: '资产健康度', desc: '基于巡检与告警回写的资产评分', updated: '昨日 20:00', tone: 'warn', icon: 'database' },
]

/* ---------- 权限与审计 ---------- */
export const roles = [
  { name: '平台管理员', members: 3, scope: '全部业务线', permission: '读写 + 授权', tone: 'danger' },
  { name: '运维经理', members: 8, scope: '所属业务线', permission: '读写', tone: 'blue' },
  { name: '值班工程师', members: 24, scope: '值班范围', permission: '处置/执行', tone: 'violet' },
  { name: '普通员工', members: 1280, scope: '自助门户', permission: '只读 + 提单', tone: 'gray' },
]

export const auditLogs = [
  { actor: '陈曦', action: '变更告警降噪规则', target: 'rule / trade-cluster', time: '10:42', ip: '10.20.3.11' },
  { actor: '王磊', action: '执行剧本', target: 'playbook / 服务重启（灰度）', time: '10:18', ip: '10.20.3.24' },
  { actor: '李静', action: '关闭告警', target: 'AL-2026-0908', time: '09:56', ip: '10.20.4.7' },
  { actor: '系统', action: '自动派单', target: 'TK-3198 → 李静', time: '09:31', ip: '—' },
]

/* ---------- 监控中心 ---------- */
export const monitorGroups = [
  { label: '主机', total: 6420, normal: 6382, warn: 34, down: 4, tone: 'blue' },
  { label: '数据库', total: 96, normal: 92, warn: 3, down: 1, tone: 'violet' },
  { label: '中间件', total: 128, normal: 125, warn: 2, down: 1, tone: 'teal' },
  { label: '网络设备', total: 342, normal: 336, warn: 5, down: 1, tone: 'warn' },
]

export const monitorMetrics = [
  { name: 'CPU 使用率', value: 46, unit: '%', trend: [42, 48, 44, 51, 47, 46], tone: 'blue' },
  { name: '内存使用率', value: 68, unit: '%', trend: [61, 63, 66, 69, 67, 68], tone: 'violet' },
  { name: '磁盘使用率', value: 52, unit: '%', trend: [50, 51, 52, 53, 52, 52], tone: 'ok' },
  { name: '网络出向流量', value: 312, unit: 'MB/s', trend: [280, 295, 310, 330, 305, 312], tone: 'warn' },
]

export const monitorHosts = [
  { name: 'trade-app-01', ip: '10.20.3.11', group: '交易核心', cpu: 62, mem: 71, status: '正常', tone: 'ok' },
  { name: 'trade-app-02', ip: '10.20.3.12', group: '交易核心', cpu: 44, mem: 58, status: '正常', tone: 'ok' },
  { name: 'order-app-03', ip: '10.20.3.31', group: '订单服务', cpu: 88, mem: 79, status: '高负载', tone: 'warn' },
  { name: 'db-prod-oracle-02', ip: '10.20.5.2', group: '数据库', cpu: 74, mem: 92, status: '告警', tone: 'danger' },
  { name: 'k8s-node-12', ip: '10.20.6.12', group: '容器平台', cpu: 0, mem: 0, status: '离线', tone: 'gray' },
]

/* ---------- 资源管理 ---------- */
export const resourceTabs = ['全部资源', '主机', '数据库', '中间件', '网络设备', '应用']

export const resourceRows = [
  { name: 'trade-app-01', type: '主机', spec: '32C / 128G / 2T SSD', zone: '上海核心机房', owner: '王磊', status: '运行中', tone: 'ok', usage: '62%' },
  { name: 'db-prod-oracle-02', type: '数据库', spec: 'Oracle 19c · 主备', zone: '北京云资源池', owner: '李静', status: '告警中', tone: 'warn', usage: '92%' },
  { name: 'redis-cache-03', type: '中间件', spec: 'Redis 7 · 3 主 3 从', zone: '上海核心机房', owner: '赵敏', status: '运行中', tone: 'ok', usage: '85%' },
  { name: 'switch-core-07', type: '网络设备', spec: '48 口万兆', zone: '广州灾备中心', owner: '赵敏', status: '运行中', tone: 'ok', usage: '38%' },
  { name: 'order-service', type: '应用', spec: 'Go · 8 副本', zone: '多可用区', owner: '陈曦', status: '运行中', tone: 'ok', usage: '46%' },
]

export const notifications = [
  'P1 核心交易集群可用性异常',
  'Oracle 连接池使用率 > 90%',
  '巡检任务「数据库例行巡检」已完成',
]
