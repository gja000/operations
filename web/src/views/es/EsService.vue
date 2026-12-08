<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  approveRequest,
  cancelRequest,
  fetchApprovers,
  fetchMyRequests,
  fetchPendingApprovals,
  fetchServiceCatalog,
  rejectRequest,
  submitServiceRequest,
} from '@/api/es'

/**
 * 服务申请与审批（FR-ES-04~06）。
 *
 * 需审批的目录在审批通过后才会生成工单（IR-04：未审批不得执行），
 * 申请单状态与工单状态解耦展示，避免把「审批中」误读成「处理中」。
 */
const tab = ref('catalog')
const catalogs = ref([])
const approvers = ref([])
const mine = ref([])
const pending = ref([])
const loading = reactive({ catalog: false, mine: false, pending: false })

const dialog = reactive({
  open: false,
  submitting: false,
  catalog: null,
  approverId: null,
  // 表单字段由服务目录的 formJson 模板驱动（FR-ES-05），不再前后端各写一套固定字段
  fields: [],
  values: {},
})

onMounted(async () => {
  await Promise.all([loadCatalog(), loadMine(), loadPending()])
})

async function loadCatalog() {
  loading.catalog = true
  try {
    catalogs.value = (await fetchServiceCatalog()) || []
    if (catalogs.value.length) approvers.value = (await fetchApprovers()) || []
  } finally {
    loading.catalog = false
  }
}

async function loadMine() {
  loading.mine = true
  try {
    mine.value = (await fetchMyRequests()) || []
  } finally {
    loading.mine = false
  }
}

async function loadPending() {
  loading.pending = true
  try {
    pending.value = (await fetchPendingApprovals()) || []
  } finally {
    loading.pending = false
  }
}

function parseFields(row) {
  try {
    const defs = JSON.parse(row.formJson || '[]')
    return Array.isArray(defs) ? defs : []
  } catch {
    return []
  }
}

function openApply(row) {
  dialog.catalog = row
  dialog.approverId = null
  dialog.fields = parseFields(row)
  dialog.values = {}
  dialog.fields.forEach((f) => {
    dialog.values[f.name] = ''
  })
  dialog.open = true
}

async function submit() {
  if (!dialog.catalog) return
  if (dialog.catalog.needApproval && !dialog.approverId) {
    ElMessage.warning('该服务需要审批，请选择审批人')
    return
  }
  for (const f of dialog.fields) {
    if (f.required && !String(dialog.values[f.name] || '').trim()) {
      ElMessage.warning(`请填写「${f.label || f.name}」`)
      return
    }
  }
  const form = {}
  dialog.fields.forEach((f) => {
    const v = String(dialog.values[f.name] || '').trim()
    if (v) form[f.name] = v
  })
  dialog.submitting = true
  try {
    const view = await submitServiceRequest({
      catalogCode: dialog.catalog.code,
      approverId: dialog.catalog.needApproval ? dialog.approverId : undefined,
      form,
    })
    ElMessage.success(
      view.statusLabel === '待审批' ? '已提交，等待审批' : `已提交并生成工单 ${view.request.ticketNo}`,
    )
    dialog.open = false
    await Promise.all([loadMine(), loadPending()])
    tab.value = 'mine'
  } catch {
    // 拦截器已提示
  } finally {
    dialog.submitting = false
  }
}

async function decide(row, approve) {
  const action = approve ? '通过' : '驳回'
  try {
    const { value } = await ElMessageBox.prompt(`请填写${action}意见（必填）`, `${action}申请 ${row.request.requestNo}`, {
      inputValidator: (v) => (v && v.trim() ? true : '意见不能为空'),
      inputType: 'textarea',
    })
    if (approve) await approveRequest(row.request.requestNo, value.trim())
    else await rejectRequest(row.request.requestNo, value.trim())
    ElMessage.success(`已${action}`)
    await Promise.all([loadPending(), loadMine()])
  } catch {
    // 取消或接口报错（拦截器已提示）
  }
}

async function withdraw(row) {
  try {
    await ElMessageBox.confirm(`确认撤回申请 ${row.request.requestNo}？`, '撤回确认', { type: 'warning' })
    await cancelRequest(row.request.requestNo, '申请人撤回')
    ElMessage.success('已撤回')
    loadMine()
  } catch {
    // 取消
  }
}

function fmt(t) {
  return t ? t.replace('T', ' ').slice(0, 19) : '—'
}

// 表单存储为 JSON 对象，列表里按「字段值」展示比原始 JSON 可读
function fmtForm(json) {
  try {
    const obj = JSON.parse(json || '{}')
    const parts = Object.values(obj).filter((v) => String(v || '').trim())
    return parts.length ? parts.join(' / ') : '—'
  } catch {
    return json || '—'
  }
}

const STATUS_TAG = {
  APPROVING: 'warning',
  APPROVED: 'success',
  REJECTED: 'danger',
  CANCELED: 'info',
}
</script>

<template>
  <div class="page">
    <header class="head">
      <h1>服务申请</h1>
      <p>需审批的服务在通过后才会生成工单；申请进度与工单进度分开查看</p>
    </header>

    <el-tabs v-model="tab">
      <el-tab-pane label="服务目录" name="catalog">
        <div v-loading="loading.catalog" class="catalog">
          <el-empty
            v-if="!catalogs.length"
            description="暂未开放自助申请（服务目录由管理端维护）"
          />
          <el-card v-for="c in catalogs" :key="c.code" shadow="never" class="cat-card">
            <div class="cat-head">
              <div>
                <b>{{ c.name }}</b>
                <el-tag v-if="c.category" size="small" effect="plain" class="tag">{{ c.category }}</el-tag>
                <el-tag v-if="c.needApproval" size="small" type="warning" effect="plain" class="tag">
                  需审批
                </el-tag>
              </div>
              <el-button size="small" type="primary" plain @click="openApply(c)">申请</el-button>
            </div>
            <p class="cat-desc">{{ c.description || '—' }}</p>
            <p v-if="c.slaNote" class="cat-sla">SLA：{{ c.slaNote }}</p>
          </el-card>
        </div>
      </el-tab-pane>

      <el-tab-pane label="我的申请" name="mine">
        <el-table v-loading="loading.mine" :data="mine" stripe>
          <el-table-column prop="request.requestNo" label="申请单号" width="220" />
          <el-table-column prop="catalogName" label="服务" min-width="160" />
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="STATUS_TAG[row.request.status] || 'info'" size="small" effect="light">
                {{ row.statusLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="审批人" width="110">
            <template #default="{ row }">{{ row.request.approverName || '—' }}</template>
          </el-table-column>
          <el-table-column label="关联工单" width="170">
            <template #default="{ row }">{{ row.request.ticketNo || '—' }}</template>
          </el-table-column>
          <el-table-column label="提交时间" width="170">
            <template #default="{ row }">{{ fmt(row.request.createdAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="90">
            <template #default="{ row }">
              <el-button
                v-if="row.request.status === 'APPROVING'"
                text
                type="danger"
                size="small"
                @click="withdraw(row)"
              >
                撤回
              </el-button>
            </template>
          </el-table-column>
          <template #empty><span class="muted">还没有提交过申请</span></template>
        </el-table>
      </el-tab-pane>

      <el-tab-pane :label="`待我审批（${pending.length}）`" name="pending">
        <el-table v-loading="loading.pending" :data="pending" stripe>
          <el-table-column prop="request.requestNo" label="申请单号" width="220" />
          <el-table-column prop="catalogName" label="服务" min-width="150" />
          <el-table-column prop="request.applicantName" label="申请人" width="110" />
          <el-table-column label="提交时间" width="170">
            <template #default="{ row }">{{ fmt(row.request.createdAt) }}</template>
          </el-table-column>
          <el-table-column label="表单" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ fmtForm(row.request.formJson) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="150">
            <template #default="{ row }">
              <el-button text type="primary" size="small" @click="decide(row, true)">通过</el-button>
              <el-button text type="danger" size="small" @click="decide(row, false)">驳回</el-button>
            </template>
          </el-table-column>
          <template #empty><span class="muted">没有待你审批的申请</span></template>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="dialog.open" :title="`申请：${dialog.catalog?.name || ''}`" width="520px">
      <el-form label-width="90px">
        <el-form-item v-if="dialog.catalog?.needApproval" label="审批人" required>
          <el-select v-model="dialog.approverId" class="w-full" placeholder="选择审批人">
            <el-option
              v-for="a in approvers"
              :key="a.userId"
              :label="a.displayName || String(a.userId)"
              :value="a.userId"
            />
          </el-select>
        </el-form-item>
        <el-form-item
          v-for="f in dialog.fields"
          :key="f.name"
          :label="f.label || f.name"
          :required="!!f.required"
        >
          <el-input
            v-if="f.type === 'textarea'"
            v-model="dialog.values[f.name]"
            type="textarea"
            :rows="3"
            maxlength="200"
            show-word-limit
            :placeholder="f.placeholder || ''"
          />
          <el-input
            v-else
            v-model="dialog.values[f.name]"
            maxlength="200"
            :placeholder="f.placeholder || ''"
          />
        </el-form-item>
        <el-alert
          v-if="dialog.catalog?.slaNote"
          :title="`SLA：${dialog.catalog.slaNote}`"
          type="info"
          :closable="false"
          show-icon
        />
      </el-form>
      <template #footer>
        <el-button @click="dialog.open = false">取消</el-button>
        <el-button type="primary" :loading="dialog.submitting" @click="submit">提交申请</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 14px; }
.head h1 { margin: 0 0 4px; font-size: 19px; color: #0e1a2b; }
.head p { margin: 0; font-size: 12.5px; color: #8794a8; }
.catalog { display: flex; flex-direction: column; gap: 10px; }
.cat-card { border: 1px solid #e4eaf4; border-radius: 10px; }
.cat-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.tag { margin-left: 8px; }
.cat-desc { margin: 8px 0 0; font-size: 12.5px; color: #5a6a80; }
.cat-sla { margin: 6px 0 0; font-size: 12px; color: #8794a8; }
.muted { color: #93a2b6; }
.w-full { width: 100%; }
</style>
