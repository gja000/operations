<script setup>
import { useRouter, useRoute } from 'vue-router'
import Icon from './Icon.vue'
import { sideNav } from '@/data/nav'
import { toast } from '@/composables/useToast'

const router = useRouter()
const route = useRoute()

function go(path) {
  router.push(path)
}

function goAgents() {
  toast('已跳转采集执行端工作台')
  router.push('/agents')
}
</script>

<template>
  <aside class="sidebar">
    <div class="brand" @click="go('/overview')" style="cursor: pointer">
      <div class="brand-mark">Z</div>
      <div>
        <div class="brand-name">ZMONIT</div>
        <div class="brand-sub">一体化运维平台</div>
      </div>
    </div>

    <nav class="nav-scroll">
      <template v-for="group in sideNav" :key="group.group">
        <div class="nav-group-label">{{ group.group }}</div>
        <a
          v-for="item in group.items"
          :key="item.path"
          class="nav-item"
          :class="{ 'is-active': route.path === item.path }"
          :title="item.label"
          @click="go(item.path)"
        >
          <Icon :name="item.icon" :size="16" />
          <span class="nav-text">{{ item.label }}</span>
          <span
            v-if="item.badge"
            class="nav-badge"
            :class="{ 'is-warn': item.tone === 'warn' }"
            >{{ item.badge }}</span
          >
        </a>
      </template>
    </nav>

    <div class="side-foot" title="采集执行端 · 查看探针详情" @click="goAgents">
      <div class="side-foot-top">
        <Icon name="send" :size="13" />
        采集执行端
      </div>
      <div class="side-foot-num">2,846 <small>台</small></div>
      <div class="side-foot-meta">
        <span>健康</span>
        <span>99.8% 在线</span>
      </div>
      <div class="side-foot-bar"><i style="width: 99.8%" /></div>
    </div>
  </aside>
</template>
