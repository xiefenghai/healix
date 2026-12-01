<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import {
  bloodPressurePairError,
  parseMetricInput,
  vitalPlausibilityError,
} from '../shared/metric-ranges'
import RecordPageShell from '../shared/RecordPageShell.vue'
import bpArt from '../assets/images/record/bp-art.png'
import leafArt from '../assets/images/record/leaf-art.png'

interface MetricLatest {
  metricType: string
  value?: number | string | null
}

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
const currentSys = ref<number | null>(null)
const currentDia = ref<number | null>(null)
const isDirty = computed(() => !!(sys.value.trim() || dia.value.trim()))

const recordTimeMinDate = new Date(new Date().getFullYear() - 2, 0, 1)
const recordTimeMaxDate = new Date(new Date().getFullYear() + 1, 11, 31)

const currentLabel = computed(() => {
  if (currentSys.value == null || currentDia.value == null) return '—'
  return `${Math.round(currentSys.value)}/${Math.round(currentDia.value)}`
})

const recordTimeDisplay = computed(() => formatFriendlyTime(recordedAt.value))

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

function formatFriendlyTime(local?: string) {
  if (!local) return '请选择记录时间'
  const m = local.match(/^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/)
  if (!m) return local.replace('T', ' ').slice(0, 16)
  const [, , mo, d, h, mi] = m
  const today = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  const todayStr = `${today.getFullYear()}-${pad(today.getMonth() + 1)}-${pad(today.getDate())}`
  const dateStr = `${m[1]}-${mo}-${d}`
  if (dateStr === todayStr) return `今天 ${h}:${mi}`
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
  else void router.replace('/health')
}

function goHistory() {
  void router.push({ path: '/health/record', query: { metric: 'bp' } })
}

function scrollFieldIntoView(event: FocusEvent) {
  const el = event.target
  if (!(el instanceof HTMLElement)) return
  window.setTimeout(() => el.scrollIntoView({ block: 'center', inline: 'nearest' }), 280)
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

async function loadLatest() {
  try {
    const res = await api<{ data: MetricLatest[] }>('/api/c/v1/me/metrics/latest')
    const list = res.data || []
    const s = list.find((i) => i.metricType === 'BLOOD_PRESSURE_SYS')
    const d = list.find((i) => i.metricType === 'BLOOD_PRESSURE_DIA')
    const sv = s?.value == null || s.value === '' ? null : Number(s.value)
    const dv = d?.value == null || d.value === '' ? null : Number(d.value)
    // 当前血压仅展示；录入框保持空，避免未改动就保存成重复记录
    if (sv != null && Number.isFinite(sv)) currentSys.value = sv
    if (dv != null && Number.isFinite(dv)) currentDia.value = dv
  } catch {
    currentSys.value = null
    currentDia.value = null
  }
}

async function save() {
  if (saving.value) return
  submitTried.value = true
  sysTouched.value = true
  diaTouched.value = true
  if (!recordedAt.value) {
    showToast('请选择记录时间')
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

onMounted(() => {
  void loadLatest()
})
</script>

<template>
  <RecordPageShell
    title="血压记录"
    headline="记录血压"
    subtitle="关注血压变化，助力健康管理"
    :art-src="bpArt"
    :deco-src="leafArt"
    active-type="bp"
    :is-dirty="isDirty"
    @back="goBack"
    @history="goHistory"
  >
    <section class="current" aria-label="当前血压">
      <p class="lab">当前血压</p>
      <div class="cur-row">
        <div class="cur-val">
          <strong>{{ currentLabel }}</strong>
          <em v-if="currentSys != null && currentDia != null">mmHg</em>
        </div>
      </div>
    </section>

    <div class="ctx-block">
      <p class="lab">测量场景</p>
      <div class="meals" role="group" aria-label="测量场景">
        <button type="button" class="meal" :class="{ on: bpContext === 'HOME' }" @click="bpContext = 'HOME'">
          家庭自测
        </button>
        <button type="button" class="meal" :class="{ on: bpContext === 'CLINIC' }" @click="bpContext = 'CLINIC'">
          医院/诊室
        </button>
      </div>
      <p class="help-txt">医院测得请选「医院/诊室」，与家庭自测分开统计</p>
    </div>

    <label class="field">
      <span class="lab">收缩压</span>
      <span class="box" :class="{ err: !!sysError }">
        <input
          v-model="sys"
          class="input"
          type="text"
          inputmode="numeric"
          enterkeyhint="done"
          autocomplete="off"
          placeholder="请输入收缩压"
          aria-label="收缩压，单位毫米汞柱"
          @focus="scrollFieldIntoView"
          @blur="sysTouched = true"
        />
        <span class="unit">mmHg</span>
      </span>
      <span v-if="sysError" class="err-txt">{{ sysError }}</span>
      <span v-else class="help-txt">高压数值</span>
    </label>

    <label class="field">
      <span class="lab">舒张压</span>
      <span class="box" :class="{ err: !!diaError }">
        <input
          v-model="dia"
          class="input"
          type="text"
          inputmode="numeric"
          enterkeyhint="done"
          autocomplete="off"
          placeholder="请输入舒张压"
          aria-label="舒张压，单位毫米汞柱"
          @focus="scrollFieldIntoView"
          @blur="diaTouched = true"
        />
        <span class="unit">mmHg</span>
      </span>
      <span v-if="diaError" class="err-txt">{{ diaError }}</span>
      <span v-else class="help-txt">低压数值</span>
    </label>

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

    <van-popup
      v-model:show="timePickerOpen"
      class="bp-time-popup"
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
  </RecordPageShell>
</template>

<style scoped>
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
  font-variant-numeric: tabular-nums;
}
.cur-val em {
  font-style: normal;
  font-size: 14px;
  font-weight: 700;
  color: #627d98;
}
.ctx-block {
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
.time-block {
  margin: 12px 0 28px;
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
}
.cal {
  width: 20px;
  height: 20px;
  color: #627d98;
  flex: none;
}
.time-txt {
  flex: 1;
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
}
.save:disabled {
  opacity: 0.7;
}
</style>

<style>
.van-popup.bp-time-popup {
  width: 100% !important;
  max-width: 375px !important;
  left: 0 !important;
  right: 0 !important;
  margin-left: auto !important;
  margin-right: auto !important;
}
</style>
