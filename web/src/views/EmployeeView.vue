<script setup>
import { useRouter } from 'vue-router'
import Icon from '@/components/Icon.vue'
import StatCard from '@/components/StatCard.vue'
import PanelCard from '@/components/PanelCard.vue'
import { employeeKpis, selfServices, myTickets } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

const router = useRouter()

const toneMap = {
  blue: 'var(--brand-soft)',
  violet: 'var(--violet-soft)',
  ok: 'var(--ok-soft)',
  warn: 'var(--warn-soft)',
}
const inkMap = {
  blue: 'var(--brand)',
  violet: 'var(--violet)',
  ok: 'var(--ok)',
  warn: 'var(--warn)',
}

function openService(service) {
  openDetail({
    title: service.title,
    sub: service.desc.replaceAll(' · ', ' / '),
    tags: [{ text: '可用', tone: 'ok' }],
    fields: [
      ['受理方式', service.title === '帮助中心' ? '自助浏览' : '自助提单'],
      ['平均响应', '12 分钟'],
      ['服务时间', '工作日 09:00 - 21:00'],
    ],
    note: '提交后将自动按技能路由到对应工程师，处理进度可在「我的工单」中查看。',
  })
}

function openTicket(ticket) {
  openDetail({
    title: ticket.title,
    sub: `${ticket.group} · 处理人 ${ticket.owner}`,
    tags: [{ text: ticket.status, tone: ticket.tone === 'gray' ? 'blue' : ticket.tone }],
    fields: [
      ['工单分组', ticket.group],
      ['当前处理人', ticket.owner],
      ['SLA 剩余', ticket.status === '审核中' ? '4 小时 12 分' : '1 天 06 小时'],
    ],
    timeline: [
      { text: '提交申请', time: '今日 09:12' },
      { text: '已分配处理人', time: '今日 09:26' },
      { text: '工程师已受理', time: '今日 10:04' },
    ],
  })
}

function createService() {
  openDetail({
    title: '提交新服务申请',
    sub: '选择服务目录 → 填写需求 → 提交审批',
    tags: [{ text: '流程预览', tone: 'blue' }],
    fields: [
      ['可选目录', '自助报障 / 服务申请 / 账号权限 / 软件安装'],
      ['审批链路', '直属主管 → IT 服务台'],
      ['预计完成', '1 个工作日'],
    ],
    note: '此处为前端演示交互，后续接入 go-zero 工单接口后即可真实落单。',
  })
  toast('已打开服务申请流程')
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 服务 · 单据 · 履约 · 评价</div>
        <h1 class="page-title">员工自助工作台</h1>
      </div>
      <div class="page-actions">
        <button class="btn btn--primary" @click="createService">
          <Icon name="plus" :size="13" /> 提交新服务
        </button>
      </div>
    </header>

    <div class="kpi-grid">
      <StatCard v-for="kpi in employeeKpis" :key="kpi.label" v-bind="kpi" />
    </div>

    <div class="grid-2">
      <PanelCard title="常用服务" sub="按使用频率排序，点击即可发起">
        <template #actions>
          <span class="link" @click="router.push('/tickets')">服务目录 <Icon name="right" :size="11" /></span>
        </template>

        <div class="service-grid">
          <div
            v-for="service in selfServices"
            :key="service.title"
            class="service-tile"
            @click="openService(service)"
          >
            <span class="service-ico" :style="{ background: toneMap[service.tone], color: inkMap[service.tone] }">
              <Icon :name="service.icon" :size="16" />
            </span>
            <div class="service-title">{{ service.title }}</div>
            <div class="service-desc">{{ service.desc }}</div>
          </div>
        </div>
      </PanelCard>

      <PanelCard title="我的工单进度" sub="最近 3 条">
        <template #actions>
          <span class="link" @click="router.push('/tickets')">全部工单 <Icon name="right" :size="11" /></span>
        </template>

        <div class="row-list">
          <div v-for="ticket in myTickets" :key="ticket.title" class="row" @click="openTicket(ticket)">
            <div class="row-main">
              <div class="row-title">{{ ticket.title }}</div>
              <div class="row-meta">{{ ticket.group }} · 处理人 {{ ticket.owner }}</div>
            </div>
            <div class="row-side">
              <span class="pill" :class="ticket.tone === 'gray' ? '' : `pill--${ticket.tone}`">
                {{ ticket.status }}
              </span>
              <Icon name="right" :size="12" class="chev" />
            </div>
          </div>
        </div>
      </PanelCard>
    </div>
  </div>
</template>

<style scoped>
.service-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.service-tile {
  padding: 14px 12px;
  border-radius: var(--r);
  border: 1px solid var(--line);
  background: linear-gradient(180deg, #fbfdff, #f7fafe);
  cursor: pointer;
  transition: all 0.18s ease;
}

.service-tile:hover {
  border-color: var(--brand-line);
  background: #fff;
  transform: translateY(-3px);
  box-shadow: var(--shadow-2);
}

.service-ico {
  width: 30px;
  height: 30px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  margin-bottom: 10px;
}

.service-title {
  font-size: 12.5px;
  font-weight: 650;
}

.service-desc {
  font-size: 10.5px;
  color: var(--ink-3);
  margin-top: 5px;
  line-height: 1.5;
}

@media (max-width: 1280px) {
  .service-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
