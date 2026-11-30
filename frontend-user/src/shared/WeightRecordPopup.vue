<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { showToast } from 'vant'
import { api } from '../api/http'
import { patientStore } from './patient-store'
import { vitalPlausibilityError } from './metric-ranges'

const props = defineProps<{
  show: boolean
  /** 选中记录日 YYYY-MM-DD，默认今天 */
  recordDate?: string
}>()

const emit = defineEmits<{
  'update:show': [boolean]
  saved: []
}>()

const MIN_KG = 30
const MAX_KG = 200
const STEP = 0.1
/** 每 0.1kg 对应像素 */
const PX_PER_STEP = 10

const weight = ref(70)
const note = ref('')
const period = ref('')
const saving = ref(false)
const lastWeight = ref<number | null>(null)
const targetWeight = ref<number | null>(null)

const now = new Date()
const timeLabel = ref(formatTimeLabel(now))
const recordedLocal = ref(toLocalInput(now))

const dateOpen = ref(false)
const timeOpen = ref(false)
const datePickerValue = ref<string[]>([])
const timePickerValue = ref<string[]>(['12', '00'])

const PERIODS = [
  { key: 'FASTING', label: '空腹晨起' },
  { key: 'PRE_MEAL', label: '餐前' },
  { key: 'POSTPRANDIAL', label: '餐后' },
  { key: 'BEDTIME', label: '睡前' },
] as const

const patientName = computed(() => patientStore.currentPatient.value.name)

const feedback = computed(() => {
  const cur = round1(weight.value)
  const last = lastWeight.value
  const target = targetWeight.value
  const parts: string[] = []
  if (last != null && Number.isFinite(last)) {
    const delta = round1(cur - last)
    if (delta === 0) parts.push(`较上次(${formatKg(last)}) 持平`)
    else if (delta < 0) parts.push(`较上次(${formatKg(last)}) 下降 ${formatKg(Math.abs(delta))}kg`)
    else parts.push(`较上次(${formatKg(last)}) 上升 ${formatKg(delta)}kg`)
  }
  if (target != null && Number.isFinite(target)) {
    const gap = round1(cur - target)
    if (gap > 0) parts.push(`距目标 ${formatKg(target)}kg 还差 ${formatKg(gap)}kg`)
    else if (gap < 0) parts.push(`已低于目标 ${formatKg(target)}kg（${formatKg(Math.abs(gap))}kg）`)
    else parts.push(`已达到目标 ${formatKg(target)}kg`)
  }
  if (!parts.length) return '本次将作为初始体重参考'
  return parts.join(' · ')
})

const rulerOffset = computed(() => {
  const steps = (weight.value - MIN_KG) / STEP
  return -steps * PX_PER_STEP
})

const trackWidth = computed(() => ((MAX_KG - MIN_KG) / STEP) * PX_PER_STEP)

const ticks = computed(() => {
  const list: { kg: number; major: boolean; label?: string }[] = []
  const steps = Math.round((MAX_KG - MIN_KG) / STEP)
  for (let i = 0; i <= steps; i++) {
    const kg = round1(MIN_KG + i * STEP)
    const tenths = Math.round(kg * 10) % 10
    const labelMajor = tenths === 0
    list.push({
      kg,
      major: tenths === 0 || tenths === 5,
      label: labelMajor ? String(Math.round(kg)) : undefined,
    })
  }
  return list
})

let dragging = false
let startX = 0
let startWeight = 70
let rulerEl: HTMLElement | null = null

watch(
  () => props.show,
  async (v) => {
    if (!v) return
    note.value = ''
    period.value = ''
    const base = props.recordDate ? parseYmd(props.recordDate) : new Date()
    const n = new Date()
    base.setHours(n.getHours(), n.getMinutes(), 0, 0)
    recordedLocal.value = toLocalInput(base)
    timeLabel.value = formatTimeLabel(base)
    await loadContext()
    await nextTick()
  },
)

async function loadContext() {
  lastWeight.value = null
  targetWeight.value = null
  try {
    const [latest, hist, plan] = await Promise.all([
      api<{ data: Array<{ metricType?: string; value?: number | string | null }> }>(
        '/api/c/v1/me/metrics/latest',
      ).catch(() => null),
      api<{ data: Array<{ value?: number | string | null }> }>(
        '/api/c/v1/me/metrics?metricType=WEIGHT&limit=5',
      ).catch(() => null),
      api<{
        data: {
          phaseGoals?: {
            items?: Array<{
              goalCategory?: string
              metric?: string
              metricSpec?: { targetValue?: number | null; targetMin?: number | null; targetMax?: number | null }
              target?: number | null
              max?: number | null
              min?: number | null
            }>
          }
        }
      }>('/api/c/v1/me/care-plan').catch(() => null),
    ])

    const fromLatest = latest?.data?.find((m) => (m.metricType || '').toUpperCase() === 'WEIGHT')
    const latestNum = numOrNull(fromLatest?.value)
    const histFirst = hist?.data?.[0]
    const histNum = numOrNull(histFirst?.value)
    lastWeight.value = latestNum ?? histNum

    const items = plan?.data?.phaseGoals?.items || []
    const wGoal = items.find((i) => {
      const c = `${i.goalCategory || ''} ${i.metric || ''}`.toUpperCase()
      return c.includes('WEIGHT') || c.includes('体重')
    })
    if (wGoal) {
      const t =
        numOrNull(wGoal.metricSpec?.targetValue) ??
        numOrNull(wGoal.target) ??
        numOrNull(wGoal.metricSpec?.targetMax) ??
        numOrNull(wGoal.max) ??
        numOrNull(wGoal.metricSpec?.targetMin) ??
        numOrNull(wGoal.min)
      targetWeight.value = t
    }

    weight.value = lastWeight.value != null ? clamp(round1(lastWeight.value), MIN_KG, MAX_KG) : 70
  } catch {
    weight.value = 70
  }
}

function close() {
  emit('update:show', false)
}

function nudge(delta: number) {
  weight.value = clamp(round1(weight.value + delta), MIN_KG, MAX_KG)
}

function onPointerDown(e: PointerEvent) {
  dragging = true
  startX = e.clientX
  startWeight = weight.value
  rulerEl = e.currentTarget as HTMLElement
  rulerEl.setPointerCapture?.(e.pointerId)
}

function onPointerMove(e: PointerEvent) {
  if (!dragging) return
  const dx = e.clientX - startX
  const steps = -dx / PX_PER_STEP
  weight.value = clamp(round1(startWeight + steps * STEP), MIN_KG, MAX_KG)
}

function onPointerUp(e: PointerEvent) {
  if (!dragging) return
  dragging = false
  try {
    rulerEl?.releasePointerCapture?.(e.pointerId)
  } catch {
    /* ignore */
  }
  rulerEl = null
}

function openTimeEditors() {
  const d = fromLocalInput(recordedLocal.value) || new Date()
  datePickerValue.value = [
    String(d.getFullYear()),
    String(d.getMonth() + 1).padStart(2, '0'),
    String(d.getDate()).padStart(2, '0'),
  ]
  timePickerValue.value = [
    String(d.getHours()).padStart(2, '0'),
    String(d.getMinutes()).padStart(2, '0'),
  ]
  dateOpen.value = true
}

function onDateConfirm() {
  dateOpen.value = false
  timeOpen.value = true
}

function onTimeConfirm() {
  timeOpen.value = false
  const [y, m, day] = datePickerValue.value
  const [hh, mm] = timePickerValue.value
  const d = new Date(Number(y), Number(m) - 1, Number(day), Number(hh), Number(mm), 0, 0)
  recordedLocal.value = toLocalInput(d)
  timeLabel.value = formatTimeLabel(d)
}

function onSyncScale() {
  showToast('体脂秤同步即将上线')
}

async function save() {
  if (saving.value) return
  const err = vitalPlausibilityError('WEIGHT', weight.value)
  if (err) {
    showToast(err)
    return
  }
  const at = toApiDateTime(recordedLocal.value)
  if (!at) {
    showToast('请选择测量时间')
    return
  }
  saving.value = true
  try {
    const body: Record<string, unknown> = {
      metricType: 'WEIGHT',
      value: weight.value,
      unit: 'kg',
      recordedAt: at,
    }
    if (period.value) body.mealContext = period.value
    // C 端 VitalRequest 暂无 note 字段；备注拼入 mealContext 不可靠，仅本地提示已填写
    await api('/api/c/v1/vitals', { method: 'POST', body: JSON.stringify(body) })
    if (note.value.trim()) {
      // 后端 C 接口未暴露 note；避免编造成功写入
      showToast({ type: 'success', message: '体重已保存（备注暂未入库）' })
    } else {
      showToast({ type: 'success', message: '体重已保存' })
    }
    emit('saved')
    close()
  } catch (e) {
    showToast(e instanceof Error ? e.message : '保存失败')
  } finally {
    saving.value = false
  }
}

function round1(n: number) {
  return Math.round(n * 10) / 10
}
function clamp(n: number, min: number, max: number) {
  return Math.min(max, Math.max(min, n))
}
function formatKg(n: number) {
  return (Math.round(n * 10) / 10).toFixed(1)
}
function numOrNull(v: unknown): number | null {
  if (v == null || v === '') return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}
function parseYmd(s: string) {
  const [y, m, d] = s.split('-').map(Number)
  return new Date(y, (m || 1) - 1, d || 1)
}
function toLocalInput(d: Date) {
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`
}
function fromLocalInput(s: string) {
  const m = s.match(/^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/)
  if (!m) return null
  return new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], 0, 0)
}
function toApiDateTime(local: string) {
  const d = fromLocalInput(local)
  if (!d) return null
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}:00`
}
function formatTimeLabel(d: Date) {
  const today = new Date()
  const same =
    d.getFullYear() === today.getFullYear() &&
    d.getMonth() === today.getMonth() &&
    d.getDate() === today.getDate()
  const p = (n: number) => String(n).padStart(2, '0')
  const hm = `${p(d.getHours())}:${p(d.getMinutes())}`
  if (same) return `今天 ${hm}`
  return `${d.getMonth() + 1}月${d.getDate()}日 ${hm}`
}

onBeforeUnmount(() => {
  dragging = false
})
</script>

<template>
  <van-popup
    :show="show"
    position="bottom"
    round
    teleport="body"
    :style="{ maxHeight: '92vh' }"
    @update:show="emit('update:show', $event)"
  >
    <div class="wrp">
      <header class="wrp-hd">
        <div class="wrp-title-row">
          <h3>记录体重</h3>
          <span class="who">当前就诊人：{{ patientName }}</span>
        </div>
        <button type="button" class="wrp-x" aria-label="关闭" @click="close">×</button>
      </header>

      <div class="value-block">
        <strong>{{ formatKg(weight) }}</strong>
        <em>kg</em>
      </div>

      <div class="ruler-row">
        <button type="button" class="nudge" aria-label="减少" @click="nudge(-STEP)">−</button>
        <div
          class="ruler-viewport"
          @pointerdown="onPointerDown"
          @pointermove="onPointerMove"
          @pointerup="onPointerUp"
          @pointercancel="onPointerUp"
        >
          <div class="ruler-pointer" aria-hidden="true" />
          <div
            class="ruler-track"
            :style="{ width: trackWidth + 'px', transform: `translateX(calc(50% + ${rulerOffset}px))` }"
          >
            <span
              v-for="t in ticks"
              :key="t.kg"
              class="tick"
              :class="{ major: t.major, labeled: !!t.label }"
              :style="{ width: PX_PER_STEP + 'px' }"
            >
              <i />
              <b v-if="t.label">{{ t.label }}</b>
            </span>
          </div>
        </div>
        <button type="button" class="nudge" aria-label="增加" @click="nudge(STEP)">+</button>
      </div>

      <p class="feedback">{{ feedback }}</p>

      <button type="button" class="meta-row" @click="openTimeEditors">
        <span>测量时间</span>
        <em>{{ timeLabel }} ›</em>
      </button>

      <div class="period">
        <div class="period-hd">
          <span>测量时段（选填）</span>
          <button type="button" class="sync" @click="onSyncScale">
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path
                d="M7 7h10v3l3-3.5L17 3v3H7a5 5 0 000 10h2"
                fill="none"
                stroke="currentColor"
                stroke-width="1.6"
                stroke-linecap="round"
              />
              <circle cx="16.5" cy="16.5" r="3.2" fill="none" stroke="currentColor" stroke-width="1.6" />
            </svg>
            同步体脂秤
          </button>
        </div>
        <div class="chips">
          <button
            v-for="p in PERIODS"
            :key="p.key"
            type="button"
            class="chip"
            :class="{ on: period === p.key }"
            @click="period = period === p.key ? '' : p.key"
          >
            {{ p.label }}
          </button>
        </div>
      </div>

      <input
        v-model="note"
        class="note"
        type="text"
        maxlength="80"
        placeholder="添加备注，如：运动后测量（选填）"
      />

      <button type="button" class="save" :disabled="saving" @click="save">
        {{ saving ? '保存中…' : '保存记录' }}
      </button>
    </div>
  </van-popup>

  <van-popup v-model:show="dateOpen" position="bottom" round teleport="body">
    <van-date-picker
      v-model="datePickerValue"
      title="选择日期"
      :min-date="new Date(2020, 0, 1)"
      :max-date="new Date()"
      @confirm="onDateConfirm"
      @cancel="dateOpen = false"
    />
  </van-popup>
  <van-popup v-model:show="timeOpen" position="bottom" round teleport="body">
    <van-time-picker
      v-model="timePickerValue"
      title="选择时间"
      :columns-type="['hour', 'minute']"
      @confirm="onTimeConfirm"
      @cancel="timeOpen = false"
    />
  </van-popup>
</template>

<style scoped>
.wrp {
  --rh-brand: #239b72;
  --rh-brand-soft: #e8f6f1;
  padding: 16px 16px calc(20px + env(safe-area-inset-bottom, 0px));
  background: #fff;
  box-sizing: border-box;
}
.wrp-hd {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}
.wrp-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.wrp-title-row h3 {
  margin: 0;
  font-size: 18px;
  font-weight: 800;
  color: #0f172a;
}
.who {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--rh-brand-soft);
  color: var(--rh-brand);
  font-size: 11px;
  font-weight: 700;
}
.wrp-x {
  flex: none;
  width: 32px;
  height: 32px;
  border: 0;
  border-radius: 999px;
  background: #f1f5f9;
  color: #64748b;
  font-size: 22px;
  line-height: 1;
  cursor: pointer;
}
.value-block {
  display: flex;
  align-items: baseline;
  justify-content: center;
  gap: 6px;
  margin: 12px 0 8px;
}
.value-block strong {
  font-size: 44px;
  font-weight: 800;
  color: var(--rh-brand);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.03em;
}
.value-block em {
  font-style: normal;
  font-size: 16px;
  font-weight: 700;
  color: #64748b;
}
.ruler-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.nudge {
  flex: none;
  width: 36px;
  height: 36px;
  border: 0;
  border-radius: 999px;
  background: var(--rh-brand-soft);
  color: var(--rh-brand);
  font-size: 22px;
  font-weight: 700;
  cursor: pointer;
}
.ruler-viewport {
  position: relative;
  flex: 1;
  height: 72px;
  overflow: hidden;
  touch-action: none;
  cursor: grab;
  background: linear-gradient(180deg, #f8fafc 0%, #fff 100%);
  border-radius: 12px;
  user-select: none;
}
.ruler-pointer {
  position: absolute;
  left: 50%;
  top: 8px;
  bottom: 18px;
  width: 3px;
  margin-left: -1.5px;
  background: var(--rh-brand);
  border-radius: 2px;
  z-index: 2;
  pointer-events: none;
  box-shadow: 0 0 0 3px rgba(35, 155, 114, 0.15);
}
.ruler-track {
  position: absolute;
  left: 0;
  top: 0;
  height: 100%;
  display: flex;
  align-items: flex-end;
  will-change: transform;
}
.tick {
  flex: none;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  box-sizing: border-box;
}
.tick i {
  display: block;
  width: 1px;
  height: 10px;
  background: #cbd5e1;
}
.tick.major i {
  height: 18px;
  background: #94a3b8;
}
.tick.labeled i {
  height: 26px;
  width: 2px;
  background: #64748b;
}
.tick b {
  margin-top: 4px;
  margin-bottom: 6px;
  font-size: 10px;
  font-weight: 700;
  color: #64748b;
  font-variant-numeric: tabular-nums;
}
.feedback {
  margin: 12px 4px 0;
  font-size: 12px;
  font-weight: 600;
  color: #64748b;
  line-height: 1.45;
  text-align: center;
}
.meta-row {
  margin-top: 14px;
  width: 100%;
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 14px 14px;
  border: 0;
  border-radius: 14px;
  background: #f8fafc;
  font-family: inherit;
  cursor: pointer;
}
.meta-row span {
  font-size: 14px;
  font-weight: 700;
  color: #0f172a;
}
.meta-row em {
  font-style: normal;
  font-size: 13px;
  font-weight: 600;
  color: #64748b;
}
.period {
  margin-top: 14px;
}
.period-hd {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  font-size: 13px;
  font-weight: 700;
  color: #0f172a;
}
.sync {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: var(--rh-brand);
  font-size: 12px;
  font-weight: 700;
  font-family: inherit;
  cursor: pointer;
  padding: 0;
}
.sync svg {
  width: 14px;
  height: 14px;
}
.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.chip {
  border: 0;
  border-radius: 999px;
  padding: 8px 14px;
  background: #f1f5f9;
  color: #475569;
  font-size: 13px;
  font-weight: 700;
  font-family: inherit;
  cursor: pointer;
}
.chip.on {
  background: var(--rh-brand);
  color: #fff;
}
.note {
  margin-top: 12px;
  width: 100%;
  box-sizing: border-box;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  padding: 12px 14px;
  font-size: 13px;
  font-family: inherit;
  outline: none;
  background: #fff;
}
.note:focus {
  border-color: var(--rh-brand);
}
.save {
  margin-top: 16px;
  width: 100%;
  border: 0;
  border-radius: 14px;
  padding: 14px;
  background: var(--rh-brand);
  color: #fff;
  font-size: 16px;
  font-weight: 800;
  font-family: inherit;
  cursor: pointer;
  box-shadow: 0 8px 20px rgba(35, 155, 114, 0.28);
}
.save:disabled {
  opacity: 0.65;
  cursor: default;
}
</style>
