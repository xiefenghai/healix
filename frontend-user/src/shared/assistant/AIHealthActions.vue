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
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 2px;
  padding-top: 10px;
  border-top: 1px solid var(--as-line);
}
.act {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  min-height: 30px;
  padding: 0 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 650;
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
  border: 1px solid rgba(35, 155, 114, 0.55);
  background: transparent;
  color: #239b72;
}
.act:active {
  transform: scale(0.98);
}
.ic {
  width: 14px;
  height: 14px;
  flex: none;
}
</style>
