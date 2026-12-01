<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import {
  glucoseMealLabel,
  glucoseRefText,
  parseMetricInput,
  vitalPlausibilityError,
} from '../shared/metric-ranges'
import '../styles/record-form-page.css'

type MealContext = 'FASTING' | 'POSTPRANDIAL' | 'RANDOM'

const MEALS: Array<{ value: MealContext; label: string }> = [
  { value: 'FASTING', label: '空腹' },
  { value: 'POSTPRANDIAL', label: '餐后' },
  { value: 'RANDOM', label: '随机' },
]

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

const previewValue = computed(() => {
  const v = parseMetricInput(glucose.value)
  if (v == null) return ''
  return `${v} mmol/L`
})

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
  else void router.replace('/home')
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
    showToast('请选择完整测量时间')
    return
  }
  recordedAt.value = `${y}-${mo}-${d}T${h}:${mi}`
  timePickerOpen.value = false
}

async function save() {
  if (saving.value) return
  submitTried.value = true
  glucoseTouched.value = true
  if (!recordedAt.value) {
    showToast('请选择测量时间')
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
</script>

<template>
  <div class="rfp-page">
    <header class="rfp-nav">
      <van-nav-bar title="记录血糖" left-arrow :border="false" @click-left="goBack" />
    </header>

    <div class="rfp-main">
      <div class="rfp-chips" role="group" aria-label="餐次">
        <button
          v-for="m in MEALS"
          :key="m.value"
          type="button"
          class="rfp-chip"
          :class="{ on: mealContext === m.value }"
          @click="mealContext = m.value"
        >
          {{ m.label }}
        </button>
      </div>
      <p class="rfp-hint">参考范围：{{ glucoseRefText(mealContext) }}</p>

      <label class="rfp-field">
        <span class="rfp-field-label">血糖</span>
        <span class="rfp-field-box">
          <input
            v-model="glucose"
            class="rfp-field-input"
            type="text"
            inputmode="decimal"
            enterkeyhint="done"
            autocomplete="off"
            placeholder="请输入"
            aria-label="血糖，单位毫摩尔每升"
            @focus="scrollFieldIntoView"
            @blur="glucoseTouched = true"
          />
          <span class="rfp-field-unit">mmol/L</span>
        </span>
        <span v-if="glucoseError" class="rfp-field-error">{{ glucoseError }}</span>
        <span v-else class="rfp-field-help">请输入本次血糖值</span>
      </label>

      <section v-if="previewValue" class="rfp-result" aria-live="polite">
        <h2>本次血糖</h2>
        <p class="rfp-result-value">{{ previewValue }}</p>
        <p class="rfp-result-note">{{ glucoseMealLabel(mealContext) }}</p>
      </section>

      <button type="button" class="rfp-time" @click="openTimePicker">
        <span class="rfp-time-label">测量时间</span>
        <span class="rfp-time-value">{{ formatRecordTime(recordedAt) || '请选择测量时间' }}</span>
        <span class="rfp-time-arrow" aria-hidden="true" />
      </button>
    </div>

    <div class="rfp-footer">
      <van-button round block type="primary" :loading="saving" loading-text="保存记录" @click="save">
        保存记录
      </van-button>
    </div>

    <van-popup
      v-model:show="timePickerOpen"
      class="rfp-time-popup"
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
