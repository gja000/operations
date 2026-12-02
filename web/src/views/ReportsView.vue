<script setup>
import Icon from '@/components/Icon.vue'
import PanelCard from '@/components/PanelCard.vue'
import TrendChart from '@/components/TrendChart.vue'
import { reportCards, trendLabels, trendValues, healthItems } from '@/data/mock'
import RingProgress from '@/components/RingProgress.vue'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

const toneMap = {
  blue: ['var(--brand-soft)', 'var(--brand)'],
  violet: ['var(--violet-soft)', 'var(--violet)'],
  ok: ['var(--ok-soft)', 'var(--ok)'],
  warn: ['var(--warn-soft)', 'var(--warn)'],
}

function openReport(report) {
  openDetail({
    title: report.name,
    sub: report.desc,
    tags: [
      { text: '已生成', tone: 'ok' },
      { text: report.updated, tone: 'blue', dot: false },
    ],
    fields: [
      ['报表周期', '本月'],
      ['数据来源', '告警 / 工单 / 巡检 / CMDB'],
      ['订阅人', '运维委员会 12 人'],
      ['导出格式', 'PDF / Excel'],
    ],
    note: '报表支持定时邮件订阅与自定义指标组合。',
  })
}

function openMetric(label, value) {
  openDetail({
    title: label,
    sub: `当前 ${value}% · 近 24 小时`,
    tags: [{ text: '运行稳定', tone: 'ok' }],
    fields: [
      ['统计口径', '核心业务链路加权'],
      ['目标值', label.includes('SLA') ? '≥ 99%' : '≥ 90%'],
      ['环比', '+1.2%'],
    ],
    note: '指标口径与告警降噪规则保持一致，可直接下钻到具体服务。',
  })
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 报表 · 指标 · 复盘</div>
        <h1 class="page-title">报表分析</h1>
        <p class="page-sub">运营指标一站式复盘 · 支持订阅与导出</p>
      </div>
      <div class="page-actions">
        <button class="btn" @click="toast('已订阅月度报告邮件')"><Icon name="bell" :size="13" /> 订阅</button>
        <button class="btn btn--primary" @click="toast('报表已导出为 PDF')">
          <Icon name="download" :size="13" /> 导出报告
        </button>
      </div>
    </header>

    <div class="report-grid stagger">
      <article v-for="report in reportCards" :key="report.name" class="card report" @click="openReport(report)">
        <span class="report-ico" :style="{ background: toneMap[report.tone][0], color: toneMap[report.tone][1] }">
          <Icon :name="report.icon" :size="16" />
        </span>
        <div style="flex: 1; min-width: 0">
          <div class="report-title">{{ report.name }}</div>
          <div class="report-desc">{{ report.desc }}</div>
        </div>
        <Icon name="right" :size="13" class="chev" />
      </article>
    </div>

    <div class="grid-2 mt-12">
      <PanelCard title="运营指标趋势" sub="近 24 小时 · 告警密度">
        <template #actions>
          <div class="chip-row">
            <button class="chip is-active">告警</button>
            <button class="chip" @click="toast('已切换为工单量视图')">工单</button>
            <button class="chip" @click="toast('已切换为巡检量视图')">巡检</button>
          </div>
        </template>

        <TrendChart :points="trendValues" :labels="trendLabels" name="告警" unit=" 条" :height="210" />
      </PanelCard>

      <PanelCard title="核心指标" sub="对比目标值">
        <div class="stack" style="gap: 10px">
          <div
            v-for="item in healthItems"
            :key="item.label"
            class="health-row"
            @click="openMetric(item.label, item.value)"
          >
            <RingProgress :value="item.value" :tone="item.tone" />
            <div>
              <div class="health-label">{{ item.label }}</div>
              <div class="health-value">{{ item.status }}</div>
            </div>
            <span class="pill pill--ok" style="margin-left: auto">达标</span>
          </div>

          <div class="health-row" @click="openMetric('工单一次解决率', 91)">
            <RingProgress :value="91" tone="var(--violet)" />
            <div>
              <div class="health-label">工单一次解决率</div>
              <div class="health-value">运行稳定</div>
            </div>
            <span class="pill pill--ok" style="margin-left: auto">达标</span>
          </div>

          <div class="health-row" @click="openMetric('巡检覆盖率', 99)">
            <RingProgress :value="99" tone="var(--brand)" />
            <div>
              <div class="health-label">巡检覆盖率</div>
              <div class="health-value">运行稳定</div>
            </div>
            <span class="pill pill--ok" style="margin-left: auto">达标</span>
          </div>
        </div>
      </PanelCard>
    </div>
  </div>
</template>

<style scoped>
.report-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.report {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px;
  cursor: pointer;
}

.report:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-2);
  border-color: var(--brand-line);
}

.report-ico {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  flex: none;
}

.report-title {
  font-size: 12.5px;
  font-weight: 650;
}

.report-desc {
  font-size: 11px;
  color: var(--ink-3);
  margin-top: 4px;
}
</style>
