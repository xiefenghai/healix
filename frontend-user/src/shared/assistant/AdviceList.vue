<script setup lang="ts">
import type { AssistantAdvice } from './assistant-api'

defineProps<{
  items: AssistantAdvice[]
  status: 'loading' | 'ready' | 'error'
}>()

const emit = defineEmits<{
  (e: 'retry'): void
  (e: 'record'): void
  (e: 'ask', item: AssistantAdvice): void
}>()

function sourceText(a: AssistantAdvice): string {
  if (a.sourceLabel) return a.sourceLabel
  return a.personalized === false ? '通用建议' : '基于你的记录'
}
function isHigh(a: AssistantAdvice): boolean {
  return a.priority === 'P1' || a.priority === 'HIGH'
}
</script>

<template>
  <section class="advices" aria-labelledby="as-advice-title">
    <div class="hd">
      <h2 id="as-advice-title">今日健康小建议</h2>
    </div>

    <div v-if="status === 'loading'" class="skel-wrap" aria-busy="true" aria-label="加载中">
      <i class="as-skel s1" />
      <i class="as-skel s2" />
    </div>

    <div v-else-if="status === 'error'" class="state">
      <p>建议暂时没加载出来</p>
      <button type="button" class="btn ghost" @click="emit('retry')">重试</button>
    </div>

    <div v-else-if="!items.length" class="state">
      <p class="t">还没有足够的个人记录</p>
      <p class="s">记几条体重、血压或睡眠，这里就会出现针对你的建议。</p>
      <button type="button" class="btn solid" @click="emit('record')">去记录</button>
    </div>

    <ul v-else class="list">
      <li v-for="a in items" :key="a.id" class="item" :class="{ general: a.personalized === false }">
        <div class="meta">
          <span class="src">{{ sourceText(a) }}</span>
          <span v-if="isHigh(a)" class="prio">优先关注</span>
        </div>
        <h3>{{ a.title }}</h3>
        <p v-if="a.body" class="body">{{ a.body }}</p>
        <button type="button" class="ask" @click="emit('ask', a)">问问健康助手 ›</button>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.advices {
  margin: 14px var(--as-gutter) 0;
}
.hd h2 {
  margin: 0 0 10px;
  padding: 0 2px;
  font-size: 16px;
  font-weight: 800;
  color: var(--as-ink);
}
.list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 8px;
}
.item {
  position: relative;
  padding: 14px 16px 12px 19px;
  border-radius: var(--as-radius);
  background: var(--as-card);
  box-shadow: var(--as-elev);
  overflow: hidden;
}
/* 左侧色条：个人建议用 Brand，通用建议用 Accent */
.item::before {
  content: '';
  position: absolute;
  left: 0;
  top: 12px;
  bottom: 12px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--as-brand);
}
.item.general::before {
  background: var(--as-accent);
}
.meta {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 4px;
}
.src {
  font-size: 11px;
  font-weight: 700;
  color: var(--as-brand-deep);
}
.item.general .src {
  color: var(--as-accent);
}
.prio {
  padding: 0 6px;
  border-radius: 6px;
  background: var(--as-warn-soft);
  color: var(--as-warn-text);
  font-size: 11px;
  font-weight: 700;
}
h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  line-height: 1.4;
  color: var(--as-ink);
}
.body {
  margin: 4px 0 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--as-muted);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.ask {
  margin: 8px 0 0;
  padding: 0;
  border: 0;
  background: none;
  font-size: 12px;
  font-weight: 700;
  color: var(--as-accent);
  cursor: pointer;
}
.state {
  padding: 18px 16px;
  border-radius: var(--as-radius);
  background: var(--as-card);
  box-shadow: var(--as-elev);
  text-align: center;
}
.state p {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--as-muted);
}
.state .t {
  font-size: 14px;
  font-weight: 700;
  color: var(--as-ink);
}
.state .s {
  margin-top: 4px;
}
.btn {
  margin-top: 12px;
  height: 36px;
  padding: 0 20px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
}
.btn.solid {
  border: 0;
  background: var(--as-brand);
  color: #fff;
}
.btn.ghost {
  border: 1px solid var(--as-line);
  background: var(--as-card);
  color: var(--as-ink);
}
.skel-wrap {
  display: grid;
  gap: 8px;
}
.s1 {
  height: 86px;
  border-radius: var(--as-radius);
}
.s2 {
  height: 72px;
  border-radius: var(--as-radius);
}
</style>
