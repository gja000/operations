#!/usr/bin/env node
/**
 * 性能基线（§8.1 非功能下限：主要页面响应 ≤2 秒、告警触发到通知 ≤1 分钟）。
 *
 * 目的：给验收提供可复跑的耗时证据，而不是"我这边点着挺快"。
 * 做法：对主要查询接口重复采样求 P50/P95/最大，再真实注入一条告警量端到端通知耗时。
 *
 * 用法：
 *   node scripts/perf/baseline.mjs
 *   PERF_ITER=30 PERF_P95_MS=2000 node scripts/perf/baseline.mjs
 *
 * 前置：Java 8081、网关 9090 已启动，探针在网（不要求本次有上报）。
 * 退出码：全部达标 0；任一超阈值 1；脚本自身异常 2。
 */

import { execFileSync } from 'node:child_process'

const BASE = process.env.ZMONIT_BASE || 'http://127.0.0.1:8081/api/v1'
const UID = process.env.ZMONIT_UID || '1'
const ITER = Number(process.env.PERF_ITER || 15)
const P95_LIMIT = Number(process.env.PERF_P95_MS || 2000)
const NOTIFY_LIMIT_MS = Number(process.env.PERF_NOTIFY_MS || 60000)
// 数据库凭据：与 application.yml 同名环境变量，仓库内不留明文口令（G-13 / G-17）
const DB_USER = process.env.MYSQL_USER || 'root'
const DB_PASSWORD = process.env.MYSQL_PASSWORD || ''
const DB_NAME = process.env.MYSQL_DB || 'operations'

const rows = []
let failed = 0

function sql(query) {
  const args = [`-u${DB_USER}`]
  if (DB_PASSWORD) args.push(`-p${DB_PASSWORD}`)
  args.push(DB_NAME, '-N', '-B', '-e', query)
  return execFileSync('mysql', args, { encoding: 'utf8' }).trim()
}

async function api(method, path, body) {
  const started = process.hrtime.bigint()
  const res = await fetch(`${BASE}${path}`, {
    method,
    headers: { 'X-User-Id': UID, 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await res.text()
  const cost = Number(process.hrtime.bigint() - started) / 1e6
  if (!res.ok) {
    throw new Error(`${method} ${path} → HTTP ${res.status} ${text.slice(0, 120)}`)
  }
  return { json: text ? JSON.parse(text) : {}, cost }
}

function pct(sorted, p) {
  if (!sorted.length) return 0
  const idx = Math.min(sorted.length - 1, Math.ceil((p / 100) * sorted.length) - 1)
  return sorted[Math.max(0, idx)]
}

async function sample(name, path, limit) {
  const costs = []
  for (let i = 0; i < ITER; i++) {
    // 加时间戳参数会改缓存命中，这里保持与页面一致的调用方式
    const { cost } = await api('GET', path)
    costs.push(cost)
  }
  const sorted = [...costs].sort((a, b) => a - b)
  const p95 = pct(sorted, 95)
  const ok = p95 <= limit
  if (!ok) failed++
  rows.push({
    name,
    p50: pct(sorted, 50).toFixed(0),
    p95: p95.toFixed(0),
    max: sorted[sorted.length - 1].toFixed(0),
    limit,
    ok,
  })
}

/**
 * 告警触发 → 通知完成端到端耗时。
 * 判定点取 alert.notified_at 落库（网关通知链路完成回写），不看"我发出去的耗时"。
 */
async function notifyLatency() {
  const ruleRow = sql(
    `SELECT source_type, metric FROM alert_rule WHERE enabled=1 AND metric<>'*' ORDER BY priority ASC, id ASC LIMIT 1`
  )
  const [sourceType, metric] = (ruleRow || '').split('\t')
  if (!sourceType) {
    rows.push({ name: '告警通知端到端', p50: '—', p95: '—', max: '—', limit: NOTIFY_LIMIT_MS, ok: false })
    failed++
    return
  }

  const sourceId = `perf-${Date.now()}`
  const startedAt = Date.now()
  const { json } = await api('POST', '/alerts/ingest', {
    sourceType,
    sourceId,
    sourceIp: '192.168.100.199',
    hostname: 'perf-host',
    metric,
    level: 2,
    title: '性能基线：通知耗时验证',
    content: '由性能基线脚本注入，用于测量触发到通知的端到端时延',
    thresholdDesc: `${metric} 超阈值`,
  })
  const alertNo = json.data?.alertNo
    || (json.data && json.data.alertNo)
    || json.alertNo
    || json.data
  if (!alertNo || typeof alertNo !== 'string') {
    rows.push({ name: '告警通知端到端', p50: '—', p95: '—', max: '—', limit: NOTIFY_LIMIT_MS, ok: false })
    failed++
    console.error('告警注入未返回 alertNo：', JSON.stringify(json).slice(0, 200))
    return
  }

  const deadline = startedAt + NOTIFY_LIMIT_MS
  let cost = null
  while (Date.now() < deadline) {
    const notified = sql(
      `SELECT notified_at FROM alert WHERE alert_no='${alertNo}' AND notified_at IS NOT NULL LIMIT 1`
    )
    if (notified) {
      cost = Date.now() - startedAt
      break
    }
    await new Promise((r) => setTimeout(r, 500))
  }

  const ok = cost !== null && cost <= NOTIFY_LIMIT_MS
  if (!ok) failed++
  rows.push({
    name: '告警通知端到端',
    p50: cost === null ? '超时' : String(cost),
    p95: cost === null ? '超时' : String(cost),
    max: cost === null ? '超时' : String(cost),
    limit: NOTIFY_LIMIT_MS,
    ok,
  })
}

async function main() {
  console.log(`性能基线开始：${BASE}  迭代 ${ITER} 次  P95 阈值 ${P95_LIMIT}ms`)

  await sample('监控总览', '/monitor/overview', P95_LIMIT)
  await sample('资产台账首页', '/cmdb/assets?pageNo=1&pageSize=20', P95_LIMIT)
  await sample('告警列表首页', '/alerts?pageNo=1&pageSize=20', P95_LIMIT)
  await sample('工单列表首页', '/tickets?pageNo=1&pageSize=20', P95_LIMIT)
  await sample('巡检计划列表', '/inspect/plans', P95_LIMIT)
  await sample('报表统计', '/reports/ticket-summary', P95_LIMIT)
  await notifyLatency()

  const pad = (s, n) => String(s).padEnd(n)
  console.log('')
  console.log(`${pad('项目', 18)}${pad('P50', 8)}${pad('P95', 8)}${pad('最大', 8)}${pad('阈值', 8)}结果`)
  console.log('-'.repeat(60))
  for (const r of rows) {
    console.log(
      `${pad(r.name, 18)}${pad(r.p50, 8)}${pad(r.p95, 8)}${pad(r.max, 8)}${pad(r.limit, 8)}${
        r.ok ? 'PASS' : 'FAIL'
      }`
    )
  }
  console.log('-'.repeat(60))
  console.log(failed === 0 ? '性能基线：全部达标' : `性能基线：${failed} 项超阈值`)
  process.exit(failed === 0 ? 0 : 1)
}

main().catch((e) => {
  console.error('性能基线执行失败：', e.message)
  process.exit(2)
})
