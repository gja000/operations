<script setup>
import { useRouter } from 'vue-router'
import Icon from './Icon.vue'

const props = defineProps({
  label: String,
  value: [String, Number],
  unit: String,
  icon: { type: String, default: 'monitor' },
  tone: { type: String, default: 'blue' }, // blue | danger | violet | ok
  delta: String,
  deltaTone: { type: String, default: 'up' }, // up | down | flat
  foot: String,
  to: String,
  payload: Object,
})

const emit = defineEmits(['pick'])
const router = useRouter()

function onClick() {
  if (props.payload) emit('pick', props.payload)
  else if (props.to) router.push(props.to)
}
</script>

<template>
  <article class="card kpi" @click="onClick">
    <div class="kpi-top">
      {{ label }}
      <span class="kpi-ico" :class="`is-${tone}`"><Icon :name="icon" :size="15" /></span>
    </div>
    <div class="kpi-value">
      {{ value }} <small v-if="unit">{{ unit }}</small>
    </div>
    <div class="kpi-foot">
      <span v-if="delta" class="delta" :class="{ 'is-down': deltaTone === 'down', 'is-flat': deltaTone === 'flat' }">
        {{ delta }}
      </span>
      <span>{{ foot }}</span>
    </div>
  </article>
</template>
