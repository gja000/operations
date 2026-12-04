<script setup>
import { onMounted, ref } from 'vue'
import { fetchMe } from '@/api/auth'
import { getUser, saveSession } from '@/api/session'

const user = ref(getUser('ce'))
const loading = ref(true)

// 采集网关已实现的 RPC（proto/ce/v1/agent.proto），Web 管理接口尚未暴露
const rpcs = [
  {
    name: 'Register',
    fr: 'FR-CE-07 / FR-CE-11',
    desc: '密钥摘要校验 + nonce 防重放 + 白名单建档，失败拒绝注册',
  },
  {
    name: 'Heartbeat',
    fr: 'FR-CE-08',
    desc: '刷新在线态，心跳周期与采集周期由服务端下发',
  },
  {
    name: 'Report',
    fr: 'FR-CE-04 / FR-CE-12',
    desc: '任务标识必填，dedup_key 唯一约束保证补传不重复',
  },
  {
    name: 'OfflineWatch',
    fr: 'FR-CE-08',
    desc: '超阈值无心跳置离线，同一离线周期只告警一次',
  },
]

onMounted(async () => {
  try {
    const me = await fetchMe('ce')
    user.value = me
    saveSession('ce', sessionStorage.getItem('zmonit_token_ce'), me)
  } catch {
    // 401 已由拦截器处理
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <div v-loading="loading" class="ce-home">
    <section class="panel">
      <header class="panel-head">
        <span class="led"></span>
        <h1>采集通道状态</h1>
        <span class="who">{{ user?.displayName || user?.username }}</span>
      </header>
      <div class="lines">
        <p><span class="k">gateway</span><span class="v ok">gRPC 服务已实现（:9090）</span></p>
        <p><span class="k">web-api</span><span class="v warn">探针查询接口待接入</span></p>
        <p><span class="k">probe-key</span><span class="v ok">密钥摘要校验已启用</span></p>
        <p><span class="k">dedup</span><span class="v ok">唯一约束幂等已启用</span></p>
      </div>
      <p class="note">
        探针数据当前只通过 gRPC 通道写入 MySQL，尚未提供 Web 查询接口，
        因此本页不展示探针列表——接入后会直接读取真实数据，不做占位。
      </p>
    </section>

    <section class="panel">
      <header class="panel-head">
        <h1>已实现 RPC</h1>
      </header>
      <ul class="rpc">
        <li v-for="r in rpcs" :key="r.name">
          <b>{{ r.name }}</b>
          <small>{{ r.fr }}</small>
          <span>{{ r.desc }}</span>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.ce-home {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.panel {
  padding: 18px 20px 20px;
  background: #0d131a;
  border: 1px solid #1d2a36;
  border-radius: 10px;
}

.panel-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}

.panel-head h1 {
  margin: 0;
  font-size: 13.5px;
  font-weight: 700;
  letter-spacing: 1.5px;
  color: #d6e3ec;
}

.led {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #34d399;
  box-shadow: 0 0 0 3px rgba(52, 211, 153, 0.14);
}

.who {
  margin-left: auto;
  font-size: 12px;
  color: #7d8fa0;
}

.lines {
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.lines p {
  display: flex;
  gap: 14px;
  margin: 0;
  font-size: 12.5px;
}

.k {
  width: 84px;
  color: #5c7182;
}

.v {
  color: #b6c6d4;
}

.v.ok {
  color: #34d399;
}

.v.warn {
  color: #f2b544;
}

.note {
  margin: 16px 0 0;
  padding-top: 14px;
  border-top: 1px solid #1a242f;
  font-size: 12px;
  line-height: 1.8;
  color: #6d8296;
}

.rpc {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.rpc li {
  display: flex;
  align-items: baseline;
  gap: 12px;
  padding: 10px 12px;
  background: #0a1119;
  border: 1px solid #17222c;
  border-radius: 8px;
  font-size: 12.5px;
}

.rpc b {
  min-width: 110px;
  color: #34d399;
}

.rpc small {
  min-width: 132px;
  color: #5c7182;
}

.rpc span {
  flex: 1;
  color: #8ba0b2;
}
</style>
