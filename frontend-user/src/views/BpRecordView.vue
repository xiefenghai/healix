<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import {
  bloodPressurePairError,
  parseMetricInput,
  vitalPlausibilityError,
} from '../shared/metric-ranges'
import '../styles/record-form-page.css'

const router = useRouter()
const saving = ref(false)
const timePickerOpen = ref(false)
const datePickerValue = ref<string[]>([])
const timePickerValue = ref<string[]>([])
const sys = ref('')
const dia = ref('')
const bpContext = ref<'HOME' | 'CLINIC'>('HOME')
const recordedAt = ref(nowLocalInput())
const sysTouched = ref(false)
const diaTouched = ref(false)
const submitTried = ref(false)

const recordTimeMinDate = new Date(new Date().getFullYear() - 2, 0, 1)
const recordTimeMaxDate = new Date(new Date().getFullYear() + 1, 11, 31)

const previewLine = computed(() => {
  const s = parseMetricInput(sys.value)
  const d = parseMetricInput(dia.value)
  if (s == null || d == null) return ''
  return `${s}/${d} mmHg`
})

const sysError = computed(() => fieldError('BLOOD_PRESSURE_SYS', sys.value, sysTouched.value, '请填写收缩压'))
const diaError = computed(() => fieldError('BLOOD_PRESSURE_DIA', dia.value, diaTouched.value, '请填写舒张压'))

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

function fieldError(
  metricType: 'BLOOD_PRESSURE_SYS' | 'BLOOD_PRESSURE_DIA',
  raw: string,
  touched: boolean,
  emptyMsg: string,
) {
  if (!touched && !submitTried.value) return ''
  const text = raw.trim()
  if (!text) return emptyMsg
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
  sysTouched.value = true
  diaTouched.value = true
  if (!recordedAt.value) {
    showToast('请选择测量时间')
    return
  }
  const sysValue = parseMetricInput(sys.value)
  const diaValue = parseMetricInput(dia.value)
  if (sysValue == null) {
    showToast(sys.value.trim() ? '请输入数字' : '请填写收缩压')
    return
  }
  if (diaValue == null) {
    showToast(dia.value.trim() ? '请输入数字' : '请填写舒张压')
    return
  }
  const sysErr = vitalPlausibilityError('BLOOD_PRESSURE_SYS', sysValue)
  if (sysErr) {
    showToast(sysErr)
    return
  }
  const diaErr = vitalPlausibilityError('BLOOD_PRESSURE_DIA', diaValue)
  if (diaErr) {
    showToast(diaErr)
    return
  }
  const pairErr = bloodPressurePairError(sysValue, diaValue)
  if (pairErr) {
    showToast(pairErr)
    return
  }

  const recorded = toApiDateTime(recordedAt.value)
  const ctx = bpContext.value === 'CLINIC' ? 'CLINIC' : 'HOME'
  saving.value = true
  try {
    await api('/api/c/v1/vitals', {
      method: 'POST',
      body: JSON.stringify({
        metricType: 'BLOOD_PRESSURE_SYS',
        value: sysValue,
        unit: 'mmHg',
        bpContext: ctx,
        recordedAt: recorded,
      }),
    })
    await api('/api/c/v1/vitals', {
      method: 'POST',
      body: JSON.stringify({
        metricType: 'BLOOD_PRESSURE_DIA',
        value: diaValue,
        unit: 'mmHg',
        bpContext: ctx,
        recordedAt: recorded,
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
      <van-nav-bar title="记录血压" left-arrow :border="false" @click-left="goBack" />
    </header>

    <div class="rfp-main">
      <div class="rfp-chips" role="group" aria-label="测量场景">
        <button
          type="button"
          class="rfp-chip"
          :class="{ on: bpContext === 'HOME' }"
          @click="bpContext = 'HOME'"
        >
          家庭自测
        </button>
        <button
          type="button"
          class="rfp-chip"
          :class="{ on: bpContext === 'CLINIC' }"
          @click="bpContext = 'CLINIC'"
        >
          医院/诊室
        </button>
      </div>
      <p class="rfp-hint">医院测得的血压请选「医院/诊室」，与家庭自测分开统计</p>

      <label class="rfp-field">
        <span class="rfp-field-label">收缩压</span>
        <span class="rfp-field-box">
          <input
            v-model="sys"
            class="rfp-field-input"
            type="text"
            inputmode="numeric"
            enterkeyhint="done"
            autocomplete="off"
            placeholder="请输入"
            aria-label="收缩压，单位毫米汞柱"
            @focus="scrollFieldIntoView"
            @blur="sysTouched = true"
          />
          <span class="rfp-field-unit">mmHg</span>
        </span>
        <span v-if="sysError" class="rfp-field-error">{{ sysError }}</span>
        <span v-else class="rfp-field-help">高压数值</span>
      </label>

      <label class="rfp-field">
        <span class="rfp-field-label">舒张压</span>
        <span class="rfp-field-box">
          <input
            v-model="dia"
            class="rfp-field-input"
            type="text"
            inputmode="numeric"
            enterkeyhint="done"
            autocomplete="off"
            placeholder="请输入"
            aria-label="舒张压，单位毫米汞柱"
            @focus="scrollFieldIntoView"
            @blur="diaTouched = true"
          />
          <span class="rfp-field-unit">mmHg</span>
        </span>
        <span v-if="diaError" class="rfp-field-error">{{ diaError }}</span>
        <span v-else class="rfp-field-help">低压数值</span>
      </label>

      <section v-if="previewLine" class="rfp-result" aria-live="polite">
        <h2>本次血压</h2>
        <p class="rfp-result-value">{{ previewLine }}</p>
        <p class="rfp-result-note">
          {{ bpContext === 'CLINIC' ? '医院/诊室测量' : '家庭自测' }}
        </p>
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
