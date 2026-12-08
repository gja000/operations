import request from './request'

/**
 * 巡检中心接口（OM 运维管理端，FR-OM-15~17）。
 *
 * 异常出口只有两个动作：TICKET（整改，走工单中心统一建单入口）
 * 与 ALERT（转告警，仍受告警收敛约束）。前端不提供第三条处置通道（IR-06）。
 */
const BASE = '/inspect'

export function fetchTemplates(enabledOnly = false) {
  return request.get(`${BASE}/templates`, { params: { enabledOnly }, portal: 'om' })
}

export function createTemplate(payload) {
  return request.post(`${BASE}/templates`, payload, { portal: 'om' })
}

export function updateTemplate(id, payload) {
  return request.put(`${BASE}/templates/${id}`, payload, { portal: 'om' })
}

export function fetchPlans() {
  return request.get(`${BASE}/plans`, { portal: 'om' })
}

export function createPlan(payload) {
  return request.post(`${BASE}/plans`, payload, { portal: 'om' })
}

export function togglePlan(id, enabled) {
  return request.post(`${BASE}/plans/${id}/toggle`, null, { params: { enabled }, portal: 'om' })
}

/** 立即执行一次计划，返回批次号 */
export function runPlanNow(id) {
  return request.post(`${BASE}/plans/${id}/run`, null, { portal: 'om' })
}

export function fetchRuns(limit = 50) {
  return request.get(`${BASE}/runs`, { params: { limit }, portal: 'om' })
}

export function fetchRunDetail(runNo) {
  return request.get(`${BASE}/runs/${runNo}`, { portal: 'om' })
}

/** 回收探针报告（可重复调用，报告按任务标识幂等） */
export function syncRun(runNo) {
  return request.post(`${BASE}/runs/${runNo}/sync`, null, { portal: 'om' })
}

export function fetchIssues(params) {
  return request.get(`${BASE}/issues`, { params, portal: 'om' })
}

/** 处置异常：handleType = TICKET / ALERT */
export function handleIssue(id, handleType, remark) {
  return request.post(`${BASE}/issues/${id}/handle`, { handleType, remark }, { portal: 'om' })
}
