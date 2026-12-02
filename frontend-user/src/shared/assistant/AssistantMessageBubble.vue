<script setup lang="ts">
import { computed } from 'vue'
import type { AssistantAction, AssistantBubbleMessage } from './assistant-api'
import { parseAssistantMarkdown } from './assistant-markdown'
import {
  buildCareChatPrefill,
  CARE_CHAT_PREFILL_KEY,
  shouldOfferCareContact,
} from './assistant-care-cta'
import AIHealthAnalysisCard from './AIHealthAnalysisCard.vue'
import AIHealthActions from './AIHealthActions.vue'
import aiAssistantAvatar from '@/assets/images/ai-assistant-avatar.jpg'
import TransparentCutoutImg from '../TransparentCutoutImg.vue'

/**
 * 助手对话气泡：角色为 USER / ASSISTANT。
 * AI：顶部角色栏 + 宽幅气泡；分析类走分析卡。
 */

const props = withDefaults(
  defineProps<{
    message: AssistantBubbleMessage
    /** 当前就诊人是否已入组；仅已入组才可出现「联系健管师」 */
    inCare?: boolean | null
  }>(),
  { inCare: null },
)

const emit = defineEmits<{ (e: 'retry'): void; (e: 'action', path: string): void }>()

const blocks = computed(() =>
  props.message.role === 'ASSISTANT' && props.message.content
    ? parseAssistantMarkdown(props.message.content)
    : [],
)

const useAnalysisCard = computed(() => {
  if (props.message.role !== 'ASSISTANT') return false
  const st = props.message.status
  if (st !== 'COMPLETED' && st !== 'BLOCKED') return false
  if (!props.message.content?.trim()) return false
  const intent = String(props.message.intent || '').toUpperCase()
  if (intent === 'CAPABILITY') return false
  if (intent === 'GOAL' || intent === 'STATUS' || intent === 'PLAN') return true
  return blocks.value.some((b) => b.type === 'facts')
})

const isCapability = computed(() => String(props.message.intent || '').toUpperCase() === 'CAPABILITY')

/** 服务端 actions + 已入组时按需补「联系健管师」 */
const displayActions = computed((): AssistantAction[] => {
  const base = [...(props.message.actions || [])]
  if (props.inCare !== true) return base
  const st = props.message.status
  if (st !== 'COMPLETED' && st !== 'BLOCKED') return base
  if (!shouldOfferCareContact(props.message.content || '', props.message.intent)) return base
  if (base.some((a) => a.path === '/chat' || /健管师/.test(a.label))) return base
  return [...base, { label: '联系我的健管师', path: '/chat' }]
})

function onAct(path: string) {
  if (path === '/chat' && props.message.content) {
    try {
      sessionStorage.setItem(CARE_CHAT_PREFILL_KEY, buildCareChatPrefill(props.message.content))
    } catch {
      /* ignore quota */
    }
  }
  emit('action', path)
}
</script>

<template>
  <div class="row" :class="message.role === 'USER' ? 'mine' : 'theirs'">
    <div v-if="message.role === 'USER'" class="bubble user">{{ message.content }}</div>

    <div v-else class="col">
      <!-- 顶部角色栏：头像 + 名称，气泡全宽 -->
      <header class="role" :aria-label="useAnalysisCard ? 'Healix AI · 健康分析' : 'Healix 健康助手'">
        <span class="avatar" aria-hidden="true">
          <TransparentCutoutImg :src="aiAssistantAvatar" mode="avatar" img-class="av-img" />
        </span>
        <span class="role-nm">{{ useAnalysisCard ? 'Healix AI · 健康分析' : 'Healix 健康助手' }}</span>
      </header>

      <!-- 失败 -->
      <div v-if="message.status === 'FAILED'" class="bubble fail" role="alert">
        <p class="ft">这条回答没有生成成功</p>
        <p v-if="message.errorText" class="fs">{{ message.errorText }}</p>
        <button v-if="message.retryable" type="button" class="retry" @click="emit('retry')">
          ↻ 重新生成
        </button>
        <p v-else class="fs">请重新提问一次。</p>
      </div>

      <!-- 进行中、尚无正文：展示 ReAct 工具进度 -->
      <div v-else-if="message.status === 'STREAMING' && !message.content" class="bubble wait" aria-live="polite">
        <span class="dots" aria-hidden="true"><i /><i /><i /></span>
        <span class="wt">{{ message.progressHint || '正在查看你的记录…' }}</span>
      </div>

      <!-- 健康分析卡 -->
      <AIHealthAnalysisCard
        v-else-if="useAnalysisCard"
        :blocks="blocks"
        :actions="displayActions"
        :blocked="message.status === 'BLOCKED'"
        @action="onAct"
      />

      <!-- 普通 AI 气泡 -->
      <div v-else class="bubble ai" :class="{ streaming: message.status === 'STREAMING', cap: isCapability }">
        <span v-if="message.status === 'BLOCKED'" class="safe">安全提示</span>
        <span v-else-if="isCapability" class="cap-tag">能力说明</span>
        <div class="md" :class="{ streaming: message.status === 'STREAMING' }">
          <template v-for="(b, bi) in blocks" :key="bi">
            <div v-if="b.type === 'p'" class="p" v-html="b.lines[0]" />
            <div v-else-if="b.type === 'facts'" class="facts">
              <p v-if="b.title" class="facts-t">{{ b.title }}</p>
              <ul>
                <li v-for="(li, liIdx) in b.lines" :key="liIdx" v-html="li" />
              </ul>
            </div>
            <ul v-else-if="b.type === 'ul'" class="list">
              <li v-for="(li, liIdx) in b.lines" :key="liIdx" v-html="li" />
            </ul>
            <ol v-else-if="b.type === 'ol'" class="list ol">
              <li v-for="(li, liIdx) in b.lines" :key="liIdx" v-html="li" />
            </ol>
          </template>
          <i v-if="message.status === 'STREAMING'" class="caret" />
        </div>
        <AIHealthActions
          v-if="(message.status === 'COMPLETED' || message.status === 'BLOCKED') && displayActions.length"
          :actions="displayActions"
          @action="onAct"
        />
      </div>
    </div>
  </div>
</template>

<style scoped>
.row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 0 0 16px;
}
.row.mine {
  justify-content: flex-end;
}
.row.theirs {
  width: 100%;
}
.col {
  min-width: 0;
  width: 100%;
  max-width: 100%;
  flex: 1;
}
.role {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 6px;
}
.avatar {
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  overflow: hidden;
  background: #e6f5ef;
}
.avatar :deep(.av-img) {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center 28%;
  background: transparent;
}
.role-nm {
  font-size: 12px;
  font-weight: 600;
  color: #627d98;
  line-height: 1.2;
}
.bubble {
  width: 100%;
  max-width: 100%;
  padding: 10px 14px;
  border-radius: 16px;
  font-size: 14px;
  line-height: 1.65;
  word-break: break-word;
  box-sizing: border-box;
}
.bubble.user {
  width: auto;
  max-width: 82%;
  border-top-right-radius: 4px;
  background: var(--as-brand-deep);
  color: #fff;
  white-space: pre-wrap;
}
.bubble.ai,
.bubble.wait,
.bubble.fail {
  border-top-left-radius: 4px;
  background: var(--as-card);
  border: 1px solid var(--as-line);
  color: var(--as-ink);
}
.md :deep(strong) {
  font-weight: 800;
  color: var(--as-brand-deep);
}
.md .p {
  margin: 0 0 10px;
}
.md .p:last-child {
  margin-bottom: 0;
}
.md .list {
  margin: 0 0 10px;
  padding: 0;
  list-style: none;
}
.md .list:last-child {
  margin-bottom: 0;
}
.md .list li {
  position: relative;
  margin: 0 0 6px;
  padding-left: 14px;
}
.md .list li:last-child {
  margin-bottom: 0;
}
.md .list li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0.55em;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #239b72;
}
.md .list.ol {
  list-style: decimal;
  padding-left: 1.1em;
}
.md .list.ol li {
  padding-left: 2px;
}
.md .list.ol li::before {
  display: none;
}
.facts {
  margin: 0 0 12px;
  padding: 10px 12px;
  border-radius: 12px;
  background: var(--as-brand-soft);
  border: 1px solid rgba(35, 155, 114, 0.14);
}
.facts:last-child {
  margin-bottom: 0;
}
.facts-t {
  margin: 0 0 8px;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.02em;
  color: var(--as-brand-deep);
}
.facts ul {
  margin: 0;
  padding: 0;
  list-style: none;
}
.facts li {
  position: relative;
  margin: 0 0 8px;
  padding-left: 12px;
  font-size: 13px;
  line-height: 1.55;
  color: var(--as-ink);
}
.facts li:last-child {
  margin-bottom: 0;
}
.facts li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0.55em;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--as-brand);
}
.caret {
  display: inline-block;
  width: 2px;
  height: 1em;
  margin-left: 2px;
  vertical-align: text-bottom;
  background: var(--as-brand);
  animation: as-blink 1s steps(2, start) infinite;
}
@keyframes as-blink {
  to {
    visibility: hidden;
  }
}
.safe {
  display: inline-block;
  margin-bottom: 4px;
  padding: 0 8px;
  border-radius: 6px;
  background: var(--as-warn-soft);
  color: var(--as-warn-text);
  font-size: 11px;
  font-weight: 700;
}
.cap-tag {
  display: inline-block;
  margin-bottom: 6px;
  padding: 0 8px;
  border-radius: 6px;
  background: #e8f6f1;
  color: #239b72;
  font-size: 11px;
  font-weight: 700;
}
.bubble.ai.cap {
  border-color: rgba(35, 155, 114, 0.22);
}
.wait {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--as-muted);
}
.wt {
  font-size: 13px;
}
.dots {
  display: inline-flex;
  gap: 4px;
}
.dots i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--as-brand);
  opacity: 0.35;
  animation: as-dot 1.2s ease-in-out infinite;
}
.dots i:nth-child(2) {
  animation-delay: 0.2s;
}
.dots i:nth-child(3) {
  animation-delay: 0.4s;
}
@keyframes as-dot {
  0%,
  80%,
  100% {
    opacity: 0.35;
  }
  40% {
    opacity: 1;
  }
}
.bubble.fail {
  background: var(--as-warn-soft);
  border-color: transparent;
}
.ft {
  margin: 0;
  font-weight: 700;
  color: var(--as-warn-text);
}
.fs {
  margin: 2px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--as-warn-text);
}
.retry {
  margin-top: 8px;
  height: 32px;
  padding: 0 14px;
  border: 1px solid var(--as-brand);
  border-radius: 999px;
  background: #fff;
  color: var(--as-brand-deep);
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
}
@media (prefers-reduced-motion: reduce) {
  .dots i,
  .caret {
    animation: none;
  }
}
</style>
