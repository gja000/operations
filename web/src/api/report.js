import request from './request'

/**
 * 报表与审计接口（FR-OM-24~29）。
 *
 * 报表口径取自状态流转时间戳（ticket_operation），明细可通过 /reports/tickets 下钻核对；
 * 审计只读，接口层不提供任何删除/修改入口（IR-05）。
 */
export function fetchTicketReport(params) {
  return request.get('/reports/ticket-summary', { params, portal: 'om' })
}

export function fetchReportDrill(params) {
  return request.get('/reports/tickets', { params, portal: 'om' })
}

/** 告警收敛前后对比（FR-OM-25）：原始事件数、收敛后条数、抑制数与降噪率 */
export function fetchAlertConvergence() {
  return request.get('/reports/alert-convergence', { portal: 'om' })
}

export function fetchAuditLogs(params) {
  return request.get('/audit/logs', { params, portal: 'om' })
}
