<script setup>
import { computed } from 'vue'

const props = defineProps({
  name: { type: String, required: true },
  size: { type: [Number, String], default: 18 },
  stroke: { type: [Number, String], default: 1.7 },
})

const paths = {
  grid: '<rect x="3" y="3" width="7.5" height="7.5" rx="2"/><rect x="13.5" y="3" width="7.5" height="7.5" rx="2"/><rect x="3" y="13.5" width="7.5" height="7.5" rx="2"/><rect x="13.5" y="13.5" width="7.5" height="7.5" rx="2"/>',
  monitor:
    '<rect x="2.5" y="4" width="19" height="12.5" rx="2.5"/><path d="M8.5 20.5h7M12 16.5v4"/>',
  bell: '<path d="M18 8.5a6 6 0 1 0-12 0c0 5.6-2.3 6.7-2.3 6.7h16.6S18 14.1 18 8.5Z"/><path d="M10.2 19.2a2 2 0 0 0 3.6 0"/>',
  ticket:
    '<rect x="3" y="5.5" width="18" height="13" rx="2.5"/><path d="M9 5.5v13M15 5.5v13" stroke-dasharray="2 2.4"/>',
  clipboard:
    '<rect x="5" y="4.5" width="14" height="16" rx="2.5"/><path d="M9.2 4.5V3.4h5.6v1.1"/><path d="m9.4 12 2 2 3.6-3.8"/>',
  database:
    '<ellipse cx="12" cy="6" rx="7.6" ry="2.9"/><path d="M4.4 6v6c0 1.6 3.4 2.9 7.6 2.9s7.6-1.3 7.6-2.9V6"/><path d="M4.4 12v6c0 1.6 3.4 2.9 7.6 2.9s7.6-1.3 7.6-2.9v-6"/>',
  zap: '<path d="M13.2 2.5 5 13.4h5.8l-1 8.1 8.2-10.9h-5.8l1-8.1Z"/>',
  chart: '<rect x="3" y="3.5" width="18" height="17" rx="3"/><path d="M8 15.5v-3.2M12 15.5V8.8M16 15.5v-5"/>',
  shield:
    '<path d="M12 3.2l7 2.8v6c0 4.4-3 7.6-7 9-4-1.4-7-4.6-7-9v-6l7-2.8Z"/><path d="m9.2 12 2 2 3.6-3.8"/>',
  server:
    '<rect x="3.4" y="3.8" width="17.2" height="7" rx="2.2"/><rect x="3.4" y="13.2" width="17.2" height="7" rx="2.2"/><path d="M7 7.3h.01M7 16.7h.01"/>',
  user: '<circle cx="12" cy="8.2" r="3.6"/><path d="M4.8 20c1.4-3.4 4.2-5 7.2-5s5.8 1.6 7.2 5"/>',
  send: '<path d="M21.4 3 2.9 10.3l7 2.5 2.5 7L21.4 3Z"/><path d="M9.9 12.8 21.4 3"/>',
  search: '<circle cx="11" cy="11" r="6.8"/><path d="m20 20-3.6-3.6"/>',
  help: '<circle cx="12" cy="12" r="8.8"/><path d="M9.7 9.3A2.4 2.4 0 1 1 12 14v1.2"/><path d="M12 18.3h.01"/>',
  setting:
    '<circle cx="12" cy="12" r="3.2"/><path d="M12 3v2.2M12 18.8V21M3 12h2.2M18.8 12H21M5.7 5.7l1.6 1.6M16.7 16.7l1.6 1.6M18.3 5.7l-1.6 1.6M7.3 16.7l-1.6 1.6"/>',
  down: '<path d="m6 9.5 6 6 6-6"/>',
  right: '<path d="m9.5 6 6 6-6 6"/>',
  arrow: '<path d="M4 12h14.5M12.5 6l6 6-6 6"/>',
  plus: '<path d="M12 5.2v13.6M5.2 12h13.6"/>',
  close: '<path d="M6.4 6.4l11.2 11.2M17.6 6.4 6.4 17.6"/>',
  download: '<path d="M12 3.2v11.2M7.6 10.4 12 14.8l4.4-4.4M4.2 20.2h15.6"/>',
  refresh: '<path d="M19.8 12a7.8 7.8 0 1 1-2.6-5.8M20 4.2v5h-5"/>',
  play: '<path d="M8.4 5.4v13.2L19 12 8.4 5.4Z"/>',
  check: '<path d="m4.8 12.6 4.8 4.8L19.4 6.6"/>',
  filter: '<path d="M3.4 5.2h17.2l-6.8 7.6v5.8l-3.6 1.8v-7.6L3.4 5.2Z"/>',
  clock: '<circle cx="12" cy="12" r="8.8"/><path d="M12 7.4V12l3.2 2"/>',
  target:
    '<circle cx="12" cy="12" r="8.4"/><circle cx="12" cy="12" r="4"/><path d="M12 11.2v1.6"/>',
  speed:
    '<path d="M3.6 17.4a9.4 9.4 0 1 1 16.8 0"/><path d="M12 12.6 15.8 9"/><circle cx="12" cy="17.4" r="1.2"/>',
  flow: '<rect x="2.8" y="3.4" width="6.4" height="5" rx="1.8"/><rect x="14.8" y="15.6" width="6.4" height="5" rx="1.8"/><path d="M6 8.4v3.8a3.4 3.4 0 0 0 3.4 3.4h5.4"/><circle cx="12" cy="12.2" r="2.2"/>',
  book: '<path d="M4.4 5.6A2.4 2.4 0 0 1 6.8 3.2H19.6v14.4H6.8a2.4 2.4 0 0 0-2.4 2.4V5.6Z"/><path d="M19.6 17.6v3.2H6.8a2.4 2.4 0 0 1-2.4-2.4"/>',
  scan: '<path d="M4 8.4V6a2 2 0 0 1 2-2h2.4M15.6 4H18a2 2 0 0 1 2 2v2.4M20 15.6V18a2 2 0 0 1-2 2h-2.4M8.4 20H6a2 2 0 0 1-2-2v-2.4"/><path d="M4.6 12h14.8"/>',
  cpu: '<rect x="6.6" y="6.6" width="10.8" height="10.8" rx="2.2"/><path d="M10 3.2v3.4M14 3.2v3.4M10 17.4v3.4M14 17.4v3.4M3.2 10h3.4M3.2 14h3.4M17.4 10h3.4M17.4 14h3.4"/>',
  cloud:
    '<path d="M7.2 18.4h10a3.4 3.4 0 0 0 .3-6.8 5.4 5.4 0 0 0-10.3-1.3 3.9 3.9 0 0 0 0 8.1Z"/>',
  wifi: '<path d="M4 9.4a12 12 0 0 1 16 0M7 12.8a7.6 7.6 0 0 1 10 0M10 16.2a3.2 3.2 0 0 1 4 0"/><path d="M12 19.6h.01"/>',
  lock: '<rect x="4.6" y="10.4" width="14.8" height="10" rx="2.4"/><path d="M8.4 10.4V7.6a3.6 3.6 0 0 1 7.2 0v2.8"/>',
  user2:
    '<circle cx="9.2" cy="8.4" r="3.2"/><path d="M3.2 20c1.2-3.1 3.5-4.6 6-4.6s4.8 1.5 6 4.6"/><path d="M16.4 5.6a3 3 0 0 1 0 5.8M18 15.8c1.6.6 2.7 2 3.2 4.2"/>',
  file: '<path d="M13.6 3.4H7a2 2 0 0 0-2 2v13.2a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8.8l-5.4-5.4Z"/><path d="M13.4 3.6v5.2h5.2"/>',
  spark: '<path d="M12 3.4 13.8 9l5.6 1.8-5.6 1.8L12 18.2l-1.8-5.6L4.6 10.8 10.2 9 12 3.4Z"/>',
  pause: '<rect x="7.6" y="5" width="3" height="14" rx="1.2"/><rect x="13.4" y="5" width="3" height="14" rx="1.2"/>',
  list: '<path d="M8.4 6.4h12M8.4 12h12M8.4 17.6h12"/><path d="M3.8 6.4h.01M3.8 12h.01M3.8 17.6h.01"/>',
}

const inner = computed(() => paths[props.name] || paths.grid)
</script>

<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    :stroke-width="stroke"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
    v-html="inner"
  />
</template>
