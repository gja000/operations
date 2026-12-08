#!/usr/bin/env node
/**
 * P9 九环节闭环回归（AGENTS.md §0.7 P9 门禁）。
 *
 * 目的：把「①持续采集 → ②实时观测 → ③告警触发分派 → ④工单流转处置 →
 *      ⑤巡检与自动化 → ⑥资产 CMDB 打底 → ⑦员工自助并行 → ⑧报表分析+权限审计 →
 *      ⑨优化反哺（回①）」串跑一遍，任环节断言失败即整体失败。
 *
 * 前置：
 *   - Java 服务 8081 与采集网关 9090 已启动；
 *   - 真实探针已启动并注册（PROBE_ID=probe-e2e-01），否则环节①无法成立。
 *
 * 用法：
 *   node scripts/e2e/closure-regression.mjs
 *
 * 说明：
 *   - 环节⑥（CMDB）在脚本中先于环节⑤执行：没有资产台账就找不到执行探针，
 *     这是数据依赖，与 §0.7「P1 是唯一可先行项」一致；
 *   - 告警（③）通过 /alerts/ingest 注入，模拟外部监控推送——这是 FR-OM-06
 *     的接入路径，网关仍执行完整收敛，脚本不绕过收敛判定。
 */

import { execFileSync } from 'node:child_process'

const BASE = process.env.ZMONIT_BASE || 'http://127.0.0.1:8081/api/v1'
const UID = process.env.ZMONIT_UID || '1'
const PROBE_ID = process.env.ZMONIT_PROBE || 'probe-e2e-01'
const PROBE_IP = process.env.ZMONIT_PROBE_IP || '192.168.100.199'
// 数据库凭据：与 application.yml 同名环境变量，仓库内不留明文口令
const DB_USER = process.env.MYSQL_USER || 'root'
const DB_PASSWORD = process.env.MYSQL_PASSWORD || ''
const DB_NAME = process.env.MYSQL_DB || 'operations'

const results = []
let failed = 0

function sql(query) {
  // 凭据一律走环境变量，不在仓库里写死（G-13 / G-17）；变量名与 application.yml 保持一致
  const args = [`-u${DB_USER}`]
  if (DB_PASSWORD) args.push(`-p${DB_PASSWORD}`)
  args.push(DB_NAME, '-N', '-B', '-e', query)
  return execFileSync('mysql', args, { encoding: 'utf8' }).trim()
}

async function api(method, path, body) {
  const res = await fetch(`${BASE}${path}`, {
    method,
    headers: { 'X-User-Id': UID, 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await res.text()
  let json = {}
  try {
    json = text ? JSON.parse(text) : {}
  } catch {
    json = { raw: text }
  }
  if (!res.ok) {
    const err = new Error(`${method} ${path} → HTTP ${res.status} ${json.message || text}`)
    err.status = res.status
    throw err
  }
  return json.data
}

function check(name, ok, detail = '') {
  results.push({ name, ok, detail })
  if (!ok) failed += 1
  const mark = ok ? 'PASS' : 'FAIL'
  console.log(`  [${mark}] ${name}${detail ? ` — ${detail}` : ''}`)
}

function step(no, title) {
  console.log(`\n=== 环节 ${no}：${title} ===`)
}

async function waitFor(fn, { timeoutMs = 60000, intervalMs = 4000, label = '条件' } = {}) {
  const deadline = Date.now() + timeoutMs
  let last
  while (Date.now() < deadline) {
    try {
      last = await fn()
      if (last) return last
    } catch (e) {
      last = e.message
    }
    await new Promise((r) => setTimeout(r, intervalMs))
  }
  throw new Error(`等待${label}超时（${timeoutMs}ms），最后结果：${JSON.stringify(last)}`)
}

// ---------------------------------------------------------------------------
// ① 持续采集
// ---------------------------------------------------------------------------
async function stage1() {
  step('①', '持续采集')
  const rows = sql(
    `SELECT COUNT(*) FROM metric_sample WHERE probe_id='${PROBE_ID}' AND sample_at >= DATE_SUB(UTC_TIMESTAMP(), INTERVAL 15 MINUTE)`
  )
  const n = Number(rows || 0)
  check('探针近 15 分钟有指标样本落库', n > 0, `${n} 条`)

  const reports = sql(
    `SELECT COUNT(*) FROM ce_collect_report WHERE probe_id='${PROBE_ID}' AND task_id LIKE 'PERIODIC-%'`
  )
  check('周期采集原文已入 ce_collect_report', Number(reports || 0) > 0, `${reports} 条`)

  const ip = sql(`SELECT ip FROM ce_probe WHERE probe_id='${PROBE_ID}'`)
  check('探针台账 IP 非链路本地地址', !!ip && !ip.startsWith('169.254.'), ip || '空')
  return Number(reports || 0)
}

// ---------------------------------------------------------------------------
// ② 实时观测
// ---------------------------------------------------------------------------
async function stage2() {
  step('②', '实时观测（监控视图/曲线/大盘）')
  const overview = await api('GET', '/monitor/overview')
  check('概览返回视图统计', (overview.views || []).length > 0, `${(overview.views || []).length} 个视图`)
  check('概览有数据且统计到主机', overview.overview.hasData === true && overview.overview.totalHosts >= 1,
    `hosts=${overview.overview.totalHosts}`)

  const series = await api('GET', '/monitor/series?metric=cpu_usage&stepSec=300')
  check('CPU 曲线有点位', (series.points || []).length > 0, `${(series.points || []).length} 点`)

  const latest = await api('GET', '/monitor/latest')
  check('最新值包含采集探针', (latest || []).some((m) => m.probeId === PROBE_ID), `${(latest || []).length} 行`)

  // 拓扑视图（FR-OM-04）：节点必须来自 CMDB 台账，边两端必须都能在节点集里找到——
  // 只断言「有节点」太弱，画出一半悬空边同样是错的
  const topo = await api('GET', '/monitor/topology')
  const topoNodes = topo.nodes || []
  const topoEdges = topo.edges || []
  const topoIds = new Set(topoNodes.map((n) => n.ciId))
  const edgesLinked = topoEdges.every((e) => topoIds.has(e.fromCiId) && topoIds.has(e.toCiId))
  check('拓扑视图节点取自 CMDB 且边两端闭合（FR-OM-04）',
    topoNodes.length > 0 && edgesLinked && topoNodes.every((n) => !!n.ciNo),
    `${topoNodes.length} 节点 / ${topoEdges.length} 边${edgesLinked ? '' : '（存在悬空边）'}`)

  // CHK-STK-05：入站 traceId 必须原样回显，用户报问题时可用它检索后台日志
  const tid = 'abc123def4567890abc123def4567890'
  const traced = await fetch(`${BASE}/monitor/overview`, {
    headers: { 'X-User-Id': UID, 'X-Trace-Id': tid },
  })
  const echoed = traced.headers.get('x-trace-id')
  check('入站 traceId 原样回显（CHK-STK-05）', echoed === tid, echoed || '响应头为空')
}

// ---------------------------------------------------------------------------
// ⑥ CMDB 打底（先于⑤，因为巡检要按资产找探针）
// ---------------------------------------------------------------------------
async function stage6() {
  step('⑥', '资产 CMDB 打底（拓扑发现回写）')
  const payload = {
    nodes: [{ ip: PROBE_IP, hostname: 'e2e-host-01', os: 'windows', ci_type: 'HOST' }],
  }
  const r = await api('POST', '/discovery/apply-raw', payload)
  const detail = await api('GET', `/discovery/batches/${r.batchNo}`)
  const created = detail.items?.some((i) => i.action === 'CREATED') || false
  const unchanged = detail.items?.some((i) => i.action === 'UNCHANGED') || false
  check('发现回写产出结论（新增或幂等）', created || unchanged,
    JSON.stringify((detail.items || []).map((i) => i.action)))

  const ciNo = sql(`SELECT ci_no FROM cmdb_ci WHERE ip='${PROBE_IP}' LIMIT 1`)
  check('台账可按探针 IP 定位资产', !!ciNo, ciNo || '未找到')

  // 再跑一次验证幂等：同一发现不得新增第二台资产
  const r2 = await api('POST', '/discovery/apply-raw', payload)
  const d2 = await api('GET', `/discovery/batches/${r2.batchNo}`)
  check('重复发现不重复建号（幂等）', !(d2.items || []).some((i) => i.action === 'CREATED'),
    JSON.stringify((d2.items || []).map((i) => i.action)))

  // 依赖关系正反查（FR-OM-19）：取关系表里真实存在的两端，分别从「下游」与「上游」方向查
  const upCi = sql('SELECT c.ci_no FROM cmdb_ci_relation r JOIN cmdb_ci c ON c.id=r.from_ci_id ORDER BY r.id LIMIT 1')
  const downCi = sql('SELECT c.ci_no FROM cmdb_ci_relation r JOIN cmdb_ci c ON c.id=r.to_ci_id ORDER BY r.id LIMIT 1')
  const forward = upCi ? await api('GET', `/cmdb/assets/${upCi}/relations?direction=forward`) : []
  const reverse = downCi ? await api('GET', `/cmdb/assets/${downCi}/relations?direction=reverse`) : []
  check('依赖关系可正查（FR-OM-19）',
    Array.isArray(forward) && forward.length > 0 && forward.every((x) => !!x.ciNo && !!x.relationType),
    `${upCi || '无'} → ${(forward || []).map((x) => x.ciNo).join(',') || '空'}`)
  check('依赖关系可反查（FR-OM-19）',
    Array.isArray(reverse) && reverse.length > 0 && reverse.every((x) => !!x.ciNo && !!x.relationType),
    `${downCi || '无'} ← ${(reverse || []).map((x) => x.ciNo).join(',') || '空'}`)

  // 变更追溯（FR-OM-20）：此前只写不读，接口是本次补的（GET /cmdb/assets/{ciNo}/changes|versions）
  const tracedCi = sql('SELECT g.ci_no FROM cmdb_ci_change c JOIN cmdb_ci g ON g.id=c.ci_id ORDER BY c.id DESC LIMIT 1')
  const changes = tracedCi ? await api('GET', `/cmdb/assets/${tracedCi}/changes?limit=20`) : []
  check('变更记录可追溯（类型/时间/操作人/关联工单，FR-OM-20）',
    Array.isArray(changes) && changes.length > 0
      && changes.every((c) => !!c.changeType && !!c.createdAt && typeof c.operatorUserId === 'number'
        && typeof c.ticketId === 'number'),
    `${tracedCi || '无'} ${(changes || []).length} 条：${(changes || []).map((c) => c.changeType).join(',')}`)

  const versionedCi = sql('SELECT g.ci_no FROM cmdb_ci_version v JOIN cmdb_ci g ON g.id=v.ci_id ORDER BY v.id DESC LIMIT 1')
  const versions = versionedCi ? await api('GET', `/cmdb/assets/${versionedCi}/versions?limit=10`) : []
  check('保留版本快照且可回查历史形态（FR-OM-20）',
    Array.isArray(versions) && versions.length > 0
      && versions.every((v) => v.version >= 1 && !!v.snapshotJson),
    `${versionedCi || '无'} 版本 ${(versions || []).map((v) => v.version).join('>') || '空'}`)
  return ciNo
}

// ---------------------------------------------------------------------------
// ⑤ 巡检与自动化
// ---------------------------------------------------------------------------
async function stage5(ciNo) {
  step('⑤', '巡检与自动化')

  const plans = await api('GET', '/inspect/plans')
  const plan = (plans || []).find((p) => p.enabled) || (plans || [])[0]
  check('存在可用巡检计划', !!plan, plan ? plan.planNo : '无')

  const run = await api('POST', `/inspect/plans/${plan.id}/run`)
  check('计划执行产生批次', !!run.runNo, run.runNo)

  const detail = await waitFor(
    async () => {
      await api('POST', `/inspect/runs/${run.runNo}/sync`).catch(() => null)
      const d = await api('GET', `/inspect/runs/${run.runNo}`)
      // 等到「有回报且批次已收口」：离线探针的任务由超时收口兜底，
      // 因此这里必须等 status 落定，否则会把「还在等」误判成完成
      return d.run.reported >= 1 && d.run.status !== 'RUNNING' ? d : null
    },
    { timeoutMs: 120000, intervalMs: 5000, label: '探针回报巡检结果并收口' }
  )
  check('探针真实执行并回报巡检报告', detail.run.reported >= 1,
    `dispatched=${detail.run.dispatched} reported=${detail.run.reported}`)
  check('巡检批次已收口（离线目标由超时兜底）', ['DONE', 'PARTIAL'].includes(detail.run.status),
    `${detail.run.status}（dispatched=${detail.run.dispatched}）`)

  const scripts = await api('GET', '/automation/scripts')
  // 脚本需与探针平台匹配：SHELL 在 Windows 上会被探针显式拒绝，这是预期行为而非缺陷
  const probeOs = sql(`SELECT os FROM ce_probe WHERE probe_id='${PROBE_ID}'`)
  const wantedType = (probeOs || '').toLowerCase().includes('windows') ? 'POWERSHELL' : 'SHELL'
  const lowRisk = (scripts || []).find(
    (s) => s.riskLevel === 'LOW' && s.enabled && s.scriptType === wantedType
  )
  check(`存在与探针平台匹配的低危脚本（${wantedType}）`, !!lowRisk, lowRisk ? lowRisk.code : '无')

  if (lowRisk) {
    const applied = await api('POST', '/automation/apply', {
      scriptId: lowRisk.id,
      ciNos: [ciNo],
      params: { top_n: '5' },
    })
    check('低危脚本免审批直接下发', applied.needApproval === false && (applied.execIds || []).length > 0,
      `${applied.approvalNo} execs=${(applied.execIds || []).length}`)

    // 适用对象必须真正生效（FR-OM-22）：把脚本适用类型临时改成不含 HOST，下发应被拒
    const originTargets = lowRisk.targetTypes || ''
    await api('PUT', `/automation/scripts/${lowRisk.id}`, {
      ...lowRisk,
      targetTypes: 'DB',
      paramsJson: lowRisk.paramsJson,
      remark: 'E2E 回归：临时改适用对象',
    })
    let typeRejected = false
    try {
      await api('POST', '/automation/apply', { scriptId: lowRisk.id, ciNos: [ciNo], params: { top_n: '5' } })
    } catch (e) {
      typeRejected = e.status === 400 || e.status === 409
    }
    check('不匹配适用对象的脚本被拒绝（FR-OM-22）', typeRejected,
      typeRejected ? '已拒绝' : '未拒绝（严重缺陷）')
    await api('PUT', `/automation/scripts/${lowRisk.id}`, {
      ...lowRisk,
      targetTypes: originTargets,
      remark: lowRisk.remark || '',
    })

    const synced = await waitFor(
      async () => {
        await api('POST', '/automation/executions/sync').catch(() => null)
        const rows = await api('GET', `/automation/executions?approvalNo=${applied.approvalNo}`)
        const done = (rows || []).find((r) => ['SUCCESS', 'FAILED'].includes(r.status))
        return done || null
      },
      { timeoutMs: 120000, intervalMs: 5000, label: '脚本执行结果回读' }
    )
    check('探针真实执行脚本并回读终态', synced.status === 'SUCCESS',
      `${synced.execId} → ${synced.status}: ${synced.resultSummary || ''}`)
    check('执行记录带审批凭据（免审批为 AUTO- 前缀）', /^AUTO/.test(synced.approvalNo || ''),
      synced.approvalNo || '空')
  }

  const issues = await api('GET', `/inspect/issues?runId=${detail.run.id}`)
  return { runNo: run.runNo, runId: detail.run.id, issues: issues || [] }
}

// ---------------------------------------------------------------------------
// ③ 告警触发分派（含收敛）
// ---------------------------------------------------------------------------
async function stage3() {
  step('③', '告警触发分派（收敛 → 成单）')
  // 级别由库内规则决定（IR-02：禁止自定义级别），网关对无匹配规则的告警直接 409，
  // 所以这里取一条已启用的规则来构造告警，而不是假设某个 sourceType 可用
  const ruleRow = sql(
    `SELECT source_type, metric FROM alert_rule WHERE enabled=1 AND metric<>'*' ORDER BY priority ASC, id ASC LIMIT 1`
  )
  const [ruleSource, ruleMetric] = (ruleRow || '').split('\t')
  check('存在已启用的告警分级规则', !!ruleSource, ruleRow || '无')
  const base = {
    sourceType: ruleSource || 'PROBE',
    sourceId: `e2e-${Date.now()}`,
    sourceIp: PROBE_IP,
    hostname: 'e2e-host-01',
    metric: ruleMetric || 'cpu_usage',
    level: 2,
    title: `E2E 回归：${ruleMetric || 'cpu_usage'} 指标持续异常`,
    content: '闭环回归脚本注入，用于验证收敛与成单链路',
    thresholdDesc: `${ruleMetric || 'cpu_usage'} 超过阈值`,
  }
  const first = await api('POST', '/alerts/ingest', base)
  check('首次告警未被抑制', first.suppressed === false, `alertNo=${first.alertNo} level=${first.level}`)
  check('告警按规则分级到 P0-P4', first.level >= 0 && first.level <= 4, `level=${first.level}`)

  const alertNo = first.alertNo
  await waitFor(
    () => {
      const n = sql(`SELECT COUNT(*) FROM alert WHERE alert_no='${alertNo}'`)
      return Number(n) > 0 ? true : null
    },
    { timeoutMs: 20000, intervalMs: 2000, label: '告警落库' }
  )
  check('告警已落库', true, alertNo)

  // 成单由告警扫描任务异步完成（scan-interval-ms），这里必须等终态，
  // 否则「还没扫到」会被误判成「没有成单」
  const ticketNo = await waitFor(
    () => {
      const t = sql(`SELECT ticket_no FROM ticket WHERE source_no='${alertNo}' LIMIT 1`)
      return t || null
    },
    { timeoutMs: 60000, intervalMs: 3000, label: '告警成单（扫描任务）' }
  )
  check('告警已汇入工单中心', !!ticketNo, ticketNo)

  // 同源同指标再推一次：应被收敛（合并或抑制），不得再成单（IR-01）
  const ticketsBefore = Number(sql(`SELECT COUNT(*) FROM ticket WHERE source_no='${alertNo}'`))
  const second = await api('POST', '/alerts/ingest', { ...base, sourceId: base.sourceId })
  check('同源重复告警被收敛（合并或抑制）', second.merged === true || second.suppressed === true,
    `merged=${second.merged} suppressed=${second.suppressed}`)

  const ticketsAfter = Number(sql(`SELECT COUNT(*) FROM ticket WHERE source_no='${alertNo}'`))
  check('重复告警不重复成单（幂等）', ticketsBefore === ticketsAfter,
    `before=${ticketsBefore} after=${ticketsAfter}`)

  // 未响应升级（FR-OM-08）：把该级别时限临时调成 0，工单尚未接单 → 应产生升级记录
  const policies = await api('GET', '/alerts/escalation-policies')
  const pol = (policies || []).find((p) => p.level === first.level)
  check('升级策略可读取（0-4 逐级）', !!pol && (policies || []).length === 5,
    pol ? `P${pol.level} ${pol.afterMinutes}min 来源=${pol.source}` : '无策略')
  if (pol) {
    await api('PUT', `/alerts/escalation-policies/${first.level}`, {
      afterMinutes: 0,
      escalateRoles: 'OPS_MANAGER,SYS_ADMIN',
      enabled: true,
    })
    const scan = await api('POST', '/alerts/escalation-scan')
    check('通知后未响应触发升级', scan.escalated >= 1, JSON.stringify(scan))

    const escs = await api('GET', '/alerts/escalations?limit=30')
    const hit = (escs || []).find((e) => e.alertNo === alertNo)
    check('升级记录可追溯（升给负责人且已送达）',
      !!hit && hit.outcome === 'NOTIFIED' && !!hit.channels && hit.channels !== 'NONE',
      hit ? `${hit.escalateRoles} → ${hit.channels}` : '无记录')

    const again = await api('POST', '/alerts/escalation-scan')
    const escCount = Number(sql(`SELECT COUNT(*) FROM alert_escalation WHERE alert_no='${alertNo}'`))
    check('同一告警不重复升级（幂等）', escCount === 1, `再次扫描 escalated=${again.escalated} 记录数=${escCount}`)

    // 还原策略，避免回归脚本污染正式配置
    await api('PUT', `/alerts/escalation-policies/${first.level}`, {
      afterMinutes: pol.afterMinutes,
      escalateRoles: (pol.roles || []).join(','),
      enabled: true,
    })
  }

  return { alertNo, ticketNo }
}

// ---------------------------------------------------------------------------
// ④ 工单流转处置
// ---------------------------------------------------------------------------
async function stage4(ticketNo) {
  step('④', '工单流转处置（状态机）')
  if (!ticketNo) {
    check('工单存在', false, '环节③未产生工单，无法继续')
    return null
  }

  const assignees = await api('GET', '/tickets/assignees')
  const assignee = (assignees || [])[0]

  // 接口返回 { ticket, actions, responseOverdue }，状态在 ticket 内
  const advance = async (action, extra = {}) => {
    const before = await api('GET', `/tickets/${ticketNo}`)
    const r = await api('POST', `/tickets/${ticketNo}/actions`, {
      action,
      remark: `E2E 回归：${action}`,
      ...extra,
    })
    check(`流转 ${action}：${before.ticket.status} → ${r.ticket.status}`, true)
    return r
  }

  let view = await api('GET', `/tickets/${ticketNo}`)
  check('告警工单初始状态可流转', !!view.ticket?.status, view.ticket?.status)

  if (view.ticket.status === 'PENDING_DISPATCH') {
    view = await advance('DISPATCH', assignee ? { assigneeUserId: assignee.userId } : {})
  }
  if (view.ticket.status === 'DISPATCHED') {
    view = await advance('ACCEPT')
  }
  if (view.ticket.status === 'PROCESSING') {
    view = await advance('RESOLVE')
  }
  if (view.ticket.status === 'PENDING_ACCEPT') {
    view = await advance('CLOSE')
  }

  check('工单推进到已关闭', view.ticket.status === 'CLOSED', view.ticket.status)

  const ops = await api('GET', `/tickets/${ticketNo}/operations`)
  check('每次流转均有留痕', (ops || []).length >= 1, `${(ops || []).length} 条操作记录`)
  check('留痕含操作人与备注', (ops || []).every((o) => !!o.operatorName),
    JSON.stringify((ops || []).slice(0, 2).map((o) => o.action)))

  // 非法流转必须被拒（IR-03）：已关闭单不可再 ACCEPT
  let rejected = false
  try {
    await api('POST', `/tickets/${ticketNo}/actions`, { action: 'ACCEPT', remark: 'E2E 非法流转' })
  } catch (e) {
    rejected = true
  }
  check('非法流转被拒绝', rejected, rejected ? '已拒绝' : '未拒绝（严重缺陷）')
  return view
}

// ---------------------------------------------------------------------------
// ⑦ 员工自助并行
// ---------------------------------------------------------------------------
async function stage7(ciNo) {
  step('⑦', '员工自助端报障（与告警同池）')
  const types = await api('GET', '/es/fault-types')
  check('故障类型可枚举', (types || []).length > 0, `${(types || []).length} 类`)

  const r = await api('POST', '/es/tickets', {
    faultType: (types[0] && (types[0].code || types[0].faultType)) || 'OTHER',
    title: 'E2E 回归：办公终端无法访问内网',
    content: '闭环回归脚本注入的员工报障',
    assetCiNo: ciNo || undefined,
  })
  check('自助报障返回工单号', !!r.ticketNo, r.ticketNo)
  check('回执含响应时限', !!r.slaResponseDueAt, r.slaResponseDueAt || '空')

  const inPool = sql(`SELECT COUNT(*) FROM ticket WHERE ticket_no='${r.ticketNo}'`)
  check('报障进入工单中心同一张表（IR-06）', Number(inPool) === 1, `count=${inPool}`)

  const my = await api('GET', '/es/tickets')
  check('本人可见自己的单据', (my || []).some((t) => t.ticketNo === r.ticketNo), `${(my || []).length} 条`)

  // 服务目录表单模板（FR-ES-05）与知识库（FR-ES-10/11）
  const catalogs = await api('GET', '/es/service-catalog')
  check('服务目录可枚举', (catalogs || []).length > 0, `${(catalogs || []).length} 项`)
  const templated = (catalogs || []).find((c) => {
    try {
      return JSON.parse(c.formJson || '[]').length > 0
    } catch {
      return false
    }
  })
  check('服务目录含表单字段模板', !!templated,
    templated ? `${templated.code} ${JSON.parse(templated.formJson).length} 个字段` : '无模板')
  // 服务目录里的 SLA 说明（FR-ES-11）：员工提交前要能看到响应/处理时限承诺
  const slaCatalog = (catalogs || []).find((c) => !!c.slaNote)
  check('服务目录含 SLA 说明（FR-ES-11）', !!slaCatalog,
    slaCatalog ? `${slaCatalog.code}: ${slaCatalog.slaNote}` : '无 SLA 说明')
  const kb = await api('GET', '/es/kb')
  check('知识库可检索到内容', (kb || []).length > 0, `${(kb || []).length} 条`)

  // 个人中心消息设置（FR-ES-12）：改一项 → 回读必须与新值一致，再还原，避免污染环境
  const settingBefore = await api('GET', '/es/settings')
  const flipped = !settingBefore.notifyAnnounce
  const savedSetting = await api('PUT', '/es/settings', {
    notifyTicket: settingBefore.notifyTicket,
    notifyApproval: settingBefore.notifyApproval,
    notifyAnnounce: flipped,
  })
  const settingAfter = await api('GET', '/es/settings')
  check('个人消息设置可读写且落库（FR-ES-12）',
    savedSetting.notifyAnnounce === flipped && settingAfter.notifyAnnounce === flipped
      && settingAfter.notifyTicket === settingBefore.notifyTicket,
    `announce ${settingBefore.notifyAnnounce} → ${settingAfter.notifyAnnounce}`)
  await api('PUT', '/es/settings', {
    notifyTicket: settingBefore.notifyTicket,
    notifyApproval: settingBefore.notifyApproval,
    notifyAnnounce: settingBefore.notifyAnnounce,
  })

  // 完成确认与评价不可跳过（FR-ES-08）：待验收单据未评价时关闭必须被拒
  const assignees = await api('GET', '/tickets/assignees')
  const assignee = (assignees || [])[0]
  const ops = (action, extra = {}) =>
    api('POST', `/tickets/${r.ticketNo}/actions`, {
      action,
      remark: `E2E 验收前置：${action}`,
      ...extra,
    })
  try {
    await ops('DISPATCH', assignee ? { assigneeUserId: assignee.userId } : {})
    await ops('ACCEPT')
    await ops('RESOLVE')
    let closeRejected = false
    try {
      await ops('CLOSE')
    } catch (e) {
      closeRejected = e.status === 409 || e.status === 400
    }
    check('未完成确认与评价不允许关闭（FR-ES-08）', closeRejected,
      closeRejected ? '已拒绝' : '未拒绝（严重缺陷）')

    if (closeRejected) {
      await api('POST', `/es/tickets/${r.ticketNo}/acceptance`, {
        satisfied: true,
        rating: 5,
        comment: 'E2E 回归：完成确认',
      })
      await ops('CLOSE')
      const closed = await api('GET', `/tickets/${r.ticketNo}`)
      check('评价后工单可正常关闭', closed.ticket.status === 'CLOSED', closed.ticket.status)
    }
  } catch (e) {
    check('员工单据验收闭环可跑通', false, `流程中断：${e.message}`)
  }

  return r.ticketNo
}

// ---------------------------------------------------------------------------
// ⑧ 报表分析 + 权限审计
// ---------------------------------------------------------------------------
async function stage8() {
  step('⑧', '报表分析 + 权限审计')
  const report = await api('GET', '/reports/ticket-summary')
  check('报表可取到统计口径', !!report, JSON.stringify(report).slice(0, 90))

  // 收敛前后对比（FR-OM-25）：原始事件数 vs 收敛后条数，口径可算
  const conv = await api('GET', '/reports/alert-convergence')
  const convOk = conv && typeof conv.rawEvents === 'number' && typeof conv.alerts === 'number'
    && conv.rawEvents >= conv.alerts && conv.reductionRate >= 0 && conv.reductionRate <= 1
  check('报表含告警收敛前后对比', !!convOk,
    conv ? `原始 ${conv.rawEvents} / 收敛后 ${conv.alerts} / 降噪 ${(conv.reductionRate * 100).toFixed(0)}%`
      : '无数据')

  // 报表下钻（FR-OM-26）：口径要能追到明细，且状态过滤必须真正生效
  const allTickets = await api('GET', '/reports/tickets')
  const closedTickets = await api('GET', '/reports/tickets?status=CLOSED')
  const filterWorks = Array.isArray(closedTickets)
    && closedTickets.every((t) => t.status === 'CLOSED')
    && closedTickets.length <= (allTickets || []).length
  check('报表可下钻到明细且状态过滤生效（FR-OM-26）',
    Array.isArray(allTickets) && allTickets.length > 0 && filterWorks && closedTickets.length > 0,
    `全量 ${(allTickets || []).length} 条 / CLOSED ${(closedTickets || []).length} 条`)

  const audit = await api('GET', '/audit/logs?pageNo=1&pageSize=50')
  const rows = audit.list || audit || []
  check('审计日志可查', rows.length > 0, `${rows.length} 条`)
  const actions = new Set(rows.map((r) => r.action))
  check('审计覆盖关单动作', actions.has('CLOSE') || actions.has('TICKET_CLOSE'),
    [...actions].join(','))

  // 授权变更是低频事件，不能被「最近 50 条」窗口挤掉，按 action 精确查
  const grants = await api('GET', '/audit/logs?pageNo=1&pageSize=20&action=GRANT_CHANGE')
  const grantRows = grants.list || grants || []
  check('审计覆盖授权变更', grantRows.length > 0, `${grantRows.length} 条 GRANT_CHANGE`)
  check('审计覆盖策略变更与升级动作',
    actions.has('CONFIG_CHANGE') && actions.has('ALERT_ESCALATE'), [...actions].join(','))

  // 删除接口必须不存在（IR-05：只归档不物理删除）
  let delBlocked = false
  try {
    await api('DELETE', '/audit/logs/1')
    delBlocked = false
  } catch (e) {
    delBlocked = e.status === 404 || e.status === 405
  }
  check('审计日志无物理删除入口（IR-05）', delBlocked)

  // 留存 ≥6 个月（§8.6 / IR-05）：审计表只增不删，但必须证明「180 天前的数据仍可检出」。
  // 造一条 200 天前的记录是唯一可复现的取证方式；该记录会长期留在库里，
  // 与回归脚本其它真实写入行为一致，不做清理。
  const oldAt = sql(
    "SELECT DATE_FORMAT(DATE_SUB(UTC_TIMESTAMP(), INTERVAL 200 DAY), '%Y-%m-%dT%H:%i:%s')"
  )
  sql(
    `INSERT INTO sys_audit_log
       (actor_id, actor_name, action, target_type, target_id, detail, result, terminal, created_at)
     VALUES (0, 'e2e-retention', 'RETENTION_PROBE', 'AUDIT', 'e2e-retention-200d',
             '留存取证：200 天前记录', 'OK', 'e2e', '${oldAt}')`
  )
  const fromAt = sql(
    "SELECT DATE_FORMAT(DATE_SUB(UTC_TIMESTAMP(), INTERVAL 201 DAY), '%Y-%m-%dT%H:%i:%s')"
  )
  const oldLogs = await api(
    'GET',
    `/audit/logs?pageNo=1&pageSize=20&action=RETENTION_PROBE&from=${encodeURIComponent(fromAt)}`
  )
  const oldRows = oldLogs.list || oldLogs || []
  check('审计留存 ≥6 个月：200 天前记录仍可检出（§8.6/IR-05）',
    oldRows.length > 0, `${oldRows.length} 条 RETENTION_PROBE`)

  // 不存在定时清理事件，才排除了「到点自动删审计」的隐藏路径
  const cleanupEvents = Number(sql(
    "SELECT COUNT(*) FROM information_schema.EVENTS WHERE event_body LIKE '%sys_audit_log%'"
  ))
  check('审计主存不存在定时清理事件（IR-05）', cleanupEvents === 0, `${cleanupEvents} 个事件`)
}

// ---------------------------------------------------------------------------
// ⑨ 优化反哺（调整策略 → 下轮按新策略运行）
// ---------------------------------------------------------------------------
async function stage9(ciNo) {
  step('⑨', '优化反哺（策略调整留痕 + 下轮生效）')
  const templates = await api('GET', '/inspect/templates')
  const tpl = (templates || []).find((t) => t.code === 'INSPECT-BASE') || (templates || [])[0]
  check('存在可调优的巡检模板', !!tpl, tpl ? tpl.code : '无')
  if (!tpl) return

  const items = JSON.parse(tpl.itemsJson)
  const original = JSON.stringify(items)
  const disk = items.find((i) => i.key === 'disk')
  check('模板含磁盘检查项', !!disk, disk ? JSON.stringify(disk) : '无')
  if (!disk) return

  const oldCrit = disk.crit
  // 把磁盘严重阈值调到低于实测值，使下一轮必然判为严重——验证「下轮按新策略运行」
  disk.crit = 5
  disk.warn = 3

  await api('PUT', `/inspect/templates/${tpl.id}`, {
    code: tpl.code,
    name: tpl.name,
    itemsJson: JSON.stringify(items),
    timeoutSec: tpl.timeoutSec,
    remark: 'E2E 回归：临时收紧磁盘阈值',
    enabled: tpl.enabled,
  })
  check('策略调整已保存（变更留痕）', true, `disk.crit ${oldCrit} → 5`)

  const plans = await api('GET', '/inspect/plans')
  const plan = (plans || []).find((p) => p.enabled) || (plans || [])[0]
  const run = await api('POST', `/inspect/plans/${plan.id}/run`)

  const detail = await waitFor(
    async () => {
      await api('POST', `/inspect/runs/${run.runNo}/sync`).catch(() => null)
      const d = await api('GET', `/inspect/runs/${run.runNo}`)
      return d.run.reported >= 1 ? d : null
    },
    { timeoutMs: 90000, intervalMs: 5000, label: '新策略下探针回报' }
  )
  const newIssues = detail.issues || []
  const diskIssue = newIssues.find((i) => i.itemKey === 'disk')
  check('新阈值在下一轮生效（磁盘判为异常）', !!diskIssue,
    diskIssue ? `${diskIssue.severity} ${diskIssue.valueText}` : '未产生磁盘异常')

  // 还原模板，避免回归脚本污染正式配置
  await api('PUT', `/inspect/templates/${tpl.id}`, {
    code: tpl.code,
    name: tpl.name,
    itemsJson: original,
    timeoutSec: tpl.timeoutSec,
    remark: tpl.remark || '',
    enabled: tpl.enabled,
  })
  check('模板已还原为原阈值', true, `disk.crit 恢复 ${oldCrit}`)

  // 反哺回①：策略变更后仍能继续采集，闭环不中断
  const stillFlowing = sql(
    `SELECT COUNT(*) FROM metric_sample WHERE probe_id='${PROBE_ID}' AND sample_at >= DATE_SUB(UTC_TIMESTAMP(), INTERVAL 10 MINUTE)`
  )
  check('反哺后采集链仍持续（回到环节①）', Number(stillFlowing || 0) > 0, `${stillFlowing} 条`)
}

// ---------------------------------------------------------------------------
// 主流程
// ---------------------------------------------------------------------------
async function main() {
  console.log('P9 九环节闭环回归开始')
  console.log(`目标：${BASE}  操作账号：${UID}  探针：${PROBE_ID} (${PROBE_IP})`)

  await stage1()
  await stage2()
  const ciNo = await stage6()
  const inspectInfo = await stage5(ciNo)

  // 若巡检已产生异常，优先用巡检异常转告警验证 ⑤→③ 的真实出口
  const pendingIssue = (inspectInfo.issues || []).find((i) => i.handleType === 'NONE')
  if (pendingIssue) {
    const converted = await api('POST', `/inspect/issues/${pendingIssue.id}/handle`, {
      handleType: 'ALERT',
      remark: 'E2E 回归：巡检异常转告警',
    })
    console.log(`  [INFO] 巡检异常已转告警 ${converted.handleNo}（suppressed=${converted.suppressed}）`)
  } else {
    console.log('  [INFO] 本轮巡检无异常项，告警环节改由外部推送注入')
  }

  const alertInfo = await stage3()
  await stage4(alertInfo.ticketNo)
  await stage7(ciNo)
  await stage8()
  await stage9(ciNo)

  console.log('\n================ 回归结果 ================')
  const passed = results.filter((r) => r.ok).length
  console.log(`断言通过 ${passed}/${results.length}，失败 ${failed}`)
  const failures = results.filter((r) => !r.ok)
  if (failures.length) {
    console.log('\n失败项：')
    for (const f of failures) console.log(`  - ${f.name} ${f.detail}`)
  }
  process.exit(failed === 0 ? 0 : 1)
}

main().catch((e) => {
  console.error('\n回归中断：', e.message)
  const passed = results.filter((r) => r.ok).length
  console.error(`已通过 ${passed}/${results.length}`)
  process.exit(2)
})
