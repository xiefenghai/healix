<script setup lang="ts">
import { computed } from 'vue'
import type { AssistantTrendCard } from './assistant-api'

const props = defineProps<{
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

function mainValue(c: AssistantTrendCard): string | null {
  if (c.systolic != null && c.diastolic != null) return `${fmt(c.systolic)}/${fmt(c.diastolic)}`
  if (c.latest != null) return fmt(c.latest)
  return null
}

function dirMark(c: AssistantTrendCard): 'up' | 'down' | 'flat' | '' {
  if (c.stale || !c.sufficient) return ''
  if (c.direction === 'UP') return 'up'
  if (c.direction === 'DOWN') return 'down'
  if (c.direction === 'FLAT') return 'flat'
  return ''
}

function isAbnormalFlag(flag: string | null | undefined): boolean {
  const f = (flag || '').toUpperCase()
  if (!f || f === 'N' || f === 'NORMAL' || f === 'IN_RANGE') return false
  return true
}

function isBpMetric(c: AssistantTrendCard): boolean {
  const m = (c.metric || c.title || '').toUpperCase()
  return m.includes('BP') || m.includes('BLOOD_PRESSURE') || (c.title || '').includes('血压')
}

const statusTone = computed<'good' | 'warn' | 'none'>(() => {
  if (!props.cards.length) return 'none'
  const anyAbn = props.cards.some((c) => isAbnormalFlag(c.refFlag))
  if (anyAbn) return 'warn'
  const known = props.cards.some((c) => {
    const f = (c.refFlag || '').toUpperCase()
    return !!f
  })
  return known ? 'good' : 'none'
})

const statusText = computed(() => {
  if (statusTone.value === 'warn') {
    const bp = props.cards.find((c) => isBpMetric(c) && isAbnormalFlag(c.refFlag))
    if (bp) return '近期血压偏高 · 建议关注'
    return '近期指标异常 · 建议关注'
  }
  if (statusTone.value === 'good') return '近期测量平稳'
  return ''
})

const chartCard = computed(() => props.cards.find((c) => c.sufficient && c.points.length >= 2) || null)

type Pt = { x: number; y: number }

function chartPoints(): Pt[] {
  const c = chartCard.value
  if (!c) return []
  const w = 160
  const h = 72
  const vals = c.points.map((p) => p.value)
  const min = Math.min(...vals)
  const max = Math.max(...vals)
  const span = max - min || 1
  return c.points.map((p, i) => {
    const x = c.points.length === 1 ? w / 2 : (i / (c.points.length - 1)) * w
    const y = h - 8 - ((p.value - min) / span) * (h - 18)
    return { x, y }
  })
}

/** Catmull-Rom → 三次贝塞尔，平滑呼吸感折线 */
const smoothLine = computed(() => {
  const pts = chartPoints()
  if (pts.length < 2) return ''
  if (pts.length === 2) {
    return `M ${pts[0].x.toFixed(1)} ${pts[0].y.toFixed(1)} L ${pts[1].x.toFixed(1)} ${pts[1].y.toFixed(1)}`
  }
  let d = `M ${pts[0].x.toFixed(1)} ${pts[0].y.toFixed(1)}`
  for (let i = 0; i < pts.length - 1; i++) {
    const p0 = pts[i - 1] || pts[i]
    const p1 = pts[i]
    const p2 = pts[i + 1]
    const p3 = pts[i + 2] || p2
    const cp1x = p1.x + (p2.x - p0.x) / 6
    const cp1y = p1.y + (p2.y - p0.y) / 6
    const cp2x = p2.x - (p3.x - p1.x) / 6
    const cp2y = p2.y - (p3.y - p1.y) / 6
    d += ` C ${cp1x.toFixed(1)} ${cp1y.toFixed(1)}, ${cp2x.toFixed(1)} ${cp2y.toFixed(1)}, ${p2.x.toFixed(1)} ${p2.y.toFixed(1)}`
  }
  return d
})

const areaPath = computed(() => {
  const pts = chartPoints()
  if (!smoothLine.value || !pts.length) return ''
  const last = pts[pts.length - 1]
  const first = pts[0]
  return `${smoothLine.value} L ${last.x.toFixed(1)} 72 L ${first.x.toFixed(1)} 72 Z`
})

const dots = computed(() => chartPoints())

function openFirst() {
  const c = props.cards[0]
  if (c) emit('open', c)
}
</script>

<template>
  <section class="trends" aria-labelledby="as-trend-title">
    <div class="hd">
      <h2 id="as-trend-title">健康趋势</h2>
      <button type="button" class="more" @click="openFirst">查看详情 ›</button>
    </div>

    <div v-if="status === 'loading'" class="panel skel" aria-busy="true" aria-label="加载中" />

    <div v-else-if="status === 'error'" class="panel state">
      <p>趋势暂时没加载出来</p>
      <button type="button" class="link" @click="emit('retry')">重试</button>
    </div>

    <div v-else-if="!cards.length" class="panel state">
      <p>记录一次体重或血压，就能在这里看到变化。</p>
      <button type="button" class="link" @click="emit('record')">去记录 ›</button>
    </div>

    <div v-else class="panel">
      <div v-if="statusText" class="badge" :class="statusTone">{{ statusText }}</div>

      <div class="body">
        <div class="chart" aria-hidden="true">
          <svg v-if="smoothLine" viewBox="0 0 160 72" preserveAspectRatio="none">
            <defs>
              <linearGradient id="asTrendFill" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stop-color="#239B72" stop-opacity="0.22" />
                <stop offset="100%" stop-color="#239B72" stop-opacity="0" />
              </linearGradient>
            </defs>
            <path :d="areaPath" fill="url(#asTrendFill)" />
            <path
              :d="smoothLine"
              fill="none"
              stroke="#239B72"
              stroke-width="2.4"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
            <circle
              v-for="(p, i) in dots"
              :key="i"
              :cx="p.x"
              :cy="p.y"
              r="3.5"
              fill="#fff"
              stroke="#239B72"
              stroke-width="1.8"
            />
          </svg>
          <div v-else class="chart-empty">暂无曲线</div>
        </div>

        <ul class="metrics">
          <li v-for="c in cards.slice(0, 3)" :key="c.metric">
            <button type="button" class="metric" @click="emit('open', c)">
              <span class="name">{{ c.title }}</span>
              <span class="val-row">
                <b v-if="mainValue(c)">{{ mainValue(c) }}</b>
                <b v-else class="muted">—</b>
                <em v-if="c.unit && mainValue(c)">{{ c.unit }}</em>
                <i v-if="dirMark(c) === 'up'" class="dir up">↑</i>
                <i v-else-if="dirMark(c) === 'down'" class="dir down">↓</i>
                <i v-else-if="dirMark(c) === 'flat'" class="dir flat">—</i>
              </span>
            </button>
          </li>
        </ul>
      </div>
    </div>
  </section>
</template>

<style scoped>
.trends {
  margin: 18px var(--as-gutter) 0;
}
.hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 2px 10px;
}
.hd h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: #102a43;
}
.more {
  border: 0;
  background: none;
  padding: 0;
  font-size: 12px;
  font-weight: 600;
  color: #94a3b8;
  cursor: pointer;
  font-family: inherit;
}
.panel {
  padding: 14px 14px 12px;
  border: 1px solid #edf1f5;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 2px 10px rgba(16, 42, 67, 0.03);
}
.badge {
  display: inline-flex;
  align-items: center;
  margin-bottom: 10px;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
}
.badge.good {
  background: #ecfdf5;
  color: #059669;
}
.badge.warn {
  background: #fffbeb;
  color: #d97706;
}
.body {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.chart {
  flex: 1.15;
  min-width: 0;
  height: 96px;
  border-radius: 12px;
  background: linear-gradient(180deg, #f0fdf7 0%, #fff 100%);
  overflow: hidden;
  display: flex;
  align-items: center;
}
.chart svg {
  display: block;
  width: 100%;
  height: 100%;
}
.chart-empty {
  width: 100%;
  height: 100%;
  display: grid;
  place-items: center;
  font-size: 12px;
  color: #94a3b8;
}
.metrics {
  flex: 0.95;
  list-style: none;
  margin: 0;
  padding: 2px 0;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 0;
  min-height: 96px;
  box-sizing: border-box;
}
.metric {
  width: 100%;
  min-height: 30px;
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0;
  border: 0;
  background: none;
  text-align: left;
  cursor: pointer;
  font-family: inherit;
}
.name {
  flex: none;
  width: 2.5em;
  font-size: 12px;
  font-weight: 600;
  color: #94a3b8;
  line-height: 1.2;
}
.val-row {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  line-height: 1.2;
}
.val-row b {
  font-size: 15px;
  font-weight: 800;
  color: #102a43;
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
}
.val-row b.muted {
  color: #cbd5e1;
}
.val-row em {
  font-style: normal;
  font-size: 11px;
  color: #94a3b8;
  line-height: 1.2;
}
.dir {
  flex: none;
  width: 12px;
  text-align: center;
  font-style: normal;
  font-size: 12px;
  font-weight: 800;
  margin-left: 2px;
  line-height: 1;
}
.dir.up { color: #239b72; }
.dir.down { color: #f59e0b; }
.dir.flat { color: #94a3b8; }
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
  height: 132px;
  background: #e9eef2;
}
</style>
