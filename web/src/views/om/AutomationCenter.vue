<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  applyScript,
  decideApproval,
  fetchApprovals,
  fetchExecutions,
  fetchScripts,
  syncExecutions,
} from '@/api/automation'
import { fetchAssets } from '@/api/cmdb'
import { getUser, hasPermission } from '@/api/session'

/**
 * OM 自动化运维（FR-OM-21~23）。
 *
 * IR-04 在界面上的硬约束：
 *  - 高危脚本提交后只生成审批单，页面上明确显示「待审批，尚未执行」；
 *  - 审批通过才产生执行记录；前端不提供任何绕过审批的执行入口；
 *  - 执行记录展示审批单号，便于审计回溯「这次变更谁批的」。
 */

const user = getUser('om')
const canExecute = computed(() => hasPermission(user, 'automation:execute'))
const canApprove = computed(() => hasPermission(user, 'automation:approve'))

const tab = ref('scripts')
const RISK_TAG = { HIGH: 'danger', MEDIUM: 'warning', LOW: 'info' }

/* ---------------- 脚本库 ---------------- */
const scripts = ref([])
const scriptsLoading = ref(false)

async function loadScripts() {
  scriptsLoading.value = true
  try {
    scripts.value = (await fetchScripts(false)) || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '脚本库加载失败')
  } finally {
    scriptsLoading.value = false
  }
}

const scriptDrawer = reactive({ open: false, row: null })

function openScript(row) {
  scriptDrawer.row = row
  scriptDrawer.open = true
}

function parseParams(json) {
  try {
    const arr = JSON.parse(json || '[]')
    return Array.isArray(arr) ? arr : []
  } catch (e) {
    return []
  }
}

/* ---------------- 申请执行 ---------------- */
const assets = ref([])
const applyForm = reactive({ scriptId: null, ciNos: [], params: {} })
const applying = ref(false)
const lastApply = ref(null)

const activeScript = computed(() => scripts.value.find((s) => s.id === applyForm.scriptId) || null)
const activeParams = computed(() => (activeScript.value ? parseParams(activeScript.value.paramsJson) : []))

async function loadAssets() {
  try {
    const page = await fetchAssets({ pageNo: 1, pageSize: 100 })
    assets.value = page.list || []
  } catch (e) {
    assets.value = []
  }
}

function onScriptChange() {
  applyForm.params = {}
  for (const p of activeParams.value) {
    if (p.default) applyForm.params[p.name] = p.default
  }
}

async function submitApply() {
  if (!applyForm.scriptId) {
    ElMessage.warning('请选择脚本')
    return
  }
  if (!applyForm.ciNos.length) {
    ElMessage.warning('请至少选择一个执行目标')
    return
  }
  applying.value = true
  try {
    const r = await applyScript({
      scriptId: applyForm.scriptId,
      ciNos: applyForm.ciNos,
      params: applyForm.params,
    })
    lastApply.value = r
    if (r.needApproval) {
      ElMessage.warning(`已提交审批 ${r.approvalNo}，审批通过后才会执行`)
      tab.value = 'approval'
      loadApprovals()
    } else {
      ElMessage.success(`已下发执行，共 ${r.execIds?.length || 0} 个目标（免审批凭据 ${r.approvalNo}）`)
      tab.value = 'records'
      loadExecutions()
    }
  } catch (e) {
    // 拦截器已提示
  } finally {
    applying.value = false
  }
}

/* ---------------- 审批 ---------------- */
const approvals = ref([])
const approvalsLoading = ref(false)

async function loadApprovals() {
  approvalsLoading.value = true
  try {
    approvals.value = (await fetchApprovals()) || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '审批列表加载失败')
  } finally {
    approvalsLoading.value = false
  }
}

const APPROVAL_TAG = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', CANCELLED: 'info' }
const APPROVAL_TEXT = { PENDING: '待审批', APPROVED: '已通过', REJECTED: '已驳回', CANCELLED: '已取消' }

async function onDecide(row, approved) {
  let opinion = ''
  try {
    const r = await ElMessageBox.prompt(
      approved ? '确认执行该脚本？通过后将立即下发到目标资产。' : '请填写驳回原因：',
      approved ? '审批通过' : '驳回申请',
      { inputPlaceholder: approved ? '可选' : '驳回原因', confirmButtonText: '确定', cancelButtonText: '取消' }
    )
    opinion = r.value || ''
  } catch (e) {
    return
  }
  try {
    const r = await decideApproval(row.approvalNo, approved, opinion)
    if (approved) {
      ElMessage.success(`已通过并下发 ${r.execIds?.length || 0} 个目标`)
      tab.value = 'records'
      loadExecutions()
    } else {
      ElMessage.success('已驳回')
    }
    loadApprovals()
  } catch (e) {
    // 拦截器已提示
  }
}

/* ---------------- 执行记录 ---------------- */
const executions = ref([])
const execLoading = ref(false)

async function loadExecutions() {
  execLoading.value = true
  try {
    executions.value = (await fetchExecutions({})) || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '执行记录加载失败')
  } finally {
    execLoading.value = false
  }
}

async function onSync() {
  try {
    const r = await syncExecutions(null)
    ElMessage.success(`已同步 ${r.synced} 条执行结果`)
    loadExecutions()
  } catch (e) {
    // 拦截器已提示
  }
}

const EXEC_TAG = { PENDING: 'info', RUNNING: 'warning', SUCCESS: 'success', FAILED: 'danger', REJECTED: 'info' }
const EXEC_TEXT = { PENDING: '待执行', RUNNING: '执行中', SUCCESS: '成功', FAILED: '失败', REJECTED: '已拒绝' }

function fmtTime(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').replace('Z', '').slice(0, 19)
}

onMounted(() => {
  loadScripts()
  loadAssets()
  loadApprovals()
  loadExecutions()
})
</script>

<template>
  <div class="automation">
    <el-tabs v-model="tab">
      <!-- ---------------- 脚本库 ---------------- -->
      <el-tab-pane label="脚本库" name="scripts">
        <div class="toolbar">
          <el-button size="small" :loading="scriptsLoading" @click="loadScripts">刷新</el-button>
          <span class="hint">脚本风险级别决定是否需要审批；高危脚本必须审批通过后才可执行</span>
        </div>
        <el-table v-loading="scriptsLoading" :data="scripts" size="small" empty-text="暂无脚本">
          <el-table-column prop="code" label="编码" width="160" />
          <el-table-column prop="name" label="名称" min-width="160" />
          <el-table-column prop="scriptType" label="类型" width="110" />
          <el-table-column label="风险" width="90">
            <template #default="{ row }">
              <el-tag :type="RISK_TAG[row.riskLevel] || 'info'" size="small">{{ row.riskLevel }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="targetTypes" label="适用对象" width="110" />
          <el-table-column prop="timeoutSec" label="超时(s)" width="90" />
          <el-table-column label="状态" width="80">
            <template #default="{ row }">
              <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
                {{ row.enabled ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openScript(row)">查看</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ---------------- 申请执行 ---------------- -->
      <el-tab-pane label="申请执行" name="apply">
        <el-form label-width="96px" size="small" class="apply-form">
          <el-form-item label="脚本" required>
            <el-select
              v-model="applyForm.scriptId"
              style="width: 100%"
              placeholder="选择要执行的脚本"
              @change="onScriptChange"
            >
              <el-option
                v-for="s in scripts.filter((x) => x.enabled)"
                :key="s.id"
                :label="`${s.name}（${s.riskLevel}）`"
                :value="s.id"
              />
            </el-select>
          </el-form-item>

          <el-alert
            v-if="activeScript && activeScript.riskLevel === 'HIGH'"
            type="warning"
            :closable="false"
            show-icon
            title="高危脚本：提交后进入审批，审批通过前不会执行"
            class="gap"
          />

          <el-form-item label="执行目标" required>
            <el-select
              v-model="applyForm.ciNos"
              multiple
              filterable
              style="width: 100%"
              placeholder="选择资产（最多 50 个，超出请分批）"
            >
              <el-option
                v-for="a in assets"
                :key="a.ciNo"
                :label="`${a.name}（${a.ciNo}${a.ip ? ' / ' + a.ip : ''}）`"
                :value="a.ciNo"
              />
            </el-select>
          </el-form-item>

          <el-form-item v-for="p in activeParams" :key="p.name" :label="p.label || p.name">
            <el-input v-model="applyForm.params[p.name]" :placeholder="p.default || p.pattern || ''" />
          </el-form-item>

          <el-form-item>
            <el-button type="primary" size="small" :loading="applying" :disabled="!canExecute" @click="submitApply">
              提交申请
            </el-button>
          </el-form-item>
        </el-form>

        <el-alert
          v-if="lastApply && lastApply.needApproval"
          type="info"
          :closable="false"
          show-icon
          :title="`最近一次申请：${lastApply.approvalNo} 待审批（尚未执行）`"
        />
      </el-tab-pane>

      <!-- ---------------- 审批 ---------------- -->
      <el-tab-pane label="审批" name="approval">
        <div class="toolbar">
          <el-button size="small" :loading="approvalsLoading" @click="loadApprovals">刷新</el-button>
          <span class="hint">审批人不能审批自己提交的申请（职责分离）</span>
        </div>
        <el-table v-loading="approvalsLoading" :data="approvals" size="small" empty-text="暂无审批单">
          <el-table-column prop="approvalNo" label="审批单号" width="200" />
          <el-table-column prop="scriptName" label="脚本" min-width="150" />
          <el-table-column prop="applicantName" label="申请人" width="110" />
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="APPROVAL_TAG[row.status] || 'info'" size="small">
                {{ APPROVAL_TEXT[row.status] || row.status }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="opinion" label="意见" min-width="150" />
          <el-table-column label="申请时间" width="170">
            <template #default="{ row }">{{ fmtTime(row.appliedAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <template v-if="row.status === 'PENDING'">
                <el-button
                  v-if="canApprove"
                  link
                  type="primary"
                  size="small"
                  @click="onDecide(row, true)"
                >
                  通过并执行
                </el-button>
                <el-button v-if="canApprove" link type="danger" size="small" @click="onDecide(row, false)">
                  驳回
                </el-button>
              </template>
              <span v-else class="handled">{{ fmtTime(row.decidedAt) }}</span>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ---------------- 执行记录 ---------------- -->
      <el-tab-pane label="执行记录" name="records">
        <div class="toolbar">
          <el-button size="small" :loading="execLoading" @click="loadExecutions">刷新</el-button>
          <el-button size="small" @click="onSync">回读执行结果</el-button>
          <span class="hint">每条执行记录都带审批单号（免审批的低危脚本为 AUTO- 前缀），可追溯</span>
        </div>
        <el-table v-loading="execLoading" :data="executions" size="small" empty-text="暂无执行记录">
          <el-table-column prop="execId" label="执行标识" min-width="240" />
          <el-table-column prop="approvalNo" label="审批单号" width="200" />
          <el-table-column prop="scriptName" label="脚本" min-width="130" />
          <el-table-column prop="ciNo" label="目标资产" width="150" />
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="EXEC_TAG[row.status] || 'info'" size="small">
                {{ EXEC_TEXT[row.status] || row.status }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="resultSummary" label="结果" min-width="180" />
          <el-table-column label="下发时间" width="170">
            <template #default="{ row }">{{ fmtTime(row.startedAt) }}</template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <el-drawer v-model="scriptDrawer.open" title="脚本详情" size="45%">
      <template v-if="scriptDrawer.row">
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item label="编码">{{ scriptDrawer.row.code }}</el-descriptions-item>
          <el-descriptions-item label="名称">{{ scriptDrawer.row.name }}</el-descriptions-item>
          <el-descriptions-item label="类型">{{ scriptDrawer.row.scriptType }}</el-descriptions-item>
          <el-descriptions-item label="风险级别">{{ scriptDrawer.row.riskLevel }}</el-descriptions-item>
          <el-descriptions-item label="适用对象">{{ scriptDrawer.row.targetTypes || '不限' }}</el-descriptions-item>
          <el-descriptions-item label="超时">{{ scriptDrawer.row.timeoutSec }} 秒</el-descriptions-item>
        </el-descriptions>

        <h4 class="drawer-title">脚本正文</h4>
        <pre class="script-body">{{ scriptDrawer.row.content }}</pre>

        <h4 class="drawer-title">参数模板</h4>
        <el-table :data="parseParams(scriptDrawer.row.paramsJson)" size="small" empty-text="无参数">
          <el-table-column prop="name" label="参数" width="140" />
          <el-table-column prop="label" label="说明" min-width="140" />
          <el-table-column prop="default" label="默认值" width="110" />
          <el-table-column prop="pattern" label="格式" min-width="140" />
          <el-table-column label="必填" width="80">
            <template #default="{ row }">{{ row.required ? '是' : '否' }}</template>
          </el-table-column>
        </el-table>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.automation {
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 10px;
  padding: 8px 16px 18px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.hint {
  font-size: 12px;
  color: #8794a8;
}

.apply-form {
  max-width: 720px;
}

.gap {
  margin-bottom: 12px;
}

.drawer-title {
  margin: 18px 0 8px;
  font-size: 13px;
  color: #0e1a2b;
}

.script-body {
  margin: 0;
  padding: 12px;
  background: #0f1b2d;
  color: #d6e2f3;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
}

.handled {
  font-size: 12px;
  color: #8794a8;
}
</style>
