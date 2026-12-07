import request from './request'

/**
 * 工单中心接口（OM 运维管理端，FR-OM-11~14）。
 *
 * 状态机、SLA 与派单规则全部在后端（TicketTransitions / TicketSlaService / TicketDispatchService）；
 * 前端只渲染后端下发的可选动作（actions），不自行推断「当前状态能做什么」，
 * 避免与后端转移表口径漂移（IR-03）。
 */
const BASE = '/tickets'

/** 工单分页列表：返回 { total, pageNo, pageSize, list: [{ ticket, actions, responseOverdue }] } */
export function fetchTickets(params) {
  return request.get(BASE, { params, portal: 'om' })
}

/** 各状态数量与响应超期数（按数据范围过滤） */
export function fetchTicketStats() {
  return request.get(`${BASE}/stats`, { portal: 'om' })
}

/** 人工派单候选人（按在办单数升序） */
export function fetchAssignees() {
  return request.get(`${BASE}/assignees`, { portal: 'om' })
}

/** 工单详情，含当前可选动作与超期标记 */
export function fetchTicket(ticketNo) {
  return request.get(`${BASE}/${encodeURIComponent(ticketNo)}`, { portal: 'om' })
}

/** 流转时间线（含操作人 / 时间 / 备注，IR-03 可追溯） */
export function fetchTicketOperations(ticketNo) {
  return request.get(`${BASE}/${encodeURIComponent(ticketNo)}/operations`, { portal: 'om' })
}

/** 手工建单：与告警转单同池排队（IR-06） */
export function createTicket(payload) {
  return request.post(BASE, payload, { portal: 'om' })
}

/**
 * 流转动作。
 * @param {string} ticketNo 工单号
 * @param {{action: string, remark: string, assigneeUserId?: number}} payload
 *        remark 必填（IR-03），缺失后端返回 400
 */
export function actTicket(ticketNo, payload) {
  return request.post(`${BASE}/${encodeURIComponent(ticketNo)}/actions`, payload, { portal: 'om' })
}
