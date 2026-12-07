import request from './request'

/**
 * 拓扑发现回写接口（FR-CE-03）。
 *
 * 回写结论分四类：新增 / 更新 / 无变化 / 疑似下线，
 * 另有两类保护性结果：字段锁定跳过、单条解析失败。
 */
const BASE = '/discovery'

export function fetchDiscoveryBatches(limit = 50) {
  return request.get(`${BASE}/batches`, { params: { limit }, portal: 'om' })
}

export function fetchDiscoveryBatch(batchNo) {
  return request.get(`${BASE}/batches/${batchNo}`, { portal: 'om' })
}

/** 从采集网关拉取最近的拓扑发现报告并回写 */
export function applyFromGateway() {
  return request.post(`${BASE}/apply`, null, { portal: 'om' })
}

/** 直接回写一份发现原文（联调 / 重放） */
export function applyRaw(payload) {
  return request.post(`${BASE}/apply-raw`, payload, {
    portal: 'om',
    headers: { 'Content-Type': 'application/json;charset=utf-8' },
  })
}
