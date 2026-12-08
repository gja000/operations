<script setup>
import { useLogin } from '@/composables/useLogin'

const { form, loading, error, submit } = useLogin('es')
</script>

<template>
  <div class="login-page es-login">
    <section class="card">
      <header class="head">
        <div class="logo">
          <span class="mark">Z</span>
          <span class="word">ZMONIT</span>
        </div>
        <h1>员工自助服务</h1>
        <p class="sub">报障 · 申请 · 进度查询</p>
      </header>

      <el-form label-position="top" @submit.prevent="submit">
        <el-form-item label="用户名">
          <el-input
            v-model="form.username"
            size="large"
            placeholder="请输入工号或用户名"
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

        <el-button type="primary" size="large" class="submit" :loading="loading" @click="submit">
          进入自助服务
        </el-button>
      </el-form>

      <div class="tips">
        <p class="tip-title">你可以在这里</p>
        <div class="tip-list">
          <span class="tip">提交故障报障</span>
          <span class="tip">发起服务申请</span>
          <span class="tip">查看处理进度</span>
          <span class="tip">确认完成并评价</span>
        </div>
      </div>

      <footer class="switch">
        运维人员请前往
        <router-link to="/om/login">运维管理端</router-link>
        <span class="sep">·</span>
        <router-link to="/ce/login">采集执行端</router-link>
      </footer>
    </section>
  </div>
</template>

<style scoped>
.es-login {
  display: grid;
  place-items: center;
  min-height: 100vh;
  padding: 32px 20px;
  background:
    radial-gradient(760px 420px at 15% 0%, rgba(10, 156, 156, 0.14), transparent 60%),
    radial-gradient(680px 400px at 88% 100%, rgba(26, 111, 232, 0.12), transparent 62%),
    linear-gradient(180deg, #f7fbff 0%, #eef4fb 100%);
}

.card {
  width: 100%;
  max-width: 420px;
  padding: 40px 36px 28px;
  background: #ffffff;
  border: 1px solid #e4eaf4;
  border-radius: 18px;
  box-shadow: 0 24px 60px -30px rgba(15, 30, 55, 0.3), 0 2px 8px rgba(15, 30, 55, 0.04);
}

.head {
  margin-bottom: 28px;
  text-align: center;
}

.logo {
  display: inline-flex;
  align-items: center;
  gap: 9px;
  margin-bottom: 20px;
}

.mark {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border-radius: 9px;
  font-weight: 800;
  font-size: 16px;
  color: #fff;
  background: linear-gradient(140deg, #12b3a8, #0a7f9c);
}

.word {
  font-size: 15px;
  font-weight: 700;
  letter-spacing: 2.5px;
  color: #0e1a2b;
}

h1 {
  margin: 0 0 6px;
  font-size: 22px;
  font-weight: 700;
  color: #0e1a2b;
}

.sub {
  margin: 0;
  font-size: 13px;
  letter-spacing: 1px;
  color: #7c8ba0;
}

.err {
  margin-bottom: 14px;
}

.submit {
  width: 100%;
  height: 44px;
  font-size: 15px;
  border: none;
  background: linear-gradient(135deg, #12b3a8, #0f8fbe);
}

.submit:hover {
  background: linear-gradient(135deg, #0fa79d, #0d82ad);
}

.tips {
  margin-top: 26px;
  padding: 16px 18px;
  background: #f6fafd;
  border: 1px dashed #d8e6f2;
  border-radius: 12px;
}

.tip-title {
  margin: 0 0 10px;
  font-size: 12px;
  font-weight: 600;
  color: #6b7a8f;
  letter-spacing: 1px;
}

.tip-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.tip {
  padding: 4px 10px;
  font-size: 12px;
  color: #2f6f8f;
  background: #e9f6fa;
  border-radius: 999px;
}

.switch {
  margin-top: 22px;
  font-size: 12.5px;
  color: #8794a8;
  text-align: center;
}

.switch a {
  color: #0f8fbe;
  text-decoration: none;
}

.switch a:hover {
  text-decoration: underline;
}

.sep {
  margin: 0 6px;
  color: #c2cbd8;
}
</style>
