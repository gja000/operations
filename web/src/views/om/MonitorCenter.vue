<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import echarts from '@/charts/echarts'
import { fetchMonitorOverview, fetchSeries, fetchTopology } from '@/api/monitor'

/**
 * OM 监控中心（FR-OM-01~05）。
 *
 * 口径约定：
 *  - 指标聚合方式与阈值来自后端 monitor_view，前端只负责展示，不自行判定告警级别；
 *  - 曲线、概览、拓扑全部受数据可见范围约束，越权时后端直接返回空集，页面显示「暂无采集数据」
 *    而不是伪造健康状态；
 *  - 拓扑节点来自 CMDB 依赖关系（FR-OM-04），不使用指标表自造拓扑。
 */

const RANGE_OPTIONS = [
  { label: '最近 1 小时', value: 3600 },
  { label: '最近 6 小时', value: 21600 },
  { label: '最近 24 小时', value: 86400 },
  { label: '最近 7 天', value: 604800 },
]

const STEP_OPTIONS = [
  { label: '原始粒度', value: 0 },
  { label: '5 分钟', value: 300 },
  { label: '15 分钟', value: 900 },
  { label: '1 小时', value: 3600 },
]

const tab = ref('trend')
const loading = ref(false)
const views = ref([])
const dashboards = ref([])
const overview = reactive({ list: [], totalHosts: 0, hasData: false, dataFrom: null })

const metric = ref('cpu_usage')
const rangeSec = ref(3600)
const stepSec = ref(0)
const sourceIp = ref('')

const seriesState = reactive({ points: [], unit: '', truncated: 0, loading: false })
const latest = ref([])

const topo = reactive({ nodes: [], edges: [], truncated: false, totalNodes: 0, loading: false })
const topoKeyword = ref('')

const chartRef = ref(null)
const topoRef = ref(null)
let chart = null
let topoChart = null

/** 当前选中视图的口径（单位、阈值、聚合方式） */
const activeView = computed(() => views.value.find((v) => v.metric === metric.value) || null)

/** 有数据且存在告警档位的主机，按档位降序 */
const alertHosts = computed(() =>
  latest.value
    .filter((m) => m.level > 0)
    .sort((a, b) => b.level - a.level || String(a.hostname).localeCompare(String(b.hostname)))
)

const filteredTopo = computed(() => {
  const kw = topoKeyword.value.trim().toLowerCase()
  if (!kw) return topo
  const nodes = topo.nodes.filter(
    (n) =>
      (n.name || '').toLowerCase().includes(kw) ||
      (n.ciNo || '').toLowerCase().includes(kw) ||
      (n.ip || '').toLowerCase().includes(kw)
  )
  const ids = new Set(nodes.map((n) => n.ciId))
  const edges = topo.edges.filter((e) => ids.has(e.fromCiId) && ids.has(e.toCiId))
  return { ...topo, nodes, edges }
})

function fmtValue(value, unit) {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  if (unit === 'bytes') {
    const units = ['B', 'KB', 'MB', 'GB', 'TB']
    let v = Number(value)
    let i = 0
    while (v >= 1024 && i < units.length - 1) {
      v /= 1024
      i += 1
    }
    return `${v.toFixed(1)} ${units[i]}`
  }
  return Number(value).toFixed(2)
}

function fmtTime(value) {
  if (!value) return '—'
  return value.replace('T', ' ').replace('Z', '').slice(0, 19)
}

function levelClass(level) {
  return level === 2 ? 'crit' : level === 1 ? 'warn' : 'ok'
}

async function loadOverview() {
  loading.value = true
  try {
    const data = await fetchMonitorOverview(0)
    views.value = data.views || []
    dashboards.value = data.dashboards || []
    Object.assign(overview, {
      list: data.overview?.list || [],
      totalHosts: data.overview?.totalHosts || 0,
      hasData: !!data.overview?.hasData,
      dataFrom: data.overview?.dataFrom || null,
    })
    if (!views.value.some((v) => v.metric === metric.value) && views.value.length) {
      metric.value = views.value[0].metric
    }
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '监控概览加载失败')
  } finally {
    loading.value = false
  }
}

async function loadLatest() {
  try {
    // metrics 留空表示取全部启用视图的指标，由后端按视图口径决定
    const rows = await fetchLatestMetrics({ withinSec: 900 })
    latest.value = rows || []
  } catch (e) {
    // 最新值只用于辅助着色，失败不阻断主视图
    latest.value = []
  }
}

async function loadSeries() {
  if (!metric.value) return
  seriesState.loading = true
  try {
    const to = Date.now()
    const from = to - rangeSec.value * 1000
    const data = await fetchSeries({
      metric: metric.value,
      sourceIp: sourceIp.value.trim() || undefined,
      fromTs: from,
      toTs: to,
      stepSec: stepSec.value,
    })
    seriesState.points = data?.points || []
    seriesState.unit = data?.unit || ''
    seriesState.truncated = data?.truncated || 0
    renderSeries()
    if (seriesState.truncated > 0) {
      ElMessage.warning(`数据点超出上限，已按粒度抽样（丢弃 ${seriesState.truncated} 点）`)
    }
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '曲线加载失败')
  } finally {
    seriesState.loading = false
  }
}

function renderSeries() {
  if (!chartRef.value) return
  if (!chart) {
    chart = echarts.init(chartRef.value)
  }
  const view = activeView.value
  const data = seriesState.points.map((p) => [p.ts, p.value])

  const markLines = []
  if (view?.hasWarn) {
    markLines.push({ yAxis: view.warnThreshold, name: '警告', lineStyle: { color: '#e6a23c' } })
  }
  if (view?.hasCrit) {
    markLines.push({ yAxis: view.critThreshold, name: '严重', lineStyle: { color: '#f56c6c' } })
  }

  chart.setOption(
    {
      grid: { left: 56, right: 24, top: 32, bottom: 44 },
      tooltip: { trigger: 'axis', valueFormatter: (v) => fmtValue(v, view?.unit) },
      xAxis: { type: 'time', axisLabel: { color: '#8794a8' } },
      yAxis: {
        type: 'value',
        name: view?.unit || '',
        axisLabel: { color: '#8794a8' },
        splitLine: { lineStyle: { color: '#eef2f8' } },
      },
      series: [
        {
          name: view?.viewName || metric.value,
          type: 'line',
          smooth: true,
          showSymbol: false,
          lineStyle: { width: 2, color: '#2f86ff' },
          areaStyle: { color: 'rgba(47,134,255,0.10)' },
          data,
          markLine: markLines.length
            ? { silent: true, symbol: 'none', label: { formatter: '{b}' }, data: markLines }
            : undefined,
        },
      ],
    },
    true
  )
}

async function loadTopology() {
  topo.loading = true
  try {
    const data = await fetchTopology()
    Object.assign(topo, {
      nodes: data?.nodes || [],
      edges: data?.edges || [],
      truncated: !!data?.truncated,
      totalNodes: data?.totalNodes || 0,
    })
    await nextTick()
    renderTopology()
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '拓扑加载失败')
  } finally {
    topo.loading = false
  }
}

function nodeColor(node) {
  if (node.level === 2) return '#f56c6c'
  if (node.level === 1) return '#e6a23c'
  if (node.status === 'ALERT') return '#f56c6c'
  if (node.status === 'OFFLINE') return '#909399'
  return '#2f86ff'
}

function renderTopology() {
  if (!topoRef.value) return
  if (!topoChart) {
    topoChart = echarts.init(topoRef.value)
  }
  const { nodes, edges } = filteredTopo.value

  topoChart.setOption(
    {
      tooltip: {
        formatter: (p) => {
          if (p.dataType === 'edge') return `${p.data.relationType || ''}`
          const n = p.data.raw
          if (!n) return p.name
          const lines = [`<b>${n.name}</b>`, `${n.ciType} / ${n.ciNo}`]
          if (n.ip) lines.push(`IP：${n.ip}`)
          lines.push(`状态：${n.status}　健康分：${n.healthScore}`)
          if (n.cpu !== null && n.cpu !== undefined) lines.push(`CPU：${fmtValue(n.cpu, '%')}%`)
          if (n.mem !== null && n.mem !== undefined) lines.push(`内存：${fmtValue(n.mem, '%')}%`)
          if (n.disk !== null && n.disk !== undefined) lines.push(`磁盘：${fmtValue(n.disk, '%')}%`)
          if (n.sampleAt) lines.push(`采样：${fmtTime(n.sampleAt)}`)
          return lines.join('<br/>')
        },
      },
      series: [
        {
          type: 'graph',
          layout: 'force',
          roam: true,
          draggable: true,
          force: { repulsion: 260, edgeLength: 130, gravity: 0.08 },
          label: { show: true, position: 'right', fontSize: 11, color: '#3c4b60' },
          edgeSymbol: ['none', 'arrow'],
          edgeSymbolSize: 6,
          lineStyle: { color: '#c8d6ea', width: 1.2, curveness: 0.06 },
          emphasis: { focus: 'adjacency', lineStyle: { width: 2.4 } },
          data: nodes.map((n) => ({
            id: String(n.ciId),
            name: n.name,
            raw: n,
            symbolSize: n.ciType === 'APPLICATION' ? 40 : 26,
            itemStyle: { color: nodeColor(n) },
          })),
          links: edges.map((e) => ({
            source: String(e.fromCiId),
            target: String(e.toCiId),
            relationType: e.relationType,
          })),
        },
      ],
    },
    true
  )
}

function onResize() {
  chart?.resize()
  topoChart?.resize()
}

watch(tab, (val) => {
  if (val === 'topo' && !topo.nodes.length && !topo.loading) {
    loadTopology()
  } else if (val === 'topo') {
    nextTick(renderTopology)
  } else {
    nextTick(renderSeries)
  }
})

watch([metric, rangeSec, stepSec], () => {
  if (tab.value === 'trend') loadSeries()
})

watch(filteredTopo, () => {
  if (tab.value === 'topo') nextTick(renderTopology)
})

onMounted(async () => {
  await loadOverview()
  loadLatest()
  await nextTick()
  loadSeries()
  window.addEventListener('resize', onResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  chart?.dispose()
  topoChart?.dispose()
  chart = null
  topoChart = null
})
</script>

<template>
  <div class="monitor">
    <section class="view-cards">
      <article
        v-for="v in overview.list"
        :key="v.viewCode"
        class="view-card"
        :class="levelClass(v.critCount > 0 ? 2 : v.warnCount > 0 ? 1 : 0)"
      >
        <header>
          <span class="name">{{ v.viewName }}</span>
          <span class="unit">{{ v.unit }}</span>
        </header>
        <div class="value">{{ fmtValue(v.avgValue, v.unit) }}</div>
        <div class="sub">
          峰值 {{ fmtValue(v.maxValue, v.unit) }} · {{ v.hostCount }} 台
        </div>
        <div class="tags">
          <span class="warn">警告 {{ v.warnCount }}</span>
          <span class="crit">严重 {{ v.critCount }}</span>
        </div>
      </article>
      <article v-if="!loading && !overview.list.length" class="empty-card">
        暂无采集数据：请确认探针已注册并上报，或当前账号无可见资产
      </article>
    </section>

    <div class="meta-line">
      <span>主机 {{ overview.totalHosts }} 台</span>
      <span v-if="overview.dataFrom">数据起点 {{ fmtTime(overview.dataFrom) }}</span>
      <span v-else>数据起点 —</span>
      <el-button text size="small" :loading="loading" @click="loadOverview">刷新</el-button>
    </div>

    <el-tabs v-model="tab" class="tabs">
      <el-tab-pane label="指标趋势" name="trend">
        <div class="toolbar">
          <el-select v-model="metric" size="small" style="width: 160px">
            <el-option v-for="v in views" :key="v.metric" :label="v.viewName" :value="v.metric" />
          </el-select>
          <el-select v-model="rangeSec" size="small" style="width: 130px">
            <el-option v-for="r in RANGE_OPTIONS" :key="r.value" :label="r.label" :value="r.value" />
          </el-select>
          <el-select v-model="stepSec" size="small" style="width: 120px">
            <el-option v-for="s in STEP_OPTIONS" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
          <el-input
            v-model="sourceIp"
            size="small"
            style="width: 200px"
            placeholder="资产 IP（可选，下钻单机）"
            clearable
            @keyup.enter="loadSeries"
          />
          <el-button size="small" type="primary" :loading="seriesState.loading" @click="loadSeries">
            查询
          </el-button>
          <span v-if="activeView" class="threshold-hint">
            口径：{{ activeView.agg }}
            <template v-if="activeView.hasWarn"> · 警告 ≥ {{ activeView.warnThreshold }}{{ activeView.unit }}</template>
            <template v-if="activeView.hasCrit"> · 严重 ≥ {{ activeView.critThreshold }}{{ activeView.unit }}</template>
          </span>
        </div>

        <div v-show="seriesState.points.length" ref="chartRef" class="chart"></div>
        <el-empty
          v-if="!seriesState.points.length && !seriesState.loading"
          description="暂无采集数据：该时间范围内没有指标样本"
          :image-size="72"
        />
      </el-tab-pane>

      <el-tab-pane label="拓扑视图" name="topo">
        <div class="toolbar">
          <el-input
            v-model="topoKeyword"
            size="small"
            style="width: 240px"
            placeholder="按名称 / 编号 / IP 过滤"
            clearable
          />
          <el-button size="small" :loading="topo.loading" @click="loadTopology">刷新拓扑</el-button>
          <span class="threshold-hint">
            节点 {{ filteredTopo.nodes.length }} · 关系 {{ filteredTopo.edges.length }}
          </span>
        </div>
        <el-alert
          v-if="topo.truncated"
          type="warning"
          :closable="false"
          show-icon
          title="可见资产超过 800 个，拓扑已截断，请收敛数据范围后查看"
          class="alert-gap"
        />
        <div v-show="filteredTopo.nodes.length" ref="topoRef" class="chart chart-tall"></div>
        <el-empty
          v-if="!filteredTopo.nodes.length && !topo.loading"
          description="暂无可见资产节点"
          :image-size="72"
        />
      </el-tab-pane>
    </el-tabs>

    <section class="host-alerts">
      <header>
        <h4>指标异常主机</h4>
        <span class="hint">取最近 15 分钟最新样本，按后端视图阈值判定档位</span>
      </header>
      <el-table :data="alertHosts" size="small" empty-text="暂无指标异常主机">
        <el-table-column label="主机" min-width="160">
          <template #default="{ row }">{{ row.hostname || row.probeId }}</template>
        </el-table-column>
        <el-table-column prop="sourceIp" label="IP" width="140" />
        <el-table-column prop="metric" label="指标" width="160" />
        <el-table-column label="当前值" width="120">
          <template #default="{ row }">{{ fmtValue(row.value, row.unit) }}{{ row.unit === '%' ? '%' : '' }}</template>
        </el-table-column>
        <el-table-column label="档位" width="90">
          <template #default="{ row }">
            <el-tag :type="row.level === 2 ? 'danger' : 'warning'" size="small">
              {{ row.level === 2 ? '严重' : '警告' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="采样时间" width="170">
          <template #default="{ row }">{{ fmtTime(row.sampleAt) }}</template>
        </el-table-column>
      </el-table>
    </section>
  </div>
</template>

<style scoped>
.monitor {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.view-cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: 12px;
}

.view-card {
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 10px;
  padding: 14px 16px;
  border-left: 3px solid #2f86ff;
}

.view-card.warn {
  border-left-color: #e6a23c;
}

.view-card.crit {
  border-left-color: #f56c6c;
}

.view-card header {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
}

.view-card .name {
  font-size: 13px;
  color: #3c4b60;
  font-weight: 600;
}

.view-card .unit {
  font-size: 11px;
  color: #9aa8bd;
}

.view-card .value {
  margin: 8px 0 4px;
  font-size: 24px;
  font-weight: 700;
  color: #0e1a2b;
  letter-spacing: 0.5px;
}

.view-card .sub {
  font-size: 11.5px;
  color: #8794a8;
}

.view-card .tags {
  display: flex;
  gap: 14px;
  margin-top: 8px;
  font-size: 11.5px;
}

.view-card .tags .warn {
  color: #b7791f;
}

.view-card .tags .crit {
  color: #c53030;
}

.empty-card {
  grid-column: 1 / -1;
  padding: 22px;
  text-align: center;
  color: #8794a8;
  font-size: 13px;
  background: #fff;
  border: 1px dashed #d7e0ee;
  border-radius: 10px;
}

.meta-line {
  display: flex;
  align-items: center;
  gap: 18px;
  font-size: 12px;
  color: #8794a8;
}

.tabs {
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 10px;
  padding: 6px 14px 14px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.threshold-hint {
  font-size: 12px;
  color: #8794a8;
}

.chart {
  width: 100%;
  height: 340px;
}

.chart-tall {
  height: 460px;
}

.alert-gap {
  margin-bottom: 10px;
}

.host-alerts {
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 10px;
  padding: 14px 16px;
}

.host-alerts header {
  display: flex;
  align-items: baseline;
  gap: 12px;
  margin-bottom: 10px;
}

.host-alerts h4 {
  margin: 0;
  font-size: 13.5px;
  color: #0e1a2b;
}

.host-alerts .hint {
  font-size: 11.5px;
  color: #9aa8bd;
}
</style>
