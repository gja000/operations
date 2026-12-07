import request from './request'

/**
 * 告警中心接口（OM 运维管理端）。
 *
 * 数据链路：前端 → Java（zmonit-cmdb）→ gRPC → Go 采集网关 → alert 表。
 * alert 表属主在采集网关，Java 只做聚合与数据范围判定（AGENTS.md §0.9 / IR-10）。
 */
const BASE = '/alerts'

/** 告警分页列表 */
export function fetchAlerts(params) {
  return request.get(BASE, { params, portal: 'om' })
}

/** 告警统计（含分级分布），口径与列表一致 */
export function fetchAlertStats() {
  return request.get(`${BASE}/stats`, { portal: 'om' })
}

/** 告警详情 */
export function fetchAlert(alertNo) {
  return request.get(`${BASE}/${encodeURIComponent(alertNo)}`, { portal: 'om' })
}

/**
 * 手动触发一次「通知 + 成单」扫描。
 * 正常由后端定时任务驱动，此入口仅用于联调与验收，不构成绕过收敛的通道。
 */
export function triggerDispatchScan() {
  return request.post(`${BASE}/dispatch-scan`, null, { portal: 'om' })
}

/**
 * 未响应升级策略与记录（FR-OM-08）。
 * 时限权威值在策略表，后端缺该级别时用配置兜底并在 source 字段标明来源。
 */
export function fetchEscalationPolicies() {
  return request.get(`${BASE}/escalation-policies`, { portal: 'om' })
}

export function updateEscalationPolicy(level, payload) {
  return request.put(`${BASE}/escalation-policies/${level}`, payload, { portal: 'om' })
}

export function fetchEscalations(params) {
  return request.get(`${BASE}/escalations`, { params, portal: 'om' })
}

export function triggerEscalationScan() {
  return request.post(`${BASE}/escalation-scan`, null, { portal: 'om' })
}
