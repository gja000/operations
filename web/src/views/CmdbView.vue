<script setup>
import Icon from '@/components/Icon.vue'
import PanelCard from '@/components/PanelCard.vue'
import { cmdbGroups, cmdbAssets } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

const toneMap = {
  blue: ['var(--brand-soft)', 'var(--brand)'],
  violet: ['var(--violet-soft)', 'var(--violet)'],
  ok: ['var(--ok-soft)', 'var(--ok)'],
  warn: ['var(--warn-soft)', 'var(--warn)'],
}

const relations = [
  { label: '交易核心服务', type: '业务应用', tone: 'blue' },
  { label: 'trade-app-01', type: '主机', tone: 'violet' },
  { label: 'db-prod-oracle-02', type: '数据库', tone: 'ok' },
  { label: 'switch-core-07', type: '网络设备', tone: 'warn' },
]

function openGroup(group) {
  openDetail({
    title: `资产分组 · ${group.label}`,
    sub: `共 ${group.count} 个配置项`,
    tags: [{ text: 'CMDB 已纳管', tone: 'ok' }],
    fields: [
      ['分组类型', group.label],
      ['配置项数量', String(group.count)],
      ['属性模板', '标准属性 + 自定义属性 8 项'],
      ['同步方式', '自动发现 / 手工登记'],
    ],
    note: '分组内资产支持关系视图、变更历史与健康分查看。',
  })
}

function openAsset(asset) {
  openDetail({
    title: asset.name,
    sub: `${asset.id} · ${asset.type}`,
    tags: [
      { text: asset.status, tone: asset.tone },
      { text: `${asset.level} 级资产`, tone: 'blue', dot: false },
    ],
    fields: [
      ['归属机房', asset.zone],
      ['责任人', asset.owner],
      ['上游依赖', asset.type === '主机' ? '交易核心服务' : '—'],
      ['关联告警', asset.status === '告警中' ? '2 条' : '0 条'],
    ],
    note: '配置项与告警、工单、变更自动关联，支持影响面追溯。',
  })
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · CMDB · 关系 · 追溯</div>
        <h1 class="page-title">资产 CMDB</h1>
        <p class="page-sub">6,986 个配置项 · 关系覆盖 97.1% · 与告警工单自动关联</p>
      </div>
      <div class="page-actions">
        <button class="btn" @click="toast('已触发自动发现任务')"><Icon name="scan" :size="13" /> 自动发现</button>
        <button class="btn btn--primary" @click="toast('新建配置项流程已打开')">
          <Icon name="plus" :size="13" /> 新建配置项
        </button>
      </div>
    </header>

    <div class="kpi-grid">
      <article v-for="group in cmdbGroups" :key="group.label" class="card kpi" @click="openGroup(group)">
        <div class="kpi-top">
          {{ group.label }}
          <span class="kpi-ico" :style="{ background: toneMap[group.tone][0], color: toneMap[group.tone][1] }">
            <Icon :name="group.icon" :size="15" />
          </span>
        </div>
        <div class="kpi-value">{{ group.count }}</div>
        <div class="kpi-foot">已纳管配置项</div>
      </article>
    </div>

    <div class="grid-2">
      <PanelCard title="资产清单" sub="按健康度排序" flush>
        <template #actions>
          <span class="link" @click="toast('已打开高级检索')"><Icon name="filter" :size="11" /> 高级检索</span>
        </template>

        <table class="table">
          <thead>
            <tr>
              <th>名称</th>
              <th style="width: 96px">类型</th>
              <th style="width: 130px">机房</th>
              <th style="width: 80px">责任人</th>
              <th style="width: 90px">状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="asset in cmdbAssets" :key="asset.id" @click="openAsset(asset)">
              <td class="t-strong">{{ asset.name }}</td>
              <td>{{ asset.type }}</td>
              <td class="muted">{{ asset.zone }}</td>
              <td>{{ asset.owner }}</td>
              <td><span class="pill" :class="`pill--${asset.tone}`"><i />{{ asset.status }}</span></td>
            </tr>
          </tbody>
        </table>
      </PanelCard>

      <PanelCard title="关系视图" sub="交易核心服务的依赖链路">
        <template #actions>
          <span class="link" @click="toast('已切换为拓扑大图')">拓扑大图 <Icon name="right" :size="11" /></span>
        </template>

        <div class="rel">
          <div v-for="(node, index) in relations" :key="node.label" class="rel-row">
            <span
              class="rel-node"
              :style="{ background: toneMap[node.tone][0], color: toneMap[node.tone][1] }"
              @click="openAsset({ name: node.label, id: node.type, type: node.type, zone: '上海核心机房', owner: '陈曦', status: '运行中', tone: 'ok', level: 'A' })"
            >
              <Icon :name="index === 0 ? 'grid' : index === 1 ? 'server' : index === 2 ? 'database' : 'wifi'" :size="13" />
              {{ node.label }}
            </span>
            <span class="rel-type">{{ node.type }}</span>
            <span v-if="index < relations.length - 1" class="rel-line" />
          </div>
        </div>

        <p class="muted" style="font-size: 11px; margin: 14px 0 0; line-height: 1.6">
          共 4 层依赖关系，1 个下游影响面为「订单服务」，可在告警详情中直接查看影响范围。
        </p>
      </PanelCard>
    </div>
  </div>
</template>

<style scoped>
.rel {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 22px;
  padding: 6px 0 0;
}

.rel-row {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
}

.rel-node {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 7px 12px;
  border-radius: 9px;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  border: 1px solid rgba(0, 0, 0, 0.04);
  transition: transform 0.16s ease, box-shadow 0.16s ease;
}

.rel-node:hover {
  transform: translateX(3px);
  box-shadow: var(--shadow-1);
}

.rel-type {
  font-size: 10.5px;
  color: var(--ink-3);
}

.rel-line {
  flex: 1;
  height: 1px;
  background-image: linear-gradient(90deg, var(--line-2) 0 5px, transparent 5px 10px);
  background-size: 10px 1px;
}

.rel-row:not(:last-child)::after {
  content: "";
  position: absolute;
  left: 22px;
  top: 34px;
  width: 1px;
  height: 22px;
  background: var(--line-2);
}
</style>
