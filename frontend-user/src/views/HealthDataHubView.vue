<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showToast } from 'vant'
import * as echarts from 'echarts/core'
import { LineChart } from 'echarts/charts'
import {
  GridComponent,
  TooltipComponent,
  MarkPointComponent,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsType } from 'echarts/core'
import { api } from '../api/http'
import freeRunnerMaleImg from '../assets/images/free-runner-male.png'
import freeRunnerFemaleImg from '../assets/images/free-runner-female.png'
import { ymd } from '../shared/diet'
import { abnormalLabel, evaluateBloodPressure, evaluateGlucose } from '../shared/metric-ranges'
import type { AbnormalFlag } from '../shared/metric-ranges'
import {
  findingsSummaryText,
  formatDateTime,
  formatExamSource,
  formatExamType,
  formatLabSource,
  formatSpecimenType,
} from '../shared/health-data-labels'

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

interface SleepTrendPoint {
  date: string
  durationMin?: number | null
  quality?: string | null
}

interface SleepDayLite {
  date?: string
  durationMin?: number | null
  quality?: string | null
  trend?: SleepTrendPoint[]
}

type RangeKey = '7' | '30' | '90'
type MetricKey = 'weight' | 'bp' | 'sugar'

const route = useRoute()
const router = useRouter()
const isTabPage = computed(() => route.path === '/health')

const inCare = ref(false)
const bootReady = ref(false)
const displayName = ref('')
const profileGender = ref('')
const noticeUnread = ref(0)

const carePlan = ref<{
  plan?: { title?: string; goalSummary?: string; status?: string }
  activeVersion?: { title?: string; staffName?: string | null; publishedAt?: string }
} | null>(null)
const managerName = ref('')
const sleepDay = ref<SleepDayLite | null>(null)

const archivePct = ref(0)
const labsCount = ref(0)
const examsCount = ref(0)
const followupPending = ref(0)

const metricKey = ref<MetricKey>('weight')
const rangeDays = ref<RangeKey>('7')
const trendLoading = ref(false)
const metrics = ref<Metric[]>([])
const chartRef = ref<HTMLDivElement | null>(null)
let chart: EChartsType | null = null
let resizeObserver: ResizeObserver | null = null

const labs = ref<any[]>([])
const exams = ref<any[]>([])
const extrasLoading = ref(false)
const stackTab = ref<'labs' | 'exams'>('labs')

const RANGE_OPTS: Array<{ key: RangeKey; label: string }> = [
  { key: '7', label: '近7天' },
  { key: '30', label: '近30天' },
  { key: '90', label: '近90天' },
]

const ICON_PATHS: Record<string, string> = {
  weight: 'M6 4h12a3 3 0 013 3v10a3 3 0 01-3 3H6a3 3 0 01-3-3V7a3 3 0 013-3zM8.5 9.5a4 4 0 017 0M12 9.5l1.6-1.8',
  bp: 'M12 20s-7-4.4-7-10a4 4 0 017-2.6A4 4 0 0119 10c0 5.6-7 10-7 10zM7.5 12h2l1.2-2 1.8 4 1.2-2h2.3',
  sugar: 'M12 3s6 6.2 6 10.5A6 6 0 016 13.5C6 9.2 12 3 12 3zM9.5 14a2.6 2.6 0 002.5 2.6',
  sleep: 'M20 14.5A8 8 0 019.5 4a8 8 0 1010.5 10.5z',
  diet: 'M4 11h16a8 8 0 01-16 0zM12 11V6.5M12 6.5c.8-2 2.6-2.6 4-2.5',
  water: 'M12 3s6 6.2 6 10.5A6 6 0 016 13.5C6 9.2 12 3 12 3z',
  exercise: 'M6 8v8M18 8v8M3 10v4M21 10v4M6 12h12',
  med: 'M10.5 3.5l10 10a4.2 4.2 0 01-6 6l-10-10a4.2 4.2 0 016-6zM8 8l6 6',
  mood: 'M12 3a9 9 0 100 18 9 9 0 000-18zM8 14s1.5 2 4 2 4-2 4-2M9 9.5h.01M15 9.5h.01',
  bell: 'M6 9a6 6 0 0112 0c0 7 2 7 2 9H4c0-2 2-2 2-9zM10 20a2 2 0 004 0',
  bulb: 'M9 18h6M10 21h4M12 3a6 6 0 00-3.5 10.9c.6.5 1 1.2 1 2.1h5c0-.9.4-1.6 1-2.1A6 6 0 0012 3z',
}

const QUICK_ENTRIES = [
  { key: 'diet', label: '饮食', to: '/diet', bg: '--hx-c-diet-bg', fg: '--hx-c-diet' },
  { key: 'water', label: '饮水', to: '/water', bg: '--hx-water-soft', fg: '--hx-water' },
  { key: 'exercise', label: '运动', to: '/exercise', bg: '--hx-c-move-bg', fg: '--hx-c-move' },
  { key: 'med', label: '用药', to: '/medications', bg: '--hx-c-med-bg', fg: '--hx-c-med' },
  { key: 'mood', label: '日记', to: '/mood', bg: '--hx-c-mood-bg', fg: '--hx-c-mood' },
] as const

/** 健康洞察：仅使用已加载的真实方案文本，不生成任何文案 */
const insightTitle = computed(
  () => (carePlan.value?.activeVersion?.title || carePlan.value?.plan?.title || '').trim(),
)
const insightSummary = computed(() => (carePlan.value?.plan?.goalSummary || '').trim())
const insightStaff = computed(() => managerName.value.trim())
const insightHasText = computed(
  () => !!(insightSummary.value || insightTitle.value || insightStaff.value),
)

const heroImg = computed(() => {
  const g = profileGender.value.toUpperCase()
  if (g === 'MALE' || profileGender.value === '男') return freeRunnerMaleImg
  return freeRunnerFemaleImg
})

const followupSub = computed(() => {
  if (!inCare.value) return '历史随访记录'
  if (followupPending.value > 0) return `${followupPending.value} 份待完成`
  return '暂无待办随访'
})

const reportSub = computed(() => {
  const n = labsCount.value + examsCount.value
  return n > 0 ? `已归档 ${n} 份报告` : '可自行上传检验检查'
})

const archiveSub = computed(() => (archivePct.value > 0 ? `档案完整度 ${archivePct.value}%` : '病史 · 过敏 · 用药'))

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

const trendHasSeries = computed(() => {
  if (metricKey.value === 'weight') return ofType('WEIGHT').length > 0
  if (metricKey.value === 'bp') {
    return ofType('BLOOD_PRESSURE_SYS').length > 0 || ofType('BLOOD_PRESSURE_DIA').length > 0
  }
  return ofType('BLOOD_GLUCOSE').length > 0
})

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

/** X 轴：同日去重留空；最右侧末点始终有刻度（今日高亮或日期） */
function buildAxisLabels(isos: string[]) {
  return isos.map((iso, i) => {
    const isLast = i === isos.length - 1
    const day = formatAxisTime(iso)
    if (isLast) {
      if (isTodayIso(iso)) return '今日'
      return day || '今日'
    }
    const prev = i > 0 ? formatAxisTime(isos[i - 1]) : ''
    if (day && day === prev) return ''
    return day
  })
}

/**
 * Y 轴安全留白：底边略多于顶边，抵消 smooth 贝塞尔过冲，避免折线穿破 X 轴。
 * 显式 min/max 后不再依赖 scale 自动伸缩。
 */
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

function lastPointMark(cat: string, value: number, size = 12) {
  return {
    symbol: 'circle' as const,
    symbolSize: size,
    itemStyle: {
      color: CHART_GREEN,
      borderColor: '#fff',
      borderWidth: 2,
      shadowBlur: 0,
    },
    label: { show: false },
    data: [{ coord: [cat, value] as [string, number], name: 'latest' }],
  }
}

const CHART_GREEN = '#239B72'
const areaGreenFill = {
  type: 'linear' as const,
  x: 0,
  y: 0,
  x2: 0,
  y2: 1,
  colorStops: [
    { offset: 0, color: 'rgba(35, 155, 114, 0.22)' },
    { offset: 1, color: 'rgba(35, 155, 114, 0)' },
  ],
}

const trendSummary = computed(() => {
  if (metricKey.value === 'weight') {
    const rows = ofType('WEIGHT')
    if (!rows.length) {
      return { val: '—', unit: 'kg', delta: '暂无体重记录', avg: '—', range: '—', rate: '—' }
    }
    const vals = rows.map((r) => Number(r.value)).filter((n) => Number.isFinite(n))
    const last = vals[vals.length - 1]
    const first = vals[0]
    const avg = vals.reduce((a, b) => a + b, 0) / vals.length
    const max = Math.max(...vals)
    const min = Math.min(...vals)
    const delta =
      vals.length >= 2
        ? `${last <= first ? '↓' : '↑'} ${Math.abs(last - first).toFixed(1)}kg 较区间初`
        : '继续记录观察趋势'
    return {
      val: formatNum(last),
      unit: 'kg',
      delta,
      avg: `${formatNum(avg)} kg`,
      range: `${formatNum(max)} / ${formatNum(min)}`,
      rate: '—',
    }
  }
  if (metricKey.value === 'bp') {
    const sys = ofType('BLOOD_PRESSURE_SYS')
    const dia = ofType('BLOOD_PRESSURE_DIA')
    if (!sys.length && !dia.length) {
      return { val: '—', unit: 'mmHg', delta: '暂无血压记录', avg: '—', range: '—', rate: '—' }
    }
    const lastSys = sys.length ? Number(sys[sys.length - 1].value) : null
    const lastDia = dia.length ? Number(dia[dia.length - 1].value) : null
    const sysVals = sys.map((r) => Number(r.value)).filter(Number.isFinite)
    const avgSys = sysVals.length ? sysVals.reduce((a, b) => a + b, 0) / sysVals.length : null
    const diaVals = dia.map((r) => Number(r.value)).filter(Number.isFinite)
    const avgDia = diaVals.length ? diaVals.reduce((a, b) => a + b, 0) / diaVals.length : null
    let delta = '血压趋势'
    if (lastSys != null) {
      if (lastSys < 120) delta = '理想血压区间'
      else if (lastSys < 140) delta = '需关注收缩压'
      else delta = '收缩压偏高注意'
    }
    return {
      val: lastSys != null && lastDia != null ? `${Math.round(lastSys)}/${Math.round(lastDia)}` : '—',
      unit: 'mmHg',
      delta,
      avg:
        avgSys != null && avgDia != null
          ? `${Math.round(avgSys)}/${Math.round(avgDia)} mmHg`
          : '—',
      range: sysVals.length ? `${Math.round(Math.max(...sysVals))} / ${Math.round(Math.min(...sysVals))}` : '—',
      rate: '—',
    }
  }
  const glucose = ofType('BLOOD_GLUCOSE')
  if (!glucose.length) {
    return { val: '—', unit: 'mmol/L', delta: '暂无血糖记录', avg: '—', range: '—', rate: '—' }
  }
  const vals = glucose.map((r) => Number(r.value)).filter(Number.isFinite)
  const last = vals[vals.length - 1]
  const avg = vals.reduce((a, b) => a + b, 0) / vals.length
  const max = Math.max(...vals)
  const min = Math.min(...vals)
  const ok = vals.filter((v) => v >= 3.9 && v <= 7.8).length
  const rate = `${Math.round((ok / vals.length) * 100)}%`
  let delta = '血糖趋势'
  if (last > 7.8) delta = '偏高注意'
  else if (last < 3.9) delta = '偏低注意'
  else delta = '空腹/餐后参考达标'
  return {
    val: formatNum(last),
    unit: 'mmol/L',
    delta,
    avg: `${formatNum(avg)} mmol/L`,
    range: `${formatNum(max)} / ${formatNum(min)}`,
    rate,
  }
})

/** 体重周环比：仅当序列里存在 ≥7 天前的真实记录时才给出 */
const weightWow = computed(() => {
  const rows = ofType('WEIGHT').filter((r) => Number.isFinite(Number(r.value)))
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

const trendDeltaText = computed(() => weightWow.value || trendSummary.value.delta)
const rangeLabel = computed(() => RANGE_OPTS.find((o) => o.key === rangeDays.value)?.label || '')

/* ---------- 核心指标卡 ---------- */
type StatusTone = 'ok' | 'warn' | 'mute'
interface CoreCard {
  key: 'weight' | 'bp' | 'sugar' | 'sleep'
  name: string
  value: string
  unit: string
  hasValue: boolean
  status: { label: string; tone: StatusTone } | null
  spark: string | null
  footer: string
  to: string
}

function numericRows(type: string) {
  return ofType(type).filter((r) => r.value != null && Number.isFinite(Number(r.value)))
}

function flagStatus(flag: AbnormalFlag | null) {
  const label = abnormalLabel(flag)
  if (!label) return null
  return { label, tone: (flag === 'N' ? 'ok' : 'warn') as StatusTone }
}

function formatMeasured(iso?: string) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return String(iso).slice(5, 16).replace('T', ' ')
  const pad = (n: number) => String(n).padStart(2, '0')
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  return isTodayIso(iso) ? `今天 ${hm}` : `${d.getMonth() + 1}/${d.getDate()} ${hm}`
}

/** 仅用真实序列生成折线；少于 2 个点返回 null（不画假线） */
function sparkPath(vals: number[]): string | null {
  if (vals.length < 2) return null
  const w = 64
  const h = 24
  const padX = 2
  const padY = 3
  const min = Math.min(...vals)
  const max = Math.max(...vals)
  const span = max - min
  return vals
    .map((v, i) => {
      const x = padX + (i / (vals.length - 1)) * (w - padX * 2)
      const y = span === 0 ? h / 2 : h - padY - ((v - min) / span) * (h - padY * 2)
      return `${i === 0 ? 'M' : 'L'}${x.toFixed(1)} ${y.toFixed(1)}`
    })
    .join(' ')
}

const SLEEP_QUALITY: Record<string, { label: string; tone: StatusTone }> = {
  GOOD: { label: '良好', tone: 'ok' },
  FAIR: { label: '一般', tone: 'mute' },
  POOR: { label: '较差', tone: 'warn' },
}

const sleepSeries = computed(() => {
  const d = sleepDay.value
  if (!d) return [] as Array<{ date: string; min: number; quality?: string | null }>
  const cut = new Date()
  cut.setDate(cut.getDate() - Number(rangeDays.value))
  const cutoff = ymd(cut)
  const map = new Map<string, { date: string; min: number; quality?: string | null }>()
  for (const t of d.trend || []) {
    const min = Number(t.durationMin)
    if (t.date && Number.isFinite(min) && min > 0) map.set(t.date, { date: t.date, min, quality: t.quality })
  }
  const todayMin = Number(d.durationMin)
  if (d.date && Number.isFinite(todayMin) && todayMin > 0 && !map.has(d.date)) {
    map.set(d.date, { date: d.date, min: todayMin, quality: d.quality })
  }
  return [...map.values()].filter((p) => p.date >= cutoff).sort((a, b) => a.date.localeCompare(b.date))
})

function sleepDateLabel(date: string) {
  if (date === ymd(new Date())) return '今天'
  const [, m, d] = date.split('-')
  return `${Number(m)}/${Number(d)}`
}

const coreCards = computed<CoreCard[]>(() => {
  // 体重
  const w = numericRows('WEIGHT')
  const wVals = w.map((r) => Number(r.value))
  const wLast = w[w.length - 1]
  let wFooter = '暂无记录'
  if (wLast) {
    wFooter =
      wVals.length >= 2
        ? `较期初 ${wVals[wVals.length - 1] <= wVals[0] ? '下降' : '上升'} ${Math.abs(wVals[wVals.length - 1] - wVals[0]).toFixed(1)}kg`
        : `最近测量：${formatMeasured(wLast.recordedAt)}`
  } else {
    wFooter = '去记录体重'
  }

  // 血压
  const sys = numericRows('BLOOD_PRESSURE_SYS')
  const dia = numericRows('BLOOD_PRESSURE_DIA')
  const sysLast = sys[sys.length - 1]
  const diaLast = dia[dia.length - 1]
  const bpHas = !!(sysLast && diaLast)
  const bpTime = sysLast?.recordedAt || diaLast?.recordedAt

  // 血糖
  const g = numericRows('BLOOD_GLUCOSE')
  const gLast = g[g.length - 1]

  // 睡眠
  const sp = sleepSeries.value
  const sLast = sp[sp.length - 1]
  const sQ = sLast?.quality ? SLEEP_QUALITY[String(sLast.quality).toUpperCase()] : undefined

  return [
    {
      key: 'weight',
      name: '体重',
      value: wLast ? formatNum(Number(wLast.value)) : '—',
      unit: 'kg',
      hasValue: !!wLast,
      status: null,
      spark: sparkPath(wVals),
      footer: wFooter,
      to: '/health/bmi',
    },
    {
      key: 'bp',
      name: '血压',
      value: bpHas
        ? `${Math.round(Number(sysLast.value))}/${Math.round(Number(diaLast.value))}`
        : sysLast
          ? String(Math.round(Number(sysLast.value)))
          : diaLast
            ? String(Math.round(Number(diaLast.value)))
            : '—',
      unit: 'mmHg',
      hasValue: !!(sysLast || diaLast),
      status: bpHas ? flagStatus(evaluateBloodPressure(Number(sysLast.value), Number(diaLast.value))) : null,
      spark: sparkPath(sys.map((r) => Number(r.value))),
      footer: bpTime ? `最近测量：${formatMeasured(bpTime)}` : '去记录血压',
      to: '/health/record?metric=BLOOD_PRESSURE_SYS',
    },
    {
      key: 'sugar',
      name: '血糖',
      value: gLast ? formatNum(Number(gLast.value)) : '—',
      unit: 'mmol/L',
      hasValue: !!gLast,
      status: gLast ? flagStatus(evaluateGlucose(Number(gLast.value), gLast.extra?.mealContext || null)) : null,
      spark: sparkPath(g.map((r) => Number(r.value))),
      footer: gLast ? `最近测量：${formatMeasured(gLast.recordedAt)}` : '去记录血糖',
      to: '/health/record?metric=BLOOD_GLUCOSE',
    },
    {
      key: 'sleep',
      name: '睡眠',
      value: sLast ? formatNum(sLast.min / 60) : '—',
      unit: '小时',
      hasValue: !!sLast,
      status: sQ ? { label: sQ.label, tone: sQ.tone } : null,
      spark: sparkPath(sp.map((p) => p.min / 60)),
      footer: sLast ? `最近 ${sleepDateLabel(sLast.date)}` : '去记录睡眠',
      to: '/sleep',
    },
  ]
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

/** 等 DOM 可见后再画；无数据时卸掉图表，改由空状态占位 */
async function paintChart() {
  await nextTick()
  if (!trendHasSeries.value) {
    disposeChart()
    return
  }
  if (!chartRef.value) return
  if (chart && chart.getDom() !== chartRef.value) {
    disposeChart()
  }
  renderChart()
  requestAnimationFrame(() => {
    chart?.resize()
  })
}

function renderChart() {
  if (!chartRef.value) return
  if (!chart) chart = echarts.init(chartRef.value)

  if (metricKey.value === 'bp') {
    const bpSys = ofType('BLOOD_PRESSURE_SYS')
    const bpDia = ofType('BLOOD_PRESSURE_DIA')
    const times = Array.from(new Set([...bpSys, ...bpDia].map((m) => m.recordedAt || ''))).sort()
    const sysMap = new Map(bpSys.map((m) => [m.recordedAt || '', Number(m.value)]))
    const diaMap = new Map(bpDia.map((m) => [m.recordedAt || '', Number(m.value)]))
    const empty = !times.length
    const sysData = times.map((t) => (sysMap.has(t) ? sysMap.get(t)! : null))
    const diaData = times.map((t) => (diaMap.has(t) ? diaMap.get(t)! : null))
    const axisLabels = buildAxisLabels(times)
    const yPad = yAxisPad(
      [...sysData, ...diaData].filter((v): v is number => v != null && Number.isFinite(v)),
    )
    const lastIdx = times.length - 1
    const lastSys = sysData[lastIdx]
    const lastDia = diaData[lastIdx]
    const lastCat = axisLabels[lastIdx] || times[lastIdx] || ''
    chart.setOption(
      {
        color: ['#1677FF', CHART_GREEN],
        tooltip: { trigger: 'axis', confine: true },
        grid: { left: 36, right: 20, top: 24, bottom: 32, containLabel: false },
        xAxis: {
          type: 'category',
          boundaryGap: false,
          data: axisLabels,
          axisLabel: {
            fontSize: 10,
            color: '#94a3b8',
            hideOverlap: false,
            formatter: (v: string) => (v === '今日' ? '{today|今日}' : v ? `{d|${v}}` : ''),
            rich: {
              today: { color: '#1677FF', fontWeight: 600, fontSize: 10 },
              d: { color: '#94a3b8', fontSize: 10 },
            },
          },
          axisLine: { lineStyle: { color: '#e2e8f0' } },
        },
        yAxis: {
          type: 'value',
          scale: true,
          ...yPad,
          axisLabel: { fontSize: 10, color: '#94a3b8' },
          splitLine: { lineStyle: { type: 'dashed', color: '#eef2f5' } },
        },
        series: empty
          ? []
          : [
              {
                name: '收缩压',
                type: 'line',
                smooth: 0.35,
                clip: true,
                showSymbol: true,
                symbol: 'circle',
                symbolSize: 5,
                itemStyle: { color: '#1677FF', borderColor: '#fff', borderWidth: 1.5 },
                lineStyle: { width: 2.4 },
                data: sysData,
                markPoint:
                  lastSys != null && Number.isFinite(lastSys)
                    ? {
                        symbol: 'circle',
                        symbolSize: 11,
                        itemStyle: {
                          color: '#1677FF',
                          borderColor: '#fff',
                          borderWidth: 2,
                        },
                        label: { show: false },
                        data: [{ coord: [lastCat, lastSys] }],
                      }
                    : undefined,
              },
              {
                name: '舒张压',
                type: 'line',
                smooth: 0.35,
                clip: true,
                showSymbol: true,
                symbol: 'circle',
                symbolSize: 5,
                itemStyle: { color: CHART_GREEN, borderColor: '#fff', borderWidth: 1.5 },
                lineStyle: { width: 2.4 },
                data: diaData,
                markPoint:
                  lastDia != null && Number.isFinite(lastDia)
                    ? {
                        ...lastPointMark(lastCat, lastDia, 11),
                      }
                    : undefined,
              },
            ],
      },
      true,
    )
    bindResize()
    return
  }

  const type = metricKey.value === 'weight' ? 'WEIGHT' : 'BLOOD_GLUCOSE'
  const rows = ofType(type)
  const isos = rows.map((r) => r.recordedAt || '')
  const cats = buildAxisLabels(isos)
  const data = rows.map((r) => Number(r.value))
  const empty = !rows.length
  const lastIdx = data.length - 1
  const yPad = yAxisPad(data)
  const lastCat = cats[lastIdx] || isos[lastIdx] || ''
  const lastVal = data[lastIdx]
  const warnIndexes =
    metricKey.value === 'sugar'
      ? data.map((v, i) => (v > 7.8 || v < 3.9 ? i : -1)).filter((i) => i >= 0)
      : []
  const markData = [
    ...(Number.isFinite(lastVal) ? [{ coord: [lastCat, lastVal] as [string, number], name: 'latest' }] : []),
    ...warnIndexes
      .filter((i) => i !== lastIdx)
      .map((i) => ({
        coord: [cats[i], data[i]] as [string, number],
        name: 'warn',
        itemStyle: { color: '#FF8F1F', borderColor: '#fff', borderWidth: 2 },
        symbolSize: 10,
      })),
  ]

  chart.setOption(
    {
      color: [CHART_GREEN],
      tooltip: {
        trigger: 'axis',
        confine: true,
        valueFormatter: (v: unknown) =>
          v == null || v === ''
            ? '-'
            : `${v} ${metricKey.value === 'weight' ? 'kg' : 'mmol/L'}`,
      },
      grid: { left: 36, right: 20, top: 20, bottom: 32, containLabel: false },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: cats,
        axisLabel: {
          fontSize: 10,
          color: '#94a3b8',
          hideOverlap: false,
          formatter: (v: string) => (v === '今日' ? '{today|今日}' : v ? `{d|${v}}` : ''),
          rich: {
            today: { color: '#1677FF', fontWeight: 600, fontSize: 10 },
            d: { color: '#94a3b8', fontSize: 10 },
          },
        },
        axisLine: { lineStyle: { color: '#e2e8f0' } },
      },
      yAxis: {
        type: 'value',
        scale: true,
        ...yPad,
        axisLabel: { fontSize: 10, color: '#94a3b8' },
        splitLine: { lineStyle: { type: 'dashed', color: '#eef2f5' } },
      },
      series: empty
        ? []
        : [
            {
              type: 'line',
              // 轻度平滑：减弱贝塞尔过冲，避免穿出网格底边
              smooth: 0.35,
              clip: true,
              showSymbol: true,
              symbol: 'circle',
              symbolSize: 5,
              itemStyle: {
                color: CHART_GREEN,
                borderColor: '#fff',
                borderWidth: 1.5,
              },
              lineStyle: { width: 2.6, color: CHART_GREEN },
              areaStyle: { color: areaGreenFill },
              data,
              markPoint: markData.length
                ? {
                    symbol: 'circle',
                    symbolSize: 12,
                    itemStyle: {
                      color: CHART_GREEN,
                      borderColor: '#fff',
                      borderWidth: 2,
                    },
                    label: { show: false },
                    data: markData,
                  }
                : undefined,
            },
          ],
    },
    true,
  )
  bindResize()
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
    const [profile, notice] = await Promise.all([
      api<{ data: { displayName?: string; gender?: string } }>('/api/c/v1/profile'),
      api<{ data: { count?: number } }>('/api/c/v1/notifications/unread-count').catch(() => null),
    ])
    displayName.value = profile.data?.displayName?.trim() || ''
    profileGender.value = profile.data?.gender || ''
    noticeUnread.value = Number(notice?.data?.count || 0)
  } catch {
    displayName.value = ''
  }
}

async function loadCareHero() {
  try {
    const [planRes, versionsRes] = await Promise.all([
      api<{ data: typeof carePlan.value }>('/api/c/v1/me/care-plan').catch(() => null),
      api<{ data: Array<{ staffName?: string | null }> }>('/api/c/v1/me/care-plan/versions').catch(
        () => null,
      ),
    ])
    carePlan.value = planRes?.data || null
    managerName.value =
      (versionsRes?.data || []).map((v) => (v.staffName || '').trim()).find(Boolean) ||
      carePlan.value?.activeVersion?.staffName?.trim() ||
      ''
  } catch {
    carePlan.value = null
    managerName.value = ''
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

async function loadFreeHeroAndTools() {
  try {
    const [labsRes, examsRes, followups, completeness] = await Promise.all([
      api<{ data: any[] }>('/api/c/v1/me/labs').catch(() => null),
      api<{ data: any[] }>('/api/c/v1/me/exams').catch(() => null),
      api<{ data: Array<{ status?: string }> }>('/api/c/v1/followups?limit=50').catch(() => null),
      api<{ data: { percent?: number } }>('/api/c/v1/me/archive/completeness').catch(() => null),
    ])
    labs.value = labsRes?.data || []
    exams.value = examsRes?.data || []
    labsCount.value = labs.value.length
    examsCount.value = exams.value.length
    const fu = followups?.data || []
    followupPending.value = fu.filter((f) => {
      const s = (f.status || '').toUpperCase()
      return s && s !== 'DONE' && s !== 'CANCELLED' && s !== 'CANCELED'
    }).length
    // 与健管端同一套档案完整度口径
    archivePct.value = Math.max(0, Math.min(100, completeness?.data?.percent ?? 0))
  } catch {
    archivePct.value = 0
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
    labsCount.value = labs.value.length
    examsCount.value = exams.value.length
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

/** 旧入口 /health?metric=bp|sugar：转到对应记录页，避免深链失效 */
function redirectLegacyMetricQuery(): boolean {
  const q = String(route.query.metric || '').toLowerCase()
  if (q === 'bp' || q === 'blood_pressure') {
    void router.replace('/health/record?metric=BLOOD_PRESSURE_SYS')
    return true
  }
  if (q === 'sugar' || q === 'glucose' || q === 'blood_glucose') {
    void router.replace('/health/record?metric=BLOOD_GLUCOSE')
    return true
  }
  return false
}

async function bootstrapTab() {
  bootReady.value = false
  disposeChart()
  if (redirectLegacyMetricQuery()) return
  metricKey.value = 'weight'
  await Promise.all([loadMembership(), loadProfileLite()])
  await Promise.all([loadCareHero(), loadFreeHeroAndTools(), loadTrends(), loadSleep()])
  bootReady.value = true
  // loadTrends 结束时 bootReady 仍为 false，图表节点尚未挂载；此处补画
  await paintChart()
}

watch(metricKey, () => {
  void paintChart()
})

function applyStackTabFromQuery() {
  const q = String(route.query.tab || '')
  if (q === 'exams') stackTab.value = 'exams'
  else if (q === 'labs') stackTab.value = 'labs'
}

onMounted(async () => {
  if (isTabPage.value) {
    await bootstrapTab()
  } else {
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

onBeforeUnmount(() => {
  disposeChart()
})
</script>

<template>
  <!-- ========== Tab：健康主页 ========== -->
  <div v-if="isTabPage" class="health-tab" :class="inCare ? 'mode-care' : 'mode-free'">
    <!-- 顶栏：品牌 + 就诊人 + 通知 -->
    <header class="hd">
      <div class="brand" aria-label="Healix">
        <span class="mark" aria-hidden="true">
          <svg viewBox="0 0 24 24">
            <path
              d="M12 20s-7-4.35-7-9.6A4.2 4.2 0 0112 7.1a4.2 4.2 0 017 3.3c0 5.25-7 9.6-7 9.6z"
              fill="currentColor"
            />
            <path
              d="M7.2 12.2h2.1l1.2-2.4 1.7 4.6 1.3-2.2h2.3"
              fill="none"
              stroke="#fff"
              stroke-width="1.6"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </span>
        <span class="name">Heal<em>ix</em></span>
      </div>
      <div class="hd-actions">
        <button
          type="button"
          class="patient-chip"
          :aria-label="`切换家庭成员，当前 ${displayName || '家庭成员'}`"
          @click="router.push('/patient-cards')"
        >
          <span class="pc-nm">{{ displayName || '家庭成员' }}</span>
          <span class="pc-badge" :class="inCare ? 'care' : 'free'">{{ inCare ? '在管' : '自用' }}</span>
          <svg class="pc-chev" viewBox="0 0 24 24" aria-hidden="true"><path d="M6 9l6 6 6-6" /></svg>
        </button>
        <button
          type="button"
          class="bell"
          aria-label="通知"
          @click="router.push({ path: '/chat', query: { tab: 'notices' } })"
        >
          <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="ICON_PATHS.bell" /></svg>
          <span v-if="noticeUnread > 0" class="dot" />
        </button>
      </div>
    </header>

    <!-- 紧凑 Hero -->
    <section class="hero">
      <div class="hero-copy">
        <h1>关注健康，从了解开始</h1>
        <p>多维度健康数据，助您科学管理健康</p>
      </div>
      <img class="hero-img" :src="heroImg" alt="" aria-hidden="true" />
    </section>

    <van-loading v-if="!bootReady" class="boot-loading" vertical>加载中</van-loading>

    <template v-else>
      <!-- 核心指标 -->
      <section class="sec">
        <div class="sec-hd">
          <h2>核心指标</h2>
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
        <div class="core-grid">
          <button
            v-for="c in coreCards"
            :key="c.key"
            type="button"
            class="core"
            @click="router.push(c.to)"
          >
            <div class="core-top">
              <span class="core-ico" :class="`c-${c.key}`">
                <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="ICON_PATHS[c.key]" /></svg>
              </span>
              <span class="core-name">{{ c.name }}</span>
              <span v-if="c.status" class="st" :class="c.status.tone">{{ c.status.label }}</span>
              <van-icon name="arrow" class="core-chev" />
            </div>
            <div class="core-mid">
              <div class="core-val">
                <strong :class="{ dash: !c.hasValue }">{{ c.value }}</strong>
                <em v-if="c.hasValue">{{ c.unit }}</em>
              </div>
              <svg class="spark" :class="`c-${c.key}`" viewBox="0 0 64 24" aria-hidden="true">
                <path v-if="c.spark" :d="c.spark" />
                <line v-else x1="2" y1="12" x2="62" y2="12" class="spark-empty" />
              </svg>
            </div>
            <div class="core-ft" :class="{ muted: !c.hasValue }">{{ c.footer }}</div>
          </button>
        </div>
      </section>

      <!-- 快捷记录 -->
      <section class="sec">
        <div class="sec-hd">
          <div>
            <h2>快捷记录</h2>
            <p class="sub">记录更多健康行为，让管理更全面</p>
          </div>
          <button type="button" class="link" @click="router.push('/record-hub')">全部记录 ›</button>
        </div>
        <div class="quick">
          <button
            v-for="q in QUICK_ENTRIES"
            :key="q.key"
            type="button"
            class="q"
            @click="router.push(q.to)"
          >
            <span class="q-tile">
              <span class="q-ico" :style="{ background: `var(${q.bg})`, color: `var(${q.fg})` }">
                <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="ICON_PATHS[q.key]" /></svg>
              </span>
              <span class="q-txt">{{ q.label }}</span>
            </span>
          </button>
        </div>
      </section>

      <!-- 健康趋势（默认体重） -->
      <section class="sec">
        <div class="trend-card">
          <div class="sec-hd tight">
            <h2>健康趋势</h2>
            <button type="button" class="link" @click="router.push('/health/record?metric=WEIGHT')">
              查看详情 ›
            </button>
          </div>

          <div class="trend-meta">
            <span class="trend-tag">体重 · {{ rangeLabel }}</span>
          </div>

          <div v-if="trendHasSeries" class="metric-head">
            <div class="val-row">
              <span class="val">{{ trendSummary.val }}</span>
              <span class="unit">{{ trendSummary.unit }}</span>
            </div>
            <div class="delta">{{ trendDeltaText }}</div>
          </div>

          <van-loading v-if="trendLoading" vertical class="chart-loading">加载中</van-loading>
          <div v-else-if="trendHasSeries" ref="chartRef" class="chart-el" />
          <button v-else type="button" class="trend-empty" @click="router.push('/health/bmi')">
            <svg class="trend-empty-art" viewBox="0 0 220 72" aria-hidden="true">
              <path d="M18 58h184" fill="none" stroke="#e2e8f0" stroke-width="1.2" stroke-dasharray="3 4" />
              <path d="M18 38h184" fill="none" stroke="#d5dee4" stroke-width="1.2" stroke-dasharray="3 5" />
              <circle cx="110" cy="44" r="3.2" fill="#fff" stroke="#239b72" stroke-width="2" />
            </svg>
            <p>暂无体重记录，去记录体重</p>
            <span class="trend-empty-cta">去记录 ›</span>
          </button>

          <div v-if="trendHasSeries" class="stat-row">
            <div class="stat">
              <span>区间均值</span>
              <strong :class="{ 'is-dash': trendSummary.avg === '—' }">{{ trendSummary.avg }}</strong>
            </div>
            <div class="stat">
              <span>最高 / 最低</span>
              <strong :class="{ 'is-dash': trendSummary.range === '—' }">{{ trendSummary.range }}</strong>
            </div>
          </div>
        </div>
      </section>

      <!-- Free：加入服务 -->
      <section v-if="!inCare" class="sec">
        <div class="join">
          <div class="join-copy">
            <h3>加入健康管理服务</h3>
            <p>获取专属健康方案，开启科学管理之旅</p>
          </div>
          <button type="button" class="join-btn" @click="router.push('/join')">立即加入</button>
        </div>
      </section>

      <!-- Care：健康洞察（仅展示已加载的真实方案文本） -->
      <section v-else class="sec">
        <div class="insight">
          <div class="insight-hd">
            <span class="insight-label">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="ICON_PATHS.bulb" /></svg>
              健康洞察
            </span>
            <button type="button" class="link" @click="router.push('/care-plan')">查看详情 ›</button>
          </div>
          <template v-if="insightHasText">
            <p v-if="insightSummary" class="insight-summary">{{ insightSummary }}</p>
            <p v-if="insightTitle || insightStaff" class="insight-meta">
              <template v-if="insightTitle">方案：{{ insightTitle }}</template>
              <template v-if="insightTitle && insightStaff"> · </template>
              <template v-if="insightStaff">责任健管师：{{ insightStaff }}</template>
            </p>
          </template>
          <p v-else class="insight-empty">暂无方案说明，可前往查看健康方案</p>
        </div>
      </section>

      <!-- 档案与工具 -->
      <section class="sec tools">
        <div class="tools-card">
          <button type="button" class="tool" @click="router.push('/archive')">
            <span class="tico t-blue">
              <svg viewBox="0 0 24 24"><path d="M4 7a2 2 0 012-2h5l2 2h5a2 2 0 012 2v9a2 2 0 01-2 2H6a2 2 0 01-2-2V7z"/></svg>
            </span>
            <span class="tool-txt">
              <strong>基础健康档案</strong>
              <em>{{ archiveSub }}</em>
            </span>
            <van-icon name="arrow" class="tool-chev" />
          </button>
          <button type="button" class="tool" @click="router.push('/health-data?tab=labs')">
            <span class="tico t-green">
              <svg viewBox="0 0 24 24"><path d="M8 4h8v4l-3 5v5H11v-5L8 8V4zM9 6h6"/></svg>
            </span>
            <span class="tool-txt">
              <strong>体检检验</strong>
              <em>{{ reportSub }}</em>
            </span>
            <van-icon name="arrow" class="tool-chev" />
          </button>
          <button type="button" class="tool" @click="router.push('/followups')">
            <span class="tico t-orange">
              <svg viewBox="0 0 24 24"><path d="M8 4h8a2 2 0 012 2v14l-6-3-6 3V6a2 2 0 012-2z"/></svg>
            </span>
            <span class="tool-txt">
              <strong>随访</strong>
              <em>{{ followupSub }}</em>
            </span>
            <van-icon name="arrow" class="tool-chev" />
          </button>
        </div>
        <button type="button" class="device-banner" @click="onDeviceTap">
          <span class="tico t-green" aria-hidden="true">
            <svg viewBox="0 0 24 24">
              <rect x="2.6" y="9.2" width="12.2" height="10" rx="2.2" />
              <circle cx="8.7" cy="14.2" r="2.15" />
              <path d="M8.7 14.2l1.4-1.2" />
              <path d="M17.1 3.6v8.2" />
              <path d="M17.1 3.6l3.4 2.6-3.4 2.4" />
              <path d="M17.1 11.8l3.4-2.6" />
            </svg>
          </span>
          <span class="device-copy">
            <strong>连接智能设备</strong>
            <em>体脂秤/血压计 · 即将上线</em>
          </span>
          <span class="soon-badge">敬请期待</span>
        </button>
      </section>
    </template>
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
  --ht-ink: var(--hx-n-900);
  --ht-sub: var(--hx-n-600);
  --ht-card-shadow: 0 4px 16px rgba(16, 42, 67, 0.04);
  min-height: calc(100dvh - 60px);
  padding-bottom: calc(20px + env(safe-area-inset-bottom, 0px));
  background: linear-gradient(180deg, var(--hx-brand-soft) 0, var(--hx-page-bg) 220px);
  background-color: var(--hx-page-bg);
  overflow-x: hidden;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  box-sizing: border-box;
}
.boot-loading {
  padding: 40px 0;
}

/* ---- 顶栏 ---- */
.hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 16px 2px;
  min-height: 44px;
  box-sizing: border-box;
}
.brand {
  display: flex;
  align-items: center;
  gap: 7px;
  flex: none;
}
.mark {
  width: 28px;
  height: 28px;
  border-radius: 9px;
  background: var(--hx-brand);
  color: #fff;
  display: grid;
  place-items: center;
}
.mark svg {
  width: 16px;
  height: 16px;
  display: block;
}
.name {
  font-size: 18px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--ht-ink);
}
.name em {
  font-style: normal;
  color: var(--hx-brand);
}
.hd-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.patient-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  max-width: 168px;
  height: 30px;
  padding: 0 8px 0 10px;
  border: 0;
  border-radius: 999px;
  background: #fff;
  box-shadow: var(--hx-elev-1);
  font-family: inherit;
  cursor: pointer;
}
.pc-nm {
  font-size: 12px;
  font-weight: 700;
  color: var(--ht-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.pc-badge {
  flex: none;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 10px;
  font-weight: 700;
  line-height: 1.5;
}
.pc-badge.care {
  background: var(--hx-brand-soft);
  color: var(--hx-brand-deep);
}
.pc-badge.free {
  background: var(--hx-n-100);
  color: var(--hx-n-700);
}
.pc-chev {
  flex: none;
  width: 12px;
  height: 12px;
  fill: none;
  stroke: var(--hx-n-500);
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.bell {
  position: relative;
  flex: none;
  width: 34px;
  height: 34px;
  border: 0;
  border-radius: 50%;
  background: #fff;
  box-shadow: var(--hx-elev-1);
  display: grid;
  place-items: center;
  color: var(--hx-n-800);
  cursor: pointer;
  padding: 0;
}
.bell svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.bell .dot {
  position: absolute;
  top: 7px;
  right: 8px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--hx-danger);
  border: 1.5px solid #fff;
}

/* ---- Hero ---- */
.hero {
  position: relative;
  display: flex;
  align-items: center;
  min-height: 78px;
  margin: 0 16px;
  padding: 4px 0 2px;
}
.hero-copy {
  position: relative;
  z-index: 1;
  flex: 1;
  min-width: 0;
  padding-right: 88px;
}
.hero-copy h1 {
  margin: 0;
  font-size: 19px;
  font-weight: 800;
  line-height: 1.28;
  letter-spacing: -0.015em;
  color: var(--ht-ink);
}
.hero-copy p {
  margin: 5px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--ht-sub);
  max-width: 15em;
}
.hero-img {
  position: absolute;
  right: -4px;
  bottom: -2px;
  height: 92px;
  width: auto;
  object-fit: contain;
  pointer-events: none;
}

/* ---- 通用分区 ---- */
.sec {
  padding: 12px 16px 0;
}
.sec-hd {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}
.sec-hd.tight {
  align-items: center;
  margin-bottom: 8px;
}
.sec-hd h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: var(--ht-ink);
}
.sec-hd .sub {
  margin: 3px 0 0;
  font-size: 11px;
  color: var(--ht-sub);
  line-height: 1.4;
}
.link {
  flex: none;
  border: 0;
  background: transparent;
  padding: 2px 0;
  font-size: 12px;
  font-weight: 600;
  color: var(--hx-brand-deep);
  font-family: inherit;
  cursor: pointer;
}
.range {
  display: inline-flex;
  padding: 2px;
  border-radius: 999px;
  background: #fff;
  box-shadow: var(--hx-elev-1);
}
.range button {
  border: 0;
  border-radius: 999px;
  padding: 3px 9px;
  font-size: 11px;
  font-weight: 600;
  font-family: inherit;
  background: transparent;
  color: var(--hx-n-600);
  cursor: pointer;
}
.range button.on {
  background: var(--hx-brand-soft);
  color: var(--hx-brand-deep);
}

/* ---- 核心指标 ---- */
.core-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
}
.core {
  display: flex;
  flex-direction: column;
  gap: 7px;
  min-width: 0;
  padding: 12px 12px 10px;
  border: 0;
  border-radius: var(--hx-r-lg);
  background: #fff;
  box-shadow: var(--ht-card-shadow);
  text-align: left;
  font-family: inherit;
  color: inherit;
  cursor: pointer;
}
.core:active {
  transform: scale(0.985);
}
.core-top {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.core-ico {
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  display: grid;
  place-items: center;
}
.core-ico svg {
  width: 15px;
  height: 15px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.core-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 700;
  color: var(--ht-ink);
  white-space: nowrap;
}
.core-chev {
  flex: none;
  font-size: 12px;
  color: var(--hx-n-400);
}
.st {
  flex: none;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 10px;
  font-weight: 700;
  line-height: 1.5;
}
.st.ok {
  background: var(--hx-blue-soft);
  color: var(--hx-sky);
}
.st.warn {
  background: var(--hx-warn-bg);
  color: var(--hx-warn-text);
}
.st.mute {
  background: var(--hx-c-sleep-bg);
  color: var(--hx-c-sleep);
}
.core-mid {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 6px;
}
.core-val {
  display: flex;
  align-items: baseline;
  gap: 3px;
  min-width: 0;
}
.core-val strong {
  font-size: 22px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--ht-ink);
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
}
.core-val strong.dash {
  color: var(--hx-n-300);
}
.core-val em {
  font-style: normal;
  font-size: 11px;
  font-weight: 600;
  color: var(--hx-n-500);
}
.spark {
  flex: none;
  width: 54px;
  height: 22px;
}
.spark path {
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.spark .spark-empty {
  stroke: var(--hx-n-200);
  stroke-width: 1.4;
  stroke-dasharray: 3 4;
  stroke-linecap: round;
}
.core-ft {
  font-size: 11px;
  color: var(--hx-n-600);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.core-ft.muted {
  color: var(--hx-brand-deep);
  font-weight: 600;
}
.c-weight {
  background-color: var(--hx-c-weight-bg);
  color: var(--hx-c-weight);
}
.c-bp {
  background-color: var(--hx-c-bp-bg);
  color: var(--hx-c-bp);
}
.c-sugar {
  background-color: var(--hx-c-sugar-bg);
  color: var(--hx-c-sugar);
}
.c-sleep {
  background-color: var(--hx-c-sleep-bg);
  color: var(--hx-c-sleep);
}
.spark.c-weight,
.spark.c-bp,
.spark.c-sugar,
.spark.c-sleep {
  background-color: transparent;
}

/* ---- 快捷记录 ---- */
.quick {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 6px;
  padding: 10px;
  border-radius: var(--hx-r-lg);
  background: var(--hx-brand-soft);
}
.q {
  display: block;
  min-width: 0;
  border: 0;
  background: transparent;
  padding: 0;
  font-family: inherit;
  cursor: pointer;
}
.q-tile {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  min-width: 0;
  padding: 8px 4px 7px;
  border-radius: 12px;
  background: #fff;
  box-shadow: var(--ht-card-shadow);
}
.q-ico {
  width: 36px;
  height: 36px;
  border-radius: 11px;
  display: grid;
  place-items: center;
}
.q-ico svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.7;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.q-txt {
  font-size: 11px;
  font-weight: 650;
  color: var(--hx-n-800);
  line-height: 1.2;
}
.q:active .q-tile {
  transform: scale(0.96);
}

/* ---- 趋势 ---- */
.trend-card {
  border-radius: var(--hx-r-lg);
  background: #fff;
  box-shadow: var(--ht-card-shadow);
  padding: 14px;
}
.trend-meta {
  margin-bottom: 8px;
}
.trend-tag {
  display: inline-flex;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--hx-brand-soft);
  color: var(--hx-brand-deep);
  font-size: 11px;
  font-weight: 700;
}
.metric-head {
  margin-bottom: 4px;
}
.val-row {
  display: flex;
  align-items: baseline;
  gap: 4px;
}
.val {
  font-size: 26px;
  font-weight: 800;
  letter-spacing: -0.03em;
  color: var(--ht-ink);
}
.unit {
  font-size: 12px;
  color: var(--hx-n-500);
  font-weight: 600;
}
.delta {
  margin-top: 2px;
  font-size: 11px;
  font-weight: 700;
  color: var(--hx-brand-deep);
}
.chart-el {
  width: 100%;
  height: 148px;
}
.chart-loading {
  padding: 28px 0;
}
.trend-empty {
  width: 100%;
  margin: 2px 0;
  padding: 14px 12px 16px;
  border: 0;
  border-radius: var(--hx-r-md);
  background: linear-gradient(180deg, var(--hx-brand-soft) 0%, var(--hx-n-50) 100%);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  cursor: pointer;
  font-family: inherit;
}
.trend-empty:focus-visible {
  outline: 2px solid var(--hx-brand);
  outline-offset: 2px;
}
.trend-empty-art {
  width: min(100%, 220px);
  height: 56px;
  display: block;
}
.trend-empty p {
  margin: 0;
  font-size: 13px;
  line-height: 1.45;
  font-weight: 600;
  color: var(--hx-n-600);
  text-align: center;
}
.trend-empty-cta {
  font-size: 12px;
  font-weight: 700;
  color: var(--hx-brand-deep);
}
.stat-row {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 8px;
  margin-top: 8px;
}
.stat {
  text-align: center;
  padding: 8px 4px;
  border-radius: var(--hx-r-sm);
  background: var(--hx-n-50);
}
.stat span {
  display: block;
  font-size: 10px;
  color: var(--hx-n-500);
}
.stat strong {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  font-weight: 800;
  color: var(--ht-ink);
}
.stat strong.is-dash {
  color: var(--hx-n-300);
  font-weight: 600;
}

/* ---- Free：加入 ---- */
.join {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 14px 14px 16px;
  border-radius: var(--hx-r-lg);
  background: var(--hx-brand-soft);
  box-shadow: var(--ht-card-shadow);
}
.join-copy {
  flex: 1;
  min-width: 0;
}
.join-copy h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 800;
  color: var(--ht-ink);
}
.join-copy p {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--ht-sub);
}
.join-btn {
  flex: none;
  border: 0;
  border-radius: 999px;
  padding: 9px 16px;
  background: var(--hx-brand);
  color: #fff;
  font-size: 13px;
  font-weight: 700;
  font-family: inherit;
  cursor: pointer;
  box-shadow: 0 4px 12px rgba(35, 155, 114, 0.28);
}
.join-btn:active {
  background: var(--hx-brand-deep);
}

/* ---- Care：健康洞察 ---- */
.insight {
  padding: 14px;
  border-radius: var(--hx-r-lg);
  background: #fff;
  box-shadow: var(--ht-card-shadow);
}
.insight-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.insight-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  font-weight: 800;
  color: var(--ht-ink);
}
.insight-label svg {
  width: 16px;
  height: 16px;
  fill: none;
  stroke: var(--hx-brand);
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.insight-summary {
  margin: 10px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--hx-n-800);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.insight-meta {
  margin: 8px 0 0;
  font-size: 11px;
  color: var(--hx-n-600);
  line-height: 1.4;
}
.insight-empty {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--hx-n-500);
}

/* ---- 档案与工具 ---- */
.sec.tools {
  padding-bottom: 8px;
}
.tools-card {
  background: #fff;
  border-radius: var(--hx-r-lg);
  box-shadow: var(--ht-card-shadow);
  overflow: hidden;
}
.tool {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 12px 14px;
  border: 0;
  background: transparent;
  text-align: left;
  font-family: inherit;
  color: inherit;
  cursor: pointer;
  min-width: 0;
  box-sizing: border-box;
}
.tool + .tool {
  border-top: 1px solid var(--hx-n-100);
}
.tool-txt {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.tool strong {
  font-size: 14px;
  font-weight: 700;
  color: var(--ht-ink);
  line-height: 1.25;
}
.tool em {
  font-style: normal;
  font-size: 11px;
  color: var(--hx-n-600);
  line-height: 1.3;
}
.tool-chev {
  flex: none;
  font-size: 13px;
  color: var(--hx-n-400);
}
.tico {
  flex: none;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: grid;
  place-items: center;
}
.tico svg {
  width: 16px;
  height: 16px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.t-blue {
  background: var(--hx-c-med-bg);
  color: var(--hx-c-med);
}
.t-green {
  background: var(--hx-brand-soft);
  color: var(--hx-brand-deep);
}
.t-orange {
  background: var(--hx-c-sugar-bg);
  color: var(--hx-c-sugar);
}
.device-banner {
  margin-top: 10px;
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  border: 1px dashed var(--hx-n-300);
  border-radius: var(--hx-r-lg);
  padding: 12px 14px;
  background: transparent;
  color: inherit;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  box-sizing: border-box;
}
.device-banner:active {
  transform: scale(0.985);
}
.device-banner:focus-visible {
  outline: 2px solid var(--hx-brand);
  outline-offset: 2px;
}
.device-copy {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.device-banner strong {
  font-size: 14px;
  font-weight: 700;
  color: var(--ht-ink);
  line-height: 1.25;
}
.device-banner em {
  font-style: normal;
  font-size: 11px;
  color: var(--hx-n-600);
  line-height: 1.3;
  white-space: nowrap;
}
.soon-badge {
  flex: none;
  padding: 3px 8px;
  border-radius: 999px;
  background: var(--hx-n-100);
  color: var(--hx-n-700);
  font-size: 11px;
  font-weight: 700;
  line-height: 1.2;
}
.pad {
  padding: 12px 16px 0;
}

/* ---- 窄屏 / 宽屏 ---- */
@media (max-width: 360px) {
  .hd,
  .sec {
    padding-left: 12px;
    padding-right: 12px;
  }
  .hero {
    margin-left: 12px;
    margin-right: 12px;
  }
  .hero-copy {
    padding-right: 72px;
  }
  .hero-copy h1 {
    font-size: 17px;
  }
  .hero-img {
    height: 78px;
  }
  .patient-chip {
    max-width: 120px;
  }
  .core-val strong {
    font-size: 19px;
  }
  .spark {
    width: 44px;
  }
  .quick {
    gap: 4px;
    padding: 8px;
  }
  .q-tile {
    padding: 7px 2px 6px;
  }
  .q-ico {
    width: 32px;
    height: 32px;
  }
  .q-txt {
    font-size: 10px;
  }
  .join {
    flex-wrap: wrap;
  }
  .join-btn {
    width: 100%;
  }
}
@media (min-width: 400px) {
  .hero-copy h1 {
    font-size: 20px;
  }
  .core-val strong {
    font-size: 24px;
  }
  .chart-el {
    height: 160px;
  }
}

/* stack page */
.page-stack {
  min-height: 100vh;
  background: var(--hx-bg);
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
  color: var(--hx-muted);
  font-size: 12px;
  font-weight: 600;
  padding: 10px 6px;
  border-radius: 999px;
  font-family: inherit;
}
.seg-item.active {
  color: #fff;
  background: var(--hx-grad);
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
  color: var(--hx-muted);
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
  background: var(--hx-card);
  box-shadow: var(--hx-elev-2);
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
  color: var(--hx-muted);
  line-height: 1.4;
}
.record-arrow {
  color: var(--hx-n-400);
  font-size: 14px;
}
</style>
