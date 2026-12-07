<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { fetchAlertConvergence, fetchReportDrill, fetchTicketReport } from '@/api/report'

/**
 * 报表中心（FR-OM-24~26）。
 *
 * 口径全部取状态流转时间戳（后端 ticket_operation），页面只做展示；
 * 每个指标都可下钻到工单明细，避免「报表和明细对不上」。
 */
const range = ref([])
const loading = ref(false)
const report = ref(null)
const convergence = ref(null)
const convergenceLoading = ref(false)
const note = computed(() => report.value?.note || '')
const convergenceNote = computed(() => convergence.value?.note || '')

const drill = reactive({ open: false, loading: false, rows: [], title: '' })

function params() {
  if (!range.value || range.value.length !== 2) return {}
  return { from: range.value[0], to: range.value[1] }
}

async function load() {
  loading.value = true
  try {
    report.value = await fetchTicketReport(params())
  } finally {
    loading.value = false
  }
}

async function loadConvergence() {
  convergenceLoading.value = true
  try {
    convergence.value = await fetchAlertConvergence()
  } catch {
    // 网关不可用时不影响工单报表
  } finally {
    convergenceLoading.value = false
  }
}

async function openDrill(title, status) {
  drill.open = true
  drill.title = title
  drill.loading = true
  try {
    drill.rows = (await fetchReportDrill({ ...params(), status: status || undefined })) || []
  } finally {
    drill.loading = false
  }
}

/** 速率展示：分母为 0 时显示「—」，不把 0 渲染成 0% 反而误导 */
function rate(part, total) {
  if (!total) return '—'
  return `${Math.round((part / total) * 100)}%`
}

function minutesText(m) {
  if (!m) return '—'
  return m >= 60 ? `${(m / 60).toFixed(1)} 小时` : `${m} 分钟`
}

function fmt(t) {
  return t ? t.replace('T', ' ').slice(0, 19) : '—'
}

function percent(v) {
  if (v === null || v === undefined) return '—'
  return `${Math.round(v * 100)}%`
}

onMounted(() => {
  load()
  loadConvergence()
})
</script>

<template>
  <div class="page">
    <header class="head">
      <div>
        <h1>报表中心</h1>
        <p>指标取工单流转时间戳，可逐项下钻核对；默认最近 30 天</p>
      </div>
      <div class="tools">
        <el-date-picker
          v-model="range"
          type="datetimerange"
          value-format="YYYY-MM-DDTHH:mm:ss"
          start-placeholder="开始时间"
          end-placeholder="结束时间"
          class="picker"
        />
        <el-button type="primary" plain @click="load">查询</el-button>
      </div>
    </header>

    <el-alert v-if="note" :title="note" type="warning" :closable="false" show-icon />

    <section v-loading="loading" class="stats">
      <div class="stat" @click="openDrill('区间内新建工单')">
        <span class="label">新建工单</span>
        <b class="value">{{ report?.actions.created ?? 0 }}</b>
        <small class="hint">点击下钻</small>
      </div>
      <div class="stat" @click="openDrill('已关闭工单', 'CLOSED')">
        <span class="label">已关闭</span>
        <b class="value">{{ report?.actions.closed ?? 0 }}</b>
        <small class="hint">闭环终点</small>
      </div>
      <div class="stat" @click="openDrill('待派单工单', 'PENDING_DISPATCH')">
        <span class="label">待派单（当前）</span>
        <b class="value">{{ report?.actions.dispatched ?? 0 }}</b>
        <small class="hint">区间内派单次数</small>
      </div>
      <div class="stat">
        <span class="label">响应达标率</span>
        <b class="value">
          {{ rate(report?.sla.onTime ?? 0, (report?.sla.onTime ?? 0) + (report?.sla.late ?? 0)) }}
        </b>
        <small class="hint">
          达标 {{ report?.sla.onTime ?? 0 }} / 超时 {{ report?.sla.late ?? 0 }}
        </small>
      </div>
      <div class="stat">
        <span class="label">平均响应</span>
        <b class="value">{{ minutesText(report?.sla.avgResponseMinutes) }}</b>
        <small class="hint">建单 → 首次响应</small>
      </div>
      <div class="stat">
        <span class="label">平均闭环</span>
        <b class="value">{{ minutesText(report?.sla.avgCloseMinutes) }}</b>
        <small class="hint">建单 → 关闭</small>
      </div>
      <div class="stat">
        <span class="label">未响应超期</span>
        <b class="value bad">{{ report?.sla.overdueOpen ?? 0 }}</b>
        <small class="hint">需要立即跟进</small>
      </div>
      <div class="stat">
        <span class="label">满意度</span>
        <b class="value">
          {{ report?.acceptance.count ? report.acceptance.avgRating.toFixed(1) : '—' }}
        </b>
        <small class="hint">
          已评价 {{ report?.acceptance.count ?? 0 }}，满意
          {{ report?.acceptance.satisfied ?? 0 }}
        </small>
      </div>
    </section>

    <section class="grid">
      <el-card shadow="never" class="card">
        <template #header><b>按级别分布</b></template>
        <div v-if="!report?.byPriority?.length" class="muted">区间内无数据</div>
        <div v-for="b in report?.byPriority || []" :key="b.key" class="bar-row">
          <span class="bar-key">P{{ b.key }}</span>
          <el-progress
            :percentage="Math.round((b.count / Math.max(1, report.actions.created)) * 100)"
            :stroke-width="12"
            :show-text="false"
            class="bar"
          />
          <span class="bar-val">{{ b.count }}</span>
        </div>
      </el-card>

      <el-card shadow="never" class="card">
        <template #header><b>按来源分布</b></template>
        <div v-if="!report?.bySource?.length" class="muted">区间内无数据</div>
        <div v-for="b in report?.bySource || []" :key="b.key" class="bar-row">
          <span class="bar-key">{{
            b.key === 'ALERT' ? '告警转单' : b.key === 'SELF_SERVICE' ? '员工自助' : b.key
          }}</span>
          <el-progress
            :percentage="Math.round((b.count / Math.max(1, report.actions.created)) * 100)"
            :stroke-width="12"
            :show-text="false"
            color="#1a9c5b"
            class="bar"
          />
          <span class="bar-val">{{ b.count }}</span>
        </div>
      </el-card>

      <el-card shadow="never" class="card">
        <template #header><b>当前在办负载（Top 20）</b></template>
        <div v-if="!report?.workload?.length" class="muted">没有在办工单</div>
        <div v-for="b in report?.workload || []" :key="b.key" class="bar-row">
          <span class="bar-key">{{ b.key }}</span>
          <el-progress
            :percentage="Math.round((b.count / Math.max(1, report.workload[0].count)) * 100)"
            :stroke-width="12"
            :show-text="false"
            color="#d98600"
            class="bar"
          />
          <span class="bar-val">{{ b.count }}</span>
        </div>
      </el-card>
    </section>

    <!-- 告警收敛前后对比（FR-OM-25）：口径 = ∑occur_count vs COUNT(*)，抑制单独统计 -->
    <el-card v-loading="convergenceLoading" shadow="never" class="card">
      <template #header><b>告警收敛前后对比</b></template>
      <el-alert v-if="convergenceNote" :title="convergenceNote" type="info" :closable="false" show-icon class="conv-note" />
      <div class="conv">
        <div class="conv-cell">
          <span class="conv-label">原始事件数</span>
          <b class="conv-value">{{ convergence?.rawEvents ?? 0 }}</b>
          <small class="conv-hint">合并前，∑ occur_count</small>
        </div>
        <div class="conv-cell">
          <span class="conv-label">收敛后条数</span>
          <b class="conv-value">{{ convergence?.alerts ?? 0 }}</b>
          <small class="conv-hint">去重 + 合并 + 抑制后</small>
        </div>
        <div class="conv-cell">
          <span class="conv-label">降噪率</span>
          <b class="conv-value ok">{{ percent(convergence?.reductionRate) }}</b>
          <small class="conv-hint">1 − 收敛后 / 原始</small>
        </div>
        <div class="conv-cell">
          <span class="conv-label">被抑制 / 静默</span>
          <b class="conv-value">{{ convergence?.suppressed ?? 0 }}</b>
          <small class="conv-hint">未外发，原因见告警详情</small>
        </div>
      </div>
      <el-table
        v-if="convergence?.suppressedSamples?.length"
        :data="convergence.suppressedSamples"
        size="small"
        class="conv-table"
      >
        <el-table-column prop="alertNo" label="告警号" width="155" />
        <el-table-column label="级别" width="70">
          <template #default="{ row }">P{{ row.level }}</template>
        </el-table-column>
        <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
        <el-table-column label="未外发原因" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ row.suppressReason || '—' }}</template>
        </el-table-column>
        <el-table-column label="合并次数" width="90">
          <template #default="{ row }">×{{ row.occurCount }}</template>
        </el-table-column>
      </el-table>
      <div v-else class="muted">没有被抑制/静默的告警样本</div>
    </el-card>

    <el-drawer v-model="drill.open" size="760px" :title="`${drill.title} · 明细`">
      <el-table v-loading="drill.loading" :data="drill.rows" stripe size="small">
        <el-table-column prop="ticketNo" label="工单号" width="170" />
        <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
        <el-table-column label="级别" width="70">
          <template #default="{ row }">P{{ row.priority }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="150" />
        <el-table-column label="建单时间" width="170">
          <template #default="{ row }">{{ fmt(row.createdAt) }}</template>
        </el-table-column>
        <template #empty><span class="muted">该条件下没有工单</span></template>
      </el-table>
    </el-drawer>
  </div>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 14px; }
.head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; flex-wrap: wrap; }
.head h1 { margin: 0 0 4px; font-size: 19px; color: #0e1a2b; }
.head p { margin: 0; font-size: 12.5px; color: #8794a8; }
.tools { display: flex; gap: 10px; align-items: center; }
.picker { width: 380px; }
.stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; }
.stat { background: #fff; border: 1px solid #e4eaf4; border-radius: 10px; padding: 12px 14px; display: flex; flex-direction: column; gap: 6px; cursor: pointer; }
.stat:hover { border-color: #b9d3ff; }
.stat .label { font-size: 12px; color: #8794a8; }
.stat .value { font-size: 20px; color: #0e1a2b; line-height: 1; }
.stat .value.bad { color: #d64545; }
.stat .hint { font-size: 11px; color: #93a2b6; }
.grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.card { border: 1px solid #e4eaf4; border-radius: 10px; }
.bar-row { display: flex; align-items: center; gap: 10px; margin-bottom: 8px; }
.bar-key { width: 90px; font-size: 12.5px; color: #3c4b60; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.bar { flex: 1; }
.bar-val { width: 40px; text-align: right; font-size: 12.5px; color: #0e1a2b; }
.muted { color: #93a2b6; font-size: 12.5px; }
.conv-note { margin-bottom: 10px; }
.conv { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; }
.conv-cell { background: #fafcff; border: 1px solid #eef2f9; border-radius: 8px; padding: 10px 12px; display: flex; flex-direction: column; gap: 4px; }
.conv-label { font-size: 12px; color: #8794a8; }
.conv-value { font-size: 20px; color: #0e1a2b; line-height: 1.1; }
.conv-value.ok { color: #1a9c5b; }
.conv-hint { font-size: 11px; color: #93a2b6; }
.conv-table { margin-top: 12px; }
@media (max-width: 1280px) {
  .stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .grid { grid-template-columns: 1fr; }
}
</style>
