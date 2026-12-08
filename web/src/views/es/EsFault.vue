<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchFaultTypes, reportFault } from '@/api/es'

/**
 * 员工报障（FR-ES-01~03）。
 *
 * 报障直接进入工单中心排队（IR-06），提交后给回执：工单号 + 响应时限。
 * 员工不自选优先级，避免把个人故障提成 P0 挤占值班资源（后端按配置取默认级别）。
 */
const faultTypes = ref([])
const submitting = ref(false)
const receipt = ref(null)

const form = reactive({
  faultType: 'OTHER',
  title: '',
  content: '',
  assetCiNo: '',
})

onMounted(async () => {
  try {
    faultTypes.value = await fetchFaultTypes()
  } catch {
    faultTypes.value = []
  }
})

function reset() {
  form.faultType = 'OTHER'
  form.title = ''
  form.content = ''
  form.assetCiNo = ''
}

async function submit() {
  if (!form.title.trim()) {
    ElMessage.warning('请填写故障标题')
    return
  }
  if (!form.content.trim()) {
    ElMessage.warning('请描述故障现象')
    return
  }
  submitting.value = true
  try {
    receipt.value = await reportFault({
      faultType: form.faultType,
      title: form.title.trim(),
      content: form.content.trim(),
      assetCiNo: form.assetCiNo.trim() || undefined,
    })
    ElMessage.success('已提交，运维将按响应时限处理')
    reset()
  } catch {
    // 拦截器已提示
  } finally {
    submitting.value = false
  }
}

function fmt(t) {
  return t ? t.replace('T', ' ').slice(0, 19) : '—'
}
</script>

<template>
  <div class="page">
    <header class="head">
      <h1>我要报障</h1>
      <p>提交后自动进入工单中心排队，可在「我的单据」里跟进进度、催办与评价</p>
    </header>

    <el-card shadow="never" class="card">
      <el-form label-width="90px">
        <el-form-item label="故障类型">
          <el-select v-model="form.faultType" class="w-260">
            <el-option v-for="t in faultTypes" :key="t.code" :label="t.name" :value="t.code" />
          </el-select>
        </el-form-item>
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="120" placeholder="一句话说明问题，如：OA 打不开" />
        </el-form-item>
        <el-form-item label="关联资产">
          <el-input
            v-model="form.assetCiNo"
            maxlength="64"
            placeholder="资产编号（可选，填了有助于定位；不填将按组织范围派单）"
          />
        </el-form-item>
        <el-form-item label="现象描述" required>
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="5"
            maxlength="1000"
            show-word-limit
            placeholder="什么时候开始的、影响范围、已尝试过的处理"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="submitting" @click="submit">提交报障</el-button>
          <el-button text @click="reset">清空</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card v-if="receipt" shadow="never" class="card receipt">
      <template #header>
        <b>提交成功</b>
      </template>
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="工单号">{{ receipt.ticketNo }}</el-descriptions-item>
        <el-descriptions-item label="当前状态">{{ receipt.statusLabel }}</el-descriptions-item>
        <el-descriptions-item label="优先级">P{{ receipt.priority }}</el-descriptions-item>
        <el-descriptions-item label="响应时限">{{ fmt(receipt.slaResponseDueAt) }}</el-descriptions-item>
      </el-descriptions>
      <div class="receipt-tip">
        请记录工单号；如需了解处理进展，到「我的单据」查看时间线或发起催办。
        <router-link to="/es/tickets" class="link">去我的单据 →</router-link>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.head h1 {
  margin: 0 0 4px;
  font-size: 19px;
  color: #0e1a2b;
}

.head p {
  margin: 0;
  font-size: 12.5px;
  color: #8794a8;
}

.card {
  border: 1px solid #e4eaf4;
  border-radius: 10px;
}

.w-260 {
  width: 260px;
}

.receipt-tip {
  margin-top: 12px;
  font-size: 12.5px;
  color: #5a6a80;
}

.link {
  margin-left: 6px;
  color: #1a6fe8;
  text-decoration: none;
}
</style>
