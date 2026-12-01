<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  CARE_PLAN_CHECKIN_STATUS_LABELS,
  CARE_PLAN_TASK_CATEGORY_LABELS,
  CARE_PLAN_TIME_SLOT_LABELS,
  formatCarePlanLabel,
} from '../../shared/care-plan-labels'

const props = withDefaults(
  defineProps<{
    rows?: any[]
    loading?: boolean
    /** 每日应完成任务数（启用中的执行任务）；用于完成率分母 */
    expectedDaily?: number
    /** 方案生效日起（publishedAt），用于把「近 N 天」裁成真实已运行天数 */
    planStartedAt?: string | null
    /** 方案周期天数；分母不超过周期上限 */
    horizonDays?: number | null
  }>(),
  { expectedDaily: 0, planStartedAt: null, horizonDays: null },
)

const emit = defineEmits<{
  changeRange: [days: 7 | 30 | 90]
}>()

type RangeKey = 7 | 30 | 90
const rangeDays = ref<RangeKey>(7)

const rangeTabs: Array<{ days: RangeKey; label: string }> = [
  { days: 7, label: '近 7 天' },
  { days: 30, label: '近 30 天' },
  { days: 90, label: '近 90 天' },
]

watch(rangeDays, (d, prev) => {
  if (prev === undefined || d === prev) return
  emit('changeRange', d)
})

function ymdDaysAgo(days: number) {
  const d = new Date()
  d.setHours(0, 0, 0, 0)
  d.setDate(d.getDate() - (days - 1))
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

const filteredRows = computed(() => {
  const from = ymdDaysAgo(rangeDays.value)
  const list = Array.isArray(props.rows) ? props.rows : []
  return list
    .filter((r) => {
      const day = String(r?.checkinDate || '').slice(0, 10)
      return !day || day >= from
    })
    .slice()
    .sort((a, b) => {
      const da = `${a?.checkinDate || ''} ${a?.checkedAt || a?.createdAt || ''}`
      const db = `${b?.checkinDate || ''} ${b?.checkedAt || b?.createdAt || ''}`
      return db.localeCompare(da)
    })
})

/** 今天相对起始日已过的自然日数（含首尾）；无效则 null */
function elapsedDaysInclusive(startedAt?: string | null): number | null {
  const ymd = String(startedAt || '').slice(0, 10)
  if (!/^\d{4}-\d{2}-\d{2}$/.test(ymd)) return null
  const start = new Date(`${ymd}T00:00:00`)
  if (Number.isNaN(start.getTime())) return null
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  const diff = Math.floor((today.getTime() - start.getTime()) / 86400000) + 1
  return diff > 0 ? diff : 0
}

/**
 * 应统计天数 = min(所选近 N 天, 方案已生效天数, 方案周期天数)。
 * 例：周期 14 天、每日 9 任务 → 整周期分母 126；近 7 天且已跑满 7 天 → 63。
 */
const effectiveDays = computed(() => {
  let days: number = rangeDays.value
  const elapsed = elapsedDaysInclusive(props.planStartedAt)
  if (elapsed != null) days = Math.min(days, elapsed)
  const horizon = Number(props.horizonDays)
  if (Number.isFinite(horizon) && horizon > 0) days = Math.min(days, horizon)
  return Math.max(0, days)
})

/**
 * 完成率：分子=时段内 DONE 次数；分母=每日应完成数 × 真实生效天数。
 * 若无应完成总数（后端只回历史打卡），降级为「累计打卡」，禁止 done/done=100%。
 */
const stats = computed(() => {
  const rows = filteredRows.value
  const done = rows.filter((r) => String(r?.status || '').toUpperCase() === 'DONE').length
  const daily = Number(props.expectedDaily) || 0
  const days = effectiveDays.value
  const expected = daily > 0 && days > 0 ? daily * days : 0
  if (expected > 0) {
    const pct = Math.min(100, Math.max(0, Math.round((done / expected) * 100)))
    return { mode: 'rate' as const, done, total: expected, pct }
  }
  return { mode: 'cumulative' as const, done, total: null, pct: null }
})

/** pathLength=100 时用 dasharray 表达百分比；与 stroke-dashoffset 等价且随 pct 动态变化 */
const ringDash = computed(() => {
  if (stats.value.mode !== 'rate' || stats.value.pct == null) return '0 100'
  const pct = Math.min(100, Math.max(0, stats.value.pct))
  return `${pct} 100`
})

const ringAria = computed(() => {
  if (stats.value.mode === 'rate') {
    return `完成 ${stats.value.done} / ${stats.value.total}，完成率 ${stats.value.pct}%`
  }
  return `累计打卡 ${stats.value.done} 项，近${effectiveDays.value || rangeDays.value}天记录`
})

function timeText(row: any): string {
  const raw = String(row?.checkedAt || row?.createdAt || row?.updatedAt || '').trim()
  if (raw) {
    const m = raw.match(/(\d{4}-\d{2}-\d{2})[T\s](\d{2}:\d{2})/)
    if (m) return `${m[1].replace(/-/g, '.')} ${m[2]}`
  }
  const day = String(row?.checkinDate || '').slice(0, 10)
  if (day) return day.replace(/-/g, '.')
  return ''
}

function isDone(row: any) {
  return String(row?.status || '').toUpperCase() === 'DONE'
}
</script>

<template>
  <section class="checkins-page" aria-label="打卡详情">
    <header class="sec-hd">
      <span class="sec-ico" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none">
          <rect x="3.5" y="5" width="17" height="15" rx="2.5" stroke="currentColor" stroke-width="1.8" />
          <path d="M8 3.5v3M16 3.5v3M3.5 9.5h17" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
        </svg>
      </span>
      <h3>打卡详情</h3>
    </header>

    <div class="range-tabs" role="tablist" aria-label="时间范围">
      <button
        v-for="t in rangeTabs"
        :key="t.days"
        type="button"
        class="range-tab"
        :class="{ on: rangeDays === t.days }"
        role="tab"
        :aria-selected="rangeDays === t.days"
        @click="rangeDays = t.days"
      >
        {{ t.label }}
      </button>
    </div>

    <div class="stats-card" role="img" :aria-label="ringAria">
      <div class="stats-ring">
        <svg viewBox="0 0 120 120" aria-hidden="true">
          <circle class="track" cx="60" cy="60" r="46" />
          <circle
            class="prog"
            cx="60"
            cy="60"
            r="46"
            pathLength="100"
            :stroke-dasharray="ringDash"
            transform="rotate(-90 60 60)"
          />
        </svg>
        <div class="stats-mid">
          <template v-if="stats.mode === 'rate'">
            <strong>{{ stats.done }} <small>/ {{ stats.total }}</small></strong>
            <span>完成率 {{ stats.pct }}%</span>
          </template>
          <template v-else>
            <strong>累计打卡 {{ stats.done }} 项</strong>
            <span>近{{ effectiveDays || rangeDays }}天记录</span>
          </template>
        </div>
      </div>
    </div>

    <van-loading v-if="loading" vertical class="loading">加载中</van-loading>
    <van-empty v-else-if="!filteredRows.length" description="该时段暂无打卡记录" image-size="56" />
    <div v-else class="log-list">
      <article
        v-for="row in filteredRows"
        :key="row.id || `${row.checkinDate}-${row.taskId}-${row.timeSlot}`"
        class="log-item"
      >
        <span class="log-dot" :class="{ done: isDone(row) }" aria-hidden="true">
          <svg v-if="isDone(row)" viewBox="0 0 16 16" fill="none">
            <path d="M3.5 8.2l3 3 6-6.5" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </span>
        <div class="log-body">
          <div class="log-top">
            <strong>{{ row.taskTitle || '任务' }}</strong>
            <em>{{ timeText(row) }}</em>
          </div>
          <p class="log-meta">
            {{
              [
                formatCarePlanLabel(CARE_PLAN_TASK_CATEGORY_LABELS, row.taskCategory),
                formatCarePlanLabel(CARE_PLAN_TIME_SLOT_LABELS, row.timeSlot),
                formatCarePlanLabel(CARE_PLAN_CHECKIN_STATUS_LABELS, row.status),
              ]
                .filter(Boolean)
                .join(' · ')
            }}
          </p>
          <p v-if="row.note" class="log-note">{{ row.note }}</p>
        </div>
      </article>
    </div>
  </section>
</template>

<style scoped>
.checkins-page {
  padding: 12px 16px 20px;
  box-sizing: border-box;
}
.sec-hd {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}
.sec-hd h3 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: #0f172a;
}
.sec-ico {
  width: 28px;
  height: 28px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  background: #ecfdf5;
  color: #059669;
}
.sec-ico svg {
  width: 15px;
  height: 15px;
  display: block;
}

.range-tabs {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}
.range-tab {
  border: 0;
  background: #f1f5f9;
  color: #64748b;
  border-radius: 999px;
  padding: 8px 14px;
  font-size: 13px;
  font-weight: 600;
  font-family: inherit;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.range-tab.on {
  background: #d1fae5;
  color: #047857;
  font-weight: 700;
}

.stats-card {
  padding: 18px 16px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
  display: flex;
  justify-content: center;
  margin-bottom: 12px;
  box-sizing: border-box;
}
.stats-ring {
  position: relative;
  width: 140px;
  height: 140px;
}
.stats-ring svg {
  width: 140px;
  height: 140px;
  display: block;
}
.stats-ring .track {
  fill: none;
  stroke: #eef2f6;
  stroke-width: 10;
}
.stats-ring .prog {
  fill: none;
  stroke: #10b981;
  stroke-width: 10;
  stroke-linecap: round;
  transition: stroke-dasharray 0.35s ease;
}
.stats-mid {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  pointer-events: none;
}
.stats-mid strong {
  font-size: 26px;
  font-weight: 800;
  color: #0f172a;
  letter-spacing: -0.03em;
  line-height: 1;
}
.stats-mid small {
  font-size: 14px;
  font-weight: 600;
  color: #94a3b8;
}
.stats-mid span {
  font-size: 12px;
  font-weight: 600;
  color: #64748b;
}

.loading {
  padding: 28px 0;
}
.log-list {
  background: #fff;
  border-radius: 16px;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
  padding: 4px 14px;
  box-sizing: border-box;
}
.log-item {
  display: flex;
  gap: 12px;
  padding: 14px 0;
}
.log-item + .log-item {
  border-top: 1px solid #f1f5f9;
}
.log-dot {
  flex: none;
  width: 22px;
  height: 22px;
  margin-top: 2px;
  border-radius: 50%;
  border: 2px solid #cbd5e1;
  background: #fff;
  color: #fff;
  display: grid;
  place-items: center;
  box-sizing: border-box;
}
.log-dot.done {
  border-color: #10b981;
  background: #10b981;
}
.log-dot svg {
  width: 12px;
  height: 12px;
  display: block;
}
.log-body {
  flex: 1;
  min-width: 0;
}
.log-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
}
.log-top strong {
  font-size: 14px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.35;
}
.log-top em {
  flex: none;
  font-style: normal;
  font-size: 12px;
  font-weight: 500;
  color: #94a3b8;
}
.log-meta {
  margin: 4px 0 0;
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.4;
}
.log-note {
  margin: 6px 0 0;
  font-size: 13px;
  color: #475569;
  line-height: 1.45;
}
</style>
