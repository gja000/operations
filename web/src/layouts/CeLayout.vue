<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { clearSession, getUser } from '@/api/session'
import { logout } from '@/api/auth'

const router = useRouter()
const user = ref(getUser('ce'))

async function onLogout() {
  try {
    await logout('ce')
  } catch {
    // 忽略：本地会话必须清掉
  }
  clearSession('ce')
  router.replace('/ce/login')
}
</script>

<template>
  <div class="ce-shell">
    <header class="bar">
      <div class="left">
        <span class="led"></span>
        <span class="word">ZMONIT</span>
        <span class="end">采集执行端</span>
        <nav class="nav">
          <router-link to="/ce/probes" class="nav-link">探针台账</router-link>
          <router-link to="/ce/home" class="nav-link">采集概览</router-link>
        </nav>
      </div>
      <div class="right">
        <span class="who">{{ user?.displayName || user?.username }}</span>
        <button class="logout" @click="onLogout">退出</button>
      </div>
    </header>

    <main class="body">
      <router-view />
    </main>
  </div>
</template>

<style scoped>
.ce-shell {
  min-height: 100vh;
  background: #070b10;
  font-family: 'Bahnschrift', 'Consolas', 'Menlo', monospace;
  color: #b6c6d4;
}

.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 54px;
  padding: 0 22px;
  background: #0b121a;
  border-bottom: 1px solid #1a242f;
}

.left {
  display: flex;
  align-items: center;
  gap: 10px;
}

.led {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #34d399;
  box-shadow: 0 0 0 3px rgba(52, 211, 153, 0.15);
}

.word {
  font-size: 13px;
  font-weight: 700;
  letter-spacing: 2.5px;
  color: #e6f0f8;
}

.end {
  padding-left: 10px;
  border-left: 1px solid #1a242f;
  font-size: 12px;
  color: #5c7182;
}

.nav {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-left: 14px;
}

.nav-link {
  padding: 4px 10px;
  font-size: 12.5px;
  color: #7d8fa0;
  text-decoration: none;
  border-radius: 5px;
}

.nav-link:hover {
  color: #cfe0ee;
}

.nav-link.router-link-active {
  color: #34d399;
  background: rgba(52, 211, 153, 0.1);
}

.right {
  display: flex;
  align-items: center;
  gap: 12px;
}

.who {
  font-size: 12.5px;
  color: #7d8fa0;
}

.logout {
  padding: 5px 12px;
  font-family: inherit;
  font-size: 12px;
  color: #8ba0b2;
  background: transparent;
  border: 1px solid #22303d;
  border-radius: 6px;
  cursor: pointer;
}

.logout:hover {
  color: #34d399;
  border-color: #2f6b52;
}

.body {
  max-width: 1080px;
  margin: 0 auto;
  padding: 24px 20px 40px;
}
</style>
