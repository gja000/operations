<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  fetchAlert,
  fetchAlerts,
  fetchAlertStats,
  fetchEscalationPolicies,
  fetchEscalations,
  triggerDispatchScan,
  triggerEscalationScan,
  updateEscalationPolicy,
} from '@/api/alert'
import { getUser, hasPermission } from '@/api/session'

/**
 * OM 告警中心（FR-OM-06~10 的读取与处置入口）。
 *
 * 展示的是「收敛后」的告警：一条记录可能已合并多次（occurCount），
 * 被依赖抑制或维护窗口静默的告警也会出现在列表里但状态不同，
 * 便于运维回溯"哪些告警没有外发、为什么没外发"，而不是让它们凭空消失。
 */

const user = getUser('om')
const canHandle = computed(() => hasPermission(user, 'alert:handle'))

const LEVEL_TEXT = { 0: 'P0', 1: 'P1', 2: 'P2', 3: 'P3', 4: 'P4' }
const LEVEL_TAG = { 0: 'danger', 1: 'warning', 2: 'warning', 3: 'info', 4: 'info' }
const LEVEL_DESC = { 0: '致命', 1: '严重', 2: '一般', 3: '轻微', 4: '提示' }

const STATUS_TEXT = {
  0: '待通知',
  1: '待成单',
  2: '已成单',
  3: '被抑制',
  4: '维护静默',
}
const STATUS_TAG = { 0: 'warning', 1: 'primary', 2: 'success', 3: 'info', 4: 'info' }

const loading = ref(false)
const error = ref('')
const rows = ref([])
const total = ref(0)

const statsLoading = ref(false)
const stats = reactive({ total: 0, pendingNotify: 0, notified: 0, ticketed: 0, suppressed: 0, byLevel: {} })
const scanning = ref(false)

const query = reactive({
  keyword: '',
  level: -1,
  status: -1,
  pageNo: 1,
  pageSize: 20,
})

const ticketCount = computed(() => stats.ticketed || 0)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const page = await fetchAlerts({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      level: query.level,
      status: query.status,
      keyword: query.keyword || undefined,
    })
    rows.value = page.list || []
    total.value = page.total || 0
  } catch (e) {
    error.value = e?.response?.data?.message || e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadStats() {
  statsLoading.value = true
  try {
    const s = await fetchAlertStats()
    Object.assign(stats, {
      total: s.total || 0,
      pendingNotify: s.pendingNotify || 0,
      notified: s.notified || 0,
      ticketed: s.ticketed || 0,
      suppressed: s.suppressed || 0,
      byLevel: s.byLevel || {},
    })
  } catch (e) {
    ElMessage.warning(e?.response?.data?.message || '统计加载失败')
  } finally {
    statsLoading.value = false
  }
}

function search() {
  query.pageNo = 1
  load()
  loadStats()
}

function reset() {
  query.keyword = ''
  query.level = -1
  query.status = -1
  query.pageNo = 1
  load()
  loadStats()
}

function onPageChange(page) {
  query.pageNo = page
  load()
}

function onSizeChange(size) {
  query.pageSize = size
  query.pageNo = 1
  load()
}

async function runScan() {
  scanning.value = true
  try {
    const r = await triggerDispatchScan()
    ElMessage.success(`扫描完成：待处理 ${r.scanned}、通知 ${r.notified}、成单 ${r.ticketed}、失败 ${r.failed}`)
    load()
    loadStats()
  } catch (e) {
    // 错误已由拦截器提示
  } finally {
    scanning.value = false
  }
}

/* ---------------- 详情 ---------------- */
const drawer = reactive({ open: false, loading: false, alert: null })

async function openDetail(row) {
  drawer.open = true
  drawer.loading = true
  drawer.alert = null
  try {
    drawer.alert = await fetchAlert(row.alertNo)
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '详情加载失败')
    drawer.open = false
  } finally {
    drawer.loading = false
  }
}

function fmtTime(value) {
  if (!value) return '—'
  return value.replace('T', ' ').replace('Z', '').slice(0, 19)
}

/**
 * 未外发原因的可读化（suppress_reason 由网关按原因码写入，见 ADR-001）。
 * 未知原因码原样展示，避免前端猜测语义导致与后端口径漂移。
 */
function suppressReasonText(reason) {
  if (!reason) return '—'
  if (reason === 'HIGHER_LEVEL_ACTIVE') return '同源已存在更高级别活跃告警'
  if (reason.startsWith('UPSTREAM_ACTIVE')) {
    const ip = reason.slice('UPSTREAM_ACTIVE:'.length)
    return ip ? `上游资产故障未恢复（${ip}），本条为下游衍生告警` : '上游资产故障未恢复，本条为下游衍生告警'
  }
  if (reason.startsWith('MAINTENANCE:')) return `维护窗口静默：${reason.slice('MAINTENANCE:'.length)}`
  return reason
}

function levelOf(v) {
  return LEVEL_TEXT[v] || `P${v}`
}

/* ---------------- 未响应升级（FR-OM-08） ---------------- */
const policies = ref([])
const escalations = ref([])
const escalationLoading = ref(false)
const escalating = ref(false)

const policyDialog = reactive({
  open: false,
  saving: false,
  level: 0,
  afterMinutes: 0,
  escalateRoles: '',
  enabled: true,
})

async function loadEscalation() {
  escalationLoading.value = true
  try {
    const [p, e] = await Promise.all([fetchEscalationPolicies(), fetchEscalations({ limit: 10 })])
    policies.value = p || []
    escalations.value = e || []
  } catch {
    // 无权限或网关不可用时静默，不影响告警列表本身
  } finally {
    escalationLoading.value = false
  }
}

function minutesText(p) {
  if (!p.enabled || p.afterMinutes < 0) return '不升级'
  if (p.afterMinutes === 0) return '立即'
  if (p.afterMinutes < 60) return `${p.afterMinutes} 分钟`
  return `${Math.round(p.afterMinutes / 60)} 小时`
}

function editPolicy(p) {
  policyDialog.level = p.level
  policyDialog.afterMinutes = p.afterMinutes
  policyDialog.escalateRoles = (p.roles || []).join(',')
  policyDialog.enabled = p.enabled
  policyDialog.open = true
}

async function savePolicy() {
  policyDialog.saving = true
  try {
    await updateEscalationPolicy(policyDialog.level, {
      afterMinutes: Number(policyDialog.afterMinutes),
      escalateRoles: policyDialog.escalateRoles,
      enabled: policyDialog.enabled,
    })
    ElMessage.success('升级策略已保存（变更已入审计）')
    policyDialog.open = false
    await loadEscalation()
  } catch {
    // 拦截器已提示
  } finally {
    policyDialog.saving = false
  }
}

async function runEscalationScan() {
  escalating.value = true
  try {
    const r = await triggerEscalationScan()
    ElMessage.success(
      `升级扫描完成：扫描 ${r.scanned}、升级 ${r.escalated}、已响应 ${r.responded}、未到时限 ${r.notDue}、失败 ${r.failed}`,
    )
    await loadEscalation()
  } catch {
    // 拦截器已提示
  } finally {
    escalating.value = false
  }
}

onMounted(() => {
  load()
  loadStats()
  loadEscalation()
})
</script>

<template>
  <div class="alerts">
    <header class="head">
      <div>
        <h1>告警中心</h1>
        <p>收敛后的告警：已按同源去重、时间窗合并、依赖抑制与维护窗口静默处理</p>
      </div>
      <el-button v-if="canHandle" type="primary" plain :loading="scanning" @click="runScan">
        立即扫描并成单
      </el-button>
    </header>

    <section class="stats" v-loading="statsLoading">
      <div class="stat">
        <span class="label">告警总数</span>
        <b class="value">{{ stats.total }}</b>
      </div>
      <div class="stat warn">
        <span class="label">待通知</span>
        <b class="value">{{ stats.pendingNotify }}</b>
      </div>
      <div class="stat">
        <span class="label">待成单</span>
        <b class="value">{{ stats.notified }}</b>
      </div>
      <div class="stat ok">
        <span class="label">已成单</span>
        <b class="value">{{ ticketCount }}</b>
      </div>
      <div class="stat mute">
        <span class="label">被抑制 / 静默</span>
        <b class="value">{{ stats.suppressed }}</b>
      </div>
    </section>

    <section class="levels">
      <div v-for="lv in 5" :key="lv" class="lv" :class="`lv-${lv - 1}`">
        <span class="lv-name">P{{ lv - 1 }} {{ LEVEL_DESC[lv - 1] }}</span>
        <b class="lv-count">{{ stats.byLevel[lv - 1] || 0 }}</b>
      </div>
    </section>

    <!-- 未响应升级（FR-OM-08）：时限权威值在策略表，表缺该级别时用配置兜底并标出来源 -->
    <el-card v-loading="escalationLoading" shadow="never" class="esc">
      <template #header>
        <div class="esc-head">
          <div>
            <b>未响应升级</b>
            <span class="esc-hint">通知后超过时限仍未接单 → 升级给负责人；P4 不强制升级</span>
          </div>
          <div class="esc-ops">
            <el-button v-if="canHandle" size="small" :loading="escalating" plain @click="runEscalationScan">
              立即升级扫描
            </el-button>
          </div>
        </div>
      </template>
      <div class="esc-grid">
        <div v-for="p in policies" :key="p.level" class="esc-cell">
          <div class="esc-lv">P{{ p.level }}</div>
          <div class="esc-min" :class="{ off: !p.enabled || p.afterMinutes < 0 }">{{ minutesText(p) }}</div>
          <div class="esc-role">{{ (p.roles || []).join(' / ') || '未指定' }}</div>
          <div class="esc-src">
            <el-tag v-if="p.source === 'CONFIG'" size="small" type="warning" effect="plain">配置兜底</el-tag>
            <el-tag v-else-if="p.source === 'DISABLED'" size="small" type="info" effect="plain">已停用</el-tag>
            <el-button v-if="canHandle" text size="small" type="primary" @click="editPolicy(p)">调整</el-button>
          </div>
        </div>
      </div>

      <el-table v-if="escalations.length" :data="escalations" size="small" class="esc-table">
        <el-table-column prop="alertNo" label="告警号" width="155" />
        <el-table-column label="级别" width="70">
          <template #default="{ row }">
            <el-tag :type="LEVEL_TAG[row.level]" size="small">{{ levelOf(row.level) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="原因" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">{{ row.reason || '—' }}</template>
        </el-table-column>
        <el-table-column label="升级至" width="150">
          <template #default="{ row }">{{ row.escalateRoles || '—' }}</template>
        </el-table-column>
        <el-table-column label="送达" width="110">
          <template #default="{ row }">
            <el-tag :type="row.outcome === 'NOTIFIED' ? 'success' : 'danger'" size="small" effect="plain">
              {{ row.channels || 'NONE' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="升级时间" width="160">
          <template #default="{ row }">{{ fmtTime(row.escalatedAt) }}</template>
        </el-table-column>
      </el-table>
      <div v-else class="esc-empty">暂无升级记录（达到时限且仍未响应的告警会出现在这里）</div>
    </el-card>

    <section class="filters">
      <el-input
        v-model="query.keyword"
        placeholder="告警号 / 来源 / IP / 标题"
        clearable
        class="f-key"
        @keyup.enter="search"
      />
      <el-select v-model="query.level" class="f-sm">
        <el-option label="全部级别" :value="-1" />
        <el-option v-for="lv in 5" :key="lv" :label="`P${lv - 1} ${LEVEL_DESC[lv - 1]}`" :value="lv - 1" />
      </el-select>
      <el-select v-model="query.status" class="f-sm">
        <el-option label="全部状态" :value="-1" />
        <el-option v-for="(text, code) in STATUS_TEXT" :key="code" :label="text" :value="Number(code)" />
      </el-select>
      <el-button type="primary" plain @click="search">查询</el-button>
      <el-button text @click="reset">重置</el-button>
    </section>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="err" />

    <el-table v-loading="loading" :data="rows" class="table" stripe @row-click="openDetail">
      <el-table-column label="级别" width="70">
        <template #default="{ row }">
          <el-tag :type="LEVEL_TAG[row.level]" size="small" effect="dark">{{ levelOf(row.level) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="alertNo" label="告警号" width="155" />
      <el-table-column label="标题" min-width="200" show-overflow-tooltip>
        <template #default="{ row }">
          <div class="cell-title">{{ row.title }}</div>
          <small class="cell-sub">{{ fmtTime(row.lastOccurAt) }}</small>
        </template>
      </el-table-column>
      <el-table-column label="来源" width="175">
        <template #default="{ row }">
          <div class="src">{{ row.sourceId }}</div>
          <small class="cell-sub">
            {{ row.sourceIp || '无 IP' }} · {{ row.metric }} · ×{{ row.occurCount }}
          </small>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="STATUS_TAG[row.status] || 'info'" size="small" effect="light">
            {{ STATUS_TEXT[row.status] || row.status }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="工单" width="140">
        <template #default="{ row }">
          <span v-if="row.ticketNo" class="ticket">{{ row.ticketNo }}</span>
          <span v-else class="empty">—</span>
        </template>
      </el-table-column>
      <template #empty>
        <span class="empty">当前数据范围内没有告警</span>
      </template>
    </el-table>

    <footer class="pager">
      <el-pagination
        background
        layout="total, sizes, prev, pager, next"
        :total="total"
        :current-page="query.pageNo"
        :page-size="query.pageSize"
        :page-sizes="[10, 20, 50]"
        @current-change="onPageChange"
        @size-change="onSizeChange"
      />
    </footer>

    <el-drawer v-model="drawer.open" size="520px" :with-header="false">
      <div v-loading="drawer.loading" class="detail">
        <template v-if="drawer.alert">
          <header class="d-head">
            <div>
              <h3>{{ drawer.alert.title }}</h3>
              <p>{{ drawer.alert.alertNo }}</p>
            </div>
            <el-tag :type="LEVEL_TAG[drawer.alert.level]" effect="dark">
              {{ levelOf(drawer.alert.level) }}
            </el-tag>
          </header>

          <el-descriptions :column="2" border size="small" class="d-desc">
            <el-descriptions-item label="状态">
              <el-tag :type="STATUS_TAG[drawer.alert.status] || 'info'" size="small" effect="light">
                {{ STATUS_TEXT[drawer.alert.status] || drawer.alert.status }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="指标">{{ drawer.alert.metric }}</el-descriptions-item>
            <el-descriptions-item label="来源">{{ drawer.alert.sourceId }}</el-descriptions-item>
            <el-descriptions-item label="来源 IP">{{ drawer.alert.sourceIp || '—' }}</el-descriptions-item>
            <el-descriptions-item label="主机名">{{ drawer.alert.hostname || '—' }}</el-descriptions-item>
            <el-descriptions-item label="合并次数">{{ drawer.alert.occurCount }}</el-descriptions-item>
            <el-descriptions-item label="首次发生">{{ fmtTime(drawer.alert.firstOccurAt) }}</el-descriptions-item>
            <el-descriptions-item label="最近发生">{{ fmtTime(drawer.alert.lastOccurAt) }}</el-descriptions-item>
            <el-descriptions-item label="去重键" :span="2">
              <code class="mono">{{ drawer.alert.dedupKey }}</code>
            </el-descriptions-item>
            <el-descriptions-item label="阈值" :span="2">
              {{ drawer.alert.thresholdDesc || '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="通知渠道" :span="2">
              {{ drawer.alert.notifyChannels || '未通知' }}
            </el-descriptions-item>
            <el-descriptions-item label="通知时间" :span="2">
              {{ fmtTime(drawer.alert.notifiedAt) }}
            </el-descriptions-item>
            <el-descriptions-item label="工单号" :span="2">
              {{ drawer.alert.ticketNo || '未成单' }}
            </el-descriptions-item>
            <el-descriptions-item v-if="drawer.alert.suppressReason" label="未外发原因" :span="2">
              <span class="warn-text">{{ suppressReasonText(drawer.alert.suppressReason) }}</span>
            </el-descriptions-item>
          </el-descriptions>

          <div class="d-content">
            <span class="d-label">告警详情</span>
            <p>{{ drawer.alert.content || '—' }}</p>
          </div>
        </template>
      </div>
    </el-drawer>

    <el-dialog v-model="policyDialog.open" :title="`调整 P${policyDialog.level} 升级策略`" width="440px">
      <el-form label-width="96px">
        <el-form-item label="升级时限">
          <el-input-number v-model="policyDialog.afterMinutes" :min="-1" :max="10080" :step="10" />
          <div class="dlg-hint">分钟；0 表示立即升级，-1 表示不升级（P4 默认）</div>
        </el-form-item>
        <el-form-item label="升级至角色">
          <el-input v-model="policyDialog.escalateRoles" placeholder="角色码，逗号分隔，如 OPS_MANAGER,SYS_ADMIN" />
          <div class="dlg-hint">留空则使用配置兜底角色</div>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="policyDialog.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="policyDialog.open = false">取消</el-button>
        <el-button type="primary" :loading="policyDialog.saving" @click="savePolicy">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.alerts {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.head h1 {
  margin: 0 0 4px;
  font-size: 18px;
  font-weight: 700;
  color: #0e1a2b;
}

.head p {
  margin: 0;
  font-size: 12.5px;
  color: #8794a8;
}

.stats {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 12px;
}

.stat {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px 16px;
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 12px;
}

.stat .label {
  font-size: 12.5px;
  color: #8794a8;
}

.stat .value {
  font-size: 22px;
  font-weight: 700;
  color: #0e1a2b;
  font-variant-numeric: tabular-nums;
}

.stat.warn .value {
  color: #e6a23c;
}

.stat.ok .value {
  color: #17a673;
}

.stat.mute .value {
  color: #8794a8;
}

.levels {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 10px;
}

.lv {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 14px;
  background: #fff;
  border: 1px solid #e4eaf4;
  border-left-width: 3px;
  border-radius: 10px;
  font-size: 12.5px;
  color: #5f6f84;
}

.lv-0 { border-left-color: #df3b32; }
.lv-1 { border-left-color: #e6a23c; }
.lv-2 { border-left-color: #e0c53a; }
.lv-3 { border-left-color: #909399; }
.lv-4 { border-left-color: #c8d2e0; }

.lv-count {
  font-size: 15px;
  color: #1b2a3d;
  font-variant-numeric: tabular-nums;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 14px 16px;
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 12px;
}

.f-key {
  width: 220px;
}

.f-sm {
  width: 140px;
}

.err {
  margin: 0;
}

.table {
  background: #fff;
  border-radius: 12px;
  overflow: hidden;
  cursor: pointer;
}

.src {
  color: #1b2a3d;
  font-size: 12.5px;
}

.cell-title {
  color: #1b2a3d;
  font-size: 12.5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cell-sub {
  display: block;
  margin-top: 2px;
  color: #9fadbf;
  font-size: 11px;
}

.ticket {
  font-size: 11.5px;
  color: #409eff;
  white-space: nowrap;
}

.empty {
  font-size: 12.5px;
  color: #9fadbf;
}

.pager {
  display: flex;
  justify-content: flex-end;
  padding: 4px 0 0;
}

/* 抽屉 */
.detail {
  min-height: 200px;
}

.d-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
  padding-bottom: 14px;
  border-bottom: 1px solid #eef2f9;
}

.d-head h3 {
  margin: 0 0 4px;
  font-size: 16px;
  color: #0e1a2b;
}

.d-head p {
  margin: 0;
  font-size: 12.5px;
  color: #8794a8;
}

.d-desc {
  margin-top: 14px;
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11.5px;
  color: #5f6f84;
}

.warn-text {
  color: #df3b32;
}

.d-content {
  margin-top: 14px;
}

.d-label {
  font-size: 12.5px;
  color: #8794a8;
}

.d-content p {
  margin: 6px 0 0;
  padding: 10px 12px;
  background: #f7fafd;
  border: 1px solid #eef2f9;
  border-radius: 8px;
  font-size: 12.5px;
  color: #1b2a3d;
  white-space: pre-wrap;
  line-height: 1.7;
}

.esc {
  border: 1px solid #e4eaf4;
  border-radius: 10px;
}

.esc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.esc-hint {
  margin-left: 8px;
  font-size: 11.5px;
  color: #93a2b6;
  font-weight: 400;
}

.esc-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 10px;
}

.esc-cell {
  padding: 10px 12px;
  border: 1px solid #eef2f9;
  border-radius: 8px;
  background: #fafcff;
}

.esc-lv {
  font-size: 12px;
  color: #8794a8;
}

.esc-min {
  margin-top: 4px;
  font-size: 15px;
  font-weight: 600;
  color: #0e1a2b;
}

.esc-min.off {
  color: #a5b2c4;
  font-weight: 500;
}

.esc-role {
  margin-top: 2px;
  font-size: 11.5px;
  color: #5a6a80;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.esc-src {
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 6px;
}

.esc-table {
  margin-top: 12px;
}

.esc-empty {
  margin-top: 10px;
  font-size: 12.5px;
  color: #93a2b6;
}

.dlg-hint {
  margin-top: 4px;
  font-size: 11.5px;
  color: #93a2b6;
  line-height: 1.5;
}

@media (max-width: 1100px) {
  .stats,
  .levels {
    grid-template-columns: repeat(3, 1fr);
  }

  .esc-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
