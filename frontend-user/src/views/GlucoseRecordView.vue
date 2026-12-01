<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import {
  glucoseMealLabel,
  glucoseRefText,
  parseMetricInput,
  vitalPlausibilityError,
} from '../shared/metric-ranges'
import RecordTypeSwitcher from '../shared/RecordTypeSwitcher.vue'
import glucoseHeroBg from '../assets/images/glucose-hero-bg.png'
import glucoseMeterImg from '../assets/images/glucose-meter.png'
import glucoseDropImg from '../assets/images/glucose-drop.png'

type MealContext = 'FASTING' | 'POSTPRANDIAL' | 'RANDOM'

interface MetricLatest {
  metricType: string
  value?: number | string | null
  recordedAt?: string
  extra?: { mealContext?: string | null } | null
  mealContext?: string | null
}

const MEALS: Array<{ value: MealContext; label: string }> = [
  { value: 'FASTING', label: '空腹' },
  { value: 'POSTPRANDIAL', label: '餐后' },
  { value: 'RANDOM', label: '随机' },
]

const QUICK_DELTAS = [0.1, 0.2, 0.5, -0.1] as const

const router = useRouter()
const saving = ref(false)
const timePickerOpen = ref(false)
const datePickerValue = ref<string[]>([])
const timePickerValue = ref<string[]>([])
const glucose = ref('')
const mealContext = ref<MealContext>('FASTING')
const recordedAt = ref(nowLocalInput())
const glucoseTouched = ref(false)
const submitTried = ref(false)
const isDirty = computed(() => glucose.value.trim() !== '')

const currentGlucose = ref<number | null>(null)
const currentMeal = ref<string>('')

const recordTimeMinDate = new Date(new Date().getFullYear() - 2, 0, 1)
const recordTimeMaxDate = new Date(new Date().getFullYear() + 1, 11, 31)

const glucoseError = computed(() => {
  if (!glucoseTouched.value && !submitTried.value) return ''
  const text = glucose.value.trim()
  if (!text) return '请填写血糖值'
  const value = parseMetricInput(text)
  if (value == null) return '请输入数字'
  return vitalPlausibilityError('BLOOD_GLUCOSE', value) || ''
})

const currentGlucoseLabel = computed(() => {
  if (currentGlucose.value == null) return '—'
  return Number(currentGlucose.value.toFixed(1)).toString()
})

const currentMealBadge = computed(() => {
  if (currentGlucose.value == null) return ''
  return glucoseMealLabel(currentMeal.value)
})

const recordTimeDisplay = computed(() => formatFriendlyTime(recordedAt.value))
const refHint = computed(() => glucoseRefText(mealContext.value))

function nowLocalInput() {
  const d = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function toApiDateTime(local: string) {
  if (!local) return undefined
  return local.length === 16 ? `${local}:00` : local
}

function formatFriendlyTime(local?: string) {
  if (!local) return '请选择记录时间'
  const m = local.match(/^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/)
  if (!m) return local.replace('T', ' ').slice(0, 16)
  const [, y, mo, d, h, mi] = m
  const today = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  const todayStr = `${today.getFullYear()}-${pad(today.getMonth() + 1)}-${pad(today.getDate())}`
  const dateStr = `${y}-${mo}-${d}`
  if (dateStr === todayStr) return `今天 ${h}:${mi}`
  const yest = new Date(today)
  yest.setDate(yest.getDate() - 1)
  const yestStr = `${yest.getFullYear()}-${pad(yest.getMonth() + 1)}-${pad(yest.getDate())}`
  if (dateStr === yestStr) return `昨天 ${h}:${mi}`
  return `${Number(mo)}/${Number(d)} ${h}:${mi}`
}

function parseLocalParts(local?: string) {
  const raw = local || nowLocalInput()
  const m = raw.match(/^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/)
  if (m) return { date: [m[1], m[2], m[3]], time: [m[4], m[5]] }
  const d = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return {
    date: [String(d.getFullYear()), pad(d.getMonth() + 1), pad(d.getDate())],
    time: [pad(d.getHours()), pad(d.getMinutes())],
  }
}

function goBack() {
  if (window.history.state?.back) router.back()
  else void router.replace('/health')
}

function goHistory() {
  void router.push({ path: '/health/record', query: { metric: 'glucose' } })
}

function scrollFieldIntoView(event: FocusEvent) {
  const el = event.target
  if (!(el instanceof HTMLElement)) return
  window.setTimeout(() => {
    el.scrollIntoView({ block: 'center', inline: 'nearest' })
  }, 280)
}

function openTimePicker() {
  const parts = parseLocalParts(recordedAt.value)
  datePickerValue.value = parts.date
  timePickerValue.value = parts.time
  timePickerOpen.value = true
}

function onTimeConfirm() {
  const [y, mo, d] = datePickerValue.value
  const [h, mi] = timePickerValue.value
  if (!y || !mo || !d || !h || !mi) {
    showToast('请选择完整记录时间')
    return
  }
  recordedAt.value = `${y}-${mo}-${d}T${h}:${mi}`
  timePickerOpen.value = false
}

function applyDelta(delta: number) {
  const base = parseMetricInput(glucose.value) ?? currentGlucose.value ?? null
  if (base == null) {
    if (delta < 0) {
      showToast('请先输入血糖值')
      return
    }
    glucose.value = delta.toFixed(1)
    glucoseTouched.value = true
    return
  }
  const next = Math.round((base + delta) * 10) / 10
  if (next <= 0) {
    showToast('血糖需大于 0')
    return
  }
  glucose.value = next.toFixed(1)
  glucoseTouched.value = true
}

async function loadLatest() {
  try {
    const res = await api<{ data: MetricLatest[] }>('/api/c/v1/me/metrics/latest')
    const slot = (res.data || []).find((item) => item.metricType === 'BLOOD_GLUCOSE')
    const val = slot?.value == null || slot.value === '' ? null : Number(slot.value)
    // 当前血糖仅展示；录入框保持空，避免未改动就保存成重复记录
    if (val != null && Number.isFinite(val)) currentGlucose.value = val
    const meal = String(slot?.mealContext || slot?.extra?.mealContext || '').toUpperCase()
    currentMeal.value = meal
    if (meal === 'POSTPRANDIAL' || meal === 'RANDOM' || meal === 'FASTING') {
      mealContext.value = meal
    }
  } catch {
    currentGlucose.value = null
    currentMeal.value = ''
  }
}

async function save() {
  if (saving.value) return
  submitTried.value = true
  glucoseTouched.value = true
  if (!recordedAt.value) {
    showToast('请选择记录时间')
    return
  }
  const value = parseMetricInput(glucose.value)
  if (value == null) {
    showToast(glucose.value.trim() ? '请输入数字' : '请填写血糖值')
    return
  }
  const err = vitalPlausibilityError('BLOOD_GLUCOSE', value)
  if (err) {
    showToast(err)
    return
  }

  saving.value = true
  try {
    await api('/api/c/v1/vitals', {
      method: 'POST',
      body: JSON.stringify({
        metricType: 'BLOOD_GLUCOSE',
        value,
        unit: 'mmol/L',
        mealContext: mealContext.value || 'FASTING',
        recordedAt: toApiDateTime(recordedAt.value),
      }),
    })
    showToast({ type: 'success', message: '已记录' })
    goBack()
  } catch (e) {
    showToast(e instanceof Error ? e.message : '录入失败')
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  void loadLatest()
})
</script>

<template>
  <div class="gl-page">
    <div class="gl-hero" :style="{ backgroundImage: `url(${glucoseHeroBg})` }">
      <header class="gl-nav">
        <button type="button" class="nav-btn" aria-label="返回" @click="goBack">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M15 6l-6 6 6 6" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
        <h1 class="nav-title">血糖记录</h1>
        <button type="button" class="nav-btn" aria-label="历史记录" @click="goHistory">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="12" cy="12" r="8" fill="none" stroke="currentColor" stroke-width="1.8" />
            <path d="M12 8v4.2l2.6 1.6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
            <path d="M5.2 7.2l1.6-1.4M4.6 9.4H7" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
          </svg>
        </button>
      </header>

      <RecordTypeSwitcher active="glucose" :is-dirty="isDirty" />

      <div class="hero-row">
        <div class="hero-copy">
          <h2>记录血糖</h2>
          <p>关注血糖变化，助力健康管理</p>
        </div>
        <div class="hero-art" aria-hidden="true">
          <img class="meter" :src="glucoseMeterImg" alt="" />
          <img class="drop" :src="glucoseDropImg" alt="" />
        </div>
      </div>
    </div>

    <div class="gl-sheet">
      <section class="current" aria-label="当前血糖">
        <p class="lab">当前血糖</p>
        <div class="cur-row">
          <div class="cur-val">
            <strong>{{ currentGlucoseLabel }}</strong>
            <em v-if="currentGlucose != null">mmol/L</em>
          </div>
          <span v-if="currentMealBadge" class="delta">{{ currentMealBadge }}</span>
        </div>
      </section>

      <div class="meal-block">
        <p class="lab">测量时段</p>
        <div class="meals" role="group" aria-label="餐次">
          <button
            v-for="m in MEALS"
            :key="m.value"
            type="button"
            class="meal"
            :class="{ on: mealContext === m.value }"
            @click="mealContext = m.value"
          >
            {{ m.label }}
          </button>
        </div>
        <p class="help-txt">参考范围：{{ refHint }}</p>
      </div>

      <label class="field">
        <span class="lab">血糖值</span>
        <span class="box" :class="{ err: !!glucoseError }">
          <input
            v-model="glucose"
            class="input"
            type="text"
            inputmode="decimal"
            enterkeyhint="done"
            autocomplete="off"
            placeholder="请输入血糖"
            aria-label="血糖，单位毫摩尔每升"
            @focus="scrollFieldIntoView"
            @blur="glucoseTouched = true"
          />
          <span class="unit">mmol/L</span>
        </span>
        <span v-if="glucoseError" class="err-txt">{{ glucoseError }}</span>
      </label>

      <div class="quick" role="group" aria-label="快捷调整">
        <button
          v-for="d in QUICK_DELTAS"
          :key="d"
          type="button"
          class="chip"
          @click="applyDelta(d)"
        >
          {{ d > 0 ? `+${d}` : d }}
        </button>
      </div>

      <div class="time-block">
        <p class="lab">记录时间</p>
        <button type="button" class="time" @click="openTimePicker">
          <svg class="cal" viewBox="0 0 24 24" aria-hidden="true">
            <rect x="4" y="5" width="16" height="15" rx="2.5" fill="none" stroke="currentColor" stroke-width="1.7" />
            <path d="M8 3.5v3M16 3.5v3M4 9.5h16" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
          </svg>
          <span class="time-txt">{{ recordTimeDisplay }}</span>
          <svg class="chev" viewBox="0 0 24 24" aria-hidden="true">
            <path d="M9 6l6 6-6 6" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
          </svg>
        </button>
      </div>

      <button type="button" class="save" :disabled="saving" @click="save">
        {{ saving ? '保存中…' : '保存记录' }}
      </button>
    </div>

    <van-popup
      v-model:show="timePickerOpen"
      class="gl-time-popup"
      position="bottom"
      round
      teleport="body"
      :z-index="3100"
    >
      <van-picker-group
        title="记录时间"
        :tabs="['选择日期', '选择时间']"
        next-step-text="下一步"
        @confirm="onTimeConfirm"
        @cancel="timePickerOpen = false"
      >
        <van-date-picker v-model="datePickerValue" :min-date="recordTimeMinDate" :max-date="recordTimeMaxDate" />
        <van-time-picker v-model="timePickerValue" :columns-type="['hour', 'minute']" />
      </van-picker-group>
    </van-popup>
  </div>
</template>

<style scoped>
.gl-page {
  box-sizing: border-box;
  min-height: var(--hx-app-height, 100dvh);
  background: #f3faf7;
  color: #1f2a37;
  overflow-x: hidden;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
}
.gl-hero {
  position: relative;
  padding: env(safe-area-inset-top, 0px) 16px 56px;
  background-color: #e7f6f0;
  background-size: cover;
  background-position: center bottom;
  background-repeat: no-repeat;
}
.gl-nav {
  display: grid;
  grid-template-columns: 40px 1fr 40px;
  align-items: center;
  height: 44px;
  margin-bottom: 8px;
}
.gl-hero :deep(.rts) {
  margin-left: -16px;
  margin-right: -16px;
}
.nav-btn {
  width: 40px;
  height: 40px;
  border: 0;
  border-radius: 12px;
  background: transparent;
  color: #1f2a37;
  display: grid;
  place-items: center;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.nav-btn svg {
  width: 22px;
  height: 22px;
}
.nav-title {
  margin: 0;
  text-align: center;
  font-size: 17px;
  font-weight: 800;
  color: #1f2a37;
}
.hero-row {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 8px;
  min-height: 110px;
  padding: 4px 4px 0;
}
.hero-copy {
  min-width: 0;
  flex: 1;
  padding-bottom: 10px;
}
.hero-copy h2 {
  margin: 0 0 6px;
  font-size: 26px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: #1f2a37;
  line-height: 1.2;
}
.hero-copy p {
  margin: 0;
  font-size: 13px;
  line-height: 1.45;
  color: #5f7386;
  font-weight: 500;
  max-width: 11.5em;
}
.hero-art {
  position: relative;
  flex: none;
  width: 132px;
  height: 118px;
}
.hero-art .meter {
  position: absolute;
  right: 0;
  bottom: 0;
  width: 108px;
  height: auto;
  display: block;
  filter: drop-shadow(0 8px 16px rgba(59, 130, 246, 0.18));
}
.hero-art .drop {
  position: absolute;
  left: 8px;
  bottom: 14px;
  width: 36px;
  height: auto;
  display: block;
}

.gl-sheet {
  position: relative;
  z-index: 1;
  margin: -36px 12px 0;
  padding: 20px 16px calc(20px + env(safe-area-inset-bottom, 0px));
  border-radius: 24px 24px 0 0;
  background: #fff;
  box-shadow: 0 -4px 24px rgba(15, 23, 42, 0.06);
  min-height: calc(100dvh - 220px);
  box-sizing: border-box;
}
.lab {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 700;
  color: #3d4f5f;
}
.current {
  margin: 0 0 18px;
}
.cur-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.cur-val {
  display: flex;
  align-items: baseline;
  gap: 4px;
}
.cur-val strong {
  font-size: 36px;
  font-weight: 800;
  letter-spacing: -0.03em;
  line-height: 1;
  color: #1f2a37;
  font-variant-numeric: tabular-nums;
}
.cur-val em {
  font-style: normal;
  font-size: 14px;
  font-weight: 700;
  color: #627d98;
}
.delta {
  display: inline-flex;
  align-items: center;
  min-height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  background: #fff4e8;
  color: #b76a00;
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}

.meal-block {
  margin: 0 0 16px;
}
.meals {
  display: flex;
  gap: 8px;
  margin-bottom: 8px;
}
.meal {
  flex: 1;
  min-height: 36px;
  border: 0;
  border-radius: 999px;
  background: #f4f7f6;
  color: #3d4f5f;
  font-size: 14px;
  font-weight: 700;
  cursor: pointer;
  font-family: inherit;
}
.meal.on {
  background: #e8f7f1;
  color: #1b7a5a;
  box-shadow: inset 0 0 0 1.5px #239b72;
}

.field {
  display: block;
  margin: 0 0 12px;
}
.box {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 52px;
  padding: 0 14px;
  border-radius: 14px;
  background: #f4f7f6;
  border: 1.5px solid transparent;
}
.box:focus-within {
  border-color: #239b72;
  background: #fff;
  box-shadow: 0 0 0 3px rgba(35, 155, 114, 0.14);
}
.box.err {
  border-color: #e5a100;
}
.input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  font: 700 20px/1.2 inherit;
  color: #1f2a37;
  font-variant-numeric: tabular-nums;
  caret-color: #239b72;
}
.input::placeholder {
  color: #94a3b8;
  font-weight: 600;
  font-size: 16px;
}
.unit {
  flex: none;
  font-size: 14px;
  font-weight: 700;
  color: #627d98;
}
.err-txt,
.help-txt {
  display: block;
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.35;
}
.err-txt {
  color: #b76a00;
}
.help-txt {
  color: #627d98;
}

.quick {
  display: flex;
  gap: 8px;
  margin: 0 0 22px;
}
.chip {
  flex: 1;
  min-height: 36px;
  border: 0;
  border-radius: 999px;
  background: #e8f7f1;
  color: #1b7a5a;
  font-size: 14px;
  font-weight: 800;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  font-family: inherit;
  -webkit-tap-highlight-color: transparent;
}
.chip:active {
  transform: scale(0.97);
  background: #d7f0e6;
}

.time-block {
  margin: 0 0 28px;
}
.time {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 52px;
  padding: 0 14px;
  border: 0;
  border-radius: 14px;
  background: #f4f7f6;
  text-align: left;
  cursor: pointer;
  font: inherit;
  color: #1f2a37;
}
.cal {
  width: 20px;
  height: 20px;
  color: #627d98;
  flex: none;
}
.time-txt {
  flex: 1;
  min-width: 0;
  font-size: 15px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.chev {
  width: 16px;
  height: 16px;
  color: #94a3b8;
  flex: none;
}

.save {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 52px;
  border: 0;
  border-radius: 999px;
  background: #239b72;
  color: #fff;
  font-size: 16px;
  font-weight: 800;
  cursor: pointer;
  font-family: inherit;
  box-shadow: 0 8px 20px rgba(35, 155, 114, 0.28);
  -webkit-tap-highlight-color: transparent;
}
.save:active:not(:disabled) {
  transform: scale(0.985);
  background: #1b7a5a;
}
.save:disabled {
  opacity: 0.7;
  cursor: default;
}

@media (max-width: 360px) {
  .hero-copy h2 {
    font-size: 22px;
  }
  .hero-art {
    width: 112px;
    height: 100px;
  }
  .hero-art .meter {
    width: 92px;
  }
  .cur-val strong {
    font-size: 30px;
  }
}
</style>

<style>
.van-popup.gl-time-popup {
  width: 100% !important;
  max-width: 375px !important;
  left: 0 !important;
  right: 0 !important;
  margin-left: auto !important;
  margin-right: auto !important;
}
</style>
