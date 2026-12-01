<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showToast } from 'vant'
import * as echarts from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, MarkPointComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsType } from 'echarts/core'
import { api } from '../api/http'
import { ymd } from '../shared/diet'
import { abnormalLabel, evaluateBloodPressure, evaluateGlucose } from '../shared/metric-ranges'
import {
  findingsSummaryText,
  formatDateTime,
  formatExamSource,
  formatExamType,
  formatLabSource,
  formatSpecimenType,
} from '../shared/health-data-labels'
import { patientStore } from '../shared/patient-store'
import HealthHubHeader from './health-hub/HealthHubHeader.vue'
import HealthManagerStrip from './health-hub/HealthManagerStrip.vue'
import HealthPlanCard from './health-hub/HealthPlanCard.vue'
import HealthMetricGrid from './health-hub/HealthMetricGrid.vue'
import type { MetricCard } from './health-hub/HealthMetricGrid.vue'
import HealthLifestyleRow from './health-hub/HealthLifestyleRow.vue'
import type { LifestyleItem } from './health-hub/HealthLifestyleRow.vue'
import HealthArchiveRow from './health-hub/HealthArchiveRow.vue'
import type { ArchiveItem } from './health-hub/HealthArchiveRow.vue'
import HealthRecentList from './health-hub/HealthRecentList.vue'
import type { RecentItem } from './health-hub/HealthRecentList.vue'
import {
  computePlanProgress,
  pickPrimaryGoal,
  type PlanGoalItem,
} from './health-hub/planProgress'
import RecordIcon from '../shared/RecordIcon.vue'

echarts.use([LineChart, GridComponent, TooltipComponent, MarkPointComponent, CanvasRenderer])

interface Metric {
  id: string
  metricType: string
  value: number
  unit?: string
  recordedAt?: string
  groupId?: string
  extra?: { mealContext?: string } | null
}

interface SleepDayLite {
  date?: string
  durationMin?: number | null
  quality?: string | null
}

type RangeKey = '7' | '30' | '90'
type TrendMetricKey = 'weight' | 'bp' | 'sugar'

const route = useRoute()
const router = useRouter()
const isTabPage = computed(() => route.path === '/health')

const inCare = ref(false)
const bootReady = ref(false)
const displayName = ref('')
const avatarUrl = ref('')
const managerName = ref('')
const managerAvatarUrl = ref('')
/** 健康趋势当前指标：与身体指标卡片联动 */
const trendMetric = ref<TrendMetricKey>('weight')

const carePlan = ref<{
  plan?: { title?: string; goalSummary?: string; status?: string }
  activeVersion?: {
    title?: string
    staffName?: string | null
    staffAvatarUrl?: string | null
    publishedAt?: string
    phaseGoals?: { items?: PlanGoalItem[] | null; primaryMetric?: string | null } | null
    healthGoals?: { items?: PlanGoalItem[] | null; primaryMetric?: string | null } | null
  }
} | null>(null)

const sleepDay = ref<SleepDayLite | null>(null)
const rangeDays = ref<RangeKey>('7')
const trendLoading = ref(false)
const metrics = ref<Metric[]>([])
const chartRef = ref<HTMLDivElement | null>(null)
let chart: EChartsType | null = null
let resizeObserver: ResizeObserver | null = null

const lifestyleDone = ref<Record<string, boolean>>({
  diet: false,
  exercise: false,
  water: false,
  sleep: false,
  mood: false,
})

const labs = ref<any[]>([])
const exams = ref<any[]>([])
const extrasLoading = ref(false)
const stackTab = ref<'labs' | 'exams'>('labs')

const RANGE_OPTS: Array<{ key: RangeKey; label: string }> = [
  { key: '7', label: '近7天' },
  { key: '30', label: '近30天' },
  { key: '90', label: '近90天' },
]

const ARCHIVE_ITEMS: ArchiveItem[] = [
  { key: 'archive', label: '基础档案', to: '/archive' },
  { key: 'exam', label: '体检检验', to: '/health-data?tab=labs' },
  { key: 'followup', label: '随访记录', to: '/followups' },
  { key: 'device', label: '智能设备', action: 'device' },
]

function formatNum(n: number | null | undefined, digits = 1) {
  if (n == null || !Number.isFinite(n)) return '—'
  return Number(n.toFixed(digits)).toString()
}

function rangeBounds(days: number): { from: string; to: string } {
  const toDate = new Date()
  const fromDate = new Date()
  fromDate.setDate(fromDate.getDate() - days)
  fromDate.setHours(0, 0, 0, 0)
  toDate.setHours(23, 59, 59, 999)
  const pad = (n: number) => String(n).padStart(2, '0')
  const fmt = (d: Date) =>
    `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
  return { from: fmt(fromDate), to: fmt(toDate) }
}

function sortAsc(rows: Metric[]) {
  return [...rows].sort((a, b) => String(a.recordedAt).localeCompare(String(b.recordedAt)))
}

function ofType(type: string) {
  return sortAsc(metrics.value.filter((m) => m.metricType === type))
}

function numericRows(type: string) {
  return ofType(type).filter((r) => r.value != null && Number.isFinite(Number(r.value)))
}

function formatAxisTime(iso?: string) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return String(iso).slice(5, 10)
  return `${d.getMonth() + 1}/${d.getDate()}`
}

function isTodayIso(iso?: string) {
  if (!iso) return false
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return false
  const now = new Date()
  return (
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate()
  )
}

function formatMeasured(iso?: string) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return String(iso).slice(5, 16).replace('T', ' ')
  const pad = (n: number) => String(n).padStart(2, '0')
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  return isTodayIso(iso) ? `今天 ${hm}` : `${d.getMonth() + 1}/${d.getDate()} ${hm}`
}

function buildAxisLabels(isos: string[]) {
  return isos.map((iso, i) => {
    const isLast = i === isos.length - 1
    const day = formatAxisTime(iso)
    if (isLast) {
      if (isTodayIso(iso)) return '今天'
      return day || '今天'
    }
    const prev = i > 0 ? formatAxisTime(isos[i - 1]) : ''
    if (day && day === prev) return ''
    return day
  })
}

function yAxisPad(vals: number[]) {
  const finite = vals.filter((n) => Number.isFinite(n))
  if (!finite.length) return {}
  const min = Math.min(...finite)
  const max = Math.max(...finite)
  if (min === max) {
    const d = Math.abs(min) * 0.12 || 1
    return { min: min - d, max: max + d }
  }
  const span = max - min
  return { min: min - span * 0.28, max: max + span * 0.18 }
}

/** 有真实方案标题才展示；未入组严禁展示方案进度 */
const planTitle = computed(() => {
  const t = (
    carePlan.value?.activeVersion?.title ||
    carePlan.value?.plan?.title ||
    ''
  ).trim()
  return t
})
const showPlanSection = computed(() => inCare.value && !!planTitle.value)

const currentWeightKg = computed(() => {
  const w = numericRows('WEIGHT')
  const last = w[w.length - 1]
  return last ? Number(last.value) : null
})

const planProgress = computed(() => {
  const ver = carePlan.value?.activeVersion
  const blob = ver?.healthGoals || ver?.phaseGoals || null
  const item = pickPrimaryGoal(blob)
  return computePlanProgress(item, currentWeightKg.value)
})

const weightWow = computed(() => {
  const rows = numericRows('WEIGHT')
  if (rows.length < 2) return null
  const last = rows[rows.length - 1]
  const lastT = new Date(last.recordedAt || '').getTime()
  if (Number.isNaN(lastT)) return null
  const target = lastT - 7 * 24 * 3600 * 1000
  let base: Metric | null = null
  for (const r of rows) {
    const t = new Date(r.recordedAt || '').getTime()
    if (!Number.isNaN(t) && t <= target) base = r
  }
  if (!base) return null
  const diff = Number(last.value) - Number(base.value)
  if (Math.abs(diff) < 0.05) return '较上周持平'
  return `较上周 ${diff < 0 ? '↓' : '↑'} ${Math.abs(diff).toFixed(1)}kg`
})

const metricCards = computed<MetricCard[]>(() => {
  const w = numericRows('WEIGHT')
  const wLast = w[w.length - 1]
  const sys = numericRows('BLOOD_PRESSURE_SYS')
  const dia = numericRows('BLOOD_PRESSURE_DIA')
  const sysLast = sys[sys.length - 1]
  const diaLast = dia[dia.length - 1]
  const bpHas = !!(sysLast && diaLast)
  const g = numericRows('BLOOD_GLUCOSE')
  const gLast = g[g.length - 1]
  const h = numericRows('HEIGHT')
  const hLast = h[h.length - 1]

  const bpFlag = bpHas ? evaluateBloodPressure(Number(sysLast.value), Number(diaLast.value)) : null
  const gFlag = gLast ? evaluateGlucose(Number(gLast.value), gLast.extra?.mealContext || null) : null
  const bpLabel = abnormalLabel(bpFlag)
  const gLabel = abnormalLabel(gFlag)

  return [
    {
      key: 'weight',
      name: '体重',
      value: wLast ? formatNum(Number(wLast.value)) : '—',
      unit: 'kg',
      hasValue: !!wLast,
      footer: wLast ? weightWow.value || `最近更新 ${formatMeasured(wLast.recordedAt)}` : '去记录体重',
      tone: weightWow.value?.includes('↓') ? 'ok' : null,
      to: '/health/bmi',
    },
    {
      key: 'bp',
      name: '血压',
      value: bpHas
        ? `${Math.round(Number(sysLast.value))}/${Math.round(Number(diaLast.value))}`
        : '—',
      unit: 'mmHg',
      hasValue: bpHas,
      footer: bpHas
        ? [bpLabel || '已记录', formatMeasured(sysLast.recordedAt || diaLast.recordedAt)]
            .filter(Boolean)
            .join(' · ')
        : '去记录血压',
      tone: bpFlag === 'N' ? 'ok' : bpFlag ? 'warn' : null,
      to: '/health/bp',
    },
    {
      key: 'sugar',
      name: '血糖',
      value: gLast ? formatNum(Number(gLast.value)) : '—',
      unit: 'mmol/L',
      hasValue: !!gLast,
      footer: gLast
        ? [gLabel || '已记录', formatMeasured(gLast.recordedAt)].filter(Boolean).join(' · ')
        : '去记录血糖',
      tone: gFlag === 'N' ? 'ok' : gFlag ? 'warn' : null,
      to: '/health/glucose',
    },
    {
      key: 'height',
      name: '身高',
      value: hLast ? formatNum(Number(hLast.value), 0) : '—',
      unit: 'cm',
      hasValue: !!hLast,
      footer: hLast ? `最近更新 ${formatMeasured(hLast.recordedAt)}` : '去记录身高',
      tone: null,
      to: '/health/bmi',
    },
  ]
})

const lifestyleItems = computed<LifestyleItem[]>(() => [
  {
    key: 'diet',
    label: '饮食记录',
    to: '/diet',
    done: lifestyleDone.value.diet,
    bg: 'var(--hx-c-diet-bg, #fff4e8)',
    fg: 'var(--hx-c-diet, #e58e26)',
  },
  {
    key: 'exercise',
    label: '运动记录',
    to: '/exercise',
    done: lifestyleDone.value.exercise,
    bg: 'var(--hx-c-move-bg, #e8f7f1)',
    fg: 'var(--hx-c-move, #239b72)',
  },
  {
    key: 'water',
    label: '饮水记录',
    to: '/water',
    done: lifestyleDone.value.water,
    bg: 'var(--hx-water-soft, #e8f4ff)',
    fg: 'var(--hx-water, #3b82f6)',
  },
  {
    key: 'sleep',
    label: '睡眠记录',
    to: '/sleep',
    done: lifestyleDone.value.sleep,
    bg: 'var(--hx-c-sleep-bg, #f2ecff)',
    fg: 'var(--hx-c-sleep, #7c3aed)',
  },
  {
    key: 'mood',
    label: '心理记录',
    to: '/mood',
    done: lifestyleDone.value.mood,
    bg: 'var(--hx-c-mood-bg, #ffe8ef)',
    fg: 'var(--hx-c-mood, #e11d48)',
  },
])

const lifestyleDoneCount = computed(
  () => lifestyleItems.value.filter((it) => it.done).length,
)

const TREND_META: Record<
  TrendMetricKey,
  { tag: string; unit: string; empty: string; recordPath: string; color: string }
> = {
  weight: {
    tag: '体重变化',
    unit: 'kg',
    empty: '暂无体重记录，去记录体重',
    recordPath: '/health/bmi',
    color: '#239B72',
  },
  bp: {
    tag: '血压变化（收缩压）',
    unit: 'mmHg',
    empty: '暂无血压记录，去记录血压',
    recordPath: '/health/bp',
    color: '#3B82F6',
  },
  sugar: {
    tag: '血糖变化',
    unit: 'mmol/L',
    empty: '暂无血糖记录，去记录血糖',
    recordPath: '/health/glucose',
    color: '#E58E26',
  },
}

function trendSeriesRows(): Metric[] {
  if (trendMetric.value === 'bp') return numericRows('BLOOD_PRESSURE_SYS')
  if (trendMetric.value === 'sugar') return numericRows('BLOOD_GLUCOSE')
  return numericRows('WEIGHT')
}

const trendHasSeries = computed(() => trendSeriesRows().length > 0)

const trendMeta = computed(() => TREND_META[trendMetric.value])

const trendSummary = computed(() => {
  const meta = TREND_META[trendMetric.value]
  if (trendMetric.value === 'bp') {
    const sys = numericRows('BLOOD_PRESSURE_SYS')
    const dia = numericRows('BLOOD_PRESSURE_DIA')
    if (!sys.length) return { val: '—', unit: meta.unit, delta: '暂无血压记录' }
    const s = sys[sys.length - 1]
    const d = dia[dia.length - 1]
    const val =
      d && Math.abs(new Date(d.recordedAt || '').getTime() - new Date(s.recordedAt || '').getTime()) < 120000
        ? `${Math.round(Number(s.value))}/${Math.round(Number(d.value))}`
        : `${Math.round(Number(s.value))}`
    return {
      val,
      unit: meta.unit,
      delta: formatMeasured(s.recordedAt) ? `最近 ${formatMeasured(s.recordedAt)}` : '继续记录观察趋势',
    }
  }
  const rows = trendSeriesRows()
  if (!rows.length) return { val: '—', unit: meta.unit, delta: meta.empty }
  const last = rows[rows.length - 1]
  return {
    val: formatNum(Number(last.value), trendMetric.value === 'sugar' ? 1 : 1),
    unit: meta.unit,
    delta:
      trendMetric.value === 'weight'
        ? weightWow.value || '继续记录观察趋势'
        : formatMeasured(last.recordedAt)
          ? `最近 ${formatMeasured(last.recordedAt)}`
          : '继续记录观察趋势',
  }
})

const recentItems = computed<RecentItem[]>(() => {
  type Cand = { at: number; item: RecentItem }
  const cands: Cand[] = []

  const pushMetric = (type: string, title: string, to: string, fmt: (m: Metric) => string) => {
    const rows = ofType(type)
    const last = rows[rows.length - 1]
    if (!last?.recordedAt) return
    const at = new Date(last.recordedAt).getTime()
    if (Number.isNaN(at)) return
    cands.push({
      at,
      item: {
        key: `${type}-${last.id}`,
        title,
        time: formatMeasured(last.recordedAt),
        value: fmt(last),
        to,
      },
    })
  }

  pushMetric('WEIGHT', '体重记录', '/health/bmi', (m) => `${formatNum(Number(m.value))} kg`)
  const sys = numericRows('BLOOD_PRESSURE_SYS')
  const dia = numericRows('BLOOD_PRESSURE_DIA')
  if (sys.length && dia.length) {
    const s = sys[sys.length - 1]
    const d = dia[dia.length - 1]
    const at = new Date(s.recordedAt || d.recordedAt || '').getTime()
    if (!Number.isNaN(at)) {
      cands.push({
        at,
        item: {
          key: `bp-${s.id}`,
          title: '血压记录',
          time: formatMeasured(s.recordedAt || d.recordedAt),
          value: `${Math.round(Number(s.value))}/${Math.round(Number(d.value))} mmHg`,
          to: '/health/bp',
        },
      })
    }
  }
  pushMetric('BLOOD_GLUCOSE', '血糖记录', '/health/glucose', (m) => `${formatNum(Number(m.value))} mmol/L`)

  const sleepMin = Number(sleepDay.value?.durationMin)
  if (sleepDay.value?.date && Number.isFinite(sleepMin) && sleepMin > 0) {
    const iso = `${sleepDay.value.date}T23:59:00`
    cands.push({
      at: new Date(iso).getTime(),
      item: {
        key: `sleep-${sleepDay.value.date}`,
        title: '睡眠记录',
        time: sleepDay.value.date === ymd(new Date()) ? '今天' : sleepDay.value.date.slice(5).replace('-', '/'),
        value: `${formatNum(sleepMin / 60)} 小时`,
        to: '/sleep',
      },
    })
  }

  return cands
    .sort((a, b) => b.at - a.at)
    .slice(0, 3)
    .map((c) => c.item)
})

function disposeChart() {
  resizeObserver?.disconnect()
  resizeObserver = null
  chart?.dispose()
  chart = null
}

function bindResize() {
  resizeObserver?.disconnect()
  if (!chartRef.value || !chart) return
  resizeObserver = new ResizeObserver(() => chart?.resize())
  resizeObserver.observe(chartRef.value)
}

function trendAreaFill(color: string) {
  return {
    type: 'linear' as const,
    x: 0,
    y: 0,
    x2: 0,
    y2: 1,
    colorStops: [
      { offset: 0, color: color === '#239B72' ? 'rgba(35, 155, 114, 0.22)' : color === '#3B82F6' ? 'rgba(59, 130, 246, 0.18)' : 'rgba(229, 142, 38, 0.18)' },
      { offset: 1, color: 'rgba(255, 255, 255, 0)' },
    ],
  }
}

async function paintChart() {
  await nextTick()
  if (!trendHasSeries.value) {
    disposeChart()
    return
  }
  if (!chartRef.value) return
  if (!chart) chart = echarts.init(chartRef.value)
  const rows = trendSeriesRows()
  const cats = buildAxisLabels(rows.map((r) => r.recordedAt || ''))
  const vals = rows.map((r) => Number(r.value))
  const lastIdx = vals.length - 1
  const meta = TREND_META[trendMetric.value]
  const lineColor = meta.color
  const unit = meta.unit
  chart.setOption(
    {
      grid: {
        left: 36,
        right: 14,
        top: 28,
        bottom: 28,
        containLabel: false,
      },
      tooltip: {
        trigger: 'axis',
        confine: true,
        backgroundColor: 'rgba(16, 42, 67, 0.92)',
        borderWidth: 0,
        padding: [6, 10],
        textStyle: { color: '#fff', fontSize: 12, fontWeight: 600 },
        axisPointer: { type: 'line', lineStyle: { color: 'rgba(148, 163, 184, 0.45)' } },
        position: (pos: number[], _params: unknown, _dom: unknown, _rect: unknown, size: { contentSize: number[]; viewSize: number[] }) => {
          const [x, y] = pos
          const [cw, ch] = size.contentSize
          const [vw] = size.viewSize
          const left = Math.min(Math.max(x - cw / 2, 8), vw - cw - 8)
          const top = Math.max(y - ch - 14, 4)
          return [left, top]
        },
        formatter: (params: unknown) => {
          const p = Array.isArray(params) ? params[0] : params
          const row = p as { value?: number | string; axisValue?: string }
          const v = row?.value
          if (v == null || v === '') return ''
          const axis = row.axisValue ? `${row.axisValue}<br/>` : ''
          return `${axis}${v} ${unit}`
        },
      },
      xAxis: {
        type: 'category',
        data: cats,
        boundaryGap: false,
        axisLine: { show: false },
        axisTick: { show: false },
        axisLabel: {
          color: '#94a3b8',
          fontSize: 11,
          hideOverlap: true,
          margin: 10,
          formatter: (v: string) => v || '',
        },
      },
      yAxis: {
        type: 'value',
        ...yAxisPad(vals),
        splitNumber: 4,
        splitLine: { lineStyle: { color: '#eef2f6', type: 'dashed' } },
        axisLabel: {
          color: '#94a3b8',
          fontSize: 11,
          margin: 6,
          formatter: (v: number) => {
            if (!Number.isFinite(v)) return ''
            return Number.isInteger(v) ? String(v) : v.toFixed(1)
          },
        },
      },
      series: [
        {
          type: 'line',
          data: vals,
          smooth: true,
          symbol: 'circle',
          symbolSize: 7,
          showSymbol: vals.length <= 10,
          lineStyle: { width: 2.5, color: lineColor },
          itemStyle: { color: lineColor },
          areaStyle: trendAreaFill(lineColor),
          markPoint:
            lastIdx >= 0
              ? {
                  symbol: 'circle',
                  symbolSize: 12,
                  itemStyle: { color: lineColor, borderColor: '#fff', borderWidth: 2 },
                  label: {
                    show: true,
                    position: 'top',
                    distance: 10,
                    color: '#102A43',
                    fontSize: 11,
                    fontWeight: 700,
                    formatter: ({ value }: { value?: number | string }) =>
                      value == null || value === '' ? '' : `${value} ${unit}`,
                  },
                  data: [{ coord: [lastIdx, vals[lastIdx]], value: vals[lastIdx], name: 'latest' }],
                }
              : undefined,
        },
      ],
    },
    true,
  )
  chart.resize()
  bindResize()
}

function onSelectTrendMetric(key: string) {
  if (key !== 'weight' && key !== 'bp' && key !== 'sugar') return
  if (trendMetric.value === key) {
    void router.push(TREND_META[key].recordPath)
    return
  }
  trendMetric.value = key
  void paintChart()
}

function scrollToTrend() {
  const el = document.querySelector('.trend-sec')
  el?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

async function loadTrends() {
  trendLoading.value = true
  try {
    const { from, to } = rangeBounds(Number(rangeDays.value))
    const qs = new URLSearchParams({ from, to, limit: '500' })
    const res = await api<{ data: Metric[] }>(`/api/c/v1/me/metrics?${qs.toString()}`)
    metrics.value = res.data || []
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载趋势失败')
    metrics.value = []
  } finally {
    trendLoading.value = false
  }
  await paintChart()
}

async function loadMembership() {
  try {
    const res = await api<{ data: { inCare?: boolean } }>('/api/c/v1/membership/status')
    inCare.value = !!res.data?.inCare
  } catch {
    inCare.value = false
  }
}

async function loadProfileLite() {
  try {
    await patientStore.refresh().catch(() => null)
    const p = patientStore.currentPatient.value
    displayName.value = p.name || ''
    avatarUrl.value = p.avatarUrl || ''
    if (p.inCare) inCare.value = true
  } catch {
    displayName.value = ''
    avatarUrl.value = ''
  }
}

async function loadCareHero() {
  try {
    const [planRes, versionsRes] = await Promise.all([
      api<{ data: typeof carePlan.value }>('/api/c/v1/me/care-plan').catch(() => null),
      api<{
        data: Array<{ staffName?: string | null; staffAvatarUrl?: string | null }>
      }>('/api/c/v1/me/care-plan/versions').catch(() => null),
    ])
    carePlan.value = planRes?.data || null
    const ver = (versionsRes?.data || []).find((v) => (v.staffName || '').trim())
    managerName.value =
      ver?.staffName?.trim() || carePlan.value?.activeVersion?.staffName?.trim() || ''
    managerAvatarUrl.value =
      ver?.staffAvatarUrl?.trim() ||
      carePlan.value?.activeVersion?.staffAvatarUrl?.trim() ||
      ''
  } catch {
    carePlan.value = null
    managerName.value = ''
    managerAvatarUrl.value = ''
  }
}

async function loadSleep() {
  try {
    const res = await api<{ data: SleepDayLite }>(`/api/c/v1/me/sleep/days/${ymd(new Date())}`)
    sleepDay.value = res.data || null
  } catch {
    sleepDay.value = null
  }
}

async function loadLifestyleToday() {
  const day = ymd(new Date())
  try {
    const [diet, exercise, water, sleep, mood] = await Promise.all([
      api<{ data: Array<{ mealCount?: number; energyKcal?: number }> }>(
        `/api/c/v1/me/diet/summary?from=${day}&to=${day}`,
      ).catch(() => null),
      api<{ data: { sessions?: unknown[] } }>('/api/c/v1/me/exercise/today').catch(() => null),
      api<{ data: { intakeMl?: number } }>(`/api/c/v1/me/water/days/${day}`).catch(() => null),
      api<{ data: SleepDayLite }>(`/api/c/v1/me/sleep/days/${day}`).catch(() => null),
      api<{ data: { entries?: unknown[]; mood?: string | null } }>(`/api/c/v1/me/mood/days/${day}`).catch(
        () => null,
      ),
    ])
    const dietRow = Array.isArray(diet?.data) ? diet?.data[0] : null
    const dietDone =
      Number(dietRow?.mealCount || 0) > 0 || Number(dietRow?.energyKcal || 0) > 0
    const exerciseDone = Array.isArray(exercise?.data?.sessions)
      ? exercise!.data!.sessions!.length > 0
      : false
    const waterDone = Number(water?.data?.intakeMl || 0) > 0
    const sleepMin = Number(sleep?.data?.durationMin)
    const sleepDone = Number.isFinite(sleepMin) && sleepMin > 0
    const moodDone = !!(
      mood?.data?.mood ||
      (Array.isArray(mood?.data?.entries) && mood!.data!.entries!.length > 0)
    )
    lifestyleDone.value = {
      diet: dietDone,
      exercise: exerciseDone,
      water: waterDone,
      sleep: sleepDone,
      mood: moodDone,
    }
    if (sleep?.data) sleepDay.value = sleep.data
  } catch {
    lifestyleDone.value = { diet: false, exercise: false, water: false, sleep: false, mood: false }
  }
}

async function loadExtras() {
  extrasLoading.value = true
  try {
    const [labRes, examRes] = await Promise.all([
      api<{ data: any[] }>('/api/c/v1/me/labs'),
      api<{ data: any[] }>('/api/c/v1/me/exams'),
    ])
    labs.value = labRes.data || []
    exams.value = examRes.data || []
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载失败')
  } finally {
    extrasLoading.value = false
  }
}

function labTitle(l: any) {
  const specimen = formatSpecimenType(l.specimenType)
  const count = Array.isArray(l.items) ? l.items.length : 0
  return count ? `${specimen}检验 · ${count} 项` : `${specimen}检验`
}

function labLabel(l: any) {
  const time = formatDateTime(l.reportedAt || l.sampledAt)
  const source = formatLabSource(l.source)
  return [time !== '—' ? time : '', source].filter(Boolean).join(' · ')
}

function examTitle(e: any) {
  return formatExamType(e.examType)
}

function examLabel(e: any) {
  const time = formatDateTime(e.examinedAt)
  const source = formatExamSource(e.source)
  const summary = findingsSummaryText(e.examType, e.findings)
  return [time !== '—' ? time : '', source, summary || e.conclusion].filter(Boolean).join(' · ')
}

function setRange(key: RangeKey) {
  if (rangeDays.value === key) return
  rangeDays.value = key
  void loadTrends()
}

function onDeviceTap() {
  showToast('体脂秤和血压计即将上线，敬请期待')
}

function onArchiveOpen(item: ArchiveItem) {
  if (item.action === 'device') {
    onDeviceTap()
    return
  }
  if (item.to) void router.push(item.to)
}

function redirectLegacyMetricQuery(): boolean {
  const q = String(route.query.metric || '').toLowerCase()
  if (q === 'bp' || q === 'blood_pressure') {
    void router.replace('/health/bp')
    return true
  }
  if (q === 'sugar' || q === 'glucose' || q === 'blood_glucose') {
    void router.replace('/health/glucose')
    return true
  }
  return false
}

async function bootstrapTab() {
  bootReady.value = false
  disposeChart()
  if (redirectLegacyMetricQuery()) return
  await Promise.all([loadMembership(), loadProfileLite()])
  await Promise.all([loadCareHero(), loadTrends(), loadSleep(), loadLifestyleToday()])
  bootReady.value = true
  await paintChart()
}

function applyStackTabFromQuery() {
  const q = String(route.query.tab || '')
  if (q === 'exams') stackTab.value = 'exams'
  else if (q === 'labs') stackTab.value = 'labs'
}

onMounted(async () => {
  if (isTabPage.value) await bootstrapTab()
  else {
    applyStackTabFromQuery()
    await loadExtras()
  }
})

watch(
  () => route.path,
  async (p) => {
    disposeChart()
    if (p === '/health') await bootstrapTab()
    else if (p === '/health-data') {
      applyStackTabFromQuery()
      await loadExtras()
    }
  },
)

watch(
  () => String(route.query.tab || ''),
  () => {
    if (!isTabPage.value) applyStackTabFromQuery()
  },
)

/** 切换就诊人后整页数据严格隔离重拉 */
watch(
  () => patientStore.currentPatient.value.peopleId,
  (id, prev) => {
    if (!isTabPage.value || !id || id === prev) return
    void bootstrapTab()
  },
)

onBeforeUnmount(() => {
  disposeChart()
})
</script>

<template>
  <div v-if="isTabPage" class="health-tab" :class="inCare ? 'mode-care' : 'mode-free'">
    <div class="pad">
      <HealthHubHeader
        :in-care="inCare"
        :patient-name="displayName"
        @patient="router.push('/patient-cards')"
      />

      <van-loading v-if="!bootReady" class="boot-loading" vertical>加载中</van-loading>

      <template v-else>
        <HealthManagerStrip
          v-if="inCare && managerName"
          :name="managerName"
          :avatar-url="managerAvatarUrl"
          @contact="router.push('/chat')"
        />

        <!-- 未入组严禁展示专属方案进度 -->
        <HealthPlanCard
          v-if="showPlanSection"
          variant="ring"
          :title="planTitle"
          :target-label="planProgress.targetLabel"
          :pct="planProgress.pct"
          :pct-label="planProgress.label"
          :remain-label="planProgress.remainLabel"
          @detail="router.push('/care-plan')"
        />

        <HealthMetricGrid
          :items="metricCards"
          :active-key="trendMetric"
          @trends="scrollToTrend"
          @select="onSelectTrendMetric"
          @open="router.push($event)"
        >
          <template #icon-weight>
            <RecordIcon name="weight" :size="36" />
          </template>
          <template #icon-bp>
            <RecordIcon name="blood-pressure" :size="36" />
          </template>
          <template #icon-sugar>
            <RecordIcon name="blood-glucose" :size="36" />
          </template>
          <template #icon-height>
            <RecordIcon name="weight" :size="36" />
          </template>
        </HealthMetricGrid>

        <HealthLifestyleRow
          :items="lifestyleItems"
          :show-today="inCare"
          :done-count="lifestyleDoneCount"
          :total-count="lifestyleItems.length"
          link-label="全部记录 ›"
          @more="router.push('/record-hub')"
          @open="router.push($event)"
        >
          <template #icon-diet>
            <RecordIcon name="diet" :size="48" />
          </template>
          <template #icon-exercise>
            <RecordIcon name="exercise" :size="48" />
          </template>
          <template #icon-water>
            <RecordIcon name="water" :size="48" />
          </template>
          <template #icon-sleep>
            <RecordIcon name="sleep" :size="48" />
          </template>
          <template #icon-mood>
            <RecordIcon name="mood" :size="48" />
          </template>
        </HealthLifestyleRow>

        <section class="sec trend-sec">
          <div class="sec-hd">
            <h2>健康趋势</h2>
            <div class="range" role="tablist" aria-label="时间范围">
              <button
                v-for="opt in RANGE_OPTS"
                :key="opt.key"
                type="button"
                role="tab"
                :aria-selected="rangeDays === opt.key"
                :class="{ on: rangeDays === opt.key }"
                @click="setRange(opt.key)"
              >
                {{ opt.label }}
              </button>
            </div>
          </div>
          <div class="trend-card">
            <div class="trend-meta">
              <span class="tag">{{ trendMeta.tag }}</span>
              <div v-if="trendHasSeries" class="head">
                <strong>{{ trendSummary.val }}</strong>
                <em>{{ trendSummary.unit }}</em>
                <span class="delta">{{ trendSummary.delta }}</span>
              </div>
            </div>
            <van-loading v-if="trendLoading" vertical class="chart-loading">加载中</van-loading>
            <div v-else-if="trendHasSeries" ref="chartRef" class="chart-el" />
            <button
              v-else
              type="button"
              class="trend-empty"
              @click="router.push(trendMeta.recordPath)"
            >
              <p>{{ trendMeta.empty }}</p>
              <span>去记录 ›</span>
            </button>
          </div>
        </section>

        <HealthArchiveRow
          :items="ARCHIVE_ITEMS"
          @more="router.push('/archive')"
          @open="onArchiveOpen"
        >
          <template #icon-archive>
            <svg viewBox="0 0 24 24" width="20" height="20"><path d="M4 7a2 2 0 012-2h5l2 2h5a2 2 0 012 2v9a2 2 0 01-2 2H6a2 2 0 01-2-2V7z" fill="none" stroke="currentColor" stroke-width="1.7"/></svg>
          </template>
          <template #icon-exam>
            <svg viewBox="0 0 24 24" width="20" height="20"><path d="M8 4h8v4l-3 5v5H11v-5L8 8V4zM9 6h6" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/></svg>
          </template>
          <template #icon-followup>
            <svg viewBox="0 0 24 24" width="20" height="20"><path d="M8 4h8a2 2 0 012 2v14l-6-3-6 3V6a2 2 0 012-2z" fill="none" stroke="currentColor" stroke-width="1.7"/></svg>
          </template>
          <template #icon-device>
            <svg viewBox="0 0 24 24" width="20" height="20"><rect x="3" y="9" width="12" height="10" rx="2" fill="none" stroke="currentColor" stroke-width="1.7"/><circle cx="9" cy="14" r="2" fill="currentColor"/></svg>
          </template>
        </HealthArchiveRow>

        <HealthRecentList
          v-if="!inCare"
          :items="recentItems"
          @more="router.push('/record-hub')"
          @open="router.push($event)"
        />

      </template>
    </div>
  </div>

  <!-- ========== 堆叠：检验 / 检查 ========== -->
  <div v-else class="page-stack">
    <van-nav-bar title="健康数据" left-arrow fixed placeholder :border="false" @click-left="router.back()" />

    <div class="seg">
      <button type="button" class="seg-item" :class="{ active: stackTab === 'labs' }" @click="stackTab = 'labs'">
        检验记录
      </button>
      <button type="button" class="seg-item" :class="{ active: stackTab === 'exams' }" @click="stackTab = 'exams'">
        检查记录
      </button>
    </div>

    <div v-if="stackTab === 'labs'" class="pad records-pad">
      <div class="records-head">
        <p class="records-hint">可查看报告，也可自己添加</p>
        <van-button size="small" round type="primary" @click="router.push('/health-data/labs/create')">
          添加检验
        </van-button>
      </div>
      <van-loading v-if="extrasLoading" vertical class="block-loading">加载中</van-loading>
      <van-empty v-else-if="!labs.length" description="暂无检验报告" />
      <section v-else class="record-list">
        <button
          v-for="l in labs"
          :key="l.id"
          type="button"
          class="record-item"
          @click="router.push(`/health-data/labs/${l.id}`)"
        >
          <div class="record-main">
            <strong>{{ labTitle(l) }}</strong>
            <p class="record-label">{{ labLabel(l) }}</p>
          </div>
          <van-icon name="arrow" class="record-arrow" />
        </button>
      </section>
    </div>

    <div v-else class="pad records-pad">
      <div class="records-head">
        <p class="records-hint">可查看报告，也可自己添加</p>
        <van-button size="small" round type="primary" @click="router.push('/health-data/exams/create')">
          添加检查
        </van-button>
      </div>
      <van-loading v-if="extrasLoading" vertical class="block-loading">加载中</van-loading>
      <van-empty v-else-if="!exams.length" description="暂无检查报告" />
      <section v-else class="record-list">
        <button
          v-for="e in exams"
          :key="e.id"
          type="button"
          class="record-item"
          @click="router.push(`/health-data/exams/${e.id}`)"
        >
          <div class="record-main">
            <strong>{{ examTitle(e) }}</strong>
            <p class="record-label">{{ examLabel(e) }}</p>
          </div>
          <van-icon name="arrow" class="record-arrow" />
        </button>
      </section>
    </div>
  </div>
</template>

<style scoped>
.health-tab {
  min-height: calc(100dvh - 60px);
  padding-bottom: calc(84px + env(safe-area-inset-bottom, 0px));
  background: linear-gradient(180deg, var(--hx-brand-soft, #e8f7f1) 0, var(--hx-page-bg, #f4f7fb) 180px);
  background-color: var(--hx-page-bg, #f4f7fb);
  overflow-x: hidden;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  box-sizing: border-box;
}
.pad {
  padding: 4px 16px 0;
  box-sizing: border-box;
}
.boot-loading {
  padding: 48px 0;
}
.sec {
  margin: 0 0 18px;
}
.sec-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin: 0 0 10px;
}
.sec-hd h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: #1f2a37;
}
.range {
  display: inline-flex;
  gap: 4px;
  padding: 3px;
  border-radius: 999px;
  background: #fff;
  border: 1px solid #e6eef5;
}
.range button {
  border: 0;
  background: transparent;
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  color: #627d98;
  cursor: pointer;
  font-family: inherit;
}
.range button.on {
  background: #239b72;
  color: #fff;
}
.trend-card {
  padding: 14px;
  border-radius: 16px;
  background: #fff;
  border: 1px solid #e6eef5;
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);
}
.trend-meta .tag {
  display: inline-block;
  margin-bottom: 6px;
  font-size: 12px;
  font-weight: 700;
  color: #627d98;
}
.head {
  display: flex;
  align-items: baseline;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.head strong {
  font-size: 24px;
  font-weight: 800;
  color: #1f2a37;
}
.head em {
  font-style: normal;
  font-size: 12px;
  color: #627d98;
  font-weight: 600;
}
.head .delta {
  font-size: 12px;
  font-weight: 700;
  color: #1b7a5a;
}
.chart-el {
  width: 100%;
  height: 168px;
  min-width: 0;
}
.chart-loading {
  padding: 28px 0;
}
.trend-empty {
  width: 100%;
  padding: 28px 12px;
  border: 0;
  background: transparent;
  text-align: center;
  cursor: pointer;
  font-family: inherit;
}
.trend-empty p {
  margin: 0 0 6px;
  font-size: 13px;
  color: #627d98;
}
.trend-empty span {
  font-size: 13px;
  font-weight: 700;
  color: #239b72;
}

/* stack page */
.page-stack {
  min-height: 100vh;
  background: var(--hx-bg, #f4f7fb);
  padding-bottom: 28px;
}
.seg {
  display: flex;
  gap: 8px;
  margin: 14px 16px 0;
  padding: 4px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.72);
  border: 1px solid rgba(14, 159, 131, 0.12);
}
.seg-item {
  flex: 1;
  border: 0;
  background: transparent;
  color: var(--hx-muted, #627d98);
  font-size: 12px;
  font-weight: 600;
  padding: 10px 6px;
  border-radius: 999px;
  font-family: inherit;
}
.seg-item.active {
  color: #fff;
  background: var(--hx-grad, linear-gradient(135deg, #239b72, #1b7a5a));
  box-shadow: 0 6px 14px rgba(14, 159, 131, 0.28);
}
.records-pad {
  padding: 12px 16px 0;
}
.records-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.records-hint {
  margin: 0;
  font-size: 12px;
  color: var(--hx-muted, #627d98);
  line-height: 1.4;
}
.block-loading {
  padding: 28px 0;
}
.record-list {
  display: grid;
  gap: 10px;
}
.record-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  border: 0;
  text-align: left;
  padding: 14px 16px;
  border-radius: 16px;
  background: var(--hx-card, #fff);
  box-shadow: var(--hx-elev-2, 0 2px 10px rgba(15, 23, 42, 0.04));
  color: inherit;
  font-family: inherit;
}
.record-main {
  flex: 1;
  min-width: 0;
}
.record-main strong {
  font-size: 15px;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  display: block;
}
.record-label {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--hx-muted, #627d98);
  line-height: 1.4;
}
.record-arrow {
  color: var(--hx-n-400, #94a3b8);
  font-size: 14px;
}

@media (max-width: 360px) {
  .pad {
    padding-left: 12px;
    padding-right: 12px;
  }
  .range button {
    padding: 5px 7px;
    font-size: 10px;
  }
}
</style>
