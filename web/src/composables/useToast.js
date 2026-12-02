import { ref } from 'vue'

const items = ref([])
let seq = 0

export function toast(text, duration = 2400) {
  const id = ++seq
  items.value = [...items.value, { id, text }]
  window.setTimeout(() => {
    items.value = items.value.filter((item) => item.id !== id)
  }, duration)
}

export function useToastItems() {
  return items
}
