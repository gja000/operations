<script setup>
import { computed, ref } from 'vue'
import Icon from '@/components/Icon.vue'
import PanelCard from '@/components/PanelCard.vue'
import { alertRows } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

const level = ref('全部')
const status = ref('全部')
const levels = ['全部', 'P1', 'P2', 'P3', 'P4']
const statuses = ['全部', '待确认', '处理中', '已确认', '已恢复']

const rows = computed(() =>
  alertRows.filter(
    (row) =>
      (level.value === '全部' || row.level === level.value) &&
      (status.value === '全部' || row.status === status.value)
  )
)

function levelTone(value) {
  return value === 'P1' ? 'danger' : value === 'P2' ? 'warn' : value === 'P3' ? 'violet' : 'blue'
}

function openRow(row) {
  openDetail({
    title: row.title,
    sub: `${row.id} · ${row.obj}`,
    tags: [
      { text: `${row.level} 级`, tone: levelTone(row.level) },
      { text: row.status, tone: row.tone === 'gray' ? 'blue' : row.tone },
    ],
    fields: [
      ['告警对象', row.obj],
      ['来源', row.source],
      ['首次发生', row.time.replace('前', '前 · 今日')],
      ['负责人', row.owner],
      ['收敛情况', '已合并 4 条同类事件'],
    ],
    note: '告警详情支持查看指标曲线、关联变更与相似历史告警。',
    timeline: [
      { text: '告警触发并完成分级', time: '今日 09:41' },
      { text: '降噪规则命中（合并 4 条）', time: '今日 09:41' },
      { text: row.status === '已恢复' ? '指标回落到基线，自动恢复' : '已派单至值班工程师', time: '今日 09:43' },
    ],
  })
}

function batchConfirm() {
  toast(`已批量确认 ${rows.value.length} 条告警`)
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 告警 · 分级 · 收敛</div>
        <h1 class="page-title">告警中心</h1>
        <p class="page-sub">P0-P4 分级 · 收敛率 68.4% · 支持静默、聚合与自动派单</p>
      </div>
      <div class="page-actions">
        <button class="btn" @click="batchConfirm"><Icon name="check" :size="13" /> 批量确认</button>
        <button class="btn btn--primary" @click="toast('已导出告警清单 CSV')">
          <Icon name="download" :size="13" /> 导出
        </button>
      </div>
    </header>

    <div class="kpi-grid" style="grid-template-columns: repeat(4, minmax(0, 1fr))">
      <article class="card kpi" @click="level = 'P1'">
        <div class="kpi-top">P1 严重<span class="kpi-ico is-danger"><Icon name="bell" :size="15" /></span></div>
        <div class="kpi-value" style="color: var(--danger)">2</div>
        <div class="kpi-foot">需 15 分钟内响应</div>
      </article>
      <article class="card kpi" @click="level = 'P2'">
        <div class="kpi-top">P2 重要<span class="kpi-ico is-violet"><Icon name="bell" :size="15" /></span></div>
        <div class="kpi-value">5</div>
        <div class="kpi-foot">SLA 1 小时</div>
      </article>
      <article class="card kpi" @click="level = '全部'; status = '处理中'">
        <div class="kpi-top">处理中<span class="kpi-ico is-ok"><Icon name="flow" :size="15" /></span></div>
        <div class="kpi-value">7</div>
        <div class="kpi-foot">平均处理 26 分钟</div>
      </article>
      <article class="card kpi" @click="status = '已恢复'">
        <div class="kpi-top">今日已恢复<span class="kpi-ico"><Icon name="check" :size="15" /></span></div>
        <div class="kpi-value">24</div>
        <div class="kpi-foot">自动恢复占比 62%</div>
      </article>
    </div>

    <PanelCard title="告警列表" :sub="`共 ${rows.length} 条`">
      <template #actions>
        <span class="link" @click="toast('已打开告警降噪规则配置')"><Icon name="filter" :size="11" /> 降噪规则</span>
      </template>

      <div class="filter-bar">
        <span class="filter-label">级别</span>
        <div class="chip-row">
          <button
            v-for="item in levels"
            :key="item"
            class="chip"
            :class="{ 'is-active': level === item }"
            @click="level = item"
          >
            {{ item }}
          </button>
        </div>
        <span class="filter-sep" />
        <span class="filter-label">状态</span>
        <div class="chip-row">
          <button
            v-for="item in statuses"
            :key="item"
            class="chip"
            :class="{ 'is-active': status === item }"
            @click="status = item"
          >
            {{ item }}
          </button>
        </div>
      </div>

      <table class="table">
        <thead>
          <tr>
            <th style="width: 96px">级别</th>
            <th>告警内容</th>
            <th style="width: 160px">对象</th>
            <th style="width: 110px">来源</th>
            <th style="width: 90px">负责人</th>
            <th style="width: 96px">状态</th>
            <th style="width: 90px">时间</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.id" @click="openRow(row)">
            <td><span class="pill" :class="`pill--${levelTone(row.level)}`">{{ row.level }}</span></td>
            <td class="t-strong">{{ row.title }}</td>
            <td class="t-mono">{{ row.obj }}</td>
            <td>{{ row.source }}</td>
            <td>{{ row.owner }}</td>
            <td><span class="pill" :class="row.tone === 'gray' ? '' : `pill--${row.tone}`"><i />{{ row.status }}</span></td>
            <td class="muted nowrap">{{ row.time }}</td>
          </tr>
          <tr v-if="!rows.length">
            <td colspan="7" style="text-align: center; color: var(--ink-3); padding: 26px">当前筛选条件下没有告警</td>
          </tr>
        </tbody>
      </table>
    </PanelCard>
  </div>
</template>
