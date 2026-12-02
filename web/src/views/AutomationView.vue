<script setup>
import Icon from '@/components/Icon.vue'
import PanelCard from '@/components/PanelCard.vue'
import { playbooks, automationRuns, trendLabels, trendValues } from '@/data/mock'
import TrendChart from '@/components/TrendChart.vue'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

const toneMap = {
  blue: ['var(--brand-soft)', 'var(--brand)'],
  violet: ['var(--violet-soft)', 'var(--violet)'],
  ok: ['var(--ok-soft)', 'var(--ok)'],
  warn: ['var(--warn-soft)', 'var(--warn)'],
}

function openPlaybook(book) {
  openDetail({
    title: book.name,
    sub: book.desc,
    tags: [
      { text: `累计执行 ${book.runs} 次`, tone: 'blue', dot: false },
      { text: `成功率 ${book.success}`, tone: 'ok', dot: false },
    ],
    fields: [
      ['剧本类型', '标准剧本'],
      ['执行范围', '按标签选择目标主机'],
      ['失败策略', '自动回滚 + 告警通知'],
      ['审批', '高风险步骤需二次确认'],
    ],
    note: '剧本支持参数化与灰度分批执行，执行日志可回溯。',
  })
}

function runNow(book) {
  toast(`已下发执行：${book.name}`)
}

function openRun(run) {
  openDetail({
    title: run.name,
    sub: `${run.target} · ${run.time}`,
    tags: [{ text: run.status, tone: run.tone }],
    fields: [
      ['目标范围', run.target],
      ['耗时', run.cost],
      ['执行人', '陈曦'],
      ['日志', '已归档 128 行'],
    ],
    note: '执行记录包含每台目标机的返回码与输出摘要。',
  })
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 自动化 · 剧本 · 编排</div>
        <h1 class="page-title">自动化运维</h1>
        <p class="page-sub">剧本化处置 · 灰度执行 · 失败自动回滚</p>
      </div>
      <div class="page-actions">
        <button class="btn" @click="toast('剧本市场已打开')"><Icon name="book" :size="13" /> 剧本市场</button>
        <button class="btn btn--primary" @click="toast('新建剧本流程已打开')">
          <Icon name="plus" :size="13" /> 新建剧本
        </button>
      </div>
    </header>

    <div class="kpi-grid">
      <article class="card kpi">
        <div class="kpi-top">今日执行<span class="kpi-ico"><Icon name="zap" :size="15" /></span></div>
        <div class="kpi-value">126</div>
        <div class="kpi-foot">失败 1 次</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">成功率<span class="kpi-ico is-ok"><Icon name="check" :size="15" /></span></div>
        <div class="kpi-value">99.2 <small>%</small></div>
        <div class="kpi-foot"><span class="delta">+0.4%</span> 较上周</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">节省工时<span class="kpi-ico is-violet"><Icon name="clock" :size="15" /></span></div>
        <div class="kpi-value">38.6 <small>小时</small></div>
        <div class="kpi-foot">本月累计</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">剧本数<span class="kpi-ico is-danger"><Icon name="book" :size="15" /></span></div>
        <div class="kpi-value">24</div>
        <div class="kpi-foot">高风险 3 个</div>
      </article>
    </div>

    <div class="play-grid stagger">
      <article v-for="book in playbooks" :key="book.name" class="card play" @click="openPlaybook(book)">
        <div class="play-top">
          <span class="play-ico" :style="{ background: toneMap[book.tone][0], color: toneMap[book.tone][1] }">
            <Icon :name="book.icon" :size="16" />
          </span>
          <span class="pill">{{ book.runs }} 次</span>
        </div>
        <div class="play-title">{{ book.name }}</div>
        <div class="play-desc">{{ book.desc }}</div>
        <div class="play-foot">
          <span class="muted" style="font-size: 10.5px">成功率 {{ book.success }}</span>
          <button class="btn btn--sm" @click.stop="runNow(book)">
            <Icon name="play" :size="11" /> 执行
          </button>
        </div>
      </article>
    </div>

    <div class="grid-2 mt-12">
      <PanelCard title="执行记录" sub="最近 4 条">
        <template #actions>
          <span class="link" @click="toast('已打开执行历史全量视图')">全部记录 <Icon name="right" :size="11" /></span>
        </template>

        <table class="table">
          <thead>
            <tr>
              <th>剧本</th>
              <th style="width: 190px">目标</th>
              <th style="width: 90px">状态</th>
              <th style="width: 80px">耗时</th>
              <th style="width: 96px">时间</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="run in automationRuns" :key="run.name" @click="openRun(run)">
              <td class="t-strong">{{ run.name }}</td>
              <td class="muted">{{ run.target }}</td>
              <td><span class="pill" :class="`pill--${run.tone}`">{{ run.status }}</span></td>
              <td class="t-mono">{{ run.cost }}</td>
              <td class="muted nowrap">{{ run.time }}</td>
            </tr>
          </tbody>
        </table>
      </PanelCard>

      <PanelCard title="执行量趋势" sub="近 24 小时 · 分钟级">
        <TrendChart :points="trendValues" :labels="trendLabels" name="任务" unit=" 个" :height="196" />
      </PanelCard>
    </div>
  </div>
</template>

<style scoped>
.play-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.play {
  padding: 14px;
  cursor: pointer;
}

.play:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-2);
  border-color: var(--brand-line);
}

.play-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 11px;
}

.play-ico {
  width: 32px;
  height: 32px;
  border-radius: 10px;
  display: grid;
  place-items: center;
}

.play-title {
  font-size: 13px;
  font-weight: 650;
}

.play-desc {
  font-size: 11px;
  color: var(--ink-3);
  line-height: 1.6;
  margin-top: 6px;
  min-height: 36px;
}

.play-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
}

@media (max-width: 1280px) {
  .play-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
