<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { acceptTicket, fetchMyTickets, fetchProgress, urgeTicket } from '@/api/es'

/**
 * 我的单据（FR-ES-07~09）。
 *
 * 进度与流转记录全部取自工单中心，本页不维护本地状态；
 * 完成确认与满意度评价独立于工单关闭，一单一评且不可修改。
 */
const loading = ref(false)
const rows = ref([])
const drawer = reactive({
  open: false,
  loading: false,
  progress: null,
  urgent: false,
  submitting: false,
  form: { satisfied: true, rating: 5, comment: '' },
})

const canAccept = computed(() => {
  const s = drawer.progress?.ticket?.status
  return (s === 'PENDING_ACCEPT' || s === 'CLOSED') && !drawer.progress?.acceptance
})

async function load() {
  loading.value = true
  try {
    rows.value = (await fetchMyTickets()) || []
  } finally {
    loading.value = false
  }
}

async function open(ticketNo) {
  drawer.open = true
  drawer.loading = true
  drawer.progress = null
  try {
    drawer.progress = await fetchProgress(ticketNo)
  } catch {
    drawer.open = false
  } finally {
    drawer.loading = false
  }
}

async function urge() {
  const no = drawer.progress?.ticket?.ticketNo
  if (!no) return
  drawer.urgent = true
  try {
    const r = await urgeTicket(no)
    ElMessage.success(`已催办，下次可催办时间：${String(r.nextAllowedAt).slice(0, 19)}`)
  } catch {
    // 409 = 频控，拦截器已提示
  } finally {
    drawer.urgent = false
  }
}

async function submitAccept() {
  const no = drawer.progress?.ticket?.ticketNo
  if (!no) return
  drawer.submitting = true
  try {
    drawer.progress.acceptance = await acceptTicket(no, {
      satisfied: drawer.form.satisfied,
      rating: drawer.form.rating,
      comment: drawer.form.comment,
    })
    ElMessage.success('评价已提交，感谢反馈')
    load()
  } catch {
    // 拦截器已提示（重复评价 409）
  } finally {
    drawer.submitting = false
  }
}

function fmt(t) {
  return t ? t.replace('T', ' ').slice(0, 19) : '—'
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

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="head">
      <h1>我的单据</h1>
      <p>进度取自工单中心；处理完成后可确认验收并评价</p>
    </header>

    <el-table v-loading="loading" :data="rows" class="table" stripe @row-click="(r) => open(r.ticketNo)">
      <el-table-column prop="ticketNo" label="工单号" width="170" />
      <el-table-column prop="title" label="标题" min-width="240" show-overflow-tooltip />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="STATUS_TAG[row.status] || 'info'" size="small" effect="light">
            {{ row.statusLabel }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="处理人" width="110">
        <template #default="{ row }">{{ row.assigneeName || '未派单' }}</template>
      </el-table-column>
      <el-table-column label="提交时间" width="170">
        <template #default="{ row }">{{ fmt(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="响应" width="90">
        <template #default="{ row }">
          <span v-if="row.responseOverdue" class="overdue">超期</span>
          <span v-else class="ok">正常</span>
        </template>
      </el-table-column>
      <el-table-column label="评价" width="90">
        <template #default="{ row }">
          <span v-if="row.accepted" class="ok">已评价</span>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <template #empty><span class="muted">还没有提交过单据</span></template>
    </el-table>

    <el-drawer v-model="drawer.open" size="560px" :with-header="false">
      <div v-loading="drawer.loading" class="detail">
        <template v-if="drawer.progress">
          <header class="d-head">
            <div>
              <h3>{{ drawer.progress.ticket.title }}</h3>
              <p>{{ drawer.progress.ticket.ticketNo }}</p>
            </div>
            <el-tag :type="STATUS_TAG[drawer.progress.ticket.status] || 'info'" effect="light">
              {{ drawer.progress.statusLabel }}
            </el-tag>
          </header>

          <el-descriptions :column="2" border size="small">
            <el-descriptions-item label="处理人">
              {{ drawer.progress.ticket.assigneeName || '未派单' }}
            </el-descriptions-item>
            <el-descriptions-item label="优先级">
              P{{ drawer.progress.ticket.priority }}
            </el-descriptions-item>
            <el-descriptions-item label="提交时间">
              {{ fmt(drawer.progress.ticket.createdAt) }}
            </el-descriptions-item>
            <el-descriptions-item label="响应时限">
              <span :class="{ overdue: drawer.progress.responseOverdue }">
                {{ fmt(drawer.progress.ticket.slaResponseDueAt) }}
              </span>
            </el-descriptions-item>
          </el-descriptions>

          <el-alert
            v-if="drawer.progress.ticket.dispatchReason"
            :title="`派单说明：${drawer.progress.ticket.dispatchReason}`"
            type="info"
            :closable="false"
            show-icon
          />

          <div class="ops">
            <el-button size="small" :loading="drawer.urgent" @click="urge">催办一下</el-button>
            <span class="muted">同一单据 {{ 30 }} 分钟内只能催办一次</span>
          </div>

          <section class="block">
            <span class="label">处理进展</span>
            <el-timeline>
              <el-timeline-item
                v-for="op in drawer.progress.operations"
                :key="op.id"
                :timestamp="fmt(op.createdAt)"
                placement="top"
              >
                <div class="tl-title">{{ op.remark || op.action }}</div>
                <div class="tl-meta">
                  {{ op.operatorName || op.operatorId }} · {{ op.toStatus }}
                </div>
              </el-timeline-item>
            </el-timeline>
          </section>

          <section v-if="drawer.progress.acceptance" class="block">
            <span class="label">我的评价</span>
            <div class="acc">
              <el-tag :type="drawer.progress.acceptance.satisfied ? 'success' : 'danger'" size="small">
                {{ drawer.progress.acceptance.satisfied ? '满意' : '不满意' }}
              </el-tag>
              <el-rate
                v-if="drawer.progress.acceptance.rating"
                :model-value="drawer.progress.acceptance.rating"
                disabled
                size="small"
              />
              <p class="muted">{{ drawer.progress.acceptance.comment || '（未填写评价内容）' }}</p>
            </div>
          </section>

          <section v-else-if="canAccept" class="block">
            <span class="label">完成确认与评价</span>
            <div class="acc-form">
              <el-radio-group v-model="drawer.form.satisfied">
                <el-radio :value="true">满意</el-radio>
                <el-radio :value="false">不满意</el-radio>
              </el-radio-group>
              <el-rate v-model="drawer.form.rating" />
              <el-input
                v-model="drawer.form.comment"
                type="textarea"
                :rows="2"
                maxlength="500"
                show-word-limit
                placeholder="评价内容（可选）"
              />
              <el-button type="primary" size="small" :loading="drawer.submitting" @click="submitAccept">
                提交确认
              </el-button>
            </div>
          </section>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 14px; }
.head h1 { margin: 0 0 4px; font-size: 19px; color: #0e1a2b; }
.head p { margin: 0; font-size: 12.5px; color: #8794a8; }
.table { background: #fff; border: 1px solid #e4eaf4; border-radius: 10px; cursor: pointer; }
.overdue { color: #d64545; font-weight: 600; }
.ok { color: #1a9c5b; }
.muted { color: #93a2b6; font-size: 12px; }
.detail { display: flex; flex-direction: column; gap: 14px; padding-bottom: 20px; }
.d-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; }
.d-head h3 { margin: 0 0 4px; font-size: 16px; color: #0e1a2b; }
.d-head p { margin: 0; font-size: 12px; color: #93a2b6; }
.ops { display: flex; align-items: center; gap: 10px; }
.block { display: flex; flex-direction: column; gap: 8px; }
.label { font-size: 12.5px; font-weight: 600; color: #3c4b60; }
.tl-title { font-size: 13px; color: #0e1a2b; }
.tl-meta { font-size: 11.5px; color: #93a2b6; margin-top: 2px; }
.acc { display: flex; flex-direction: column; gap: 6px; }
.acc-form { display: flex; flex-direction: column; gap: 10px; padding: 12px; background: #f7f9fd; border: 1px solid #e8eef8; border-radius: 8px; }
</style>
