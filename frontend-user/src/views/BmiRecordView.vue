<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import { bmiBand, calcBmi, parseMetricInput, vitalPlausibilityError } from '../shared/metric-ranges'

interface MetricLatest {
  metricType: string
  value?: number | string | null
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
let heightDirty = false

const recordTimeMinDate = new Date(new Date().getFullYear() - 2, 0, 1)
const recordTimeMaxDate = new Date(new Date().getFullYear() + 1, 11, 31)

const bmiPreview = computed(() => {
  const h = parseMetricInput(height.value)
  const w = parseMetricInput(weight.value)
  if (h == null || w == null) return null
  if (vitalPlausibilityError('HEIGHT', h) || vitalPlausibilityError('WEIGHT', w)) return null
  return calcBmi(h, w)
})

const bmiStatus = computed(() => bmiBand(bmiPreview.value))

const measureLine = computed(() => {
  if (bmiPreview.value == null) return ''
  const h = height.value.trim()
  const w = weight.value.trim()
  if (!h || !w) return ''
  return `身高 ${h} cm · 体重 ${w} kg`
})

const heightError = computed(() => fieldError('HEIGHT', height.value, heightTouched.value))
const weightError = computed(() => fieldError('WEIGHT', weight.value, weightTouched.value))

function nowLocalInput() {
  const d = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function toApiDateTime(local: string) {
  if (!local) return undefined
  return local.length === 16 ? `${local}:00` : local
}

function formatRecordTime(local?: string) {
  if (!local) return ''
  return local.replace('T', ' ').slice(0, 16)
}

function formatBmi(value: number) {
  return value.toFixed(1)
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

function fieldError(metricType: 'HEIGHT' | 'WEIGHT', raw: string, touched: boolean) {
  if (!touched && !submitTried.value) return ''
  const text = raw.trim()
  if (!text) return metricType === 'HEIGHT' ? '请填写身高' : '请填写体重'
  const value = parseMetricInput(text)
  if (value == null) return '请输入数字'
  return vitalPlausibilityError(metricType, value) || ''
}

function goBack() {
  if (window.history.state?.back) router.back()
  else void router.replace('/home')
}

function scrollFieldIntoView(event: FocusEvent) {
  const el = event.target
  if (!(el instanceof HTMLElement)) return
  window.setTimeout(() => {
    el.scrollIntoView({ block: 'center', inline: 'nearest' })
  }, 280)
}

function markHeightDirty() {
  heightDirty = true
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
    showToast('请选择完整测量时间')
    return
  }
  recordedAt.value = `${y}-${mo}-${d}T${h}:${mi}`
  timePickerOpen.value = false
}

async function loadCurrentHeight() {
  try {
    const res = await api<{ data: MetricLatest[] }>('/api/c/v1/me/metrics/latest')
    const slot = (res.data || []).find((item) => item.metricType === 'HEIGHT')
    const value = slot?.value
    if (heightDirty || value == null || value === '') return
    height.value = String(value)
  } catch {
    /* 读不到已有身高时留空，用户仍可手填 */
  }
}

async function save() {
  if (saving.value) return
  submitTried.value = true
  heightTouched.value = true
  weightTouched.value = true
  if (!recordedAt.value) {
    showToast('请选择测量时间')
    return
  }
  const heightValue = parseMetricInput(height.value)
  const weightValue = parseMetricInput(weight.value)
  if (heightValue == null) {
    showToast(height.value.trim() ? '请输入数字' : '请填写身高')
    return
  }
  if (weightValue == null) {
    showToast(weight.value.trim() ? '请输入数字' : '请填写体重')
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
  void loadCurrentHeight()
})
</script>

<template>
  <div class="bmi-page">
    <header class="bmi-nav">
      <van-nav-bar title="记录 BMI" left-arrow :border="false" @click-left="goBack" />
    </header>

    <div class="bmi-main">
      <label class="bmi-field">
        <span class="bmi-field-label">身高</span>
        <span class="bmi-field-box">
          <input
            v-model="height"
            class="bmi-field-input"
            type="text"
            inputmode="numeric"
            enterkeyhint="done"
            autocomplete="off"
            placeholder="请输入"
            aria-label="身高，单位厘米"
            @input="markHeightDirty"
            @focus="scrollFieldIntoView"
            @blur="heightTouched = true"
          />
          <span class="bmi-field-unit">cm</span>
        </span>
        <span v-if="heightError" class="bmi-field-error">{{ heightError }}</span>
        <span v-else class="bmi-field-help">请输入您的身高</span>
      </label>

      <label class="bmi-field">
        <span class="bmi-field-label">体重</span>
        <span class="bmi-field-box">
          <input
            v-model="weight"
            class="bmi-field-input"
            type="text"
            inputmode="decimal"
            enterkeyhint="done"
            autocomplete="off"
            placeholder="请输入"
            aria-label="体重，单位千克"
            @focus="scrollFieldIntoView"
            @blur="weightTouched = true"
          />
          <span class="bmi-field-unit">kg</span>
        </span>
        <span v-if="weightError" class="bmi-field-error">{{ weightError }}</span>
        <span v-else class="bmi-field-help">请输入当前体重</span>
      </label>

      <section class="bmi-result" aria-live="polite">
        <h2>您的 BMI</h2>
        <template v-if="bmiPreview != null && bmiStatus">
          <p class="bmi-result-value">{{ formatBmi(bmiPreview) }}</p>
          <span class="bmi-result-status" :data-tone="bmiStatus.tone">{{ bmiStatus.label }}</span>
          <p v-if="measureLine" class="bmi-result-measure">{{ measureLine }}</p>
        </template>
        <p v-else class="bmi-result-empty">填写身高和体重后，将为您计算 BMI</p>
        <p class="bmi-result-note">BMI 是评估身体质量指数的参考指标。</p>
      </section>

      <button type="button" class="bmi-time" @click="openTimePicker">
        <span class="bmi-time-label">测量时间</span>
        <span class="bmi-time-value">{{ formatRecordTime(recordedAt) || '请选择测量时间' }}</span>
        <span class="bmi-time-arrow" aria-hidden="true"></span>
      </button>
    </div>

    <div class="bmi-footer">
      <van-button
        class="bmi-save"
        round
        block
        type="primary"
        :loading="saving"
        loading-text="保存记录"
        @click="save"
      >
        保存记录
      </van-button>
    </div>

    <van-popup
      v-model:show="timePickerOpen"
      class="bmi-time-popup"
      position="bottom"
      round
      teleport="body"
      :z-index="3100"
    >
      <van-picker-group
        title="测量时间"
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
.bmi-page {
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  height: var(--hx-app-height, 100dvh);
  min-height: var(--hx-app-height, 100dvh);
  overflow: hidden;
  background: var(--hx-page-bg);
  color: var(--hx-ink);
}
/* 顶栏白底延入安全区，避免状态栏下出现异色横条 */
.bmi-nav {
  flex: none;
  background: #fff;
  padding-top: env(safe-area-inset-top, 0px);
}
.bmi-page :deep(.van-nav-bar) {
  background: #fff;
  box-shadow: none;
}
.bmi-page :deep(.van-nav-bar__title) {
  font-weight: 700;
  color: var(--hx-ink);
}
.bmi-page :deep(.van-nav-bar .van-icon) {
  color: var(--hx-ink);
}
.bmi-main {
  flex: 1 1 auto;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  padding: 10px 16px 24px;
  -webkit-overflow-scrolling: touch;
}
.bmi-field {
  display: block;
  margin: 0 0 12px;
  padding: 10px 14px 8px;
  border-radius: 16px;
  background: var(--hx-card, #fff);
  box-shadow: var(--hx-elev-1);
}
.bmi-field-label {
  display: block;
  margin-bottom: 5px;
  font-size: 13px;
  font-weight: 600;
  color: var(--hx-muted);
}
.bmi-field-box {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  min-height: 44px;
  padding: 4px 12px;
  border: 1.5px solid var(--hx-n-200);
  border-radius: 12px;
  background: var(--hx-page-bg);
}
.bmi-field-box:focus-within {
  border-color: var(--hx-brand);
  background: #fff;
  box-shadow: 0 0 0 3px var(--hx-brand-soft);
}
.bmi-field-input {
  flex: 1 1 auto;
  width: 100%;
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--hx-ink);
  font: 700 30px/1.1 inherit;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.03em;
  caret-color: var(--hx-brand);
}
.bmi-field-input::placeholder {
  color: var(--hx-n-400);
  font-weight: 600;
  font-size: 20px;
  letter-spacing: 0;
}
.bmi-field-unit {
  flex: none;
  font-size: 15px;
  font-weight: 700;
  color: var(--hx-brand-deep);
}
.bmi-field-help,
.bmi-field-error {
  display: block;
  margin-top: 5px;
  font-size: 12px;
  line-height: 1.35;
}
.bmi-field-help { color: var(--hx-muted); }
.bmi-field-error { color: var(--hx-warn-text); }
.bmi-result {
  margin: 0 0 12px;
  padding: 12px 14px 10px;
  border-radius: 16px;
  background: var(--hx-brand-soft);
  text-align: center;
}
.bmi-result h2 {
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--hx-brand-deep);
}
.bmi-result-value {
  margin: 4px 0 6px;
  font-size: 42px;
  font-weight: 700;
  line-height: 1;
  letter-spacing: -0.03em;
  font-variant-numeric: tabular-nums;
  color: var(--hx-ink);
}
.bmi-result-status {
  display: inline-flex;
  align-items: center;
  min-height: 22px;
  padding: 0 10px;
  border-radius: 999px;
  background: #fff;
  color: var(--hx-brand-deep);
  font-size: 12px;
  font-weight: 700;
}
.bmi-result-status[data-tone='warn'],
.bmi-result-status[data-tone='danger'] {
  background: var(--hx-warn-bg);
  color: var(--hx-warn-text);
}
.bmi-result-measure {
  margin: 6px 0 0;
  font-size: 13px;
  line-height: 1.35;
  color: var(--hx-muted);
}
.bmi-result-empty {
  margin: 8px 0 4px;
  font-size: 15px;
  font-weight: 600;
  line-height: 1.4;
  color: var(--hx-ink);
}
.bmi-result-note {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.4;
  color: var(--hx-brand-deep);
}
.bmi-time {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  margin: 0;
  padding: 12px 14px;
  border: 0;
  border-radius: 16px;
  background: var(--hx-card, #fff);
  box-shadow: var(--hx-elev-1);
  text-align: left;
  cursor: pointer;
  font: inherit;
}
.bmi-time:focus-visible {
  outline: 2px solid var(--hx-brand);
  outline-offset: 2px;
}
.bmi-time-label {
  flex: none;
  font-size: 14px;
  font-weight: 600;
  color: var(--hx-ink);
}
.bmi-time-value {
  flex: 1 1 auto;
  min-width: 0;
  font-size: 14px;
  font-variant-numeric: tabular-nums;
  color: var(--hx-muted);
  text-align: right;
}
.bmi-time-arrow {
  flex: none;
  width: 8px;
  height: 8px;
  border-top: 1.5px solid var(--hx-n-500);
  border-right: 1.5px solid var(--hx-n-500);
  transform: rotate(45deg);
}
.bmi-footer {
  flex: none;
  padding: 10px 16px calc(10px + env(safe-area-inset-bottom, 0px));
  background: #fff;
  border-top: 1px solid var(--hx-n-200);
}
.bmi-footer :deep(.bmi-save.van-button--primary) {
  height: 48px;
  background: var(--hx-brand);
  border: 0;
  font-size: 16px;
  font-weight: 700;
}
.bmi-footer :deep(.bmi-save.van-button--primary:active) {
  background: var(--hx-brand-deep);
}
</style>

<style>
.van-popup.bmi-time-popup {
  width: 100% !important;
  max-width: 375px !important;
  left: 0 !important;
  right: 0 !important;
  margin-left: auto !important;
  margin-right: auto !important;
}
</style>
