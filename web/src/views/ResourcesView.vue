<script setup>
import { computed, ref } from 'vue'
import Icon from '@/components/Icon.vue'
import PanelCard from '@/components/PanelCard.vue'
import { resourceTabs, resourceRows } from '@/data/mock'
import { openDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

const tab = ref('全部资源')
const keyword = ref('')

const rows = computed(() =>
  resourceRows.filter((row) => {
    const matchTab = tab.value === '全部资源' || row.type === tab.value
    const matchKey = !keyword.value || (row.name + row.zone + row.owner).includes(keyword.value)
    return matchTab && matchKey
  })
)

function openRow(row) {
  openDetail({
    title: row.name,
    sub: `${row.type} · ${row.spec}`,
    tags: [
      { text: row.status, tone: row.tone },
      { text: `使用率 ${row.usage}`, tone: 'blue', dot: false },
    ],
    fields: [
      ['规格', row.spec],
      ['归属机房', row.zone],
      ['责任人', row.owner],
      ['关联告警', row.status === '告警中' ? '2 条' : '0 条'],
      ['纳管方式', 'CMDB 自动同步'],
    ],
    note: '资源详情可下钻到监控曲线、变更记录与关联工单。',
  })
}

function createResource() {
  openDetail({
    title: '纳管新资源',
    sub: '选择类型 → 填写规格 → 关联业务',
    tags: [{ text: '流程预览', tone: 'blue' }],
    fields: [
      ['资源类型', '主机 / 数据库 / 中间件 / 网络设备 / 应用'],
      ['同步方式', '自动发现 / 手工登记'],
      ['默认责任人', '当前登录人'],
    ],
    note: '纳管成功后将自动下发采集配置并纳入默认巡检计划。',
  })
}
</script>

<template>
  <div class="page stagger">
    <header class="page-head">
      <div>
        <div class="page-eyebrow">ZMONIT · 资源 · 纳管 · 拓扑</div>
        <h1 class="page-title">资源管理</h1>
        <p class="page-sub">6,986 个资源统一纳管 · 与 CMDB、监控、告警打通</p>
      </div>
      <div class="page-actions">
        <button class="btn" @click="toast('已触发自动发现扫描')"><Icon name="scan" :size="13" /> 自动发现</button>
        <button class="btn btn--primary" @click="createResource"><Icon name="plus" :size="13" /> 纳管资源</button>
      </div>
    </header>

    <div class="kpi-grid">
      <article class="card kpi">
        <div class="kpi-top">资源总数<span class="kpi-ico"><Icon name="server" :size="15" /></span></div>
        <div class="kpi-value">6,986</div>
        <div class="kpi-foot">较上月 <span class="delta">+126</span></div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">健康资源<span class="kpi-ico is-ok"><Icon name="check" :size="15" /></span></div>
        <div class="kpi-value">6,935</div>
        <div class="kpi-foot">健康率 99.3%</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">告警资源<span class="kpi-ico is-danger"><Icon name="bell" :size="15" /></span></div>
        <div class="kpi-value">44</div>
        <div class="kpi-foot">已派单 31 条</div>
      </article>
      <article class="card kpi">
        <div class="kpi-top">待纳管<span class="kpi-ico is-violet"><Icon name="scan" :size="15" /></span></div>
        <div class="kpi-value">7</div>
        <div class="kpi-foot">自动发现结果</div>
      </article>
    </div>

    <PanelCard title="资源清单" :sub="`共 ${rows.length} 条`">
      <template #actions>
        <div class="chip-row">
          <button
            v-for="item in resourceTabs"
            :key="item"
            class="chip"
            :class="{ 'is-active': tab === item }"
            @click="tab = item"
          >
            {{ item }}
          </button>
        </div>
        <input
          v-model="keyword"
          placeholder="搜索名称 / 机房 / 责任人"
          style="height: 28px; padding: 0 10px; border-radius: 8px; border: 1px solid var(--line); background: var(--surface-2); outline: none; width: 180px"
        />
      </template>

      <table class="table">
        <thead>
          <tr>
            <th>资源名称</th>
            <th style="width: 90px">类型</th>
            <th style="width: 190px">规格</th>
            <th style="width: 140px">机房</th>
            <th style="width: 80px">责任人</th>
            <th style="width: 130px">使用率</th>
            <th style="width: 90px">状态</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.name" @click="openRow(row)">
            <td class="t-strong">{{ row.name }}</td>
            <td>{{ row.type }}</td>
            <td class="muted">{{ row.spec }}</td>
            <td class="muted">{{ row.zone }}</td>
            <td>{{ row.owner }}</td>
            <td>
              <div style="display: flex; align-items: center; gap: 8px">
                <div style="flex: 1; height: 4px; border-radius: 99px; background: #e9eff8; overflow: hidden">
                  <i
                    :style="{
                      display: 'block',
                      height: '100%',
                      width: row.usage,
                      background: parseInt(row.usage) > 85 ? 'var(--warn)' : 'var(--brand)',
                    }"
                  />
                </div>
                <span class="t-mono" style="font-size: 11px">{{ row.usage }}</span>
              </div>
            </td>
            <td><span class="pill" :class="`pill--${row.tone}`"><i />{{ row.status }}</span></td>
          </tr>
          <tr v-if="!rows.length">
            <td colspan="7" style="text-align: center; color: var(--ink-3); padding: 26px">没有匹配的资源</td>
          </tr>
        </tbody>
      </table>
    </PanelCard>
  </div>
</template>
