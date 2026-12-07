<script setup>
import { onMounted, ref } from 'vue'
import { fetchMe } from '@/api/auth'
import { getUser, saveSession } from '@/api/session'

const user = ref(getUser('es'))
const loading = ref(true)

// 与后端实际实现一致：四项自助能力均已落地，均为真实入口
const features = [
  { name: '故障报障', code: 'FR-ES-01~03', note: '提交后直接汇入工单中心统一排队', path: '/es/fault' },
  { name: '服务申请', code: 'FR-ES-04~06', note: '目录模板 + 审批流，审批未通过不得执行', path: '/es/service' },
  { name: '进度跟踪', code: 'FR-ES-07~09', note: '进度取自工单状态节点，不自建状态', path: '/es/tickets' },
  { name: '帮助中心', code: 'FR-ES-10~12', note: '知识库检索、服务目录与 SLA 说明、消息设置', path: '/es/help' },
]

onMounted(async () => {
  try {
    const me = await fetchMe('es')
    user.value = me
    saveSession('es', sessionStorage.getItem('zmonit_token_es'), me)
  } catch {
    // 401 已由拦截器处理
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <div v-loading="loading" class="es-home">
    <section class="hello">
      <h1>{{ user?.displayName || user?.username }}，你好</h1>
      <p>这里是员工自助服务入口。报障与服务申请提交后统一进入工单中心排队，进度可在「我的单据」查看。</p>
    </section>

    <section class="card">
      <header class="head">
        <h2>可用服务</h2>
        <span class="hint">四项自助能力均已开放</span>
      </header>
      <ul class="list">
        <li v-for="f in features" :key="f.name">
          <span class="badge ready">可用</span>
          <div class="text">
            <b>{{ f.name }}</b>
            <small>{{ f.code }}</small>
          </div>
          <span class="note">{{ f.note }}</span>
          <router-link :to="f.path" class="go">进入 →</router-link>
        </li>
      </ul>
    </section>

    <section class="card quiet">
      <header class="head">
        <h2>我的账号</h2>
      </header>
      <div class="kv">
        <span>用户名</span><b>{{ user?.username }}</b>
        <span>所属组织</span><b>{{ user?.deptId ?? '—' }}</b>
        <span>角色</span><b>{{ user?.roles?.join(' / ') || '—' }}</b>
      </div>
      <p class="tip">
        自助提交的单据与告警工单同池排队；如需加急，可在「我的单据」内催办。
      </p>
    </section>
  </div>
</template>

<style scoped>
.es-home {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.hello {
  padding: 22px 24px;
  background: linear-gradient(120deg, #eaf6fa 0%, #eef4fd 100%);
  border: 1px solid #dcebf4;
  border-radius: 14px;
}

.hello h1 {
  margin: 0 0 6px;
  font-size: 19px;
  font-weight: 700;
  color: #0e1a2b;
}

.hello p {
  margin: 0;
  font-size: 13px;
  color: #5f6f84;
}

.card {
  padding: 18px 20px 20px;
  background: #fff;
  border: 1px solid #e6edf6;
  border-radius: 14px;
}

.head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 12px;
}

.head h2 {
  margin: 0;
  font-size: 14px;
  font-weight: 700;
  color: #0e1a2b;
}

.hint {
  font-size: 11.5px;
  color: #93a2b6;
}

.list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.list li {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 11px 0;
  border-bottom: 1px dashed #eef2f9;
}

.list li:last-child {
  border-bottom: none;
}

.badge {
  flex: none;
  padding: 2px 8px;
  font-size: 11px;
  color: #93a2b6;
  background: #f1f4f9;
  border-radius: 999px;
}

.badge.ready {
  color: #1a7f4b;
  background: #e8f6ee;
}

.go {
  flex: none;
  font-size: 12px;
  color: #1f6feb;
  text-decoration: none;
}

.go:hover {
  text-decoration: underline;
}

.text {
  min-width: 118px;
}

.text b {
  display: block;
  font-size: 13px;
  color: #1b2a3d;
}

.text small {
  font-size: 11px;
  color: #9fadbf;
}

.note {
  flex: 1;
  font-size: 12px;
  color: #7c8ba0;
}

.kv {
  display: grid;
  grid-template-columns: 88px 1fr;
  gap: 10px 12px;
  font-size: 13px;
}

.kv span {
  color: #8794a8;
}

.kv b {
  color: #1b2a3d;
  font-weight: 600;
}

.tip {
  margin: 16px 0 0;
  padding-top: 14px;
  border-top: 1px dashed #eef2f9;
  font-size: 12px;
  line-height: 1.7;
  color: #8794a8;
}
</style>
