<script setup lang="ts">
import ChatAttachment from './ChatAttachment.vue'
import type { MediaFile } from './media'
import ChatHealthMetricCard from './ChatHealthMetricCard.vue'
import type { ChatRenderKind, ChatHealthMetricPayload } from './types'

withDefaults(
  defineProps<{
    kind?: ChatRenderKind
    isMine?: boolean
    showMeta?: boolean
    senderLabel?: string
    timeLabel?: string
    text?: string
    metric?: ChatHealthMetricPayload | null
    media?: MediaFile | null
  }>(),
  {
    kind: 'text',
    isMine: false,
    showMeta: true,
    senderLabel: '',
    timeLabel: '',
    text: '',
    metric: null,
    media: null,
  },
)
</script>

<template>
  <div class="bubble" :class="{ mine: isMine, 'has-metric': kind === 'health_metric' && !!metric, 'has-media': !!media?.kind }">
    <div v-if="showMeta" class="bubble-meta">
      <span>{{ senderLabel }}</span>
      <span>{{ timeLabel }}</span>
    </div>

    <ChatAttachment v-if="media?.kind" :media="media" />

    <!-- 健康指标卡片 -->
    <ChatHealthMetricCard v-else-if="kind === 'health_metric' && metric" :payload="metric" />

    <!-- 以下类型仅架构占位，有真实 payload 时再渲染 -->
    <div v-else-if="kind === 'image'" class="bubble-placeholder">[图片消息]</div>
    <div v-else-if="kind === 'diet'" class="bubble-placeholder">{{ text || '[饮食记录]' }}</div>
    <div v-else-if="kind === 'care_plan'" class="bubble-placeholder">{{ text || '[管理方案]' }}</div>
    <div v-else-if="kind === 'followup'" class="bubble-placeholder">{{ text || '[随访提醒]' }}</div>

    <!-- 默认文本 -->
    <div v-else class="bubble-text">{{ text }}</div>
  </div>
</template>

<style scoped>
.bubble {
  max-width: 70%;
  padding: 10px 14px;
  border-radius: 16px;
  border-top-left-radius: 6px;
  background: #fff;
  border: 1px solid #eef2f7;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
  box-sizing: border-box;
}
.bubble.mine {
  border-top-left-radius: 16px;
  border-top-right-radius: 6px;
  background: #eff6ff;
  border-color: #dbeafe;
}
.bubble.has-metric,
.bubble.mine.has-metric {
  max-width: 88%;
  padding: 0;
  background: transparent;
  border-color: transparent;
  box-shadow: none;
}
.bubble-meta {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 10px;
  font-size: 11px;
  line-height: 1.2;
  color: #94a3b8; /* slate-400 */
  margin-bottom: 4px;
}
.bubble-meta span:last-child {
  flex: none;
  font-size: 11px;
  font-weight: 500;
  color: #94a3b8;
  letter-spacing: 0.01em;
}
.bubble.has-metric .bubble-meta {
  padding: 0 4px 6px;
}
.bubble-text {
  font-size: 14px;
  color: #1e293b;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-word;
}
.bubble-placeholder {
  font-size: 13px;
  color: #64748b;
  line-height: 1.45;
}
</style>
