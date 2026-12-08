<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createPlan,
  fetchPlans,
  fetchRunDetail,
  fetchRuns,
  fetchTemplates,
  handleIssue,
  runPlanNow,
  syncRun,
  togglePlan,
} from '@/api/inspect'
import { getUser, hasPermission } from '@/api/session'

/**
 * OM 巡检中心（FR-OM-15~17）。
 *
 * 三条约束在界面上的体现：
 *  - 计划只定义「模板 + 周期 + 范围」，不改动已下发任务（FR-OM-15）；
 *  - 报告与异常来自探针回传原文的解析结果，可点开逐项核对（FR-OM-16）；
 *  - 异常只有「整改」与「转告警」两个出口，都能看到生成后的单号（FR-OM-17 / IR-06）。
 */

const user = getUser('om')
const canManage = computed(() => hasPermission(user, 'inspect:manage'))
const canHandle = computed(() => hasPermission(user, 'inspect:handle'))

const tab = ref('plans')

/* ---------------- 计划 ---------------- */
const plans = ref([])
const templates = ref([])
const plansLoading = ref(false)

const SCOPE_TEXT = { ALL: '全部资产', ORG: '按组织', BIZ: '按业务线', IDC: '按机房' }
const SCOPE_TAG = { ALL: 'info', ORG: 'primary', BIZ: 'success', IDC: 'warning' }

async function loadPlans() {
  plansLoading.value = true
  try {
    plans.value = (await fetchPlans()) || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '巡检计划加载失败')
  } finally {
    plansLoading.value = false
  }
}

async function loadTemplates() {
  try {
    templates.value = (await fetchTemplates(true)) || []
  } catch (e) {
    templates.value = []
  }
}

const planDialog = reactive({ open: false, saving: false, form: {} })

function openPlanDialog() {
  Object.assign(planDialog, {
    open: true,
    saving: false,
    form: {
      name: '',
      templateId: templates.value[0]?.id || null,
      scopeType: 'ALL',
      deptId: null,
      bizId: null,
      idcId: null,
      intervalMinutes: 1440,
      enabled: true,
    },
  })
}

async function savePlan() {
  if (!planDialog.form.name.trim()) {
    ElMessage.warning('请填写计划名称')
    return
  }
  if (!planDialog.form.templateId) {
    ElMessage.warning('请选择巡检模板')
    return
  }
  planDialog.saving = true
  try {
    await createPlan(planDialog.form)
    ElMessage.success('计划已创建')
    planDialog.open = false
    loadPlans()
  } catch (e) {
    // 拦截器已提示
  } finally {
    planDialog.saving = false
  }
}

async function onToggle(row) {
  try {
    await togglePlan(row.id, !row.enabled)
    ElMessage.success(row.enabled ? '计划已停用' : '计划已启用')
    loadPlans()
  } catch (e) {
    // 拦截器已提示
  }
}

async function onRunNow(row) {
  try {
    await ElMessageBox.confirm(
      `将立即对「${row.name}」范围内资产下发巡检任务，是否继续？`,
      '立即执行',
      { type: 'info', confirmButtonText: '下发', cancelButtonText: '取消' }
    )
  } catch (e) {
    return
  }
  try {
    const r = await runPlanNow(row.id)
    ElMessage.success(`已创建批次 ${r.runNo}，可在「批次与异常」中查看下发结果`)
    tab.value = 'runs'
    loadRuns()
  } catch (e) {
    // 拦截器已提示
  }
}

/* ---------------- 批次 ---------------- */
const runs = ref([])
const runsLoading = ref(false)

async function loadRuns() {
  runsLoading.value = true
  try {
    runs.value = (await fetchRuns(100)) || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '巡检批次加载失败')
  } finally {
    runsLoading.value = false
  }
}

const RUN_STATUS_TAG = { RUNNING: 'warning', DONE: 'success', PARTIAL: 'warning', FAILED: 'danger' }
const RUN_STATUS_TEXT = { RUNNING: '执行中', DONE: '已完成', PARTIAL: '部分完成', FAILED: '失败' }
const RESULT_TAG = { PASS: 'success', WARN: 'warning', PARTIAL: 'warning', FAIL: 'danger', PENDING: 'info', TIMEOUT: 'info' }
const RESULT_TEXT = { PASS: '正常', WARN: '警告', PARTIAL: '部分失败', FAIL: '严重', PENDING: '待执行', TIMEOUT: '超时' }
// 巡检异常级别：UNKNOWN 表示检查项没取到值（不等于正常，也不等于阈值告警）
const SEVERITY_TAG = { CRIT: 'danger', WARN: 'warning', UNKNOWN: 'info' }
const SEVERITY_TEXT = { CRIT: '严重', WARN: '警告', UNKNOWN: '未取到值' }

const drawer = reactive({
  open: false,
  loading: false,
  run: null,
  tasks: [],
  reports: [],
  issues: [],
})

async function openRun(row) {
  drawer.open = true
  drawer.loading = true
  drawer.run = null
  drawer.tasks = []
  drawer.reports = []
  drawer.issues = []
  try {
    const d = await fetchRunDetail(row.runNo)
    drawer.run = d.run
    drawer.tasks = d.tasks || []
    drawer.reports = d.reports || []
    drawer.issues = d.issues || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '批次详情加载失败')
    drawer.open = false
  } finally {
    drawer.loading = false
  }
}

async function onSync() {
  if (!drawer.run) return
  try {
    const r = await syncRun(drawer.run.runNo)
    ElMessage.success(`已回收 ${r.reported} 份报告`)
    await openRun({ runNo: drawer.run.runNo })
    loadRuns()
  } catch (e) {
    // 拦截器已提示
  }
}

/** 列表行直接回收：必须先打开详情拿到批次号，否则 onSync 没有上下文 */
async function syncFromList(row) {
  await openRun(row)
  await onSync()
}

/* ---------------- 异常处置 ---------------- */
const handling = ref(0)

async function onHandle(issue, type) {
  const label = type === 'TICKET' ? '整改（转工单）' : '转告警'
  let remark = ''
  try {
    const r = await ElMessageBox.prompt(
      type === 'TICKET'
        ? '将走工单中心统一建单入口（与告警转单同池排队），可填写处置说明：'
        : '将上报至告警中心，仍按收敛规则处理（可能被抑制），可填写说明：',
      label,
      { inputPlaceholder: '可选', confirmButtonText: '确认', cancelButtonText: '取消', inputValue: '' }
    )
    remark = r.value || ''
  } catch (e) {
    return
  }
  handling.value = issue.id
  try {
    const r = await handleIssue(issue.id, type, remark)
    if (r.suppressed) {
      ElMessage.warning(`已转告警 ${r.handleNo}，但被收敛抑制：${r.suppressReason || '同源合并'}（未通知）`)
    } else {
      ElMessage.success(`已${label}：${r.handleNo}`)
    }
    await openRun({ runNo: drawer.run.runNo })
  } catch (e) {
    // 拦截器已提示
  } finally {
    handling.value = 0
  }
}

function fmtTime(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').replace('Z', '').slice(0, 19)
}

function parseItems(json) {
  try {
    const arr = JSON.parse(json || '[]')
    return Array.isArray(arr) ? arr : []
  } catch (e) {
    return []
  }
}

onMounted(() => {
  loadPlans()
  loadTemplates()
  loadRuns()
})
</script>

<template>
  <div class="inspect">
    <el-tabs v-model="tab">
      <!-- ---------------- 计划 ---------------- -->
      <el-tab-pane label="巡检计划" name="plans">
        <div class="toolbar">
          <el-button v-if="canManage" type="primary" size="small" @click="openPlanDialog">
            新建计划
          </el-button>
          <el-button size="small" :loading="plansLoading" @click="loadPlans">刷新</el-button>
          <span class="hint">周期与范围均可配置，修改周期不影响已下发批次</span>
        </div>

        <el-table v-loading="plansLoading" :data="plans" size="small" empty-text="暂无巡检计划">
          <el-table-column prop="planNo" label="计划编号" width="180" />
          <el-table-column prop="name" label="名称" min-width="160" />
          <el-table-column prop="templateCode" label="模板" width="150" />
          <el-table-column label="范围" width="110">
            <template #default="{ row }">
              <el-tag :type="SCOPE_TAG[row.scopeType] || 'info'" size="small">
                {{ SCOPE_TEXT[row.scopeType] || row.scopeType }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="周期" width="110">
            <template #default="{ row }">
              {{ row.intervalMinutes >= 1440 ? `${Math.round(row.intervalMinutes / 1440)} 天` : `${row.intervalMinutes} 分钟` }}
            </template>
          </el-table-column>
          <el-table-column label="下次执行" width="170">
            <template #default="{ row }">{{ fmtTime(row.nextRunAt) }}</template>
          </el-table-column>
          <el-table-column label="上次执行" width="170">
            <template #default="{ row }">{{ fmtTime(row.lastRunAt) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
                {{ row.enabled ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="170" fixed="right">
            <template #default="{ row }">
              <el-button v-if="canManage" link type="primary" size="small" @click="onRunNow(row)">
                立即执行
              </el-button>
              <el-button v-if="canManage" link size="small" @click="onToggle(row)">
                {{ row.enabled ? '停用' : '启用' }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ---------------- 批次与异常 ---------------- -->
      <el-tab-pane label="批次与异常" name="runs">
        <div class="toolbar">
          <el-button size="small" :loading="runsLoading" @click="loadRuns">刷新批次</el-button>
          <span class="hint">报告需点击批次后的「回收报告」从探针拉取，可重复回收（幂等）</span>
        </div>

        <el-table v-loading="runsLoading" :data="runs" size="small" empty-text="暂无巡检批次">
          <el-table-column prop="runNo" label="批次号" width="230" />
          <el-table-column prop="planName" label="计划" min-width="150" />
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="RUN_STATUS_TAG[row.status] || 'info'" size="small">
                {{ RUN_STATUS_TEXT[row.status] || row.status }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="totalTargets" label="目标" width="80" />
          <el-table-column prop="dispatched" label="已下发" width="80" />
          <el-table-column prop="reported" label="已回报" width="80" />
          <el-table-column label="异常项" width="90">
            <template #default="{ row }">
              <span :class="{ 'crit-count': row.issueCount > 0 }">{{ row.issueCount }}</span>
            </template>
          </el-table-column>
          <el-table-column label="开始时间" width="170">
            <template #default="{ row }">{{ fmtTime(row.startedAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="160" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openRun(row)">详情</el-button>
              <el-button link size="small" @click="syncFromList(row)">回收报告</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <!-- 新建计划 -->
    <el-dialog v-model="planDialog.open" title="新建巡检计划" width="520px">
      <el-form label-width="96px" size="small">
        <el-form-item label="计划名称" required>
          <el-input v-model="planDialog.form.name" placeholder="如：每日主机基础巡检" />
        </el-form-item>
        <el-form-item label="巡检模板" required>
          <el-select v-model="planDialog.form.templateId" style="width: 100%">
            <el-option v-for="t in templates" :key="t.id" :label="`${t.name}（${t.code}）`" :value="t.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="范围类型">
          <el-select v-model="planDialog.form.scopeType" style="width: 100%">
            <el-option label="全部资产" value="ALL" />
            <el-option label="按组织" value="ORG" />
            <el-option label="按业务线" value="BIZ" />
            <el-option label="按机房" value="IDC" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="planDialog.form.scopeType === 'ORG'" label="组织 ID">
          <el-input-number v-model="planDialog.form.deptId" :min="1" controls-position="right" />
        </el-form-item>
        <el-form-item v-if="planDialog.form.scopeType === 'BIZ'" label="业务线 ID">
          <el-input-number v-model="planDialog.form.bizId" :min="1" controls-position="right" />
        </el-form-item>
        <el-form-item v-if="planDialog.form.scopeType === 'IDC'" label="机房 ID">
          <el-input-number v-model="planDialog.form.idcId" :min="1" controls-position="right" />
        </el-form-item>
        <el-form-item label="执行周期">
          <el-input-number v-model="planDialog.form.intervalMinutes" :min="1" controls-position="right" />
          <span class="unit-hint">分钟（1440 = 每天）</span>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="planDialog.form.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button size="small" @click="planDialog.open = false">取消</el-button>
        <el-button size="small" type="primary" :loading="planDialog.saving" @click="savePlan">保存</el-button>
      </template>
    </el-dialog>

    <!-- 批次详情 -->
    <el-drawer v-model="drawer.open" title="巡检批次详情" size="70%">
      <div v-loading="drawer.loading">
        <template v-if="drawer.run">
          <el-descriptions :column="4" size="small" border>
            <el-descriptions-item label="批次号">{{ drawer.run.runNo }}</el-descriptions-item>
            <el-descriptions-item label="计划">{{ drawer.run.planName }}</el-descriptions-item>
            <el-descriptions-item label="目标/下发/回报">
              {{ drawer.run.totalTargets }} / {{ drawer.run.dispatched }} / {{ drawer.run.reported }}
            </el-descriptions-item>
            <el-descriptions-item label="开始">{{ fmtTime(drawer.run.startedAt) }}</el-descriptions-item>
          </el-descriptions>

          <div class="drawer-actions">
            <el-button size="small" @click="onSync">回收报告</el-button>
          </div>

          <el-tabs>
            <el-tab-pane :label="`任务（${drawer.tasks.length}）`">
              <el-table :data="drawer.tasks" size="small" empty-text="暂无任务">
                <el-table-column prop="ciNo" label="资产" min-width="140" />
                <el-table-column prop="probeId" label="探针" width="180" />
                <el-table-column label="状态" width="100">
                  <template #default="{ row }">
                    <el-tag :type="RESULT_TAG[row.status] || 'info'" size="small">
                      {{ RESULT_TEXT[row.status] || row.status }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="summary" label="摘要" min-width="200" />
              </el-table>
            </el-tab-pane>

            <el-tab-pane :label="`报告（${drawer.reports.length}）`">
              <el-table :data="drawer.reports" size="small" empty-text="暂无报告">
                <el-table-column prop="ciNo" label="资产" width="140" />
                <el-table-column prop="ciName" label="名称" min-width="130" />
                <el-table-column label="结论" width="90">
                  <template #default="{ row }">
                    <el-tag :type="RESULT_TAG[row.status] || 'info'" size="small">
                      {{ RESULT_TEXT[row.status] || row.status }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="summary" label="摘要" min-width="180" />
                <el-table-column label="逐项结果" min-width="260">
                  <template #default="{ row }">
                    <span
                      v-for="it in parseItems(row.itemsJson)"
                      :key="it.key"
                      class="item-chip"
                      :class="it.severity ? it.severity.toLowerCase() : 'ok'"
                      :title="it.error || ''"
                    >
                      {{ it.name }} {{ it.value === null ? '未取到' : it.value }}{{ it.unit }}
                    </span>
                  </template>
                </el-table-column>
                <el-table-column label="采集时间" width="165">
                  <template #default="{ row }">{{ fmtTime(row.collectedAt) }}</template>
                </el-table-column>
              </el-table>
            </el-tab-pane>

            <el-tab-pane :label="`异常（${drawer.issues.length}）`">
              <el-alert
                type="info"
                :closable="false"
                show-icon
                title="异常只有两个出口：整改（转工单，同池排队）与转告警（仍受收敛约束）"
                class="issue-tip"
              />
              <el-table :data="drawer.issues" size="small" empty-text="暂无异常项">
                <el-table-column prop="ciNo" label="资产" width="140" />
                <el-table-column prop="ciName" label="名称" min-width="120" />
                <el-table-column prop="itemName" label="检查项" width="130" />
                <el-table-column label="级别" width="80">
                  <template #default="{ row }">
                    <el-tag :type="SEVERITY_TAG[row.severity] || 'warning'" size="small">
                      {{ SEVERITY_TEXT[row.severity] || '警告' }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="valueText" label="实测值" width="110" />
                <el-table-column label="处置" min-width="180">
                  <template #default="{ row }">
                    <template v-if="row.handleType === 'NONE'">
                      <el-button
                        v-if="canHandle"
                        link
                        type="primary"
                        size="small"
                        :loading="handling === row.id"
                        @click="onHandle(row, 'TICKET')"
                      >
                        整改
                      </el-button>
                      <el-button
                        v-if="canHandle"
                        link
                        type="warning"
                        size="small"
                        :loading="handling === row.id"
                        @click="onHandle(row, 'ALERT')"
                      >
                        转告警
                      </el-button>
                    </template>
                    <span v-else class="handled">
                      {{ row.handleType === 'TICKET' ? '已整改' : '已转告警' }}
                      <b>{{ row.handleNo }}</b>
                    </span>
                  </template>
                </el-table-column>
              </el-table>
            </el-tab-pane>
          </el-tabs>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.inspect {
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

.unit-hint {
  margin-left: 8px;
  font-size: 12px;
  color: #8794a8;
}

.crit-count {
  color: #c53030;
  font-weight: 600;
}

.drawer-actions {
  margin: 12px 0;
}

.issue-tip {
  margin-bottom: 10px;
}

.item-chip {
  display: inline-block;
  margin: 2px 6px 2px 0;
  padding: 1px 7px;
  border-radius: 10px;
  font-size: 11.5px;
  background: #eef4ff;
  color: #33507a;
}

.item-chip.warn {
  background: #fdf3e3;
  color: #b7791f;
}

.item-chip.crit {
  background: #fdecec;
  color: #c53030;
}

/* 未取到值：灰色虚线，与「正常」「告警」都区分开 */
.item-chip.unknown {
  background: #f2f3f5;
  color: #6b7280;
  border: 1px dashed #c4c8d0;
}

.handled {
  font-size: 12px;
  color: #4b5b73;
}

.handled b {
  color: #2f86ff;
  margin-left: 4px;
}
</style>
