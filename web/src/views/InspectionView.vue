<script setup>
import Icon from '@/components/Icon.vue'
import PanelCard from '@/components/PanelCard.vue'
import { inspectionPlans, inspectionRecords } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

function openPlan(plan) {
  openDetail({
    title: plan.name,
    sub: plan.scope,
    tags: [
      { text: plan.status, tone: plan.tone },
      { text: plan.cron, tone: 'blue', dot: false },
    ],
    fields: [
      ['巡检范围', plan.scope],
      ['执行策略', plan.cron],
      ['最近执行', plan.last],
      ['异常转单', '开启'],
    ],
    note: '巡检结果会回写资产健康分，异常项可按规则自动创建工单。',
  })
}

function openRecord(record) {
  openDetail({
    title: record.name,
    sub: `${record.time} · 耗时 ${record.cost}`,
    tags: [{ text: record.result, tone: record.tone }],
    fields: [
      ['检查项', record.items],
      ['耗时', record.cost],
      ['执行方式', '自动化剧本'],
      ['报告', '已生成 PDF'],
    ],
    note: '点击可查看逐项检查明细与截图证据。',
  })
}

function generateSummary() {
  toast('已生成今日巡检总结：42 次 / 通过 92.8%')
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 巡检 · 剧本 · 报告</div>
        <h1 class="page-title">巡检中心</h1>
        <p class="page-sub">例行巡检自动化率 86.5% · 异常自动转单 · 报告自动归档</p>
      </div>
      <div class="page-actions">
        <button class="btn" @click="generateSummary"><Icon name="spark" :size="13" /> 一键生成总结</button>
        <button class="btn btn--primary" @click="toast('新建巡检计划流程已打开')">
          <Icon name="plus" :size="13" /> 新建计划
        </button>
      </div>
    </header>

    <div class="kpi-grid">
      <article class="card kpi">
        <div class="kpi-top">今日巡检<span class="kpi-ico"><Icon name="clipboard" :size="15" /></span></div>
        <div class="kpi-value">42 <small>次</small></div>
        <div class="kpi-foot">自动执行 36 次</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">通过率<span class="kpi-ico is-ok"><Icon name="check" :size="15" /></span></div>
        <div class="kpi-value">92.8 <small>%</small></div>
        <div class="kpi-foot"><span class="delta">+1.6%</span> 较上周</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">异常项<span class="kpi-ico is-violet"><Icon name="bell" :size="15" /></span></div>
        <div class="kpi-value">3</div>
        <div class="kpi-foot">已转工单 2 条</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">平均耗时<span class="kpi-ico is-danger"><Icon name="clock" :size="15" /></span></div>
        <div class="kpi-value">4.2 <small>分钟</small></div>
        <div class="kpi-foot">覆盖率 99.4%</div>
      </article>
    </div>

    <div class="grid-2">
      <PanelCard title="巡检计划" sub="4 个计划 · 3 个启用">
        <template #actions>
          <span class="link" @click="toast('已打开计划模板库')">模板库 <Icon name="right" :size="11" /></span>
        </template>

        <table class="table">
          <thead>
            <tr>
              <th>计划名称</th>
              <th style="width: 190px">巡检范围</th>
              <th style="width: 110px">周期</th>
              <th style="width: 80px">状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="plan in inspectionPlans" :key="plan.name" @click="openPlan(plan)">
              <td class="t-strong">{{ plan.name }}</td>
              <td class="muted">{{ plan.scope }}</td>
              <td class="t-mono">{{ plan.cron }}</td>
              <td><span class="pill" :class="`pill--${plan.tone}`">{{ plan.status }}</span></td>
            </tr>
          </tbody>
        </table>
      </PanelCard>

      <PanelCard title="执行记录" sub="最近 4 次">
        <template #actions>
          <span class="link" @click="toast('已导出巡检报告')"><Icon name="download" :size="11" /> 导出</span>
        </template>

        <div class="row-list">
          <div v-for="record in inspectionRecords" :key="record.name + record.time" class="row" @click="openRecord(record)">
            <div class="row-main">
              <div class="row-title">{{ record.name }}</div>
              <div class="row-meta">{{ record.time }} · 检查项 {{ record.items }}</div>
            </div>
            <div class="row-side">
              <span class="muted t-mono">{{ record.cost }}</span>
              <span class="pill" :class="`pill--${record.tone}`">{{ record.result }}</span>
            </div>
          </div>
        </div>
      </PanelCard>
    </div>
  </div>
</template>
