<script setup>
import { computed } from 'vue'

const props = defineProps({
  value: { type: Number, default: 0 },
  size: { type: Number, default: 34 },
  tone: { type: String, default: 'var(--ok)' },
})

const radius = computed(() => (props.size - 5) / 2)
const circumference = computed(() => 2 * Math.PI * radius.value)
const dash = computed(() => (circumference.value * Math.min(props.value, 100)) / 100)
</script>

<template>
  <div class="ring" :style="{ width: size + 'px', height: size + 'px' }">
    <svg :width="size" :height="size" :viewBox="`0 0 ${size} ${size}`">
      <circle
        :cx="size / 2"
        :cy="size / 2"
        :r="radius"
        fill="none"
        stroke="var(--line-2)"
        :stroke-width="3.4"
      />
      <circle
        :cx="size / 2"
        :cy="size / 2"
        :r="radius"
        fill="none"
        :stroke="tone"
        :stroke-width="3.4"
        stroke-linecap="round"
        :stroke-dasharray="`${dash} ${circumference}`"
        :transform="`rotate(-90 ${size / 2} ${size / 2})`"
      />
      <text
        :x="size / 2"
        :y="size / 2 + 3.4"
        text-anchor="middle"
        :font-size="size * 0.3"
      >
        {{ value }}
      </text>
    </svg>
  </div>
</template>
