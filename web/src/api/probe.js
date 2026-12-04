import request from './request'

/**
 * 探针台账接口（CE 端）。
 *
 * 数据链路：前端 → Java（zmonit-cmdb）→ gRPC → Go 采集网关 → ce_probe。
 * Java 不直连 ce_* 表，这是跨栈约束（AGENTS.md §0.9）要求的分层。
 */
export function fetchProbes(params, portal = 'ce') {
  return request.get('/ce/probes', { params, portal })
}

/** 在线/离线统计，用于概览卡片 */
export function fetchProbeStats(groupName, portal = 'ce') {
  return request.get('/ce/probes/stats', {
    params: groupName ? { groupName } : {},
    portal,
  })
}

/** 单个探针详情 */
export function fetchProbe(probeId, portal = 'ce') {
  return request.get(`/ce/probes/${encodeURIComponent(probeId)}`, { portal })
}
