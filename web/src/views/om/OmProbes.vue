<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchProbe, fetchProbeStats, fetchProbes } from '@/api/probe'

/**
 * OM 端探针台账。
 *
 * 探针是资产上的采集 Agent，因此挂在资产域下查看（AGENTS.md §0.8）。
 * 数据全部来自 Java → gRPC → Go 采集网关，前端不感知 ce_probe 表。
 * 列表与统计均已按当前账号的数据范围过滤（IR-10），看到的数量即"你能管的"。
 */

const loading = ref(false)
const error = ref('')
const rows = ref([])
const total = ref(0)

const statsLoading = ref(false)
const stats = reactive({ total: 0, online: 0, offline: 0 })

const query = reactive({
  keyword: '',
  groupName: '',
  status: -1,
  pageNo: 1,
  pageSize: 20,
})

const groups = ref([])

const onlineRate = computed(() => {
  if (!stats.total) return '—'
  return `${Math.round((stats.online / stats.total) * 100)}%`
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    const page = await fetchProbes(
      {
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        keyword: query.keyword || undefined,
        groupName: query.groupName || undefined,
        status: query.status,
      },
      'om'
    )
    rows.value = page.list || []
    total.value = page.total || 0
    collectGroups(rows.value)
  } catch (e) {
    error.value = e?.response?.data?.message || e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadStats() {
  statsLoading.value = true
  try {
    const s = await fetchProbeStats(query.groupName || '', 'om')
    stats.total = s.total || 0
    stats.online = s.online || 0
    stats.offline = s.offline || 0
  } catch (e) {
    // 统计失败不阻塞列表；给出可见提示而不是静默
    ElMessage.warning(e?.response?.data?.message || '统计加载失败')
  } finally {
    statsLoading.value = false
  }
}

/** 由已加载数据累积分组候选；接口未提供分组枚举前，不额外造假数据 */
function collectGroups(list) {
  const set = new Set(groups.value)
  list.forEach((p) => {
    if (p.groupName) set.add(p.groupName)
  })
  groups.value = Array.from(set).sort()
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

/* ---------------- 详情 ---------------- */
const drawer = reactive({ open: false, loading: false, probe: null })

async function openDetail(row) {
  drawer.open = true
  drawer.loading = true
  drawer.probe = null
  try {
    drawer.probe = await fetchProbe(row.probeId, 'om')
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

onMounted(() => {
  load()
  loadStats()
})
</script>

<template>
  <div class="probes">
    <header class="head">
      <div>
        <h1>探针台账</h1>
        <p>采集 Agent 的注册与在线状态；按你的角色权限与数据范围过滤</p>
      </div>
    </header>

    <section class="stats" v-loading="statsLoading">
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
      <div class="stat">
        <span class="label">在线率</span>
        <b class="value">{{ onlineRate }}</b>
      </div>
    </section>

    <section class="filters">
      <el-input
        v-model="query.keyword"
        placeholder="探针标识 / 主机名 / IP"
        clearable
        class="f-key"
        @keyup.enter="search"
      />
      <el-select v-model="query.groupName" placeholder="分组" clearable class="f-sm">
        <el-option v-for="g in groups" :key="g" :label="g" :value="g" />
      </el-select>
      <el-select v-model="query.status" class="f-sm">
        <el-option label="全部状态" :value="-1" />
        <el-option label="在线" :value="1" />
        <el-option label="离线" :value="0" />
      </el-select>
      <el-button type="primary" plain @click="search">查询</el-button>
      <el-button text @click="reset">重置</el-button>
    </section>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="err" />

    <el-table v-loading="loading" :data="rows" class="table" stripe @row-click="openDetail">
      <el-table-column prop="probeId" label="探针标识" width="180" />
      <el-table-column prop="hostname" label="主机名" min-width="150" />
      <el-table-column prop="ip" label="IP" width="130" />
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small" effect="light">
            {{ row.status === 1 ? '在线' : '离线' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="groupName" label="分组" width="110" />
      <el-table-column prop="agentVersion" label="版本" width="100" />
      <el-table-column label="操作系统" width="120">
        <template #default="{ row }">{{ row.os || '—' }}</template>
      </el-table-column>
      <el-table-column label="最近心跳" width="170">
        <template #default="{ row }">{{ fmtTime(row.lastHeartbeatAt) }}</template>
      </el-table-column>
      <template #empty>
        <span class="empty">当前数据范围内没有探针</span>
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

    <!-- 详情抽屉 -->
    <el-drawer v-model="drawer.open" size="480px" :with-header="false">
      <div v-loading="drawer.loading" class="detail">
        <template v-if="drawer.probe">
          <header class="d-head">
            <div>
              <h3>{{ drawer.probe.probeId }}</h3>
              <p>{{ drawer.probe.hostname || '未上报主机名' }}</p>
            </div>
            <el-tag :type="drawer.probe.status === 1 ? 'success' : 'info'" effect="light">
              {{ drawer.probe.status === 1 ? '在线' : '离线' }}
            </el-tag>
          </header>

          <el-descriptions :column="2" border size="small" class="d-desc">
            <el-descriptions-item label="IP">{{ drawer.probe.ip || '—' }}</el-descriptions-item>
            <el-descriptions-item label="分组">{{ drawer.probe.groupName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="操作系统">{{ drawer.probe.os || '—' }}</el-descriptions-item>
            <el-descriptions-item label="架构">{{ drawer.probe.arch || '—' }}</el-descriptions-item>
            <el-descriptions-item label="探针版本">{{ drawer.probe.agentVersion || '—' }}</el-descriptions-item>
            <el-descriptions-item label="离线告警">{{ fmtTime(drawer.probe.offlineNotifiedAt) }}</el-descriptions-item>
            <el-descriptions-item label="最近心跳" :span="2">
              {{ fmtTime(drawer.probe.lastHeartbeatAt) }}
            </el-descriptions-item>
            <el-descriptions-item label="首次注册" :span="2">
              {{ fmtTime(drawer.probe.registeredAt) }}
            </el-descriptions-item>
          </el-descriptions>

          <div class="d-tags">
            <span class="d-label">标签</span>
            <template v-if="drawer.probe.tags && Object.keys(drawer.probe.tags).length">
              <el-tag
                v-for="(v, k) in drawer.probe.tags"
                :key="k"
                size="small"
                type="info"
                class="tag"
              >
                {{ k }}={{ v }}
              </el-tag>
            </template>
            <span v-else class="empty">无标签</span>
          </div>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.probes {
  display: flex;
  flex-direction: column;
  gap: 14px;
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
  grid-template-columns: repeat(4, 1fr);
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

.stat.ok .value {
  color: #17a673;
}

.stat.off .value {
  color: #df3b32;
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
  width: 130px;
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

.d-tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 14px;
}

.d-label {
  font-size: 12.5px;
  color: #8794a8;
}

.tag {
  margin: 0;
}

@media (max-width: 900px) {
  .stats {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
