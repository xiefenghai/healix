<script setup lang="ts">
import { computed } from 'vue'
import type { HealthManagerPresence } from './types'

const props = withDefaults(
  defineProps<{
    status?: HealthManagerPresence
    /** 覆盖默认文案，如「随时咨询」「3 条新消息」 */
    label?: string | null
  }>(),
  {
    status: 'none',
    label: '',
  },
)

const visible = computed(() => {
  const s = props.status
  return s === 'online' || s === 'offline' || s === 'busy' || s === 'unread' || s === 'history'
})

const text = computed(() => {
  const custom = (props.label || '').trim()
  if (custom) return custom
  switch (props.status) {
    case 'online':
      return '在线'
    case 'offline':
      return '离线'
    case 'busy':
      return '忙碌'
    case 'unread':
      return '未读'
    case 'history':
      return '历史方案健管师'
    default:
      return ''
  }
})

const showDot = computed(() => props.status === 'online' || props.status === 'busy')
</script>

<template>
  <div v-if="visible && text" class="hm-status" :class="status" role="status">
    <template v-if="status === 'unread'">
      <span class="hm-st unread">未读</span>
      <span v-if="label" class="hm-sep" aria-hidden="true">·</span>
      <span v-if="label" class="hm-say">{{ label }}</span>
    </template>
    <span v-else class="hm-say" :class="{ online: status === 'online' }">
      <i v-if="showDot" class="hm-dot" aria-hidden="true" />
      {{ text }}
    </span>
  </div>
</template>

<style scoped>
.hm-status {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
  gap: 4px;
  min-width: 0;
  margin: 0;
}
.hm-st {
  flex: none;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--hx-n-600, #7a8b99);
}
.hm-st.unread {
  color: var(--hx-danger, #e0435a);
}
.hm-sep {
  flex: none;
  color: var(--hx-n-400, #c5ced6);
  font-size: 12px;
}
.hm-say {
  min-width: 0;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--hx-muted, #64748b);
  line-height: 1.3;
  white-space: nowrap;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  overflow: visible;
  text-overflow: clip;
}
.hm-say.online {
  color: var(--hx-teal-600, #059669);
}
.hm-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--hx-teal-500, #10b981);
  flex: none;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.18);
}
.hm-status.history .hm-say {
  color: var(--hx-muted, #64748b);
  font-weight: 500;
}
.hm-status.offline .hm-say {
  color: var(--hx-n-600, #7a8b99);
}
.hm-status.busy .hm-say {
  color: var(--hx-warn-text, #8a5c00);
}
.hm-status.busy .hm-dot {
  background: var(--hx-warn, #e5a100);
  box-shadow: 0 0 0 3px rgba(229, 161, 0, 0.18);
}
</style>
