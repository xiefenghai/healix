<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    sending?: boolean
    disabled?: boolean
    /** 上一条助手回复失败且可重试：在输入框上方给出重试条 */
    failed?: boolean
    placeholder?: string
  }>(),
  { sending: false, disabled: false, failed: false, placeholder: '问问健康助手…' },
)

const draft = defineModel<string>({ default: '' })
const emit = defineEmits<{ (e: 'send', text: string): void; (e: 'retry'): void }>()

const el = ref<HTMLTextAreaElement | null>(null)

function resize() {
  const t = el.value
  if (!t) return
  t.style.height = 'auto'
  t.style.height = `${Math.min(t.scrollHeight, 96)}px`
}
watch(draft, () => void nextTick(resize))

function submit() {
  const text = draft.value.trim()
  if (!text || props.sending || props.disabled) return
  emit('send', text)
}

function onEnter(e: KeyboardEvent) {
  // 输入法选词时的回车不发送
  if (e.isComposing || e.keyCode === 229 || e.shiftKey) return
  e.preventDefault()
  submit()
}
</script>

<template>
  <div class="composer-wrap">
    <div v-if="failed && !sending" class="retry-bar" role="status">
      <span>上一条没有回答成功</span>
      <button type="button" @click="emit('retry')">重试</button>
    </div>
    <div class="composer">
      <textarea
        ref="el"
        v-model="draft"
        rows="1"
        maxlength="2000"
        :placeholder="placeholder"
        :disabled="disabled"
        enterkeyhint="send"
        @keydown.enter="onEnter"
      />
      <button
        type="button"
        class="send"
        :class="{ on: !!draft.trim() && !sending && !disabled }"
        :disabled="!draft.trim() || sending || disabled"
        :aria-label="sending ? '回答生成中' : '发送'"
        @click="submit"
      >
        <span v-if="sending" class="spin" aria-hidden="true" />
        <svg v-else viewBox="0 0 24 24" aria-hidden="true"><path d="M4 12l16-7-7 16-2-6-7-3z" /></svg>
      </button>
    </div>
  </div>
</template>

<style scoped>
.composer-wrap {
  flex: none;
  padding: 8px var(--as-gutter) calc(10px + env(safe-area-inset-bottom, 0px));
  background: var(--as-card);
  border-top: 1px solid var(--as-line);
}
.retry-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
  padding: 6px 12px;
  border-radius: 10px;
  background: var(--as-warn-soft);
  color: var(--as-warn-text);
  font-size: 12px;
  font-weight: 600;
}
.retry-bar button {
  padding: 0;
  border: 0;
  background: none;
  color: var(--as-accent);
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
}
.composer {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 4px 4px 4px 14px;
  border-radius: 22px;
  background: #f1f4f7;
}
textarea {
  flex: 1;
  min-width: 0;
  max-height: 96px;
  margin: 0;
  padding: 8px 0;
  border: 0;
  outline: 0;
  resize: none;
  background: transparent;
  color: var(--as-ink);
  font-family: inherit;
  font-size: 14px;
  line-height: 1.5;
}
textarea::placeholder {
  color: var(--as-subtle);
}
.send {
  flex: none;
  width: 36px;
  height: 36px;
  border: 0;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: #d5dee4;
  color: #fff;
  cursor: not-allowed;
  padding: 0;
}
.send.on {
  background: var(--as-brand);
  cursor: pointer;
}
.send svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.spin {
  width: 16px;
  height: 16px;
  border: 2px solid rgba(255, 255, 255, 0.5);
  border-top-color: #fff;
  border-radius: 50%;
  animation: as-spin 0.8s linear infinite;
}
@keyframes as-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (prefers-reduced-motion: reduce) {
  .spin {
    animation-duration: 2s;
  }
}
</style>
