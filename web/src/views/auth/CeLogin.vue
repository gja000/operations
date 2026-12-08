<script setup>
import { useLogin } from '@/composables/useLogin'

const { form, loading, error, submit } = useLogin('ce')
</script>

<template>
  <div class="login-page ce-login">
    <div class="scan" aria-hidden="true"></div>

    <section class="terminal">
      <div class="bar">
        <span class="led led-r"></span>
        <span class="led led-y"></span>
        <span class="led led-g"></span>
        <span class="path">zmonit / ce-agent-gateway</span>
      </div>

      <div class="body">
        <pre class="banner">  Z M O N I T   ─  采集执行端</pre>
        <p class="desc">
          探针注册与心跳接入通道。登录后可管理探针分组、查看采集状态与离线告警。
        </p>

        <el-form label-position="top" class="form" @submit.prevent="submit">
          <el-form-item label="用户名">
            <el-input
              v-model="form.username"
              size="large"
              placeholder="运维账号"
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
              placeholder="口令"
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

          <el-button class="submit" :loading="loading" @click="submit">接入</el-button>
        </el-form>

        <ul class="meta">
          <li><b>注册</b>密钥认证 + nonce 防重放</li>
          <li><b>心跳</b>周期由服务端下发</li>
          <li><b>上报</b>dedup_key 唯一约束幂等</li>
        </ul>
      </div>

      <footer class="foot">
        其他端：
        <router-link to="/om/login">运维管理端</router-link>
        <span class="sep">·</span>
        <router-link to="/es/login">员工自助端</router-link>
      </footer>
    </section>
  </div>
</template>

<style scoped>
.ce-login {
  position: relative;
  display: grid;
  place-items: center;
  min-height: 100vh;
  padding: 32px 20px;
  overflow: hidden;
  background:
    radial-gradient(800px 460px at 20% 0%, rgba(16, 185, 129, 0.1), transparent 62%),
    linear-gradient(180deg, #070b10 0%, #0b1118 60%, #070a0f 100%);
  font-family: 'Bahnschrift', 'Consolas', 'Menlo', monospace;
}

.scan {
  position: absolute;
  inset: 0;
  background-image: repeating-linear-gradient(
    0deg,
    rgba(255, 255, 255, 0.022) 0px,
    rgba(255, 255, 255, 0.022) 1px,
    transparent 1px,
    transparent 3px
  );
  pointer-events: none;
}

.terminal {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 460px;
  background: rgba(13, 19, 26, 0.94);
  border: 1px solid #1d2a36;
  border-radius: 12px;
  box-shadow: 0 30px 80px -40px rgba(0, 0, 0, 0.9), 0 0 0 1px rgba(16, 185, 129, 0.08);
  overflow: hidden;
}

.bar {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 10px 14px;
  background: #0f1720;
  border-bottom: 1px solid #1d2a36;
}

.led {
  width: 9px;
  height: 9px;
  border-radius: 50%;
}

.led-r { background: #ff5f57; }
.led-y { background: #febc2e; }
.led-g { background: #28c840; }

.path {
  margin-left: 10px;
  font-size: 11.5px;
  letter-spacing: 0.5px;
  color: #5c7182;
}

.body {
  padding: 26px 26px 20px;
}

.banner {
  margin: 0 0 12px;
  font-size: 15px;
  font-weight: 700;
  letter-spacing: 1px;
  color: #34d399;
  white-space: pre-wrap;
}

.desc {
  margin: 0 0 22px;
  font-size: 12.5px;
  line-height: 1.75;
  color: #7d8fa0;
}

.form :deep(.el-form-item__label) {
  color: #8ba0b2;
  font-size: 12.5px;
  padding-bottom: 4px;
}

.form :deep(.el-input__wrapper) {
  background: #0a1219;
  box-shadow: 0 0 0 1px #1f2d3a inset;
}

.form :deep(.el-input__wrapper:hover) {
  box-shadow: 0 0 0 1px #2b3f50 inset;
}

.form :deep(.el-input__wrapper.is-focus) {
  box-shadow: 0 0 0 1px #34d399 inset;
}

.form :deep(.el-input__inner) {
  color: #d6e3ec;
  font-family: inherit;
}

.err {
  margin-bottom: 14px;
}

.submit {
  width: 100%;
  height: 42px;
  margin-top: 4px;
  font-family: inherit;
  font-size: 14px;
  letter-spacing: 2px;
  color: #04120c;
  border: none;
  background: linear-gradient(135deg, #34d399, #10b981);
}

.submit:hover {
  background: linear-gradient(135deg, #4ade80, #059669);
  color: #04120c;
}

.meta {
  margin: 22px 0 0;
  padding: 16px 0 0;
  list-style: none;
  border-top: 1px solid #1a242f;
  display: grid;
  gap: 8px;
}

.meta li {
  font-size: 12px;
  color: #6d8296;
}

.meta b {
  display: inline-block;
  width: 42px;
  color: #34d399;
  font-weight: 600;
}

.foot {
  padding: 12px 26px 16px;
  font-size: 12px;
  color: #55697a;
  border-top: 1px solid #1a242f;
  background: #0b121a;
}

.foot a {
  color: #34d399;
  text-decoration: none;
}

.foot a:hover {
  text-decoration: underline;
}

.sep {
  margin: 0 6px;
  color: #33414f;
}
</style>
