<script setup>
import Icon from '@/components/Icon.vue'
import StatCard from '@/components/StatCard.vue'
import PanelCard from '@/components/PanelCard.vue'
import { agentKpis, probes, taskQueue } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

function openProbe(probe) {
  openDetail({
    title: probe.id,
    sub: probe.zone,
    tags: [{ text: probe.status, tone: probe.tone }],
    fields: [
      ['心跳', probe.beat],
      ['Agent 版本', 'zmonit-agent 2.8.4'],
      ['采集配置', '基础指标 / 进程 / 日志 / 网络'],
      ['资源占用', 'CPU 0.8% · 内存 42MB'],
      ['所属分组', '默认资源池'],
    ],
    note: '执行端按 15s 上报心跳与指标，升级期间会短暂进入「升级中」状态且不参与调度。',
    timeline: [
      { text: '心跳正常，配置已同步', time: probe.beat + '前' },
      { text: '采集配置下发成功', time: '今日 08:40' },
    ],
  })
}

function openTask(task) {
  openDetail({
    title: task.title,
    sub: task.progress,
    tags: [{ text: task.status, tone: task.tone }],
    fields: [
      ['任务类型', task.title.split(' · ')[0]],
      ['调度范围', task.progress],
      ['并发度', '16'],
      ['失败重试', '2 次'],
    ],
    note: '任务队列由调度中心统一编排，支持暂停、重试与灰度发布。',
    timeline: [
      { text: '任务已下发到执行端', time: '3 分钟前' },
      { text: '首批执行端回包成功', time: '2 分钟前' },
    ],
  })
}

function registerProbe() {
  openDetail({
    title: '注册新探针',
    sub: '生成安装命令 → 在目标主机执行 → 自动纳管',
    tags: [{ text: '一键接入', tone: 'blue' }],
    fields: [
      ['安装方式', 'Linux / Windows 脚本'],
      ['所需权限', 'root / Administrator'],
      ['纳管方式', '按标签自动加入资源池'],
    ],
    note: '注册完成后探针将出现在「探针运行状态」列表，并按默认策略开始采集。',
  })
  toast('安装命令已生成，请到目标主机执行')
}

function togglePause() {
  toast('任务队列已暂停调度，可随时恢复')
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 采集 · 上报 · 执行 · 数据</div>
        <h1 class="page-title">采集执行端工作台</h1>
      </div>
      <div class="page-actions">
        <button class="btn" @click="togglePause"><Icon name="pause" :size="13" /> 暂停调度</button>
        <button class="btn btn--primary" @click="registerProbe">
          <Icon name="plus" :size="13" /> 注册新探针
        </button>
      </div>
    </header>

    <div class="kpi-grid">
      <StatCard v-for="kpi in agentKpis" :key="kpi.label" v-bind="kpi" />
    </div>

    <div class="grid-2">
      <PanelCard title="探针运行状态" sub="按机房分组 · 4 / 2,846 抽样展示">
        <template #actions>
          <span class="link" @click="toast('已刷新最新心跳数据')">
            <Icon name="refresh" :size="11" /> 刷新
          </span>
        </template>

        <div class="row-list">
          <div v-for="probe in probes" :key="probe.id" class="row" @click="openProbe(probe)">
            <span class="probe-ico"><Icon name="cpu" :size="14" /></span>
            <div class="row-main" style="flex: 1.4">
              <div class="row-title t-mono" style="color: var(--ink)">{{ probe.id }}</div>
            </div>
            <div class="row-main probe-zone">{{ probe.zone }}</div>
            <div class="row-side">
              <span class="pill" :class="`pill--${probe.tone}`"><i />{{ probe.status }}</span>
              <span class="muted" style="font-size: 11px; min-width: 52px; text-align: right">{{ probe.beat }}</span>
              <Icon name="right" :size="12" class="chev" />
            </div>
          </div>
        </div>
      </PanelCard>

      <PanelCard title="实时任务队列" sub="调度中心 · 3 个进行中">
        <template #actions>
          <span class="link" @click="toast('已打开任务队列全量视图')">全部任务 <Icon name="right" :size="11" /></span>
        </template>

        <div class="stack" style="gap: 10px">
          <div v-for="task in taskQueue" :key="task.title" class="task" @click="openTask(task)">
            <div class="row-between">
              <div class="task-title">{{ task.title }}</div>
              <span class="pill" :class="task.tone === 'gray' ? '' : `pill--${task.tone}`">{{ task.status }}</span>
            </div>
            <div class="task-bar"><i :style="{ width: task.percent + '%' }" :class="`bar--${task.tone}`" /></div>
            <div class="task-meta">{{ task.progress }}</div>
          </div>
        </div>
      </PanelCard>
    </div>
  </div>
</template>

<style scoped>
.probe-ico {
  width: 26px;
  height: 26px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  background: var(--brand-soft);
  color: var(--brand);
  flex: none;
}

.probe-zone {
  font-size: 11.5px;
  color: var(--ink-3);
}

.task {
  padding: 11px 12px;
  border-radius: var(--r);
  border: 1px solid var(--line);
  background: var(--surface-2);
  cursor: pointer;
  transition: all 0.18s ease;
}

.task:hover {
  background: #fff;
  border-color: var(--brand-line);
  box-shadow: var(--shadow-1);
}

.task-title {
  font-size: 12px;
  font-weight: 600;
}

.task-bar {
  height: 4px;
  border-radius: 99px;
  background: #e4ebf7;
  margin: 9px 0 6px;
  overflow: hidden;
}

.task-bar i {
  display: block;
  height: 100%;
  border-radius: 99px;
  background: linear-gradient(90deg, #6ea8ff, var(--brand));
  transition: width 0.6s cubic-bezier(0.22, 1, 0.36, 1);
}

.task-bar .bar--ok {
  background: linear-gradient(90deg, #56d99a, var(--ok));
}

.task-bar .bar--gray {
  background: linear-gradient(90deg, #c4cede, #9aa8bd);
}

.task-meta {
  font-size: 10.5px;
  color: var(--ink-3);
  font-family: var(--font-num);
  letter-spacing: 0.02em;
}
</style>
