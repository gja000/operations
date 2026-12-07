import request from './request'

/**
 * 自动化运维接口（OM 运维管理端，FR-OM-21~23）。
 *
 * IR-04 在前端的体现：apply 只提交申请，高危脚本返回待审批单号而不执行；
 * 真正下发发生在审批通过之后。前端不得提供「跳过审批直接执行」的入口。
 */
const BASE = '/automation'

export function fetchScripts(enabledOnly = false) {
  return request.get(`${BASE}/scripts`, { params: { enabledOnly }, portal: 'om' })
}

export function createScript(payload) {
  return request.post(`${BASE}/scripts`, payload, { portal: 'om' })
}

export function updateScript(id, payload) {
  return request.put(`${BASE}/scripts/${id}`, payload, { portal: 'om' })
}

/** 提交执行申请：needApproval=true 表示已进入审批，尚未执行 */
export function applyScript(payload) {
  return request.post(`${BASE}/apply`, payload, { portal: 'om' })
}

export function fetchApprovals(status) {
  return request.get(`${BASE}/approvals`, { params: { status }, portal: 'om' })
}

export function decideApproval(approvalNo, approved, opinion) {
  return request.post(`${BASE}/approvals/${approvalNo}/decide`, { approved, opinion }, { portal: 'om' })
}

export function fetchExecutions(params) {
  return request.get(`${BASE}/executions`, { params, portal: 'om' })
}

/** 回读执行结果（从采集网关拉任务终态） */
export function syncExecutions(approvalNo) {
  return request.post(`${BASE}/executions/sync`, null, { params: { approvalNo }, portal: 'om' })
}
