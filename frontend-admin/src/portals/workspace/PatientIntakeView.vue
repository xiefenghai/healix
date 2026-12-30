<script setup lang="ts">
/**
 * 首诊问卷工作台：模块导航 + 表单 + BMI/高亮追问。
 * 可独立路由页，也可 embedded 嵌入驾驶舱抽屉。
 */
import { palette } from '../../shared/palette'
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { debounce } from '../../shared/debounce'
import {
  calcBmi,
  ageYearsFromBirthday,
  FIELD_STAFF_AI_SUMMARY,
  formatAnswerBrief,
  ensureChineseAnswerLabel,
  optionsForField,
  mergeLiveHighlights,
  clarifyUncollectedAppeal,
  formatIntakeAiSummaryText,
  formatPrefillSource,
  generateIntakeAiSummary,
  hasParsedIntakeAiSummary,
  isAnswerEmpty,
  isIntakeAnswerFilled,
  loadIntakeOptionMaps,
  matchShowIf,
  mergePrefillIntoAnswers,
  careTrackDeselectConfirmMessage,
  careTrackOptionBadges,
  careTrackSource,
  careTracksAnswerValue,
  normalizeCareTracks,
  getQuestionnaireResponse,
  openIntake,
  openIntakeSupplement,
  parseIntakeAiSummaryText,
  primaryProgramFromTracks,
  resolveFieldProvenance,
  resolveIntakeFieldLabel,
  saveIntakeDraft,
  severityLabel,
  submitIntake,
  suggestedCareTracksFromAppeal,
  suggestedCareTracksFromIllness,
  valuesEqual,
  type IntakeCompleteness,
  type IntakeFieldProvenance,
  type IntakeWorkbenchState,
  type IntakeHighlightHit,
  type IntakeItemView,
  type IntakeModuleView,
  type IntakeOptionMaps,
  type IntakePrefillCell,
  type IntakeProgramCode,
  type QuestionnaireResponseView,
} from '../../shared/intake'
import { api } from '../../shared/http'
import { asChatExtract } from '../../shared/chat-extract'
import { publishPatientCrossTab } from '../../shared/patient-cross-tab'
import FieldInput from './FieldInput.vue'
import IntakeAiSummaryBlocks from './IntakeAiSummaryBlocks.vue'

const route = useRoute()
const router = useRouter()

const props = withDefaults(
  defineProps<{
    /** 驾驶舱抽屉等场景传入；不传则走路由 */
    peopleId?: string
    followupRecordId?: string | null
    purpose?: string | null
    /** 打开后优先展示的模块，如 BODY_MEASURE */
    startModule?: string | null
    /** 嵌入抽屉：提交/关闭走 emit，不关窗、不跳路由 */
    embedded?: boolean
    /** 嵌入时返回按钮文案，默认回到驾驶舱焦点 */
    embeddedBackLabel?: string
    /** 驾驶舱评估工作台：三栏进度和指标卡片 */
    workbench?: boolean
    /** 外层 IntakeAssessmentShell 已提供患者信息与阶段导航时，隐藏本页重复顶栏身份区 */
    shellChrome?: boolean
    patientMeta?: string
  }>(),
  { embedded: false, workbench: false, shellChrome: false, patientMeta: '' },
)

const emit = defineEmits<{
  submitted: [brief: {
    name: string
    pct: number
    appeal: string
    allergy: string
    supplement: boolean
  }]
  close: []
  /** 代填过程中值得立刻告诉健管师的合规提醒 */
  coach: [payload: { key: string; text: string }]
  /** 右侧代填时，中间对话只留一句进度，不另起长文 */
  checkpoint: [payload: { text: string }]
  /** 右侧核对完本次整理后，交给驾驶舱确认写入 */
  applyExtract: [rows: { id: string; code: string; archiveValue: string; discard: boolean }[]]
  /** 打开问卷时，把光标放到左侧输入框，方便粘贴一段记录 */
  focusPaste: []
  /** 草稿里的档案字段变更，供驾驶舱左侧焦点卡即时刷新年龄/姓名 */
  profileDraft: [payload: { displayName?: string; gender?: string; birthday?: string }]
  /** 草稿已打开。hasSavedAnswers 只看已保存答案，不含仅预填进界面的空位 */
  ready: [payload: {
    hasSavedAnswers: boolean
    awaitingStaffConfirm: boolean
    failed: boolean
    pendingInit?: boolean
    restored?: { stage?: string; source?: string; importText?: string } | null
  }]
  openStage: [stage: 'choose' | 'import' | 'fill']
}>()

const isEmbedded = computed(() => !!props.embedded)
const peopleId = computed(() => String(props.peopleId || route.params.peopleId || ''))
const followupRecordId = computed(() => {
  if (props.embedded) return props.followupRecordId || null
  const q = route.query.followupRecordId
  return typeof q === 'string' && q ? q : null
})
const isSupplement = computed(() => {
  if (props.embedded) return props.purpose === 'SUPPLEMENT'
  return String(route.query.purpose || '') === 'SUPPLEMENT'
})
/** 患者已初步交卷，本草稿用于健管师核对后正式确认 */
const awaitingStaffConfirm = computed(
  () =>
    !!completeness.value?.awaitingStaffConfirm ||
    completeness.value?.confirmState === 'AWAITING_STAFF',
)
const submitActionLabel = computed(() => {
  if (isSupplement.value) return '提交'
  if (awaitingStaffConfirm.value) return props.workbench ? '确认提交' : '确认并提交评估'
  return props.workbench ? '提交评估' : '提交'
})
const submitSuccessMessage = computed(() => {
  if (isSupplement.value) return '待补问卷已提交'
  if (awaitingStaffConfirm.value) return '评估已确认提交'
  return '首诊已提交'
})

const loading = ref(true)
const saving = ref(false)
const submitting = ref(false)
const copyingLink = ref(false)
const saveError = ref('')
const lastSavedAt = ref<Date | null>(null)
/** 工作台空草稿先不把预填写进答案，等用户选定问卷基础 */
const pendingInit = ref(false)
const initApplied = ref(false)
const workbenchUi = ref<IntakeWorkbenchState>({})
const historyField = ref('')
const historyLoading = ref(false)
const historyRows = ref<{ when: string; value: string; unit: string; source: string }[]>([])
const patientName = ref('')
const responseId = ref('')
const status = ref('DRAFT')
const responseChannel = ref<string | null>(null)
const responseFilledByType = ref<string | null>(null)
const programCode = ref<IntakeProgramCode>('NONE')
const quickMode = ref(true)
const activeModule = ref('')
const modules = ref<IntakeModuleView[]>([])
const optionMaps = ref<IntakeOptionMaps>({})
const prefill = ref<Record<string, IntakePrefillCell>>({})
const answers = reactive<Record<string, unknown>>({})
const completeness = ref<IntakeCompleteness>({})
const serverHighlights = ref<IntakeHighlightHit[]>([])
const summaryOpen = ref(false)
const riskListOpen = ref(false)
const submitGuardOpen = ref(false)
const riskGuardOpen = ref(false)
/** 必填模块未齐时，仅在隐私授权已勾选后允许继续提交 */
const allowIncompleteSubmit = ref(false)
const riskAck = ref(false)
const hydrated = ref(false)
const aiSummaryGenerating = ref(false)
const aiSummaryMeta = ref<{ fromLlm: boolean; note?: string | null } | null>(null)
const aiSummaryEditRaw = ref(false)
/** 从侧栏/确认框跳转后短暂高亮的题目 */
const focusedField = ref('')
let focusClearTimer: ReturnType<typeof setTimeout> | null = null
let aiSummaryAutoTried = false

const fieldLabelMap = computed(() => {
  const m = new Map<string, string>()
  for (const mod of modules.value) {
    for (const it of mod.items) m.set(it.field, it.label)
  }
  return m
})

const fieldItemMap = computed(() => {
  const m = new Map<string, IntakeItemView>()
  for (const mod of modules.value) {
    for (const it of mod.items) m.set(it.field, it)
  }
  return m
})

function labelOf(field: string, hitLabel?: string | null) {
  return resolveIntakeFieldLabel(field, {
    hitLabel,
    moduleLabel: fieldLabelMap.value.get(field),
  })
}

function displayAnswer(field: string, value: unknown) {
  return formatAnswerBrief(value, fieldItemMap.value.get(field), optionMaps.value)
}

function levelAllowed(level: string) {
  if (!quickMode.value) return true
  // 健管师补充 / AI 总结在精简模式下仍展示
  return level === 'REQUIRED' || level === 'FIRST_VISIT' || level === 'STAFF'
}

/** 通过方法改 ref，避免模板 `@click="quickMode = false"` 被编译成给 `$setup.quickMode` 赋裸值、点了没反应 */
function setQuickMode(on: boolean) {
  quickMode.value = on
}

function itemVisible(item: IntakeItemView) {
  if (!levelAllowed(item.level)) return false
  if (item.field === 'profile.maritalStatus') {
    const age = ageYearsFromBirthday(answers['profile.birthday'])
    if (age != null && age < 18) return false
  }
  // 待补模块/题目已由服务端按 showIf 裁剪，避免前端再用当前答案藏题导致与「N 项待补」不一致
  if (isSupplement.value) return true
  return matchShowIf(item.showIf, answers)
}

/** 快速问卷会藏起可后补题，但粘贴识别仍应收这些题，例如微信号。 */
function itemExtractable(item: IntakeItemView) {
  if (!levelAllowed(item.level) && item.level !== 'LATER') return false
  if (item.field === 'profile.maritalStatus') {
    const age = ageYearsFromBirthday(answers['profile.birthday'])
    if (age != null && age < 18) return false
  }
  if (isSupplement.value) return true
  return matchShowIf(item.showIf, answers)
}

function itemRequired(it: { field: string; level: string }) {
  return it.level === 'REQUIRED' || it.field === 'measure.method'
}

function isRequiredGap(it: { field: string; level: string }) {
  return itemRequired(it) && !isFilled(it.field)
}

function asMetric(v: unknown): number | null {
  if (v == null || v === '') return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}

/** 体测里目录下限放得太宽，这里只做当场提示，不改已填的值。 */
/** 减重方向下目标 ≥ 当前体重：填题时即时提示，避免拖到 AI 总结/提交才发现 */
function lossTargetConflictMessage(): string {
  const mode = String(answers['goal.mode'] ?? '').trim().toUpperCase()
  if (mode !== 'LOSS' && mode !== 'WEIGHT_LOSS' && mode !== 'FAT_LOSS') return ''
  const cur = asMetric(answers['metric.WEIGHT'])
  const tgt = asMetric(answers['goal.targetWeightKg'])
  if (cur == null || tgt == null) return ''
  if (tgt >= cur - 0.05) {
    return `减重目标须低于当前体重（当前 ${cur} kg → 目标 ${tgt} kg），请当场改目标或核对当前体重`
  }
  return ''
}

function metricAnomaly(field: string): string {
  const value = asMetric(answers[field])
  if (value == null) return ''
  if (field === 'metric.BLOOD_PRESSURE_SYS' || field === 'metric.BLOOD_PRESSURE_DIA') {
    const sys = asMetric(answers['metric.BLOOD_PRESSURE_SYS'])
    const dia = asMetric(answers['metric.BLOOD_PRESSURE_DIA'])
    if (sys != null && dia != null && sys < dia) return '高压低于低压，请确认是否填反'
    if (sys != null && dia != null && sys - dia < 20) return '高低压差过小，请确认是否输入错误'
    if (field === 'metric.BLOOD_PRESSURE_SYS' && (value < 70 || value > 250)) {
      return '数值异常，请确认是否输入错误'
    }
    if (field === 'metric.BLOOD_PRESSURE_DIA' && (value < 40 || value > 150)) {
      return '数值异常，请确认是否输入错误'
    }
  }
  if (field === 'metric.WAIST') {
    if (value < 50 || value > 180) return '数值异常，请确认是否输入错误'
    const height = asMetric(answers['metric.HEIGHT'])
    const weight = asMetric(answers['metric.WEIGHT'])
    if (height != null && height >= 140 && value < height * 0.35) {
      return '与身高不匹配，疑似录入错误'
    }
    const bmiNow = calcBmi(height, weight)
    if (height != null && height >= 140 && bmiNow != null && bmiNow >= 24 && value < height * 0.4) {
      return '与体重/BMI 不匹配，疑似录入错误'
    }
    if (bmiNow != null && bmiNow >= 25 && value < 75) return '与体重/BMI 不匹配，疑似录入错误'
    if (bmiNow != null && bmiNow >= 28 && value < 80) return '与体重/BMI 不匹配，疑似录入错误'
  }
  // 下限对齐字段目录 min，避免「能填进框却一直红字」；上限抓离谱目标（如糖化 12%）
  if (field === 'goal.targetBpDia') {
    if (value < 40 || value > 110) return '目标值不合理，疑似录入错误'
  }
  if (field === 'goal.targetBpSys') {
    if (value < 80 || value > 180) return '目标值不合理，疑似录入错误'
  }
  if (field === 'goal.targetHba1c') {
    if (value < 4 || value > 8) return '目标值不合理，疑似录入错误'
  }
  if (field === 'goal.targetFpg') {
    if (value < 3 || value > 10) return '目标值不合理，疑似录入错误'
  }
  if (field === 'goal.targetWeightKg') {
    const conflict = lossTargetConflictMessage()
    if (conflict) return conflict
    if (targetBmi.value != null && targetBmi.value < 18.5) {
      return '目标 BMI < 18.5，请上调目标体重或核对身高'
    }
  }
  return ''
}

const ADULT_JOBS = new Set([
  'OFFICE',
  'TECH',
  'TEACHER',
  'MEDICAL',
  'SALES',
  'SERVICE',
  'WORKER',
  'DRIVER',
  'FARM',
  'HOME',
  'RETIRED',
  'FREELANCE',
])

function fieldHint(field: string): string {
  const metric = metricAnomaly(field)
  if (metric) return metric
  // 改当前体重 / 选减重模式时也即时提示，不必回到目标题才看见
  if (field === 'metric.WEIGHT' || field === 'goal.mode') {
    const conflict = lossTargetConflictMessage()
    if (conflict) return conflict
  }
  if (field !== 'profile.occupation') return ''
  const age = ageYearsFromBirthday(answers['profile.birthday'])
  const job = String(answers['profile.occupation'] ?? '').trim().toUpperCase()
  if (age != null && age < 18 && ADULT_JOBS.has(job)) {
    return '未满 18 岁，请确认职业是否填对'
  }
  return ''
}

function medListNeedsNames(v: unknown) {
  if (!Array.isArray(v) || !v.length) return true
  return !v.some(
    (x) => x && typeof x === 'object' && String((x as { drugName?: string }).drugName || '').trim(),
  )
}

function isFilled(field: string) {
  return isIntakeAnswerFilled(field, answers)
}

function isDirty(field: string) {
  const cell = prefill.value[field]
  if (!cell || isAnswerEmpty(cell.value)) {
    // 无预填：有值即算用户填写（不标黄）
    return false
  }
  return !valuesEqual(answers[field], cell.value)
}

function isPrefillTone(field: string) {
  const cell = prefill.value[field]
  if (!cell || isAnswerEmpty(cell.value)) return false
  return valuesEqual(answers[field], cell.value)
}

/** 题目右上角溯源微标（患者自填 / 健管师录入 / AI / 档案） */
function fieldProvenance(field: string): IntakeFieldProvenance | null {
  return resolveFieldProvenance({
    field,
    answer: answers[field],
    prefill: prefill.value[field],
    responseFilledByType: responseFilledByType.value,
    responseChannel: responseChannel.value,
  })
}

/** 健管师点过「确认」的预填题，避免一直停在待确认（仅基础信息卡片） */
const confirmedPrefillFields = ref<Record<string, true>>({})

function fieldConfirmStatus(field: string): 'empty' | 'pending' | 'confirmed' {
  if (!isFilled(field)) return 'empty'
  if (confirmedPrefillFields.value[field]) return 'confirmed'
  const prov = fieldProvenance(field)
  // 档案预填且未改动 → 已带出（无需再点确认）
  if (prov?.kind === 'ARCHIVE' && !isDirty(field) && !prov.staffEdited) return 'confirmed'
  // 预填未核（患者自填 / 旧值带入）或 AI 提取 → 待确认
  if (isPrefillTone(field)) return 'pending'
  if (prov?.kind === 'AI') return 'pending'
  // 健管师本次手填 / 改过预填 → 直接视为已确认（不再卡「待确认」）
  return 'confirmed'
}

function confirmPrefillField(field: string) {
  if (status.value !== 'DRAFT') return
  if (fieldConfirmStatus(field) !== 'pending') return
  confirmedPrefillFields.value = { ...confirmedPrefillFields.value, [field]: true }
  advanceBasicGuide(field)
}

function fieldSourceLine(field: string): string {
  const prov = fieldProvenance(field)
  if (!prov) return isFilled(field) ? '来源：本次填写' : '暂无来源'
  if (prov.kind === 'ARCHIVE') return '来源：患者档案'
  if (prov.kind === 'PATIENT') return '来源：患者自填'
  if (prov.kind === 'STAFF') return '来源：健管师录入'
  if (prov.kind === 'AI') {
    return prov.staffEdited ? '来源：AI 解析（已改）' : '来源：AI 解析'
  }
  return `来源：${prov.label}`
}

/** 本模块内由沟通文字解析写入、且尚未被手改的题 */
function isAiParsedField(field: string): boolean {
  const prov = fieldProvenance(field)
  return !!prov && prov.kind === 'AI' && !prov.staffEdited
}

function basicRailState(field: string): 'done' | 'current' | 'todo' {
  if (basicGuideField.value === field || focusedField.value === field) return 'current'
  if (fieldConfirmStatus(field) === 'confirmed') return 'done'
  return 'todo'
}

function onBasicProfilePrev() {
  if (currentModuleIndex.value > 0) {
    goPrevModule()
    return
  }
  emit('openStage', 'import')
}

/** 左侧模块：患者已填数 / 本题组可见题数 */
function modulePatientFillHint(m: IntakeModuleView): string {
  const items = m.items || []
  if (!items.length) return ''
  let patientFilled = 0
  let staffFilled = 0
  let filled = 0
  for (const it of items) {
    if (!isFilled(it.field)) continue
    filled += 1
    const p = fieldProvenance(it.field)
    if (p?.kind === 'PATIENT') patientFilled += 1
    else if (p?.kind === 'STAFF' || p?.staffEdited) staffFilled += 1
  }
  if (filled <= 0) return ''
  if (patientFilled > 0 && filled < items.length) {
    return `患者已填 ${patientFilled}/${items.length}`
  }
  if (patientFilled > 0 && staffFilled > 0 && filled >= items.length) {
    return '健管师已补全'
  }
  if (patientFilled >= items.length) return `患者已填 ${patientFilled}/${items.length}`
  if (staffFilled > 0 && filled >= items.length) return '健管师已补全'
  return ''
}

const visibleModules = computed(() =>
  modules.value
    .filter((m) => isSupplement.value || matchShowIf(m.showIf, answers))
    .map((m) => ({
      ...m,
      items: m.items.filter(itemVisible),
    }))
    .filter((m) => m.items.length > 0),
)

const careTracks = computed(() => normalizeCareTracks(answers['goal.careTracks']))

const illnessTrackHints = computed(() => suggestedCareTracksFromIllness(answers['basic.presentIllness']))

/** 管理方向选项旁：由诉求关联 / 病史推荐 */
const careTrackBadges = computed(() =>
  careTrackOptionBadges(answers['goal.careTracks'], answers['goal.primaryAppeal'], answers['basic.presentIllness']),
)

function questionLabelFor(it: IntakeItemView): string {
  if (it.field === FIELD_STAFF_AI_SUMMARY) return '总结原文（可编辑）'
  if (it.field === 'goal.careTracks') return '系统已按诉求匹配以下管理方向（可调整）'
  return questionLead(it.label)
}

/**
 * 健管师补录缺口：C 端跳过的 LIST / 外置题 + 未填 STAFF 题（在当前可见模块内）。
 * 用于案头一眼看到「还要补什么」。
 */
const staffGapItems = computed(() => {
  const gaps: Array<{ field: string; label: string; reason: string; moduleCode: string }> = []
  for (const mod of visibleModules.value) {
    for (const it of mod.items) {
      if (isFilled(it.field)) continue
      const isList = it.type === 'LIST' || it.type === 'EXTERNAL'
      const isStaff = it.level === 'STAFF'
      if (!isList && !isStaff) continue
      gaps.push({
        field: it.field,
        label: it.label || labelOf(it.field),
        reason: isStaff ? '健管师题' : '明细需补录',
        moduleCode: mod.code,
      })
    }
  }
  return gaps
})

const GAP_SHORT_LABELS: Record<string, string> = {
  'goal.targetHba1c': '糖化血红蛋白',
  'goal.targetFpg': '空腹血糖',
  'goal.targetBpSys': '收缩压',
  'goal.targetBpDia': '舒张压',
  'goal.targetWeightKg': '目标体重',
  'goal.targetWaistCm': '腰围',
  'goal.targetDate': '达成时间',
}

function shortGapName(field: string, label: string) {
  if (GAP_SHORT_LABELS[field]) return GAP_SHORT_LABELS[field]
  const stripped = (label || field)
    .replace(/[（(][^）)]*[）)]/g, '')
    .replace(/\s+/g, '')
    .replace(/(目标|明细)$/g, '')
  return stripped || label || field
}

const gapBrief = computed(() => {
  const names = [...new Set(staffGapItems.value.map((g) => shortGapName(g.field, g.label)))]
  if (!names.length) return ''
  const head = names.slice(0, 4).join('、')
  return names.length === 1 ? head : `${head}等 ${names.length} 项指标`
})

function goFirstGap() {
  const open = staffGapItems.value.map((item) => item.field)
  if (staffCursorEnded.value) {
    staffCursorEnded.value = false
    staffCursor.value = ''
  }
  const field = pickOpen(open, true, staffCursor)
  if (!field) {
    if (open.length) {
      staffCursorEnded.value = true
      ElMessage.info('已到底，暂无更多待补录项')
    }
    return
  }
  const item = staffGapItems.value.find((row) => row.field === field)
  if (item?.moduleCode) activeModule.value = item.moduleCode
  void focusQuestion(field)
}

const currentModule = computed(() => visibleModules.value.find((m) => m.code === activeModule.value) || null)

const modulePrivacyNotice = computed(() => {
  const items = currentModule.value?.items || []
  return items.filter((it) => it.sensitive).length >= 3
})

type ModuleTone = 'red' | 'orange' | 'green' | 'gray'

function moduleTone(mod: IntakeModuleView): ModuleTone {
  const items = mod.items.filter(itemVisible)
  if (!items.length) return 'gray'
  if (items.some((it) => itemRequired(it) && !isFilled(it.field))) return 'red'
  // 首诊建议未填：黄点。必填未填优先保持红点。
  if (items.some((it) => it.level === 'FIRST_VISIT' && !isFilled(it.field))) return 'orange'
  if (items.some((it) => (it.highlights?.length || 0) > 0 && !isFilled(it.field))) return 'orange'
  if (items.every((it) => isFilled(it.field))) return 'green'
  return 'gray'
}

const currentModuleIndex = computed(() =>
  visibleModules.value.findIndex((m) => m.code === activeModule.value),
)

function goPrevModule() {
  const i = currentModuleIndex.value
  if (i > 0) activeModule.value = visibleModules.value[i - 1].code
}

/** 本模块高风险题已提示过一次，再次点「下一模块」才离开 */
const riskLeavePassed = new Set<string>()
const riskFlashFields = ref<string[]>([])
const requiredHoldFields = ref<string[]>([])
let riskFlashToken = 0

function flashRiskFields(fields: string[]) {
  const token = ++riskFlashToken
  riskFlashFields.value = []
  void nextTick(() => {
    if (token !== riskFlashToken) return
    riskFlashFields.value = fields
  })
  window.setTimeout(() => {
    if (token === riskFlashToken) riskFlashFields.value = []
  }, 2200)
}

function requiredStillMissing() {
  return (localCompleteness.value.requiredMissing?.length || 0) > 0
}

async function runAiSummary(force = false) {
  if (!responseId.value || status.value !== 'DRAFT' || aiSummaryGenerating.value) return
  if (!force && !isAnswerEmpty(answers[FIELD_STAFF_AI_SUMMARY])) return
  // 必收未齐：不调 AI（自动/手动都拦），避免空卷生成无意义总结
  if (requiredStillMissing() && !allowIncompleteSubmit.value) {
    ElMessage.warning('请先完成必收项后再生成 AI 总结')
    return
  }
  // 减重目标与当前体重矛盾：先改题再生成，避免 AI 按错误数字写总结
  const lossConflict = lossTargetConflictMessage()
  if (lossConflict) {
    ElMessage.warning(lossConflict)
    void jumpToField('goal.targetWeightKg')
    return
  }
  aiSummaryGenerating.value = true
  try {
    const draft = await generateIntakeAiSummary(responseId.value, { ...answers })
    answers[FIELD_STAFF_AI_SUMMARY] = formatIntakeAiSummaryText(draft)
    aiSummaryMeta.value = { fromLlm: draft.fromLlm, note: draft.note }
    aiSummaryEditRaw.value = false
    scheduleSave()
    if (draft.note) ElMessage.info(draft.note)
    else if (draft.fromLlm) ElMessage.success('已生成 AI 总结，可继续修改')
    else ElMessage.warning('已生成模板总结，建议润色后提交')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '生成总结失败')
  } finally {
    aiSummaryGenerating.value = false
  }
}

const intakeCoachSent = new Set<string>()

function pushIntakeCoach(key: string, text: string) {
  if (intakeCoachSent.has(key)) return
  intakeCoachSent.add(key)
  emit('coach', { key, text })
}

function coachFromAnswer(field: string, value: unknown) {
  const blob = JSON.stringify(value ?? '')
  if (field === 'allergy.status' && String(value) === 'HAS') {
    pushIntakeCoach(
      'allergy-has',
      '已确认有过敏史。请点清具体食物；如果包含海鲜，后续方案会自动排除海鲜类食谱。',
    )
  }
  if (field === 'allergy.foodTags' || field === 'allergy.food') {
    if (/SEAFOOD|SHELLFISH|FISH|海鲜|虾|蟹|贝/.test(blob)) {
      pushIntakeCoach(
        'allergy-seafood',
        '注意，患者对海鲜过敏。后续方案将自动排除海鲜类食谱。',
      )
    } else if (/MILK|LACTOSE|牛奶|乳糖/.test(blob)) {
      pushIntakeCoach(
        'allergy-dairy',
        '已记下乳制品相关过敏或不耐受。后续方案会避开牛奶和乳制品。',
      )
    } else if (/PEANUT|TREE_NUT|花生|坚果/.test(blob)) {
      pushIntakeCoach(
        'allergy-nut',
        '已记下坚果类过敏。后续方案会排除花生和坚果。',
      )
    }
  }
  if ((field === 'allergy.drugTags' || field === 'allergy.drug') && /PENICILLIN|青霉素/.test(blob)) {
    pushIntakeCoach(
      'allergy-penicillin',
      '已记下青霉素类过敏。制定方案和用药建议时会避开这一类。',
    )
  }
  if (field === 'basic.diet.restriction' && /NO_SEAFOOD|海鲜/.test(blob)) {
    pushIntakeCoach(
      'diet-seafood',
      '已记下不吃海鲜。后续食谱会排除海鲜类。',
    )
  }
  if (field === 'basic.psych.readiness' && String(value) === 'NOT_READY') {
    pushIntakeCoach(
      'readiness-not-ready',
      '患者还没准备好改变生活习惯。建议首版方案只设 1–2 个小目标，并考虑家属一起参与。',
    )
  }
  if (field === 'basic.psych.willingToRecord' && String(value) === 'NO') {
    pushIntakeCoach(
      'record-unwilling',
      '患者不太愿意记录饮食、体重、血压或血糖。建议在方案中加入行为激励或家属监督，否则后续很难落地。',
    )
  }
}

function adherenceNote(field: string): string {
  if (field === 'basic.psych.readiness' && String(answers[field] ?? '') === 'NOT_READY') {
    return '患者依从意愿低，建议在方案中加入行为激励或家属监督机制。'
  }
  if (field === 'basic.psych.willingToRecord' && String(answers[field] ?? '') === 'NO') {
    return '患者依从意愿低，建议在方案中加入行为激励或家属监督机制。'
  }
  return ''
}

function allergyBrief() {
  const blob = `${JSON.stringify(answers['allergy.foodTags'] ?? '')} ${JSON.stringify(answers['allergy.food'] ?? '')} ${JSON.stringify(answers['basic.diet.restriction'] ?? '')}`
  const bits: string[] = []
  if (/SEAFOOD|SHELLFISH|FISH|海鲜|虾|蟹/.test(blob)) bits.push('海鲜')
  if (/MILK|LACTOSE|牛奶|乳糖/.test(blob)) bits.push('乳制品')
  if (/PEANUT|TREE_NUT|花生|坚果/.test(blob)) bits.push('坚果')
  if (!bits.length && String(answers['allergy.status'] ?? '') === 'HAS') bits.push('有过敏史')
  return bits.join('、')
}

function coachModule() {
  const pending = visibleModules.value.find((m) => moduleTone(m) !== 'green')
  if (currentModule.value && moduleTone(currentModule.value) !== 'green') return currentModule.value
  return pending || currentModule.value
}

function checkpointText() {
  const pct = overallPct.value
  const pending = visibleModules.value.find((m) => moduleTone(m) !== 'green')
  const mod = coachModule()
  const title = mod?.title || '基础信息'
  let next = `接下来重点填【${title}】，填好后点下一模块。`
  if (!pending) {
    next = '必填模块都齐了。可以点右上角提交。'
  } else if (mod?.code === 'GOALS_PREFERENCE' && isAnswerEmpty(answers['goal.primaryAppeal'])) {
    next = '接下来重点填【诉求与目标】，建议直接勾选「减脂减重」。'
  } else if (mod?.code === 'BODY_MEASURE') {
    next = '接下来填【体测】。身高体重齐了，我会帮你算热量。'
  } else if (mod?.code === 'ALLERGY_DIET_RESTRICTION') {
    next = '接下来填【过敏与忌口】。勾选海鲜后，方案会自动排除海鲜类食谱。'
  }
  return ` 已为您打开首诊问卷。首诊评估问卷完整度 ${pct}%。\n${next}`
}

function publishCheckpoint() {
  if (!isEmbedded.value || !hydrated.value || isSupplement.value) return
  emit('checkpoint', { text: checkpointText() })
}

watch(activeModule, (code) => {
  publishCheckpoint()
  if (code !== 'INTAKE_AI_SUMMARY' || status.value !== 'DRAFT') return
  if (aiSummaryAutoTried) return
  if (!isAnswerEmpty(answers[FIELD_STAFF_AI_SUMMARY])) return
  // 必收未齐：不自动生成，等填完再进本模块或手动点
  if (requiredStillMissing()) return
  aiSummaryAutoTried = true
  void runAiSummary(false)
})

function isInternalScript(script?: string | null) {
  const s = (script || '').trim()
  return s.startsWith('【内部】') || s.startsWith('（不对客户说）')
}

function displayScript(script?: string | null) {
  const s = (script || '').trim()
  if (s.startsWith('【内部】')) return s.replace(/^【内部】\s*/, '')
  if (s.startsWith('（不对客户说）')) return s.replace(/^（不对客户说）\s*/, '') || '仅供健管师查看'
  return s
}

/** 健管师代填时的沟通话术：电话里可直接念，微信里也可原句发出。 */
const MODULE_COACH: Record<string, string> = {
  BASIC_PROFILE:
    '我先跟您核对一下基本信息。姓名、性别、出生日期和手机号，您看一下对不对，有出入我帮您改。方便的话也告诉我平时做什么工作，后面安排饮食和活动会参考。',
  BODY_MEASURE:
    '我想记一下您现在的身高和体重，后面看变化要用。尽量说最近一次、早上空腹、衣服穿得比较少时量的数。方便的话，再告诉我腰围，以及最近测到的血压，高压和低压都说一下。',
  GOALS_PREFERENCE:
    '这次您最想先解决什么？比如减重、血糖、血压，或者别的困扰，按您自己的想法说就行。也可以告诉我希望体重到多少、大概多久看到变化，以及平时真正做起来，最大的困难是什么。',
  MEDICAL_HISTORY:
    '接下来问一下身体情况。医生有没有说过您有哪些疾病？现在在吃哪些药，方便的话看一下药盒上的药名和剂量。这些药一般是饭前、饭后，还是随餐吃？另外，现在哪里最不舒服？医生有没有说过要限制运动？关节有没有旧伤？',
  WOMEN_HEALTH:
    '有两个和安全有关的问题，方便的话请告诉我。您现在有没有在备孕、怀孕或者哺乳？以前怀孕的时候，医生有没有说过血糖偏高？不方便说的，可以先不答。',
  ALLERGY_DIET_RESTRICTION:
    '有没有吃了会过敏，或者吃了会不舒服的食物？有没有对什么药过敏？另外，因为习惯、信仰或者身体原因，有没有需要忌口的？我记下来，后面安排饮食时会避开。',
  FAMILY_HISTORY:
    '方便的话想问一下，父母、兄弟姐妹或者子女，有没有高血压、糖尿病这类慢性病？知道是哪位亲属、什么病就可以。这是为了早点留意风险，不是给您下结论。',
  DM_CLINICAL:
    '血糖这边我想再确认几件事。医生说的是哪一种糖尿病，大概哪一年发现的？眼睛、肾脏或者手脚，有没有已经受到影响？有没有出现过低血糖？平时多久测一次血糖？最近一次糖化、空腹血糖和餐后两小时血糖，大概是多少？降糖药或者胰岛素，现在吃得规律吗？',
  HTN_CLINICAL:
    '血压这边我想再确认几件事。大概哪一年发现血压偏高的？在家测不测血压？最近一次高压、低压大概多少？早上起来，血压会不会明显偏高？站起来的时候，有没有头晕或者眼前发黑？降压药现在吃得规律吗？',
  WL_WEIGHT_HISTORY:
    '以前有没有试过减重？如果有，后来没坚持下来，或者又反弹了，主要是因为什么？最近这三四个月到半年，体重是在涨、在降，还是差不多没变？',
  WL_RISK_SCREEN:
    '还有两件和减重安全有关的事，方便的话请按实际情况说，不想细说也可以先停一下。以前有没有出现过吃得停不下来、吐出来，或者长时间刻意不吃饭？这次您希望多快看到体重变化？',
  DIET_BEHAVIOR:
    '想了解一下您平时怎么吃，按真实情况说就好，没有对错。一日三餐规律吗？晚饭通常几点吃？零食或者夜宵多不多？奶茶、可乐、果汁这类含糖饮料，喝得多吗？平时口味偏咸、偏甜，还是偏油？饭主要是谁来做，还是经常在外面吃？',
  EXERCISE_BEHAVIOR:
    '平时有运动吗？如果有，一般做什么，大概多久运动一次，每次能不能到半小时左右？一天大概走多少步？通常什么时间段方便活动？我们按您现在的情况来安排，不要求一下子做很多。',
  SLEEP_SUBSTANCE:
    '作息和睡眠会影响体重、血压和血糖，我想简单问几句。您平时是正常上班、倒班，还是时间不太固定？大概几点下班？工作和日常活动量大不大？每天大概睡几个小时，早上起来觉得休息过来了吗？平时抽烟吗？喝酒吗？',
  PSYCH_BASE:
    '还想了解一下您现在的状态，方便的话简单说就行。您现在有多想改变饮食和活动习惯？最近压力大吗？压力大、心情不好，或者觉得无聊的时候，会不会明显吃得更多？后面如果请您记录饮食、体重、血压或血糖，您愿意做吗？',
  STAFF_NOTE:
    '【内部】这一页只给健管师自己记。电话或微信里需要继续跟进的事项、是否建议转介，以及不适合写进患者回答的备注，填在这里。不要读给患者听。',
  CONSENT:
    '刚才这些健康信息，只会用来给您制定和调整管理方案，我们会按规定保管。您是否同意我们这样使用？电话里口头同意，或者微信里回复同意，都可以。',
  INTAKE_AI_SUMMARY:
    '【内部】这里是根据本次问答整理的总结，方便办结和交接。请先核对，需要时改完再提交。不要把这段读给患者听。',
  ASSESSMENT_DYNAMIC:
    '根据前面聊到的情况，还有几项想跟您再确认一下。您按现在的实际情况说就可以，补全之后，后面的安排会更稳妥。',
}

async function focusRailField(field: string) {
  if (!field) return
  if (isCardModule.value) {
    basicGuideField.value = field
    await nextTick()
    const el = document.querySelector(`[data-intake-field="${CSS.escape(field)}"]`) as HTMLElement | null
    el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
    return
  }
  await focusQuestion(field)
}

const localCompleteness = computed(() => {
  let requiredDone = 0
  let requiredTotal = 0
  let firstVisitDone = 0
  let firstVisitTotal = 0
  let allDone = 0
  let allTotal = 0
  const requiredMissing: string[] = []
  const firstVisitMissing: string[] = []
  for (const m of modules.value) {
    if (!isSupplement.value && !matchShowIf(m.showIf, answers)) continue
    for (const it of m.items) {
      // 进度按当前模式可见题（快速 = 必收+首诊建议；待补信任服务端裁剪）
      if (!itemVisible(it)) continue
      allTotal++
      const filled = isFilled(it.field)
      if (filled) allDone++
      if (itemRequired(it)) {
        requiredTotal++
        if (filled) requiredDone++
        else requiredMissing.push(it.field)
      } else if (it.level === 'FIRST_VISIT') {
        firstVisitTotal++
        if (filled) firstVisitDone++
        else firstVisitMissing.push(it.field)
      }
    }
  }
  return {
    requiredDone,
    requiredTotal,
    firstVisitDone,
    firstVisitTotal,
    allDone,
    allTotal,
    requiredMissing,
    firstVisitMissing,
  } satisfies IntakeCompleteness
})

const overallPct = computed(() => {
  const c = localCompleteness.value
  const allT = c.allTotal || 0
  return allT ? Math.round(((c.allDone || 0) / allT) * 100) : 0
})

watch(
  () =>
    `${overallPct.value}|${activeModule.value}|${coachModule()?.code || ''}|${String(answers['goal.primaryAppeal'] ?? '')}`,
  () => publishCheckpoint(),
)

function clockText(d: Date) {
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}`
}

const saveStatusText = computed(() => {
  if (saving.value) return '保存中…'
  if (saveError.value) return '保存失败 · 将重试'
  if (!lastSavedAt.value) return props.workbench ? '草稿已恢复' : '未保存'
  return props.workbench ? `已自动保存于 ${clockText(lastSavedAt.value)}` : '已自动保存'
})

const navExpanded = ref(false)
const navShown = computed(() => {
  const all = visibleModules.value
  if (!props.workbench || navExpanded.value || all.length <= 8) return all
  const head = all.slice(0, 8)
  if (head.some((m) => m.code === activeModule.value)) return head
  const current = all.find((m) => m.code === activeModule.value)
  return current ? [...head.slice(0, 7), current] : head
})
const metricPrimaryOrder = ['metric.HEIGHT', 'metric.WEIGHT', 'metric.BLOOD_PRESSURE_SYS', 'metric.BLOOD_PRESSURE_DIA']
const metricItems = computed(() =>
  (currentModule.value?.items || []).filter((it) => itemVisible(it) && it.field.startsWith('metric.')),
)
const useMetricBoard = computed(() => {
  // 工作台统一轻医疗卡片风，体测也走标准题卡双列，不再用旧 metric-board
  if (props.workbench || !currentModule.value) return false
  const visible = currentModule.value.items.filter(itemVisible)
  const metrics = visible.filter((it) => it.field.startsWith('metric.'))
  return metrics.length >= 2 && metrics.length >= visible.length - 2
})
const metricPrimary = computed(() =>
  metricPrimaryOrder
    .map((field) => metricItems.value.find((it) => it.field === field))
    .filter((it): it is IntakeItemView => !!it),
)
const metricExtra = computed(() => metricItems.value.filter((it) => !metricPrimaryOrder.includes(it.field)))
const showBmiCard = computed(
  () =>
    metricItems.value.some((it) => it.field === 'metric.HEIGHT') &&
    metricItems.value.some((it) => it.field === 'metric.WEIGHT'),
)
/**
 * 诉求目标：前端强制题序（不依赖后端是否已热更新模块 JSON）
 * 数值目标先排完，再问达标周期，避免「周期」插在糖化/血压中间。
 */
const GOALS_FIELD_ORDER = [
  'goal.primaryAppeal',
  'goal.careTracks',
  'goal.appealText',
  'goal.mode',
  'goal.targetWeightKg',
  'goal.targetWaistCm',
  'goal.targetBodyFat',
  'goal.targetHba1c',
  'goal.targetFpg',
  'goal.targetBpSys',
  'goal.targetBpDia',
  'goal.targetDate',
  'goal.exerciseMinutesPerDay',
  'goal.dietEffort',
  'goal.followupChannel',
  'goal.followupFrequency',
  'goal.constraints',
]

function sortGoalsVisibleItems(items: IntakeItemView[]) {
  const rank = new Map(GOALS_FIELD_ORDER.map((f, i) => [f, i]))
  return [...items].sort((a, b) => (rank.get(a.field) ?? 1000) - (rank.get(b.field) ?? 1000))
}

const currentVisibleItems = computed(() => {
  const items = (currentModule.value?.items || []).filter(itemVisible)
  if (currentModule.value?.code === 'GOALS_PREFERENCE') return sortGoalsVisibleItems(items)
  return items
})
const currentFilledCount = computed(() => currentVisibleItems.value.filter((it) => isFilled(it.field)).length)
/** 卡片模块进度：基础/诉求看确认态，其余模块看是否已填 */
const basicProgressCount = computed(() =>
  currentVisibleItems.value.filter((it) => {
    if (isBasicProfileCard.value || isGoalsCard.value) {
      return fieldConfirmStatus(it.field) === 'confirmed'
    }
    return isFilled(it.field)
  }).length,
)
const prevModuleTitle = computed(() => visibleModules.value[currentModuleIndex.value - 1]?.title || '')
const nextModuleTitle = computed(() => visibleModules.value[currentModuleIndex.value + 1]?.title || '')
/** 工作台「基础信息」专用卡片态 */
const isBasicProfileCard = computed(
  () => !!props.workbench && currentModule.value?.code === 'BASIC_PROFILE',
)
/** 工作台「诉求与目标」：沿用基础信息卡片态 */
const isGoalsCard = computed(
  () => !!props.workbench && currentModule.value?.code === 'GOALS_PREFERENCE',
)
/** 工作台其余模块：统一轻医疗题卡（病史/体测/饮食/运动等） */
const isStdCardModule = computed(
  () =>
    !!props.workbench &&
    !!currentModule.value &&
    currentModule.value.code !== 'BASIC_PROFILE' &&
    currentModule.value.code !== 'GOALS_PREFERENCE',
)
const isCardModule = computed(
  () => isBasicProfileCard.value || isGoalsCard.value || isStdCardModule.value,
)

/** 吸顶沟通话术：优先用代填场景下可直接对患者说的稿，其余回落到模块 script */
const moduleCoachText = computed(() => {
  const code = currentModule.value?.code
  const local = code ? MODULE_COACH[code] : ''
  if (local) return displayScript(local)
  const raw = currentModule.value?.script
  if (!raw) return ''
  return displayScript(raw)
})

/** 内部提示不给复制，避免健管师把案头说明发到微信 */
const moduleCoachInternal = computed(() => {
  const code = currentModule.value?.code
  const local = code ? MODULE_COACH[code] : ''
  if (local) return isInternalScript(local)
  return isInternalScript(currentModule.value?.script)
})

const scriptCopied = ref(false)
let scriptCopiedTimer: ReturnType<typeof setTimeout> | null = null

/** 右侧：本模块沟通文字 → AI 解析 */
const MODULE_PARSE_LIMIT = 4000
const moduleParseText = ref('')
const moduleParsing = ref(false)
const moduleParseHint = ref('')

const moduleParsePlaceholder = computed(() => {
  const code = currentModule.value?.code || ''
  if (code === 'BASIC_PROFILE') {
    return '例如：张三，女，1990-05-01，手机 13800138000，微信号同手机，职业会计，已婚'
  }
  if (code === 'GOALS_PREFERENCE') {
    return '例如：主要想减重，目标体重 60kg，希望三个月内看到变化，饮食能配合，微信随访'
  }
  if (code === 'BODY_MEASURE') {
    return '例如：身高 165，体重 72.5，腰围 88，血压 128/82，现场量的'
  }
  if (code === 'MEDICAL_HISTORY' || code.includes('CLINICAL')) {
    return '例如：有高血压两三年，在吃氨氯地平，血糖偏高，对青霉素过敏'
  }
  return '粘贴或输入与客户沟通的原文，AI 会匹配本模块题目'
})

function currentModuleExtractSchema() {
  const mod = currentModule.value
  if (!mod) return [] as ReturnType<typeof intakeExtractSchema>
  const allowed = new Set(mod.items.filter(itemExtractable).map((it) => it.field))
  return intakeExtractSchema().filter((row) => allowed.has(row.code))
}

function parseBpPairFromCoachText(text: string): { sys: string; dia: string } | null {
  const src = String(text || '')
  const patterns = [
    /血压\s*[：:.]?\s*(\d{2,3})\s*[\/／，,、]\s*(\d{2,3})/,
    /(\d{2,3})\s*[\/／]\s*(\d{2,3})(?:\s*mm\s*hg)?/i,
  ]
  for (const re of patterns) {
    const m = src.match(re)
    if (!m) continue
    const sysN = Number(m[1])
    const diaN = Number(m[2])
    if (sysN >= 70 && sysN <= 250 && diaN >= 40 && diaN <= 150 && sysN > diaN) {
      return { sys: String(sysN), dia: String(diaN) }
    }
  }
  return null
}

async function pasteModuleParseText() {
  try {
    const text = await navigator.clipboard.readText()
    if (!text.trim()) {
      ElMessage.info('剪贴板是空的')
      return
    }
    moduleParseText.value = text.slice(0, MODULE_PARSE_LIMIT)
  } catch {
    ElMessage.info('无法读取剪贴板，请直接粘贴到输入框')
  }
}

async function runModuleParse() {
  if (status.value !== 'DRAFT') {
    ElMessage.info('当前问卷不可编辑')
    return
  }
  const text = moduleParseText.value.trim()
  if (!text) {
    ElMessage.info('请先粘贴或输入与客户的沟通内容')
    return
  }
  if (moduleParsing.value) return
  const fields = currentModuleExtractSchema()
  if (!fields.length) {
    ElMessage.info('当前模块没有可解析的题目')
    return
  }
  if (!peopleId.value) {
    ElMessage.info('缺少患者信息，无法解析')
    return
  }
  moduleParsing.value = true
  moduleParseHint.value = ''
  try {
    const res = await api<{
      data: { capability?: string; reply?: string; extracted?: unknown }
    }>('/api/b/v1/agent/chat', {
      method: 'POST',
      body: JSON.stringify({
        peopleId: peopleId.value,
        message: text.slice(0, MODULE_PARSE_LIMIT),
        capabilityHint: 'CHAT_EXTRACT',
        intakeFields: fields,
      }),
    })
    const card = asChatExtract(res.data?.extracted)
    if (!card || card.restoreInput) {
      moduleParseHint.value = res.data?.reply || '这段话里没有对上当前模块的题目'
      ElMessage.info(moduleParseHint.value)
      return
    }
    const rows = (card.items || [])
      .filter((row) => row.target === 'INTAKE' && !row.removed && !row.outcome && row.archiveValue != null)
      .map((row) => ({
        code: row.code,
        archiveValue: row.archiveValue,
        multi: !!row.multi,
      }))
    const pair = parseBpPairFromCoachText(text)
    if (pair) {
      const sysCode = 'metric.BLOOD_PRESSURE_SYS'
      const diaCode = 'metric.BLOOD_PRESSURE_DIA'
      const hasSys = rows.some((r) => r.code === sysCode)
      const hasDia = rows.some((r) => r.code === diaCode)
      if (!hasSys && fieldItemMap.value.has(sysCode)) {
        rows.push({ code: sysCode, archiveValue: pair.sys, multi: false })
      }
      if (!hasDia && fieldItemMap.value.has(diaCode)) {
        rows.push({ code: diaCode, archiveValue: pair.dia, multi: false })
      }
    }
    const before = new Set(
      Object.keys(answers).filter((k) => currentModule.value?.items.some((it) => it.field === k) && isFilled(k)),
    )
    applyChatExtract(rows, { markAi: true })
    const filled = rows
      .map((r) => r.code)
      .filter((code) => currentModule.value?.items.some((it) => it.field === code) && isFilled(code))
    const fresh = filled.filter((code) => !before.has(code) || isAiParsedField(code))
    if (!filled.length) {
      moduleParseHint.value = '没有写入当前模块的题目，可补充更具体的数字后再试'
      ElMessage.info(moduleParseHint.value)
      return
    }
    moduleParseHint.value = `已解析并填入 ${filled.length} 题，左侧已标「AI 解析」`
    ElMessage.success(moduleParseHint.value)
    void fresh
  } catch (e) {
    moduleParseHint.value = e instanceof Error ? e.message : '解析失败，请稍后重试'
    ElMessage.error(moduleParseHint.value)
  } finally {
    moduleParsing.value = false
  }
}

watch(
  () => currentModule.value?.code,
  () => {
    moduleParseText.value = ''
    moduleParseHint.value = ''
  },
)

async function writeCoachClipboard(text: string) {
  if (navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(text)
    return
  }
  const ta = document.createElement('textarea')
  ta.value = text
  ta.setAttribute('readonly', 'true')
  ta.style.position = 'fixed'
  ta.style.left = '-9999px'
  document.body.appendChild(ta)
  ta.select()
  const ok = document.execCommand('copy')
  document.body.removeChild(ta)
  if (!ok) throw new Error('复制失败')
}

async function copyModuleCoach() {
  const text = moduleCoachText.value.trim()
  if (!text || moduleCoachInternal.value) return
  try {
    await writeCoachClipboard(text)
    scriptCopied.value = true
    if (scriptCopiedTimer) clearTimeout(scriptCopiedTimer)
    scriptCopiedTimer = setTimeout(() => {
      scriptCopied.value = false
      scriptCopiedTimer = null
    }, 2000)
    ElMessage.success('话术已复制，可粘贴到微信发给患者')
  } catch {
    ElMessage.error('复制失败，请手动选中话术复制')
  }
}

watch(
  () => currentModule.value?.code,
  () => {
    scriptCopied.value = false
  },
)

/** 身份核验 2×2：按模块实际字段取前 4 个人口学题 */
const BASIC_IDENTITY_ORDER = [
  'profile.displayName',
  'profile.gender',
  'profile.birthday',
  'profile.mobile',
  'profile.wechatId',
]

const basicIdentityItems = computed(() => {
  if (!isBasicProfileCard.value) return [] as IntakeItemView[]
  const items = currentVisibleItems.value
  const ordered = BASIC_IDENTITY_ORDER.map((f) => items.find((it) => it.field === f)).filter(
    (it): it is IntakeItemView => !!it,
  )
  return ordered.slice(0, 4)
})

const basicExtraItems = computed(() => {
  if (!isBasicProfileCard.value) return [] as IntakeItemView[]
  const id = new Set(basicIdentityItems.value.map((it) => it.field))
  return currentVisibleItems.value.filter((it) => !id.has(it.field))
})

function basicFieldLabel(it: IntakeItemView) {
  if (it.field === 'profile.birthday') return '出生年月'
  return questionLabelFor(it)
}

function basicStatusKind(field: string): 'brought' | 'done' | 'need' | 'pick' | 'pending' {
  const st = fieldConfirmStatus(field)
  if (st === 'pending') return 'pending'
  if (st === 'confirmed') {
    const prov = fieldProvenance(field)
    if (prov?.kind === 'ARCHIVE' && !isDirty(field) && !prov.staffEdited) return 'brought'
    return 'done'
  }
  if (isFilled(field)) return 'done'
  const item = fieldItemMap.value.get(field)
  const choiceType = item?.type === 'ENUM' || item?.type === 'MULTI'
  if (
    choiceType ||
    field === 'profile.occupation' ||
    field === 'profile.maritalStatus' ||
    field === 'goal.primaryAppeal' ||
    field === 'goal.careTracks' ||
    field === 'goal.mode' ||
    field === 'goal.targetDate' ||
    field === 'goal.dietEffort' ||
    field === 'goal.followupChannel' ||
    field === 'goal.followupFrequency' ||
    field === 'goal.constraints'
  ) {
    return 'pick'
  }
  return 'need'
}

function goalsFieldLabel(it: IntakeItemView) {
  const map: Record<string, string> = {
    'goal.primaryAppeal': '核心诉求',
    'goal.careTracks': '管理方向',
    'goal.appealText': '期望补充',
    'goal.mode': '主目标类型',
    'goal.targetWeightKg': '目标体重',
    'goal.targetDate': '达标周期',
    'goal.targetWaistCm': '腰围目标',
    'goal.targetBodyFat': '体脂目标',
    'goal.targetHba1c': '糖化目标',
    'goal.targetFpg': '空腹血糖目标',
    'goal.targetBpSys': '收缩压目标',
    'goal.targetBpDia': '舒张压目标',
    'goal.dietEffort': '饮食上能做多大调整',
    'goal.followupChannel': '希望怎么跟进',
    'goal.followupFrequency': '希望多久沟通一次',
    'goal.constraints': '执行阻力',
  }
  return map[it.field] || metricShortLabel(questionLabelFor(it), it.field)
}

/** 诉求目标：成对并排的数值题（次字段并入主字段卡片） */
const GOALS_PAIR_SECOND: Record<string, string> = {
  'goal.targetWaistCm': 'goal.targetWeightKg',
  'goal.targetFpg': 'goal.targetHba1c',
  'goal.targetBpDia': 'goal.targetBpSys',
}

type GoalsPairKind = 'body' | 'glucose' | 'bp'

function goalsPairKind(field: string): GoalsPairKind | null {
  if (field === 'goal.targetWeightKg' || field === 'goal.targetWaistCm') return 'body'
  if (field === 'goal.targetHba1c' || field === 'goal.targetFpg') return 'glucose'
  if (field === 'goal.targetBpSys' || field === 'goal.targetBpDia') return 'bp'
  return null
}

function goalsPairMate(field: string): IntakeItemView | null {
  const mate =
    field === 'goal.targetWeightKg'
      ? 'goal.targetWaistCm'
      : field === 'goal.targetHba1c'
        ? 'goal.targetFpg'
        : field === 'goal.targetBpSys'
          ? 'goal.targetBpDia'
          : ''
  if (!mate) return null
  return currentVisibleItems.value.find((it) => it.field === mate) || null
}

function goalsPairTitle(kind: GoalsPairKind) {
  if (kind === 'body') return '身体形态目标'
  if (kind === 'glucose') return '血糖控制目标'
  return '血压控制目标'
}

function goalsPairTitleForField(field: string) {
  const kind = goalsPairKind(field)
  return kind ? goalsPairTitle(kind) : ''
}

function isGoalsPairLead(field: string) {
  return (
    field === 'goal.targetWeightKg' ||
    field === 'goal.targetHba1c' ||
    field === 'goal.targetBpSys'
  )
}

/** 次字段仅在主字段也可见时跳过；否则单独出卡，避免腰围/低压丢失 */
function shouldSkipGoalsPairSecond(field: string) {
  const lead = GOALS_PAIR_SECOND[field]
  if (!lead) return false
  return currentVisibleItems.value.some((it) => it.field === lead)
}

function goalsChoiceClass(field: string) {
  if (field === 'goal.primaryAppeal') return 'is-appeal'
  if (field === 'goal.careTracks') return 'is-tracks'
  if (field === 'goal.constraints') return 'is-constraints'
  if (
    field === 'goal.mode' ||
    field === 'goal.targetDate' ||
    field === 'goal.dietEffort' ||
    field === 'goal.followupChannel' ||
    field === 'goal.followupFrequency'
  ) {
    return 'is-choice-std'
  }
  return ''
}

/** 通用模块选项网格：按选项数量切换列数 */
function stdChoiceClass(it: IntakeItemView) {
  if (it.type !== 'ENUM' && it.type !== 'MULTI') return ''
  const opts = optionMaps.value[it.options || ''] || []
  const n = Array.isArray(opts) ? opts.length : 0
  if (it.field === 'basic.presentIllness' || n >= 10) return 'is-choice-dense'
  if (n >= 5) return 'is-choice-std is-choice-5'
  if (n === 4) return 'is-choice-std is-choice-4'
  if (n === 3) return 'is-choice-std is-choice-3'
  return 'is-choice-std'
}

/** 其余模块：数值双列配对 */
const STD_PAIR_SECOND: Record<string, string> = {
  'metric.WEIGHT': 'metric.HEIGHT',
  'metric.BLOOD_PRESSURE_DIA': 'metric.BLOOD_PRESSURE_SYS',
}

function stdPairMate(field: string): IntakeItemView | null {
  const mate =
    field === 'metric.HEIGHT'
      ? 'metric.WEIGHT'
      : field === 'metric.BLOOD_PRESSURE_SYS'
        ? 'metric.BLOOD_PRESSURE_DIA'
        : ''
  if (!mate) return null
  return currentVisibleItems.value.find((it) => it.field === mate) || null
}

function stdPairTitleForField(field: string) {
  if (field === 'metric.HEIGHT' || field === 'metric.WEIGHT') return '身高体重'
  if (field === 'metric.BLOOD_PRESSURE_SYS' || field === 'metric.BLOOD_PRESSURE_DIA') return '血压'
  return ''
}

function isStdPairLead(field: string) {
  return field === 'metric.HEIGHT' || field === 'metric.BLOOD_PRESSURE_SYS'
}

function shouldSkipStdPairSecond(field: string) {
  const lead = STD_PAIR_SECOND[field]
  if (!lead) return false
  return currentVisibleItems.value.some((it) => it.field === lead)
}

function stdFieldLabel(it: IntakeItemView) {
  if (it.field.startsWith('metric.')) return metricShortLabel(it.label, it.field)
  return questionLead(it.label)
}

type StdCardBlock =
  | { kind: 'single'; item: IntakeItemView; no: number }
  | {
      kind: 'pair'
      lead: IntakeItemView
      mate: IntakeItemView | null
      title: string
      no: number
    }

const stdCardBlocks = computed(() => {
  if (!isStdCardModule.value) return [] as StdCardBlock[]
  const blocks: StdCardBlock[] = []
  let no = 0
  for (const it of currentVisibleItems.value) {
    if (shouldSkipStdPairSecond(it.field)) continue
    // AI 总结原文题在专用区块里，不重复出卡
    if (it.field === FIELD_STAFF_AI_SUMMARY && !aiSummaryEditRaw.value && showAiSummaryBlocks.value) {
      continue
    }
    no += 1
    if (isStdPairLead(it.field)) {
      blocks.push({
        kind: 'pair',
        lead: it,
        mate: stdPairMate(it.field),
        title: stdPairTitleForField(it.field),
        no,
      })
    } else {
      blocks.push({ kind: 'single', item: it, no })
    }
  }
  return blocks
})

type GoalsCardBlock =
  | { kind: 'single'; item: IntakeItemView; no: number }
  | {
      kind: 'pair'
      lead: IntakeItemView
      mate: IntakeItemView | null
      title: string
      no: number
    }

/** 诉求目标题卡渲染块：数值题成对并排，其余单卡 */
const goalsCardBlocks = computed(() => {
  const blocks: GoalsCardBlock[] = []
  let no = 0
  for (const it of currentVisibleItems.value) {
    if (shouldSkipGoalsPairSecond(it.field)) continue
    no += 1
    if (isGoalsPairLead(it.field)) {
      blocks.push({
        kind: 'pair',
        lead: it,
        mate: goalsPairMate(it.field),
        title: goalsPairTitleForField(it.field),
        no,
      })
    } else {
      blocks.push({ kind: 'single', item: it, no })
    }
  }
  return blocks
})

function cardFieldLabel(it: IntakeItemView) {
  if (isGoalsCard.value) return goalsFieldLabel(it)
  if (isBasicProfileCard.value) return basicFieldLabel(it)
  return stdFieldLabel(it)
}

function copyMobileToWechat() {
  const mobile = String(answers['profile.mobile'] ?? '').trim()
  if (!mobile || status.value !== 'DRAFT') return
  setAnswer('profile.wechatId', mobile)
}

/** 基础信息：当前引导填写的题（未填优先，其次待确认） */
const basicGuideField = ref('')

function firstBasicGuideField(): string {
  const items = currentVisibleItems.value
  for (const it of items) {
    if (!isFilled(it.field)) return it.field
  }
  for (const it of items) {
    if (fieldConfirmStatus(it.field) === 'pending') return it.field
  }
  return ''
}

/** 仅在目标题不在视野内时轻推一下；答题切换不抢焦点、不用 smooth 滚动 */
async function scrollBasicGuide(field: string, mode: 'soft' | 'force' = 'soft') {
  if (!field) return
  await nextTick()
  const el = document.querySelector(`[data-intake-field="${CSS.escape(field)}"]`) as HTMLElement | null
  if (!el) return
  const rect = el.getBoundingClientRect()
  const pad = 96
  const inView = rect.top >= pad && rect.bottom <= window.innerHeight - pad
  if (mode === 'soft' && inView) return
  el.scrollIntoView({ behavior: 'auto', block: mode === 'force' ? 'center' : 'nearest' })
}

function syncBasicGuide(opts?: { scroll?: boolean | 'soft' | 'force'; fromField?: string }) {
  if (!isCardModule.value || status.value !== 'DRAFT') {
    basicGuideField.value = ''
    return
  }
  const next = firstBasicGuideField()
  const changed = basicGuideField.value !== next
  basicGuideField.value = next
  const scrollMode = opts?.scroll === true ? 'force' : opts?.scroll
  if (scrollMode && next && (changed || opts?.fromField)) {
    void scrollBasicGuide(next, scrollMode)
  }
}

function advanceBasicGuide(fromField: string) {
  if (!isCardModule.value) return
  // 同步改高亮，避免 nextTick + smooth 滚动造成「卡一下」
  const done = isFilled(fromField) && fieldConfirmStatus(fromField) !== 'pending'
  if (basicGuideField.value === fromField && done) {
    syncBasicGuide({ scroll: 'soft', fromField })
    return
  }
  if (!basicGuideField.value) syncBasicGuide({ scroll: 'soft' })
}

function metricShortLabel(label: string, field?: string) {
  if (field === 'metric.BLOOD_PRESSURE_SYS' || field === 'goal.targetBpSys') return '收缩压'
  if (field === 'metric.BLOOD_PRESSURE_DIA' || field === 'goal.targetBpDia') return '舒张压'
  // 「血压：高压（收缩压）」这类不要裁成同名「血压」
  const clinical = String(label || '').match(/（\s*(收缩压|舒张压)\s*）/)
  if (clinical) return clinical[1]
  return label.replace(/（[\s\S]*$/, '').replace(/：[\s\S]*$/, '')
}

function metricFlag(field: string) {
  if (!isFilled(field)) return '待填写'
  if (isDirty(field)) return '已修改'
  if (isPrefillTone(field)) return '待确认'
  return '已填写'
}

function metricSourceLine(field: string) {
  const cell = prefill.value[field]
  if (!cell || isAnswerEmpty(cell.value)) {
    return isFilled(field) ? '来源：本次填写' : '还没有带来源的测量记录'
  }
  const when = String(cell.recordedAt || '').slice(0, 10)
  const src = formatPrefillSource(cell.sourceBizCode)
  return when ? `来源：${src} · ${when}` : `来源：${src}（无测量时间）`
}

const bmi = computed(() => calcBmi(answers['metric.HEIGHT'], answers['metric.WEIGHT']))

const bmiBand = computed(() => {
  const v = bmi.value
  if (v == null) return null
  if (v < 18.5) return { label: '偏瘦', tone: 'warn' as const }
  if (v < 24) return { label: '正常', tone: 'ok' as const }
  if (v < 28) return { label: '超重', tone: 'warn' as const }
  return { label: '肥胖', tone: 'danger' as const }
})

/** 按身高推算 BMI 18.5–23.9 体重区间 */
const healthyWeightRange = computed(() => {
  const h = Number(answers['metric.HEIGHT'])
  if (!Number.isFinite(h) || h < 100) return null
  const m = h / 100
  return {
    min: Math.round(18.5 * m * m * 10) / 10,
    max: Math.round(23.9 * m * m * 10) / 10,
  }
})

const targetBmi = computed(() => calcBmi(answers['metric.HEIGHT'], answers['goal.targetWeightKg']))

const targetBmiBand = computed(() => {
  const v = targetBmi.value
  if (v == null) return null
  if (v < 18.5) return { label: '目标偏瘦', tone: 'danger' as const }
  if (v < 24) return { label: '目标在健康区', tone: 'ok' as const }
  if (v < 28) return { label: '目标仍超重', tone: 'warn' as const }
  return { label: '目标仍肥胖', tone: 'warn' as const }
})

/** 减重方向下目标体重 ≥ 当前体重（答卷矛盾） */
const lossTargetNotLower = computed(() => {
  const mode = String(answers['goal.mode'] ?? '').trim().toUpperCase()
  if (mode !== 'LOSS' && mode !== 'WEIGHT_LOSS' && mode !== 'FAT_LOSS') return false
  const cur = Number(answers['metric.WEIGHT'])
  const tgt = Number(answers['goal.targetWeightKg'])
  if (!Number.isFinite(cur) || cur <= 0 || !Number.isFinite(tgt) || tgt <= 0) return false
  return tgt >= cur - 0.05
})

const SUSPECT_METRIC_FIELDS = [
  'metric.WAIST',
  'metric.BLOOD_PRESSURE_SYS',
  'metric.BLOOD_PRESSURE_DIA',
  'goal.targetBpDia',
  'goal.targetBpSys',
  'goal.targetHba1c',
  'goal.targetFpg',
  'goal.targetWeightKg',
] as const

const highlightHits = computed(() => {
  // 本地可判定的题跟 answers 即时联动；computed 类规则仍保留服务端结果
  const base = mergeLiveHighlights(modules.value, answers, serverHighlights.value)
  const extra: IntakeHighlightHit[] = []
  for (const field of SUSPECT_METRIC_FIELDS) {
    const reason = metricAnomaly(field)
    if (!reason) continue
    if (base.some((h) => h.field === field)) continue
    const severity =
      field === 'goal.targetWeightKg' && lossTargetConflictMessage() ? 'BLOCK' : 'CAUTION'
    extra.push({
      field,
      label: shortFieldTitle(field),
      severity,
      planEffect: reason,
    })
  }
  return extra.length ? [...extra, ...base] : base
})

/** 砍掉括号说明，得到健管师可读的短题名 */
function shortFieldTitle(field: string, hitLabel?: string | null) {
  return labelOf(field, hitLabel)
    .replace(/（[^）]*）/g, '')
    .replace(/\([^)]*\)/g, '')
    .trim()
}

type CheckAction = {
  key: string
  field: string
  title: string
  detail: string
  cta: string
  tone: 'danger' | 'warn' | 'info'
}

/** 提交确认：把高亮翻译成「待办卡片」，避免数据库报错体 */
const checkActions = computed((): CheckAction[] => {
  const seen = new Set<string>()
  const out: CheckAction[] = []
  for (const h of highlightHits.value) {
    if (!h.field || seen.has(h.field)) continue
    seen.add(h.field)
    out.push(toCheckAction(h))
  }
  return out
})

function toCheckAction(h: IntakeHighlightHit): CheckAction {
  const field = h.field
  const short = shortFieldTitle(field, h.label)
  const raw = String(h.planEffect || h.followUp || '').trim()
  const value = answers[field]
  const num = asMetric(value)
  const sev = String(h.severity || '').toUpperCase()
  const tone: CheckAction['tone'] =
    sev === 'BLOCK' || sev === 'REFER' ? 'danger' : sev === 'CAUTION' ? 'warn' : 'info'

  if (field === 'metric.WAIST') {
    return {
      key: field,
      field,
      title: '腰围数据异常',
      detail:
        num != null
          ? `${num}cm 与体重/BMI 不匹配，请重新测量`
          : raw || '与体重/BMI 不匹配，请重新测量',
      cta: '去修改',
      tone: 'danger',
    }
  }
  if (field === 'goal.targetBpDia') {
    return {
      key: field,
      field,
      title: '舒张压目标不合理',
      detail: num != null ? `当前目标 ${num}mmHg 过低，请修正` : raw || '目标值不合理，请修正',
      cta: '去修改',
      tone: 'danger',
    }
  }
  if (field === 'goal.targetBpSys') {
    return {
      key: field,
      field,
      title: '收缩压目标不合理',
      detail: num != null ? `当前目标 ${num}mmHg 异常，请修正` : raw || '目标值不合理，请修正',
      cta: '去修改',
      tone: 'danger',
    }
  }
  if (field === 'goal.targetHba1c') {
    return {
      key: field,
      field,
      title: '糖化目标值不合理',
      detail: num != null ? `当前设定 ${num}% 存在风险，请复核` : raw || '目标值不合理，请复核',
      cta: '去修改',
      tone: 'danger',
    }
  }
  if (field === 'goal.targetFpg') {
    return {
      key: field,
      field,
      title: '空腹血糖目标不合理',
      detail: num != null ? `当前目标 ${num}mmol/L 异常，请修正` : raw || '目标值不合理，请修正',
      cta: '去修改',
      tone: 'danger',
    }
  }
  if (field === 'goal.targetWeightKg') {
    const conflict = lossTargetConflictMessage()
    return {
      key: field,
      field,
      title: conflict ? '减重目标与当前体重矛盾' : '目标体重不合理',
      detail: conflict || raw || '请修正目标体重',
      cta: '去修改',
      tone: 'danger',
    }
  }
  if (field.startsWith('basic.') || field.startsWith('medication.') || field.startsWith('disease.')) {
    const detail = stripEchoLabel(raw, short) || '请确认用药与监测习惯，防低血糖'
    return {
      key: field,
      field,
      title: short || '疾病与用药',
      detail,
      cta: '去核对',
      tone: tone === 'danger' ? 'danger' : 'info',
    }
  }
  return {
    key: field,
    field,
    title: short.endsWith('异常') || short.endsWith('不合理') ? short : `${short}需核对`,
    detail: stripEchoLabel(raw, short) || '请核对后继续',
    cta: '去修改',
    tone,
  }
}

/** 去掉「字段名数据异常：」这类重复前缀 */
function stripEchoLabel(text: string, label: string) {
  if (!text) return ''
  let t = text
  if (label) {
    t = t.replace(new RegExp(`^${escapeReg(label)}(数据异常)?[：:]\\s*`), '')
    t = t.replace(new RegExp(escapeReg(label), 'g'), '').replace(/\s{2,}/g, ' ')
  }
  return t
    .replace(/^数据异常[：:]\s*/, '')
    .replace(/请修正后再生成方案[。.]?$/, '')
    .trim()
}

function escapeReg(s: string) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

const skippedRiskFields = ref<string[]>([])
/** 两处「去补录」各自记住上次停住的题，再点时从后面接着找。 */
const riskCursor = ref('')
const staffCursor = ref('')
const riskCursorEnded = ref(false)
const staffCursorEnded = ref(false)

const riskUnasked = computed(() => {
  const list: IntakeItemView[] = []
  for (const m of modules.value) {
    if (!matchShowIf(m.showIf, answers)) continue
    for (const it of m.items) {
      if (!itemVisible(it)) continue
      if (skippedRiskFields.value.includes(it.field)) continue
      if ((it.highlights?.length || 0) === 0) continue
      if (!isFilled(it.field)) list.push(it)
    }
  }
  return list
})

function flatVisibleFields() {
  const out: string[] = []
  for (const mod of modules.value) {
    if (!matchShowIf(mod.showIf, answers)) continue
    for (const it of mod.items) {
      if (!itemVisible(it)) continue
      out.push(it.field)
    }
  }
  return out
}

function pickOpen(open: string[], advance: boolean, cursor: { value: string }) {
  if (!open.length) return ''
  if (!advance || !cursor.value) {
    cursor.value = open[0]
    return open[0]
  }
  const order = flatVisibleFields()
  const start = order.indexOf(cursor.value)
  const pool = start < 0 ? order : order.slice(start + 1)
  const next = pool.find((field) => open.includes(field)) || ''
  if (next) cursor.value = next
  return next
}

/** 最近一次跳转定位的题目，用来判断当前是否还停在该类缺项上 */
const lastJumpField = ref('')

/**
 * 点击「必填未齐 / 影响方案」：
 * - 当前不在这类缺项上（例如刚从另一类跳转过来）时，重新定位到仍未填的那道题
 * - 已经停在这类缺项上时，再点才跳到下一道；到末尾则回到第一道并提示
 */
function pickOpenForAlert(open: string[], cursor: { value: string }): { field: string; ended: boolean } {
  if (!open.length) return { field: '', ended: false }
  const sitting = open.includes(lastJumpField.value)
  if (!sitting) {
    const field = cursor.value && open.includes(cursor.value) ? cursor.value : open[0]
    cursor.value = field
    return { field, ended: false }
  }
  const idx = Math.max(0, open.indexOf(lastJumpField.value))
  if (idx + 1 < open.length) {
    const field = open[idx + 1]
    cursor.value = field
    return { field, ended: false }
  }
  cursor.value = open[0]
  return { field: open[0], ended: open.length > 1 || true }
}

function questionLead(label?: string) {
  const text = label || ''
  return text.replace(/\s*[（(][^）)]*[）)]\s*$/, '').trim() || text
}

function questionHint(label?: string) {
  const matched = (label || '').match(/[（(]([^）)]+)[）)]\s*$/)
  return matched?.[1] || ''
}

function shortRiskName(label?: string) {
  const s = (label || '')
    .replace(/[？?].*$/, '')
    .replace(/^平时/, '')
    .replace(/是哪种$/, '')
    .trim()
  return s || label || '未命名'
}

const riskNameHead = computed(() => {
  const names = [...new Set(riskUnasked.value.map((it) => shortRiskName(it.label)))]
  return names.slice(0, 3).join('、')
})

const riskFieldSet = computed(() => new Set(riskUnasked.value.map((it) => it.field)))

function isRiskGap(field: string) {
  return riskFieldSet.value.has(field)
}

function moduleTitleOf(field: string) {
  for (const m of visibleModules.value) {
    if (m.items.some((it) => it.field === field)) return m.title
  }
  for (const m of modules.value) {
    if (m.items.some((it) => it.field === field)) return m.title
  }
  return ''
}

/** 当前模块里还会影响方案的缺题排在前面 */
const riskPanelItems = computed(() => {
  const here = new Set(currentModule.value?.items.map((it) => it.field) || [])
  return [...riskUnasked.value]
    .sort((a, b) => Number(here.has(b.field)) - Number(here.has(a.field)))
    .slice(0, 5)
})

function dismissPasteHint() {
  showPasteHint.value = false
  sessionStorage.setItem(PASTE_HINT_KEY, '1')
}

function goFirstRisk(advance = true) {
  const open = riskUnasked.value.map((it) => it.field)
  if (!open.length) return
  if (!advance) {
    const field = open[0]
    riskCursor.value = field
    riskCursorEnded.value = false
    jumpToField(field)
    return
  }
  const hit = pickOpenForAlert(open, riskCursor)
  if (!hit.field) return
  if (hit.ended) ElMessage.info('已到底，已回到第一道待补录题')
  else riskCursorEnded.value = false
  jumpToField(hit.field)
}

function skipRiskQuestion(field: string) {
  if (!skippedRiskFields.value.includes(field)) {
    skippedRiskFields.value = [...skippedRiskFields.value, field]
  }
  riskCursor.value = field
  const open = riskUnasked.value.map((it) => it.field)
  const next = pickOpen(open, true, riskCursor)
  if (!next) {
    riskCursorEnded.value = true
    ElMessage.info('已到底，暂无更多待补录项')
    return
  }
  jumpToField(next)
}

function goNextModule() {
  const mod = currentModule.value
  const missing = mod?.items.find((it) => itemVisible(it) && itemRequired(it) && !isFilled(it.field))
  const riskHere = mod?.items.filter((it) => isRiskGap(it.field)).map((it) => it.field) || []
  if (missing && status.value === 'DRAFT') {
    requiredHoldFields.value = [missing.field]
    ElMessage.warning('请先完成必填项后再进入下一模块')
    flashRiskFields([missing.field, ...riskHere])
    void focusQuestion(missing.field)
    return
  }
  requiredHoldFields.value = []
  if (mod && riskHere.length && status.value === 'DRAFT' && !riskLeavePassed.has(mod.code)) {
    riskLeavePassed.add(mod.code)
    ElMessage.warning('这几题会影响到方案，还没填。如果暂时不清楚也可以先跳过，再点一次就进入下一模块')
    flashRiskFields(riskHere)
    void focusQuestion(riskHere[0])
    return
  }
  const i = currentModuleIndex.value
  if (i >= 0 && i < visibleModules.value.length - 1) {
    activeModule.value = visibleModules.value[i + 1].code
  }
}

const RISK_BUCKET: Record<string, string> = {
  BODY_MEASURE: '健康体征',
  DM_CLINICAL: '健康体征',
  HTN_CLINICAL: '健康体征',
  GOALS_PREFERENCE: '健康体征',
  WL_WEIGHT_HISTORY: '健康体征',
  MEDICAL_HISTORY: '用药与病史',
  ALLERGY_DIET_RESTRICTION: '用药与病史',
  FAMILY_HISTORY: '用药与病史',
  WOMEN_HEALTH: '用药与病史',
  WL_RISK_SCREEN: '用药与病史',
  BASIC_PROFILE: '生活方式',
  DIET_BEHAVIOR: '生活方式',
  EXERCISE_BEHAVIOR: '生活方式',
  SLEEP_SUBSTANCE: '生活方式',
  PSYCH_BASE: '生活方式',
}

const riskGroups = computed(() => {
  const buckets = new Map<string, IntakeItemView[]>()
  for (const it of riskUnasked.value) {
    let code = ''
    for (const mod of modules.value) {
      if (mod.items.some((item) => item.field === it.field)) {
        code = mod.code
        break
      }
    }
    const title = RISK_BUCKET[code] || '其他'
    const list = buckets.get(title) || []
    list.push(it)
    buckets.set(title, list)
  }
  return ['健康体征', '用药与病史', '生活方式', '其他']
    .filter((title) => buckets.has(title))
    .map((title) => ({ title, items: buckets.get(title) || [] }))
})

async function fillFirstRiskFromSummary() {
  summaryOpen.value = false
  if (hydrated.value && status.value === 'DRAFT' && responseId.value) {
    scheduleSave.cancel()
    await persistDraft()
  }
  riskCursor.value = ''
  riskCursorEnded.value = false
  goFirstRisk(false)
}

/** 底部勾选旁：展开并滚到「还会影响方案」列表，让人知道「这几题」指什么 */
async function revealUnaskedRisks() {
  riskListOpen.value = true
  await nextTick()
  const el = document.getElementById('intake-sum-risks')
  el?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

/** 档案脏生日（如 1875）不直接展示，避免确认页「时间倒流」 */
function isAbsurdBirthdayValue(raw: unknown): boolean {
  const iso = String(raw ?? '').trim().slice(0, 10)
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso)) return false
  if (iso < '1900-01-01') return true
  const age = ageYearsFromBirthday(iso)
  return age == null || age > 120
}

function pushChangeRow(
  rows: Array<{
    field: string
    label: string
    from: unknown
    to: unknown
    fromText: string
    toText: string
    fromAbsurd: boolean
    source?: string
  }>,
  field: string,
  fromVal: unknown,
  toVal: unknown,
  source?: string,
) {
  if (isAnswerEmpty(fromVal) && isAnswerEmpty(toVal)) return
  if (valuesEqual(fromVal, toVal)) return
  if (isAnswerEmpty(toVal)) return
  const absurd = field === 'profile.birthday' && isAbsurdBirthdayValue(fromVal)
  const fromText = absurd
    ? ''
    : isAnswerEmpty(fromVal)
      ? ''
      : displayAnswer(field, fromVal)
  const toText = displayAnswer(field, toVal)
  if (!absurd && fromText === toText) return
  if (!absurd && (fromText === '—' || fromText === '-')) {
    rows.push({
      field,
      label: shortFieldTitle(field),
      from: fromVal,
      to: toVal,
      fromText: '',
      toText,
      fromAbsurd: false,
      source,
    })
    return
  }
  rows.push({
    field,
    label: shortFieldTitle(field),
    from: fromVal,
    to: toVal,
    fromText,
    toText,
    fromAbsurd: absurd,
    source,
  })
}

const changeRows = computed(() => {
  const rows: Array<{
    field: string
    label: string
    from: unknown
    to: unknown
    fromText: string
    toText: string
    fromAbsurd: boolean
    source?: string
  }> = []
  for (const [field, cell] of Object.entries(prefill.value)) {
    let fromVal = cell?.value
    // 脏生日被清掉后，用 scrubbed 值做对照（展示时再脱敏为「原始档案异常」）
    if (
      field === 'profile.birthday' &&
      isAnswerEmpty(fromVal) &&
      scrubbedBirthdayFrom.value &&
      !isAnswerEmpty(answers[field])
    ) {
      fromVal = scrubbedBirthdayFrom.value
    }
    pushChangeRow(rows, field, fromVal, answers[field], formatPrefillSource(cell?.sourceBizCode))
  }
  // 预填里没有生日、但清掉了脏生日又填了新值
  if (
    !rows.some((r) => r.field === 'profile.birthday') &&
    scrubbedBirthdayFrom.value &&
    !isAnswerEmpty(answers['profile.birthday'])
  ) {
    pushChangeRow(
      rows,
      'profile.birthday',
      scrubbedBirthdayFrom.value,
      answers['profile.birthday'],
      '档案资料',
    )
  }
  return rows
})

const hasAiSummary = computed(() => !isAnswerEmpty(answers[FIELD_STAFF_AI_SUMMARY]))
const appealFilled = computed(() => !isAnswerEmpty(answers['goal.primaryAppeal']))
const aiSummaryParsed = computed(() =>
  parseIntakeAiSummaryText(clarifyUncollectedAppeal(answers[FIELD_STAFF_AI_SUMMARY], appealFilled.value)),
)
const consentReady = computed(
  () => isFilled('consent.sensitiveHealth') && isFilled('consent.method'),
)
const incompleteRequiredModules = computed(() => {
  const rows: { code: string; title: string }[] = []
  for (const mod of visibleModules.value) {
    if (mod.code === 'INTAKE_AI_SUMMARY') continue
    const missing = mod.items.some((it) => itemVisible(it) && itemRequired(it) && !isFilled(it.field))
    if (missing) rows.push({ code: mod.code, title: mod.title })
  }
  return rows
})
const showAiSummaryBlocks = computed(() => hasParsedIntakeAiSummary(aiSummaryParsed.value))
/** 已提交后的案头总结默认收起，作历史快照；避免与后续管理方案 rationale/summary 重复铺开 */
const aiSummaryCollapsedByDefault = computed(() => status.value === 'SUBMITTED' && showAiSummaryBlocks.value)
const aiSummarySnapshotOpen = ref(false)
watch(
  () => status.value,
  (s) => {
    if (s === 'SUBMITTED') aiSummarySnapshotOpen.value = false
  },
)

/** 正式首诊须有总结正文；待补问卷仍可选 */
const canSubmit = computed(
  () =>
    status.value === 'DRAFT' &&
    (isSupplement.value || hasAiSummary.value) &&
    ((localCompleteness.value.requiredMissing?.length || 0) === 0 ||
      (allowIncompleteSubmit.value && consentReady.value)),
)

const openingSummary = ref(false)
/** 去提交时因总结为空而自动生成——专用遮罩文案 */
const finalSummaryGenerating = ref(false)

function applyView(view: QuestionnaireResponseView, seedAnswers: boolean) {
  responseId.value = view.id
  status.value = view.status || 'DRAFT'
  responseChannel.value = view.channel || null
  responseFilledByType.value = view.filledByType || null
  programCode.value = (view.programCode as IntakeProgramCode) || 'NONE'
  modules.value = view.modules || []
  prefill.value = (view.prefill || {}) as Record<string, IntakePrefillCell>
  completeness.value = view.completeness || {}
  serverHighlights.value = view.highlights || []
  void loadIntakeOptionMaps(view.modules).then((maps) => {
    optionMaps.value = maps
  })

  if (seedAnswers) {
    const saved = view.answers || {}
    const savedHas = Object.values(saved).some((v) => !isAnswerEmpty(v))
    pendingInit.value = !!props.workbench && !savedHas && !isSupplement.value
    initApplied.value = !pendingInit.value
    appliedWorkbenchSource.value = null
    const wb = view.completeness?.workbench
    if (props.workbench && wb && typeof wb === 'object') {
      workbenchUi.value = {
        stage: wb.stage,
        source: wb.source,
        module: wb.module,
        quick: wb.quick,
        importText: wb.importText,
      }
      if (typeof wb.quick === 'boolean') quickMode.value = wb.quick
    }
    const merged = pendingInit.value ? { ...saved } : mergePrefillIntoAnswers(saved, prefill.value)
    Object.keys(answers).forEach((k) => delete answers[k])
    Object.assign(answers, merged)
    // 核心诉求改为多选：历史单码字符串归一成数组
    if (typeof answers['goal.primaryAppeal'] === 'string' && answers['goal.primaryAppeal']) {
      answers['goal.primaryAppeal'] = [answers['goal.primaryAppeal']]
    }
    // 待补：管理方向/性别以预填为准，避免草稿改窄后藏模块，和「N 项待补」对不上
    if (isSupplement.value) {
      const tracks = prefill.value['goal.careTracks']?.value
      if (!isAnswerEmpty(tracks)) answers['goal.careTracks'] = tracks
      const gender = prefill.value['profile.gender']?.value
      if (!isAnswerEmpty(gender)) answers['profile.gender'] = gender
    }
    // 正式首诊：不默认勾选减重；管理方向由健管师点选，或按诉求/病史提示后采纳
  }
  dropImpossibleBirthday()

  syncProgramFromTracks()
  const preferred = (props.startModule || '').trim()
  if (!activeModule.value) {
    if (preferred && visibleModules.value.some((m) => m.code === preferred)) {
      activeModule.value = preferred
    } else {
      activeModule.value = visibleModules.value[0]?.code || modules.value[0]?.code || ''
    }
  } else if (!visibleModules.value.some((m) => m.code === activeModule.value)) {
    activeModule.value = visibleModules.value[0]?.code || modules.value[0]?.code || ''
  }
  const remembered = workbenchUi.value.module
  if (seedAnswers && remembered && visibleModules.value.some((m) => m.code === remembered)) {
    activeModule.value = remembered
  }
}

let scrubbedBirthday = false
/** 被清掉的档案脏生日，变更对照里用来显示「旧 → 新」 */
const scrubbedBirthdayFrom = ref('')

/** 1900 年以前的生日无法用于年龄判断，打开问卷时清掉，避免停在界面上。 */
function dropImpossibleBirthday() {
  const raw = String(answers['profile.birthday'] ?? '').trim()
  if (raw && raw < '1900-01-01') {
    scrubbedBirthdayFrom.value = raw.slice(0, 10)
    answers['profile.birthday'] = ''
    scrubbedBirthday = true
  }
  const cell = prefill.value['profile.birthday']
  const pref = cell ? String(cell.value ?? '').trim() : ''
  if (pref && pref < '1900-01-01') {
    if (!scrubbedBirthdayFrom.value) scrubbedBirthdayFrom.value = pref.slice(0, 10)
    cell.value = ''
  }
}

function syncProgramFromTracks() {
  programCode.value = primaryProgramFromTracks(careTracks.value, answers['goal.primaryAppeal'])
}

function setCareTracks(next: IntakeProgramCode[], persist = true) {
  answers['goal.careTracks'] = careTracksAnswerValue(next)
  syncProgramFromTracks()
  if (!visibleModules.value.some((m) => m.code === activeModule.value)) {
    activeModule.value = visibleModules.value[0]?.code || ''
  }
  if (persist && hydrated.value && status.value === 'DRAFT') {
    scheduleSave.cancel()
    void persistDraft()
  }
}

function adoptIllnessTrackHints() {
  const merged = [...careTracks.value]
  for (const t of illnessTrackHints.value) {
    if (!merged.includes(t as Exclude<IntakeProgramCode, 'NONE'>)) {
      merged.push(t as Exclude<IntakeProgramCode, 'NONE'>)
    }
  }
  setCareTracks(merged)
}

async function loadPatientName() {
  try {
    const res = await api<{ data: { displayName?: string } }>(`/api/b/v1/patients/${peopleId.value}`)
    patientName.value = res.data?.displayName || peopleId.value
  } catch {
    patientName.value = peopleId.value
  }
}

async function bootstrap() {
  if (!peopleId.value) return
  loading.value = true
  hydrated.value = false
  aiSummaryAutoTried = false
  aiSummaryMeta.value = null
  aiSummaryEditRaw.value = false
  clearFocusTimer()
  focusedField.value = ''
  try {
    await loadPatientName()
    const view = isSupplement.value
      ? await openIntakeSupplement(peopleId.value, { channel: 'PHONE' })
      : await openIntake(peopleId.value, {
          // 不传 programCode：续开草稿保留原选择；新建不默认减重
          followupRecordId: followupRecordId.value,
          channel: 'PHONE',
        })
    if (isSupplement.value) {
      quickMode.value = false
    }
    scrubbedBirthday = false
    scrubbedBirthdayFrom.value = ''
    applyView(view, true)
    hydrated.value = true
    if (scrubbedBirthday) void persistDraft()
    publishCheckpoint()
    publishProfileDraft()
    const wb = workbenchUi.value
    emit('ready', {
      hasSavedAnswers: Object.values(view.answers || {}).some((v) => !isAnswerEmpty(v)),
      awaitingStaffConfirm: awaitingStaffConfirm.value,
      failed: false,
      pendingInit: pendingInit.value,
      restored:
        wb.stage || wb.source || wb.importText
          ? { stage: wb.stage, source: wb.source, importText: wb.importText }
          : null,
    })
  } catch (e) {
    ElMessage.error((e as Error).message || (isSupplement.value ? '打开待补问卷失败' : '打开首诊问卷失败'))
    emit('ready', { hasSavedAnswers: false, awaitingStaffConfirm: false, failed: true })
  } finally {
    loading.value = false
  }
}

async function persistDraft() {
  if (!responseId.value || status.value !== 'DRAFT' || !hydrated.value) return
  saving.value = true
  saveError.value = ''
  try {
    const view = await saveIntakeDraft(responseId.value, {
      answers: { ...answers },
      programCode: programCode.value,
      channel: 'PHONE',
      workbench: props.workbench
        ? {
            stage: workbenchUi.value.stage,
            source: workbenchUi.value.source,
            module: activeModule.value,
            quick: quickMode.value,
            importText: workbenchUi.value.importText || '',
          }
        : undefined,
    })
    applyView(view, false)
    completeness.value = view.completeness || completeness.value
    serverHighlights.value = view.highlights || []
    lastSavedAt.value = new Date()
  } catch (e) {
    saveError.value = (e as Error).message || '网络错误'
  } finally {
    saving.value = false
  }
}

const scheduleSave = debounce(() => {
  void persistDraft()
}, 2000)

watch(
  answers,
  () => {
    if (!hydrated.value || status.value !== 'DRAFT') return
    scheduleSave()
  },
  { deep: true },
)

watch(
  () => answers['goal.careTracks'],
  () => {
    if (!hydrated.value || status.value !== 'DRAFT') return
    syncProgramFromTracks()
    if (!visibleModules.value.some((m) => m.code === activeModule.value)) {
      activeModule.value = visibleModules.value[0]?.code || ''
    }
  },
  { deep: true },
)

watch(
  () => answers['goal.primaryAppeal'],
  (appeal, prev) => {
    if (!hydrated.value || status.value !== 'DRAFT' || appeal === prev) return
    const suggested = suggestedCareTracksFromAppeal(appeal)
    if (!suggested.length) return
    // 仅在尚未勾选任何方向，或当前方向完全不含建议项时，自动补上建议方向
    const cur = careTracks.value
    if (!cur.length || suggested.some((s) => !cur.includes(s as Exclude<IntakeProgramCode, 'NONE'>))) {
      const merged = [...cur]
      for (const s of suggested) {
        if (!merged.includes(s as Exclude<IntakeProgramCode, 'NONE'>)) {
          merged.push(s as Exclude<IntakeProgramCode, 'NONE'>)
        }
      }
      answers['goal.careTracks'] = careTracksAnswerValue(merged)
      syncProgramFromTracks()
    }
  },
)

watch(quickMode, () => {
  if (!visibleModules.value.some((m) => m.code === activeModule.value)) {
    activeModule.value = visibleModules.value[0]?.code || ''
  }
})

watch(visibleModules, (mods) => {
  if (!mods.some((m) => m.code === activeModule.value)) {
    activeModule.value = mods[0]?.code || ''
  }
})

/** 按显示条件仍在的模块（不受快速/完整切换影响）。取消勾选只藏模块，答案留在草稿里。 */
const shownModuleKey = computed(() =>
  modules.value
    .filter((m) => {
      if (isSupplement.value) return m.items.length > 0
      if (!matchShowIf(m.showIf, answers)) return false
      return m.items.some((it) => matchShowIf(it.showIf, answers))
    })
    .map((m) => m.code)
    .join('|'),
)

watch(shownModuleKey, (now, prev) => {
  if (!hydrated.value || status.value !== 'DRAFT' || prev == null) return
  const next = new Set(now.split('|').filter(Boolean))
  const removed = prev.split('|').filter((code) => code && !next.has(code))
  const titles: string[] = []
  for (const code of removed) {
    const mod = modules.value.find((m) => m.code === code)
    if (!mod) continue
    if (mod.items.some((it) => isFilled(it.field))) titles.push(mod.title)
  }
  if (!titles.length) return
  ElMessage({
    message: `已移除${titles.join('、')}模块，相关已填数据将被清空。`,
    type: 'info',
    duration: 3200,
    grouping: true,
  })
})

function setAnswer(field: string, value: unknown) {
  if (field === 'goal.careTracks') {
    void setCareTracksAnswer(value)
    return
  }
  answers[field] = value
  if (confirmedPrefillFields.value[field]) {
    const next = { ...confirmedPrefillFields.value }
    delete next[field]
    confirmedPrefillFields.value = next
  }
  coachFromAnswer(field, value)
  if (
    field === 'profile.birthday' ||
    field === 'profile.displayName' ||
    field === 'profile.gender'
  ) {
    publishProfileDraft()
  }
  if (isCardModule.value) advanceBasicGuide(field)
}

function publishProfileDraft() {
  const birthday = String(answers['profile.birthday'] ?? '').trim().slice(0, 10)
  const displayName = String(answers['profile.displayName'] ?? '').trim()
  const gender = String(answers['profile.gender'] ?? '').trim()
  emit('profileDraft', {
    displayName: displayName || undefined,
    gender: gender || undefined,
    birthday: birthday && birthday >= '1900-01-01' ? birthday : birthday || undefined,
  })
}

/** 取消「由诉求关联」的管理方向时二次确认，避免用户以为系统瞎填后误点掉 */
async function setCareTracksAnswer(value: unknown) {
  if (status.value !== 'DRAFT') {
    answers['goal.careTracks'] = value
    return
  }
  const prev = careTracks.value
  const next = normalizeCareTracks(value)
  const removed = prev.filter((t) => !next.includes(t))
  const appealLinked = removed.filter(
    (t) => careTrackSource(t, answers['goal.primaryAppeal'], answers['basic.presentIllness']) === 'appeal',
  )
  if (appealLinked.length) {
    const message =
      appealLinked.length === 1
        ? careTrackDeselectConfirmMessage(appealLinked[0], answers['goal.primaryAppeal'])
        : appealLinked.map((t) => careTrackDeselectConfirmMessage(t, answers['goal.primaryAppeal'])).join('\n')
    try {
      await ElMessageBox.confirm(message, '确认调整管理方向', {
        type: 'warning',
        confirmButtonText: '仍不纳入',
        cancelButtonText: '保留',
      })
    } catch {
      return
    }
  }
  answers['goal.careTracks'] = careTracksAnswerValue(next)
  coachFromAnswer('goal.careTracks', answers['goal.careTracks'])
  if (isCardModule.value) advanceBasicGuide('goal.careTracks')
}

function restorePrefill(field: string) {
  const cell = prefill.value[field]
  if (!cell) return
  answers[field] = cell.value
  if (confirmedPrefillFields.value[field]) {
    const next = { ...confirmedPrefillFields.value }
    delete next[field]
    confirmedPrefillFields.value = next
  }
}

function goModule(code: string) {
  activeModule.value = code
}

function severityClass(sev?: string) {
  if (sev === 'BLOCK' || sev === 'REFER') return 'sev-danger'
  if (sev === 'CAUTION') return 'sev-warn'
  return 'sev-info'
}

function goGuardModule(code: string) {
  submitGuardOpen.value = false
  activeModule.value = code
  void nextTick(() => {
    const mod = visibleModules.value.find((m) => m.code === code)
    const fields =
      mod?.items
        .filter((it) => isRiskGap(it.field) || (itemRequired(it) && !isFilled(it.field)))
        .map((it) => it.field) || []
    if (!fields.length) return
    flashRiskFields(fields)
    void focusQuestion(fields[0])
  })
}

async function openSummary() {
  if (status.value !== 'DRAFT' || openingSummary.value) return
  if (!isSupplement.value && incompleteRequiredModules.value.length) {
    allowIncompleteSubmit.value = false
    submitGuardOpen.value = true
    return
  }
  // 提前亮起「AI 正在总结…」，避免等弹窗逻辑跑完才有反馈
  if (!isSupplement.value) openingSummary.value = true
  try {
    await proceedSummary()
  } finally {
    openingSummary.value = false
  }
}

async function forceSubmitDespiteGaps() {
  if (!consentReady.value) {
    goGuardModule('CONSENT')
    return
  }
  allowIncompleteSubmit.value = true
  submitGuardOpen.value = false
  if (!isSupplement.value) openingSummary.value = true
  try {
    await proceedSummary()
  } finally {
    openingSummary.value = false
  }
}

async function proceedSummary() {
  if (status.value !== 'DRAFT') return
  // 未填风险题的确认放在「提交前确认」弹窗里勾选，不再单独弹一层
  await openSummaryDialog()
}

function backToRisk() {
  riskGuardOpen.value = false
  riskCursor.value = ''
  riskCursorEnded.value = false
  goFirstRisk(false)
}

async function confirmRiskSubmit() {
  if (!riskAck.value || openingSummary.value) return
  riskGuardOpen.value = false
  if (!isSupplement.value) openingSummary.value = true
  try {
    await openSummaryDialog()
  } finally {
    openingSummary.value = false
  }
}

async function openSummaryDialog() {
  if (status.value !== 'DRAFT') return
  endCheckTour()
  // 有未填风险题时必须在本弹窗重新勾选，按钮才可点
  riskAck.value = !riskUnasked.value.length
  // 正式首诊：总结为空时先自动生成再进确认，避免「去提交」直接放过空总结
  if (!isSupplement.value && (!requiredStillMissing() || allowIncompleteSubmit.value)) {
    if (isAnswerEmpty(answers[FIELD_STAFF_AI_SUMMARY])) {
      openingSummary.value = true
      finalSummaryGenerating.value = true
      try {
        await runAiSummary(true)
      } finally {
        finalSummaryGenerating.value = false
      }
      if (isAnswerEmpty(answers[FIELD_STAFF_AI_SUMMARY])) {
        ElMessage.warning('AI 总结尚未生成，请重试后再提交')
        return
      }
    }
  }
  summaryOpen.value = true
}

function jumpToAiSummary() {
  summaryOpen.value = false
  activeModule.value = 'INTAKE_AI_SUMMARY'
  void focusQuestion(FIELD_STAFF_AI_SUMMARY)
}

const requiredCursor = ref('')
const requiredCursorEnded = ref(false)

/** 顶部 / 侧栏入口：按序定位未填必收项，便于逐题补全 */
function goFirstRequiredMissing(advance = true) {
  const open = localCompleteness.value.requiredMissing || []
  if (!open.length) {
    ElMessage.success('必收项已填齐')
    requiredCursor.value = ''
    requiredCursorEnded.value = false
    return
  }
  if (!advance) {
    const field = open[0]
    requiredCursor.value = field
    requiredCursorEnded.value = false
    void jumpToField(field)
    return
  }
  const hit = pickOpenForAlert(open, requiredCursor)
  if (!hit.field) return
  if (hit.ended) ElMessage.info('已到底，已回到第一道必填题')
  else requiredCursorEnded.value = false
  void jumpToField(hit.field)
}

const requiredMissingCount = computed(() => localCompleteness.value.requiredMissing?.length || 0)

/** 右侧快捷列表：当前模块的必填缺项优先 */
const requiredPanelItems = computed(() => {
  const missing = localCompleteness.value.requiredMissing || []
  if (!missing.length) return []
  const here = new Set(currentModule.value?.items.map((it) => it.field) || [])
  return [...missing]
    .sort((a, b) => Number(here.has(b)) - Number(here.has(a)))
    .slice(0, 6)
    .map((field) => ({
      field,
      label: labelOf(field),
      moduleTitle: moduleTitleOf(field),
    }))
})

const aiSummaryActionLabel = computed(() => {
  if (aiSummaryGenerating.value) return '正在生成…'
  if (requiredStillMissing()) {
    const c = localCompleteness.value
    return `请先完成必收项（${c.requiredDone || 0}/${c.requiredTotal || 0}）`
  }
  if (hasAiSummary.value) return ' 重新生成总结'
  return ' 点击生成 AI 总结'
})

const aiSummaryGenReady = computed(
  () =>
    status.value === 'DRAFT' &&
    !aiSummaryGenerating.value &&
    !requiredStillMissing() &&
    !hasAiSummary.value,
)

function clearFocusTimer() {
  if (focusClearTimer) {
    clearTimeout(focusClearTimer)
    focusClearTimer = null
  }
}

async function focusQuestion(field: string) {
  if (!field) return
  clearFocusTimer()
  focusedField.value = field
  await nextTick()
  await nextTick()
  // 模块切换后 DOM 可能再刷一帧
  await new Promise((r) => requestAnimationFrame(() => r(undefined)))
  const el = document.querySelector(`[data-intake-field="${CSS.escape(field)}"]`) as HTMLElement | null
  if (el) {
    el.scrollIntoView({ behavior: 'smooth', block: 'center' })
    const focusable = el.querySelector<HTMLElement>(
      'input, textarea, select, button, [tabindex]:not([tabindex="-1"])',
    )
    focusable?.focus({ preventScroll: true })
  }
  focusClearTimer = setTimeout(() => {
    if (focusedField.value === field) focusedField.value = ''
    focusClearTimer = null
  }, 2600)
}

const INTAKE_EXTRACT_TYPES = new Set(['ENUM', 'MULTI', 'NUMBER', 'TEXT', 'DATE', 'TIME', 'YEAR'])

function intakeExtractSchema() {
  const out: {
    code: string
    label: string
    type: string
    unit?: string | null
    min?: number | null
    max?: number | null
    options: { code: string; label: string }[]
  }[] = []
  if (!hydrated.value) return out
  for (const mod of modules.value) {
    if (!(isSupplement.value || matchShowIf(mod.showIf, answers))) continue
    for (const it of mod.items) {
      if (!itemExtractable(it)) continue
      const type = it.type || ''
      if (!INTAKE_EXTRACT_TYPES.has(type)) continue
      const options = (it.options ? optionMaps.value[it.options] || [] : []).slice(0, 40).map((opt) => ({
        code: opt.code,
        label: opt.label,
      }))
      if ((type === 'ENUM' || type === 'MULTI') && !options.length) continue
      out.push({
        code: it.field,
        label: it.label,
        type,
        unit: it.unit || null,
        min: it.min ?? null,
        max: it.max ?? null,
        options,
      })
      if (out.length >= 180) return out
    }
  }
  return out
}

type ExtractReviewRow = {
  id: string
  code: string
  label: string
  quote: string
  value: unknown
  baseline: unknown
  keptText: string
}

type ExtractConflict = {
  quote: string
  reason: string
}

const PASTE_HINT_KEY = 'healix.intakePasteHintDismissed'
const showPasteHint = ref(sessionStorage.getItem(PASTE_HINT_KEY) !== '1')
const extractReview = ref<ExtractReviewRow[] | null>(null)
const extractConflicts = ref<ExtractConflict[]>([])
const extractSourcesOpen = ref(false)
const extractApplying = ref(false)

const extractReviewGroups = computed(() => {
  const rows = extractReview.value || []
  const buckets = new Map<string, { title: string; order: number; rows: ExtractReviewRow[] }>()
  for (const row of rows) {
    const order = modules.value.findIndex((mod) => mod.items.some((it) => it.field === row.code))
    const title = moduleTitleOf(row.code) || '其他'
    const key = `${order}:${title}`
    let bucket = buckets.get(key)
    if (!bucket) {
      bucket = { title, order: order < 0 ? 999 : order, rows: [] }
      buckets.set(key, bucket)
    }
    bucket.rows.push(row)
  }
  return [...buckets.values()]
    .sort((a, b) => a.order - b.order)
    .map((group) => {
      const mod = modules.value[group.order]
      return {
        code: mod?.code || group.title,
        title: group.title,
        rows: [...group.rows].sort((a, b) => {
          const ia = mod?.items.findIndex((it) => it.field === a.code) ?? 0
          const ib = mod?.items.findIndex((it) => it.field === b.code) ?? 0
          return ia - ib
        }),
      }
    })
})

function extractSpreadLine(codes: string[]) {
  const counts = new Map<string, { title: string; order: number; n: number }>()
  for (const code of codes) {
    const order = modules.value.findIndex((mod) => mod.items.some((it) => it.field === code))
    if (order < 0) continue
    const mod = modules.value[order]
    if (!mod) continue
    const current = counts.get(mod.code)
    if (current) current.n += 1
    else counts.set(mod.code, { title: mod.title, order, n: 1 })
  }
  const parts = [...counts.values()]
    .sort((a, b) => a.order - b.order)
    .map((item) => `${item.title} ${item.n}`)
  return parts.length ? `涉及${parts.join('、')}` : ''
}

function extractValueOf(row: { code: string; archiveValue?: string | null; multi?: boolean }) {
  const item = fieldItemMap.value.get(row.code)
  if (!item) return row.archiveValue ?? ''
  if (row.multi || item.type === 'MULTI') {
    try {
      const parsed = JSON.parse(String(row.archiveValue || '[]'))
      return Array.isArray(parsed) ? parsed.map(String) : []
    } catch {
      return []
    }
  }
  if (item.type === 'NUMBER' || item.type === 'YEAR') {
    const n = Number(row.archiveValue)
    return Number.isFinite(n) ? n : null
  }
  return row.archiveValue ?? ''
}

function serializeExtractValue(code: string, value: unknown) {
  const item = fieldItemMap.value.get(code)
  if (item?.type === 'MULTI') return JSON.stringify(Array.isArray(value) ? value.map(String) : [])
  if (value == null) return ''
  return String(value)
}

function plainExtractText(value: unknown) {
  if (value == null || value === '') return ''
  if (Array.isArray(value)) return value.map(String).join('、')
  return String(value)
}

function openExtractReview(
  rows: { id: string; code: string; label?: string; quote?: string; archiveValue?: string | null; multi?: boolean }[],
  conflicts: ExtractConflict[] | string = [],
) {
  const drafts: ExtractReviewRow[] = []
  let hidden = 0
  for (const row of rows) {
    const item = fieldItemMap.value.get(row.code)
    if (!item) {
      hidden += 1
      continue
    }
    const value = extractValueOf(row)
    drafts.push({
      id: row.id,
      code: row.code,
      label: item.label || row.label || row.code,
      quote: row.quote || '',
      value,
      baseline: answers[row.code],
      keptText: plainExtractText(value),
    })
  }
  if (!drafts.length) {
    ElMessage.info('这些题当前问卷里不可见')
    return
  }
  if (hidden) ElMessage.info(`${hidden} 项当前还没显示，没有放进核对清单`)
  extractSourcesOpen.value = false
  extractApplying.value = false
  extractConflicts.value = Array.isArray(conflicts)
    ? conflicts.filter((item) => item && (item.quote || item.reason))
    : conflicts
      ? [{ quote: '', reason: conflicts }]
      : []
  extractReview.value = drafts
}

function closeExtractReview() {
  extractReview.value = null
  extractConflicts.value = []
  extractApplying.value = false
}

function settleExtractReview(ok: boolean) {
  extractApplying.value = false
  if (ok) {
    extractReview.value = null
    extractConflicts.value = []
  }
}

function conflictFor(row: ExtractReviewRow) {
  const rows = extractReview.value || []
  return extractConflicts.value.filter((item) => {
    const blob = `${item.reason || ''}${item.quote || ''}`
    if (!row.label || !blob.includes(row.label)) return false
    const owner = rows
      .filter((candidate) => candidate.label && blob.includes(candidate.label))
      .sort((a, b) => b.label.length - a.label.length)[0]
    return owner?.code === row.code
  })
}

function otherMention(row: ExtractReviewRow, hits: ExtractConflict[]) {
  const blob = hits.map((item) => `${item.reason || ''} ${item.quote || ''}`).join(' ')
  const kept = row.keptText
  const nums = blob.match(/\d+(?:\.\d+)?/g) || []
  return nums.find((num) => num !== kept && Number(num) !== Number(kept)) || ''
}

function conflictLine(row: ExtractReviewRow) {
  const hits = conflictFor(row)
  if (!hits.length) return ''
  const other = otherMention(row, hits)
  const name = row.label.length <= 8 ? row.label : '说法'
  if (row.keptText && other) {
    if (plainExtractText(row.value) === row.keptText) {
      return ` 原文提及两个${name}（${row.keptText}/${other}），当前保留 ${row.keptText}`
    }
    return ` 原文还提到另一个${name}：${other}`
  }
  const quote = hits.map((item) => item.quote).find(Boolean)
  if (quote) return ` 原文还有另一种说法：${quote}`
  const reason = hits.map((item) => item.reason).find(Boolean)
  return reason ? ` ${reason}` : ''
}

function restoreExtractRow(row: ExtractReviewRow) {
  row.value = row.baseline
}

async function discardExtractReview() {
  if (!extractReview.value?.length || extractApplying.value) return
  try {
    await ElMessageBox.confirm(
      `确认丢弃这 ${extractReview.value.length} 项提取数据吗？问卷里原有的答案不会改。`,
      '全部丢弃',
      { confirmButtonText: '丢弃', cancelButtonText: '继续核对', type: 'warning' },
    )
  } catch {
    return
  }
  extractApplying.value = true
  emit(
    'applyExtract',
    extractReview.value.map((row) => ({
      id: row.id,
      code: row.code,
      archiveValue: serializeExtractValue(row.code, row.value),
      discard: true,
    })),
  )
}

function confirmExtractReview() {
  if (!extractReview.value || extractApplying.value) return
  extractApplying.value = true
  emit(
    'applyExtract',
    extractReview.value.map((row) => ({
      id: row.id,
      code: row.code,
      archiveValue: serializeExtractValue(row.code, row.value),
      discard: isAnswerEmpty(row.value),
    })),
  )
}

function markAnswersAsAiParsed(fields: string[]) {
  if (!fields.length) return
  const now = new Date().toISOString()
  const next = { ...prefill.value }
  const confirmed = { ...confirmedPrefillFields.value }
  for (const field of fields) {
    const value = answers[field]
    if (isAnswerEmpty(value)) continue
    next[field] = {
      value,
      sourceBizCode: 'CHAT_EXTRACT',
      sourceClientCode: 'B_AGENT',
      updatedByType: 'AI',
      gmtModified: now,
      recordedAt: now,
    }
    delete confirmed[field]
  }
  prefill.value = next
  confirmedPrefillFields.value = confirmed
}

function applyChatExtract(
  rows: { code: string; archiveValue?: string | null; multi?: boolean }[],
  opts?: { markAi?: boolean },
) {
  const fields: string[] = []
  for (const row of rows) {
    const item = fieldItemMap.value.get(row.code)
    if (!item) continue
    let value: unknown = row.archiveValue ?? ''
    if (row.multi || item.type === 'MULTI') {
      try {
        const parsed = JSON.parse(String(row.archiveValue || '[]'))
        if (!Array.isArray(parsed)) continue
        value = parsed.map(String)
      } catch {
        continue
      }
    } else if (item.type === 'NUMBER' || item.type === 'YEAR') {
      const n = Number(row.archiveValue)
      if (!Number.isFinite(n)) continue
      value = n
    }
    setAnswer(row.code, value)
    fields.push(row.code)
  }
  if (!fields.length) {
    ElMessage.info('这些题当前问卷里不可见，没有写入')
    return
  }
  if (opts?.markAi !== false) markAnswersAsAiParsed(fields)
  const first = fields[0]!
  for (const mod of modules.value) {
    if (!mod.items.some((it) => it.field === first)) continue
    const item = mod.items.find((it) => it.field === first)
    if (item && !levelAllowed(item.level)) quickMode.value = false
    activeModule.value = mod.code
    break
  }
  void focusQuestion(first)
}

/** 关确认弹窗 → 切模块 → 滚到题目并高亮（等遮罩收起再定位，避免「去修改」点了没反应） */
async function jumpToField(field: string, opts?: { waitDialog?: boolean; flashAll?: string[] }) {
  if (!field) return
  lastJumpField.value = field
  const needWait = opts?.waitDialog !== false && (summaryOpen.value || riskGuardOpen.value || submitGuardOpen.value)
  summaryOpen.value = false
  riskGuardOpen.value = false
  submitGuardOpen.value = false
  if (needWait) {
    await nextTick()
    // Element Plus dialog 离开动画约 300ms，遮罩在时 scrollIntoView 常无效
    await new Promise((r) => setTimeout(r, 320))
  }
  let found = false
  for (const m of modules.value) {
    if (m.items.some((it) => it.field === field)) {
      const item = m.items.find((it) => it.field === field)
      if (item && !levelAllowed(item.level)) quickMode.value = false
      activeModule.value = m.code
      found = true
      break
    }
  }
  if (!found) {
    ElMessage.warning('未找到对应题目，请在左侧模块中查找')
    return
  }
  flashRiskFields(opts?.flashAll?.length ? opts.flashAll : [field])
  await focusQuestion(field)
}

/** 数据核对多题：关掉弹窗后开巡检条，可上下项切换，避免只定位一题不好找 */
const checkTour = ref<{ fields: string[]; index: number } | null>(null)

const checkTourTitle = computed(() => {
  const t = checkTour.value
  if (!t) return ''
  const field = t.fields[t.index]
  const hit = checkActions.value.find((a) => a.field === field)
  return hit?.title || shortFieldTitle(field || '')
})

/** 只高亮仍需核对的题；改合理后立刻从红框里拿掉 */
const checkTourPending = computed(() => {
  const t = checkTour.value
  if (!t?.fields.length) return new Set<string>()
  const live = new Set([
    ...checkActions.value.map((a) => a.field),
    ...SUSPECT_METRIC_FIELDS.filter((f) => !!fieldHint(f)),
  ])
  return new Set(t.fields.filter((f) => live.has(f)))
})

/** 改完异常值后同步裁掉巡检清单，避免红字没了框还在 */
watch(
  () =>
    [
      ...checkActions.value.map((a) => a.field),
      ...SUSPECT_METRIC_FIELDS.filter((f) => !!fieldHint(f)),
    ]
      .sort()
      .join('\0'),
  () => {
    const t = checkTour.value
    if (!t?.fields.length) return
    const live = new Set([
      ...checkActions.value.map((a) => a.field),
      ...SUSPECT_METRIC_FIELDS.filter((f) => !!fieldHint(f)),
    ])
    const remaining = t.fields.filter((f) => live.has(f))
    if (!remaining.length) {
      checkTour.value = null
      return
    }
    if (remaining.length === t.fields.length && remaining.every((f, i) => f === t.fields[i])) return
    const cur = t.fields[t.index]
    let index = cur ? remaining.indexOf(cur) : -1
    if (index < 0) index = Math.min(t.index, remaining.length - 1)
    checkTour.value = { fields: remaining, index }
  },
)

async function startCheckTour(field: string) {
  const fields = [...new Set(checkActions.value.map((a) => a.field).filter(Boolean))]
  if (!fields.length) {
    await jumpToField(field)
    return
  }
  const index = Math.max(0, fields.indexOf(field))
  checkTour.value = { fields, index: index >= 0 ? index : 0 }
  await jumpToField(fields[checkTour.value.index]!, { flashAll: fields })
}

async function checkTourStep(delta: number) {
  const t = checkTour.value
  if (!t?.fields.length) return
  const next = Math.min(t.fields.length - 1, Math.max(0, t.index + delta))
  if (next === t.index) return
  checkTour.value = { fields: t.fields, index: next }
  await jumpToField(t.fields[next]!, { waitDialog: false, flashAll: t.fields })
}

function endCheckTour() {
  checkTour.value = null
}

async function copyPatientFillLink() {
  if (!peopleId.value || copyingLink.value) return
  // 用对象承接弹窗回调赋值，避免 TS 把闭包外的字面量窄化成永远 KEEP
  const choice = { prefillMode: 'KEEP' as 'KEEP' | 'CLEAR' }
  try {
    await ElMessageBox.confirm(
      `<div style="line-height:1.65;color:${palette.ink700}">
        <p style="margin:0 0 10px">重新发送前，请选择带给患者的内容：</p>
        <label style="display:flex;gap:8px;align-items:flex-start;margin:0 0 8px;cursor:pointer">
          <input type="radio" name="hx-prefill-mode" value="KEEP" checked style="margin-top:4px" />
          <span><b>保留当前数据发送</b>（患者只需核对修改，推荐）</span>
        </label>
        <label style="display:flex;gap:8px;align-items:flex-start;cursor:pointer">
          <input type="radio" name="hx-prefill-mode" value="CLEAR" style="margin-top:4px" />
          <span><b>清空所有数据发送</b>（仅供患者完全填错人等极端情况）</span>
        </label>
      </div>`,
      '发送患者填写链接',
      {
        confirmButtonText: '生成并复制链接',
        cancelButtonText: '取消',
        dangerouslyUseHTMLString: true,
        beforeClose: (action, _instance, done) => {
          if (action === 'confirm') {
            const picked = document.querySelector(
              'input[name="hx-prefill-mode"]:checked',
            ) as HTMLInputElement | null
            choice.prefillMode = picked?.value === 'CLEAR' ? 'CLEAR' : 'KEEP'
          }
          done()
        },
      },
    )
  } catch {
    return
  }
  copyingLink.value = true
  try {
    const res = await api<{
      data: { url: string; copyText: string; expireAt?: string; prefillMode?: string }
    }>(`/api/b/v1/patients/${peopleId.value}/intake-access-links`, {
      method: 'POST',
      body: JSON.stringify({ validDays: 7, prefillMode: choice.prefillMode }),
    })
    const text = res.data?.copyText || res.data?.url || ''
    if (!text) throw new Error('未返回链接')
    await navigator.clipboard.writeText(text)
    ElMessage.success(
      choice.prefillMode === 'CLEAR'
        ? '已复制空白问卷链接（已清空作答）'
        : '已复制核对链接（已带上当前草稿）',
    )
  } catch (e) {
    ElMessage.error((e as Error).message || '生成链接失败')
  } finally {
    copyingLink.value = false
  }
}

async function doSubmit(conflictResolutions?: Record<string, unknown>) {
  if (!responseId.value) return
  if (riskUnasked.value.length && !riskAck.value) {
    ElMessage.warning('请先勾选「这几题还没问，仍要提交」')
    return
  }
  submitting.value = true
  try {
    scheduleSave.cancel()
    await persistDraft()
    const view = await submitIntake(responseId.value, conflictResolutions, allowIncompleteSubmit.value)
    applyView(view, false)
    status.value = view.status || 'SUBMITTED'
    summaryOpen.value = false
    ElMessage.success(submitSuccessMessage.value)
    // 通知仍打开的患者详情页刷新首诊状态 / 档案
    publishPatientCrossTab({
      peopleId: peopleId.value,
      reason: isSupplement.value ? 'INTAKE_SUPPLEMENT' : 'INTAKE_SUBMITTED',
    })
    if (isEmbedded.value) {
      const appeal = isAnswerEmpty(answers['goal.primaryAppeal'])
        ? ''
        : displayAnswer('goal.primaryAppeal', answers['goal.primaryAppeal'])
      emit('submitted', {
        name: patientName.value || '',
        pct: overallPct.value,
        appeal,
        allergy: allergyBrief(),
        supplement: isSupplement.value,
      })
      return
    }
    // 同标签打开：提交后回患者档案
    await new Promise((r) => setTimeout(r, 350))
    await router.push(`/workspace/patients/${peopleId.value}/archive`)
  } catch (e) {
    const msg = (e as Error).message || '提交失败'
    if (msg.includes('冲突')) {
      try {
        await ElMessageBox.confirm(
          '打开问卷后部分字段已被他人修改。是否以本次作答为准覆盖？',
          '字段冲突',
          { confirmButtonText: '以本次为准', cancelButtonText: '返回修改', type: 'warning' },
        )
        const resolutions: Record<string, unknown> = {}
        for (const row of changeRows.value) resolutions[row.field] = row.to
        await doSubmit(resolutions)
      } catch {
        /* 用户取消 */
      }
    } else {
      ElMessage.error(msg)
    }
  } finally {
    submitting.value = false
  }
}

function backToPatient() {
  if (isEmbedded.value) {
    emit('close')
    return
  }
  router.push(`/workspace/patients/${peopleId.value}/archive`)
}

onMounted(() => {
  void bootstrap()
})

/** 抽屉内切换患者 / 随访 / 待补时重新拉卷 */
watch(
  () =>
    [props.peopleId, props.followupRecordId ?? '', props.purpose ?? '', props.embedded] as const,
  (next, prev) => {
    if (!props.embedded || !prev) return
    if (next[0] === prev[0] && next[1] === prev[1] && next[2] === prev[2]) return
    void bootstrap()
  },
)

function setWorkbenchUi(partial: IntakeWorkbenchState) {
  workbenchUi.value = {
    ...workbenchUi.value,
    ...partial,
    module: activeModule.value,
    quick: quickMode.value,
  }
  if (props.workbench && hydrated.value && status.value === 'DRAFT') scheduleSave()
}

watch(activeModule, () => {
  historyField.value = ''
})

watch(
  () => [isCardModule.value, activeModule.value, hydrated.value, loading.value] as const,
  async ([card, , ready, busy]) => {
    if (!card || !ready || busy) {
      if (!card) basicGuideField.value = ''
      return
    }
    await nextTick()
    // 进入卡片模块时定位一次即可；之后答题只改高亮
    syncBasicGuide({ scroll: 'force' })
  },
)

watch([activeModule, quickMode], () => {
  if (!props.workbench || !hydrated.value || status.value !== 'DRAFT') return
  workbenchUi.value = { ...workbenchUi.value, module: activeModule.value, quick: quickMode.value }
  scheduleSave()
})

/** 已按工作台「问卷基础」落地过的来源；避免进填写页时再次清空 AI 已填入的内容 */
const appliedWorkbenchSource = ref<string | null>(null)

/**
 * 按健管师选择的问卷基础准备答卷。
 * force=true：从「选择问卷」进入信息导入时强制对齐基线（空白=清空，避免草稿/预填被当成「一致」）。
 */
async function applyInitSource(source: string, historyId?: string | null, force = false) {
  if (!force && (!pendingInit.value || initApplied.value)) return
  // 同来源已对齐过：从填写页返回步骤再进入时不得再次清空/覆盖草稿
  if (force && initApplied.value && appliedWorkbenchSource.value === source) return
  initApplied.value = true
  pendingInit.value = false
  appliedWorkbenchSource.value = source
  try {
    if (source === 'blank') {
      // 空白问卷：不继承草稿与档案预填，解析对比才应全部是「新识别」
      Object.keys(answers).forEach((k) => delete answers[k])
    } else if (source === 'archive') {
      Object.assign(answers, mergePrefillIntoAnswers({ ...answers }, prefill.value))
    } else if (source === 'history' && historyId) {
      const view = await getQuestionnaireResponse(historyId)
      const prior = view.snapshot?.answers || view.answers || {}
      for (const [field, value] of Object.entries(prior)) {
        if (field === FIELD_STAFF_AI_SUMMARY) continue
        if (isAnswerEmpty(answers[field]) && !isAnswerEmpty(value)) answers[field] = value
      }
    }
    await persistDraft()
  } catch (e) {
    initApplied.value = false
    pendingInit.value = true
    appliedWorkbenchSource.value = null
    ElMessage.error((e as Error).message || '没能按所选基础准备问卷')
  }
}

function locateExtractField(code: string, proposed?: string | null) {
  for (const mod of modules.value) {
    const item = mod.items.find((it) => it.field === code)
    if (!item) continue
    const currentText = formatAnswerBrief(answers[code], item, optionMaps.value)
    const proposedText = ensureChineseAnswerLabel(
      displayExtractValue(item, proposed ?? '') || String(proposed ?? ''),
      code,
      item,
      optionMaps.value,
    )
    const options = optionsForField(code, item, optionMaps.value).map((o) => ({
      code: o.code,
      label: o.label,
    }))
    return {
      label: metricShortLabel(questionLabelFor(item), item.field),
      moduleTitle: mod.title,
      current:
        isAnswerEmpty(answers[code]) || currentText === '—'
          ? ''
          : ensureChineseAnswerLabel(currentText, code, item, optionMaps.value),
      filled: isFilled(code),
      proposedText: proposedText === '—' ? '' : proposedText,
      type: item.type || '',
      options,
    }
  }
  return null
}

function parseExtractRaw(item: IntakeItemView, raw: string): unknown {
  const text = String(raw ?? '').trim()
  if (!text) return null
  if (item.type === 'MULTI' || (text.startsWith('[') && text.endsWith(']'))) {
    try {
      const parsed = JSON.parse(text)
      if (Array.isArray(parsed)) return parsed.map(String)
    } catch {
      /* 非 JSON 时按单值处理 */
    }
  }
  return text
}

function displayExtractValue(item: IntakeItemView, raw: string) {
  const parsed = parseExtractRaw(item, raw)
  if (parsed == null || parsed === '') return ''
  const text = formatAnswerBrief(parsed, item, optionMaps.value)
  return text === '—' ? '' : text
}

const VITAL_SOURCE_LABEL: Record<string, string> = {
  SELF: '用户录入',
  PATIENT: '用户录入',
  DEVICE: '设备同步',
  STAFF: '医护代录',
  INTAKE: '首诊问卷',
}

function localDateTime(d: Date) {
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

async function toggleMetricHistory(field: string) {
  if (historyField.value === field) {
    historyField.value = ''
    return
  }
  historyField.value = field
  historyRows.value = []
  historyLoading.value = true
  const metricType = field.replace(/^metric\./, '')
  const to = new Date()
  const from = new Date()
  from.setFullYear(from.getFullYear() - 2)
  try {
    const res = await api<{ data?: { value?: number | string; unit?: string; recordedAt?: string; source?: string }[] }>(
      `/api/b/v1/patients/${peopleId.value}/vitals?metricType=${encodeURIComponent(metricType)}&from=${encodeURIComponent(localDateTime(from))}&to=${encodeURIComponent(localDateTime(to))}`,
    )
    historyRows.value = (res.data || [])
      .map((row) => ({
        when: String(row.recordedAt || '').replace('T', ' ').slice(0, 16),
        value: row.value == null ? '' : String(row.value),
        unit: row.unit || '',
        source: VITAL_SOURCE_LABEL[String(row.source || '').toUpperCase()] || row.source || '测量记录',
      }))
      .filter((row) => row.value)
      .sort((a, b) => (a.when < b.when ? 1 : -1))
  } catch (e) {
    historyField.value = ''
    ElMessage.error((e as Error).message || '测量记录暂时读不到')
  } finally {
    historyLoading.value = false
  }
}

/** 第 1 步「加载患者资料」预览：已有档案预填的基础字段名 */
function listArchivePrefillLabels(): string[] {
  const catalog: { field: string; label: string }[] = [
    { field: 'profile.displayName', label: '姓名' },
    { field: 'profile.gender', label: '性别' },
    { field: 'profile.birthday', label: '出生年月' },
    { field: 'profile.mobile', label: '手机号' },
    { field: 'profile.wechatId', label: '微信号' },
    { field: 'profile.occupation', label: '职业' },
    { field: 'profile.maritalStatus', label: '婚姻状况' },
  ]
  return catalog
    .filter(({ field }) => {
      const cell = prefill.value[field]
      return !!cell && !isAnswerEmpty(cell.value)
    })
    .map((it) => it.label)
}

/** 把未匹配原句追加到健管师补充（staff.aiSummary） */
function appendStaffNote(text: string) {
  const bit = String(text || '').trim()
  if (!bit || status.value !== 'DRAFT') {
    if (status.value !== 'DRAFT') ElMessage.info('当前问卷不可编辑')
    return false
  }
  if (!fieldItemMap.value.get(FIELD_STAFF_AI_SUMMARY)) {
    ElMessage.info('当前问卷没有健管师补充栏')
    return false
  }
  const prev = String(answers[FIELD_STAFF_AI_SUMMARY] ?? '').trim()
  const next = prev ? `${prev}\n${bit}` : bit
  setAnswer(FIELD_STAFF_AI_SUMMARY, next)
  ElMessage.success('已写入健管师补充')
  return true
}

defineExpose({
  intakeExtractSchema,
  applyChatExtract,
  openExtractReview,
  closeExtractReview,
  settleExtractReview,
  extractSpreadLine,
  dismissPasteHint,
  setWorkbenchUi,
  applyInitSource,
  locateExtractField,
  appendStaffNote,
  listArchivePrefillLabels,
})

onBeforeUnmount(() => {
  if (scriptCopiedTimer) clearTimeout(scriptCopiedTimer)
  scheduleSave.cancel()
  clearFocusTimer()
  if (hydrated.value && status.value === 'DRAFT') {
    void persistDraft()
  }
})
</script>

<template>
  <div class="intake" :class="{ 'intake--embedded': isEmbedded, 'intake--workbench': workbench }" v-loading="loading">
    <div v-if="finalSummaryGenerating" class="ai-final-mask" aria-live="polite" aria-busy="true">
      <div class="ai-final-mask-card">
        <span class="ai-final-mask-spinner" aria-hidden="true" />
        <p>正在为您生成最终健康总结...</p>
      </div>
    </div>
    <header class="top" :class="{ 'top--shell': shellChrome }">
      <div v-if="!shellChrome" class="top-left">
        <button
          type="button"
          class="back"
          @click="backToPatient"
          :title="isEmbedded ? (embeddedBackLabel || '返回当前焦点') : '关闭本页'"
        >
          {{ isEmbedded ? (embeddedBackLabel || '返回焦点') : '关闭' }}
        </button>
        <div class="who">
          <strong v-if="workbench" class="workbench-brand">健康评估</strong>
          <strong>{{ patientName || peopleId }}</strong>
          <span v-if="workbench && patientMeta" class="sub">{{ patientMeta }}</span>
          <span class="sub">{{
            isSupplement ? '待补问卷' : awaitingStaffConfirm ? '确认患者交卷' : workbench ? '首诊健康评估' : '首诊问卷'
          }}</span>
        </div>
      </div>
      <div v-else class="top-zone top-zone--left">
        <div class="archive-meter archive-meter--compact" :class="{ done: overallPct >= 100 }" aria-label="评估完整度">
          <div
            class="archive-meter-ring"
            :style="{ background: `conic-gradient(${overallPct >= 100 ? '#16a34a' : '#2563eb'} ${overallPct * 3.6}deg, #e2e8f0 0deg)` }"
          >
            <span>{{ overallPct }}%</span>
          </div>
          <div class="archive-meter-copy">
            <strong>评估完整度</strong>
            <span class="archive-meter-bar" aria-hidden="true">
              <i :style="{ width: `${Math.min(100, Math.max(0, overallPct))}%` }" />
            </span>
          </div>
        </div>
      </div>

      <template v-if="shellChrome">
        <div class="top-zone top-zone--mid">
          <div v-if="!isSupplement" class="mode-mini" role="group" aria-label="填写范围">
            <button type="button" :class="{ on: quickMode }" @click="setQuickMode(true)">快速问卷（推荐）</button>
            <button type="button" :class="{ on: !quickMode }" @click="setQuickMode(false)">完整问卷</button>
          </div>
          <span class="save" :class="{ err: !!saveError, ok: !saving && !saveError && !!lastSavedAt }">
            <i class="save-dot" :class="{ on: !saving && !saveError && !!lastSavedAt, err: !!saveError }" aria-hidden="true" />
            {{ saveStatusText }}
          </span>
        </div>

        <div class="top-zone top-zone--right">
          <button
            v-if="!isSupplement"
            type="button"
            class="top-btn top-btn--ghost"
            :disabled="copyingLink"
            @click="copyPatientFillLink"
          >
            {{ copyingLink ? '复制中…' : '复制链接' }}
          </button>
          <button
            type="button"
            class="top-btn top-btn--primary"
            :disabled="status !== 'DRAFT' || openingSummary || submitting"
            @click="openSummary"
          >
            {{
              openingSummary
                ? '生成中…'
                : submitting
                  ? '提交中…'
                  : submitActionLabel
            }}
          </button>
        </div>
      </template>
      <template v-else>
        <div class="top-mid" aria-hidden="true" />
        <div class="top-right">
          <div v-if="!isSupplement" class="mode-mini" role="group" aria-label="填写范围">
            <button type="button" :class="{ on: quickMode }" @click="setQuickMode(true)">快速</button>
            <button type="button" :class="{ on: !quickMode }" @click="setQuickMode(false)">完整</button>
          </div>
          <span class="save" :class="{ err: !!saveError, ok: !saving && !saveError && !!lastSavedAt }">
            <i v-if="!saving && !saveError && lastSavedAt" class="save-check" aria-hidden="true"></i>
            {{ saveStatusText }}
          </span>
          <el-button v-if="!isSupplement" :loading="copyingLink" @click="copyPatientFillLink">
            复制患者填写链接
          </el-button>
          <el-button
            type="primary"
            :disabled="status !== 'DRAFT' || openingSummary"
            :loading="submitting || openingSummary"
            @click="openSummary"
          >
            {{
              openingSummary
                ? '正在生成最终总结…'
                : submitting
                  ? '提交中…'
                  : submitActionLabel
            }}
          </el-button>
        </div>
      </template>
    </header>

    <div
      v-if="!loading && status === 'DRAFT' && awaitingStaffConfirm && !isSupplement"
      class="confirm-patient-banner"
    >
      <p>
        患者已提交初步评估。请与患者沟通核对、按需补全后，再点「确认并提交评估」——确认后才算正式办结。
      </p>
    </div>

    <div
      v-if="
        !loading &&
        status === 'DRAFT' &&
        isEmbedded &&
        showPasteHint &&
        !extractReview &&
        !requiredMissingCount &&
        !riskUnasked.length
      "
      class="paste-hint"
    >
      <p>有面诊记录或聊天记录，贴到左侧输入框发送即可。可写入问卷的内容会先整理成核对清单，确认后才会写入。</p>
      <button type="button" class="paste-go" @click="emit('focusPaste')">去粘贴</button>
      <button type="button" class="paste-dismiss" @click="dismissPasteHint">知道了</button>
    </div>
    <!-- 工作台：必填 / 影响方案收进左侧导航；非工作台仍用顶栏提示 -->
    <div
      v-if="!workbench && !loading && status === 'DRAFT' && requiredMissingCount"
      class="gap-line required"
    >
      <p class="gap-line-text">
        还有 <strong>{{ requiredMissingCount }}</strong> 道必填题未填，提交前需要补齐。
        <button
          v-if="riskUnasked.length"
          type="button"
          class="gap-inline"
          @click="goFirstRisk()"
        >
          另有 {{ riskUnasked.length }} 题影响方案 ›
        </button>
      </p>
      <button type="button" class="gap-go" @click="goFirstRequiredMissing()">去补全</button>
    </div>
    <div
      v-else-if="!workbench && !loading && status === 'DRAFT' && riskUnasked.length"
      class="gap-line risk"
    >
      <p class="gap-line-text">
        还有 {{ riskUnasked.length }} 题会影响方案，不清楚可先跳过。
      </p>
      <button type="button" class="gap-go" @click="goFirstRisk()">去补录</button>
    </div>
    <div
      v-else-if="!loading && status === 'DRAFT' && !requiredMissingCount && staffGapItems.length"
      class="gap-line soft"
    >
      <p class="gap-line-text">建议补录：{{ gapBrief }}</p>
      <button type="button" class="gap-go" @click="goFirstGap">去补录</button>
    </div>
    <div v-if="!loading && status === 'DRAFT' && checkTour" class="gap-line check-tour">
      <p class="gap-line-text">
        数据核对
        <strong>{{ checkTour.index + 1 }}/{{ checkTour.fields.length }}</strong>
        · {{ checkTourTitle }}
      </p>
      <button
        type="button"
        class="gap-go"
        :disabled="checkTour.index <= 0"
        @click="checkTourStep(-1)"
      >
        上一项
      </button>
      <button
        type="button"
        class="gap-go"
        :disabled="checkTour.index >= checkTour.fields.length - 1"
        @click="checkTourStep(1)"
      >
        下一项
      </button>
      <button type="button" class="gap-go gap-go-done" @click="endCheckTour">完成</button>
    </div>

    <div v-if="!loading" class="body">
      <aside class="nav" :class="{ 'nav--shell': shellChrome }">
        <div
          v-if="!shellChrome"
          class="archive-meter"
          :class="{ done: overallPct >= 100 }"
          aria-label="评估完整度"
        >
          <div
            class="archive-meter-ring"
            :style="{ background: `conic-gradient(${overallPct >= 100 ? 'var(--success-500)' : 'var(--rose-500)'} ${overallPct * 3.6}deg, var(--ink-100) 0deg)` }"
          >
            <span>{{ overallPct }}%</span>
          </div>
          <div class="archive-meter-copy">
            <strong>评估完整度</strong>
            <small>{{ overallPct >= 100 ? '必填已齐，可核对后提交' : '按模块推进填写进度' }}</small>
          </div>
        </div>
        <div class="nav-head">
          <span>模块</span>
          <span class="nav-legend">
            <i class="nav-mark ok" aria-hidden="true" />已完成
            <i class="nav-mark miss" aria-hidden="true" />必填未齐
            <i class="nav-mark pending" aria-hidden="true" />未完成
          </span>
        </div>
        <div
          v-if="status === 'DRAFT' && (requiredMissingCount || riskUnasked.length)"
          class="nav-alerts"
        >
          <button
            v-if="requiredMissingCount"
            type="button"
            class="nav-alert nav-alert--required"
            title="跳转到下一道必填题"
            @click="goFirstRequiredMissing()"
          >
            <span class="nav-alert-label">必填未齐</span>
            <span class="nav-alert-count">{{ requiredMissingCount }}</span>
            <span class="nav-alert-go">去补全 ›</span>
          </button>
          <button
            v-if="riskUnasked.length"
            type="button"
            class="nav-alert nav-alert--risk"
            title="连续点击可逐题跳转"
            @click="goFirstRisk()"
          >
            <span class="nav-alert-label">影响方案</span>
            <span class="nav-alert-count">{{ riskUnasked.length }}</span>
            <span class="nav-alert-go">定位 ›</span>
          </button>
        </div>
        <button
          v-for="m in navShown"
          :key="m.code"
          type="button"
          class="nav-item"
          :class="[
            moduleTone(m),
            {
              on: m.code === activeModule,
              next: m.code === coachModule()?.code && m.code !== activeModule,
            },
          ]"
          @click="goModule(m.code)"
        >
          <span class="nav-copy">
            <span class="nav-title">{{ m.title }}</span>
            <span v-if="modulePatientFillHint(m)" class="nav-prov">{{ modulePatientFillHint(m) }}</span>
          </span>
          <span class="nav-marks">
            <!-- 每行一个状态点；影响方案题数统一看上方入口，不再叠数字 -->
            <span v-if="moduleTone(m) === 'green'" class="nav-mark ok" aria-label="已填完" />
            <i
              v-else-if="moduleTone(m) === 'red'"
              class="nav-mark miss"
              aria-label="必填未填"
            />
            <i
              v-else-if="moduleTone(m) === 'orange' || moduleTone(m) === 'gray'"
              class="nav-mark pending"
              aria-label="未完成"
            />
          </span>
        </button>
        <p v-if="!visibleModules.length" class="empty-nav">当前模式无可见模块</p>
        <button
          v-if="workbench && visibleModules.length > 8"
          type="button"
          class="nav-more"
          @click="navExpanded = !navExpanded"
        >
          {{ navExpanded ? '收起模块' : `查看全部模块（${visibleModules.length}）` }}
        </button>
      </aside>

      <main class="form" :class="{ 'is-review': !!extractReview, 'form--canvas': workbench && !extractReview }">
        <template v-if="extractReview">
          <div class="form-head">
            <div class="form-head-text">
              <p class="mod-kicker">一次性核对</p>
              <h2 class="mod-title">这次整理的 {{ extractReview.length }} 项</h2>
            </div>
            <div class="form-nav">
              <el-button size="small" @click="extractSourcesOpen = !extractSourcesOpen">
                {{ extractSourcesOpen ? '收起识别来源' : '显示识别来源' }}
              </el-button>
              <el-button
                size="small"
                type="primary"
                :loading="extractApplying"
                :disabled="status !== 'DRAFT'"
                @click="confirmExtractReview"
              >
                全部采纳
              </el-button>
            </div>
          </div>
          <p class="script">
            AI 已按模块为您整理好 {{ extractReview.length }} 项数据。核对无误请点击右下角「确认无误，写入问卷」；如果整批数据都不对，请点击左下角「全部丢弃」。
          </p>
          <section
            v-for="group in extractReviewGroups"
            :id="`extract-group-${group.code}`"
            :key="group.code"
            class="extract-group"
          >
            <h3 class="extract-group-title">{{ group.title }}（{{ group.rows.length }} 项）</h3>
            <div v-for="row in group.rows" :key="row.id" class="q extract-row">
              <div class="q-head">
                <div class="q-main">
                  <div class="q-label-row">
                    <span class="q-label">{{ row.label }}</span>
                    <span class="q-tags">
                      <button type="button" class="text-btn" @click="restoreExtractRow(row)">恢复</button>
                    </span>
                  </div>
                  <p v-if="conflictLine(row)" class="extract-conflict">{{ conflictLine(row) }}</p>
                  <p v-if="extractSourcesOpen && row.quote" class="extract-quote">识别来源：{{ row.quote }}</p>
                  <FieldInput
                    v-if="fieldItemMap.get(row.code)"
                    :field="row.code"
                    :type="fieldItemMap.get(row.code)?.type"
                    :unit="fieldItemMap.get(row.code)?.unit"
                    :options="fieldItemMap.get(row.code)?.options"
                    :min="fieldItemMap.get(row.code)?.min"
                    :max="fieldItemMap.get(row.code)?.max"
                    :exclusive="fieldItemMap.get(row.code)?.exclusive"
                    :model-value="row.value"
                    :disabled="status !== 'DRAFT' || extractApplying"
                    @update:model-value="(v) => (row.value = v)"
                  />
                </div>
              </div>
            </div>
          </section>
          <div class="extract-review-foot">
            <button
              type="button"
              class="extract-discard"
              :disabled="extractApplying || status !== 'DRAFT'"
              @click="discardExtractReview"
            >
              全部丢弃
            </button>
            <span class="extract-review-foot-main">
              <el-button :disabled="extractApplying" @click="closeExtractReview">取消</el-button>
              <el-button type="primary" :loading="extractApplying" :disabled="status !== 'DRAFT'" @click="confirmExtractReview">
                确认无误，写入问卷
              </el-button>
            </span>
          </div>
        </template>
        <template v-else-if="currentModule">
          <div class="form-pin" :class="{ 'is-sticky': workbench }">
            <div class="form-head">
              <div class="form-head-text" :class="{ 'form-head-text--inline': workbench }">
                <p v-if="!workbench" class="mod-kicker">
                  模块 {{ currentModuleIndex + 1 }} / {{ visibleModules.length }}
                </p>
                <h2 class="mod-title">{{ currentModule.title }}</h2>
                <span v-if="isCardModule" class="mod-badge">
                  {{ quickMode ? '快速模式' : '完整模式' }} · 已完成
                  {{ basicProgressCount }}/{{ currentVisibleItems.length }}
                </span>
                <span v-else-if="workbench" class="mod-badge">
                  本模块进度 {{ currentFilledCount }}/{{ currentVisibleItems.length }}
                </span>
              </div>
            </div>
            <div v-if="workbench && moduleCoachText" class="basic-script">
              <span class="basic-script-ico" aria-hidden="true">
                <svg viewBox="0 0 20 20" fill="none">
                  <path
                    d="M6.5 4.5h7A1.5 1.5 0 0 1 15 6v6.5A1.5 1.5 0 0 1 13.5 14H10l-3.2 2.4V14H6.5A1.5 1.5 0 0 1 5 12.5V6A1.5 1.5 0 0 1 6.5 4.5Z"
                    stroke="currentColor"
                    stroke-width="1.4"
                    stroke-linejoin="round"
                  />
                </svg>
              </span>
              <p>{{ moduleCoachText }}</p>
              <button
                v-if="!moduleCoachInternal"
                type="button"
                class="basic-script-copy"
                :class="{ done: scriptCopied }"
                :aria-label="scriptCopied ? '话术已复制' : '复制话术'"
                @click="copyModuleCoach"
              >
                {{ scriptCopied ? '已复制' : '复制' }}
              </button>
            </div>
            <div
              v-else-if="currentModule.script"
              class="script"
              :class="{ internal: isInternalScript(currentModule.script) }"
            >
              <span class="script-label">
                {{ isInternalScript(currentModule.script) ? '内部提示' : '沟通话术' }}
              </span>
              <p>{{ displayScript(currentModule.script) }}</p>
              <button
                v-if="!isInternalScript(currentModule.script)"
                type="button"
                class="basic-script-copy"
                :class="{ done: scriptCopied }"
                :aria-label="scriptCopied ? '话术已复制' : '复制话术'"
                @click="copyModuleCoach"
              >
                {{ scriptCopied ? '已复制' : '复制' }}
              </button>
            </div>
          </div>
          <p v-if="modulePrivacyNotice" class="mod-privacy"> 本模块涉及患者隐私</p>

          <div v-if="currentModule.code === 'INTAKE_AI_SUMMARY'" class="ai-summary-bar">
            <div class="ai-summary-actions">
              <el-button
                type="primary"
                class="ai-gen-btn"
                :class="{ 'ai-gen-ready': aiSummaryGenReady }"
                :loading="aiSummaryGenerating"
                :disabled="status !== 'DRAFT' || requiredStillMissing()"
                @click="runAiSummary(true)"
              >
                {{ aiSummaryActionLabel }}
              </el-button>
              <el-button
                v-if="showAiSummaryBlocks"
                text
                type="primary"
                @click="aiSummaryEditRaw = !aiSummaryEditRaw"
              >
                {{
                  aiSummaryEditRaw
                    ? '收起原文'
                    : status === 'DRAFT'
                      ? '编辑原文'
                      : '查看原文'
                }}
              </el-button>
              <span
                v-if="aiSummaryMeta"
                class="ai-source"
                :class="{ llm: aiSummaryMeta.fromLlm }"
              >
                {{ aiSummaryMeta.fromLlm ? '来源：AI' : '来源：模板' }}
              </span>
              <span v-if="aiSummaryMeta?.note" class="ai-meta">{{ aiSummaryMeta.note }}</span>
            </div>
            <details
              v-if="showAiSummaryBlocks && aiSummaryCollapsedByDefault"
              class="ai-summary-snapshot"
              :open="aiSummarySnapshotOpen"
              @toggle="aiSummarySnapshotOpen = ($event.target as HTMLDetailsElement).open"
            >
              <summary class="ai-summary-snapshot-summary">
                <span>案头快照（历史留痕）</span>
                <span class="ai-summary-snapshot-hint">已提交 · 生成方案后默认收起，避免与方案依据重复阅读</span>
              </summary>
              <IntakeAiSummaryBlocks class="ai-summary-blocks" :parsed="aiSummaryParsed" />
            </details>
            <IntakeAiSummaryBlocks
              v-else-if="showAiSummaryBlocks"
              class="ai-summary-blocks"
              :parsed="aiSummaryParsed"
            />
            <p v-else-if="!aiSummaryGenerating" class="ai-empty-hint">
              <template v-if="requiredStillMissing()">
                <span
                  >请先完成必收项（{{ localCompleteness.requiredDone || 0 }}/{{
                    localCompleteness.requiredTotal || 0
                  }}）</span
                >
                <button type="button" class="ai-fill-link" @click="goFirstRequiredMissing()">去补全</button>
              </template>
              <template v-else>
                点击「 点击生成 AI 总结」后将按概况、要点、风险与下一步分节展示。
              </template>
            </p>
          </div>

          <div v-if="useMetricBoard" class="metric-board">
            <div class="metric-grid">
              <article v-for="it in metricPrimary" :key="it.field" class="metric-card">
                <header>
                  <span>{{ metricShortLabel(it.label, it.field) }}</span>
                  <span class="metric-actions">
                    <button type="button" @click="toggleMetricHistory(it.field)">历史记录</button>
                    <em :class="{ wait: metricFlag(it.field) !== '已填写' }">{{ metricFlag(it.field) }}</em>
                  </span>
                </header>
                <FieldInput
                  :field="it.field"
                  :type="it.type"
                  :unit="it.unit"
                  :min="it.min"
                  :max="it.max"
                  :model-value="answers[it.field]"
                  :prefilled="isPrefillTone(it.field)"
                  :dirty="isDirty(it.field)"
                  :disabled="status !== 'DRAFT'"
                  :anomaly="!!fieldHint(it.field)"
                  @update:model-value="(v) => setAnswer(it.field, v)"
                />
                <p>{{ metricSourceLine(it.field) }}</p>
                <div v-if="historyField === it.field" class="metric-history">
                  <p v-if="historyLoading">正在读取近两年的测量记录…</p>
                  <p v-else-if="!historyRows.length">近两年没有这条指标的测量记录</p>
                  <ul v-else>
                    <li v-for="(row, idx) in historyRows" :key="`${row.when}-${idx}`">
                      {{ row.when || '时间未记' }} · {{ row.value }} {{ row.unit }} · {{ row.source }}
                    </li>
                  </ul>
                </div>
                <p v-if="fieldHint(it.field)" class="metric-warn">{{ fieldHint(it.field) }}</p>
              </article>
              <article v-if="showBmiCard" class="metric-card bmi-card">
                <header><span>BMI</span></header>
                <strong>{{ bmi ?? '—' }}</strong>
                <em v-if="bmiBand">{{ bmiBand.label }}</em>
                <p>由当前身高、体重计算</p>
              </article>
            </div>
            <div v-if="metricExtra.length" class="metric-extra">
              <h3>补充信息</h3>
              <div class="metric-extra-row">
                <label v-for="it in metricExtra" :key="it.field">
                  <span>
                    {{ metricShortLabel(it.label, it.field) }}
                    <button type="button" class="metric-hist" @click="toggleMetricHistory(it.field)">历史记录</button>
                  </span>
                  <FieldInput
                    :field="it.field"
                    :type="it.type"
                    :unit="it.unit"
                    :min="it.min"
                    :max="it.max"
                    :model-value="answers[it.field]"
                    :disabled="status !== 'DRAFT'"
                    @update:model-value="(v) => setAnswer(it.field, v)"
                  />
                  <small>{{ metricSourceLine(it.field) }}</small>
                  <div v-if="historyField === it.field" class="metric-history">
                    <p v-if="historyLoading">正在读取近两年的测量记录…</p>
                    <p v-else-if="!historyRows.length">近两年没有这条指标的测量记录</p>
                    <ul v-else>
                      <li v-for="(row, idx) in historyRows" :key="`${it.field}-${idx}`">
                        {{ row.when || '时间未记' }} · {{ row.value }} {{ row.unit }} · {{ row.source }}
                      </li>
                    </ul>
                  </div>
                </label>
              </div>
            </div>
          </div>
          <!-- 基础信息：身份核验 2×2 + 职业等扩展卡 -->
          <template v-if="isBasicProfileCard">
            <section class="basic-panel basic-identity">
              <h3 class="basic-panel-title">基础身份核验</h3>
              <div class="basic-id-grid">
                <div
                  v-for="it in basicIdentityItems"
                  :key="it.field"
                  class="basic-cell"
                  :data-intake-field="it.field"
                  :class="{
                    'is-brought': basicStatusKind(it.field) === 'brought',
                    'is-pending': basicStatusKind(it.field) === 'pending',
                    'is-guide': basicGuideField === it.field,
                    'is-required-gap': isRequiredGap(it),
                    'is-risk-gap': isRiskGap(it.field),
                    'is-ai-parsed': isAiParsedField(it.field),
                  }"
                >
                  <div class="basic-cell-head">
                    <span class="basic-cell-label">
                      <i
                        v-if="itemRequired(it)"
                        class="star"
                        :class="{ 'is-miss': !isFilled(it.field) }"
                        aria-hidden="true"
                      >*</i>
                      {{ basicFieldLabel(it) }}
                      <em v-if="isAiParsedField(it.field)" class="ai-parsed-tag">AI 解析</em>
                      <em v-if="isRequiredGap(it)" class="req-miss-tag">必填未填</em>
                      <em v-if="isRiskGap(it.field)" class="risk-miss-tag">影响方案</em>
                    </span>
                    <span v-if="basicStatusKind(it.field) === 'brought'" class="confirm-tag confirmed">
                      <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                      已带出
                    </span>
                    <span v-else-if="basicStatusKind(it.field) === 'done'" class="confirm-tag confirmed">
                      <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                      已确认
                    </span>
                    <button
                      v-else-if="basicStatusKind(it.field) === 'pending'"
                      type="button"
                      class="confirm-tag pending"
                      title="点击确认当前值无误"
                      @click="confirmPrefillField(it.field)"
                    >
                      待确认
                    </button>
                    <span
                      v-else-if="basicGuideField === it.field || !isFilled(it.field)"
                      class="confirm-tag fill-guide"
                    >
                      待补充
                    </span>
                    <button
                      v-if="it.field === 'profile.wechatId' && String(answers['profile.mobile'] ?? '').trim()"
                      type="button"
                      class="basic-cell-link"
                      :disabled="status !== 'DRAFT'"
                      @click="copyMobileToWechat"
                    >
                      同建档手机号
                    </button>
                  </div>
                  <FieldInput
                    :field="it.field"
                    :type="it.type"
                    :unit="it.unit"
                    :options="it.options"
                    :min="it.min"
                    :max="it.max"
                    :exclusive="it.exclusive"
                    :placeholder="
                      it.field === 'profile.wechatId'
                        ? '请输入微信号或点击右侧同手机号'
                        : undefined
                    "
                    :model-value="answers[it.field]"
                    :disabled="status !== 'DRAFT'"
                    :anomaly="!!fieldHint(it.field)"
                    @update:model-value="(v) => setAnswer(it.field, v)"
                  />
                  <p v-if="fieldHint(it.field)" class="metric-warn">{{ fieldHint(it.field) }}</p>
                  <p v-if="isFilled(it.field)" class="card-source-line">{{ fieldSourceLine(it.field) }}</p>
                </div>
              </div>
            </section>

            <section
              v-for="(it, ei) in basicExtraItems"
              :key="it.field"
              class="basic-panel basic-extra"
              :class="{
                'is-job': it.field === 'profile.occupation',
                'is-marital': it.field === 'profile.maritalStatus',
                'is-guide': basicGuideField === it.field,
                'is-required-gap': isRequiredGap(it),
                'is-risk-gap': isRiskGap(it.field),
                'is-ai-parsed': isAiParsedField(it.field),
              }"
              :data-intake-field="it.field"
            >
              <div class="basic-extra-head">
                <span class="basic-cell-label">
                  <i
                    v-if="itemRequired(it)"
                    class="star"
                    :class="{ 'is-miss': !isFilled(it.field) }"
                    aria-hidden="true"
                  >*</i>
                  {{ ei + basicIdentityItems.length + 1 }}. {{ basicFieldLabel(it) }}
                  <em v-if="isAiParsedField(it.field)" class="ai-parsed-tag">AI 解析</em>
                  <em v-if="isRequiredGap(it)" class="req-miss-tag">必填未填</em>
                  <em v-if="isRiskGap(it.field)" class="risk-miss-tag">影响方案</em>
                </span>
                <span v-if="basicStatusKind(it.field) === 'brought'" class="confirm-tag confirmed">
                  <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                  已带出
                </span>
                <span v-else-if="basicStatusKind(it.field) === 'done'" class="confirm-tag confirmed">
                  <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                  已确认
                </span>
                <button
                  v-else-if="basicStatusKind(it.field) === 'pending'"
                  type="button"
                  class="confirm-tag pending"
                  @click="confirmPrefillField(it.field)"
                >
                  待确认
                </button>
                <span v-else-if="basicStatusKind(it.field) === 'pick'" class="confirm-tag pick">
                  待选择
                </span>
                <span v-else class="confirm-tag fill-guide">待补充</span>
              </div>
              <FieldInput
                :field="it.field"
                :type="it.type"
                :unit="it.unit"
                :options="it.options"
                :min="it.min"
                :max="it.max"
                :exclusive="it.exclusive"
                :model-value="answers[it.field]"
                :disabled="status !== 'DRAFT'"
                :anomaly="!!fieldHint(it.field)"
                @update:model-value="(v) => setAnswer(it.field, v)"
              />
              <p v-if="fieldHint(it.field)" class="metric-warn">{{ fieldHint(it.field) }}</p>
              <div v-if="isFilled(it.field)" class="basic-panel-foot basic-panel-foot--source">
                <span class="q-source">
                  <svg class="q-source-ico" viewBox="0 0 16 16" aria-hidden="true">
                    <path
                      d="M4.5 2.5h5.2L12 4.8v8.7a.8.8 0 0 1-.8.8H4.5a.8.8 0 0 1-.8-.8V3.3a.8.8 0 0 1 .8-.8Z"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="1.2"
                    />
                    <path d="M9.5 2.6v2.4H12" fill="none" stroke="currentColor" stroke-width="1.2" />
                    <path
                      d="M5.5 8h5M5.5 10.2h5M5.5 12.4h3.2"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="1.2"
                      stroke-linecap="round"
                    />
                  </svg>
                  {{ fieldSourceLine(it.field) }}
                </span>
              </div>
            </section>
          </template>

          <!-- 诉求与目标：与基础信息同款轻医疗网格 -->
          <template v-else-if="isGoalsCard">
            <template v-for="block in goalsCardBlocks" :key="block.kind === 'pair' ? block.lead.field : block.item.field">
              <section
                v-if="block.kind === 'pair'"
                class="basic-panel basic-extra goals-pair-panel"
                :class="{
                  'is-guide':
                    basicGuideField === block.lead.field ||
                    basicGuideField === block.mate?.field,
                  'is-ai-parsed':
                    isAiParsedField(block.lead.field) ||
                    (!!block.mate && isAiParsedField(block.mate.field)),
                }"
                :data-intake-field="block.lead.field"
              >
                <div class="basic-extra-head">
                  <span class="basic-cell-label">{{ block.no }}. {{ block.title }}</span>
                </div>
                <div class="goals-pair-grid">
                  <div
                    class="basic-cell goals-pair-cell"
                    :data-intake-field="block.lead.field"
                    :class="{
                      'is-guide': basicGuideField === block.lead.field,
                      'is-required-gap': isRequiredGap(block.lead),
                      'is-risk-gap': isRiskGap(block.lead.field),
                      'is-ai-parsed': isAiParsedField(block.lead.field),
                    }"
                  >
                    <div class="basic-cell-head">
                      <span class="basic-cell-label">
                        <i
                          v-if="itemRequired(block.lead)"
                          class="star"
                          :class="{ 'is-miss': !isFilled(block.lead.field) }"
                          aria-hidden="true"
                        >*</i>
                        {{ goalsFieldLabel(block.lead) }}
                        <em v-if="isAiParsedField(block.lead.field)" class="ai-parsed-tag">AI 解析</em>
                        <em v-if="isRequiredGap(block.lead)" class="req-miss-tag">必填未填</em>
                        <em v-if="isRiskGap(block.lead.field)" class="risk-miss-tag">影响方案</em>
                      </span>
                      <span v-if="basicStatusKind(block.lead.field) === 'done'" class="confirm-tag confirmed">
                        <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                        已确认
                      </span>
                      <button
                        v-else-if="basicStatusKind(block.lead.field) === 'pending'"
                        type="button"
                        class="confirm-tag pending"
                        @click="confirmPrefillField(block.lead.field)"
                      >
                        待确认
                      </button>
                    </div>
                    <FieldInput
                      :field="block.lead.field"
                      :type="block.lead.type"
                      :unit="block.lead.unit"
                      :options="block.lead.options"
                      :min="block.lead.min"
                      :max="block.lead.max"
                      :exclusive="block.lead.exclusive"
                      :model-value="answers[block.lead.field]"
                      :disabled="status !== 'DRAFT'"
                      :anomaly="!!fieldHint(block.lead.field)"
                      @update:model-value="(v) => setAnswer(block.lead.field, v)"
                    />
                    <p v-if="fieldHint(block.lead.field)" class="metric-warn">{{ fieldHint(block.lead.field) }}</p>
                    <p v-if="isFilled(block.lead.field)" class="card-source-line">{{ fieldSourceLine(block.lead.field) }}</p>
                  </div>
                  <div
                    v-if="block.mate"
                    class="basic-cell goals-pair-cell"
                    :data-intake-field="block.mate.field"
                    :class="{
                      'is-guide': basicGuideField === block.mate.field,
                      'is-required-gap': isRequiredGap(block.mate),
                      'is-risk-gap': isRiskGap(block.mate.field),
                      'is-ai-parsed': isAiParsedField(block.mate.field),
                    }"
                  >
                    <div class="basic-cell-head">
                      <span class="basic-cell-label">
                        <i
                          v-if="itemRequired(block.mate)"
                          class="star"
                          :class="{ 'is-miss': !isFilled(block.mate.field) }"
                          aria-hidden="true"
                        >*</i>
                        {{ goalsFieldLabel(block.mate) }}
                        <em v-if="isAiParsedField(block.mate.field)" class="ai-parsed-tag">AI 解析</em>
                        <em v-if="isRequiredGap(block.mate)" class="req-miss-tag">必填未填</em>
                        <em v-if="isRiskGap(block.mate.field)" class="risk-miss-tag">影响方案</em>
                      </span>
                      <span v-if="basicStatusKind(block.mate.field) === 'done'" class="confirm-tag confirmed">
                        <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                        已确认
                      </span>
                      <button
                        v-else-if="basicStatusKind(block.mate.field) === 'pending'"
                        type="button"
                        class="confirm-tag pending"
                        @click="confirmPrefillField(block.mate.field)"
                      >
                        待确认
                      </button>
                    </div>
                    <FieldInput
                      :field="block.mate.field"
                      :type="block.mate.type"
                      :unit="block.mate.unit"
                      :options="block.mate.options"
                      :min="block.mate.min"
                      :max="block.mate.max"
                      :exclusive="block.mate.exclusive"
                      :model-value="answers[block.mate.field]"
                      :disabled="status !== 'DRAFT'"
                      :anomaly="!!fieldHint(block.mate.field)"
                      @update:model-value="(v) => setAnswer(block.mate!.field, v)"
                    />
                    <p v-if="fieldHint(block.mate.field)" class="metric-warn">{{ fieldHint(block.mate.field) }}</p>
                    <p v-if="isFilled(block.mate.field)" class="card-source-line">{{ fieldSourceLine(block.mate.field) }}</p>
                  </div>
                </div>
              </section>

              <section
                v-else
                class="basic-panel basic-extra"
                :class="[
                  goalsChoiceClass(block.item.field),
                  {
                    'is-guide': basicGuideField === block.item.field,
                    'is-required-gap': isRequiredGap(block.item),
                    'is-risk-gap': isRiskGap(block.item.field),
                    'is-ai-parsed': isAiParsedField(block.item.field),
                  },
                ]"
                :data-intake-field="block.item.field"
              >
                <div class="basic-extra-head">
                  <span class="basic-cell-label">
                    <i
                      v-if="itemRequired(block.item)"
                      class="star"
                      :class="{ 'is-miss': !isFilled(block.item.field) }"
                      aria-hidden="true"
                    >*</i>
                    {{ block.no }}. {{ goalsFieldLabel(block.item) }}
                    <em v-if="isAiParsedField(block.item.field)" class="ai-parsed-tag">AI 解析</em>
                    <em v-if="isRequiredGap(block.item)" class="req-miss-tag">必填未填</em>
                    <em v-if="isRiskGap(block.item.field)" class="risk-miss-tag">影响方案</em>
                  </span>
                  <span v-if="basicStatusKind(block.item.field) === 'brought'" class="confirm-tag confirmed">
                    <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                    已带出
                  </span>
                  <span v-else-if="basicStatusKind(block.item.field) === 'done'" class="confirm-tag confirmed">
                    <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                    已确认
                  </span>
                  <button
                    v-else-if="basicStatusKind(block.item.field) === 'pending'"
                    type="button"
                    class="confirm-tag pending"
                    @click="confirmPrefillField(block.item.field)"
                  >
                    待确认
                  </button>
                  <span v-else-if="basicStatusKind(block.item.field) === 'pick'" class="confirm-tag pick">
                    待选择
                  </span>
                  <span v-else class="confirm-tag fill-guide">待补充</span>
                </div>
                <p v-if="block.item.field === 'goal.careTracks'" class="goals-field-hint">
                  系统已按诉求匹配以下管理方向（可调整）
                </p>
                <button
                  v-if="
                    block.item.field === 'goal.careTracks' &&
                    status === 'DRAFT' &&
                    illnessTrackHints.some((t) => !careTracks.includes(t))
                  "
                  type="button"
                  class="track-hint inline"
                  @click="adoptIllnessTrackHints"
                >
                  病史里有糖尿病或高血压，点此一并纳入
                </button>
                <FieldInput
                  :field="block.item.field"
                  :type="block.item.type"
                  :unit="block.item.unit"
                  :options="block.item.options"
                  :min="block.item.min"
                  :max="block.item.max"
                  :exclusive="block.item.exclusive"
                  :option-badges="block.item.field === 'goal.careTracks' ? careTrackBadges : undefined"
                  :model-value="answers[block.item.field]"
                  :disabled="status !== 'DRAFT'"
                  :anomaly="!!fieldHint(block.item.field)"
                  @update:model-value="(v) => setAnswer(block.item.field, v)"
                />
                <p
                  v-if="requiredHoldFields.includes(block.item.field) && !isFilled(block.item.field)"
                  class="metric-warn"
                >
                  这题是必填，填完才能进入下一模块
                </p>
                <p v-if="fieldHint(block.item.field)" class="metric-warn">{{ fieldHint(block.item.field) }}</p>
                <div v-if="isFilled(block.item.field)" class="basic-panel-foot basic-panel-foot--source">
                  <span class="q-source">{{ fieldSourceLine(block.item.field) }}</span>
                </div>
              </section>
            </template>
          </template>

          <!-- 其余工作台模块：与基础信息/诉求目标同款题卡 -->
          <template v-else-if="isStdCardModule">
            <template
              v-for="block in stdCardBlocks"
              :key="block.kind === 'pair' ? block.lead.field : block.item.field"
            >
              <section
                v-if="block.kind === 'pair'"
                class="basic-panel basic-extra goals-pair-panel"
                :class="{
                  'is-guide':
                    basicGuideField === block.lead.field ||
                    basicGuideField === block.mate?.field,
                  'is-ai-parsed':
                    isAiParsedField(block.lead.field) ||
                    (!!block.mate && isAiParsedField(block.mate.field)),
                }"
                :data-intake-field="block.lead.field"
              >
                <div class="basic-extra-head">
                  <span class="basic-cell-label">{{ block.no }}. {{ block.title }}</span>
                </div>
                <div class="goals-pair-grid">
                  <div
                    class="basic-cell goals-pair-cell"
                    :data-intake-field="block.lead.field"
                    :class="{
                      'is-guide': basicGuideField === block.lead.field,
                      'is-required-gap': isRequiredGap(block.lead),
                      'is-risk-gap': isRiskGap(block.lead.field),
                      'is-ai-parsed': isAiParsedField(block.lead.field),
                    }"
                  >
                    <div class="basic-cell-head">
                      <span class="basic-cell-label">
                        <i
                          v-if="itemRequired(block.lead)"
                          class="star"
                          :class="{ 'is-miss': !isFilled(block.lead.field) }"
                          aria-hidden="true"
                        >*</i>
                        {{ stdFieldLabel(block.lead) }}
                        <em v-if="isAiParsedField(block.lead.field)" class="ai-parsed-tag">AI 解析</em>
                        <em v-if="isRequiredGap(block.lead)" class="req-miss-tag">必填未填</em>
                        <em v-if="isRiskGap(block.lead.field)" class="risk-miss-tag">影响方案</em>
                      </span>
                      <span v-if="basicStatusKind(block.lead.field) === 'done'" class="confirm-tag confirmed">
                        <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                        已确认
                      </span>
                      <button
                        v-else-if="basicStatusKind(block.lead.field) === 'pending'"
                        type="button"
                        class="confirm-tag pending"
                        @click="confirmPrefillField(block.lead.field)"
                      >
                        待确认
                      </button>
                      <span v-else class="confirm-tag fill-guide">待补充</span>
                    </div>
                    <FieldInput
                      :field="block.lead.field"
                      :type="block.lead.type"
                      :unit="block.lead.unit"
                      :options="block.lead.options"
                      :min="block.lead.min"
                      :max="block.lead.max"
                      :exclusive="block.lead.exclusive"
                      :model-value="answers[block.lead.field]"
                      :disabled="status !== 'DRAFT'"
                      :anomaly="!!fieldHint(block.lead.field)"
                      @update:model-value="(v) => setAnswer(block.lead.field, v)"
                    />
                    <p v-if="fieldHint(block.lead.field)" class="metric-warn">{{ fieldHint(block.lead.field) }}</p>
                    <p v-if="isFilled(block.lead.field)" class="card-source-line">{{ fieldSourceLine(block.lead.field) }}</p>
                  </div>
                  <div
                    v-if="block.mate"
                    class="basic-cell goals-pair-cell"
                    :data-intake-field="block.mate.field"
                    :class="{
                      'is-guide': basicGuideField === block.mate.field,
                      'is-required-gap': isRequiredGap(block.mate),
                      'is-risk-gap': isRiskGap(block.mate.field),
                      'is-ai-parsed': isAiParsedField(block.mate.field),
                    }"
                  >
                    <div class="basic-cell-head">
                      <span class="basic-cell-label">
                        <i
                          v-if="itemRequired(block.mate)"
                          class="star"
                          :class="{ 'is-miss': !isFilled(block.mate.field) }"
                          aria-hidden="true"
                        >*</i>
                        {{ stdFieldLabel(block.mate) }}
                        <em v-if="isAiParsedField(block.mate.field)" class="ai-parsed-tag">AI 解析</em>
                        <em v-if="isRequiredGap(block.mate)" class="req-miss-tag">必填未填</em>
                        <em v-if="isRiskGap(block.mate.field)" class="risk-miss-tag">影响方案</em>
                      </span>
                      <span v-if="basicStatusKind(block.mate.field) === 'done'" class="confirm-tag confirmed">
                        <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                        已确认
                      </span>
                      <button
                        v-else-if="basicStatusKind(block.mate.field) === 'pending'"
                        type="button"
                        class="confirm-tag pending"
                        @click="confirmPrefillField(block.mate.field)"
                      >
                        待确认
                      </button>
                      <span v-else class="confirm-tag fill-guide">待补充</span>
                    </div>
                    <FieldInput
                      :field="block.mate.field"
                      :type="block.mate.type"
                      :unit="block.mate.unit"
                      :options="block.mate.options"
                      :min="block.mate.min"
                      :max="block.mate.max"
                      :exclusive="block.mate.exclusive"
                      :model-value="answers[block.mate.field]"
                      :disabled="status !== 'DRAFT'"
                      :anomaly="!!fieldHint(block.mate.field)"
                      @update:model-value="(v) => setAnswer(block.mate!.field, v)"
                    />
                    <p v-if="fieldHint(block.mate.field)" class="metric-warn">{{ fieldHint(block.mate.field) }}</p>
                    <p v-if="isFilled(block.mate.field)" class="card-source-line">{{ fieldSourceLine(block.mate.field) }}</p>
                  </div>
                </div>
                <p
                  v-if="block.lead.field === 'metric.HEIGHT' && bmi != null"
                  class="std-pair-note"
                >
                  BMI {{ bmi }}<template v-if="bmiBand"> · {{ bmiBand.label }}</template>
                </p>
              </section>

              <section
                v-else
                class="basic-panel basic-extra"
                :class="[
                  stdChoiceClass(block.item),
                  {
                    'is-guide': basicGuideField === block.item.field,
                    'is-required-gap': isRequiredGap(block.item),
                    'is-risk-gap': isRiskGap(block.item.field),
                    'is-ai-parsed': isAiParsedField(block.item.field),
                  },
                ]"
                :data-intake-field="block.item.field"
              >
                <div class="basic-extra-head">
                  <span class="basic-cell-label">
                    <i
                      v-if="itemRequired(block.item)"
                      class="star"
                      :class="{ 'is-miss': !isFilled(block.item.field) }"
                      aria-hidden="true"
                    >*</i>
                    {{ block.no }}. {{ stdFieldLabel(block.item) }}
                    <em v-if="isAiParsedField(block.item.field)" class="ai-parsed-tag">AI 解析</em>
                    <em v-if="isRequiredGap(block.item)" class="req-miss-tag">必填未填</em>
                    <em v-if="isRiskGap(block.item.field)" class="risk-miss-tag">影响方案</em>
                  </span>
                  <span v-if="basicStatusKind(block.item.field) === 'brought'" class="confirm-tag confirmed">
                    <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                    已带出
                  </span>
                  <span v-else-if="basicStatusKind(block.item.field) === 'done'" class="confirm-tag confirmed">
                    <i class="confirm-tag-ico" aria-hidden="true">✓</i>
                    已确认
                  </span>
                  <button
                    v-else-if="basicStatusKind(block.item.field) === 'pending'"
                    type="button"
                    class="confirm-tag pending"
                    @click="confirmPrefillField(block.item.field)"
                  >
                    待确认
                  </button>
                  <span v-else-if="basicStatusKind(block.item.field) === 'pick'" class="confirm-tag pick">
                    待选择
                  </span>
                  <span v-else class="confirm-tag fill-guide">待补充</span>
                </div>
                <p
                  v-if="block.item.field === 'medication.current' && medListNeedsNames(answers[block.item.field])"
                  class="med-nudge"
                >
                  请补充具体的药名与剂量，以便生成更精准的用药提醒
                </p>
                <FieldInput
                  :field="block.item.field"
                  :type="block.item.type"
                  :unit="block.item.unit"
                  :options="block.item.options"
                  :min="block.item.min"
                  :max="block.item.max"
                  :exclusive="block.item.exclusive"
                  :placeholder="
                    block.item.field === 'basic.medical.mainDiscomfort'
                      ? '可以不填，例如最近头晕、没力气'
                      : undefined
                  "
                  :model-value="answers[block.item.field]"
                  :disabled="status !== 'DRAFT'"
                  :anomaly="!!fieldHint(block.item.field)"
                  @update:model-value="(v) => setAnswer(block.item.field, v)"
                />
                <p
                  v-if="requiredHoldFields.includes(block.item.field) && !isFilled(block.item.field)"
                  class="metric-warn"
                >
                  这题是必填，填完才能进入下一模块
                </p>
                <p v-if="adherenceNote(block.item.field)" class="adhere-hint">
                  {{ adherenceNote(block.item.field) }}
                </p>
                <p v-if="fieldHint(block.item.field)" class="metric-warn">{{ fieldHint(block.item.field) }}</p>
                <p
                  v-if="block.item.field === 'measure.method' && answers['measure.method'] === 'SELF_REPORT'"
                  class="self-report-hint"
                >
                  自述数据可能存在误差，建议后续使用设备复测校准。
                </p>
                <div v-if="isFilled(block.item.field)" class="basic-panel-foot basic-panel-foot--source">
                  <span class="q-source">{{ fieldSourceLine(block.item.field) }}</span>
                </div>
              </section>
            </template>
          </template>

          <template v-else>
          <div
            v-for="(it, qi) in currentModule.items"
            v-show="
              (!useMetricBoard || !it.field.startsWith('metric.')) &&
              (it.field !== FIELD_STAFF_AI_SUMMARY || aiSummaryEditRaw || !showAiSummaryBlocks)
            "
            :key="it.field"
            class="q"
            :data-intake-field="it.field"
            :class="{
              hit: highlightHits.some((h) => h.field === it.field),
              req: itemRequired(it),
              filled: isFilled(it.field),
              'required-gap': isRequiredGap(it),
              prefill: isPrefillTone(it.field),
              dirty: isDirty(it.field),
              focus: focusedField === it.field,
              'risk-gap': isRiskGap(it.field),
              'risk-flash': riskFlashFields.includes(it.field),
              'check-pending': checkTourPending.has(it.field),
              'check-current':
                !!checkTour &&
                checkTourPending.has(it.field) &&
                checkTour.fields[checkTour.index] === it.field,
            }"
          >
            <div class="q-head">
              <span v-if="!workbench" class="q-no">{{ qi + 1 }}</span>
              <div class="q-main">
                <div class="q-label-row">
                  <span class="q-label">
                    <i
                      v-if="itemRequired(it)"
                      class="star"
                      :class="{ 'is-miss': !isFilled(it.field) }"
                      aria-hidden="true"
                    >*</i>
                    {{ questionLabelFor(it) }}
                    <em v-if="isRequiredGap(it)" class="req-miss-tag">必填未填</em>
                    <em v-if="isRiskGap(it.field)" class="risk-miss-tag">影响方案</em>
                    <span
                      v-if="it.field !== FIELD_STAFF_AI_SUMMARY && it.field !== 'goal.careTracks' && questionHint(it.label)"
                      class="q-hint"
                    >（{{ questionHint(it.label) }}）</span>
                  </span>
                  <span class="q-tags">
                    <template v-for="prov in [fieldProvenance(it.field)]" :key="it.field + '-prov'">
                      <template v-if="prov">
                        <el-tooltip :content="prov.tip" placement="top" :show-after="280">
                          <span
                            class="prov-tag"
                            :class="[`prov-${prov.kind.toLowerCase()}`, { 'prov-dim': prov.staffEdited }]"
                          >
                            {{ prov.label }}
                          </span>
                        </el-tooltip>
                        <el-tooltip
                          v-if="prov.staffEdited"
                          content="健管师已在患者/预填值基础上修改"
                          placement="top"
                          :show-after="280"
                        >
                          <span class="prov-tag prov-edited">已由健管师修改</span>
                        </el-tooltip>
                      </template>
                    </template>
                    <button
                      v-if="isRiskGap(it.field)"
                      type="button"
                      class="skip-q"
                      @click="skipRiskQuestion(it.field)"
                    >
                      跳过
                    </button>
                    <span v-else-if="it.level === 'FIRST_VISIT' && !itemRequired(it)" class="tag tag-soft">首诊建议</span>
                    <span v-else-if="it.level === 'LATER' && !itemRequired(it)" class="tag tag-later">可后补</span>
                    <span v-if="it.sensitive && !modulePrivacyNotice" class="tag">敏感</span>
                  </span>
                </div>
                <div v-if="isDirty(it.field) && prefill[it.field]" class="prefill-note dirty-note">
                  已改预填值
                  <button type="button" class="restore" @click="restorePrefill(it.field)">
                    恢复
                  </button>
                </div>
                <p v-if="it.field === FIELD_STAFF_AI_SUMMARY" class="ai-edit-hint">
                  按【要点】【风险与禁忌】【建议下一步】分节书写时，上方会自动拆成要点展示。
                </p>
                <button
                  v-if="it.field === 'goal.careTracks' && status === 'DRAFT' && illnessTrackHints.some((t) => !careTracks.includes(t))"
                  type="button"
                  class="track-hint inline"
                  @click="adoptIllnessTrackHints"
                >
                  病史里有糖尿病或高血压，点此一并纳入
                </button>
                <p
                  v-if="it.field === 'medication.current' && medListNeedsNames(answers[it.field])"
                  class="med-nudge"
                >
                  请补充具体的药名与剂量，以便生成更精准的用药提醒
                </p>
                <FieldInput
                  :field="it.field"
                  :type="it.type"
                  :unit="it.unit"
                  :options="it.options"
                  :min="it.min"
                  :max="it.max"
                  :exclusive="it.exclusive"
                  :placeholder="it.field === 'basic.medical.mainDiscomfort' ? '可以不填，例如最近头晕、没力气' : undefined"
                  :option-badges="it.field === 'goal.careTracks' ? careTrackBadges : undefined"
                  :model-value="answers[it.field]"
                  :prefilled="isPrefillTone(it.field)"
                  :dirty="isDirty(it.field)"
                  :disabled="status !== 'DRAFT'"
                  :anomaly="!!fieldHint(it.field)"
                  @update:model-value="(v) => setAnswer(it.field, v)"
                />
                <p v-if="requiredHoldFields.includes(it.field) && !isFilled(it.field)" class="metric-warn">
                  这题是必填，填完才能进入下一模块
                </p>
                <p v-if="adherenceNote(it.field)" class="adhere-hint">{{ adherenceNote(it.field) }}</p>
                <p v-if="fieldHint(it.field)" class="metric-warn">{{ fieldHint(it.field) }}</p>
                <p v-if="it.field === 'measure.method' && answers['measure.method'] === 'SELF_REPORT'" class="self-report-hint">
                  自述数据可能存在误差，建议后续使用设备复测校准。
                </p>
              </div>
            </div>
          </div>
          </template>

          <div class="form-foot" :class="{ 'form-foot--basic': isCardModule }">
            <template v-if="isCardModule">
              <el-button @click="isBasicProfileCard ? onBasicProfilePrev() : goPrevModule()">
                {{ isBasicProfileCard ? '上一步' : prevModuleTitle ? `上一模块：${prevModuleTitle}` : '上一模块' }}
              </el-button>
              <span class="form-foot-spacer" />
              <el-button
                v-if="currentModuleIndex < visibleModules.length - 1"
                plain
                @click="goNextModule"
              >
                下一模块
              </el-button>
              <el-button
                v-if="currentModuleIndex < visibleModules.length - 1"
                type="primary"
                @click="goNextModule"
              >
                下一步：{{ nextModuleTitle || '下一模块' }}
                <span class="form-foot-arrow" aria-hidden="true">→</span>
              </el-button>
              <el-button
                v-else
                type="primary"
                :disabled="status !== 'DRAFT' || openingSummary"
                :loading="submitting || openingSummary"
                @click="openSummary"
              >
                {{
                  openingSummary
                    ? '正在生成最终总结…'
                    : submitting
                      ? '提交中…'
                      : awaitingStaffConfirm
                        ? '去确认提交'
                        : '去提交'
                }}
              </el-button>
            </template>
            <template v-else>
              <el-button :disabled="currentModuleIndex <= 0" @click="goPrevModule">
                {{ workbench && prevModuleTitle ? `上一模块：${prevModuleTitle}` : '上一模块' }}
              </el-button>
              <el-button v-if="workbench && status === 'DRAFT'" @click="persistDraft">保存</el-button>
              <el-button
                v-if="currentModuleIndex < visibleModules.length - 1"
                type="primary"
                plain
                @click="goNextModule"
              >
                {{ workbench && nextModuleTitle ? `下一模块：${nextModuleTitle}` : '下一模块' }}
              </el-button>
              <el-button
                v-else
                type="primary"
                :disabled="status !== 'DRAFT' || openingSummary"
                :loading="submitting || openingSummary"
                @click="openSummary"
              >
                {{
                  openingSummary
                    ? '正在生成最终总结…'
                    : submitting
                      ? '提交中…'
                      : awaitingStaffConfirm
                        ? '去确认提交'
                        : '去提交'
                }}
              </el-button>
            </template>
          </div>
        </template>
        <el-empty v-else description="请选择左侧模块" />
      </main>
      <aside v-if="workbench && currentModule && !extractReview" class="wb-rail" :class="{ 'wb-rail--basic': isCardModule }">
        <h3>
          本模块进度
          <span>{{ isCardModule ? basicProgressCount : currentFilledCount }}/{{ currentVisibleItems.length }}</span>
        </h3>
        <ul>
          <li
            v-for="it in currentVisibleItems"
            :key="it.field"
            role="button"
            tabindex="0"
            :class="[
              isCardModule ? basicRailState(it.field) : { done: isFilled(it.field) },
              { 'is-ai': isAiParsedField(it.field) },
            ]"
            @click="focusRailField(it.field)"
            @keydown.enter.prevent="focusRailField(it.field)"
          >
            <span>{{ cardFieldLabel(it) }}</span>
            <em v-if="isAiParsedField(it.field)" class="wb-rail-ai">AI</em>
            <em v-else-if="isCardModule && basicGuideField === it.field" class="wb-rail-focus">当前焦点</em>
          </li>
        </ul>
        <div v-if="isCardModule" class="wb-tips wb-parse">
          <span class="wb-tips-label">沟通记录解析</span>
          <p class="wb-parse-lead">
            把与客户沟通的原文贴进来，AI 会填入「{{ currentModule.title }}」题目；解析成功后左侧会标「AI 解析」。
          </p>
          <textarea
            v-model="moduleParseText"
            class="wb-parse-box"
            :maxlength="MODULE_PARSE_LIMIT"
            :disabled="status !== 'DRAFT' || moduleParsing"
            rows="5"
            :placeholder="moduleParsePlaceholder"
          />
          <div class="wb-parse-meta">
            <span>{{ moduleParseText.length }} / {{ MODULE_PARSE_LIMIT }}</span>
            <button type="button" class="wb-parse-link" :disabled="moduleParsing" @click="pasteModuleParseText">
              粘贴
            </button>
          </div>
          <button
            type="button"
            class="wb-parse-btn"
            :disabled="status !== 'DRAFT' || moduleParsing || !moduleParseText.trim()"
            @click="runModuleParse"
          >
            {{ moduleParsing ? '正在解析…' : '解析到本模块' }}
          </button>
          <p v-if="moduleParseHint" class="wb-parse-hint">{{ moduleParseHint }}</p>
        </div>
        <p v-else-if="currentModule.script" class="wb-hint">{{ displayScript(currentModule.script) }}</p>
      </aside>

      <aside class="side">
        <section class="panel bmi-panel">
          <h3>体测速览</h3>
          <div class="bmi-hero">
            <div class="bmi-value">{{ bmi ?? '—' }}</div>
            <div class="bmi-meta">
              <span>BMI</span>
              <span v-if="bmiBand" class="bmi-band" :class="bmiBand.tone">{{ bmiBand.label }}</span>
            </div>
          </div>
          <dl class="bmi-rows">
            <div>
              <dt>身高</dt>
              <dd>{{ formatAnswerBrief(answers['metric.HEIGHT']) || '—' }} <small>cm</small></dd>
            </div>
            <div>
              <dt>体重</dt>
              <dd>{{ formatAnswerBrief(answers['metric.WEIGHT']) || '—' }} <small>kg</small></dd>
            </div>
            <div v-if="healthyWeightRange">
              <dt>健康体重</dt>
              <dd>{{ healthyWeightRange.min }}–{{ healthyWeightRange.max }} <small>kg</small></dd>
            </div>
            <div v-if="answers['goal.targetWeightKg'] != null && answers['goal.targetWeightKg'] !== ''">
              <dt>目标体重</dt>
              <dd>
                {{ formatAnswerBrief(answers['goal.targetWeightKg']) }} <small>kg</small>
                <span v-if="targetBmi != null" class="bmi-band" :class="targetBmiBand?.tone">
                  BMI {{ targetBmi }}{{ targetBmiBand ? ` · ${targetBmiBand.label}` : '' }}
                </span>
              </dd>
            </div>
          </dl>
          <p v-if="targetBmi != null && targetBmi < 18.5" class="bmi-caution">
            目标 BMI &lt; 18.5，请上调目标体重或核对身高
          </p>
          <p v-if="lossTargetNotLower" class="bmi-caution">
            减重目标须低于当前体重（当前
            {{ formatAnswerBrief(answers['metric.WEIGHT']) }} kg → 目标
            {{ formatAnswerBrief(answers['goal.targetWeightKg']) }} kg），请核对答卷
          </p>
        </section>

        <!-- 必填缺项入口：与「影响方案」并列，便于从右侧直接定位 -->
        <section v-if="requiredMissingCount" class="panel required-panel">
          <h3>必填未填 · {{ requiredMissingCount }}</h3>
          <p class="risk-panel-tip">点击题目定位；也可点上方「去补全」逐题跳转</p>
          <div class="risk-list">
            <button
              v-for="(it, idx) in requiredPanelItems"
              :key="it.field"
              type="button"
              class="risk-item required-item"
              :class="{ 'is-here': currentModule?.items.some((item) => item.field === it.field) }"
              @click="jumpToField(it.field)"
            >
              <span class="risk-idx">{{ idx + 1 }}</span>
              <span class="risk-label">
                {{ it.label }}
                <small v-if="it.moduleTitle" class="risk-mod">{{ it.moduleTitle }}</small>
              </span>
            </button>
          </div>
          <p v-if="requiredMissingCount > requiredPanelItems.length" class="muted">
            还有 {{ requiredMissingCount - requiredPanelItems.length }} 项
          </p>
          <button type="button" class="required-panel-go" @click="goFirstRequiredMissing()">
            从第一题开始补全
          </button>
        </section>

        <!-- 高风险未问优先：勿被长「高亮追问」挤出视口 -->
        <section v-if="riskUnasked.length" class="panel risk-panel">
          <h3>还会影响方案 · {{ riskUnasked.length }}</h3>
          <p class="risk-panel-tip">点击题目，定位到对应卡片</p>
          <div class="risk-list">
            <button
              v-for="(it, idx) in riskPanelItems"
              :key="it.field"
              type="button"
              class="risk-item"
              :class="{ 'is-here': currentModule?.items.some((item) => item.field === it.field) }"
              @click="jumpToField(it.field)"
            >
              <span class="risk-idx">{{ idx + 1 }}</span>
              <span class="risk-label">
                {{ it.label }}
                <small v-if="moduleTitleOf(it.field)" class="risk-mod">{{ moduleTitleOf(it.field) }}</small>
              </span>
            </button>
          </div>
          <p v-if="riskUnasked.length > riskPanelItems.length" class="muted">
            还有 {{ riskUnasked.length - riskPanelItems.length }} 项
          </p>
        </section>

        <section class="panel hits-panel">
          <div class="panel-head">
            <h3>高亮追问</h3>
            <span v-if="highlightHits.length" class="badge">{{ highlightHits.length }}</span>
          </div>
          <div v-if="highlightHits.length" class="hits">
            <div
              v-for="(h, i) in highlightHits"
              :key="`${h.field}-${i}`"
              class="hit-card"
              :class="severityClass(h.severity)"
            >
              <div class="hit-title">{{ labelOf(h.field, h.label) }}</div>
              <div class="hit-meta">{{ severityLabel(h.severity) }}</div>
              <p v-if="h.followUp">{{ h.followUp }}</p>
              <p v-if="h.planEffect" class="plan">方案影响：{{ h.planEffect }}</p>
              <button type="button" class="hit-jump" @click="jumpToField(h.field)">去查看</button>
            </div>
          </div>
          <p v-else class="muted">填写时若命中风险题，追问会出现在这里</p>
        </section>
      </aside>
    </div>

    <el-dialog v-model="submitGuardOpen" title="还有必填项未完成" width="440px" align-center>
      <p class="guard-copy">
        当前还有 {{ incompleteRequiredModules.length }} 个必填模块未完成（{{
          incompleteRequiredModules.map((m) => m.title).join('、')
        }}），请补全后再提交。
      </p>
      <p v-if="!consentReady" class="guard-note">若仍要提交，请先在「隐私授权」中完成勾选。</p>
      <template #footer>
        <el-button @click="goGuardModule(incompleteRequiredModules[0]?.code || 'CONSENT')">去补全</el-button>
        <el-button v-if="!consentReady" type="primary" @click="goGuardModule('CONSENT')">去勾选隐私授权</el-button>
        <el-button v-else type="primary" @click="forceSubmitDespiteGaps">仍要提交</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="riskGuardOpen" title="还有会改方案的题没填" width="460px" align-center>
      <p class="guard-copy">
        还有 <strong>{{ riskUnasked.length }} 题</strong>没填（{{ riskNameHead }}等）。不填也能出方案，只是会按已经问到的信息来写。
      </p>
      <el-checkbox v-model="riskAck" class="guard-check">已知晓，仍要提交</el-checkbox>
      <template #footer>
        <el-button @click="backToRisk">返回填写</el-button>
        <el-button type="primary" :disabled="!riskAck" @click="confirmRiskSubmit">仍要提交</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="summaryOpen"
      class="intake-summary-dialog"
      title="提交前确认"
      width="640px"
      align-center
      destroy-on-close
    >
      <div class="sum">
        <p v-if="!(localCompleteness.requiredMissing?.length)" class="sum-ok-line"> 必收项已填齐</p>
        <section v-else class="sum-miss">
          <h4>必收缺项（{{ localCompleteness.requiredMissing.length }}）</h4>
          <div class="sum-risk-list">
            <button
              v-for="(f, idx) in localCompleteness.requiredMissing"
              :key="f"
              type="button"
              class="sum-risk-item"
              @click="jumpToField(f)"
            >
              <span class="risk-idx">{{ idx + 1 }}</span>
              <span class="risk-label">{{ labelOf(f) }}</span>
            </button>
          </div>
        </section>

        <section v-if="riskUnasked.length" id="intake-sum-risks" class="sum-warn-box">
          <button type="button" class="sum-warn-head" @click="riskListOpen = !riskListOpen">
            <span>还会影响方案（共 {{ riskUnasked.length }} 题）</span>
            <span>{{ riskListOpen ? '收起' : '展开查看' }}</span>
          </button>
          <div v-if="riskListOpen" class="sum-scroll">
            <div v-for="g in riskGroups" :key="g.title" class="sum-group">
              <h5>{{ g.title }}（{{ g.items.length }}项）</h5>
              <div class="sum-risk-list">
                <button
                  v-for="it in g.items"
                  :key="it.field"
                  type="button"
                  class="sum-risk-item"
                  @click="jumpToField(it.field)"
                >
                  <span class="risk-label">{{ it.label }}</span>
                </button>
              </div>
            </div>
          </div>
        </section>

        <section class="sum-ai">
          <div class="sum-ai-head">
            <span class="sum-ai-tag"> AI 智能生成</span>
            <button
              v-if="riskUnasked.length"
              type="button"
              class="link"
              @click="fillFirstRiskFromSummary"
            >
              去补录（暂时保存草稿）
            </button>
          </div>
          <IntakeAiSummaryBlocks
            v-if="hasAiSummary"
            class="ai-preview-blocks"
            compact
            :parsed="aiSummaryParsed"
          />
          <template v-else-if="isSupplement">
            <p class="muted">尚未生成；待补问卷可跳过。</p>
          </template>
          <template v-else>
            <p class="sum-warn">尚未生成或已清空，正式首诊须有总结正文后再提交。</p>
            <button type="button" class="link" @click="jumpToAiSummary">去 AI 总结模块</button>
          </template>
        </section>

        <section v-if="changeRows.length" class="sum-changes">
          <h4>变更对照</h4>
          <ul class="change-list">
            <li v-for="row in changeRows" :key="row.field" class="change-row">
              <span class="change-label">{{ row.label }}</span>
              <span class="change-diff">
                <template v-if="row.fromAbsurd">
                  <span class="change-from-hint">原始档案缺失/异常</span>
                  <span class="change-arrow">→</span>
                  <b class="change-to">已更新为 {{ row.toText }}</b>
                </template>
                <template v-else-if="row.fromText">
                  <s class="change-from">{{ row.fromText }}</s>
                  <span class="change-arrow">→</span>
                  <b class="change-to">{{ row.toText }}</b>
                </template>
                <template v-else>
                  <span class="change-new-tag">新填</span>
                  <b class="change-to">{{ row.toText }}</b>
                </template>
              </span>
            </li>
          </ul>
        </section>

        <section v-if="checkActions.length" class="sum-checks">
          <h4>数据核对提醒（{{ checkActions.length }}项）</h4>
          <ul class="check-list">
            <li
              v-for="item in checkActions"
              :key="item.key"
              class="check-item"
              :class="`tone-${item.tone}`"
            >
              <div class="check-body">
                <strong class="check-title">{{ item.title }}</strong>
                <p class="check-detail">{{ item.detail }}</p>
              </div>
              <button type="button" class="check-cta" @click="startCheckTour(item.field)">
                {{ item.cta }}
              </button>
            </li>
          </ul>
        </section>
      </div>
      <template #footer>
        <div class="sum-foot">
          <div v-if="riskUnasked.length" class="sum-foot-ack">
            <el-checkbox v-model="riskAck">这几题还没问，仍要提交</el-checkbox>
            <button type="button" class="sum-foot-link" @click="revealUnaskedRisks">
              查看未问的 {{ riskUnasked.length }} 题
            </button>
          </div>
          <div class="sum-foot-actions">
            <el-button @click="summaryOpen = false">返回修改</el-button>
            <el-button
              type="primary"
              :loading="submitting"
              :disabled="!canSubmit || (riskUnasked.length > 0 && !riskAck)"
              @click="doSubmit()"
            >
              {{
                isSupplement
                  ? '提交待补'
                  : riskUnasked.length
                    ? awaitingStaffConfirm
                      ? '仍要确认提交'
                      : '仍要提交'
                    : awaitingStaffConfirm
                      ? '确认并提交评估'
                      : '提交并完成首诊'
              }}
            </el-button>
          </div>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.intake {
  position: relative;
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: var(--ink-50);
}

.intake--embedded {
  background: transparent;
  height: 100%;
}

.intake--embedded .body {
  grid-template-columns: 168px minmax(0, 1fr);
}

.intake--embedded .side {
  display: none;
}

.intake--workbench .body {
  grid-template-columns: 220px minmax(0, 1fr) 240px;
}
.intake--workbench.intake--embedded .body {
  /* shellChrome 工作台：embedded 不得压成两列，需与顶栏三区同宽竖线对齐 */
  grid-template-columns: 220px minmax(0, 1fr) 240px;
}
.intake--workbench .nav {
  border-right: 1px solid rgba(226, 232, 240, 0.7);
}
.intake--workbench .wb-rail {
  width: auto;
  min-width: 0;
  border-left: 1px solid rgba(226, 232, 240, 0.7);
}
.nav-more {
  border: 0;
  background: transparent;
  color: var(--brand-700);
  font-size: 12px;
  cursor: pointer;
}
.metric-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.metric-actions button,
.metric-hist {
  border: 0;
  background: transparent;
  color: var(--brand-600);
  font-size: 12px;
  cursor: pointer;
}
.metric-history {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: 10px;
  background: var(--ink-50);
}
.metric-history p,
.metric-history li {
  margin: 0;
  color: var(--ink-600);
  font-size: 12px;
  line-height: 1.5;
}
.metric-history ul {
  margin: 0;
  padding-left: 16px;
}
.nav-more {
  margin: 8px 10px;
}
.wb-rail {
  overflow: auto;
  padding: 16px 14px;
  background: rgba(255, 255, 255, 0.42);
}
.wb-rail h3 {
  display: flex;
  justify-content: space-between;
  margin: 0 0 10px;
  font-size: 13px;
}
.wb-rail ul {
  margin: 0;
  padding: 0;
  list-style: none;
}
.wb-rail li {
  padding: 6px 0 6px 16px;
  color: var(--ink-500);
  font-size: 13px;
  cursor: pointer;
  border-radius: 8px;
  transition: background 0.15s ease;
}
.wb-rail li:hover {
  background: rgba(248, 250, 252, 0.9);
}
.wb-rail li.done {
  color: var(--success-600);
}
.wb-rail--basic li {
  position: relative;
  display: flex;
  align-items: center;
  gap: 6px;
  padding-left: 22px;
  color: var(--ink-600);
}
.wb-rail-focus {
  margin-left: auto;
  font-style: normal;
  font-size: 11px;
  color: #2563eb;
}
.wb-rail--basic li::before {
  content: '';
  position: absolute;
  left: 2px;
  top: 50%;
  width: 12px;
  height: 12px;
  margin-top: -6px;
  border-radius: 50%;
  box-sizing: border-box;
}
.wb-rail--basic li.todo::before {
  border: 1.5px solid #c9d2e0;
  background: transparent;
}
.wb-rail--basic li.current::before {
  border: 0;
  background: #3b82f6;
}
.wb-rail--basic li.done {
  color: var(--ink-700);
}
.wb-rail--basic li.done::before {
  content: '✓';
  width: auto;
  height: auto;
  margin-top: -0.55em;
  border: 0;
  background: transparent;
  color: #16a34a;
  font-size: 12px;
  font-weight: 700;
  line-height: 1;
}
.wb-hint {
  margin: 14px 0 0;
  color: var(--ink-500);
  font-size: 12px;
  line-height: 1.5;
}
.wb-tips {
  margin-top: 18px;
  padding: 12px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e8eef6;
}
.wb-tips-label {
  display: block;
  margin-bottom: 8px;
  font-size: 12px;
  font-weight: 650;
  color: #64748b;
}
.wb-tips p {
  margin: 0 0 6px;
  color: #64748b;
  font-size: 12px;
  line-height: 1.55;
}
.wb-tips p:last-child {
  margin-bottom: 0;
}
.wb-parse-lead {
  margin: 0 0 8px !important;
  color: #64748b;
  font-size: 12px;
  line-height: 1.5;
}
.wb-parse-box {
  width: 100%;
  box-sizing: border-box;
  resize: vertical;
  min-height: 96px;
  padding: 8px 10px;
  border: 1px solid #dbe4f0;
  border-radius: 8px;
  background: #fff;
  color: #0f172a;
  font: inherit;
  font-size: 12px;
  line-height: 1.5;
}
.wb-parse-box:focus {
  outline: none;
  border-color: #93c5fd;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}
.wb-parse-box:disabled {
  opacity: 0.7;
  background: #f8fafc;
}
.wb-parse-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 6px;
  color: #94a3b8;
  font-size: 11px;
}
.wb-parse-link {
  border: none;
  background: transparent;
  color: #2563eb;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  padding: 0;
}
.wb-parse-link:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.wb-parse-btn {
  width: 100%;
  margin-top: 10px;
  height: 34px;
  border: none;
  border-radius: 8px;
  background: #2563eb;
  color: #fff;
  font-size: 13px;
  font-weight: 650;
  cursor: pointer;
}
.wb-parse-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.wb-parse-hint {
  margin: 8px 0 0 !important;
  color: #475569;
  font-size: 12px;
  line-height: 1.45;
}
.wb-rail li.is-ai span {
  color: #1d4ed8;
}
.wb-rail-ai {
  margin-left: 6px;
  padding: 1px 5px;
  border-radius: 999px;
  background: #dbeafe;
  color: #1d4ed8;
  font-size: 10px;
  font-style: normal;
  font-weight: 700;
  line-height: 1.3;
}
.ai-parsed-tag {
  display: inline-flex;
  align-items: center;
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #dbeafe;
  color: #1d4ed8;
  font-size: 11px;
  font-style: normal;
  font-weight: 700;
  line-height: 1.35;
  vertical-align: middle;
}
.basic-panel.is-ai-parsed,
.basic-cell.is-ai-parsed {
  border-color: #93c5fd;
  box-shadow: 0 0 0 1px rgba(37, 99, 235, 0.08);
  background: linear-gradient(180deg, #f8fbff 0%, #ffffff 48%);
}
.metric-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
.metric-card {
  padding: 14px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.86);
}
.metric-card header {
  display: flex;
  justify-content: space-between;
  margin-bottom: 8px;
  font-size: 13px;
  font-weight: 650;
}
.metric-card header em {
  font-style: normal;
  font-size: 12px;
  color: var(--success-600);
}
.metric-card header em.wait {
  color: var(--amber-700);
}
.metric-card p,
.metric-extra small {
  margin: 8px 0 0;
  color: var(--ink-400);
  font-size: 12px;
}
.bmi-card strong {
  font-size: 28px;
  color: var(--brand-700);
}
.metric-extra {
  margin-top: 16px;
}
.metric-extra h3 {
  margin: 0 0 8px;
  font-size: 13px;
}
.metric-extra-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
.workbench-brand {
  color: var(--brand-700);
}

.top {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  padding: 10px 16px;
  background: var(--white);
  border-bottom: 0 solid var(--ink-200);
  flex-shrink: 0;
}
.top--shell {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr) 240px;
  align-items: stretch;
  gap: 0;
  height: 56px;
  min-height: 56px;
  padding: 0;
  border-top: 1px solid rgba(226, 232, 240, 0.8);
  border-bottom: 1px solid rgba(226, 232, 240, 0.8);
  background: #fff;
}
.top-zone {
  display: flex;
  align-items: center;
  min-width: 0;
  min-height: 0;
}
.top-zone--left {
  flex-shrink: 0;
  padding: 0 16px;
  border-right: 1px solid rgba(226, 232, 240, 0.7);
}
.top-zone--mid {
  flex: 1;
  justify-content: space-between;
  gap: 16px;
  padding: 0 24px;
}
.top-zone--right {
  flex-shrink: 0;
  justify-content: flex-end;
  gap: 10px;
  padding: 0 16px;
  border-left: 1px solid rgba(226, 232, 240, 0.7);
}

.top-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 160px;
}

.back {
  border: 1px solid var(--ink-200);
  background: var(--white);
  color: var(--ink-600);
  cursor: pointer;
  font-size: 13px;
  border-radius: 8px;
  padding: 6px 10px;
}

.back:hover {
  border-color: var(--ink-300);
  color: var(--ink-800);
}

.who {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.who strong {
  font-size: 15px;
  color: var(--ink-800);
}

.who .sub {
  font-size: 12px;
  color: var(--ink-400);
}

.top-mid {
  display: flex;
  align-items: center;
  gap: 12px;
  flex: 1;
  min-width: 120px;
}

.archive-meter {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  margin: 2px 8px 10px;
  padding: 10px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e8eef6;
}
.archive-meter--compact {
  width: 100%;
  margin: 0;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  gap: 10px;
}

.archive-meter-ring {
  width: 48px;
  height: 48px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}
.archive-meter--compact .archive-meter-ring {
  width: 36px;
  height: 36px;
}

.archive-meter-ring span {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: white;
  color: var(--ink-800);
  font-size: 11px;
  font-weight: 700;
}
.archive-meter--compact .archive-meter-ring span {
  width: 28px;
  height: 28px;
  font-size: 10px;
}

.archive-meter.done .archive-meter-ring span {
  color: var(--success-600);
}

.archive-meter-copy {
  min-width: 0;
  display: grid;
  gap: 2px;
}
.archive-meter--compact .archive-meter-copy {
  gap: 3px;
  flex: 1;
}

.archive-meter-copy strong {
  font-size: 12px;
  font-weight: 650;
  color: var(--ink-700);
}

.archive-meter-copy small {
  font-size: 11px;
  line-height: 1.35;
  color: var(--ink-400);
}
.archive-meter--compact .archive-meter-copy small {
  font-size: 10px;
  color: #94a3b8;
}
.archive-meter-bar {
  display: block;
  width: 100%;
  max-width: 108px;
  height: 3px;
  border-radius: 999px;
  background: #e2e8f0;
  overflow: hidden;
}
.archive-meter-bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: #2563eb;
}
.archive-meter.done .archive-meter-bar i {
  background: #16a34a;
}

.mode-mini {
  position: relative;
  z-index: 2;
  display: inline-flex;
  padding: 3px;
  border-radius: 999px;
  background: #f1f5f9;
  border: 1px solid #e2e8f0;
}

.mode-mini button {
  appearance: none;
  border: none;
  background: transparent;
  color: #64748b;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  padding: 7px 12px;
  border-radius: 999px;
  cursor: pointer;
}

.mode-mini button.on {
  background: #2563eb;
  color: #fff;
  box-shadow: 0 1px 2px rgba(37, 99, 235, 0.25);
}

.top-btn {
  appearance: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 32px;
  padding: 0 12px;
  border-radius: 8px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  cursor: pointer;
  white-space: nowrap;
}
.top-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.top-btn--ghost {
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #334155;
}
.top-btn--ghost:hover:not(:disabled) {
  background: #f8fafc;
}
.top-btn--primary {
  border: 0;
  padding: 0 16px;
  background: #2563eb;
  color: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}
.top-btn--primary:hover:not(:disabled) {
  background: #1d4ed8;
}
.save-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #cbd5e1;
  flex-shrink: 0;
}
.save-dot.on {
  background: #16a34a;
}
.save-dot.err {
  background: #d97706;
}

.confirm-patient-banner {
  flex-shrink: 0;
  margin: 8px 12px 0;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--blue-50);
  border: 1px solid var(--brand-200);
  color: var(--auto-1e3a8a);
  font-size: 13px;
  line-height: 1.5;
}
.confirm-patient-banner p {
  margin: 0;
}

.paste-hint {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 8px 12px 0;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--teal-25);
  border: 1px solid var(--teal-25);
}

.paste-hint p {
  flex: 1;
  min-width: 0;
  margin: 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--auto-115e59);
}

.paste-go,
.paste-dismiss {
  flex: none;
  height: 26px;
  padding: 0 10px;
  border-radius: 6px;
  font-size: 12px;
  cursor: pointer;
}

.paste-go {
  border: 0;
  background: var(--teal-600);
  color: var(--white);
}

.paste-dismiss {
  border: 1px solid var(--teal-25);
  background: var(--white);
  color: var(--auto-115e59);
}

.gap-line {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 8px 12px 0;
  padding: 6px 10px;
  border-radius: 8px;
  background: var(--amber-100);
  border: 1px solid var(--amber-200);
}

.gap-line.required {
  background: var(--rose-100);
  border-color: var(--rose-200);
}

.gap-line.required .gap-line-text {
  color: var(--rose-800);
}

.gap-line.required .gap-go {
  border-color: var(--rose-300);
  color: var(--rose-700);
  background: var(--white);
}

.gap-line.soft {
  background: var(--ink-50);
  border-color: var(--ink-200);
}

.gap-line.soft .gap-line-text,
.gap-line.soft .gap-go {
  color: var(--ink-600);
  border-color: var(--ink-200);
}

.gap-line-text {
  flex: 1;
  min-width: 0;
  margin: 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--amber-800);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.gap-line.required .gap-line-text {
  white-space: normal;
}

.gap-line-text strong {
  font-weight: 700;
}

.gap-go {
  flex-shrink: 0;
  border: 1px solid var(--auto-f5d78e);
  background: var(--white);
  color: var(--amber-800);
  font-size: 12px;
  font-weight: 700;
  line-height: 1;
  padding: 6px 10px;
  border-radius: 999px;
  cursor: pointer;
}

.gap-inline {
  appearance: none;
  border: none;
  background: transparent;
  margin-left: 6px;
  padding: 0;
  font: inherit;
  font-weight: 600;
  color: var(--amber-800);
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 2px;
  white-space: nowrap;
}

.gap-inline:hover {
  color: var(--amber-900);
}

.gap-line.required .gap-inline {
  color: var(--rose-700);
}

.gap-line.required .gap-inline:hover {
  color: var(--rose-800);
}

.gap-go:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.gap-line.check-tour {
  background: var(--rose-100);
  border-color: var(--rose-200);
}

.gap-line.check-tour .gap-line-text {
  color: var(--rose-800);
  white-space: normal;
}

.gap-line.check-tour .gap-go {
  border-color: var(--rose-300);
  color: var(--rose-700);
  background: var(--white);
}

.gap-line.check-tour .gap-go-done {
  background: var(--rose-700);
  border-color: var(--rose-700);
  color: var(--white);
}

.gap-line.check-tour .gap-go-done:hover {
  background: var(--rose-800);
  border-color: var(--rose-800);
  color: var(--white);
}

.guard-copy {
  margin: 0;
  font-size: 14px;
  line-height: 1.6;
  color: var(--ink-800);
}

.guard-note {
  margin: 8px 0 0;
  font-size: 13px;
  color: var(--amber-600);
}

.guard-check {
  margin-top: 12px;
  align-items: flex-start;
  white-space: normal;
}

.ai-source {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
  color: var(--ink-500);
  background: var(--ink-100);
}

.ai-source.llm {
  color: var(--violet-700);
  background: var(--auto-ede9fe);
}

.track-hint.inline {
  display: inline-block;
  margin: 0 0 8px;
  padding: 0;
}

.track-switch {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 4px 8px 4px 10px;
  border-radius: 12px;
  background: var(--blue-50);
  border: 1px solid var(--brand-200);
}

.track-switch-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--brand-800);
  white-space: nowrap;
}

.track-btns {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px;
}

.track-btn {
  appearance: none;
  border: 1px solid var(--blue-300);
  background: var(--white);
  color: var(--brand-900);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.2;
  padding: 6px 10px;
  border-radius: 8px;
  cursor: pointer;
}

.track-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.track-btn.on {
  background: var(--blue-600);
  border-color: var(--blue-600);
  color: var(--white);
}

.track-btn-none.on {
  background: var(--ink-500);
  border-color: var(--ink-500);
}

.track-hint {
  appearance: none;
  border: none;
  background: transparent;
  color: var(--amber-600);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  padding: 0 4px;
  text-decoration: underline;
  text-underline-offset: 2px;
}

.mode-switch {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 6px 4px 10px;
  border-radius: 12px;
  background: var(--success-50);
  border: 1px solid var(--green-200);
}

.mode-switch-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--success-600);
  white-space: nowrap;
}

.mode-switch-group :deep(.el-radio-button__inner) {
  display: inline-flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  height: auto;
  min-height: 40px;
  padding: 6px 14px;
  line-height: 1.15;
  border-radius: 0 !important;
  border-color: var(--auto-6ee7b7) !important;
  background: var(--white);
  box-shadow: none !important;
}

.mode-switch-group :deep(.el-radio-button:first-child .el-radio-button__inner) {
  border-radius: 8px 0 0 8px !important;
}

.mode-switch-group :deep(.el-radio-button:last-child .el-radio-button__inner) {
  border-radius: 0 8px 8px 0 !important;
}

.mode-switch-group :deep(.el-radio-button__original-radio:checked + .el-radio-button__inner) {
  background: var(--green-600) !important;
  border-color: var(--green-600) !important;
  color: var(--white) !important;
}

.mode-btn-title {
  font-size: 14px;
  font-weight: 700;
}

.mode-btn-desc {
  font-size: 11px;
  font-weight: 400;
  opacity: 0.85;
}

.pills {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  font-size: 12px;
  color: var(--ink-600);
  background: var(--ink-50);
  border: 1px solid var(--ink-200);
  white-space: nowrap;
}

.gap-pill {
  font: inherit;
  cursor: pointer;
}

.gap-banner {
  flex-shrink: 0;
  margin: 0 16px;
  padding: 10px 12px;
  border: 1px solid var(--auto-f0d59a);
  border-radius: 10px;
  background: var(--auto-fff9eb);
}

.gap-banner-title {
  font-size: 12px;
  font-weight: 700;
  color: var(--amber-800);
  margin-bottom: 6px;
}

.gap-banner-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}

.gap-chip {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  border: 1px solid var(--auto-e8d2a0);
  background: var(--white);
  border-radius: 999px;
  padding: 4px 10px;
  font-size: 12px;
  color: var(--auto-5a4a28);
  cursor: pointer;
}

.gap-chip:hover {
  border-color: var(--auto-d4b56a);
  background: var(--auto-fffdf7);
}

.gap-chip em {
  font-style: normal;
  font-size: 11px;
  color: var(--auto-a07830);
}

.gap-more {
  font-size: 12px;
  color: var(--auto-a07830);
}

.pill.warn {
  color: var(--rose-700);
  background: var(--rose-100);
  border-color: var(--rose-200);
}

.pill.soft {
  color: var(--amber-600);
  background: var(--amber-100);
  border-color: var(--amber-200);
}

.pill.pct {
  position: relative;
  overflow: hidden;
  min-width: 64px;
  justify-content: center;
  padding: 0 12px;
  color: var(--ink-700);
  font-variant-numeric: tabular-nums;
}

.pct-bar {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  background: color-mix(in srgb, var(--brand-500) 22%, transparent);
  pointer-events: none;
}

.pill.pct em {
  position: relative;
  font-style: normal;
  font-weight: 600;
}

.top-right {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-left: auto;
}

.save {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 500;
  color: #64748b;
  white-space: nowrap;
}

.save.ok {
  color: #64748b;
}
.top-zone--mid .save {
  margin-left: auto;
}

.save-check {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: var(--green-600);
  color: var(--white);
  font-size: 11px;
  font-style: normal;
  font-weight: 700;
  line-height: 1;
}

.save.err {
  color: var(--amber-600);
}

.body {
  flex: 1;
  display: grid;
  grid-template-columns: 200px minmax(0, 1fr) 340px;
  min-height: 0;
}

.nav {
  overflow: auto;
  padding: 12px 10px;
  border-right: 0 solid var(--ink-200);
  background: var(--white);
}
.nav--shell {
  padding-top: 8px;
}

.nav-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12px;
  font-weight: 650;
  letter-spacing: 0.04em;
  color: var(--ink-500);
  padding: 6px 10px 12px;
}

.nav-legend {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  letter-spacing: 0;
  text-transform: none;
  font-size: 11px;
  font-weight: 500;
  color: var(--ink-400);
  white-space: nowrap;
}

.nav-legend .nav-mark {
  margin-right: -2px;
}

.nav-alerts {
  display: grid;
  gap: 6px;
  margin: 0 0 10px;
}

.nav-alert {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 10px;
  border-radius: 10px;
  cursor: pointer;
  font: inherit;
  text-align: left;
}

.nav-alert--required {
  border: 1px solid #fecdd3;
  background: #fff1f2;
}

.nav-alert--required:hover {
  background: #ffe4e6;
}

.nav-alert--risk {
  border: 1px solid var(--amber-200);
  background: var(--amber-50);
}

.nav-alert--risk:hover {
  background: var(--amber-100);
}

.nav-alert-label {
  font-size: 12px;
  font-weight: 650;
}

.nav-alert--required .nav-alert-label {
  color: #be123c;
}

.nav-alert--risk .nav-alert-label {
  color: var(--amber-800);
}

.nav-alert-count {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  color: var(--white);
  font-size: 11px;
  font-weight: 700;
  line-height: 18px;
  text-align: center;
}

.nav-alert--required .nav-alert-count {
  background: #e11d48;
}

.nav-alert--risk .nav-alert-count {
  background: var(--amber-500);
}

.nav-alert-go {
  margin-left: auto;
  font-size: 12px;
  font-weight: 600;
}

.nav-alert--required .nav-alert-go {
  color: #be123c;
}

.nav-alert--risk .nav-alert-go {
  color: var(--amber-800);
}

.nav-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  text-align: left;
  border: 1px solid transparent;
  background: transparent;
  padding: 10px 12px;
  border-radius: 10px;
  font-size: 13px;
  color: var(--ink-700);
  cursor: pointer;
  margin-bottom: 4px;
}

.nav-item:hover {
  background: var(--ink-50);
}

.nav-item.on,
.nav-item.on:hover {
  background: #e8f1ff;
  border-color: #cfe0fb;
  color: var(--brand-700);
  font-weight: 700;
  box-shadow: inset 3px 0 0 var(--brand-500);
}
.nav-item.on::after,
.nav-item.on::before {
  content: none !important;
}
.nav-item.on .nav-marks {
  /* 选中态只保留左侧蓝条与浅蓝底，不叠英文/多余角标 */
  opacity: 0.9;
}
.nav-item:focus-visible {
  outline: 2px solid var(--brand-500);
  outline-offset: 2px;
}

.nav-item.next:not(.on) {
  background: var(--orange-50);
  color: var(--orange-800);
  font-weight: 600;
}

.nav-mark {
  flex-shrink: 0;
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: var(--ink-300);
}

.nav-mark.ok {
  background: var(--success-500);
  box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.12);
}

.nav-mark.miss,
.nav-mark.suggest {
  background: var(--rose-500);
  box-shadow: 0 0 0 3px rgba(244, 63, 94, 0.12);
}

.nav-mark.pending {
  background: var(--amber-500);
  box-shadow: 0 0 0 3px rgba(245, 158, 11, 0.12);
}

.nav-mark.suggest {
  background: var(--amber-500);
}

.nav-marks {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
  flex-shrink: 0;
  padding-left: 4px;
}

.self-report-hint {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--ink-400);
}

.med-nudge {
  margin: 0 0 8px;
  font-size: 12px;
  line-height: 1.45;
  color: var(--ink-400);
}

.metric-warn {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--rose-600);
}

.nav-idx {
  width: 20px;
  height: 20px;
  border-radius: 6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  font-weight: 600;
  color: var(--ink-500);
  background: var(--ink-100);
  flex-shrink: 0;
}

.nav-item.on .nav-idx {
  background: var(--brand-100);
  color: var(--brand-700);
}

.nav-copy {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.nav-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  line-height: 1.35;
}

.nav-item.on .nav-title {
  color: var(--brand-700);
}

.nav-fill {
  font-size: 11px;
  color: var(--ink-400);
  font-variant-numeric: tabular-nums;
}

.nav-prov {
  font-size: 11px;
  line-height: 1.2;
  color: var(--ink-400);
  font-weight: 500;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.nav-item.on .nav-fill,
.nav-item.on .nav-prov {
  color: var(--brand-600);
}

.nav-item .dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--ink-300);
  flex-shrink: 0;
}

.nav-item.red .dot {
  background: var(--rose-500);
}

.nav-item.orange .dot {
  background: var(--amber-500);
}

.nav-item.green .dot {
  background: var(--success-500);
}

.empty-nav {
  font-size: 12px;
  color: var(--ink-400);
  padding: 8px;
}

.form {
  overflow: auto;
  padding: 18px 24px 40px;
  min-width: 0;
}

.form--canvas {
  background: #f4f7fa;
  /* 取消顶 padding，避免 sticky 标题与上方操作栏之间漏出滚动内容 */
  padding-top: 0;
}

.form-pin.is-sticky {
  position: sticky;
  top: 0;
  z-index: 10;
  margin: 0 -24px 16px;
  padding: 12px 24px 12px;
  background: rgba(244, 247, 250, 0.95);
  backdrop-filter: blur(6px);
  -webkit-backdrop-filter: blur(6px);
  border-bottom: 1px solid rgba(226, 232, 240, 0.95);
  box-shadow: 0 8px 16px -12px rgba(15, 23, 42, 0.18);
}
/* 向上多盖 2px，挡住亚像素缝 / 操作栏底边 */
.form-pin.is-sticky::before {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  top: -2px;
  height: 4px;
  background: rgba(244, 247, 250, 0.95);
  pointer-events: none;
}
.form-pin.is-sticky .form-head {
  margin-bottom: 10px;
}
.form-pin.is-sticky .basic-script,
.form-pin.is-sticky .script {
  margin-bottom: 0;
}

.form-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.form-head-text {
  min-width: 0;
}
.form-head-text--inline {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}

.mod-kicker {
  margin: 0 0 4px;
  font-size: 12px;
  color: var(--ink-400);
}

.mod-title {
  margin: 0;
  font-size: 18px;
  color: var(--ink-800);
  line-height: 1.3;
}

.mod-badge {
  flex-shrink: 0;
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.88);
  border: 1px solid #e2e8f0;
  color: #64748b;
  font-size: 12px;
  font-weight: 550;
  line-height: 1.3;
  white-space: nowrap;
}

.mod-sub {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--ink-400);
  line-height: 1.4;
}

.basic-script {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin: 0 0 16px;
  padding: 12px 16px;
  border: 1px solid #dbeafe;
  border-radius: 12px;
  background: rgba(239, 246, 255, 0.7);
}
.basic-script-ico {
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  margin-top: 1px;
  flex-shrink: 0;
  color: #3b82f6;
}
.basic-script-ico svg {
  width: 18px;
  height: 18px;
}
.basic-script p {
  margin: 0;
  flex: 1;
  min-width: 0;
  color: #475569;
  font-size: 13px;
  line-height: 1.65;
}
.basic-script-copy {
  flex-shrink: 0;
  height: 24px;
  margin-top: 0;
  padding: 0 8px;
  border: 1px solid #bfdbfe;
  border-radius: 6px;
  background: #fff;
  color: #1d4ed8;
  font-size: 12px;
  line-height: 22px;
  cursor: pointer;
}
.basic-script-copy:hover {
  background: #eff6ff;
}
.basic-script-copy:focus-visible {
  outline: 2px solid #2563eb;
  outline-offset: 2px;
}
.basic-script-copy.done {
  border-color: #bbf7d0;
  color: #166534;
  background: #f0fdf4;
}
.script {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 6px 10px;
}
.script .script-label {
  grid-column: 1 / -1;
}
.script p {
  margin: 0;
  min-width: 0;
}

.form-nav {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}

.script {
  font-size: 13px;
  color: var(--ink-600);
  background: var(--white);
  border: 1px solid var(--ink-200);
  border-left: 4px solid var(--brand-400);
  border-radius: 0;
  padding: 12px 14px;
  margin-bottom: 16px;
  line-height: 1.55;
}

.script.internal {
  border-left-color: var(--ink-400);
  background: var(--ink-50);
  color: var(--ink-500);
}

.script.internal .script-label {
  color: var(--ink-500);
}

.script-label {
  display: block;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--brand-600);
  margin-bottom: 4px;
}

.ai-summary-bar {
  margin-bottom: 14px;
  padding: 12px 14px;
  border: 1px solid var(--teal-25);
  border-radius: 12px;
  background: var(--teal-25);
}

.ai-summary-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.ai-gen-btn.ai-gen-ready {
  animation: ai-gen-breathe 2.6s ease-in-out infinite;
}

@keyframes ai-gen-breathe {
  0%,
  100% {
    box-shadow: 0 0 0 0 var(--brand-a18);
  }
  50% {
    box-shadow: 0 0 0 5px var(--brand-a06);
  }
}

.ai-meta {
  font-size: 12px;
  color: var(--ink-500);
}

.ai-summary-blocks {
  margin-top: 12px;
  padding-top: 12px;
  border-top: 0 solid var(--auto-rgba-15118110012);
}

.ai-summary-snapshot {
  margin-top: 10px;
}

.ai-summary-snapshot-summary {
  cursor: pointer;
  list-style: none;
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 10px;
  font-size: 13px;
  font-weight: 600;
  color: var(--teal-600);
  user-select: none;
}

.ai-summary-snapshot-summary::-webkit-details-marker {
  display: none;
}

.ai-summary-snapshot-hint {
  font-size: 12px;
  font-weight: 400;
  color: var(--ink-500);
}

.ai-summary-snapshot[open] .ai-summary-blocks {
  border-top-color: var(--auto-rgba-15118110018);
}

.ai-empty-hint {
  margin: 10px 0 0;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  font-size: 12px;
  color: var(--ink-400);
  line-height: 1.45;
}

.ai-fill-link {
  border: 0;
  background: none;
  padding: 0;
  font: inherit;
  font-weight: 600;
  color: var(--blue-600);
  cursor: pointer;
}

.ai-fill-link:hover {
  text-decoration: underline;
}

.ai-final-mask {
  position: absolute;
  inset: 0;
  z-index: 40;
  display: grid;
  place-items: center;
  background: var(--ink-a28);
  backdrop-filter: blur(1px);
}

.ai-final-mask-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  min-width: 240px;
  max-width: min(92vw, 360px);
  padding: 22px 24px;
  border-radius: 14px;
  background: var(--white);
  box-shadow: 0 12px 40px var(--ink-a18);
  text-align: center;
}

.ai-final-mask-card p {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--ink-700);
  line-height: 1.45;
}

.ai-final-mask-spinner {
  width: 28px;
  height: 28px;
  border: 2.5px solid var(--blue-100);
  border-top-color: var(--blue-600);
  border-radius: 50%;
  animation: ai-final-spin 0.8s linear infinite;
}

@keyframes ai-final-spin {
  to {
    transform: rotate(360deg);
  }
}

.ai-edit-hint {
  margin: 0 0 8px;
  font-size: 12px;
  color: var(--ink-400);
  line-height: 1.4;
}

.ai-preview-blocks {
  padding: 4px 2px 0;
}

/* 子组件根节点也禁止内嵌滚动，高度随内容撑开 */
:deep(.ai-preview-blocks),
:deep(.ai-blocks) {
  max-height: none !important;
  overflow: visible !important;
}

.script p {
  margin: 0;
}

.mod-privacy {
  margin: -6px 0 12px;
  font-size: 12px;
  color: var(--ink-500);
}

.q {
  background: var(--white);
  border: 1px solid var(--ink-200);
  border-radius: 12px;
  padding: 14px 14px 12px;
  margin-bottom: 10px;
  transition:
    border-color 160ms ease,
    box-shadow 160ms ease;
}

.basic-panel {
  margin-bottom: 14px;
  padding: 16px 16px 14px;
  border: 1px solid #e6ebf2;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}

.basic-panel-title {
  margin: 0 0 12px;
  font-size: 14px;
  font-weight: 650;
  color: #1f2937;
}

.basic-id-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px 14px;
}

.basic-cell {
  min-width: 0;
  padding: 10px 10px 8px;
  border: 1px solid transparent;
  border-radius: 10px;
  transition: box-shadow 120ms ease, background 120ms ease;
}

.basic-cell.is-brought {
  background: #f8fafc;
}

.basic-cell.is-guide {
  background: #fff;
  box-shadow:
    0 0 0 2px #3b82f6,
    0 0 0 6px rgba(59, 130, 246, 0.1);
}

.basic-cell-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  margin-bottom: 8px;
}

.basic-cell-label {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  font-size: 13px;
  font-weight: 600;
  color: #1f2937;
}

.basic-cell-label .star {
  color: #e11d48;
  font-style: normal;
  margin-right: 2px;
}

.basic-cell-label {
  flex-wrap: wrap;
  row-gap: 4px;
}

.req-miss-tag,
.risk-miss-tag {
  display: inline-flex;
  align-items: center;
  height: 22px;
  margin-left: 6px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 12px;
  font-style: normal;
  font-weight: 700;
  line-height: 20px;
  white-space: nowrap;
}

.req-miss-tag {
  color: #9f1239;
  background: #ffe4e6;
  border: 1px solid #fb7185;
}

.risk-miss-tag {
  color: #92400e;
  background: #fef3c7;
  border: 1px solid #f59e0b;
}

.basic-cell.is-required-gap,
.basic-panel.is-required-gap,
.q.required-gap {
  border-width: 2px;
  border-color: #e11d48;
  background: #fff1f2;
}

.basic-cell.is-risk-gap:not(.is-required-gap),
.basic-panel.is-risk-gap:not(.is-required-gap),
.q.risk-gap:not(.required-gap) {
  border-width: 2px;
  border-color: #d97706;
  background: #fffbeb;
}

.basic-cell-link {
  margin-left: auto;
  border: 0;
  padding: 0;
  background: transparent;
  color: #2563eb;
  font-size: 12px;
  cursor: pointer;
}

.basic-cell-link:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.basic-cell.is-brought :deep(.el-input__wrapper),
.basic-cell.is-brought :deep(.el-date-editor.el-input__wrapper) {
  background: #f1f5f9;
  box-shadow: 0 0 0 1px #e2e8f0 inset;
}

.basic-cell :deep(.field-input),
.basic-extra :deep(.field-input) {
  padding: 0;
}

.basic-cell :deep(.opt-btn) {
  border-radius: 8px;
  padding: 6px 14px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #334155;
}

.basic-cell :deep(.opt-btn.on) {
  border-color: #2563eb;
  background: #eff6ff;
  color: #1d4ed8;
  font-weight: 600;
}

.basic-panel-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid #eef2f7;
}
.basic-panel-foot--source {
  justify-content: flex-start;
}

.basic-extra-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}

.basic-extra.is-guide {
  box-shadow:
    0 0 0 2px #3b82f6,
    0 0 0 6px rgba(59, 130, 246, 0.1);
}

.basic-extra.is-job :deep(.btn-group) {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
  margin-top: 12px;
}

.basic-extra.is-job :deep(.opt-btn) {
  justify-content: center;
  height: 40px;
  border-radius: 8px;
  padding: 0 8px;
  border: 1px solid #e2e8f0;
  background: rgba(248, 250, 252, 0.5);
  color: #334155;
  font-size: 13px;
  white-space: normal;
  text-align: center;
}

.basic-extra.is-job :deep(.opt-btn:hover:not(:disabled)) {
  border-color: #60a5fa;
}

.basic-extra.is-job :deep(.opt-btn.on) {
  border: 2px solid #3b82f6;
  background: #eff6ff;
  color: #2563eb;
  font-weight: 600;
}

.basic-extra.is-marital :deep(.btn-group) {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-top: 12px;
}

.basic-extra.is-marital :deep(.opt-btn) {
  justify-content: center;
  height: 40px;
  border-radius: 8px;
  padding: 0 10px;
  border: 1px solid #e2e8f0;
  background: rgba(248, 250, 252, 0.5);
  color: #334155;
  font-size: 14px;
  text-align: center;
}

.basic-extra.is-marital :deep(.opt-btn:hover:not(:disabled)) {
  border-color: #60a5fa;
}

.basic-extra.is-marital :deep(.opt-btn.on) {
  border: 2px solid #3b82f6;
  background: #eff6ff;
  color: #2563eb;
  font-weight: 600;
}

.goals-field-hint {
  margin: -4px 0 10px;
  color: #64748b;
  font-size: 12px;
  line-height: 1.45;
}

.basic-extra.is-appeal :deep(.btn-group) {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-top: 4px;
}

.basic-extra.is-tracks :deep(.btn-group) {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-top: 4px;
  overflow: visible;
}

.basic-extra.is-constraints :deep(.btn-group) {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-top: 4px;
}

.basic-extra.is-choice-std :deep(.btn-group) {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 12px;
  margin-top: 4px;
}
.basic-extra.is-choice-3 :deep(.btn-group) {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.basic-extra.is-choice-4 :deep(.btn-group) {
  grid-template-columns: repeat(4, minmax(0, 1fr));
}
.basic-extra.is-choice-5 :deep(.btn-group) {
  grid-template-columns: repeat(5, minmax(0, 1fr));
}
.basic-extra.is-choice-dense :deep(.btn-group) {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 4px;
}
.basic-extra.is-choice-dense :deep(.opt-btn) {
  justify-content: center;
  height: 36px;
  min-height: 36px;
  border-radius: 8px;
  padding: 0 12px;
  border: 1px solid #e2e8f0;
  background: rgba(248, 250, 252, 0.5);
  color: #334155;
  font-size: 12px;
  line-height: 1.2;
  white-space: nowrap;
}
.basic-extra.is-choice-dense :deep(.opt-btn:hover:not(:disabled)) {
  border-color: #60a5fa;
}
.basic-extra.is-choice-dense :deep(.opt-btn.on) {
  border: 2px solid #3b82f6;
  background: #eff6ff;
  color: #2563eb;
  font-weight: 600;
}
.std-pair-note {
  margin: 12px 0 0;
  padding: 8px 12px;
  border-radius: 8px;
  background: #f8fafc;
  color: #475569;
  font-size: 12px;
  line-height: 1.45;
}

.card-source-line {
  margin: 8px 0 0;
  padding-top: 8px;
  border-top: 1px solid #eef2f7;
  color: #94a3b8;
  font-size: 11px;
  line-height: 1.4;
}

/* 其余模块单题数字输入：避免整行超长空框 */
.intake--workbench .basic-extra:not(.goals-pair-panel) :deep(.num-row) {
  max-width: 280px;
  position: relative;
}
.intake--workbench .basic-extra:not(.goals-pair-panel) :deep(.el-input-number .el-input__wrapper) {
  height: 40px;
  min-height: 40px;
  padding-right: 52px;
  border-radius: 8px;
  background: rgba(248, 250, 252, 0.7);
  box-shadow: 0 0 0 1px #e2e8f0 inset;
}
.intake--workbench .basic-extra:not(.goals-pair-panel) :deep(.el-input-number .el-input__wrapper.is-focus) {
  background: #fff;
}
.intake--workbench .basic-extra:not(.goals-pair-panel) :deep(.num-row .unit) {
  position: absolute;
  right: 12px;
  top: 50%;
  transform: translateY(-50%);
  z-index: 1;
  color: #94a3b8;
  font-size: 12px;
  font-weight: 500;
  pointer-events: none;
}
.intake--workbench .basic-extra:not(.goals-pair-panel) :deep(.num-clear) {
  position: absolute;
  right: 36px;
  top: 50%;
  transform: translateY(-50%);
  z-index: 2;
}
.intake--workbench .basic-extra :deep(textarea),
.intake--workbench .basic-extra :deep(.el-textarea__inner) {
  min-height: 88px;
  border-radius: 10px;
  background: rgba(248, 250, 252, 0.7);
}

@media (max-width: 900px) {
  .basic-extra.is-choice-5 :deep(.btn-group) {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

.basic-extra.is-appeal :deep(.opt-btn),
.basic-extra.is-tracks :deep(.opt-btn),
.basic-extra.is-constraints :deep(.opt-btn),
.basic-extra.is-choice-std :deep(.opt-btn) {
  justify-content: center;
  align-items: center;
  height: 40px;
  min-height: 40px;
  border-radius: 8px;
  padding: 0 16px;
  border: 1px solid #e2e8f0;
  background: rgba(248, 250, 252, 0.5);
  color: #334155;
  font-size: 13px;
  line-height: 1.2;
  text-align: center;
  white-space: nowrap;
  overflow: visible;
}

.basic-extra.is-constraints :deep(.opt-btn) {
  font-size: 12px;
  padding: 0 10px;
}

.basic-extra.is-tracks :deep(.opt-btn.has-badge) {
  padding-inline: 12px;
}

.basic-extra.is-tracks :deep(.opt-label) {
  white-space: nowrap;
}

.basic-extra.is-appeal :deep(.opt-btn:hover:not(:disabled)),
.basic-extra.is-tracks :deep(.opt-btn:hover:not(:disabled)),
.basic-extra.is-constraints :deep(.opt-btn:hover:not(:disabled)),
.basic-extra.is-choice-std :deep(.opt-btn:hover:not(:disabled)) {
  border-color: #60a5fa;
}

.basic-extra.is-appeal :deep(.opt-btn.on),
.basic-extra.is-tracks :deep(.opt-btn.on),
.basic-extra.is-constraints :deep(.opt-btn.on),
.basic-extra.is-choice-std :deep(.opt-btn.on) {
  border: 2px solid #3b82f6;
  background: #eff6ff;
  color: #2563eb;
  font-weight: 600;
}

.goals-pair-panel {
  overflow: visible;
}

.goals-pair-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.goals-pair-cell {
  padding: 10px 12px 12px;
  border: 1px solid #eef2f7;
  border-radius: 10px;
  background: #f8fafc;
}

.goals-pair-cell.is-guide {
  background: #fff;
}

.goals-pair-cell :deep(.num-row) {
  gap: 0;
}

.goals-pair-cell :deep(.num-row .el-input-number) {
  width: 100%;
}

.goals-pair-cell :deep(.el-input-number .el-input__wrapper) {
  height: 40px;
  min-height: 40px;
  padding-right: 52px;
  border-radius: 8px;
  background: rgba(248, 250, 252, 0.7);
  box-shadow: 0 0 0 1px #e2e8f0 inset;
}

.goals-pair-cell :deep(.el-input-number .el-input__wrapper:hover),
.goals-pair-cell :deep(.el-input-number .el-input__wrapper.is-focus) {
  background: #fff;
}

.goals-pair-cell :deep(.num-row) {
  position: relative;
}

.goals-pair-cell :deep(.num-row .unit) {
  position: absolute;
  right: 12px;
  top: 50%;
  transform: translateY(-50%);
  z-index: 1;
  color: #94a3b8;
  font-size: 12px;
  font-weight: 500;
  pointer-events: none;
}

.goals-pair-cell :deep(.num-clear) {
  position: absolute;
  right: 36px;
  top: 50%;
  transform: translateY(-50%);
  z-index: 2;
}

@media (max-width: 720px) {
  .basic-extra.is-appeal :deep(.btn-group),
  .basic-extra.is-tracks :deep(.btn-group) {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .basic-extra.is-constraints :deep(.btn-group) {
    grid-template-columns: 1fr;
  }
  .goals-pair-grid {
    grid-template-columns: 1fr;
  }
}

.confirm-tag.pick {
  background: #f1f5f9;
  color: #64748b;
}

.q.prefill {
  background: color-mix(in srgb, var(--ink-50) 70%, var(--white));
}

.q.dirty {
  background: var(--amber-100);
  border-color: var(--amber-200);
}

.form.is-review {
  padding-bottom: 0;
}

.extract-group {
  margin-bottom: 18px;
  scroll-margin-top: 8px;
}

.extract-group-title {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-700);
}

.q.extract-row {
  background: var(--amber-50);
  border-color: var(--amber-200);
}

.extract-review-foot {
  position: sticky;
  bottom: 0;
  z-index: 3;
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  gap: 16px;
  margin: 0 -24px;
  padding: 12px 24px 10px;
  background: var(--white-a96);
  border-top: 0 solid var(--ink-200);
}

.extract-discard {
  margin: 0 0 6px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--auto-b42318);
  font-size: 12px;
  line-height: 1.4;
  cursor: pointer;
}

.extract-discard:hover:not(:disabled) {
  text-decoration: underline;
}

.extract-discard:disabled {
  color: var(--auto-d0d5dd);
  cursor: not-allowed;
}

.extract-conflict {
  margin: 0 0 8px;
  color: var(--auto-b42318);
  font-size: 12px;
  line-height: 1.45;
}

.extract-review-foot-main {
  display: flex;
  gap: 10px;
}

.extract-quote {
  margin: 0 0 8px;
  color: var(--ink-500);
  font-size: 12px;
  line-height: 1.5;
}

.tag-mod {
  color: var(--ink-500);
  font-style: normal;
  font-size: 12px;
}

.text-btn {
  border: 0;
  background: transparent;
  color: var(--teal-600);
  font-size: 12px;
  cursor: pointer;
}

.q.hit {
  background: var(--ink-50);
  border-color: var(--ink-200);
  box-shadow: none;
}

.q.req.hit {
  background: var(--ink-50);
  border-color: var(--ink-200);
  box-shadow: none;
}

.q.risk-gap,
.q.risk-gap.focus {
  border-color: #f59e0b;
  background: #fffbeb;
}

.q.focus {
  border-color: var(--teal-700);
  box-shadow:
    0 0 0 2px color-mix(in srgb, var(--teal-700) 45%, transparent),
    0 0 0 6px color-mix(in srgb, var(--teal-700) 16%, transparent);
  animation: q-focus-pulse 1.2s ease-out 1;
}

.q.risk-flash,
.q.focus.risk-flash {
  border-color: var(--rose-500);
  background: var(--rose-100);
  box-shadow:
    0 0 0 2px color-mix(in srgb, var(--rose-500) 45%, transparent),
    0 0 0 6px color-mix(in srgb, var(--rose-500) 16%, transparent);
  animation: q-risk-pulse 0.9s ease-out 2;
}

.q.check-pending {
  border-color: var(--rose-300);
  background: var(--auto-fff7f7);
}

.q.check-current {
  border-color: var(--rose-500);
  box-shadow:
    0 0 0 2px color-mix(in srgb, var(--rose-500) 40%, transparent),
    0 0 0 6px color-mix(in srgb, var(--rose-500) 14%, transparent);
}

@keyframes q-risk-pulse {
  0% {
    box-shadow:
      0 0 0 2px color-mix(in srgb, var(--rose-500) 55%, transparent),
      0 0 0 10px color-mix(in srgb, var(--rose-500) 22%, transparent);
  }
  100% {
    box-shadow:
      0 0 0 2px color-mix(in srgb, var(--rose-500) 35%, transparent),
      0 0 0 6px color-mix(in srgb, var(--rose-500) 12%, transparent);
  }
}

@keyframes q-focus-pulse {
  0% {
    box-shadow:
      0 0 0 2px color-mix(in srgb, var(--teal-700) 55%, transparent),
      0 0 0 10px color-mix(in srgb, var(--teal-700) 22%, transparent);
  }
  100% {
    box-shadow:
      0 0 0 2px color-mix(in srgb, var(--teal-700) 45%, transparent),
      0 0 0 6px color-mix(in srgb, var(--teal-700) 16%, transparent);
  }
}

.q-head {
  display: flex;
  gap: 12px;
  align-items: flex-start;
}

.q-no {
  width: 24px;
  height: 24px;
  border-radius: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-500);
  background: var(--ink-100);
  flex-shrink: 0;
  margin-top: 0;
}

.q.filled .q-no {
  color: var(--success-600);
  background: var(--auto-d1fae5);
}

.q-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.q-label-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.q-label {
  font-size: 14px;
  font-weight: 560;
  color: var(--ink-800);
  line-height: 1.4;
}

.q-hint {
  margin-left: 4px;
  font-size: 12px;
  font-weight: 400;
  color: var(--ink-500);
}

.skip-q {
  border: 0;
  background: transparent;
  padding: 0;
  color: var(--amber-600);
  font-size: 12px;
  line-height: 1;
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 2px;
}

.skip-q:hover {
  color: var(--amber-800);
}

.star {
  color: #e11d48;
  font-style: normal;
  font-weight: 800;
  font-size: 16px;
  line-height: 1;
  margin-right: 3px;
}

.star.is-miss {
  color: #be123c;
  font-size: 18px;
}

.q-tags {
  display: flex;
  gap: 6px;
  flex-shrink: 0;
  flex-wrap: wrap;
  justify-content: flex-end;
  align-items: center;
}

.confirm-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.5;
  white-space: nowrap;
}

.confirm-tag-ico {
  font-style: normal;
  font-size: 11px;
  font-weight: 700;
  line-height: 1;
}

.confirm-tag.confirmed {
  background: #e9f8ef;
  color: #16a34a;
}

.confirm-tag.pending {
  border: 0;
  background: #fff1d6;
  color: #d97706;
  cursor: pointer;
}

.confirm-tag.pending:hover {
  background: #ffe8b8;
}

.confirm-tag.fill-guide {
  background: #eff6ff;
  color: #2563eb;
  font-weight: 600;
  padding: 2px 10px;
}

.q-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: 2px;
  padding-top: 10px;
  border-top: 1px solid #eef2f7;
}

.q-foot--muted {
  border-top-color: #f1f5f9;
  opacity: 0.88;
}

.q-source,
.q-source-hint {
  font-size: 12px;
  line-height: 1.35;
}

.q-source {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #8b95a7;
}

.q-source-ico {
  width: 14px;
  height: 14px;
  flex-shrink: 0;
  color: #9aa5b5;
}

.q-source-hint {
  color: #9aa5b5;
  flex-shrink: 0;
}

.q--pending .q-source-hint {
  color: #d97706;
}

.prov-tag {
  font-size: 11px;
  line-height: 1;
  padding: 4px 6px;
  border-radius: 999px;
  white-space: nowrap;
  font-weight: 600;
  cursor: default;
}

.prov-patient {
  color: var(--ink-600);
  background: var(--ink-100);
}

.prov-staff {
  color: var(--teal-600);
  background: var(--success-50);
}

.prov-ai {
  color: var(--violet-700);
  background: var(--auto-f5f3ff);
}

.prov-archive {
  color: var(--ink-500);
  background: var(--ink-50);
}

.prov-dim {
  opacity: 0.72;
}

.prov-edited {
  color: var(--amber-700);
  background: var(--orange-50);
  font-weight: 650;
}

.tag {
  font-size: 11px;
  line-height: 1;
  padding: 4px 6px;
  border-radius: 999px;
  color: var(--ink-600);
  background: var(--ink-100);
  white-space: nowrap;
}

.tag-soft {
  color: var(--amber-600);
  background: var(--amber-100);
}

.tag-later {
  color: var(--ink-500);
  background: var(--ink-100);
}

.tag-risk {
  color: var(--amber-600);
  background: var(--amber-100);
  font-weight: 650;
}

.risk-gap-hint {
  margin: 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--amber-800);
}

.adhere-hint {
  margin: 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--amber-600);
}

.prefill-note {
  font-size: 12px;
  color: var(--ink-400);
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.dirty-note {
  color: var(--amber-600);
}

.restore {
  border: none;
  background: transparent;
  color: var(--brand-600);
  font-size: 12px;
  cursor: pointer;
  padding: 0;
  white-space: nowrap;
}

.restore:hover {
  text-decoration: underline;
}

.form-foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 18px;
  padding-top: 14px;
  border-top: 0 solid var(--ink-200);
}

.form-foot--basic {
  justify-content: flex-start;
  align-items: center;
  gap: 10px;
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid #eef2f7;
}

.form-foot-spacer {
  flex: 1;
}

.form-foot-arrow {
  margin-left: 4px;
}

.side {
  overflow: auto;
  padding: 12px;
  border-left: 0 solid var(--ink-200);
  background: var(--white);
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-height: 0;
}

.panel {
  border: 1px solid var(--ink-200);
  border-radius: 12px;
  padding: 12px;
  background: var(--white);
}

.panel h3 {
  margin: 0 0 10px;
  font-size: 13px;
  color: var(--ink-700);
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}

.panel-head h3 {
  margin: 0;
}

.badge {
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  border-radius: 999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  font-weight: 700;
  color: var(--amber-800);
  background: var(--amber-150);
}

.bmi-panel {
  flex-shrink: 0;
  background: linear-gradient(180deg, var(--ink-50) 0%, var(--white) 70%);
}

.bmi-hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}

.bmi-value {
  font-size: 40px;
  font-weight: 700;
  line-height: 1;
  color: var(--ink-800);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
}

.bmi-meta {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  font-size: 12px;
  color: var(--ink-500);
}

.bmi-band {
  font-size: 11px;
  font-weight: 600;
  padding: 4px 8px;
  border-radius: 999px;
  background: var(--ink-100);
  color: var(--ink-600);
}

.bmi-band.ok {
  background: var(--auto-d1fae5);
  color: var(--success-600);
}

.bmi-band.warn {
  background: var(--amber-150);
  color: var(--amber-600);
}

.bmi-band.danger {
  background: var(--rose-150);
  color: var(--rose-700);
}

.bmi-caution {
  margin: 10px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--rose-700);
}

.bmi-rows {
  margin: 0;
  display: grid;
  gap: 8px;
}

.bmi-rows > div {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  font-size: 13px;
}

.bmi-rows dt {
  color: var(--ink-500);
}

.bmi-rows dd {
  margin: 0;
  color: var(--ink-800);
  font-variant-numeric: tabular-nums;
}

.bmi-rows small {
  color: var(--ink-400);
  margin-left: 2px;
}

.hits-panel {
  flex: 1 1 auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.hits {
  flex: 1 1 auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
  /* 吃满侧栏剩余高度，多了面板内滚，底下不再空一截 */
  overflow: auto;
  padding-right: 2px;
  overscroll-behavior: contain;
}

.hit-card {
  border-radius: 10px;
  padding: 10px;
  font-size: 12px;
  line-height: 1.45;
  border: 1px solid var(--ink-200);
}

.hit-card.sev-danger {
  background: var(--rose-100);
  border-color: var(--rose-200);
}

.hit-card.sev-warn {
  background: var(--amber-100);
  border-color: var(--amber-200);
}

.hit-card.sev-info {
  background: var(--ink-50);
}

.hit-title {
  font-weight: 600;
  color: var(--ink-800);
}

.hit-meta {
  color: var(--ink-500);
  margin: 2px 0 6px;
}

.hit-card p {
  margin: 0 0 4px;
  color: var(--ink-700);
}

.hit-card .plan {
  margin: 4px 0 0;
  color: var(--ink-600);
}

.hit-jump {
  margin-top: 8px;
  border: none;
  background: transparent;
  color: var(--brand-600);
  font-size: 12px;
  cursor: pointer;
  padding: 0;
}

.hit-jump:hover {
  text-decoration: underline;
}

.required-panel {
  flex-shrink: 0;
  border-color: var(--rose-200);
  background: var(--rose-100);
}

.required-panel .risk-panel-tip {
  color: var(--rose-800);
}

.required-panel .risk-idx {
  background: var(--rose-200);
  color: var(--rose-800);
}

.required-panel .risk-label {
  color: var(--rose-800);
}

.required-panel .risk-item:hover,
.required-panel .risk-item.is-here {
  border-color: var(--rose-300);
  background: var(--white);
}

.required-panel-go {
  display: block;
  width: 100%;
  margin-top: 8px;
  padding: 8px 10px;
  border: 1px solid var(--rose-300);
  border-radius: 8px;
  background: var(--white);
  color: var(--rose-700);
  font: inherit;
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
}

.required-panel-go:hover {
  background: var(--rose-150);
}

.risk-panel {
  flex-shrink: 0;
  border-color: var(--amber-200);
  background: var(--amber-100);
}

.risk-panel-tip {
  margin: -2px 0 8px;
  font-size: 12px;
  color: var(--amber-800);
}

.risk-list,
.sum-risk-list {
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.risk-item,
.sum-risk-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  width: 100%;
  margin: 0;
  border: 1px solid transparent;
  border-radius: 8px;
  padding: 8px 10px;
  background: var(--white-a72);
  text-align: left;
  cursor: pointer;
  color: var(--ink-800);
  font-size: 13px;
  line-height: 1.45;
}

.risk-item:hover,
.sum-risk-item:hover {
  border-color: var(--amber-200);
  background: var(--white);
}

.risk-item.is-here {
  border-color: var(--rose-200);
  background: var(--white);
}

.risk-idx {
  flex: 0 0 auto;
  min-width: 18px;
  height: 18px;
  margin-top: 0;
  border-radius: 999px;
  background: var(--amber-200);
  color: var(--amber-800);
  font-size: 11px;
  font-weight: 700;
  line-height: 18px;
  text-align: center;
}

.risk-label {
  flex: 1;
  min-width: 0;
  color: var(--brand-700, var(--teal-600));
}

.risk-mod {
  display: block;
  margin-top: 2px;
  color: var(--ink-400);
  font-size: 11px;
  font-weight: 400;
}

.sum-risk-item {
  background: var(--ink-50);
}

.sum-risk-item:hover {
  border-color: var(--ink-200);
}

.muted {
  margin: 0;
  font-size: 12px;
  color: var(--ink-400);
  line-height: 1.5;
}

/* 内容区不自限高；滚动交给弹窗 body（见下方 unscoped .intake-summary-dialog） */
.sum {
  max-height: none;
  overflow: visible;
  padding-right: 0;
}

.sum section {
  margin-bottom: 12px;
}

.sum-ok-line {
  margin: 0 0 12px;
  font-size: 13px;
  font-weight: 600;
  color: var(--green-600);
}

.sum-miss h4,
.sum-warn-box {
  margin-bottom: 12px;
}

.sum-warn-box {
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--amber-100);
  border: 1px solid var(--amber-200);
}

.sum-warn-head {
  display: flex;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0;
  border: none;
  background: transparent;
  color: var(--amber-800);
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
}

.sum-warn-head span:last-child {
  font-size: 12px;
  font-weight: 600;
  color: var(--amber-600);
}

.sum-scroll {
  /* 展开风险题也不再内嵌滚动，避免「生活方式」等分组被裁切 */
  max-height: none;
  overflow: visible;
  margin-top: 8px;
}

.sum-group + .sum-group {
  margin-top: 8px;
}

.sum-group h5 {
  margin: 0 0 4px;
  font-size: 12px;
  font-weight: 600;
  color: var(--amber-800);
}

.sum-ai {
  margin-bottom: 12px;
  padding: 12px;
  border-radius: 10px;
  background: var(--blue-50);
  border: 1px solid var(--blue-100);
}

.sum-ai-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.sum-ai-tag {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--blue-100);
  color: var(--brand-800);
  font-size: 12px;
  font-weight: 700;
}

.sum-changes,
.sum-checks {
  margin-bottom: 12px;
}

.sum-changes h4,
.sum-checks h4 {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 700;
  color: var(--ink-700);
}

.change-list,
.check-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.change-row {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px 12px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--ink-50);
  border: 1px solid var(--ink-200);
  font-size: 13px;
  color: var(--ink-700);
}

.change-label {
  font-weight: 600;
  min-width: 4.5em;
}

.change-diff {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.change-from {
  color: var(--ink-400);
  text-decoration-thickness: 1px;
}

.change-from-hint {
  font-size: 12px;
  color: var(--ink-400);
}

.change-arrow {
  color: var(--ink-400);
}

.change-new-tag {
  font-size: 11px;
  font-weight: 600;
  color: var(--auto-0369a1);
  background: var(--auto-e0f2fe);
  border-radius: 4px;
  padding: 2px 6px;
}

.change-to {
  color: var(--teal-600);
  font-weight: 700;
}

.check-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--amber-200);
  background: var(--amber-100);
}

.check-item.tone-danger {
  border-color: var(--rose-200);
  background: var(--rose-100);
}

.check-item.tone-info {
  border-color: var(--brand-200);
  background: var(--blue-50);
}

.check-body {
  flex: 1 1 auto;
  min-width: 0;
}

.check-title {
  display: block;
  font-size: 13px;
  font-weight: 700;
  color: var(--amber-800);
  line-height: 1.35;
}

.check-item.tone-danger .check-title {
  color: var(--rose-700);
}

.check-item.tone-info .check-title {
  color: var(--brand-800);
}

.check-detail {
  margin: 2px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--auto-78716c);
}

.check-item.tone-danger .check-detail {
  color: var(--rose-800);
}

.check-cta {
  flex: 0 0 auto;
  margin: 0;
  padding: 6px 10px;
  border-radius: 8px;
  border: 1px solid var(--amber-500);
  background: var(--white);
  color: var(--amber-600);
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
  white-space: nowrap;
}

.check-item.tone-danger .check-cta {
  border-color: var(--auto-f87171);
  color: var(--rose-700);
}

.check-item.tone-info .check-cta {
  border-color: var(--brand-400);
  color: var(--brand-800);
}

.check-cta:hover {
  background: var(--orange-50);
}

.check-item.tone-danger .check-cta:hover {
  background: var(--rose-100);
}

.check-item.tone-info .check-cta:hover {
  background: var(--blue-50);
}

.sum-foot {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
}

.sum-foot-ack {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.sum-foot-link {
  margin: 0;
  padding: 0;
  border: none;
  background: transparent;
  color: var(--blue-600);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 2px;
}

.sum-foot-link:hover {
  color: var(--brand-800);
}

.sum-foot-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.sum h4 {
  margin: 0 0 6px;
  font-size: 13px;
}

.sum ul {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.6;
}

.sum .ok {
  margin: 0;
  font-size: 13px;
  color: var(--green-600);
}

.sum .sum-warn {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--amber-600);
}

.link {
  border: none;
  background: none;
  color: var(--brand-600);
  cursor: pointer;
  padding: 0;
  font-size: inherit;
}

.link:hover {
  text-decoration: underline;
}

.changes li {
  margin-bottom: 4px;
}

@media (max-width: 1100px) {
  .body {
    grid-template-columns: 180px minmax(0, 1fr) 300px;
  }
  .intake--workbench .body,
  .intake--workbench.intake--embedded .body,
  .top--shell {
    grid-template-columns: 180px minmax(0, 1fr) 220px;
  }
}

@media (max-width: 960px) {
  .body {
    grid-template-columns: 1fr;
    overflow: auto;
  }

  .nav,
  .side {
    border: none;
    max-height: 220px;
  }

  .intake {
    height: auto;
    min-height: 100%;
  }
}
</style>

<!-- dialog teleport 到 body，须非 scoped 才能命中弹窗外壳 -->
<style>
.intake-summary-dialog.el-dialog {
  margin-top: 8vh !important;
  margin-bottom: 4vh;
  max-height: 88vh;
  display: flex;
  flex-direction: column;
}

.intake-summary-dialog .el-dialog__body {
  flex: 1 1 auto;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
}

.intake-summary-dialog .el-dialog__footer {
  flex-shrink: 0;
}
</style>
