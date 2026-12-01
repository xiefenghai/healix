<script setup lang="ts">
import { computed } from 'vue'
import type { AssistantAction } from './assistant-api'

const props = defineProps<{
  actions: AssistantAction[]
}>()

const emit = defineEmits<{ (e: 'action', path: string): void }>()

/** 主按钮：方案/数据；次按钮：健管师/入组等 */
const ranked = computed(() => {
  const list = [...(props.actions || [])]
  const isPrimary = (a: AssistantAction) =>
    /方案|健康数据|去记录/.test(a.label) || a.path === '/care-plan' || a.path === '/health'
  const primary = list.find(isPrimary)
  const rest = list.filter((a) => a !== primary)
  const ordered = primary ? [primary, ...rest] : list
  return ordered.slice(0, 3)
})
</script>

<template>
  <div v-if="ranked.length" class="actions" role="group" aria-label="相关操作">
    <button
      v-for="(a, i) in ranked"
      :key="a.path + a.label"
      type="button"
      class="act"
      :class="i === 0 ? 'primary' : 'secondary'"
      @click="emit('action', a.path)"
    >
      <svg v-if="a.path === '/chat'" class="ic" viewBox="0 0 24 24" aria-hidden="true">
        <path
          d="M4 12v-1a4 4 0 014-4h1M20 12v-1a4 4 0 00-4-4h-1M8 15a3 3 0 006 0M6 19h12"
          fill="none"
          stroke="currentColor"
          stroke-width="1.7"
          stroke-linecap="round"
        />
      </svg>
      {{ a.label }}
    </button>
  </div>
</template>

<style scoped>
.actions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 4px;
  padding-top: 12px;
  border-top: 1px solid var(--as-line);
}
.actions:has(.act:only-child) {
  grid-template-columns: 1fr;
}
.act {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 40px;
  padding: 0 12px;
  border-radius: 12px;
  font-size: 13px;
  font-weight: 700;
  line-height: 1.2;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.act.primary {
  border: 0;
  background: #239b72;
  color: #fff;
}
.act.secondary {
  border: 1.5px solid #239b72;
  background: #fff;
  color: #239b72;
}
.act:active {
  transform: scale(0.98);
}
.ic {
  width: 16px;
  height: 16px;
  flex: none;
}
@media (max-width: 340px) {
  .actions {
    grid-template-columns: 1fr;
  }
}
</style>
