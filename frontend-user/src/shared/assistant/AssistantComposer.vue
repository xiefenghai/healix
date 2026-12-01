<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import { bumpViewportAfterKeyboard } from '../app-viewport'

const props = withDefaults(
  defineProps<{
    sending?: boolean
    disabled?: boolean
    /** 上一条助手回复失败且可重试：在输入框上方给出重试条 */
    failed?: boolean
    placeholder?: string
    /** 首页：左侧工具入口（九宫格） */
    showTools?: boolean
  }>(),
  { sending: false, disabled: false, failed: false, placeholder: '问问健康助手…', showTools: false },
)

const draft = defineModel<string>({ default: '' })
const emit = defineEmits<{
  (e: 'send', text: string): void
  (e: 'retry'): void
  (e: 'tools'): void
}>()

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

/** 聚焦后对齐 visualViewport，并清掉外层误滚动 */
function onFocus() {
  const reset = () => {
    window.scrollTo(0, 0)
    document.documentElement.scrollTop = 0
    document.body.scrollTop = 0
    const body = document.querySelector('.page-body') as HTMLElement | null
    if (body) body.scrollTop = 0
  }
  reset()
  bumpViewportAfterKeyboard()
  window.setTimeout(reset, 50)
  window.setTimeout(reset, 300)
}
</script>

<template>
  <div class="composer-wrap" :class="{ home: showTools }">
    <div v-if="failed && !sending" class="retry-bar" role="status">
      <span>上一条没有回答成功</span>
      <button type="button" @click="emit('retry')">重试</button>
    </div>
    <div class="composer">
      <button
        v-if="showTools"
        type="button"
        class="tools"
        aria-label="健康记录"
        @click="emit('tools')"
      >
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <rect x="3.5" y="3.5" width="7" height="7" rx="1.5" />
          <rect x="13.5" y="3.5" width="7" height="7" rx="1.5" />
          <rect x="3.5" y="13.5" width="7" height="7" rx="1.5" />
          <rect x="13.5" y="13.5" width="7" height="7" rx="1.5" />
        </svg>
      </button>
      <textarea
        ref="el"
        v-model="draft"
        rows="1"
        maxlength="2000"
        :placeholder="placeholder"
        :disabled="disabled"
        enterkeyhint="send"
        @focus="onFocus"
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
        <svg v-else viewBox="0 0 24 24" aria-hidden="true">
          <path d="M4.5 12.5l6.2 1.8 1.8 6.2L20.5 4.5 4.5 12.5z" />
          <path d="M10.7 14.3l3.6-3.6" />
        </svg>
      </button>
    </div>
  </div>
</template>

<style scoped>
.composer-wrap {
  flex: none;
  padding: 8px var(--as-gutter) calc(10px + env(safe-area-inset-bottom, 0px));
  background: rgba(255, 255, 255, 0.9);
  backdrop-filter: blur(10px);
  -webkit-backdrop-filter: blur(10px);
  border-top: 1px solid rgba(226, 232, 240, 0.8);
}
.composer-wrap.home {
  background: rgba(255, 255, 255, 0.9);
  backdrop-filter: blur(10px);
  -webkit-backdrop-filter: blur(10px);
  border-top: 0;
  padding-top: 8px;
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
  background: #fff;
  border: 1px solid rgba(15, 23, 42, 0.06);
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.06);
}
.composer-wrap:not(.home) .composer {
  background: #f1f4f7;
  border: 0;
  box-shadow: none;
}
.tools {
  flex: none;
  width: 32px;
  height: 36px;
  margin: 0 0 0 -4px;
  padding: 0;
  border: 0;
  background: transparent;
  color: #64748b;
  display: grid;
  place-items: center;
  cursor: pointer;
}
.tools svg {
  width: 20px;
  height: 20px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.7;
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
  width: 40px;
  height: 40px;
  border: 0;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: #d5dee4;
  color: #fff;
  cursor: not-allowed;
  padding: 0;
  align-self: center;
}
.composer-wrap.home .send,
.composer-wrap.home .send:disabled {
  /* 设计稿：首页发送钮常驻品牌绿（覆盖 disabled 默认灰化） */
  background: #239b72;
  color: #fff;
  opacity: 1;
  cursor: pointer;
}
.send.on,
.composer-wrap.home .send.on {
  background: #239b72;
  cursor: pointer;
}
.send svg {
  width: 16px;
  height: 16px;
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
