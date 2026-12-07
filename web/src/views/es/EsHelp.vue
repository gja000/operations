<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchServiceCatalog, fetchSettings, saveSettings, searchKnowledge } from '@/api/es'

/**
 * 帮助中心与消息设置（FR-ES-10~12）。
 *
 * 检索与服务目录均为只读：命中知识或查看目录都不生成工单，用户自行决定是否报障；
 * 消息设置只存偏好，不涉及联系方式。
 */
const keyword = ref('')
const loading = ref(false)
const articles = ref([])
const catalogs = ref([])
const settings = reactive({ notifyTicket: true, notifyApproval: true, notifyAnnounce: true })
const saving = ref(false)

async function loadCatalog() {
  try {
    catalogs.value = (await fetchServiceCatalog()) || []
  } catch {
    // 目录取不到不影响知识检索
  }
}

async function search() {
  loading.value = true
  try {
    articles.value = (await searchKnowledge(keyword.value.trim())) || []
  } finally {
    loading.value = false
  }
}

async function loadSettings() {
  try {
    Object.assign(settings, await fetchSettings())
  } catch {
    // 取不到就保留默认全开
  }
}

async function save() {
  saving.value = true
  try {
    await saveSettings({ ...settings })
    ElMessage.success('设置已保存')
  } catch {
    // 拦截器已提示
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  search()
  loadCatalog()
  loadSettings()
})
</script>

<template>
  <div class="page">
    <header class="head">
      <h1>帮助中心</h1>
      <p>先查一下有没有现成解法；查不到再到「我要报障」提单</p>
    </header>

    <div class="search">
      <el-input
        v-model="keyword"
        placeholder="搜索问题关键字，如：VPN、打印机、邮箱"
        clearable
        @keyup.enter="search"
      />
      <el-button type="primary" plain @click="search">搜索</el-button>
    </div>

    <div v-loading="loading" class="list">
      <el-empty v-if="!articles.length" description="没有匹配的知识条目（由管理端维护，可换个关键字）" />
      <el-collapse v-else>
        <el-collapse-item v-for="a in articles" :key="a.code" :title="a.title" :name="a.code">
          <div class="content">{{ a.content }}</div>
          <div class="cat">{{ a.category || '未分类' }}</div>
        </el-collapse-item>
      </el-collapse>
    </div>

    <el-card shadow="never" class="card">
      <template #header>
        <b>服务目录与 SLA</b>
        <span class="hint">只读说明；需要办理请到「服务申请」提交</span>
      </template>
      <el-empty v-if="!catalogs.length" description="暂未开放自助服务目录" :image-size="60" />
      <div v-else class="catalog">
        <div v-for="c in catalogs" :key="c.code" class="cat-row">
          <div class="cat-title">
            <b>{{ c.name }}</b>
            <el-tag v-if="c.category" size="small" effect="plain" class="tag">{{ c.category }}</el-tag>
            <el-tag v-if="c.needApproval" size="small" type="warning" effect="plain" class="tag">需审批</el-tag>
          </div>
          <p class="cat-desc">{{ c.description || '—' }}</p>
          <p v-if="c.slaNote" class="cat-sla">SLA：{{ c.slaNote }}</p>
        </div>
      </div>
    </el-card>

    <el-card shadow="never" class="card">
      <template #header><b>消息设置</b></template>
      <div class="settings">
        <div class="row">
          <span>工单进度通知</span>
          <el-switch v-model="settings.notifyTicket" />
        </div>
        <div class="row">
          <span>审批结果通知</span>
          <el-switch v-model="settings.notifyApproval" />
        </div>
        <div class="row">
          <span>平台公告</span>
          <el-switch v-model="settings.notifyAnnounce" />
        </div>
        <el-button size="small" type="primary" :loading="saving" @click="save">保存设置</el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 14px; }
.head h1 { margin: 0 0 4px; font-size: 19px; color: #0e1a2b; }
.head p { margin: 0; font-size: 12.5px; color: #8794a8; }
.search { display: flex; gap: 10px; }
.list { background: #fff; border: 1px solid #e4eaf4; border-radius: 10px; padding: 8px 14px; }
.content { font-size: 13px; color: #465468; white-space: pre-wrap; line-height: 1.7; }
.cat { margin-top: 8px; font-size: 11.5px; color: #93a2b6; }
.card { border: 1px solid #e4eaf4; border-radius: 10px; }
.hint { margin-left: 8px; font-size: 11.5px; color: #93a2b6; font-weight: 400; }
.catalog { display: flex; flex-direction: column; gap: 12px; }
.cat-row { padding-bottom: 10px; border-bottom: 1px dashed #eef2f8; }
.cat-row:last-child { border-bottom: none; padding-bottom: 0; }
.cat-title { display: flex; align-items: center; gap: 6px; font-size: 13px; color: #0e1a2b; }
.tag { margin-left: 4px; }
.cat-desc { margin: 6px 0 0; font-size: 12.5px; color: #5a6a80; }
.cat-sla { margin: 4px 0 0; font-size: 12px; color: #8794a8; }
.settings { display: flex; flex-direction: column; gap: 12px; max-width: 360px; }
.row { display: flex; align-items: center; justify-content: space-between; font-size: 13px; color: #3c4b60; }
</style>
