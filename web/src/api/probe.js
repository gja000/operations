import request from './request'

/**
 * 探针台账接口（CE 采集执行端 / OM 运维管理端）。
 *
 * 数据链路：前端 → Java（zmonit-cmdb）→ gRPC → Go 采集网关 → ce_probe。
 * Java 不直连 ce_* 表，这是跨栈约束（AGENTS.md §0.9）要求的分层。
 *
 * 两端路径分开：探针在 OM 端归属资产域（/cmdb/probes），在 CE 端归属采集域（/ce/probes）。
 * 后端两个入口复用同一业务层，权限与数据范围口径一致（IR-10）。
 */
const PROBE_BASE = { om: '/cmdb/probes', ce: '/ce/probes' }

function base(portal) {
  return PROBE_BASE[portal] || PROBE_BASE.ce
}

/** 探针分页列表 */
export function fetchProbes(params, portal = 'ce') {
  return request.get(base(portal), { params, portal })
}

/** 在线/离线统计，用于概览卡片 */
export function fetchProbeStats(groupName, portal = 'ce') {
  return request.get(`${base(portal)}/stats`, {
    params: groupName ? { groupName } : {},
    portal,
  })
}

/** 单个探针详情 */
export function fetchProbe(probeId, portal = 'ce') {
  return request.get(`${base(portal)}/${encodeURIComponent(probeId)}`, { portal })
}

/**
 * 按资产 IP 查该资产上运行的探针（OM 资产详情用）。
 * 未部署探针返回空数组，不是错误。
 */
export function fetchProbesByIp(ip, portal = 'om') {
  return request.get('/cmdb/probes/by-ip', { params: { ip }, portal })
}
