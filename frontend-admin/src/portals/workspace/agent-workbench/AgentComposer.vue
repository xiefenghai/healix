<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import WbIcon from './WbIcon.vue'
import { quickPrompts } from './workbench-data'

const props = defineProps<{
  busy: boolean
  locked: boolean
  recording: boolean
  recognizing: boolean
  recordSeconds: number
  placeholder: string
  sample: boolean
}>()
const draft = defineModel<string>('draft', { required: true })
const emit = defineEmits<{ send: [text?: string]; voice: []; attach: [] }>()

const inputRef = ref<HTMLTextAreaElement | null>(null)
const blocked = computed(() => props.busy || props.locked || props.recording || props.recognizing)
const canSend = computed(() => !blocked.value && !!draft.value.trim())

function resize() {
  const el = inputRef.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = `${Math.min(el.scrollHeight, 132)}px`
}

watch(draft, () => nextTick(resize))
onMounted(resize)

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Enter' || e.shiftKey || e.isComposing) return
  e.preventDefault()
  if (canSend.value) emit('send')
}

function focus() {
  nextTick(() => {
    const el = inputRef.value
    if (!el) return
    el.focus()
    el.setSelectionRange(el.value.length, el.value.length)
  })
}

defineExpose({ focus })
</script>

<template>
  <footer class="cp">
    <div class="cp-quick" aria-label="快捷指令">
      <span>你可以这样问我：</span>
      <button
        v-for="q in quickPrompts"
        :key="q.text"
        type="button"
        :disabled="blocked"
        @click="emit('send', q.text)"
      >
        <WbIcon :name="q.icon" :size="13" />{{ q.text }}
      </button>
    </div>

    <div class="cp-box">
      <textarea
        ref="inputRef"
        v-model="draft"
        rows="1"
        :disabled="locked || recording || recognizing"
        :placeholder="placeholder"
        aria-label="向健管智能体发送消息"
        @keydown="onKeydown"
      />
      <div class="cp-bar">
        <div class="cp-tools">
          <button
            type="button"
            class="cp-tool is-icon"
            aria-label="上传检查报告"
            title="上传检查报告"
            :disabled="sample || blocked"
            @click="emit('attach')"
          >
            <WbIcon name="clip" :size="15" />
          </button>
          <button
            type="button"
            class="cp-tool"
            :class="{ 'is-on': recording }"
            :aria-pressed="recording"
            :disabled="sample || busy || locked || recognizing"
            @click="emit('voice')"
          >
            <WbIcon name="mic" :size="14" />{{ recording ? `结束录音 ${recordSeconds}s` : recognizing ? '识别中…' : '语音' }}
          </button>
        </div>
        <div class="cp-send-wrap">
          <span class="cp-hint">Enter 发送</span>
          <button type="button" class="cp-send" :disabled="!canSend" @click="emit('send')">
            <WbIcon name="send" :size="14" />{{ busy ? '回复中' : '发送' }}
          </button>
        </div>
      </div>
    </div>

    <p class="cp-note">智能体基于知识库与患者数据生成建议，请人工核对。</p>
  </footer>
</template>

<style scoped>
.cp {
  flex-shrink: 0;
  width: 100%;
  max-width: 1680px;
  margin: 0 auto;
  padding: 8px 0 12px;
  box-sizing: border-box;
}

.cp-quick {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}

.cp-quick > span {
  font-size: 12px;
  color: var(--wb-mute);
}

.cp-quick button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 11px;
  border: 1px solid var(--wb-line);
  border-radius: 999px;
  background: #fff;
  color: var(--wb-sub);
  font-size: 12px;
  cursor: pointer;
  transition: border-color 0.15s ease, color 0.15s ease, background-color 0.15s ease;
}

.cp-quick button svg {
  color: var(--wb-blue);
}

.cp-quick button:hover:not(:disabled) {
  border-color: var(--wb-blue-line);
  background: var(--wb-blue-soft);
  color: var(--wb-blue-ink);
}

.cp-quick button:disabled {
  opacity: 0.6;
  cursor: default;
}

.cp-box {
  padding: 12px 12px 10px 14px;
  border: 1px solid #cfdcf0;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(22, 119, 255, 0.06);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.cp-box:focus-within {
  border-color: var(--wb-blue);
  box-shadow: 0 0 0 3px rgba(22, 119, 255, 0.1);
}

.cp-files {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0 0 8px;
  padding: 0;
  list-style: none;
}

.cp-files li {
  max-width: 240px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 4px 3px 8px;
  border-radius: 6px;
  background: var(--wb-blue-soft);
  color: var(--wb-blue-ink);
  font-size: 12px;
}

.cp-files span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cp-files button {
  display: grid;
  place-items: center;
  width: 18px;
  height: 18px;
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  cursor: pointer;
}

textarea {
  display: block;
  width: 100%;
  min-height: 28px;
  max-height: 132px;
  padding: 0;
  border: 0;
  outline: 0;
  resize: none;
  background: transparent;
  color: var(--wb-ink);
  font: inherit;
  font-size: 14px;
  line-height: 1.55;
}

textarea::placeholder {
  color: #6b7280;
}

.cp-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 8px;
}

.cp-tools,
.cp-send-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.cp-tool {
  height: 30px;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  padding: 0 10px;
  border: 1px solid var(--wb-line);
  border-radius: 8px;
  background: #f8fafc;
  color: var(--wb-sub);
  font-size: 12px;
  cursor: pointer;
}

.cp-tool.is-icon {
  width: 30px;
  padding: 0;
}

.cp-tool:hover,
.cp-tool.is-on {
  border-color: var(--wb-blue-line);
  background: var(--wb-blue-soft);
  color: var(--wb-blue-ink);
}

.cp-voice-hint {
  font-size: 12px;
  color: #b45309;
}

.cp-hint {
  font-size: 12px;
  color: var(--wb-mute);
  white-space: nowrap;
}

.cp-send {
  height: 32px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 0 14px;
  border: 0;
  border-radius: 8px;
  background: var(--wb-blue);
  color: #fff;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.cp-send:hover:not(:disabled) {
  background: var(--wb-blue-ink);
}

.cp-send:disabled {
  background: #6aa6fb;
  cursor: not-allowed;
}

@media (max-height: 800px) {
  .cp {
    padding: 6px 0 8px;
  }

  .cp-quick {
    margin-bottom: 8px;
  }

  .cp-box {
    padding: 8px 10px 8px 12px;
  }

  textarea {
    min-height: 22px;
  }

  .cp-bar {
    margin-top: 4px;
  }
}

.cp-note {
  margin: 8px 0 0;
  text-align: center;
  font-size: 12px;
  color: var(--wb-mute);
}
.cp-tool:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
</style>
