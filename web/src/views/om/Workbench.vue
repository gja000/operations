<script setup>
import { computed, onMounted, ref } from 'vue'
import { fetchAssets } from '@/api/cmdb'
import { fetchMe } from '@/api/auth'
import { getUser, hasPermission, saveSession } from '@/api/session'

const loading = ref(true)
const error = ref('')
const user = ref(getUser('om'))
const assetTotal = ref(null)

// 模块落地状态：与后端实际实现一致，未实现的明确标注，不放假入口
// 口径：state=ready 表示该模块前端页面、后端接口与主链路均已落地（P9 回归覆盖）
const modules = [
  { name: '资产 CMDB', code: 'FR-OM-18/19/20', state: 'ready', note: '台账增删改查、依赖正反查、变更追溯', path: '/om/cmdb' },
  { name: '探针台账', code: 'FR-CE-07/08/09', state: 'ready', note: '注册密钥认证、分组标签、心跳与离线判定', path: '/om/probes' },
  { name: '监控观测', code: 'FR-OM-01~05', state: 'ready', note: '四类数据源接入、视图与大盘、拓扑下钻（受数据范围约束）', path: '/om/monitor' },
  { name: '告警中心', code: 'FR-OM-06~10', state: 'ready', note: '收敛四步、P0-P4 分级、级-渠道通知、未响应升级、自动成单', path: '/om/alerts' },
  { name: '工单中心', code: 'FR-OM-11~14', state: 'ready', note: '状态机、SLA 与超时升级、派单四要素、验收与评价', path: '/om/tickets' },
  { name: '巡检中心', code: 'FR-OM-15~17', state: 'ready', note: '模板/计划/批次收口，异常出口仅「整改」与「转告警」', path: '/om/inspect' },
  { name: '自动化运维', code: 'FR-OM-21~23', state: 'ready', note: '脚本库、审批前置、执行回读与自愈留痕', path: '/om/automation' },
  { name: '报表中心', code: 'FR-OM-24~26', state: 'ready', note: '口径可下钻、收敛前后对比、按权限过滤', path: '/om/reports' },
  { name: '权限与审计', code: 'FR-OM-27~29', state: 'ready', note: '角色+数据范围双条件、审计只写不改不删', path: '/om/permissions' },
]

const scopeText = computed(() => {
  const u = user.value
  if (!u) return '—'
  if (u.superAdmin) return '超级管理员（全部数据）'
  const parts = []
  if (u.scopeDeptIds?.length) parts.push(`组织 ${u.scopeDeptIds.length} 个`)
  if (u.scopeBizIds?.length) parts.push(`业务线 ${u.scopeBizIds.length} 条`)
  if (u.scopeIdcIds?.length) parts.push(`机房 ${u.scopeIdcIds.length} 个`)
  return parts.length ? parts.join(' · ') : '未授予数据范围'
})

onMounted(async () => {
  try {
    // 以真实接口回填用户信息，避免使用登录时的快照
    const me = await fetchMe('om')
    user.value = me
    saveSession('om', sessionStorage.getItem('zmonit_token_om'), me)
    if (hasPermission(me, 'cmdb:view')) {
      const page = await fetchAssets({ pageNo: 1, pageSize: 1 }, 'om')
      assetTotal.value = page.total
    }
  } catch (e) {
    error.value = e?.response?.data?.message || e?.message || '加载失败'
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <div v-loading="loading" class="workbench">
    <section class="hero">
      <div class="hello">
        <h1>{{ user?.displayName || user?.username }}，欢迎回来</h1>
        <p>
          当前账号角色：<b>{{ user?.roles?.join(' / ') || '未分配' }}</b>
          <span class="sep">·</span>
          数据可见范围：<b>{{ scopeText }}</b>
        </p>
      </div>
      <div class="stats">
        <div class="stat">
          <span class="label">资产总数</span>
          <b class="value">{{ assetTotal === null ? '—' : assetTotal }}</b>
        </div>
        <div class="stat">
          <span class="label">权限码</span>
          <b class="value">{{ user?.permissions?.length ?? 0 }}</b>
        </div>
      </div>
    </section>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="err" />

    <section class="grid">
      <div class="card">
        <header class="card-head">
          <h2>模块落地状态</h2>
          <span class="hint">仅展示后端已实现的能力，未实现者不提供入口</span>
        </header>
        <ul class="modules">
          <li v-for="m in modules" :key="m.name" :class="m.state">
            <span class="badge">
              {{ m.state === 'ready' ? '可用' : m.state === 'partial' ? '部分可用' : '待落地' }}
            </span>
            <div class="module-text">
              <b>{{ m.name }}</b>
              <small>{{ m.code }}</small>
            </div>
            <span class="note">{{ m.note }}</span>
            <router-link v-if="m.path" :to="m.path" class="go">进入 →</router-link>
          </li>
        </ul>
      </div>

      <div class="card">
        <header class="card-head">
          <h2>我的权限</h2>
          <span class="hint">由角色与数据范围共同决定（IR-10）</span>
        </header>
        <div class="perms">
          <span v-for="p in user?.permissions || []" :key="p" class="perm">{{ p }}</span>
          <span v-if="!user?.permissions?.length" class="empty">未授予任何权限码</span>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.workbench {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.hero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 22px 26px;
  background: linear-gradient(120deg, #0f2544 0%, #13335c 55%, #0e2a4c 100%);
  border-radius: 14px;
  color: #dce8fa;
}

.hello h1 {
  margin: 0 0 8px;
  font-size: 20px;
  font-weight: 700;
  color: #fff;
}

.hello p {
  margin: 0;
  font-size: 12.5px;
  color: rgba(190, 212, 240, 0.86);
  line-height: 1.7;
}

.hello b {
  color: #fff;
  font-weight: 600;
}

.sep {
  margin: 0 7px;
  opacity: 0.5;
}

.stats {
  display: flex;
  gap: 12px;
  flex: none;
}

.stat {
  min-width: 104px;
  padding: 12px 16px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(140, 180, 240, 0.18);
  border-radius: 10px;
  text-align: center;
}

.stat .label {
  display: block;
  font-size: 11.5px;
  color: rgba(180, 205, 240, 0.8);
  margin-bottom: 4px;
}

.stat .value {
  font-size: 24px;
  font-weight: 700;
  color: #fff;
  font-variant-numeric: tabular-nums;
}

.err {
  margin: 0;
}

.grid {
  display: grid;
  grid-template-columns: 1.35fr 1fr;
  gap: 18px;
  align-items: start;
}

.card {
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 14px;
  padding: 18px 20px 20px;
}

.card-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.card-head h2 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 700;
  color: #0e1a2b;
}

.hint {
  font-size: 11.5px;
  color: #93a2b6;
}

.modules {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.modules li {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 11px 0;
  border-bottom: 1px dashed #eef2f9;
}

.modules li:last-child {
  border-bottom: none;
}

.badge {
  flex: none;
  padding: 2px 8px;
  font-size: 11px;
  border-radius: 999px;
}

.ready .badge {
  color: #0f9d58;
  background: #e6f7ee;
}

.partial .badge {
  color: #b7791f;
  background: #fdf3e3;
}

.todo .badge {
  color: #93a2b6;
  background: #f1f4f9;
}

.module-text {
  min-width: 128px;
}

.module-text b {
  display: block;
  font-size: 13px;
  color: #1b2a3d;
}

.module-text small {
  font-size: 11px;
  color: #9fadbf;
}

.note {
  flex: 1;
  font-size: 12px;
  color: #7c8ba0;
}

.go {
  flex: none;
  font-size: 12.5px;
  color: #1a6fe8;
  text-decoration: none;
}

.go:hover {
  text-decoration: underline;
}

.perms {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.perm {
  padding: 4px 10px;
  font-size: 12px;
  color: #2f5f9e;
  background: #eef4fd;
  border-radius: 6px;
}

.empty {
  font-size: 12.5px;
  color: #9fadbf;
}

@media (max-width: 1080px) {
  .grid {
    grid-template-columns: 1fr;
  }
}
</style>
