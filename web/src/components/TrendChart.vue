<script setup>
import { computed, ref } from 'vue'

const props = defineProps({
  points: { type: Array, default: () => [] },
  labels: { type: Array, default: () => [] },
  height: { type: Number, default: 168 },
  unit: { type: String, default: '' },
  name: { type: String, default: '就绪数' },
})

const W = 620
const PAD = { top: 14, right: 8, bottom: 22, left: 26 }
const hover = ref(-1)
const fallback = computed(() => Math.floor(props.points.length * 0.62))

const H = computed(() => props.height)
const innerW = W - PAD.left - PAD.right
const innerH = computed(() => H.value - PAD.top - PAD.bottom)

const bounds = computed(() => {
  const max = Math.max(...props.points, 1)
  const min = Math.min(...props.points, 0)
  const span = Math.max(max - min, 1)
  const pad = span * 0.35
  return { lo: Math.max(min - pad, 0), hi: max + pad * 0.6 }
})

const coords = computed(() =>
  props.points.map((value, index) => {
    const x = PAD.left + (innerW * index) / Math.max(props.points.length - 1, 1)
    const ratio = (value - bounds.value.lo) / (bounds.value.hi - bounds.value.lo)
    const y = PAD.top + innerH.value * (1 - ratio)
    return { x, y, value }
  })
)

function smooth(list) {
  if (!list.length) return ''
  let d = `M ${list[0].x.toFixed(2)} ${list[0].y.toFixed(2)}`
  for (let i = 0; i < list.length - 1; i += 1) {
    const p0 = list[i - 1] || list[i]
    const p1 = list[i]
    const p2 = list[i + 1]
    const p3 = list[i + 2] || p2
    const c1x = p1.x + (p2.x - p0.x) / 6
    const c1y = p1.y + (p2.y - p0.y) / 6
    const c2x = p2.x - (p3.x - p1.x) / 6
    const c2y = p2.y - (p3.y - p1.y) / 6
    d += ` C ${c1x.toFixed(2)} ${c1y.toFixed(2)}, ${c2x.toFixed(2)} ${c2y.toFixed(2)}, ${p2.x.toFixed(2)} ${p2.y.toFixed(2)}`
  }
  return d
}

const linePath = computed(() => smooth(coords.value))
const areaPath = computed(() => {
  if (!coords.value.length) return ''
  const bottom = PAD.top + innerH.value
  const first = coords.value[0]
  const last = coords.value[coords.value.length - 1]
  return `${linePath.value} L ${last.x} ${bottom} L ${first.x} ${bottom} Z`
})

const gridY = computed(() =>
  [0, 0.33, 0.66, 1].map((ratio) => {
    const value = bounds.value.hi - (bounds.value.hi - bounds.value.lo) * ratio
    return {
      y: PAD.top + innerH.value * ratio,
      value: Math.round(value / 10) * 10,
    }
  })
)

const active = computed(() => (hover.value >= 0 ? coords.value[hover.value] : coords.value[fallback.value]))

function onMove(event) {
  const rect = event.currentTarget.getBoundingClientRect()
  const ratio = (event.clientX - rect.left) / rect.width
  const localX = ratio * W
  const index = Math.round(((localX - PAD.left) / innerW) * (props.points.length - 1))
  hover.value = Math.min(Math.max(index, 0), props.points.length - 1)
}

const tooltipStyle = computed(() => {
  if (!active.value) return {}
  const left = (active.value.x / W) * 100
  const top = (active.value.y / H.value) * 100
  return { left: `${left}%`, top: `${top}%`, transform: 'translate(-50%, -128%)' }
})

const activeLabel = computed(() => {
  const index = hover.value >= 0 ? hover.value : fallback.value
  return props.labels[index] || ''
})
const activeValue = computed(() => (active.value ? active.value.value : '--'))
</script>

<template>
  <div class="chart-wrap">
    <svg
      :viewBox="`0 0 ${W} ${H}`"
      :style="{ width: '100%', height: `${H}px`, display: 'block' }"
      @mousemove="onMove"
      @mouseleave="hover = -1"
    >
      <defs>
        <linearGradient id="zm-area" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#3f8bf3" stop-opacity="0.24" />
          <stop offset="70%" stop-color="#3f8bf3" stop-opacity="0.05" />
          <stop offset="100%" stop-color="#3f8bf3" stop-opacity="0" />
        </linearGradient>
      </defs>

      <g>
        <line
          v-for="(line, index) in gridY"
          :key="index"
          :x1="PAD.left"
          :x2="W - PAD.right"
          :y1="line.y"
          :y2="line.y"
          stroke="#e9eff8"
          stroke-width="1"
          stroke-dasharray="3 5"
        />
        <text
          v-for="(line, index) in gridY"
          :key="`t-${index}`"
          :x="PAD.left - 6"
          :y="line.y + 3"
          text-anchor="end"
          font-size="9"
          fill="#9fadc0"
          font-family="Bahnschrift, sans-serif"
        >
          {{ line.value }}
        </text>
      </g>

      <path :d="areaPath" fill="url(#zm-area)" />
      <path :d="linePath" fill="none" stroke="#2b7ceb" stroke-width="2" stroke-linecap="round" />

      <line
        v-if="active"
        :x1="active.x"
        :x2="active.x"
        :y1="PAD.top - 4"
        :y2="PAD.top + innerH"
        stroke="#b9d4fb"
        stroke-width="1"
        stroke-dasharray="3 3"
      />
      <circle v-if="active" :cx="active.x" :cy="active.y" r="4.5" fill="#fff" stroke="#2b7ceb" stroke-width="2.4" />

      <text
        v-for="(label, index) in labels"
        :key="`x-${index}`"
        :x="PAD.left + (innerW * index) / Math.max(labels.length - 1, 1)"
        :y="H - 6"
        text-anchor="middle"
        font-size="9"
        fill="#9fadc0"
        font-family="Bahnschrift, sans-serif"
      >
        {{ label }}
      </text>
    </svg>

    <div
      v-if="active"
      style="position: absolute; pointer-events: none; background: #0f1b2d; color: #fff; padding: 5px 9px; border-radius: 8px; font-size: 10.5px; white-space: nowrap; box-shadow: 0 10px 20px -12px rgba(15, 27, 45, 0.8)"
      :style="tooltipStyle"
    >
      {{ activeLabel }} · {{ name }}
      <b style="font-family: Bahnschrift, sans-serif; font-size: 12px">{{ activeValue }}</b>{{ unit }}
    </div>
  </div>
</template>
