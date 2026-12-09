<script setup lang="ts">
/**
 * 健康评估工作台骨架：选择问卷 / 信息导入 / 问卷填写。
 * 填写阶段复用现有 PatientIntakeView，不另建问卷、不改题目编码。
 */
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import PatientIntakeView from './PatientIntakeView.vue'
import { getIntakeStatus, type IntakeStatusView } from '../../shared/intake'
import type { ChatExtractReview } from '../../shared/chat-extract'

type Stage = 'choose' | 'import' | 'fill'
type InitSource = 'blank' | 'history' | 'archive' | 'patient' | ''

const props = withDefaults(
  defineProps<{
    peopleId?: string
    followupRecordId?: string | null
    purpose?: string | null
    startModule?: string | null
    embedded?: boolean
    patientName?: string
    patientMeta?: string
  }>(),
  { embedded: true, patientName: '', patientMeta: '' },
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
  coach: [payload: { key: string; text: string }]
  checkpoint: [payload: { text: string }]
  applyExtract: [rows: { id: string; code: string; archiveValue: string; discard: boolean }[]]
  focusPaste: []
  profileDraft: [payload: { displayName?: string; gender?: string; birthday?: string }]
  /** 把导入原文交给驾驶舱已有的问卷抽取，确认后才写入答案 */
  parseImport: [text: string]
}>()

const stage = ref<Stage>('choose')
/** 流程卡停留在 choose/import 时的内容态；进填写页后仍保留，方便滑回时不丢面板 */
const flowStage = ref<'choose' | 'import'>('choose')
const source = ref<InitSource>('blank')
const resolving = ref(true)
const statusView = ref<IntakeStatusView | null>(null)
const statusError = ref('')
const importText = ref('')
const formRef = ref<InstanceType<typeof PatientIntakeView> | null>(null)
const parsing = ref(false)
const parseError = ref('')
const parseIgnored = ref<{ quote: string; reason?: string }[]>([])
/** forward = 向右进入下一步；back = 向左返回 */
const slideDir = ref<'forward' | 'back'>('forward')
const stageAnimating = ref(false)
const allowStageMotion = ref(false)
const animFrom = ref<Stage>('choose')
let stageUnlockTimer = 0

type ParseOption = { code: string; label: string }

type ParseRow = {
  id: string
  code: string
  label: string
  moduleTitle: string
  display: string
  current: string
  archiveValue: string
  selected: boolean
  /** matched=可填入；conflict/need=待核对 */
  status: 'matched' | 'conflict' | 'need'
  /** 已通过「确认填入问卷」写入，避免重复覆盖 */
  written?: boolean
  fieldType?: string
  options?: ParseOption[]
}

const BP_SYS_CODE = 'metric.BLOOD_PRESSURE_SYS'
const BP_DIA_CODE = 'metric.BLOOD_PRESSURE_DIA'

function sameAnswer(left: string, right: string) {
  const a = left.trim()
  const b = right.trim()
  const na = Number(a)
  const nb = Number(b)
  if (a !== '' && b !== '' && Number.isFinite(na) && Number.isFinite(nb)) return na === nb
  return a === b
}

const parseRows = ref<ParseRow[]>([])

const isSupplement = computed(() => props.purpose === 'SUPPLEMENT')

const stages: { id: Stage; index: string; label: string }[] = [
  { id: 'choose', index: '1', label: '选择问卷' },
  { id: 'import', index: '2', label: '信息导入' },
  { id: 'fill', index: '3', label: '填写问卷' },
]

const stageIndex = computed(() => stages.findIndex((item) => item.id === stage.value) + 1)
const slideName = computed(() => (slideDir.value === 'forward' ? 'stage-fwd' : 'stage-back'))
/** 与 stage 同步；离开填写页不再拖 360ms 全屏壳，避免「上一步卡一下」 */
const shellFill = computed(() => stage.value === 'fill')
/** choose↔import 时才让内容区走 CSS 过渡；进出填写页瞬时切换，只动外壳尺寸 */
const contentMotion = ref(false)

function stageOrder(id: Stage) {
  return id === 'choose' ? 0 : id === 'import' ? 1 : 2
}

function prefersReducedMotion() {
  return typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

function unlockStageMotion() {
  if (stageUnlockTimer) {
    window.clearTimeout(stageUnlockTimer)
    stageUnlockTimer = 0
  }
  stageAnimating.value = false
}

function onContentAfterEnter() {
  if (contentMotion.value) unlockStageMotion()
}

function onShellAfterEnter() {
  if (!contentMotion.value) unlockStageMotion()
}

const historyReady = computed(() => statusView.value?.hasSubmitted === true)
const patientReady = computed(() => statusView.value?.awaitingStaffConfirm === true)

const historyDay = computed(() => {
  const raw = statusView.value?.submittedAt
  if (!raw) return ''
  const d = new Date(raw)
  if (Number.isNaN(d.getTime())) return String(raw).slice(0, 10)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
})

const patientInitial = computed(() => {
  const name = (props.patientName || '').trim()
  return name ? name.slice(0, 1) : '患'
})

const assessTypeLabel = computed(() =>
  isSupplement.value ? '待补问卷' : '首诊健康评估',
)

/** matched = 已确认，可勾选填入；conflict/need = 待确认，不可填入 */
type ParseCompare = 'same' | 'diff' | 'new' | 'written'
type ParseItemView = {
  key: string
  kind: 'single' | 'bp'
  moduleTitle: string
  label: string
  members: ParseRow[]
  display: string
  current: string
  alert: string
  compare: ParseCompare
}

const parseDiffOnly = ref(false)
const editingKey = ref<string | null>(null)
const editDraft = ref('')
const editDraftSys = ref('')
const editDraftDia = ref('')

function stripUnit(text: string) {
  return String(text || '')
    .replace(/\s*(mmHg|mm\s*Hg|kg|cm|%|mmol\/L|次\/分)\s*$/i, '')
    .trim()
}

function rowCompare(row: ParseRow): ParseCompare {
  if (row.written) return 'written'
  // 空白问卷不继承答卷，不应出现「一致/有差异」
  if (source.value === 'blank') return 'new'
  if (!row.current?.trim()) return 'new'
  if (sameAnswer(row.current, row.display) || sameAnswer(row.current, row.archiveValue)) return 'same'
  return 'diff'
}

function bpAlert(members: ParseRow[]) {
  const sys = Number(stripUnit(members.find((row) => row.code === BP_SYS_CODE)?.archiveValue || ''))
  const dia = Number(stripUnit(members.find((row) => row.code === BP_DIA_CODE)?.archiveValue || ''))
  if ((Number.isFinite(sys) && sys >= 140) || (Number.isFinite(dia) && dia >= 90)) return '偏高'
  return ''
}

function buildParseItems(rows: ParseRow[]): ParseItemView[] {
  const items: ParseItemView[] = []
  const used = new Set<string>()
  for (const row of rows) {
    if (used.has(row.id)) continue
    if (row.code === BP_SYS_CODE || row.code === BP_DIA_CODE) {
      const sys = rows.find((item) => item.code === BP_SYS_CODE)
      const dia = rows.find((item) => item.code === BP_DIA_CODE)
      const members = [sys, dia].filter(Boolean) as ParseRow[]
      if (!members.length) continue
      for (const member of members) used.add(member.id)
      const sysVal = stripUnit(sys?.display || sys?.archiveValue || '')
      const diaVal = stripUnit(dia?.display || dia?.archiveValue || '')
      const display =
        sysVal && diaVal ? `${sysVal} / ${diaVal} mmHg` : sysVal ? `${sysVal} mmHg` : diaVal ? `${diaVal} mmHg` : '未给出值'
      const curSys = stripUnit(sys?.current || '')
      const curDia = stripUnit(dia?.current || '')
      const current =
        curSys && curDia ? `${curSys} / ${curDia} mmHg` : curSys ? `${curSys} mmHg` : curDia ? `${curDia} mmHg` : ''
      const compares = members.map(rowCompare)
      const compare: ParseCompare = compares.every((item) => item === 'written')
        ? 'written'
        : compares.some((item) => item === 'diff')
          ? 'diff'
          : compares.every((item) => item === 'same' || item === 'written') && compares.some((item) => item === 'same')
            ? 'same'
            : compares.every((item) => item === 'new')
              ? 'new'
              : compares.some((item) => item === 'new')
                ? 'new'
                : 'diff'
      items.push({
        key: `bp:${members.map((item) => item.id).join('+')}`,
        kind: 'bp',
        moduleTitle: members[0].moduleTitle || '未分组',
        label: '血压',
        members,
        display,
        current,
        alert: bpAlert(members),
        compare,
      })
      continue
    }
    used.add(row.id)
    items.push({
      key: row.id,
      kind: 'single',
      moduleTitle: row.moduleTitle || '未分组',
      label: row.label,
      members: [row],
      display: row.display,
      current: row.current,
      alert: '',
      compare: rowCompare(row),
    })
  }
  return items
}

const parseItems = computed(() => buildParseItems(parseRows.value))
const parseVisibleItems = computed(() => {
  if (!parseDiffOnly.value) return parseItems.value
  return parseItems.value.filter((item) => item.compare === 'diff' || item.compare === 'new')
})
const parseGroups = computed(() => {
  const map = new Map<string, ParseItemView[]>()
  for (const item of parseVisibleItems.value) {
    const list = map.get(item.moduleTitle)
    if (list) list.push(item)
    else map.set(item.moduleTitle, [item])
  }
  return [...map.entries()].map(([title, rows]) => ({ title, rows }))
})
const parseMatchedCount = computed(() => parseItems.value.length)
const parseSelectedCount = computed(
  () =>
    parseItems.value.filter(
      (item) =>
        !item.members.every((row) => row.written) &&
        item.members.every((row) => row.selected && !!row.archiveValue.trim()),
    ).length,
)
const parseFillableCount = computed(() => parseSelectedCount.value)
const parseWrittenCount = computed(() => parseRows.value.filter((row) => row.written).length)
const parseIdle = computed(
  () => !parsing.value && !parseError.value && !parseRows.value.length && !parseIgnored.value.length,
)

function parseTagLabel(compare: ParseCompare) {
  if (compare === 'written') return '已填入'
  if (compare === 'same') return '一致'
  if (compare === 'diff') return '有差异'
  return '新识别'
}

function canSelectItem(item: ParseItemView) {
  if (item.members.every((row) => row.written)) return false
  return item.members.every((row) => !!row.archiveValue.trim())
}

function itemSelected(item: ParseItemView) {
  return item.members.every((row) => row.selected && !row.written)
}

function rowHasEnumOptions(row: ParseRow) {
  if ((row.options?.length ?? 0) === 0) return false
  if (row.fieldType === 'MULTI') return false
  return row.fieldType === 'ENUM' || !row.fieldType
}

function beginEditItem(item: ParseItemView) {
  if (item.members.every((row) => row.written)) {
    ElMessage.info('该项已填入问卷，如需改值请到填写问卷阶段修改')
    return
  }
  editingKey.value = item.key
  if (item.kind === 'bp') {
    const sys = item.members.find((row) => row.code === BP_SYS_CODE)
    const dia = item.members.find((row) => row.code === BP_DIA_CODE)
    editDraftSys.value = stripUnit(sys?.archiveValue || sys?.display || '')
    editDraftDia.value = stripUnit(dia?.archiveValue || dia?.display || '')
    editDraft.value = ''
    return
  }
  const row = item.members[0]
  // 枚举编辑绑选项码，下拉展示中文；非枚举优先展示中文文案
  if (rowHasEnumOptions(row)) {
    editDraft.value = row.archiveValue || ''
  } else {
    editDraft.value =
      row.display && row.display !== '未给出值' ? stripUnit(row.display) : row.archiveValue || ''
  }
  editDraftSys.value = ''
  editDraftDia.value = ''
}

function resolveEditArchiveValue(row: ParseRow, draft: string) {
  const text = draft.trim()
  if (!text) return ''
  if (!rowHasEnumOptions(row)) return text
  const hitCode = row.options?.find((o) => o.code === text)
  if (hitCode) return hitCode.code
  const hitLabel = row.options?.find((o) => o.label === text)
  if (hitLabel) return hitLabel.code
  return text
}

function cancelEditParse() {
  editingKey.value = null
  editDraft.value = ''
  editDraftSys.value = ''
  editDraftDia.value = ''
}

function applyMemberValue(row: ParseRow, value: string) {
  const next = value.trim()
  row.archiveValue = next
  const loc = formRef.value?.locateExtractField?.(row.code, next)
  row.display = loc?.proposedText || next || '未给出值'
  if (loc) {
    if (!row.written) row.current = source.value === 'blank' ? '' : loc.current
    row.fieldType = loc.type || row.fieldType
    row.options = loc.options || row.options
  }
  const filled = source.value === 'blank' ? false : !!loc?.filled
  row.status = !next
    ? 'need'
    : filled && row.current && !sameAnswer(row.current, row.display) && !sameAnswer(row.current, next)
      ? 'conflict'
      : 'matched'
  row.selected = !!next
}

function saveEditItem(item: ParseItemView) {
  if (item.kind === 'bp') {
    const sys = item.members.find((row) => row.code === BP_SYS_CODE)
    const dia = item.members.find((row) => row.code === BP_DIA_CODE)
    const sysVal = editDraftSys.value.trim()
    const diaVal = editDraftDia.value.trim()
    if (!sysVal || !diaVal) {
      ElMessage.info('请同时填写收缩压和舒张压')
      return
    }
    if (sys) applyMemberValue(sys, sysVal)
    if (dia) applyMemberValue(dia, diaVal)
    cancelEditParse()
    return
  }
  const row = item.members[0]
  const value = resolveEditArchiveValue(row, editDraft.value)
  if (!value) {
    ElMessage.info('请先核对并填写识别值')
    return
  }
  applyMemberValue(row, value)
  cancelEditParse()
}

function patchParseSelection(ids: Set<string>, checked: boolean) {
  // 整表替换，确保勾选状态触发右侧列表重渲
  parseRows.value = parseRows.value.map((row) => {
    if (!ids.has(row.id) || row.written) return row
    if (checked && !row.archiveValue.trim()) return row
    return {
      ...row,
      selected: checked,
      status: checked ? ('matched' as const) : row.status,
    }
  })
}

function toggleParseItem(item: ParseItemView, checked: boolean) {
  if (item.members.every((row) => row.written)) {
    if (checked) ElMessage.info('该项已填入问卷')
    return
  }
  if (!canSelectItem(item)) {
    if (checked) ElMessage.info('请先补全识别值')
    return
  }
  patchParseSelection(new Set(item.members.map((row) => row.id)), checked)
}

function selectAllParse() {
  const targets = parseItems.value.filter((item) => canSelectItem(item))
  if (!targets.length) {
    ElMessage.info('没有可勾选的解析项')
    return
  }
  if (targets.every((item) => itemSelected(item))) {
    ElMessage.info('已全部勾选')
    return
  }
  patchParseSelection(new Set(targets.flatMap((item) => item.members.map((row) => row.id))), true)
}

function ignoreParseItem(item: ParseItemView) {
  if (item.members.every((row) => row.written)) return
  if (editingKey.value === item.key) cancelEditParse()
  emit(
    'applyExtract',
    item.members
      .filter((row) => !row.written)
      .map((row) => ({ id: row.id, code: row.code, archiveValue: row.archiveValue, discard: true })),
  )
}

async function goStage(next: Stage) {
  if (next === stage.value) return
  if (stageAnimating.value) return

  const from = stage.value
  const reduced = prefersReducedMotion() || !allowStageMotion.value
  const crossingFill = from === 'fill' || next === 'fill'
  slideDir.value = stageOrder(next) >= stageOrder(from) ? 'forward' : 'back'
  animFrom.value = from
  // 仅 choose↔import 做内容滑动；进出填写页不做 leave/enter 动画，避免全屏↔卡片二次布局抖动
  contentMotion.value =
    !reduced &&
    !crossingFill &&
    (from === 'choose' || from === 'import') &&
    (next === 'choose' || next === 'import')

  if (next === 'choose' || next === 'import') {
    flowStage.value = next
  }

  if (!reduced && contentMotion.value) {
    stageAnimating.value = true
    if (stageUnlockTimer) window.clearTimeout(stageUnlockTimer)
    stageUnlockTimer = window.setTimeout(() => unlockStageMotion(), 360)
  } else {
    unlockStageMotion()
  }

  if (next === 'import' && from === 'choose') {
    // 仅首次按所选基础对齐；填写页返回后再次进入不得清空草稿
    await formRef.value?.applyInitSource?.(source.value || 'blank', statusView.value?.latestSubmittedId, true)
  } else if (next === 'fill' && from !== 'fill') {
    await formRef.value?.applyInitSource?.(source.value || 'blank', statusView.value?.latestSubmittedId)
  }
  stage.value = next
  // stage/source 变更由 watch → syncUi 写回草稿，避免此处再同步触发一次保存调度
}

function pickSource(next: Exclude<InitSource, ''>) {
  if (next === 'history' && !historyReady.value) return
  if (next === 'patient' && !patientReady.value) return
  source.value = next
}

function nextFromChoose() {
  if (!source.value) {
    ElMessage.info('请先选择问卷基础')
    return
  }
  void goStage('import')
}

const importLimit = 2000

async function pasteImport() {
  try {
    const text = await navigator.clipboard.readText()
    if (!text.trim()) {
      ElMessage.info('剪贴板是空的')
      return
    }
    importText.value = text.slice(0, importLimit)
  } catch {
    ElMessage.info('无法读取剪贴板，请直接粘贴到输入框')
  }
}

function requestParse() {
  const text = importText.value.trim()
  if (!text) {
    ElMessage.info('请先输入或粘贴患者信息')
    return
  }
  if (parsing.value) return
  parsing.value = true
  parseError.value = ''
  emit('parseImport', text)
}

function parseBpPairFromText(text: string): { sys: string; dia: string } | null {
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

function buildParseRow(id: string, code: string, proposedRaw: string | null | undefined): ParseRow | null {
  const proposed = String(proposedRaw ?? '').trim()
  const loc = formRef.value?.locateExtractField?.(code, proposed)
  if (!loc) return null
  // 展示一律用中文标签；archiveValue 仍保留选项码供写入
  const display = loc.proposedText || proposed
  // 空白问卷：忽略问卷里残留的旧值，避免误标「一致」
  const current = source.value === 'blank' ? '' : loc.current
  const filled = source.value === 'blank' ? false : loc.filled
  const conflict =
    !!proposed && filled && !sameAnswer(current, display) && !sameAnswer(current, proposed)
  return {
    id,
    code,
    label: loc.label,
    moduleTitle: loc.moduleTitle,
    display: display || '未给出值',
    current,
    archiveValue: proposed,
    selected: !!proposed,
    status: !proposed ? 'need' : conflict ? 'conflict' : 'matched',
    written: false,
    fieldType: loc.type || '',
    options: loc.options || [],
  }
}

function fillMissingBpValue(row: ParseRow, value: string) {
  if (row.archiveValue.trim()) return
  const loc = formRef.value?.locateExtractField?.(row.code, value)
  if (!loc) return
  row.archiveValue = value
  row.display = loc.proposedText || value
  row.current = loc.current
  const conflict = !!(loc.filled && loc.current && !sameAnswer(loc.current, row.display))
  row.status = conflict ? 'conflict' : 'matched'
  row.selected = !!row.archiveValue.trim()
}

/** 问卷是收缩压/舒张压两题；原文成对出现时补齐缺失一侧，不改字段编码 */
function ensureBloodPressureParseRows(rows: ParseRow[], sourceText: string): ParseRow[] {
  const pair = parseBpPairFromText(sourceText)
  if (!pair) return rows
  const out = [...rows]
  const sysRow = out.find((row) => row.code === BP_SYS_CODE)
  const diaRow = out.find((row) => row.code === BP_DIA_CODE)

  if (sysRow) fillMissingBpValue(sysRow, pair.sys)
  else {
    const created = buildParseRow(`local-bp-sys-${Date.now()}`, BP_SYS_CODE, pair.sys)
    if (created) out.push(created)
  }

  const sysIdx = out.findIndex((row) => row.code === BP_SYS_CODE)
  if (diaRow) fillMissingBpValue(diaRow, pair.dia)
  else {
    const created = buildParseRow(`local-bp-dia-${Date.now()}`, BP_DIA_CODE, pair.dia)
    if (created) {
      if (sysIdx >= 0) out.splice(sysIdx + 1, 0, created)
      else out.push(created)
    }
  }
  return out
}

async function presentParseReview(review: ChatExtractReview) {
  parsing.value = false
  parseError.value = ''
  flowStage.value = 'import'
  if (stage.value !== 'import') await goStage('import')
  else stage.value = 'import'
  await nextTick()
  const rows: ParseRow[] = []
  let hidden = 0
  for (const item of review.items || []) {
    if (item.target !== 'INTAKE' || item.removed || item.outcome) continue
    const row = buildParseRow(item.id, item.code, item.archiveValue)
    if (!row) {
      hidden += 1
      continue
    }
    rows.push(row)
  }
  const sourceBits = [
    importText.value,
    ...(review.items || []).map((item) => item.quote || ''),
    ...(review.ignored || []).map((item) => item.quote || ''),
  ]
  parseRows.value = ensureBloodPressureParseRows(rows, sourceBits.join('\n'))
  parseIgnored.value = (review.ignored || []).map((item) => ({ quote: item.quote || '', reason: item.reason || '' }))
  parseDiffOnly.value = false
  cancelEditParse()
  if (!parseRows.value.length) {
    parseError.value = hidden
      ? '整理到的内容对不上当前可见题目'
      : '这次没有对上问卷里的字段，未匹配的原句列在右侧'
  }
}

function presentParseFailed(message: string) {
  parsing.value = false
  parseError.value = message || '这次没有整理成功'
  flowStage.value = 'import'
  if (stage.value !== 'import') void goStage('import')
  else stage.value = 'import'
}

function settleParseReview(ok: boolean, writtenIds: string[] = [], discardedIds: string[] = []) {
  if (!ok) return
  const written = new Set(writtenIds)
  const discarded = new Set(discardedIds)
  parseRows.value = parseRows.value
    .filter((row) => !discarded.has(row.id))
    .map((row) => {
      if (!written.has(row.id)) return row
      const loc = formRef.value?.locateExtractField?.(row.code, row.archiveValue)
      return {
        ...row,
        written: true,
        selected: false,
        status: 'matched' as const,
        display: loc?.proposedText || row.display,
        current: loc?.proposedText || row.display,
      }
    })
  // 填入后仍停留在信息导入；不跳转填写阶段
  flowStage.value = 'import'
  if (stage.value !== 'import') stage.value = 'import'
}

function fillSelectedParse() {
  // 右侧批量写入：已勾选且有值、尚未填入；不离开本页
  const rows = parseRows.value.filter(
    (row) => row.selected && !row.written && !!row.archiveValue.trim(),
  )
  if (!rows.length) {
    if (parseWrittenCount.value && !parseSelectedCount.value) {
      ElMessage.info('已勾选项都已填入，可继续勾选其他项或进入下一步')
      return
    }
    ElMessage.info('请先勾选要填入的解析项')
    return
  }
  for (const row of rows) row.status = 'matched'
  emit(
    'applyExtract',
    rows.map((row) => ({
      id: row.id,
      code: row.code,
      archiveValue: row.archiveValue,
      discard: false,
    })),
  )
}

function onFormReady(payload: {
  hasSavedAnswers: boolean
  awaitingStaffConfirm: boolean
  failed: boolean
  pendingInit?: boolean
  restored?: { stage?: string; source?: string; importText?: string } | null
}) {
  const restored = payload.restored
  if (restored?.importText) importText.value = restored.importText
  if (restored?.source === 'blank' || restored?.source === 'history' || restored?.source === 'archive' || restored?.source === 'patient') {
    source.value = restored.source
  }
  if (restored?.stage === 'choose' || restored?.stage === 'import' || restored?.stage === 'fill') {
    stage.value = restored.stage
  } else if (payload.failed || isSupplement.value || payload.awaitingStaffConfirm || payload.hasSavedAnswers) {
    stage.value = 'fill'
    if (payload.awaitingStaffConfirm) source.value = 'patient'
  } else {
    stage.value = 'choose'
  }
  if (stage.value === 'choose' || stage.value === 'import') flowStage.value = stage.value
  else if (restored?.stage === 'import') flowStage.value = 'import'
  resolving.value = false
  if (payload.pendingInit && stage.value === 'fill') {
    void formRef.value?.applyInitSource?.(source.value || 'blank', statusView.value?.latestSubmittedId)
  }
  void nextTick(() => {
    allowStageMotion.value = true
  })
}

function syncUi() {
  if (resolving.value) return
  formRef.value?.setWorkbenchUi?.({
    stage: stage.value,
    source: source.value || undefined,
    importText: importText.value,
  })
}

watch([stage, source, importText], () => syncUi())

async function loadStatus() {
  if (!props.peopleId || isSupplement.value) return
  try {
    statusView.value = await getIntakeStatus(props.peopleId)
    statusError.value = ''
  } catch (e) {
    statusError.value = e instanceof Error ? e.message : '问卷状态暂时读不到'
  }
}

void loadStatus()

async function ensureForm() {
  if (stage.value !== 'fill') {
    flowStage.value = flowStage.value === 'import' ? 'import' : flowStage.value
    stage.value = 'fill'
  }
  await nextTick()
}

defineExpose({
  intakeExtractSchema: () => formRef.value?.intakeExtractSchema?.() || [],
  applyChatExtract: async (rows: { code: string; archiveValue?: string | null; multi?: boolean }[]) => {
    await ensureForm()
    formRef.value?.applyChatExtract?.(rows)
  },
  openExtractReview: async (
    ...args: Parameters<InstanceType<typeof PatientIntakeView>['openExtractReview']>
  ) => {
    await ensureForm()
    formRef.value?.openExtractReview?.(...args)
  },
  closeExtractReview: () => formRef.value?.closeExtractReview?.(),
  settleExtractReview: (ok: boolean) => formRef.value?.settleExtractReview?.(ok),
  extractSpreadLine: (codes: string[]) => formRef.value?.extractSpreadLine?.(codes) || '',
  dismissPasteHint: () => formRef.value?.dismissPasteHint?.(),
  presentParseReview,
  presentParseFailed,
  settleParseReview,
})
</script>

<template>
  <div class="assess-shell" :class="{ 'is-fill': shellFill }">
    <div v-if="resolving" class="stage-veil" role="status">正在核对未完成的评估…</div>

    <div class="assess-frame" :class="stage === 'fill' ? 'is-fill' : flowStage === 'choose' ? 'choose' : 'import'">
      <header class="assess-head">
        <div class="assess-patient">
          <span class="assess-avatar">{{ patientInitial }}</span>
          <strong>{{ patientName || '当前患者' }}</strong>
          <span v-if="patientMeta">{{ patientMeta }}</span>
          <span>{{ assessTypeLabel }}</span>
        </div>
        <ol class="assess-stepper">
          <li
            v-for="item in stages"
            :key="item.id"
            :class="{ on: stage === item.id, done: stageIndex > Number(item.index) }"
          >
            <button type="button" :disabled="stageAnimating" @click="goStage(item.id)">
              <i>
                <svg v-if="stageIndex > Number(item.index)" viewBox="0 0 16 16" fill="none" aria-hidden="true">
                  <path d="M3.5 8.2 6.6 11.2 12.5 4.8" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <template v-else>{{ item.index }}</template>
              </i>
              <span>{{ item.label }}</span>
            </button>
          </li>
        </ol>
        <button type="button" class="flow-x" aria-label="关闭" @click="emit('close')">×</button>
      </header>

      <div class="shell-stage-host">
        <Transition :name="slideName" @after-enter="onShellAfterEnter">
          <div v-show="stage !== 'fill'" key="flow" class="flow-body">
            <div class="stage-pane">
              <Transition :name="slideName" :css="contentMotion" @after-enter="onContentAfterEnter">
                <div v-if="flowStage === 'choose'" key="choose" class="choose-body">
                  <h3><i>1</i>选择本次评估的问卷基础</h3>
                  <p v-if="statusError" class="flow-warn">{{ statusError }}</p>
                  <div class="choose-grid" :class="{ quartet: patientReady }">
                    <button type="button" class="pick" :class="{ on: source === 'blank' }" @click="pickSource('blank')">
                      <span class="pick-check" aria-hidden="true" />
                      <span class="pick-ico" aria-hidden="true">
                        <svg viewBox="0 0 24 24" fill="none"><path d="M7 3.5h7l4 4V20a1.5 1.5 0 0 1-1.5 1.5h-9.5A1.5 1.5 0 0 1 5.5 20V5A1.5 1.5 0 0 1 7 3.5Z" stroke="currentColor" stroke-width="1.6"/><path d="M14 3.5V8h4.5M8.5 12h7M8.5 15.5h7" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/></svg>
                      </span>
                      <strong>空白问卷</strong>
                      <small>不继承历史答案 / 从头填写</small>
                    </button>
                    <button
                      type="button"
                      class="pick"
                      :class="{ on: source === 'history', off: !historyReady }"
                      :disabled="!historyReady"
                      @click="pickSource('history')"
                    >
                      <span class="pick-check" aria-hidden="true" />
                      <span class="pick-ico" aria-hidden="true">
                        <svg viewBox="0 0 24 24" fill="none"><circle cx="12" cy="12" r="8.25" stroke="currentColor" stroke-width="1.6"/><path d="M12 7.75V12l3 2" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/></svg>
                      </span>
                      <strong>基于上一份问卷</strong>
                      <small v-if="historyReady">上次评估：{{ historyDay }} / 继承可用信息</small>
                      <small v-else>暂无已提交问卷</small>
                    </button>
                    <button type="button" class="pick" :class="{ on: source === 'archive' }" @click="pickSource('archive')">
                      <span class="pick-check" aria-hidden="true" />
                      <span class="pick-ico" aria-hidden="true">
                        <svg viewBox="0 0 24 24" fill="none"><ellipse cx="12" cy="6.5" rx="6.5" ry="2.5" stroke="currentColor" stroke-width="1.6"/><path d="M5.5 6.5v11c0 1.4 2.9 2.5 6.5 2.5s6.5-1.1 6.5-2.5v-11" stroke="currentColor" stroke-width="1.6"/><path d="M5.5 12c0 1.4 2.9 2.5 6.5 2.5s6.5-1.1 6.5-2.5" stroke="currentColor" stroke-width="1.6"/></svg>
                      </span>
                      <strong>加载当前患者资料</strong>
                      <small>基于档案和体检记录 / 获取相关数据</small>
                    </button>
                    <button
                      v-if="patientReady"
                      type="button"
                      class="pick"
                      :class="{ on: source === 'patient' }"
                      @click="pickSource('patient')"
                    >
                      <span class="pick-check" aria-hidden="true" />
                      <span class="pick-ico" aria-hidden="true">
                        <svg viewBox="0 0 24 24" fill="none"><path d="M8 19.5V8.8A1.8 1.8 0 0 1 9.8 7h8.7v10.7A1.8 1.8 0 0 1 16.7 19.5H8Z" stroke="currentColor" stroke-width="1.6"/><path d="M8 19.5A1.8 1.8 0 0 1 6.2 17.7V7" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/><path d="M11.2 10.5h5M11.2 13.5h5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/></svg>
                      </span>
                      <strong>客户已提交问卷</strong>
                      <small>核对客户已交卷内容</small>
                    </button>
                  </div>
                </div>

                <div v-else key="import" class="import-body">
                  <section class="import-panel import-main">
                    <h3>输入患者信息，AI 自动匹配问卷字段</h3>
                    <p class="import-lead">粘贴病历摘要、检验单或面谈记录，AI 自动结构化提取</p>
                    <div class="import-box-wrap">
                      <textarea
                        v-model="importText"
                        class="import-box"
                        :maxlength="importLimit"
                        placeholder="例如：有高血压 体重100kg 身高165cm 想减重 喜欢吃火锅 血压165, 99"
                      />
                      <span class="import-count">{{ importText.length }} / {{ importLimit }}</span>
                    </div>
                    <div class="import-actions">
                      <button type="button" class="tool" @click="pasteImport">粘贴文本</button>
                      <button
                        type="button"
                        class="tool soft"
                        @click="ElMessage.info('问卷附件解析还没有对应接口，请先粘贴文字')"
                      >
                        上传文件
                      </button>
                      <button type="button" class="parse-btn" :disabled="parsing" @click="requestParse">
                        <svg viewBox="0 0 20 20" fill="none" aria-hidden="true">
                          <path d="M10 3.2 11.1 7.4 15.4 8.5 11.1 9.6 10 13.8 8.9 9.6 4.6 8.5 8.9 7.4 10 3.2Z" fill="currentColor" />
                          <path d="M15.2 12.2 15.7 14.1 17.6 14.6 15.7 15.1 15.2 17 14.7 15.1 12.8 14.6 14.7 14.1 15.2 12.2Z" fill="currentColor" />
                        </svg>
                        {{ parsing ? '正在解析…' : 'AI 解析并匹配' }}
                      </button>
                    </div>
                  </section>

                  <aside class="import-panel import-side">
                    <div class="import-side-head">
                      <div class="import-side-title">
                        <h3>AI 解析结果</h3>
                        <span v-if="parseMatchedCount" class="result-count">{{ parseMatchedCount }} 项已匹配</span>
                      </div>
                      <div v-if="parseItems.length" class="import-side-tools">
                        <button type="button" class="linkish" @click="selectAllParse">全部勾选</button>
                        <span class="dot" aria-hidden="true" />
                        <button
                          type="button"
                          class="linkish"
                          :class="{ on: parseDiffOnly }"
                          @click="parseDiffOnly = !parseDiffOnly"
                        >
                          仅看差异
                        </button>
                      </div>
                    </div>

                    <div v-if="parsing" class="parse-state parse-state--busy" role="status">
                      <span class="parse-spinner" aria-hidden="true" />
                      <strong>正在解析并匹配问卷题目</strong>
                      <p>请稍候，匹配结果马上出现在这里</p>
                    </div>

                    <div v-else-if="parseError" class="parse-state parse-state--error" role="alert">
                      <strong>解析未完成</strong>
                      <p>{{ parseError }}</p>
                    </div>

                    <div v-else-if="parseIdle" class="parse-state parse-state--idle">
                      <span class="parse-idle-ico" aria-hidden="true">
                        <svg viewBox="0 0 24 24" fill="none">
                          <path d="M12 3.2 13.4 8.2 18.4 9.6 13.4 11 12 16 10.6 11 5.6 9.6 10.6 8.2 12 3.2Z" fill="currentColor" />
                          <path d="M18.2 14.2 18.9 16.8 21.5 17.5 18.9 18.2 18.2 20.8 17.5 18.2 14.9 17.5 17.5 16.8 18.2 14.2Z" fill="currentColor" />
                        </svg>
                      </span>
                      <strong>等待解析</strong>
                      <p>输入患者信息后，AI 将自动匹配问卷题目并展示解析结果</p>
                    </div>

                    <div v-else class="parse-scroll">
                      <div v-for="group in parseGroups" :key="group.title" class="parse-group">
                        <h4>{{ group.title }}</h4>
                        <ul class="parse-list">
                          <li
                            v-for="item in group.rows"
                            :key="item.key"
                            :class="[item.compare, { alert: !!item.alert, editing: editingKey === item.key }]"
                          >
                            <input
                              type="checkbox"
                              :checked="itemSelected(item)"
                              :disabled="!canSelectItem(item)"
                              :title="item.members.every((row) => row.written) ? '已填入问卷' : '勾选后纳入本次填入'"
                              @change="toggleParseItem(item, ($event.target as HTMLInputElement).checked)"
                            />
                            <div class="parse-meta">
                              <div class="parse-label">{{ item.label }}</div>
                              <template v-if="editingKey === item.key">
                                <div v-if="item.kind === 'bp'" class="parse-edit-bp">
                                  <label>
                                    <span>收缩压</span>
                                    <input v-model="editDraftSys" class="parse-edit" type="text" placeholder="高压" @keydown.enter.prevent="saveEditItem(item)" />
                                  </label>
                                  <label>
                                    <span>舒张压</span>
                                    <input v-model="editDraftDia" class="parse-edit" type="text" placeholder="低压" @keydown.enter.prevent="saveEditItem(item)" />
                                  </label>
                                </div>
                                <select
                                  v-else-if="rowHasEnumOptions(item.members[0])"
                                  v-model="editDraft"
                                  class="parse-edit"
                                >
                                  <option disabled value="">请选择</option>
                                  <option
                                    v-for="opt in item.members[0].options || []"
                                    :key="opt.code"
                                    :value="opt.code"
                                  >
                                    {{ opt.label }}
                                  </option>
                                </select>
                                <input
                                  v-else
                                  v-model="editDraft"
                                  class="parse-edit"
                                  type="text"
                                  placeholder="修改识别值"
                                  @keydown.enter.prevent="saveEditItem(item)"
                                />
                                <div class="parse-edit-actions">
                                  <button type="button" class="parse-act primary" @click="saveEditItem(item)">保存</button>
                                  <button type="button" class="parse-act" @click="cancelEditParse">取消</button>
                                  <button type="button" class="parse-act muted" @click="ignoreParseItem(item)">忽略</button>
                                </div>
                              </template>
                              <template v-else>
                                <div class="parse-value-row">
                                  <strong>{{ item.display }}</strong>
                                  <em v-if="item.alert" class="parse-alert">{{ item.alert }}</em>
                                </div>
                                <p v-if="item.current && item.compare !== 'written'" class="parse-current">原值: {{ item.current }}</p>
                              </template>
                            </div>
                            <div class="parse-trail">
                              <em class="parse-tag" :class="item.compare">{{ parseTagLabel(item.compare) }}</em>
                              <button
                                v-if="!item.members.every((row) => row.written)"
                                type="button"
                                class="parse-edit-btn"
                                :title="editingKey === item.key ? '编辑中' : '编辑'"
                                @click="editingKey === item.key ? cancelEditParse() : beginEditItem(item)"
                              >
                                <svg viewBox="0 0 20 20" fill="none" aria-hidden="true">
                                  <path d="M12.2 4.4 15.6 7.8 7.3 16.1H3.9v-3.4L12.2 4.4Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                                  <path d="M10.8 5.8 14.2 9.2" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
                                </svg>
                              </button>
                              <button
                                v-else
                                type="button"
                                class="parse-edit-btn"
                                title="去问卷修改"
                                @click="goStage('fill')"
                              >
                                <svg viewBox="0 0 20 20" fill="none" aria-hidden="true">
                                  <path d="M7 5h8v10H7" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                                  <path d="M5 10h8M10 7l3 3-3 3" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
                                </svg>
                              </button>
                            </div>
                          </li>
                        </ul>
                      </div>

                      <ul v-if="parseIgnored.length && !parseDiffOnly" class="parse-ignored">
                        <li v-for="(item, idx) in parseIgnored" :key="idx">
                          未匹配：{{ item.quote || item.reason || '这句话没有对应题目' }}
                        </li>
                      </ul>
                      <p v-if="parseDiffOnly && !parseVisibleItems.length" class="parse-empty-filter">当前没有差异或新识别项</p>
                    </div>

                    <div v-if="parseItems.length" class="parse-bar">
                      <span>已选 {{ parseFillableCount }} 项 · 点击填入后将自动同步至对应题目</span>
                      <button type="button" class="solid" :disabled="!parseFillableCount" @click="fillSelectedParse">
                        确认填入问卷（{{ parseFillableCount }}）
                      </button>
                    </div>
                  </aside>
                </div>
              </Transition>
            </div>

            <footer v-show="flowStage === 'choose'" class="choose-foot">
              <button type="button" class="btn primary" :disabled="stageAnimating" @click="nextFromChoose">下一步 →</button>
            </footer>

            <footer v-show="flowStage === 'import'" class="import-foot">
              <button type="button" class="btn outline" :disabled="stageAnimating" @click="goStage('choose')">上一步</button>
              <button type="button" class="btn primary" :disabled="stageAnimating" @click="goStage('fill')">下一步：填写问卷 →</button>
            </footer>
          </div>
        </Transition>

        <Transition :name="slideName" :css="contentMotion" @after-enter="onShellAfterEnter">
          <section v-show="stage === 'fill'" key="fill" class="fill-stage">
            <PatientIntakeView
              ref="formRef"
              workbench
              shell-chrome
              embedded
              :people-id="peopleId || ''"
              :patient-meta="patientMeta"
              :followup-record-id="followupRecordId"
              :purpose="purpose"
              :start-module="startModule"
              @ready="onFormReady"
              @open-stage="goStage"
              @submitted="(brief) => emit('submitted', brief)"
              @close="emit('close')"
              @coach="(payload) => emit('coach', payload)"
              @checkpoint="(payload) => emit('checkpoint', payload)"
              @apply-extract="(rows) => emit('applyExtract', rows)"
              @focus-paste="emit('focusPaste')"
              @profile-draft="(payload) => emit('profileDraft', payload)"
            />
          </section>
        </Transition>
      </div>
    </div>
  </div>
</template>

<style scoped>
.assess-shell {
  position: relative;
  display: grid;
  place-items: center;
  height: 100%;
  min-height: 0;
  padding: 28px 24px;
  overflow: auto;
  color: var(--ink-800);
}
.assess-shell.is-fill {
  display: flex;
  flex-direction: column;
  place-items: stretch;
  padding: 0;
  overflow: hidden;
}
.assess-frame {
  display: flex;
  flex-direction: column;
  width: min(1360px, calc(100vw - 40px));
  height: min(800px, 90vh);
  max-height: 90vh;
  background: rgba(255, 255, 255, 0.94);
  border-radius: 20px;
  box-shadow: 0 18px 50px rgba(15, 23, 42, 0.12);
  overflow: hidden;
}
.assess-frame.is-fill {
  width: 100%;
  height: 100%;
  max-height: none;
  border-radius: 0;
  box-shadow: none;
}
.assess-head {
  display: grid;
  grid-template-columns: minmax(180px, auto) minmax(0, 1fr) 36px;
  align-items: center;
  gap: 16px;
  flex-shrink: 0;
  padding: 14px 24px;
  border-bottom: 1px solid rgba(226, 232, 240, 0.9);
}
.assess-patient {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  max-width: 100%;
  padding: 5px 12px 5px 5px;
  border-radius: 999px;
  background: #eef5ff;
  color: var(--ink-500);
  font-size: 13px;
}
.assess-patient strong {
  color: var(--ink-800);
  font-weight: 650;
}
.assess-avatar {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: white;
  color: var(--brand-600);
  font-size: 13px;
  font-weight: 700;
  box-shadow: inset 0 0 0 1px var(--brand-100);
}
.assess-stepper {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0;
  flex-shrink: 0;
  margin: 0;
  padding: 0;
  list-style: none;
}
.assess-stepper li {
  display: flex;
  align-items: center;
  flex: 0 0 auto;
}
.assess-stepper li:not(:last-child)::after {
  content: '';
  width: 44px;
  height: 1px;
  margin: 0 14px;
  background: var(--ink-100);
}
.assess-stepper button {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 10px;
  padding: 10px 4px 12px;
  border: 0;
  background: transparent;
  color: var(--ink-400);
  font-size: 16px;
  line-height: 1.2;
  white-space: nowrap;
  cursor: pointer;
}
.assess-stepper button:disabled {
  cursor: default;
}
.assess-stepper i {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--ink-100);
  color: var(--ink-500);
  font-style: normal;
  font-size: 13px;
  font-weight: 700;
}
.assess-stepper i svg {
  width: 14px;
  height: 14px;
}
.assess-stepper .on button {
  color: var(--brand-600);
  font-weight: 700;
}
.assess-stepper .on button::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 3px;
  border-radius: 2px;
  background: var(--brand-500);
}
.assess-stepper .on i {
  background: var(--brand-500);
  color: white;
}
.assess-stepper .done button {
  color: var(--brand-600);
  font-weight: 650;
}
.assess-stepper .done i {
  background: #e8f1ff;
  color: var(--brand-500);
}
.shell-stage-host {
  position: relative;
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}
.shell-stage-host > .flow-body,
.shell-stage-host > .fill-stage {
  width: 100%;
  height: 100%;
  min-height: 0;
}
.flow-body {
  display: flex;
  flex-direction: column;
  min-height: 0;
}
.shell-stage-host > .flow-body.stage-fwd-leave-active,
.shell-stage-host > .flow-body.stage-back-leave-active,
.shell-stage-host > .fill-stage.stage-fwd-leave-active,
.shell-stage-host > .fill-stage.stage-back-leave-active {
  position: absolute;
  inset: 0;
  z-index: 1;
  pointer-events: none;
}
.stage-pane {
  position: relative;
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}
.stage-pane > .import-body,
.stage-pane > .choose-body {
  flex: 1 1 auto;
  width: 100%;
  min-height: 0;
  height: 100%;
}
.stage-pane > .stage-fwd-leave-active,
.stage-pane > .stage-back-leave-active {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  width: 100%;
  pointer-events: none;
}
.stage-fwd-enter-active,
.stage-fwd-leave-active,
.stage-back-enter-active,
.stage-back-leave-active {
  transition:
    transform 260ms cubic-bezier(0.22, 1, 0.36, 1),
    opacity 260ms ease-out;
  will-change: transform, opacity;
}
.stage-fwd-enter-from {
  transform: translate3d(24px, 0, 0);
  opacity: 0;
}
.stage-fwd-leave-to {
  transform: translate3d(-24px, 0, 0);
  opacity: 0;
}
.stage-back-enter-from {
  transform: translate3d(-24px, 0, 0);
  opacity: 0;
}
.stage-back-leave-to {
  transform: translate3d(24px, 0, 0);
  opacity: 0;
}
@media (prefers-reduced-motion: reduce) {
  .stage-fwd-enter-active,
  .stage-fwd-leave-active,
  .stage-back-enter-active,
  .stage-back-leave-active {
    transition: none !important;
  }
  .stage-fwd-enter-from,
  .stage-fwd-leave-to,
  .stage-back-enter-from,
  .stage-back-leave-to {
    transform: none !important;
    opacity: 1 !important;
  }
}
.stage-veil {
  position: absolute;
  inset: 0;
  z-index: 3;
  display: grid;
  place-items: center;
  background: rgba(248, 250, 252, 0.72);
  color: var(--ink-500);
}
.flow-x {
  width: 32px;
  height: 32px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--ink-400);
  font-size: 22px;
  line-height: 1;
  cursor: pointer;
}
.flow-x:hover {
  background: var(--ink-50);
  color: var(--ink-700);
}
.choose-body {
  display: flex;
  flex-direction: column;
  min-height: 0;
  padding: 20px 28px 10px;
  overflow: auto;
}
.flow-body h3 {
  margin: 0 0 6px;
  font-size: 16px;
}
.choose-body h3 {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0 0 18px;
  font-size: 17px;
  font-weight: 650;
  color: var(--ink-800);
}
.choose-body h3 i {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: var(--brand-500);
  color: white;
  font-style: normal;
  font-size: 13px;
  font-weight: 700;
}
.flow-lead,
.flow-warn {
  margin: 0 0 14px;
  color: var(--ink-500);
  font-size: 13px;
  line-height: 1.55;
}
.flow-warn {
  color: var(--amber-700);
}
.choose-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}
.choose-grid.quartet {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.pick {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  min-height: 172px;
  padding: 22px 18px 20px;
  text-align: left;
  border: 1px solid var(--ink-100);
  border-radius: 16px;
  background: white;
  color: var(--ink-800);
  cursor: pointer;
  transition: border-color 0.15s ease, box-shadow 0.15s ease, background 0.15s ease;
}
.pick:hover:not(:disabled) {
  border-color: var(--brand-200);
  box-shadow: 0 8px 20px rgba(44, 126, 248, 0.08);
}
.pick.on {
  border-color: var(--brand-400);
  background: var(--brand-50);
  box-shadow: 0 10px 24px rgba(44, 126, 248, 0.12);
}
.pick.off {
  cursor: default;
  opacity: 0.55;
  background: var(--ink-50);
}
.pick-check {
  position: absolute;
  top: 0;
  right: 0;
  width: 24px;
  height: 24px;
  border-radius: 0 15px 0 12px;
  background: var(--brand-500);
  opacity: 0;
}
.pick-check::after {
  content: '';
  position: absolute;
  left: 8px;
  top: 5px;
  width: 5px;
  height: 10px;
  border: solid white;
  border-width: 0 2px 2px 0;
  transform: rotate(45deg);
}
.pick.on .pick-check {
  opacity: 1;
}
.pick-ico {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 12px;
  background: var(--brand-50);
  color: var(--brand-500);
}
.pick-ico svg {
  width: 24px;
  height: 24px;
}
.pick strong {
  font-size: 16px;
  font-weight: 700;
  line-height: 1.35;
}
.pick small {
  color: var(--ink-500);
  font-size: 13px;
  line-height: 1.5;
}
.choose-foot {
  display: flex;
  justify-content: flex-end;
  flex-shrink: 0;
  padding: 12px 28px 24px;
}
.import-head {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  flex-shrink: 0;
  padding: 22px 28px 8px;
}
.import-title-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;
}
.import-title-ico {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  margin-top: 2px;
  border-radius: 8px;
  background: var(--brand-50);
  color: var(--brand-500);
  flex-shrink: 0;
}
.import-title-ico svg {
  width: 18px;
  height: 18px;
}
.import-head h2 {
  margin: 0 0 10px;
  font-size: 22px;
  font-weight: 700;
  color: var(--ink-800);
}
.import-patient {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  max-width: 100%;
  padding: 6px 12px 6px 6px;
  border-radius: 999px;
  background: var(--brand-50);
  color: var(--ink-500);
  font-size: 13px;
}
.import-patient strong {
  color: var(--ink-800);
  font-weight: 650;
}
.import-avatar {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: white;
  color: var(--brand-600);
  font-size: 13px;
  font-weight: 700;
  box-shadow: inset 0 0 0 1px var(--brand-100);
}
.import-stepper {
  display: flex;
  align-items: center;
  gap: 0;
  flex-shrink: 0;
  margin: 0;
  padding: 8px 28px 0;
  list-style: none;
}
.import-stepper li {
  display: flex;
  align-items: center;
  flex: 1;
}
.import-stepper li:not(:last-child)::after {
  content: '';
  flex: 1;
  height: 1px;
  margin: 0 12px 0 10px;
  background: var(--ink-100);
}
.import-stepper button {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--ink-400);
  font-size: 14px;
  white-space: nowrap;
  cursor: pointer;
}
.import-stepper i {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: var(--ink-100);
  color: var(--ink-500);
  font-style: normal;
  font-size: 12px;
  font-weight: 650;
}
.import-stepper i svg {
  width: 14px;
  height: 14px;
}
.import-stepper .on button {
  color: var(--brand-700);
  font-weight: 650;
}
.import-stepper .on i {
  background: var(--brand-500);
  color: white;
}
.import-stepper .done button {
  color: var(--brand-600);
}
.import-stepper .done i {
  background: var(--brand-50);
  color: var(--brand-500);
}
.import-body {
  display: grid;
  grid-template-columns: minmax(0, 0.4fr) minmax(0, 0.6fr);
  align-items: stretch;
  gap: 16px;
  flex: 1;
  min-height: 0;
  padding: 16px 24px 8px;
}
.import-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
  height: 100%;
  padding: 16px 16px 14px;
  border: 1px solid #e7eef8;
  border-radius: 14px;
  background: white;
  overflow: hidden;
}
.import-side {
  background: #f7faff;
  border-color: #e2ecf8;
}
.import-main h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--ink-800);
}
.import-lead {
  margin: 6px 0 12px;
  flex-shrink: 0;
  color: var(--ink-500);
  font-size: 12px;
  line-height: 1.5;
}
.import-box-wrap {
  position: relative;
  flex: 1;
  min-height: 240px;
}
.import-box {
  width: 100%;
  height: 100%;
  min-height: 240px;
  margin: 0;
  padding: 12px 12px 28px;
  resize: none;
  border: 1px solid #e5eaf2;
  border-radius: 12px;
  background: #f8fafc;
  color: var(--ink-800);
  font: inherit;
  font-size: 14px;
  line-height: 1.65;
}
.import-box:focus {
  outline: 2px solid var(--brand-300);
  border-color: transparent;
  background: white;
}
.import-count {
  position: absolute;
  right: 12px;
  bottom: 10px;
  color: var(--ink-400);
  font-size: 12px;
}
.import-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
  margin-top: 12px;
}
.import-actions .tool {
  border: 1px solid #e5eaf2;
  border-radius: 10px;
  padding: 8px 14px;
  background: white;
  color: var(--ink-700);
  font-size: 13px;
  font-weight: 650;
  cursor: pointer;
}
.import-actions .tool.soft {
  color: var(--ink-500);
}
.parse-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  flex: 1 1 auto;
  margin-left: auto;
  border: 0;
  border-radius: 10px;
  padding: 9px 16px;
  background: var(--brand-500);
  color: white;
  font-size: 13px;
  font-weight: 650;
  white-space: nowrap;
  cursor: pointer;
}
.parse-btn:disabled {
  opacity: 0.65;
  cursor: default;
}
.parse-btn svg {
  width: 15px;
  height: 15px;
}
.import-side-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-shrink: 0;
  margin-bottom: 10px;
}
.import-side-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.import-side-title h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--ink-800);
}
.import-side-tools {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.import-side-tools .dot {
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: #cbd5e1;
}
.import-side-tools .linkish {
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--brand-600);
  font-size: 12px;
  font-weight: 650;
  cursor: pointer;
}
.import-side-tools .linkish.on {
  color: var(--brand-700);
  text-decoration: underline;
  text-underline-offset: 2px;
}
.result-count {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  background: #e8f0fe;
  color: #64748b;
  font-size: 12px;
  font-weight: 650;
}
.parse-state {
  display: flex;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-height: 0;
  padding: 24px 28px;
  text-align: center;
}
.parse-state strong {
  color: var(--ink-700);
  font-size: 15px;
  font-weight: 650;
}
.parse-state p {
  margin: 0;
  max-width: 280px;
  color: var(--ink-400);
  font-size: 13px;
  line-height: 1.55;
}
.parse-idle-ico {
  display: grid;
  place-items: center;
  width: 48px;
  height: 48px;
  margin-bottom: 4px;
  border-radius: 14px;
  background: var(--brand-50);
  color: var(--brand-500);
}
.parse-idle-ico svg {
  width: 24px;
  height: 24px;
}
.parse-spinner {
  width: 28px;
  height: 28px;
  margin-bottom: 4px;
  border: 2px solid var(--brand-100);
  border-top-color: var(--brand-500);
  border-radius: 50%;
  animation: parse-spin 0.8s linear infinite;
}
@keyframes parse-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (prefers-reduced-motion: reduce) {
  .parse-spinner {
    animation: none;
    border-top-color: var(--brand-500);
    opacity: 0.7;
  }
}
.parse-state--error strong {
  color: var(--amber-700);
}
.parse-state--error p {
  color: var(--amber-700);
}
.parse-scroll {
  flex: 1;
  min-height: 0;
  overflow: auto;
  margin: 0 -4px;
  padding: 0 4px 4px;
}
.parse-group + .parse-group {
  margin-top: 10px;
}
.parse-group h4 {
  margin: 0;
  padding: 6px 10px;
  border-radius: 8px;
  background: #eaf2fb;
  color: #64748b;
  font-size: 12px;
  font-weight: 650;
}
.parse-list,
.parse-ignored {
  margin: 0;
  padding: 0;
  list-style: none;
}
.parse-list li {
  display: grid;
  grid-template-columns: 16px minmax(0, 1fr) auto;
  gap: 10px;
  align-items: center;
  padding: 10px 8px;
  border: 0;
  border-bottom: 1px solid #edf2f7;
  border-radius: 0;
  background: transparent;
}
.parse-list li:last-child {
  border-bottom: 0;
}
.parse-list li.alert {
  margin: 2px -4px;
  padding: 10px 12px;
  border: 0;
  border-radius: 10px;
  background: #fff7ed;
}
.parse-list li.editing {
  align-items: start;
  background: #fff;
  border: 1px solid #dbe7f5;
  border-radius: 10px;
  margin: 4px 0;
  padding: 10px;
}
.parse-list li input[type='checkbox'] {
  width: 15px;
  height: 15px;
  margin: 0;
  accent-color: var(--brand-500);
}
.parse-list li input[type='checkbox']:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.parse-meta {
  min-width: 0;
}
.parse-label {
  color: #64748b;
  font-size: 12px;
  line-height: 1.3;
}
.parse-value-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 2px;
}
.parse-value-row strong {
  color: var(--ink-800);
  font-size: 14px;
  font-weight: 700;
  line-height: 1.35;
}
.parse-alert {
  display: inline-flex;
  align-items: center;
  padding: 0 6px;
  border-radius: 999px;
  background: #ffedd5;
  color: #c2410c;
  font-style: normal;
  font-size: 11px;
  font-weight: 650;
}
.parse-current {
  margin: 2px 0 0;
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.35;
}
.parse-tag {
  padding: 2px 8px;
  border-radius: 999px;
  font-style: normal;
  font-size: 11px;
  font-weight: 650;
  line-height: 1.4;
  white-space: nowrap;
}
.parse-tag.same {
  background: #f1f5f9;
  color: #64748b;
}
.parse-tag.diff {
  background: #fff4e5;
  color: #b45309;
}
.parse-tag.new {
  background: #e8f1ff;
  color: #2563eb;
}
.parse-tag.written {
  background: #e8f7ef;
  color: var(--success-600);
}
.parse-trail {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.parse-edit-btn {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #94a3b8;
  cursor: pointer;
}
.parse-edit-btn:hover {
  background: #eef4fb;
  color: var(--brand-600);
}
.parse-edit-btn svg {
  width: 15px;
  height: 15px;
}
.parse-edit {
  width: 100%;
  margin-top: 6px;
  padding: 6px 9px;
  border: 1px solid var(--brand-200);
  border-radius: 8px;
  background: white;
  color: var(--ink-800);
  font: inherit;
  font-size: 13px;
}
.parse-edit:focus {
  outline: 2px solid var(--brand-300);
  border-color: transparent;
}
.parse-edit-bp {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  margin-top: 6px;
}
.parse-edit-bp label {
  display: grid;
  gap: 4px;
  min-width: 0;
}
.parse-edit-bp span {
  color: #64748b;
  font-size: 11px;
}
.parse-edit-bp .parse-edit {
  margin-top: 0;
}
.parse-edit-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}
.parse-act {
  border: 0;
  border-radius: 7px;
  padding: 4px 9px;
  background: white;
  color: var(--ink-600);
  font-size: 12px;
  font-weight: 650;
  cursor: pointer;
  box-shadow: inset 0 0 0 1px var(--ink-100);
  white-space: nowrap;
}
.parse-act.primary {
  background: var(--brand-50);
  color: var(--brand-700);
  box-shadow: inset 0 0 0 1px var(--brand-100);
}
.parse-act.muted {
  background: transparent;
  color: var(--ink-400);
  box-shadow: none;
}
.parse-ignored {
  margin-top: 12px;
  color: var(--ink-500);
  font-size: 12px;
}
.parse-ignored li {
  padding: 4px 0;
}
.parse-empty-filter {
  margin: 24px 0;
  color: var(--ink-400);
  font-size: 13px;
  text-align: center;
}
.parse-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-shrink: 0;
  margin-top: 10px;
  padding: 10px 12px;
  border-radius: 10px;
  background: white;
  border: 1px solid #e2ecf8;
  color: var(--ink-600);
  font-size: 12px;
}
.parse-bar button.solid {
  border: 0;
  border-radius: 8px;
  padding: 8px 14px;
  background: var(--brand-500);
  color: white;
  font-size: 13px;
  font-weight: 650;
  cursor: pointer;
}
.parse-bar button.solid:disabled {
  opacity: 0.45;
  cursor: default;
}
.import-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
  padding: 12px 24px 18px;
  border-top: 1px solid rgba(226, 232, 240, 0.9);
}
.btn.ghost {
  border: 0;
  background: transparent;
  color: var(--ink-500);
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
}
.btn.outline {
  border: 1px solid var(--ink-100);
  border-radius: 10px;
  padding: 10px 16px;
  background: white;
  color: var(--ink-700);
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
}
.btn.primary {
  border: 0;
  border-radius: 10px;
  padding: 10px 18px;
  background: var(--brand-500);
  color: white;
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
}
.import-foot .btn.primary {
  margin-left: 0;
}
.choose-foot .btn.primary {
  min-width: 132px;
  padding: 12px 26px;
  border-radius: 12px;
  font-size: 15px;
  font-weight: 650;
}
.fill-stage {
  flex: 1;
  min-height: 0;
  height: 100%;
}
.fill-stage :deep(.back) {
  display: none;
}
@media (max-width: 900px) {
  .import-body {
    grid-template-columns: 1fr;
    overflow: auto;
  }
  .import-panel {
    height: auto;
    min-height: 280px;
  }
  .import-actions {
    flex-direction: column;
    align-items: stretch;
  }
  .parse-btn {
    width: 100%;
    justify-content: center;
  }
  .parse-list li {
    grid-template-columns: 16px minmax(0, 1fr) auto;
  }
  .assess-frame {
    width: min(860px, calc(100vw - 24px));
    height: min(800px, 90vh);
  }
  .assess-head {
    grid-template-columns: 1fr auto;
    gap: 10px;
  }
  .assess-stepper {
    grid-column: 1 / -1;
    order: 3;
    justify-content: flex-start;
    overflow: auto;
  }
  .assess-head,
  .import-body,
  .import-foot,
  .choose-body,
  .choose-foot {
    padding-left: 20px;
    padding-right: 20px;
  }
}
@media (max-width: 860px) {
  .choose-grid,
  .choose-grid.quartet {
    grid-template-columns: 1fr;
  }
  .pick {
    min-height: 0;
  }
}
</style>
