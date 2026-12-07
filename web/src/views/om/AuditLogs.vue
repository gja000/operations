<script setup>
import { onMounted, reactive, ref } from 'vue'
import { fetchAuditLogs } from '@/api/report'

/**
 * 审计日志（FR-OM-29，IR-05）。
 *
 * 只读页面：没有删除/编辑入口；归档由库侧分区迁移完成。
 * 审计员看全域，其他持 audit:view 的账号只能看自己的操作（后端强制）。
 */
const ACTIONS = [
  { label: '登录', value: 'LOGIN' },
  { label: '关闭工单', value: 'TICKET_CLOSE' },
  { label: '转派工单', value: 'TICKET_TRANSFER' },
  { label: '取消工单', value: 'TICKET_CANCEL' },
  { label: '执行脚本', value: 'SCRIPT_EXEC' },
  { label: '授权变更', value: 'GRANT_CHANGE' },
  { label: '配置变更', value: 'CONFIG_CHANGE' },
  { label: '自助报障', value: 'ES_REPORT' },
  { label: '完成确认', value: 'ES_ACCEPT' },
  { label: '服务申请', value: 'SERVICE_REQUEST' },
  { label: '服务审批', value: 'SERVICE_APPROVE' },
]

const loading = ref(false)
const rows = ref([])
const total = ref(0)
const query = reactive({ action: '', actorId: null, from: '', to: '', pageNo: 1, pageSize: 20 })

function params() {
  return {
    action: query.action || undefined,
    actorId: query.actorId || undefined,
    from: query.from || undefined,
    to: query.to || undefined,
    pageNo: query.pageNo,
    pageSize: query.pageSize,
  }
}

async function load() {
  loading.value = true
  try {
    const page = await fetchAuditLogs(params())
    rows.value = page.list || []
    total.value = page.total || 0
  } finally {
    loading.value = false
  }
}

function search() {
  query.pageNo = 1
  load()
}

function reset() {
  query.action = ''
  query.actorId = null
  query.from = ''
  query.to = ''
  query.pageNo = 1
  load()
}

function onPage(p) {
  query.pageNo = p
  load()
}

function fmt(t) {
  return t ? t.replace('T', ' ').slice(0, 19) : '—'
}

const onRange = (v) => {
  query.from = v?.[0] || ''
  query.to = v?.[1] || ''
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="head">
      <h1>审计日志</h1>
      <p>登录、关工单、执行脚本、授权与配置变更全量留痕；日志只增不改不删（IR-05）</p>
    </header>

    <section class="filters">
      <el-select v-model="query.action" class="w-150" placeholder="全部动作" clearable>
        <el-option v-for="a in ACTIONS" :key="a.value" :label="a.label" :value="a.value" />
      </el-select>
      <el-input v-model="query.actorId" class="w-140" placeholder="操作人 ID" clearable />
      <el-date-picker
        type="datetimerange"
        value-format="YYYY-MM-DDTHH:mm:ss"
        start-placeholder="开始时间"
        end-placeholder="结束时间"
        class="w-360"
        @change="onRange"
      />
      <el-button type="primary" plain @click="search">查询</el-button>
      <el-button text @click="reset">重置</el-button>
    </section>

    <el-table v-loading="loading" :data="rows" stripe class="table" size="small">
      <el-table-column label="时间" width="170">
        <template #default="{ row }">{{ fmt(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column prop="action" label="动作" width="150" />
      <el-table-column label="对象" width="240">
        <template #default="{ row }">
          <span class="muted">{{ row.targetType }}</span>
          <span v-if="row.targetId"> · {{ row.targetId }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作人" width="140">
        <template #default="{ row }">{{ row.actorName || row.actorId }}</template>
      </el-table-column>
      <el-table-column prop="detail" label="摘要" min-width="260" show-overflow-tooltip />
      <el-table-column label="结果" width="80">
        <template #default="{ row }">
          <el-tag :type="row.result === 'OK' ? 'success' : 'danger'" size="small" effect="light">
            {{ row.result }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="terminal" label="来源" width="130" show-overflow-tooltip />
      <template #empty><span class="muted">没有匹配的审计记录</span></template>
    </el-table>

    <footer class="pager">
      <el-pagination
        background
        layout="total, prev, pager, next"
        :total="total"
        :current-page="query.pageNo"
        :page-size="query.pageSize"
        @current-change="onPage"
      />
    </footer>
  </div>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 14px; }
.head h1 { margin: 0 0 4px; font-size: 19px; color: #0e1a2b; }
.head p { margin: 0; font-size: 12.5px; color: #8794a8; }
.filters { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; background: #fff; border: 1px solid #e4eaf4; border-radius: 10px; padding: 12px 14px; }
.w-150 { width: 150px; }
.w-140 { width: 140px; }
.w-360 { width: 360px; }
.table { background: #fff; border: 1px solid #e4eaf4; border-radius: 10px; }
.pager { display: flex; justify-content: flex-end; }
.muted { color: #93a2b6; }
</style>
