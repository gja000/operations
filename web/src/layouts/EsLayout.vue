<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { clearSession, getUser } from '@/api/session'
import { logout } from '@/api/auth'

const router = useRouter()
const user = ref(getUser('es'))

async function onLogout() {
  try {
    await logout('es')
  } catch {
    // 忽略：本地会话必须清掉
  }
  clearSession('es')
  router.replace('/es/login')
}
</script>

<template>
  <div class="es-shell">
    <header class="bar">
      <div class="left">
        <span class="mark">Z</span>
        <span class="word">ZMONIT</span>
        <span class="end">员工自助端</span>
      </div>
      <div class="right">
        <span class="who">{{ user?.displayName || user?.username }}</span>
        <el-button text size="small" @click="onLogout">退出</el-button>
      </div>
    </header>

    <main class="body">
      <router-view />
    </main>
  </div>
</template>

<style scoped>
.es-shell {
  min-height: 100vh;
  background: #f6f9fd;
}

.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 56px;
  padding: 0 22px;
  background: #fff;
  border-bottom: 1px solid #e6edf6;
}

.left {
  display: flex;
  align-items: center;
  gap: 9px;
}

.mark {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: 8px;
  font-size: 14px;
  font-weight: 800;
  color: #fff;
  background: linear-gradient(140deg, #12b3a8, #0a7f9c);
}

.word {
  font-size: 13px;
  font-weight: 700;
  letter-spacing: 2px;
  color: #0e1a2b;
}

.end {
  margin-left: 6px;
  padding-left: 10px;
  border-left: 1px solid #e6edf6;
  font-size: 12.5px;
  color: #7c8ba0;
}

.right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.who {
  font-size: 13px;
  color: #3c4b60;
}

.body {
  max-width: 980px;
  margin: 0 auto;
  padding: 24px 20px 40px;
}
</style>
