<script setup>
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'
import { topTabs } from '@/data/nav'
import { toast } from '@/composables/useToast'
import { openDetail } from '@/composables/useDetail'

const emit = defineEmits(['search'])
const route = useRoute()
const router = useRouter()

const openMenu = ref('') // bell | help | user

const activeTab = computed(() => {
  const exact = topTabs.find((tab) => tab.path === route.path)
  if (exact) return exact.path
  if (route.meta.group === '服务运营') return ''
  return '/overview'
})

const notices = [
  { title: 'P1 核心交易集群可用性异常', meta: 'trade-cluster-01 · 2 分钟前', tone: 'danger' },
  { title: 'Oracle 连接池使用率 > 90%', meta: 'db-prod-oracle-02 · 5 分钟前', tone: 'warn' },
  { title: '巡检任务「数据库例行巡检」已完成', meta: '巡检中心 · 12 分钟前', tone: 'ok' },
]

function toggle(menu) {
  openMenu.value = openMenu.value === menu ? '' : menu
}

function openNotice(item) {
  openMenu.value = ''
  openDetail({
    title: item.title,
    sub: item.meta,
    tags: [{ text: item.tone === 'danger' ? 'P1 严重' : item.tone === 'warn' ? 'P2 警告' : '已完成', tone: item.tone }],
    fields: [
      ['对象类型', '服务 / 数据库'],
      ['来源', '实时监测 · 流式中心'],
      ['负责人', '陈曦'],
    ],
    note: '本次通知由告警分级节点推送，可在告警中心查看完整上下文。',
  })
}

function openUserCenter() {
  openMenu.value = ''
  openDetail({
    title: '陈曦 · 运维经理',
    sub: 'chenxi@zmonit.io · 平台管理员',
    tags: [{ text: '在线', tone: 'ok' }],
    fields: [
      ['所属团队', '基础架构与运维部'],
      ['可见范围', '全部业务线'],
      ['MFA 状态', '已开启'],
      ['上次登录', '今日 09:12 · 上海'],
    ],
    note: '用户中心支持切换角色视图与通知偏好设置。',
  })
}

function action(label) {
  openMenu.value = ''
  toast(`${label} · 已触发`)
}
</script>

<template>
  <header class="topbar">
    <div class="tabs">
      <button
        v-for="tab in topTabs"
        :key="tab.path"
        class="tab"
        :class="{ 'is-active': activeTab === tab.path }"
        @click="router.push(tab.path)"
      >
        {{ tab.label }}
      </button>
    </div>

    <div class="top-right">
      <button class="search" @click="emit('search')">
        <Icon name="search" :size="14" />
        <span>搜索资产、告警、工单...</span>
        <kbd class="kbd">Ctrl K</kbd>
      </button>

      <div class="pop-anchor">
        <button class="icon-btn" title="通知" @click.stop="toggle('bell')">
          <Icon name="bell" :size="16" />
          <span class="dot">2</span>
        </button>
        <div v-if="openMenu === 'bell'" class="pop" style="min-width: 300px" @click.stop>
          <div class="row-between" style="padding: 6px 8px 8px">
            <strong style="font-size: 12px">通知</strong>
            <span class="link" @click="openMenu = ''">全部已读</span>
          </div>
          <div
            v-for="n in notices"
            :key="n.title"
            class="menu-item"
            style="align-items: flex-start; flex-direction: column; gap: 3px"
            @click="openNotice(n)"
          >
            <span style="font-size: 12px; color: var(--ink)">{{ n.title }}</span>
            <span style="font-size: 10.5px; color: var(--ink-3)">{{ n.meta }}</span>
          </div>
        </div>
      </div>

      <div class="pop-anchor">
        <button class="icon-btn" title="帮助" @click.stop="toggle('help')">
          <Icon name="help" :size="16" />
        </button>
        <div v-if="openMenu === 'help'" class="pop" @click.stop>
          <div class="menu-item" @click="action('打开使用指南')">
            <Icon name="book" :size="14" /> 使用指南
          </div>
          <div class="menu-item" @click="action('快捷键说明')">
            <Icon name="scan" :size="14" /> 快捷键说明
          </div>
          <div class="menu-sep" />
          <div class="menu-item" @click="action('联系值班工程师')">
            <Icon name="user2" :size="14" /> 联系值班工程师
          </div>
        </div>
      </div>

      <div class="top-divider" />

      <div class="pop-anchor">
        <button class="user" @click.stop="toggle('user')">
          <div class="avatar">陈</div>
          <div>
            <div class="user-name">陈曦 · 运维经理</div>
            <div class="user-sub">用户中心</div>
          </div>
          <Icon name="down" :size="13" style="color: var(--ink-3)" />
        </button>
        <div v-if="openMenu === 'user'" class="pop" @click.stop>
          <div class="menu-item" @click="openUserCenter">
            <Icon name="user" :size="14" /> 个人资料
          </div>
          <div class="menu-item" @click="action('通知设置')">
            <Icon name="bell" :size="14" /> 通知设置
          </div>
          <div class="menu-item" @click="router.push('/audit'); openMenu = ''">
            <Icon name="shield" :size="14" /> 权限与审计
          </div>
          <div class="menu-sep" />
          <div class="menu-item" @click="action('退出登录')">
            <Icon name="lock" :size="14" /> 退出登录
          </div>
        </div>
      </div>
    </div>

    <div v-if="openMenu" class="pop-veil" @click="openMenu = ''" />
  </header>
</template>

<style scoped>
.pop-anchor {
  position: relative;
}

.pop-veil {
  position: fixed;
  inset: 0;
  z-index: 30;
}
</style>
