<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchProbe, fetchProbes, fetchProbeStats } from '@/api/probe'

const loading = ref(false)
const error = ref('')
const rows = ref([])
const total = ref(0)
const stats = reactive({ total: 0, online: 0, offline: 0 })

const query = reactive({
  keyword: '',
  groupName: '',
  status: -1,
  pageNo: 1,
  pageSize: 20,
})

const statusOptions = [
  { label: '全部', value: -1 },
  { label: '在线', value: 1 },
  { label: '离线', value: 0 },
]

async function load() {
  loading.value = true
  error.value = ''
  try {
    const page = await fetchProbes({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      keyword: query.keyword || undefined,
      groupName: query.groupName || undefined,
      status: query.status,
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
  try {
    const s = await fetchProbeStats(query.groupName || undefined)
    stats.total = s.total
    stats.online = s.online
    stats.offline = s.offline
  } catch {
    // 统计失败不影响列表展示
  }
}

function search() {
  query.pageNo = 1
  load()
  loadStats()
}

function reset() {
  query.keyword = ''
  query.groupName = ''
  query.status = -1
  query.pageNo = 1
  search()
}

function onPageChange(page) {
  query.pageNo = page
  load()
}

/* ---------------- 详情 ---------------- */
const drawer = reactive({ open: false, loading: false, probe: null })

async function openDetail(row) {
  drawer.open = true
  drawer.loading = true
  drawer.probe = null
  try {
    drawer.probe = await fetchProbe(row.probeId)
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '详情加载失败')
    drawer.open = false
  } finally {
    drawer.loading = false
  }
}

/* ---------------- 展示辅助 ---------------- */
function fmtTime(iso) {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return '—'
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(
    d.getMinutes()
  )}:${pad(d.getSeconds())}`
}

/** 距上次心跳的时长，用于判断在线新鲜度 */
function ago(iso) {
  if (!iso) return '—'
  const diff = Date.now() - new Date(iso).getTime()
  if (diff < 0) return '刚刚'
  const sec = Math.floor(diff / 1000)
  if (sec < 60) return `${sec} 秒前`
  const min = Math.floor(sec / 60)
  if (min < 60) return `${min} 分钟前`
  const hour = Math.floor(min / 60)
  if (hour < 24) return `${hour} 小时前`
  return `${Math.floor(hour / 24)} 天前`
}

const onlineRate = computed(() => {
  if (!stats.total) return 0
  return Math.round((stats.online / stats.total) * 100)
})

onMounted(() => {
  load()
  loadStats()
})
</script>

<template>
  <div class="probe">
    <header class="head">
      <div>
        <h1>探针台账</h1>
        <p>数据经 gRPC 取自采集网关，反映真实注册与心跳状态</p>
      </div>
      <button class="refresh" :disabled="loading" @click="search">刷新</button>
    </header>

    <section class="stats">
      <div class="stat">
        <span class="label">探针总数</span>
        <b class="value">{{ stats.total }}</b>
      </div>
      <div class="stat ok">
        <span class="label">在线</span>
        <b class="value">{{ stats.online }}</b>
      </div>
      <div class="stat off">
        <span class="label">离线</span>
        <b class="value">{{ stats.offline }}</b>
      </div>
      <div class="stat rate">
        <span class="label">在线率</span>
        <b class="value">{{ onlineRate }}%</b>
      </div>
    </section>

    <section class="filters">
      <input
        v-model="query.keyword"
        class="field"
        placeholder="probe_id / 主机名 / IP"
        @keyup.enter="search"
      />
      <input v-model="query.groupName" class="field narrow" placeholder="分组" @keyup.enter="search" />
      <select v-model="query.status" class="field narrow">
        <option v-for="o in statusOptions" :key="o.value" :value="o.value">{{ o.label }}</option>
      </select>
      <button class="btn" @click="search">查询</button>
      <button class="btn ghost" @click="reset">重置</button>
    </section>

    <p v-if="error" class="error">{{ error }}</p>

    <section class="table-wrap">
      <table class="table">
        <thead>
          <tr>
            <th>探针标识</th>
            <th>主机名</th>
            <th>IP</th>
            <th>分组</th>
            <th>版本</th>
            <th>状态</th>
            <th>最近心跳</th>
            <th></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="r in rows" :key="r.probeId" @click="openDetail(r)">
            <td class="mono">{{ r.probeId }}</td>
            <td>{{ r.hostname || '—' }}</td>
            <td class="mono">{{ r.ip || '—' }}</td>
            <td>{{ r.groupName || '—' }}</td>
            <td class="mono">{{ r.agentVersion || '—' }}</td>
            <td>
              <span class="dot" :class="r.status === 1 ? 'on' : 'off'"></span>
              {{ r.status === 1 ? '在线' : '离线' }}
            </td>
            <td>
              <span class="time">{{ ago(r.lastHeartbeatAt) }}</span>
            </td>
            <td class="op">详情 →</td>
          </tr>
          <tr v-if="!rows.length && !loading">
            <td colspan="8" class="empty">没有符合条件的探针</td>
          </tr>
          <tr v-if="loading">
            <td colspan="8" class="empty">加载中…</td>
          </tr>
        </tbody>
      </table>
    </section>

    <footer class="pager">
      <span class="total">共 {{ total }} 条</span>
      <div class="pages">
        <button class="btn ghost" :disabled="query.pageNo <= 1" @click="onPageChange(query.pageNo - 1)">
          上一页
        </button>
        <span class="cur">{{ query.pageNo }}</span>
        <button
          class="btn ghost"
          :disabled="query.pageNo * query.pageSize >= total"
          @click="onPageChange(query.pageNo + 1)"
        >
          下一页
        </button>
      </div>
    </footer>

    <!-- 详情 -->
    <div v-if="drawer.open" class="mask" @click.self="drawer.open = false">
      <aside class="sheet">
        <header class="sheet-head">
          <div>
            <h3>{{ drawer.probe?.probeId || '—' }}</h3>
            <p>{{ drawer.probe?.hostname || '—' }}</p>
          </div>
          <button class="close" @click="drawer.open = false">×</button>
        </header>

        <p v-if="drawer.loading" class="empty">加载中…</p>

        <dl v-else-if="drawer.probe" class="kv">
          <dt>状态</dt>
          <dd>
            <span class="dot" :class="drawer.probe.status === 1 ? 'on' : 'off'"></span>
            {{ drawer.probe.status === 1 ? '在线' : '离线' }}
          </dd>
          <dt>IP</dt><dd class="mono">{{ drawer.probe.ip || '—' }}</dd>
          <dt>操作系统</dt><dd>{{ drawer.probe.os || '—' }} / {{ drawer.probe.arch || '—' }}</dd>
          <dt>探针版本</dt><dd class="mono">{{ drawer.probe.agentVersion || '—' }}</dd>
          <dt>分组</dt><dd>{{ drawer.probe.groupName || '—' }}</dd>
          <dt>标签</dt>
          <dd>
            <span v-for="(v, k) in drawer.probe.tags || {}" :key="k" class="tag">{{ k }}={{ v }}</span>
            <span v-if="!Object.keys(drawer.probe.tags || {}).length">—</span>
          </dd>
          <dt>首次注册</dt><dd>{{ fmtTime(drawer.probe.registeredAt) }}</dd>
          <dt>最近心跳</dt>
          <dd>{{ fmtTime(drawer.probe.lastHeartbeatAt) }}（{{ ago(drawer.probe.lastHeartbeatAt) }}）</dd>
          <dt>离线告警</dt><dd>{{ fmtTime(drawer.probe.offlineNotifiedAt) }}</dd>
        </dl>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.probe {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.head h1 {
  margin: 0 0 4px;
  font-size: 15px;
  letter-spacing: 1px;
  color: #e6f0f8;
}

.head p {
  margin: 0;
  font-size: 12px;
  color: #6d8296;
}

.refresh,
.btn {
  padding: 6px 14px;
  font-family: inherit;
  font-size: 12.5px;
  color: #34d399;
  background: rgba(52, 211, 153, 0.1);
  border: 1px solid #2f6b52;
  border-radius: 6px;
  cursor: pointer;
}

.refresh:hover,
.btn:hover {
  background: rgba(52, 211, 153, 0.18);
}

.btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.btn.ghost {
  color: #8ba0b2;
  background: transparent;
  border-color: #22303d;
}

.stats {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 12px;
}

.stat {
  padding: 14px 16px;
  background: #0d131a;
  border: 1px solid #1d2a36;
  border-radius: 10px;
}

.stat .label {
  display: block;
  font-size: 11.5px;
  color: #5c7182;
  margin-bottom: 6px;
}

.stat .value {
  font-size: 24px;
  font-variant-numeric: tabular-nums;
  color: #e6f0f8;
}

.stat.ok .value {
  color: #34d399;
}

.stat.off .value {
  color: #f2705b;
}

.stat.rate .value {
  color: #6cb6ff;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  padding: 12px 14px;
  background: #0d131a;
  border: 1px solid #1d2a36;
  border-radius: 10px;
}

.field {
  flex: 1;
  min-width: 160px;
  padding: 7px 10px;
  font-family: inherit;
  font-size: 12.5px;
  color: #d6e3ec;
  background: #0a1119;
  border: 1px solid #22303d;
  border-radius: 6px;
  outline: none;
}

.field:focus {
  border-color: #34d399;
}

.field.narrow {
  flex: none;
  width: 132px;
}

.error {
  margin: 0;
  padding: 9px 12px;
  font-size: 12.5px;
  color: #f2705b;
  background: rgba(242, 112, 91, 0.08);
  border: 1px solid rgba(242, 112, 91, 0.3);
  border-radius: 8px;
}

.table-wrap {
  background: #0d131a;
  border: 1px solid #1d2a36;
  border-radius: 10px;
  overflow: hidden;
}

.table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
}

.table th {
  padding: 11px 14px;
  text-align: left;
  font-weight: 600;
  color: #5c7182;
  background: #0a1119;
  border-bottom: 1px solid #1d2a36;
  white-space: nowrap;
}

.table td {
  padding: 11px 14px;
  color: #b6c6d4;
  border-bottom: 1px solid #141d27;
}

.table tbody tr {
  cursor: pointer;
  transition: background 0.12s ease;
}

.table tbody tr:hover {
  background: #101922;
}

.mono {
  font-family: 'Consolas', 'Menlo', monospace;
  color: #cfe0ee;
}

.dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  margin-right: 6px;
  border-radius: 50%;
}

.dot.on {
  background: #34d399;
  box-shadow: 0 0 0 3px rgba(52, 211, 153, 0.14);
}

.dot.off {
  background: #5c7182;
}

.time {
  color: #7d8fa0;
}

.op {
  text-align: right;
  color: #34d399;
  white-space: nowrap;
}

.empty {
  padding: 28px 0;
  text-align: center;
  color: #5c7182;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: #6d8296;
}

.pages {
  display: flex;
  align-items: center;
  gap: 10px;
}

.cur {
  min-width: 24px;
  text-align: center;
  color: #34d399;
}

/* 详情抽屉 */
.mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.55);
  display: flex;
  justify-content: flex-end;
  z-index: 40;
}

.sheet {
  width: 420px;
  max-width: 92vw;
  height: 100%;
  overflow-y: auto;
  padding: 22px 22px 30px;
  background: #0b1219;
  border-left: 1px solid #1d2a36;
}

.sheet-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  padding-bottom: 14px;
  border-bottom: 1px solid #1a242f;
}

.sheet-head h3 {
  margin: 0 0 4px;
  font-family: 'Consolas', 'Menlo', monospace;
  font-size: 14px;
  color: #34d399;
}

.sheet-head p {
  margin: 0;
  font-size: 12px;
  color: #6d8296;
}

.close {
  font-size: 20px;
  line-height: 1;
  color: #5c7182;
  background: transparent;
  border: none;
  cursor: pointer;
}

.kv {
  display: grid;
  grid-template-columns: 84px 1fr;
  gap: 12px 10px;
  margin: 18px 0 0;
  font-size: 12.5px;
}

.kv dt {
  color: #5c7182;
}

.kv dd {
  margin: 0;
  color: #cfe0ee;
  word-break: break-all;
}

.tag {
  display: inline-block;
  margin: 0 6px 6px 0;
  padding: 2px 8px;
  font-size: 11.5px;
  color: #6cb6ff;
  background: rgba(108, 182, 255, 0.12);
  border-radius: 4px;
}

@media (max-width: 900px) {
  .stats {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
