<script setup lang="ts">
import { computed } from 'vue'
import type { AssistantAdvice } from './assistant-api'

const props = defineProps<{
  items: AssistantAdvice[]
  status: 'loading' | 'ready' | 'error'
}>()

const emit = defineEmits<{
  (e: 'retry'): void
  (e: 'record'): void
  (e: 'ask', item: AssistantAdvice): void
}>()

/** 设计稿：单条建议卡，取首条个人建议 */
const primary = computed(() => props.items[0] || null)

const tipText = computed(() => {
  const a = primary.value
  if (!a) return ''
  const body = (a.body || '').trim()
  if (body) return body
  return a.title
})
</script>

<template>
  <section class="advices" aria-labelledby="as-advice-title">
    <div v-if="status === 'loading'" class="skel" aria-busy="true" aria-label="加载中" />

    <div v-else-if="status === 'error'" class="card state">
      <p>建议暂时没加载出来</p>
      <button type="button" class="link" @click="emit('retry')">重试</button>
    </div>

    <div v-else-if="!primary" class="card state">
      <p>记几条体重、血压或睡眠，这里就会出现针对你的建议。</p>
      <button type="button" class="link" @click="emit('record')">去记录 ›</button>
    </div>

    <button
      v-else
      type="button"
      class="card tip"
      :aria-labelledby="'as-advice-title'"
      @click="emit('ask', primary)"
    >
      <div class="hd">
        <h2 id="as-advice-title" class="pill">🔥 今日健康小建议</h2>
        <span class="chev" aria-hidden="true">›</span>
      </div>
      <p class="body">{{ tipText }}</p>
    </button>
  </section>
</template>

<style scoped>
.advices {
  position: relative;
  z-index: 3;
  margin: 0 var(--as-gutter) 0;
}
.card {
  position: relative;
  z-index: 3;
  width: 100%;
  padding: 14px 16px;
  border: 1px solid #edf1f5;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 2px 12px rgba(16, 42, 67, 0.05);
  text-align: left;
  font-family: inherit;
}
.tip {
  display: block;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.tip:active {
  transform: scale(0.99);
}
.hd {
  display: flex;
  align-items: center;
  gap: 8px;
}
.pill {
  margin: 0;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  border-radius: 999px;
  background: #e6f7f1;
  color: #239b72;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.2;
  white-space: nowrap;
}
.chev {
  margin-left: auto;
  color: #94a3b8;
  font-size: 18px;
  font-weight: 500;
  line-height: 1;
}
.body {
  margin: 10px 0 0;
  font-size: 13px;
  line-height: 1.55;
  color: #6b7280;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.state {
  text-align: center;
}
.state p {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  color: #64748b;
}
.link {
  margin-top: 10px;
  padding: 0;
  border: 0;
  background: none;
  color: #239b72;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
  font-family: inherit;
}
.skel {
  height: 88px;
  border-radius: 16px;
  background: #e9eef2;
}
</style>
