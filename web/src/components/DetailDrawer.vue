<script setup>
import { watch, onBeforeUnmount } from 'vue'
import Icon from './Icon.vue'
import { useDetailState, closeDetail } from '@/composables/useDetail'
import { toast } from '@/composables/useToast'

const state = useDetailState()

function onKey(event) {
  if (event.key === 'Escape') closeDetail()
}

watch(
  () => state.open,
  (open) => {
    document.body.style.overflow = open ? 'hidden' : ''
    if (open) window.addEventListener('keydown', onKey)
    else window.removeEventListener('keydown', onKey)
  }
)

onBeforeUnmount(() => {
  document.body.style.overflow = ''
  window.removeEventListener('keydown', onKey)
})

function follow() {
  toast('已创建跟进任务，已通知值班工程师')
  closeDetail()
}
</script>

<template>
  <template v-if="state.open">
    <div class="overlay" @click="closeDetail" />
    <aside class="drawer">
      <div class="drawer-head">
        <div style="flex: 1; min-width: 0">
          <div class="page-eyebrow">DETAIL</div>
          <h3 style="margin: 0; font-size: 15px; font-weight: 650">{{ state.title }}</h3>
          <div v-if="state.sub" class="muted" style="font-size: 11.5px; margin-top: 5px">
            {{ state.sub }}
          </div>
          <div v-if="state.tags.length" style="display: flex; gap: 6px; margin-top: 9px">
            <span v-for="tag in state.tags" :key="tag.text" class="pill" :class="`pill--${tag.tone || 'blue'}`">
              <i v-if="tag.dot !== false" /> {{ tag.text }}
            </span>
          </div>
        </div>
        <button class="icon-btn" @click="closeDetail"><Icon name="close" :size="16" /></button>
      </div>

      <div class="drawer-body">
        <dl style="margin: 0">
          <div v-for="field in state.fields" :key="field[0]" class="kv">
            <dt>{{ field[0] }}</dt>
            <dd>{{ field[1] }}</dd>
          </div>
        </dl>

        <p
          v-if="state.note"
          style="margin: 14px 0 0; padding: 11px 12px; border-radius: 10px; background: var(--surface-2); border: 1px solid var(--line); font-size: 12px; color: var(--ink-2); line-height: 1.6"
        >
          {{ state.note }}
        </p>

        <div v-if="state.timeline.length" style="margin-top: 18px">
          <div class="page-eyebrow" style="margin-bottom: 10px">处理时间线</div>
          <div
            v-for="(item, index) in state.timeline"
            :key="index"
            style="display: flex; gap: 10px; padding-bottom: 14px; position: relative"
          >
            <span
              style="width: 7px; height: 7px; border-radius: 99px; background: var(--brand); margin-top: 5px; flex: none; box-shadow: 0 0 0 3px var(--brand-soft)"
            />
            <div>
              <div style="font-size: 12px; color: var(--ink)">{{ item.text }}</div>
              <div style="font-size: 10.5px; color: var(--ink-3); margin-top: 3px">{{ item.time }}</div>
            </div>
          </div>
        </div>
      </div>

      <div class="drawer-foot">
        <button class="btn" @click="closeDetail">关闭</button>
        <button class="btn btn--primary" @click="follow">
          <Icon name="flow" :size="13" /> 创建跟进任务
        </button>
      </div>
    </aside>
  </template>
</template>
