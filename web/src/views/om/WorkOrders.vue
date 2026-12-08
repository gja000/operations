<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  actTicket,
  createTicket,
  fetchAssignees,
  fetchTicket,
  fetchTicketOperations,
  fetchTickets,
  fetchTicketStats,
} from '@/api/ticket'
import { getUser, hasPermission } from '@/api/session'

/**
 * OM 工单中心（FR-OM-11~14）。
 *
 * 设计要点：
 *  - 可选动作由后端下发（detail.actions），前端只做权限与渲染，不推断状态机（IR-03）；
 *  - 每次流转必须填写备注，留痕含操作人 / 时间 / 备注，时间线可逐条回溯；
 *  - 派单四要素由后端判定，降级人工池时展示具体原因，界面不提供「随便派一个」的兜底。
 */

const user = getUser('om')
const canDispatch = computed(() => hasPermission(user, 'ticket:dispatch'))
const canClose = computed(() => hasPermission(user, 'ticket:close'))

const STATUS_TEXT = {
  PENDING_DISPATCH: '待派单',
  DISPATCHED: '已派单',
  PROCESSING: '处理中',
  PENDING_ACCEPT: '待验收',
  CLOSED: '已关闭',
  HUNG: '挂起',
  CANCELED: '取消',
}
const STATUS_TAG = {
  PENDING_DISPATCH: 'warning',
  DISPATCHED: 'primary',
  PROCESSING: 'primary',
  PENDING_ACCEPT: 'warning',
  CLOSED: 'success',
  HUNG: 'info',
  CANCELED: 'info',
}

const PRIORITY_TEXT = { 0: 'P0', 1: 'P1', 2: 'P2', 3: 'P3', 4: 'P4' }
const PRIORITY_DESC = { 0: '致命', 1: '严重', 2: '一般', 3: '轻微', 4: '提示' }
const PRIORITY_TAG = { 0: 'danger', 1: 'warning', 2: 'primary', 3: 'info', 4: 'info' }

const ACTION_TEXT = {
  DISPATCH: '派单',
  TRANSFER: '转派',
  ACCEPT: '接单',
  RESOLVE: '提交处理结果',
  HANG: '挂起',
  RESUME: '恢复处理',
  CLOSE: '关闭',
  REOPEN: '重新打开',
  CANCEL: '取消',
}

/** 动作所需权限码；为空表示「处理人本人 / 派单权限 / 超管」，与后端一致 */
const ACTION_PERMISSION = {
  DISPATCH: 'ticket:dispatch',
  TRANSFER: 'ticket:dispatch',
  CANCEL: 'ticket:dispatch',
  CLOSE: 'ticket:close',
}

const loading = ref(false)
const error = ref('')
const rows = ref([])
const total = ref(0)
const statsLoading = ref(false)
const stats = reactive({
  total: 0,
  pendingDispatch: 0,
  dispatched: 0,
  processing: 0,
  pendingAccept: 0,
  hung: 0,
  closed: 0,
  canceled: 0,
  overdueResponse: 0,
})

const query = reactive({
  keyword: '',
  status: '',
  priority: null,
  mine: false,
  pageNo: 1,
  pageSize: 20,
})

const assignees = ref([])

async function load() {
  loading.value = true
  error.value = ''
  try {
    const page = await fetchTickets({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      status: query.status || undefined,
      priority: query.priority === null ? undefined : query.priority,
      assigneeId: query.mine ? user?.id : undefined,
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
    Object.assign(stats, await fetchTicketStats())
  } catch {
    // 拦截器已提示，卡片保留旧值
  } finally {
    statsLoading.value = false
  }
}

async function loadAssignees() {
  if (!canDispatch.value) return
  try {
    assignees.value = await fetchAssignees()
  } catch {
    assignees.value = []
  }
}

function search() {
  query.pageNo = 1
  load()
  loadStats()
}

function reset() {
  query.keyword = ''
  query.status = ''
  query.priority = null
  query.mine = false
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

/* ---------------- 详情与流转 ---------------- */

const drawer = reactive({
  open: false,
  loading: false,
  detail: null,
  operations: [],
  action: '',
  remark: '',
  assigneeId: null,
  submitting: false,
})

const currentActions = computed(() => {
  const list = drawer.detail?.actions || []
  return list.filter((code) => {
    const need = ACTION_PERMISSION[code]
    if (need === 'ticket:dispatch') return canDispatch.value
    if (need === 'ticket:close') return canClose.value
    return true
  })
})

const actionNeedsAssignee = computed(
  () => drawer.action === 'TRANSFER' || (drawer.action === 'DISPATCH' && canDispatch.value),
)

const assigneeOptional = computed(() => drawer.action === 'DISPATCH')

async function openDetail(row) {
  drawer.open = true
  drawer.loading = true
  drawer.detail = null
  drawer.operations = []
  resetActionForm()
  try {
    const [detail, ops] = await Promise.all([
      fetchTicket(row.ticket.ticketNo),
      fetchTicketOperations(row.ticket.ticketNo),
    ])
    drawer.detail = detail
    drawer.operations = ops || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '详情加载失败')
    drawer.open = false
  } finally {
    drawer.loading = false
  }
}

function resetActionForm() {
  drawer.action = ''
  drawer.remark = ''
  drawer.assigneeId = null
}

function pickAction(code) {
  drawer.action = code
  drawer.assigneeId = null
}

async function submitAction() {
  if (!drawer.action) {
    ElMessage.warning('请先选择动作')
    return
  }
  if (!drawer.remark.trim()) {
    // 后端同样强校验（IR-03），这里提前拦一次减少无谓请求
    ElMessage.warning('请填写变更备注')
    return
  }
  if (drawer.action === 'TRANSFER' && !drawer.assigneeId) {
    ElMessage.warning('转派必须指定新处理人')
    return
  }
  drawer.submitting = true
  try {
    const payload = { action: drawer.action, remark: drawer.remark.trim() }
    if (drawer.assigneeId) payload.assigneeUserId = drawer.assigneeId
    const detail = await actTicket(drawer.detail.ticket.ticketNo, payload)
    drawer.detail = detail
    drawer.operations = (await fetchTicketOperations(detail.ticket.ticketNo)) || []
    ElMessage.success(
      detail.ticket.status === 'PENDING_DISPATCH' && drawer.action === 'DISPATCH'
        ? '四要素不全，已降级人工池'
        : '操作完成',
    )
    resetActionForm()
    load()
    loadStats()
  } catch {
    // 拦截器已提示错误（409 冲突 / 403 越权 / 400 参数）
  } finally {
    drawer.submitting = false
  }
}

/* ---------------- 建单 ---------------- */

const creator = reactive({
  open: false,
  submitting: false,
  form: { title: '', content: '', priority: 2, assetCiNo: '' },
})

function openCreate() {
  creator.form = { title: '', content: '', priority: 2, assetCiNo: '' }
  creator.open = true
}

async function submitCreate() {
  if (!creator.form.title.trim()) {
    ElMessage.warning('请填写工单标题')
    return
  }
  creator.submitting = true
  try {
    const detail = await createTicket({
      title: creator.form.title.trim(),
      content: creator.form.content,
      priority: creator.form.priority,
      assetCiNo: creator.form.assetCiNo.trim() || undefined,
    })
    ElMessage.success(`已建单 ${detail.ticket.ticketNo}`)
    creator.open = false
    search()
  } catch {
    // 拦截器已提示
  } finally {
    creator.submitting = false
  }
}

/* ---------------- 展示辅助 ---------------- */

function fmtTime(value) {
  if (!value) return '—'
  return value.replace('T', ' ').replace('Z', '').slice(0, 19)
}

function priorityOf(v) {
  return PRIORITY_TEXT[v] || `P${v}`
}

function slaText(t) {
  if (!t.firstResponseAt) {
    return t.slaResponseDueAt ? `响应时限 ${fmtTime(t.slaResponseDueAt)}` : '未设响应时限'
  }
  return `已响应 ${fmtTime(t.firstResponseAt)}`
}

onMounted(() => {
  load()
  loadStats()
  loadAssignees()
})
</script>

<template>
  <div class="tickets">
    <header class="head">
      <div>
        <h1>工单中心</h1>
        <p>告警转单与手工建单同池排队；状态流转、SLA 与派单规则均由后端判定</p>
      </div>
      <el-button v-if="canDispatch" type="primary" plain @click="openCreate">新建工单</el-button>
    </header>

    <section class="stats" v-loading="statsLoading">
      <div class="stat">
        <span class="label">工单总数</span>
        <b class="value">{{ stats.total }}</b>
      </div>
      <div class="stat warn">
        <span class="label">待派单</span>
        <b class="value">{{ stats.pendingDispatch }}</b>
      </div>
      <div class="stat">
        <span class="label">已派单</span>
        <b class="value">{{ stats.dispatched }}</b>
      </div>
      <div class="stat">
        <span class="label">处理中</span>
        <b class="value">{{ stats.processing }}</b>
      </div>
      <div class="stat warn">
        <span class="label">待验收</span>
        <b class="value">{{ stats.pendingAccept }}</b>
      </div>
      <div class="stat">
        <span class="label">挂起</span>
        <b class="value">{{ stats.hung }}</b>
      </div>
      <div class="stat ok">
        <span class="label">已关闭</span>
        <b class="value">{{ stats.closed }}</b>
      </div>
      <div class="stat bad">
        <span class="label">响应超期</span>
        <b class="value">{{ stats.overdueResponse }}</b>
      </div>
    </section>

    <section class="filters">
      <el-input
        v-model="query.keyword"
        placeholder="工单号 / 标题"
        clearable
        class="f-key"
        @keyup.enter="search"
      />
      <el-select v-model="query.status" class="f-sm" placeholder="全部状态" clearable>
        <el-option v-for="(text, code) in STATUS_TEXT" :key="code" :label="text" :value="code" />
      </el-select>
      <el-select v-model="query.priority" class="f-sm" placeholder="全部级别" clearable>
        <el-option
          v-for="p in 5"
          :key="p"
          :label="`P${p - 1} ${PRIORITY_DESC[p - 1]}`"
          :value="p - 1"
        />
      </el-select>
      <el-checkbox v-model="query.mine" label="只看我处理的" @change="search" />
      <el-button type="primary" plain @click="search">查询</el-button>
      <el-button text @click="reset">重置</el-button>
    </section>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="err" />

    <el-table v-loading="loading" :data="rows" class="table" stripe @row-click="openDetail">
      <el-table-column label="级别" width="72">
        <template #default="{ row }">
          <el-tag :type="PRIORITY_TAG[row.ticket.priority]" size="small" effect="dark">
            {{ priorityOf(row.ticket.priority) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="ticket.ticketNo" label="工单号" width="160" />
      <el-table-column label="标题" min-width="230" show-overflow-tooltip>
        <template #default="{ row }">
          <div class="cell-title">{{ row.ticket.title }}</div>
          <small class="cell-sub">
            {{ row.ticket.sourceType === 'ALERT' ? `告警 ${row.ticket.sourceNo}` : '手工建单' }}
            · {{ fmtTime(row.ticket.createdAt) }}
          </small>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="96">
        <template #default="{ row }">
          <el-tag :type="STATUS_TAG[row.ticket.status] || 'info'" size="small" effect="light">
            {{ STATUS_TEXT[row.ticket.status] || row.ticket.status }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="处理人" width="120">
        <template #default="{ row }">
          <span v-if="row.ticket.assigneeName">{{ row.ticket.assigneeName }}</span>
          <span v-else class="empty">未派单</span>
        </template>
      </el-table-column>
      <el-table-column label="响应 SLA" min-width="190">
        <template #default="{ row }">
          <span :class="{ 'overdue': row.responseOverdue }">{{ slaText(row.ticket) }}</span>
          <el-tag v-if="row.responseOverdue" type="danger" size="small" effect="light" class="ml">
            超期
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="资产" width="150" show-overflow-tooltip>
        <template #default="{ row }">
          <span>{{ row.ticket.assetCiNo || '—' }}</span>
        </template>
      </el-table-column>
      <template #empty>
        <span class="empty">当前数据范围内没有工单</span>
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
    <el-drawer v-model="drawer.open" size="600px" :with-header="false">
      <div v-loading="drawer.loading" class="detail">
        <template v-if="drawer.detail">
          <header class="d-head">
            <div>
              <h3>{{ drawer.detail.ticket.title }}</h3>
              <p>{{ drawer.detail.ticket.ticketNo }}</p>
            </div>
            <el-tag :type="PRIORITY_TAG[drawer.detail.ticket.priority]" effect="dark">
              {{ priorityOf(drawer.detail.ticket.priority) }}
            </el-tag>
          </header>

          <el-descriptions :column="2" border size="small" class="d-desc">
            <el-descriptions-item label="状态">
              <el-tag
                :type="STATUS_TAG[drawer.detail.ticket.status] || 'info'"
                size="small"
                effect="light"
              >
                {{ STATUS_TEXT[drawer.detail.ticket.status] }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="处理人">
              {{ drawer.detail.ticket.assigneeName || '未派单' }}
            </el-descriptions-item>
            <el-descriptions-item label="来源">
              {{ drawer.detail.ticket.sourceType === 'ALERT' ? '告警转单' : '手工建单' }}
            </el-descriptions-item>
            <el-descriptions-item label="来源编号">
              {{ drawer.detail.ticket.sourceNo || '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="关联资产">
              {{ drawer.detail.ticket.assetCiNo || '未关联（无法确定归属）' }}
            </el-descriptions-item>
            <el-descriptions-item label="来源 IP">
              {{ drawer.detail.ticket.sourceIp || '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="创建时间">
              {{ fmtTime(drawer.detail.ticket.createdAt) }}
            </el-descriptions-item>
            <el-descriptions-item label="响应时间">
              {{ fmtTime(drawer.detail.ticket.firstResponseAt) }}
            </el-descriptions-item>
            <el-descriptions-item label="响应时限">
              <span :class="{ 'overdue': drawer.detail.responseOverdue }">
                {{ fmtTime(drawer.detail.ticket.slaResponseDueAt) }}
              </span>
            </el-descriptions-item>
            <el-descriptions-item label="解决时限">
              {{ fmtTime(drawer.detail.ticket.slaResolveDueAt) }}
            </el-descriptions-item>
            <el-descriptions-item label="派单方式">
              {{ drawer.detail.ticket.dispatchMode === 'AUTO' ? '自动派单' : drawer.detail.ticket.dispatchMode === 'MANUAL' ? '人工 / 降级' : '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="重新打开次数">
              {{ drawer.detail.ticket.reopenCount }}
            </el-descriptions-item>
            <el-descriptions-item
              v-if="drawer.detail.ticket.dispatchReason"
              label="派单说明"
              :span="2"
            >
              {{ drawer.detail.ticket.dispatchReason }}
            </el-descriptions-item>
          </el-descriptions>

          <div class="d-content">
            <span class="d-label">工单内容</span>
            <p>{{ drawer.detail.ticket.content || '—' }}</p>
          </div>

          <!-- 流转操作 -->
          <section v-if="currentActions.length" class="ops">
            <span class="d-label">可执行动作</span>
            <div class="op-btns">
              <el-button
                v-for="code in currentActions"
                :key="code"
                size="small"
                :type="drawer.action === code ? 'primary' : 'default'"
                @click="pickAction(code)"
              >
                {{ ACTION_TEXT[code] || code }}
              </el-button>
            </div>

            <div v-if="drawer.action" class="op-form">
              <el-select
                v-if="actionNeedsAssignee"
                v-model="drawer.assigneeId"
                class="op-select"
                :placeholder="assigneeOptional ? '不选则按四要素自动判定' : '选择新处理人'"
                clearable
              >
                <el-option
                  v-for="a in assignees"
                  :key="a.userId"
                  :label="`${a.displayName || a.userId}（在办 ${a.activeCount}）`"
                  :value="a.userId"
                />
              </el-select>
              <el-input
                v-model="drawer.remark"
                type="textarea"
                :rows="2"
                maxlength="500"
                show-word-limit
                placeholder="变更备注（必填，将与操作人、时间一并留痕）"
              />
              <div class="op-actions">
                <el-button type="primary" :loading="drawer.submitting" @click="submitAction">
                  提交
                </el-button>
                <el-button text @click="resetActionForm">取消</el-button>
              </div>
            </div>
          </section>

          <!-- 时间线 -->
          <section class="timeline">
            <span class="d-label">流转记录</span>
            <el-timeline>
              <el-timeline-item
                v-for="op in drawer.operations"
                :key="op.id"
                :timestamp="fmtTime(op.createdAt)"
                placement="top"
              >
                <div class="tl-title">
                  <b>{{ ACTION_TEXT[op.action] || op.action }}</b>
                  <span class="tl-flow">
                    {{ op.fromStatus ? STATUS_TEXT[op.fromStatus] || op.fromStatus : '建单' }}
                    →
                    {{ STATUS_TEXT[op.toStatus] || op.toStatus }}
                  </span>
                </div>
                <div class="tl-meta">{{ op.operatorName || op.operatorId }}</div>
                <div class="tl-remark">{{ op.remark }}</div>
              </el-timeline-item>
            </el-timeline>
          </section>
        </template>
      </div>
    </el-drawer>

    <!-- 建单对话框 -->
    <el-dialog v-model="creator.open" title="新建工单" width="520px">
      <el-form label-width="90px">
        <el-form-item label="标题" required>
          <el-input v-model="creator.form.title" maxlength="200" placeholder="一句话描述问题" />
        </el-form-item>
        <el-form-item label="优先级">
          <el-select v-model="creator.form.priority" class="w-full">
            <el-option
              v-for="p in 5"
              :key="p"
              :label="`P${p - 1} ${PRIORITY_DESC[p - 1]}`"
              :value="p - 1"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="关联资产">
          <el-input v-model="creator.form.assetCiNo" placeholder="资产编号，如 HOST-trade-01（决定归属与自动派单）" />
        </el-form-item>
        <el-form-item label="内容">
          <el-input v-model="creator.form.content" type="textarea" :rows="4" maxlength="1000" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="creator.open = false">取消</el-button>
        <el-button type="primary" :loading="creator.submitting" @click="submitCreate">提交</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.tickets {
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
  font-size: 20px;
  color: #0e1a2b;
}

.head p {
  margin: 0;
  font-size: 12.5px;
  color: #8794a8;
}

.stats {
  display: grid;
  grid-template-columns: repeat(8, minmax(0, 1fr));
  gap: 10px;
}

.stat {
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 10px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.stat .label {
  font-size: 12px;
  color: #8794a8;
}

.stat .value {
  font-size: 20px;
  color: #0e1a2b;
  line-height: 1;
}

.stat.warn .value {
  color: #d98600;
}

.stat.ok .value {
  color: #1a9c5b;
}

.stat.bad .value {
  color: #d64545;
}

.filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 10px;
  padding: 12px 14px;
}

.f-key {
  width: 240px;
}

.f-sm {
  width: 140px;
}

.err {
  margin: 0;
}

.table {
  background: #fff;
  border-radius: 10px;
  border: 1px solid #e4eaf4;
  cursor: pointer;
}

.cell-title {
  font-size: 13.5px;
  color: #0e1a2b;
}

.cell-sub {
  font-size: 11.5px;
  color: #93a2b6;
}

.empty {
  color: #a8b4c4;
}

.overdue {
  color: #d64545;
  font-weight: 600;
}

.ml {
  margin-left: 6px;
}

.pager {
  display: flex;
  justify-content: flex-end;
}

.detail {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 4px 2px 24px;
}

.d-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.d-head h3 {
  margin: 0 0 4px;
  font-size: 16px;
  color: #0e1a2b;
}

.d-head p {
  margin: 0;
  font-size: 12px;
  color: #93a2b6;
}

.d-desc {
  margin-top: 4px;
}

.d-content,
.ops,
.timeline {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.d-label {
  font-size: 12.5px;
  font-weight: 600;
  color: #3c4b60;
}

.d-content p {
  margin: 0;
  padding: 10px 12px;
  background: #f7f9fd;
  border: 1px solid #e8eef8;
  border-radius: 8px;
  font-size: 13px;
  color: #465468;
  white-space: pre-wrap;
  line-height: 1.6;
}

.op-btns {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.op-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  background: #f7f9fd;
  border: 1px solid #e8eef8;
  border-radius: 8px;
}

.op-select {
  width: 100%;
}

.op-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.timeline :deep(.el-timeline) {
  padding-left: 2px;
}

.tl-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #0e1a2b;
}

.tl-flow {
  font-size: 12px;
  color: #8794a8;
}

.tl-meta {
  font-size: 11.5px;
  color: #93a2b6;
  margin-top: 2px;
}

.tl-remark {
  margin-top: 4px;
  font-size: 12.5px;
  color: #465468;
  white-space: pre-wrap;
}

.w-full {
  width: 100%;
}

@media (max-width: 1280px) {
  .stats {
    grid-template-columns: repeat(4, minmax(0, 1fr));
  }
}
</style>
