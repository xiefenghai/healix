<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import {
  Aim,
  ArrowDown,
  Basketball,
  Calendar,
  CircleCheck,
  Clock,
  Collection,
  Dish,
  Document,
  InfoFilled,
} from '@element-plus/icons-vue'
import AutosizeTextarea from './AutosizeTextarea.vue'
import CarePlanAiDisclaimer from './CarePlanAiDisclaimer.vue'
import CarePlanMealStruct from './CarePlanMealStruct.vue'
import GuidelineRefTags from './GuidelineRefTags.vue'
import { refsOf } from './guidelines'
import {
  CARE_PLAN_EXERCISE_TYPE_OPTIONS,
  CARE_PLAN_FREQUENCY_OPTIONS,
  CARE_PLAN_INTENSITY_OPTIONS,
  formatCarePlanExerciseType,
  formatCarePlanFrequency,
  formatCarePlanIntensity,
  formatCarePlanTaskCategory,
  formatCarePlanTaskCode,
  formatCarePlanTaskTargetRequirement,
  formatCarePlanTimeSlot,
  isAiGeneratedCarePlanSource,
  parseSampleMeal,
  resolveCarePlanTaskCategoryDisplay,
  sanitizeCarePlanStaffRationale,
} from './care-plan-labels'
import { asEnergyTarget, energyGoalText, type EnergyTarget } from './energy-target'
import { patientDietNoteLines } from './care-plan-diet-notes'
import { summarizeExerciseStats } from './care-plan-briefing-script'

export interface CarePlanPreviewCheckin {
  id?: string
  checkinDate?: string
  taskTitle?: string
  taskCategory?: string
  timeSlot?: string
  status?: string
  note?: string
}

export interface CarePlanPreviewGoalItem {
  goalId?: string
  goalName?: string
  goalType?: string
  goalCategory?: string
  metric?: string
  displayPriority?: string
  medicalRiskLevel?: string
  valueStatus?: string
  pendingDoctorConfirm?: boolean
  uiStatus?: string
  evidence?: string
  unit?: string
  baseline?: number | null
  target?: number | null
  min?: number | null
  max?: number | null
  sysMax?: number | null
  diaMax?: number | null
  linkedTaskCodes?: string[]
  metricSpec?: {
    kind?: string
    unit?: string
    display?: string
    glucoseSlot?: string
    baselineValue?: number | null
    targetValue?: number | null
    targetMin?: number | null
    targetMax?: number | null
    sysMax?: number | null
    diaMax?: number | null
  } | null
  behaviorSpec?: {
    behaviorType?: string
    description?: string
    successCriteria?: string
    frequency?: string
    durationMin?: number | null
  } | null
  doctorConfirm?: { required?: boolean; status?: string } | null
}

export interface CarePlanPreviewHealthGoals {
  schema?: number
  horizonDays?: number
  horizonLabel?: string
  primaryMetric?: string
  primaryGoalId?: string
  items?: CarePlanPreviewGoalItem[]
}

export interface CarePlanPreviewData {
  title?: string
  goalSummary?: string
  summary?: string
  rationaleOverview?: string
  source?: string
  versionLabel?: string
  versionNo?: number | null
  status?: string
  /** Schema V9 健康目标（制定/预览一级块） */
  healthGoals?: CarePlanPreviewHealthGoals | null
  exercise?: {
    goal?: string
    rationale?: string
    refs?: string[]
    precautions?: string[]
    contraindications?: string[]
    reviewHint?: string
    weeklyPlan?: Array<{ day: string; items: unknown[] }>
  }
  diet?: {
    principles?: string[]
    rationale?: string
    refs?: string[]
    calorieHint?: string
    energyTarget?: EnergyTarget | null
    notes?: string
    recommended?: Array<{ label?: string; code?: string }>
    limited?: Array<{ label?: string; code?: string }>
    allergensAvoid?: Array<{ label?: string; code?: string }>
    intolerances?: Array<{ label?: string; code?: string }>
    sampleDay?: Record<string, unknown>
    sampleWeek?: Record<string, unknown>
  }
  execution?: {
    horizonDays?: number
    rationale?: string
    refs?: string[]
    tasks?: Array<{
      title: string
      category?: string
      code?: string
      taskCode?: string
      relatedRef?: string
      metricRef?: string
      frequency?: string
      timeSlot?: string
      enabled?: boolean
      targetMl?: number | null
      durationMin?: number | null
      rationale?: string
      refs?: string[]
    }>
  }
  publishedAt?: string
  peopleName?: string
  signStatus?: string
  checkins?: CarePlanPreviewCheckin[]
  checkinsLoading?: boolean
}

const props = withDefaults(
  defineProps<{
    data: CarePlanPreviewData | null
    /** 嵌入抽屉时撑满父容器高度 */
    fillHeight?: boolean
    /** 切换数据时重置折叠与滚动 */
    resetKey?: string | number | null
    /** 全屏确认页：去掉顶栏 Tab，章节全部展开为卡片平铺 */
    stacked?: boolean
    /** 模块导航外置到父级左侧时，隐藏内置顶栏 Tab */
    externalNav?: boolean
    /**
     * 是否展示「生成依据」（仅健管师审阅用）。
     * 默认关闭：方案详情/C 端预览只看 goalSummary + 方案总结，避免与首诊案头总结重复扫读。
     */
    showStaffRationale?: boolean
    /** 全屏手动编辑：保持预览版式，长文框按内容自适应高度 */
    editable?: boolean
    /** AI 局部修订后短暂高亮的章节：summary / healthGoals / exercise / diet / execution */
    aiHighlightSections?: string[]
    /** 存在未核对指南冲突等风险的 Tab key，显示橙色提醒点 */
    conflictSections?: string[]
  }>(),
  {
    fillHeight: false,
    resetKey: null,
    stacked: false,
    externalNav: false,
    showStaffRationale: false,
    editable: false,
    aiHighlightSections: () => [],
    conflictSections: () => [],
  },
)

export type CarePlanPreviewPatch =
  | {
      field:
        | 'title'
        | 'goalSummary'
        | 'summary'
        | 'rationaleOverview'
        | 'exerciseGoal'
        | 'exerciseRationale'
        | 'exerciseReviewHint'
        | 'exercisePrecautionsText'
        | 'exerciseContraindicationsText'
        | 'dietRationale'
        | 'dietCalorieHint'
        | 'dietPrinciplesText'
        | 'dietNotes'
        | 'executionRationale'
      value: string
    }
  | { field: 'taskTitle' | 'taskRationale'; index: number; value: string }
  | { field: 'taskRemove'; index: number }
  | { field: 'taskAdd' }
  | { field: 'taskFrequency'; index: number; value: string }
  | { field: 'weekItemNote'; day: string; index: number; value: string }
  | { field: 'goalRemove'; index: number }
  | { field: 'goalMove'; index: number; direction: -1 | 1 }
  | { field: 'goalDoctor'; index: number; pending: boolean }
  | {
      field: 'goalUpsert'
      index: number | null
      goalName: string
      baseline: string
      target: string
      evidence: string
    }
  | {
      field: 'weekProgram'
      matchType: string
      matchIntensity: string
      matchDuration: number | null
      type: string
      intensity: string
      durationMin: number
      note: string
      sessions: number
    }
  | {
      field: 'weekProgramAdd'
      type: string
      intensity: string
      durationMin: number
      note: string
      sessions: number
    }
  | {
      field: 'weekProgramRemove'
      matchType: string
      matchIntensity: string
      matchDuration: number | null
    }

export type CarePlanSampleMealSlot = 'breakfast' | 'lunch' | 'dinner' | 'snacks'

const emit = defineEmits<{
  patch: [payload: CarePlanPreviewPatch]
  /** 全屏手动编辑：点击一周饮食示例某餐，由父级打开单餐编辑弹窗 */
  editSampleMeal: [payload: { day: string; slot: CarePlanSampleMealSlot }]
  /** 从模块入口进入手动编辑，并切到对应章节 */
  requestEdit: [section: string]
  /** 当前模块切换（供外置左侧导航同步高亮） */
  'section-change': [section: string]
}>()

function patchField(
  field: Extract<CarePlanPreviewPatch, { value: string; field: string }>['field'],
  value: string,
) {
  emit('patch', { field, value } as CarePlanPreviewPatch)
}

function isAiHighlighted(section: string) {
  return (props.aiHighlightSections || []).includes(section)
}

const previewScrollEl = ref<HTMLElement | null>(null)
/** 一周饮食示例：默认可看，可收起省纵向空间 */
const sampleWeekExpanded = ref(true)
const DEFAULT_SECTION = 'summary'
/**
 * 用数组 v-model（与项目内 AssessmentRulesDrawer 一致）。
 * Element Plus accordion 的 string v-model 在弹窗销毁重建时偶发全收起，故手风琴自行约束。
 */
const activeSections = ref<string[]>([DEFAULT_SECTION])
const activeSection = computed(() => activeSections.value[0] || DEFAULT_SECTION)

const displayVersion = computed(() => {
  const d = props.data
  if (!d) return ''
  const n = d.versionNo != null ? Number(d.versionNo) : NaN
  if (Number.isFinite(n) && n > 0) return `v${Math.floor(n)}`
  const raw = String(d.versionLabel || '').trim()
  if (!raw) return ''
  const matched = raw.match(/v?\d+/i)
  if (matched) {
    const num = matched[0].replace(/^v/i, '')
    return `v${num}`
  }
  return raw
})

const previewEnergy = computed(() => asEnergyTarget(props.data?.diet?.energyTarget))

const energyMacros = computed(() => {
  const t = previewEnergy.value
  if (!t) return []
  const pct = (kcal: number) => (t.energyKcal ? Math.round((kcal / t.energyKcal) * 100) : 0)
  return [
    { key: 'carb', label: '碳水', grams: t.carbG, pct: pct((t.carbG ?? 0) * 4) },
    { key: 'protein', label: '蛋白质', grams: t.proteinG, pct: pct((t.proteinG ?? 0) * 4) },
    { key: 'fat', label: '脂肪', grams: t.fatG, pct: pct((t.fatG ?? 0) * 9) },
  ]
})

const calorieTips = computed(() => {
  let s = (props.data?.diet?.calorieHint || '').trim()
  if (!previewEnergy.value) return s
  s = s.replace(/^每日约?\s*\d{3,4}\s*(千卡|大卡|kcal)\s*([（(][^）)]*[）)])?\s*[，,；;]?\s*/i, '')
  s = s.replace(/^(以维持体重为目标|按每周[减增]重\s*[\d.]+\s*kg)\s*[，,；;]?\s*/i, '')
  return s.replace(/^[；;，,。]+/, '').trim()
})

function splitSentences(list: string[] | string | undefined, sep: RegExp): string[] {
  const arr = Array.isArray(list) ? list : list ? [list] : []
  return arr
    .flatMap((s) => String(s).split(sep))
    .map((s) => s.trim())
    .filter(Boolean)
}

const dietPrinciples = computed(() => splitSentences(props.data?.diet?.principles, /[；;]/))
const dietNotes = computed(() => patientDietNoteLines(props.data?.diet?.notes || ''))
const dietRationaleClean = computed(() => sanitizeCarePlanStaffRationale(props.data?.diet?.rationale || ''))
const showDietDualGrid = computed(
  () =>
    props.editable ||
    dietPrinciples.value.length > 0 ||
    dietNotes.value.length > 0 ||
    !!(props.data?.diet?.notes || '').trim(),
)

const conflictSectionSet = computed(() => new Set((props.conflictSections || []).map(String)))

function tabHasConflict(key: string) {
  return conflictSectionSet.value.has(key)
}

function linkedTaskLabels(codes?: string[] | null): string[] {
  if (!Array.isArray(codes) || !codes.length) return []
  return codes.map((c) => formatCarePlanTaskCode(c) || String(c || '').trim()).filter(Boolean)
}

const SAMPLE_MEAL_LABELS: Array<{ key: CarePlanSampleMealSlot; label: string }> = [
  { key: 'breakfast', label: '早餐' },
  { key: 'lunch', label: '午餐' },
  { key: 'dinner', label: '晚餐' },
  { key: 'snacks', label: '加餐' },
]

const DAY_LABELS: Record<string, string> = {
  MON: '周一',
  TUE: '周二',
  WED: '周三',
  THU: '周四',
  FRI: '周五',
  SAT: '周六',
  SUN: '周日',
}

function mealsFromSample(raw: unknown) {
  if (!raw || typeof raw !== 'object') return [] as Array<{ label: string; text: string; swapHint: string }>
  return SAMPLE_MEAL_LABELS.map(({ key, label }) => {
    const meal = parseSampleMeal((raw as Record<string, unknown>)[key])
    return meal.text ? { label, text: meal.text, swapHint: meal.swapHint } : null
  }).filter((x): x is { label: string; text: string; swapHint: string } => !!x)
}

const sampleWeekTable = computed(() => {
  const sw = props.data?.diet?.sampleWeek
  const hasWeek = !!sw && typeof sw === 'object'
  if (!hasWeek && !props.editable) return []
  return Object.entries(DAY_LABELS)
    .map(([code, label]) => {
      const meals = hasWeek ? mealsFromSample((sw as Record<string, unknown>)[code]) : []
      const pick = (name: string) => meals.find((meal) => meal.label === name)
      const cell = (name: string) => pick(name)?.text || ''
      const swap = (name: string) => pick(name)?.swapHint || ''
      return {
        dayCode: code,
        day: label,
        breakfast: cell('早餐'),
        breakfastSwap: swap('早餐'),
        lunch: cell('午餐'),
        lunchSwap: swap('午餐'),
        dinner: cell('晚餐'),
        dinnerSwap: swap('晚餐'),
        snacks: cell('加餐'),
        snacksSwap: swap('加餐'),
      }
    })
    .filter(
      (row) =>
        props.editable || row.breakfast || row.lunch || row.dinner || row.snacks,
    )
})

function mealTextOf(
  row: { breakfast: string; lunch: string; dinner: string; snacks: string },
  slot: CarePlanSampleMealSlot,
) {
  return row[slot] || ''
}

function mealSwapOf(
  row: {
    breakfastSwap: string
    lunchSwap: string
    dinnerSwap: string
    snacksSwap: string
  },
  slot: CarePlanSampleMealSlot,
) {
  if (slot === 'breakfast') return row.breakfastSwap
  if (slot === 'lunch') return row.lunchSwap
  if (slot === 'dinner') return row.dinnerSwap
  return row.snacksSwap
}

function onEditSampleMeal(dayCode: string, slot: CarePlanSampleMealSlot) {
  if (!props.editable) return
  emit('editSampleMeal', { day: dayCode, slot })
}

const WEEK_DAY_ORDER = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN']

const weeklyPlanTable = computed(() => {
  const plan = props.data?.exercise?.weeklyPlan
  if (!Array.isArray(plan)) return []
  const rows: Array<{
    key: string
    day: string
    dayCode: string
    itemIndex: number
    type: string
    intensity: string
    intensityCode: string
    duration: string
    note: string
  }> = []
  const days = plan
    .map((day) => ({ code: String(day?.day || '').toUpperCase(), items: day?.items }))
    .sort((a, b) => {
      const ia = WEEK_DAY_ORDER.indexOf(a.code)
      const ib = WEEK_DAY_ORDER.indexOf(b.code)
      return (ia === -1 ? 99 : ia) - (ib === -1 ? 99 : ib)
    })
  for (const day of days) {
    const label = DAY_LABELS[day.code] || day.code || '—'
    const items = Array.isArray(day.items) ? day.items : []
    let shown = false
    items.forEach((item, index) => {
      if (!item || typeof item !== 'object') return
      const row = item as Record<string, unknown>
      const typeCode = row.type != null ? String(row.type) : ''
      const mapped = formatCarePlanExerciseType(typeCode)
      const type =
        (mapped && mapped !== typeCode ? mapped : '') ||
        (row.title != null ? String(row.title).trim() : '') ||
        mapped ||
        typeCode ||
        '运动'
      const intensityCode = row.intensity != null ? String(row.intensity).trim().toUpperCase() : ''
      const intensity = formatCarePlanIntensity(intensityCode) || '—'
      const duration =
        row.durationMin != null && row.durationMin !== '' ? `${row.durationMin} 分钟` : '—'
      const note = row.note != null ? String(row.note).trim() : ''
      rows.push({
        key: `${day.code}-${index}`,
        day: shown ? '' : label,
        dayCode: day.code,
        itemIndex: index,
        type,
        intensity,
        intensityCode,
        duration,
        note: note || '—',
      })
      shown = true
    })
  }
  return rows
})

const precautionsText = computed(() => (props.data?.exercise?.precautions || []).join('\n'))
const contraindicationsText = computed(() =>
  (props.data?.exercise?.contraindications || []).join('\n'),
)
const dietPrinciplesText = computed(() => (props.data?.diet?.principles || []).join('\n'))

function intensityBadgeLevel(code: string): 'light' | 'moderate' | 'vigorous' | 'other' {
  const c = String(code || '').toUpperCase()
  if (c === 'LIGHT') return 'light'
  if (c === 'MODERATE') return 'moderate'
  if (c === 'VIGOROUS') return 'vigorous'
  return 'other'
}

const showCheckinsSection = computed(
  () => props.data != null && (props.data.checkins !== undefined || props.data.checkinsLoading),
)

const healthGoalItems = computed(() => {
  const items = props.data?.healthGoals?.items
  return Array.isArray(items) ? items.filter(Boolean) : []
})

const hasHealthGoals = computed(() => healthGoalItems.value.length > 0)

const healthGoalsHorizon = computed(() => {
  const hg = props.data?.healthGoals
  if (!hg) return ''
  if (hg.horizonLabel) return String(hg.horizonLabel)
  if (hg.horizonDays && hg.horizonDays > 0) return `${hg.horizonDays}天`
  return ''
})

function priorityLabel(raw?: string) {
  const p = String(raw || '').toUpperCase()
  if (p === 'CORE') return '核心'
  if (p === 'MONITORING') return '监测'
  if (p === 'AUXILIARY') return '辅助'
  return p || '目标'
}

function priorityTone(raw?: string): 'core' | 'aux' | 'mon' {
  const p = String(raw || '').toUpperCase()
  if (p === 'CORE') return 'core'
  if (p === 'MONITORING') return 'mon'
  return 'aux'
}

function formatGoalTarget(item: CarePlanPreviewGoalItem): string {
  if (item.pendingDoctorConfirm || item.uiStatus === 'PENDING_DOCTOR') return '靶值待医生确认'
  if (item.uiStatus === 'NEEDS_BASELINE' || String(item.valueStatus || '').toUpperCase() === 'NEEDS_DATA') {
    return '监测中（缺基线）'
  }
  const spec = item.metricSpec
  const behavior = item.behaviorSpec
  const goalType = String(item.goalType || '').toUpperCase()
  if (goalType === 'BEHAVIOR' || behavior) {
    return (
      behavior?.description ||
      behavior?.successCriteria ||
      (behavior?.durationMin ? `每次约 ${behavior.durationMin} 分钟` : '') ||
      '行为目标'
    )
  }
  const unit = spec?.unit || item.unit || ''
  const sysMax = spec?.sysMax ?? item.sysMax
  const diaMax = spec?.diaMax ?? item.diaMax
  if (sysMax != null || diaMax != null) {
    return `<${sysMax ?? '?'}/${diaMax ?? '?'} ${unit || 'mmHg'}`.trim()
  }
  const target = spec?.targetValue ?? item.target
  const min = spec?.targetMin ?? item.min
  const max = spec?.targetMax ?? item.max
  if (target != null) return `目标 ${target}${unit}`
  if (min != null && max != null) return `${min}–${max}${unit}`
  if (min != null) return `≥${min}${unit}`
  if (max != null) return `≤${max}${unit}`
  return '暂无数值靶'
}

function formatGoalBaseline(item: CarePlanPreviewGoalItem): string {
  const spec = item.metricSpec
  const baseline = spec?.baselineValue ?? item.baseline
  if (baseline == null) return ''
  const unit = spec?.unit || item.unit || ''
  return `基线 ${baseline}${unit}`
}

const anchorItems = computed(() => {
  const items = [
    { key: 'summary', label: '总览' },
    { key: 'healthGoals', label: '目标' },
    { key: 'exercise', label: '运动' },
    { key: 'diet', label: '饮食' },
    { key: 'execution', label: '执行' },
  ]
  if (showCheckinsSection.value) items.push({ key: 'checkins', label: '打卡' })
  return items
})

/** 全屏工作台：完整模块名 Tab */
const stackedTabItems = computed(() => {
  const items = [
    { key: 'summary', label: '方案总览' },
    { key: 'healthGoals', label: '健康目标' },
    { key: 'exercise', label: '运动方案' },
    { key: 'diet', label: '饮食方案' },
    { key: 'execution', label: '执行计划' },
  ]
  if (showCheckinsSection.value) items.push({ key: 'checkins', label: '患者打卡' })
  return items
})

function overviewPlain(raw: string): string {
  return String(raw || '')
    .replace(/\s+/g, ' ')
    .trim()
}

const SECTION_LABELS: Record<string, string> = {
  summary: '方案总览',
  healthGoals: '健康目标',
  exercise: '运动方案',
  diet: '饮食方案',
  execution: '执行计划',
}

function goalNeedsDoctor(item: CarePlanPreviewGoalItem) {
  if (item.pendingDoctorConfirm || item.uiStatus === 'PENDING_DOCTOR') return true
  const status = String(item.doctorConfirm?.status || '').toUpperCase()
  return !!(item.doctorConfirm?.required && status !== 'CONFIRMED')
}

function goalNeedsBaseline(item: CarePlanPreviewGoalItem) {
  if (item.uiStatus === 'NEEDS_BASELINE') return true
  return String(item.valueStatus || '').toUpperCase() === 'NEEDS_DATA'
}

function goalStatusLabel(item: CarePlanPreviewGoalItem): string {
  if (goalNeedsDoctor(item)) return '待医生确认'
  if (goalNeedsBaseline(item) || formatGoalTarget(item) === '监测中（缺基线）') return '待补充基线'
  return '进行中'
}

const exercisePrograms = computed(() => {
  const plan = props.data?.exercise?.weeklyPlan
  if (!Array.isArray(plan)) return []
  const map = new Map<
    string,
    {
      key: string
      typeCode: string
      type: string
      intensityCode: string
      intensity: string
      durationMin: number | null
      sessions: number
      notes: string[]
    }
  >()
  for (const day of plan) {
    const items = Array.isArray(day?.items) ? day.items : []
    for (const item of items) {
      if (!item || typeof item !== 'object') continue
      const row = item as Record<string, unknown>
      const typeCode = row.type != null ? String(row.type) : ''
      const intensityCode = row.intensity != null ? String(row.intensity).trim().toUpperCase() : ''
      const rawDuration = row.durationMin != null && row.durationMin !== '' ? Number(row.durationMin) : NaN
      const durationMin = Number.isFinite(rawDuration) ? rawDuration : null
      const key = `${typeCode}|${intensityCode}|${durationMin ?? ''}`
      const note = row.note != null ? String(row.note).trim() : ''
      const hit = map.get(key)
      if (hit) {
        hit.sessions += 1
        if (note && !hit.notes.includes(note)) hit.notes.push(note)
      } else {
        const mapped = formatCarePlanExerciseType(typeCode)
        map.set(key, {
          key,
          typeCode,
          type: (mapped && mapped !== typeCode ? mapped : '') || mapped || typeCode || '运动',
          intensityCode,
          intensity: formatCarePlanIntensity(intensityCode) || '未标强度',
          durationMin,
          sessions: 1,
          notes: note ? [note] : [],
        })
      }
    }
  }
  return [...map.values()]
})

const dietSwapLines = computed(() => {
  const lines: string[] = []
  for (const row of sampleWeekTable.value) {
    for (const slot of SAMPLE_MEAL_LABELS) {
      const hint = mealSwapOf(row, slot.key)
      if (!hint) continue
      const line = `${row.day}${slot.label}：${hint}`
      if (!lines.includes(line)) lines.push(line)
    }
  }
  return lines.slice(0, 6)
})

const overviewStatusLabel = computed(() => {
  const s = String(props.data?.status || '').toUpperCase()
  if (s === 'DRAFT') return '草稿'
  if (s === 'ACTIVE') return '已发布'
  if (s === 'REVIEWED') return '已审阅'
  if (s === 'COMMUNICATING') return '沟通中'
  return s || '—'
})

const overviewCycleLabel = computed(() => {
  const horizon = props.data?.execution?.horizonDays
  if (horizon && horizon > 0) return `${horizon} 天`
  return healthGoalsHorizon.value || '—'
})

/** 阶段管理重点：来自真实健康目标，横向标签+短说明 */
const phaseFocusItems = computed(() => {
  return healthGoalItems.value.slice(0, 4).map((item, index) => {
    const title = String(item.goalName || item.goalCategory || item.metric || `重点 ${index + 1}`).trim()
    const evidence = overviewPlain(String(item.evidence || ''))
    const target = formatGoalTarget(item)
    const status = goalStatusLabel(item)
    let brief = evidence
    if (!brief && target && target !== '—' && !target.includes('待') && target !== '暂无数值靶') {
      brief = target
    }
    if (!brief) brief = status === '进行中' ? '持续跟进与评估' : status
    if (brief.length > 28) brief = `${brief.slice(0, 28)}…`
    return { key: item.goalId || `focus-${index}`, title, brief }
  })
})

const overviewModuleCards = computed(() => {
  const goals = healthGoalItems.value
  const doctorCount = goals.filter((item) => goalNeedsDoctor(item)).length
  const baselineCount = goals.filter((item) => goalStatusLabel(item) === '待补充基线').length
  const goalNames = goals
    .slice(0, 3)
    .map((item) => item.goalName || item.goalCategory || item.metric)
    .filter(Boolean)
  const goalStatus = !goals.length
    ? '未配置'
    : doctorCount
      ? `${doctorCount} 项待医生确认`
      : baselineCount
        ? `${baselineCount} 项待补充基线`
        : '进行中'
  const ex = summarizeExerciseStats(props.data?.exercise?.weeklyPlan as any)
  const typeNames = [...new Set(exercisePrograms.value.map((item) => item.type))].slice(0, 3)
  const durations = exercisePrograms.value
    .map((item) => item.durationMin)
    .filter((n): n is number => n != null && n > 0)
  const durationText = durations.length
    ? durations.length === 1
      ? `${durations[0]} 分钟`
      : `${Math.min(...durations)}–${Math.max(...durations)} 分钟`
    : '未设置'
  const dietDaily = previewEnergy.value?.energyKcal
    ? `约 ${previewEnergy.value.energyKcal} 千卡`
    : calorieTips.value
      ? overviewPlain(calorieTips.value)
      : '未设置'
  const tasks = props.data?.execution?.tasks || []
  const horizon = props.data?.execution?.horizonDays
  return [
    {
      key: 'healthGoals',
      title: '健康目标',
      status: goalStatus,
      summary: goalNames.length ? goalNames.join('、') : '尚未配置健康目标',
      facts: [
        { k: '数量', v: goals.length ? `${goals.length} 项` : '未配置' },
        { k: '状态', v: goalStatus },
      ],
    },
    {
      key: 'exercise',
      title: '运动方案',
      status: typeNames.length ? '已配置' : '未配置',
      summary: typeNames.length
        ? `${typeNames.join('、')} · ${ex ? `每周约 ${ex.sessions} 次` : durationText}`
        : '尚未配置运动安排',
      facts: [
        { k: '类型', v: typeNames.length ? typeNames.join('、') : '未配置' },
        { k: '频率', v: ex ? `每周约 ${ex.sessions} 次` : exercisePrograms.value.length ? `${exercisePrograms.value.reduce((sum, item) => sum + item.sessions, 0)} 次/周` : '未设置' },
      ],
    },
    {
      key: 'diet',
      title: '饮食方案',
      status: dietPrinciples.value.length || previewEnergy.value?.energyKcal ? '已配置' : '未配置',
      summary: dietDaily !== '未设置' ? `每日 ${dietDaily}` : dietPrinciples.value.length ? `${dietPrinciples.value.length} 条饮食原则` : '尚未填写饮食要点',
      facts: [
        { k: '原则', v: dietPrinciples.value.length ? `${dietPrinciples.value.length} 条` : '未填写' },
        { k: '每日', v: dietDaily },
      ],
    },
    {
      key: 'execution',
      title: '执行计划',
      status: tasks.length ? '已配置' : '未配置',
      summary: tasks.length
        ? `${horizon && horizon > 0 ? `${horizon} 天 · ` : ''}${tasks.length} 项任务`
        : '尚未配置执行任务',
      facts: [
        { k: '周期', v: horizon && horizon > 0 ? `${horizon} 天` : '未设置' },
        { k: '任务', v: tasks.length ? `${tasks.length} 项` : '暂无' },
      ],
    },
  ]
})

const pendingItems = computed(() => {
  const rows: Array<{ key: string; text: string; section: string }> = []
  healthGoalItems.value.forEach((item, index) => {
    const name = item.goalName || item.goalCategory || item.metric || '目标'
    const status = goalStatusLabel(item)
    if (status === '进行中') return
    rows.push({
      key: `goal-${item.goalId || index}`,
      text: `${name}：${status}`,
      section: 'healthGoals',
    })
  })
  for (const section of props.conflictSections || []) {
    const label = SECTION_LABELS[section] || section
    rows.push({
      key: `conflict-${section}`,
      text: `${label}有指南冲突，到右侧核对`,
      section,
    })
  }
  const allergens = props.data?.diet?.allergensAvoid || []
  if (allergens.length) {
    const names = allergens
      .map((item) => item.label || item.code)
      .filter(Boolean)
      .slice(0, 4)
    rows.push({
      key: 'allergy',
      text: names.length ? `饮食需避开 ${names.join('、')}` : '饮食需避开患者过敏原',
      section: 'diet',
    })
  }
  return rows.slice(0, 6)
})

const overviewKeyStats = computed(() => {
  const goals = healthGoalItems.value.length
  const tasks = props.data?.execution?.tasks?.length || 0
  const programs = exercisePrograms.value.length
  const interventions = tasks + programs
  const configured = overviewModuleCards.value.filter((c) => c.status !== '未配置').length
  const progressPct = Math.round((configured / 4) * 100)
  const pending = pendingItems.value.length
  return [
    {
      k: '健康目标',
      v: String(goals),
      unit: '项',
      hint: pending ? `待核对 ${pending}` : '',
      tone: pending ? 'warn' : 'ok',
      icon: 'goal',
    },
    { k: '干预措施', v: String(interventions), unit: '项', hint: '', tone: 'ok', icon: 'intervention' },
    {
      k: '执行周期',
      v: overviewCycleLabel.value === '—' ? '未设' : String(props.data?.execution?.horizonDays || healthGoalsHorizon.value || '—').replace(/\s*天$/, ''),
      unit: overviewCycleLabel.value === '—' ? '' : '天',
      hint: '',
      tone: 'ok',
      icon: 'cycle',
    },
    {
      k: '完成进度',
      v: String(progressPct),
      unit: '%',
      hint: '',
      tone: 'ok',
      icon: 'progress',
      progress: progressPct,
    },
  ]
})

const overviewThemeTitle = computed(() => String(props.data?.title || '').trim() || '健康管理方案')
const overviewThemeLead = computed(() => {
  const goal = overviewPlain(String(props.data?.goalSummary || ''))
  if (goal) return goal.length > 96 ? `${goal.slice(0, 96)}…` : goal
  const summary = overviewPlain(String(props.data?.summary || ''))
  if (summary) return summary.length > 96 ? `${summary.slice(0, 96)}…` : summary
  return '围绕患者当前风险与目标，统筹健康目标、运动、饮食与执行计划。'
})

const keyGoalRows = computed(() => {
  return healthGoalItems.value.slice(0, 3).map((item, index) => {
    const name = String(item.goalName || item.goalCategory || item.metric || `目标 ${index + 1}`).trim()
    const status = goalStatusLabel(item)
    const unit = String(item.metricSpec?.unit || item.unit || '').trim()
    const baseline = item.metricSpec?.baselineValue ?? item.baseline
    const target = item.metricSpec?.targetValue ?? item.target
    const from =
      baseline != null
        ? `${baseline}${unit ? ` ${unit}` : ''}`
        : formatGoalBaseline(item).replace(/^基线\s*/, '') || '—'
    let to = '—'
    if (target != null) to = `${target}${unit ? ` ${unit}` : ''}`
    else {
      const formatted = formatGoalTarget(item)
      if (formatted && !formatted.includes('待') && !formatted.includes('缺基线') && formatted !== '暂无数值靶') {
        to = formatted.replace(/^目标\s*/, '')
      }
    }
    const horizon =
      healthGoalsHorizon.value ||
      (props.data?.execution?.horizonDays ? `${props.data.execution.horizonDays} 天` : '')
    return {
      key: item.goalId || `kg-${index}`,
      name,
      status,
      pending: status !== '进行中',
      from,
      to,
      horizon: horizon || '—',
    }
  })
})

const revisionNotes = computed(() => {
  const hits = (props.aiHighlightSections || [])
    .map((section) => SECTION_LABELS[section])
    .filter(Boolean)
  if (hits.length) return hits.map((label) => `AI 已更新${label}，请核对后再发布`)
  if (props.editable) return ['正在手动修改这份草稿，保存或发布前都可以继续改']
  return ['这份草稿还没有新的修订标记']
})

const executionFacts = computed(() => {
  const tasks = props.data?.execution?.tasks || []
  const horizon = props.data?.execution?.horizonDays
  const freq = new Map<string, number>()
  for (const task of tasks) {
    const label = formatCarePlanFrequency(task.frequency) || '未标频率'
    freq.set(label, (freq.get(label) || 0) + 1)
  }
  return [
    { k: '周期', v: horizon && horizon > 0 ? `${horizon} 天` : '未设置' },
    { k: '任务', v: tasks.length ? `${tasks.length} 项` : '暂无' },
    {
      k: '频率',
      v: freq.size ? [...freq.entries()].map(([label, count]) => `${label} ${count} 项`).join('，') : '未设置',
    },
  ]
})

const goalDrawerOpen = ref(false)
const goalDrawerIndex = ref<number | null>(null)
const goalDraft = ref({ goalName: '', baseline: '', target: '', evidence: '' })

const exerciseDrawerOpen = ref(false)
const exerciseDraft = ref({
  matchType: '',
  matchIntensity: '',
  matchDuration: null as number | null,
  type: 'WALKING',
  intensity: 'MODERATE',
  durationMin: 30,
  note: '',
  sessions: 3,
  isNew: false,
})

function requestEdit(section: string) {
  emit('requestEdit', section)
}

function openGoalDrawer(index: number | null) {
  goalDrawerIndex.value = index
  if (index == null) {
    goalDraft.value = { goalName: '', baseline: '', target: '', evidence: '' }
  } else {
    const item = healthGoalItems.value[index]
    const baseline = item?.metricSpec?.baselineValue ?? item?.baseline
    const target = item?.metricSpec?.targetValue ?? item?.target
    goalDraft.value = {
      goalName: item?.goalName || item?.goalCategory || item?.metric || '',
      baseline: baseline == null ? '' : String(baseline),
      target: target == null ? '' : String(target),
      evidence: item?.evidence || '',
    }
  }
  goalDrawerOpen.value = true
}

function saveGoalDraft() {
  emit('patch', {
    field: 'goalUpsert',
    index: goalDrawerIndex.value,
    goalName: goalDraft.value.goalName.trim(),
    baseline: goalDraft.value.baseline.trim(),
    target: goalDraft.value.target.trim(),
    evidence: goalDraft.value.evidence.trim(),
  })
  goalDrawerOpen.value = false
}

async function removeGoal(index: number) {
  const item = healthGoalItems.value[index]
  const name = item?.goalName || item?.goalCategory || item?.metric || '这项目标'
  try {
    await ElMessageBox.confirm(`删除后，「${name}」会从当前草稿移除。`, '删除健康目标', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      confirmButtonClass: 'el-button--danger',
    })
  } catch {
    return
  }
  emit('patch', { field: 'goalRemove', index })
}

function moveGoal(index: number, direction: -1 | 1) {
  emit('patch', { field: 'goalMove', index, direction })
}

async function markGoalDoctor(index: number, pending: boolean) {
  const item = healthGoalItems.value[index]
  const name = item?.goalName || item?.goalCategory || item?.metric || '这项目标'
  const title = pending ? '标为待医生确认' : '取消待医生确认'
  const body = pending
    ? `「${name}」的靶值会单独等待医生确认，和普通编辑分开。发布时未确认的靶值不展示给患者。`
    : `「${name}」将不再标记为待医生确认。`
  try {
    await ElMessageBox.confirm(body, title, {
      type: 'warning',
      confirmButtonText: pending ? '标为待确认' : '取消标记',
      cancelButtonText: '返回',
    })
  } catch {
    return
  }
  emit('patch', { field: 'goalDoctor', index, pending })
}

function openExerciseDrawer(program?: (typeof exercisePrograms.value)[number]) {
  if (!program) {
    exerciseDraft.value = {
      matchType: '',
      matchIntensity: '',
      matchDuration: null,
      type: 'WALKING',
      intensity: 'MODERATE',
      durationMin: 30,
      note: '',
      sessions: 3,
      isNew: true,
    }
  } else {
    exerciseDraft.value = {
      matchType: program.typeCode,
      matchIntensity: program.intensityCode,
      matchDuration: program.durationMin,
      type: program.typeCode || 'WALKING',
      intensity: program.intensityCode || 'MODERATE',
      durationMin: program.durationMin || 30,
      note: program.notes[0] || '',
      sessions: program.sessions,
      isNew: false,
    }
  }
  exerciseDrawerOpen.value = true
}

function saveExerciseDraft() {
  const draft = exerciseDraft.value
  const durationMin = Number(draft.durationMin) || 30
  const note = draft.note.trim()
  const sessions = Math.min(7, Math.max(1, Number(draft.sessions) || 1))
  if (draft.isNew) {
    emit('patch', {
      field: 'weekProgramAdd',
      type: draft.type,
      intensity: draft.intensity,
      durationMin,
      note,
      sessions,
    })
  } else {
    emit('patch', {
      field: 'weekProgram',
      matchType: draft.matchType,
      matchIntensity: draft.matchIntensity,
      matchDuration: draft.matchDuration,
      type: draft.type,
      intensity: draft.intensity,
      durationMin,
      note,
      sessions,
    })
  }
  exerciseDrawerOpen.value = false
}

async function removeExerciseProgram(program: (typeof exercisePrograms.value)[number]) {
  try {
    await ElMessageBox.confirm(
      `删除后，每周 ${program.sessions} 次「${program.type}」会从当前草稿移除。`,
      '删除运动项目',
      {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        confirmButtonClass: 'el-button--danger',
      },
    )
  } catch {
    return
  }
  emit('patch', {
    field: 'weekProgramRemove',
    matchType: program.typeCode,
    matchIntensity: program.intensityCode,
    matchDuration: program.durationMin,
  })
}

function openSection(name: string) {
  activeSections.value = [name]
  emit('section-change', name)
}

function scrollToSection(name: string) {
  const root = previewScrollEl.value
  if (!root) return
  const el =
    (root.querySelector(`#preview-sec-${name}`) as HTMLElement | null) ||
    (root.querySelector(`.sec-item-${name}`) as HTMLElement | null)
  if (!el) return
  const rootRect = root.getBoundingClientRect()
  const elRect = el.getBoundingClientRect()
  const top = root.scrollTop + (elRect.top - rootRect.top) - 12
  root.scrollTo({ top: Math.max(0, top), behavior: 'smooth' })
}

/** Tab / 程序切换：手风琴只开一个；stacked Tab 模式不滚页内折叠头 */
async function selectSection(name: string, opts?: { pulse?: boolean }) {
  openSection(name)
  await nextTick()
  if (props.stacked) {
    if (previewScrollEl.value) previewScrollEl.value.scrollTop = 0
    return
  }
  window.setTimeout(() => scrollToSection(name), 120)
  void opts
}

/** 点击折叠头：强制手风琴（一次只开一个），并禁止全部收起 */
function onCollapseChange(val: string | number | Array<string | number>) {
  const list = (Array.isArray(val) ? val : [val]).map((v) => String(v ?? '')).filter(Boolean)
  if (list.length === 0) {
    openSection(activeSection.value || DEFAULT_SECTION)
    return
  }
  openSection(list[list.length - 1])
}

function ensureStackedOpen() {
  if (!props.stacked) return
  // Tab 模式：只开当前/默认一个面板，不要一次展开全部
  if (!activeSections.value.length) openSection(DEFAULT_SECTION)
}

function resetToSummary() {
  openSection(DEFAULT_SECTION)
  nextTick(() => {
    if (previewScrollEl.value) previewScrollEl.value.scrollTop = 0
  })
}

function checkinStatusLabel(status?: string) {
  if (status === 'DONE') return '已完成'
  if (status === 'SKIPPED') return '已跳过'
  if (status === 'MISSED') return '未打卡'
  return status || '-'
}

function taskCategoryDisplay(row: {
  category?: string
  code?: string
  taskCode?: string
  relatedRef?: string
  metricRef?: string
  title?: string
}) {
  return resolveCarePlanTaskCategoryDisplay(row)
}

function taskTargetRequirement(row: {
  category?: string
  code?: string
  taskCode?: string
  relatedRef?: string
  metricRef?: string
  title?: string
  targetMl?: number | null
  durationMin?: number | null
}) {
  return formatCarePlanTaskTargetRequirement(row)
}

function checkinStatusTagType(status?: string): 'success' | 'info' | 'warning' | 'danger' {
  if (status === 'DONE') return 'success'
  if (status === 'SKIPPED') return 'info'
  if (status === 'MISSED') return 'danger'
  return 'warning'
}

const isAiSource = computed(() => isAiGeneratedCarePlanSource(props.data?.source))

function formatDateTime(iso?: string) {
  if (!iso) return '-'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

watch(
  () => props.resetKey,
  () => {
    if (props.stacked) ensureStackedOpen()
    else resetToSummary()
  },
  { immediate: true },
)

watch(
  () => props.stacked,
  (v) => {
    if (v) ensureStackedOpen()
  },
  { immediate: true },
)

watch(
  () => props.data,
  (d) => {
    if (!d) return
    if (props.stacked) ensureStackedOpen()
    else if (!activeSections.value.length) openSection(DEFAULT_SECTION)
    nextTick(() => {
      if (previewScrollEl.value) previewScrollEl.value.scrollTop = 0
    })
  },
  { immediate: true },
)

defineExpose({
  selectSection,
  activeSection,
})
</script>

<template>
  <div
    v-if="data"
    class="preview-shell"
    :class="{ fill: fillHeight, stacked, 'external-nav': stacked && externalNav }"
  >
        <nav v-if="!stacked" class="preview-nav" aria-label="方案章节导航">
          <button
            v-for="item in anchorItems"
            :key="item.key"
            type="button"
            class="preview-nav-btn"
            :class="{ active: activeSection === item.key }"
            @click="selectSection(item.key)"
          >
            {{ item.label }}
          </button>
        </nav>
        <nav v-else-if="!externalNav" class="preview-tabs" aria-label="方案模块切换">
          <button
            v-for="item in stackedTabItems"
            :key="item.key"
            type="button"
            class="preview-tab"
            :class="{
              active: activeSection === item.key,
              'has-conflict': tabHasConflict(item.key),
            }"
            @click="selectSection(item.key)"
          >
            {{ item.label }}
            <em
              v-if="tabHasConflict(item.key)"
              class="preview-tab-dot preview-tab-dot--warn"
              title="存在需核对的指南冲突"
              aria-hidden="true"
            />
            <em
              v-else-if="isAiHighlighted(item.key)"
              class="preview-tab-dot"
              aria-hidden="true"
            />
          </button>
        </nav>
        <p v-if="stacked && !externalNav" class="workspace-mode">
          <strong>{{ editable ? '手动编辑' : '浏览草稿' }}</strong>
          <span v-if="editable">添加、修改和删除都写入这份草稿，底部统一保存或发布。</span>
          <span v-else-if="aiHighlightSections?.length">AI 已写入高亮模块。核对后，再保存或发布这份草稿。</span>
          <span v-else>查看方案。右侧 AI 修订要应用后才改这份草稿；底部「手动编辑」打开各模块的修改入口。</span>
        </p>

        <div ref="previewScrollEl" class="preview-scroll">
      <div class="preview-canvas">
      <div v-if="!stacked || activeSection === 'summary'" class="summary-header">
        <h3 v-if="!editable" class="plan-title">{{ data.title || '管理方案' }}</h3>
        <AutosizeTextarea
          v-else
          class="plan-title-edit"
          :model-value="data.title || ''"
          :min-height="40"
          :rows="1"
          placeholder="方案标题"
          @update:model-value="patchField('title', $event)"
        />
        <div class="plan-meta">
          <span v-if="displayVersion" class="meta-item">
            <el-icon><Collection /></el-icon>
            当前版本 {{ displayVersion.toUpperCase() }}
          </span>
          <span v-if="stacked" class="meta-item">状态 {{ overviewStatusLabel }}</span>
          <span v-if="stacked && overviewCycleLabel !== '—'" class="meta-item">
            <el-icon><Calendar /></el-icon>
            周期 {{ overviewCycleLabel }}
          </span>
          <span v-if="data.publishedAt" class="meta-item">
            <el-icon><Clock /></el-icon>
            {{ formatDateTime(data.publishedAt) }}
          </span>
        </div>
        <p v-if="!editable && data.goalSummary" class="goal-summary">{{ data.goalSummary }}</p>
        <AutosizeTextarea
          v-else-if="editable"
          class="goal-summary-edit"
          :model-value="data.goalSummary || ''"
          :min-height="72"
          placeholder="方案摘要（一句话说明阶段重点）"
          @update:model-value="patchField('goalSummary', $event)"
        />
        <details
          v-if="showStaffRationale && (data.rationaleOverview || editable)"
          class="staff-rationale-details"
          :open="editable || undefined"
        >
          <summary class="staff-rationale-summary">
            <span class="rationale-label">生成依据</span>
            <span class="staff-rationale-hint">仅健管师可见 · 不展示给患者</span>
          </summary>
          <p v-if="!editable" class="rationale-line rationale-line--staff">
            {{ data.rationaleOverview }}
          </p>
          <AutosizeTextarea
            v-else
            class="rationale-edit"
            :model-value="data.rationaleOverview || ''"
            :min-height="96"
            placeholder="整份方案的生成依据（仅健管师可见）"
            @update:model-value="patchField('rationaleOverview', $event)"
          />
        </details>
      </div>

      <CarePlanAiDisclaimer
        v-if="isAiSource && !stacked"
        :pending="data.status === 'DRAFT'"
        class="ai-disclaimer-block"
      />

      <el-collapse
        v-model="activeSections"
        class="plan-sections"
        :class="{ 'plan-sections--stacked': stacked, 'plan-sections--tabbed': stacked }"
        @change="onCollapseChange"
      >
        <el-collapse-item
          v-show="!stacked || activeSection === 'summary'"
          :name="DEFAULT_SECTION"
          class="sec-item-summary"
          :class="{ 'sec-ai-updated': isAiHighlighted('summary') }"
        >
          <template #title>
            <div class="section-head section-head--summary">
              <span class="section-icon"><el-icon><Document /></el-icon></span>
              <span class="section-name">{{ stacked ? '方案总览' : '方案总结' }}</span>
              <span v-if="isAiHighlighted('summary')" class="sec-ai-badge">AI 已更新</span>
            </div>
          </template>
          <div id="preview-sec-summary" class="section-body">
            <template v-if="stacked">
              <div class="overview-banner" aria-label="方案主题">
                <div class="overview-banner__main">
                  <span class="overview-banner__icon" aria-hidden="true">
                    <el-icon :size="28"><Aim /></el-icon>
                  </span>
                  <div class="overview-banner__copy">
                    <h3 class="overview-banner__title">{{ overviewThemeTitle }}</h3>
                    <p class="overview-banner__lead">{{ overviewThemeLead }}</p>
                  </div>
                </div>
                <div class="overview-banner__art" aria-hidden="true">
                  <svg viewBox="0 0 180 120" xmlns="http://www.w3.org/2000/svg">
                    <defs>
                      <linearGradient id="ovBannerG" x1="0" y1="0" x2="1" y2="1">
                        <stop offset="0%" stop-color="#91caff" stop-opacity="0.9"/>
                        <stop offset="100%" stop-color="#1677ff" stop-opacity="0.35"/>
                      </linearGradient>
                    </defs>
                    <ellipse cx="118" cy="62" rx="52" ry="40" fill="url(#ovBannerG)"/>
                    <path d="M48 68h18l8-18 10 36 10-24 8 12h30" fill="none" stroke="#1677FF" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round"/>
                    <path d="M112 42c0-10 8-18 18-18s18 8 18 18c0 16-18 30-18 30s-18-14-18-30z" fill="#1677FF" opacity="0.22"/>
                    <path d="M112 42c0-10 8-18 18-18s18 8 18 18c0 16-18 30-18 30s-18-14-18-30z" fill="none" stroke="#1677FF" stroke-width="2"/>
                    <circle cx="148" cy="28" r="10" fill="#fff" opacity="0.7"/>
                    <path d="M143 28h10M148 23v10" stroke="#1677FF" stroke-width="2" stroke-linecap="round"/>
                  </svg>
                </div>
              </div>

              <div class="overview-stats" aria-label="关键管理信息">
                <div
                  v-for="stat in overviewKeyStats"
                  :key="stat.k"
                  class="overview-stat"
                  :data-icon="stat.icon"
                >
                  <div class="overview-stat__icon" aria-hidden="true">
                    <el-icon v-if="stat.icon === 'goal'" :size="18"><Aim /></el-icon>
                    <el-icon v-else-if="stat.icon === 'intervention'" :size="18"><Collection /></el-icon>
                    <el-icon v-else-if="stat.icon === 'cycle'" :size="18"><Calendar /></el-icon>
                    <el-icon v-else :size="18"><CircleCheck /></el-icon>
                  </div>
                  <div class="overview-stat__body">
                    <div class="overview-stat__label-row">
                      <span class="overview-stat__label">{{ stat.k }}</span>
                      <span v-if="stat.hint" class="overview-stat__hint" :data-tone="stat.tone">{{ stat.hint }}</span>
                    </div>
                    <div class="overview-stat__value-row">
                      <strong class="overview-stat__value">{{ stat.v }}</strong>
                      <span v-if="stat.unit" class="overview-stat__unit">{{ stat.unit }}</span>
                    </div>
                    <div v-if="stat.progress != null" class="overview-stat__bar" aria-hidden="true">
                      <i :style="{ width: `${stat.progress}%` }" />
                    </div>
                  </div>
                </div>
              </div>

              <div class="overview-mod-nav" aria-label="方案模块导航">
                <span class="overview-mod-nav__label">方案模块导航</span>
                <div class="overview-mod-nav__list" role="tablist">
                  <button
                    v-for="item in stackedTabItems"
                    :key="item.key"
                    type="button"
                    role="tab"
                    class="overview-mod-nav__btn"
                    :class="{ active: activeSection === item.key }"
                    :aria-selected="activeSection === item.key"
                    @click="selectSection(item.key)"
                  >
                    {{ item.label }}
                  </button>
                </div>
              </div>

              <article class="overview-card">
                <header class="overview-card__head">
                  <div class="overview-card__title-wrap">
                    <span class="overview-card__doc-icon" aria-hidden="true">
                      <el-icon :size="16"><Document /></el-icon>
                    </span>
                    <h4 class="overview-card__title">方案总览</h4>
                    <span class="overview-card__status">已生成</span>
                  </div>
                  <button type="button" class="overview-card__ai" @click="requestEdit('__ai__')">
                    AI 修订
                  </button>
                </header>
                <div class="overview-card__body">
                  <h3 class="overview-card__plan-name">{{ overviewThemeTitle }}</h3>
                  <p v-if="data.goalSummary || data.summary" class="overview-card__summary">
                    {{ data.goalSummary || data.summary }}
                  </p>
                  <p v-else class="overview-card__summary is-muted">暂无方案摘要</p>

                  <section v-if="phaseFocusItems.length" class="overview-focus">
                    <h5 class="overview-focus__title">本阶段管理重点</h5>
                    <div class="overview-focus-row">
                      <div v-for="item in phaseFocusItems" :key="item.key" class="overview-focus-chip">
                        <span class="overview-focus-chip__tag">{{ item.title }}</span>
                        <span class="overview-focus-chip__text">{{ item.brief }}</span>
                      </div>
                    </div>
                  </section>
                  <p v-else class="section-lead muted">暂无健康目标可提炼为阶段重点</p>

                  <section v-if="keyGoalRows.length" class="overview-key-goals">
                    <h5 class="overview-key-goals__title">关键目标</h5>
                    <div
                      v-for="row in keyGoalRows"
                      :key="row.key"
                      class="overview-key-goal"
                    >
                      <div class="overview-key-goal__left">
                        <span class="overview-key-goal__name">{{ row.name }}</span>
                        <span
                          v-if="row.pending"
                          class="overview-key-goal__badge"
                        >{{ row.status === '待医生确认' ? '待核对' : row.status }}</span>
                      </div>
                      <div class="overview-key-goal__values">
                        <strong>{{ row.from }}</strong>
                        <span class="overview-key-goal__arrow" aria-hidden="true">→</span>
                        <strong>{{ row.to }}</strong>
                      </div>
                      <div class="overview-key-goal__meta">
                        <span class="overview-key-goal__meta-label">评估周期</span>
                        <span>{{ row.horizon }}</span>
                      </div>
                    </div>
                  </section>

                  <details v-if="editable" class="overview-summary-edit">
                    <summary>详细方案总结（可选）</summary>
                    <AutosizeTextarea
                      :model-value="data?.summary || ''"
                      :min-height="96"
                      :rows="3"
                      placeholder="补充详细方案总结（可选，勿与上方摘要重复）"
                      @update:model-value="patchField('summary', $event)"
                    />
                  </details>

                  <p v-if="revisionNotes.length" class="overview-card__rev-note">
                    {{ revisionNotes[0] }}
                  </p>
                </div>
              </article>
            </template>
            <template v-else>
              <h4 class="workspace-block-title">方案总结</h4>
              <p v-if="!editable && data?.summary" class="section-lead">{{ data.summary }}</p>
              <p v-else-if="!editable" class="section-lead muted">（未填写）</p>
              <AutosizeTextarea
                v-else
                :model-value="data?.summary || ''"
                :min-height="120"
                :rows="4"
                placeholder="方案总结"
                @update:model-value="patchField('summary', $event)"
              />
            </template>
          </div>
        </el-collapse-item>

        <el-collapse-item
          v-show="!stacked || activeSection === 'healthGoals'"
          id="health-goals-section"
          name="healthGoals"
          class="sec-item-goals"
          :class="{ 'sec-ai-updated': isAiHighlighted('healthGoals') }"
        >
          <template #title>
            <div class="section-head section-head--goals">
              <span class="section-icon"><el-icon><Aim /></el-icon></span>
              <span class="section-name">健康目标</span>
              <span v-if="isAiHighlighted('healthGoals')" class="sec-ai-badge">AI 已更新</span>
            </div>
          </template>
          <div id="preview-sec-healthGoals" class="section-body">
            <div v-if="stacked" class="workspace-toolbar">
              <p class="workspace-toolbar__meta">
                已配置 {{ healthGoalItems.length }} 项
                <template v-if="healthGoalsHorizon"> · 周期 {{ healthGoalsHorizon }}</template>
              </p>
              <button v-if="editable" type="button" class="workspace-text-btn" @click="openGoalDrawer(null)">
                添加目标
              </button>
            </div>
            <p v-else-if="healthGoalsHorizon" class="section-lead goals-horizon">
              管理周期：{{ healthGoalsHorizon }}
            </p>
            <div v-if="hasHealthGoals" class="goals-list">
              <article
                v-for="(item, idx) in healthGoalItems"
                :key="item.goalId || `${item.goalCategory || item.metric || 'g'}-${idx}`"
                class="goal-card"
                :class="`goal-card--${priorityTone(item.displayPriority)}`"
              >
                <header class="goal-card__head">
                  <span
                    class="goal-priority"
                    :class="`goal-priority--${priorityTone(item.displayPriority)}`"
                  >
                    {{ priorityLabel(item.displayPriority) }}
                  </span>
                  <h4 class="goal-card__title">
                    {{ item.goalName || item.goalCategory || item.metric || '未命名目标' }}
                  </h4>
                  <span
                    v-if="item.pendingDoctorConfirm || item.uiStatus === 'PENDING_DOCTOR'"
                    class="goal-badge goal-badge--warn"
                  >
                    待医生确认
                  </span>
                  <span
                    v-else-if="String(item.valueStatus || '').toUpperCase() === 'NEEDS_DATA'"
                    class="goal-badge"
                  >
                    缺基线
                  </span>
                </header>
                <p class="goal-card__target">{{ formatGoalTarget(item) }}</p>
                <p v-if="formatGoalBaseline(item)" class="goal-card__meta">
                  {{ formatGoalBaseline(item) }}
                </p>
                <p v-if="item.evidence" class="goal-card__evidence">依据：{{ item.evidence }}</p>
                <div
                  v-if="linkedTaskLabels(item.linkedTaskCodes).length"
                  class="goal-card__tasks"
                >
                  <span class="goal-card__tasks-label">关联任务</span>
                  <span
                    v-for="(label, ti) in linkedTaskLabels(item.linkedTaskCodes)"
                    :key="`${item.goalId || 'g'}-t-${ti}`"
                    class="goal-task-pill"
                  >
                    {{ label }}
                  </span>
                </div>
                <p
                  v-if="stacked"
                  class="goal-card__status"
                  :data-tone="goalStatusLabel(item) === '进行中' ? 'ok' : 'warn'"
                >
                  {{ goalStatusLabel(item) }}
                </p>
                <div v-if="stacked && editable" class="goal-card__actions">
                  <button type="button" class="workspace-text-btn" @click="openGoalDrawer(idx)">编辑</button>
                  <button
                    type="button"
                    class="workspace-text-btn"
                    :disabled="idx === 0"
                    @click="moveGoal(idx, -1)"
                  >
                    上移
                  </button>
                  <button
                    type="button"
                    class="workspace-text-btn"
                    :disabled="idx === healthGoalItems.length - 1"
                    @click="moveGoal(idx, 1)"
                  >
                    下移
                  </button>
                  <button
                    type="button"
                    class="workspace-text-btn"
                    @click="markGoalDoctor(idx, !goalNeedsDoctor(item))"
                  >
                    {{ goalNeedsDoctor(item) ? '取消待确认' : '待医生确认' }}
                  </button>
                  <button type="button" class="workspace-text-btn workspace-text-btn--danger" @click="removeGoal(idx)">
                    删除
                  </button>
                </div>
              </article>
            </div>
            <p v-else class="section-lead muted">暂无结构化健康目标（生成后会出现在这里）</p>
          </div>
        </el-collapse-item>

        <el-collapse-item
          v-show="!stacked || activeSection === 'exercise'"
          id="exercise-section"
          name="exercise"
          class="sec-item-exercise"
          :class="{ 'sec-ai-updated': isAiHighlighted('exercise') }"
        >
          <template #title>
            <div class="section-head section-head--exercise">
              <span class="section-icon"><el-icon><Basketball /></el-icon></span>
              <span class="section-name">运动方案</span>
              <span v-if="isAiHighlighted('exercise')" class="sec-ai-badge">AI 已更新</span>
            </div>
          </template>
          <div id="preview-sec-exercise" class="section-body">
            <p v-if="!editable" class="section-lead">{{ data.exercise?.goal || '（未填写）' }}</p>
            <AutosizeTextarea
              v-else
              :model-value="data.exercise?.goal || ''"
              :min-height="72"
              placeholder="运动目标"
              @update:model-value="patchField('exerciseGoal', $event)"
            />
            <p v-if="!editable && data.exercise?.rationale" class="rationale-line">
              <span class="rationale-label">依据</span>{{ data.exercise.rationale }}
            </p>
            <div v-else-if="editable" class="rationale-line rationale-line--edit">
              <span class="rationale-label">依据</span>
              <AutosizeTextarea
                class="rationale-edit"
                :model-value="data.exercise?.rationale || ''"
                :min-height="72"
                placeholder="运动方案生成依据"
                @update:model-value="patchField('exerciseRationale', $event)"
              />
            </div>
            <GuidelineRefTags :refs="refsOf(data.exercise)" />
            <div
              v-if="!editable && data.exercise?.contraindications?.length"
              class="info-block info-block--danger"
            >
              <div class="info-block-title">{{ stacked ? '适用限制' : '禁忌' }}</div>
              <ul class="info-list">
                <li v-for="(item, i) in data.exercise.contraindications" :key="'c-' + i">{{ item }}</li>
              </ul>
            </div>
            <div v-else-if="editable" class="info-block info-block--danger">
              <div class="info-block-title">{{ stacked ? '适用限制' : '禁忌' }}</div>
              <AutosizeTextarea
                :model-value="contraindicationsText"
                :min-height="72"
                placeholder="每行一条禁忌"
                @update:model-value="patchField('exerciseContraindicationsText', $event)"
              />
            </div>
            <div
              v-if="!editable && data.exercise?.precautions?.length"
              class="info-block info-block--caution"
            >
              <div class="info-block-title">注意事项</div>
              <ul class="info-list">
                <li v-for="(item, i) in data.exercise.precautions" :key="'p-' + i">{{ item }}</li>
              </ul>
            </div>
            <div v-else-if="editable" class="info-block info-block--caution">
              <div class="info-block-title">注意事项</div>
              <AutosizeTextarea
                :model-value="precautionsText"
                :min-height="72"
                placeholder="每行一条注意事项"
                @update:model-value="patchField('exercisePrecautionsText', $event)"
              />
            </div>
            <p v-if="!editable && data.exercise?.reviewHint" class="section-hint">
              <el-icon><InfoFilled /></el-icon>
              {{ data.exercise.reviewHint }}
            </p>
            <div v-else-if="editable" class="section-hint section-hint--edit">
              <el-icon><InfoFilled /></el-icon>
              <AutosizeTextarea
                :model-value="data.exercise?.reviewHint || ''"
                :min-height="40"
                :rows="1"
                placeholder="复评提示"
                @update:model-value="patchField('exerciseReviewHint', $event)"
              />
            </div>
            <div v-if="stacked" class="workspace-toolbar">
              <p class="workspace-toolbar__meta">{{ exercisePrograms.length }} 个运动项目</p>
              <button v-if="editable" type="button" class="workspace-text-btn" @click="openExerciseDrawer()">
                添加运动
              </button>
            </div>
            <ul v-if="stacked && exercisePrograms.length" class="program-list">
              <li v-for="program in exercisePrograms" :key="program.key" class="program-row">
                <div class="program-row__main">
                  <strong>{{ program.type }}</strong>
                  <span>
                    每周 {{ program.sessions }} 次
                    <template v-if="program.durationMin"> · 每次 {{ program.durationMin }} 分钟</template>
                    · {{ program.intensity }}
                  </span>
                  <p v-if="program.notes.length">注意事项：{{ program.notes.join('；') }}</p>
                </div>
                <div v-if="editable" class="program-row__actions">
                  <button type="button" class="workspace-text-btn" @click="openExerciseDrawer(program)">编辑</button>
                  <button type="button" class="workspace-text-btn workspace-text-btn--danger" @click="removeExerciseProgram(program)">
                    删除
                  </button>
                </div>
              </li>
            </ul>
            <div v-if="weeklyPlanTable.length" class="week-plan">
              <div class="info-block-title">{{ stacked ? '按日安排' : '一周运动计划' }}</div>
              <el-table
                :data="weeklyPlanTable"
                size="small"
                class="task-table week-plan-table week-plan-table--exercise"
                :header-cell-style="{
                  background: '#f8fafc',
                  color: '#334155',
                  fontWeight: '700',
                  borderBottom: '1px solid #e2e8f0',
                }"
                :row-style="{}"
              >
                <el-table-column prop="day" label="星期" width="64" />
                <el-table-column prop="type" label="类型" min-width="96" />
                <el-table-column label="强度" width="64">
                  <template #default="{ row }">
                    <span
                      v-if="row.intensity && row.intensity !== '—'"
                      class="intensity-badge"
                      :data-level="intensityBadgeLevel(row.intensityCode)"
                    >
                      {{ row.intensity }}
                    </span>
                    <span v-else>—</span>
                  </template>
                </el-table-column>
                <el-table-column prop="duration" label="时长" width="88" />
                <el-table-column label="备注" min-width="160">
                  <template #default="{ row }">
                    <span v-if="!editable">{{ row.note }}</span>
                    <AutosizeTextarea
                      v-else
                      class="table-cell-edit"
                      :model-value="row.note === '—' ? '' : row.note"
                      :min-height="36"
                      :rows="1"
                      placeholder="备注"
                      @update:model-value="
                        emit('patch', {
                          field: 'weekItemNote',
                          day: row.dayCode,
                          index: row.itemIndex,
                          value: $event,
                        })
                      "
                    />
                  </template>
                </el-table-column>
              </el-table>
            </div>
          </div>
        </el-collapse-item>

        <el-collapse-item
          v-show="!stacked || activeSection === 'diet'"
          id="diet-section"
          name="diet"
          class="sec-item-diet"
          :class="{ 'sec-ai-updated': isAiHighlighted('diet') }"
        >
          <template #title>
            <div class="section-head section-head--diet">
              <span class="section-icon"><el-icon><Dish /></el-icon></span>
              <span class="section-name">饮食方案</span>
              <span v-if="isAiHighlighted('diet')" class="sec-ai-badge">AI 已更新</span>
            </div>
          </template>
          <div id="preview-sec-diet" class="section-body">
            <p v-if="!editable && dietRationaleClean" class="rationale-line">
              <span class="rationale-label">依据</span>{{ dietRationaleClean }}
            </p>
            <div v-else-if="editable" class="rationale-line rationale-line--edit">
              <span class="rationale-label">依据</span>
              <AutosizeTextarea
                class="rationale-edit"
                :model-value="dietRationaleClean"
                :min-height="72"
                placeholder="饮食方案生成依据"
                @update:model-value="patchField('dietRationale', $event)"
              />
            </div>
            <GuidelineRefTags :refs="refsOf(data.diet)" />
            <p v-if="stacked && data.diet?.allergensAvoid?.length" class="diet-allergy-note">
              患者过敏已联动：
              {{ data.diet.allergensAvoid.map((item) => item.label || item.code).filter(Boolean).join('、') }}。
              修改建议和发布校验都会避开这些食物。
            </p>
            <h4 v-if="stacked && (previewEnergy || calorieTips)" class="workspace-block-title">每日摄入建议</h4>
            <div v-if="previewEnergy" class="energy-card">
              <div class="energy-main">
                <div class="energy-value">
                  <strong>{{ previewEnergy.energyKcal }}</strong>
                  <span>千卡 / 日</span>
                </div>
                <div class="energy-goal">{{ energyGoalText(previewEnergy) }}</div>
              </div>
              <div class="energy-macros">
                <div v-for="m in energyMacros" :key="m.key" class="macro" :class="'macro--' + m.key">
                  <div class="macro-head">
                    <span>{{ m.label }}</span>
                    <em>{{ m.pct }}%</em>
                  </div>
                  <div class="macro-grams">{{ m.grams ?? '-' }}<small>g</small></div>
                  <div class="macro-bar"><i :style="{ width: Math.min(m.pct, 100) + '%' }" /></div>
                </div>
              </div>
              <p v-if="calorieTips" class="energy-tips">{{ calorieTips }}</p>
            </div>
            <p v-else-if="calorieTips" class="section-hint">{{ calorieTips }}</p>

            <div v-if="showDietDualGrid" class="diet-dual-grid">
              <div
                v-if="editable || dietPrinciples.length"
                class="info-block info-block--diet"
              >
                <div class="info-block-title">饮食原则</div>
                <ol v-if="!editable && dietPrinciples.length" class="info-list">
                  <li v-for="(p, i) in dietPrinciples" :key="'pr-' + i">{{ p }}</li>
                </ol>
                <AutosizeTextarea
                  v-else-if="editable"
                  :model-value="dietPrinciplesText"
                  :min-height="96"
                  placeholder="每行一条饮食原则"
                  @update:model-value="patchField('dietPrinciplesText', $event)"
                />
                <p v-else class="section-lead muted">（未填写）</p>
              </div>
              <div
                v-if="editable || dietNotes.length"
                class="info-block info-block--tip"
              >
                <div class="info-block-title">{{ stacked ? '特殊注意事项' : '执行与忌口提醒' }}</div>
                <ul v-if="!editable && dietNotes.length" class="info-list">
                  <li v-for="(n, i) in dietNotes" :key="'n-' + i">{{ n }}</li>
                </ul>
                <AutosizeTextarea
                  v-else-if="editable"
                  :model-value="data.diet?.notes || ''"
                  :min-height="96"
                  placeholder="执行与忌口提醒（可用分号分隔）"
                  @update:model-value="patchField('dietNotes', $event)"
                />
                <p v-else class="section-lead muted">（未填写）</p>
              </div>
            </div>
            <p v-else-if="!previewEnergy" class="section-lead muted">（未填写）</p>

            <div v-if="data.diet?.recommended?.length" class="tag-group">
              <span class="tag-group-label">推荐食物</span>
              <el-tag
                v-for="(item, i) in data.diet.recommended"
                :key="'r-' + i"
                size="small"
                type="success"
                effect="light"
                round
              >
                {{ item.label || item.code }}
              </el-tag>
            </div>
            <div v-if="data.diet?.limited?.length" class="tag-group">
              <span class="tag-group-label">限制食物</span>
              <el-tag
                v-for="(item, i) in data.diet.limited"
                :key="'l-' + i"
                size="small"
                type="warning"
                effect="light"
                round
              >
                {{ item.label || item.code }}
              </el-tag>
            </div>
            <div v-if="data.diet?.allergensAvoid?.length" class="tag-group">
              <span class="tag-group-label">过敏回避</span>
              <el-tag
                v-for="(item, i) in data.diet.allergensAvoid"
                :key="'a-' + i"
                size="small"
                type="danger"
                effect="light"
                round
              >
                {{ item.label || item.code }}
              </el-tag>
            </div>
            <div v-if="data.diet?.intolerances?.length" class="tag-group">
              <span class="tag-group-label">不耐受</span>
              <el-tag
                v-for="(item, i) in data.diet.intolerances"
                :key="'t-' + i"
                size="small"
                type="warning"
                effect="plain"
                round
              >
                {{ item.label || item.code }}
              </el-tag>
            </div>

            <div v-if="stacked && dietSwapLines.length" class="diet-swap-block">
              <h4 class="workspace-block-title">替代方案</h4>
              <ul class="info-list">
                <li v-for="(line, index) in dietSwapLines" :key="'swap-' + index">{{ line }}</li>
              </ul>
            </div>
            <div v-if="sampleWeekTable.length || editable" class="week-plan">
              <button
                type="button"
                class="week-plan-toggle"
                :aria-expanded="sampleWeekExpanded"
                @click="sampleWeekExpanded = !sampleWeekExpanded"
              >
                <span class="info-block-title">一周饮食示例</span>
                <span class="week-plan-toggle-meta">
                  <span v-if="editable" class="week-plan-edit-hint">点击餐次可改</span>
                  {{ sampleWeekExpanded ? '收起' : '展开' }}
                  <el-icon
                    class="week-plan-toggle-icon"
                    :class="{ 'is-collapsed': !sampleWeekExpanded }"
                    :size="14"
                  >
                    <ArrowDown />
                  </el-icon>
                </span>
              </button>
              <el-table
                v-show="sampleWeekExpanded"
                :data="sampleWeekTable"
                size="small"
                class="task-table week-plan-table week-plan-table--diet"
                :class="{ 'is-editable': editable }"
              >
                <el-table-column prop="day" label="星期" width="56" />
                <el-table-column
                  v-for="slot in SAMPLE_MEAL_LABELS"
                  :key="slot.key"
                  :label="slot.label"
                  :min-width="slot.key === 'snacks' ? 120 : 140"
                >
                  <template #default="{ row }">
                    <button
                      v-if="editable"
                      type="button"
                      class="preview-meal-cell preview-meal-cell--editable"
                      :title="mealTextOf(row, slot.key) ? `点击修改${slot.label}` : `点击添加${slot.label}`"
                      @click="onEditSampleMeal(row.dayCode, slot.key)"
                    >
                      <CarePlanMealStruct
                        v-if="mealTextOf(row, slot.key)"
                        :text="mealTextOf(row, slot.key)"
                        :snackish="slot.key === 'snacks'"
                      />
                      <span v-else class="preview-meal-empty">点击添加</span>
                      <div v-if="mealSwapOf(row, slot.key)" class="swap-hint">
                        可替换：{{ mealSwapOf(row, slot.key) }}
                      </div>
                    </button>
                    <div v-else class="preview-meal-cell">
                      <CarePlanMealStruct
                        v-if="mealTextOf(row, slot.key)"
                        :text="mealTextOf(row, slot.key)"
                        :snackish="slot.key === 'snacks'"
                      />
                      <div v-if="mealSwapOf(row, slot.key)" class="swap-hint">
                        可替换：{{ mealSwapOf(row, slot.key) }}
                      </div>
                    </div>
                  </template>
                </el-table-column>
              </el-table>
            </div>
          </div>
        </el-collapse-item>

        <el-collapse-item
          v-show="!stacked || activeSection === 'execution'"
          id="execution-section"
          name="execution"
          class="sec-item-execution"
          :class="{ 'sec-ai-updated': isAiHighlighted('execution') }"
        >
          <template #title>
            <div class="section-head section-head--execution">
              <span class="section-icon"><el-icon><Calendar /></el-icon></span>
              <span class="section-name">执行计划</span>
              <span v-if="isAiHighlighted('execution')" class="sec-ai-badge">AI 已更新</span>
              <span v-else-if="data.execution?.horizonDays" class="section-badge">
                {{ data.execution.horizonDays }} 天
              </span>
            </div>
          </template>
          <div id="preview-sec-execution" class="section-body">
            <div v-if="stacked" class="workspace-toolbar">
              <dl class="exec-facts">
                <div v-for="fact in executionFacts" :key="fact.k">
                  <dt>{{ fact.k }}</dt>
                  <dd>{{ fact.v }}</dd>
                </div>
              </dl>
              <button
                v-if="editable"
                type="button"
                class="workspace-text-btn"
                @click="emit('patch', { field: 'taskAdd' })"
              >
                添加任务
              </button>
            </div>
            <p v-if="!editable && data.execution?.rationale" class="rationale-line">
              <span class="rationale-label">依据</span>{{ data.execution.rationale }}
            </p>
            <div v-else-if="editable" class="rationale-line rationale-line--edit">
              <span class="rationale-label">依据</span>
              <AutosizeTextarea
                class="rationale-edit"
                :model-value="data.execution?.rationale || ''"
                :min-height="72"
                placeholder="执行计划生成依据"
                @update:model-value="patchField('executionRationale', $event)"
              />
            </div>
            <GuidelineRefTags :refs="refsOf(data.execution)" />
            <el-table
              v-if="data.execution?.tasks?.length"
              :data="data.execution.tasks"
              size="small"
              stripe
              class="task-table"
            >
              <el-table-column label="任务" min-width="260">
                <template #default="{ row, $index }">
                  <div class="task-cell">
                    <span v-if="!editable" class="task-cell-title">{{ row.title }}</span>
                    <AutosizeTextarea
                      v-else
                      class="table-cell-edit"
                      :model-value="row.title || ''"
                      :min-height="36"
                      :rows="1"
                      placeholder="任务标题"
                      @update:model-value="
                        emit('patch', { field: 'taskTitle', index: $index, value: $event })
                      "
                    />
                    <p
                      v-if="!editable && row.rationale"
                      class="task-cell-rationale"
                      :title="row.rationale"
                    >
                      {{ row.rationale }}
                    </p>
                    <AutosizeTextarea
                      v-else-if="editable"
                      class="table-cell-edit table-cell-edit--rationale"
                      :model-value="row.rationale || ''"
                      :min-height="44"
                      :rows="2"
                      placeholder="填写任务依据（仅健管师可见）"
                      @update:model-value="
                        emit('patch', { field: 'taskRationale', index: $index, value: $event })
                      "
                    />
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="类别" width="96">
                <template #default="{ row }">
                  <span
                    class="task-cat-pill"
                    :class="`task-cat-pill--${taskCategoryDisplay(row).tone}`"
                  >
                    {{ taskCategoryDisplay(row).label }}
                  </span>
                </template>
              </el-table-column>
              <el-table-column label="目标要求" min-width="110">
                <template #default="{ row }">{{ taskTargetRequirement(row) }}</template>
              </el-table-column>
              <el-table-column label="频率" width="120">
                <template #default="{ row, $index }">
                  <el-select
                    v-if="editable"
                    :model-value="row.frequency || ''"
                    size="small"
                    @update:model-value="
                      emit('patch', { field: 'taskFrequency', index: $index, value: String($event || '') })
                    "
                  >
                    <el-option
                      v-for="option in CARE_PLAN_FREQUENCY_OPTIONS"
                      :key="option.value"
                      :label="option.label"
                      :value="option.value"
                    />
                  </el-select>
                  <span v-else>{{ formatCarePlanFrequency(row.frequency) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="时段" width="100">
                <template #default="{ row }">{{ formatCarePlanTimeSlot(row.timeSlot) }}</template>
              </el-table-column>
              <el-table-column v-if="editable" label="" width="52" align="center" fixed="right">
                <template #default="{ $index }">
                  <button
                    type="button"
                    class="task-row-del"
                    title="删除任务"
                    aria-label="删除任务"
                    @click="emit('patch', { field: 'taskRemove', index: $index })"
                  >
                    <svg viewBox="0 0 24 24" width="14" height="14" aria-hidden="true">
                      <path
                        fill="currentColor"
                        d="M9 3h6l1 2h4v2H4V5h4l1-2zm1 6h2v9h-2V9zm4 0h2v9h-2V9zM7 9h2v9H7V9zm-1 12h12a1 1 0 0 0 1-1V7H5v13a1 1 0 0 0 1 1z"
                      />
                    </svg>
                  </button>
                </template>
              </el-table-column>
            </el-table>
            <p v-else class="section-lead muted">（暂无任务）</p>
          </div>
        </el-collapse-item>

        <el-collapse-item
          v-if="showCheckinsSection"
          v-show="!stacked || activeSection === 'checkins'"
          name="checkins"
          class="sec-item-checkins"
        >
          <template #title>
            <div class="section-head section-head--checkins">
              <span class="section-icon"><el-icon><CircleCheck /></el-icon></span>
              <span class="section-name">患者打卡</span>
              <span v-if="data.checkins?.length" class="section-badge">
                {{ data.checkins.length }} 条
              </span>
            </div>
          </template>
          <div id="preview-sec-checkins" v-loading="data.checkinsLoading" class="section-body">
            <el-table
              v-if="data.checkins?.length"
              :data="data.checkins"
              size="small"
              stripe
              class="task-table"
            >
              <el-table-column prop="checkinDate" label="日期" width="120" />
              <el-table-column prop="taskTitle" label="任务" min-width="140" show-overflow-tooltip />
              <el-table-column label="类别" width="88">
                <template #default="{ row }">
                  {{ formatCarePlanTaskCategory(row.taskCategory) }}
                </template>
              </el-table-column>
              <el-table-column label="时段" width="88">
                <template #default="{ row }">{{ formatCarePlanTimeSlot(row.timeSlot) }}</template>
              </el-table-column>
              <el-table-column label="状态" width="96">
                <template #default="{ row }">
                  <el-tag size="small" :type="checkinStatusTagType(row.status)">
                    {{ checkinStatusLabel(row.status) }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="note" label="备注" min-width="100" show-overflow-tooltip />
            </el-table>
            <p v-else-if="!data.checkinsLoading" class="section-lead muted">该版本暂无打卡记录</p>
          </div>
        </el-collapse-item>
      </el-collapse>
      </div>
        </div>
    <el-drawer
      v-model="goalDrawerOpen"
      :title="goalDrawerIndex == null ? '添加目标' : '编辑目标'"
      size="400px"
      append-to-body
    >
      <el-form label-position="top">
        <el-form-item label="目标名称">
          <el-input v-model="goalDraft.goalName" maxlength="40" placeholder="例如：体重" />
        </el-form-item>
        <el-form-item label="基线值">
          <el-input v-model="goalDraft.baseline" placeholder="没有基线就留空" />
        </el-form-item>
        <el-form-item label="目标值">
          <el-input v-model="goalDraft.target" placeholder="单一数值靶；范围目标写在备注" />
        </el-form-item>
        <el-form-item label="依据和备注">
          <el-input v-model="goalDraft.evidence" type="textarea" :rows="4" />
        </el-form-item>
      </el-form>
      <p class="drawer-note">医生确认单独操作，不在这个抽屉里修改。</p>
      <template #footer>
        <el-button @click="goalDrawerOpen = false">取消</el-button>
        <el-button type="primary" @click="saveGoalDraft">写入草稿</el-button>
      </template>
    </el-drawer>
    <el-drawer v-model="exerciseDrawerOpen" :title="exerciseDraft.isNew ? '添加运动' : '编辑运动'" size="400px" append-to-body>
      <el-form label-position="top">
        <el-form-item label="运动类型">
          <el-select v-model="exerciseDraft.type" filterable>
            <el-option
              v-for="option in CARE_PLAN_EXERCISE_TYPE_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="每周次数">
          <el-input-number v-model="exerciseDraft.sessions" :min="1" :max="7" :step="1" />
        </el-form-item>
        <el-form-item label="单次时长（分钟）">
          <el-input-number v-model="exerciseDraft.durationMin" :min="5" :max="180" :step="5" />
        </el-form-item>
        <el-form-item label="运动强度">
          <el-select v-model="exerciseDraft.intensity">
            <el-option
              v-for="option in CARE_PLAN_INTENSITY_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="注意事项">
          <el-input v-model="exerciseDraft.note" type="textarea" :rows="3" />
        </el-form-item>
      </el-form>
      <p class="drawer-note">每周次数会排进周一至周日的前几天。适用限制在运动方案里统一修改。</p>
      <template #footer>
        <el-button @click="exerciseDrawerOpen = false">取消</el-button>
        <el-button type="primary" @click="saveExerciseDraft">写入草稿</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.preview-shell {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-height: 0;
  max-height: min(68vh, 720px);
  /* 必须裁剪：否则 flex 子项按内容撑开，内部 overflow:auto 永远不出现滚动条 */
  overflow: hidden;
}

.preview-shell.stacked {
  max-height: none;
  height: auto;
  overflow: visible;
}

.preview-shell.stacked .preview-scroll {
  overflow: visible;
  height: auto;
  flex: none;
  padding-right: 0;
  scrollbar-gutter: auto;
}

.preview-shell.stacked .summary-header {
  display: none;
}

.plan-sections--stacked :deep(.el-collapse-item) {
  margin-bottom: 16px;
  border: 1px solid #c6e2ff;
  border-radius: 12px;
  background: #fff;
  overflow: hidden;
}

.plan-sections--stacked :deep(.el-collapse-item__header) {
  height: auto;
  min-height: 48px;
  padding: 12px 16px;
  background: #f8fafc;
  border-bottom: 0;
  line-height: 1.4;
}

.plan-sections--stacked :deep(.el-collapse-item__wrap) {
  background: #fff;
  border-bottom: 0;
}

.plan-sections--stacked :deep(.el-collapse-item__content) {
  padding: 4px 16px 16px;
}

.plan-sections--stacked .section-body {
  padding-left: 0;
  padding-right: 0;
}

.plan-sections--stacked .info-block {
  margin-left: 0;
  margin-right: 0;
}

.plan-sections--stacked :deep(.el-collapse-item__arrow) {
  display: none;
}

/* Tab 模式：隐藏折叠头，只保留当前 Tab 内容 */
.plan-sections--tabbed :deep(.el-collapse-item__header) {
  display: none;
}
.plan-sections--tabbed :deep(.el-collapse-item) {
  margin-bottom: 0;
}

.preview-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin: 0 0 12px;
  padding: 4px;
  border-radius: 10px;
  background: #f2f3f5;
  border: none;
}
.preview-tab {
  position: relative;
  height: 34px;
  padding: 0 14px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #4e5969;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition:
    background-color 0.15s ease,
    color 0.15s ease,
    box-shadow 0.15s ease;
}
.preview-tab:hover {
  color: #1d2129;
  background: rgba(255, 255, 255, 0.55);
}
.preview-tab.active {
  color: #1677ff;
  font-weight: 700;
  background: #fff;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}
.preview-tab-dot {
  position: absolute;
  top: 7px;
  right: 7px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #3b82f6;
}
.preview-tab-dot--warn {
  background: #f77234;
  box-shadow: 0 0 0 2px rgba(247, 114, 52, 0.18);
}

.overview-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  min-height: 120px;
  margin: 0 0 14px;
  padding: 18px 22px;
  border-radius: 12px;
  background: linear-gradient(135deg, #e8f3ff 0%, #f0f7ff 55%, #e6f4ff 100%);
  border: 1px solid #c6e2ff;
  overflow: hidden;
}
.overview-banner__main {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  min-width: 0;
  flex: 1 1 auto;
}
.overview-banner__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  border-radius: 14px;
  background: rgba(22, 119, 255, 0.12);
  color: #1677ff;
  flex-shrink: 0;
}
.overview-banner__title {
  margin: 0 0 6px;
  font-size: 20px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.3;
}
.overview-banner__lead {
  margin: 0;
  font-size: 13px;
  line-height: 1.55;
  color: #64748b;
  max-width: 520px;
}
.overview-banner__art {
  flex: 0 0 160px;
  width: 160px;
  height: 96px;
  opacity: 0.95;
}
.overview-banner__art svg {
  width: 100%;
  height: 100%;
  display: block;
}

.overview-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin: 0 0 16px;
}
.overview-stat {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 14px 14px 12px;
  border-radius: 12px;
  border: 1px solid #c6e2ff;
  background: #fff;
  text-align: left;
  box-shadow: 0 1px 2px rgba(22, 119, 255, 0.04);
}
.overview-stat__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  background: #e8f3ff;
  color: #1677ff;
  flex-shrink: 0;
}
.overview-stat__body {
  min-width: 0;
  flex: 1 1 auto;
}
.overview-stat__label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 4px;
}
.overview-stat__label {
  font-size: 12px;
  color: #64748b;
  font-weight: 500;
}
.overview-stat__hint {
  font-size: 11px;
  font-weight: 600;
  color: #d46b08;
  background: #fff7e6;
  border-radius: 999px;
  padding: 1px 6px;
  white-space: nowrap;
}
.overview-stat__value-row {
  display: flex;
  align-items: baseline;
  gap: 4px;
}
.overview-stat__value {
  font-size: 24px;
  font-weight: 750;
  color: #0f172a;
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
}
.overview-stat__unit {
  font-size: 12px;
  color: #94a3b8;
  font-weight: 600;
}
.overview-stat__bar {
  margin-top: 8px;
  height: 6px;
  border-radius: 999px;
  background: #e8f3ff;
  overflow: hidden;
}
.overview-stat__bar > i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #69b1ff, #1677ff);
}

.overview-mod-nav {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0 0 14px;
  flex-wrap: wrap;
}
.overview-mod-nav__label {
  font-size: 13px;
  font-weight: 650;
  color: #334155;
  white-space: nowrap;
}
.overview-mod-nav__list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}
.overview-mod-nav__btn {
  height: 32px;
  padding: 0 14px;
  border-radius: 999px;
  border: 1px solid #91caff;
  background: #fff;
  color: #1677ff;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.overview-mod-nav__btn:hover {
  background: #e8f3ff;
}
.overview-mod-nav__btn.active {
  background: #1677ff;
  border-color: #1677ff;
  color: #fff;
}

.overview-card {
  margin: 0 0 8px;
  border-radius: 12px;
  border: 1px solid #c6e2ff;
  background: #fff;
  overflow: hidden;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.overview-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  border-bottom: 1px solid #e8f3ff;
  background: #fafcff;
}
.overview-card__title-wrap {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.overview-card__doc-icon {
  display: inline-flex;
  color: #1677ff;
}
.overview-card__title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: #0f172a;
}
.overview-card__status {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  background: #f6ffed;
  color: #389e0d;
  font-size: 12px;
  font-weight: 650;
}
.overview-card__ai {
  height: 30px;
  padding: 0 12px;
  border-radius: 8px;
  border: 1px solid #91caff;
  background: #fff;
  color: #1677ff;
  font-size: 12px;
  font-weight: 650;
  cursor: pointer;
}
.overview-card__ai:hover {
  background: #e8f3ff;
}
.overview-card__body {
  padding: 16px 18px 18px;
}
.overview-card__plan-name {
  margin: 0 0 8px;
  font-size: 18px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.35;
}
.overview-card__summary {
  margin: 0 0 16px;
  font-size: 13px;
  line-height: 1.65;
  color: #475569;
}
.overview-card__summary.is-muted {
  color: #94a3b8;
}
.overview-card__rev-note {
  margin: 14px 0 0;
  font-size: 12px;
  color: #64748b;
  line-height: 1.5;
}

.overview-focus {
  margin: 0 0 16px;
  padding: 12px 14px;
  border-radius: 10px;
  background: #e8f3ff;
  border: 1px solid #c6e2ff;
}
.overview-focus__title {
  margin: 0 0 10px;
  font-size: 13px;
  font-weight: 700;
  color: #1d39c4;
}
.overview-focus-row {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 16px;
}
.overview-focus-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  max-width: 100%;
}
.overview-focus-chip__tag {
  flex-shrink: 0;
  height: 24px;
  padding: 0 10px;
  border-radius: 999px;
  background: #1677ff;
  color: #fff;
  font-size: 12px;
  font-weight: 650;
  line-height: 24px;
}
.overview-focus-chip__text {
  font-size: 13px;
  color: #334155;
  line-height: 1.4;
}

.overview-key-goals {
  margin: 0;
}
.overview-key-goals__title {
  margin: 0 0 10px;
  font-size: 13px;
  font-weight: 700;
  color: #0f172a;
}
.overview-key-goal {
  display: grid;
  grid-template-columns: minmax(120px, 1.1fr) minmax(160px, 1.4fr) auto;
  gap: 12px 16px;
  align-items: center;
  padding: 14px 16px;
  margin-bottom: 10px;
  border-radius: 12px;
  border: 1px solid #c6e2ff;
  background: #fafcff;
}
.overview-key-goal:last-child {
  margin-bottom: 0;
}
.overview-key-goal__left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.overview-key-goal__name {
  font-size: 14px;
  font-weight: 650;
  color: #0f172a;
}
.overview-key-goal__badge {
  flex-shrink: 0;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  background: #fff7e6;
  color: #d46b08;
  font-size: 11px;
  font-weight: 650;
  line-height: 22px;
}
.overview-key-goal__values {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-size: 22px;
  font-weight: 750;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.overview-key-goal__arrow {
  color: #94a3b8;
  font-size: 16px;
  font-weight: 600;
}
.overview-key-goal__meta {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  font-size: 13px;
  color: #334155;
  white-space: nowrap;
}
.overview-key-goal__meta-label {
  font-size: 11px;
  color: #94a3b8;
}

.plan-sections--tabbed .sec-item-summary {
  border: 0 !important;
  background: transparent !important;
  margin-bottom: 0 !important;
}
.plan-sections--tabbed .sec-item-summary :deep(.el-collapse-item__content) {
  padding: 0 !important;
}

.overview-extra {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 20px 28px;
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px solid #e2e8f0;
}
.overview-extra-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.overview-extra-list li + li {
  margin-top: 8px;
}
.overview-extra-list--static {
  color: #334155;
  font-size: 13px;
  line-height: 1.55;
}
.workspace-mode {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: baseline;
  margin: 0 0 12px;
  color: #475569;
  font-size: 13px;
  line-height: 1.5;
}
.workspace-mode strong {
  color: #0f172a;
  font-weight: 700;
}
.workspace-block-title {
  margin: 0 0 8px;
  color: #0f172a;
  font-size: 14px;
  font-weight: 700;
}
.workspace-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.workspace-toolbar__meta {
  margin: 0;
  color: #475569;
  font-size: 13px;
}
.exec-facts {
  grid-template-columns: repeat(3, minmax(0, 1fr));
  flex: 1;
}
.goal-card__status {
  margin: 8px 0 0;
  font-size: 12px;
  font-weight: 700;
}
.goal-card__status[data-tone='ok'] {
  color: #166534;
}
.goal-card__status[data-tone='warn'] {
  color: #9a3412;
}
.exec-facts div {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.goal-card__actions,
.program-row__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 8px;
}
.program-list {
  margin: 0 0 14px;
  padding: 0;
  list-style: none;
}
.program-row {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 0;
  border-top: 1px solid #e2e8f0;
}
.program-row__main {
  min-width: 0;
}
.program-row__main strong {
  display: block;
  color: #0f172a;
  font-size: 14px;
}
.program-row__main span,
.program-row__main p {
  margin: 2px 0 0;
  color: #334155;
  font-size: 13px;
  line-height: 1.5;
}
.diet-allergy-note,
.drawer-note {
  margin: 0 0 12px;
  color: #9a3412;
  font-size: 13px;
  line-height: 1.55;
}
.diet-swap-block {
  margin: 12px 0;
}
@media (max-width: 800px) {
  .overview-extra,
  .exec-facts {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 1100px) {
  .overview-mod-row {
    grid-template-columns: 1fr;
  }
}

.preview-nav {
  flex: 0 0 auto;
  z-index: 2;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 2px 0 8px;
  background: #fff;
}

.preview-nav-btn {
  height: 28px;
  padding: 0 12px;
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  background: #f8fafc;
  color: #64748b;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}

.preview-nav-btn:hover {
  border-color: #cbd5e1;
  color: #334155;
  background: #f1f5f9;
}

.preview-nav-btn.active {
  border-color: #93c5fd;
  background: #eff6ff;
  color: #1d4ed8;
}

.preview-scroll {
  flex: 1 1 0;
  min-height: 0;
  height: 100%;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding-right: 4px;
  padding-bottom: 84px;
  /* 避免系统把滚动条叠到内容里不易察觉 */
  scrollbar-gutter: stable;
}

.preview-canvas {
  width: 100%;
}

.ai-source-tag {
  border: none;
  background: linear-gradient(135deg, #7c3aed 0%, #6366f1 100%);
}

/* 标题区贴白底，不再套大卡片边框 */
.summary-header {
  width: 100%;
  padding: 4px 2px 16px;
  margin-bottom: 8px;
}

.plan-title {
  margin: 0 0 10px;
  font-size: 18px;
  font-weight: 600;
  line-height: 1.4;
  color: var(--admin-text, #111827);
}

.plan-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  margin-bottom: 10px;
}

.meta-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  color: var(--admin-text-secondary, #6b7280);
}

.goal-summary {
  margin: 0;
  padding-top: 10px;
  border-top: 1px dashed var(--admin-border, #e5e7eb);
  font-size: 14px;
  line-height: 1.75;
  color: var(--admin-text-secondary, #4b5563);
  white-space: pre-wrap;
}

.staff-rationale-details {
  margin-top: 10px;
}

.staff-rationale-summary {
  cursor: pointer;
  list-style: none;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--admin-text-secondary, #6b7280);
  user-select: none;
}

.staff-rationale-summary::-webkit-details-marker {
  display: none;
}

.staff-rationale-hint {
  font-size: 12px;
  color: #94a3b8;
}

.rationale-line {
  margin: 12px 0 0;
  padding: 12px 14px;
  border-radius: 8px;
  border: 1px solid #e8edf4;
  background: #f8fafc;
  font-size: 14px;
  line-height: 1.65;
  color: #475569;
}

.rationale-line--staff {
  margin-top: 8px;
}

.rationale-line--edit {
  display: grid;
  gap: 6px;
}
:deep(.hx-autosize-textarea.rationale-edit) {
  background: #f8fbff;
}
:deep(.hx-autosize-textarea.goal-summary-edit) {
  margin-top: 8px;
}
:deep(.hx-autosize-textarea.plan-title-edit) {
  font-size: 1.35rem;
  font-weight: 700;
  line-height: 1.35;
  padding: 6px 10px;
}
.section-hint--edit {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}
.section-hint--edit :deep(.hx-autosize-textarea) {
  flex: 1;
  min-width: 0;
}
:deep(.hx-autosize-textarea.table-cell-edit) {
  padding: 6px 8px;
  font-size: 13px;
  line-height: 1.45;
  min-height: 36px;
}
:deep(.hx-autosize-textarea.table-cell-edit--rationale) {
  margin-top: 4px;
  padding: 6px 8px;
  border-color: transparent;
  background: #f8fafc;
  color: #64748b;
  font-size: 12px;
  line-height: 1.55;
}
:deep(.hx-autosize-textarea.table-cell-edit--rationale:hover) {
  border-color: #e2e8f0;
}
:deep(.hx-autosize-textarea.table-cell-edit--rationale:focus) {
  border-color: #93c5fd;
  background: #fff;
  color: #334155;
  box-shadow: 0 0 0 2px rgba(59, 130, 246, 0.12);
}
.task-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 2px 0;
  min-width: 0;
}
.task-cell-title {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.45;
  color: var(--admin-text, #111827);
}
.task-cell-rationale {
  margin: 2px 0 0;
  font-size: 12px;
  line-height: 1.55;
  color: #64748b;
  white-space: pre-wrap;
  word-break: break-word;
}
.task-row-del {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  margin: 0;
  padding: 0;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: #94a3b8;
  cursor: pointer;
  transition:
    color 0.15s ease,
    background 0.15s ease;
}
.task-row-del:hover,
.task-row-del:focus-visible {
  color: #be123c;
  background: #ffe4e6;
  outline: none;
}
.rationale-label {
  display: inline-flex;
  align-items: center;
  height: 20px;
  margin-right: 8px;
  padding: 0 7px;
  border-radius: 4px;
  background: #e2e8f0;
  color: #475569;
  font-size: 12px;
  font-weight: 700;
  vertical-align: 1px;
}

.ai-disclaimer-block {
  margin-bottom: 14px;
}

.plan-sections {
  border: none;
}

.plan-sections :deep(.el-collapse-item) {
  margin-bottom: 10px;
  border: 1px solid var(--admin-border, #e5e7eb);
  border-radius: 10px;
  overflow: hidden;
}

.plan-sections :deep(.el-collapse-item__header) {
  height: auto;
  min-height: 48px;
  padding: 0 14px;
  border: none;
  background: #fafbfc;
  line-height: 1.4;
  cursor: pointer;
  transition: background-color 0.15s ease;
}

.plan-sections :deep(.el-collapse-item__header:hover) {
  background: #f8fafc;
}

.plan-sections :deep(.el-collapse-item__wrap) {
  border: none;
}

.plan-sections :deep(.el-collapse-item__content) {
  padding: 0;
}

.sec-ai-updated {
  background: rgba(240, 253, 244, 0.55);
  border-radius: 12px;
  transition: background 0.35s ease;
}

.sec-ai-updated :deep(.el-collapse-item__header),
.sec-ai-updated :deep(.el-collapse-item__wrap) {
  background: transparent;
}

.sec-ai-badge {
  margin-left: 6px;
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  color: #15803d;
  background: #dcfce7;
  border: 1px solid #bbf7d0;
}

.section-head {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  font-weight: 600;
  font-size: 14px;
}

.section-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  flex-shrink: 0;
}

.section-head--summary .section-icon {
  background: #ede9fe;
  color: #7c3aed;
}

.section-head--goals .section-icon {
  background: #ffedd5;
  color: #c2410c;
}

.section-head--exercise .section-icon {
  background: #e0f2fe;
  color: #0284c7;
}

.goals-horizon {
  color: var(--admin-text-secondary, #6b7280);
}

.goals-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.goal-card {
  border: 1px solid var(--admin-border, #e5e7eb);
  border-radius: 10px;
  padding: 12px 14px;
  background: #fff;
}

.goal-card--core {
  border-color: #fdba74;
  background: #fffbeb;
}

.goal-card--mon {
  border-color: #bae6fd;
  background: #f0f9ff;
}

.goal-card__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.goal-card__title {
  margin: 0;
  flex: 1;
  min-width: 120px;
  font-size: 15px;
  font-weight: 600;
  color: var(--admin-text, #111827);
}

.goal-priority {
  display: inline-flex;
  align-items: center;
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  background: #f3f4f6;
  color: #4b5563;
}

.goal-priority--core {
  background: #ffedd5;
  color: #c2410c;
}

.goal-priority--mon {
  background: #e0f2fe;
  color: #0369a1;
}

.goal-badge {
  font-size: 12px;
  padding: 1px 8px;
  border-radius: 999px;
  background: #f3f4f6;
  color: #6b7280;
}

.goal-badge--warn {
  background: #fff7ed;
  color: #c2410c;
  border: 1px solid #fed7aa;
}

.goal-card__target {
  margin: 0;
  font-size: 14px;
  line-height: 1.6;
  color: var(--admin-text, #374151);
}

.goal-card__meta,
.goal-card__evidence {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.55;
  color: var(--admin-text-secondary, #6b7280);
}

.goal-card__tasks {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
}

.goal-card__tasks-label {
  font-size: 12px;
  color: #86909c;
  margin-right: 2px;
}

.goal-task-pill {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.45;
  color: #1d4ed8;
  background: #e8f3ff;
  border: 1px solid #c6e2ff;
}

.diet-dual-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
  margin-top: 12px;
  align-items: stretch;
}

.diet-dual-grid > .info-block {
  margin-top: 0;
  min-width: 0;
  height: 100%;
}

@media (max-width: 900px) {
  .diet-dual-grid {
    grid-template-columns: 1fr;
  }
}

.task-cat-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 650;
  line-height: 1.4;
  background: #f2f3f5;
  color: #4e5969;
}

.task-cat-pill--bp {
  background: #fff1f0;
  color: #cf1322;
}

.task-cat-pill--glucose {
  background: #fff7e6;
  color: #d46b08;
}

.task-cat-pill--weight {
  background: #f9f0ff;
  color: #722ed1;
}

.task-cat-pill--exercise {
  background: #e6f4ff;
  color: #1677ff;
}

.task-cat-pill--diet {
  background: #f6ffed;
  color: #389e0d;
}

.task-cat-pill--water {
  background: #e6fffb;
  color: #08979c;
}

.task-cat-pill--med {
  background: #fff0f6;
  color: #c41d7f;
}

.task-cat-pill--sleep {
  background: #f0f5ff;
  color: #2f54eb;
}

.task-cat-pill--mood {
  background: #fffbe6;
  color: #ad6800;
}

.section-head--diet .section-icon {
  background: #dcfce7;
  color: #16a34a;
}

.section-head--execution .section-icon {
  background: #ede9fe;
  color: #7c3aed;
}

.section-head--checkins .section-icon {
  background: var(--brand-50);
  color: var(--brand-600);
}

.section-name {
  flex: 1;
}

.section-badge {
  margin-right: 8px;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  background: #ede9fe;
  color: #6d28d9;
}

.section-body {
  padding: 14px 16px 18px;
}

.section-lead {
  margin: 0 0 12px;
  font-size: 14px;
  line-height: 1.75;
  white-space: pre-wrap;
  color: var(--admin-text, #374151);
}

.section-lead.muted {
  color: var(--admin-text-secondary, #9ca3af);
}

.section-hint {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin: 12px 0 0;
  padding: 10px 12px;
  border-radius: 8px;
  background: #f0f9ff;
  font-size: 13px;
  line-height: 1.6;
  color: #0369a1;
}

.section-note {
  margin: 10px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--admin-text-secondary, #6b7280);
}

.info-block {
  margin: 12px 0 0;
  width: 100%;
  box-sizing: border-box;
  padding: 10px 12px;
  border-radius: 8px;
  background: #f9fafb;
  border: 1px solid #e2e8f0;
}

.info-block--danger {
  background: #fef2f2;
  border-color: #fecaca;
}

.info-block--danger .info-block-title {
  color: #991b1b;
}

.info-block--caution {
  background: #fefce8;
  border-color: #fde68a;
}

.info-block--caution .info-block-title {
  color: #a16207;
}

.info-block--tip {
  background: #eff6ff;
  border-color: #bfdbfe;
}

.info-block--tip .info-block-title {
  color: #1d4ed8;
}

.info-block--warn {
  background: #fff7ed;
  border-left-color: #f97316;
}

.info-block-title {
  margin-bottom: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--admin-text-secondary, #64748b);
}

.swap-hint {
  display: block;
  margin-top: 1px;
  font-size: 11px;
  line-height: 1.35;
  color: var(--el-text-color-secondary, #6b7280);
}


.preview-meal-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  font-size: 12px;
  line-height: 1.4;
}
.preview-meal-cell--editable {
  width: 100%;
  margin: 0;
  padding: 4px 6px;
  border: 1px dashed transparent;
  border-radius: 6px;
  background: transparent;
  text-align: left;
  cursor: pointer;
  color: inherit;
  transition:
    border-color 0.12s ease,
    background 0.12s ease;
}
.preview-meal-cell--editable:hover,
.preview-meal-cell--editable:focus-visible {
  border-color: #93c5fd;
  background: #f8fbff;
  outline: none;
}
.preview-meal-empty {
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.4;
}
.week-plan-edit-hint {
  margin-right: 4px;
  color: #2563eb;
  font-weight: 600;
}
.week-plan-table--diet.is-editable :deep(td) {
  vertical-align: top;
}
.preview-meal-cell :deep(.meal-struct) {
  gap: 2px;
}
.preview-meal-cell :deep(.meal-struct-row) {
  gap: 2px 4px;
}
.preview-meal-cell :deep(.meal-struct-lab) {
  padding: 0 4px;
  font-size: 11px;
  line-height: 1.35;
}
.preview-meal-cell :deep(.meal-struct-txt) {
  font-size: 12px;
  line-height: 1.4;
}

.week-block {
  margin-top: 10px;
}

.week-block:first-of-type {
  margin-top: 0;
}

.week-day-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f766e;
  margin-bottom: 4px;
}

.week-plan-toggle {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  margin: 0 0 4px;
  padding: 0;
  border: 0;
  background: transparent;
  cursor: pointer;
  text-align: left;
}
.week-plan-toggle .info-block-title {
  margin: 0;
  font-size: 13px;
}
.week-plan-toggle-meta {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  flex: 0 0 auto;
  color: #64748b;
  font-size: 12px;
  font-weight: 600;
}
.week-plan-toggle-icon {
  transition: transform 0.15s ease;
}
.week-plan-toggle-icon.is-collapsed {
  transform: rotate(-90deg);
}
.week-plan-toggle:hover .week-plan-toggle-meta {
  color: #2563eb;
}

.week-plan {
  margin-top: 10px;
  overflow-x: auto;
  overscroll-behavior-x: contain;
}
.week-plan > .info-block-title {
  margin: 0 0 4px;
  font-size: 13px;
}

.week-plan-table {
  margin-top: 4px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  overflow: hidden;
  font-size: 13px;
}

.week-plan-table :deep(.el-table) {
  --el-table-border-color: #f1f5f9;
  --el-table-header-bg-color: #f8fafc;
  --el-table-row-hover-bg-color: #f8fafc;
  font-size: 13px;
}

.week-plan-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.week-plan-table :deep(.el-table__header th) {
  background: #f8fafc !important;
  font-weight: 700;
  color: #334155;
  font-size: 12.5px;
}

.week-plan-table :deep(.el-table__row td) {
  border-bottom: 1px solid #f1f5f9 !important;
}

.week-plan-table :deep(.el-table__row:hover > td) {
  background: #f8fafc !important;
}

.week-plan-table--exercise {
  min-width: 640px;
}

.week-plan-table--exercise :deep(.el-table__cell) {
  padding: 8px 10px !important;
  vertical-align: middle;
  line-height: 1.45;
  white-space: nowrap;
}

.week-plan-table--exercise :deep(.el-table__header .el-table__cell) {
  padding: 8px 10px !important;
}

.week-plan-table--exercise :deep(.el-table__cell:last-child) {
  white-space: normal;
}

.week-plan-table--diet {
  min-width: 560px;
  font-size: 12.5px;
}

.week-plan-table--diet :deep(.el-table) {
  font-size: 12.5px;
}

.week-plan-table--diet :deep(.el-table__header th) {
  font-size: 12px;
  font-weight: 650;
}

.week-plan-table--diet :deep(.el-table__cell) {
  padding: 6px 8px !important;
  vertical-align: top;
  line-height: 1.4;
}

.week-plan-table--diet :deep(.el-table__header .el-table__cell) {
  padding: 6px 8px !important;
}

.intensity-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 0 6px;
  border-radius: 4px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  border: 1px solid transparent;
}

.intensity-badge[data-level='light'] {
  background: #f0fdf4;
  color: #15803d;
  border-color: #bbf7d0;
}

.intensity-badge[data-level='moderate'] {
  background: #fffbeb;
  color: #b45309;
  border-color: #fde68a;
}

.intensity-badge[data-level='vigorous'] {
  background: #fef2f2;
  color: #b91c1c;
  border-color: #fecaca;
}

.intensity-badge[data-level='other'] {
  background: #f8fafc;
  color: #475569;
  border-color: #e2e8f0;
}

.info-list {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.65;
}

.info-block--diet {
  background: #f0fdfa;
  border-left-color: #14b8a6;
}

.energy-card {
  display: grid;
  grid-template-columns: 150px 1fr;
  gap: 12px 16px;
  padding: 14px 16px;
  border-radius: 10px;
  background: linear-gradient(135deg, #f0fdfa, #f0f9ff);
  border: 1px solid #ccfbf1;
}

.energy-main {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
  padding-right: 16px;
  border-right: 1px dashed #99f6e4;
}

.energy-value strong {
  font-size: 28px;
  font-weight: 700;
  line-height: 1.1;
  color: #0f766e;
}

.energy-value span {
  margin-left: 4px;
  font-size: 12px;
  color: #0f766e;
}

.energy-goal {
  font-size: 12px;
  color: var(--admin-text-secondary, #64748b);
}

.energy-macros {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}

.macro {
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.8);
}

.macro-head {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--admin-text-secondary, #64748b);
}

.macro-head em {
  font-style: normal;
}

.macro-grams {
  margin: 2px 0 6px;
  font-size: 18px;
  font-weight: 650;
  color: var(--admin-text, #1f2937);
}

.macro-grams small {
  margin-left: 2px;
  font-size: 12px;
  font-weight: 400;
  color: var(--admin-text-secondary, #6b7280);
}

.macro-bar {
  height: 4px;
  border-radius: 2px;
  background: #e5e7eb;
  overflow: hidden;
}

.macro-bar i {
  display: block;
  height: 100%;
  border-radius: 2px;
}

.macro--carb .macro-bar i {
  background: #f59e0b;
}

.macro--protein .macro-bar i {
  background: #3b82f6;
}

.macro--fat .macro-bar i {
  background: #ef4444;
}

.energy-tips {
  grid-column: 1 / -1;
  margin: 0;
  padding-top: 10px;
  border-top: 1px solid #ccfbf1;
  font-size: 13px;
  line-height: 1.6;
  color: #115e59;
}

/* 标签折行后与首行对齐，不回到标题下方 */
.tag-group {
  position: relative;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
  padding-left: 64px;
}

.tag-group-label {
  position: absolute;
  left: 0;
  top: 3px;
  font-size: 12px;
  font-weight: 600;
  color: var(--admin-text-secondary, #6b7280);
}

.task-table {
  width: 100%;
}

.preview-shell.fill {
  max-height: none;
  height: auto;
  /* basis 0：在抽屉/弹窗 flex 链里稳定占满剩余高度，而不是被内容撑破 */
  flex: 1 1 0;
  align-self: stretch;
  overflow: hidden;
}
</style>
