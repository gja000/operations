import request from './request'

/**
 * 员工自助端接口（FR-ES-01~12）。
 *
 * 约定：
 *  - 报障与服务申请都落工单中心（IR-06），前端不维护第二套状态；
 *  - 进度、催办、评价都按「提单人 = 当前用户」收口，后端按 reporter_id 校验；
 *  - 帮助中心是只读检索，不在检索结果里塞「转工单」入口。
 */
const BASE = '/es'

export function fetchFaultTypes() {
  return request.get(`${BASE}/fault-types`, { portal: 'es' })
}

/** 提交报障：返回工单号与响应时限回执 */
export function reportFault(payload) {
  return request.post(`${BASE}/tickets`, payload, { portal: 'es' })
}

/** 我的单据 */
export function fetchMyTickets() {
  return request.get(`${BASE}/tickets`, { portal: 'es' })
}

/** 进度（状态取工单中心，含流转时间线） */
export function fetchProgress(ticketNo) {
  return request.get(`${BASE}/tickets/${encodeURIComponent(ticketNo)}`, { portal: 'es' })
}

/** 催办：窗口内重复调用返回 409 */
export function urgeTicket(ticketNo) {
  return request.post(`${BASE}/tickets/${encodeURIComponent(ticketNo)}/urge`, null, { portal: 'es' })
}

/** 完成确认与满意度（一单一评，不可修改） */
export function acceptTicket(ticketNo, payload) {
  return request.post(`${BASE}/tickets/${encodeURIComponent(ticketNo)}/acceptance`, payload, {
    portal: 'es',
  })
}

export function fetchServiceCatalog() {
  return request.get(`${BASE}/service-catalog`, { portal: 'es' })
}

export function fetchApprovers() {
  return request.get(`${BASE}/approvers`, { portal: 'es' })
}

export function submitServiceRequest(payload) {
  return request.post(`${BASE}/service-requests`, payload, { portal: 'es' })
}

export function fetchMyRequests() {
  return request.get(`${BASE}/service-requests`, { portal: 'es' })
}

export function fetchPendingApprovals() {
  return request.get(`${BASE}/service-requests/pending`, { portal: 'es' })
}

export function approveRequest(requestNo, opinion) {
  return request.post(
    `${BASE}/service-requests/${encodeURIComponent(requestNo)}/approve`,
    { opinion },
    { portal: 'es' },
  )
}

export function rejectRequest(requestNo, opinion) {
  return request.post(
    `${BASE}/service-requests/${encodeURIComponent(requestNo)}/reject`,
    { opinion },
    { portal: 'es' },
  )
}

export function cancelRequest(requestNo, opinion) {
  return request.post(
    `${BASE}/service-requests/${encodeURIComponent(requestNo)}/cancel`,
    { opinion },
    { portal: 'es' },
  )
}

/** 帮助中心检索（只读） */
export function searchKnowledge(keyword) {
  return request.get(`${BASE}/kb`, { params: { keyword }, portal: 'es' })
}

export function fetchSettings() {
  return request.get(`${BASE}/settings`, { portal: 'es' })
}

export function saveSettings(payload) {
  return request.put(`${BASE}/settings`, payload, { portal: 'es' })
}
