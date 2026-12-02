<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import AppSidebar from '@/components/AppSidebar.vue'
import AppHeader from '@/components/AppHeader.vue'
import DetailDrawer from '@/components/DetailDrawer.vue'
import CommandPalette from '@/components/CommandPalette.vue'
import ToastHost from '@/components/ToastHost.vue'
import { closeDetail } from '@/composables/useDetail'

const paletteOpen = ref(false)
const route = useRoute()

watch(
  () => route.fullPath,
  () => {
    paletteOpen.value = false
    closeDetail()
  }
)

function onKeydown(event) {
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    paletteOpen.value = !paletteOpen.value
  }
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div class="shell">
    <AppSidebar />
    <div class="main">
      <AppHeader @search="paletteOpen = true" />
      <router-view v-slot="{ Component }">
        <transition name="swap" mode="out-in">
          <component :is="Component" />
        </transition>
      </router-view>
    </div>
  </div>

  <CommandPalette v-model:open="paletteOpen" />
  <DetailDrawer />
  <ToastHost />
</template>

<style>
.swap-enter-active,
.swap-leave-active {
  transition: opacity 0.16s ease, transform 0.16s ease;
}

.swap-enter-from {
  opacity: 0;
  transform: translateY(6px);
}

.swap-leave-to {
  opacity: 0;
}
</style>
