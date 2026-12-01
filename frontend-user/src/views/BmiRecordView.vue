<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import { parseMetricInput, vitalPlausibilityError } from '../shared/metric-ranges'
import RecordTypeSwitcher from '../shared/RecordTypeSwitcher.vue'
import weightHeroBg from '../assets/images/weight-hero-bg.png'
import weightScaleImg from '../assets/images/weight-scale.png'
import weightLeafImg from '../assets/images/weight-leaf.png'

interface MetricLatest {
  metricType: string
  value?: number | string | null
  recordedAt?: string
}

interface MetricRow {
  value?: number | string | null
  recordedAt?: string
}

const router = useRouter()
const saving = ref(false)
const timePickerOpen = ref(false)
const datePickerValue = ref<string[]>([])
const timePickerValue = ref<string[]>([])
const height = ref('')
const weight = ref('')
const recordedAt = ref(nowLocalInput())
const heightTouched = ref(false)
const weightTouched = ref(false)
const submitTried = ref(false)
const heightDirty = ref(false)
/** 未保存改动：切换记录类型前确认 */
const isDirty = computed(() => heightDirty.value || weight.value.trim() !== '')

/** 最近一次真实体重，仅展示，不造假 */
const currentWeight = ref<number | null>(null)
const weekDeltaKg = ref<number | null>(null)

const recordTimeMinDate = new Date(new Date().getFullYear() - 2, 0, 1)
const recordTimeMaxDate = new Date(new Date().getFullYear() + 1, 11, 31)

const QUICK_DELTAS = [0.5, 1, 2, -0.5] as const

const heightError = computed(() => {
  if (!heightTouched.value && !submitTried.value) return ''
  const text = height.value.trim()
  if (!text) return '请填写身高'
  const value = parseMetricInput(text)
  if (value == null) return '请输入数字'
  return vitalPlausibilityError('HEIGHT', value) || ''
})

const weightError = computed(() => {
  if (!weightTouched.value && !submitTried.value) return ''
  const text = weight.value.trim()
  if (!text) return '请输入体重'
  const value = parseMetricInput(text)
  if (value == null) return '请输入数字'
  return vitalPlausibilityError('WEIGHT', value) || ''
})

function markHeightDirty() {
  heightDirty.value = true
}

const currentWeightLabel = computed(() => {
  if (currentWeight.value == null) return '—'
  return currentWeight.value.toFixed(1)
})

const weekDeltaLabel = computed(() => {
  const d = weekDeltaKg.value
  if (d == null) return ''
  if (Math.abs(d) < 0.05) return '较上周持平'
  return `较上周 ${d < 0 ? '↓' : '↑'} ${Math.abs(d).toFixed(1)}kg`
})

const recordTimeDisplay = computed(() => formatFriendlyTime(recordedAt.value))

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
  void router.push({ path: '/health/record', query: { metric: 'weight' } })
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
  const base =
    parseMetricInput(weight.value) ??
    currentWeight.value ??
    null
  if (base == null) {
    if (delta < 0) {
      showToast('请先输入体重')
      return
    }
    weight.value = delta.toFixed(1)
    weightTouched.value = true
    return
  }
  const next = Math.round((base + delta) * 10) / 10
  if (next <= 0) {
    showToast('体重需大于 0')
    return
  }
  weight.value = next.toFixed(1)
  weightTouched.value = true
}

async function loadWeightContext() {
  try {
    const [latestRes, histRes] = await Promise.all([
      api<{ data: MetricLatest[] }>('/api/c/v1/me/metrics/latest').catch(() => null),
      api<{ data: MetricRow[] }>('/api/c/v1/me/metrics?metricType=WEIGHT&limit=60').catch(() => null),
    ])
    const heightSlot = (latestRes?.data || []).find((item) => item.metricType === 'HEIGHT')
    const heightVal =
      heightSlot?.value == null || heightSlot.value === '' ? null : Number(heightSlot.value)
    if (!heightDirty.value && heightVal != null && Number.isFinite(heightVal)) {
      height.value = String(Math.round(heightVal))
    }

    const slot = (latestRes?.data || []).find((item) => item.metricType === 'WEIGHT')
    const latestVal =
      slot?.value == null || slot.value === '' ? null : Number(slot.value)
    // 当前体重仅展示；记录重量保持空，避免未改动就保存成重复记录
    if (latestVal != null && Number.isFinite(latestVal)) {
      currentWeight.value = latestVal
    }

    const rows = [...(histRes?.data || [])]
      .map((r) => ({
        value: r.value == null || r.value === '' ? NaN : Number(r.value),
        at: new Date(r.recordedAt || '').getTime(),
      }))
      .filter((r) => Number.isFinite(r.value) && !Number.isNaN(r.at))
      .sort((a, b) => a.at - b.at)

    if (rows.length >= 2) {
      const last = rows[rows.length - 1]!
      const target = last.at - 7 * 24 * 3600 * 1000
      let base: (typeof rows)[number] | null = null
      for (const r of rows) {
        if (r.at <= target) base = r
      }
      if (base) weekDeltaKg.value = Number(last.value) - Number(base.value)
      else weekDeltaKg.value = null
    } else {
      weekDeltaKg.value = null
    }
  } catch {
    currentWeight.value = null
    weekDeltaKg.value = null
  }
}

async function save() {
  if (saving.value) return
  submitTried.value = true
  heightTouched.value = true
  weightTouched.value = true
  if (!recordedAt.value) {
    showToast('请选择记录时间')
    return
  }
  const heightValue = parseMetricInput(height.value)
  const weightValue = parseMetricInput(weight.value)
  if (heightValue == null) {
    showToast(height.value.trim() ? '请输入数字' : '请填写身高')
    return
  }
  if (weightValue == null) {
    showToast(weight.value.trim() ? '请输入数字' : '请输入体重')
    return
  }
  const heightErr = vitalPlausibilityError('HEIGHT', heightValue)
  if (heightErr) {
    showToast(heightErr)
    return
  }
  const weightErr = vitalPlausibilityError('WEIGHT', weightValue)
  if (weightErr) {
    showToast(weightErr)
    return
  }

  const recorded = toApiDateTime(recordedAt.value)
  saving.value = true
  try {
    await api('/api/c/v1/vitals', {
      method: 'POST',
      body: JSON.stringify({ metricType: 'HEIGHT', value: heightValue, unit: 'cm', recordedAt: recorded }),
    })
    await api('/api/c/v1/vitals', {
      method: 'POST',
      body: JSON.stringify({ metricType: 'WEIGHT', value: weightValue, unit: 'kg', recordedAt: recorded }),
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
  void loadWeightContext()
})
</script>

<template>
  <div class="wt-page">
    <div class="wt-hero" :style="{ backgroundImage: `url(${weightHeroBg})` }">
      <header class="wt-nav">
        <button type="button" class="nav-btn" aria-label="返回" @click="goBack">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M15 6l-6 6 6 6" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
        <h1 class="nav-title">体重记录</h1>
        <button type="button" class="nav-btn" aria-label="历史记录" @click="goHistory">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="12" cy="12" r="8" fill="none" stroke="currentColor" stroke-width="1.8" />
            <path d="M12 8v4.2l2.6 1.6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
            <path d="M5.2 7.2l1.6-1.4M4.6 9.4H7" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
          </svg>
        </button>
      </header>

      <RecordTypeSwitcher active="weight" :is-dirty="isDirty" />

      <div class="hero-row">
        <div class="hero-copy">
          <h2>记录体重</h2>
          <p>关注体重变化，助力健康管理</p>
        </div>
        <div class="hero-art" aria-hidden="true">
          <img class="scale" :src="weightScaleImg" alt="" />
          <img class="leaf" :src="weightLeafImg" alt="" />
        </div>
      </div>
    </div>

    <div class="wt-sheet">
      <section class="current" aria-label="当前体重">
        <p class="lab">当前体重</p>
        <div class="cur-row">
          <div class="cur-val">
            <strong>{{ currentWeightLabel }}</strong>
            <em v-if="currentWeight != null">kg</em>
          </div>
          <span v-if="weekDeltaLabel" class="delta">{{ weekDeltaLabel }}</span>
        </div>
      </section>

      <label class="field">
        <span class="lab">身高</span>
        <span class="box" :class="{ err: !!heightError }">
          <input
            v-model="height"
            class="input"
            type="text"
            inputmode="numeric"
            enterkeyhint="done"
            autocomplete="off"
            placeholder="请输入身高"
            aria-label="身高，单位厘米"
            @input="markHeightDirty"
            @focus="scrollFieldIntoView"
            @blur="heightTouched = true"
          />
          <span class="unit">cm</span>
        </span>
        <span v-if="heightError" class="err-txt">{{ heightError }}</span>
        <span v-else class="help-txt">用于计算 BMI，可沿用上次身高</span>
      </label>

      <label class="field">
        <span class="lab">记录重量</span>
        <span class="box" :class="{ err: !!weightError }">
          <input
            v-model="weight"
            class="input"
            type="text"
            inputmode="decimal"
            enterkeyhint="done"
            autocomplete="off"
            placeholder="请输入今日体重"
            aria-label="体重，单位千克"
            @focus="scrollFieldIntoView"
            @blur="weightTouched = true"
          />
          <span class="unit">kg</span>
        </span>
        <span v-if="weightError" class="err-txt">{{ weightError }}</span>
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
          <span class="chev" aria-hidden="true">›</span>
        </button>
      </div>

      <button
        type="button"
        class="save"
        :disabled="saving"
        @click="save"
      >
        {{ saving ? '保存中…' : '保存记录' }}
      </button>
    </div>

    <van-popup
      v-model:show="timePickerOpen"
      class="wt-time-popup"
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
.wt-page {
  box-sizing: border-box;
  min-height: var(--hx-app-height, 100dvh);
  background: #f3faf7; /* 浅绿底延伸到页面最底部，避免大块纯白留白 */
  color: #1f2a37;
  overflow-x: hidden;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  padding-bottom: env(safe-area-inset-bottom, 0px);
}
.wt-hero {
  position: relative;
  padding: env(safe-area-inset-top, 0px) 16px 56px;
  background-color: #e7f6f0;
  background-size: cover;
  background-position: center bottom;
  background-repeat: no-repeat;
}
.wt-nav {
  display: grid;
  grid-template-columns: 40px 1fr 40px;
  align-items: center;
  height: 44px;
  margin-bottom: 8px;
}
.wt-hero :deep(.rts) {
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
.hero-art .scale {
  position: absolute;
  right: 0;
  bottom: 0;
  width: 112px;
  height: auto;
  display: block;
  filter: drop-shadow(0 8px 16px rgba(35, 155, 114, 0.18));
}
.hero-art .leaf {
  position: absolute;
  left: 2px;
  bottom: 8px;
  width: 42px;
  height: auto;
  display: block;
  transform: rotate(-18deg);
}

.wt-sheet {
  position: relative;
  z-index: 1;
  margin: -36px 12px 12px;
  padding: 20px 16px calc(40px + env(safe-area-inset-bottom, 0px));
  border-radius: 24px;
  background: #fff;
  box-shadow: 0 -4px 24px rgba(15, 23, 42, 0.06);
  box-sizing: border-box;
}
.lab {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 700;
  color: #3d4f5f;
}
.current {
  margin: 0 0 20px;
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
  font-size: 15px;
  font-weight: 700;
  color: #627d98;
}
.delta {
  display: inline-flex;
  align-items: center;
  min-height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  background: #e8f7f1;
  color: #1b7a5a;
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}

.field {
  display: block;
  margin: 0 0 12px;
}
.box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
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
  font: 800 20px/1.2 inherit;
  color: #1e293b; /* 深灰醒目 */
  text-align: right;
  font-variant-numeric: tabular-nums;
  caret-color: #239b72;
  -webkit-appearance: none;
  appearance: none;
}
.input::placeholder {
  color: #cbd5e1; /* 极浅灰 placeholder */
  font-weight: 500;
  font-size: 15px;
  text-align: left;
}
.input::-webkit-outer-spin-button,
.input::-webkit-inner-spin-button {
  -webkit-appearance: none;
  margin: 0;
}
.unit {
  flex: none;
  margin-left: 2px;
  font-size: 15px;
  font-weight: 700;
  color: #64748b;
  line-height: 1;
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
  background: #f8fafc; /* slate-50 */
  text-align: left;
  cursor: pointer;
  font: inherit;
  color: #1f2a37;
  box-sizing: border-box;
}
.cal {
  width: 20px;
  height: 20px;
  color: #64748b;
  flex: none;
}
.time-txt {
  flex: 1;
  min-width: 0;
  font-size: 15px;
  font-weight: 800;
  color: #1e293b;
  font-variant-numeric: tabular-nums;
}
.chev {
  flex: none;
  color: #94a3b8;
  font-size: 22px;
  font-weight: 300;
  line-height: 1;
  transform: translateY(-1px);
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
  .hero-art .scale {
    width: 96px;
  }
  .cur-val strong {
    font-size: 30px;
  }
}
</style>

<style>
.van-popup.wt-time-popup {
  width: 100% !important;
  max-width: 375px !important;
  left: 0 !important;
  right: 0 !important;
  margin-left: auto !important;
  margin-right: auto !important;
}
</style>
