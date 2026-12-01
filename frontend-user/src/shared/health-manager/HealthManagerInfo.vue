<script setup lang="ts">
import type { HealthManagerDensity } from './types'

withDefaults(
  defineProps<{
    name: string
    /** 如「专属健管师」「人工服务」；空则不展示标签 */
    tag?: string | null
    /** 职称 / 副文案 / 机构等 */
    subtitle?: string | null
    density?: HealthManagerDensity
  }>(),
  {
    tag: '',
    subtitle: '',
    density: 'default',
  },
)
</script>

<template>
  <div class="hm-info" :class="density">
    <div class="hm-name-row">
      <b class="hm-name">{{ name }}</b>
      <span v-if="tag" class="hm-tag">{{ tag }}</span>
    </div>
    <p v-if="subtitle" class="hm-sub">{{ subtitle }}</p>
  </div>
</template>

<style scoped>
.hm-info {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
  text-align: left;
}
.hm-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.hm-name {
  margin: 0;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 800;
  letter-spacing: -0.02em;
  line-height: 1.2;
  color: var(--hx-ink, #0f172a);
}
.hm-info.default .hm-name {
  font-size: 18px;
  font-weight: 900;
}
.hm-info.compact .hm-name {
  font-size: 16px;
}
.hm-tag {
  flex: none;
  display: inline-flex;
  align-items: center;
  height: 18px;
  padding: 0 7px;
  border-radius: 999px;
  background: var(--hx-teal-500, #10b981);
  color: #fff;
  font-size: 10px;
  font-weight: 700;
  line-height: 1;
  white-space: nowrap;
}
.hm-sub {
  margin: 0;
  font-size: 11.5px;
  font-weight: 500;
  color: var(--hx-muted, #64748b);
  line-height: 1.3;
  white-space: nowrap;
}
.hm-info.default .hm-sub {
  overflow: visible;
  text-overflow: clip;
}
</style>
