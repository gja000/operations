import { reactive } from 'vue'

const state = reactive({
  open: false,
  title: '',
  sub: '',
  tags: [],
  fields: [],
  note: '',
  timeline: [],
})

export function openDetail(payload) {
  state.open = true
  state.title = payload.title || '详情'
  state.sub = payload.sub || ''
  state.tags = payload.tags || []
  state.fields = payload.fields || []
  state.note = payload.note || ''
  state.timeline = payload.timeline || []
}

export function closeDetail() {
  state.open = false
}

export function useDetailState() {
  return state
}
