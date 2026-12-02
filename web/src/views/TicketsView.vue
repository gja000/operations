<script setup>
import Icon from '@/components/Icon.vue'
import { ticketColumns } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

function openTicket(ticket, column) {
  openDetail({
    title: ticket.title,
    sub: `${ticket.id} · ${ticket.group}`,
    tags: [
      { text: column.name, tone: column.tone === 'gray' ? 'blue' : column.tone },
      { text: `${ticket.priority}优先级`, tone: ticket.priority === '高' ? 'danger' : 'blue', dot: false },
    ],
    fields: [
      ['工单编号', ticket.id],
      ['当前处理人', ticket.owner],
      ['所属分组', ticket.group],
      ['SLA 目标', ticket.priority === '高' ? '2 小时' : '1 个工作日'],
    ],
    note: '支持转派、协同处理与升级；关闭后自动进入满意度评价流程。',
    timeline: [
      { text: '工单创建', time: '今日 09:12' },
      { text: '按技能路由派单', time: '今日 09:13' },
      { text: column.name === '已完成' ? '处理完成，等待评价' : '工程师处理中', time: '今日 09:40' },
    ],
  })
}

function createTicket() {
  openDetail({
    title: '新建工单',
    sub: '选择服务目录 → 描述问题 → 自动路由',
    tags: [{ text: '草稿', tone: 'blue' }],
    fields: [
      ['服务目录', '自助报障 / 服务申请 / 变更申请'],
      ['影响范围', '个人 / 团队 / 业务线'],
      ['期望完成', '今日 18:00'],
    ],
    note: '演示交互：接入后端后可直接落库并触发审批流。',
  })
  toast('新建工单流程已打开')
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 工单 · 派单 · SLA</div>
        <h1 class="page-title">工单中心</h1>
        <p class="page-sub">统一工单池 · 按技能路由 · SLA 达成 96.8%</p>
      </div>
      <div class="page-actions">
        <button class="btn" @click="toast('已切换为列表视图')"><Icon name="list" :size="13" /> 列表</button>
        <button class="btn btn--primary" @click="createTicket"><Icon name="plus" :size="13" /> 新建工单</button>
      </div>
    </header>

    <div class="kpi-grid">
      <article class="card kpi">
        <div class="kpi-top">待受理<span class="kpi-ico"><Icon name="ticket" :size="15" /></span></div>
        <div class="kpi-value">2</div>
        <div class="kpi-foot"><span class="delta is-flat">+1</span> 较昨日</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">处理中<span class="kpi-ico is-violet"><Icon name="flow" :size="15" /></span></div>
        <div class="kpi-value">3</div>
        <div class="kpi-foot">超时预警 0 条</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">待确认<span class="kpi-ico is-ok"><Icon name="check" :size="15" /></span></div>
        <div class="kpi-value">2</div>
        <div class="kpi-foot">等待用户确认</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">本月已完成<span class="kpi-ico"><Icon name="spark" :size="15" /></span></div>
        <div class="kpi-value">128</div>
        <div class="kpi-foot">平均 4.6 小时</div>
      </article>
    </div>

    <div class="kanban">
      <section v-for="column in ticketColumns" :key="column.name" class="card kanban-col">
        <div class="kanban-head">
          <span class="kanban-dot" :class="`dot--${column.tone}`" />
          <strong style="font-size: 12.5px">{{ column.name }}</strong>
          <span class="pill" style="margin-left: auto">{{ column.items.length }}</span>
        </div>
        <div class="kanban-body">
          <article
            v-for="ticket in column.items"
            :key="ticket.id"
            class="kanban-card"
            @click="openTicket(ticket, column)"
          >
            <div class="kanban-title">{{ ticket.title }}</div>
            <div class="kanban-meta">
              <span class="t-mono">{{ ticket.id }}</span>
              <span>{{ ticket.group }}</span>
            </div>
            <div class="kanban-foot">
              <span class="pill" :class="ticket.priority === '高' ? 'pill--danger' : ticket.priority === '中' ? 'pill--warn' : ''">
                {{ ticket.priority }}
              </span>
              <span class="muted" style="font-size: 10.5px">{{ ticket.owner }}</span>
            </div>
          </article>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.kanban {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  align-items: start;
}

.kanban-col {
  padding: 12px;
  background: linear-gradient(180deg, #fbfdff, #f7fafe);
}

.kanban-head {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 0 2px 10px;
}

.kanban-dot {
  width: 7px;
  height: 7px;
  border-radius: 99px;
  background: var(--ink-4);
}

.dot--blue {
  background: var(--brand);
}
.dot--ok {
  background: var(--ok);
}
.dot--warn {
  background: var(--warn);
}
.dot--gray {
  background: var(--ink-4);
}

.kanban-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.kanban-card {
  padding: 11px 12px;
  border-radius: 10px;
  background: #fff;
  border: 1px solid var(--line);
  box-shadow: var(--shadow-1);
  cursor: pointer;
  transition: all 0.18s ease;
}

.kanban-card:hover {
  transform: translateY(-2px);
  border-color: var(--brand-line);
  box-shadow: var(--shadow-2);
}

.kanban-title {
  font-size: 12.5px;
  font-weight: 600;
  line-height: 1.4;
}

.kanban-meta {
  display: flex;
  gap: 8px;
  font-size: 10.5px;
  color: var(--ink-3);
  margin-top: 6px;
}

.kanban-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 9px;
  padding-top: 9px;
  border-top: 1px dashed var(--line);
}

@media (max-width: 1280px) {
  .kanban {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
