<script setup>
import { useToastItems } from '@/composables/useToast'

const items = useToastItems()
</script>

<template>
  <div class="toast-host">
    <div v-for="item in items" :key="item.id" class="toast">
      <i />
      {{ item.text }}
    </div>
  </div>
</template>
