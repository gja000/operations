<script setup>
import { ref } from 'vue'
import Icon from '@/components/Icon.vue'
import PanelCard from '@/components/PanelCard.vue'
import { monitorGroups, monitorMetrics, monitorHosts } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

const range = ref('近 1 小时')
const ranges = ['近 1 小时', '近 6 小时', '近 24 小时', '近 7 天']

const inkMap = {
  blue: 'var(--brand)',
  violet: 'var(--violet)',
  teal: 'var(--teal)',
  ok: 'var(--ok)',
  warn: 'var(--warn)',
}

const hexMap = {
  blue: '#1a6fe8',
  violet: '#7a5af5',
  teal: '#0a9c9c',
  ok: '#0f9d58',
  warn: '#d98300',
}

function barPercent(metric) {
  const ratio = metric.unit === 'MB/s' ? metric.value / 4 : metric.value
  return Math.min(Math.max(ratio, 4), 100)
}

function openGroup(group) {
  openDetail({
    title: `监控分组 · ${group.label}`,
    sub: `共 ${group.total} 个监控对象`,
    tags: [
      { text: `正常 ${group.normal}`, tone: 'ok' },
      { text: `告警 ${group.warn}`, tone: 'warn' },
      { text: `离线 ${group.down}`, tone: 'danger' },
    ],
    fields: [
      ['采集方式', group.label === '主机' ? 'Agent 采集' : '探针 / 接口采集'],
      ['采集周期', '15s'],
      ['健康分', `${Math.round((group.normal / group.total) * 100)} 分`],
    ],
    note: '分组内对象支持批量纳管、批量修正阈值与批量静默。',
  })
}

function openHost(host) {
  openDetail({
    title: host.name,
    sub: `${host.ip} · ${host.group}`,
    tags: [{ text: host.status, tone: host.tone }],
    fields: [
      ['CPU 使用率', `${host.cpu}%`],
      ['内存使用率', `${host.mem}%`],
      ['关联告警', host.status === '告警' ? '2 条' : '0 条'],
      ['责任人', '王磊'],
    ],
    note: '可跳转到主机详情查看进程、磁盘、网络与日志采样。',
  })
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 监控 · 指标 · 拓扑</div>
        <h1 class="page-title">监控中心</h1>
        <p class="page-sub">12,680 个监控对象 · 全量指标 15s 采集 · 智能基线对比</p>
      </div>
      <div class="page-actions">
        <div class="chip-row">
          <button
            v-for="item in ranges"
            :key="item"
            class="chip"
            :class="{ 'is-active': range === item }"
            @click="range = item"
          >
            {{ item }}
          </button>
        </div>
        <button class="btn" @click="toast('已打开阈值配置面板')"><Icon name="setting" :size="13" /> 阈值配置</button>
      </div>
    </header>

    <div class="kpi-grid">
      <article v-for="group in monitorGroups" :key="group.label" class="card kpi" @click="openGroup(group)">
        <div class="kpi-top">
          {{ group.label }}
          <span class="kpi-ico" :style="{ color: inkMap[group.tone], background: 'var(--surface-3)' }">
            <Icon name="server" :size="15" />
          </span>
        </div>
        <div class="kpi-value">{{ group.total.toLocaleString() }}</div>
        <div class="kpi-foot" style="gap: 10px">
          <span style="color: var(--ok)">正常 {{ group.normal }}</span>
          <span style="color: var(--warn)">告警 {{ group.warn }}</span>
          <span style="color: var(--danger)">离线 {{ group.down }}</span>
        </div>
      </article>
    </div>

    <div class="grid-2">
      <PanelCard title="关键指标" :sub="`${range} · 集群均值`">
        <template #actions>
          <span class="link" @click="toast('已跳转指标大盘')">指标大盘 <Icon name="right" :size="11" /></span>
        </template>

        <div class="stack" style="gap: 14px">
          <div v-for="metric in monitorMetrics" :key="metric.name">
            <div class="row-between" style="margin-bottom: 7px">
              <span style="font-size: 12px">{{ metric.name }}</span>
              <span style="font-family: var(--font-num); font-size: 15px; font-weight: 600">
                {{ metric.value }}<small style="font-size: 10px; color: var(--ink-3); margin-left: 2px">{{ metric.unit }}</small>
              </span>
            </div>
            <div class="meter">
              <i
                :style="{
                  width: barPercent(metric) + '%',
                  background: `linear-gradient(90deg, ${hexMap[metric.tone]}44, ${hexMap[metric.tone]})`,
                }"
              />
            </div>
          </div>
        </div>
      </PanelCard>

      <PanelCard title="主机监控" sub="高负载与离线对象优先展示" flush>
        <template #actions>
          <span class="link" @click="toast('已打开监控对象全量列表')">全部对象 <Icon name="right" :size="11" /></span>
        </template>

        <div class="row-list" style="padding: 0 8px">
          <div v-for="host in monitorHosts" :key="host.name" class="row" @click="openHost(host)">
            <div class="row-main">
              <div class="row-title">{{ host.name }}</div>
              <div class="row-meta t-mono">{{ host.ip }} · {{ host.group }}</div>
            </div>
            <div class="row-side">
              <span class="muted" style="font-size: 10.5px; font-family: var(--font-num)">
                CPU {{ host.cpu }}% / 内存 {{ host.mem }}%
              </span>
              <span class="pill" :class="host.tone === 'gray' ? '' : `pill--${host.tone}`">{{ host.status }}</span>
            </div>
          </div>
        </div>
      </PanelCard>
    </div>
  </div>
</template>

<style scoped>
.meter {
  height: 5px;
  border-radius: 99px;
  background: #e9eff8;
  overflow: hidden;
}

.meter i {
  display: block;
  height: 100%;
  border-radius: 99px;
  transition: width 0.6s ease;
}
</style>
