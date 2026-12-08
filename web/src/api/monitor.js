import request from './request'

/**
 * 监控中心接口（OM 运维管理端，FR-OM-01~05）。
 *
 * 数据链路：前端 → Java（zmonit-cmdb）→ gRPC → Go 采集网关 → metric_sample。
 * 指标表属主在采集网关，Java 只做聚合与数据范围判定（AGENTS.md §0.9 / IR-10）。
 */
const BASE = '/monitor'

/** 监控首页：大盘配置 + 视图口径 + 概览统计 */
export function fetchMonitorOverview(withinSec) {
  return request.get(`${BASE}/overview`, { params: { withinSec }, portal: 'om' })
}

/** 视图口径（指标选择器与阈值说明） */
export function fetchMonitorViews() {
  return request.get(`${BASE}/views`, { portal: 'om' })
}

/** 大盘列表 */
export function fetchDashboards() {
  return request.get(`${BASE}/dashboards`, { portal: 'om' })
}

/**
 * 指标曲线。
 * 传 probeId 或 sourceIp 之一即为单机下钻；都不传则为范围内整体聚合。
 */
export function fetchSeries(params) {
  return request.get(`${BASE}/series`, { params, portal: 'om' })
}

/** 各主机最新指标（资产与拓扑着色） */
export function fetchLatestMetrics(params) {
  return request.get(`${BASE}/latest`, { params, portal: 'om' })
}

/** 拓扑视图（节点与依赖取自 CMDB，着色取采集指标） */
export function fetchTopology() {
  return request.get(`${BASE}/topology`, { portal: 'om' })
}
