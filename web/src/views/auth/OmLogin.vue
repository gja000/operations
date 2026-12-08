<script setup>
import { useLogin } from '@/composables/useLogin'

const { form, loading, error, submit } = useLogin('om')
</script>

<template>
  <div class="login-page om-login">
    <aside class="brand">
      <div class="grid-bg" aria-hidden="true"></div>
      <div class="brand-inner">
        <div class="logo">
          <span class="mark">Z</span>
          <span class="word">ZMONIT</span>
        </div>
        <h2>运维管理端</h2>
        <p class="tagline">统一入口 · 闭环处置</p>
        <ul class="capability">
          <li><span class="dot"></span>资产 CMDB 与依赖拓扑</li>
          <li><span class="dot"></span>监控观测与告警收敛</li>
          <li><span class="dot"></span>工单流转与派单处置</li>
          <li><span class="dot"></span>巡检、自动化与脚本审批</li>
          <li><span class="dot"></span>报表分析与权限审计</li>
        </ul>
        <p class="scope">面向系统管理员、运维工程师、值班人员、审计员</p>
      </div>
    </aside>

    <main class="panel">
      <div class="panel-inner">
        <header>
          <h1>登录运维管理端</h1>
          <p class="hint">请使用运维账号登录，权限与数据范围由角色决定</p>
        </header>

        <el-form label-position="top" @submit.prevent="submit">
          <el-form-item label="用户名">
            <el-input
              v-model="form.username"
              size="large"
              placeholder="请输入用户名"
              autocomplete="username"
              @keyup.enter="submit"
            />
          </el-form-item>
          <el-form-item label="口令">
            <el-input
              v-model="form.password"
              type="password"
              size="large"
              show-password
              placeholder="请输入口令"
              autocomplete="current-password"
              @keyup.enter="submit"
            />
          </el-form-item>

          <el-alert
            v-if="error"
            :title="error"
            type="error"
            :closable="false"
            show-icon
            class="err"
          />

          <el-button
            type="primary"
            size="large"
            class="submit"
            :loading="loading"
            @click="submit"
          >
            登录
          </el-button>
        </el-form>

        <footer class="switch">
          切换其他端：
          <router-link to="/es/login">员工自助端</router-link>
          <span class="sep">·</span>
          <router-link to="/ce/login">采集执行端</router-link>
        </footer>
      </div>
    </main>
  </div>
</template>

<style scoped>
.om-login {
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  min-height: 100vh;
  background: #0a1628;
}

/* ---------- 左侧品牌区 ---------- */
.brand {
  position: relative;
  overflow: hidden;
  color: #dbe7ff;
  background:
    radial-gradient(900px 500px at 12% 8%, rgba(26, 111, 232, 0.34), transparent 62%),
    radial-gradient(700px 420px at 82% 92%, rgba(10, 156, 156, 0.24), transparent 60%),
    linear-gradient(150deg, #071322 0%, #0c1e36 48%, #08172a 100%);
}

.grid-bg {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(120, 168, 255, 0.09) 1px, transparent 1px),
    linear-gradient(90deg, rgba(120, 168, 255, 0.09) 1px, transparent 1px);
  background-size: 46px 46px;
  mask-image: radial-gradient(circle at 30% 30%, #000 30%, transparent 78%);
}

.brand-inner {
  position: relative;
  z-index: 1;
  height: 100%;
  padding: 64px 56px;
  display: flex;
  flex-direction: column;
  justify-content: center;
  max-width: 560px;
}

.logo {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 40px;
}

.mark {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  font-weight: 800;
  font-size: 20px;
  color: #fff;
  background: linear-gradient(140deg, #2f86ff, #1450c8);
  box-shadow: 0 6px 20px -6px rgba(47, 134, 255, 0.75);
}

.word {
  font-size: 19px;
  font-weight: 700;
  letter-spacing: 3px;
}

.brand h2 {
  margin: 0 0 8px;
  font-size: 32px;
  font-weight: 700;
  letter-spacing: 1px;
  color: #fff;
}

.tagline {
  margin: 0 0 36px;
  font-size: 14px;
  letter-spacing: 2px;
  color: rgba(160, 194, 255, 0.86);
}

.capability {
  list-style: none;
  margin: 0 0 36px;
  padding: 0;
  display: grid;
  gap: 14px;
}

.capability li {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  color: rgba(206, 224, 255, 0.92);
}

.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #3f8cff;
  box-shadow: 0 0 0 4px rgba(63, 140, 255, 0.16);
  flex: none;
}

.scope {
  margin: 0;
  padding-top: 20px;
  border-top: 1px solid rgba(120, 168, 255, 0.16);
  font-size: 12.5px;
  line-height: 1.7;
  color: rgba(150, 180, 226, 0.78);
}

/* ---------- 右侧表单区 ---------- */
.panel {
  display: grid;
  place-items: center;
  padding: 40px 24px;
  background: #f4f7fc;
}

.panel-inner {
  width: 100%;
  max-width: 384px;
}

header h1 {
  margin: 0 0 8px;
  font-size: 24px;
  font-weight: 700;
  color: #0e1a2b;
}

.hint {
  margin: 0 0 30px;
  font-size: 13px;
  line-height: 1.6;
  color: #6b7a8f;
}

.err {
  margin-bottom: 16px;
}

.submit {
  width: 100%;
  height: 44px;
  font-size: 15px;
  letter-spacing: 1px;
}

.switch {
  margin-top: 26px;
  font-size: 12.5px;
  color: #8794a8;
  text-align: center;
}

.switch a {
  color: #1a6fe8;
  text-decoration: none;
}

.switch a:hover {
  text-decoration: underline;
}

.sep {
  margin: 0 6px;
  color: #c2cbd8;
}

@media (max-width: 980px) {
  .om-login {
    grid-template-columns: 1fr;
  }
  .brand {
    display: none;
  }
}
</style>
