<script setup>
defineProps({
  title: String,
  sub: String,
  flush: Boolean,
})
</script>

<template>
  <section class="card">
    <div class="card-head">
      <div>
        <h3 class="card-title">
          {{ title }}
          <slot name="title-extra" />
        </h3>
        <p v-if="sub" class="card-sub">{{ sub }}</p>
      </div>
      <div class="card-actions">
        <slot name="actions" />
      </div>
    </div>
    <div class="card-body" :style="flush ? 'padding: 10px 8px 8px' : ''">
      <slot />
    </div>
  </section>
</template>
