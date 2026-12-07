<script setup>
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { clearSession, getUser, hasPermission } from '@/api/session'
import { logout } from '@/api/auth'

const route = useRoute()
const router = useRouter()
const user = ref(getUser('om'))

const allMenus = [
  { path: '/om/workbench', label: '工作台', code: null },
  { path: '/om/monitor', label: '监控中心', code: 'monitor:view' },
  { path: '/om/cmdb', label: '资产 CMDB', code: 'cmdb:view' },
  { path: '/om/probes', label: '探针台账', code: 'cmdb:view' },
  { path: '/om/alerts', label: '告警中心', code: 'alert:view' },
  { path: '/om/tickets', label: '工单中心', code: 'ticket:view' },
  { path: '/om/inspect', label: '巡检中心', code: 'inspect:view' },
  { path: '/om/automation', label: '自动化运维', code: 'automation:view' },
  { path: '/om/reports', label: '报表中心', code: 'report:view' },
  { path: '/om/audit', label: '审计日志', code: 'audit:view' },
  { path: '/om/permissions', label: '权限管理', code: 'system:manage' },
]

// 菜单可见性由后端下发的权限码决定；后端仍会对每次请求二次校验（G-20）
const menus = computed(() => allMenus.filter((m) => !m.code || hasPermission(user.value, m.code)))

const roleText = computed(() => {
  const roles = user.value?.roles
  return Array.isArray(roles) && roles.length ? roles.join(' / ') : '未分配角色'
})

async function onLogout() {
  try {
    await logout('om')
  } catch {
    // 服务端撤销失败也要清本地会话，避免卡在已登录态
  }
  clearSession('om')
  router.replace('/om/login')
}
</script>

<template>
  <div class="om-shell">
    <aside class="side">
      <div class="brand">
        <span class="mark">Z</span>
        <div class="brand-text">
          <b>ZMONIT</b>
          <small>运维管理端</small>
        </div>
      </div>

      <nav class="nav">
        <router-link
          v-for="m in menus"
          :key="m.path"
          :to="m.path"
          class="nav-item"
          :class="{ active: route.path === m.path }"
        >
          <span class="dot"></span>
          {{ m.label }}
        </router-link>
      </nav>

      <div class="side-foot">
        <router-link to="/portal" class="switch">切换端</router-link>
      </div>
    </aside>

    <div class="main">
      <header class="top">
        <div class="crumb">
          <span class="end">运维管理端</span>
          <span class="sep">/</span>
          <span class="cur">{{ route.meta.title || '' }}</span>
        </div>
        <div class="account">
          <div class="info">
            <b>{{ user?.displayName || user?.username || '未知用户' }}</b>
            <small>{{ roleText }}</small>
          </div>
          <el-button text size="small" @click="onLogout">退出登录</el-button>
        </div>
      </header>

      <main class="content">
        <router-view />
      </main>
    </div>
  </div>
</template>

<style scoped>
.om-shell {
  display: grid;
  grid-template-columns: 216px 1fr;
  min-height: 100vh;
  background: #f4f7fc;
}

.side {
  display: flex;
  flex-direction: column;
  background: linear-gradient(180deg, #0a1628, #0b1b30);
  color: #c8d8ef;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 20px 18px;
  border-bottom: 1px solid rgba(120, 168, 255, 0.12);
}

.mark {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border-radius: 9px;
  font-weight: 800;
  color: #fff;
  background: linear-gradient(140deg, #2f86ff, #1450c8);
}

.brand-text b {
  display: block;
  font-size: 14px;
  letter-spacing: 2px;
  color: #fff;
}

.brand-text small {
  font-size: 11px;
  color: rgba(160, 190, 235, 0.75);
}

.nav {
  flex: 1;
  padding: 14px 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 8px;
  font-size: 13.5px;
  color: rgba(200, 216, 239, 0.86);
  text-decoration: none;
  transition: background 0.15s ease, color 0.15s ease;
}

.nav-item:hover {
  background: rgba(47, 134, 255, 0.12);
  color: #fff;
}

.nav-item.active {
  background: rgba(47, 134, 255, 0.2);
  color: #fff;
  font-weight: 600;
}

.dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.55;
}

.side-foot {
  padding: 14px 18px;
  border-top: 1px solid rgba(120, 168, 255, 0.12);
}

.switch {
  font-size: 12.5px;
  color: rgba(160, 190, 235, 0.8);
  text-decoration: none;
}

.switch:hover {
  color: #fff;
}

.main {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 58px;
  padding: 0 24px;
  background: #fff;
  border-bottom: 1px solid #e4eaf4;
}

.crumb {
  font-size: 13px;
  color: #8794a8;
}

.crumb .end {
  color: #1a6fe8;
  font-weight: 600;
}

.crumb .sep {
  margin: 0 7px;
  color: #c8d2e0;
}

.crumb .cur {
  color: #3c4b60;
}

.account {
  display: flex;
  align-items: center;
  gap: 14px;
}

.info {
  text-align: right;
  line-height: 1.35;
}

.info b {
  display: block;
  font-size: 13px;
  color: #0e1a2b;
}

.info small {
  font-size: 11px;
  color: #93a2b6;
}

.content {
  flex: 1;
  padding: 22px 24px 32px;
  min-width: 0;
}

@media (max-width: 860px) {
  .om-shell {
    grid-template-columns: 64px 1fr;
  }
  .brand-text,
  .nav-item:not(.active)::after,
  .nav-item {
    font-size: 0;
  }
  .nav-item .dot {
    width: 8px;
    height: 8px;
  }
}
</style>
