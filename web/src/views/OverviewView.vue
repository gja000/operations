<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import Icon from '@/components/Icon.vue'
import StatCard from '@/components/StatCard.vue'
import PanelCard from '@/components/PanelCard.vue'
import FlowStep from '@/components/FlowStep.vue'
import TrendChart from '@/components/TrendChart.vue'
import RingProgress from '@/components/RingProgress.vue'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'
import {
  overviewKpis,
  flowSteps,
  flowDetails,
  trendLabels,
  trendValues,
  healthItems,
  realtimeAlerts,
} from '@/data/mock'

const router = useRouter()
const activeStep = ref(3)
const detail = computed(() => flowDetails[activeStep.value])

const chains = [
  { label: '采集执行链', color: '#1a6fe8' },
  { label: '智能运营链', color: '#7a5af5' },
  { label: '员工自助链', color: '#16a34a' },
]

function nextStep() {
  activeStep.value = (activeStep.value % 9) + 1
}

function openFlowDetail() {
  openDetail({
    title: `闭环节点 · ${detail.value.title}`,
    sub: `第 ${activeStep.value} 环节 / 共 9 个环节`,
    tags: [
      { text: detail.value.metricLabel, tone: 'blue', dot: false },
      { text: detail.value.metricValue, tone: 'ok', dot: false },
    ],
    fields: [
      ['所属链路', activeStep.value <= 2 ? '采集执行链' : activeStep.value === 7 ? '员工自助链' : '智能运营链'],
      ['典型耗时', ['0.8s', '0.8s', '2.1s', '11min', '4min', '0.4s', '6min', '1d', '1w'][activeStep.value - 1]],
      ['责任团队', ['Agent 组', 'SRE', 'SRE', '服务台', 'SRE', 'CMDB 组', 'IT 支持', 'SRE 负责人', '平台组'][activeStep.value - 1]],
    ],
    note: detail.value.desc,
    timeline: [
      { text: '节点指标已同步至运营看板', time: '今日 09:40' },
      { text: '闭环策略于上周评审通过', time: '11-24 14:20' },
    ],
  })
}

function openAlert(item) {
  openDetail({
    title: item.title,
    sub: item.meta,
    tags: [
      { text: `${item.level} 级告警`, tone: item.sev === 'danger' ? 'danger' : item.sev === 'warn' ? 'warn' : 'violet' },
      { text: item.status, tone: item.tone === 'gray' ? 'blue' : item.tone },
    ],
    fields: [
      ['告警对象', item.meta.split(' · ')[0]],
      ['来源', '实时监测 · 流式中心'],
      ['收敛情况', '已合并 4 条同类事件'],
      ['负责人', '陈曦'],
    ],
    note: '该告警已按影响面自动分级，并关联到 CMDB 中的业务应用与责任人。',
    timeline: [
      { text: '告警触发，进入分级队列', time: '2 分钟前' },
      { text: '降噪规则命中，合并 4 条同类事件', time: '2 分钟前' },
      { text: '自动派单至值班工程师', time: '1 分钟前' },
    ],
  })
}

function generateSummary() {
  toast('今日巡检总结已生成：42 次巡检 / 2 项异常待跟进')
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <h1 class="page-title">全局运维态势</h1>
        <p class="page-sub">统一视图、智能洞察、闭环处置，让每一次故障都清晰可控</p>
      </div>
      <div class="page-actions">
        <span class="live"><i /> 数据实时更新</span>
        <span class="range-pill">今日 00:00 — 现在</span>
      </div>
    </header>

    <div class="kpi-grid">
      <StatCard v-for="kpi in overviewKpis" :key="kpi.label" v-bind="kpi" />
    </div>

    <section class="card" style="margin-bottom: 12px">
      <div class="card-head">
        <div>
          <h3 class="card-title">全链路运维闭环</h3>
          <p class="card-sub">统一事项、完整闭环，让数据在闭环中持续产生运营价值</p>
        </div>
        <div class="card-actions legend">
          <span v-for="chain in chains" :key="chain.label">
            <i :style="{ background: chain.color }" />{{ chain.label }}
          </span>
        </div>
      </div>

      <div class="card-body">
        <div class="flow-wrap">
          <div class="flow-rail" />
          <div class="flow">
            <FlowStep
              v-for="step in flowSteps"
              :key="step.no"
              v-bind="step"
              :active="activeStep === step.no"
              @click="activeStep = step.no"
            />
          </div>
        </div>

        <div class="flow-detail">
          <div class="flow-detail-ico"><Icon name="bell" :size="15" /></div>
          <div style="min-width: 0">
            <div class="flow-detail-title">
              <span
                class="step-no"
                style="position: static; width: 17px; height: 17px; border-radius: 5px"
                >{{ String(activeStep).padStart(2, '0') }}</span
              >
              {{ detail.title }}
              <span class="link" style="margin-left: 4px" @click="openFlowDetail">节点详情</span>
            </div>
            <div class="flow-detail-desc">{{ detail.desc }}</div>
          </div>
          <div class="flow-detail-side">
            <div class="converge">
              <div class="converge-label">{{ detail.metricLabel }}</div>
              <div class="converge-num">{{ detail.metricValue }}</div>
              <div class="converge-bar"><i style="width: 68%" /></div>
            </div>
            <button class="btn" @click="nextStep">
              下一节点 <Icon name="right" :size="12" />
            </button>
          </div>
        </div>
      </div>
    </section>

    <div class="grid-2">
      <PanelCard title="告警趋势与服务健康" sub="近 24 小时">
        <template #actions>
          <span class="link" @click="router.push('/alerts')">
            查看告警中心 <Icon name="right" :size="11" />
          </span>
        </template>

        <div style="display: flex; gap: 14px; align-items: stretch">
          <div style="flex: 1; min-width: 0">
            <TrendChart :points="trendValues" :labels="trendLabels" name="告警" unit=" 条" :height="176" />
          </div>
          <div class="health-side">
            <div
              v-for="item in healthItems"
              :key="item.label"
              class="health-row"
              @click="router.push('/monitor')"
            >
              <RingProgress :value="item.value" :tone="item.tone" />
              <div>
                <div class="health-label">{{ item.label }}</div>
                <div class="health-value">
                  {{ item.status }}
                  <span style="font-family: var(--font-num); color: var(--ink-3)">{{ item.value }}%</span>
                </div>
              </div>
            </div>
          </div>
        </div>

        <div class="row-between" style="margin-top: 10px; padding-top: 10px; border-top: 1px solid var(--line)">
          <span class="muted" style="font-size: 11px">数据来源：实时监测 · 每 15s 刷新</span>
          <span class="link" @click="generateSummary">
            <Icon name="spark" :size="12" /> 一键生成巡检总结
          </span>
        </div>
      </PanelCard>

      <PanelCard title="实时告警" sub="待处理 16 条">
        <template #actions>
          <span class="link" @click="router.push('/alerts')">全部告警 <Icon name="right" :size="11" /></span>
        </template>

        <div class="row-list">
          <div v-for="alert in realtimeAlerts" :key="alert.title" class="row" @click="openAlert(alert)">
            <span class="sev" :class="`sev--${alert.sev}`">{{ alert.level }}</span>
            <div class="row-main">
              <div class="row-title">{{ alert.title }}</div>
              <div class="row-meta">{{ alert.meta }}</div>
            </div>
            <div class="row-side">
              <span class="pill" :class="`pill--${alert.tone === 'gray' ? '' : alert.tone}`">{{ alert.status }}</span>
              <Icon name="right" :size="12" class="chev" />
            </div>
          </div>
        </div>
      </PanelCard>
    </div>
  </div>
</template>

<style scoped>
.sev {
  width: 22px;
  height: 22px;
  border-radius: 7px;
  display: grid;
  place-items: center;
  font-family: var(--font-num);
  font-size: 10px;
  font-weight: 600;
  color: #fff;
  flex: none;
}

.sev--danger {
  background: linear-gradient(150deg, #f2726b, #df3b32);
  box-shadow: 0 6px 12px -8px rgba(223, 59, 50, 0.95);
}

.sev--warn {
  background: linear-gradient(150deg, #f7b955, #ef8a13);
  box-shadow: 0 6px 12px -8px rgba(239, 138, 19, 0.95);
}

.sev--violet {
  background: linear-gradient(150deg, #a78bfa, #7a5af5);
  box-shadow: 0 6px 12px -8px rgba(122, 90, 245, 0.95);
}
</style>
