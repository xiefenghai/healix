<script setup lang="ts">
import type { ContactButtonSize, ContactButtonVariant } from './types'

withDefaults(
  defineProps<{
    label?: string
    loading?: boolean
    disabled?: boolean
    variant?: ContactButtonVariant
    size?: ContactButtonSize
    /** 是否显示聊天气泡图标（首页实心按钮） */
    showIcon?: boolean
  }>(),
  {
    label: '去沟通',
    loading: false,
    disabled: false,
    variant: 'solid',
    size: 'md',
    showIcon: false,
  },
)

const emit = defineEmits<{ (e: 'click'): void }>()

function onClick() {
  emit('click')
}
</script>

<template>
  <button
    type="button"
    class="hm-cta"
    :class="[variant, size]"
    :disabled="disabled || loading"
    @click="onClick"
  >
    <svg v-if="showIcon && variant === 'solid'" class="hm-cta-ic" viewBox="0 0 24 24" aria-hidden="true">
      <path
        d="M8.5 19.5 4 21l1.2-3.6A8 8 0 1 1 12 20a7.9 7.9 0 0 1-3.5-.5Z"
        fill="none"
        stroke="currentColor"
        stroke-width="1.5"
        stroke-linecap="round"
        stroke-linejoin="round"
      />
    </svg>
    <span>{{ loading ? '打开中…' : label }}</span>
  </button>
</template>

<style scoped>
.hm-cta {
  flex: none;
  align-self: center;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  border: 0;
  border-radius: 999px;
  font-family: inherit;
  font-weight: 700;
  white-space: nowrap;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  transition: background 0.15s ease, transform 0.15s ease, opacity 0.15s ease;
}
.hm-cta:disabled {
  opacity: 0.65;
  cursor: default;
}
.hm-cta:active:not(:disabled) {
  transform: scale(0.98);
}
.hm-cta-ic {
  width: 15px;
  height: 15px;
  flex: none;
  display: block;
}

.hm-cta.solid {
  background: var(--hx-teal-500, #10b981);
  color: #fff;
  box-shadow: 0 4px 12px rgba(16, 185, 129, 0.28);
}
.hm-cta.soft {
  background: var(--hx-brand-soft, #e8f6f1);
  color: var(--hx-brand, #239b72);
  box-shadow: none;
}
.hm-cta.text {
  background: transparent;
  color: var(--hx-brand, #239b72);
  box-shadow: none;
  padding-left: 0;
  padding-right: 0;
}

.hm-cta.md {
  min-height: 36px;
  padding: 8px 12px;
  font-size: 13px;
}
.hm-cta.sm {
  min-height: 28px;
  padding: 6px 12px;
  font-size: 12px;
}
.hm-cta.text.md,
.hm-cta.text.sm {
  min-height: auto;
  padding-top: 0;
  padding-bottom: 0;
}
</style>
