<script setup>
import Icon from './Icon.vue'

defineProps({
  no: Number,
  label: String,
  caption: String,
  icon: String,
  from: String,
  to: String,
  active: Boolean,
})
</script>

<template>
  <div class="step" :class="{ 'is-active': active }">
    <div
      class="step-bubble"
      :style="{
        background: `linear-gradient(150deg, ${from}, ${to})`,
        boxShadow: `0 10px 20px -12px ${to}`,
      }"
    >
      <Icon :name="icon" :size="19" :stroke="1.9" />
      <span class="step-no">{{ no }}</span>
    </div>
    <div class="step-label">{{ label }}</div>
    <div class="step-cap">{{ caption }}</div>
  </div>
</template>
