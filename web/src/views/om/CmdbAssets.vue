<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createAsset,
  deleteAsset,
  fetchAsset,
  fetchAssetChanges,
  fetchAssets,
  fetchAssetVersions,
  fetchMeta,
  fetchRelations,
  updateAsset,
} from '@/api/cmdb'
import { fetchProbesByIp } from '@/api/probe'
import { getUser, hasPermission } from '@/api/session'
import DiscoveryPanel from '@/components/DiscoveryPanel.vue'

const user = getUser('om')
const canWrite = computed(() => hasPermission(user, 'cmdb:write'))

/** 拓扑发现回写（FR-CE-03）：探针发现 → 与台账比对 → 分类回写 */
const discoveryRef = ref(null)

const CI_TYPES = {
  APPLICATION: '应用',
  HOST: '主机',
  DATABASE: '数据库',
  MIDDLEWARE: '中间件',
  NETWORK: '网络',
  STORAGE: '存储',
  OTHER: '其他',
}
const STATUS = {
  RUNNING: '运行中',
  ALERT: '告警',
  OFFLINE: '离线',
  MAINTENANCE: '维护',
}
const STATUS_TAG = {
  RUNNING: 'success',
  ALERT: 'danger',
  OFFLINE: 'info',
  MAINTENANCE: 'warning',
}

/* 变更类型（值域见 cmdb_ci_change.change_type 注释） */
const CHANGE_TYPE = {
  CREATE: '新建',
  UPDATE: '修改',
  DELETE: '删除',
  RELATION: '关系变更',
  IMPORT: '批量导入',
}
const CHANGE_TAG = {
  CREATE: 'success',
  UPDATE: 'primary',
  DELETE: 'danger',
  RELATION: 'warning',
  IMPORT: 'info',
}

const loading = ref(false)
const error = ref('')
const rows = ref([])
const total = ref(0)
const meta = reactive({ departments: [], idcs: [], bizs: [] })

const query = reactive({
  keyword: '',
  ciType: '',
  status: '',
  deptId: null,
  idcId: null,
  bizId: null,
  pageNo: 1,
  pageSize: 10,
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    const page = await fetchAssets(
      {
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        keyword: query.keyword || undefined,
        ciType: query.ciType || undefined,
        status: query.status || undefined,
        deptId: query.deptId || undefined,
        idcId: query.idcId || undefined,
        bizId: query.bizId || undefined,
      },
      'om'
    )
    rows.value = page.list || []
    total.value = page.total || 0
  } catch (e) {
    error.value = e?.response?.data?.message || e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function search() {
  query.pageNo = 1
  load()
}

function reset() {
  query.keyword = ''
  query.ciType = ''
  query.status = ''
  query.deptId = null
  query.idcId = null
  query.bizId = null
  query.pageNo = 1
  load()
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

/* ---------------- 详情与依赖 ---------------- */
const drawer = reactive({
  open: false,
  loading: false,
  asset: null,
  forward: [],
  reverse: [],
  probes: [],
  changes: [],
  versions: [],
  tab: 'forward',
})

async function openDetail(row) {
  drawer.open = true
  drawer.loading = true
  drawer.asset = null
  drawer.forward = []
  drawer.reverse = []
  drawer.probes = []
  drawer.changes = []
  drawer.versions = []
  drawer.tab = 'forward'
  try {
    // 探针按资产 IP 关联：无 IP 的资产（如应用）不会有探针，直接跳过请求
    const probeTask = row.ip
      ? fetchProbesByIp(row.ip, 'om').catch(() => [])
      : Promise.resolve([])
    const [asset, forward, reverse, probes, changes, versions] = await Promise.all([
      fetchAsset(row.ciNo, 'om'),
      fetchRelations(row.ciNo, 'forward', 'om'),
      fetchRelations(row.ciNo, 'reverse', 'om'),
      probeTask,
      // 变更与版本是辅助信息：单独兜底为空数组，避免后端版本较旧（无此接口）时整个详情打不开
      fetchAssetChanges(row.ciNo, 20, 'om').catch(() => []),
      fetchAssetVersions(row.ciNo, 10, 'om').catch(() => []),
    ])
    drawer.asset = asset
    drawer.forward = forward || []
    drawer.reverse = reverse || []
    drawer.probes = probes || []
    drawer.changes = changes || []
    drawer.versions = versions || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '详情加载失败')
    drawer.open = false
  } finally {
    drawer.loading = false
  }
}

/** 快照是原始 JSON 字符串：格式化后限长，避免抽屉里塞进整页 JSON */
function prettyJson(text) {
  if (!text) return '—'
  try {
    const str = JSON.stringify(JSON.parse(text), null, 2)
    return str.length > 1200 ? `${str.slice(0, 1200)}\n…（已截断）` : str
  } catch {
    return String(text).slice(0, 1200)
  }
}

/* ---------------- 新建 / 编辑 ---------------- */
const editor = reactive({ open: false, mode: 'create', saving: false })

const form = reactive({
  ciNo: '',
  ciType: 'APPLICATION',
  name: '',
  ip: '',
  osType: '',
  deptId: null,
  idcId: null,
  bizId: null,
  level: 3,
  status: 'RUNNING',
  healthScore: 100,
  source: 'MANUAL',
})

function resetForm() {
  Object.assign(form, {
    ciNo: '',
    ciType: 'APPLICATION',
    name: '',
    ip: '',
    osType: '',
    deptId: null,
    idcId: null,
    bizId: null,
    level: 3,
    status: 'RUNNING',
    healthScore: 100,
    source: 'MANUAL',
  })
}

function openCreate() {
  resetForm()
  editor.mode = 'create'
  editor.open = true
}

function openEdit(asset) {
  resetForm()
  Object.assign(form, {
    ciNo: asset.ciNo,
    ciType: asset.ciType || 'APPLICATION',
    name: asset.name || '',
    ip: asset.ip || '',
    osType: asset.osType || '',
    deptId: asset.deptId ?? null,
    idcId: asset.idcId ?? null,
    bizId: asset.bizId ?? null,
    level: asset.level ?? 3,
    status: asset.status || 'RUNNING',
    healthScore: asset.healthScore ?? 100,
    source: asset.source || 'MANUAL',
  })
  editor.mode = 'edit'
  editor.open = true
}

async function save() {
  if (!form.name) {
    ElMessage.warning('请填写资产名称')
    return
  }
  if (editor.mode === 'create' && !form.ciNo) {
    ElMessage.warning('请填写资产编号')
    return
  }
  editor.saving = true
  try {
    const payload = { ...form }
    // 空串统一转 null，避免后端把空串写进可空列
    Object.keys(payload).forEach((k) => {
      if (payload[k] === '') payload[k] = null
    })
    if (editor.mode === 'create') {
      await createAsset(payload, 'om')
      ElMessage.success('资产已创建')
    } else {
      await updateAsset(form.ciNo, payload, 'om')
      ElMessage.success('资产已更新')
    }
    editor.open = false
    drawer.open = false
    load()
  } catch (e) {
    // 409 乐观锁冲突等错误由拦截器统一提示，此处不重复弹窗
  } finally {
    editor.saving = false
  }
}

async function remove(asset) {
  try {
    await ElMessageBox.confirm(
      `确认删除资产「${asset.name}」（${asset.ciNo}）？删除后关系与扩展属性一并移除。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await deleteAsset(asset.ciNo, 'om')
    ElMessage.success('已删除')
    drawer.open = false
    load()
  } catch {
    // 错误已由拦截器提示
  }
}

/** ISO-8601 → 本地可读时间；后端统一返回 UTC，界面只做展示 */
function fmtTime(value) {
  if (!value) return '—'
  return value.replace('T', ' ').replace('Z', '').slice(0, 19)
}

onMounted(async () => {
  try {
    const m = await fetchMeta('om')
    meta.departments = m.departments || []
    meta.idcs = m.idcs || []
    meta.bizs = m.bizs || []
  } catch {
    // 字典加载失败不阻塞列表，筛选项留空即可
  }
  load()
})
</script>

<template>
  <div class="cmdb">
    <header class="head">
      <div>
        <h1>资产 CMDB</h1>
        <p>台账数据实时来自服务端，按你的角色权限与数据范围过滤</p>
      </div>
      <div class="head-actions">
        <el-button @click="discoveryRef?.open()">拓扑发现</el-button>
        <el-button v-if="canWrite" type="primary" @click="openCreate">新建资产</el-button>
      </div>
    </header>

    <section class="filters">
      <el-input
        v-model="query.keyword"
        placeholder="资产编号 / 名称 / IP"
        clearable
        class="f-key"
        @keyup.enter="search"
      />
      <el-select v-model="query.ciType" placeholder="类型" clearable class="f-sm">
        <el-option v-for="(label, code) in CI_TYPES" :key="code" :label="label" :value="code" />
      </el-select>
      <el-select v-model="query.status" placeholder="状态" clearable class="f-sm">
        <el-option v-for="(label, code) in STATUS" :key="code" :label="label" :value="code" />
      </el-select>
      <el-select v-model="query.deptId" placeholder="所属组织" clearable class="f-sm">
        <el-option v-for="d in meta.departments" :key="d.id" :label="d.name" :value="d.id" />
      </el-select>
      <el-select v-model="query.idcId" placeholder="机房" clearable class="f-sm">
        <el-option v-for="d in meta.idcs" :key="d.id" :label="d.name" :value="d.id" />
      </el-select>
      <el-select v-model="query.bizId" placeholder="业务线" clearable class="f-sm">
        <el-option v-for="d in meta.bizs" :key="d.id" :label="d.name" :value="d.id" />
      </el-select>
      <el-button type="primary" plain @click="search">查询</el-button>
      <el-button text @click="reset">重置</el-button>
    </section>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="err" />

    <el-table
      v-loading="loading"
      :data="rows"
      class="table"
      stripe
      @row-click="openDetail"
    >
      <el-table-column prop="ciNo" label="资产编号" width="150" />
      <el-table-column prop="name" label="名称" min-width="160" />
      <el-table-column label="类型" width="100">
        <template #default="{ row }">{{ CI_TYPES[row.ciType] || row.ciType }}</template>
      </el-table-column>
      <el-table-column label="状态" width="96">
        <template #default="{ row }">
          <el-tag :type="STATUS_TAG[row.status] || 'info'" size="small" effect="light">
            {{ STATUS[row.status] || row.status }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="ip" label="IP" width="140" />
      <el-table-column prop="deptName" label="组织" width="120" />
      <el-table-column prop="idcName" label="机房" width="110" />
      <el-table-column prop="bizName" label="业务线" width="120" />
      <el-table-column label="健康" width="86" align="right">
        <template #default="{ row }">
          <span :class="['score', (row.healthScore ?? 0) < 60 ? 'low' : '']">
            {{ row.healthScore ?? '—' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column prop="source" label="来源" width="82">
        <template #default="{ row }">
          <span class="src" :class="row.source === 'AUTO' ? 'auto' : ''">
            {{ row.source === 'AUTO' ? '自动' : '人工' }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="" width="70" align="right">
        <template #default="{ row }">
          <el-button v-if="canWrite" text size="small" @click.stop="openEdit(row)">编辑</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <span class="empty">当前筛选或授权范围内没有资产</span>
      </template>
    </el-table>

    <footer class="pager">
      <el-pagination
        :current-page="query.pageNo"
        :page-size="query.pageSize"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        background
        @current-change="onPageChange"
        @size-change="onSizeChange"
      />
    </footer>

    <!-- 详情抽屉 -->
    <el-drawer v-model="drawer.open" size="520px" :with-header="false">
      <div v-loading="drawer.loading" class="detail">
        <template v-if="drawer.asset">
          <header class="d-head">
            <div>
              <h3>{{ drawer.asset.name }}</h3>
              <p>{{ drawer.asset.ciNo }} · {{ CI_TYPES[drawer.asset.ciType] || drawer.asset.ciType }}</p>
            </div>
            <el-tag :type="STATUS_TAG[drawer.asset.status] || 'info'" effect="light">
              {{ STATUS[drawer.asset.status] || drawer.asset.status }}
            </el-tag>
          </header>

          <div class="d-actions" v-if="canWrite">
            <el-button size="small" @click="openEdit(drawer.asset)">编辑</el-button>
            <el-button size="small" type="danger" plain @click="remove(drawer.asset)">删除</el-button>
          </div>

          <el-descriptions :column="2" border size="small" class="d-desc">
            <el-descriptions-item label="IP">{{ drawer.asset.ip || '—' }}</el-descriptions-item>
            <el-descriptions-item label="操作系统">{{ drawer.asset.osType || '—' }}</el-descriptions-item>
            <el-descriptions-item label="组织">{{ drawer.asset.deptName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="机房">{{ drawer.asset.idcName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="业务线">{{ drawer.asset.bizName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="负责人">{{ drawer.asset.ownerName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="健康分">{{ drawer.asset.healthScore ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="版本">v{{ drawer.asset.version ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="锁定字段" :span="2">
              {{ drawer.asset.lockedFields || '无' }}
            </el-descriptions-item>
            <el-descriptions-item label="更新时间" :span="2">
              {{ drawer.asset.updatedAt || '—' }}
            </el-descriptions-item>
          </el-descriptions>

          <el-tabs v-model="drawer.tab" class="d-tabs">
            <el-tab-pane :label="`我依赖（${drawer.forward.length}）`" name="forward">
              <ul class="rel">
                <li v-for="r in drawer.forward" :key="r.ciNo + r.relationType">
                  <b>{{ r.ciNo }}</b>
                  <span>{{ r.name }}</span>
                  <small>{{ r.relationType }}</small>
                </li>
                <li v-if="!drawer.forward.length" class="rel-empty">无下游依赖</li>
              </ul>
            </el-tab-pane>
            <el-tab-pane :label="`被依赖（${drawer.reverse.length}）`" name="reverse">
              <ul class="rel">
                <li v-for="r in drawer.reverse" :key="r.ciNo + r.relationType">
                  <b>{{ r.ciNo }}</b>
                  <span>{{ r.name }}</span>
                  <small>{{ r.relationType }}</small>
                </li>
                <li v-if="!drawer.reverse.length" class="rel-empty">无上游依赖</li>
              </ul>
            </el-tab-pane>

            <!-- 探针：按资产 IP 关联，数据来自 Go 采集网关（经 gRPC） -->
            <el-tab-pane :label="`探针（${drawer.probes.length}）`" name="probe">
              <ul class="rel">
                <li v-for="p in drawer.probes" :key="p.probeId" class="rel-probe">
                  <b>{{ p.probeId }}</b>
                  <el-tag :type="p.status === 1 ? 'success' : 'info'" size="small" effect="light">
                    {{ p.status === 1 ? '在线' : '离线' }}
                  </el-tag>
                  <small>{{ p.hostname || '未上报主机名' }} · 心跳 {{ fmtTime(p.lastHeartbeatAt) }}</small>
                </li>
                <li v-if="!drawer.probes.length" class="rel-empty">
                  {{ drawer.asset.ip ? '该资产未部署探针' : '该资产无 IP，不支持探针关联' }}
                </li>
              </ul>
            </el-tab-pane>

            <!-- 变更记录（FR-OM-20）：谁改的、改了什么、关联哪张工单 -->
            <el-tab-pane :label="`变更（${drawer.changes.length}）`" name="change">
              <el-timeline v-if="drawer.changes.length" class="change-line">
                <el-timeline-item
                  v-for="c in drawer.changes"
                  :key="c.id"
                  :timestamp="fmtTime(c.createdAt)"
                  placement="top"
                  :type="CHANGE_TAG[c.changeType] || 'info'"
                >
                  <div class="change-item">
                    <div class="change-head">
                      <el-tag :type="CHANGE_TAG[c.changeType] || 'info'" size="small" effect="light">
                        {{ CHANGE_TYPE[c.changeType] || c.changeType }}
                      </el-tag>
                      <small>操作人 #{{ c.operatorUserId }}</small>
                      <el-tag v-if="c.ticketId" size="small" type="info" effect="plain">
                        工单 #{{ c.ticketId }}
                      </el-tag>
                    </div>
                    <p v-if="c.remark" class="change-remark">{{ c.remark }}</p>
                    <el-popover placement="left" :width="360" trigger="click">
                      <template #reference>
                        <el-button link type="primary" size="small">查看快照</el-button>
                      </template>
                      <div class="snapshot">
                        <template v-if="c.beforeJson || c.afterJson">
                          <div v-if="c.beforeJson" class="snapshot-block">
                            <b>变更前</b>
                            <pre>{{ prettyJson(c.beforeJson) }}</pre>
                          </div>
                          <div v-if="c.afterJson" class="snapshot-block">
                            <b>变更后</b>
                            <pre>{{ prettyJson(c.afterJson) }}</pre>
                          </div>
                        </template>
                        <small v-else>本次没有留存快照</small>
                      </div>
                    </el-popover>
                  </div>
                </el-timeline-item>
              </el-timeline>
              <p v-else class="rel-empty tab-empty">暂无变更记录（新建或修改后会在此留痕）</p>
            </el-tab-pane>

            <!-- 历史版本（FR-OM-20）：保留版本快照，可回查任意历史形态 -->
            <el-tab-pane :label="`版本（${drawer.versions.length}）`" name="version">
              <ul v-if="drawer.versions.length" class="rel">
                <li v-for="v in drawer.versions" :key="v.version">
                  <b>v{{ v.version }}</b>
                  <span>
                    {{ v.version === drawer.asset.version ? '当前版本' : '历史版本' }}
                  </span>
                  <small>操作人 #{{ v.operatorUserId }} · {{ fmtTime(v.createdAt) }}</small>
                  <el-popover placement="left" :width="360" trigger="click">
                    <template #reference>
                      <el-button link type="primary" size="small">快照</el-button>
                    </template>
                    <div class="snapshot">
                      <pre>{{ prettyJson(v.snapshotJson) }}</pre>
                    </div>
                  </el-popover>
                </li>
              </ul>
              <p v-else class="rel-empty tab-empty">暂无历史版本</p>
            </el-tab-pane>
          </el-tabs>
        </template>
      </div>
    </el-drawer>

    <!-- 新建 / 编辑 -->
    <el-dialog
      v-model="editor.open"
      :title="editor.mode === 'create' ? '新建资产' : '编辑资产'"
      width="620px"
      destroy-on-close
    >
      <el-form label-position="top" class="editor">
        <div class="row2">
          <el-form-item label="资产编号" required>
            <el-input v-model="form.ciNo" :disabled="editor.mode === 'edit'" placeholder="唯一，如 APP-trade" />
          </el-form-item>
          <el-form-item label="资产名称" required>
            <el-input v-model="form.name" placeholder="如 交易服务" />
          </el-form-item>
        </div>
        <div class="row2">
          <el-form-item label="类型">
            <el-select v-model="form.ciType" class="w100">
              <el-option v-for="(label, code) in CI_TYPES" :key="code" :label="label" :value="code" />
            </el-select>
          </el-form-item>
          <el-form-item label="状态">
            <el-select v-model="form.status" class="w100">
              <el-option v-for="(label, code) in STATUS" :key="code" :label="label" :value="code" />
            </el-select>
          </el-form-item>
        </div>
        <div class="row2">
          <el-form-item label="IP">
            <el-input v-model="form.ip" placeholder="10.0.0.1" />
          </el-form-item>
          <el-form-item label="操作系统">
            <el-input v-model="form.osType" placeholder="Linux / Windows" />
          </el-form-item>
        </div>
        <div class="row3">
          <el-form-item label="组织">
            <el-select v-model="form.deptId" clearable class="w100">
              <el-option v-for="d in meta.departments" :key="d.id" :label="d.name" :value="d.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="机房">
            <el-select v-model="form.idcId" clearable class="w100">
              <el-option v-for="d in meta.idcs" :key="d.id" :label="d.name" :value="d.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="业务线">
            <el-select v-model="form.bizId" clearable class="w100">
              <el-option v-for="d in meta.bizs" :key="d.id" :label="d.name" :value="d.id" />
            </el-select>
          </el-form-item>
        </div>
        <div class="row3">
          <el-form-item label="重要级别">
            <el-select v-model="form.level" class="w100">
              <el-option :value="1" label="1 级" />
              <el-option :value="2" label="2 级" />
              <el-option :value="3" label="3 级" />
              <el-option :value="4" label="4 级" />
            </el-select>
          </el-form-item>
          <el-form-item label="健康分">
            <el-input-number v-model="form.healthScore" :min="0" :max="100" class="w100" />
          </el-form-item>
          <el-form-item label="数据来源">
            <el-select v-model="form.source" class="w100">
              <el-option value="MANUAL" label="人工" />
              <el-option value="AUTO" label="自动发现" />
            </el-select>
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="editor.open = false">取消</el-button>
        <el-button type="primary" :loading="editor.saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <DiscoveryPanel ref="discoveryRef" />
  </div>
</template>

<style scoped>
.cmdb {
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

.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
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

.score {
  font-variant-numeric: tabular-nums;
  color: #1b2a3d;
}

.score.low {
  color: #df3b32;
  font-weight: 600;
}

.src {
  font-size: 12px;
  color: #7c8ba0;
}

.src.auto {
  color: #0a9c9c;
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
  font-size: 17px;
  color: #0e1a2b;
}

.d-head p {
  margin: 0;
  font-size: 12px;
  color: #8794a8;
}

.d-actions {
  display: flex;
  gap: 8px;
  margin: 14px 0;
}

.d-desc {
  margin-top: 4px;
}

.d-tabs {
  margin-top: 18px;
}

.rel {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.rel li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 12px;
  background: #f7fafd;
  border: 1px solid #eef2f9;
  border-radius: 8px;
  font-size: 12.5px;
}

.rel b {
  color: #1b2a3d;
}

.rel span {
  flex: 1;
  color: #5f6f84;
}

.rel small {
  color: #9fadbf;
  font-size: 11px;
}

/* 探针行：标识与状态同行，主机名与心跳单独一行，避免窄抽屉里文字被挤断 */
.rel li.rel-probe {
  flex-wrap: wrap;
  row-gap: 4px;
}

.rel-probe small {
  flex-basis: 100%;
}

/* el-tag 渲染为 span，会命中 .rel span{flex:1} 被拉伸，这里复位 */
.rel-probe :deep(.el-tag) {
  flex: none;
}

.rel-empty {
  justify-content: center;
  color: #9fadbf;
  background: transparent;
  border-style: dashed;
}

/* 变更记录：时间线比表格省纵向空间，窄抽屉里可读性更好 */
.change-line {
  padding-left: 2px;
  max-height: 320px;
  overflow-y: auto;
}

.change-item {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.change-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.change-head small {
  color: #9fadbf;
  font-size: 11px;
}

.change-remark {
  margin: 0;
  color: #5f6f84;
  font-size: 12.5px;
  line-height: 1.5;
  word-break: break-all;
}

/* 快照浮层：长 JSON 限高滚动，不撑破抽屉 */
.snapshot-block + .snapshot-block {
  margin-top: 10px;
}

.snapshot-block b {
  display: block;
  margin-bottom: 4px;
  color: #1b2a3d;
  font-size: 12px;
}

.snapshot pre {
  margin: 0;
  padding: 8px 10px;
  max-height: 220px;
  overflow: auto;
  background: #f7fafd;
  border: 1px solid #eef2f9;
  border-radius: 6px;
  color: #3c4a5c;
  font-size: 11.5px;
  line-height: 1.45;
}

.snapshot small {
  color: #9fadbf;
}

/* 空态在 tab 内是 <p>，补上内边距与外边距复位 */
.tab-empty {
  display: flex;
  margin: 0;
  padding: 16px 12px;
  border: 1px dashed #e4e9f2;
  border-radius: 8px;
  font-size: 12.5px;
}

/* 编辑器 */
.row2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}

.row3 {
  display: grid;
  grid-template-columns: 1fr 1fr 1fr;
  gap: 14px;
}

.w100 {
  width: 100%;
}

.editor :deep(.el-form-item) {
  margin-bottom: 16px;
}
</style>
