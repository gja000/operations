<script setup>
import Icon from '@/components/Icon.vue'
import PanelCard from '@/components/PanelCard.vue'
import { roles, auditLogs } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

function openRole(role) {
  openDetail({
    title: `角色 · ${role.name}`,
    sub: `${role.members} 名成员 · ${role.scope}`,
    tags: [{ text: role.permission, tone: role.tone }],
    fields: [
      ['数据范围', role.scope],
      ['成员数', String(role.members)],
      ['关键权限', '告警处置 / 工单派发 / 剧本执行'],
      ['MFA', '强制开启'],
    ],
    note: '角色支持细粒度到菜单与操作按钮级别的授权。',
  })
}

function openLog(log) {
  openDetail({
    title: log.action,
    sub: `${log.actor} · 今日 ${log.time}`,
    tags: [{ text: '已审计', tone: 'blue' }],
    fields: [
      ['操作人', log.actor],
      ['操作对象', log.target],
      ['来源 IP', log.ip],
      ['结果', '成功'],
    ],
    note: '审计日志保留 180 天，支持按人与对象检索。',
  })
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 权限 · 审计 · 合规</div>
        <h1 class="page-title">权限与审计</h1>
        <p class="page-sub">RBAC 授权 · 操作全量留痕 · 敏感操作二次确认</p>
      </div>
      <div class="page-actions">
        <button class="btn" @click="toast('审计日志已导出')"><Icon name="download" :size="13" /> 导出日志</button>
        <button class="btn btn--primary" @click="toast('新建角色流程已打开')">
          <Icon name="plus" :size="13" /> 新建角色
        </button>
      </div>
    </header>

    <div class="kpi-grid">
      <article class="card kpi">
        <div class="kpi-top">角色数<span class="kpi-ico"><Icon name="shield" :size="15" /></span></div>
        <div class="kpi-value">4</div>
        <div class="kpi-foot">含 1 个系统内置</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">授权用户<span class="kpi-ico is-violet"><Icon name="user2" :size="15" /></span></div>
        <div class="kpi-value">1,315</div>
        <div class="kpi-foot">MFA 覆盖 100%</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">敏感操作<span class="kpi-ico is-danger"><Icon name="lock" :size="15" /></span></div>
        <div class="kpi-value">12</div>
        <div class="kpi-foot">今日 · 全部已确认</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">审计留存<span class="kpi-ico is-ok"><Icon name="file" :size="15" /></span></div>
        <div class="kpi-value">180 <small>天</small></div>
        <div class="kpi-foot">符合内控要求</div>
      </article>
    </div>

    <div class="grid-2">
      <PanelCard title="角色与权限" sub="4 个角色">
        <table class="table">
          <thead>
            <tr>
              <th>角色</th>
              <th style="width: 80px">成员</th>
              <th style="width: 140px">数据范围</th>
              <th style="width: 110px">权限</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="role in roles" :key="role.name" @click="openRole(role)">
              <td class="t-strong">{{ role.name }}</td>
              <td class="t-num">{{ role.members }}</td>
              <td class="muted">{{ role.scope }}</td>
              <td><span class="pill" :class="`pill--${role.tone}`">{{ role.permission }}</span></td>
            </tr>
          </tbody>
        </table>
      </PanelCard>

      <PanelCard title="审计日志" sub="今日 · 最近 4 条">
        <template #actions>
          <span class="link" @click="toast('已打开全量审计日志')">全部日志 <Icon name="right" :size="11" /></span>
        </template>

        <div class="row-list">
          <div v-for="log in auditLogs" :key="log.actor + log.time" class="row" @click="openLog(log)">
            <div class="row-main">
              <div class="row-title">{{ log.action }}</div>
              <div class="row-meta">{{ log.actor }} · {{ log.target }} · {{ log.ip }}</div>
            </div>
            <span class="muted t-mono">{{ log.time }}</span>
          </div>
        </div>
      </PanelCard>
    </div>
  </div>
</template>
