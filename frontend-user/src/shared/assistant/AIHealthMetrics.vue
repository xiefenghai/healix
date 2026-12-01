<script setup lang="ts">
import AIHealthMetricItem from './AIHealthMetricItem.vue'

defineProps<{
  title?: string
  items: string[]
}>()
</script>

<template>
  <section v-if="items.length" class="metrics" aria-label="健康相关数据">
    <h3 class="hd">{{ title || '我的健康目标' }}</h3>
    <div class="grid">
      <AIHealthMetricItem v-for="(html, i) in items" :key="i" :html="html" />
    </div>
  </section>
</template>

<style scoped>
.metrics {
  margin: 0 0 14px;
}
.hd {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 800;
  color: var(--as-ink);
}
.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
@media (max-width: 340px) {
  .grid {
    grid-template-columns: 1fr;
  }
}
</style>
