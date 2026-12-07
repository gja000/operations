<script setup>
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { applyFromGateway, applyRaw, fetchDiscoveryBatch, fetchDiscoveryBatches } from '@/api/discovery'

/**
 * 拓扑发现回写面板（FR-CE-03）。
 *
 * 三种比对结论在界面上区分展示，因为它们的处置动作完全不同：
 *  - CREATED 需要人工补归属（组织/业务线/机房）；
 *  - UPDATED 要能看出改了哪些字段；
 *  - SKIPPED_LOCKED 表示人工锁定挡住了自动回写，属预期行为，不是失败。
 */

const visible = ref(false)
const loading = ref(false)
const applying = ref(false)
const batches = ref([])
const detail = ref(null)
const rawOpen = ref(false)
const rawPayload = ref('{\n  "nodes": [\n    {"ip": "10.0.0.1", "hostname": "host-a", "os": "Linux", "ci_type": "HOST"}\n  ]\n}')

const ACTION_TAG = {
  CREATED: 'success',
  UPDATED: 'primary',
  UNCHANGED: 'info',
  SUSPECT_OFFLINE: 'warning',
  SKIPPED_LOCKED: 'warning',
  PARSE_ERROR: 'danger',
}
const ACTION_TEXT = {
  CREATED: '新增',
  UPDATED: '已更新',
  UNCHANGED: '无变化',
  SUSPECT_OFFLINE: '疑似下线',
  SKIPPED_LOCKED: '字段锁定跳过',
  PARSE_ERROR: '解析失败',
}

async function open() {
  visible.value = true
  detail.value = null
  await load()
}

async function load() {
  loading.value = true
  try {
    batches.value = (await fetchDiscoveryBatches(50)) || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '发现批次加载失败')
  } finally {
    loading.value = false
  }
}

async function onApply() {
  applying.value = true
  try {
    const r = await applyFromGateway()
    if (!r.applied) {
      ElMessage.info(r.message || '网关暂无拓扑发现报告')
    } else {
      ElMessage.success(`回写完成，批次 ${r.batchNo}`)
      await load()
      await openBatch({ batchNo: r.batchNo })
    }
  } catch (e) {
    // 拦截器已提示
  } finally {
    applying.value = false
  }
}

async function onApplyRaw() {
  applying.value = true
  try {
    const r = await applyRaw(rawPayload.value)
    ElMessage.success(`回写完成，批次 ${r.batchNo}`)
    rawOpen.value = false
    await load()
    await openBatch({ batchNo: r.batchNo })
  } catch (e) {
    // 拦截器已提示
  } finally {
    applying.value = false
  }
}

async function openBatch(row) {
  try {
    detail.value = await fetchDiscoveryBatch(row.batchNo)
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '批次明细加载失败')
  }
}

function fmtTime(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').replace('Z', '').slice(0, 19)
}

function diffText(json) {
  if (!json) return ''
  try {
    const obj = JSON.parse(json)
    return Object.entries(obj)
      .map(([k, v]) => `${k}: ${v.before || '空'} → ${v.after}${v.locked ? '（锁定）' : ''}`)
      .join('；')
  } catch (e) {
    return json
  }
}

defineExpose({ open })
</script>

<template>
  <el-drawer v-model="visible" title="拓扑发现回写（FR-CE-03）" size="72%">
    <div class="toolbar">
      <el-button type="primary" size="small" :loading="applying" @click="onApply">从网关拉取并回写</el-button>
      <el-button size="small" @click="rawOpen = true">粘贴原文回写</el-button>
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
      <span class="hint">自动回写不会覆盖人工锁定字段；疑似下线只记录疑点，不改资产状态</span>
    </div>

    <el-table v-loading="loading" :data="batches" size="small" empty-text="暂无发现批次" @row-click="openBatch">
      <el-table-column prop="batchNo" label="批次号" width="220" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="row.status === 'APPLIED' ? 'success' : row.status === 'PARTIAL' ? 'warning' : 'danger'" size="small">
            {{ row.status === 'APPLIED' ? '已完成' : row.status === 'PARTIAL' ? '有疑点' : '失败' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="totalItems" label="条目" width="70" />
      <el-table-column prop="createdCount" label="新增" width="70" />
      <el-table-column prop="updatedCount" label="更新" width="70" />
      <el-table-column prop="unchangedCount" label="无变化" width="80" />
      <el-table-column prop="suspectCount" label="疑似下线" width="90" />
      <el-table-column label="回写时间" width="170">
        <template #default="{ row }">{{ fmtTime(row.appliedAt) }}</template>
      </el-table-column>
    </el-table>

    <template v-if="detail">
      <h4 class="detail-title">
        批次明细 · {{ detail.batch.batchNo }}
        <span v-if="detail.batch.errorMessage" class="err">{{ detail.batch.errorMessage }}</span>
      </h4>
      <el-table :data="detail.items" size="small" max-height="380">
        <el-table-column prop="ciNo" label="资产编号" width="200" />
        <el-table-column prop="ip" label="IP" width="130" />
        <el-table-column prop="hostname" label="主机名" min-width="140" />
        <el-table-column label="结论" width="120">
          <template #default="{ row }">
            <el-tag :type="ACTION_TAG[row.action] || 'info'" size="small">
              {{ ACTION_TEXT[row.action] || row.action }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="字段差异" min-width="260">
          <template #default="{ row }">
            <span class="diff">{{ diffText(row.diffJson) || row.payloadExcerpt || '—' }}</span>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <el-dialog v-model="rawOpen" title="粘贴发现原文回写" width="640px">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="与探针上报的 payload 同构，可直接拿网关侧原文重放"
        class="gap"
      />
      <el-input v-model="rawPayload" type="textarea" :rows="12" />
      <template #footer>
        <el-button size="small" @click="rawOpen = false">取消</el-button>
        <el-button size="small" type="primary" :loading="applying" @click="onApplyRaw">回写</el-button>
      </template>
    </el-dialog>
  </el-drawer>
</template>

<style scoped>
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

.detail-title {
  margin: 18px 0 8px;
  font-size: 13px;
  color: #0e1a2b;
}

.err {
  margin-left: 10px;
  color: #c53030;
  font-weight: 400;
  font-size: 12px;
}

.diff {
  font-size: 12px;
  color: #4b5b73;
}

.gap {
  margin-bottom: 10px;
}
</style>
