<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import Icon from './Icon.vue'
import { flatNav } from '@/data/nav'
import { toast } from '@/composables/useToast'

const props = defineProps({ open: Boolean })
const emit = defineEmits(['update:open'])

const router = useRouter()
const keyword = ref('')
const cursor = ref(0)
const inputEl = ref(null)

const actions = [
  { label: '生成今日巡检总结', icon: 'spark', type: '动作', run: () => toast('巡检总结已生成，可在巡检中心查看') },
  { label: '新建工单', icon: 'plus', type: '动作', run: () => router.push('/tickets') },
  { label: '查看实时告警', icon: 'bell', type: '动作', run: () => router.push('/alerts') },
]

const results = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  const pages = flatNav.map((item) => ({
    label: item.label,
    icon: item.icon,
    type: '页面',
    run: () => router.push(item.path),
  }))
  const all = [...pages, ...actions]
  if (!kw) return all.slice(0, 9)
  return all.filter((item) => item.label.toLowerCase().includes(kw)).slice(0, 9)
})

watch(
  () => props.open,
  async (open) => {
    if (open) {
      keyword.value = ''
      cursor.value = 0
      await nextTick()
      inputEl.value?.focus()
    }
  }
)

function pick(item) {
  emit('update:open', false)
  item.run()
}

function onKeydown(event) {
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    cursor.value = (cursor.value + 1) % Math.max(results.value.length, 1)
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    cursor.value = (cursor.value - 1 + results.value.length) % Math.max(results.value.length, 1)
  } else if (event.key === 'Enter') {
    const item = results.value[cursor.value]
    if (item) pick(item)
  } else if (event.key === 'Escape') {
    emit('update:open', false)
  }
}
</script>

<template>
  <template v-if="open">
    <div class="overlay" @click="emit('update:open', false)" />
    <div class="palette">
      <input
        ref="inputEl"
        v-model="keyword"
        placeholder="搜索资产、告警、工单，或输入页面名称..."
        @keydown="onKeydown"
      />
      <div class="palette-list">
        <div
          v-for="(item, index) in results"
          :key="item.label"
          class="palette-item"
          :class="{ 'is-on': index === cursor }"
          @mouseenter="cursor = index"
          @click="pick(item)"
        >
          <Icon :name="item.icon" :size="15" />
          {{ item.label }}
          <span class="type">{{ item.type }}</span>
        </div>
        <div v-if="!results.length" class="palette-item muted">没有匹配结果</div>
      </div>
    </div>
  </template>
</template>
