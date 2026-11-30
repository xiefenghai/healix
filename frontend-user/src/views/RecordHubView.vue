<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import { patientStore } from '../shared/patient-store'
import WeightRecordPopup from '../shared/WeightRecordPopup.vue'

interface MetricLatest {
  metricType: string
  value?: number | string | null
  unit?: string
  recordedAt?: string
  mealContext?: string | null
}

const router = useRouter()
const loading = ref(true)
const selectedDate = ref(ymd(new Date()))
const dateOpen = ref(false)
const datePickerValue = ref<string[]>([])
const weightPopup = ref(false)

const latest = ref<MetricLatest[]>([])
const weightToday = ref<{ value: number; at: string } | null>(null)
const bpToday = ref<{ sys: number; dia: number; at: string } | null>(null)
const gluToday = ref<{ value: number; at: string; meal?: string } | null>(null)
const hrToday = ref<{ value: number; at: string } | null>(null)

const dietSummary = ref('')
const exerciseSummary = ref('')
const medSummary = ref('')
const waterSleepSummary = ref('')
const exerciseGoalMin = ref<number | null>(null)

const patient = computed(() => patientStore.currentPatient.value)
const inCare = computed(() => patient.value.inCare)

const dateCaption = computed(() => {
  const today = ymd(new Date())
  const d = parseYmd(selectedDate.value)
  const md = `${d.getMonth() + 1}月${String(d.getDate()).padStart(2, '0')}日`
  if (selectedDate.value === today) return `今天 · ${md}`
  return md
})

const recordedCount = computed(() => {
  let n = 0
  if (weightToday.value) n++
  if (bpToday.value) n++
  if (gluToday.value) n++
  if (hrToday.value) n++
  return n
})

const statusCapsule = computed(() => `今日已记录 ${recordedCount.value} 项`)

watch(
  () => patient.value.peopleId,
  () => {
    void bootstrap()
  },
)

onMounted(() => {
  void bootstrap()
})

async function bootstrap() {
  loading.value = true
  try {
    await patientStore.refresh()
    await loadAll()
  } finally {
    loading.value = false
  }
}

async function loadAll() {
  const day = selectedDate.value
  await Promise.all([loadVitals(day), loadLifestyle(day)])
}

async function loadVitals(day: string) {
  weightToday.value = null
  bpToday.value = null
  gluToday.value = null
  hrToday.value = null
  try {
    const res = await api<{ data: MetricLatest[] }>('/api/c/v1/me/metrics/latest')
    latest.value = res.data || []
  } catch {
    latest.value = []
  }

  const from = `${day}T00:00:00`
  const to = `${day}T23:59:59`
  try {
    const types = ['WEIGHT', 'BLOOD_PRESSURE_SYS', 'BLOOD_PRESSURE_DIA', 'BLOOD_GLUCOSE', 'HEART_RATE']
    const lists = await Promise.all(
      types.map((metricType) =>
        api<{ data: MetricLatest[] }>(
          `/api/c/v1/me/metrics?metricType=${metricType}&from=${encodeURIComponent(from)}&to=${encodeURIComponent(to)}&limit=20`,
        ).catch(() => ({ data: [] as MetricLatest[] })),
      ),
    )
    const byType = Object.fromEntries(types.map((t, i) => [t, lists[i]?.data || []])) as Record<
      string,
      MetricLatest[]
    >

    const w = newest(byType.WEIGHT) || sameDayLatest('WEIGHT', day)
    if (w) {
      const v = num(w.value)
      if (v != null) weightToday.value = { value: v, at: w.recordedAt || '' }
    }

    const sys = newest(byType.BLOOD_PRESSURE_SYS) || sameDayLatest('BLOOD_PRESSURE_SYS', day)
    const dia = newest(byType.BLOOD_PRESSURE_DIA) || sameDayLatest('BLOOD_PRESSURE_DIA', day)
    if (sys && dia) {
      const s = num(sys.value)
      const d = num(dia.value)
      if (s != null && d != null) {
        bpToday.value = { sys: s, dia: d, at: sys.recordedAt || dia.recordedAt || '' }
      }
    }

    const g = newest(byType.BLOOD_GLUCOSE) || sameDayLatest('BLOOD_GLUCOSE', day)
    if (g) {
      const v = num(g.value)
      if (v != null) {
        gluToday.value = { value: v, at: g.recordedAt || '', meal: g.mealContext || undefined }
      }
    }

    const hr = newest(byType.HEART_RATE) || sameDayLatest('HEART_RATE', day)
    if (hr) {
      const v = num(hr.value)
      if (v != null) hrToday.value = { value: v, at: hr.recordedAt || '' }
    }
  } catch {
    /* keep empty */
  }
}

async function loadLifestyle(day: string) {
  dietSummary.value = ''
  exerciseSummary.value = ''
  medSummary.value = ''
  waterSleepSummary.value = ''
  exerciseGoalMin.value = null

  const [diet, exercise, med, water, sleep, plan] = await Promise.all([
    api<{ data: { totalKcal?: number; meals?: Array<{ mealType?: string }> } }>(
      `/api/c/v1/me/diet/days/${day}`,
    ).catch(() => null),
    api<{ data: { totalMinutes?: number; weekMinutes?: number; targetMinutes?: number } }>(
      '/api/c/v1/me/exercise/week',
    ).catch(() => null),
    api<{
      data: { items?: Array<{ status?: string }> }
    }>(`/api/c/v1/me/medications/schedule?date=${day}`).catch(() => null),
    api<{ data: { intakeMl?: number; targetMl?: number | null } }>(`/api/c/v1/me/water/days/${day}`).catch(
      () => null,
    ),
    api<{ data: { totalHours?: number; hours?: number } }>(`/api/c/v1/me/sleep/days/${day}`).catch(() => null),
    api<{ data: any }>('/api/c/v1/me/care-plan').catch(() => null),
  ])

  const meals = diet?.data?.meals || []
  const kcal = diet?.data?.totalKcal
  if (meals.length || kcal) {
    const labels = meals
      .map((m) => mealLabel(m.mealType))
      .filter(Boolean)
      .slice(0, 2)
    const head = labels.length ? `已记${labels.join('、')}` : '已有饮食记录'
    dietSummary.value = kcal != null ? `${head} · ${Math.round(Number(kcal))} kcal` : head
  } else {
    dietSummary.value = inCare.value ? '按方案记录饮食' : '记录今日饮食'
  }

  const weekMin = exercise?.data?.weekMinutes ?? exercise?.data?.totalMinutes
  const target = exercise?.data?.targetMinutes
  if (target != null) exerciseGoalMin.value = Number(target)
  // 从方案文案兜底周目标
  if (exerciseGoalMin.value == null && plan?.data) {
    const blob = JSON.stringify(plan.data)
    const m = blob.match(/每周[^0-9]{0,12}(\d{2,3})\s*分钟/)
    if (m) exerciseGoalMin.value = Number(m[1])
  }
  if (inCare.value && exerciseGoalMin.value != null) {
    exerciseSummary.value = `目标 ${exerciseGoalMin.value} 分钟/周`
    if (weekMin != null) exerciseSummary.value += ` · 已完成 ${Math.round(Number(weekMin))} 分`
  } else if (weekMin != null) {
    exerciseSummary.value = `本周已运动 ${Math.round(Number(weekMin))} 分钟`
  } else {
    exerciseSummary.value = inCare.value ? '记录方案运动' : '记录今日运动'
  }

  const items = med?.data?.items || []
  const pending = items.filter((i) => {
    const s = (i.status || '').toUpperCase()
    return !s || s === 'PENDING' || s === 'DUE' || s === 'TODO'
  }).length
  if (inCare.value) {
    medSummary.value = pending > 0 ? `今日 ${pending} 项待服` : items.length ? '今日用药已完成' : '暂无用药任务'
  } else {
    medSummary.value = items.length ? `今日 ${items.length} 项用药` : '管理家庭药箱'
  }

  const intake = water?.data?.intakeMl
  const wTarget = water?.data?.targetMl
  const sleepH = sleep?.data?.totalHours ?? sleep?.data?.hours
  const waterPart =
    intake != null
      ? wTarget != null
        ? `饮水 ${Math.round(Number(intake))}/${Math.round(Number(wTarget))} ml`
        : `饮水 ${Math.round(Number(intake))} ml`
      : ''
  const sleepPart = sleepH != null ? `睡眠 ${Number(sleepH).toFixed(1)} h` : ''
  waterSleepSummary.value = [waterPart, sleepPart].filter(Boolean).join(' · ') || '记录饮水与睡眠'
}

function newest(list: MetricLatest[]) {
  if (!list?.length) return null
  return [...list].sort((a, b) => String(b.recordedAt || '').localeCompare(String(a.recordedAt || '')))[0]
}

function sameDayLatest(type: string, day: string) {
  const row = latest.value.find((m) => (m.metricType || '').toUpperCase() === type)
  if (!row?.recordedAt) return null
  if (String(row.recordedAt).slice(0, 10) !== day) return null
  return row
}

function openDate() {
  const d = parseYmd(selectedDate.value)
  datePickerValue.value = [
    String(d.getFullYear()),
    String(d.getMonth() + 1).padStart(2, '0'),
    String(d.getDate()).padStart(2, '0'),
  ]
  dateOpen.value = true
}

async function onDateConfirm() {
  dateOpen.value = false
  const [y, m, d] = datePickerValue.value
  selectedDate.value = `${y}-${m}-${d}`
  loading.value = true
  try {
    await loadAll()
  } finally {
    loading.value = false
  }
}

function goPatient() {
  void router.push('/patient-cards')
}

function closeHub() {
  if (window.history.length > 1) router.back()
  else void router.replace('/home')
}

function openWeight() {
  weightPopup.value = true
}

function goBp() {
  void router.push({ path: '/home', query: { record: 'bp' } })
}
function goGlucose() {
  void router.push({ path: '/home', query: { record: 'glucose' } })
}
function goHeart() {
  void router.push({ path: '/health/record', query: { metric: 'HEART_RATE' } })
}
function goDiet() {
  void router.push('/diet')
}
function goExercise() {
  void router.push('/exercise')
}
function goMed() {
  void router.push('/medications')
}
function goWaterSleep() {
  void router.push('/water')
}

function onWeightSaved() {
  void loadAll()
  window.dispatchEvent(new Event('healix:vitals-updated'))
}

function hm(iso?: string) {
  if (!iso) return ''
  const m = iso.match(/T(\d{2}):(\d{2})/) || iso.match(/\s(\d{2}):(\d{2})/)
  return m ? `${m[1]}:${m[2]}` : ''
}
function fmt1(n: number) {
  return (Math.round(n * 10) / 10).toFixed(1)
}
function num(v: unknown) {
  if (v == null || v === '') return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}
function ymd(d: Date) {
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}
function parseYmd(s: string) {
  const [y, m, d] = s.split('-').map(Number)
  return new Date(y, (m || 1) - 1, d || 1)
}
function mealLabel(t?: string) {
  const u = (t || '').toUpperCase()
  if (u.includes('BREAKFAST') || u === 'B') return '早餐'
  if (u.includes('LUNCH') || u === 'L') return '午餐'
  if (u.includes('DINNER') || u === 'D') return '晚餐'
  if (u.includes('SNACK')) return '加餐'
  return ''
}
function gluMealLabel(m?: string) {
  const u = (m || '').toUpperCase()
  if (u === 'FASTING') return '空腹'
  if (u === 'POSTPRANDIAL') return '餐后'
  if (u === 'RANDOM') return '随机'
  return ''
}

function onSyncHint() {
  showToast('设备同步即将上线')
}
</script>

<template>
  <div class="rh">
    <header class="rh-top">
      <div class="rh-title-row">
        <h1>健康记录</h1>
        <button type="button" class="patient-pill" @click="goPatient">
          <i class="dot" :class="{ care: inCare }" />
          <span class="nm">{{ patient.name }}</span>
          <em class="st">{{ inCare ? '在管' : '自用' }}</em>
          <span class="chev">▾</span>
        </button>
      </div>
      <div class="rh-sub">
        <button type="button" class="date-btn" @click="openDate">{{ dateCaption }} ▾</button>
        <span class="stat">{{ statusCapsule }}</span>
      </div>
    </header>

    <van-loading v-if="loading" class="boot" vertical>加载中</van-loading>

    <template v-else>
      <section class="sec">
        <h2>核心体征监测</h2>
        <div class="grid">
          <!-- 体重 -->
          <article class="card" @click="openWeight">
            <div class="card-hd">
              <span class="ico t-w" aria-hidden="true">
                <svg viewBox="0 0 24 24"><rect x="5" y="6" width="14" height="12" rx="2.5" fill="none" stroke="currentColor" stroke-width="1.7"/><circle cx="12" cy="12" r="2.4" fill="none" stroke="currentColor" stroke-width="1.7"/></svg>
              </span>
              <strong>体重</strong>
              <button type="button" class="plus" aria-label="记录体重" @click.stop="openWeight">+</button>
            </div>
            <template v-if="weightToday">
              <p class="big">{{ fmt1(weightToday.value) }} <small>kg</small></p>
              <p class="meta">今日 {{ hm(weightToday.at) || '—' }} 已记</p>
            </template>
            <template v-else>
              <p class="cta">去记录</p>
              <p class="meta">支持 0.1kg 精度</p>
            </template>
          </article>

          <!-- 血压 -->
          <article class="card" @click="goBp">
            <div class="card-hd">
              <span class="ico t-bp" aria-hidden="true">
                <svg viewBox="0 0 24 24"><path d="M3 12h4"/><rect x="7" y="6.5" width="10" height="11" rx="2.2" fill="none" stroke="currentColor" stroke-width="1.7"/><path d="M7 11.4h10M17 12h4" fill="none" stroke="currentColor" stroke-width="1.7"/></svg>
              </span>
              <strong>血压</strong>
              <button type="button" class="plus" aria-label="记录血压" @click.stop="goBp">+</button>
            </div>
            <template v-if="bpToday">
              <p class="big">{{ Math.round(bpToday.sys) }}/{{ Math.round(bpToday.dia) }} <small>mmHg</small></p>
              <p class="meta">{{ hm(bpToday.at) ? `今日 ${hm(bpToday.at)} 已记` : '今日已记' }}</p>
            </template>
            <template v-else>
              <p class="cta">去记录</p>
              <p class="meta">家庭血压监测</p>
            </template>
          </article>

          <!-- 血糖 -->
          <article class="card" @click="goGlucose">
            <div class="card-hd">
              <span class="ico t-g" aria-hidden="true">
                <svg viewBox="0 0 24 24"><path d="M12 4.2C9.4 7.6 7.6 10 7.6 12.6a4.4 4.4 0 108.8 0c0-2.6-1.8-5-4.4-8.4z" fill="none" stroke="currentColor" stroke-width="1.7"/></svg>
              </span>
              <strong>血糖</strong>
              <button type="button" class="plus" aria-label="记录血糖" @click.stop="goGlucose">+</button>
            </div>
            <template v-if="gluToday">
              <p class="big">{{ fmt1(gluToday.value) }} <small>mmol/L</small></p>
              <p class="meta">
                {{ gluMealLabel(gluToday.meal) || '已记' }}
                <template v-if="hm(gluToday.at)"> · {{ hm(gluToday.at) }}</template>
              </p>
            </template>
            <template v-else>
              <p class="cta">去记录</p>
              <p class="meta">空腹 / 餐后</p>
            </template>
          </article>

          <!-- 心率 / 血氧 -->
          <article class="card" @click="goHeart">
            <div class="card-hd">
              <span class="ico t-hr" aria-hidden="true">
                <svg viewBox="0 0 24 24"><path d="M4 14c2-6 5-9 8-9s6 3 8 9M8 14h.01M12 14h.01M16 14h.01M6 18h12" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/></svg>
              </span>
              <strong>心率 / 血氧</strong>
              <button type="button" class="plus" aria-label="记录心率" @click.stop="goHeart">+</button>
            </div>
            <template v-if="hrToday">
              <p class="big">{{ Math.round(hrToday.value) }} <small>次/分</small></p>
              <p class="meta">今日 {{ hm(hrToday.at) || '—' }} 已记</p>
            </template>
            <template v-else>
              <p class="cta">去记录</p>
              <p class="meta" @click.stop="onSyncHint">支持设备同步</p>
            </template>
          </article>
        </div>
      </section>

      <section class="sec">
        <h2>日常健康与方案打卡</h2>
        <div class="grid">
          <article class="card" @click="goDiet">
            <div class="card-hd">
              <span class="ico t-diet" aria-hidden="true">
                <svg viewBox="0 0 24 24"><path d="M6 3v8M9 3v8M6 7h3M7.5 11v10M16 3c-1.6 0-2.5 1.5-2.5 3.5S15 10 16 10v11M16 3c1.4 0 2.5 1.5 2.5 3.5S17.5 10 16 10" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/></svg>
              </span>
              <strong>饮食记录</strong>
            </div>
            <p class="line">{{ dietSummary }}</p>
          </article>
          <article class="card" @click="goExercise">
            <div class="card-hd">
              <span class="ico t-ex" aria-hidden="true">
                <svg viewBox="0 0 24 24"><circle cx="13" cy="4.5" r="1.6" fill="none" stroke="currentColor" stroke-width="1.7"/><path d="M11.5 8l-1.5 6 3 1.5 1.5-3 2 1.8M8 21l3-7M14.5 15.5L16 21" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/></svg>
              </span>
              <strong>运动记录</strong>
            </div>
            <p class="line">{{ exerciseSummary }}</p>
          </article>
          <article class="card" @click="goMed">
            <div class="card-hd">
              <span class="ico t-med" aria-hidden="true">
                <svg viewBox="0 0 24 24"><rect x="3" y="9" width="18" height="6" rx="3" fill="none" stroke="currentColor" stroke-width="1.7"/><path d="M12 9v6" fill="none" stroke="currentColor" stroke-width="1.7"/></svg>
              </span>
              <strong>用药打卡</strong>
            </div>
            <p class="line">{{ medSummary }}</p>
          </article>
          <article class="card" @click="goWaterSleep">
            <div class="card-hd">
              <span class="ico t-ws" aria-hidden="true">
                <svg viewBox="0 0 24 24"><path d="M12 4.2C9.4 7.6 7.6 10 7.6 12.6a4.4 4.4 0 108.8 0c0-2.6-1.8-5-4.4-8.4z" fill="none" stroke="currentColor" stroke-width="1.7"/></svg>
              </span>
              <strong>饮水与睡眠</strong>
            </div>
            <p class="line">{{ waterSleepSummary }}</p>
          </article>
        </div>
      </section>
    </template>

    <button type="button" class="fab-close" aria-label="关闭" @click="closeHub">×</button>

    <WeightRecordPopup v-model:show="weightPopup" :record-date="selectedDate" @saved="onWeightSaved" />

    <van-popup v-model:show="dateOpen" position="bottom" round teleport="body">
      <van-date-picker
        v-model="datePickerValue"
        title="选择记录日期"
        :min-date="new Date(2020, 0, 1)"
        :max-date="new Date()"
        @confirm="onDateConfirm"
        @cancel="dateOpen = false"
      />
    </van-popup>
  </div>
</template>

<style scoped>
.rh {
  --rh-brand: #239b72;
  --rh-brand-soft: #e8f6f1;
  --rh-page: #f7f9fa;
  --rh-card: #ffffff;
  --rh-shadow: 0 4px 16px rgba(16, 42, 67, 0.04);
  min-height: 100%;
  padding: calc(12px + env(safe-area-inset-top, 0px)) 16px calc(100px + env(safe-area-inset-bottom, 0px));
  background: linear-gradient(180deg, #e6f5ef 0%, #f7f9fa 100%);
  box-sizing: border-box;
}
.rh-top {
  margin-bottom: 18px;
}
.rh-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.rh-title-row h1 {
  margin: 0;
  font-size: 22px;
  font-weight: 800;
  color: #0f172a;
  letter-spacing: -0.02em;
}
.patient-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 58%;
  min-width: 0;
  height: 32px;
  padding: 0 10px;
  border: 0;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.92);
  box-shadow: var(--rh-shadow);
  font-family: inherit;
  cursor: pointer;
  color: #0f172a;
}
.patient-pill .dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #94a3b8;
  flex: none;
}
.patient-pill .dot.care {
  background: var(--rh-brand);
}
.patient-pill .nm {
  font-size: 12px;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.patient-pill .st {
  flex: none;
  font-style: normal;
  font-size: 10px;
  font-weight: 700;
  color: var(--rh-brand);
  background: var(--rh-brand-soft);
  padding: 1px 6px;
  border-radius: 999px;
}
.patient-pill .chev {
  flex: none;
  font-size: 10px;
  color: #94a3b8;
}
.rh-sub {
  margin-top: 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.date-btn {
  border: 0;
  background: transparent;
  padding: 0;
  font-size: 13px;
  font-weight: 700;
  color: #334155;
  font-family: inherit;
  cursor: pointer;
}
.stat {
  font-size: 11px;
  font-weight: 700;
  color: var(--rh-brand);
  background: var(--rh-brand-soft);
  padding: 4px 10px;
  border-radius: 999px;
}
.boot {
  margin: 48px auto;
}
.sec {
  margin-bottom: 20px;
}
.sec h2 {
  margin: 0 0 10px;
  font-size: 14px;
  font-weight: 800;
  color: #0f172a;
}
.grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
.card {
  position: relative;
  padding: 14px 12px 12px;
  border-radius: 16px;
  background: var(--rh-card);
  box-shadow: var(--rh-shadow);
  cursor: pointer;
  min-height: 118px;
  box-sizing: border-box;
}
.card-hd {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 10px;
}
.card-hd strong {
  flex: 1;
  font-size: 13px;
  font-weight: 800;
  color: #0f172a;
}
.ico {
  width: 28px;
  height: 28px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  flex: none;
}
.ico svg {
  width: 15px;
  height: 15px;
}
.ico.t-w {
  background: var(--rh-brand-soft);
  color: var(--rh-brand);
}
.ico.t-bp {
  background: #fde7ea;
  color: #e0435a;
}
.ico.t-g {
  background: #fff3da;
  color: #8a5c00;
}
.ico.t-hr {
  background: #ffe8f0;
  color: #b03060;
}
.ico.t-diet {
  background: #eefaf4;
  color: #0b7a66;
}
.ico.t-ex {
  background: #e4f6f1;
  color: #1f7a63;
}
.ico.t-med {
  background: #e9f0fd;
  color: #2c4f8f;
}
.ico.t-ws {
  background: #dff3ff;
  color: #1769a5;
}
.plus {
  flex: none;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 8px;
  background: var(--rh-brand-soft);
  color: var(--rh-brand);
  font-size: 18px;
  font-weight: 700;
  line-height: 1;
  cursor: pointer;
}
.big {
  margin: 0;
  font-size: 22px;
  font-weight: 800;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
}
.big small {
  font-size: 12px;
  font-weight: 700;
  color: #94a3b8;
}
.cta {
  margin: 8px 0 0;
  font-size: 18px;
  font-weight: 800;
  color: #0f172a;
}
.meta,
.line {
  margin: 8px 0 0;
  font-size: 12px;
  font-weight: 600;
  color: #94a3b8;
  line-height: 1.4;
}
.line {
  color: #64748b;
}
.fab-close {
  position: fixed;
  left: 50%;
  bottom: calc(28px + env(safe-area-inset-bottom, 0px));
  transform: translateX(-50%);
  z-index: 30;
  width: 56px;
  height: 56px;
  border: 0;
  border-radius: 999px;
  background: var(--rh-brand);
  color: #fff;
  font-size: 32px;
  line-height: 1;
  font-weight: 500;
  cursor: pointer;
  box-shadow: 0 10px 24px rgba(35, 155, 114, 0.35);
}
</style>
