<script setup lang="ts">
import type { AssistantTrendCard } from './assistant-api'

defineProps<{
  cards: AssistantTrendCard[]
  status: 'loading' | 'ready' | 'error'
}>()

const emit = defineEmits<{
  (e: 'retry'): void
  (e: 'record'): void
  (e: 'open', card: AssistantTrendCard): void
}>()

function fmt(n: number): string {
  return Number.isInteger(n) ? String(n) : String(Math.round(n * 10) / 10)
}

/** 主数值：血压成对展示，其余取 latest；没有值返回 null */
function mainValue(c: AssistantTrendCard): string | null {
  if (c.systolic != null && c.diastolic != null) return `${fmt(c.systolic)}/${fmt(c.diastolic)}`
  if (c.latest != null) return fmt(c.latest)
  return null
}

function deltaText(c: AssistantTrendCard): string {
  const d = c.delta
  const unit = c.unit ?? ''
  if (c.direction === 'FLAT') return '近 7 天基本持平'
  if (c.direction === 'UP' && d != null) return `近 7 天上升 ${fmt(Math.abs(d))}${unit}`
  if (c.direction === 'DOWN' && d != null) return `近 7 天下降 ${fmt(Math.abs(d))}${unit}`
  if (c.direction === 'UP') return '近 7 天有所上升'
  if (c.direction === 'DOWN') return '近 7 天有所下降'
  return ''
}

/** 变化文案：较早的记录不称「近期变化」；点数不足不画方向 */
function note(c: AssistantTrendCard): string {
  if (c.stale) return ''
  if (!c.sufficient || c.direction === 'UNKNOWN') return '再记一次就能看变化'
  return deltaText(c)
}

function refText(c: AssistantTrendCard): string {
  const f = (c.refFlag || '').toUpperCase()
  if (f === 'H' || f === 'HIGH') return '高于参考范围'
  if (f === 'L' || f === 'LOW') return '低于参考范围'
  return ''
}

/** 迷你折线：点数不足或记录较早时不画 */
function spark(c: AssistantTrendCard): string {
  if (!c.sufficient || c.stale || c.points.length < 2) return ''
  const w = 64
  const h = 24
  const vals = c.points.map((p) => p.value)
  const min = Math.min(...vals)
  const max = Math.max(...vals)
  const span = max - min || 1
  return c.points
    .map((p, i) => {
      const x = (i / (c.points.length - 1)) * w
      const y = h - 2 - ((p.value - min) / span) * (h - 4)
      return `${x.toFixed(1)},${y.toFixed(1)}`
    })
    .join(' ')
}
</script>

<template>
  <section class="trends" aria-labelledby="as-trend-title">
    <div class="hd">
      <h2 id="as-trend-title">健康趋势</h2>
      <span class="sub">近 7 天</span>
    </div>

    <div v-if="status === 'loading'" class="scroll" aria-busy="true" aria-label="加载中">
      <i class="as-skel sk" />
      <i class="as-skel sk" />
      <i class="as-skel sk" />
    </div>

    <div v-else-if="status === 'error'" class="state">
      <p>趋势暂时没加载出来</p>
      <button type="button" class="btn ghost" @click="emit('retry')">重试</button>
    </div>

    <div v-else-if="!cards.length" class="state">
      <p class="t">还没有可展示的趋势</p>
      <p class="s">记录一次体重或血压，就能在这里看到变化。</p>
      <button type="button" class="btn solid" @click="emit('record')">去记录</button>
    </div>

    <div v-else class="scroll">
      <button v-for="c in cards" :key="c.metric" type="button" class="card" @click="emit('open', c)">
        <span class="name">{{ c.title }}</span>
        <span v-if="mainValue(c)" class="val">
          <b>{{ mainValue(c) }}</b>
          <em v-if="c.unit">{{ c.unit }}</em>
        </span>
        <span v-else class="val empty">暂无记录</span>

        <svg v-if="spark(c)" class="spark" viewBox="0 0 64 24" aria-hidden="true">
          <polyline :points="spark(c)" />
        </svg>

        <span v-if="c.stale" class="pill stale">较早的记录</span>
        <span v-else-if="note(c)" class="note">{{ note(c) }}</span>
        <span v-if="refText(c)" class="pill ref">{{ refText(c) }}</span>
      </button>
    </div>
  </section>
</template>

<style scoped>
.trends {
  margin: 12px 0 0;
}
.hd {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin: 0 calc(var(--as-gutter) + 2px) 8px;
}
.hd h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 800;
  color: var(--as-ink);
}
.sub {
  font-size: 12px;
  color: var(--as-muted);
}
.scroll {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  padding: 0 var(--as-gutter);
  scrollbar-width: none;
  -webkit-overflow-scrolling: touch;
}
.scroll::-webkit-scrollbar {
  display: none;
}
.card {
  flex: none;
  width: 142px;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding: 12px;
  border: 0;
  border-radius: var(--as-radius);
  background: var(--as-card);
  box-shadow: var(--as-elev);
  text-align: left;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.card:active {
  transform: scale(0.98);
}
.name {
  font-size: 12px;
  font-weight: 600;
  color: var(--as-muted);
}
.val {
  display: flex;
  align-items: baseline;
  gap: 3px;
  color: var(--as-ink);
}
.val b {
  font-size: 22px;
  font-weight: 800;
  line-height: 1.2;
}
.val em {
  font-style: normal;
  font-size: 11px;
  color: var(--as-muted);
}
.val.empty {
  font-size: 13px;
  font-weight: 600;
  color: var(--as-subtle);
}
.spark {
  width: 64px;
  height: 24px;
  fill: none;
  stroke: var(--as-accent);
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.note {
  font-size: 11px;
  line-height: 1.4;
  color: var(--as-muted);
}
.pill {
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
}
.pill.stale {
  background: #eef2f6;
  color: var(--as-muted);
}
.pill.ref {
  background: var(--as-warn-soft);
  color: var(--as-warn-text);
}
.sk {
  flex: none;
  width: 142px;
  height: 110px;
  border-radius: var(--as-radius);
}
.state {
  margin: 0 var(--as-gutter);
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
</style>
