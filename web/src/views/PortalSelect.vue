<script setup>
import { getToken } from '@/api/session'

const portals = [
  {
    key: 'om',
    path: '/om/login',
    home: '/om/workbench',
    name: '运维管理端',
    en: 'Operations Management',
    desc: '资产台账、监控告警、工单派单、巡检自动化、报表审计',
    audience: '系统管理员 · 运维工程师 · 值班人员 · 审计员',
    tone: 'om',
  },
  {
    key: 'es',
    path: '/es/login',
    home: '/es/home',
    name: '员工自助端',
    en: 'Employee Self-Service',
    desc: '故障报障、服务申请、处理进度跟踪、完成确认与评价',
    audience: '全体员工',
    tone: 'es',
  },
  {
    key: 'ce',
    path: '/ce/login',
    home: '/ce/home',
    name: '采集执行端',
    en: 'Collection Execution',
    desc: '探针注册与心跳、采集任务下发、断网缓存补传',
    audience: '运维工程师 · 探针管理',
    tone: 'ce',
  },
]

function target(item) {
  return getToken(item.key) ? item.home : item.path
}

function logged(item) {
  return Boolean(getToken(item.key))
}
</script>

<template>
  <div class="portal">
    <header class="head">
      <div class="logo">
        <span class="mark">Z</span>
        <span class="word">ZMONIT</span>
      </div>
      <h1>一体化运维平台</h1>
      <p>请选择要进入的端，三端账号与权限相互独立</p>
    </header>

    <div class="cards">
      <router-link
        v-for="item in portals"
        :key="item.key"
        :to="target(item)"
        class="card"
        :class="item.tone"
      >
        <div class="card-top">
          <span class="tag">{{ item.en }}</span>
          <span v-if="logged(item)" class="badge">已登录</span>
        </div>
        <h2>{{ item.name }}</h2>
        <p class="desc">{{ item.desc }}</p>
        <p class="audience">{{ item.audience }}</p>
        <span class="enter">{{ logged(item) ? '继续进入' : '前往登录' }} →</span>
      </router-link>
    </div>

    <footer class="foot">ZMONIT · 三端一体，数据同源</footer>
  </div>
</template>

<style scoped>
.portal {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 48px 24px;
  background:
    radial-gradient(800px 480px at 20% 0%, rgba(26, 111, 232, 0.1), transparent 60%),
    radial-gradient(700px 420px at 85% 100%, rgba(10, 156, 156, 0.1), transparent 60%),
    linear-gradient(180deg, #f8fbff 0%, #eef3fa 100%);
}

.head {
  text-align: center;
  margin-bottom: 44px;
}

.logo {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 22px;
}

.mark {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  font-weight: 800;
  font-size: 18px;
  color: #fff;
  background: linear-gradient(140deg, #2f86ff, #1450c8);
  box-shadow: 0 6px 18px -6px rgba(47, 134, 255, 0.7);
}

.word {
  font-size: 17px;
  font-weight: 700;
  letter-spacing: 3px;
  color: #0e1a2b;
}

h1 {
  margin: 0 0 10px;
  font-size: 28px;
  font-weight: 700;
  color: #0e1a2b;
}

.head p {
  margin: 0;
  font-size: 13.5px;
  color: #6b7a8f;
}

.cards {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px;
  width: 100%;
  max-width: 1060px;
}

.card {
  position: relative;
  display: flex;
  flex-direction: column;
  padding: 26px 24px 22px;
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 16px;
  text-decoration: none;
  color: inherit;
  box-shadow: 0 10px 30px -22px rgba(15, 30, 55, 0.4);
  transition: transform 0.18s ease, box-shadow 0.18s ease, border-color 0.18s ease;
}

.card:hover {
  transform: translateY(-3px);
  border-color: #c9dcf5;
  box-shadow: 0 22px 46px -26px rgba(15, 30, 55, 0.44);
}

.card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 22px;
  margin-bottom: 14px;
}

.tag {
  font-size: 10.5px;
  letter-spacing: 0.6px;
  text-transform: uppercase;
  color: #93a2b6;
}

.badge {
  padding: 2px 8px;
  font-size: 11px;
  color: #0f9d58;
  background: #e6f7ee;
  border-radius: 999px;
}

.card h2 {
  margin: 0 0 10px;
  font-size: 19px;
  font-weight: 700;
  color: #0e1a2b;
}

.desc {
  margin: 0 0 14px;
  font-size: 13px;
  line-height: 1.7;
  color: #5f6f84;
  flex: 1;
}

.audience {
  margin: 0 0 18px;
  padding-top: 12px;
  border-top: 1px dashed #e8eef7;
  font-size: 12px;
  color: #8b99ac;
}

.enter {
  font-size: 13px;
  font-weight: 600;
  color: #1a6fe8;
}

.card.es .enter {
  color: #0f8fbe;
}

.card.ce .enter {
  color: #0a9c6a;
}

.foot {
  margin-top: 40px;
  font-size: 12px;
  letter-spacing: 1px;
  color: #a3afbf;
}

@media (max-width: 900px) {
  .cards {
    grid-template-columns: 1fr;
    max-width: 460px;
  }
}
</style>
