<script setup lang="ts">
/**
 * 智能驾驶舱三栏页：左优先名单 · 中机构/患者会话 · 右焦点快照。
 * 顶栏 chips 由 WorkspaceLayout 注入 cockpitChipHandler 回调。
 */
import { palette } from '../../shared/palette'
import { computed, inject, nextTick, onMounted, onUnmounted, ref, type Ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, apiUpload, getCurrentOrgId, getStaffId } from '../../shared/http'
import { startWavRecording, voiceMaxSeconds, type WavRecordingSession } from '../../shared/agent-voice'
import { postSse, isAbortError } from '../../shared/agent-stream'
import {
  appendProgress,
  appendSkill,
  appendThinking,
  appendTool,
  finishAllActivity,
  type ActivityItem,
} from '../../shared/agent-activity'
import AgentActivityPanel from '../../shared/AgentActivityPanel.vue'
import CockpitPatientSheet, { type CockpitSheetMode } from '../../shared/CockpitPatientSheet.vue'
import IntakeAssessmentShell from './IntakeAssessmentShell.vue'
import PatientIntakeDetailView from './PatientIntakeDetailView.vue'
import PatientDetailLayout from './PatientDetailLayout.vue'
import { getIntakeStatus } from '../../shared/intake'
import WorkspaceTaskFormDialog from './WorkspaceTaskFormDialog.vue'
import JoinCareTeamDialog from './JoinCareTeamDialog.vue'
import CreateCareTeamDrawer from './CreateCareTeamDrawer.vue'
import CreateArchiveDrawer, { type CreateArchivePreset } from './CreateArchiveDrawer.vue'
import IntakeBatchSendDialog from './IntakeBatchSendDialog.vue'
import BatchServeWorkbenchDrawer, {
  type BatchServePatient,
  type BatchServeTeamOption,
} from './BatchServeWorkbenchDrawer.vue'

/** 与 BatchServeWorkbenchDrawer 内「全部患者」选项 id 对齐 */
const BATCH_SERVE_TEAM_ALL = '__ALL__'
import { setAgentDraft } from '../../shared/agent-draft-bus'
import { pushCarePlanCompose } from '../../shared/care-plan-compose-nav'
import {
  onAgentCarePlanDraftDiscarded,
  onAgentCarePlanUpdated,
  onAgentReportDraftSettled,
  type AgentReportSettleReason,
} from '../../shared/agent-events'
import { subscribePatientCrossTab } from '../../shared/patient-cross-tab'
import {
  notifyCockpitTasksPossiblyChanged,
  onCockpitTasksPossiblyChanged,
} from '../../shared/cockpit-tasks-refresh'
import { formatAssistantPlainHtml, visibleAnswerFromRawStream } from '../../shared/agent-plain-text'
import { AGENT_LOGO, AGENT_NAME } from '../../shared/agent-brand'
import { debounce } from '../../shared/debounce'
import AgentCarePlanCard from '../../shared/AgentCarePlanCard.vue'
import AgentCapabilityPanel from './zero-team/AgentCapabilityPanel.vue'
import CapabilityGlyph from './zero-team/CapabilityGlyph.vue'
import ServiceFlowCard from './zero-team/ServiceFlowCard.vue'
import AgentWorkbench from './agent-workbench/AgentWorkbench.vue'
import { POOL_PROMPT, type WbBridge, type WbTeam } from './agent-workbench/workbench-data'
import {
  zeroTeamCapabilities,
  zeroTeamCapsLeftKeys,
  zeroTeamCapsRightKeys,
  serviceFlowStages,
  serviceFlowIndexOf,
  type ProfileDemoMode,
  type ZeroTeamCapabilityKey,
} from './zero-team/capability-catalog'
import AgentOcrReviewCard from '../../shared/AgentOcrReviewCard.vue'
import ChatExtractReviewCard from '../../shared/ChatExtractReviewCard.vue'
import { asChatExtract, chatExtractFromActions, type ChatExtractReview, type ChatExtractRow } from '../../shared/chat-extract'
import AgentReportReviewCard from '../../shared/AgentReportReviewCard.vue'
import {
  buildCarePlanChatPreview,
  carePlanStatusLine,
  type CarePlanChatPreview,
} from '../../shared/agent-care-plan'
import { callApiDoneLabel, runAgentCallApi } from '../../shared/agent-call-api'
import { looksLikeArchiveDraft, resolveStickyCapabilityHint } from '../../shared/agent-sticky'
import {
  buildConfirmBody,
  buildOcrReview,
  buildReportReview,
  formatOcrDt,
  LAB_TIME_BLOCK_MESSAGE,
  labOcrUploadBlocked,
  MED_DOSE_UNIT_FALLBACK,
  MED_FREQUENCY_FALLBACK,
  MED_USAGE_OPTIONS,
  reportStatusLine,
  type OcrReview,
  type ReportReviewPreview,
} from '../../shared/agent-ocr'

interface Summary {
  openTaskCount: number
  overdueCount: number
  urgentCount?: number
  intakeCount?: number
  watchCount?: number
  mineCount?: number
  /** 机构内尚未分配健管组的患者数 */
  unassignedPatientCount?: number
  orgPatientCount?: number
  primaryCareTeamCount?: number
  pendingCarePlanDraftCount?: number
  pendingReportDraftCount?: number
  rewardWeekPoints?: number | null
  rewardFullDayCount?: number | null
  rewardActiveTodayCount?: number | null
}

/** 左栏优先卡：与 /cockpit/priority 对齐，仅保留前端用到的字段 */
interface PriorityCard {
  peopleId: string
  displayName: string
  gender?: string | null
  age?: number | null
  diseaseLabels?: string[]
  riskLevel?: string
  planRate7d?: number | null
  topReason?: string
  taskTypes?: string[]
  taskTypeLabels?: string[]
  badges: string[]
  openTaskCount?: number
  overdueTaskCount?: number
  /** 最早一条已逾期首诊的到期时间 */
  earliestOverdueDueAt?: string | null
  maxTaskPriority?: string
  careTeamId?: string | null
  careTeamName?: string | null
}

/** 与后端 CockpitMineTeamGroupDto.UNASSIGNED_GROUP_ID 对齐 */
const UNASSIGNED_GROUP_ID = '__UNASSIGNED__'

/** 「我的患者」按健管组分组（接口 /my-patient-groups，含空组与「未分组」虚拟组） */
interface MinePatientGroup {
  careTeamId: string
  careTeamName: string
  cards: PriorityCard[]
}

function isUnassignedMineGroup(g: Pick<MinePatientGroup, 'careTeamId' | 'careTeamName'>) {
  return g.careTeamId === UNASSIGNED_GROUP_ID || g.careTeamName === '未分组患者'
}

interface FocusTask {
  id: string
  taskType: string
  taskTypeLabel: string
  summary?: string
  overdue: boolean
  dueAt?: string | null
  followupType?: string | null
}

/** 右栏焦点快照：与 /cockpit/focus/:id 对齐 */
interface Focus {
  peopleId: string
  displayName: string
  gender?: string
  age?: number | null
  birthday?: string
  careTeamId?: string | null
  careTeamName?: string | null
  needsCareTeamAssign?: boolean
  serviceStageIndex?: number | null
  serviceStageCode?: string | null
  serviceStageLabel?: string | null
  serviceStages?: Array<{
    code: string
    label: string
    status: 'done' | 'current' | 'todo' | 'broken' | string
    completedAt?: string | null
    hint?: string | null
  }>
  clientLinked?: boolean
  riskLevel?: string
  planRate7d?: number | null
  /** 现行方案饮水目标 ml；助手须与此对齐 */
  waterTargetMl?: number | null
  diseaseLabels?: string[]
  bloodPressure?: string | null
  bloodPressureAt?: string | null
  bloodPressureHigh?: boolean
  allergyText?: string | null
  medRate7d?: number | null
  medMissStreakDays?: number
  dietDays7d?: number | null
  exerciseDays7d?: number | null
  archiveCompletenessPercent?: number | null
  archiveFilledCount?: number | null
  archiveTotalCount?: number | null
  /** 首诊问卷填写完整度（与健康档案完整度分开） */
  intakeCompletenessPercent?: number | null
  intakeFilledCount?: number | null
  intakeTotalCount?: number | null
  intakeSubmitted?: boolean | null
  /** 患者已初步交卷，待健管师确认正式评估 */
  intakeAwaitingStaffConfirm?: boolean | null
  assessmentTags?: Array<{
    engineCode: string
    text: string
    tone: string
    title?: string
  }>
  openTasks: FocusTask[]
  pendingDrafts?: PendingDraft[]
  archivePath: string
  careChatPath?: string
}

interface PendingDraft {
  kind: string
  id?: string
  title: string
  summary?: string
  sheetMode?: string
  actionLabel?: string
}

interface DraftInboxItem {
  taskId: string
  taskType: string
  taskTypeLabel: string
  kind: 'CARE_PLAN' | 'REPORT'
  peopleId: string
  reportId?: string
  displayName: string
  summary?: string
  overdue: boolean
  dueAt?: string
  sheetMode: string
  actionLabel: string
}

interface Briefing {
  text: string
  actions: Array<{
    peopleId: string
    label: string
    type?: string | null
    path?: string | null
    payload?: Record<string, unknown> | null
  }>
}

interface AgentAction {
  type: string
  label: string
  path?: string
  peopleId?: string
  payload?: {
    draftContent?: string
    openCreate?: boolean
    [key: string]: unknown
  }
  /** CALL_API 执行态：busy 请求中；done 已成功，禁止再点 */
  runState?: 'busy' | 'done'
}

interface ChatMessage {
  role: 'user' | 'assistant' | 'system'
  content: string
  streamContent?: string
  /** 原始流式缓冲（含思考/回答标记） */
  rawStream?: string
  actions?: AgentAction[]
  streaming?: boolean
  at?: string
  imageUrl?: string
  imageName?: string
  ocrReview?: OcrReview
  activity?: ActivityItem[]
  elapsedMs?: number | null
  /** 后端 intent；轻量闲聊意图用于隐藏活动轨迹 */
  intent?: string
  /** 气泡主文下方的次级提示（浅灰，不抢主操作） */
  tip?: string
  /**
   * system 细分：briefing=今日机构简报区；notice=切焦点/新会话等提示（进对话流，不进简报槽）。
   */
  kind?: 'briefing' | 'notice'
  reportReview?: ReportReviewPreview
  carePlanPreview?: CarePlanChatPreview
  chatExtract?: ChatExtractReview
  /** 方案生成中：用拟人化思考流，不用技术活动灰框 */
  planGenerating?: boolean
}

/** 轻量短答：不展示活动轨迹（避免 GENERAL_CHAT 等底层码吓人） */
function isLightChatIntent(intent?: string | null) {
  return (
    !!intent &&
    (intent === 'ORG_CHAT_LIGHT' ||
      intent === 'ORG_CHAT_DECLINE' ||
      intent === 'ORG_CHAT_CAPABILITY' ||
      intent === 'ORG_CHAT_NEXT_STEP' ||
      intent === 'ORG_CHAT_TASK_TYPES' ||
      intent === 'ORG_CHAT_CREATE_CARE_TEAM' ||
      intent === 'ORG_CHAT_CARE_TEAM_EXPLAIN' ||
      intent === 'ORG_CHAT_DATA_ENTRY' ||
      intent === 'ORG_CHAT_TODAY_BOARD' ||
      intent === 'ORG_CHAT_INTAKE_OPEN' ||
      // 建档缺信息：前端会拉开表单，轨迹与进度清单只会抢视线
      intent === 'CREATE_ARCHIVE_NEED_INFO')
  )
}

/** 左栏今日优先：只保留「要做什么」相关分桶；待入组已下线（漠雪反馈） */
type TabKey = 'urgent' | 'watch' | 'mine'

type ChipKind = 'tasks' | 'overdue'

/** 需跳转方案/报告审阅页的任务类型 */
const FORM_CLOSE_TASK_TYPES = new Set(['METRIC_ALERT', 'EXERCISE_ALERT', 'FOLLOW_UP'])
const DRAFT_TASK_TYPES = new Set(['PLAN_CREATE', 'PLAN_REVIEW', 'REPORT_REVIEW'])

const MED_FREQUENCY_CODES = new Set(MED_FREQUENCY_FALLBACK.map((o) => o.value))
const MED_DOSE_UNIT_CODES = new Set(MED_DOSE_UNIT_FALLBACK.map((o) => o.value))
const MED_USAGE_CODES = new Set(MED_USAGE_OPTIONS.map((o) => o.value))

const knownMedCodes = {
  usage: MED_USAGE_CODES,
  frequency: MED_FREQUENCY_CODES,
  doseUnit: MED_DOSE_UNIT_CODES,
}

const router = useRouter()
const route = useRoute()
/** 顶栏「待办/超期」点击 → 切左栏 Tab */
const chipHandler = inject<Ref<((kind: ChipKind) => void) | null> | null>('cockpitChipHandler', null)

interface AgentCapabilityItem {
  code: string
  label: string
  enabled?: boolean
}

const loading = ref(false)
const capabilities = ref<AgentCapabilityItem[]>([])
const summary = ref<Summary>({
  openTaskCount: 0,
  overdueCount: 0,
  urgentCount: 0,
  intakeCount: 0,
  watchCount: 0,
  mineCount: 0,
  orgPatientCount: 0,
  primaryCareTeamCount: 0,
})
const tab = ref<TabKey>('urgent')
const cards = ref<PriorityCard[]>([])
const searchKeyword = ref('')
const minePatientGroups = ref<MinePatientGroup[]>([])
/** 未按关键字筛选的完整名单，供引导工作台判断进度 */
const fullMinePatientGroups = ref<MinePatientGroup[]>([])
let mineGroupsFiltered = false
watch(minePatientGroups, (groups) => {
  if (!mineGroupsFiltered) fullMinePatientGroups.value = groups
})
/** 扁平患者卡（姓名提示等）；由 minePatientGroups 派生 */
const searchResults = computed(() => minePatientGroups.value.flatMap((g) => g.cards))
/** 主责组内患者（不含公共池 / 未分组） */
const mineAssignedGroups = computed(() =>
  minePatientGroups.value.filter((g) => !isUnassignedMineGroup(g)),
)
const mineAssignedCount = computed(() =>
  mineAssignedGroups.value.reduce((n, g) => n + (g.cards?.length ?? 0), 0),
)
/** Tab 角标：只计我组内患者，公共池单独用横幅提示 */
const mineTabCountTitle = computed(() => {
  const total = mineAssignedCount.value
  if (!total) return '仅统计主责健管组内患者，不含公共池'
  return `主责组内 ${total} 人（不含公共池）`
})
const unassignedMineGroup = computed(() =>
  minePatientGroups.value.find((g) => isUnassignedMineGroup(g)),
)
const unassignedMineCount = computed(() => unassignedMineGroup.value?.cards.length ?? 0)
/** 引导文案用：左栏未拉到时回落摘要字段 */
const unassignedGuideCount = computed(
  () => unassignedMineCount.value || summary.value.unassignedPatientCount || 0,
)
const searchLoading = ref(false)
const searchTried = ref(false)
const focusPeopleId = ref<string | null>(null)
/** 当前会话患者（机构会话为空）；驾驶舱无独立 Pinia，以此为全局焦点态 */
const currentPatient = computed(() => focusPeopleId.value)
const focus = ref<Focus | null>(null)
const focusLoading = ref(false)
/** 刚分配成功的覆盖：接口慢半拍时名单/焦点仍可能短暂显示未分组 */
const recentTeamAssignByPeople = ref<
  Map<string, { careTeamId: string; careTeamName: string | null; at: number }>
>(new Map())
const RECENT_ASSIGN_TTL_MS = 60_000

const messages = ref<ChatMessage[]>([])
const input = ref('')
const composerInputRef = ref<{ focus: () => void } | null>(null)
const sending = ref(false)
const uploading = ref(false)
/** 进行中的对话 SSE；切换患者 / 清除焦点时 abort，避免「发送中」卡住 */
let chatAbort: AbortController | null = null

function abortActiveChat(reason = 'focus-switch') {
  flushStreamUi()
  if (chatAbort) {
    try {
      chatAbort.abort(reason)
    } catch {
      /* ignore */
    }
    chatAbort = null
  }
  sending.value = false
  uploading.value = false
}
const reportFileRef = ref<HTMLInputElement | null>(null)
const imageDropActive = ref(false)
const imagePreviewUrl = ref<string | null>(null)

function openImagePreview(url?: string | null) {
  if (!url) return
  imagePreviewUrl.value = url
}

function closeImagePreview() {
  imagePreviewUrl.value = null
}
const sheetOpen = ref(false)
const sheetMode = ref<CockpitSheetMode>('archive')
const sheetPeopleId = ref('')
/** 右侧焦点 → 患者详情抽屉 */
const patientDetailOpen = ref(false)
/** 健康数据抽屉打开时的子页（如 trends） */
const sheetObservationsSub = ref<string | undefined>(undefined)
/** 首诊抽屉：关联随访 / 待补用途 */
const sheetIntakeFollowupId = ref<string | null>(null)
const sheetIntakePurpose = ref<string | null>(null)
/** 首诊抽屉打开时优先落到的模块，如体测 */
const sheetIntakeStartModule = ref<string | null>(null)
/** 与工作台「处理」同款的任务填单弹窗 */
const formTaskId = ref<string | null>(null)
const joinPeopleId = ref<string | null>(null)
const joinCurrentCareTeamId = ref<string | null>(null)
const createCareTeamOpen = ref(false)
/** Agent NAVIGATE create-care-team 时预填组名 */
const createCareTeamPresetName = ref<string | null>(null)
watch(createCareTeamOpen, (open) => {
  if (!open) createCareTeamPresetName.value = null
})
const createArchiveOpen = ref(false)
const createArchivePreset = ref<CreateArchivePreset | null>(null)
const createArchiveDefaultTeamId = ref<string | null>(null)
const createArchiveDefaultTeamName = ref<string | null>(null)
watch(createArchiveOpen, (open) => {
  if (!open) {
    createArchivePreset.value = null
    createArchiveDefaultTeamId.value = null
    createArchiveDefaultTeamName.value = null
  }
})

function openCreateArchiveDrawer(  preset?: CreateArchivePreset | null,
  careTeam?: { id: string; name?: string | null } | null,
) {
  createArchivePreset.value = preset && Object.keys(preset).length ? { ...preset } : null
  createArchiveDefaultTeamId.value = careTeam?.id || null
  createArchiveDefaultTeamName.value = careTeam?.name?.trim() || null
  createArchiveOpen.value = true
}

/** 建档预填姓名黑名单：历史脏数据/流程词不得灌进姓名框 */
const ARCHIVE_NAME_NOISE = new Set([
  '患者',
  '客户',
  '建档',
  '新建',
  '录入',
  '登记',
  '姓名',
  '本人',
  '手机',
  '电话',
  '出生',
  '日期',
  '待补充',
  '未填写',
  '分组',
  '未分组',
  '待分组',
  '建组',
  '健管组',
  '分配',
  '批量',
  '确认',
  '创建',
  '表单',
])

function sanitizeArchivePresetName(raw?: string | null): string | null {
  const name = String(raw || '').trim()
  if (!name) return null
  if (ARCHIVE_NAME_NOISE.has(name) || name.includes('分组') || name.includes('健管')) return null
  return name
}

function archivePresetFromPayload(payload?: Record<string, unknown> | null): CreateArchivePreset | null {
  if (!payload || typeof payload !== 'object') return null
  const out: CreateArchivePreset = {}
  const name = sanitizeArchivePresetName(
    typeof payload.name === 'string' ? payload.name : null,
  )
  if (name) out.name = name
  if (typeof payload.gender === 'string' && payload.gender.trim()) out.gender = payload.gender.trim()
  if (typeof payload.birthday === 'string' && payload.birthday.trim()) {
    out.birthday = payload.birthday.trim().slice(0, 10)
  }
  if (typeof payload.mobile === 'string' && payload.mobile.trim()) out.mobile = payload.mobile.trim()
  const rawHeight = payload.heightCm
  const heightCm =
    typeof rawHeight === 'number'
      ? rawHeight
      : typeof rawHeight === 'string'
        ? Number(rawHeight.trim())
        : NaN
  if (Number.isFinite(heightCm) && heightCm >= 100 && heightCm <= 230) {
    out.heightCm = Math.round(heightCm)
  }
  return Object.keys(out).length ? out : null
}
const joinPeopleName = ref<string | null>(null)
const pendingCompleteAction = ref<AgentAction | null>(null)
const pendingCompletePeopleId = ref<string | null>(null)
/** 无焦点患者时用机构会话；选中患者后切换到患者会话（互不覆盖） */
const orgSessionId = ref<string | null>(null)
const patientSessionId = ref<string | null>(null)
const sessionStatus = ref<string>('ACTIVE')
const historyOpen = ref(false)
const historyLoading = ref(false)
const historyBusy = ref(false)
const historyRows = ref<SessionSummaryRow[]>([])
const chatBodyRef = ref<HTMLElement | null>(null)
const chatEndRef = ref<HTMLElement | null>(null)
/** 同一患者 5 分钟内不重复自动追问 */
const lastAutoAskAt = ref<Record<string, number>>({})
let scrollRaf = 0
/** 流式 token / 活动事件：合并到下一帧再刷 DOM，并节流滚底，避免一卡一卡 */
let streamPaintRaf = 0
let streamScrollAt = 0
const STREAM_SCROLL_MIN_MS = 160

function scheduleStreamUi(paint?: () => void, opts?: { forceScroll?: boolean }) {
  if (streamPaintRaf) cancelAnimationFrame(streamPaintRaf)
  streamPaintRaf = requestAnimationFrame(() => {
    streamPaintRaf = 0
    paint?.()
    const now = typeof performance !== 'undefined' ? performance.now() : Date.now()
    if (opts?.forceScroll || now - streamScrollAt >= STREAM_SCROLL_MIN_MS) {
      streamScrollAt = now
      void scrollToBottom()
    }
  })
}

function flushStreamUi() {
  if (streamPaintRaf) {
    cancelAnimationFrame(streamPaintRaf)
    streamPaintRaf = 0
  }
}

interface SessionSummaryRow {
  sessionId: string
  title: string
  peopleId?: string
  status: string
  preview?: string
  messageCount: number
  gmtCreated?: string
  gmtModified?: string
}

const sessionId = computed(() =>
  focusPeopleId.value ? patientSessionId.value : orgSessionId.value,
)

/** 切换患者时内存缓存，避免异步恢复未完成 / 流式回调串台导致历史被清空 */
type SessionCache = {
  sessionId: string | null
  status: string
  messages: ChatMessage[]
}
const ORG_SESSION_CACHE_KEY = 'healix.cockpit.orgSessionCache'
const PATIENT_SESSION_CACHE_PREFIX = 'healix.cockpit.patientSessionCache:'
const patientSessionCache = new Map<string, SessionCache>()
/** 机构级会话缓存：选患者前写入，清除焦点时优先恢复（兼 sessionStorage，抗 HMR/刷新） */
let orgSessionCache: SessionCache | null = null
let focusSwitchSeq = 0

function snapshotMessages(): ChatMessage[] {
  return messages.value.map((m) => ({ ...m, activity: m.activity?.slice(), actions: m.actions?.slice() }))
}

function cloneCacheMessages(list: ChatMessage[]): ChatMessage[] {
  return list.map((m) => ({ ...m, activity: m.activity?.slice(), actions: m.actions?.slice() }))
}

/** 简报除外；助手字数优先——避免「仅用户多条」的服务端历史盖掉本地完整回复 */
function countThreadMessages(list: ChatMessage[]) {
  return list.filter((m) => !isBriefingLike(m)).length
}

function assistantContentChars(list: ChatMessage[]) {
  let n = 0
  for (const m of list) {
    if (m.role !== 'assistant') continue
    if (isBriefingLike(m)) continue
    n += (m.content || m.streamContent || '').trim().length
  }
  return n
}

/** a 是否不差于 b（助手内容优先，其次条数） */
function isSessionAtLeastAsRich(a: ChatMessage[], b: ChatMessage[]) {
  const aAssist = assistantContentChars(a)
  const bAssist = assistantContentChars(b)
  if (aAssist !== bAssist) return aAssist > bAssist
  return countThreadMessages(a) >= countThreadMessages(b)
}

function readOrgCacheFromStorage(): SessionCache | null {
  try {
    const raw = sessionStorage.getItem(ORG_SESSION_CACHE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw) as SessionCache
    if (!parsed || !Array.isArray(parsed.messages)) return null
    return parsed
  } catch {
    return null
  }
}

function writeOrgCacheToStorage(cache: SessionCache | null) {
  try {
    if (!cache) {
      sessionStorage.removeItem(ORG_SESSION_CACHE_KEY)
      return
    }
    sessionStorage.setItem(
      ORG_SESSION_CACHE_KEY,
      JSON.stringify({
        sessionId: cache.sessionId,
        status: cache.status,
        messages: cache.messages.map((m) => ({
          role: m.role,
          content: m.content || m.streamContent || '',
          at: m.at,
          actions: m.actions,
          elapsedMs: m.elapsedMs,
        })),
      }),
    )
  } catch {
    /* ignore quota / private mode */
  }
}

function ensureOrgSessionCache(): SessionCache | null {
  if (orgSessionCache && countThreadMessages(orgSessionCache.messages) > 0) {
    orgSessionCache.messages = dropOrphanUserTurns(orgSessionCache.messages)
    return orgSessionCache
  }
  const stored = readOrgCacheFromStorage()
  if (stored && countThreadMessages(stored.messages) > 0) {
    stored.messages = dropOrphanUserTurns(stored.messages)
    orgSessionCache = stored
    writeOrgCacheToStorage(stored)
    return orgSessionCache
  }
  return orgSessionCache
}

function patientSessionStorageKey(peopleId: string) {
  return `${PATIENT_SESSION_CACHE_PREFIX}${peopleId}`
}

function readPatientCacheFromStorage(peopleId: string): SessionCache | null {
  try {
    const raw = sessionStorage.getItem(patientSessionStorageKey(peopleId))
    if (!raw) return null
    const parsed = JSON.parse(raw) as SessionCache
    if (!parsed || !Array.isArray(parsed.messages)) return null
    return parsed
  } catch {
    return null
  }
}

function writePatientCacheToStorage(peopleId: string, cache: SessionCache | null) {
  try {
    const key = patientSessionStorageKey(peopleId)
    if (!cache) {
      sessionStorage.removeItem(key)
      return
    }
    sessionStorage.setItem(
      key,
      JSON.stringify({
        sessionId: cache.sessionId,
        status: cache.status,
        messages: cache.messages.map((m) => ({
          role: m.role,
          content: m.content || m.streamContent || '',
          at: m.at,
          actions: m.actions,
          elapsedMs: m.elapsedMs,
          kind: m.kind,
          intent: m.intent,
        })),
      }),
    )
  } catch {
    /* ignore quota / private mode */
  }
}

function ensurePatientSessionCache(peopleId: string): SessionCache | null {
  const mem = patientSessionCache.get(peopleId)
  if (mem && countThreadMessages(mem.messages) > 0) return mem
  const stored = readPatientCacheFromStorage(peopleId)
  if (stored && countThreadMessages(stored.messages) > 0) {
    patientSessionCache.set(peopleId, stored)
    return stored
  }
  return mem || null
}

function cachePatientSession(peopleId: string | null | undefined) {
  if (!peopleId) return
  const next: SessionCache = {
    sessionId: patientSessionId.value,
    status: sessionStatus.value,
    messages: snapshotMessages(),
  }
  // 离开驾驶舱（制定页）时组件会销毁，须写入 sessionStorage，返回才能秒开原会话
  if (countThreadMessages(next.messages) === 0) {
    const prev = ensurePatientSessionCache(peopleId)
    if (prev && countThreadMessages(prev.messages) > 0) {
      if (next.sessionId) prev.sessionId = next.sessionId
      patientSessionCache.set(peopleId, prev)
      writePatientCacheToStorage(peopleId, prev)
      return
    }
  }
  patientSessionCache.set(peopleId, next)
  writePatientCacheToStorage(peopleId, next)
}

function cacheOrgSession() {
  const next: SessionCache = {
    sessionId: orgSessionId.value,
    status: sessionStatus.value,
    messages: snapshotMessages(),
  }
  const prev = ensureOrgSessionCache()
  // 切患者瞬间若当前气泡已被 abort 掏空，不要用空快照覆盖更完整的机构缓存
  if (prev && !isSessionAtLeastAsRich(next.messages, prev.messages)) {
    if (next.sessionId) prev.sessionId = next.sessionId
    writeOrgCacheToStorage(prev)
    return
  }
  orgSessionCache = next
  writeOrgCacheToStorage(orgSessionCache)
}

/** 缓存当前可见会话（机构或患者） */
function cacheActiveSession() {
  if (focusPeopleId.value) cachePatientSession(focusPeopleId.value)
  else cacheOrgSession()
}

function applyPatientSessionCache(peopleId: string): boolean {
  const cached = ensurePatientSessionCache(peopleId)
  if (!cached) return false
  patientSessionId.value = cached.sessionId
  sessionStatus.value = cached.status || 'ACTIVE'
  messages.value = cloneCacheMessages(cached.messages)
  return true
}

function applyOrgSessionCache(): boolean {
  const cache = ensureOrgSessionCache()
  if (!cache) return false
  orgSessionId.value = cache.sessionId
  sessionStatus.value = cache.status || 'ACTIVE'
  messages.value = cloneCacheMessages(cache.messages)
  return true
}

/**
 * 机构会话流式在切走后完成/中断时，把助手气泡写回 orgSessionCache。
 * assistantRow 可能已不在当前 messages 里。
 */
function mergeAssistantIntoOrgCache(assistantRow: ChatMessage) {
  const text = (assistantRow.content || assistantRow.streamContent || '').trim()
  if (!text) return
  assistantRow.content = text
  assistantRow.streamContent = ''
  assistantRow.streaming = false
  const cache = ensureOrgSessionCache()
  if (!cache) {
    orgSessionCache = {
      sessionId: orgSessionId.value,
      status: sessionStatus.value || 'ACTIVE',
      messages: [cloneCacheMessages([assistantRow])[0]],
    }
    writeOrgCacheToStorage(orgSessionCache)
    return
  }
  const idx = cache.messages.indexOf(assistantRow)
  if (idx >= 0) {
    cache.messages[idx] = { ...assistantRow, activity: assistantRow.activity?.slice(), actions: assistantRow.actions?.slice() }
  } else {
    // 缓存里是 snapshot 拷贝，按「末尾空助手 / 同内容」对齐
    let replaced = false
    for (let i = cache.messages.length - 1; i >= 0; i--) {
      const m = cache.messages[i]
      if (m.role !== 'assistant') continue
      const existing = (m.content || m.streamContent || '').trim()
      if (!existing || m.streaming) {
        cache.messages[i] = {
          ...assistantRow,
          activity: assistantRow.activity?.slice(),
          actions: assistantRow.actions?.slice(),
        }
        replaced = true
        break
      }
      break
    }
    if (!replaced) {
      cache.messages.push({
        ...assistantRow,
        activity: assistantRow.activity?.slice(),
        actions: assistantRow.actions?.slice(),
      })
    }
  }
  writeOrgCacheToStorage(cache)
}

/** 回机构时只同步 sessionId，不替换本地消息 */
async function syncOrgSessionMeta(seq: number) {
  try {
    const res = await api<{ data: SessionBundlePayload }>('/api/b/v1/agent/sessions/current')
    if (seq !== focusSwitchSeq || focusPeopleId.value) return
    const sid = res.data?.sessionId || null
    if (!sid) return
    orgSessionId.value = sid
    sessionStatus.value = res.data?.status || sessionStatus.value
    if (orgSessionCache) {
      orgSessionCache.sessionId = sid
      orgSessionCache.status = sessionStatus.value
      writeOrgCacheToStorage(orgSessionCache)
    }
  } catch {
    /* 本地缓存已足够展示 */
  }
}

const isArchivedSession = computed(
  () => (sessionStatus.value || '').toUpperCase() === 'CLOSED',
)

/** 建档抽屉打开时，输入框提示勿再走对话建档双通道 */
const createArchiveDrawerRef = ref<{
  submitAssignFromParent?: () => void
  skipAssignFromParent?: () => void
} | null>(null)
const createArchivePhase = ref<'form' | 'assign'>('form')
watch(createArchiveOpen, (open) => {
  if (!open) createArchivePhase.value = 'form'
})

const inputLooksLikeArchive = computed(() => looksLikeArchiveDraft(input.value))

const composerPlaceholder = computed(() => {
  if (createArchiveOpen.value) {
    if (createArchivePhase.value === 'assign') {
      return '右侧正在分配健管组…可点「确认分配」或「暂不分配，稍后处理」'
    }
    return '右侧表单录入中…填完后点「确认创建」'
  }
  if (isArchivedSession.value) return '历史会话只读'
  if (intakeDocked.value) return '贴面诊/聊天记录，或补充诉求、指标等信息，发送后由智能体判断如何处理'
  if (inputLooksLikeArchive.value) {
    return '可粘贴建档信息发送，由智能体识别建档或提取…'
  }
  // 新手第一步未完成：引导问建组，避免暗示可直接建档
  if (needsPrimaryTeam.value) {
    return '问我关于建组的问题，或点击「立即创建健管组」开始...'
  }
  return '输入患者信息，或说「帮我建档」...'
})

const composerSendHint = computed(() => {
  if (recording.value) return `正在录音 ${recordSeconds.value}s · 再点麦克风结束`
  if (recognizing.value) return '正在识别语音…'
  if (intakeDocked.value) {
    return 'Enter 发送 · 可写入问卷的内容会先整理成核对清单'
  }
  return 'Enter 发送 · 智能体自行判断建档、整理录入或其它操作'
})

const recording = ref(false)
const recognizing = ref(false)
const recordSeconds = ref(0)
let wavSession: WavRecordingSession | null = null
let recordTicker: number | null = null
let recordAutoStop: number | null = null

function clearRecordTimers() {
  if (recordTicker != null) {
    window.clearInterval(recordTicker)
    recordTicker = null
  }
  if (recordAutoStop != null) {
    window.clearTimeout(recordAutoStop)
    recordAutoStop = null
  }
}

function cancelVoiceCapture() {
  clearRecordTimers()
  wavSession?.cancel()
  wavSession = null
  recording.value = false
  recordSeconds.value = 0
}

function voiceStartError(e: unknown) {
  if (e instanceof DOMException) {
    if (e.name === 'NotAllowedError' || e.name === 'PermissionDeniedError') return '请允许使用麦克风后再试'
    if (e.name === 'NotFoundError' || e.name === 'DevicesNotFoundError') return '没有找到可用麦克风'
    if (e.name === 'NotReadableError' || e.name === 'TrackStartError') return '麦克风被占用，请关闭其他录音后再试'
  }
  return e instanceof Error && e.message ? e.message : '无法开始录音'
}

async function toggleVoiceInput() {
  if (recognizing.value || sending.value || uploading.value || isArchivedSession.value) return
  if (recording.value) {
    await finishVoiceInput()
    return
  }
  try {
    wavSession = await startWavRecording()
    recording.value = true
    recordSeconds.value = 0
    recordTicker = window.setInterval(() => {
      recordSeconds.value += 1
    }, 1000)
    recordAutoStop = window.setTimeout(() => {
      void finishVoiceInput()
    }, voiceMaxSeconds() * 1000)
  } catch (e) {
    cancelVoiceCapture()
    ElMessage.error(voiceStartError(e))
  }
}

async function finishVoiceInput() {
  if (!wavSession || recognizing.value) return
  const session = wavSession
  wavSession = null
  clearRecordTimers()
  recording.value = false
  recognizing.value = true
  try {
    const blob = await session.stop()
    const file = new File([blob], 'speech.wav', { type: 'audio/wav' })
    const res = await apiUpload<{ data: { text?: string; durationMs?: number } }>('/api/b/v1/agent/asr', file)
    const text = (res.data?.text || '').trim()
    if (!text) {
      ElMessage.warning('没有识别到有效语音，请再说一遍')
      return
    }
    const current = input.value.trim()
    input.value = current ? `${current} ${text}` : text
    await nextTick()
    composerInputRef.value?.focus()
  } catch (e) {
    session.cancel()
    ElMessage.error(e instanceof Error ? e.message : '语音识别失败')
  } finally {
    recognizing.value = false
    recordSeconds.value = 0
  }
}

/** 尚未有主责健管组：建档入口应锁定，只引导先建组 */
const needsPrimaryTeam = computed(() => (summary.value.primaryCareTeamCount ?? 0) <= 0)

/** 本会话已成功建档（含尚在「分配健管组」步）；未分组孤儿列表不能冒充第二步完成 */
const onboardingArchiveDone = ref(false)

/** 组内已有患者（不含未分组池） */
const onboardingHasAssignedPatient = computed(() => {
  if (needsPrimaryTeam.value) return false
  const inTeam = minePatientGroups.value.some(
    (g) => !isUnassignedMineGroup(g) && (g.cards?.length ?? 0) > 0,
  )
  if (inTeam) return true
  if (focusPeopleId.value && focus.value?.careTeamId) return true
  return false
})

/**
 * 第二步「录入第一位患者」：
 * 已建档 / 已入组 / 点选了患者 / 名下有未分组患者 → 均算完成。
 * 完成后会退出新手起步，回到「我的患者」名单（可搜索未分组）。
 */
const onboardingHasMyPatient = computed(() => {
  if (needsPrimaryTeam.value) return false
  if (onboardingArchiveDone.value) return true
  if (onboardingHasAssignedPatient.value) return true
  if (focusPeopleId.value) return true
  if (unassignedMineCount.value > 0) return true
  return false
})

/**
 * 左栏首屏数据是否就绪。summary 默认 primaryCareTeamCount=0，未加载完前会误判「新手起步」闪一下。
 */
const leftRailReady = ref(false)

/**
 * 零组冷启宽幅引导：尚未创建任何健管组时，隐藏左右窄栏，改用居中三层引导画布。
 * zeroTeamGuideBypass：进入首次引导工作台，建组、认领后仍停留，开始管理患者时切到正式驾驶舱。
 */
const zeroTeamGuideBypass = ref(false)
/** 引导中直接聚焦了患者：本次不再回到欢迎页 */
const zeroTeamGuideSkipped = ref(false)
const showZeroTeamGuide = computed(
  () =>
    leftRailReady.value &&
    needsPrimaryTeam.value &&
    !zeroTeamGuideBypass.value &&
    !zeroTeamGuideSkipped.value,
)
/** 首次进入的引导工作台 */
const showAgentWorkbench = computed(() => leftRailReady.value && zeroTeamGuideBypass.value)
const agentWorkbenchRef = ref<InstanceType<typeof AgentWorkbench> | null>(null)
const workbenchChatOpen = ref(false)

function workbenchOnboardingKey() {
  return `healix.cockpit.onboarding:${getCurrentOrgId() || '_'}:${getStaffId() || '_'}`
}

function setWorkbenchOnboarding(on: boolean) {
  zeroTeamGuideBypass.value = on
  try {
    if (on) localStorage.setItem(workbenchOnboardingKey(), '1')
    else localStorage.removeItem(workbenchOnboardingKey())
  } catch {
    /* ignore quota / private mode */
  }
}

function hasWorkbenchOnboarding() {
  try {
    return localStorage.getItem(workbenchOnboardingKey()) === '1'
  } catch {
    return false
  }
}

/**
 * 左栏「新手起步」清单已由零组宽幅引导替代。
 * 建组成功后一律走正式三栏（今日优先 / 对话 / 焦点），不再用左栏步骤清单卡住。
 * 保留计算属性供既有引用（简报隐藏、empty starters 等）兼容，恒为 false。
 */
const isColdStart = computed(() => false)

/**
 * 零组冷启 · 智能体能力胶囊（1~6 服务闭环，左右分列）。
 * 目录与演示数据集中在 zero-team/capability-catalog.ts。
 */
const activeZeroTeamCapKey = ref<ZeroTeamCapabilityKey | null>(null)
const activeZeroTeamCap = computed(
  () => zeroTeamCapabilities.find((c) => c.key === activeZeroTeamCapKey.value) ?? null,
)
const seenZeroTeamCaps = ref<ZeroTeamCapabilityKey[]>([])
const ztCapPlay = ref(false)
const ztCapPlayKey = ref(0)

function selectZeroTeamCap(key: ZeroTeamCapabilityKey) {
  const firstVisit = !seenZeroTeamCaps.value.includes(key)
  activeZeroTeamCapKey.value = key
  ztCapPlay.value = firstVisit
  if (firstVisit) {
    seenZeroTeamCaps.value = [...seenZeroTeamCaps.value, key]
    ztCapPlayKey.value += 1
  }
}

/** 服务流程阶段与能力胶囊共用 activeZeroTeamCapKey，画像演示再按 tab 区分 05/06。 */
const ztProfileMode = ref<ProfileDemoMode>('summary')
const activeServiceFlowIndex = computed(() =>
  serviceFlowIndexOf(activeZeroTeamCapKey.value, ztProfileMode.value),
)

/** 首次进入时按 01→06 串联播放一轮，用户手动操作后停止。 */
const ztFlowAuto = ref(false)
let ztFlowTimer: number | null = null

function clearZtFlowTimer() {
  if (ztFlowTimer != null) {
    window.clearTimeout(ztFlowTimer)
    ztFlowTimer = null
  }
}

function stopZtFlowAuto() {
  ztFlowAuto.value = false
  clearZtFlowTimer()
}

function showServiceFlowStage(index: number, forcePlay = false) {
  const stage = serviceFlowStages[index]
  if (!stage) return
  const sameCap = activeZeroTeamCapKey.value === stage.cap
  const modeChanged = !!stage.profileMode && stage.profileMode !== ztProfileMode.value
  if (stage.profileMode) ztProfileMode.value = stage.profileMode
  if (!sameCap) selectZeroTeamCap(stage.cap)
  if (forcePlay || (sameCap && modeChanged)) {
    ztCapPlay.value = true
    ztCapPlayKey.value += 1
  }
}

function selectServiceFlowStage(index: number) {
  stopZtFlowAuto()
  showServiceFlowStage(index)
}

function onZtDemoDone() {
  if (!ztFlowAuto.value) return
  const next = activeServiceFlowIndex.value + 1
  if (next >= serviceFlowStages.length) {
    stopZtFlowAuto()
    return
  }
  clearZtFlowTimer()
  ztFlowTimer = window.setTimeout(() => {
    ztFlowTimer = null
    if (ztFlowAuto.value) showServiceFlowStage(next, true)
  }, 1500)
}

onUnmounted(clearZtFlowTimer)

function replayZeroTeamCapDemo() {
  if (!activeZeroTeamCapKey.value) return
  stopZtFlowAuto()
  ztCapPlay.value = true
  ztCapPlayKey.value += 1
}

function toggleZeroTeamCap(key: string, event?: Event) {
  const capKey = key as ZeroTeamCapabilityKey
  stopZtFlowAuto()
  if (activeZeroTeamCapKey.value !== capKey) {
    if (capKey === 'portrait') ztProfileMode.value = 'summary'
    selectZeroTeamCap(capKey)
  }
  // 避免按钮获焦时浏览器 scrollIntoView 带动整页跳动
  const target = event?.currentTarget
  if (target instanceof HTMLElement) {
    requestAnimationFrame(() => target.blur())
  }
}

watch(
  showZeroTeamGuide,
  (on) => {
    if (!on) {
      stopZtFlowAuto()
      return
    }
    if (!activeZeroTeamCapKey.value) {
      ztFlowAuto.value = !window.matchMedia('(prefers-reduced-motion: reduce)').matches
      selectZeroTeamCap('archive')
    }
  },
  { immediate: true },
)

/** 右侧分工：AI 执行者 / 健管师专业者 */
const zeroTeamAgentDuties = [
  '智能提醒与任务执行',
  '患者资料整理与分析',
  '沟通话术推荐',
  '健康评估辅助',
  '管理方案生成与优化',
  '随访跟踪与异常提醒',
]

const zeroTeamProDuties = [
  '专业评估与判断',
  '制定个性化管理方案',
  '审核 AI 建议与方案',
  '情感陪伴与激励',
  '提供专业指导与情绪支持',
  '建立长期信任关系',
]

const zeroTeamDraft = ref('')
const zeroTeamTalkInputRef = ref<HTMLInputElement | null>(null)
/** 跳过冷启引导进入智能体工作台；可选把输入框文案带入并发送 */
async function enterAgentWorkbenchFromGuide(opts?: { sendDraft?: boolean }) {
  const draft = zeroTeamDraft.value.trim()
  workbenchChatOpen.value = false
  searchKeyword.value = ''
  tab.value = 'mine'
  zeroTeamGuideBypass.value = true
  await nextTick()
  if (!draft) return
  zeroTeamDraft.value = ''
  if (opts?.sendDraft) agentWorkbenchRef.value?.send(draft)
  else agentWorkbenchRef.value?.fill(draft)
}

function trySendZeroTeamDraft() {
  zeroTeamTalkInputRef.value?.blur()
  if (!zeroTeamDraft.value.trim()) {
    void enterAgentWorkbenchFromGuide()
    return
  }
  void enterAgentWorkbenchFromGuide({ sendDraft: true })
}

/** 建档抽屉挂在工作台中栏，先进入工作台再打开 */
async function createFirstClientFromGuide() {
  await enterAgentWorkbenchFromGuide()
  openCreateArchiveDrawer(null)
}

const zeroTeamTalkPreviews = [
  { key: 'htn-plan', label: '高血压管理方案怎么定', body: '如何为高血压患者制定健康管理方案？' },
  { key: 'intake-summary', label: '首诊评估怎么做', body: '如何为患者做首诊评估？' },
  { key: 'capabilities', label: '系统能做什么', body: '帮我了解系统能做什么' },
] as const

function previewZeroTeamTalkExample(key: (typeof zeroTeamTalkPreviews)[number]['key']) {
  const item = zeroTeamTalkPreviews.find((p) => p.key === key)
  if (!item) return
  zeroTeamDraft.value = item.body
  void enterAgentWorkbenchFromGuide({ sendDraft: true })
}

const zeroTeamCapsLeft = computed(() =>
  zeroTeamCapsLeftKeys
    .map((key) => zeroTeamCapabilities.find((c) => c.key === key))
    .filter((c): c is (typeof zeroTeamCapabilities)[number] => !!c),
)
const zeroTeamCapsRight = computed(() =>
  zeroTeamCapsRightKeys
    .map((key) => zeroTeamCapabilities.find((c) => c.key === key))
    .filter((c): c is (typeof zeroTeamCapabilities)[number] => !!c),
)

/** 冷启主视觉（public，柔边 PNG + CSS mask，保持 16:10） */
const ZERO_TEAM_HERO_SRC = '/images/hero-copilot.png?v=ribbon-restore-1'

/**
 * 零数据新手：无主责组且机构内无患者。
 * 用于隐藏机构级能力芯，避免空态点开无意义入口。
 */
const isNewbie = computed(
  () =>
    leftRailReady.value &&
    needsPrimaryTeam.value &&
    (summary.value.orgPatientCount || 0) <= 0,
)

/** 走出新手起步后：先刷新立即处理名单，再按是否有活决定默认 Tab */
watch(isColdStart, (cold, wasCold) => {
  if (!leftRailReady.value || !wasCold || cold) return
  void (async () => {
    await searchPatients()
    const qTabRaw = typeof route.query.tab === 'string' ? route.query.tab : ''
    const qTab = qTabRaw === 'intake' ? 'urgent' : qTabRaw
    if (qTab === 'urgent' || qTab === 'watch' || qTab === 'mine') return
    tab.value = 'urgent'
    await loadPriority()
    applyDefaultCockpitTab()
  })()
})

/** 零组 → 已建组：切入正式三栏后刷新名单与默认 Tab */
watch(needsPrimaryTeam, (need, wasNeed) => {
  if (!leftRailReady.value || !wasNeed || need) return
  void (async () => {
    await searchPatients()
    const qTabRaw = typeof route.query.tab === 'string' ? route.query.tab : ''
    const qTab = qTabRaw === 'intake' ? 'urgent' : qTabRaw
    if (qTab === 'urgent' || qTab === 'watch' || qTab === 'mine') return
    tab.value = 'mine'
    await loadPriority()
    applyDefaultCockpitTab()
  })()
})

const contextHint = computed(() => {
  if (focus.value) return focus.value.displayName
  if (needsPrimaryTeam.value) return '请先创建健管组'
  if (isColdStart.value) return '建档或点下方卡片'
  return '点左侧名单开始'
})

/** 右栏无焦点时的副标题：0 患者勿再催「点左侧名单」 */
const focusEmptyHint = computed(() => {
  if (needsPrimaryTeam.value) return '暂无选中患者。请先创建健管组。'
  if (isColdStart.value) return '暂无选中患者。请先建档或选择患者。'
  return '点左侧名单或下方快捷开始'
})

const onboardingSteps = computed(() => {
  const hasTeam = !needsPrimaryTeam.value
  const hasPatient = onboardingHasMyPatient.value
  const canIntake = onboardingHasAssignedPatient.value
  const needAssignFirst = hasPatient && !canIntake
  return [
    {
      key: 'team' as const,
      title: hasTeam ? '专属健管组' : '创建您的专属健管组',
      desc: hasTeam ? ' 已创建专属组' : '用于客户分组，并可邀请团队共同协管',
      status: hasTeam ? ('done' as const) : ('active' as const),
      cta: hasTeam ? null : '先创建我的健管组',
    },
    {
      key: 'archive' as const,
      title: '录入第一位患者',
      desc: !hasTeam
        ? '请先完成上一步'
        : hasPatient
          ? ' 已录入患者'
          : '可打开表单或直接对话建档',
      status: !hasTeam
        ? ('locked' as const)
        : hasPatient
          ? ('done' as const)
          : ('active' as const),
      cta: !hasTeam || hasPatient ? null : '去建第一个档',
    },
    {
      key: 'intake' as const,
      title: '完成首诊评估',
      desc: canIntake
        ? '切入患者后，在右侧打开首诊评估'
        : needAssignFirst
          ? '请先为患者分配健管组，再做首诊评估'
          : '建档入组后再推进',
      // 有患者但未分组：高亮第三步并引导分组，勿继续锁死显得「第二步还没完」
      status: canIntake || needAssignFirst ? ('active' as const) : ('locked' as const),
      cta: canIntake ? '去做首诊' : needAssignFirst ? '去分配健管组' : null,
    },
  ]
})

/** 已建组的冷启动：拉「我的患者」，避免第二步状态滞后 */
watch(
  () => [isColdStart.value, needsPrimaryTeam.value] as const,
  ([cold, needTeam]) => {
    if (cold && !needTeam) void searchPatients()
  },
  { immediate: true },
)

type EmptyStarter = {
  label: string
  text: string
  capability?: string
  locked?: boolean
  lockHint?: string
  /** 本地动作：打开待分组处理台 / 右侧今日待办 */
  action?: 'open-unassigned' | 'show-today'
}

/** 空会话可点示例：最多 2 条；冷启动由左侧清单承接，这里不重复 */
const emptyStarters = computed((): EmptyStarter[] => {
  if (focusPeopleId.value || isColdStart.value) return []
  if (unassignedGuideCount.value > 0) {
    return [
      {
        label: '看今日待办',
        text: '',
        action: 'show-today',
      },
      {
        label: '怎么批量分配？',
        text: '有一批患者还没分组，怎么批量分配到健管组？请用大白话说明操作路径。',
        capability: 'GENERAL_CHAT',
      },
    ]
  }
  return [
    {
      label: '新建患者档案',
      text: '帮我建档',
      capability: 'CREATE_ARCHIVE',
    },
    {
      label: '今日该做什么？',
      text: '请根据今日优先名单，给出我现在可推进的工作建议',
      capability: 'GENERAL_CHAT',
    },
  ]
})

function runEmptyStarter(s: EmptyStarter) {
  if (s.locked) {
    ElMessage.warning(s.lockHint || '请先在左侧创建您的专属健管组')
    return
  }
  if (s.action === 'open-unassigned') {
    openUnassignedInbox()
    return
  }
  if (s.action === 'show-today') {
    openTodayBoard()
    return
  }
  void sendMessage(s.text, false, s.capability || null)
}

function daypartHello() {
  const h = new Date().getHours()
  if (h < 11) return '早上好'
  if (h < 13) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
}

/** 已入组、仍挂着首诊待办的人数（未分组不计入，避免和「等待分组」重复） */
const intakeReadyCount = computed(() =>
  minePatientGroups.value
    .filter((g) => !isUnassignedMineGroup(g))
    .reduce(
      (n, g) => n + g.cards.filter((c) => (c.badges || []).includes('ONBOARDING')).length,
      0,
    ),
)

/** 已入组且首诊已逾期；逾期越久越靠前，供简报点名 */
const overdueIntakeCards = computed(() => {
  const list: PriorityCard[] = []
  for (const g of minePatientGroups.value) {
    if (isUnassignedMineGroup(g)) continue
    for (const c of g.cards) {
      if (overdueIntakeHeadline(c)) list.push(c)
    }
  }
  list.sort((a, b) => overdueIntakeDayCount(b) - overdueIntakeDayCount(a))
  return list
})

function overduePatientPhrase(cards: PriorityCard[]) {
  const name = (cards[0]?.displayName || '患者').trim() || '患者'
  // 简报用「等」覆盖同情况的人，和点名后的办理卡区分
  return `【${name}】等患者`
}

/** 日常登录简报占位：逾期待办 + 公共池认领优先。 */
function standbyWelcomeText() {
  if (needsPrimaryTeam.value) return ''
  const n = unassignedGuideCount.value
  const overdueTasks = summary.value.overdueCount || 0
  const overdueIntake = overdueIntakeCards.value
  const intake = intakeReadyCount.value
  if (n <= 0 && intake <= 0 && overdueTasks <= 0 && overdueIntake.length === 0) return ''
  const hello = daypartHello()
  if (overdueTasks > 0 && n > 0) {
    return `${hello}。您有 ${overdueTasks} 项逾期待办，另有 ${n} 位公共患者待认领，需要先处理吗？`
  }
  if (overdueTasks > 0) {
    return `${hello}。您有 ${overdueTasks} 项逾期待办，需要先处理吗？`
  }
  if (n > 0 && overdueIntake.length > 0) {
    return `${hello}。今天有 ${n} 位公共患者待认领；另外提醒您，${overduePatientPhrase(overdueIntake)}的首诊评估已逾期，建议优先处理。`
  }
  if (overdueIntake.length > 0) {
    return `${hello}。提醒您，${overduePatientPhrase(overdueIntake)}的首诊评估已逾期，建议优先处理。`
  }
  if (n > 0 && intake > 0) {
    return `${hello}。今天有 ${n} 位公共患者待认领，另外还有 ${intake} 位已入组患者需要首诊评估。`
  }
  if (n > 0) {
    return `${hello}。目前有 ${n} 位公共患者待认领，您可以先把他们分到自己的健管组。`
  }
  return `${hello}。今天有 ${intake} 位已入组患者需要首诊评估。点左侧名字就能开始。`
}

const emptyStartersLead = computed(() => '试试')

/** 与后端 fillServiceStages 对齐的本地兜底路径 */
const SERVICE_FLOW_FALLBACK = [
  { code: 'ARCHIVE', label: '建档' },
  { code: 'TEAM_ASSIGN', label: '分组' },
  { code: 'INTAKE', label: '首诊评估' },
  { code: 'CARE_PLAN', label: '制定方案' },
  { code: 'FOLLOWUP', label: '日常跟进' },
  { code: 'PERIODIC_REPORT', label: '定期报告' },
  { code: 'STAGE_SUMMARY', label: '阶段总结' },
  { code: 'ENDED', label: '结束' },
] as const

/** 顶栏服务环节：优先用 focus API；后端未带字段时本地兜底，保证有患者就看得见 */
const serviceFlowSteps = computed(() => {
  const f = focus.value
  if (!f) return []
  if (f.serviceStages?.length) return f.serviceStages
  const needTeam = !f.careTeamId
  const hasOnboarding = (f.openTasks || []).some(
    (t) =>
      (t.taskType || '').toUpperCase() === 'FOLLOW_UP' &&
      String(t.followupType || '').toUpperCase() === 'ONBOARDING',
  )
  const hasPlanDraft = (f.pendingDrafts || []).some((d) => d.kind === 'CARE_PLAN')
  const hasPlanTask = (f.openTasks || []).some((t) =>
    ['PLAN_CREATE', 'PLAN_REVIEW'].includes((t.taskType || '').toUpperCase()),
  )
  // 0 建档(已完成) → 1 分组 → 2 首诊评估 → 3 制定方案 → …
  let current = 1
  if (!needTeam) {
    current = hasOnboarding || (!hasPlanDraft && !hasPlanTask) ? 2 : 3
  }
  return SERVICE_FLOW_FALLBACK.map((s, i) => ({
    code: s.code,
    label: s.label,
    status: i < current ? 'done' : i === current ? 'current' : 'todo',
    completedAt: null as string | null,
    hint: null as string | null,
  }))
})

const serviceFlowLabel = computed(() => {
  const base =
    focus.value?.serviceStageLabel ||
    serviceFlowSteps.value.find((s) => s.status === 'current')?.label ||
    ''
  if (base && isIntakeAwaitingStaffConfirm(focus.value)) {
    return base.includes('待确认') ? base : `${base}（待确认）`
  }
  return base
})

const currentServiceStage = computed(() =>
  (focus.value?.serviceStageCode || serviceFlowSteps.value.find((s) => s.status === 'current')?.code || '')
    .toUpperCase(),
)

function formatServiceStageTime(iso?: string | null) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) {
    const s = String(iso).replace('T', ' ')
    return s.length >= 16 ? s.slice(0, 16) : s
  }
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function serviceStageStatusLabel(status?: string) {
  switch (String(status || '').toLowerCase()) {
    case 'done':
      return '已完成'
    case 'current':
      return '进行中'
    case 'broken':
      return '已回退'
    case 'todo':
      return '未开始'
    default:
      return status || '—'
  }
}

function onServiceStageClick(step: {
  label: string
  status: string
  completedAt?: string | null
  hint?: string | null
}) {
  const statusBit = serviceStageStatusLabel(step.status)
  const timeBit = step.completedAt
    ? `最近完成 ${formatServiceStageTime(step.completedAt)}`
    : step.status === 'todo'
      ? '尚未完成该环节'
      : '暂无完成时间记录'
  const hintBit = step.hint ? ` · ${step.hint}` : ''
  ElMessage({
    type: step.status === 'broken' ? 'warning' : 'info',
    duration: 4200,
    showClose: true,
    message: `「${step.label}」· ${statusBit} · ${timeBit}${hintBit}`,
  })
}

type QuickActionItem = {
  key: string
  label: string
  run: () => void
  primary?: boolean
  /** 九宫格短标签；缺省截取 label */
  shortLabel?: string
  icon?: 'followup' | 'med' | 'obs' | 'intake' | 'archive' | 'plan' | 'report' | 'assess' | 'assign'
}

const needsCareTeamAssign = computed(
  () =>
    !!focus.value &&
    (focus.value.needsCareTeamAssign === true ||
      (!!focusPeopleId.value && !focus.value.careTeamId && focus.value.needsCareTeamAssign !== false)),
)

/** 右侧快捷办理：按当前 SOP 环节动态排序，始终保留通用入口 */
const stageQuickActions = computed((): QuickActionItem[] => {
  if (!focus.value) return []
  const stage = currentServiceStage.value
  const all: Record<string, QuickActionItem> = {
    // 分组主 CTA 交给中间 AI「立即分配健管组」，右侧降为次要入口避免双按钮打架
    assign: {
      key: 'assign',
      label: '去分组',
      shortLabel: '分组',
      icon: 'assign',
      run: () => openAssignCareTeam(),
      primary: false,
    },
    intake: {
      key: 'intake',
      label: '开始首诊',
      shortLabel: '首诊',
      icon: 'intake',
      run: () => goIntakeQuick(),
      primary: true,
    },
    intakeConfirm: {
      key: 'intakeConfirm',
      label: '确认并提交评估',
      shortLabel: '确认',
      icon: 'intake',
      run: () => void openIntakeSheet(focusPeopleId.value || undefined),
      primary: true,
    },
    intakeDetail: {
      key: 'intakeDetail',
      label: '查看首诊问卷',
      shortLabel: '问卷',
      icon: 'intake',
      run: () => void openIntakeDetail(),
    },
    archive: {
      key: 'archive',
      label: '查看档案',
      shortLabel: '档案',
      icon: 'archive',
      run: () => goArchive(),
    },
    observations: {
      key: 'observations',
      label: '录入数据',
      shortLabel: '录入',
      icon: 'obs',
      run: () => goObservations(),
    },
    followups: {
      key: 'followups',
      label: '创建随访',
      shortLabel: '随访',
      icon: 'followup',
      run: () => goFollowups(),
      primary: true,
    },
    carePlan: {
      key: 'carePlan',
      label: '编辑方案',
      shortLabel: '方案',
      icon: 'plan',
      run: () => goCarePlan(),
      primary: true,
    },
    reports: {
      key: 'reports',
      label: '查看报告',
      shortLabel: '报告',
      icon: 'report',
      run: () => goReports(),
      primary: true,
    },
    medications: {
      key: 'medications',
      label: '用药管理',
      shortLabel: '用药',
      icon: 'med',
      run: () => goMedications(),
    },
    assessments: {
      key: 'assessments',
      label: '疾病评估',
      shortLabel: '评估',
      icon: 'assess',
      run: () => goAssessments(),
    },
  }
  const hasSubmittedIntake = focus.value?.intakeSubmitted === true
  const awaitingConfirm = isIntakeAwaitingStaffConfirm(focus.value)
  let order: string[]
  switch (stage) {
    case 'TEAM_ASSIGN':
      // 已入组但焦点阶段短暂滞后：按首诊办理，绝不再露出「去分组」
      order = needsCareTeamAssign.value
        ? ['archive', 'observations', 'assign']
        : ['intake', 'observations', 'archive']
      break
    case 'ARCHIVE':
      order = needsCareTeamAssign.value
        ? ['archive', 'observations', 'assign']
        : ['archive', 'intake', 'observations']
      break
    case 'INTAKE':
      if (awaitingConfirm) {
        order = ['intakeConfirm', 'intakeDetail', 'observations', 'archive']
        break
      }
      // 工作台待办里已有首诊时，不再在快捷办理重复放「开始首诊」
      order = hasOpenIntakeTodo.value
        ? ['observations', 'archive', 'assessments']
        : ['intake', 'observations', 'archive', 'assessments']
      if (hasSubmittedIntake) {
        const i = order.indexOf('archive')
        order.splice(i >= 0 ? i : order.length, 0, 'intakeDetail')
      }
      break
    case 'CARE_PLAN':
      if (awaitingConfirm) {
        order = ['intakeConfirm', 'intakeDetail', 'archive', 'assessments']
        break
      }
      order = hasSubmittedIntake
        ? ['carePlan', 'intakeDetail', 'archive', 'assessments', 'observations']
        : ['carePlan', 'archive', 'assessments', 'observations']
      break
    case 'PERIODIC_REPORT':
    case 'STAGE_SUMMARY':
      order = hasSubmittedIntake
        ? ['reports', 'intakeDetail', 'archive', 'followups', 'carePlan']
        : ['reports', 'archive', 'followups', 'carePlan']
      break
    case 'ENDED':
      order = hasSubmittedIntake
        ? ['archive', 'intakeDetail', 'reports', 'carePlan']
        : ['archive', 'reports', 'carePlan']
      break
    case 'FOLLOWUP':
    default:
      order = hasSubmittedIntake
        ? ['followups', 'medications', 'observations', 'intakeDetail', 'archive', 'carePlan', 'reports']
        : ['followups', 'medications', 'observations', 'archive', 'carePlan', 'reports']
      break
  }
  return order
    .map((k) => {
      const item = all[k]
      if (!item) return null
      if (k === 'observations' && stage === 'INTAKE' && hasOpenIntakeTodo.value) {
        return { ...item, label: '录入体检数据', shortLabel: '体检' }
      }
      if (k === 'followups' && stage === 'FOLLOWUP') {
        return { ...item, label: '立即创建首次随访', shortLabel: '随访' }
      }
      return item
    })
    .filter((item): item is QuickActionItem => !!item)
})

/** 快捷办理里没有问卷入口时，在指标说明中补上 */
const showIntakeFactLink = computed(
  () => !!focus.value?.intakeSubmitted && !stageQuickActions.value.some((qa) => qa.key === 'intakeDetail'),
)

function quickActionIconPath(icon?: QuickActionItem['icon']): string {
  switch (icon) {
    case 'followup':
      return 'M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z'
    case 'med':
      return 'M9 3h6v4H9zM10 7h4v14h-4zM7 11h10'
    case 'obs':
      return 'M12 20V10M18 20V4M6 20v-4'
    case 'intake':
      return 'M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M16 13H8M16 17H8M10 9H8'
    case 'archive':
      return 'M3 7a2 2 0 0 1 2-2h5l2 2h7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z'
    case 'plan':
      return 'M9 5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-2M9 5a2 2 0 0 0 2 2h2a2 2 0 0 0 2-2M9 5a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2M9 12h6M9 16h6'
    case 'report':
      return 'M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M8 13h8M8 17h5'
    case 'assess':
      return 'M22 12h-4l-3 9L9 3l-3 9H2'
    case 'assign':
      return 'M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM23 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75'
    default:
      return 'M12 5v14M5 12h14'
  }
}

const hasOpenIntakeTodo = computed(() =>
  (focus.value?.openTasks || []).some(
    (t) =>
      (t.taskType || '').toUpperCase() === 'FOLLOW_UP' &&
      String(t.followupType || '').toUpperCase() === 'ONBOARDING',
  ),
)

/** 底部胶囊跟当前服务环节走：当前步高亮，还没到的步骤收淡 */
function chipStageTone(code: string): 'now' | 'later' | '' {
  if (!focus.value || !currentPatient.value) return ''
  const stage = currentServiceStage.value
  const awaitingConfirm = isIntakeAwaitingStaffConfirm(focus.value)
  if (awaitingConfirm || stage === 'INTAKE' || hasOpenIntakeTodo.value) {
    if (code === 'INTAKE_ASSESS' || code === 'COMPLETE_TODOS') return 'now'
    if (code === 'CARE_PLAN' || code === 'REPORT_SUMMARY') return 'later'
    return ''
  }
  if (stage === 'CARE_PLAN') {
    if (code === 'CARE_PLAN') return 'now'
    if (code === 'REPORT_SUMMARY') return 'later'
    return ''
  }
  if (stage === 'PERIODIC_REPORT' || stage === 'STAGE_SUMMARY') {
    if (code === 'REPORT_SUMMARY') return 'now'
    return ''
  }
  if (stage === 'ARCHIVE' || stage === 'TEAM_ASSIGN') {
    if (code === 'CREATE_ARCHIVE') return 'now'
    if (code === 'CARE_PLAN' || code === 'REPORT_SUMMARY' || code === 'INTAKE_ASSESS') return 'later'
    return ''
  }
  return ''
}

/** 立即处理副文案：给可执行数字，不写「占比」玄学 */
const leftUrgentSub = computed(() => {
  const overdue = summary.value.overdueCount || 0
  const urgent = summary.value.urgentCount || 0
  if (overdue > 0) return `逾期待办 ${overdue}`
  if (urgent > 0) return `待办 ${urgent}`
  return '按紧急度排序'
})

/** 从今日任务带入的任务，在右栏置顶并标出 */
const handoffTaskId = ref<string | null>(null)
const todoTasks = computed(() => {
  const list = focus.value?.openTasks || []
  const id = handoffTaskId.value
  const hit = id ? list.find((t) => t.id === id) : undefined
  return hit ? [hit, ...list.filter((t) => t !== hit)] : list
})
const pendingDrafts = computed(() => focus.value?.pendingDrafts || [])
interface FocusTodoItem {
  key: string
  kind: 'draft' | 'task'
  title: string
  meta: string
  overdue: boolean
  cta: string
  tip: string
  run: () => void
  handoff?: boolean
}

/** 右栏待办：待确认草稿与工作台任务合并成一个列表 */
const focusTodoItems = computed((): FocusTodoItem[] => {
  const drafts = pendingDrafts.value.map((d, i): FocusTodoItem => ({
    key: `d-${d.kind}-${d.id || d.title}-${i}`,
    kind: 'draft',
    title: draftTitleLine(d),
    meta: draftMetaLine(d),
    overdue: false,
    cta: shortDraftCta(
      d.kind === 'CARE_PLAN' && isPreliminaryPlanContext(focus.value) ? '审阅' : d.actionLabel,
    ),
    tip: `${d.title}${d.summary ? ' · ' + d.summary : ''}`,
    run: () => openPendingDraft(d),
  }))
  const tasks = todoTasks.value.map((t): FocusTodoItem => ({
    key: `t-${t.id}`,
    kind: 'task',
    title: todoTaskTitle(t),
    meta: !t.overdue && isDraftTask(t) ? `${todoTaskMeta(t)} · 草稿` : todoTaskMeta(t),
    overdue: !!t.overdue,
    cta: '办理',
    tip: `${t.taskTypeLabel} · ${t.summary || '待处理'}${t.overdue ? ' · 超期' : ''}`,
    run: () => openTodoTask(t),
  }))
  if (handoffTaskId.value && tasks[0]?.key === `t-${handoffTaskId.value}`) {
    tasks[0].handoff = true
    return [tasks[0], ...drafts, ...tasks.slice(1)]
  }
  return [...drafts, ...tasks]
})

const FOCUS_TODO_LIMIT = 4
const focusTodosExpanded = ref(false)
/** 折叠时两类各露 2 条，不足的名额由另一类补上 */
const visibleFocusTodos = computed(() => {
  const all = focusTodoItems.value
  if (focusTodosExpanded.value || all.length <= FOCUS_TODO_LIMIT) return all
  if (all[0]?.handoff) {
    const rest = all.slice(1)
    const drafts = rest.filter((x) => x.kind === 'draft')
    const tasks = rest.filter((x) => x.kind === 'task')
    const room = FOCUS_TODO_LIMIT - 1
    const take = Math.min(drafts.length, Math.max(1, room - tasks.length))
    return [all[0], ...drafts.slice(0, take), ...tasks.slice(0, room - take)]
  }
  const draftN = pendingDrafts.value.length
  const taskN = all.length - draftN
  const takeDraft = Math.min(draftN, Math.max(2, FOCUS_TODO_LIMIT - taskN))
  return [
    ...all.slice(0, takeDraft),
    ...all.slice(draftN, draftN + FOCUS_TODO_LIMIT - takeDraft),
  ]
})

const allergyExpanded = ref(false)
const allergyOverflow = ref(false)
const allergyTextRef = ref<HTMLElement | null>(null)
const focusAllergy = computed(() => {
  const t = (focus.value?.allergyText || '').trim()
  return ['无已知过敏', '没有过敏', '未询问', '未采集'].includes(t) ? '' : t
})
let allergyObserver: ResizeObserver | null = null
watch(allergyTextRef, (el) => {
  allergyObserver?.disconnect()
  allergyObserver = null
  allergyOverflow.value = false
  if (!el) return
  allergyObserver = new ResizeObserver(() => {
    if (!allergyExpanded.value) allergyOverflow.value = el.scrollWidth > el.clientWidth + 1
  })
  allergyObserver.observe(el)
})
watch(focusAllergy, async () => {
  await nextTick()
  const el = allergyTextRef.value
  if (el && !allergyExpanded.value) allergyOverflow.value = el.scrollWidth > el.clientWidth + 1
})
onUnmounted(() => allergyObserver?.disconnect())

watch(
  () => focus.value?.peopleId,
  () => {
    focusTodosExpanded.value = false
    allergyExpanded.value = false
  },
)
const planRatePendingFirst = computed(() => {
  if (focus.value?.planRate7d != null) return false
  const stage = currentServiceStage.value
  return ['FOLLOWUP', 'PERIODIC_REPORT', 'STAGE_SUMMARY', 'ENDED'].includes(stage)
})

const planRateLabel = computed(() => {
  const r = focus.value?.planRate7d
  if (r != null) return rateText(r)
  return '未开始'
})
/** 右栏「近 7 天」：服药 57% · 饮食 5/7 · 运动 2/7 */
const executionText = computed(() => {
  const f = focus.value
  if (!f) return ''
  const parts: string[] = []
  if (f.medRate7d != null) {
    let med = `服药 ${Math.round(f.medRate7d * 100)}%`
    if ((f.medMissStreakDays ?? 0) >= 2) med += `（连续 ${f.medMissStreakDays} 天未完成）`
    parts.push(med)
  }
  if (f.dietDays7d != null) parts.push(`饮食 ${f.dietDays7d}/7`)
  if (f.exerciseDays7d != null) parts.push(`运动 ${f.exerciseDays7d}/7`)
  return parts.join(' · ')
})

/** 今天 08:12 / 昨天 21:40 / 10-12 09:00 */
function shortWhen(iso?: string | null) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  const today = new Date()
  const startOf = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime()
  const diff = Math.round((startOf(d) - startOf(today)) / 86400000)
  if (diff === 0) return `今天 ${hm}`
  if (diff === -1) return `昨天 ${hm}`
  if (diff === 1) return `明天 ${hm}`
  if (diff > 1 && diff <= 6) return `${diff} 天后`
  return `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${hm}`
}

/** 入组首诊随访待办（勿用 summary 含「首诊」误伤制定方案任务） */
function isOnboardingTodo(t: {
  taskType?: string | null
  taskTypeLabel?: string | null
  summary?: string | null
  followupType?: string | null
}) {
  const typeCode = (t.taskType || '').toUpperCase()
  if (DRAFT_TASK_TYPES.has(typeCode)) return false
  if (typeCode === 'FOLLOW_UP') {
    return (
      String(t.followupType || '').toUpperCase() === 'ONBOARDING' ||
      /首诊/.test(t.taskTypeLabel || '') ||
      /首诊/.test(t.summary || '')
    )
  }
  return /首诊|ONBOARDING/i.test(t.taskTypeLabel || '')
}

/** 工作台待办标题：按任务类型展示，避免 PLAN_CREATE summary「首诊已完成…」被收成首诊评估 */
function todoTaskTitle(t: {
  taskType?: string | null
  taskTypeLabel?: string | null
  summary?: string | null
  followupType?: string | null
}) {
  if (isOnboardingTodo(t)) return '首诊评估'
  // PLAN_CREATE 在患者交卷待确认时会挂 patientIntakeReview，勿显示成「管理方案」
  if (isIntakeReviewLabel(t.taskTypeLabel || t.summary)) return '待确认评估'
  const typeCode = (t.taskType || '').toUpperCase()
  if (typeCode === 'PLAN_CREATE') return '管理方案'
  if (typeCode === 'PLAN_REVIEW') return '审阅方案'
  return (t.taskTypeLabel || '').trim() || '待办'
}

function todoTaskMeta(t: {
  taskType?: string | null
  taskTypeLabel?: string | null
  summary?: string | null
  overdue?: boolean
  dueAt?: string | null
  followupType?: string | null
}) {
  if (t.overdue) return '已超期'
  const due = shortWhen(t.dueAt)
  const type = (t.taskTypeLabel || '').trim()
  const summary = (t.summary || '').trim()
  const typeCode = (t.taskType || '').toUpperCase()
  if (isOnboardingTodo(t) || DRAFT_TASK_TYPES.has(typeCode)) {
    if (due.includes('天后')) {
      const n = due.replace(/\s*天后$/, '').trim()
      return n ? `剩余 ${n} 天` : due
    }
    if (due) return due
    return '待处理'
  }
  const parts: string[] = []
  if (summary && summary !== type && !summary.startsWith(type)) {
    parts.push(summary)
  } else if (summary && summary !== type) {
    const stripped = summary.replace(new RegExp(`^${type}[·.\\s]*`), '').trim()
    if (stripped) parts.push(stripped)
  }
  if (due) parts.push(due.includes('天后') ? `剩余 ${due.replace(/\s*天后$/, '').trim()} 天` : due)
  return parts.join(' · ') || '待处理'
}
const focusAge = computed(() => ageFromBirthday(focus.value?.birthday))
const archivePercent = computed(() => focus.value?.archiveCompletenessPercent ?? null)
const archivePercentLabel = computed(() =>
  archivePercent.value != null ? `${archivePercent.value}%` : '—',
)
const archiveHint = computed(() => {
  const f = focus.value
  if (!f || f.archiveFilledCount == null || f.archiveTotalCount == null) return '健康档案字段'
  return `健康档案已填 ${f.archiveFilledCount}/${f.archiveTotalCount}`
})

function isIntakeReviewLabel(text?: string | null) {
  const t = (text || '').trim()
  if (!t) return false
  return (
    t.includes('待确认') ||
    t === '待复核（新问卷）' ||
    t === '待确认（患者已交卷）'
  )
}

function isIntakeAwaitingStaffConfirm(f?: Focus | null) {
  if (!f) return false
  if (f.intakeAwaitingStaffConfirm) return true
  return (f.openTasks || []).some((t) =>
    isIntakeReviewLabel(t.taskTypeLabel || t.summary),
  )
}

/** 待确认评估未办结前，禁止跳进生成/出具方案 */
function blockCarePlanUntilIntakeConfirmed(peopleId?: string | null): boolean {
  const f = focus.value
  const same =
    !peopleId || !f?.peopleId || peopleId === f.peopleId || peopleId === focusPeopleId.value
  if (!same || !isIntakeAwaitingStaffConfirm(f)) return false
  ElMessage.warning('请先确认患者交卷并正式提交评估，再生成方案')
  void openIntakeSheet(peopleId || focusPeopleId.value || undefined)
  return true
}

/** 首诊阶段是否已走完（与顶栏 SOP 打勾对齐）；患者初步交卷不算办结 */
function isIntakeStageDone(f: Focus) {
  if (isIntakeAwaitingStaffConfirm(f)) return false
  if (f.intakeSubmitted) return true
  const stages = f.serviceStages || []
  const intake = stages.find((s) => (s.code || '').toUpperCase() === 'INTAKE')
  if (intake && (intake.status || '').toLowerCase() === 'done') return true
  const intakeIdx = stages.findIndex((s) => (s.code || '').toUpperCase() === 'INTAKE')
  return intakeIdx >= 0 && f.serviceStageIndex != null && f.serviceStageIndex > intakeIdx
}

/**
 * 首诊评估完成度：阶段已结束 → 显示 100%（与 SOP 一致）；
 * 问卷实填不足时用小字说明「快速版已完成，深度档案待补充」。
 */
const intakeCompleteness = computed(() => {
  const f = focus.value
  if (!f) return { tone: '', label: '—', bar: 0, hint: '首诊评估问卷', note: '' }
  const pct = f.intakeCompletenessPercent
  const filled = f.intakeFilledCount
  const total = f.intakeTotalCount
  const awaitingConfirm = isIntakeAwaitingStaffConfirm(f)
  const stageDone = isIntakeStageDone(f)
  if (stageDone) {
    const thin = pct != null && pct < 100
    return {
      tone: 'good',
      label: '100%',
      bar: 100,
      hint:
        filled != null && total != null
          ? `首诊问卷已填 ${filled}/${total} · 已办结`
          : '首诊评估已办结',
      note: thin ? '首诊快速版已完成，深度档案待补充' : '',
    }
  }
  if (pct == null || total == null || total <= 0) {
    return {
      tone: awaitingConfirm ? 'fair' : '',
      label: awaitingConfirm ? '待确认' : '—',
      bar: awaitingConfirm ? Math.max(pct || 0, 1) : 0,
      hint: awaitingConfirm ? '患者已交卷，待健管师确认' : '暂无首诊问卷进度',
      note: '',
    }
  }
  const tone = awaitingConfirm ? 'fair' : pct >= 80 ? 'good' : pct >= 50 ? 'fair' : 'poor'
  const hint =
    filled != null
      ? `首诊问卷已填 ${filled}/${total}${
          awaitingConfirm ? ' · 待确认' : f.intakeSubmitted ? ' · 已提交' : ' · 草稿'
        }`
      : awaitingConfirm
        ? '患者已交卷，待健管师确认'
        : '首诊评估问卷填写完整度'
  return {
    tone,
    label: awaitingConfirm ? `${pct}%` : `${pct}%`,
    bar: pct,
    hint,
    note: awaitingConfirm ? '请与患者核对后确认并提交评估' : '',
  }
})
const assessmentTags = computed(() => focus.value?.assessmentTags || [])

/** 首条真「今日简报」进固定区；切焦点等 system notice 进对话流。 */
function isBriefingLike(m: {
  role?: string
  content?: string
  actions?: AgentAction[]
  kind?: string
  streaming?: boolean
}): boolean {
  if (m.kind === 'briefing') return true
  if (m.kind === 'notice') return false
  if ((m.role || '').toLowerCase() !== 'system') return false
  const c = (m.content || '').trim()
  // 切焦点 / 新会话提示绝不能进「今日机构简报」槽
  if (/^已切换焦点/.test(c) || /^已开启新会话/.test(c) || /^已刷新会话/.test(c)) return false
  if ((m.actions || []).some((a) => a && a.type === 'REFRESH')) return true
  if (m.streaming && !c) return true
  if (/今日简报/.test(c)) return true
  return false
}

/** 多次刷新简报曾重复落库；恢复时只保留最新一条简报 */
function collapseDuplicateBriefings<T extends { role?: string; content?: string; actions?: AgentAction[] }>(
  msgs: T[],
): T[] {
  const briefings = msgs.filter(isBriefingLike)
  if (briefings.length <= 1) return msgs
  const others = msgs.filter((m) => !isBriefingLike(m))
  return [briefings[briefings.length - 1]!, ...others]
}

function isOverdueIntakeGuideText(content?: string | null) {
  return typeof content === 'string' && /首诊评估已逾期|首诊评估任务已经逾期/.test(content)
}

/**
 * 历史 bug：逾期引导被当成 receipt 落库（无按钮的灰色系统行），每次点患者再追加一条。
 * 恢复会话时按患者名折叠，优先保留带操作按钮的那条。
 */
function collapseDuplicateOverdueIntakeGuides<
  T extends { role?: string; content?: string; actions?: AgentAction[] },
>(msgs: T[]): T[] {
  const indices: number[] = []
  for (let i = 0; i < msgs.length; i++) {
    if (isOverdueIntakeGuideText(msgs[i]?.content)) indices.push(i)
  }
  if (indices.length <= 1) return msgs

  // 按【姓名】分组；无姓名的归入同一兜底桶
  const groups = new Map<string, number[]>()
  for (const i of indices) {
    const text = msgs[i]?.content || ''
    const m = text.match(/【([^】]+)】/)
    const key = m?.[1]?.trim() || '_'
    const list = groups.get(key) || []
    list.push(i)
    groups.set(key, list)
  }

  const drop = new Set<number>()
  for (const idxs of groups.values()) {
    if (idxs.length <= 1) continue
    let keep = idxs[idxs.length - 1]!
    for (let k = idxs.length - 1; k >= 0; k--) {
      const row = msgs[idxs[k]!]
      if (
        (row?.actions || []).some(
          (a) => a.path === 'COPY_INTAKE_LINK' || a.path === 'intake',
        )
      ) {
        keep = idxs[k]!
        break
      }
    }
    for (const i of idxs) {
      if (i !== keep) drop.add(i)
    }
  }
  if (drop.size === 0) return msgs
  return msgs.filter((_, i) => !drop.has(i))
}

/**
 * 丢掉「有提问无回答」的半截轮次（历史 abort 残留 / 仅 USER 落库）。
 * 保留简报与带正文的助手消息。
 */
function dropOrphanUserTurns(msgs: ChatMessage[]): ChatMessage[] {
  const out: ChatMessage[] = []
  for (let i = 0; i < msgs.length; i++) {
    const m = msgs[i]!
    if (m.role !== 'user') {
      out.push(m)
      continue
    }
    const next = msgs[i + 1]
    const nextHasReply =
      next &&
      next.role === 'assistant' &&
      !!(next.content || next.streamContent || '').trim()
    if (nextHasReply) {
      out.push(m)
      continue
    }
    // 紧跟空助手：一并跳过
    if (next && next.role === 'assistant') {
      i += 1
    }
  }
  return out
}

const briefingMsg = computed(() => {
  const m = messages.value[0]
  if (m && isBriefingLike(m)) return m
  return null
})

const ZERO_TEAM_WELCOME =
  '您好！我是您的专属 AI 健管助理。请先点击左侧的 [先创建我的健管组] 按钮，只需 10 秒即可完成初始化。'

/** 零数据首次欢迎：不算正式对话，避免挤掉「新手常见问题」引导卡 */
function isZeroTeamWelcome(m: ChatMessage) {
  return (
    m.role === 'assistant' &&
    (m.intent === 'ORG_ONBOARDING_WELCOME' ||
      (m.content || '').includes('专属 AI 健管助理'))
  )
}

/** 用户或助手（非简报/非首次欢迎）任一发言后，引导卡必须消失 */
const hasConversationTurns = computed(() =>
  messages.value.some(
    (m) =>
      m.role === 'user' ||
      (m.role === 'assistant' &&
        !isBriefingLike(m) &&
        !isZeroTeamWelcome(m) &&
        !!(m.content || m.streamContent || m.activity?.length)),
  ),
)

/**
 * 未建组且尚未正式对话：静态欢迎气泡立刻可见（不依赖简报/会话异步回填）。
 * 与 messages 里可能存在的同文案去重，避免刷新后叠两条。
 */
const showStaticNewbieWelcome = computed(
  () =>
    needsPrimaryTeam.value &&
    !focusPeopleId.value &&
    !hasConversationTurns.value &&
    !sending.value,
)

const threadMessages = computed(() => {
  let list = briefingMsg.value ? messages.value.slice(1) : messages.value
  // 静态欢迎已展示时，滤掉 messages 里的同款，避免双气泡
  if (showStaticNewbieWelcome.value) {
    list = list.filter((m) => !isZeroTeamWelcome(m))
  }
  return list
})

/** 只要已开始聊天，立刻收起「不知道聊什么」，把空间留给对话流 */
const showEmptyStarters = computed(
  () =>
    !focusPeopleId.value &&
    !sending.value &&
    emptyStarters.value.length > 0 &&
    !hasConversationTurns.value,
)

/** 无选中患者：收起右栏，加宽中间对话；今日待办 / 待确认收件箱打开时仍展开 */
const focusPanelCollapsed = computed(
  () =>
    !focusPeopleId.value &&
    !todayBoardOpen.value &&
    draftInbox.value.length === 0,
)

/** 笔记本小屏（< xl/1280）：右栏改为滑出浮层，不挤占中间对话 */
const COCKPIT_XL_MIN = 1280
const isCompactCockpit = ref(
  typeof window !== 'undefined'
    ? window.matchMedia(`(max-width: ${COCKPIT_XL_MIN - 1}px)`).matches
    : false,
)
const rightAssistOpen = ref(false)
let cockpitViewportMq: MediaQueryList | null = null

function syncCompactCockpit(e?: MediaQueryList | MediaQueryListEvent) {
  const compact =
    (e ?? cockpitViewportMq)?.matches ??
    window.matchMedia(`(max-width: ${COCKPIT_XL_MIN - 1}px)`).matches
  isCompactCockpit.value = compact
  if (!compact) rightAssistOpen.value = false
}

const showRightAssistFab = computed(
  () => isCompactCockpit.value && !showZeroTeamGuide.value && !rightAssistOpen.value,
)

const showRightPanel = computed(() => {
  if (isCompactCockpit.value) return rightAssistOpen.value
  return !focusPanelCollapsed.value
})

function openRightAssist() {
  rightAssistOpen.value = true
}

function closeRightAssist() {
  rightAssistOpen.value = false
}

/**
 * 空会话引导卡已有「新建患者档案」时，简报区隐藏重复建档 chip。
 * 日常登录保留「去认领/分配患者」等简报 CTA，与左侧橙条互补（文案不同、可一键打开批量面板）。
 */
const briefingUiActions = computed(() => {
  const actions = briefingMsg.value?.actions || []
  return actions.filter((a) => {
    // 冷启动空会话：建档/建组由左侧与引导卡承接，简报不重复
    if (showEmptyStarters.value || isColdStart.value) {
      if (a.type === 'TRIGGER_CAPABILITY' && (a.path || '') === 'CREATE_ARCHIVE') return false
      if (a.type === 'NAVIGATE' && (a.path || '') === 'create-care-team') return false
      if (a.type === 'NAVIGATE' && (a.path || '') === 'create-archive') return false
      if (/建档|开始建档|创建.*健管组/.test(a.label || '')) return false
    }
    // 旧文案「查看未分组 / 打开批量分组·分配面板」收掉；新「去认领/分配患者」保留
    if (
      (a.type === 'SET_COCKPIT_TAB' && (a.path || '') === 'mine' && /未分组/.test(a.label || '')) ||
      (a.label || '') === '查看未分组患者' ||
      (a.label || '') === '打开批量分组面板' ||
      (a.label || '') === '打开批量分配面板'
    ) {
      return false
    }
    return true
  })
})

/** 默认收起简报，把视线留给名单与对话；可手动展开 */
const briefingCollapsed = ref(true)
/** 右栏指标详情（备注/链接）默认收起 */
/** 刷新简报请求中（防连点，并配合占位打字动画） */
const briefingLoading = ref(false)
const briefingShownText = computed(() => {
  const raw = (briefingMsg.value?.content || '').trim()
  const welcome = standbyWelcomeText()
  if (!welcome) return raw
  // 简报还没到：先用本地欢迎语占位
  if (!raw) return welcome
  const onlyUnassignedTalk =
    /尚未分配健管组|批量分组|待分组|等待分组|未分组|还没分配健管组|已列出名单|点名字就能开始/.test(
      raw,
    )
  // 有逾期待办/逾期首诊，但旧简报只催分组时，改播带逾期的欢迎语
  const hasOverdueSignal =
    overdueIntakeCards.value.length > 0 || (summary.value.overdueCount || 0) > 0
  if (hasOverdueSignal && onlyUnassignedTalk) return welcome
  return raw
})

const briefingPreview = computed(() => {
  const shown = (briefingShownText.value || '').replace(/\s+/g, ' ').trim()
  if (shown) return shown.length > 72 ? `${shown.slice(0, 72)}…` : shown
  if (showEmptyStarters.value) return '点下方卡片开始，或展开查看今日简报'
  return '点击展开查看今日建议'
})
watch(
  () => threadMessages.value.length,
  (n, prev) => {
    if (n > 0 && (prev === 0 || prev == null)) briefingCollapsed.value = true
  },
)
watch(
  showEmptyStarters,
  (show) => {
    if (show && isColdStart.value) briefingCollapsed.value = true
  },
  { immediate: true },
)

/** 输入框上方：打出已有患者姓名时轻提示，避免再走一遍建档撞档 */
const composerNameHint = ref<{
  peopleId: string
  displayName: string
  age?: number | null
} | null>(null)

function extractLikelyPatientName(raw: string): string | null {
  const text = (raw || '').trim()
  if (text.length < 2) return null
  const skip = /^(建档|新建|登记|男|女|暂无|帮我|请|今天)/
  const labeled = text.match(
    /(?:姓名|患者姓名|客户姓名)[：:\s]*([\u4e00-\u9fff]{2,4})/,
  )
  if (labeled?.[1] && !skip.test(labeled[1])) return labeled[1]
  const withCmd = text.match(/(?:建档|新建患者|新建客户|登记患者)\s*([\u4e00-\u9fff]{2,4})/)
  if (withCmd?.[1] && !skip.test(withCmd[1])) return withCmd[1]
  if (/^[\u4e00-\u9fff]{2,4}$/.test(text) && !skip.test(text)) return text
  const tokens = text.split(/[\s,，、/;；]+/).filter(Boolean)
  for (const t of tokens) {
    if (/^[\u4e00-\u9fff]{2,4}$/.test(t) && !skip.test(t)) return t
  }
  return null
}

function pickNameHintFromCards(
  name: string,
  list: PriorityCard[],
): PriorityCard | null {
  const exact = list.find((c) => (c.displayName || '') === name)
  if (exact) return exact
  const starts = list.find((c) => (c.displayName || '').startsWith(name))
  return starts || null
}

async function lookupComposerNameHint(name: string) {
  const local =
    pickNameHintFromCards(name, searchResults.value) ||
    pickNameHintFromCards(name, cards.value)
  if (local?.peopleId) {
    composerNameHint.value = {
      peopleId: local.peopleId,
      displayName: local.displayName || name,
      age: local.age,
    }
    return
  }
  try {
    const res = await api<{ data: PriorityCard[] }>(
      `/api/b/v1/cockpit/my-patients?keyword=${encodeURIComponent(name)}`,
    )
    const hit = pickNameHintFromCards(name, res.data || [])
    if (hit?.peopleId) {
      composerNameHint.value = {
        peopleId: hit.peopleId,
        displayName: hit.displayName || name,
        age: hit.age,
      }
    } else {
      composerNameHint.value = null
    }
  } catch {
    composerNameHint.value = null
  }
}

const debouncedComposerNameHint = debounce(() => {
  if (focusPeopleId.value || sending.value || isArchivedSession.value) {
    composerNameHint.value = null
    return
  }
  const name = extractLikelyPatientName(input.value)
  if (!name) {
    composerNameHint.value = null
    return
  }
  void lookupComposerNameHint(name)
}, 280)

function continueHintPatient() {
  const h = composerNameHint.value
  if (!h?.peopleId || sending.value) return
  input.value = ''
  composerNameHint.value = null
  void selectPatient(h.peopleId, { autoAsk: true, reason: '输入联想继续服务' })
}

watch(input, () => debouncedComposerNameHint())
watch(focusPeopleId, (id) => {
  cancelVoiceCapture()
  if (id) composerNameHint.value = null
  expandedActionKeys.value = {}
})

const focusMetaText = computed(() => {
  const f = focus.value
  if (!f) return ''
  const labels = (f.diseaseLabels || []).slice(0, 2)
  return [
    focusAge.value != null ? `${focusAge.value} 岁` : '',
    genderLabel(f.gender),
    ...(labels.length ? labels : ['暂无病种']),
  ]
    .filter(Boolean)
    .join(' · ')
})

function nowClock() {
  const d = new Date()
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

function rateText(r?: number | null) {
  if (r == null) return '-'
  return `${Math.round(r * 100)}%`
}

function ratePct(r?: number | null) {
  if (r == null) return 0
  return Math.max(0, Math.min(100, Math.round(r * 100)))
}

/** 有真实 7 日依从数据才展示进度条；未分组/无方案时空灰条毫无意义 */
function hasPlanRate(card: Pick<PriorityCard, 'planRate7d' | 'careTeamId' | 'badges'>) {
  if (isUnassignedCard(card)) return false
  return card.planRate7d != null
}

function ageFromBirthday(birthday?: string) {
  if (!birthday) return null
  const iso = String(birthday).trim().slice(0, 10)
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso) || iso < '1900-01-01') return null
  const b = new Date(`${iso}T00:00:00`)
  if (Number.isNaN(b.getTime())) return null
  const now = new Date()
  let age = now.getFullYear() - b.getFullYear()
  const md = now.getMonth() - b.getMonth()
  if (md < 0 || (md === 0 && now.getDate() < b.getDate())) age -= 1
  // 档案脏生日（如 1875）不再显示成 151 岁
  if (age < 0 || age > 120) return null
  return age
}

function genderLabel(gender?: string) {
  if (gender === 'FEMALE') return '女'
  if (gender === 'MALE') return '男'
  return ''
}

/** 尚未入组：只认 careTeamId，避免入组后残留 TEAM_ASSIGN 徽章仍显示「待分组」 */
function isUnassignedCard(card: Pick<PriorityCard, 'careTeamId' | 'badges'>) {
  const id = (card.careTeamId || '').trim()
  return !id || id === UNASSIGNED_GROUP_ID
}

/**
 * 左栏风险/状态角标。
 * 临床风险只认 riskLevel；待办类型（首诊/随访等）不得冒充「中风险」。
 * 未分组时一律「待分组」，禁止与「待首诊」并存误导。
 */
function cardHasTask(card: PriorityCard, code: string, label?: string) {
  const want = code.toUpperCase()
  if ((card.taskTypes || []).some((t) => String(t || '').toUpperCase() === want)) return true
  if ((card.badges || []).some((b) => String(b || '').toUpperCase() === want)) return true
  if (label && (card.taskTypeLabels || []).includes(label)) return true
  return false
}

type CardNodeAction =
  | 'assess'
  | 'plan'
  | 'plan-review'
  | 'report'
  | 'intake'
  | 'intake-review'
  | 'follow'
  | 'send-intake'

/**
 * 左栏 SOP 阶段（无独立 current_sop_stage 字段时，由 badges / 待办推导）。
 * new → 新建/待评估；review → 交卷待确认；plan → 已评估待方案；active → 方案已生效。
 * 注意：患者初步交卷时任务类型仍是 PLAN_CREATE，但会挂 INTAKE_REVIEW，须压过「去生成方案」。
 */
function cardSopStage(card: PriorityCard): 'unassigned' | 'new' | 'review' | 'plan' | 'active' | 'other' {
  if (isUnassignedCard(card)) return 'unassigned'
  const badges = card.badges || []
  if (badges.includes('PLAN_ACTIVE') || hasPlanRate(card)) return 'active'
  // 交卷待确认优先于制定方案（与中间助手话术一致）
  if (
    badges.includes('INTAKE_REVIEW') ||
    (card.taskTypeLabels || []).some((t) => isIntakeReviewLabel(t))
  ) {
    return 'review'
  }
  if (
    badges.includes('PLAN_IN_PROGRESS') ||
    badges.includes('PLAN_DRAFT') ||
    cardHasTask(card, 'PLAN_CREATE', '制定方案') ||
    cardHasTask(card, 'PLAN_REVIEW')
  ) {
    return 'plan'
  }
  // 打卡跟进：已在管，勿落到「开始首诊」
  if ((card.taskTypeLabels || []).includes('打卡跟进')) {
    return 'active'
  }
  if (
    cardHasTask(card, 'ONBOARDING', '首诊评估') ||
    cardHasTask(card, 'ONBOARDING', '首诊') ||
    badges.includes('ONBOARDING') ||
    !(card.openTaskCount && card.openTaskCount > 0)
  ) {
    return 'new'
  }
  return 'other'
}

/**
 * 左栏节点角标：按 SOP 阶段驱动可点 CTA（新建→首诊/发卷，已评估→出方案，生效→日常跟进）。
 */
function cardNodeBadge(
  card: PriorityCard,
): { text: string; tone: string; action?: CardNodeAction } | null {
  if (isUnassignedCard(card)) return null
  if (cardHasTask(card, 'ASSESSMENT_ESCALATION', '评估升级')) {
    return { text: '确认风险', tone: 'cta-danger', action: 'assess' }
  }
  const stage = cardSopStage(card)
  if (stage === 'review') {
    return { text: '确认评估', tone: 'high', action: 'intake-review' }
  }
  if (stage === 'active') {
    return { text: '日常跟进', tone: 'cta-muted', action: 'follow' }
  }
  if (stage === 'plan') {
    if (cardHasTask(card, 'PLAN_REVIEW') || (card.badges || []).includes('PLAN_IN_PROGRESS')) {
      return { text: '确认方案', tone: 'cta', action: 'plan-review' }
    }
    return { text: '生成方案', tone: 'cta', action: 'plan' }
  }
  if (cardHasTask(card, 'REPORT_REVIEW')) {
    return { text: '审阅报告', tone: 'cta', action: 'report' }
  }
  // 新建 / 待评估：首诊为主入口
  if (stage === 'new' || stage === 'other') {
    if (
      cardHasTask(card, 'ONBOARDING', '首诊评估') ||
      cardHasTask(card, 'ONBOARDING', '首诊') ||
      (card.badges || []).includes('ONBOARDING')
    ) {
      return { text: '开始首诊', tone: 'cta-mid', action: 'intake' }
    }
    // 已入组但暂无待办：仍给服务入口，避免空白卡
    return { text: '开始首诊', tone: 'cta-mid', action: 'intake' }
  }
  return null
}

/** 名单卡右侧只留高价值动作；逾期主因已够时不再叠 CTA；日常跟进不抢戏 */
function cardListAction(
  card: PriorityCard,
): { text: string; tone: string; action: CardNodeAction } | null {
  if (overdueIntakeHeadline(card)) return null
  const node = cardNodeBadge(card)
  if (!node?.action || node.action === 'follow') return null
  return { text: node.text, tone: node.tone, action: node.action }
}

/** 无动作时的弱状态；与主因行重复则不展示 */
function cardListStatus(card: PriorityCard): { text: string; tone: string } | null {
  if (cardListAction(card) || overdueIntakeHeadline(card)) return null
  const rb = riskBadge(card)
  if (
    rb.text === '日常跟进' ||
    rb.text === '待跟进' ||
    rb.text === '关注' ||
    rb.text === '待评估'
  ) {
    return null
  }
  return { text: rb.text, tone: rb.tone }
}

/** 名单卡唯一第二行：逾期主因 > 超期数 > 非重复备注 > 待办数 */
function cardPrimaryReason(
  card: PriorityCard,
): { text: string; tone: 'danger' | 'warn' | 'muted' } | null {
  const overdue = overdueIntakeHeadline(card)
  if (overdue) return { text: overdue, tone: 'warn' }

  const overdueN = card.overdueTaskCount ?? 0
  if (overdueN > 0) {
    // 只有风险类动作标红，其余超期弱化，避免整列都是红字
    const action = cardListAction(card)
    const status = action ? null : cardListStatus(card)
    const risky =
      action?.tone === 'cta-danger' ||
      action?.tone === 'high' ||
      (status?.tone === 'high' && status.text !== '有超期')
    return {
      text: overdueN === 1 ? '有 1 项超期待办' : `${overdueN} 项超期待办`,
      tone: risky ? 'danger' : 'muted',
    }
  }

  if (cardListAction(card)) {
    const note = footerNote(card)
    if (note && note.length <= 18) return { text: note, tone: 'muted' }
    return null
  }

  const note = footerNote(card)
  if (note && note !== '需关注') return { text: note, tone: 'muted' }

  const open = card.openTaskCount ?? 0
  if (open > 0) return { text: `${open} 项待办`, tone: 'muted' }
  return null
}

async function onCardNodeAction(ev: Event, card: PriorityCard) {
  ev.stopPropagation()
  ev.preventDefault()
  const node = cardNodeBadge(card)
  if (!node?.action) return
  await selectPatient(card.peopleId, {
    autoAsk: false,
    reason: card.topReason || node.text,
  })
  if (showAgentWorkbench.value) return
  if (node.action === 'plan' || node.action === 'plan-review') {
    goCarePlan()
    return
  }
  if (node.action === 'intake-review') {
    openSubmittedIntake(card.peopleId)
    return
  }
  if (node.action === 'assess') {
    goAssessments()
    return
  }
  if (node.action === 'report') {
    goReports()
    return
  }
  if (node.action === 'follow') {
    goFollowups()
    return
  }
  if (node.action === 'send-intake') {
    void sendMessage('请为这位患者生成并发送首诊问卷链接', false)
    return
  }
  if (node.action === 'intake') {
    beginIntake(card.peopleId)
  }
}

function riskBadge(card: PriorityCard) {
  const level = (card.riskLevel || '').toUpperCase()
  const badges = card.badges || []
  const node = cardNodeBadge(card)
  if (node) {
    return { text: node.text, tone: node.tone }
  }
  if (level === 'HIGH') {
    return { text: '高风险', tone: 'high' }
  }
  if (level === 'MEDIUM') {
    return { text: '中风险', tone: 'mid' }
  }
  if (level === 'LOW') {
    return { text: '低风险', tone: 'low' }
  }
  // 尚无临床风险结论：用任务态，避免「档案 0% 却中风险」
  if (badges.includes('OVERDUE') || (card.overdueTaskCount && card.overdueTaskCount > 0)) {
    return { text: '有超期', tone: 'high' }
  }
  if (badges.includes('METRIC_ALERT') || badges.includes('EXERCISE_ALERT')) {
    return { text: '指标异常', tone: 'high' }
  }
  // 先分组后首诊：未入组时角标只打「待分组」
  if (isUnassignedCard(card)) {
    return { text: '待分组', tone: 'mid' }
  }
  if (
    badges.includes('INTAKE_REVIEW') ||
    (card.taskTypeLabels || []).some((t) => isIntakeReviewLabel(t))
  ) {
    return { text: '待确认评估', tone: 'high' }
  }
  // 方案阶段：有方案/草稿时绝不能再兜底「待评估」
  const sop = cardSopStage(card)
  if (sop === 'active') {
    return { text: '日常跟进', tone: 'muted' }
  }
  if (sop === 'plan') {
    if (badges.includes('PLAN_IN_PROGRESS')) return { text: '方案确认中', tone: 'mid' }
    if (badges.includes('PLAN_DRAFT')) return { text: '方案草稿', tone: 'mid' }
    return { text: '待制定方案', tone: 'mid' }
  }
  if (sop === 'review') {
    return { text: '待确认评估', tone: 'high' }
  }
  if (badges.includes('ONBOARDING') || sop === 'new') {
    return { text: '待首诊', tone: 'mid' }
  }
  if (badges.includes('WATCHED') && !(card.openTaskCount && card.openTaskCount > 0)) {
    return { text: '关注', tone: 'mid' }
  }
  if ((card.openTaskCount || 0) > 0) {
    return { text: '待跟进', tone: 'muted' }
  }
  return { text: '待评估', tone: 'low' }
}

function nameInitial(name?: string) {
  const n = (name || '').trim()
  return n ? n.slice(0, 1) : '?'
}

function isDraftTask(t: FocusTask) {
  return DRAFT_TASK_TYPES.has(t.taskType)
}

/** 优先展示中文任务标签，否则回退类型码 / 相关 badge */
function cardMeta(card: PriorityCard) {
  const parts: string[] = []
  // 与 ageFromBirthday 一致：离谱年龄不展示，避免 151 岁吓人
  if (card.age != null && card.age >= 0 && card.age <= 120) parts.push(`${card.age}岁`)
  if (card.diseaseLabels?.length) parts.push(card.diseaseLabels.slice(0, 2).join('/'))
  return parts.join(' · ')
}

function overdueDayCount(iso?: string | null): number {
  if (!iso) return 0
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return 0
  const startOf = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime()
  const diff = Math.round((startOf(new Date()) - startOf(d)) / 86400000)
  return Math.max(1, diff)
}

function overdueIntakeDueIso(card: PriorityCard): string | null | undefined {
  let iso = card.earliestOverdueDueAt
  if (!iso && focus.value?.peopleId === card.peopleId) {
    const task = (focus.value.openTasks || []).find(
      (t) => t.overdue && String(t.followupType || '').toUpperCase() === 'ONBOARDING',
    )
    iso = task?.dueAt || undefined
  }
  return iso
}

function overdueIntakeDayCount(card: PriorityCard): number {
  const iso = overdueIntakeDueIso(card)
  return iso ? overdueDayCount(iso) : 0
}

/** 逾期首诊：左栏只留一行红字，不再叠「有逾期 / 首诊 / 待办 / 超期」 */
function overdueIntakeHeadline(card: PriorityCard): string {
  const labels = card.taskTypeLabels || []
  const badges = card.badges || []
  const intake =
    labels.includes('首诊评估') || labels.includes('首诊') || badges.includes('ONBOARDING')
  const overdue = (card.overdueTaskCount || 0) > 0 || badges.includes('OVERDUE')
  if (!intake || !overdue || isUnassignedCard(card)) return ''
  const days = overdueIntakeDayCount(card)
  return days > 0 ? `首诊已逾期 ${days} 天` : '首诊已逾期'
}

/** 左栏排序：逾期首诊 > 其它逾期 > 待确认评估 > 待首诊 > 有待办 > 待评估 */
function cardAttentionRank(card: PriorityCard): number {
  if (overdueIntakeHeadline(card)) return 0
  if ((card.overdueTaskCount || 0) > 0 || (card.badges || []).includes('OVERDUE')) return 1
  if (
    (card.badges || []).includes('INTAKE_REVIEW') ||
    (card.taskTypeLabels || []).some((t) => isIntakeReviewLabel(t))
  ) {
    return 2
  }
  if (
    (card.badges || []).includes('ONBOARDING') ||
    (card.taskTypeLabels || []).includes('首诊评估') ||
    (card.taskTypeLabels || []).includes('首诊')
  )
    return 3
  if ((card.openTaskCount || 0) > 0) return 4
  return 5
}

function cardHasOverdueTask(card: PriorityCard) {
  return cardAttentionRank(card) <= 1
}

function footerNote(card: PriorityCard) {
  // 未分组：角标已说清，勿再写「待分配/待分组」；有初版方案时改为业务提示
  if (isUnassignedCard(card)) {
    const b = card.badges || []
    if (b.includes('PLAN_CREATE') || b.includes('PLAN_REVIEW')) {
      return '已有初版方案，可先审阅'
    }
    if (card.diseaseLabels?.length) {
      // cardMeta 已带病种时不再重复；无年龄时用病种占第二行
      if (card.age == null) return card.diseaseLabels.slice(0, 2).join('、')
    }
    return ''
  }
  const reason = card.topReason?.trim()
  // 节点角标已点明卡点，底下不再重复「制定方案 / 评估升级 / 待确认」
  if (cardNodeBadge(card)) {
    if (
      !reason ||
      reason === '制定方案' ||
      reason === '待制定方案' ||
      reason === '评估升级' ||
      reason === '首诊' ||
      reason === '待首诊' ||
      isIntakeReviewLabel(reason) ||
      reason === '主责患者' ||
      reason === card.careTeamName
    ) {
      return ''
    }
  }
  // 「我的患者」已按健管组分组，不再重复「主责患者 / 组名」
  if (tab.value === 'mine') {
    if (!reason || reason === '主责患者' || reason === card.careTeamName || reason === '待分配健管组') {
      return ''
    }
  }
  if (reason === '首诊' || reason === '待首诊' || reason === '日常跟进') {
    const status = riskBadge(card).text
    if (status === '待跟进' || status === '待首诊' || status === '日常跟进') return ''
  }
  if (reason) return reason
  const b = card.badges || []
  if (b.includes('WATCHED')) return '重点关注'
  if (b.includes('MED_INCOMPLETE')) return '今日服药未确认'
  if (b.includes('PLAN_INCOMPLETE')) return '今日方案未打完'
  return '需关注'
}

async function loadSummary() {
  const res = await api<{ data: Summary }>('/api/b/v1/cockpit/summary')
  summary.value = res.data
}

const draftInbox = ref<DraftInboxItem[]>([])
const draftInboxLoading = ref(false)

async function loadDraftInbox() {
  draftInboxLoading.value = true
  try {
    const res = await api<{ data: DraftInboxItem[] }>('/api/b/v1/cockpit/drafts')
    draftInbox.value = res.data ?? []
  } catch {
    draftInbox.value = []
  } finally {
    draftInboxLoading.value = false
  }
}

async function openInboxItem(item: DraftInboxItem) {
  await selectPatient(item.peopleId, { autoAsk: false })
  if (item.kind === 'REPORT' && item.reportId) {
    setAgentDraft({
      peopleId: item.peopleId,
      mode: 'reports',
      reportId: item.reportId,
      openReview: true,
    })
  }
  openSheet(item.sheetMode as CockpitSheetMode, item.peopleId)
}

function inboxDueLabel(item: DraftInboxItem) {
  if (item.overdue) return '已超期'
  if (!item.dueAt) return ''
  const d = String(item.dueAt).slice(5, 10).replace('-', '/')
  return `${d} 前`
}

const INBOX_GROUP_ORDER = ['PLAN_CREATE', 'PLAN_REVIEW', 'REPORT_REVIEW']
const INBOX_GROUP_LIMIT = 4
const inboxFilter = ref('ALL')
const inboxExpanded = ref(false)

/** 待确认收件箱按任务类型分组 */
const inboxGroups = computed(() => {
  const map = new Map<string, { key: string; label: string; items: DraftInboxItem[] }>()
  for (const item of draftInbox.value) {
    const key = item.taskType || item.kind
    let g = map.get(key)
    if (!g) {
      g = { key, label: item.taskTypeLabel || '待确认', items: [] }
      map.set(key, g)
    }
    g.items.push(item)
  }
  const rank = (k: string) => {
    const i = INBOX_GROUP_ORDER.indexOf(k)
    return i < 0 ? INBOX_GROUP_ORDER.length : i
  }
  return [...map.values()].sort((a, b) => rank(a.key) - rank(b.key))
})

watch(inboxGroups, (groups) => {
  if (groups.length !== 1) inboxExpanded.value = false
  if (inboxFilter.value !== 'ALL' && !groups.some((g) => g.key === inboxFilter.value)) {
    inboxFilter.value = 'ALL'
  }
})

const visibleInboxGroups = computed(() => {
  const groups = inboxGroups.value
  if (inboxFilter.value !== 'ALL') {
    return groups.filter((g) => g.key === inboxFilter.value).map((g) => ({ ...g, shown: g.items, more: false }))
  }
  return groups.map((g) => {
    const more = g.items.length > INBOX_GROUP_LIMIT
    const full = groups.length === 1 && inboxExpanded.value
    return { ...g, shown: full ? g.items : g.items.slice(0, INBOX_GROUP_LIMIT), more }
  })
})

const inboxBodyRef = ref<HTMLElement | null>(null)
function setInboxFilter(key: string) {
  inboxFilter.value = key
  inboxExpanded.value = false
  if (inboxBodyRef.value) inboxBodyRef.value.scrollTop = 0
}

function expandInboxGroup(key: string) {
  if (inboxGroups.value.length === 1) inboxExpanded.value = !inboxExpanded.value
  else setInboxFilter(key)
}

/** 收件箱摘要：去掉重复的动作提示，报告周期缩成月-日 */
function inboxSummary(item: DraftInboxItem) {
  const raw = (item.summary || '').trim()
  if (!raw) return '待处理'
  const report = raw.match(/^(.+?)审阅\s*·\s*(.*)$/)
  if (report) {
    const period = report[2]!.trim()
    const range = period.match(/^(\d{4})-(\d{2}-\d{2})\s*[～~-]\s*(\d{4})-(\d{2}-\d{2})$/)
    const short = range && range[1] === range[3] ? `${range[2]}～${range[4]}` : period
    return short ? `${report[1]} · ${short}` : report[1]!
  }
  return raw.replace(/[，,]\s*请[^，,]*$/, '') || raw
}

function inboxDue(item: DraftInboxItem) {
  if (!item.overdue && /到期/.test(item.summary || '')) return ''
  return inboxDueLabel(item)
}

async function loadPriority() {
  if (tab.value === 'mine') return
  loading.value = true
  try {
    const res = await api<{ data: PriorityCard[] }>(`/api/b/v1/cockpit/priority?tab=${tab.value}`)
    cards.value = res.data ?? []
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载优先名单失败')
  } finally {
    loading.value = false
  }
}

/** 「立即处理」是否有可跟进事项（名单或角标计数） */
function hasUrgentWork() {
  if (cards.value.length > 0) return true
  if ((summary.value.urgentCount || 0) > 0) return true
  if ((summary.value.overdueCount || 0) > 0) return true
  return false
}

/**
 * 默认 Tab：有立即处理任务 → 立即处理；否则 → 我的患者。
 * 不覆盖 URL 显式 ?tab=。
 */
function applyDefaultCockpitTab(opts?: { force?: boolean }) {
  const qTabRaw = typeof route.query.tab === 'string' ? route.query.tab : ''
  const qTab = qTabRaw === 'intake' ? 'urgent' : qTabRaw
  if (!opts?.force && (qTab === 'urgent' || qTab === 'watch' || qTab === 'mine')) {
    return
  }
  const next: TabKey = hasUrgentWork() ? 'urgent' : 'mine'
  if (tab.value === next) {
    if (next === 'urgent') void loadPriority()
    else void searchPatients()
    return
  }
  tab.value = next
}

const listRefreshing = computed(() =>
  tab.value === 'mine' ? searchLoading.value : loading.value,
)

async function refreshLeftList() {
  if (listRefreshing.value) return
  if (tab.value === 'mine') await searchPatients()
  else await loadPriority()
}

/**
 * 办结 / 入组 / 领取等会改待办数量：同步刷新左栏名单 + Tab 角标，并可选刷新右栏焦点。
 */
async function refreshAfterTaskChange(peopleId?: string | null) {
  const jobs: Promise<unknown>[] = [loadSummary(), loadDraftInbox()]
  if (tab.value === 'mine') {
    jobs.push(searchPatients())
  } else {
    jobs.push(loadPriority())
  }
  if (peopleId) {
    jobs.push(loadFocus(peopleId))
  }
  await Promise.all(jobs)
}

/** 外部写库（抽屉随访/方案/录入等）→ 合并短时多次通知 */
let pendingRefreshPeopleId: string | null | undefined
let refreshTasksTimer: ReturnType<typeof setTimeout> | null = null
function scheduleRefreshAfterTaskChange(peopleId?: string | null) {
  pendingRefreshPeopleId = peopleId ?? focusPeopleId.value ?? pendingRefreshPeopleId
  if (refreshTasksTimer) clearTimeout(refreshTasksTimer)
  refreshTasksTimer = setTimeout(() => {
    refreshTasksTimer = null
    const id = pendingRefreshPeopleId
    pendingRefreshPeopleId = undefined
    void refreshAfterTaskChange(id)
  }, 280)
}

/** 我主责健管组（含空组）+ 组内患者；可关键字筛选 */
async function searchPatients() {
  searchLoading.value = true
  searchTried.value = true
  try {
    const q = searchKeyword.value.trim()
    const qs = q ? `?keyword=${encodeURIComponent(q)}` : ''
    const res = await api<{
      data: Array<{ careTeamId: string; careTeamName: string; patients?: PriorityCard[] }>
    }>(`/api/b/v1/cockpit/my-patient-groups${qs}`)
    mineGroupsFiltered = !!q
    minePatientGroups.value = (res.data || []).map((g) => ({
      careTeamId: g.careTeamId,
      careTeamName: g.careTeamName?.trim() || '未命名组',
      cards: g.patients || [],
    }))
    applyRecentTeamAssignOverrides()
  } catch (e) {
    minePatientGroups.value = []
    ElMessage.error(e instanceof Error ? e.message : '加载我的患者失败')
  } finally {
    searchLoading.value = false
  }
}

const debouncedSearchPatients = debounce(() => void searchPatients(), 320)

function onSearchInput() {
  if (tab.value === 'mine') debouncedSearchPatients()
}

function onSearchEnter() {
  if (tab.value === 'mine') void searchPatients()
}

/** 左栏当前 Tab 的患者卡列表；立即处理 / 我的关注按姓名本地筛选 */
const listCards = computed(() => {
  if (tab.value === 'mine') return searchResults.value
  const q = searchKeyword.value.trim().toLowerCase()
  if (!q) return cards.value
  return cards.value.filter((c) => (c.displayName || '').toLowerCase().includes(q))
})

const listSearchPlaceholder = computed(() => {
  if (tab.value === 'watch') return '在我的关注中筛选姓名…'
  if (tab.value === 'urgent') return '在立即处理中筛选姓名…'
  return '在我的患者中筛选姓名…'
})

/** 折叠的健管组 id。用户点过标题后以手动状态为准。 */
const collapsedMineTeams = ref<Set<string>>(new Set())
const mineTeamCollapseTouched = ref<Set<string>>(new Set())

/** 组内卡片默认只渲染前 N 张，避免百人一次挂载卡死 */
const MINE_TEAM_CARD_PAGE = 10
/** careTeamId → 已展开条数上限 */
const mineTeamCardLimit = ref<Record<string, number>>({})
/** careTeamId → 状态筛选：all | intake | stock | plan */
const mineTeamStageFilter = ref<Record<string, string>>({})
/** `${careTeamId}::${bucketKey}` 折叠态 */
const collapsedMineStageBuckets = ref<Set<string>>(new Set())

function mineTeamLimit(careTeamId: string) {
  return mineTeamCardLimit.value[careTeamId] ?? MINE_TEAM_CARD_PAGE
}

function expandMineTeamCards(careTeamId: string, total: number) {
  const cur = mineTeamLimit(careTeamId)
  mineTeamCardLimit.value = {
    ...mineTeamCardLimit.value,
    [careTeamId]: Math.min(total, cur + MINE_TEAM_CARD_PAGE),
  }
}

function mineTeamFilter(careTeamId: string) {
  return mineTeamStageFilter.value[careTeamId] || 'all'
}

function filterCardsByMineStage(cards: PriorityCard[], filter: string) {
  if (filter === 'all') return cards
  return cards.filter((c) => {
    const s = cardSopStage(c)
    if (filter === 'intake') return s === 'new' || s === 'review'
    if (filter === 'plan') return s === 'plan'
    if (filter === 'stock') return s === 'active' || s === 'plan'
    return true
  })
}

function visibleMineTeamCards(g: MinePatientGroup) {
  const filtered = filterCardsByMineStage(g.cards, mineTeamFilter(g.careTeamId))
  const limit = mineTeamLimit(g.careTeamId)
  return {
    filtered,
    shown: filtered.slice(0, limit),
    remain: Math.max(0, filtered.length - limit),
  }
}

function stageBucketKey(careTeamId: string, bucket: string) {
  return `${careTeamId}::${bucket}`
}

function isMineStageBucketCollapsed(careTeamId: string, bucket: string) {
  // 默认只展开第一个分桶（仅当该组人数 > 分页阈值时启用分组折叠）
  const key = stageBucketKey(careTeamId, bucket)
  if (collapsedMineStageBuckets.value.has(key)) return true
  if (collapsedMineStageBuckets.value.has(`open:${key}`)) return false
  if (bucket === 'intake') return false
  const group = minePatientGroups.value.find((g) => g.careTeamId === careTeamId)
  return (group && mineTeamBuckets(group)?.[0]?.key) !== bucket
}

function toggleMineStageBucket(careTeamId: string, bucket: string) {
  const key = stageBucketKey(careTeamId, bucket)
  const openKey = `open:${key}`
  const next = new Set(collapsedMineStageBuckets.value)
  if (isMineStageBucketCollapsed(careTeamId, bucket)) {
    next.delete(key)
    next.add(openKey)
  } else {
    next.delete(openKey)
    next.add(key)
  }
  collapsedMineStageBuckets.value = next
}

/** 大组按状态拆桶；小组直接扁平列表 */
function mineTeamBuckets(g: MinePatientGroup) {
  if (g.cards.length <= MINE_TEAM_CARD_PAGE) return null
  const buckets: Array<{ key: string; label: string; cards: PriorityCard[] }> = [
    { key: 'intake', label: '待首诊', cards: [] },
    { key: 'plan', label: '待制定方案', cards: [] },
    { key: 'follow', label: '日常跟进', cards: [] },
    { key: 'other', label: '其他', cards: [] },
  ]
  for (const c of g.cards) {
    const s = cardSopStage(c)
    if (s === 'new' || s === 'review') buckets[0]!.cards.push(c)
    else if (s === 'plan') buckets[1]!.cards.push(c)
    else if (s === 'active') buckets[2]!.cards.push(c)
    else buckets[3]!.cards.push(c)
  }
  return buckets.filter((b) => b.cards.length > 0)
}

function visibleBucketCards(careTeamId: string, bucketKey: string, cards: PriorityCard[]) {
  const limitKey = `${careTeamId}::${bucketKey}`
  const limit = mineTeamCardLimit.value[limitKey] ?? MINE_TEAM_CARD_PAGE
  return {
    shown: cards.slice(0, limit),
    remain: Math.max(0, cards.length - limit),
    limitKey,
  }
}

function expandBucketCards(limitKey: string, total: number) {
  const cur = mineTeamCardLimit.value[limitKey] ?? MINE_TEAM_CARD_PAGE
  mineTeamCardLimit.value = {
    ...mineTeamCardLimit.value,
    [limitKey]: Math.min(total, cur + MINE_TEAM_CARD_PAGE),
  }
}

type MineRenderBlock =
  | { kind: 'bucket-head'; key: string; careTeamId: string; bucketKey: string; label: string; count: number }
  | { kind: 'card'; key: string; card: PriorityCard }
  | { kind: 'more'; key: string; remain: number; onExpand: () => void }

/** 组内渲染块：大组按状态分桶+分页；小组直接分页；搜索时全量展示 */
function mineTeamRenderBlocks(g: MinePatientGroup): MineRenderBlock[] {
  const blocks: MineRenderBlock[] = []
  if (searchKeyword.value.trim()) {
    for (const c of g.cards) {
      blocks.push({ kind: 'card', key: c.peopleId, card: c })
    }
    return blocks
  }
  const buckets = mineTeamBuckets(g)
  if (!buckets) {
    const vis = visibleMineTeamCards(g)
    for (const c of vis.shown) {
      blocks.push({ kind: 'card', key: c.peopleId, card: c })
    }
    if (vis.remain > 0) {
      blocks.push({
        kind: 'more',
        key: `more-${g.careTeamId}`,
        remain: vis.remain,
        onExpand: () => expandMineTeamCards(g.careTeamId, vis.filtered.length),
      })
    }
    return blocks
  }
  for (const b of buckets) {
    blocks.push({
      kind: 'bucket-head',
      key: `bh-${g.careTeamId}-${b.key}`,
      careTeamId: g.careTeamId,
      bucketKey: b.key,
      label: b.label,
      count: b.cards.length,
    })
    if (isMineStageBucketCollapsed(g.careTeamId, b.key)) continue
    const vis = visibleBucketCards(g.careTeamId, b.key, b.cards)
    for (const c of vis.shown) {
      blocks.push({ kind: 'card', key: `${b.key}-${c.peopleId}`, card: c })
    }
    if (vis.remain > 0) {
      const limitKey = vis.limitKey
      const total = b.cards.length
      blocks.push({
        kind: 'more',
        key: `bm-${g.careTeamId}-${b.key}`,
        remain: vis.remain,
        onExpand: () => expandBucketCards(limitKey, total),
      })
    }
  }
  return blocks
}

/** 日常进舱：未分组默认收起，把已入组患者露出来；顶部橙条仍可一键去处理。 */
function shouldAutoCollapseMineTeam(careTeamId: string) {
  const g = minePatientGroups.value.find((x) => x.careTeamId === careTeamId)
  return !!(g && isUnassignedMineGroup(g))
}

function isMineTeamCollapsed(careTeamId: string) {
  // 搜索时强制展开，避免结果被折进折叠组里看不见
  if (searchKeyword.value.trim()) return false
  if (mineTeamCollapseTouched.value.has(careTeamId)) {
    return collapsedMineTeams.value.has(careTeamId)
  }
  return shouldAutoCollapseMineTeam(careTeamId)
}

function toggleMineTeam(careTeamId: string) {
  const collapsed = isMineTeamCollapsed(careTeamId)
  const next = new Set(collapsedMineTeams.value)
  if (collapsed) next.delete(careTeamId)
  else next.add(careTeamId)
  collapsedMineTeams.value = next
  const touched = new Set(mineTeamCollapseTouched.value)
  touched.add(careTeamId)
  mineTeamCollapseTouched.value = touched
}

function expandMineTeam(careTeamId: string) {
  const next = new Set(collapsedMineTeams.value)
  next.delete(careTeamId)
  collapsedMineTeams.value = next
  const touched = new Set(mineTeamCollapseTouched.value)
  touched.add(careTeamId)
  mineTeamCollapseTouched.value = touched
}

/** 未分组永远置顶；其余组里有逾期的靠前；组内逾期盖过待评估 */
const displayMinePatientGroups = computed(() => {
  const groups = minePatientGroups.value.map((g) => ({
    ...g,
    cards: [...g.cards].sort((a, b) => cardAttentionRank(a) - cardAttentionRank(b)),
  }))
  groups.sort((a, b) => {
    const rank = (g: MinePatientGroup) => {
      if (isUnassignedMineGroup(g)) return 0
      if (g.cards.some((c) => cardHasOverdueTask(c))) return 1
      return 2
    }
    return rank(a) - rank(b)
  })
  return groups
})

/** 批量分配成功后待发卷的上下文 */
const pendingIntakeBatch = ref<{
  peopleIds: string[]
  careTeamName: string
  careTeamId?: string
} | null>(null)
const intakeBatchSendOpen = ref(false)

/** 批量管理工作台 */
const batchServeWorkbenchOpen = ref(false)
const batchServeInitialFilter = ref<'all' | 'stock' | null>(null)

const intakeBatchSendPatients = computed(() => {
  const ids = pendingIntakeBatch.value?.peopleIds || []
  return ids.map((id) => {
    const card = searchResults.value.find((c) => c.peopleId === id)
    return {
      peopleId: id,
      displayName: (card?.displayName || '患者').trim(),
    }
  })
})

function findCardByPeopleId(peopleId: string): PriorityCard | undefined {
  for (const g of minePatientGroups.value) {
    const hit = g.cards.find((c) => c.peopleId === peopleId)
    if (hit) return hit
  }
  return searchResults.value.find((c) => c.peopleId === peopleId)
}

function toBatchServePatient(
  peopleId: string,
  team?: Pick<MinePatientGroup, 'careTeamId' | 'careTeamName'> | null,
): BatchServePatient {
  const card = findCardByPeopleId(peopleId)
  const stage = card ? cardSopStage(card) : 'new'
  const stageLabel =
    stage === 'active'
      ? '日常跟进'
      : stage === 'plan'
        ? '待制定方案'
        : stage === 'review'
          ? '待确认评估'
          : stage === 'new'
            ? '待首诊'
            : '可服务'
  const careTeamId = (team?.careTeamId || card?.careTeamId || '').trim() || undefined
  const rawName = (team?.careTeamName || card?.careTeamName || '').trim()
  const careTeamName = careTeamId
    ? isUnassignedMineGroup({
        careTeamId,
        careTeamName: rawName || '未分组患者',
      })
      ? '公共池'
      : rawName || '未命名组'
    : undefined
  return {
    peopleId,
    displayName: (card?.displayName || '患者').trim(),
    age: card?.age ?? null,
    diseaseLabels: card?.diseaseLabels || [],
    stage: stage === 'unassigned' ? 'other' : stage,
    stageLabel,
    ctaText: card ? cardNodeBadge(card)?.text : undefined,
    careTeamId,
    careTeamName,
  }
}

/** 工作台花名册：全量组内患者，供顶部下拉切换组别 */
const batchServeWorkbenchPatients = computed((): BatchServePatient[] => {
  const out: BatchServePatient[] = []
  const seen = new Set<string>()
  for (const g of minePatientGroups.value) {
    for (const c of g.cards) {
      if (!c.peopleId || seen.has(c.peopleId)) continue
      seen.add(c.peopleId)
      out.push(toBatchServePatient(c.peopleId, g))
    }
  }
  if (out.length) return out
  // 花名册尚未拉到时，退回本批 peopleIds
  const ids = pendingIntakeBatch.value?.peopleIds || []
  return ids.map((id) => toBatchServePatient(id))
})

/** 工作台健管组下拉：全部 + 各组 + 公共池 */
const batchServeTeamOptions = computed((): BatchServeTeamOption[] => {
  const opts: BatchServeTeamOption[] = [
    {
      id: BATCH_SERVE_TEAM_ALL,
      name: '全部患者',
      count: batchServeWorkbenchPatients.value.length,
    },
  ]
  for (const g of minePatientGroups.value) {
    const name = isUnassignedMineGroup(g) ? '公共池' : g.careTeamName || '未命名组'
    opts.push({
      id: g.careTeamId,
      name,
      count: g.cards?.length || 0,
    })
  }
  return opts
})

/**
 * 统计健管组当前真实花名册（含历史已在组内的患者），与左侧列表数字对齐。
 */
function summarizeCareTeamRoster(careTeamId: string | null | undefined) {
  const id = (careTeamId || '').trim()
  const g = id
    ? minePatientGroups.value.find((x) => x.careTeamId === id)
    : null
  const cards = g?.cards || []
  let intake = 0
  let plan = 0
  let follow = 0
  let other = 0
  for (const c of cards) {
    const s = cardSopStage(c)
    if (s === 'new' || s === 'review') intake++
    else if (s === 'plan') plan++
    else if (s === 'active') follow++
    else other++
  }
  return {
    total: cards.length,
    intake,
    plan,
    follow,
    stock: plan + follow,
    other,
  }
}

function openBatchServeWorkbench(opts?: {
  peopleIds?: string[]
  careTeamName?: string | null
  careTeamId?: string | null
  filter?: 'all' | 'stock' | null
}) {
  const ids = opts?.peopleIds?.filter(Boolean) || pendingIntakeBatch.value?.peopleIds || []
  batchServeInitialFilter.value = opts?.filter || 'all'
  // 打开前刷新花名册，保证组别下拉 / Tab 计数与左侧一致
  void searchPatients().finally(() => {
    const rosterIds =
      ids.length > 0
        ? ids
        : minePatientGroups.value.flatMap((g) => g.cards.map((c) => c.peopleId)).filter(Boolean)
    if (!rosterIds.length) {
      ElMessage.info('没有可服务的患者')
      return
    }
    pendingIntakeBatch.value = {
      peopleIds: [...new Set(rosterIds)],
      careTeamName: (opts?.careTeamName || pendingIntakeBatch.value?.careTeamName || '').trim(),
      careTeamId:
        (opts?.careTeamId || pendingIntakeBatch.value?.careTeamId || '').trim() || undefined,
    }
    batchServeWorkbenchOpen.value = true
  })
}

function onBatchServeSendIntake(peopleIds: string[]) {
  batchServeWorkbenchOpen.value = false
  openIntakeBatchSend(peopleIds, pendingIntakeBatch.value?.careTeamName)
  // 发卷后刷新，Tab 数字随状态变化
  void searchPatients()
}

function onBatchServeFocus(peopleId: string) {
  batchServeWorkbenchOpen.value = false
  void selectPatient(peopleId, { autoAsk: true, reason: '批量工作台切入' })
}

/** 存量批量管理：写入会话引导，并打开工作台中第一位患者 */
function onBatchServeFollow(peopleIds: string[]) {
  const ids = [...new Set(peopleIds.filter(Boolean))]
  if (!ids.length) return
  batchServeWorkbenchOpen.value = false
  const team = pendingIntakeBatch.value?.careTeamName || '健管组'
  messages.value.push({
    role: 'assistant',
    content:
      `已圈定 ${ids.length} 位存量/已评估患者（「${team}」）。` +
      '建议按左侧状态逐个跟进：待出方案的生成方案，方案已生效的做日常随访。',
    actions: [
      {
        type: 'FOCUS_PATIENT',
        label: '切入第一位存量患者',
        peopleId: ids[0],
        payload: { autoAsk: true },
      },
      {
        type: 'NAVIGATE',
        path: 'batch-serve-workbench',
        label: '返回批量工作台',
        payload: {
          peopleIds: pendingIntakeBatch.value?.peopleIds || ids,
          careTeamName: team,
          careTeamId: pendingIntakeBatch.value?.careTeamId,
          filter: 'stock',
          batchServe: true,
        },
      },
    ],
    at: nowClock(),
  })
  cacheOrgSession()
  void selectPatient(ids[0]!, { autoAsk: true, reason: '存量批量管理' })
  void scrollToBottom()
}

/** 批量转移组成功：乐观挪组 + 刷新花名册/摘要，工作台 Tab 与人数立刻对齐 */
function onBatchServeTransferred(payload: {
  peopleIds: string[]
  toCareTeamId: string
  toCareTeamName: string
}) {
  const ids = [...new Set((payload.peopleIds || []).filter(Boolean))]
  if (!ids.length) return
  for (const id of ids) {
    rememberTeamAssign(id, payload.toCareTeamId, payload.toCareTeamName)
    optimisticMovePatientToTeam(id, payload.toCareTeamId, payload.toCareTeamName)
  }
  void Promise.all([searchPatients(), loadSummary()])
}

/** 存量批量生成方案：切入第一位并挂方案能力，其余人可返回工作台继续 */
function onBatchServePlan(peopleIds: string[]) {
  const ids = [...new Set(peopleIds.filter(Boolean))]
  if (!ids.length) return
  batchServeWorkbenchOpen.value = false
  const team = pendingIntakeBatch.value?.careTeamName || '健管组'
  messages.value.push({
    role: 'assistant',
    content:
      `已选中 ${ids.length} 位待制定方案/存量患者（「${team}」）。` +
      '请逐个生成管理方案：先切入第一位，点下方「生成方案草稿」；完成后可返回工作台继续下一位。',
    actions: [
      {
        type: 'TRIGGER_CAPABILITY',
        path: 'CARE_PLAN',
        label: '生成方案草稿',
        peopleId: ids[0],
      },
      {
        type: 'NAVIGATE',
        path: 'batch-serve-workbench',
        label: '返回批量工作台',
        payload: {
          peopleIds: pendingIntakeBatch.value?.peopleIds || ids,
          careTeamName: team,
          careTeamId: pendingIntakeBatch.value?.careTeamId,
          filter: 'stock',
          batchServe: true,
        },
      },
    ],
    at: nowClock(),
  })
  cacheOrgSession()
  void selectPatient(ids[0]!, { autoAsk: false, reason: '批量生成方案' }).then(() => {
    stickyCapability.value = 'CARE_PLAN'
  })
  void scrollToBottom()
  void searchPatients()
}

/** 公共池认领改到健管组页，驾驶舱不再打开中间认领表。 */
function careTeamPoolPath(teamId?: string | null) {
  const q = new URLSearchParams({ tab: 'pool' })
  if (teamId) q.set('teamId', teamId)
  return `/workspace/care-teams?${q.toString()}`
}

function openUnassignedInbox() {
  if (needsPrimaryTeam.value) {
    ElMessage.warning('请先创建健管组')
    flashTeamStep()
    return
  }
  void router.push(careTeamPoolPath())
}

/** 左侧「+ 新建组」：打开创建健管组弹窗（支持再建多组） */
function openCreateCareTeamFromList() {
  createCareTeamPresetName.value = null
  createCareTeamOpen.value = true
}

/** 与后端 StaffBizTools.asksCreateCareTeamIntent 对齐：再建/新建健管组（含「建组 健管二组」） */
function asksCreateCareTeamIntent(message: string) {
  const m = message.trim()
  if (!m) return false
  // 问答/说明：不打开创建面板
  if (/^(怎么|如何|怎样|为何|为什么|啥是|什么是)/.test(m)) return false
  if (/建组后|创建组后|创建健管组后|之后怎么|之后如何|是什么意思|干什么的/.test(m)) {
    return false
  }
  // 「建/创建/新建 … 组」即可（可带组名），避免只认整句短口令
  if (/(?:帮我|请|我想|我要|麻烦|去)?(?:再)?(?:建|创建|新建)(?:一个|个)?(?:健管)?组/.test(m)) {
    return true
  }
  return (
    m.includes('再建一个组') ||
    m.includes('再建一个健管组') ||
    m.includes('再创建一个组') ||
    m.includes('再创建一个健管组') ||
    m.includes('再建组') ||
    m.includes('再创建健管组') ||
    m.includes('新建健管组') ||
    m.includes('新建一个健管组') ||
    m.includes('新建组') ||
    m.includes('创建健管组') ||
    m.includes('创建一个健管组') ||
    m.includes('加一个健管组') ||
    m.includes('再开一个组') ||
    m.includes('帮我建组') ||
    m.includes('我要建组') ||
    m.includes('去建组')
  )
}

/** 从「建组 健管二组」「创建健管组 健管二组」等话术提取预填组名；无明确名称时返回 null */
function extractSuggestedCareTeamName(message: string): string | null {
  const m = message.trim()
  if (!m || !asksCreateCareTeamIntent(m)) return null
  const quoted = m.match(
    /(?:再)?(?:建|创建|新建)(?:一个|个)?(?:健管)?组\s*[「『""']([^」』""']+)[」』""']/,
  )
  if (quoted?.[1]?.trim()) return sanitizeSuggestedCareTeamName(quoted[1])
  const named = m.match(
    /(?:名叫|叫作?|名称[是为：:\s]*|名为)\s*[「『""']?([^」』""'\s，,。！？!?]+)[」』""']?/,
  )
  if (named?.[1]?.trim()) {
    const n = sanitizeSuggestedCareTeamName(named[1])
    if (n) return n
  }
  const after = m.match(
    /(?:再)?(?:建|创建|新建)(?:一个|个)?(?:健管)?组\s*[：:，,、]?\s*(.+)$/,
  )
  if (after?.[1]) {
    const n = sanitizeSuggestedCareTeamName(after[1])
    if (n) return n
  }
  const afterShort = m.match(/再建(?:一个)?组\s*[：:，,、]?\s*(.+)$/)
  if (afterShort?.[1]) {
    const n = sanitizeSuggestedCareTeamName(afterShort[1])
    if (n) return n
  }
  return null
}

function sanitizeSuggestedCareTeamName(raw: string): string | null {
  let name = String(raw || '')
    .trim()
    .replace(/^[「『""']+|[」』""']+$/g, '')
    .replace(/^(叫|名叫|叫作|名称是|名称为|名为)/, '')
    .replace(/[。！？!?，,；;]+$/g, '')
    .trim()
  if (!name) return null
  if (/^(吧|啊|呀|呢|吗|嘛|谢谢|一下|一个|帮我|请|的)$/.test(name)) return null
  if (/健管组|创建|新建|再建|分配|患者/.test(name)) return null
  if (name.length > 20) return null
  return name
}

/** 点「帮我看一下今天的待办」：不堆文字，右侧直接列出可跳转事项 */
const todayBoardOpen = ref(false)

const todayBoardItems = computed(() => {
  const items: Array<{ key: string; title: string; detail: string; cta: string; run: () => void }> =
    []
  const overdue = overdueIntakeCards.value
  if (overdue.length > 0) {
    const first = overdue[0]!
    const name = (first.displayName || '患者').trim() || '患者'
    items.push({
      key: 'overdue-intake',
      title: '逾期首诊',
      detail: `【${name}】等患者的首诊评估已逾期，建议优先处理`,
      cta: '打开患者',
      run: () => {
        tab.value = 'mine'
        const team = minePatientGroups.value.find((g) =>
          g.cards.some((c) => c.peopleId === first.peopleId),
        )
        if (team) expandMineTeam(team.careTeamId)
        void selectPatient(first.peopleId, { autoAsk: true, reason: '逾期首诊' })
      },
    })
  }
  const n = unassignedGuideCount.value
  if (n > 0) {
    items.push({
      key: 'unassigned',
      title: '处理未分组',
      detail: `${n} 位患者在左侧「未分组患者」`,
      cta: '打开批量分配',
      run: () => openUnassignedInbox(),
    })
  }
  const intake = intakeReadyCount.value
  if (intake > 0) {
    items.push({
      key: 'intake',
      title: '首诊评估',
      detail: `${intake} 位已入组患者还没做首诊`,
      cta: '去看这些患者',
      run: () => {
        tab.value = 'mine'
        const team = minePatientGroups.value.find(
          (g) =>
            !isUnassignedMineGroup(g) &&
            g.cards.some((c) => (c.badges || []).includes('ONBOARDING')),
        )
        if (!team) return
        expandMineTeam(team.careTeamId)
        void nextTick(() => {
          document
            .querySelector(`[data-care-team-id="${team.careTeamId}"]`)
            ?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
        })
      },
    })
  }
  const urgent = summary.value.urgentCount || 0
  if (urgent > 0) {
    items.push({
      key: 'urgent',
      title: '立即处理',
      detail: `${urgent} 位患者有待办`,
      cta: '查看立即处理',
      run: () => {
        tab.value = 'urgent'
      },
    })
  } else if ((summary.value.overdueCount || 0) > 0) {
    items.push({
      key: 'overdue',
      title: '超期待办',
      detail: `${summary.value.overdueCount} 项已超期`,
      cta: '查看立即处理',
      run: () => {
        tab.value = 'urgent'
      },
    })
  }
  return items
})

const showTodayBoard = computed(() => !focus.value && todayBoardOpen.value)
const showDraftInbox = computed(() => !focus.value && !showTodayBoard.value && draftInbox.value.length > 0)

function openTodayBoard() {
  todayBoardOpen.value = true
  const exists = threadMessages.value.some(
    (m) => m.role === 'assistant' && (m.content || '').includes('正在为您调出今日待办'),
  )
  if (exists) {
    void scrollToBottom()
    return
  }
  const items = todayBoardItems.value
  const hasItems = items.length > 0
  // 气泡也挂跳转按钮：右栏收起/窄屏时仍可点；与右侧列表同一套 run
  const actions: AgentAction[] = items.map((item) => ({
    type: 'TODAY_BOARD',
    path: item.key,
    label: item.cta || item.title,
  }))
  messages.value.push({
    role: 'assistant',
    content: hasItems
      ? '好的，正在为您调出今日待办。右侧与下方均可直接跳转。'
      : '好的，正在为您调出今日待办。今天没有必须马上处理的事项，可以从左侧名单点一位患者开始。',
    intent: 'ORG_CHAT_TODAY_BOARD',
    actions: actions.length ? actions : undefined,
    at: nowClock(),
  })
  cacheOrgSession()
  void scrollToBottom()
}

function openIntakeBatchSend(peopleIds: string[], careTeamName?: string | null) {
  const ids = [...new Set(peopleIds.filter(Boolean))]
  if (!ids.length) {
    ElMessage.info('没有可发卷的患者')
    return
  }
  pendingIntakeBatch.value = {
    peopleIds: ids,
    careTeamName: (careTeamName || pendingIntakeBatch.value?.careTeamName || '').trim(),
  }
  intakeBatchSendOpen.value = true
}

function onIntakeBatchSent(payload: { count: number; mode: 'wechat' | 'list' | 'qr' }) {
  const n = payload.count
  const modeHint =
    payload.mode === 'wechat'
      ? '微信话术'
      : payload.mode === 'qr'
        ? '问卷二维码'
        : '链接清单'
  messages.value.push({
    role: 'assistant',
    content:
      `已为您准备好 ${n} 份首诊问卷（通过${modeHint}发出）。` +
      '系统已开始关注填写进度；一旦有患者提交，我会立刻提醒您查看用户画像。' +
      (unassignedGuideCount.value > 0
        ? ` 另外还剩 ${unassignedGuideCount.value} 位未分组，需要的话我可以继续帮您处理。`
        : ''),
    actions:
      unassignedGuideCount.value > 0
        ? [{ type: 'SET_COCKPIT_TAB', path: 'mine', label: '继续处理未分组' }]
        : [{ type: 'SET_COCKPIT_TAB', path: 'mine', label: '查看我的患者' }],
    at: nowClock(),
  })
  cacheOrgSession()
  void scrollToBottom()
}

async function onUnassignedBatchAssigned(payload: {
  peopleIds: string[]
  careTeamId: string
  careTeamName: string
}) {
  tab.value = 'mine'
  searchKeyword.value = ''
  onboardingArchiveDone.value = true
  pendingIntakeBatch.value = {
    peopleIds: payload.peopleIds,
    careTeamName: payload.careTeamName || '',
    careTeamId: payload.careTeamId || undefined,
  }
  if (payload.careTeamId) {
    for (const pid of payload.peopleIds) {
      rememberTeamAssign(pid, payload.careTeamId, payload.careTeamName)
      optimisticMovePatientToTeam(pid, payload.careTeamId, payload.careTeamName)
    }
    expandMineTeam(payload.careTeamId)
    // 大组默认只露前 10 张，避免一次渲染百人
    mineTeamCardLimit.value = {
      ...mineTeamCardLimit.value,
      [payload.careTeamId]: MINE_TEAM_CARD_PAGE,
    }
  }
  // 强制刷新左栏：未分组数字下降、目标组人数上升；并展开目标组让用户立刻看见
  await Promise.all([loadSummary(), searchPatients(), loadPriority()])
  applyRecentTeamAssignOverrides()
  if (payload.careTeamId) {
    await nextTick()
    document
      .querySelector(`[data-care-team-id="${payload.careTeamId}"]`)
      ?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
  }
  const remain = unassignedGuideCount.value
  const n = payload.peopleIds.length
  const team = payload.careTeamName || '健管组'
  // 组内真实花名册（含历史患者），与左侧「健管一组 (N人)」对齐
  const teamStats = summarizeCareTeamRoster(payload.careTeamId)
  const teamPeopleIds =
    minePatientGroups.value.find((x) => x.careTeamId === payload.careTeamId)?.cards.map(
      (c) => c.peopleId,
    ) || payload.peopleIds
  const bulk = n >= 5
  const actions: AgentAction[] = []
  if (bulk) {
    // ≥5 人：汇总看板 + 批量工作台 / 发卷 / 存量，不逐人挂姓名 chip
    actions.push({
      type: 'NAVIGATE',
      path: 'batch-serve-workbench',
      label: ` 去服务这批患者`,
      payload: {
        peopleIds: teamPeopleIds,
        careTeamName: team,
        careTeamId: payload.careTeamId,
        batchServe: true,
      },
    })
    actions.push({
      type: 'CALL_API',
      path: 'BATCH_COPY_INTAKE_LINKS',
      label: ' 批量发送首诊问卷',
      payload: { peopleIds: payload.peopleIds, careTeamName: team },
    })
    if (teamStats.stock > 0) {
      actions.push({
        type: 'NAVIGATE',
        path: 'batch-serve-workbench',
        label: ' 批量处理存量患者',
        payload: {
          peopleIds: teamPeopleIds,
          careTeamName: team,
          careTeamId: payload.careTeamId,
          filter: 'stock',
          batchServe: true,
        },
      })
    }
  } else {
    actions.push({
      type: 'NAVIGATE',
      path: 'batch-serve-workbench',
      label: ` 去服务这 ${n} 位患者`,
      payload: {
        peopleIds: teamPeopleIds,
        careTeamName: team,
        careTeamId: payload.careTeamId,
        batchServe: true,
      },
    })
    actions.push({
      type: 'CALL_API',
      path: 'BATCH_COPY_INTAKE_LINKS',
      label: '批量发送问卷链接',
      payload: { peopleIds: payload.peopleIds, careTeamName: team },
    })
  }
  if (remain > 0) {
    actions.push({ type: 'SET_COCKPIT_TAB', path: 'mine', label: '继续处理未分组' })
  } else {
    actions.push({ type: 'SET_COCKPIT_TAB', path: 'mine', label: '查看我的患者' })
  }
  const teamTotal = teamStats.total || n
  const summaryBoard =
    `\n\n目前「${team}」总共有 ${teamTotal} 人` +
    (teamTotal > n ? '（含历史患者）' : '') +
    `。其中待首诊 ${teamStats.intake} 人，待制定方案 ${teamStats.plan} 人，日常跟进 ${teamStats.follow} 人。` +
    (teamStats.other > 0 ? `另有其他 ${teamStats.other} 人。` : '')
  messages.value.push({
    role: 'assistant',
    content:
      `太棒了！刚才成功分配了 ${n} 位患者。` +
      summaryBoard +
      (remain > 0 ? `还剩 ${remain} 位未分组。` : '') +
      (bulk
        ? '\n\n请用下方批量入口处理，避免逐个点开。也可打开「批量管理工作台」多选后统一发卷。'
        : '接下来您可以直接切入服务，或批量发首诊问卷链接。'),
    actions,
    at: nowClock(),
  })
  cacheOrgSession()
  void scrollToBottom()
}

async function loadBriefing(force = false) {
  if (!force) {
    // 浏览器刷新：优先拉服务端已落库会话，不被本地半截缓存盖掉
    const restored = await restoreSession(null, { preferServer: true })
    if (restored) {
      collapseBriefingForEmptyStarters()
      return
    }
  }
  try {
    const res = force
      ? await api<{ data: Briefing }>('/api/b/v1/cockpit/briefing/refresh', { method: 'POST' })
      : await api<{ data: Briefing }>('/api/b/v1/cockpit/briefing')
    const b = res.data
    const actions: AgentAction[] = [
      ...(b.actions || []).map(
        (a): AgentAction => ({
          type: a.type || 'FOCUS_PATIENT',
          label: a.label,
          peopleId: a.peopleId,
          ...(a.path ? { path: a.path } : {}),
          ...(a.payload ? { payload: a.payload } : {}),
        }),
      ),
      { type: 'REFRESH', label: '刷新今日建议' },
    ]
    const content = sanitizeBriefingText(b.text)
    if (force || messages.value.length === 0) {
      messages.value = [
        {
          role: 'system',
          kind: 'briefing',
          content,
          at: nowClock(),
          actions,
          streaming: false,
        },
      ]
      await persistVisibleMessage(null, content, actions, 'briefing')
    }
  } catch (e) {
    messages.value = [
      {
        role: 'system',
        kind: 'briefing',
        content: isColdStart.value
          ? '今日简报暂时不可用。请点下方卡片建档，或直接把客户信息发给我。'
          : '今日简报暂时不可用，请查看左侧优先名单。',
        at: nowClock(),
        streaming: false,
      },
    ]
    ElMessage.warning(e instanceof Error ? e.message : '简报加载失败')
  } finally {
    // 空态有引导卡时收起简报，避免与「点下方卡片」文案双重啰嗦；用户点刷新后仍可手动展开
    if (!force) collapseBriefingForEmptyStarters()
    // 简报/会话回填可能冲掉本地欢迎，补回缓存（UI 静态气泡不依赖此）
    ensureZeroTeamWelcome()
  }
}

function collapseBriefingForEmptyStarters() {
  // 日常登录简报即「今日工作播报」，默认展开；仅冷启动空会话收起，避免与左侧新手步骤打架
  if (isColdStart.value && showEmptyStarters.value) briefingCollapsed.value = true
}

type SessionBundlePayload = {
  sessionId: string
  status?: string
  messages?: Array<{
    id: string
    role: string
    content: string
    actions?: AgentAction[]
    createdAt?: string
  }>
}

function revokeMessageBlobs() {
  for (const m of messages.value) {
    if (m.imageUrl) URL.revokeObjectURL(m.imageUrl)
    if (m.ocrReview?.imageUrl) URL.revokeObjectURL(m.ocrReview.imageUrl)
  }
}

function applySessionBundle(
  bundle: SessionBundlePayload,
  peopleId: string | null,
  opts?: { force?: boolean },
) {
  if (peopleId) patientSessionId.value = bundle.sessionId
  else orgSessionId.value = bundle.sessionId
  sessionStatus.value = bundle.status || 'ACTIVE'
  const mapped = (bundle.messages || []).map((m) => {
    const r = (m.role || '').toLowerCase()
    const role: ChatMessage['role'] =
      r === 'user' ? 'user' : r === 'system' ? 'system' : 'assistant'
    const row: ChatMessage = {
      role,
      content: m.content,
      at: m.createdAt ? String(m.createdAt).slice(11, 16) : nowClock(),
      actions: m.actions?.length ? m.actions : undefined,
      chatExtract: chatExtractFromActions(m.actions) || undefined,
    }
    // 服务端未存 kind：用简报启发式回填，避免「已切换焦点」进简报槽
    if (role === 'system') {
      row.kind = isBriefingLike(row) ? 'briefing' : 'notice'
    }
    return row
  })
  const incoming = dropOrphanUserTurns(
    collapseDuplicateOverdueIntakeGuides(collapseDuplicateBriefings(mapped)),
  )
  const force = !!opts?.force
  if (peopleId) {
    const prev = patientSessionCache.get(peopleId)
    // 服务端尚未落全助手回复时，不要用「仅用户多条」覆盖本地更完整的缓存
    if (!force && prev && !isSessionAtLeastAsRich(incoming, dropOrphanUserTurns(prev.messages))) {
      patientSessionId.value = bundle.sessionId || prev.sessionId
      sessionStatus.value = bundle.status || prev.status || 'ACTIVE'
      messages.value = dropOrphanUserTurns(cloneCacheMessages(prev.messages))
      restoreLiveIntakeCheckpoint()
      return
    }
    messages.value = incoming
    patientSessionCache.set(peopleId, {
      sessionId: bundle.sessionId,
      status: sessionStatus.value,
      messages: snapshotMessages(),
    })
    restoreLiveIntakeCheckpoint()
    return
  }
  const prev = ensureOrgSessionCache()
  if (!force && prev && !isSessionAtLeastAsRich(incoming, dropOrphanUserTurns(prev.messages))) {
    orgSessionId.value = bundle.sessionId || prev.sessionId
    sessionStatus.value = bundle.status || prev.status || 'ACTIVE'
    messages.value = dropOrphanUserTurns(cloneCacheMessages(prev.messages))
    prev.sessionId = orgSessionId.value
    prev.status = sessionStatus.value
    prev.messages = snapshotMessages()
    writeOrgCacheToStorage(prev)
    restoreLiveIntakeCheckpoint()
    return
  }
  messages.value = incoming
  orgSessionCache = {
    sessionId: bundle.sessionId,
    status: sessionStatus.value,
    messages: snapshotMessages(),
  }
  writeOrgCacheToStorage(orgSessionCache)
  restoreLiveIntakeCheckpoint()
}

/** 恢复可见会话；有历史则写入 messages 并返回 true */
async function restoreSession(
  peopleId: string | null,
  opts?: { preferServer?: boolean },
): Promise<boolean> {
  const seq = focusSwitchSeq
  const expectPeopleId = peopleId
  try {
    const q = peopleId ? `?peopleId=${encodeURIComponent(peopleId)}` : ''
    const res = await api<{ data: SessionBundlePayload }>(`/api/b/v1/agent/sessions/current${q}`)
    if (seq !== focusSwitchSeq) return false
    if (expectPeopleId) {
      if (focusPeopleId.value !== expectPeopleId) return false
    } else if (focusPeopleId.value) {
      return false
    }
    const bundle = res.data
    // 刷新进页：以服务端为准；焦点切换中：允许本地更完整缓存优先
    applySessionBundle(bundle, peopleId, { force: !!opts?.preferServer })
    const hasThread =
      countThreadMessages(messages.value) > 0 || !!(bundle.messages && bundle.messages.length > 0)
    if (!hasThread) return false
    await scrollToBottom()
    return true
  } catch {
    return false
  }
}

function formatSessionTime(iso?: string) {
  if (!iso) return ''
  const s = String(iso).replace('T', ' ')
  return s.length >= 16 ? s.slice(5, 16) : s
}

function sessionStatusLabel(status?: string) {
  return (status || '').toUpperCase() === 'ACTIVE' ? '进行中' : '已归档'
}

async function openHistory() {
  historyOpen.value = true
  await loadHistoryList()
}

async function loadHistoryList() {
  historyLoading.value = true
  try {
    const peopleId = focusPeopleId.value
    const q = peopleId
      ? `?peopleId=${encodeURIComponent(peopleId)}&limit=30`
      : '?limit=30'
    const res = await api<{ data: SessionSummaryRow[] }>(`/api/b/v1/agent/sessions${q}`)
    historyRows.value = res.data || []
  } catch (e) {
    historyRows.value = []
    ElMessage.error(e instanceof Error ? e.message : '加载历史会话失败')
  } finally {
    historyLoading.value = false
  }
}

async function openHistorySession(row: SessionSummaryRow) {
  if (historyBusy.value || sending.value) return
  historyBusy.value = true
  try {
    const res = await api<{ data: SessionBundlePayload }>(
      `/api/b/v1/agent/sessions/${encodeURIComponent(row.sessionId)}`,
    )
    revokeMessageBlobs()
    applySessionBundle(res.data, focusPeopleId.value, { force: true })
    historyOpen.value = false
    await scrollToBottom()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '打开会话失败')
  } finally {
    historyBusy.value = false
  }
}

/** 方案 R：SSE 异常结束后从会话找回已落库结果 */
async function reloadCurrentAgentSession() {
  const peopleId = focusPeopleId.value
  const id = peopleId ? patientSessionId.value : orgSessionId.value
  if (!id) {
    ElMessage.info('当前没有可刷新的会话')
    return
  }
  try {
    const res = await api<{ data: SessionBundlePayload }>(
      `/api/b/v1/agent/sessions/${encodeURIComponent(id)}`,
    )
    revokeMessageBlobs()
    applySessionBundle(res.data, peopleId, { force: true })
    await scrollToBottom()
    ElMessage.success('已刷新会话')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '刷新会话失败')
  }
}

/** 新建会话：归档当前 ACTIVE，开启空白会话 */
async function startNewChat() {
  if (sending.value || historyBusy.value) return
  historyBusy.value = true
  try {
    const peopleId = focusPeopleId.value
    const res = await api<{ data: SessionBundlePayload }>('/api/b/v1/agent/sessions/new', {
      method: 'POST',
      body: JSON.stringify({ peopleId: peopleId || undefined }),
    })
    revokeMessageBlobs()
    applySessionBundle(res.data, peopleId, { force: true })
    historyOpen.value = false
    briefingCollapsed.value = false
    if (!peopleId) {
      await loadBriefing(true)
    } else {
      messages.value.push({
        role: 'system',
        kind: 'notice',
        content: '已开启新会话，可继续提问。',
      })
    }
    ElMessage.success('已新建会话')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '新建会话失败')
  } finally {
    historyBusy.value = false
  }
}

/** 将当前归档会话重新激活 */
async function resumeArchivedSession() {
  const id = sessionId.value
  if (!id || historyBusy.value) return
  historyBusy.value = true
  try {
    const res = await api<{ data: SessionBundlePayload }>(
      `/api/b/v1/agent/sessions/${encodeURIComponent(id)}/resume`,
      { method: 'POST' },
    )
    applySessionBundle(res.data, focusPeopleId.value, { force: true })
    ElMessage.success('已继续该会话')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '继续会话失败')
  } finally {
    historyBusy.value = false
  }
}

async function persistVisibleMessage(
  peopleId: string | null,
  content: string,
  actions: AgentAction[] | undefined,
  kind: 'briefing' | 'receipt' | 'guide',
) {
  try {
    const res = await api<{ data: { sessionId: string } }>('/api/b/v1/agent/sessions/current/messages', {
      method: 'POST',
      body: JSON.stringify({
        peopleId: peopleId || undefined,
        sessionId: peopleId ? patientSessionId.value : orgSessionId.value,
        content,
        kind,
        actions: actions || [],
      }),
    })
    if (peopleId) patientSessionId.value = res.data.sessionId
    else orgSessionId.value = res.data.sessionId
  } catch {
    // 持久化失败不阻断主流程
  }
}

/** 拦截旧「红人」标签词；应用具体依从/风险事实，不用该口径 */
function sanitizeBriefingText(text?: string) {
  const raw = (text || '').trim()
  if (!raw) {
    return isColdStart.value
      ? '今日简报暂时不可用。请点下方卡片建档，或直接把客户信息发给我。'
      : '今日简报暂时不可用，请查看左侧优先名单或顶栏待办。'
  }
  if (/红人|红标|依从红|红灯患者/.test(raw)) {
    return isColdStart.value
      ? '请点下方卡片开始建档，或直接把客户信息发给我。'
      : '今日请以左侧优先名单与顶栏待办/超期为准安排工作；点选患者即可带入对话处理。'
  }
  return raw
}

async function loadFocus(peopleId: string) {
  focusLoading.value = true
  try {
    const res = await api<{ data: Focus }>(`/api/b/v1/cockpit/focus/${peopleId}`)
    focus.value = res.data
    // 刚分配成功、接口尚滞后：立刻用乐观补丁盖住「未分组 / 去分组」
    const recent = recentTeamAssignByPeople.value.get(peopleId)
    if (
      recent &&
      Date.now() - recent.at <= RECENT_ASSIGN_TTL_MS &&
      (!focus.value?.careTeamId ||
        focus.value.needsCareTeamAssign === true ||
        (focus.value.serviceStageCode || '').toUpperCase() === 'TEAM_ASSIGN')
    ) {
      patchFocusAfterAssign(peopleId, recent.careTeamId, recent.careTeamName)
    }
    // 首诊等多在新标签办结：焦点刷新后把已关闭任务的气泡按钮变灰
    retireCompletedTaskActions(peopleId, focus.value?.openTasks || [])
    retireSettledReportReviewActions(
      peopleId,
      focus.value?.pendingDrafts || [],
      focus.value?.openTasks || [],
    )
    retireAbsentCarePlanDraftActions(peopleId, focus.value?.pendingDrafts || [])
  } catch (e) {
    focus.value = null
    ElMessage.error(e instanceof Error ? e.message : '加载患者快照失败')
  } finally {
    focusLoading.value = false
  }
}

/** 根据焦点快照给出「立刻下一步」文案与按钮（本地规则；以 serviceStageCode 为主） */
function resolveFocusNextStep(f: Focus): { content: string; actions: AgentAction[] } {
  const name = f.displayName || '该患者'
  const pid = f.peopleId
  const tasks = f.openTasks || []
  const drafts = f.pendingDrafts || []
  const stage = (f.serviceStageCode || '').toUpperCase()
  const needTeam =
    stage === 'TEAM_ASSIGN' ||
    f.needsCareTeamAssign === true ||
    (!f.careTeamId && f.needsCareTeamAssign !== false)

  const onboarding = tasks.find(
    (t) =>
      (t.taskType || '').toUpperCase() === 'FOLLOW_UP' &&
      String(t.followupType || '').toUpperCase() === 'ONBOARDING',
  )
  const planDraft = drafts.find((d) => d.kind === 'CARE_PLAN')
  const reportDraft = drafts.find((d) => d.kind === 'REPORT')
  const hasPlanTask = tasks.some((t) =>
    ['PLAN_CREATE', 'PLAN_REVIEW'].includes((t.taskType || '').toUpperCase()),
  )
  const hasReportTask = tasks.some((t) => (t.taskType || '').toUpperCase() === 'REPORT_REVIEW')
  const awaitingConfirm = isIntakeAwaitingStaffConfirm(f)

  // 标准路径：建档 → 分组 → 首诊评估 → 制定方案 → 日常跟进 → 定期报告 → 阶段总结 → 结束
  // 患者已交卷待确认：压过「制定方案」话术，避免误导先出方案
  if (awaitingConfirm && !needTeam) {
    return {
      content: `「${name}」已提交初步评估。请打开问卷与患者沟通核对，按需补全后「确认并提交评估」——确认前不要直接出方案。`,
      actions: [
        { type: 'OPEN_INTAKE_CONFIRM', label: '打开问卷并确认', peopleId: pid },
        { type: 'OPEN_INTAKE_DETAIL', label: '只看已交卷', peopleId: pid },
      ],
    }
  }

  if (needTeam) {
    // 未分组但已有方案草稿：兼顾「可先出初版方案」卖点与 SOP 分组
    if (planDraft) {
      const bits: string[] = []
      if (f.age != null) bits.push(`${f.age}岁`)
      if (f.gender === 'MALE') bits.push('男')
      else if (f.gender === 'FEMALE') bits.push('女')
      if (f.diseaseLabels?.length) bits.push(f.diseaseLabels.slice(0, 2).join('/'))
      const profile = bits.length ? `（${bits.join('/')}）` : ''
      return {
        content:
          `您好，选中的患者「${name}」目前处于未分组状态。` +
          `系统已根据他的基础信息${profile}为您生成了一份初步管理方案。` +
          '您可以先去右侧审阅方案，或者先为他分配健管组以开启首诊。',
        actions: [
          { type: 'NAVIGATE', path: 'join-care-team', label: '去分配健管组', peopleId: pid },
          {
            type: 'OPEN_SHEET',
            path: planDraft.sheetMode || 'care-plan',
            label: '去审阅初步方案',
            peopleId: pid,
          },
        ],
      }
    }
    return {
      content:
        `您好，选中的患者「${name}」目前处于未分组状态。` +
        '根据标准流程，需要先为他分配健管组才能开始首诊。需要我帮您打开分配弹窗吗？',
      actions: [
        { type: 'NAVIGATE', path: 'join-care-team', label: '立即分配健管组', peopleId: pid },
      ],
    }
  }

  if (stage === 'INTAKE' || onboarding) {
    const overdue = !!onboarding?.overdue
    const days = overdue ? overdueDayCount(onboarding?.dueAt) : 0
    if (overdue) return overdueIntakeNudge(name, pid, days)
    return {
      content: `您好，「${name}」可以开始首诊评估了。做完即可进入制定方案。需要我现在为您打开问卷吗？`,
      actions: [
        {
          type: 'OPEN_SHEET',
          path: 'intake',
          label: '开始首诊评估',
          peopleId: pid,
        },
        {
          type: 'CALL_API',
          path: 'COPY_INTAKE_LINK',
          label: '生成链接发给患者',
          peopleId: pid,
        },
      ],
    }
  }

  if (stage === 'CARE_PLAN' || planDraft || hasPlanTask) {
    if (planDraft) {
      return {
        content: `正在为「${name}」服务。当前环节「制定方案」：有一份方案草稿待你确认。`,
        actions: [
          {
            type: 'OPEN_SHEET',
            path: planDraft.sheetMode || 'care-plan',
            label: planDraft.actionLabel || '审阅方案',
            peopleId: pid,
          },
        ],
      }
    }
    return {
      content: `正在为「${name}」服务。当前环节「制定方案」，建议生成管理方案草稿。`,
      actions: [
        { type: 'TRIGGER_CAPABILITY', path: 'CARE_PLAN', label: '生成方案草稿', peopleId: pid },
      ],
    }
  }

  if (stage === 'PERIODIC_REPORT' || stage === 'STAGE_SUMMARY' || reportDraft || hasReportTask) {
    const label = stage === 'STAGE_SUMMARY' ? '阶段总结' : '定期报告'
    if (reportDraft) {
      return {
        content: `正在为「${name}」服务。当前环节「${label}」：有报告草稿待审阅。`,
        actions: [
          {
            type: 'OPEN_SHEET',
            path: reportDraft.sheetMode || 'reports',
            label: reportDraft.actionLabel || '审阅报告',
            peopleId: pid,
          },
        ],
      }
    }
    return {
      content: `正在为「${name}」服务。当前环节「${label}」，可生成报告点评。`,
      actions: [
        {
          type: 'TRIGGER_CAPABILITY',
          path: 'REPORT_SUMMARY',
          label: '生成报告点评',
          peopleId: pid,
        },
      ],
    }
  }

  if (stage === 'ENDED') {
    return {
      content: `正在为「${name}」服务。当前环节「结束」：本周期服务已走完，可继续服务下一位患者。`,
      actions: [
        { type: 'NAVIGATE', path: 'clear-focus', label: '返回工作台', peopleId: pid },
        { type: 'SET_COCKPIT_TAB', path: 'mine', label: '查看我的患者' },
      ],
    }
  }

  // FOLLOWUP / 默认：日常跟进
  const topTask = tasks[0]
  if (topTask) {
    const label = topTask.taskTypeLabel || '待办'
    return {
      content: `正在为「${name}」服务。当前环节「日常跟进」，有待办「${label}」${topTask.overdue ? '（已超期）' : ''}，可先处理。`,
      actions: [
        { type: 'OPEN_SHEET', path: 'followups', label: '立即创建首次随访', peopleId: pid },
        {
          type: 'TRIGGER_CAPABILITY',
          path: 'GENERAL_CHAT',
          label: `请根据「${label}」待办，写一段给「${name}」的随访话术`,
          peopleId: pid,
        },
      ],
    }
  }

  return {
    content: `正在为「${name}」服务。当前环节「${f.serviceStageLabel || '日常跟进'}」。建议先创建首次随访，把方案落地动作对齐。`,
    actions: [
      { type: 'OPEN_SHEET', path: 'followups', label: '立即创建首次随访', peopleId: pid },
      {
        type: 'TRIGGER_CAPABILITY',
        path: 'GENERAL_CHAT',
        label: `请帮我写一段给「${name}」的回访话术`,
        peopleId: pid,
      },
    ],
  }
}

function threadHasUnassignedGuide(displayName?: string | null) {
  const display = (displayName || '').trim()
  return messages.value.some(
    (m) =>
      m.role === 'assistant' &&
      typeof m.content === 'string' &&
      m.content.includes('未分组') &&
      (!display || m.content.includes(display)),
  )
}

function focusOverdueIntake(f: Focus | null | undefined): { overdue: boolean; days: number } {
  if (!f) return { overdue: false, days: 0 }
  const onboarding = (f.openTasks || []).find(
    (t) =>
      (t.taskType || '').toUpperCase() === 'FOLLOW_UP' &&
      String(t.followupType || '').toUpperCase() === 'ONBOARDING' &&
      t.overdue,
  )
  if (!onboarding) return { overdue: false, days: 0 }
  return { overdue: true, days: overdueDayCount(onboarding.dueAt) }
}

function overdueIntakeNudge(
  name: string,
  peopleId: string,
  days: number,
): { content: string; actions: AgentAction[] } {
  const dayBit = days > 0 ? ` ${days} 天` : ''
  return {
    content:
      `您好！【${name}】的首诊评估已逾期${dayBit}。这会影响后续的方案制定。需要我现在为您打开首诊问卷，或者生成一份问卷链接发给患者吗？`,
    actions: [
      { type: 'OPEN_SHEET', path: 'intake', label: '立即开始首诊代填', peopleId },
      { type: 'CALL_API', path: 'COPY_INTAKE_LINK', label: '生成链接发给患者', peopleId },
    ],
  }
}

function stripOrgStandbyMessages() {
  messages.value = messages.value.filter((m) => {
    if (m.role === 'user') return true
    if (m.kind === 'briefing' || isBriefingLike(m)) return false
    const text = m.content || ''
    return !/等待分组|未分组的人已经列在左侧|位患者未分组|还没分配健管组|未分组患者/.test(text)
  })
}

function hasFreshOverdueIntakePrompt(name: string) {
  // 含历史误存的 receipt（system/notice、无按钮）：只要文案在就不重复追加
  return messages.value.some((m) => {
    const text = m.content || ''
    if (!isOverdueIntakeGuideText(text)) return false
    return !name || text.includes(`【${name}】`) || text.includes(name)
  })
}

/**
 * 点中已逾期首诊的患者：清掉机构「未分组」开场，立刻换成这张办理卡。
 * 已有这张卡则不重复追加。
 */
function ensureOverdueIntakeTurn(peopleId: string, name: string): boolean {
  const card = searchResults.value.find((c) => c.peopleId === peopleId)
  const fromFocus = focusOverdueIntake(focus.value)
  const fromCard = !!(card && overdueIntakeHeadline(card))
  if (!fromCard && !fromFocus.overdue) return false

  if (hasFreshOverdueIntakePrompt(name)) {
    stripOrgStandbyMessages()
    // 旧 receipt 无按钮：就地升级为可点击引导，且不再落库刷屏
    const existing = messages.value.find(
      (m) =>
        isOverdueIntakeGuideText(m.content) &&
        (m.content || '').includes(name),
    )
    if (existing && !(existing.actions || []).some((a) => a.path === 'COPY_INTAKE_LINK')) {
      const days = fromFocus.overdue ? fromFocus.days : card ? overdueIntakeDayCount(card) : 0
      const step = overdueIntakeNudge(name, peopleId, days)
      existing.role = 'assistant'
      existing.kind = undefined
      existing.content = step.content
      existing.actions = step.actions
      existing.intent = 'ORG_CHAT_OVERDUE_INTAKE'
      messages.value = collapseDuplicateOverdueIntakeGuides(messages.value)
      cachePatientSession(peopleId)
      void persistVisibleMessage(peopleId, step.content, step.actions, 'guide')
    } else {
      messages.value = collapseDuplicateOverdueIntakeGuides(messages.value)
      cachePatientSession(peopleId)
    }
    return true
  }

  const days = fromFocus.overdue ? fromFocus.days : card ? overdueIntakeDayCount(card) : 0
  const step = overdueIntakeNudge(name, peopleId, days)
  const hasUser = messages.value.some((m) => m.role === 'user')
  if (!hasUser) {
    messages.value = []
  } else {
    stripOrgStandbyMessages()
    messages.value = messages.value.filter((m) => {
      if (typeof m.content !== 'string') return true
      return !(
        (m.content.includes(name) || m.content.includes(`【${name}】`)) &&
        isOverdueIntakeGuideText(m.content)
      )
    })
  }
  messages.value.push({
    role: 'assistant',
    content: step.content,
    actions: step.actions,
    at: nowClock(),
    intent: 'ORG_CHAT_OVERDUE_INTAKE',
  })
  cachePatientSession(peopleId)
  // guide：保留按钮；同会话覆盖旧引导，避免 receipt 刷屏
  void persistVisibleMessage(peopleId, step.content, step.actions, 'guide')
  lastAutoAskAt.value[peopleId] = Date.now()
  return true
}

function pushFocusNextStepNudge(peopleId: string) {
  const f = focus.value
  if (!f || f.peopleId !== peopleId) return
  const step = resolveFocusNextStep(f)
  const row: ChatMessage = {
    role: 'assistant',
    content: step.content,
    actions: step.actions,
    at: new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' }),
  }
  messages.value.push(row)
  cachePatientSession(peopleId)
  // 落库且保留按钮；勿用 receipt（会丢 actions 并在每次点卡时重复追加）
  void persistVisibleMessage(peopleId, step.content, step.actions, 'guide')
}

function firstMinePeopleId(): string | null {
  const card = searchResults.value[0]
  return card?.peopleId || focusPeopleId.value || null
}

function firstMineDisplayName(): string {
  const card = searchResults.value[0]
  return (card?.displayName || focus.value?.displayName || '这位患者').trim()
}

/** 左侧清单步骤 CTA：与中间 Agent 对齐，避免「左侧已完成、对话还在催建档」 */
function runOnboardingStep(stepKey: 'team' | 'archive' | 'intake') {
  if (stepKey === 'team') {
    if (needsPrimaryTeam.value) {
      createCareTeamPresetName.value = null
      createCareTeamOpen.value = true
      return
    }
    ElMessage.success('健管组已就绪，可以录入患者了')
    return
  }
  if (stepKey === 'archive') {
    if (needsPrimaryTeam.value) {
      ElMessage.info('请先创建健管组')
      return
    }
    if (onboardingHasMyPatient.value) {
      const pid = firstMinePeopleId()
      const name = firstMineDisplayName()
      if (!pid) {
        openCreateArchiveDrawer(null)
        return
      }
      messages.value.push({
        role: 'assistant',
        content:
          `「${name}」已在您名下。录入体检/检验：点「去单据录入」传化验单照片，或点「手动录入」在右侧填指标。`,
        actions: [
          { type: 'NAVIGATE', path: 'ocr-upload', label: '去单据录入', peopleId: pid },
          { type: 'OPEN_SHEET', path: 'observations', label: '手动录入', peopleId: pid },
          { type: 'TRIGGER_CAPABILITY', path: 'CREATE_ARCHIVE', label: '新建患者' },
        ],
        at: nowClock(),
      })
      void selectPatient(pid, { autoAsk: false })
      cacheOrgSession()
      void scrollToBottom()
      return
    }
    messages.value.push({
      role: 'assistant',
      content:
        '好的，建档表单已为您打开。请直接在右侧填写，完成后点击右下角「确认创建」即可。',
      actions: [
        { type: 'NAVIGATE', path: 'create-archive', label: '新建患者档案' },
      ],
      at: nowClock(),
    })
    openCreateArchiveDrawer(null)
    cacheOrgSession()
    void scrollToBottom()
    return
  }
  if (stepKey === 'intake') {
    if (!onboardingHasMyPatient.value) {
      ElMessage.info('请先录入第一位患者')
      return
    }
    // 有患者但未入组：第三步 CTA 引导先分组
    if (!onboardingHasAssignedPatient.value) {
      const pid = focusPeopleId.value || firstMinePeopleId()
      const name =
        (focus.value?.displayName || '').trim() ||
        firstMineDisplayName() ||
        '该患者'
      if (!pid) {
        ElMessage.info('请先从左侧点选一位患者')
        return
      }
      if (pid !== focusPeopleId.value) {
        void selectPatient(pid, { autoAsk: false }).then(() => openAssignCareTeamFor(pid, name, null))
      } else {
        openAssignCareTeam()
      }
      return
    }
    const pid = firstMinePeopleId()
    const name = firstMineDisplayName()
    if (!pid) return
    messages.value.push({
      role: 'assistant',
      content: `「${name}」可以做首诊评估了。点下方打开首诊，按问卷推进即可。`,
      actions: [
        { type: 'OPEN_SHEET', path: 'intake', label: '打开首诊评估', peopleId: pid },
        { type: 'FOCUS_PATIENT', label: `切入「${name}」`, peopleId: pid, payload: { autoAsk: false } },
      ],
      at: nowClock(),
    })
    void selectPatient(pid, { autoAsk: false }).then(() => openIntakeSheet(pid))
    cachePatientSession(pid)
    void scrollToBottom()
  }
}

/** 建组成功后第二步高亮脉冲，引导视线 */
const pulseArchiveStep = ref(false)
let pulseArchiveStepTimer: ReturnType<typeof setTimeout> | null = null

function flashArchiveStep() {
  pulseArchiveStep.value = true
  if (pulseArchiveStepTimer) clearTimeout(pulseArchiveStepTimer)
  pulseArchiveStepTimer = setTimeout(() => {
    pulseArchiveStep.value = false
    pulseArchiveStepTimer = null
  }, 4200)
}

/** 气泡点「去创建健管组」时，左侧第一步轻微闪烁 */
const pulseTeamStep = ref(false)
let pulseTeamStepTimer: ReturnType<typeof setTimeout> | null = null

function flashTeamStep() {
  pulseTeamStep.value = true
  if (pulseTeamStepTimer) clearTimeout(pulseTeamStepTimer)
  pulseTeamStepTimer = setTimeout(() => {
    pulseTeamStep.value = false
    pulseTeamStepTimer = null
  }, 2800)
}

/** 建组成功气泡底部：继续建组的次级引导（不抢主 CTA） */
const CREATE_CARE_TEAM_CONTINUE_TIP =
  '如果您还想再创建健管组，可以直接点击左侧列表上方的「+ 新建组」按钮，或者直接对我说「再创建一个健管组」。'

/** 建组成功后：仅把历史「去创建健管组」CTA 标成已完成（灰态），避免新气泡误挂僵尸按钮 */
function markHistoricalCreateCareTeamActionsDone() {
  for (const msg of messages.value) {
    if (!msg.actions?.length) continue
    for (const a of msg.actions) {
      if (isCreateCareTeamAction(a)) {
        a.payload = { ...(a.payload || {}), createSucceeded: true }
      }
    }
  }
}

/** 创建健管组成功：立即进入正式驾驶舱；再按公共池情况引导认领/建档。 */
async function onCareTeamCreated(team: { id: string; name: string }) {
  markHistoricalCreateCareTeamActionsDone()
  const inWorkbench = showAgentWorkbench.value
  if (inWorkbench) setWorkbenchOnboarding(true)
  await loadSummary()
  tab.value = 'mine'
  await searchPatients()
  if (inWorkbench) {
    workbenchChatOpen.value = false
  } else {
    flashArchiveStep()
    await nextTick()
    composerInputRef.value?.focus()
  }
  if (focusPeopleId.value) return
  const name = team?.name?.trim() || '专属小分队'
  const n = unassignedGuideCount.value
  if (n > 0) {
    messages.value.push({
      role: 'assistant',
      content:
        `太棒了！您的专属健管组「${name}」已创建完毕。目前系统有 ${n} 位未分配/公共池患者。` +
        '您可以先把他们认领到您的组，或直接新建患者。',
      tip: CREATE_CARE_TEAM_CONTINUE_TIP,
      actions: [
        { type: 'NAVIGATE', path: 'unassigned-workbench', label: `去认领/分配患者 (${n})` },
        { type: 'NAVIGATE', path: 'create-archive', label: '新建患者档案' },
      ],
      at: nowClock(),
      intent: 'ORG_CHAT_CREATE_CARE_TEAM',
    })
  } else {
    messages.value.push({
      role: 'assistant',
      content:
        `太好了！「${name}」已就绪。现在，您可以直接在对话框中发我患者的姓名、电话，` +
        '或者点击下方按钮，我来为您录入。',
      tip: CREATE_CARE_TEAM_CONTINUE_TIP,
      actions: [
        { type: 'NAVIGATE', path: 'create-archive', label: '新建患者档案' },
      ],
      at: nowClock(),
      intent: 'ORG_CHAT_CREATE_CARE_TEAM',
    })
  }
  cacheOrgSession()
  void scrollToBottom()
  if (!focusPeopleId.value && unassignedGuideCount.value > 0) {
    await router.push(careTeamPoolPath(team?.id))
  }
}

function pushIntakeReadyNudge(peopleId: string, displayName: string) {
  const name = displayName.trim() || '患者'
  // 去掉旧的「未分组/去分配」气泡动作，避免只剩灰色「已分配」死标签
  for (const msg of messages.value) {
    if (!msg.actions?.length) continue
    const related = msg.actions.some(
      (a) =>
        (!a.peopleId || a.peopleId === peopleId) &&
        a.type === 'NAVIGATE' &&
        a.path === 'join-care-team',
    )
    if (!related) continue
    msg.actions = msg.actions.filter(
      (a) => !(a.type === 'NAVIGATE' && a.path === 'join-care-team'),
    )
  }
  const already = messages.value.some(
    (m) =>
      m.role === 'assistant' &&
      typeof m.content === 'string' &&
      m.intent === 'ORG_CHAT_ARCHIVE_INTAKE' &&
      m.content.includes(name) &&
      m.content.includes('已完成分组'),
  )
  if (already) {
    void scrollToBottom()
    return
  }
  messages.value.push({
    role: 'assistant',
    content:
      `太棒了！「${name}」已完成分组。现在我们可以开始首诊评估了。` +
      '需要我为您生成并发送首诊问卷吗？',
    actions: [
      {
        type: 'CALL_API',
        path: 'COPY_INTAKE_LINK',
        label: '生成并发送问卷',
        peopleId,
      },
      {
        type: 'OPEN_SHEET',
        path: 'intake',
        label: '在右侧直接代填',
        peopleId,
      },
    ],
    at: nowClock(),
    intent: 'ORG_CHAT_ARCHIVE_INTAKE',
  })
  cachePatientSession(peopleId)
  void scrollToBottom()
}

function rememberTeamAssign(
  peopleId: string,
  careTeamId: string,
  careTeamName?: string | null,
) {
  const next = new Map(recentTeamAssignByPeople.value)
  next.set(peopleId, {
    careTeamId,
    careTeamName: careTeamName || null,
    at: Date.now(),
  })
  recentTeamAssignByPeople.value = next
}

function applyRecentTeamAssignOverrides() {
  const now = Date.now()
  const alive = new Map<string, { careTeamId: string; careTeamName: string | null; at: number }>()
  for (const [pid, info] of recentTeamAssignByPeople.value) {
    if (now - info.at > RECENT_ASSIGN_TTL_MS) continue
    alive.set(pid, info)
    const stillUnassigned = minePatientGroups.value.some(
      (g) => isUnassignedMineGroup(g) && g.cards.some((c) => c.peopleId === pid),
    )
    const missingFromTeam = !minePatientGroups.value.some(
      (g) =>
        !isUnassignedMineGroup(g) &&
        g.careTeamId === info.careTeamId &&
        g.cards.some((c) => c.peopleId === pid),
    )
    if (stillUnassigned || missingFromTeam) {
      optimisticMovePatientToTeam(pid, info.careTeamId, info.careTeamName)
    }
  }
  recentTeamAssignByPeople.value = alive
}

/** 分配成功后立刻把患者从「未分组」挪到目标组，避免接口慢半拍造成「成功了但还在未分组」 */
function optimisticMovePatientToTeam(
  peopleId: string,
  careTeamId: string,
  careTeamName?: string | null,
) {
  const groups = minePatientGroups.value.map((g) => ({
    ...g,
    cards: g.cards.map((c) => ({ ...c })),
  }))
  let card: PriorityCard | null = null
  for (const g of groups) {
    const idx = g.cards.findIndex((c) => c.peopleId === peopleId)
    if (idx >= 0) {
      card = { ...g.cards[idx]! }
      g.cards.splice(idx, 1)
      break
    }
  }
  if (!card && focus.value?.peopleId === peopleId) {
    card = {
      peopleId,
      displayName: focus.value.displayName,
      careTeamId,
      careTeamName: careTeamName || focus.value.careTeamName,
      topReason: '待首诊',
      openTaskCount: focus.value.openTasks?.length ?? 0,
      badges: ['ONBOARDING'],
    }
  }
  if (!card) return

  const hadOnboarding = (card.badges || []).includes('ONBOARDING')
  card.careTeamId = careTeamId
  card.careTeamName = (careTeamName || card.careTeamName || '健管组').trim() || '健管组'
  card.topReason = '待首诊'
  card.badges = (card.badges || [])
    .filter((b) => b !== 'TEAM_ASSIGN')
    .concat(hadOnboarding ? [] : ['ONBOARDING'])

  let team = groups.find((g) => g.careTeamId === careTeamId && !isUnassignedMineGroup(g))
  if (!team) {
    team = {
      careTeamId,
      careTeamName: card.careTeamName,
      cards: [],
    }
    groups.push(team)
  } else if (careTeamName) {
    team.careTeamName = careTeamName
  }
  team.cards = [card, ...team.cards.filter((c) => c.peopleId !== peopleId)]
  minePatientGroups.value = groups.filter((g) => !isUnassignedMineGroup(g) || g.cards.length > 0)
}

function patchFocusAfterAssign(peopleId: string, careTeamId: string, careTeamName?: string | null) {
  if (!focus.value || focus.value.peopleId !== peopleId) return
  const baseStages =
    focus.value.serviceStages?.length
      ? focus.value.serviceStages
      : SERVICE_FLOW_FALLBACK.map((s) => ({ code: s.code, label: s.label, status: 'todo' as const }))
  const stages = baseStages.map((s) => {
    const code = (s.code || '').toUpperCase()
    if (code === 'ARCHIVE' || code === 'TEAM_ASSIGN') {
      return { ...s, status: 'done' as const }
    }
    if (code === 'INTAKE') {
      return { ...s, status: 'current' as const }
    }
    if (s.status === 'current' && code !== 'INTAKE') {
      return { ...s, status: 'todo' as const }
    }
    return s
  })
  focus.value = {
    ...focus.value,
    careTeamId,
    careTeamName: careTeamName || focus.value.careTeamName,
    needsCareTeamAssign: false,
    serviceStageCode: 'INTAKE',
    serviceStageLabel: '首诊评估',
    serviceStages: stages,
    openTasks: (focus.value.openTasks || []).filter(
      (t) => (t.taskType || '').toUpperCase() !== 'TEAM_ASSIGN',
    ),
  }
}

/** 入组完成后再推首诊引导（多组时需先选组） */
const pendingIntakeNudge = ref<{ peopleId: string; displayName: string } | null>(null)

async function copyIntakeFillLink(peopleId: string) {
  // 用对象承接弹窗回调赋值，避免 TS 把闭包外的字面量窄化成永远 KEEP
  const choice = { prefillMode: 'KEEP' as 'KEEP' | 'CLEAR' }
  try {
    await ElMessageBox.confirm(
      `<div style="line-height:1.65;color:${palette.ink700}">
        <p style="margin:0 0 10px">重新发送前，请选择带给患者的内容：</p>
        <label style="display:flex;gap:8px;align-items:flex-start;margin:0 0 8px;cursor:pointer">
          <input type="radio" name="hx-cockpit-prefill-mode" value="KEEP" checked style="margin-top:4px" />
          <span><b>保留当前数据发送</b>（患者只需核对修改，推荐）</span>
        </label>
        <label style="display:flex;gap:8px;align-items:flex-start;cursor:pointer">
          <input type="radio" name="hx-cockpit-prefill-mode" value="CLEAR" style="margin-top:4px" />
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
              'input[name="hx-cockpit-prefill-mode"]:checked',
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
  const res = await api<{ data: { url: string; copyText: string } }>(
    `/api/b/v1/patients/${peopleId}/intake-access-links`,
    {
      method: 'POST',
      body: JSON.stringify({ validDays: 7, prefillMode: choice.prefillMode }),
    },
  )
  const text = res.data?.copyText || res.data?.url || ''
  if (!text) throw new Error('未返回链接')
  await navigator.clipboard.writeText(text)
  ElMessage.success(
    choice.prefillMode === 'CLEAR' ? '已复制空白问卷链接' : '已复制核对链接（已带上当前草稿）',
  )
}

/** 建档已落库、抽屉进入分配步：第二步立刻打勾，AI 同步播报（抽屉仍开着）。 */
function onArchivePendingAssign(payload: { peopleId: string; displayName: string }) {
  onboardingArchiveDone.value = true
  if (showAgentWorkbench.value) workbenchChatOpen.value = true
  const pid = payload.peopleId
  const display = (payload.displayName || '患者').trim() || '患者'
  if (!pid) return
  const already = messages.value.some(
    (m) =>
      m.role === 'assistant' &&
      typeof m.content === 'string' &&
      m.content.includes(`「${display}」已建档成功`),
  )
  if (already) return
  messages.value.push({
    role: 'assistant',
    content:
      ` 患者「${display}」已建档成功！接下来请为他分配健管组，入组后即可开启首诊评估。`,
    actions: [
      { type: 'NAVIGATE', path: 'archive-confirm-assign', label: '确认分配', peopleId: pid },
      { type: 'NAVIGATE', path: 'archive-skip-assign', label: '暂不分配', peopleId: pid },
    ],
    at: nowClock(),
    intent: 'ORG_CHAT_ARCHIVE_ASSIGN',
  })
  cacheOrgSession()
  void scrollToBottom()
}

/** 抽屉建档流程结束（分配确认 / 暂不分配）：刷新左栏；已入组推首诊，未入组进「未分组」。 */
async function onArchiveCreatedFromDrawer(result: {
  peopleId: string
  displayName: string
  careTeamAssigned?: boolean
  careTeamId?: string | null
}) {
  stickyCapability.value = null
  pendingIntakeNudge.value = null
  onboardingArchiveDone.value = true
  searchKeyword.value = ''
  tab.value = 'mine'
  const pid = result.peopleId
  if (!pid) return
  const display = result.displayName?.trim() || '患者'
  const teamId = (result.careTeamId || '').trim()
  if (teamId) expandMineTeam(teamId)

  if (teamId) {
    rememberTeamAssign(pid, teamId, null)
    optimisticMovePatientToTeam(pid, teamId, null)
    patchFocusAfterAssign(pid, teamId, null)
  }

  await loadSummary()
  await searchPatients()
  await selectPatient(pid, { autoAsk: false, reason: '建档完成' })
  await searchPatients()

  const hasTeam = !!result.careTeamAssigned || !!focus.value?.careTeamId || !!teamId
  if (hasTeam) {
    if (teamId) {
      const lagging =
        !focus.value?.careTeamId ||
        focus.value.needsCareTeamAssign === true ||
        (focus.value.serviceStageCode || '').toUpperCase() === 'TEAM_ASSIGN'
      if (lagging) patchFocusAfterAssign(pid, teamId, null)
    } else if (!focus.value?.careTeamId) {
      await loadFocus(pid)
    }
    // 分配步已播报过建档成功，这里直接推首诊
    pushIntakeReadyNudge(pid, focus.value?.displayName || display)
    return
  }

  pendingIntakeNudge.value = { peopleId: pid, displayName: display }
  // 分配步已播报过「请分配」；暂不分配时补一句落点说明，避免重复催分配
  const skippedHint = messages.value.some(
    (m) =>
      m.role === 'assistant' &&
      typeof m.content === 'string' &&
      m.content.includes(`「${display}」已建档成功`),
  )
  messages.value.push({
    role: 'assistant',
    content: skippedHint
      ? `已跳过分组。「${display}」在左侧「未分组患者」里，随时可以点橙色卡片批量分配。`
      : `患者建档成功！「${display}」已建好档案。接下来要为他分配健管组吗？`,
    actions: skippedHint
      ? [
          { type: 'NAVIGATE', path: 'unassigned-workbench', label: '打开批量分配面板' },
          { type: 'NAVIGATE', path: 'join-care-team', label: '去分配健管组', peopleId: pid },
        ]
      : [{ type: 'NAVIGATE', path: 'join-care-team', label: '去分配健管组', peopleId: pid }],
    at: nowClock(),
  })
  cachePatientSession(pid)
  void scrollToBottom()
}

async function selectPatient(
  peopleId: string,
  opts?: { autoAsk?: boolean; reason?: string; forceRestore?: boolean },
) {
  if (showAgentWorkbench.value && needsPrimaryTeam.value) {
    if (opts?.reason === '建档完成') {
      workbenchChatOpen.value = true
      return
    }
    ElMessage.info('请先创建健管组，再认领和管理患者')
    agentWorkbenchRef.value?.openCreateTeam()
    return
  }
  const prevPeopleId = focusPeopleId.value
  const switching = prevPeopleId !== peopleId
  // 同一位未分组患者再点卡片：引导气泡必须留着，不能被焦点刷新冲掉
  if (!switching && !opts?.forceRestore && threadHasUnassignedGuide(focus.value?.displayName)) {
    return
  }
  if (switching) {
    // 先缓存当前会话，再中断流（避免 abort 清掉气泡后缓存已空）
    if (prevPeopleId) cachePatientSession(prevPeopleId)
    else cacheOrgSession()
    abortActiveChat('select-patient')
  }
  focusPeopleId.value = peopleId
  if (isCompactCockpit.value) rightAssistOpen.value = true
  try {
    sessionStorage.setItem(COCKPIT_FOCUS_KEY, peopleId)
  } catch {
    /* ignore */
  }
  if (route.query.peopleId !== peopleId) {
    void router.replace({ query: { ...route.query, peopleId } })
  }
  // forceRestore：从制定页返回时焦点可能已预填，仍须拉齐服务端会话
  if (switching || opts?.forceRestore) {
    stickyCapability.value = null
    const seq = ++focusSwitchSeq
    const hadCache = applyPatientSessionCache(peopleId)
    if (!hadCache) {
      patientSessionId.value = null
      messages.value = []
    }
    const restored = await restoreSession(peopleId)
    if (seq !== focusSwitchSeq || focusPeopleId.value !== peopleId) return
    if (!restored && !hadCache) {
      messages.value = []
    }
  }
  await loadFocus(peopleId)
  if (focusPeopleId.value !== peopleId) return
  const name = focus.value?.displayName || '该患者'
  const f = focus.value
  const rosterCard = searchResults.value.find((c) => c.peopleId === peopleId)
  const rosterOverdueIntake = !!(rosterCard && overdueIntakeHeadline(rosterCard))
  const needTeam =
    !!f &&
    !rosterOverdueIntake &&
    (f.needsCareTeamAssign === true ||
      (!!focusPeopleId.value && !f.careTeamId && f.needsCareTeamAssign !== false))
  if (switching && opts?.autoAsk === false) {
    messages.value.push({
      role: 'system',
      kind: 'notice',
      content: `已切换焦点：${name}${opts?.reason ? ` · ${opts.reason}` : ''}`,
    })
    cachePatientSession(peopleId)
  }
  await scrollToBottom()
  // 未分组：切入即主动迎接。再次点同一张卡也不能把这条引导清掉。
  if (needTeam) {
    const display = (focus.value?.displayName || '').trim()
    const alreadyGuiding = threadHasUnassignedGuide(display)
    // 机构会话残留的「建档表单已打开」不能继续霸屏，否则点了刘德华仍像在教建档
    const staleArchiveTutorial = messages.value.some((m) => {
      const text = `${m.content || ''}${m.streamContent || ''}`
      return /建档表单已为您打开|帮我建档|确认创建/.test(text)
    })
    if (staleArchiveTutorial && !alreadyGuiding) {
      messages.value = []
    }
    if (!alreadyGuiding) {
      lastAutoAskAt.value[peopleId] = Date.now()
      pushFocusNextStepNudge(peopleId)
      await scrollToBottom()
    }
    return
  }
  // 已入组且首诊逾期：清掉「未分组」开场，直接给出代填 / 发链接
  if (opts?.autoAsk !== false && ensureOverdueIntakeTurn(peopleId, name)) {
    await scrollToBottom()
    return
  }
  // C 端刚初步交卷：今日优先「待确认评估」
  const reviewCard =
    rosterCard ||
    cards.value.find((c) => c.peopleId === peopleId) ||
    listCards.value.find((c) => c.peopleId === peopleId)
  const needsIntakeReview =
    isIntakeAwaitingStaffConfirm(focus.value) ||
    (!!reviewCard &&
      ((reviewCard.badges || []).includes('INTAKE_REVIEW') ||
        (reviewCard.taskTypeLabels || []).some((t) => isIntakeReviewLabel(t)) ||
        isIntakeReviewLabel(reviewCard.topReason)))
  if (needsIntakeReview && opts?.autoAsk !== false) {
    const already = messages.value.some(
      (m) =>
        m.intent === 'INTAKE_REVIEW' &&
        ((m.content || '').includes('初步评估') || (m.content || '').includes('确认并提交评估')),
    )
    if (!already) {
      lastAutoAskAt.value[peopleId] = Date.now()
      pushIntakeReviewNudge(peopleId, name)
      await scrollToBottom()
    }
    return
  }
  if (opts?.autoAsk === false) return
  // 已有用户对话则不打断；否则用本地「下一步」卡片（比让 AI 背说明书更清晰）
  const hasUserChat = messages.value.some((m) => m.role === 'user')
  if (hasUserChat) return
  const staleIntakeGuide = messages.value.some(
    (m) =>
      m.role === 'assistant' &&
      (m.content || '').includes('当前环节「首诊评估」，完成后进入制定方案'),
  )
  if (staleIntakeGuide) {
    messages.value = messages.value.filter(
      (m) =>
        !(
          m.role === 'assistant' &&
          (m.content || '').includes('当前环节「首诊评估」，完成后进入制定方案')
        ),
    )
    lastAutoAskAt.value[peopleId] = Date.now()
    pushFocusNextStepNudge(peopleId)
    await scrollToBottom()
    return
  }
  const now = Date.now()
  const last = lastAutoAskAt.value[peopleId] || 0
  if (now - last > 5 * 60 * 1000) {
    lastAutoAskAt.value[peopleId] = now
    pushFocusNextStepNudge(peopleId)
    await scrollToBottom()
  }
}

async function clearFocus() {
  // 先把当前患者会话固化；机构缓存应在进患者时已写好
  if (focusPeopleId.value) cachePatientSession(focusPeopleId.value)
  abortActiveChat('clear-focus')
  focusPeopleId.value = null
  focus.value = null
  try {
    sessionStorage.removeItem(COCKPIT_FOCUS_KEY)
  } catch {
    /* ignore */
  }
  if (route.query.peopleId) {
    const q = { ...route.query }
    delete q.peopleId
    void router.replace({ query: q })
  }
  const seq = ++focusSwitchSeq
  // 有本地机构历史时直接恢复，绝不用服务端「仅用户多条」覆盖
  if (applyOrgSessionCache()) {
    void syncOrgSessionMeta(seq)
    await scrollToBottom()
    return
  }
  messages.value = []
  const restored = await restoreSession(null)
  if (seq !== focusSwitchSeq || focusPeopleId.value) return
  if (!restored && messages.value.length === 0) {
    await loadBriefing(false)
  }
}

function onChip(_kind: ChipKind) {
  tab.value = 'urgent'
  void loadPriority()
  void nextTick(() => {
    document.querySelector('.col.left')?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
  })
}

async function loadCapabilities() {
  const aiCodes = new Set(['CREATE_ARCHIVE', 'CARE_PLAN', 'REPORT_SUMMARY', 'GENERAL_CHAT'])
  const mapAi = (list: AgentCapabilityItem[]) =>
    list
      .filter((c) => c.enabled !== false && aiCodes.has(c.code))
      .map((c) => {
        const base: Record<string, string> = {
          CREATE_ARCHIVE: '建档',
          CARE_PLAN: '生成方案',
          REPORT_SUMMARY: '报告点评',
          GENERAL_CHAT: '今日建议',
        }
        return { ...c, label: base[c.code] || c.label }
      })
  try {
    const res = await api<{ data: AgentCapabilityItem[] }>('/api/b/v1/agent/capabilities')
    capabilities.value = mapAi(res.data || [])
  } catch {
    capabilities.value = mapAi([
      { code: 'CREATE_ARCHIVE', label: '建档' },
      { code: 'CARE_PLAN', label: '生成方案' },
      { code: 'REPORT_SUMMARY', label: '报告点评' },
      { code: 'GENERAL_CHAT', label: '今日建议' },
    ])
  }
}

/** 对话刚提到建档时，底部「建档」chip 轻脉冲，引导视线 */
const pulseArchiveChip = computed(() => {
  const recent = [...messages.value].slice(-4)
  return recent.some(
    (m) =>
      m.role === 'assistant' &&
      /建档|建档案|新建患者/.test(m.content || m.streamContent || ''),
  )
})

type QuickChip = {
  code: string
  label: string
  hint?: string
  needsPatient?: boolean
  enabled?: boolean
}

/** 机构会话：简报 / 批量管理 / 运营统计（占位） */
const orgCapabilityChips = computed((): QuickChip[] => {
  const patientTotal = summary.value.orgPatientCount || 0
  return [
    {
      code: 'ORG_BRIEFING',
      label: '📊 机构简报',
      hint: '展开今日机构简报，查看优先与待办摘要',
      needsPatient: false,
      enabled: true,
    },
    {
      code: 'BATCH_SERVE',
      label: '📦 批量管理',
      hint:
        patientTotal <= 0
          ? '系统内暂无患者，请先建档后再批量管理'
          : '打开批量管理工作台，拉取全员或公共池',
      needsPatient: false,
      enabled: true,
    },
    {
      code: 'OPS_STATS',
      label: '📈 运营统计',
      hint: '即将上线',
      needsPatient: false,
      enabled: false,
    },
  ]
})

/** 患者会话固定 SOP 顺序：建档→评估→方案→报告→单据→待办→建议 */
const patientCapabilityChips = computed((): QuickChip[] => {
  const byCode = new Map(
    capabilities.value.filter((c) => c.code !== 'CHAT_EXTRACT').map((c) => [c.code, c]),
  )
  const labelOf = (code: string, fallback: string) => byCode.get(code)?.label || fallback
  const todoCount = todoTasks.value.length
  return [
    {
      code: 'CREATE_ARCHIVE',
      label: '建档',
      hint: needsPrimaryTeam.value
        ? '请先在左侧创建您的专属健管组'
        : '打开表单填写，或直接发姓名/性别/生日/手机号',
      needsPatient: false,
      enabled: true,
    },
    {
      code: 'INTAKE_ASSESS',
      label: '评估',
      hint: needsPrimaryTeam.value
        ? '请先完成左侧新手引导的第一步（创建健管组）'
        : '打开首诊评估问卷',
      needsPatient: true,
      enabled: true,
    },
    {
      code: 'CARE_PLAN',
      label:
        isIntakeAwaitingStaffConfirm(focus.value) ? '确认评估' : labelOf('CARE_PLAN', '生成方案'),
      hint: isIntakeAwaitingStaffConfirm(focus.value)
        ? '患者已交卷，请先确认并提交评估，再生成方案'
        : needsPrimaryTeam.value
          ? '请先完成左侧新手引导的第一步（创建健管组）'
          : '为当前患者生成管理方案草稿',
      needsPatient: true,
      enabled: true,
    },
    {
      code: 'REPORT_SUMMARY',
      label: labelOf('REPORT_SUMMARY', '报告点评'),
      hint: needsPrimaryTeam.value
        ? '请先完成左侧新手引导的第一步（创建健管组）'
        : '为当前患者生成或点评管理报告',
      needsPatient: true,
      enabled: true,
    },
    {
      code: 'OCR_UPLOAD',
      label: '单据录入',
      hint: needsPrimaryTeam.value
        ? '请先完成左侧新手引导的第一步（创建健管组）'
        : '上传检验/检查/用药单，对话内核对入库',
      needsPatient: true,
      enabled: true,
    },
    {
      code: 'COMPLETE_TODOS',
      label: todoCount > 0 ? `完成待办(${todoCount})` : '完成待办',
      hint: needsPrimaryTeam.value
        ? '请先完成左侧新手引导的第一步（创建健管组）'
        : todoCount > 0
          ? `请模型给出办理建议，并挂出 ${todoCount} 项办结入口`
          : '当前患者暂无工作台待办',
      needsPatient: true,
      enabled: true,
    },
    {
      code: 'GENERAL_CHAT',
      label: '今日建议',
      hint: '根据当前患者档案与近期情况给出管理建议',
      needsPatient: false,
      enabled: true,
    },
  ]
})

/** 按会话上下文切换：机构态 / 患者态两套能力芯；无组或无患者时隐藏机构芯 */
const capabilityChips = computed((): QuickChip[] => {
  if (currentPatient.value) return patientCapabilityChips.value
  // 新手零数据，或已建组但尚未引入任何患者：机构芯无意义，只留输入框
  if (isNewbie.value || needsPrimaryTeam.value || (summary.value.orgPatientCount || 0) <= 0) {
    return []
  }
  return orgCapabilityChips.value
})

/** 底部能力芯：固定顺序全部展示；当前环节只靠高亮，不挪位置 */
const rankedCapabilityChips = computed(() =>
  // 问卷已在右栏打开时，不再挂「评估」抢焦点
  capabilityChips.value.filter((c) => !(intakeDocked.value && c.code === 'INTAKE_ASSESS')),
)

/** 方案/点评多轮修订：无显式能力时沿用上一轮 */
const stickyCapability = ref<string | null>(null)

/** 未建组时，患者态除「建档」外底部快捷胶囊置灰；机构态不受此规则影响 */
function isQuickChipLockedByNoTeam(code: string) {
  if (!currentPatient.value) return false
  return needsPrimaryTeam.value && code !== 'CREATE_ARCHIVE'
}

/**
 * 底部能力芯总锁定：机构态按人数/占位；患者态按无组 / SOP 阶段防呆。
 */
function isQuickChipLocked(cap: { code: string; needsPatient?: boolean; enabled?: boolean }) {
  if (cap.code === 'ORG_BRIEFING') return false
  if (cap.code === 'OPS_STATS' || cap.enabled === false) return true
  if (cap.code === 'BATCH_SERVE') {
    return (summary.value.orgPatientCount || 0) <= 0
  }
  if (isQuickChipLockedByNoTeam(cap.code)) return true
  if (cap.needsPatient && !currentPatient.value) return true
  if (!currentPatient.value || !focus.value) return false
  const stage = (currentServiceStage.value || '').toUpperCase()
  const awaiting = isIntakeAwaitingStaffConfirm(focus.value)
  // 生成方案：首诊未交卷且非「待确认评估」时禁用；待确认时芯片已改名为「确认评估」可点
  if (cap.code === 'CARE_PLAN') {
    if (awaiting) return false
    if (
      stage === 'INTAKE' ||
      stage === 'TEAM_ASSIGN' ||
      stage === 'ARCHIVE' ||
      hasOpenIntakeTodo.value
    ) {
      const hasPlanHint =
        (focus.value.openTasks || []).some((t) =>
          ['PLAN_CREATE', 'PLAN_REVIEW', 'CARE_PLAN'].includes((t.taskType || '').toUpperCase()),
        ) ||
        focus.value.intakeSubmitted === true ||
        (focus.value.assessmentTags || []).length > 0 ||
        !!(focus.value.waterTargetMl && focus.value.waterTargetMl > 0)
      return !hasPlanHint
    }
  }
  return false
}

function quickChipLockHint(cap: { code: string; hint?: string }) {
  if (cap.code === 'BATCH_SERVE' && (summary.value.orgPatientCount || 0) <= 0) {
    return '系统内暂无患者，请先建档后再批量管理'
  }
  if (cap.code === 'OPS_STATS') return '即将上线'
  if (isQuickChipLockedByNoTeam(cap.code)) {
    return '请先完成左侧新手引导的第一步（创建健管组）'
  }
  if (
    cap.code !== 'CREATE_ARCHIVE' &&
    cap.code !== 'GENERAL_CHAT' &&
    cap.code !== 'ORG_BRIEFING' &&
    cap.code !== 'BATCH_SERVE' &&
    !currentPatient.value
  ) {
    return '请先从左侧选择一位患者'
  }
  if (cap.code === 'CARE_PLAN' && isQuickChipLocked({ code: 'CARE_PLAN', needsPatient: true })) {
    return '请先完成首诊评估，再生成方案'
  }
  return cap.hint || ''
}

function onQuickChipClick(cap: QuickChip) {
  if (isQuickChipLocked(cap)) {
    ElMessage.warning(quickChipLockHint(cap) || '当前步骤暂不可用')
    if (isQuickChipLockedByNoTeam(cap.code)) flashTeamStep()
    return
  }
  quickCapability(cap.code, cap.label)
}

/** 机构简报：展开顶部简报区（数据分析入口） */
function openOrgBriefingFromChip() {
  briefingCollapsed.value = false
  void nextTick(() => {
    document.querySelector('.briefing')?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
  })
  if (!(briefingMsg.value?.content || '').trim()) {
    void refreshBriefing()
  }
}

/** 机构批量管理：优先拉最大健管组花名册；无组则走公共池分配面板 */
function openOrgBatchFollowFromChip() {
  if ((summary.value.orgPatientCount || 0) <= 0) {
    ElMessage.info('系统内暂无患者，请先建档后再批量管理')
    return
  }
  const teams = minePatientGroups.value.filter(
    (g) => !isUnassignedMineGroup(g) && (g.cards?.length || 0) > 0,
  )
  if (teams.length) {
    const g = teams.reduce((a, b) => ((a.cards?.length || 0) >= (b.cards?.length || 0) ? a : b))
    openBatchServeWorkbench({
      peopleIds: g.cards.map((c) => c.peopleId),
      careTeamId: g.careTeamId,
      careTeamName: g.careTeamName,
    })
    return
  }
  if (unassignedGuideCount.value > 0) {
    if (needsPrimaryTeam.value) {
      ElMessage.warning('请先创建至少一个健管组')
      flashTeamStep()
      return
    }
    void router.push(careTeamPoolPath())
    return
  }
  ElMessage.info('暂无患者可跟进，请先刷新左侧名单')
}

function quickCapability(code: string, label: string) {
  if (code === 'ORG_BRIEFING') {
    openOrgBriefingFromChip()
    return
  }
  if (code === 'BATCH_SERVE') {
    openOrgBatchFollowFromChip()
    return
  }
  if (code === 'OPS_STATS') {
    ElMessage.info('运营统计即将上线')
    return
  }
  // 0 组：建档也不可用，点了提示先建组；其它能力由置灰胶囊拦截
  if (needsPrimaryTeam.value) {
    if (code === 'CREATE_ARCHIVE') {
      ElMessage.warning('请先在左侧创建您的专属健管组')
      return
    }
    if (code !== 'GENERAL_CHAT') {
      ElMessage.warning('请先完成左侧新手引导的第一步（创建健管组）')
      return
    }
  }
  if (code === 'INTAKE_ASSESS') {
    if (!currentPatient.value) {
      ElMessage.info('请先从左侧选择一位患者')
      return
    }
    goIntakeQuick()
    return
  }
  if (code === 'CARE_PLAN') {
    if (isIntakeAwaitingStaffConfirm(focus.value)) {
      // 芯片在待确认时改名为「确认评估」，直接打开问卷
      void openIntakeSheet(currentPatient.value || undefined)
      return
    }
    if (blockCarePlanUntilIntakeConfirmed(currentPatient.value)) return
  }
  // 右侧表单已打开：不要再走对话建档，避免进度清单抢焦点
  if (code === 'CREATE_ARCHIVE' && createArchiveOpen.value) {
    ElMessage.info('请先在右侧表单完成建档')
    return
  }
  if (code === 'OCR_UPLOAD') {
    if (!currentPatient.value) {
      ElMessage.info('请先从左侧选择一位患者')
      return
    }
    openReportUpload()
    return
  }
  if (code === 'COMPLETE_TODOS') {
    if (!currentPatient.value) {
      ElMessage.info('请先从左侧选择一位患者')
      return
    }
    if (currentServiceStage.value === 'INTAKE' || hasOpenIntakeTodo.value) {
      beginIntake(currentPatient.value)
      return
    }
    if (!todoTasks.value.length) {
      ElMessage.info('当前患者暂无工作台待办')
      return
    }
    // 走 GENERAL_CHAT：模型给办理建议；后端 wantsCompleteTask 挂办结动作
    void sendMessage(
      '完成待办：请根据这位患者当前的工作台待办，给出办理建议与优先顺序；下方会挂办结入口，须人工确认填单后再落库，不要声称已办结。',
      false,
      'GENERAL_CHAT',
    )
    return
  }
  if ((code === 'CARE_PLAN' || code === 'REPORT_SUMMARY') && !currentPatient.value) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  const prompts: Record<string, string> = {
    CREATE_ARCHIVE: '帮我建档',
    CARE_PLAN: '请为这位患者生成管理方案草稿',
    REPORT_SUMMARY: '请为这位患者生成或点评管理报告',
    GENERAL_CHAT: currentPatient.value
      ? '请根据这位患者的档案与近期情况，给出可执行的管理建议'
      : '请根据今日优先名单，给出我现在可推进的工作建议',
  }
  void sendMessage(prompts[code] || label, false, code)
}

/** @param keepInput 自动追问时保留输入框内容 */
function onComposerEnter() {
  if (recording.value || recognizing.value) return
  if (!input.value.trim()) return
  // 无 capabilityHint：后端 ReAct 在建档 / 整理录入 / 方案等工具间选择
  void sendMessage(input.value)
}

/** 问卷打开时把字段 schema 一并带上，便于模型选择整理录入 */
function resolveIntakeFieldsForSend():
  | ReturnType<NonNullable<IntakeFormExpose['intakeExtractSchema']>>
  | undefined {
  if (!intakeDocked.value || !focusPeopleId.value) return undefined
  const formPeopleId = sheetPeopleId.value || focusPeopleId.value
  if (formPeopleId !== focusPeopleId.value) return undefined
  const fields = intakeFormRef.value?.intakeExtractSchema?.() || []
  if (!fields.length) return undefined
  intakeFormRef.value?.dismissPasteHint?.()
  return fields
}

watch(input, (value) => {
  if (!intakeDocked.value || value.trim().length < 40) return
  intakeFormRef.value?.dismissPasteHint?.()
})

function visibleActions(msg: ChatMessage) {
  return (msg.actions || []).filter((action) => {
    if (action.type === 'chat_extract') return false
    // 建档抽屉已打开时，隐藏竞争入口，避免「左/中/右」三处同时抢焦点
    if (createArchiveOpen.value) {
      if (action.type === 'TRIGGER_CAPABILITY' && (action.path || '') === 'CREATE_ARCHIVE') {
        return false
      }
      if (action.type === 'NAVIGATE' && (action.path || '') === 'create-archive') {
        return false
      }
    }
    // 分配健管组弹窗已打开：隐藏「去分组 / 去创建健管组」，避免叠层误点
    if (joinPeopleId.value) {
      if (action.type === 'NAVIGATE' && (action.path || '') === 'join-care-team') {
        return false
      }
      if (action.type === 'NAVIGATE' && (action.path || '') === 'create-care-team') {
        return false
      }
    }
    // 问卷已打开：隐藏「立即开始首诊代填 / 打开问卷」同类入口
    if (intakeDocked.value) {
      const path = (action.path || '').toLowerCase()
      if (
        action.type === 'OPEN_SHEET' &&
        (path === 'intake' || path.includes('intake'))
      ) {
        return false
      }
      if (action.type === 'OPEN_INTAKE_CONFIRM') return false
    }
    return true
  })
}

/** 气泡动作过多时默认只展示前 2 条，其余折叠 */
const ACTION_CHIP_PREVIEW = 2
const expandedActionKeys = ref<Record<string, boolean>>({})

function actionListKey(scope: string, idx: number) {
  return `${scope}:${idx}`
}

function isActionListExpanded(scope: string, idx: number) {
  return !!expandedActionKeys.value[actionListKey(scope, idx)]
}

function toggleActionList(scope: string, idx: number) {
  const key = actionListKey(scope, idx)
  expandedActionKeys.value = { ...expandedActionKeys.value, [key]: !expandedActionKeys.value[key] }
}

/**
 * 同抽屉入口去重（历史气泡里多条「审阅报告」合并展示）；
 * COMPLETE_TASK / ACK_TASK 仍按 taskId 保留多条。
 */
function collapseSameSheetActions(actions: AgentAction[]): AgentAction[] {
  const out: AgentAction[] = []
  const sheetCount = new Map<string, number>()
  for (const a of actions) {
    if (a.type === 'OPEN_SHEET' && a.path) {
      const key = `${a.path}::${a.peopleId || ''}`
      sheetCount.set(key, (sheetCount.get(key) || 0) + 1)
    }
  }
  const seenSheet = new Set<string>()
  for (const a of actions) {
    if (a.type === 'OPEN_SHEET' && a.path) {
      const key = `${a.path}::${a.peopleId || ''}`
      if (seenSheet.has(key)) continue
      seenSheet.add(key)
      const n = sheetCount.get(key) || 1
      if (n > 1 && !/[（(]\d+[）)]/.test(a.label || '') && !/×\d+/.test(a.label || '')) {
        const base = String(a.label || '')
          .replace(/[（(]\d+[）)]\s*$/, '')
          .trim()
        out.push({ ...a, label: `${base || '打开'}（${n}）` })
      } else {
        out.push(a)
      }
      continue
    }
    if (a.type === 'NAVIGATE' && a.path === 'join-care-team') {
      const key = `nav::${a.path}::${a.peopleId || ''}`
      if (seenSheet.has(key)) continue
      seenSheet.add(key)
      out.push(a)
      continue
    }
    out.push(a)
  }
  return out
}

/** 已结案且文案相同的按钮只留一枚（历史气泡里「草稿已丢弃」重复等） */
function collapseDuplicateDoneActions(actions: AgentAction[]): AgentAction[] {
  const seenDone = new Set<string>()
  const out: AgentAction[] = []
  for (const a of actions) {
    if (a.runState === 'done') {
      const key = String(a.label || '').trim() || `${a.type}:${a.path || ''}`
      if (seenDone.has(key)) continue
      seenDone.add(key)
    }
    out.push(a)
  }
  return out
}

function displayActions(actions: AgentAction[]) {
  return collapseDuplicateDoneActions(collapseSameSheetActions(actions))
}

function rankBubbleAction(a: AgentAction) {
  if (a.runState === 'done') return 3
  if (a.type === 'CALL_API' || a.type === 'COMPLETE_TASK' || a.type === 'ACK_TASK') return 0
  if (a.type === 'OPEN_SHEET' || a.type === 'TRIGGER_CAPABILITY') return 1
  return 2
}

function shownActions(actions: AgentAction[], scope: string, idx: number) {
  const list = [...displayActions(actions)].sort((a, b) => rankBubbleAction(a) - rankBubbleAction(b))
  if (isActionListExpanded(scope, idx) || list.length <= ACTION_CHIP_PREVIEW) return list
  return list.slice(0, ACTION_CHIP_PREVIEW)
}

function hiddenActionCount(actions: AgentAction[], scope: string, idx: number) {
  const list = displayActions(actions)
  if (isActionListExpanded(scope, idx) || list.length <= ACTION_CHIP_PREVIEW) return 0
  return list.length - ACTION_CHIP_PREVIEW
}

/** 气泡按钮展示用短文案；完整 label 放 title */
function actionChipLabel(label?: string | null) {
  const raw = String(label || '').trim()
  if (!raw) return ''
  const countMatch = raw.match(/[（(](\d+)[）)]$/)
  const countSuffix = countMatch ? ` (${countMatch[1]})` : ''
  // 去掉 · 后摘要与末尾（N），避免通栏长文案
  let head = raw
    .replace(/[（(]\d+[）)]\s*$/, '')
    .split('·')[0]
    .trim()
  if (head === '继续闲聊' || head === '关闭预览，继续对话') {
    head = '关闭预览，继续对话'
  } else if (/^审阅管理报告/.test(head) || head === '打开报告审阅' || head === '审阅报告') {
    head = '审阅报告'
  } else if (head === '使用点评草稿审阅') head = '使用点评审阅'
  else if (/^处理方案待办/.test(head) || head === '处理方案') head = '处理方案'
  else if (/^去评估建档/.test(head)) head = '去评估建档'
  // 首诊：保留「开始首诊评估」，不要收成更短的「开始首诊」
  else if (/^开始首诊评估/.test(head)) head = '开始首诊评估'
  else if (/^开始首诊/.test(head) || /^去做首诊/.test(head)) head = '开始首诊'
  else if (/^确认办结「([^」]+)」/.test(head)) {
    const t = RegExp.$1
    head = `办结${t.length > 8 ? `${t.slice(0, 7)}…` : t}`
  } else if (/^确认办结/.test(head)) head = '确认办结'
  // 入组/改挂：保留组名；勿剥「」否则「加入「A」」「加入「B」」都变成「加入」
  else if (/^(加入|分配到|改挂到|改到|确认加入|确认改到)/.test(head)) {
    head = head
      .replace(/「([^」]*)」/g, '（$1）')
      .replace(/\s+/g, ' ')
      .trim()
  } else if (/^立即创建首次随访/.test(head)) {
    head = '立即创建首次随访'
  } else if (/^为.+健管服务$/.test(head)) {
    // 切入客户会话：保留全文（姓名一般很短）
  } else if (/^查看(.+)档案$/.test(head) || /^(打开该患者|打开患者|查看档案|打开档案)$/.test(head)) {
    // 档案入口保持原意，避免误写成含糊的「为TA健管服务」
    head = '打开档案'
  }   else if (/^打开「([^」]+)」$/.test(head)) {
    head = `打开${RegExp.$1}`
  } else if (
    /批量分配面板/.test(head) ||
    /批量分组面板/.test(head) ||
    head === '打开批量分配面板' ||
    head === '打开批量分组面板'
  ) {
    head = '打开批量分配面板'
  } else if (/去服务这/.test(head) || /批量处理存量/.test(head) || /批量发送首诊/.test(head)) {
    // 分配后批量 CTA：保留完整文案
    head = head.replace(/\s+/g, ' ').trim()
  } else {
    // 仅办结类长文案去书名号；其它按钮保留原文
    head = head.replace(/\s+/g, ' ').trim()
  }
  const withCount = `${head}${countSuffix}`
  // 批量分流主按钮放宽，避免「去服务这批患者」等被截断
  const maxLen =
    /去服务这|批量处理存量|批量发送首诊|去认领\/分配患者/.test(withCount) ? 22 : 16
  return withCount.length > maxLen ? `${withCount.slice(0, maxLen - 1)}…` : withCount
}

function isCreateCareTeamAction(a: AgentAction) {
  if (a.type === 'NAVIGATE' && (a.path || '') === 'create-care-team') return true
  return (
    (a.label || '') === '去创建健管组' ||
    (a.label || '') === '去创建我的健管组' ||
    (a.label || '') === '先创建我的健管组'
  )
}

/** 全会话只保留最新一条的入口类 CTA，避免连续气泡重复蓝按钮 */
function isSingletonBubbleAction(a: AgentAction) {
  if (isCreateCareTeamAction(a)) return true
  if (a.type === 'NAVIGATE' && (a.path || '') === 'unassigned-workbench') return true
  if (a.type === 'NAVIGATE' && (a.path || '') === 'create-archive') return true
  return false
}

function sameSingletonAction(a: AgentAction, b: AgentAction) {
  if (!isSingletonBubbleAction(a) || !isSingletonBubbleAction(b)) return false
  if (a.type === b.type && (a.path || '') === (b.path || '')) return true
  return (a.label || '') === (b.label || '') && !!(a.label || '')
}

function laterMessageHasSingleton(fromIdx: number, action: AgentAction) {
  const list = threadMessages.value
  for (let j = fromIdx + 1; j < list.length; j++) {
    const later = list[j]
    if (later.role !== 'assistant') continue
    if ((later.actions || []).some((x) => sameSingletonAction(x, action))) return true
  }
  return false
}

/** 已有方案卡片时，编辑入口留给卡片主按钮，气泡不再重复「制定/编辑方案」 */
function bubbleActions(msg: ChatMessage, msgIdx?: number) {
  let acts = visibleActions(msg)
  if (msg.carePlanPreview) {
    acts = acts.filter((a) => !isCarePlanChatAction(a))
  }
  // 未建组：建组入口排前（主按钮），批量面板排后（次按钮/可置灰）
  if (needsPrimaryTeam.value) {
    acts = [...acts].sort((a, b) => {
      const rank = (x: AgentAction) => {
        if (isCreateCareTeamAction(x)) return 0
        if (x.type === 'NAVIGATE' && (x.path || '') === 'unassigned-workbench') return 1
        return 2
      }
      return rank(a) - rank(b)
    })
  }
  if (msgIdx != null) {
    acts = acts.filter((a) => !isSingletonBubbleAction(a) || !laterMessageHasSingleton(msgIdx, a))
  }
  return acts
}

/** 气泡主按钮：未建组时强制「去创建我的健管组」为主色；分配后「去服务 / 确认发布」等为主 */
function isBubbleActionPrimary(a: AgentAction, ai: number, msg: ChatMessage) {
  if (
    msg.carePlanPreview &&
    a.type === 'TRIGGER_CAPABILITY' &&
    (a.path || '') === 'GENERAL_CHAT'
  ) {
    return false
  }
  if (needsPrimaryTeam.value) {
    return isCreateCareTeamAction(a)
  }
  const label = a.label || ''
  if (/确认发布|发布给患者|去服务这/.test(label)) return true
  if (
    a.payload?.batchServe === true ||
    ((a.path || '') === 'batch-serve-workbench' && !/存量/.test(label))
  ) {
    return true
  }
  // 分配后分流：发卷 / 存量 / 继续处理降为次按钮
  if ((a.path || '') === 'BATCH_COPY_INTAKE_LINKS') return false
  if ((a.path || '') === 'batch-serve-workbench' && /存量/.test(label)) return false
  if (a.type === 'SET_COCKPIT_TAB' && /未分组|我的患者/.test(label)) return false
  // 仅首枚实心主色；其余走 secondary / outline，避免整排实心蓝
  return ai === 0
}

/** 继续对话类：浅蓝描边胶囊 */
function isBubbleActionOutline(a: AgentAction, msg: ChatMessage) {
  const label = a.label || ''
  if (/继续对话|关闭预览|想聊别的/.test(label)) return true
  if (
    msg.carePlanPreview &&
    a.type === 'TRIGGER_CAPABILITY' &&
    (a.path || '') === 'GENERAL_CHAT'
  ) {
    return true
  }
  return false
}

/** 对话操作栏三态：primary / outline / secondary */
function bubbleActionTone(
  a: AgentAction,
  ai: number,
  msg: ChatMessage,
): 'primary' | 'outline' | 'secondary' {
  if (isBubbleActionLocked(a) || a.runState === 'done') return 'secondary'
  if (isBubbleActionOutline(a, msg)) return 'outline'
  if (isBubbleActionPrimary(a, ai, msg)) return 'primary'
  return 'secondary'
}

/** 去掉「第一步：」等前缀，胶囊只展示动作本身 */
function bubbleActionDisplayLabel(a: AgentAction) {
  const raw = bubbleActionChipLabel(a)
  return String(raw || '').replace(/^第[一二三四五六七八九十\d]+步[：:\s]*/, '')
}

function isUnassignedWorkbenchAction(a: AgentAction) {
  return a.type === 'NAVIGATE' && (a.path || '') === 'unassigned-workbench'
}

const BUBBLE_ACTION_LOCK_HINT = '请先创建至少一个健管组'
const CREATE_TEAM_DONE_HINT = '已创建成功，请勿重复创建'
const CREATE_TEAM_DONE_LABEL = ' 已成功创建'

/** 仅「真实建组成功」事件打标后才灰态；勿因已有组就锁死新建入口 */
function isCreateCareTeamDoneAction(a: AgentAction) {
  return isCreateCareTeamAction(a) && a.payload?.createSucceeded === true
}

/** 未建组时锁认领；创建按钮仅在 runState=done（建组成功事件）时锁 */
function isBubbleActionLocked(a: AgentAction) {
  if (a.payload?.disabled === true) return true
  if (needsPrimaryTeam.value && isUnassignedWorkbenchAction(a)) return true
  if (isCreateCareTeamDoneAction(a)) return true
  return false
}

function bubbleActionLockHint(a: AgentAction) {
  const reason = a.payload?.disabledReason
  if (typeof reason === 'string' && reason.trim()) return reason.trim()
  if (isCreateCareTeamDoneAction(a)) return CREATE_TEAM_DONE_HINT
  return BUBBLE_ACTION_LOCK_HINT
}

function bubbleActionChipLabel(a: AgentAction) {
  if (isCreateCareTeamDoneAction(a)) return CREATE_TEAM_DONE_LABEL
  return actionChipLabel(a.label)
}

function onBubbleActionClick(a: AgentAction) {
  if (isBubbleActionLocked(a)) {
    ElMessage.warning(bubbleActionLockHint(a))
    if (needsPrimaryTeam.value && isUnassignedWorkbenchAction(a)) flashTeamStep()
    return
  }
  void runAction(a)
}

function bubbleHasVisibleActions(msg: ChatMessage, msgIdx?: number) {
  return bubbleActions(msg, msgIdx).length > 0
}

async function sendMessage(
  text: string,
  keepInput = false,
  capabilityHint?: string | null,
  image?: { base64: string; mimeType: string; name?: string; previewUrl?: string } | null,
  intakeFields?: { code: string; label: string; type: string; options?: { code: string; label: string }[] }[] | null,
) {
  if (recording.value || recognizing.value) return
  const stickyHint = resolveStickyCapabilityHint(stickyCapability.value, text.trim())
  if (stickyCapability.value && !capabilityHint && !stickyHint && !image) {
    stickyCapability.value = null
  }
  // 软入口不前端猜意图；仅 sticky / 芯片硬 hint。建档 vs 整理由后端 ReAct 选工具
  const effectiveHint =
    capabilityHint ||
    (!image && stickyHint ? stickyHint : null) ||
    null
  const userText =
    text.trim() ||
    (effectiveHint === 'OCR_EXAM'
      ? '请识别这张检查单'
      : effectiveHint === 'OCR_MED'
        ? '请识别这张用药单'
        : effectiveHint === 'OCR_LAB'
          ? '请识别这张检验单'
          : image
            ? '请识别这张单据'
            : '')
  if (userText.length > 4000) {
    ElMessage.info('内容太长，请拆短后再发')
    return
  }
  // 未显式传入时：问卷打开则自动附带字段，供整理录入使用
  const resolvedIntakeFields = intakeFields?.length ? intakeFields : resolveIntakeFieldsForSend()
  if ((!userText && !image) || sending.value) {
    // 焦点切换后偶发 sending 残留且无 AbortController → 允许自愈
    if (sending.value && !chatAbort) {
      sending.value = false
      uploading.value = false
    }
    if ((!userText && !image) || sending.value) return
  }
  if (isArchivedSession.value) {
    ElMessage.info('当前为历史会话，请先点击「继续此会话」')
    return
  }
  // 机构会话可跑的能力：闲聊建议、对话建档（不要求先选患者）
  if (
    effectiveHint &&
    effectiveHint !== 'GENERAL_CHAT' &&
    effectiveHint !== 'CREATE_ARCHIVE' &&
    !focusPeopleId.value
  ) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  if (image && !focusPeopleId.value) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  // 机构会话：明确再建/新建健管组 → 提取组名、打开抽屉预填；勿挂「已成功创建」僵尸按钮
  if (!focusPeopleId.value && !image && !effectiveHint && asksCreateCareTeamIntent(userText)) {
    messages.value.push({
      role: 'user',
      content: userText,
      at: nowClock(),
    })
    if (!keepInput) input.value = ''
    const suggestedName = extractSuggestedCareTeamName(userText)
    const createLabel = needsPrimaryTeam.value ? '去创建我的健管组' : '去创建健管组'
    const guide = suggestedName
      ? `好的，已为您打开创建面板并填写名称「${suggestedName}」，请点击确认创建。`
      : '好的，已为您打开创建面板，请填写名称并确认创建。'
    // 抽屉已打开：挂可点的「打开创建面板」便于关掉后再开；绝不能标 done
    messages.value.push({
      role: 'assistant',
      content: guide,
      actions: [
        {
          type: 'NAVIGATE',
          path: 'create-care-team',
          label: suggestedName ? '打开创建面板' : createLabel,
          payload: suggestedName ? { name: suggestedName } : undefined,
        },
      ],
      at: nowClock(),
      intent: 'ORG_CHAT_OPEN_CREATE_CARE_TEAM',
    })
    cacheOrgSession()
    createCareTeamPresetName.value = suggestedName
    if (needsPrimaryTeam.value) flashTeamStep()
    createCareTeamOpen.value = true
    await scrollToBottom()
    return
  }
  const boundPeopleId = focusPeopleId.value
  const boundSessionId = sessionId.value
  messages.value.push({
    role: 'user',
    content: image
      ? `${userText}\n[已附图片${image.name ? `：${image.name}` : ''}]`
      : userText,
    at: nowClock(),
    imageUrl: image?.previewUrl || undefined,
    imageName: image?.name || undefined,
  })
  /** 必须取 push 后的响应式代理；indexOf(原始对象) 会找不到，abort 时只删助手留下用户气泡 */
  const userRow = messages.value[messages.value.length - 1]!
  if (!keepInput) input.value = ''
  abortActiveChat('new-send')
  const ac = new AbortController()
  chatAbort = ac
  sending.value = true
  const startAsCarePlan =
    effectiveHint === 'CARE_PLAN' || stickyCapability.value === 'CARE_PLAN'
  messages.value.push({
    role: 'assistant',
    content: '',
    streamContent: '',
    rawStream: '',
    streaming: true,
    at: nowClock(),
    activity: [],
    elapsedMs: null,
    planGenerating: startAsCarePlan,
  })
  /** 必须取 push 后的响应式代理；改原始对象会导致流式 UI 不刷新 */
  const assistantRow = messages.value[messages.value.length - 1]!
  cacheActiveSession()
  await scrollToBottom()

  const body: Record<string, unknown> = {
    sessionId: boundSessionId,
    message: userText,
  }
  if (boundPeopleId) body.peopleId = boundPeopleId
  if (effectiveHint) body.capabilityHint = effectiveHint
  if (resolvedIntakeFields?.length) body.intakeFields = resolvedIntakeFields
  if (image?.base64) {
    body.imageBase64 = image.base64
    body.imageMimeType = image.mimeType || 'image/jpeg'
  }

  const rowAt = () => assistantRow
  const stillBound = () =>
    chatAbort === ac &&
    messages.value.includes(assistantRow) &&
    (boundPeopleId ? focusPeopleId.value === boundPeopleId : !focusPeopleId.value)

  /** 流式缓冲：勿每个 token 写 reactive，否则长文一卡一卡 */
  let rawBuf = ''
  const markPlanGenerating = () => {
    const row = rowAt()
    row.planGenerating = true
  }
  const paintStreamText = () => {
    if (!stillBound()) return
    const row = rowAt()
    row.rawStream = rawBuf
    // 方案生成也刷模型流，避免只剩步骤清单时看起来像卡住
    row.streamContent = visibleAnswerFromRawStream(rawBuf)
  }

  try {
    const outcome = await postSse('/api/b/v1/agent/chat/stream', body, {
      signal: ac.signal,
      onProgress: (msg) => {
        if (!stillBound()) return
        const row = rowAt()
        if (!row.activity) row.activity = []
        appendProgress(row.activity, msg)
        scheduleStreamUi()
      },
      onTool: (event) => {
        if (!stillBound()) return
        const row = rowAt()
        if (!row.activity) row.activity = []
        appendTool(row.activity, event)
        scheduleStreamUi()
      },
      onSkill: (event) => {
        if (!stillBound()) return
        const row = rowAt()
        if (!row.activity) row.activity = []
        appendSkill(row.activity, event)
        if (
          /方案|CARE_PLAN|care.?plan|管理方案/i.test(`${event.name || ''} ${event.detail || ''}`)
        ) {
          markPlanGenerating()
        }
        scheduleStreamUi()
      },
      onThinking: (event) => {
        if (!stillBound()) return
        const row = rowAt()
        if (!row.activity) row.activity = []
        appendThinking(row.activity, event)
        scheduleStreamUi()
      },
      onToken: (token) => {
        if (!stillBound()) return
        rawBuf += token
        if (
          (/^\s*\{/.test(rawBuf) && /"summary"\s*:/.test(rawBuf)) ||
          /(?:^|\n)(运动方案|饮食方案|执行计划|方案总结|阶段目标)\n/.test(rawBuf)
        ) {
          markPlanGenerating()
        }
        scheduleStreamUi(paintStreamText)
      },
      onResult: (payload) => {
        flushStreamUi()
        const data = payload as {
          sessionId?: string
          reply?: string
          actions?: AgentAction[]
          capability?: string
          intent?: string
          extracted?: unknown
        }
        const row = rowAt()
        // 用缓冲取最终可见文，避免先 paint 再清空造成中间文闪现
        const streamed = (
          visibleAnswerFromRawStream(rawBuf) ||
          row.streamContent ||
          ''
        ).trim()
        if (
          data.capability === 'CARE_PLAN' ||
          data.capability === 'REPORT_SUMMARY' ||
          data.capability === 'CREATE_ARCHIVE'
        ) {
          row.content = streamed || (data.reply && data.reply.trim()) || row.content
          if (stillBound()) {
            // 建档成功/已存在后清粘性；缺信息或待确认则保持，便于补全
            if (
              data.capability === 'CREATE_ARCHIVE' &&
              (data.intent === 'CREATE_ARCHIVE_OK' ||
                data.intent === 'CREATE_ARCHIVE_EXISTS' ||
                data.intent === 'CREATE_ARCHIVE_ERROR')
            ) {
              stickyCapability.value = null
            } else {
              stickyCapability.value = data.capability
            }
          }
        } else {
          row.content = (data.reply && data.reply.trim()) || streamed || row.content
          if (
            stillBound() &&
            (data.capability === 'OCR_LAB' ||
              data.capability === 'OCR_EXAM' ||
              data.capability === 'OCR_MED' ||
              data.capability === 'GENERAL_CHAT' ||
              data.capability === 'INTENT_CLARIFY')
          ) {
            // INTENT_CLARIFY 只清 sticky，不走轻量气泡（保留思考/工具轨迹）
            stickyCapability.value = null
          }
        }
        row.streamContent = ''
        row.rawStream = ''
        rawBuf = ''
        row.intent = data.intent || row.intent
        row.actions =
          data.capability === 'CARE_PLAN'
            ? [
                ...(data.actions || []).map((a) =>
                  a.type === 'OPEN_SHEET' && (a.path === 'care-plan' || a.label?.includes('方案'))
                    ? { ...a, label: a.label?.includes('查看') ? '编辑方案草稿' : a.label }
                    : a,
                ),
                { type: 'PREVIEW', label: '编辑方案草稿', path: 'care-plan' },
              ].filter((a, i, arr) => {
                // 避免「编辑方案草稿」重复
                if (a.label !== '编辑方案草稿') return true
                return arr.findIndex((x) => x.label === '编辑方案草稿') === i
              })
            : data.actions
        row.streaming = false
        // 闲聊/能力介绍等短回：清掉轨迹，气泡更干净
        if (isLightChatIntent(data.intent)) {
          row.activity = []
          row.elapsedMs = null
        } else {
          finishAllActivity(row.activity)
        }
        if (stillBound() && data.capability === 'REPORT_SUMMARY' && data.extracted) {
          applyReportReview(row, data.extracted)
        }
        if (stillBound() && data.capability === 'CARE_PLAN' && data.extracted) {
          applyCarePlanPreview(row, data.extracted, data.intent === 'CARE_PLAN_REVISE')
          row.planGenerating = false
        } else if (data.capability === 'CARE_PLAN') {
          row.planGenerating = false
        }
        // 建档缺信息/已提取：自动打开抽屉并预填；保留后端话术（勿覆盖成空表单废话）
        if (stillBound() && data.capability === 'CREATE_ARCHIVE' && data.intent === 'CREATE_ARCHIVE_NEED_INFO') {
          const formAction = (data.actions || []).find(
            (a) => a.type === 'NAVIGATE' && a.path === 'create-archive',
          )
          const preset = archivePresetFromPayload(formAction?.payload)
          openCreateArchiveDrawer(preset)
          const backendReply = (data.reply && data.reply.trim()) || ''
          row.content =
            backendReply ||
            (preset?.name
              ? `收到！已为您提取并填入右侧表单：${preset.name}。请核对无误后点击右下角「确认创建」。`
              : '好的，建档表单已为您打开。请直接在右侧填写，完成后点击右下角「确认创建」即可。')
          row.activity = []
          row.elapsedMs = null
        }
        // 明确「创建健管组」指令（含组名）：自动打开创建面板并预填，勿把按钮标成已成功
        // 若后端/模型已写「已为您打开创建面板」但意图漏检，也强制打开，避免文案撒谎
        if (stillBound() && !focusPeopleId.value) {
          const createAct = (data.actions || []).find(
            (a) => a.type === 'NAVIGATE' && (a.path || '') === 'create-care-team',
          )
          const lastUserText = String(userRow.content || '').trim()
          const replyText = String(row.content || data.reply || '')
          const claimsOpened = /已为您打开创建面板/.test(replyText)
          if (
            createAct &&
            createAct.payload?.createSucceeded !== true &&
            (asksCreateCareTeamIntent(lastUserText) || claimsOpened)
          ) {
            const rawName = createAct.payload?.name
            const suggested =
              typeof rawName === 'string' && rawName.trim()
                ? rawName.trim()
                : extractSuggestedCareTeamName(lastUserText)
            createCareTeamPresetName.value = suggested
            createCareTeamOpen.value = true
            if (suggested) {
              row.content = `好的，已为您打开创建面板并填写名称「${suggested}」，请点击确认创建。`
            } else if (!replyText.includes('已为您打开创建面板')) {
              row.content = '好的，已为您打开创建面板，请填写名称并确认创建。'
            }
          }
        }
        // 仅新建档成功才自动切焦点；已存在留在机构会话，等人点「先协同查看 / 为××健管服务」再跳
        if (stillBound() && data.capability === 'CREATE_ARCHIVE' && data.intent === 'CREATE_ARCHIVE_OK') {
          const focusAction = (data.actions || []).find(
            (a) => a.type === 'FOCUS_PATIENT' && a.peopleId,
          )
          const nextActions = (data.actions || []).filter(
            (a) =>
              a.type === 'TRIGGER_CAPABILITY' ||
              a.type === 'OPEN_SHEET' ||
              a.type === 'CALL_API' ||
              (a.type === 'NAVIGATE' && a.path === 'join-care-team'),
          )
          // 「修改分组」也是 join-care-team，但不自动弹抽屉；仅未入组的「分配」才弹
          const needAssign = nextActions.some(
            (a) =>
              a.type === 'NAVIGATE' &&
              a.path === 'join-care-team' &&
              /分配|创建/.test(a.label || ''),
          )
          if (focusAction?.peopleId && focusAction.peopleId !== focusPeopleId.value) {
            const replyText =
              (data.reply && data.reply.trim()) ||
              row.content ||
              '建档完成，请先分配健管组。'
            void selectPatient(focusAction.peopleId, { autoAsk: false, reason: '建档完成' }).then(() => {
              if (focusPeopleId.value !== focusAction.peopleId) return
              messages.value.push({
                role: 'assistant',
                content: replyText,
                actions: nextActions.length ? nextActions : undefined,
                at: nowClock(),
              })
              cachePatientSession(focusAction.peopleId!)
              void scrollToBottom()
              // 未入组：自动打开分配抽屉，降低小白操作成本
              if (needAssign) {
                joinPeopleId.value = focusAction.peopleId!
                joinPeopleName.value = focus.value?.displayName || null
              }
            })
          } else if (focusAction?.peopleId && needAssign) {
            joinPeopleId.value = focusAction.peopleId
            joinPeopleName.value = focus.value?.displayName || null
          }
        }
        if (
          stillBound() &&
          boundPeopleId &&
          data.capability === 'CHAT_EXTRACT' &&
          data.extracted
        ) {
          const card = asChatExtract(data.extracted)
          if (card?.restoreInput) {
            removeMessagePair(userRow, row)
            input.value = userText
            ElMessage.info(data.reply || '请先选择患者')
            return
          }
          if (card) row.chatExtract = card
        }
        if (
          stillBound() &&
          boundPeopleId &&
          (data.capability === 'OCR_LAB' ||
            data.capability === 'OCR_EXAM' ||
            data.capability === 'OCR_MED') &&
          data.extracted
        ) {
          applyOcrExtracted(row, data.capability, data.extracted, boundPeopleId, image?.previewUrl)
        }
        if (data.sessionId) {
          if (boundPeopleId) {
            if (focusPeopleId.value === boundPeopleId) {
              patientSessionId.value = data.sessionId
              sessionStatus.value = 'ACTIVE'
            }
            const cached = patientSessionCache.get(boundPeopleId)
            if (cached) cached.sessionId = data.sessionId
            else if (focusPeopleId.value === boundPeopleId) cachePatientSession(boundPeopleId)
          } else {
            if (!focusPeopleId.value) {
              orgSessionId.value = data.sessionId
              sessionStatus.value = 'ACTIVE'
            }
            if (orgSessionCache) {
              orgSessionCache.sessionId = data.sessionId
              orgSessionCache.status = 'ACTIVE'
            }
          }
        }
        if (!boundPeopleId) {
          mergeAssistantIntoOrgCache(assistantRow)
          if (stillBound()) cacheOrgSession()
        } else if (stillBound()) {
          cacheActiveSession()
        }
      },
      onDone: (meta) => {
        flushStreamUi()
        if (!stillBound()) {
          if (!boundPeopleId) mergeAssistantIntoOrgCache(assistantRow)
          finishIntakeParse(assistantRow.chatExtract)
          return
        }
        const row = rowAt()
        row.streaming = false
        finishAllActivity(row.activity)
        if (meta?.elapsedMs != null) row.elapsedMs = meta.elapsedMs
        // 方案/报告卡已落地：勿再把 rawBuf 刷回 streamContent，否则会盖住状态行
        if (row.carePlanPreview || row.reportReview) {
          row.streamContent = ''
          row.rawStream = ''
          rawBuf = ''
        } else if (!(row.content || '').trim() && !(row.streamContent || '').trim()) {
          // 只有进度没有正文时给兜底，避免留下空白助手气泡
          if (rawBuf.trim()) {
            paintStreamText()
          }
          if (!(row.content || '').trim() && !(row.streamContent || '').trim()) {
            row.content = '暂时没有生成有效回复，请再试一次。'
          }
        }
        if (!(row.content || '').trim() && (row.streamContent || '').trim()) {
          row.content = row.streamContent || ''
          row.streamContent = ''
        }
        cacheActiveSession()
        scheduleStreamUi(undefined, { forceScroll: true })
        finishIntakeParse(row.chatExtract)
      },
      onError: (msg) => {
        flushStreamUi()
        finishIntakeParse(null)
        if (!stillBound()) return
        if (effectiveHint === 'CHAT_EXTRACT') {
          removeMessagePair(userRow, rowAt())
          input.value = userText
          ElMessage.error(msg || '这次没整理成功')
          return
        }
        const row = rowAt()
        if (!(row.content || '').trim()) {
          row.content = msg || '生成失败，请重试'
        }
        row.streaming = false
        ElMessage.error(msg)
      },
    })
    // 方案 R：无 result/error/done 的异常结束（超时/断连），提示并可刷新会话找回
    if (!outcome.terminal && stillBound()) {
      flushStreamUi()
      const row = rowAt()
      if (!(row.content || '').trim() && (row.streamContent || '').trim()) {
        row.content = row.streamContent || ''
        row.streamContent = ''
      }
      if (!(row.content || '').trim()) {
        row.content = '连接已结束，结果生成后会保存在本会话，可稍后刷新查看'
      }
      row.actions = [{ type: 'RELOAD_SESSION', label: '刷新会话' }]
      row.streaming = false
      finishAllActivity(row.activity)
      cacheActiveSession()
      finishIntakeParse(row.chatExtract)
    }
  } catch (e) {
    flushStreamUi()
    paintStreamText()
    if (isAbortError(e)) {
      assistantRow.streaming = false
      finishAllActivity(assistantRow.activity)
      const partial = (assistantRow.content || assistantRow.streamContent || '').trim()
      if (partial) {
        assistantRow.content = partial
        assistantRow.streamContent = ''
        if (!boundPeopleId) mergeAssistantIntoOrgCache(assistantRow)
      } else {
        // 中断且无任何回复：成对撤掉本轮用户+助手，避免堆一排「今日建议」空气泡
        removeMessagePair(userRow, assistantRow)
      }
    } else {
      if (effectiveHint === 'CHAT_EXTRACT') input.value = userText
      removeMessagePair(userRow, assistantRow)
      if (image?.previewUrl) URL.revokeObjectURL(image.previewUrl)
      ElMessage.error(e instanceof Error ? e.message : '发送失败')
    }
  } finally {
    flushStreamUi()
    const superseded = chatAbort !== ac
    if (!superseded) chatAbort = null
    if (!superseded) {
      sending.value = false
      uploading.value = false
    }
    assistantRow.streaming = false
    finishAllActivity(assistantRow.activity)
    if (!superseded) {
      if (boundPeopleId) {
        if (focusPeopleId.value === boundPeopleId) cachePatientSession(boundPeopleId)
      } else if (!focusPeopleId.value) {
        cacheOrgSession()
      }
      await scrollToBottom()
    }
  }
}

/** 成对删除本轮气泡（必须传入 push 后的响应式代理） */
function removeMessagePair(userRow: ChatMessage, assistantRow: ChatMessage) {
  const aIdx = messages.value.indexOf(assistantRow)
  if (aIdx >= 0) messages.value.splice(aIdx, 1)
  const uIdx = messages.value.indexOf(userRow)
  if (uIdx >= 0) messages.value.splice(uIdx, 1)
}

function toggleActivity(msg: ChatMessage, id: string) {
  const item = msg.activity?.find((x) => x.id === id)
  if (item) item.collapsed = !item.collapsed
}

function actionNeedsReadyTeam(action: AgentAction) {
  if (action.peopleId) return true
  const path = action.path || ''
  if (action.type === 'OPEN_SHEET' || action.type === 'FOCUS_PATIENT') return true
  if (path === 'ocr-upload' || path === 'create-archive' || path === 'join-care-team') return true
  if (action.type === 'TRIGGER_CAPABILITY' && path && path !== 'GENERAL_CHAT') return true
  return false
}

function runAction(action: AgentAction) {
  if (action.type === 'INTAKE_HOLD') {
    action.runState = 'done'
    messages.value.push({
      role: 'assistant',
      content: '好的，方案先不动。首诊档案已保存。',
      intent: 'INTAKE_HOLD',
      at: nowClock(),
    })
    if (focusPeopleId.value) cachePatientSession(focusPeopleId.value)
    void scrollToBottom()
    return
  }
  if (needsPrimaryTeam.value && actionNeedsReadyTeam(action)) {
    ElMessage.warning('请先完成左侧新手引导的第一步（创建健管组）')
    return
  }
  if (action.type === 'FOCUS_PATIENT' && action.peopleId) {
    // 批量服务：打开工作台，不默认选中第一人
    if (action.payload?.batchServe === true) {
      const raw = action.payload?.peopleIds
      const ids = Array.isArray(raw)
        ? raw.map((x) => String(x || '')).filter(Boolean)
        : [action.peopleId]
      openBatchServeWorkbench({
        peopleIds: ids,
        careTeamName:
          typeof action.payload?.careTeamName === 'string' ? action.payload.careTeamName : null,
        careTeamId:
          typeof action.payload?.careTeamId === 'string' ? action.payload.careTeamId : null,
        filter: action.payload?.filter === 'stock' ? 'stock' : 'all',
      })
      return
    }
    const autoAsk = action.payload?.autoAsk !== false
    void selectPatient(action.peopleId, { autoAsk })
    return
  }
  if (action.type === 'OPEN_INTAKE_CONFIRM') {
    const pid = action.peopleId || focusPeopleId.value
    if (!pid) {
      ElMessage.info('请先选择患者')
      return
    }
    const go = () => void openIntakeSheet(pid)
    if (pid !== focusPeopleId.value) {
      void selectPatient(pid, { autoAsk: false }).then(go)
    } else {
      go()
    }
    return
  }
  if (action.type === 'OPEN_INTAKE_DETAIL') {
    const pid = action.peopleId || focusPeopleId.value
    if (!pid) {
      ElMessage.info('请先选择患者')
      return
    }
    const go = () => void openIntakeDetail()
    if (pid !== focusPeopleId.value) {
      void selectPatient(pid, { autoAsk: false }).then(go)
    } else {
      go()
    }
    return
  }
  if (action.type === 'SEND_INTAKE_LINK') {
    const pid = action.peopleId || focusPeopleId.value
    if (!pid) {
      ElMessage.info('请先选择患者')
      return
    }
    const go = () => {
      void sendMessage('请为这位患者生成并发送完整版首诊补充问卷链接', false)
    }
    if (pid !== focusPeopleId.value) {
      void selectPatient(pid, { autoAsk: false }).then(go)
    } else {
      go()
    }
    return
  }
  if (action.type === 'RELOAD_SESSION') {
    void reloadCurrentAgentSession()
    return
  }
  if (action.type === 'REFRESH') {
    void refreshBriefing()
    return
  }
  if (action.type === 'NAVIGATE' && action.path) {
    if (action.path === 'clear-focus') {
      void clearFocus()
      return
    }
    if (action.path === 'create-care-team') {
      const raw = action.payload?.name
      createCareTeamPresetName.value =
        typeof raw === 'string' && raw.trim() ? raw.trim() : null
      if (needsPrimaryTeam.value) flashTeamStep()
      createCareTeamOpen.value = true
      return
    }
    if (action.path === 'unassigned-workbench') {
      if (needsPrimaryTeam.value) {
        ElMessage.warning('请先创建健管组')
        flashTeamStep()
        return
      }
      openUnassignedInbox()
      return
    }
    if (action.path === 'batch-serve-workbench') {
      const raw = action.payload?.peopleIds
      const ids = Array.isArray(raw)
        ? raw.map((x) => String(x || '')).filter(Boolean)
        : pendingIntakeBatch.value?.peopleIds || []
      openBatchServeWorkbench({
        peopleIds: ids,
        careTeamName:
          typeof action.payload?.careTeamName === 'string'
            ? action.payload.careTeamName
            : pendingIntakeBatch.value?.careTeamName,
        careTeamId:
          typeof action.payload?.careTeamId === 'string'
            ? action.payload.careTeamId
            : pendingIntakeBatch.value?.careTeamId,
        filter: action.payload?.filter === 'stock' ? 'stock' : 'all',
      })
      return
    }
    if (action.path === 'archive-confirm-assign') {
      createArchiveDrawerRef.value?.submitAssignFromParent?.()
      return
    }
    if (action.path === 'archive-skip-assign') {
      createArchiveDrawerRef.value?.skipAssignFromParent?.()
      return
    }
    if (action.path === 'create-archive') {
      if (needsPrimaryTeam.value) {
        ElMessage.warning('请先在左侧创建您的专属健管组')
        return
      }
      // 保持原按钮可再点；抽屉已开时不重复打开
      if (!createArchiveOpen.value) {
        openCreateArchiveDrawer(archivePresetFromPayload(action.payload))
      }
      return
    }
    if (action.path === 'ocr-upload') {
      const pid = action.peopleId || focusPeopleId.value
      if (!pid) {
        ElMessage.info('请先选择患者，再建档后可用单据录入')
        return
      }
      const go = () => openReportUpload()
      if (pid !== focusPeopleId.value) {
        void selectPatient(pid, { autoAsk: false }).then(go)
      } else {
        go()
      }
      return
    }
    if (action.path === 'join-care-team') {
      const pid = action.peopleId || focusPeopleId.value
      if (!pid) {
        ElMessage.info('请先选择患者')
        return
      }
      if (action.peopleId && action.peopleId !== focusPeopleId.value) {
        void selectPatient(action.peopleId, { autoAsk: false }).then(() => {
          joinPeopleId.value = action.peopleId!
          joinPeopleName.value = focus.value?.displayName || null
        })
        return
      }
      joinPeopleId.value = pid
      joinPeopleName.value =
        pid === focusPeopleId.value ? focus.value?.displayName || null : null
      return
    }
    router.push(action.path)
    return
  }
  if (action.type === 'TODAY_BOARD' && action.path) {
    todayBoardOpen.value = true
    const item = todayBoardItems.value.find((x) => x.key === action.path)
    if (item) item.run()
    else ElMessage.info('该项已处理完或不存在')
    return
  }
  if (action.type === 'SET_COCKPIT_TAB' && action.path) {
    // 历史动作可能仍带 intake：回落到立即处理
    const raw = action.path === 'intake' ? 'urgent' : action.path
    const next = raw as TabKey
    if (next === 'urgent' || next === 'watch' || next === 'mine') {
      sheetOpen.value = false
      // 「查看/继续处理未分组」：打开批量处理台
      if (next === 'mine' && /未分组/.test(action.label || '')) {
        openUnassignedInbox()
        return
      }
      tab.value = next
      // 「查看我的患者」只切左栏，不要顺带刷新简报清掉当前对话
      if (next === 'mine') {
        void searchPatients()
      } else {
        void loadPriority()
      }
    }
    return
  }
  if (action.type === 'CALL_API') {
    void executeCallApi(action)
    return
  }
  if (action.type === 'TRIGGER_CAPABILITY' && action.path) {
    if (action.path === 'GENERAL_CHAT') {
      stickyCapability.value = null
    }
    // 建档可在机构会话触发，不要求已有患者；但无健管组时先拦住，避免未分组孤儿
    if (action.path === 'CREATE_ARCHIVE') {
      if (needsPrimaryTeam.value) {
        ElMessage.warning('请先在左侧创建您的专属健管组')
        return
      }
      void sendMessage('帮我建档', false, 'CREATE_ARCHIVE')
      return
    }
    const peopleId = action.peopleId || focusPeopleId.value
    if (!peopleId) {
      ElMessage.info('请先选择患者')
      return
    }
    if (action.path === 'CARE_PLAN' && blockCarePlanUntilIntakeConfirmed(peopleId)) {
      return
    }
    if (peopleId !== focusPeopleId.value) {
      void selectPatient(peopleId, { autoAsk: false }).then(() => {
        if (action.path === 'CARE_PLAN' && blockCarePlanUntilIntakeConfirmed(peopleId)) return
        void sendMessage(action.label, false, action.path)
      })
      return
    }
    void sendMessage(action.label, false, action.path)
    return
  }
  if (action.type === 'OPEN_SHEET' && action.path) {
    const peopleId = action.peopleId || focusPeopleId.value || undefined
    if (
      (action.path === 'care-plan' || isCarePlanPath(action.path)) &&
      blockCarePlanUntilIntakeConfirmed(peopleId)
    ) {
      return
    }
    if (action.path === 'intake' || isIntakePath(action.path)) {
      const parsed = isIntakePath(action.path) ? parseIntakeNav(action.path) : {}
      const purpose =
        (typeof action.payload?.purpose === 'string' ? action.payload.purpose : null) ||
        parsed.purpose ||
        null
      if (action.path === 'intake' && purpose !== 'SUPPLEMENT') {
        beginIntake(peopleId || parsed.peopleId)
        return
      }
      void openIntakeSheet(peopleId || parsed.peopleId, {
        followupRecordId:
          (typeof action.payload?.followupRecordId === 'string'
            ? action.payload.followupRecordId
            : null) || parsed.followupRecordId,
        purpose,
      })
      return
    }
    const mode = action.path as CockpitSheetMode
    if (mode === 'observations' && typeof action.payload?.sub === 'string') {
      openSheet(mode, peopleId, action.payload.sub)
      return
    }
    const openCompose =
      mode === 'care-plan' ||
      !!action.payload?.openCompose ||
      !!action.payload?.openCreate
    if (mode === 'care-plan' && openCompose && peopleId) {
      goCarePlanCompose({
        peopleId,
        fresh: !!action.payload?.openCreate,
      })
      return
    }
    if (
      action.payload?.draftContent ||
      action.payload?.openCreate ||
      action.payload?.openCompose ||
      action.payload?.openReview ||
      action.payload?.staffComment ||
      action.payload?.reportId ||
      openCompose
    ) {
      if (peopleId) {
        setAgentDraft({
          peopleId,
          mode,
          draftContent:
            typeof action.payload?.draftContent === 'string' ? action.payload.draftContent : undefined,
          openCreate: !!action.payload?.openCreate,
          openCompose: mode === 'care-plan' ? true : !!action.payload?.openCompose,
          reportId: typeof action.payload?.reportId === 'string' ? action.payload.reportId : undefined,
          openReview: !!action.payload?.openReview,
          staffComment:
            typeof action.payload?.staffComment === 'string' ? action.payload.staffComment : undefined,
          nextFocus: typeof action.payload?.nextFocus === 'string' ? action.payload.nextFocus : undefined,
          quarterAdvice:
            typeof action.payload?.quarterAdvice === 'string' ? action.payload.quarterAdvice : undefined,
        })
      }
    }
    openSheet(mode, peopleId)
    return
  }
  if (action.type === 'PREVIEW' || isCarePlanPath(action.path)) {
    const peopleId = action.peopleId || focusPeopleId.value || undefined
    if (blockCarePlanUntilIntakeConfirmed(peopleId)) return
    if (peopleId) goCarePlanCompose({ peopleId })
    return
  }
  if (isFollowupPath(action.path)) {
    openSheet('followups', action.peopleId)
    return
  }
  if (isArchivePath(action.path)) {
    openSheet('archive', action.peopleId)
    return
  }
  if (isReportsPath(action.path)) {
    openSheet('reports', action.peopleId)
    return
  }
  if (isObservationsPath(action.path)) {
    // 无图 OCR 跳转带 ocr=1，不能收成 sheet 丢掉查询参数
    if (action.path && action.path.includes('ocr=')) {
      if (action.peopleId && action.peopleId !== focusPeopleId.value) {
        void selectPatient(action.peopleId, { autoAsk: false }).then(() => {
          router.push(action.path!)
        })
        return
      }
      router.push(action.path)
      return
    }
    openSheet('observations', action.peopleId)
    return
  }
  if (isCareChatPath(action.path)) {
    openSheet('care-chat', action.peopleId)
    return
  }
  if (isMedicationsPath(action.path)) {
    openSheet('medications', action.peopleId)
    return
  }
  if (isAssessmentsPath(action.path)) {
    openSheet('assessments', action.peopleId)
    return
  }
  if (isIntakePath(action.path)) {
    const parsed = parseIntakeNav(action.path!)
    void openIntakeSheet(action.peopleId || parsed.peopleId, {
      followupRecordId: parsed.followupRecordId,
      purpose: parsed.purpose,
    })
    return
  }
  if (action.path) router.push(action.path)
}

async function executeCallApi(action: AgentAction) {
  if (action.runState === 'busy' || action.runState === 'done') return
  const orgWide =
    action.path === 'NUDGE_BATCH' ||
    action.path === 'CREATE_ARCHIVE' ||
    action.path === 'BATCH_COPY_INTAKE_LINKS'
  const peopleId: string = orgWide ? '' : action.peopleId || focusPeopleId.value || ''
  if (!peopleId && !orgWide) {
    ElMessage.info('请先选择患者')
    return
  }
  const apiKey = action.path || ''
  action.runState = 'busy'
  try {
    if (apiKey === 'COPY_INTAKE_LINK') {
      await copyIntakeFillLink(peopleId)
      action.runState = 'done'
      action.label = '已复制链接'
      if (focusPeopleId.value === peopleId) cachePatientSession(peopleId)
      return
    }
    if (apiKey === 'BATCH_COPY_INTAKE_LINKS') {
      const raw = action.payload?.peopleIds
      const ids = Array.isArray(raw) ? raw.map((x) => String(x || '')).filter(Boolean) : []
      const teamName =
        typeof action.payload?.careTeamName === 'string'
          ? action.payload.careTeamName
          : pendingIntakeBatch.value?.careTeamName
      openIntakeBatchSend(ids, teamName)
      action.runState = 'done'
      action.label = '已打开发卷台'
      cacheOrgSession()
      return
    }
    const result = await runAgentCallApi(apiKey, peopleId, action.payload)
    // 办结待办：打开与工作台「处理」一致的填单弹窗，提交成功后再回执
    if (result.openTaskForm) {
      await openWorkspaceTaskForm(result.openTaskForm, { fromAction: action, peopleId })
      return
    }
    const receipt = result.message
    action.runState = 'done'
    const doneLabel = callApiDoneLabel(apiKey)
    if (doneLabel) action.label = doneLabel
    if (apiKey === 'PUBLISH_CARE_PLAN') {
      retireCarePlanChatActions(peopleId)
    }
    if (
      apiKey === 'CREATE_FOLLOWUP' ||
      apiKey === 'PUBLISH_REPORT' ||
      apiKey === 'PUBLISH_CARE_PLAN' ||
      apiKey === 'CLAIM_TASK' ||
      apiKey === 'ACK_TASK' ||
      apiKey === 'SEND_CARE_CHAT' ||
      apiKey === 'CHANGE_CARE_TEAM'
    ) {
      await refreshAfterTaskChange(peopleId)
    }
    if (
      apiKey === 'PUBLISH_REPORT' ||
      apiKey === 'PUBLISH_CARE_PLAN' ||
      apiKey === 'CREATE_ARCHIVE' ||
      apiKey === 'CHANGE_CARE_TEAM'
    ) {
      stickyCapability.value = null
    }
    if (result.openSheet) {
      openSheet(result.openSheet as CockpitSheetMode, peopleId)
    }
    if (
      (apiKey === 'CREATE_ARCHIVE' || apiKey === 'CHANGE_CARE_TEAM') &&
      result.focusPeopleId
    ) {
      if (receipt) {
        const msg: ChatMessage = {
          role: 'assistant',
          content: `回执：${receipt}`,
          at: nowClock(),
        }
        messages.value.push(msg)
        await persistVisibleMessage(null, msg.content, undefined, 'receipt')
        ElMessage.success(receipt)
      }
      await selectPatient(result.focusPeopleId, { autoAsk: false })
      await scrollToBottom()
      return
    }
    if (!receipt) return
    const msg: ChatMessage = {
      role: 'assistant',
      content: `回执：${receipt}`,
      at: nowClock(),
    }
    messages.value.push(msg)
    await persistVisibleMessage(peopleId || null, msg.content, undefined, 'receipt')
    ElMessage.success(receipt)
    await scrollToBottom()
  } catch (e) {
    action.runState = undefined
    if (e === 'cancel' || (e && typeof e === 'object' && 'action' in e && (e as { action?: string }).action === 'cancel')) {
      return
    }
    const err = e instanceof Error ? e.message : '动作执行失败'
    messages.value.push({
      role: 'assistant',
      content: `回执失败：${err}`,
      at: nowClock(),
    })
    ElMessage.error(err)
    await scrollToBottom()
  }
}

function onTaskFormClosed() {
  const action = pendingCompleteAction.value
  if (action && action.runState === 'busy') {
    action.runState = undefined
  }
  pendingCompleteAction.value = null
  pendingCompletePeopleId.value = null
  formTaskId.value = null
}

async function onTaskFormSubmitted() {
  const action = pendingCompleteAction.value
  const peopleId = pendingCompletePeopleId.value || focusPeopleId.value
  const doneLabel = callApiDoneLabel('COMPLETE_TASK')
  if (action) {
    action.runState = 'done'
    if (doneLabel) action.label = doneLabel
  }
  pendingCompleteAction.value = null
  pendingCompletePeopleId.value = null
  formTaskId.value = null
  const receipt = '已填单办结待办'
  if (peopleId) {
    await refreshAfterTaskChange(peopleId)
    // 仅从气泡动作进来时写会话回执；右栏点卡片只刷新焦点
    if (action) {
      const msg: ChatMessage = {
        role: 'assistant',
        content: `回执：${receipt}`,
        at: nowClock(),
      }
      messages.value.push(msg)
      await persistVisibleMessage(peopleId, msg.content, undefined, 'receipt')
    }
  }
  ElMessage.success(receipt)
  await scrollToBottom()
}

/** 草稿保存：不关弹窗，刷新右栏待办摘要 */
async function onTaskFormSaved() {
  const peopleId = pendingCompletePeopleId.value || focusPeopleId.value
  if (peopleId) await loadFocus(peopleId)
}

/** 打开与工作台「处理」同款填单；公共池未领时静默领取 */
async function openWorkspaceTaskForm(
  taskId: string,
  opts?: { fromAction?: AgentAction; peopleId?: string | null },
) {
  const peopleId = opts?.peopleId || focusPeopleId.value
  try {
    const detail = await api<{
      data: {
        assigneeStaffId?: string | null
        status?: string
        peopleId?: string
        taskType?: string
        payload?: Record<string, unknown>
        followups?: Array<{
          id: string
          status?: string
          content?: Record<string, unknown>
        }>
      }
    }>(`/api/b/v1/workspace/tasks/${taskId}`)
    const row = detail.data
    if (!row || (row.status || '').toUpperCase() !== 'OPEN') {
      ElMessage.warning('任务已关闭或不存在')
      if (opts?.fromAction) {
        opts.fromAction.runState = 'done'
        const doneLabel = callApiDoneLabel('COMPLETE_TASK')
        if (doneLabel) opts.fromAction.label = doneLabel
      }
      if (peopleId) retireCompletedTaskActions(peopleId, focus.value?.openTasks || [])
      return
    }
    if (!row.assigneeStaffId) {
      await api(`/api/b/v1/workspace/tasks/${taskId}/claim`, { method: 'POST' })
    }
    // 首诊：直接开抽屉问卷，不弹填单
    if ((row.taskType || '').toUpperCase() === 'FOLLOW_UP') {
      const openFu =
        (row.followups || []).find((f) => f.status === 'OPEN') || (row.followups || [])[0]
      const contentType =
        openFu?.content && typeof openFu.content.followupType === 'string'
          ? openFu.content.followupType
          : ''
      const payloadType =
        typeof row.payload?.followupType === 'string' ? row.payload.followupType : ''
      if ((contentType || payloadType) === 'ONBOARDING') {
        if (opts?.fromAction) opts.fromAction.runState = undefined
        pendingCompleteAction.value = null
        pendingCompletePeopleId.value = null
        formTaskId.value = null
        beginIntake(row.peopleId || peopleId || undefined, openFu?.id || null)
        return
      }
    }
  } catch (e) {
    if (opts?.fromAction) opts.fromAction.runState = undefined
    ElMessage.error(e instanceof Error ? e.message : '无法打开办结表单')
    return
  }
  pendingCompleteAction.value = opts?.fromAction || null
  pendingCompletePeopleId.value = peopleId || null
  formTaskId.value = taskId
}

function goTasks() {
  router.push('/workspace/tasks')
}

function openAssignCareTeam() {
  const pid = focusPeopleId.value
  if (!pid) {
    ElMessage.info('请先选择患者')
    return
  }
  joinPeopleId.value = pid
  joinPeopleName.value = focus.value?.displayName || null
  joinCurrentCareTeamId.value = focus.value?.careTeamId || null
}

/** 左栏卡片菜单：不切换焦点也能打开分配/变更弹窗 */
function openAssignCareTeamFor(
  peopleId: string,
  displayName?: string | null,
  currentCareTeamId?: string | null,
) {
  if (!peopleId) return
  joinPeopleId.value = peopleId
  joinPeopleName.value = displayName?.trim() || null
  joinCurrentCareTeamId.value = currentCareTeamId || null
}

/** 分配/变更健管组成功：乐观挪卡 + 刷新 + 立刻引导首诊。 */
async function onCareTeamJoined(payload?: {
  peopleId?: string
  careTeamId?: string
  careTeamName?: string
}) {
  const id =
    (payload?.peopleId || '').trim() ||
    joinPeopleId.value ||
    focusPeopleId.value ||
    ''
  const teamId = (payload?.careTeamId || '').trim()
  const teamName = (payload?.careTeamName || '').trim() || null
  const displayName =
    (focus.value?.peopleId === id ? focus.value.displayName : null) ||
    joinPeopleName.value ||
    '患者'

  // 搜索关键字会把刚入组的人滤回未分组视图；分配后回到完整「我的患者」
  searchKeyword.value = ''
  tab.value = 'mine'
  onboardingArchiveDone.value = true

  // 先乐观更新：左栏挪出未分组、右栏去掉「去分组」、SOP 跳到首诊
  if (id && teamId) {
    rememberTeamAssign(id, teamId, teamName)
    optimisticMovePatientToTeam(id, teamId, teamName)
    patchFocusAfterAssign(id, teamId, teamName)
    expandMineTeam(teamId)
  }

  // 立刻引导首诊（替换灰色「已分配健管组」死标签）
  if (id) {
    pendingIntakeNudge.value = null
    pushIntakeReadyNudge(id, displayName)
  }

  try {
    await Promise.all([loadSummary(), loadDraftInbox(), searchPatients()])
    if (id) {
      if (focusPeopleId.value !== id) {
        await selectPatient(id, { autoAsk: false, reason: '已分配健管组' })
      } else {
        await loadFocus(id)
      }
      // 服务端若仍短暂返回未分组 / 阶段滞后，强制保留乐观补丁
      if (teamId) {
        const lagging =
          !focus.value?.careTeamId ||
          focus.value.needsCareTeamAssign === true ||
          (focus.value.serviceStageCode || '').toUpperCase() === 'TEAM_ASSIGN'
        if (lagging) patchFocusAfterAssign(id, teamId, teamName)
      }
      // selectPatient / loadFocus 可能冲掉首诊气泡，再补一次
      pushIntakeReadyNudge(id, focus.value?.displayName || displayName)
    }
    await searchPatients()
    if (id && teamId) applyRecentTeamAssignOverrides()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '刷新患者列表失败')
  }
}

async function removeOrgPatientFromCard(card: PriorityCard) {
  const pid = card.peopleId
  const name = (card.displayName || '该患者').trim()
  if (!pid) return
  try {
    await ElMessageBox.confirm(
      `确认将「${name}」从本机构移除？仅解除机构关系，患者档案保留；本机构列表将不再显示。`,
      '移除患者',
      { type: 'warning', confirmButtonText: '移除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await api(`/api/b/v1/org-patients/${encodeURIComponent(pid)}`, { method: 'DELETE' })
    ElMessage.success('已从本机构移除')
    if (focusPeopleId.value === pid) await clearFocus()
    await Promise.all([loadSummary(), searchPatients(), loadPriority()])
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '移除失败')
  }
}

function onPersonCardMenu(cmd: string | number, card: PriorityCard) {
  const action = String(cmd)
  if (action === 'assign') {
    openAssignCareTeamFor(
      card.peopleId,
      card.displayName,
      isUnassignedCard(card) ? null : card.careTeamId,
    )
    return
  }
  if (action === 'remove') {
    void removeOrgPatientFromCard(card)
  }
}

function openTodoTask(task: FocusTask) {
  if (
    (task.taskType || '').toUpperCase() === 'FOLLOW_UP' &&
    String(task.followupType || '').toUpperCase() === 'ONBOARDING'
  ) {
    beginIntake(focusPeopleId.value || undefined)
    return
  }
  // 表单类待办：与工作台「处理」同一弹窗
  if (FORM_CLOSE_TASK_TYPES.has(task.taskType)) {
    void openWorkspaceTaskForm(task.id, { peopleId: focusPeopleId.value })
    return
  }
  if (task.taskType === 'TEAM_ASSIGN') {
    openAssignCareTeam()
    return
  }
  if (task.taskType === 'MED_FEEDBACK' || task.taskType === 'MED_VERIFY') {
    openSheet('medications')
    return
  }
  if (task.taskType === 'ASSESSMENT_ESCALATION') {
    // 评估闭环：抽屉看详情；正式办结走工作台「处理」或气泡 ACK_TASK
    openSheet('assessments')
    return
  }
  if (DRAFT_TASK_TYPES.has(task.taskType)) {
    if (task.taskType === 'REPORT_REVIEW') goReports()
    else goCarePlan()
    return
  }
  goTasks()
}

const assessmentAckBusy = ref(false)
const sheetAssessmentTask = computed(() => {
  if (!focus.value || focus.value.peopleId !== sheetPeopleId.value) return null
  return todoTasks.value.find((t) => (t.taskType || '').toUpperCase() === 'ASSESSMENT_ESCALATION') || null
})

async function ackSheetAssessment() {
  const task = sheetAssessmentTask.value
  const peopleId = sheetPeopleId.value
  if (!task || !peopleId || assessmentAckBusy.value) return
  assessmentAckBusy.value = true
  try {
    const detail = await api<{ data: { assigneeStaffId?: string | null; status?: string } }>(
      `/api/b/v1/workspace/tasks/${task.id}`,
    )
    if (detail.data?.status === 'OPEN' && !detail.data.assigneeStaffId) {
      await api(`/api/b/v1/workspace/tasks/${task.id}/claim`, { method: 'POST' })
    }
    await api(`/api/b/v1/workspace/tasks/${task.id}/ack`, { method: 'POST' })
    ElMessage.success('已核对评估升级')
    await refreshAfterTaskChange(peopleId)
    if (!sheetAssessmentTask.value) sheetOpen.value = false
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '办结失败')
  } finally {
    assessmentAckBusy.value = false
  }
}

function isCarePlanPath(path?: string) {
  return !!path && path.includes('/care-plan')
}

function isCarePlanChatAction(a: AgentAction): boolean {
  if (a.path === 'PUBLISH_CARE_PLAN') return true
  if (a.type === 'PREVIEW') return true
  if (a.type === 'OPEN_SHEET' && a.path === 'care-plan') return true
  if (a.label && /(编辑|查看)?方案草稿|确认发布方案|发布方案|预览全文/.test(a.label)) return true
  return false
}

/** 依赖「当前还有未发布草稿」的气泡动作：丢弃后应收掉，勿误伤「生成方案」 */
function isCarePlanDraftChatAction(a: AgentAction): boolean {
  if (a.path === 'PUBLISH_CARE_PLAN') return true
  if (a.label === '草稿已丢弃') return true
  if (a.type === 'PREVIEW' && (a.path === 'care-plan' || /方案草稿|预览全文/.test(a.label || ''))) {
    return true
  }
  if (a.type === 'OPEN_SHEET' && a.path === 'care-plan') {
    return /确认发布|编辑方案草稿|查看方案草稿|预览全文|草稿已丢弃/.test(a.label || '')
  }
  return /确认发布方案|编辑方案草稿|查看方案草稿/.test(a.label || '')
}

function isReportReviewChatAction(a: AgentAction): boolean {
  if (a.path === 'PUBLISH_REPORT') return true
  if (a.type === 'OPEN_SHEET' && a.path === 'reports') {
    if (a.payload?.openReview || a.payload?.reportId) return true
    // 仅匹配「审阅/发布」类，不把「打开报告列表 / 查看报告」一并收掉
    return !!(a.label && /(审阅|使用点评草稿|确认发布)/.test(a.label))
  }
  return !!(a.label && /(使用点评草稿审阅|确认发布给患者|审阅管理报告)/.test(a.label))
}

/**
 * 气泡「确认办结」在首诊等流程里往往新开标签完成，本页拿不到 submitted。
 * 按焦点 OPEN 待办对照：任务已不在列表则灰掉对应 COMPLETE_TASK 按钮；
 * 无 OPEN 的 TEAM_ASSIGN 时灰掉「去分配健管组」。
 */
function retireCompletedTaskActions(peopleId: string, openTasks: FocusTask[]) {
  if (!peopleId) return
  const openIds = new Set(openTasks.map((t) => t.id).filter(Boolean))
  const doneLabel = callApiDoneLabel('COMPLETE_TASK') || '已办结待办'
  let touched = false
  const patch = (list: ChatMessage[]) => {
    for (const msg of list) {
      if (!msg.actions?.length) continue
      for (const a of msg.actions) {
        if (a.path !== 'COMPLETE_TASK' && a.path !== 'ACK_TASK') continue
        if (a.runState === 'done') continue
        if (a.peopleId && a.peopleId !== peopleId) continue
        const taskId = typeof a.payload?.taskId === 'string' ? a.payload.taskId.trim() : ''
        if (!taskId) continue
        if (openIds.has(taskId)) continue
        a.runState = 'done'
        a.label = a.path === 'ACK_TASK' ? callApiDoneLabel('ACK_TASK') || doneLabel : doneLabel
        touched = true
      }
    }
  }
  patch(messages.value)
  const cached = patientSessionCache.get(peopleId)
  if (cached) patch(cached.messages)
  if (touched && focusPeopleId.value === peopleId) cachePatientSession(peopleId)
  // 未入组时没有 TEAM_ASSIGN 待办也很常见；这时不能收掉「去分组」气泡
  const assigned =
    focus.value?.peopleId === peopleId &&
    !!focus.value.careTeamId &&
    focus.value.needsCareTeamAssign !== true
  if (assigned && !openTasks.some((t) => (t.taskType || '').toUpperCase() === 'TEAM_ASSIGN')) {
    retireJoinCareTeamActions(peopleId)
  }
}

/** 入组成功后收掉气泡「去分配健管组」，改由首诊引导气泡承接（勿留灰色死标签）。 */
function retireJoinCareTeamActions(peopleId: string) {
  if (!peopleId) return
  let touched = false
  const patch = (list: ChatMessage[]) => {
    for (const msg of list) {
      if (!msg.actions?.length) continue
      const before = msg.actions.length
      msg.actions = msg.actions.filter(
        (a) =>
          !((!a.peopleId || a.peopleId === peopleId) &&
            a.type === 'NAVIGATE' &&
            a.path === 'join-care-team'),
      )
      if (msg.actions.length !== before) touched = true
    }
  }
  patch(messages.value)
  const cached = patientSessionCache.get(peopleId)
  if (cached) patch(cached.messages)
  if (touched && focusPeopleId.value === peopleId) cachePatientSession(peopleId)
}

/** 方案已在抽屉或聊天内发布后，收掉过期的编辑/发布按钮，避免回到驾驶舱再点一遍 */
function retireCarePlanChatActions(peopleId: string) {
  if (!peopleId) return
  const patch = (list: ChatMessage[]) => {
    for (const msg of list) {
      if (!msg.actions?.length) continue
      const hit = msg.actions.some(
        (a) => (!a.peopleId || a.peopleId === peopleId) && isCarePlanChatAction(a),
      )
      if (!hit) continue
      let keptDone = false
      const next: AgentAction[] = []
      for (const a of msg.actions) {
        if (a.peopleId && a.peopleId !== peopleId) {
          next.push(a)
          continue
        }
        if (!isCarePlanChatAction(a)) {
          next.push(a)
          continue
        }
        // 同气泡多入口：只留一枚「已发布方案」
        if (keptDone) continue
        a.runState = 'done'
        a.label = '已发布方案'
        keptDone = true
        next.push(a)
      }
      msg.actions = next
      if (msg.carePlanPreview) {
        msg.carePlanPreview = {
          ...msg.carePlanPreview,
          status: 'ACTIVE',
          statusLabel: '已发布',
        }
      }
    }
  }
  patch(messages.value)
  const cached = patientSessionCache.get(peopleId)
  if (cached) patch(cached.messages)
  if (focusPeopleId.value === peopleId) cachePatientSession(peopleId)
}

function onCarePlanPublishedFromSheet() {
  const id = sheetPeopleId.value || focusPeopleId.value
  if (!id) return
  retireCarePlanChatActions(id)
  stickyCapability.value = null
  sheetOpen.value = false
  void refreshAfterTaskChange(id)
}

/** 草稿已丢弃：会话里「确认发布 / 编辑草稿」立刻置灰，避免再点出「无草稿可发布」 */
function retireCarePlanDraftChatActions(peopleId: string) {
  if (!peopleId) return
  let touched = false
  const patch = (list: ChatMessage[]) => {
    for (const msg of list) {
      if (msg.actions?.length) {
        let keptDone = false
        const next: AgentAction[] = []
        for (const a of msg.actions) {
          const mine = !a.peopleId || a.peopleId === peopleId
          if (!mine || !isCarePlanDraftChatAction(a)) {
            next.push(a)
            continue
          }
          // 同气泡常挂「编辑草稿 + 确认发布」：只留一枚「草稿已丢弃」，其余直接拿掉
          if (keptDone) {
            touched = true
            continue
          }
          if (a.runState !== 'done' || a.label !== '草稿已丢弃') {
            a.runState = 'done'
            a.label = '草稿已丢弃'
            touched = true
          }
          keptDone = true
          next.push(a)
        }
        if (next.length !== msg.actions.length) {
          msg.actions = next
          touched = true
        }
      }
      if (msg.carePlanPreview && msg.carePlanPreview.status !== 'ACTIVE') {
        msg.carePlanPreview = {
          ...msg.carePlanPreview,
          status: 'DISCARDED',
          statusLabel: '草稿已丢弃',
        }
        touched = true
      }
    }
  }
  patch(messages.value)
  const cached = patientSessionCache.get(peopleId)
  if (cached) patch(cached.messages)
  if (touched && focusPeopleId.value === peopleId) cachePatientSession(peopleId)
}

function onCarePlanDraftDiscardedFromSheet() {
  const id = sheetPeopleId.value || focusPeopleId.value
  if (!id) return
  retireCarePlanDraftChatActions(id)
  if (stickyCapability.value === 'CARE_PLAN') stickyCapability.value = null
  void refreshAfterTaskChange(id)
}

/**
 * 焦点刷新后：若已无方案草稿，收掉仍挂着的发布/编辑草稿气泡
 * （覆盖全屏制定页丢弃后回到驾驶舱、或其它标签页丢弃的情况）
 */
function retireAbsentCarePlanDraftActions(peopleId: string, pending: PendingDraft[]) {
  if (!peopleId) return
  if (pending.some((d) => d.kind === 'CARE_PLAN')) return
  retireCarePlanDraftChatActions(peopleId)
}

function reportSettleDoneLabel(
  a: AgentAction,
  reason: AgentReportSettleReason | 'gone',
): string {
  if (reason === 'skipped') return a.path === 'PUBLISH_REPORT' ? '已跳过报告' : '报告已跳过'
  if (reason === 'voided') return '报告已作废'
  if (reason === 'published') return a.path === 'PUBLISH_REPORT' ? '已发布报告' : '报告已发布'
  // 焦点刷新只知道草稿没了，不能默认当成「已发布」
  return '报告已处理'
}

/**
 * 立即收掉指定报告的审阅/发布气泡（发布/跳过/作废后立刻生效）。
 * 有 reportId 时只收该份；无 reportId 时收该患者全部报告审阅动作。
 */
function retireReportReviewChatActions(
  peopleId: string,
  reason: AgentReportSettleReason,
  reportId?: string,
) {
  if (!peopleId) return
  const targetId = reportId?.trim() || ''
  let touched = false
  const patch = (list: ChatMessage[]) => {
    for (const msg of list) {
      if (!msg.actions?.length) continue
      let keptDone = false
      const next: AgentAction[] = []
      for (const a of msg.actions) {
        if (a.peopleId && a.peopleId !== peopleId) {
          next.push(a)
          continue
        }
        if (!isReportReviewChatAction(a)) {
          next.push(a)
          continue
        }
        const rid = typeof a.payload?.reportId === 'string' ? a.payload.reportId.trim() : ''
        if (targetId && (!rid || rid !== targetId)) {
          next.push(a)
          continue
        }
        // 审阅 + 发布并排时只留一枚结案标签
        if (keptDone || a.runState === 'done') {
          if (a.runState === 'done' && !keptDone) {
            keptDone = true
            next.push(a)
          } else {
            touched = true
          }
          continue
        }
        a.runState = 'done'
        a.label = reportSettleDoneLabel(a, reason)
        keptDone = true
        next.push(a)
        touched = true
      }
      if (next.length !== msg.actions.length) {
        msg.actions = next
        touched = true
      }
    }
  }
  patch(messages.value)
  const cached = patientSessionCache.get(peopleId)
  if (cached) patch(cached.messages)
  if (touched && focusPeopleId.value === peopleId) cachePatientSession(peopleId)
}

/**
 * 按剩余草稿/待办结算审阅按钮：只灰掉已结案的那份报告；
 * 无 reportId 的泛化「审阅报告」仅在该患者已无报告待办时才收掉。
 * 标签用「报告已处理」，避免跳过/作废被误标成「已发布」。
 */
function retireSettledReportReviewActions(
  peopleId: string,
  pending: PendingDraft[],
  openTasks: FocusTask[],
) {
  if (!peopleId) return
  const openReportIds = new Set(
    pending.filter((d) => d.kind === 'REPORT' && d.id).map((d) => String(d.id)),
  )
  const stillHasReportWork =
    openReportIds.size > 0 || openTasks.some((t) => t.taskType === 'REPORT_REVIEW')
  let touched = false
  const patch = (list: ChatMessage[]) => {
    for (const msg of list) {
      if (!msg.actions?.length) continue
      for (const a of msg.actions) {
        if (a.runState === 'done') continue
        if (a.peopleId && a.peopleId !== peopleId) continue
        if (!isReportReviewChatAction(a)) continue
        const rid = typeof a.payload?.reportId === 'string' ? a.payload.reportId.trim() : ''
        if (rid) {
          if (openReportIds.has(rid)) continue
        } else if (stillHasReportWork) {
          continue
        }
        a.runState = 'done'
        a.label = reportSettleDoneLabel(a, 'gone')
        touched = true
      }
    }
  }
  patch(messages.value)
  const cached = patientSessionCache.get(peopleId)
  if (cached) patch(cached.messages)
  if (touched && focusPeopleId.value === peopleId) cachePatientSession(peopleId)
}
function isFollowupPath(path?: string) {
  return !!path && path.includes('/followups')
}
function isArchivePath(path?: string) {
  return !!path && (path.includes('/archive') || /\/patients\/[^/]+\/?$/.test(path))
}
function isReportsPath(path?: string) {
  return !!path && path.includes('/health-reports')
}
function isObservationsPath(path?: string) {
  return !!path && path.includes('/observations')
}
function isCareChatPath(path?: string) {
  return !!path && (path.includes('/care-chat') || /\/patients\/[^/]+\/chat\/?$/.test(path))
}
function isMedicationsPath(path?: string) {
  return !!path && (path === 'medications' || path.includes('/medications'))
}
function isAssessmentsPath(path?: string) {
  return !!path && (path === 'assessments' || path.includes('/assessments'))
}
function isIntakePath(path?: string) {
  return !!path && /\/patients\/[^/]+\/intake/.test(path)
}

function parseIntakeNav(path: string): {
  peopleId?: string
  followupRecordId?: string | null
  purpose?: string | null
} {
  try {
    const u = new URL(path, 'http://local')
    const m = u.pathname.match(/\/patients\/([^/]+)\/intake/)
    return {
      peopleId: m?.[1],
      followupRecordId: u.searchParams.get('followupRecordId'),
      purpose: u.searchParams.get('purpose'),
    }
  } catch {
    return {}
  }
}

async function openSheet(mode: CockpitSheetMode, peopleId?: string, observationsSub?: string) {
  if (mode === 'care-plan' && blockCarePlanUntilIntakeConfirmed(peopleId || focusPeopleId.value)) {
    return
  }
  const id = peopleId || focusPeopleId.value
  if (!id) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  if (peopleId && peopleId !== focusPeopleId.value) {
    void selectPatient(peopleId, { autoAsk: false })
  }
  const sameOpen = sheetOpen.value && sheetMode.value === mode && sheetPeopleId.value === id
  const subChanged = mode === 'observations' && sheetObservationsSub.value !== observationsSub
  sheetPeopleId.value = id
  sheetMode.value = mode
  sheetObservationsSub.value = observationsSub
  if (mode !== 'intake') {
    sheetIntakeFollowupId.value = null
    sheetIntakePurpose.value = null
    sheetIntakeStartModule.value = null
  }
  if (sameOpen || (sheetOpen.value && subChanged)) {
    // destroy-on-close：同页再开时强制重挂载，以便消费 Agent 草稿预填
    sheetOpen.value = false
    await nextTick()
  }
  sheetOpen.value = true
}

async function openIntakeSheet(
  peopleId?: string,
  opts?: { followupRecordId?: string | null; purpose?: string | null; startModule?: string | null },
) {
  const nextFu = opts?.followupRecordId || null
  const nextPurpose = opts?.purpose || null
  const nextModule = opts?.startModule || null
  const id = peopleId || focusPeopleId.value
  const sameIntake =
    sheetOpen.value &&
    sheetMode.value === 'intake' &&
    sheetPeopleId.value === id &&
    sheetIntakeFollowupId.value === nextFu &&
    sheetIntakePurpose.value === nextPurpose
  sheetIntakeFollowupId.value = nextFu
  sheetIntakePurpose.value = nextPurpose
  sheetIntakeStartModule.value = nextPurpose === 'SUPPLEMENT' ? null : nextModule
  if (sameIntake) {
    sheetOpen.value = false
    await nextTick()
  }
  await openSheet('intake', peopleId)
}

function onSheetOpenIntake(opts: { followupRecordId?: string | null; purpose?: string | null }) {
  void openIntakeSheet(sheetPeopleId.value || focusPeopleId.value || undefined, opts)
}

async function onIntakeSubmitted(brief?: {
  name?: string
  pct?: number
  appeal?: string
  allergy?: string
  supplement?: boolean
}) {
  const id = sheetPeopleId.value || focusPeopleId.value
  sheetOpen.value = false
  if (brief && !brief.supplement) pushIntakeDone(brief)
  if (id) await refreshAfterTaskChange(id)
}

function pushIntakeDone(brief: {
  name?: string
  pct?: number
  appeal?: string
  allergy?: string
}) {
  const name = (brief.name || focus.value?.displayName || '这位患者').trim()
  const pct = Math.max(0, Math.min(100, Math.round(brief.pct ?? 0)))
  const appeal = (brief.appeal || '').trim()
  const allergy = (brief.allergy || '').trim()
  let pitch = '健康管理方案'
  if (allergy.includes('海鲜') && /减/.test(appeal)) pitch = '避开海鲜的减重方案'
  else if (allergy) pitch = `避开${allergy}的管理方案`
  else if (/减/.test(appeal)) pitch = '减重管理方案'
  else if (/糖/.test(appeal)) pitch = '控糖管理方案'
  else if (/压/.test(appeal)) pitch = '控压管理方案'
  const basis = [
    appeal ? `诉求（${appeal}）` : '',
    allergy ? `过敏史（${allergy}）` : '',
  ].filter(Boolean)
  const because = basis.length ? `根据${basis.join('和')}，` : ''
  const peopleId = focusPeopleId.value || undefined
  messages.value.push({
    role: 'assistant',
    content: `太棒了！${name}的首诊已提交，首诊评估问卷完整度 ${pct}%。\n${because}可以现在生成一份${pitch}。要生成吗？`,
    intent: 'INTAKE_DONE',
    at: nowClock(),
    actions: [
      { type: 'TRIGGER_CAPABILITY', path: 'CARE_PLAN', label: '一键生成健康管理方案', peopleId },
      { type: 'INTAKE_HOLD', path: 'hold', label: '暂时保留草稿', peopleId },
    ],
  })
  if (peopleId) cachePatientSession(peopleId)
  void scrollToBottom()
}

/**
 * 顶栏圆形刷新：重拉今日简报。
 * 机构会话会先归档并新开一轮，避免「界面清空了，后端仍带着建档撞档等旧对话」——
 * 否则下一句随口输入（如 10264）仍会被模型当成建档续写并提起李敏。
 */
async function refreshBriefing() {
  if (briefingLoading.value) return
  briefingLoading.value = true
  stickyCapability.value = null
  composerNameHint.value = null
  revokeMessageBlobs()
  sessionStatus.value = 'ACTIVE'
  briefingCollapsed.value = false
  // 请求返回前先占位，避免会话区空白
  messages.value = [
    {
      role: 'system',
      kind: 'briefing',
      content: '',
      streaming: true,
      at: nowClock(),
    },
  ]
  try {
    if (focusPeopleId.value) {
      // 患者会话：新开一轮即可（患者会话不挂机构简报）
      const peopleId = focusPeopleId.value
      const res = await api<{ data: SessionBundlePayload }>('/api/b/v1/agent/sessions/new', {
        method: 'POST',
        body: JSON.stringify({ peopleId }),
      })
      applySessionBundle(res.data, peopleId, { force: true })
      messages.value = [
        {
          role: 'system',
          kind: 'notice',
          content: '已刷新会话，可继续提问。',
          at: nowClock(),
        },
      ]
      cachePatientSession(peopleId)
      return
    }
    // 机构会话：归档旧 ACTIVE，再写新简报进全新会话
    const res = await api<{ data: SessionBundlePayload }>('/api/b/v1/agent/sessions/new', {
      method: 'POST',
      body: JSON.stringify({}),
    })
    applySessionBundle(res.data, null, { force: true })
    messages.value = [
      {
        role: 'system',
        kind: 'briefing',
        content: '',
        streaming: true,
        at: nowClock(),
      },
    ]
    await loadBriefing(true)
  } catch (e) {
    ElMessage.warning(e instanceof Error ? e.message : '刷新失败')
    if (!focusPeopleId.value) {
      try {
        await loadBriefing(true)
      } catch {
        /* ignore */
      }
    }
  } finally {
    briefingLoading.value = false
  }
}

async function scrollToBottom() {
  await nextTick()
  if (scrollRaf) cancelAnimationFrame(scrollRaf)
  // 双 rAF：等流式 token 写入 DOM 后再滚到底
  scrollRaf = requestAnimationFrame(() => {
    scrollRaf = requestAnimationFrame(() => {
      if (chatEndRef.value) {
        chatEndRef.value.scrollIntoView({ block: 'end', behavior: 'auto' })
        return
      }
      const el = chatBodyRef.value
      if (el) el.scrollTop = el.scrollHeight
    })
  })
}

function goArchive() {
  openSheet('archive')
}

const intakeDetailOpen = ref(false)
const intakeDetailResponseId = ref('')
const intakeDetailLoading = ref(false)

/** 只读查看已提交首诊答卷（叠层抽屉，不打断方案编辑） */
async function openIntakeDetail() {
  const id = focusPeopleId.value || sheetPeopleId.value
  if (!id) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  intakeDetailLoading.value = true
  try {
    const st = await getIntakeStatus(id)
    const rid = st.latestSubmittedId
    if (!rid) {
      ElMessage.info('暂无已提交的首诊答卷')
      return
    }
    intakeDetailResponseId.value = rid
    intakeDetailOpen.value = true
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '无法打开首诊问卷')
  } finally {
    intakeDetailLoading.value = false
  }
}

/** 左栏「待确认」角标：打开可编辑问卷，核对后正式确认提交 */
async function openSubmittedIntake(peopleId: string) {
  await openIntakeSheet(peopleId)
}

function pushIntakeReviewNudge(peopleId: string, displayName: string) {
  const name = (displayName || '这位患者').trim()
  const polite = /先生|女士|老师/.test(name) ? name : `${name}`
  messages.value.push({
    role: 'assistant',
    content: `${polite}已提交初步评估。请打开问卷与患者沟通核对，按需补全后「确认并提交评估」——确认前不要直接出方案。`,
    intent: 'INTAKE_REVIEW',
    at: nowClock(),
    actions: [
      { type: 'OPEN_INTAKE_CONFIRM', label: '打开问卷并确认', peopleId },
      { type: 'OPEN_INTAKE_DETAIL', label: '只看已交卷', peopleId },
      {
        type: 'SEND_INTAKE_LINK',
        label: '下发完整补充问卷',
        peopleId,
        payload: { depth: 'FULL' },
      },
    ],
  })
  cachePatientSession(peopleId)
  void scrollToBottom()
}

/** 右侧快捷办理：当前患者首诊。直接拉开问卷，不经过随访类型下拉。 */
function goIntakeQuick() {
  const id = focusPeopleId.value
  if (!id) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  beginIntake(id)
}

/** 首诊评估已打开（毛玻璃弹框，不再占右栏） */
const intakeDocked = computed(() => sheetOpen.value && sheetMode.value === 'intake')

function onIntakeGlassVisible(open: boolean) {
  if (!open) sheetOpen.value = false
}

const intakePatientMeta = computed(() => {
  const bits: string[] = []
  const gender = genderLabel(focus.value?.gender)
  if (gender) bits.push(gender)
  if (focusAge.value != null) bits.push(`${focusAge.value} 岁`)
  return bits.join(' · ')
})

const intakeParsePending = ref(false)

/** 问卷打开时：解析结果进右侧问卷核对，不在会话里再铺交互卡 */
function showChatExtractInThread(review?: ChatExtractReview | null) {
  if (!review) return false
  if (review.intake && intakeDocked.value) return false
  return true
}

function finishIntakeParse(card?: ChatExtractReview | null) {
  const fromImport = intakeParsePending.value
  intakeParsePending.value = false
  if (!intakeDocked.value) return
  // 仅问卷字段提取走右侧核对；档案/指标卡仍留在会话里
  if (!card?.intake) {
    if (fromImport) intakeFormRef.value?.presentParseFailed?.('这次没有整理出可写入问卷的字段')
    return
  }
  const hasRows = !!(card.items?.length || card.ignored?.length)
  if (hasRows) {
    extractReviewTarget.value = card
    if (fromImport) {
      // 信息导入页点的「AI 解析」：留在导入页展示匹配结果
      void intakeFormRef.value?.presentParseReview?.(card)
      return
    }
    // 会话里顺手整理：进填写页的问卷内核对，避免会话框再塞一张核对卡
    const rows = card.items.filter((row) => row.target === 'INTAKE' && !row.removed && !row.outcome)
    if (rows.length && intakeFormRef.value?.openExtractReview) {
      void intakeFormRef.value.openExtractReview(
        rows,
        (card.ignored || []).map((item) => ({ quote: item.quote || '', reason: item.reason || '' })),
      )
      return
    }
    void intakeFormRef.value?.presentParseReview?.(card)
    return
  }
  if (fromImport) {
    intakeFormRef.value?.presentParseFailed?.('这次没有整理出可写入问卷的字段')
  }
}

function onIntakeParseImport(text: string) {
  intakeParsePending.value = true
  void sendMessage(text)
}

type IntakeFormExpose = {
  intakeExtractSchema?: () => {
    code: string
    label: string
    type: string
    unit?: string | null
    min?: number | null
    max?: number | null
    options: { code: string; label: string }[]
  }[]
  applyChatExtract?: (rows: { code: string; archiveValue?: string | null; multi?: boolean }[]) => void
  openExtractReview?: (rows: ChatExtractRow[], conflicts?: { quote?: string; reason?: string }[]) => void
  closeExtractReview?: () => void
  settleExtractReview?: (ok: boolean) => void
  extractSpreadLine?: (codes: string[]) => string
  dismissPasteHint?: () => void
  presentParseReview?: (review: ChatExtractReview) => void
  presentParseFailed?: (message: string) => void
  settleParseReview?: (ok: boolean, writtenIds?: string[], discardedIds?: string[]) => void
}

const intakeFormRef = ref<IntakeFormExpose | null>(null)
const extractReviewTarget = ref<ChatExtractReview | null>(null)

function intakeSpreadLine(review?: ChatExtractReview | null) {
  if (!review) return ''
  const codes = review.items
    .filter((row) => row.target === 'INTAKE' && !row.removed && !row.outcome)
    .map((row) => row.code)
  return intakeFormRef.value?.extractSpreadLine?.(codes) || ''
}

function focusComposer() {
  void nextTick(() => composerInputRef.value?.focus())
}

function onExtractDiscarded() {
  extractReviewTarget.value = null
  intakeFormRef.value?.closeExtractReview?.()
}

function onOpenExtractReview(review: ChatExtractReview) {
  const formPeopleId = sheetPeopleId.value || focusPeopleId.value
  if (!intakeDocked.value || formPeopleId !== focusPeopleId.value || !intakeFormRef.value?.openExtractReview) {
    ElMessage.info('请先打开这位患者的问卷')
    return
  }
  const rows = review.items.filter((row) => row.target === 'INTAKE' && !row.removed && !row.outcome)
  if (!rows.length) {
    ElMessage.info('没有可核对的题目')
    return
  }
  extractReviewTarget.value = review
  intakeFormRef.value.openExtractReview(
    rows,
    (review.ignored || []).map((item) => ({ quote: item.quote || '', reason: item.reason || '' })),
  )
}

function onApplyExtractFromForm(rows: { id: string; code: string; archiveValue: string; discard: boolean }[]) {
  const review = extractReviewTarget.value
  if (!review) {
    intakeFormRef.value?.settleExtractReview?.(false)
    ElMessage.info('这次整理已经不在当前会话里')
    return
  }
  void onApplyExtractReview(review, rows)
}

async function onApplyExtractReview(review: ChatExtractReview, rows: { id: string; code: string; archiveValue: string; discard: boolean }[]) {
  if (!review.messageId || !focusPeopleId.value) {
    intakeFormRef.value?.settleExtractReview?.(false)
    return
  }
  const byId = new Map(review.items.map((row) => [row.id, row]))
  // 核对卡内的正式行走 confirm；展示层补齐的本地行（如血压舒张压）只写问卷、不改解析接口
  const writing = rows.filter((row) => !row.discard && byId.has(row.id))
  const writingLocal = rows.filter(
    (row) => !row.discard && !byId.has(row.id) && !!String(row.code || '').trim() && !!String(row.archiveValue || '').trim(),
  )
  const discardIds = rows.filter((row) => row.discard && byId.has(row.id)).map((row) => row.id)
  const discardLocal = rows.filter((row) => row.discard && !byId.has(row.id)).map((row) => row.id)

  const applyLocalWrites = () => {
    if (!writingLocal.length) return
    intakeFormRef.value?.applyChatExtract?.(
      writingLocal.map((row) => ({
        id: row.id,
        target: 'INTAKE',
        code: row.code,
        archiveValue: row.archiveValue,
        quote: '',
      })),
    )
  }

  if (!writing.length && !discardIds.length) {
    if (!writingLocal.length && !discardLocal.length) {
      intakeFormRef.value?.settleExtractReview?.(false)
      ElMessage.info('没有可写入的内容')
      return
    }
    applyLocalWrites()
    intakeFormRef.value?.settleExtractReview?.(true)
    intakeFormRef.value?.settleParseReview?.(
      true,
      writingLocal.map((row) => row.id),
      discardLocal,
    )
    ElMessage.success(
      writingLocal.length
        ? '已写入问卷'
        : `已放弃 ${discardLocal.length} 项`,
    )
    return
  }

  try {
    const res = await api<{ data?: { status?: string } }>(
      `/api/b/v1/cockpit/patients/${focusPeopleId.value}/chat-extract/confirm`,
      {
        method: 'POST',
        body: JSON.stringify({
          messageId: review.messageId,
          rows: writing.map((row) => {
            const origin = byId.get(row.id)!
            return {
              id: origin.id,
              target: origin.target,
              code: origin.code,
              quote: origin.quote,
              archiveValue: row.archiveValue,
              derived: origin.derived,
            }
          }),
          discardIds,
        }),
      },
    )
    for (const row of writing) {
      const origin = byId.get(row.id)
      if (!origin) continue
      origin.archiveValue = row.archiveValue
      origin.outcome = 'WRITTEN'
    }
    for (const id of discardIds) {
      const origin = byId.get(id)
      if (origin) origin.outcome = 'DISCARDED'
    }
    const pending = review.items.some((row) => !row.removed && !row.outcome)
    review.status = res.data?.status || (pending ? 'OPEN' : writing.length ? 'CONFIRMED' : 'DISCARDED')
    applyLocalWrites()
    intakeFormRef.value?.settleExtractReview?.(true)
    intakeFormRef.value?.settleParseReview?.(
      true,
      [...writing.map((row) => row.id), ...writingLocal.map((row) => row.id)],
      [...discardIds, ...discardLocal],
    )
    if (writing.length) {
      intakeFormRef.value?.applyChatExtract?.(writing.map((row) => ({ ...byId.get(row.id)!, archiveValue: row.archiveValue })))
    }
    const wrote = writing.length + writingLocal.length
    const gaveUp = rows.length > 0 && wrote === 0 && discardIds.length + discardLocal.length === rows.length
    ElMessage.success(wrote ? '已写入问卷' : gaveUp ? `已放弃 ${discardIds.length + discardLocal.length} 项` : '没有新的内容写入问卷')
  } catch (error) {
    intakeFormRef.value?.settleExtractReview?.(false)
    intakeFormRef.value?.settleParseReview?.(false)
    ElMessage.error(error instanceof Error ? error.message : '没有写入')
  }
}

function onChatExtractWritten(rows: ChatExtractRow[]) {
  const intakeRows = rows.filter((row) => row.target === 'INTAKE')
  if (!intakeRows.length) return
  const formPeopleId = sheetPeopleId.value || focusPeopleId.value
  if (!intakeDocked.value || formPeopleId !== focusPeopleId.value || !intakeFormRef.value?.applyChatExtract) {
    ElMessage.info('问卷已关闭，这次没有写入题目')
    return
  }
  intakeFormRef.value.applyChatExtract(intakeRows)
}

function intakeCheckinMessage() {
  return [...messages.value].reverse().find(
    (m) =>
      m.role === 'assistant' &&
      (m.intent === 'ORG_CHAT_INTAKE_OPEN' ||
        (m.content || '').includes('已为您打开首诊问卷') ||
        (m.content || '').includes('首诊问卷已在右侧打开')),
  )
}

function upsertIntakeCheckin(text: string) {
  const hit = intakeCheckinMessage()
  if (hit) {
    if (hit.content === text) return
    hit.content = text
    hit.intent = 'ORG_CHAT_INTAKE_OPEN'
  } else {
    messages.value.push({
      role: 'assistant',
      content: text,
      intent: 'ORG_CHAT_INTAKE_OPEN',
      at: nowClock(),
    })
  }
  if (focusPeopleId.value) cachePatientSession(focusPeopleId.value)
  else cacheOrgSession()
  void scrollToBottom()
}

const liveIntakeCheckpoint = ref('')

function onIntakeCheckpoint(payload: { text: string }) {
  const text = (payload?.text || '').trim()
  if (!text) return
  liveIntakeCheckpoint.value = text
  upsertIntakeCheckin(text)
}

/** 首诊草稿改了生日/姓名时，左侧焦点卡立刻跟草稿走，避免仍显示档案脏年龄 */
function onIntakeProfileDraft(payload: { displayName?: string; gender?: string; birthday?: string }) {
  const f = focus.value
  if (!f) return
  const next = { ...f }
  if (payload.displayName) next.displayName = payload.displayName
  if (payload.gender) next.gender = payload.gender
  if (payload.birthday && payload.birthday >= '1900-01-01') {
    next.birthday = payload.birthday
    const age = ageFromBirthday(payload.birthday)
    if (age != null) next.age = age
  } else if (payload.birthday === '' || (payload.birthday && payload.birthday < '1900-01-01')) {
    next.birthday = undefined
    next.age = undefined
  }
  focus.value = next
  const pid = (sheetPeopleId.value || focusPeopleId.value || '').trim()
  if (!pid) return
  const patchCard = (card: PriorityCard) => {
    if (card.peopleId !== pid) return
    if (payload.displayName) card.displayName = payload.displayName
    if (next.age != null) card.age = next.age
    else if (payload.birthday !== undefined) card.age = undefined
  }
  for (const card of cards.value) patchCard(card)
  for (const g of minePatientGroups.value) {
    for (const card of g.cards) patchCard(card)
  }
}

/** 会话记录拉回来时，用问卷上正在显示的完整度盖掉历史气泡里的旧百分比。 */
function restoreLiveIntakeCheckpoint() {
  const text = liveIntakeCheckpoint.value.trim()
  if (!text || !intakeDocked.value) return
  upsertIntakeCheckin(text)
}

function onIntakeCoach(payload: { key: string; text: string }) {
  const text = (payload?.text || '').trim()
  if (!text) return
  if (messages.value.some((m) => (m.content || '').includes(text))) return
  messages.value.push({
    role: 'assistant',
    content: text,
    intent: 'INTAKE_COACH',
    at: nowClock(),
  })
  if (focusPeopleId.value) cachePatientSession(focusPeopleId.value)
  void scrollToBottom()
}

function announceIntakeOpened() {
  upsertIntakeCheckin(' 已为您打开首诊问卷。\n按左侧模块往下填，填到过敏史时我会提醒。')
}

function beginIntake(peopleId?: string, followupRecordId?: string | null) {
  announceIntakeOpened()
  void openIntakeSheet(peopleId, {
    followupRecordId: followupRecordId || null,
    purpose: 'ONBOARDING',
    startModule: 'BASIC_PROFILE',
  })
}
/** 打开与患者管理相同的全屏制定/精修页（非抽屉旧版式） */
function goCarePlanCompose(opts?: { peopleId?: string; fresh?: boolean }) {
  const id = opts?.peopleId || focusPeopleId.value
  if (blockCarePlanUntilIntakeConfirmed(id)) return
  if (!id) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  // 离开前固化当前会话，返回时先吃缓存，避免闪「分配健管组 / 机构空会话」
  cachePatientSession(id)
  setAgentDraft({
    peopleId: id,
    mode: 'care-plan',
    openCompose: true,
    openCreate: !!opts?.fresh,
  })
  sheetOpen.value = false
  void pushCarePlanCompose(router, id, {
    from: 'cockpit',
    entry: opts?.fresh ? 'fresh' : 'continue',
    fresh: !!opts?.fresh,
  })
}

/** 兼容旧调用：默认进全屏精修；已发布查看走抽屉 */
function goCarePlan() {
  goCarePlanCompose()
}

function openCarePlanCard(preview?: CarePlanChatPreview | null) {
  const id = focusPeopleId.value
  if (!id) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  if (blockCarePlanUntilIntakeConfirmed(id)) return
  if (preview?.status === 'ACTIVE') {
    void openSheet('care-plan', id)
    return
  }
  goCarePlanCompose({ peopleId: id })
}
function goFollowups() {
  openSheet('followups')
}
function goReports() {
  openSheet('reports')
}
function onReportPublished() {
  const id = sheetPeopleId.value || focusPeopleId.value
  stickyCapability.value = null
  sheetOpen.value = false
  // 按钮收口由 emitAgentReportDraftSettled 带 reportId 完成；这里关抽屉并刷新焦点
  void refreshAfterTaskChange(id)
}

function onReportSettledFromSheet() {
  const id = sheetPeopleId.value || focusPeopleId.value
  if (!id) return
  // 跳过/作废：具体气泡已由 agent-events 收掉；此处补焦点刷新
  void refreshAfterTaskChange(id)
}
function goObservations() {
  openSheet('observations')
}
function goMedications() {
  openSheet('medications')
}
function goAssessments() {
  openSheet('assessments')
}
function goContactPatient() {
  openSheet('care-chat')
}

function openPatientDetail() {
  if (!focusPeopleId.value) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  patientDetailOpen.value = true
}
function openReportUpload() {
  if (!focusPeopleId.value) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  reportFileRef.value?.click()
}

function dragHasFile(e: DragEvent) {
  const types = e.dataTransfer?.types
  if (!types) return false
  return Array.from(types).includes('Files')
}

function resetImageDrop() {
  imageDropActive.value = false
}

function onAgentDragEnter(e: DragEvent) {
  if (!dragHasFile(e)) return
  e.preventDefault()
  imageDropActive.value = true
}

function onAgentDragOver(e: DragEvent) {
  if (!dragHasFile(e)) return
  e.preventDefault()
  if (e.dataTransfer) e.dataTransfer.dropEffect = 'copy'
}

function onAgentDragLeave(e: DragEvent) {
  if (!dragHasFile(e)) return
  const next = e.relatedTarget
  const current = e.currentTarget
  if (next instanceof Node && current instanceof Node && current.contains(next)) return
  imageDropActive.value = false
}

function imageDropHint() {
  if (!focusPeopleId.value) return '请先从左侧选择患者，再松开图片'
  if (isArchivedSession.value) return '请先继续当前会话，再松开图片'
  if (uploading.value || sending.value) return '正在处理，请稍候再拖入'
  return '松开即可开始识别'
}

async function onAgentDrop(e: DragEvent) {
  if (!dragHasFile(e)) return
  e.preventDefault()
  resetImageDrop()
  const files = Array.from(e.dataTransfer?.files || [])
  const file = files.find((item) => item.type.startsWith('image/') || /\.(jpe?g|png|webp)$/i.test(item.name))
  if (!file) {
    ElMessage.warning('请拖入 JPG、PNG 或 WEBP 图片')
    return
  }
  if (files.length > 1) {
    ElMessage.info('一次识别一张，已开始解析第一张图片')
  }
  await ingestReportImage(file)
}

async function onReportFile(e: Event) {
  const inputEl = e.target as HTMLInputElement
  const file = inputEl.files?.[0]
  inputEl.value = ''
  if (!file) return
  await ingestReportImage(file)
}

async function ingestReportImage(file: File) {
  if (uploading.value || sending.value) {
    ElMessage.info('正在处理上一张图片，请稍候')
    return
  }
  if (isArchivedSession.value) {
    ElMessage.info('当前为历史会话，请先点击「继续此会话」')
    return
  }
  if (!focusPeopleId.value) {
    ElMessage.info('请先从左侧选择一位患者')
    return
  }
  if (file.size > 5 * 1024 * 1024) {
    ElMessage.warning('图片大小不能超过 5MB')
    return
  }
  const mime = file.type || 'image/jpeg'
  if (!['image/jpeg', 'image/jpg', 'image/png', 'image/webp'].includes(mime)) {
    ElMessage.warning('仅支持 JPG、PNG、WEBP 图片')
    return
  }
  uploading.value = true
  try {
    const base64 = await readFileAsBase64(file)
    const previewUrl = URL.createObjectURL(file)
    await sendMessage('请识别这张单据', false, null, {
      base64,
      mimeType: mime,
      name: file.name,
      previewUrl,
    })
  } catch {
    uploading.value = false
    ElMessage.error('读取图片失败')
  }
}

function readFileAsBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => {
      const result = String(reader.result || '')
      const comma = result.indexOf(',')
      resolve(comma >= 0 ? result.slice(comma + 1) : result)
    }
    reader.onerror = () => reject(reader.error)
    reader.readAsDataURL(file)
  })
}

function applyReportReview(msg: ChatMessage, extracted: unknown) {
  const preview = buildReportReview(extracted)
  if (!preview) return
  msg.reportReview = preview
  msg.content = reportStatusLine(preview)
  msg.streamContent = ''
  msg.rawStream = ''
}

function applyCarePlanPreview(msg: ChatMessage, extracted: unknown, revised = false) {
  const preview = buildCarePlanChatPreview(extracted)
  if (!preview) return
  msg.carePlanPreview = preview
  msg.content = carePlanStatusLine(preview, revised)
  msg.streamContent = ''
  msg.rawStream = ''
}

function applyOcrExtracted(
  msg: ChatMessage,
  capability: string,
  extracted: unknown,
  peopleId: string,
  previewUrl?: string,
) {
  const review = buildOcrReview(capability, extracted, peopleId, previewUrl, knownMedCodes)
  if (review) msg.ocrReview = review
}

async function confirmOcr(msg: ChatMessage) {
  const review = msg.ocrReview
  if (!review || review.status !== 'pending' || !review.peopleId) return
  if (labOcrUploadBlocked(review)) {
    ElMessage.warning(LAB_TIME_BLOCK_MESSAGE)
    return
  }

  const kindLabel =
    review.kind === 'LAB' ? '检验报告' : review.kind === 'MED' ? '用药单' : '检查报告'
  const timeHint =
    review.kind === 'LAB'
      ? `采样 ${formatOcrDt(review.lab?.sampledAt)}，报告 ${formatOcrDt(review.lab?.reportedAt)}`
      : review.kind === 'MED'
        ? `共 ${review.med?.items?.length ?? 0} 种药品，请核对用法与剂量`
        : `检查时间 ${formatOcrDt(review.exam?.examinedAt)}`
  const confirmTitle = review.kind === 'MED' ? '确认写入用药清单' : '确认入库'
  const confirmText =
    review.kind === 'MED'
      ? `确认将「${review.title || kindLabel}」写入患者用药清单？${timeHint}。`
      : `确认将「${review.title || kindLabel}」写入患者健康数据？请再核对时间：${timeHint}。入库后可在观测数据中查看。`
  try {
    await ElMessageBox.confirm(confirmText, confirmTitle, {
        type: 'warning',
        confirmButtonText: '确认入库',
        cancelButtonText: '再检查一下',
        distinguishCancelAndClose: true,
      },
    )
  } catch {
    return
  }

  review.status = 'saving'
  try {
    const body = buildConfirmBody(review)
    const res = await api<{ data: { reportId: string; title: string; summary: string } }>(
      `/api/b/v1/cockpit/patients/${review.peopleId}/reports/confirm`,
      { method: 'POST', body: JSON.stringify(body) },
    )
    review.status = 'confirmed'
    review.reportId = res.data.reportId
    msg.content = res.data.summary
    if (review.kind === 'MED') {
      msg.actions = [
        {
          type: 'OPEN',
          label: '查看用药清单',
          path: `/workspace/patients/${review.peopleId}/medications`,
        },
      ]
    } else {
      const observation = review.kind === 'EXAM' ? 'exams' : 'labs'
      msg.actions = [
        {
          type: 'OPEN',
          label: review.kind === 'EXAM' ? '查看检查数据' : '查看检验数据',
          path: `/workspace/patients/${review.peopleId}/observations/${observation}`,
        },
      ]
    }
    ElMessage.success(`已写入${res.data.title || '健康数据'}`)
    notifyCockpitTasksPossiblyChanged(review.peopleId)
  } catch (err) {
    review.status = 'pending'
    ElMessage.error(err instanceof Error ? err.message : '入库失败')
  } finally {
    void scrollToBottom()
  }
}

function discardOcr(msg: ChatMessage) {
  const review = msg.ocrReview
  if (!review || (review.status !== 'pending' && review.status !== 'saving')) return
  review.status = 'discarded'
  msg.content = '已取消入库，识别结果未保存。'
  msg.actions = undefined
}

function pendingKindLabel(kind?: string) {
  if (kind === 'CARE_PLAN') return '方案草稿'
  if (kind === 'REPORT') return '报告草稿'
  if (kind === 'OCR_HINT') return 'OCR 预填'
  return '待确认'
}

/** 首诊前（含未分组）的方案草稿：系统按基础信息出的初版，非正式定稿 */
function isPreliminaryPlanContext(f: Focus | null | undefined) {
  if (!f) return false
  if (!f.careTeamId || f.needsCareTeamAssign === true) return true
  const stage = (f.serviceStageCode || '').toUpperCase()
  return stage === 'TEAM_ASSIGN' || stage === 'ARCHIVE' || stage === 'INTAKE'
}

function draftMetaLine(d: PendingDraft) {
  if (d.kind === 'CARE_PLAN' && isPreliminaryPlanContext(focus.value)) {
    return d.summary ? `初版 · ${d.summary}` : '初版预方案'
  }
  const kind = pendingKindLabel(d.kind)
  return d.summary ? `${kind} · ${d.summary}` : kind
}

function draftTitleLine(d: PendingDraft) {
  if (d.kind === 'CARE_PLAN' && isPreliminaryPlanContext(focus.value)) {
    const t = (d.title || '').trim()
    if (!t) return '[初版预方案]'
    if (t.includes('初版') || t.includes('预方案')) return t
    return `[初版预方案] ${t}`
  }
  return d.title
}

/** 右栏/收件箱 CTA：去掉「去」前缀，压到短动作词 */
function shortDraftCta(label?: string | null, fallback = '审阅') {
  let s = String(label || fallback).trim().replace(/^去/, '')
  if (s === '审阅方案' || s === '审阅初版' || s === '审阅报告') return '审阅'
  if (s === '补点评' || s === '去补点评') return '点评'
  if (s.length > 4) s = s.slice(0, 4)
  return s || fallback
}

function openPendingDraft(d: PendingDraft) {
  const peopleId = focusPeopleId.value
  const mode = (d.sheetMode || (d.kind === 'REPORT' ? 'reports' : 'care-plan')) as CockpitSheetMode
  if (peopleId && d.kind === 'REPORT' && d.id) {
    setAgentDraft({
      peopleId,
      mode: 'reports',
      reportId: d.id,
      openReview: true,
    })
  }
  openSheet(mode, peopleId || undefined)
}

function escapePlainHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/\n/g, '<br>')
}

/** 简报正文：按句分段 + 高亮人数/关键名，做成备忘录节奏 */
function formatBriefingHtml(text: string): string {
  const raw = (text || '').trim()
  if (!raw) return ''

  const nameSet = new Set<string>()
  for (const c of cards.value) {
    const n = (c.displayName || '').trim()
    if (n.length >= 2) nameSet.add(n)
  }
  for (const a of briefingMsg.value?.actions || []) {
    const m = (a.label || '').match(/生成(.+?)的/)
    const n = (m?.[1] || '').trim()
    if (n.length >= 2 && n.length <= 8) nameSet.add(n)
  }
  const names = [...nameSet].sort((a, b) => b.length - a.length)

  const escapeChunk = (s: string) =>
    s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')

  const highlightInline = (escaped: string) => {
    let s = escaped.replace(
      /(\d+)\s*(项|位|份|人|天|个|条|次)/g,
      '<strong class="briefing-em">$1&nbsp;$2</strong>',
    )
    for (const name of names) {
      const esc = escapeChunk(name)
      if (!esc || !s.includes(esc)) continue
      s = s.split(esc).join(`<strong class="briefing-em">${esc}</strong>`)
    }
    return s
  }

  // 按句号/问号/感叹号切段；保留标点，去掉空段
  const parts = (raw.match(/[^。！？]+[。！？]?/g) || [raw])
    .map((p) => p.trim())
    .filter(Boolean)
  if (parts.length <= 1) {
    return `<p class="briefing-para">${highlightInline(escapeChunk(raw).replace(/\n/g, '<br>'))}</p>`
  }
  return parts
    .map((p) => `<p class="briefing-para">${highlightInline(escapeChunk(p))}</p>`)
    .join('')
}

const briefingFormattedHtml = computed(() => formatBriefingHtml(briefingShownText.value))

function messageHtml(msg: {
  role: ChatMessage['role']
  content?: string
  streamContent?: string
  streaming?: boolean
}) {
  const raw = msg.streamContent || msg.content || ''
  // 用户/系统气泡不做分节排版，避免深色正文样式盖掉白字
  if (msg.role === 'user' || msg.role === 'system') {
    return escapePlainHtml(raw)
  }
  // 流式中只用轻量转义：避免每帧跑完整分节 HTML 造成卡顿
  if (msg.streaming && msg.streamContent) {
    return escapePlainHtml(raw)
  }
  return formatAssistantPlainHtml(raw)
}

watch(tab, (t) => {
  if (t === 'mine') {
    void searchPatients()
    return
  }
  void loadPriority()
})

const COCKPIT_FOCUS_KEY = 'healix.cockpit.focusPeopleId'
/** 机构+员工当日是否已做过「每日首次 → 机构简报」；跨登录保留，跨自然日重置 */
const COCKPIT_DAY_ORG_START_PREFIX = 'healix.cockpit.dayOrgStart'

let stopCockpitTasksRefresh: (() => void) | null = null
let stopCarePlanUpdated: (() => void) | null = null
let stopCarePlanDraftDiscarded: (() => void) | null = null
let stopReportDraftSettled: (() => void) | null = null
let stopPatientCrossTab: (() => void) | null = null
let stopVisibilityRefresh: (() => void) | null = null

watch(sheetOpen, (open, wasOpen) => {
  // 快捷办理抽屉关闭：随访/录入/方案等可能已改待办
  if (wasOpen && !open) {
    notifyCockpitTasksPossiblyChanged(sheetPeopleId.value || focusPeopleId.value)
  }
})

function localDateYmd(d = new Date()) {
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}

function dayOrgStartStorageKey() {
  const orgId = getCurrentOrgId() || '_'
  const staffId = getStaffId() || '_'
  return `${COCKPIT_DAY_ORG_START_PREFIX}:${orgId}:${staffId}`
}

function hasStartedOrgSessionToday(): boolean {
  try {
    return localStorage.getItem(dayOrgStartStorageKey()) === localDateYmd()
  } catch {
    return false
  }
}

function markOrgSessionStartedToday() {
  try {
    localStorage.setItem(dayOrgStartStorageKey(), localDateYmd())
  } catch {
    /* ignore quota / private mode */
  }
}

/**
 * 自然日首次进入驾驶舱：清空患者焦点，新建机构会话并拉今日简报。
 * 同日再次进入返回 false，由调用方走原恢复逻辑。
 */
async function startFreshOrgSessionForNewDay(): Promise<boolean> {
  if (hasStartedOrgSessionToday()) return false
  // 先打标，避免并发/StrictMode 双挂载重复新建
  markOrgSessionStartedToday()

  focusPeopleId.value = null
  focus.value = null
  stickyCapability.value = null
  try {
    sessionStorage.removeItem(COCKPIT_FOCUS_KEY)
  } catch {
    /* ignore */
  }
  if (route.query.peopleId) {
    const q = { ...route.query }
    delete q.peopleId
    void router.replace({ query: q })
  }

  abortActiveChat('daily-org-start')
  const seq = ++focusSwitchSeq
  try {
    const res = await api<{ data: SessionBundlePayload }>('/api/b/v1/agent/sessions/new', {
      method: 'POST',
      body: JSON.stringify({}),
    })
    if (seq !== focusSwitchSeq || focusPeopleId.value) return true
    revokeMessageBlobs()
    applySessionBundle(res.data, null, { force: true })
    briefingCollapsed.value = true
    await loadBriefing(true)
  } catch (e) {
    // 新建失败则降级拉简报，避免白屏；日期标已写，不会死循环狂建
    ElMessage.warning(e instanceof Error ? e.message : '今日机构会话开启失败，已尝试加载简报')
    if (seq === focusSwitchSeq && !focusPeopleId.value) {
      await loadBriefing(true)
    }
  }
  return true
}

function messageHasPatientGhost(m: ChatMessage) {
  if ((m.actions || []).some((a) => !!a.peopleId || a.path === 'ocr-upload' || a.path === 'observations')) {
    return true
  }
  const text = `${m.content || ''}${m.streamContent || ''}`
  return /已经在您名下|已在您名下|去单据录入|手动录入|位患者等待分组|位患者待分组/.test(text)
}

/** 首次零数据：同步写入会话缓存（UI 以静态气泡为准，避免异步回填闪烁） */
function ensureZeroTeamWelcome() {
  if (!needsPrimaryTeam.value || focusPeopleId.value) return
  if (hasConversationTurns.value) return
  if (messages.value.some(isZeroTeamWelcome)) return
  const welcome: ChatMessage = {
    role: 'assistant',
    content: ZERO_TEAM_WELCOME,
    at: nowClock(),
    intent: 'ORG_ONBOARDING_WELCOME',
  }
  const briefIdx = messages.value.findIndex((m) => isBriefingLike(m))
  if (briefIdx >= 0) {
    const next = messages.value.slice()
    next.splice(briefIdx + 1, 0, welcome)
    messages.value = next
  } else {
    messages.value = [welcome, ...messages.value]
  }
  cacheOrgSession()
}

/** 组被删光后，丢掉还在点名旧患者的机构会话，避免和左侧「先建组」对着干 */
let zeroTeamScrubStarted = false
async function resetOrgChatIfPatientGhosts() {
  if (!needsPrimaryTeam.value || zeroTeamScrubStarted) return
  // 已聚焦患者时，当前是患者会话而非机构会话
  if (focusPeopleId.value) return
  if (!messages.value.some(messageHasPatientGhost)) return
  zeroTeamScrubStarted = true
  abortActiveChat('zero-team-reset')
  focusPeopleId.value = null
  focus.value = null
  try {
    sessionStorage.removeItem(COCKPIT_FOCUS_KEY)
  } catch {
    /* ignore */
  }
  if (route.query.peopleId) {
    const q = { ...route.query }
    delete q.peopleId
    void router.replace({ query: q })
  }
  const seq = ++focusSwitchSeq
  messages.value = []
  orgSessionCache = null
  writeOrgCacheToStorage(null)
  patientSessionCache.clear()
  try {
    const res = await api<{ data: SessionBundlePayload }>('/api/b/v1/agent/sessions/new', {
      method: 'POST',
      body: JSON.stringify({}),
    })
    if (seq !== focusSwitchSeq || focusPeopleId.value) return
    revokeMessageBlobs()
    applySessionBundle(res.data, null, { force: true })
    messages.value = messages.value.filter((m) => !messageHasPatientGhost(m))
  } catch {
    messages.value = []
  }
  ensureZeroTeamWelcome()
}

watch(
  needsPrimaryTeam,
  (need, prev) => {
    if (!need) {
      zeroTeamScrubStarted = false
      return
    }
    // 正从制定页返回恢复患者焦点时，不要往机构空会话塞「分配健管组」欢迎语
    if (focusPeopleId.value) return
    if (prev === false) void resetOrgChatIfPatientGhosts()
    ensureZeroTeamWelcome()
  },
  { immediate: true },
)

onMounted(async () => {
  cockpitViewportMq = window.matchMedia(`(max-width: ${COCKPIT_XL_MIN - 1}px)`)
  syncCompactCockpit(cockpitViewportMq)
  cockpitViewportMq.addEventListener('change', syncCompactCockpit)
  if (chipHandler) chipHandler.value = onChip
  stopCockpitTasksRefresh = onCockpitTasksPossiblyChanged((id) => {
    scheduleRefreshAfterTaskChange(id)
  })
  stopCarePlanUpdated = onAgentCarePlanUpdated(
    () => sheetPeopleId.value || focusPeopleId.value || '',
    () => {
      const id = sheetPeopleId.value || focusPeopleId.value
      if (id) retireCarePlanChatActions(id)
    },
  )
  stopCarePlanDraftDiscarded = onAgentCarePlanDraftDiscarded(
    () => sheetPeopleId.value || focusPeopleId.value || '',
    (id) => {
      retireCarePlanDraftChatActions(id)
      if (focusPeopleId.value === id && stickyCapability.value === 'CARE_PLAN') {
        stickyCapability.value = null
      }
      void refreshAfterTaskChange(id)
    },
  )
  stopReportDraftSettled = onAgentReportDraftSettled(
    () => sheetPeopleId.value || focusPeopleId.value || '',
    (ev) => {
      retireReportReviewChatActions(ev.peopleId, ev.reason, ev.reportId)
      void refreshAfterTaskChange(ev.peopleId)
    },
  )
  // 首诊在新标签提交后，驾驶舱页签收到广播 → 刷新焦点并灰掉办结气泡
  stopPatientCrossTab = subscribePatientCrossTab((ev) => {
    if (!ev.peopleId) return
    if (ev.reason !== 'INTAKE_SUBMITTED' && ev.reason !== 'INTAKE_SUPPLEMENT') return
    scheduleRefreshAfterTaskChange(ev.peopleId)
  })
  const onVis = () => {
    if (document.visibilityState !== 'visible') return
    const id = focusPeopleId.value
    if (id) scheduleRefreshAfterTaskChange(id)
  }
  document.addEventListener('visibilitychange', onVis)
  stopVisibilityRefresh = () => document.removeEventListener('visibilitychange', onVis)
  try {
    const qPeople = typeof route.query.peopleId === 'string' ? route.query.peopleId : ''
    // 带 peopleId 返回时：在任何 await 之前铺好患者会话，避免加载期闪机构「分配健管组」
    if (qPeople) {
      focusPeopleId.value = qPeople
      applyPatientSessionCache(qPeople)
      markOrgSessionStartedToday()
    }

    // 先按「立即处理」拉名单，便于判定默认 Tab；左栏在 leftRailReady 前只显示骨架，避免闪「新手起步」
    tab.value = 'urgent'
    await Promise.all([loadSummary(), loadPriority(), loadCapabilities(), loadDraftInbox()])
    // 始终拉「我的患者」：刷新后也能立刻看到「未分组」兜底，并避免冷启动误判
    await searchPatients()

    const qTabRaw = typeof route.query.tab === 'string' ? route.query.tab : ''
    const qTab = qTabRaw === 'intake' ? 'urgent' : qTabRaw
    if (qTab === 'urgent' || qTab === 'watch' || qTab === 'mine') {
      tab.value = qTab
      if (qTab === 'mine') await searchPatients()
      else if (qTab === 'watch') await loadPriority()
    } else {
      applyDefaultCockpitTab()
    }

    if (qPeople && route.query.from === 'today-tasks') {
      zeroTeamGuideSkipped.value = true
      handoffTaskId.value = typeof route.query.taskId === 'string' ? route.query.taskId : null
      await selectPatient(qPeople, { forceRestore: true })
      // 衔接参数只消费一次，刷新页面不再重复引导
      if (route.path.startsWith('/workspace/cockpit') && route.query.from) {
        const q = { ...route.query }
        delete q.from
        delete q.taskId
        void router.replace({ query: q })
      }
    } else if (qPeople) {
      await selectPatient(qPeople, { autoAsk: false, forceRestore: true })
    } else {
      const freshDay = await startFreshOrgSessionForNewDay()
      if (!freshDay) {
        await loadBriefing(false)
        try {
          sessionStorage.removeItem(COCKPIT_FOCUS_KEY)
        } catch {
          /* ignore */
        }
      }
    }

    if (tab.value === 'urgent' || tab.value === 'watch') void loadPriority()
    await resetOrgChatIfPatientGhosts()
    if (!focusPeopleId.value) ensureZeroTeamWelcome()
    // 无 URL tab 时，按立即处理是否有数据再定一次默认落点
    if (qTab !== 'urgent' && qTab !== 'watch' && qTab !== 'mine') {
      applyDefaultCockpitTab()
    }
    if (hasWorkbenchOnboarding()) {
      if (focusPeopleId.value || needsPrimaryTeam.value) setWorkbenchOnboarding(false)
      else {
        tab.value = 'mine'
        zeroTeamGuideBypass.value = true
      }
    }
    leftRailReady.value = true
  } catch (e) {
    leftRailReady.value = true
    ElMessage.error(e instanceof Error ? e.message : '驾驶舱加载失败')
  }
})

onUnmounted(() => {
  cancelVoiceCapture()
  // 离开驾驶舱（如进制定页）时固化当前患者会话，返回可直接恢复
  if (focusPeopleId.value) cachePatientSession(focusPeopleId.value)
  else cacheOrgSession()
  cockpitViewportMq?.removeEventListener('change', syncCompactCockpit)
  cockpitViewportMq = null
  stopCockpitTasksRefresh?.()
  stopCockpitTasksRefresh = null
  stopCarePlanUpdated?.()
  stopCarePlanUpdated = null
  stopCarePlanDraftDiscarded?.()
  stopCarePlanDraftDiscarded = null
  stopReportDraftSettled?.()
  stopReportDraftSettled = null
  stopPatientCrossTab?.()
  stopPatientCrossTab = null
  stopVisibilityRefresh?.()
  stopVisibilityRefresh = null
  if (refreshTasksTimer) {
    clearTimeout(refreshTasksTimer)
    refreshTasksTimer = null
  }
})

/* ---------- 首次进入引导工作台：复用驾驶舱的名单、会话与动作 ---------- */

const workbenchBridge = computed<WbBridge>(() => ({
  teams: fullMinePatientGroups.value.filter((g) => !isUnassignedMineGroup(g)),
  pool: fullMinePatientGroups.value.find((g) => isUnassignedMineGroup(g))?.cards || [],
  poolCount: unassignedGuideCount.value,
  loading: searchLoading.value,
  hasTeam: !needsPrimaryTeam.value,
  chatOpen: workbenchChatOpen.value,
  sending: sending.value || uploading.value,
  historyBusy: historyBusy.value,
  historyLoading: historyLoading.value,
  history: historyRows.value.map((row) => ({
    id: row.sessionId,
    title: row.title || '未命名会话',
    preview: row.preview || '暂无消息',
    at: formatSessionTime(row.gmtModified || row.gmtCreated),
    count: row.messageCount || 0,
    status: sessionStatusLabel(row.status),
    active: row.sessionId === sessionId.value,
  })),
  archived: isArchivedSession.value,
  recording: recording.value,
  recognizing: recognizing.value,
  recordSeconds: recordSeconds.value,
  placeholder:
    createArchiveOpen.value || (isArchivedSession.value && workbenchChatOpen.value)
      ? composerPlaceholder.value
      : '描述一位患者的情况，或直接粘贴健康资料',
}))

const workbenchMessages = computed(() => {
  const list = threadMessages.value
    .map((msg, idx) => ({ msg, idx }))
    .filter(({ msg }) => !isZeroTeamWelcome(msg) && !isBriefingLike(msg))
  if (list.length || !isArchivedSession.value) return list
  return messages.value.map((msg, idx) => ({ msg, idx }))
})

function leaveAgentWorkbench() {
  zeroTeamGuideSkipped.value = true
  workbenchChatOpen.value = false
  setWorkbenchOnboarding(false)
}

watch(focusPeopleId, (id) => {
  if (id && showAgentWorkbench.value) leaveAgentWorkbench()
})

watch(createCareTeamOpen, (open) => {
  if (!open || !showAgentWorkbench.value) return
  const name = createCareTeamPresetName.value || ''
  createCareTeamOpen.value = false
  agentWorkbenchRef.value?.openCreateTeam(name)
})

watch(createArchiveOpen, (open) => {
  if (!open && showAgentWorkbench.value) void refreshWorkbenchRoster()
})

async function refreshWorkbenchRoster() {
  searchKeyword.value = ''
  try {
    await Promise.all([loadSummary(), searchPatients()])
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '刷新患者列表失败')
  }
}

function pushWorkbenchReply(userText: string, reply: Omit<ChatMessage, 'role'>) {
  messages.value.push({ role: 'user', content: userText, at: nowClock() })
  messages.value.push({ role: 'assistant', at: nowClock(), ...reply })
  cacheOrgSession()
  void scrollToBottom()
}

async function sendFromWorkbench(text: string) {
  if (sending.value || historyBusy.value) return
  if (text === POOL_PROMPT && !needsPrimaryTeam.value) {
    agentWorkbenchRef.value?.openPool()
    return
  }
  if (isArchivedSession.value && !workbenchChatOpen.value) {
    await startNewChat()
    if (isArchivedSession.value) return
  }
  if (isArchivedSession.value) {
    ElMessage.info('当前为历史会话，请先点击「继续此会话」')
    return
  }
  workbenchChatOpen.value = true
  if (input.value.trim() === text) input.value = ''

  // 「帮我建一个高血压管理组」这类带方向的建组话术
  const named = text.match(/^(?:帮我|请|我想|我要|麻烦)?(?:再)?(?:建|创建|新建)(?:一个|个)?([^，,。？?]{1,16}组)$/)
  if (named?.[1] && !asksCreateCareTeamIntent(text) && !/患者|分组|入组/.test(named[1])) {
    const name = named[1].trim()
    pushWorkbenchReply(text, {
      content: `好的，已为您打开创建面板并填写名称「${name}」，请点击确认创建。`,
      actions: [{ type: 'NAVIGATE', path: 'create-care-team', label: '打开创建面板', payload: { name } }],
      intent: 'ORG_CHAT_OPEN_CREATE_CARE_TEAM',
    })
    agentWorkbenchRef.value?.openCreateTeam(name)
    return
  }

  if (text === POOL_PROMPT) {
    await refreshWorkbenchRoster()
    const pool = unassignedMineGroup.value?.cards || []
    if (!pool.length) {
      pushWorkbenchReply(text, {
        content: '公共池目前没有待认领患者。',
        actions: [{ type: 'NAVIGATE', path: 'create-care-team', label: '去创建我的健管组' }],
      })
      return
    }
    const counts = new Map<string, number>()
    for (const c of pool) for (const t of c.diseaseLabels || []) counts.set(t, (counts.get(t) ?? 0) + 1)
    const top = [...counts].sort((a, b) => b[1] - a[1]).slice(0, 3)
    const names = pool.slice(0, 5).map((c) => c.displayName).join('、')
    pushWorkbenchReply(text, {
      content:
        `公共池目前有 ${pool.length} 位患者待认领：${names}${pool.length > 5 ? ' 等' : ''}。` +
        (top.length ? `\n其中较多的是：${top.map(([t, n]) => `${t} ${n} 位`).join('，')}。` : '') +
        '\n先创建一个健管组，就可以把他们认领到组里。',
      actions: [
        { type: 'NAVIGATE', path: 'create-care-team', label: '去创建我的健管组' },
        { type: 'NAVIGATE', path: 'unassigned-workbench', label: '打开公共池' },
      ],
    })
    return
  }

  await sendMessage(text, true)
  if (showAgentWorkbench.value && !searchKeyword.value.trim()) void refreshWorkbenchRoster()
}

/** 引导工作台的公共池在建组前也可查看 */
function isWorkbenchPoolAction(a: AgentAction) {
  return isUnassignedWorkbenchAction(a) && (needsPrimaryTeam.value || a.payload?.disabled !== true)
}

function isWorkbenchActionLocked(a: AgentAction) {
  return !isWorkbenchPoolAction(a) && isBubbleActionLocked(a)
}

function onWorkbenchAction(a: AgentAction) {
  if (isWorkbenchPoolAction(a)) {
    agentWorkbenchRef.value?.openPool()
    return
  }
  if (isBubbleActionLocked(a)) {
    onBubbleActionClick(a)
    return
  }
  if (a.type === 'SET_COCKPIT_TAB' && a.path) {
    if (/未分组/.test(a.label || '')) {
      agentWorkbenchRef.value?.openPool()
      return
    }
    const next = a.path === 'intake' ? 'urgent' : a.path
    if (next === 'urgent' || next === 'watch' || next === 'mine') tab.value = next
    return
  }
  if (a.type === 'TODAY_BOARD' && !needsPrimaryTeam.value) leaveAgentWorkbench()
  if (
    !needsPrimaryTeam.value &&
    a.peopleId &&
    (a.type === 'OPEN_SHEET' || a.type === 'PREVIEW' || isCarePlanPath(a.path) || isFollowupPath(a.path))
  ) {
    void selectPatient(a.peopleId, { autoAsk: false }).then(() => runAction(a))
    return
  }
  onBubbleActionClick(a)
}

async function onWorkbenchTeamCreated(team: WbTeam) {
  await onCareTeamCreated(team)
}

async function onWorkbenchClaimed(payload: { peopleIds: string[]; careTeamId: string; careTeamName: string }) {
  workbenchChatOpen.value = false
  await onUnassignedBatchAssigned(payload)
}

function onWorkbenchManage(peopleId: string) {
  leaveAgentWorkbench()
  tab.value = 'mine'
  const card = minePatientGroups.value.flatMap((g) => g.cards).find((c) => c.peopleId === peopleId)
  void selectPatient(peopleId, { autoAsk: true, reason: card?.topReason })
}

function onWorkbenchArchive(team?: WbTeam) {
  openCreateArchiveDrawer(null, team ? { id: team.id, name: team.name } : null)
}

async function onWorkbenchNewChat() {
  input.value = ''
  if (hasConversationTurns.value || isArchivedSession.value) await startNewChat()
  workbenchChatOpen.value = false
}

async function onWorkbenchSession(id: string) {
  const row = historyRows.value.find((r) => r.sessionId === id)
  if (!row) return
  await openHistorySession(row)
  workbenchChatOpen.value = true
  void scrollToBottom()
}

function onWorkbenchGuide() {
  workbenchChatOpen.value = false
}
</script>

<template>
  <div class="cockpit" :class="{ 'cockpit--zero-team': showZeroTeamGuide || showAgentWorkbench }">
    <!-- 首屏加载：避免未建组态先闪三栏骨架 -->
    <div
      v-if="!leftRailReady"
      class="cockpit-boot"
      v-loading="true"
      aria-label="正在加载智能驾驶舱"
    />

    <!-- 未建组：对照设计稿 1:1；能力胶囊文案为服务闭环 1~6 -->
    <div v-else-if="showZeroTeamGuide" class="zero-team-guide" aria-label="智能体与健管师协作引导">
      <div class="zt-page">
        <header class="zt-welcome">
          <div class="zt-welcome-copy">
            <h1>欢迎使用 Healix 智能健管工作台</h1>
            <p>让 AI 成为您的专业助手，与您一起守护每一位用户的健康</p>
          </div>
          <div class="zt-welcome-actions">
            <button type="button" class="zt-welcome-btn is-primary" @click="enterAgentWorkbenchFromGuide()">
              进入健管工作台
              <svg viewBox="0 0 16 16" width="14" height="14" fill="none" aria-hidden="true">
                <path d="M3 8h10M9 4l4 4-4 4" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>
            <button type="button" class="zt-welcome-btn" @click="createFirstClientFromGuide">
              新建首位客户
            </button>
          </div>
        </header>

        <div class="zt-main-grid">
          <section class="zt-visual" aria-label="协作主视觉">
            <div
              class="zt-orbit"
              :class="{ 'has-cap-active': !!activeZeroTeamCapKey }"
            >
              <!--
                画幅 16:10。插画柔边浮动 + SVG 虚线轨道；6 胶囊环绕。
              -->
              <div class="zt-orbit-stage">
                <!-- 大屏：SVG 星轨 + 插画叠层；小屏：仅插画，胶囊改下方网格 -->
                <div class="zt-orbit-hero">
                  <svg class="zt-orbit-track" viewBox="0 0 800 500" aria-hidden="true">
                    <ellipse class="zt-orbit-glow" cx="400" cy="250" rx="372" ry="222" />
                    <ellipse
                      class="zt-orbit-dash"
                      cx="400"
                      cy="250"
                      rx="352"
                      ry="208"
                      fill="none"
                      stroke="#60A5FA"
                      stroke-width="1.75"
                      stroke-dasharray="7 7"
                    />
                    <path class="zt-orbit-spoke" :class="{ 'is-active': activeZeroTeamCapKey === 'archive' }" d="M300 92 C340 140 360 180 400 250" />
                    <path class="zt-orbit-spoke" :class="{ 'is-active': activeZeroTeamCapKey === 'assess-parse' }" d="M248 250 C300 250 340 250 400 250" />
                    <path class="zt-orbit-spoke" :class="{ 'is-active': activeZeroTeamCapKey === 'plan-gen' }" d="M300 408 C340 360 360 320 400 250" />
                    <path class="zt-orbit-spoke" :class="{ 'is-active': activeZeroTeamCapKey === 'followup' }" d="M500 92 C460 140 440 180 400 250" />
                    <path class="zt-orbit-spoke" :class="{ 'is-active': activeZeroTeamCapKey === 'portrait' }" d="M552 250 C500 250 460 250 400 250" />
                    <path class="zt-orbit-spoke" :class="{ 'is-active': activeZeroTeamCapKey === 'report-ocr' }" d="M500 408 C460 360 440 320 400 250" />
                  </svg>
                  <img
                    class="zt-visual-img"
                    :src="ZERO_TEAM_HERO_SRC"
                    alt="健管智能体与健管师并肩协作"
                  />
                </div>

                <div class="zt-caps-board">
                  <ul class="zt-caps zt-caps--left" aria-label="建档、评估与报告">
                    <li
                      v-for="(cap, idx) in zeroTeamCapsLeft"
                      :key="cap.key"
                      class="zt-cap"
                      :class="[
                        'zt-cap--L' + (idx + 1),
                        'zt-cap--step-' + cap.step,
                        { 'is-active': activeZeroTeamCapKey === cap.key },
                      ]"
                    >
                      <button
                        type="button"
                        class="zt-cap-btn"
                        :aria-pressed="activeZeroTeamCapKey === cap.key"
                        @click="toggleZeroTeamCap(cap.key, $event)"
                      >
                        <span class="zt-cap-ico" aria-hidden="true">
                          <CapabilityGlyph :name="cap.key" :size="18" />
                        </span>
                        <span class="zt-cap-copy">
                          <strong>{{ cap.title }}</strong>
                          <em>{{ cap.desc }}</em>
                        </span>
                        <span
                          v-if="activeZeroTeamCapKey === cap.key"
                          class="zt-cap-go"
                          aria-hidden="true"
                        >
                          <svg viewBox="0 0 16 16" width="12" height="12" fill="none">
                            <path d="M6 3.5 10.5 8 6 12.5" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
                          </svg>
                        </span>
                      </button>
                    </li>
                  </ul>

                  <ul class="zt-caps zt-caps--right" aria-label="随访、方案与画像">
                    <li
                      v-for="(cap, idx) in zeroTeamCapsRight"
                      :key="cap.key"
                      class="zt-cap"
                      :class="[
                        'zt-cap--R' + (idx + 1),
                        'zt-cap--step-' + cap.step,
                        { 'is-active': activeZeroTeamCapKey === cap.key },
                      ]"
                    >
                      <button
                        type="button"
                        class="zt-cap-btn"
                        :aria-pressed="activeZeroTeamCapKey === cap.key"
                        @click="toggleZeroTeamCap(cap.key, $event)"
                      >
                        <span class="zt-cap-ico" aria-hidden="true">
                          <CapabilityGlyph :name="cap.key" :size="18" />
                        </span>
                        <span class="zt-cap-copy">
                          <strong>{{ cap.title }}</strong>
                          <em>{{ cap.desc }}</em>
                        </span>
                        <span
                          v-if="activeZeroTeamCapKey === cap.key"
                          class="zt-cap-go"
                          aria-hidden="true"
                        >
                          <svg viewBox="0 0 16 16" width="12" height="12" fill="none">
                            <path d="M6 3.5 10.5 8 6 12.5" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
                          </svg>
                        </span>
                      </button>
                    </li>
                  </ul>
                </div>
              </div>
            </div>
          </section>

          <div class="zt-pair-col-wrap" :class="{ 'is-demo': !!activeZeroTeamCap }">
            <AgentCapabilityPanel
              v-if="activeZeroTeamCap"
              :capability="activeZeroTeamCap"
              :play="ztCapPlay"
              :play-key="ztCapPlayKey"
              :flow-index="activeServiceFlowIndex"
              v-model:profile-mode="ztProfileMode"
              @replay="replayZeroTeamCapDemo"
              @done="onZtDemoDone"
              @interact="stopZtFlowAuto"
            />
            <aside v-else class="zt-pair-card">
              <div class="zt-pair-head">
                <span class="zt-star" aria-hidden="true">✦</span>
                <div>
                  <h2>健管师 + AI 智能体 携手共进</h2>
                  <p>AI 处理繁琐工作，您专注专业服务。</p>
                </div>
              </div>

              <div class="zt-pair-body">
                <div class="zt-pair-col zt-pair-col--ai">
                  <div class="zt-pair-col-head">
                    <span class="zt-pair-badge zt-pair-badge--ai" aria-hidden="true">AI</span>
                    <div>
                      <h3>AI 智能体 · 做好「执行者」</h3>
                    </div>
                  </div>
                  <ul>
                    <li v-for="item in zeroTeamAgentDuties" :key="item">{{ item }}</li>
                  </ul>
                </div>
                <div class="zt-pair-plus" aria-hidden="true">+</div>
                <div class="zt-pair-col zt-pair-col--pro">
                  <div class="zt-pair-col-head">
                    <span class="zt-pair-badge zt-pair-badge--pro" aria-hidden="true">人</span>
                    <div>
                      <h3>健管师 · 做好「专业者」</h3>
                    </div>
                  </div>
                  <ul>
                    <li v-for="item in zeroTeamProDuties" :key="item">{{ item }}</li>
                  </ul>
                </div>
              </div>

              <div class="zt-pair-value">
                <div class="zt-pair-value-title">
                  <span aria-hidden="true">🏆</span>
                  <strong>共同为用户提供更专业、更有温度的健康管理服务</strong>
                </div>
              </div>
            </aside>
          </div>
        </div>

        <div class="zt-action-grid">
          <ServiceFlowCard
            class="zt-quick-card"
            :active-index="activeServiceFlowIndex"
            @select="selectServiceFlowStage"
          />

          <section class="zt-talk-card">
            <div class="zt-talk-head">
              <div class="zt-talk-who">
                <img :src="AGENT_LOGO" :alt="AGENT_NAME" />
                <span>与 AI 健管智能体对话</span>
              </div>
              <em class="zt-talk-live">可直接体验</em>
            </div>
            <div class="zt-talk-chips" aria-label="快捷问题">
              <button
                v-for="chip in zeroTeamTalkPreviews"
                :key="chip.key"
                type="button"
                class="zt-talk-chip"
                @click="previewZeroTeamTalkExample(chip.key)"
              >
                {{ chip.label }}
              </button>
            </div>
            <div class="zt-talk-greet">
              <p>
                <svg viewBox="0 0 16 16" width="14" height="14" fill="none" aria-hidden="true">
                  <path d="M8 1.8c.5 3.3 2.4 5.2 5.7 5.7-3.3.5-5.2 2.4-5.7 5.7-.5-3.3-2.4-5.2-5.7-5.7 3.3-.5 5.2-2.4 5.7-5.7Z" stroke="currentColor" stroke-width="1.4" stroke-linejoin="round" />
                </svg>
                <span>选一个常见场景，或直接输入你的患者情况试试看</span>
              </p>
            </div>
            <div class="zt-talk-input">
              <input
                ref="zeroTeamTalkInputRef"
                v-model="zeroTeamDraft"
                type="text"
                placeholder="例如：了解如何为患者制定健康管理方案……"
                @keydown.enter.prevent="trySendZeroTeamDraft"
              />
              <button type="button" aria-label="发送并进入工作台" @click="trySendZeroTeamDraft">
                →
              </button>
            </div>
          </section>
        </div>
      </div>
    </div>

    <div
      v-else
      class="board"
      :class="{
        'focus-collapsed': focusPanelCollapsed || isCompactCockpit,
        'is-cold-start': isColdStart,
        'is-compact': isCompactCockpit,
        'is-workbench': showAgentWorkbench,
      }"
    >
      <!-- 左：今日优先 / 冷启动步骤清单 -->
      <section class="col left" :class="{ 'is-onboarding': leftRailReady && isColdStart }">
        <div class="col-head">
          <div class="col-head-text">
            <h3>{{ leftRailReady && isColdStart ? '新手起步' : '今日优先' }}</h3>
            <p v-if="!leftRailReady || isColdStart || tab !== 'mine'" class="sub">
              {{
                !leftRailReady
                  ? '正在同步今日工作…'
                  : isColdStart
                    ? '按步骤完成即可开始服务'
                    : tab === 'watch'
                      ? '个人重点关注患者'
                      : leftUrgentSub
              }}
            </p>
          </div>
          <div v-if="leftRailReady && !isColdStart" class="col-actions">
            <button
              type="button"
              class="list-refresh"
              :class="{ spinning: listRefreshing }"
              :disabled="listRefreshing"
              :title="tab === 'mine' ? '刷新我的患者' : tab === 'watch' ? '刷新我的关注' : '刷新'"
              :aria-label="listRefreshing ? '正在刷新' : '刷新今日优先'"
              @click="refreshLeftList"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <path d="M21 12a9 9 0 0 1-15.5 6.2L3 16" />
                <path d="M3 21v-5h5" />
                <path d="M3 12a9 9 0 0 1 15.5-6.2L21 8" />
                <path d="M21 3v5h-5" />
              </svg>
            </button>
          </div>
        </div>

        <div v-if="!leftRailReady" class="left-boot" v-loading="true" aria-label="正在加载今日优先" />

        <template v-else-if="isColdStart">
          <div class="onboarding-scroll" aria-label="新手任务清单">
            <div class="onboarding-checklist">
            <div
              v-for="(step, si) in onboardingSteps"
              :key="step.key"
              class="ob-step"
              :class="[
                step.status,
                {
                  pulse:
                    (step.key === 'archive' && pulseArchiveStep && step.status === 'active') ||
                    (step.key === 'team' && pulseTeamStep && step.status === 'active'),
                },
              ]"
            >
              <span class="ob-mark" aria-hidden="true">
                <template v-if="step.status === 'done'"></template>
                <template v-else-if="step.status === 'locked'">
                  <svg viewBox="0 0 16 16" width="12" height="12" fill="currentColor" aria-hidden="true">
                    <path d="M4.5 7V5.5a3.5 3.5 0 0 1 7 0V7h.75A1.75 1.75 0 0 1 14 8.75v4.5A1.75 1.75 0 0 1 12.25 15h-8.5A1.75 1.75 0 0 1 2 13.25v-4.5A1.75 1.75 0 0 1 3.75 7H4.5Zm1.5 0h4V5.5a2 2 0 1 0-4 0V7Z" />
                  </svg>
                </template>
                <template v-else>{{ si + 1 }}</template>
              </span>
              <div class="ob-body">
                <strong class="ob-title">
                  {{ ['第一步', '第二步', '第三步'][si] }}：{{ step.title }}
                </strong>
                <p class="ob-desc">{{ step.desc }}</p>
                <button
                  v-if="step.cta && !(createArchiveOpen && step.key === 'archive')"
                  type="button"
                  class="onboarding-cta"
                  @click="runOnboardingStep(step.key)"
                >
                  {{ step.cta }}
                </button>
              </div>
            </div>
            </div>
          </div>
        </template>
        <template v-else>
          <div class="priority-tabs" role="tablist">
            <button
              type="button"
              role="tab"
              :aria-selected="tab === 'urgent'"
              :class="{ active: tab === 'urgent' }"
              title="立即处理：有待办、需跟进的人"
              @click="tab = 'urgent'"
            >
              <span class="tab-label">立即处理</span>
              <span
                v-if="summary.overdueCount"
                class="count warn"
                :title="`逾期待办 ${summary.overdueCount}`"
              >{{ summary.overdueCount }}</span>
              <span
                v-else-if="summary.urgentCount"
                class="count"
                :title="`待办 ${summary.urgentCount}`"
              >{{ summary.urgentCount }}</span>
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="tab === 'watch'"
              :class="{ active: tab === 'watch' }"
              title="我的关注"
              @click="tab = 'watch'"
            >
              <span class="tab-label">我的关注</span>
              <span v-if="summary.watchCount" class="count">{{ summary.watchCount }}</span>
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="tab === 'mine'"
              :class="{ active: tab === 'mine' }"
              title="我的患者"
              @click="tab = 'mine'"
            >
              <span class="tab-label">我的患者</span>
              <span v-if="mineAssignedCount" class="count muted" :title="mineTabCountTitle">{{ mineAssignedCount }}</span>
            </button>
          </div>

          <div class="search-box">
            <div class="search-row">
              <input
                v-model="searchKeyword"
                type="search"
                class="search-input"
                :placeholder="listSearchPlaceholder"
                autocomplete="off"
                @input="onSearchInput"
                @keydown.enter.prevent="onSearchEnter"
              />
              <button
                v-if="tab === 'mine'"
                type="button"
                class="new-team-btn"
                title="新建健管组"
                @click="openCreateCareTeamFromList"
              >
                + 新建组
              </button>
            </div>
          </div>

          <button
            v-if="unassignedGuideCount > 0 && !(tab === 'mine' && searchKeyword.trim())"
            type="button"
            class="unassigned-banner"
            title="前往健管组公共池认领患者"
            @click="openUnassignedInbox"
          >
            <span class="unassigned-banner-text">
              {{ unassignedGuideCount }} 位公共池患者待认领，点击去处理
            </span>
            <span class="unassigned-banner-arrow" aria-hidden="true">
              →
            </span>
          </button>

          <div class="card-list" :class="{ 'is-flat': tab !== 'mine' }" v-loading="tab === 'mine' ? searchLoading : loading">
            <template v-if="tab === 'mine'">
              <section
                v-for="g in displayMinePatientGroups"
                :key="g.careTeamId"
                class="team-group"
                :data-care-team-id="g.careTeamId"
                :class="{
                  collapsed: isMineTeamCollapsed(g.careTeamId),
                  unassigned: isUnassignedMineGroup(g),
                }"
              >
                <div class="team-group-head-row">
                  <button
                    type="button"
                    class="team-group-head"
                    :aria-expanded="!isMineTeamCollapsed(g.careTeamId)"
                    :title="
                      isMineTeamCollapsed(g.careTeamId)
                        ? isUnassignedMineGroup(g)
                          ? '展开未分组'
                          : '展开健管组'
                        : isUnassignedMineGroup(g)
                          ? '折叠未分组'
                          : '折叠健管组'
                    "
                    @click="toggleMineTeam(g.careTeamId)"
                  >
                    <span class="team-group-caret" aria-hidden="true">
                      <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="2">
                        <path d="M4 6l4 4 4-4" stroke-linecap="round" stroke-linejoin="round" />
                      </svg>
                    </span>
                    <span class="team-group-name">
                      {{ g.careTeamName }}<span
                        class="team-group-count"
                        :class="{ warn: isUnassignedMineGroup(g) && g.cards.length }"
                      >（{{ g.cards.length }}人）</span>
                    </span>
                  </button>
                  <button
                    v-if="!createArchiveOpen && !isUnassignedMineGroup(g)"
                    type="button"
                    class="team-group-add"
                    :title="`添加患者到「${g.careTeamName}」`"
                    @click.stop="
                      openCreateArchiveDrawer(null, {
                        id: g.careTeamId,
                        name: g.careTeamName,
                      })
                    "
                  >
                    +
                  </button>
                </div>
                <div
                  v-show="!isMineTeamCollapsed(g.careTeamId)"
                  class="team-group-body"
                >
                <template v-for="block in mineTeamRenderBlocks(g)" :key="block.key">
                  <button
                    v-if="block.kind === 'bucket-head'"
                    type="button"
                    class="stage-bucket-head"
                    :class="`tone-${block.bucketKey}`"
                    :aria-expanded="!isMineStageBucketCollapsed(block.careTeamId, block.bucketKey)"
                    @click="toggleMineStageBucket(block.careTeamId, block.bucketKey)"
                  >
                    <span
                      class="stage-bucket-caret"
                      :class="{ collapsed: isMineStageBucketCollapsed(block.careTeamId, block.bucketKey) }"
                      aria-hidden="true"
                    >
                      <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="2">
                        <path d="M4 6l4 4 4-4" stroke-linecap="round" stroke-linejoin="round" />
                      </svg>
                    </span>
                    <span class="stage-bucket-dot" aria-hidden="true" />
                    <span>{{ block.label }}</span>
                    <span class="stage-bucket-count">({{ block.count }})</span>
                  </button>
                  <button
                    v-else-if="block.kind === 'more'"
                    type="button"
                    class="team-expand-more"
                    @click="block.onExpand()"
                  >
                    展开查看剩余 {{ block.remain }} 人
                  </button>
                  <div
                    v-else
                    class="person-card"
                    :class="{ active: focusPeopleId === block.card.peopleId }"
                    role="button"
                    tabindex="0"
                    @click="
                      selectPatient(block.card.peopleId, {
                        autoAsk: true,
                        reason:
                          block.card.topReason ||
                          (isUnassignedMineGroup(g) ? '待分配健管组' : '我的患者'),
                      })
                    "
                    @keydown.enter.prevent="
                      selectPatient(block.card.peopleId, {
                        autoAsk: true,
                        reason:
                          block.card.topReason ||
                          (isUnassignedMineGroup(g) ? '待分配健管组' : '我的患者'),
                      })
                    "
                  >
                    <div class="card-top">
                      <span class="avatar" aria-hidden="true">{{ nameInitial(block.card.displayName) }}</span>
                      <div class="card-id">
                        <div class="card-line">
                          <strong class="name" :title="block.card.displayName || block.card.peopleId">{{
                            block.card.displayName || block.card.peopleId
                          }}</strong>
                          <span
                            v-if="cardListAction(block.card)"
                            role="button"
                            tabindex="0"
                            class="risk risk-cta"
                            :class="cardListAction(block.card)!.tone"
                            :title="cardListAction(block.card)!.text"
                            @click="onCardNodeAction($event, block.card)"
                            @keydown.enter.stop.prevent="onCardNodeAction($event, block.card)"
                          >
                            {{ cardListAction(block.card)!.text }}
                          </span>
                          <span
                            v-else-if="cardListStatus(block.card)"
                            class="risk plain"
                            :class="cardListStatus(block.card)!.tone"
                          >
                            {{ cardListStatus(block.card)!.text }}
                          </span>
                        </div>
                        <span v-if="cardMeta(block.card)" class="card-meta">{{ cardMeta(block.card) }}</span>
                        <span
                          v-if="cardPrimaryReason(block.card)"
                          class="card-reason"
                          :class="`is-${cardPrimaryReason(block.card)!.tone}`"
                        >
                          <i class="dot" aria-hidden="true" />
                          {{ cardPrimaryReason(block.card)!.text }}
                        </span>
                      </div>
                    </div>
                    <div class="card-foot only-more">
                      <el-dropdown
                        trigger="click"
                        @command="(cmd: string | number) => onPersonCardMenu(cmd, block.card)"
                        @click.stop
                      >
                        <button
                          type="button"
                          class="card-more"
                          title="更多操作"
                          aria-label="更多操作"
                          @click.stop
                          @keydown.enter.stop
                        >
                          ···
                        </button>
                        <template #dropdown>
                          <el-dropdown-menu>
                            <el-dropdown-item
                              v-if="isUnassignedCard(block.card) || isUnassignedMineGroup(g)"
                              command="assign"
                            >
                              分配健管组
                            </el-dropdown-item>
                            <el-dropdown-item v-else command="assign">变更健管组</el-dropdown-item>
                            <el-dropdown-item command="remove" divided>
                              删除档案
                            </el-dropdown-item>
                          </el-dropdown-menu>
                        </template>
                      </el-dropdown>
                    </div>
                  </div>
                </template>
                <div
                  v-if="!g.cards.length && !isUnassignedMineGroup(g)"
                  class="team-group-empty"
                >
                  <span>本组暂无患者</span>
                  <button
                    v-if="!createArchiveOpen"
                    type="button"
                    class="team-group-empty-add"
                    @click="
                      openCreateArchiveDrawer(null, {
                        id: g.careTeamId,
                        name: g.careTeamName,
                      })
                    "
                  >
                    + 添加
                  </button>
                  <span v-else class="team-group-empty-hint">请在右侧表单填写</span>
                </div>
                </div>
              </section>
            </template>
            <template v-else>
              <button
                v-for="c in listCards"
                :key="c.peopleId"
                type="button"
                class="person-card"
                :class="{ active: focusPeopleId === c.peopleId }"
                @click="
                  selectPatient(c.peopleId, {
                    autoAsk: true,
                    reason: c.topReason,
                  })
                "
              >
                <div class="card-top">
                  <span class="avatar" aria-hidden="true">{{ nameInitial(c.displayName) }}</span>
                  <div class="card-id">
                    <div class="card-line">
                      <strong class="name" :title="c.displayName || c.peopleId">{{
                        c.displayName || c.peopleId
                      }}</strong>
                      <span
                        v-if="cardListAction(c)"
                        role="button"
                        tabindex="0"
                        class="risk risk-cta"
                        :class="cardListAction(c)!.tone"
                        :title="cardListAction(c)!.text"
                        @click="onCardNodeAction($event, c)"
                        @keydown.enter.stop.prevent="onCardNodeAction($event, c)"
                      >
                        {{ cardListAction(c)!.text }}
                      </span>
                      <span
                        v-else-if="cardListStatus(c)"
                        class="risk plain"
                        :class="cardListStatus(c)!.tone"
                      >
                        {{ cardListStatus(c)!.text }}
                      </span>
                    </div>
                    <span v-if="cardMeta(c)" class="card-meta">{{ cardMeta(c) }}</span>
                    <span
                      v-if="cardPrimaryReason(c)"
                      class="card-reason"
                      :class="`is-${cardPrimaryReason(c)!.tone}`"
                    >
                      <i class="dot" aria-hidden="true" />
                      {{ cardPrimaryReason(c)!.text }}
                    </span>
                  </div>
                </div>
              </button>
            </template>
            <el-empty
              v-if="
                tab === 'mine' &&
                !searchLoading &&
                searchTried &&
                !minePatientGroups.length &&
                !searchKeyword.trim()
              "
              description="暂无你主责的健管组"
              :image-size="52"
            />
            <el-empty
              v-else-if="
                tab === 'mine' &&
                !searchLoading &&
                searchTried &&
                !minePatientGroups.length &&
                searchKeyword.trim()
              "
              description="未找到匹配患者"
              :image-size="52"
            />
            <el-empty
              v-else-if="tab !== 'mine' && !loading && !listCards.length"
              :description="
                searchKeyword.trim()
                  ? '未找到匹配患者'
                  : tab === 'watch'
                    ? '暂无重点关注患者，可在患者详情页添加'
                    : '暂无待办。点对话里的「建档」，或选「我的患者」继续服务'
              "
              :image-size="52"
            />
          </div>

          <button v-if="tab === 'urgent'" type="button" class="view-all" @click="goTasks">
            查看全部优先患者 →
          </button>
          <button
            v-else-if="tab === 'watch'"
            type="button"
            class="view-all"
            @click="router.push('/workspace/patients')"
          >
            去患者列表查看 →
          </button>
        </template>
      </section>

      <AgentWorkbench
        v-if="showAgentWorkbench"
        ref="agentWorkbenchRef"
        v-model:draft="input"
        :bridge="workbenchBridge"
        @send="sendFromWorkbench"
        @refresh="refreshWorkbenchRoster"
        @voice="toggleVoiceInput"
        @history="loadHistoryList"
        @open-session="onWorkbenchSession"
        @new-chat="onWorkbenchNewChat"
        @resume="resumeArchivedSession"
        @guide="onWorkbenchGuide"
        @team-created="onWorkbenchTeamCreated"
        @open-pool="(teamId?: string) => router.push(careTeamPoolPath(teamId))"
        @claimed="onWorkbenchClaimed"
        @manage="onWorkbenchManage"
        @create-archive="onWorkbenchArchive"
        @exit="leaveAgentWorkbench"
      >
        <template #chat>
          <div class="wb-thread" role="log" aria-live="polite">
            <div
              v-for="{ msg, idx } in workbenchMessages"
              :key="idx"
              class="msg-row"
              :class="[msg.role, { 'has-extract': msg.chatExtract }]"
            >
              <div v-if="msg.role === 'assistant'" class="msg-avatar ai" aria-hidden="true">
                <img :src="AGENT_LOGO" :alt="AGENT_NAME" class="ai-logo" />
              </div>
              <div class="bubble" :class="msg.role">
                <div v-if="msg.role === 'assistant'" class="bubble-head">
                  <span>{{ AGENT_NAME }}</span>
                  <em v-if="msg.at">{{ msg.at }}</em>
                </div>
                <div
                  v-if="msg.streaming && !(msg.streamContent || msg.content) && !msg.activity?.length"
                  class="typing"
                  aria-label="生成中"
                >
                  <span /><span /><span />
                </div>
                <AgentActivityPanel
                  v-if="
                    !isLightChatIntent(msg.intent) &&
                    (msg.activity?.length || msg.elapsedMs)
                  "
                  :items="msg.activity || []"
                  :streaming="msg.streaming"
                  :elapsed-ms="msg.elapsedMs"
                  @toggle="(id) => toggleActivity(msg, id)"
                />
                <div
                  v-if="
                    !msg.reportReview &&
                    !msg.carePlanPreview &&
                    (msg.streamContent || msg.content)
                  "
                  class="bubble-text md-body"
                  :class="{ 'stream-live': !!(msg.streamContent && msg.streaming) }"
                  v-html="messageHtml(msg)"
                />
                <div
                  v-else-if="msg.reportReview || msg.carePlanPreview"
                  class="bubble-text md-body report-status"
                >
                  {{ msg.content }}
                </div>
                <p v-if="msg.tip" class="bubble-tip">{{ msg.tip }}</p>
                <AgentReportReviewCard v-if="msg.reportReview" :preview="msg.reportReview" />
                <AgentCarePlanCard
                  v-if="msg.carePlanPreview"
                  :preview="msg.carePlanPreview"
                  @open="openCarePlanCard(msg.carePlanPreview)"
                />
                <button
                  v-if="msg.imageUrl"
                  type="button"
                  class="msg-image"
                  :title="msg.imageName || '查看原图'"
                  @click="openImagePreview(msg.imageUrl)"
                >
                  <img :src="msg.imageUrl" :alt="msg.imageName || '上传原图'" />
                </button>
                <AgentOcrReviewCard
                  v-if="msg.ocrReview && msg.ocrReview.status !== 'discarded'"
                  :review="msg.ocrReview"
                  @preview="openImagePreview"
                  @confirm="confirmOcr(msg)"
                  @discard="discardOcr(msg)"
                />
                <ChatExtractReviewCard
                  v-if="msg.chatExtract && focusPeopleId && showChatExtractInThread(msg.chatExtract)"
                  :review="msg.chatExtract"
                  :people-id="focusPeopleId"
                  :gender="focus?.gender"
                  :intake-open="intakeDocked"
                  :spread-line="intakeSpreadLine(msg.chatExtract)"
                  @written="onChatExtractWritten"
                  @open-review="msg.chatExtract && onOpenExtractReview(msg.chatExtract)"
                  @discarded="onExtractDiscarded"
                />
                <div v-if="bubbleHasVisibleActions(msg, idx)" class="bubble-actions">
                  <el-tooltip
                    v-for="(a, ai) in shownActions(bubbleActions(msg, idx), 'thread', idx)"
                    :key="ai"
                    :disabled="!isWorkbenchActionLocked(a)"
                    :content="bubbleActionLockHint(a)"
                    placement="top"
                  >
                    <span class="action-chip-tip-wrap">
                      <button
                        type="button"
                        class="action-chip"
                        :class="[
                          bubbleActionTone(a, ai, msg),
                          {
                            done: a.runState === 'done',
                            locked: isWorkbenchActionLocked(a),
                          },
                        ]"
                        :title="isWorkbenchActionLocked(a) ? bubbleActionLockHint(a) : a.label"
                        :aria-disabled="isWorkbenchActionLocked(a) ? 'true' : undefined"
                        :disabled="
                          isWorkbenchActionLocked(a) || a.runState === 'busy' || a.runState === 'done'
                        "
                        @click="onWorkbenchAction(a)"
                      >
                        <span class="action-chip-text">
                          <template v-if="a.runState === 'done'"> </template
                          >{{ a.runState === 'busy' ? '处理中…' : bubbleActionDisplayLabel(a) }}
                        </span>
                      </button>
                    </span>
                  </el-tooltip>
                  <button
                    v-if="hiddenActionCount(bubbleActions(msg, idx), 'thread', idx)"
                    type="button"
                    class="action-chip more secondary"
                    @click="toggleActionList('thread', idx)"
                  >
                    展开其余 {{ hiddenActionCount(bubbleActions(msg, idx), 'thread', idx) }} 项
                  </button>
                  <button
                    v-else-if="
                      isActionListExpanded('thread', idx) &&
                      displayActions(bubbleActions(msg, idx)).length > ACTION_CHIP_PREVIEW
                    "
                    type="button"
                    class="action-chip more secondary"
                    @click="toggleActionList('thread', idx)"
                  >
                    收起
                  </button>
                </div>
              </div>
            </div>
            <p v-if="!workbenchMessages.length" class="wb-thread-empty">这个会话还没有消息</p>
            <div ref="chatEndRef" class="chat-end" aria-hidden="true" />
          </div>
        </template>
        <template #hint>
          <div v-if="composerNameHint" class="composer-name-hint wb-name-hint" role="status">
            <span>
              您已有患者「{{ composerNameHint.displayName }}」<template
                v-if="composerNameHint.age != null"
              >（{{ composerNameHint.age }}岁）</template
              >，需要直接继续服务吗？
            </span>
            <button
              type="button"
              class="composer-name-hint-btn"
              :disabled="sending || isArchivedSession"
              @click="continueHintPatient"
            >
              继续服务
            </button>
          </div>
        </template>
      </AgentWorkbench>

      <template v-else>
      <!-- 中：健管智能体（建档弹窗局部挂载于此，不遮挡左右栏） -->
      <section
        id="cockpit-workbench"
        class="col center"
        :class="{ 'drop-active': imageDropActive }"
        @dragenter="onAgentDragEnter"
        @dragover="onAgentDragOver"
        @dragleave="onAgentDragLeave"
        @drop="onAgentDrop"
        @dragend="resetImageDrop"
      >
        <div v-if="imageDropActive" class="drop-mask">{{ imageDropHint() }}</div>
        <div class="chat-stage">
          <div class="chat-stage-inner">
        <div class="chat-head">
          <div class="chat-read-rail">
          <div class="chat-head-main">
            <div class="ai-avatar" aria-hidden="true">
              <img :src="AGENT_LOGO" :alt="AGENT_NAME" class="ai-logo" />
            </div>
            <div class="ai-info">
              <div class="ai-name">{{ AGENT_NAME }}</div>
              <div class="ctx">{{ contextHint }}</div>
            </div>
            <div class="chat-head-actions">
              <button type="button" class="icon-btn" title="历史会话" @click="openHistory">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                  <circle cx="12" cy="12" r="9" />
                  <polyline points="12 7 12 12 15.5 14" />
                </svg>
              </button>
              <button
                type="button"
                class="icon-btn"
                title="新建会话"
                :disabled="sending || historyBusy"
                @click="startNewChat"
              >
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                  <path d="M12 5v14M5 12h14" />
                </svg>
              </button>
              <button
                type="button"
                class="icon-btn quiet"
                title="刷新简报（重新开启会话，不带入上一轮对话）"
                :disabled="briefingLoading || sending"
                @click="refreshBriefing"
              >
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                  <path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
                  <path d="M3 3v5h5" />
                </svg>
              </button>
            </div>
          </div>
          <div
            v-if="focusPeopleId && serviceFlowSteps.length"
            class="service-flow"
            :title="serviceFlowLabel ? `当前环节：${serviceFlowLabel}` : '标准服务流程'"
          >
            <div class="sf-track" role="list">
              <template v-for="(step, si) in serviceFlowSteps" :key="step.code">
                <button
                  type="button"
                  class="sf-step"
                  :class="step.status"
                  role="listitem"
                  :title="
                    step.completedAt
                      ? `${step.label} · ${formatServiceStageTime(step.completedAt)}`
                      : step.label
                  "
                  @click="onServiceStageClick(step)"
                >
                  <i class="sf-mark" aria-hidden="true">
                    <svg
                      v-if="step.status === 'done'"
                      viewBox="0 0 16 16"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="2"
                    >
                      <path d="M3.5 8.5 6.5 11.5 12.5 4.5" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                    <svg
                      v-else-if="step.status === 'broken'"
                      viewBox="0 0 16 16"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="2"
                    >
                      <path d="M4 4 12 12M12 4 4 12" stroke-linecap="round" />
                    </svg>
                    <span v-else class="sf-dot" />
                  </i>
                  <em class="sf-label">{{ step.label }}</em>
                </button>
                <span
                  v-if="si < serviceFlowSteps.length - 1"
                  class="sf-sep"
                  :class="step.status"
                  aria-hidden="true"
                />
              </template>
            </div>
            <button
              v-if="needsCareTeamAssign"
              type="button"
              class="sf-assign"
              @click="openAssignCareTeam"
            >
              待分组
            </button>
          </div>
          </div>
        </div>

        <div
          ref="chatBodyRef"
          class="chat-body"
          :class="{ 'is-empty-idle': showEmptyStarters }"
        >
          <div class="chat-read-rail">
          <!-- 零数据新手：静态欢迎气泡（首屏即显，不依赖会话异步） -->
          <div
            v-if="showStaticNewbieWelcome"
            class="msg-row assistant newbie-welcome"
          >
            <div class="msg-avatar ai" aria-hidden="true">
              <img :src="AGENT_LOGO" :alt="AGENT_NAME" class="ai-logo" />
            </div>
            <div class="bubble assistant">
              <div class="bubble-head">
                <span>{{ AGENT_NAME }}</span>
              </div>
              <div class="bubble-text md-body">{{ ZERO_TEAM_WELCOME }}</div>
            </div>
          </div>
          <!-- 冷启动时左侧已有唯一 CTA，隐藏紫色简报避免「创建健管组」三处打架 -->
          <div
            v-if="briefingMsg && !isColdStart"
            class="briefing"
            :class="{ collapsed: briefingCollapsed }"
          >
            <button
              type="button"
              class="briefing-toggle"
              :aria-expanded="!briefingCollapsed"
              @click="briefingCollapsed = !briefingCollapsed"
            >
              <span class="briefing-label">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                  <path
                    d="M9.5 2A2.5 2.5 0 0 1 12 4.5v15a2.5 2.5 0 0 1-4.96.44 2.5 2.5 0 0 1-2.96-3.08 3 3 0 0 1-.34-5.58 2.5 2.5 0 0 1 1.32-4.24 2.5 2.5 0 0 1 1.98-3A2.5 2.5 0 0 1 9.5 2z"
                  />
                </svg>
                今日机构简报
                <em v-if="briefingMsg.at">· {{ briefingMsg.at }}</em>
              </span>
              <span class="briefing-toggle-hint">{{ briefingCollapsed ? '展开' : '收起' }}</span>
            </button>
            <template v-if="!briefingCollapsed">
              <div
                v-if="briefingMsg.streaming && !(briefingMsg.streamContent || briefingMsg.content)"
                class="briefing-loading"
                aria-label="生成中"
              >
                <div class="typing">
                  <span /><span /><span />
                </div>
                <p class="briefing-loading-hint">正在生成今日简报…</p>
              </div>
              <div v-else class="briefing-text md-body" v-html="briefingFormattedHtml" />
              <div
                v-if="briefingUiActions.length"
                class="bubble-actions briefing-actions"
              >
                <button
                  v-for="(a, ai) in shownActions(briefingUiActions, 'briefing', 0)"
                  :key="ai"
                  type="button"
                  class="action-chip"
                  :class="{
                    primary: ai === 0,
                    ghost: ai > 0,
                    done: a.runState === 'done',
                  }"
                  :title="a.label"
                  :disabled="a.runState === 'busy' || a.runState === 'done'"
                  @click="runAction(a)"
                >
                  <span class="action-chip-text">
                    <template v-if="a.runState === 'done'"> </template>{{
                      a.runState === 'busy' ? '处理中…' : actionChipLabel(a.label)
                    }}
                  </span>
                </button>
                <button
                  v-if="hiddenActionCount(briefingUiActions, 'briefing', 0)"
                  type="button"
                  class="action-chip more"
                  @click="toggleActionList('briefing', 0)"
                >
                  展开其余 {{ hiddenActionCount(briefingUiActions, 'briefing', 0) }} 项
                </button>
                <button
                  v-else-if="
                    isActionListExpanded('briefing', 0) &&
                    displayActions(briefingUiActions).length > ACTION_CHIP_PREVIEW
                  "
                  type="button"
                  class="action-chip more"
                  @click="toggleActionList('briefing', 0)"
                >
                  收起
                </button>
              </div>
            </template>
            <p v-else class="briefing-preview" :class="{ roomy: !!standbyWelcomeText() }">{{ briefingPreview }}</p>
          </div>

          <div
            v-for="(msg, idx) in threadMessages"
            :key="idx"
            class="msg-row"
            :class="[msg.role, { 'has-extract': msg.chatExtract }]"
          >
            <div v-if="msg.role === 'assistant'" class="msg-avatar ai" aria-hidden="true">
              <img :src="AGENT_LOGO" :alt="AGENT_NAME" class="ai-logo" />
            </div>
            <div class="bubble" :class="msg.role">
              <div v-if="msg.role === 'assistant'" class="bubble-head">
                <span>{{ AGENT_NAME }}</span>
                <em v-if="msg.at">{{ msg.at }}</em>
              </div>
              <div
                v-if="msg.streaming && !(msg.streamContent || msg.content) && !msg.activity?.length"
                class="typing"
                aria-label="生成中"
              >
                <span /><span /><span />
              </div>
              <AgentActivityPanel
                v-if="
                  !isLightChatIntent(msg.intent) &&
                  (msg.activity?.length || msg.elapsedMs)
                "
                :items="msg.activity || []"
                :streaming="msg.streaming"
                :elapsed-ms="msg.elapsedMs"
                @toggle="(id) => toggleActivity(msg, id)"
              />
              <div
                v-if="
                  !msg.reportReview &&
                  !msg.carePlanPreview &&
                  (msg.streamContent || msg.content)
                "
                class="bubble-text md-body"
                :class="{ 'stream-live': !!(msg.streamContent && msg.streaming) }"
                v-html="messageHtml(msg)"
              />
              <div
                v-else-if="msg.reportReview || msg.carePlanPreview"
                class="bubble-text md-body report-status"
              >
                {{ msg.content }}
              </div>
              <p v-if="msg.tip" class="bubble-tip">{{ msg.tip }}</p>
              <AgentReportReviewCard v-if="msg.reportReview" :preview="msg.reportReview" />
              <AgentCarePlanCard
                v-if="msg.carePlanPreview"
                :preview="msg.carePlanPreview"
                @open="openCarePlanCard(msg.carePlanPreview)"
              />
              <button
                v-if="msg.imageUrl"
                type="button"
                class="msg-image"
                :title="msg.imageName || '查看原图'"
                @click="openImagePreview(msg.imageUrl)"
              >
                <img :src="msg.imageUrl" :alt="msg.imageName || '上传原图'" />
              </button>
              <AgentOcrReviewCard
                v-if="msg.ocrReview && msg.ocrReview.status !== 'discarded'"
                :review="msg.ocrReview"
                @preview="openImagePreview"
                @confirm="confirmOcr(msg)"
                @discard="discardOcr(msg)"
              />
              <ChatExtractReviewCard
                v-if="msg.chatExtract && focusPeopleId && showChatExtractInThread(msg.chatExtract)"
                :review="msg.chatExtract"
                :people-id="focusPeopleId"
                :gender="focus?.gender"
                :intake-open="intakeDocked"
                :spread-line="intakeSpreadLine(msg.chatExtract)"
                @written="onChatExtractWritten"
                @open-review="msg.chatExtract && onOpenExtractReview(msg.chatExtract)"
                @discarded="onExtractDiscarded"
              />
              <div v-if="bubbleHasVisibleActions(msg, idx)" class="bubble-actions">
                <el-tooltip
                  v-for="(a, ai) in shownActions(bubbleActions(msg, idx), 'thread', idx)"
                  :key="ai"
                  :disabled="!isBubbleActionLocked(a)"
                  :content="bubbleActionLockHint(a)"
                  placement="top"
                >
                  <span class="action-chip-tip-wrap">
                    <button
                      type="button"
                      class="action-chip"
                      :class="[
                        bubbleActionTone(a, ai, msg),
                        {
                          done: a.runState === 'done',
                          locked: isBubbleActionLocked(a),
                        },
                      ]"
                      :title="isBubbleActionLocked(a) ? bubbleActionLockHint(a) : a.label"
                      :aria-disabled="isBubbleActionLocked(a) ? 'true' : undefined"
                      :disabled="
                        isBubbleActionLocked(a) || a.runState === 'busy' || a.runState === 'done'
                      "
                      @click="onBubbleActionClick(a)"
                    >
                      <span class="action-chip-text">
                        <template v-if="a.runState === 'done'"> </template
                        >{{ a.runState === 'busy' ? '处理中…' : bubbleActionDisplayLabel(a) }}
                      </span>
                    </button>
                  </span>
                </el-tooltip>
                <button
                  v-if="hiddenActionCount(bubbleActions(msg, idx), 'thread', idx)"
                  type="button"
                  class="action-chip more secondary"
                  @click="toggleActionList('thread', idx)"
                >
                  展开其余 {{ hiddenActionCount(bubbleActions(msg, idx), 'thread', idx) }} 项
                </button>
                <button
                  v-else-if="
                    isActionListExpanded('thread', idx) &&
                    displayActions(bubbleActions(msg, idx)).length > ACTION_CHIP_PREVIEW
                  "
                  type="button"
                  class="action-chip more secondary"
                  @click="toggleActionList('thread', idx)"
                >
                  收起
                </button>
              </div>
            </div>
          </div>
          <div
            v-if="showEmptyStarters"
            class="empty-starters"
            :class="{ 'after-welcome': showStaticNewbieWelcome }"
            aria-label="试试这样开始"
          >
            <p class="empty-starters-title">{{ emptyStartersLead }}</p>
            <div class="empty-starter-list">
              <button
                v-for="s in emptyStarters"
                :key="s.label"
                type="button"
                class="empty-starter"
                :class="{ locked: !!s.locked }"
                :disabled="sending || isArchivedSession"
                :aria-disabled="s.locked ? 'true' : undefined"
                :title="s.locked ? s.lockHint || '请先在左侧创建您的专属健管组' : s.label"
                @click="runEmptyStarter(s)"
              >
                <span v-if="s.locked" class="empty-starter-lock" aria-hidden="true">
                  <svg viewBox="0 0 16 16" width="12" height="12" fill="currentColor">
                    <path
                      d="M4.5 7V5.5a3.5 3.5 0 0 1 7 0V7h.75A1.75 1.75 0 0 1 14 8.75v4.5A1.75 1.75 0 0 1 12.25 15h-8.5A1.75 1.75 0 0 1 2 13.25v-4.5A1.75 1.75 0 0 1 3.75 7H4.5Zm1.5 0h4V5.5a2 2 0 1 0-4 0V7Z"
                    />
                  </svg>
                </span>
                {{ s.label }}
              </button>
            </div>
          </div>
          <div ref="chatEndRef" class="chat-end" aria-hidden="true" />
          </div>
        </div>

        <div v-if="isArchivedSession" class="session-banner">
          <div class="chat-read-rail session-banner-inner">
          <span>当前为历史会话，发送前请先继续</span>
          <button type="button" class="session-resume" :disabled="historyBusy" @click="resumeArchivedSession">
            继续此会话
          </button>
          </div>
        </div>

        <div class="composer">
          <div class="chat-read-rail">
          <!-- 不用 TransitionGroup + el-tooltip：teleport 叠过渡会把整棵 VNode 树刷进控制台 -->
          <div
            v-if="capabilityChips.length"
            class="quick-rail"
            :aria-label="currentPatient ? '患者快捷能力' : '机构快捷能力'"
          >
            <button
              v-for="(cap, ci) in rankedCapabilityChips"
              :key="cap.code"
              type="button"
              class="quick-chip"
              :class="{
                primary:
                  chipStageTone(cap.code) === 'now' ||
                  (!currentPatient &&
                    !isQuickChipLocked(cap) &&
                    (ci === 0 || cap.code === 'ORG_BRIEFING')) ||
                  (!!currentPatient &&
                    !focus &&
                    (ci === 0 || cap.code === 'CREATE_ARCHIVE')),
                later: chipStageTone(cap.code) === 'later' && !isQuickChipLocked(cap),
                pulse: cap.code === 'CREATE_ARCHIVE' && pulseArchiveChip,
                locked: isQuickChipLocked(cap),
              }"
              :disabled="sending || uploading || isArchivedSession || isQuickChipLocked(cap)"
              :aria-disabled="isQuickChipLocked(cap) ? 'true' : undefined"
              :title="quickChipLockHint(cap)"
              @click="onQuickChipClick(cap)"
            >
              {{ cap.label }}
            </button>
          </div>
          <div
            v-if="composerNameHint"
            class="composer-name-hint"
            role="status"
          >
            <span>
              您已有患者「{{ composerNameHint.displayName }}」<template
                v-if="composerNameHint.age != null"
              >（{{ composerNameHint.age }}岁）</template
              >，需要直接继续服务吗？
            </span>
            <button
              type="button"
              class="composer-name-hint-btn"
              :disabled="sending || isArchivedSession"
              @click="continueHintPatient"
            >
              继续服务
            </button>
          </div>
          <div class="composer-box">
            <el-input
              ref="composerInputRef"
              v-model="input"
              type="textarea"
              :autosize="{ minRows: 1, maxRows: 4 }"
              resize="none"
              :disabled="isArchivedSession || recording || recognizing"
              :placeholder="composerPlaceholder"
              @keydown.enter.exact.prevent="onComposerEnter"
            />
            <div class="composer-bar">
              <button
                type="button"
                class="voice-btn"
                :class="{ recording, recognizing }"
                :disabled="sending || uploading || isArchivedSession || recognizing"
                :aria-pressed="recording ? 'true' : 'false'"
                :aria-label="recording ? '结束录音并识别' : recognizing ? '正在识别语音' : '语音输入'"
                :title="recording ? '结束录音并识别' : '语音输入'"
                @click="toggleVoiceInput"
              >
                <svg v-if="!recording" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                  <path d="M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z" />
                  <path d="M19 11a7 7 0 0 1-14 0" />
                  <path d="M12 18v3" />
                </svg>
                <span v-else class="voice-dot" aria-hidden="true" />
                {{ recording ? `${recordSeconds}s` : recognizing ? '识别中' : '语音' }}
              </button>
              <div class="composer-send">
                <span class="hint">{{ composerSendHint }}</span>
                <button
                  type="button"
                  class="send-btn"
                  :class="{ ready: !!input.trim() && !sending && !uploading && !recording && !recognizing && !isArchivedSession }"
                  :disabled="sending || uploading || recording || recognizing || isArchivedSession || !input.trim()"
                  @click="sendMessage(input)"
                >
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                    <line x1="22" y1="2" x2="11" y2="13" />
                    <polygon points="22 2 15 22 11 13 2 9 22 2" />
                  </svg>
                  {{ sending ? '发送中' : '发送' }}
                </button>
              </div>
            </div>
          </div>
          <input
            ref="reportFileRef"
            type="file"
            accept="image/jpeg,image/png,image/webp"
            class="report-file-input"
            @change="onReportFile"
          />
          <p class="disclaimer">智能体基于知识库与患者数据生成建议，请人工核对。</p>
          </div>
        </div>
          </div>
        </div>

        <el-drawer
          v-model="historyOpen"
          title="历史会话"
          direction="rtl"
          size="360px"
          :append-to-body="true"
        >
          <div class="history-panel" v-loading="historyLoading">
            <div class="history-toolbar">
              <p class="history-hint">
                {{ focusPeopleId ? '当前患者会话' : '机构级会话' }}
              </p>
              <button
                type="button"
                class="history-new"
                :disabled="sending || historyBusy"
                @click="startNewChat"
              >
                新建会话
              </button>
            </div>
            <el-empty
              v-if="!historyLoading && !historyRows.length"
              description="暂无历史会话"
              :image-size="56"
            />
            <button
              v-for="row in historyRows"
              :key="row.sessionId"
              type="button"
              class="history-item"
              :class="{ active: row.sessionId === sessionId }"
              :disabled="historyBusy"
              @click="openHistorySession(row)"
            >
              <div class="history-item-top">
                <strong>{{ row.title || '未命名会话' }}</strong>
                <span
                  class="history-status"
                  :class="(row.status || '').toUpperCase() === 'ACTIVE' ? 'on' : 'off'"
                >
                  {{ sessionStatusLabel(row.status) }}
                </span>
              </div>
              <p class="history-preview">{{ row.preview || '暂无消息' }}</p>
              <div class="history-meta">
                <span>{{ formatSessionTime(row.gmtModified || row.gmtCreated) }}</span>
                <span>{{ row.messageCount || 0 }} 条</span>
              </div>
            </button>
          </div>
        </el-drawer>
      </section>

      <!-- 小屏：右栏遮罩，点击关闭浮层 -->
      <button
        v-if="isCompactCockpit && rightAssistOpen"
        type="button"
        class="right-assist-mask"
        aria-label="关闭助手面板"
        @click="closeRightAssist"
      />

      <!-- 右：当前焦点（无患者时折叠；小屏改为右侧滑出浮层） -->
      <aside
        v-show="showRightPanel"
        class="col right"
        :class="{ 'right-as-drawer': isCompactCockpit }"
        v-loading="focusLoading"
      >
        <div class="col-head" :class="{ 'is-focus': focus, 'is-inbox': showDraftInbox }">
          <div>
            <h3 v-if="showDraftInbox">
              待确认 <span class="inbox-total">{{ draftInbox.length }}</span>
            </h3>
            <template v-else>
              <h3>{{ isCompactCockpit ? 'AI 健管智能体' : '当前焦点' }}</h3>
              <p v-if="!focus" class="sub">{{ showTodayBoard ? '今日可推进的事' : focusEmptyHint }}</p>
            </template>
          </div>
          <div class="col-actions">
            <button
              v-if="isCompactCockpit"
              type="button"
              class="icon-btn"
              title="收起"
              @click="closeRightAssist"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <line x1="18" y1="6" x2="6" y2="18" />
                <line x1="6" y1="6" x2="18" y2="18" />
              </svg>
            </button>
            <button
              v-else-if="focus"
              type="button"
              class="icon-btn"
              title="清除焦点"
              @click="clearFocus"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <line x1="18" y1="6" x2="6" y2="18" />
                <line x1="6" y1="6" x2="18" y2="18" />
              </svg>
            </button>
          </div>
        </div>

        <template v-if="focus">
          <div class="focus-body focus-panel">
            <div class="focus-card">
              <div class="focus-top">
                <span class="focus-avatar" aria-hidden="true">
                  {{ nameInitial(focus.displayName) }}
                </span>
                <div class="focus-identity">
                  <div class="focus-name-row">
                    <div class="focus-name">
                      <span class="focus-name-text" :title="focus.displayName">{{ focus.displayName }}</span>
                      <i
                        class="live"
                        :class="{ on: focus.clientLinked }"
                        :title="focus.clientLinked ? '已关联患者端账号' : '未关联患者端账号'"
                      />
                    </div>
                    <div class="focus-name-actions">
                      <button type="button" class="focus-contact-link" @click="openPatientDetail">
                        档案
                      </button>
                      <button type="button" class="focus-contact-link" @click="goContactPatient">
                        沟通
                      </button>
                    </div>
                  </div>
                  <div class="focus-meta">{{ focusMetaText }}</div>
                </div>
              </div>

              <div v-if="assessmentTags.length" class="eval-tags">
                <span
                  v-for="t in assessmentTags"
                  :key="t.engineCode"
                  class="eval-tag"
                  :class="{ danger: t.tone === 'danger' }"
                  :title="t.title || t.text"
                >{{ t.text }}</span>
              </div>

              <div class="focus-metrics">
                <div class="metric" :class="intakeCompleteness.tone" :title="intakeCompleteness.hint">
                  <div class="metric-label">首诊评估</div>
                  <div class="metric-val" :class="{ empty: intakeCompleteness.label === '—' }">{{ intakeCompleteness.label }}</div>
                  <div class="metric-bar" aria-hidden="true">
                    <i :style="{ width: `${intakeCompleteness.bar}%` }" />
                  </div>
                </div>
                <div
                  class="metric"
                  :class="
                    archivePercent == null
                      ? ''
                      : archivePercent >= 80
                        ? 'good'
                        : archivePercent >= 50
                          ? 'fair'
                          : 'poor'
                  "
                  :title="archiveHint"
                >
                  <div class="metric-label">档案</div>
                  <div class="metric-val" :class="{ empty: archivePercent == null }">{{ archivePercentLabel }}</div>
                  <div class="metric-bar" aria-hidden="true">
                    <i :style="{ width: `${archivePercent ?? 0}%` }" />
                  </div>
                </div>
                <div
                  class="metric"
                  :class="{
                    pending: focus.planRate7d == null,
                    poor: focus.planRate7d != null && focus.planRate7d < 0.7,
                    good: focus.planRate7d != null && focus.planRate7d >= 0.85,
                  }"
                  :title="planRatePendingFirst ? '方案已生效，尚无打卡记录' : undefined"
                >
                  <div class="metric-label">依从性</div>
                  <div class="metric-val">{{ planRateLabel }}</div>
                  <div class="metric-bar" aria-hidden="true">
                    <i :style="{ width: focus.planRate7d == null ? '0%' : `${ratePct(focus.planRate7d)}%` }" />
                  </div>
                </div>
              </div>
            </div>

            <div
              v-if="focus.bloodPressure || executionText || focusAllergy || intakeCompleteness.note || showIntakeFactLink"
              class="section"
            >
              <div class="section-title">指标说明</div>
              <dl class="focus-facts">
                <template v-if="focus.bloodPressure">
                  <dt>血压</dt>
                  <dd :class="{ bad: focus.bloodPressureHigh }">
                    {{ focus.bloodPressure }}<template v-if="focus.bloodPressureHigh"> ↑</template>
                    <small v-if="focus.bloodPressureAt">{{ shortWhen(focus.bloodPressureAt) }}</small>
                  </dd>
                </template>
                <template v-if="executionText">
                  <dt>近 7 天</dt>
                  <dd>{{ executionText }}</dd>
                </template>
                <template v-if="focusAllergy">
                  <dt>过敏</dt>
                  <dd class="fact-allergy" :class="{ expanded: allergyExpanded }">
                    <span ref="allergyTextRef" class="fact-allergy-text" :title="focusAllergy">{{ focusAllergy }}</span>
                    <button
                      v-if="allergyOverflow || allergyExpanded"
                      type="button"
                      class="fact-toggle"
                      :aria-expanded="allergyExpanded"
                      @click="allergyExpanded = !allergyExpanded"
                    >
                      {{ allergyExpanded ? '收起' : '展开' }}
                    </button>
                  </dd>
                </template>
                <template v-if="intakeCompleteness.note || showIntakeFactLink">
                  <dt>首诊</dt>
                  <dd>
                    {{ intakeCompleteness.note }}
                    <button
                      v-if="showIntakeFactLink"
                      type="button"
                      class="fact-toggle"
                      :disabled="intakeDetailLoading"
                      @click="openIntakeDetail"
                    >
                      查看首诊问卷
                    </button>
                  </dd>
                </template>
              </dl>
            </div>

            <div v-if="focusTodoItems.length" class="section">
              <div class="section-title">
                待办
                <span class="count">{{ focusTodoItems.length }} 项</span>
              </div>
              <div class="draft-list">
                <button
                  v-for="item in visibleFocusTodos"
                  :key="item.key"
                  type="button"
                  class="draft-item"
                  :class="{ overdue: item.overdue, handoff: item.handoff }"
                  :title="item.tip"
                  @click="item.run()"
                >
                  <span class="draft-kind" :class="item.handoff ? 'handoff' : item.kind">{{ item.handoff ? '当前' : item.kind === 'draft' ? '待确认' : '工作台' }}</span>
                  <span class="draft-body">
                    <span class="draft-title">{{ item.title }}</span>
                    <span class="draft-meta">{{ item.meta }}</span>
                  </span>
                  <span class="draft-cta">{{ item.cta }}</span>
                </button>
              </div>
              <button
                v-if="focusTodoItems.length > FOCUS_TODO_LIMIT"
                type="button"
                class="list-expand"
                :aria-expanded="focusTodosExpanded"
                @click="focusTodosExpanded = !focusTodosExpanded"
              >
                {{ focusTodosExpanded ? '收起' : `查看全部 ${focusTodoItems.length} 项` }}
              </button>
            </div>

            <div class="section quick-actions">
              <div class="section-title">快捷办理</div>
              <div class="quick-grid">
                <button
                  v-for="qa in stageQuickActions"
                  :key="qa.key"
                  type="button"
                  class="quick-tile"
                  :title="qa.label"
                  @click="qa.run()"
                >
                  <span class="quick-ico" aria-hidden="true">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path :d="quickActionIconPath(qa.icon)" />
                    </svg>
                  </span>
                  <span class="quick-tile-label">{{ qa.shortLabel || qa.label }}</span>
                </button>
              </div>
            </div>
          </div>
        </template>

        <div v-else-if="showTodayBoard" class="focus-body inbox-body">
          <div class="section compact">
            <div class="section-title">
              <span class="section-title-main">
                今日待办
                <span class="count">{{ todayBoardItems.length }} 项</span>
              </span>
              <button
                type="button"
                class="icon-btn today-board-close"
                title="收起"
                @click="todayBoardOpen = false"
              >
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                  <line x1="18" y1="6" x2="6" y2="18" />
                  <line x1="6" y1="6" x2="18" y2="18" />
                </svg>
              </button>
            </div>
            <div v-if="todayBoardItems.length" class="draft-list">
              <button
                v-for="item in todayBoardItems"
                :key="item.key"
                type="button"
                class="draft-item"
                @click="item.run()"
              >
                <span class="draft-body">
                  <span class="draft-title">{{ item.title }}</span>
                  <span class="draft-meta">{{ item.detail }}</span>
                </span>
                <span class="draft-cta">{{ item.cta }}</span>
              </button>
            </div>
            <p v-else class="empty-hint">今天没有必须马上处理的事项</p>
          </div>
          <p class="inbox-hint">点左侧名单可进入单个患者</p>
        </div>

        <template v-else-if="showDraftInbox">
          <div v-if="inboxGroups.length > 1" class="inbox-filters" role="tablist" aria-label="待确认类型">
            <button
              type="button"
              role="tab"
              class="inbox-filter"
              :class="{ active: inboxFilter === 'ALL' }"
              :aria-selected="inboxFilter === 'ALL'"
              @click="setInboxFilter('ALL')"
            >
              全部
            </button>
            <button
              v-for="g in inboxGroups"
              :key="g.key"
              type="button"
              role="tab"
              class="inbox-filter"
              :class="{ active: inboxFilter === g.key }"
              :aria-selected="inboxFilter === g.key"
              @click="setInboxFilter(g.key)"
            >
              {{ g.label }}
            </button>
          </div>
          <div ref="inboxBodyRef" v-loading="draftInboxLoading" class="focus-body focus-panel inbox-panel">
            <div v-for="g in visibleInboxGroups" :key="g.key" class="section">
              <div class="section-title">
                {{ g.label }}
                <span v-if="inboxFilter !== 'ALL'" class="count">{{ g.items.length }} 项</span>
              </div>
              <div class="draft-list">
                <button
                  v-for="item in g.shown"
                  :key="item.taskId"
                  type="button"
                  class="draft-item"
                  :title="`${item.displayName} · ${item.taskTypeLabel}${item.summary ? ' · ' + item.summary : ''}${inboxDueLabel(item) ? ' · ' + inboxDueLabel(item) : ''}`"
                  @click="openInboxItem(item)"
                >
                  <span class="draft-body">
                    <span class="draft-title">{{ item.displayName }}</span>
                    <span class="draft-meta inbox-meta">
                      <span class="inbox-summary">{{ inboxSummary(item) }}</span>
                      <template v-if="inboxDue(item)">
                        <span class="inbox-sep" aria-hidden="true">·</span>
                        <span class="inbox-due" :class="{ overdue: item.overdue }">{{ inboxDue(item) }}</span>
                      </template>
                    </span>
                  </span>
                  <span class="draft-cta">{{ shortDraftCta(item.actionLabel) }}</span>
                </button>
              </div>
              <button v-if="g.more" type="button" class="list-expand" @click="expandInboxGroup(g.key)">
                {{ inboxExpanded ? '收起' : '查看全部' }}
              </button>
            </div>
          </div>
        </template>

        <div v-else class="right-empty">
          <div class="empty-ico">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6">
              <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
              <circle cx="12" cy="7" r="4" />
            </svg>
          </div>
          <p>点左侧优先对象查看详情</p>
        </div>
      </aside>
      </template>
    </div>

    <!-- 小屏唤醒右栏焦点 / 助手浮层 -->
    <button
      v-if="showRightAssistFab"
      type="button"
      class="right-assist-fab"
      @click="openRightAssist"
    >
      ✨ AI 助手
    </button>

    <el-dialog
      :model-value="intakeDocked"
      class="intake-glass-dialog"
      modal-class="intake-glass-overlay"
      width="96vw"
      align-center
      append-to-body
      :show-close="false"
      :close-on-click-modal="false"
      :destroy-on-close="true"
      :lock-scroll="true"
      aria-label="首诊评估"
      @update:model-value="onIntakeGlassVisible"
    >
      <IntakeAssessmentShell
        v-if="intakeDocked"
        ref="intakeFormRef"
        embedded
        :people-id="sheetPeopleId || focusPeopleId || ''"
        :patient-name="focus?.displayName || ''"
        :patient-meta="intakePatientMeta"
        :followup-record-id="sheetIntakeFollowupId"
        :purpose="sheetIntakePurpose"
        :start-module="sheetIntakeStartModule"
        @coach="onIntakeCoach"
        @checkpoint="onIntakeCheckpoint"
        @profile-draft="onIntakeProfileDraft"
        @submitted="onIntakeSubmitted"
        @close="sheetOpen = false"
        @apply-extract="onApplyExtractFromForm"
        @focus-paste="focusComposer"
        @parse-import="onIntakeParseImport"
      />
    </el-dialog>

    <CockpitPatientSheet
      v-if="sheetMode !== 'intake'"
      v-model="sheetOpen"
      :people-id="sheetPeopleId"
      :mode="sheetMode"
      :observations-sub="sheetObservationsSub"
      :intake-followup-record-id="sheetIntakeFollowupId"
      :intake-purpose="sheetIntakePurpose"
      :intake-start-module="sheetIntakeStartModule"
      :patient-name="focus?.displayName"
      :show-intake-detail-entry="focus?.intakeSubmitted === true"
      @published="onReportPublished"
      @report-skipped="onReportSettledFromSheet"
      @report-voided="onReportSettledFromSheet"
      @care-plan-published="onCarePlanPublishedFromSheet"
      @care-plan-draft-discarded="onCarePlanDraftDiscardedFromSheet"
      @open-intake="onSheetOpenIntake"
      @intake-submitted="onIntakeSubmitted"
      @open-intake-detail="openIntakeDetail"
    >
      <template #header-actions>
        <el-button
          v-if="sheetMode === 'assessments' && sheetAssessmentTask"
          type="primary"
          size="small"
          :loading="assessmentAckBusy"
          :title="sheetAssessmentTask.summary || undefined"
          @click="ackSheetAssessment"
        >
          已核对，完成评估升级
        </el-button>
      </template>
    </CockpitPatientSheet>

    <el-drawer
      v-model="intakeDetailOpen"
      title="首诊问卷详情"
      direction="rtl"
      size="72%"
      append-to-body
      destroy-on-close
      class="intake-detail-drawer"
    >
      <PatientIntakeDetailView
        v-if="intakeDetailOpen && intakeDetailResponseId"
        embedded
        :response-id="intakeDetailResponseId"
      />
    </el-drawer>

    <el-drawer
      v-model="patientDetailOpen"
      :title="focus?.displayName ? `患者详情 · ${focus.displayName}` : '患者详情'"
      direction="rtl"
      size="90%"
      append-to-body
      destroy-on-close
      class="patient-detail-drawer"
    >
      <PatientDetailLayout
        v-if="patientDetailOpen && focusPeopleId"
        embedded
        :people-id="focusPeopleId"
      />
    </el-drawer>

    <WorkspaceTaskFormDialog
      :task-id="formTaskId"
      @closed="onTaskFormClosed"
      @submitted="onTaskFormSubmitted"
      @saved="onTaskFormSaved"
      @open-intake="
        (opts) => {
          void openIntakeSheet(opts.peopleId, {
            followupRecordId: opts.followupRecordId,
          })
        }
      "
    />

    <JoinCareTeamDialog
      :people-id="joinPeopleId"
      :people-name="joinPeopleName"
      :current-care-team-id="joinCurrentCareTeamId"
      @closed="
        () => {
          joinPeopleId = null
          joinPeopleName = null
          joinCurrentCareTeamId = null
        }
      "
      @create="
        () => {
          joinPeopleId = null
          joinPeopleName = null
          joinCurrentCareTeamId = null
          createCareTeamOpen = true
        }
      "
      @joined="onCareTeamJoined"
    />

    <CreateCareTeamDrawer
      v-model="createCareTeamOpen"
      :preset-name="createCareTeamPresetName"
      :submit-label="needsPrimaryTeam ? (unassignedGuideCount > 0 ? '创建并认领患者' : '创建并新建患者') : '创建健管组'"
      @created="onCareTeamCreated"
    />

    <CreateArchiveDrawer
      ref="createArchiveDrawerRef"
      v-model="createArchiveOpen"
      mount-selector="#cockpit-workbench"
      :preset="createArchivePreset"
      :default-care-team-id="createArchiveDefaultTeamId"
      :default-care-team-name="createArchiveDefaultTeamName"
      @phase="(p) => (createArchivePhase = p)"
      @archived="onArchivePendingAssign"
      @created="onArchiveCreatedFromDrawer"
    />

    <IntakeBatchSendDialog
      v-model="intakeBatchSendOpen"
      :patients="intakeBatchSendPatients"
      :care-team-name="pendingIntakeBatch?.careTeamName"
      @sent="onIntakeBatchSent"
    />

    <BatchServeWorkbenchDrawer
      v-model="batchServeWorkbenchOpen"
      :patients="batchServeWorkbenchPatients"
      :teams="batchServeTeamOptions"
      :care-team-name="pendingIntakeBatch?.careTeamName"
      :initial-care-team-id="pendingIntakeBatch?.careTeamId"
      :initial-filter="batchServeInitialFilter"
      @send-intake="onBatchServeSendIntake"
      @focus="onBatchServeFocus"
      @batch-follow="onBatchServeFollow"
      @batch-plan="onBatchServePlan"
      @transferred="onBatchServeTransferred"
    />

    <el-image-viewer
      v-if="imagePreviewUrl"
      :url-list="[imagePreviewUrl]"
      teleported
      @close="closeImagePreview"
    />
  </div>
</template>

<style scoped>
.cockpit {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  padding: 16px 24px;
  background: var(--admin-bg);
  color: var(--ink-800);
  overflow: hidden;
}

.cockpit--zero-team {
  padding: 0;
  background: transparent;
  overflow: hidden;
  position: relative;
  width: 100%;
  max-width: none;
}

/* 冷启首屏：彻底隐藏可能残留的全局悬浮球 / 右缘半截元素 */
.cockpit--zero-team :deep(.agent-fab),
.cockpit--zero-team ~ .agent-fab,
.cockpit--zero-team .right-assist-fab,
body:has(.cockpit--zero-team) .agent-fab,
body:has(.cockpit--zero-team) .agent-fab-glow,
body:has(.cockpit--zero-team) .agent-fab-ring,
body:has(.cockpit--zero-team) .agent-fab-face {
  display: none !important;
  visibility: hidden !important;
  opacity: 0 !important;
  pointer-events: none !important;
  transform: none !important;
}

.wb-thread {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 8px 0 16px;
}

.wb-thread .msg-avatar {
  width: 32px;
  height: 32px;
  border-radius: 10px;
}

.wb-thread .msg-row.assistant {
  max-width: min(820px, 94%);
}

.wb-thread .msg-row.user {
  max-width: min(640px, 80%);
}

.wb-thread .bubble.assistant {
  border: 1px solid #e6ecf4;
  border-radius: 4px 12px 12px 12px;
  background: #fff;
}

.wb-thread .bubble.user {
  border-radius: 12px 4px 12px 12px;
  background: #1677ff;
}

.wb-thread .bubble.assistant .md-body {
  font-size: 14px;
}

.wb-thread .bubble.assistant .bubble-actions {
  margin-top: 12px;
}

.wb-thread .action-chip.primary {
  background: #1677ff;
  border-color: #1677ff;
}

.wb-thread-empty {
  margin: 48px 0;
  text-align: center;
  font-size: 13px;
  color: #6b7280;
}

.wb-name-hint {
  margin: 0 0 8px;
  box-sizing: border-box;
}

.cockpit-boot {
  flex: 1;
  min-height: 280px;
  margin: 8px 0;
  border-radius: 14px;
  background: var(--admin-card, #fff);
  border: 1px solid var(--ink-200, #e2e8f0);
}





/* Healix 零健管组冷启 · 验收样式（与 CockpitView.vue scoped 零组区块保持同步） */
.zero-team-guide {
  --zt-primary: #1677ff;
  --zt-primary-soft: #eef5ff;
  --zt-page-bg: #f3f6fb;
  --zt-green-soft: #eaf8f1;
  --zt-ink: #0f172a;
  --zt-mute: #64748b;
  --zt-card-radius: 16px;
  --zt-gap: 18px;
  --zt-cap-shadow: 0 10px 28px rgba(37, 99, 235, 0.08), 0 2px 8px rgba(15, 23, 42, 0.04);
  --zt-card-shadow: 0 8px 28px rgba(15, 23, 42, 0.045);

  flex: 1;
  min-height: 0;
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  overflow-x: clip;
  overflow-y: auto;
  background:
    radial-gradient(ellipse 58% 48% at 28% 22%, rgba(191, 219, 254, 0.55) 0%, transparent 62%),
    radial-gradient(ellipse 42% 36% at 82% 10%, rgba(224, 242, 254, 0.55) 0%, transparent 58%),
    radial-gradient(ellipse 40% 30% at 70% 78%, rgba(226, 232, 240, 0.45) 0%, transparent 60%),
    var(--zt-page-bg);
}

.zt-page {
  width: 100%;
  max-width: none;
  margin: 0;
  flex: 1 0 auto;
  min-height: 100%;
  height: auto;
  padding: 14px 28px 16px;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.zt-welcome {
  flex-shrink: 0;
  margin-bottom: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px 20px;
}

.zt-welcome-copy {
  min-width: 0;
}

.zt-welcome-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

.zt-welcome-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 38px;
  padding: 0 18px;
  border: 1px solid #d6e2f3;
  border-radius: 10px;
  background: #fff;
  color: #0f172a;
  font: inherit;
  font-size: 14px;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease, box-shadow 0.15s ease;
}

.zt-welcome-btn:hover {
  border-color: #93c5fd;
  background: #f5f9ff;
}

.zt-welcome-btn.is-primary {
  border-color: #1466e0;
  background: #1466e0;
  color: #fff;
  box-shadow: 0 6px 14px rgba(22, 119, 255, 0.22);
}

.zt-welcome-btn.is-primary:hover {
  border-color: #1d4ed8;
  background: #1d4ed8;
}

.zt-welcome-btn:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.zt-welcome h1 {
  margin: 0;
  font-size: 28px;
  font-weight: 800;
  letter-spacing: -0.03em;
  color: #0f172a;
  line-height: 1.2;
}

.zt-welcome p {
  margin: 6px 0 0;
  font-size: 14px;
  color: #64748b;
  line-height: 1.5;
}

.zt-main-grid {
  --zt-tip-reserve: 52px;
  display: grid;
  /* 笔记本（<1440）：单列；大屏主视觉与协作卡同高，贴近原型比例 */
  grid-template-columns: 1fr;
  gap: 14px;
  align-items: start;
  flex: 1 1 auto;
  min-height: 0;
}

/* ≥1440：左主视觉更宽，右协作卡收窄，贴近设计稿比例 */
@media (min-width: 1441px) {
  .zt-page {
    justify-content: center;
    /* 欢迎语略上移，大屏垂直居中时顶部留白收一点 */
    padding-bottom: 24px;
  }

  .zt-main-grid {
    grid-template-columns: minmax(0, 1.42fr) minmax(520px, 0.92fr);
    align-items: stretch;
    flex: 0 0 auto;
    /* 固定主区高度，避免能力演示切换时整页被重新垂直居中 */
    height: 582px;
    min-height: 582px;
  }
}

.zt-visual {
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  align-items: center;
  gap: 8px;
  padding: 0 8px;
  overflow: visible;
}

.zt-orbit {
  width: 100%;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: visible;
}

/*
 * 默认（<1440 笔记本）：插画收紧 + 胶囊在插画下方 2/3 列网格，绝不压脸。
 * ≥1440：16:10 星轨舞台，胶囊 absolute 环绕。
 */
.zt-orbit-stage {
  --zt-stage-w: 800;
  --zt-stage-h: 500;
  position: relative;
  width: 100%;
  max-width: 720px;
  margin: 0 auto;
  height: auto;
  flex-shrink: 0;
  overflow: visible;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16px;
}

.zt-orbit-hero {
  position: relative;
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.zt-orbit-track {
  display: none;
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  z-index: 2;
  pointer-events: none;
  overflow: visible;
}

.zt-orbit-glow {
  fill: rgba(191, 219, 254, 0.18);
  filter: blur(1.2px);
  animation: zt-orbit-breathe 4.6s ease-in-out infinite;
}

@keyframes zt-orbit-breathe {
  0%,
  100% { opacity: 0.7; }
  50% { opacity: 1; }
}

.zt-orbit-dash {
  opacity: 1;
  stroke: #7dd3fc;
}

.zt-orbit-spoke {
  fill: none;
  stroke: #93c5fd;
  stroke-width: 1.6;
  stroke-linecap: round;
  opacity: 0.28;
}

.zt-orbit.has-cap-active .zt-orbit-dash {
  opacity: 0.45;
}

.zt-orbit.has-cap-active .zt-orbit-glow {
  fill: rgba(147, 197, 253, 0.32);
}

.zt-orbit.has-cap-active .zt-orbit-spoke {
  opacity: 0.16;
}

.zt-orbit-spoke.is-active {
  stroke: #1677ff;
  stroke-width: 2.6;
  opacity: 1;
}

.zt-visual-img {
  position: relative;
  z-index: 10;
  display: block;
  width: auto;
  height: auto;
  max-width: min(512px, 90%);
  max-height: 322px;
  object-fit: contain;
  object-position: center;
  pointer-events: none;
}

/* 柔和光晕衬底：仅大屏星轨态启用 */
.zt-orbit-hero::before {
  content: none;
}

@keyframes zt-hero-glow {
  0%,
  100% {
    opacity: 0.55;
  }
  50% {
    opacity: 0.9;
  }
}

/* 小屏：左右两个 ul 用 contents 并入同一网格 */
.zt-caps-board {
  width: 100%;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  z-index: 20;
}

@media (min-width: 768px) {
  .zt-caps-board {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

.zt-caps {
  list-style: none;
  margin: 0;
  padding: 0;
  display: contents;
  pointer-events: none;
}

.zt-cap {
  position: static;
  margin: 0;
  width: 100%;
  min-width: 0;
  pointer-events: auto;
}

.zt-cap--L1,
.zt-cap--L2,
.zt-cap--L3,
.zt-cap--R1,
.zt-cap--R2,
.zt-cap--R3 {
  left: auto;
  top: auto;
  right: auto;
  bottom: auto;
}

/* —— ≥1440：星轨环绕高级态 —— */
@media (min-width: 1441px) {
  .zt-visual {
    position: relative;
    height: auto;
  }

  .zt-orbit {
    position: absolute;
    inset: 0 8px;
    width: auto;
    height: auto;
  }

  .zt-orbit {
    flex: 1 1 auto;
    min-height: 0;
  }

  .zt-orbit-stage {
    display: block;
    /* 大屏主视觉吃满左栏，高度与右侧协作卡对齐 */
    height: 100%;
    width: 100%;
    max-width: none;
    margin: 0 auto;
    aspect-ratio: auto;
    gap: 0;
  }

  .zt-orbit-hero {
    position: absolute;
    inset: 0;
    width: auto;
  }

  .zt-orbit-hero::before {
    content: '';
    position: absolute;
    left: 50%;
    top: 50%;
    width: 68%;
    height: 76%;
    transform: translate(-50%, -50%);
    border-radius: 50%;
    background: radial-gradient(
      ellipse at center,
      rgba(147, 197, 253, 0.36) 0%,
      rgba(191, 219, 254, 0.16) 46%,
      transparent 74%
    );
    filter: blur(16px);
    z-index: 1;
    pointer-events: none;
    will-change: opacity;
    animation: zt-hero-glow 4.6s ease-in-out infinite;
  }

  .zt-orbit-track {
    display: block;
  }

  .zt-visual-img {
    position: absolute;
    left: 50%;
    top: 50%;
    /* 效果图里人机主视觉更大，放大后仍保留轨道 */
    width: auto;
    height: auto;
    max-width: 108%;
    max-height: 108%;
    transform: translate(-50%, -50%) scale(1.08);
    /* 只柔化最外缘，避免把原图彩色飘带裁掉 */
    -webkit-mask-image: radial-gradient(
      ellipse 96% 94% at 50% 50%,
      #000 82%,
      rgba(0, 0, 0, 0.92) 92%,
      transparent 100%
    );
    mask-image: radial-gradient(
      ellipse 96% 94% at 50% 50%,
      #000 82%,
      rgba(0, 0, 0, 0.92) 92%,
      transparent 100%
    );
  }

  .zt-caps-board {
    position: absolute;
    inset: 0;
    display: block;
    width: auto;
    gap: 0;
  }

  .zt-caps {
    display: block;
    position: absolute;
    inset: 0;
  }

  .zt-cap {
    position: absolute;
    width: max-content;
    max-width: 292px;
    animation: zt-cap-float 3.2s ease-in-out infinite;
    will-change: transform;
  }

  /* 胶囊往主视觉中间收一点，文案保持原样 */
  .zt-cap--L1 { left: 10%; top: 11%; }
  .zt-cap--L2 { left: 4.5%; top: 41%; }
  .zt-cap--L3 { left: 10%; bottom: 11%; }
  .zt-cap--R1 { right: 10%; top: 11%; }
  .zt-cap--R2 { right: 4.5%; top: 41%; }
  .zt-cap--R3 { right: 10%; bottom: 11%; }

  .zt-cap-btn {
    gap: 8px;
    padding: 7px 12px 7px 8px;
    min-height: 50px;
  }

  .zt-cap-ico {
    width: 30px;
    height: 30px;
  }

  .zt-cap-copy strong {
    font-size: 13px;
  }

  .zt-cap-copy em {
    font-size: 11px;
  }
}

/* 1440–1679 左栏较窄，胶囊略放宽，避免原本文案被挤成多行 */
@media (min-width: 1441px) and (max-width: 1679px) {
  .zt-cap {
    width: max-content;
    max-width: 248px;
  }

  .zt-cap--L1 { left: 1.5%; }
  .zt-cap--L2 { left: 0.5%; }
  .zt-cap--L3 { left: 1.5%; }
  .zt-cap--R1 { right: 1.5%; }
  .zt-cap--R2 { right: 0.5%; }
  .zt-cap--R3 { right: 1.5%; }

  .zt-visual-img {
    max-width: 68%;
    max-height: 78%;
    transform: translate(-50%, -50%) scale(1);
  }
}

.zt-cap--step-1 { animation-delay: 0s; }
.zt-cap--step-2 { animation-delay: 0.5s; }
.zt-cap--step-3 { animation-delay: 1s; }
.zt-cap--step-4 { animation-delay: 0.25s; }
.zt-cap--step-5 { animation-delay: 0.75s; }
.zt-cap--step-6 { animation-delay: 1.25s; }

@keyframes zt-cap-float {
  0%,
  100% {
    transform: translate3d(0, 0, 0);
  }
  50% {
    transform: translate3d(0, -8px, 0);
  }
}

.zt-cap:hover,
.zt-cap.is-active {
  animation-play-state: paused;
}

.zt-cap-btn {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px 8px 10px;
  border-radius: 999px;
  border: 1px solid #d7e6f8;
  background: rgba(255, 255, 255, 0.98);
  box-shadow: 0 8px 20px rgba(37, 99, 235, 0.06), 0 1px 3px rgba(15, 23, 42, 0.04);
  cursor: pointer;
  text-align: left;
  min-height: 54px;
  transform: translateY(0);
  will-change: transform, box-shadow, border-color, background, opacity;
  transition:
    border-color 0.22s ease,
    box-shadow 0.22s ease,
    opacity 0.22s ease;
}


.zt-cap:hover .zt-cap-btn {
  transform: translateY(-1px);
  border-color: #3b82f6;
  background: #fff;
  box-shadow: 0 12px 26px rgba(37, 99, 235, 0.16), 0 4px 10px rgba(15, 23, 42, 0.06);
}

.zt-cap.is-active .zt-cap-btn {
  transform: translateY(0);
  border-color: #1677ff;
  background: #fff;
  box-shadow:
    0 0 0 3px rgba(22, 119, 255, 0.16),
    0 10px 22px rgba(37, 99, 235, 0.14);
}

.zt-cap-btn {
  position: relative;
}

.zt-cap-go {
  flex-shrink: 0;
  width: 20px;
  height: 20px;
  border-radius: 999px;
  display: grid;
  place-items: center;
  background: #eef5ff;
  color: #1677ff;
  line-height: 0;
}

@media (min-width: 1441px) and (max-width: 1679px) {
  .zt-cap.is-active .zt-cap-go {
    display: none;
  }
}

/* 3D 圆形底座图标：对齐 preview-capsules */
.zt-cap-ico {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  overflow: visible;
  background: #eef5ff;
  color: #1677ff;
  line-height: 0;
}

.zt-cap-copy {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  gap: 2px;
  min-width: max-content;
  padding-right: 2px;
}

.zt-cap-copy strong {
  font-size: 14px;
  font-weight: 700;
  color: #1e293b;
  line-height: 1.28;
  white-space: normal;
}

.zt-cap-copy em {
  font-style: normal;
  margin-top: 2px;
  font-size: 12px;
  color: #64748b;
  line-height: 1.35;
  white-space: normal;
}

@media (min-width: 1441px) {
  .zt-cap-copy strong,
  .zt-cap-copy em {
    white-space: nowrap;
  }
}

@media (min-width: 1441px) and (max-width: 1679px) {
  .zt-cap-copy strong,
  .zt-cap-copy em {
    font-size: 12px;
  }

  .zt-step strong,
  .zt-step em {
    white-space: nowrap;
  }
}

.zt-cap-tip-slot {
  flex-shrink: 0;
  box-sizing: border-box;
  width: 100%;
  min-height: 44px;
  height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}

.zt-cap-tip {
  display: flex;
  flex-wrap: nowrap;
  align-items: baseline;
  justify-content: center;
  gap: 6px 8px;
  width: fit-content;
  max-width: min(36rem, 100%);
  margin: 0;
  padding: 8px 16px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.94);
  border: 1px solid #e2e8f0;
  box-shadow: 0 4px 14px rgba(30, 58, 138, 0.05);
  color: var(--zt-mute);
  font-size: 12px;
  line-height: 1.45;
  flex-shrink: 0;
  text-align: center;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.zt-cap-tip strong {
  color: var(--zt-primary);
  font-size: 12px;
  font-weight: 700;
  flex-shrink: 0;
}

.zt-cap-tip strong::after {
  content: '·';
  margin-left: 6px;
  color: #94a3b8;
  font-weight: 500;
}

.zt-cap-tip span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}

.zt-pair-col-wrap {
  min-width: 0;
  width: 100%;
  align-self: stretch;
  display: flex;
  flex-direction: column;
  justify-content: stretch;
  align-items: stretch;
  height: 100%;
  min-height: 0;
}

@media (min-width: 1441px) {
  .zt-pair-col-wrap {
    /* 卡片按内容收住；在主视觉高度内垂直居中，避免下方留一整块空洞 */
    align-self: stretch;
    justify-content: center;
    height: 100%;
  }

  .zt-pair-col-wrap.is-demo {
    justify-content: stretch;
    align-self: stretch;
    height: 100%;
  }

  .zt-pair-col-wrap.is-demo :deep(.zt-work-card) {
    flex: 1 1 auto;
    height: 100%;
    max-height: 100%;
  }
}

.zt-pair-card {
  height: auto;
  min-height: 0;
  flex: 0 0 auto;
  background: rgba(255, 255, 255, 0.96);
  border: 1px solid #e8eef8;
  border-radius: 16px;
  padding: 16px 16px 14px;
  box-shadow: var(--zt-card-shadow);
  display: flex;
  flex-direction: column;
  justify-content: flex-start;
  gap: 0;
  min-width: 0;
  width: 100%;
  box-sizing: border-box;
}

@media (min-width: 1441px) {
  .zt-pair-card {
    padding: 20px 18px 16px;
  }

  .zt-pair-head h2 {
    font-size: 20px;
  }

  .zt-pair-head p {
    font-size: 14px;
  }

  .zt-pair-col {
    padding: 18px 14px 16px;
  }

  .zt-pair-col h3 {
    font-size: 14px;
  }

  .zt-pair-col-head {
    margin-bottom: 16px;
  }

  .zt-pair-value {
    padding: 12px 14px;
  }

  .zt-pair-value-title strong {
    font-size: 14px;
  }
}

.zt-pair-head {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  flex-shrink: 0;
}

.zt-star {
  width: 32px;
  height: 32px;
  border-radius: 999px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  background: var(--zt-primary-soft);
  color: var(--zt-primary);
  font-size: 14px;
  margin-top: 2px;
}

.zt-pair-head h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 800;
  color: #0f172a;
  line-height: 1.3;
  letter-spacing: -0.02em;
  white-space: nowrap;
}

.zt-pair-head p {
  margin: 4px 0 0;
  font-size: 13px;
  color: #64748b;
  line-height: 1.45;
}

.zt-pair-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 28px minmax(0, 1fr);
  gap: 8px;
  align-items: stretch;
  flex: 0 0 auto;
  margin: 14px 0 12px;
  min-height: 0;
}

.zt-pair-col {
  border-radius: 12px;
  padding: 14px 12px;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  justify-content: flex-start;
  height: auto;
  box-sizing: border-box;
  border: 1px solid transparent;
}

.zt-pair-col--ai {
  background: #eef5ff;
  border-color: #dbeafe;
}

.zt-pair-col--pro {
  background: #eaf8f1;
  border-color: #ccebd9;
}

.zt-pair-col-head {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 12px;
}

.zt-pair-badge {
  width: 28px;
  height: 28px;
  border-radius: 999px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  font-size: 11px;
  font-weight: 800;
  color: #fff;
  margin-top: 1px;
}

.zt-pair-badge--ai {
  background: #1677ff;
}

.zt-pair-badge--pro {
  background: #0d9488;
}

.zt-pair-col h3 {
  margin: 0;
  font-size: 13px;
  font-weight: 800;
  line-height: 1.35;
  white-space: nowrap;
}

.zt-pair-col--ai h3 {
  color: #1e3a8a;
}

.zt-pair-col--pro h3 {
  color: #115e59;
}

.zt-pair-col-head em {
  display: block;
  margin-top: 4px;
  font-style: normal;
  font-size: 12px;
  line-height: 1.4;
  color: #64748b;
}

.zt-pair-col--ai .zt-pair-col-head em {
  color: #3b82f6;
}

.zt-pair-col--pro .zt-pair-col-head em {
  color: #14b8a6;
}

.zt-pair-col ul {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  justify-content: flex-start;
  gap: 10px;
  flex: 0 0 auto;
  min-height: 0;
}

.zt-pair-col li {
  position: relative;
  padding-left: 20px;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.55;
  color: #334155;
}

.zt-pair-col li::before {
  content: '✓';
  position: absolute;
  left: 0;
  top: 0.28em;
  width: 14px;
  height: 14px;
  border-radius: 999px;
  display: grid;
  place-items: center;
  font-size: 9px;
  font-weight: 700;
  line-height: 1;
  color: #fff;
}

.zt-pair-col--ai li::before,
.zt-pair-col--pro li::before {
  background: #10b981;
}

.zt-pair-plus {
  display: flex;
  align-items: center;
  justify-content: center;
  color: #1677ff;
  font-size: 26px;
  font-weight: 700;
  line-height: 1;
  letter-spacing: -0.04em;
  align-self: center;
}

/* 底部最终价值压轴区 */
.zt-pair-value {
  flex-shrink: 0;
  margin-top: 0;
  border-radius: 12px;
  padding: 10px 12px;
  text-align: center;
  border: 1px solid rgba(191, 219, 254, 0.85);
  background: linear-gradient(
    90deg,
    rgba(37, 99, 235, 0.08) 0%,
    rgba(99, 102, 241, 0.08) 50%,
    rgba(20, 184, 166, 0.1) 100%
  );
}

.zt-pair-value-title {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  flex-wrap: wrap;
}

.zt-pair-value-title span {
  font-size: 18px;
  line-height: 1;
}

.zt-pair-value-title strong {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  letter-spacing: -0.01em;
  line-height: 1.5;
}

.zt-pair-pillars {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-top: 14px;
}

.zt-pair-pillar {
  background: rgba(255, 255, 255, 0.85);
  border: 1px solid #fff;
  border-radius: 12px;
  padding: 8px 10px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  min-width: 0;
}

.zt-pair-pillar strong {
  display: block;
  font-size: 12px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.3;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.zt-pair-pillar em {
  display: block;
  margin-top: 2px;
  font-style: normal;
  font-size: 11px;
  color: #64748b;
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

@media (min-width: 1441px) {
  .zt-pair-col ul {
    justify-content: flex-start;
    gap: 10px;
  }

  .zt-pair-col li {
    display: block;
    min-height: 0;
    font-size: 13px;
    line-height: 1.5;
    padding-top: 0;
    padding-bottom: 0;
  }

  .zt-pair-col li::before {
    top: 0.22em;
    transform: none;
  }

  .zt-pair-plus {
    align-self: center;
  }

  .zt-pair-value-title strong {
    font-size: 14px;
  }
}

.zt-action-grid {
  display: grid;
  grid-template-columns: 1fr;
  gap: 14px;
  flex: 0 0 auto;
  align-items: stretch;
  overflow: visible;
  margin-top: 0;
}

@media (min-width: 1441px) {
  .zt-action-grid {
    /* 设计稿：对话卡比上方演示卡窄，右边缘对齐；左侧步骤卡吃掉让出的宽度 */
    grid-template-columns: minmax(0, 1fr) minmax(476px, calc((100% - 14px) * 0.92 / 2.34 * 372 / 406));
    min-height: 202px;
    flex-shrink: 0;
  }

  .zt-quick-card,
  .zt-talk-card {
    min-height: 202px;
  }

  .zt-talk-chips {
    flex-wrap: wrap;
  }
}

.zt-quick-card,
.zt-talk-card {
  background: #fff;
  border: 1px solid #e8eef7;
  border-radius: var(--zt-card-radius);
  box-shadow: var(--zt-card-shadow);
  height: 100%;
  box-sizing: border-box;
}

.zt-quick-card {
  min-width: 0;
  display: flex;
  flex-direction: column;
  padding: 14px 16px 12px;
  overflow: visible;
}

.zt-talk-card {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  min-width: 0;
  gap: 8px;
  padding: 12px 14px 12px;
  background: #f8fbff;
  border-color: #e8eef8;
  box-shadow: none;
}

.zt-quick-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex-shrink: 0;
}

.zt-rocket {
  font-size: 18px;
  line-height: 1;
  flex-shrink: 0;
}

.zt-quick-title h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--zt-ink);
  line-height: 1.35;
  min-width: 0;
}

.zt-quick-row {
  display: flex;
  align-items: center;
  gap: 10px;
  /* 标题与步骤：紧凑 mt-6，并给顶部圆标留出压边空间 */
  margin-top: 12px;
  padding-top: 0;
  flex-wrap: wrap;
  min-width: 0;
}

@media (min-width: 1024px) {
  .zt-quick-row {
    flex-wrap: nowrap;
  }
}

/* 立体步骤卡：顶部压边数字圆标 + 垂直居中文案 */
.zt-step {
  position: relative;
  display: flex;
  flex: 1 1 0;
  min-width: 0;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  padding: 16px 10px 10px;
  border-radius: 14px;
  box-sizing: border-box;
}

.zt-step.is-current {
  background: #eef5ff;
  border: 2px solid #1677ff;
  box-shadow: 0 8px 20px rgba(22, 119, 255, 0.12);
}

.zt-step.is-pending {
  background: linear-gradient(180deg, #f8fafc 0%, rgba(241, 245, 249, 0.6) 100%);
  border: 1px solid rgba(226, 232, 240, 0.8);
}

.zt-step-n {
  position: absolute;
  top: -11px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 2;
  width: 22px;
  height: 22px;
  margin-bottom: 0;
  border-radius: 999px;
  display: grid;
  place-items: center;
  font-size: 12px;
  font-weight: 700;
  line-height: 1;
}

.zt-step.is-current .zt-step-n {
  color: #fff;
  background: #1d4ed8;
  box-shadow: 0 4px 10px rgba(59, 130, 246, 0.3);
  border: none;
}

.zt-step.is-pending .zt-step-n {
  color: #475569;
  background: #e2e8f0;
  border: 2px solid #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}

.zt-step strong {
  display: block;
  font-size: 13px;
  font-weight: 700;
  line-height: 1.35;
  white-space: normal;
  max-width: 100%;
}

.zt-step.is-current strong {
  color: #0f172a;
}

.zt-step.is-pending strong {
  color: #334155;
}

.zt-step em {
  display: block;
  margin-top: 4px; /* mt-1 */
  font-style: normal;
  font-size: 12px; /* text-xs */
  line-height: 1.35;
  white-space: normal;
  overflow: visible;
  max-width: 100%;
}

@media (min-width: 1441px) and (max-width: 1679px) {
  .zt-step strong,
  .zt-step em {
    white-space: nowrap;
    font-size: 12px;
  }
}

.zt-quick-next {
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: #64748b;
  text-align: center;
}

.zt-step.is-current em {
  color: #64748b;
}

.zt-step.is-pending em {
  color: #64748b;
}

.zt-step-arrow {
  color: #60a5fa;
  flex-shrink: 0;
  align-self: center;
  margin-top: -4px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  line-height: 0;
  animation: zt-step-arrow-nudge 1.5s ease-in-out infinite;
  will-change: transform, opacity;
}

.zt-quick-row .zt-step-arrow:nth-child(4) {
  animation-delay: 0.35s;
}

.zt-step-arrow svg {
  display: block;
}

@keyframes zt-step-arrow-nudge {
  0%,
  100% {
    transform: translateX(0);
    opacity: 0.42;
  }
  50% {
    transform: translateX(6px);
    opacity: 1;
  }
}

.zt-quick-cta {
  flex-shrink: 0;
  align-self: center;
  height: 44px;
  padding: 0 22px;
  border: none;
  border-radius: 999px;
  cursor: pointer;
  white-space: nowrap;
  color: #fff;
  font-size: 14px;
  font-weight: 600;
  background: #1677ff;
  box-shadow: 0 10px 24px rgba(37, 99, 235, 0.25);
  transition:
    transform 0.15s ease,
    box-shadow 0.15s ease,
    background 0.15s ease;
}

.zt-quick-cta:hover {
  background: #1d4ed8;
  transform: translateY(-1px);
  box-shadow: 0 12px 28px rgba(37, 99, 235, 0.32);
}

.zt-quick-cta:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 3px;
}

.zt-talk-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.zt-talk-who {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  color: #334155;
}

.zt-talk-who span {
  min-width: 0;
}

.zt-talk-who img {
  width: 28px;
  height: 28px;
  border-radius: 999px;
  object-fit: cover;
  background: var(--zt-primary-soft);
  flex-shrink: 0;
}

.zt-talk-live {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 10px;
  border: 1px solid #bfe8d6;
  border-radius: 999px;
  background: #ecfdf5;
  color: #047857;
  font-style: normal;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
}

.zt-talk-live::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
}

.zt-talk-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.zt-talk-chip {
  border: 1px solid #dbeafe;
  background: #f8fbff;
  color: #1e40af;
  border-radius: 999px;
  padding: 4px 8px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.3;
  cursor: pointer;
  transition:
    background 0.15s ease,
    border-color 0.15s ease,
    transform 0.15s ease;
}

.zt-talk-chip:hover {
  background: #eff6ff;
  border-color: #93c5fd;
  transform: translateY(-1px);
}

.zt-talk-chip:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.zt-talk-greet {
  flex: 1 1 auto;
  display: flex;
  align-items: center;
  min-width: 0;
}

.zt-talk-greet p {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  max-width: 100%;
  margin: 0;
  padding: 8px 12px;
  box-sizing: border-box;
  border: 1px solid #e3edfa;
  border-radius: 4px 12px 12px 12px;
  background: #fff;
  color: #475569;
  font-size: 13px;
  line-height: 1.5;
  text-wrap: balance;
}

.zt-talk-greet svg {
  flex-shrink: 0;
  margin-top: 3px;
  color: var(--zt-primary);
}

.zt-talk-input {
  flex-shrink: 0;
  height: 48px;
  padding: 0 6px 0 16px;
  border-radius: 999px;
  border: 1.5px solid #bfdbfe;
  background: #fff;
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  transition:
    border-color 0.18s ease,
    box-shadow 0.18s ease;
}

.zt-talk-input:hover {
  border-color: #93c5fd;
}

.zt-talk-input:focus-within {
  border-color: #1677ff;
  box-shadow: 0 0 0 3px rgba(22, 119, 255, 0.12);
}

.zt-talk-input input {
  flex: 1;
  min-width: 0;
  height: 100%;
  border: none;
  outline: none;
  background: transparent;
  font-size: 14px;
  color: var(--zt-ink);
}

.zt-talk-input input::placeholder {
  color: #64748b;
}

.zt-talk-input button {
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  border: none;
  border-radius: 999px;
  background: var(--zt-primary);
  color: #fff;
  cursor: pointer;
  font-size: 15px;
  display: grid;
  place-items: center;
}

.zt-talk-input button:hover {
  background: #1d4ed8;
}

.zt-talk-input button:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

@media (prefers-reduced-motion: reduce) {
  .zt-cap,
  .zt-cap-btn,
  .zt-cap:hover,
  .zt-cap.is-active,
  .zt-orbit-hero::before,
  .zt-step-arrow,
  .zt-work-fade,
  .zt-orbit-spoke,
  .zt-orbit-glow {
    animation: none !important;
    transition: none !important;
    will-change: auto;
  }
}

/* 大屏但偏矮：收紧协作清单与底栏，避免清单压住页脚、输入框被裁切 */
@media (min-width: 1441px) and (max-height: 980px) {
  .zt-page {
    padding: 10px 22px 12px;
    gap: 8px;
  }

  .zt-welcome h1 {
    font-size: 24px;
  }

  .zt-welcome p {
    margin-top: 4px;
    font-size: 13px;
  }

  .zt-main-grid {
    height: 526px;
    min-height: 526px;
    max-height: none;
  }

  .zt-pair-card,
  .zt-work-card {
    padding: 14px 12px 12px;
  }

  .zt-work-card {
    gap: 6px;
    padding: 12px 12px 10px;
  }

  .zt-pair-head h2 {
    font-size: 16px;
  }

  .zt-pair-head p {
    font-size: 12px;
  }

  .zt-pair-body {
    margin: 10px 0 8px;
  }

  .zt-pair-col {
    padding: 12px 10px;
  }

  .zt-pair-col-head {
    margin-bottom: 8px;
  }

  .zt-pair-col h3 {
    font-size: 12px;
    white-space: normal;
  }

  .zt-pair-col ul {
    gap: 8px;
  }

  .zt-pair-col li {
    display: block;
    min-height: 0;
    font-size: 12px;
    line-height: 1.45;
    padding-top: 0;
    padding-bottom: 0;
  }

  .zt-pair-col li::before {
    top: 0.2em;
    transform: none;
  }

  .zt-pair-value {
    padding: 8px 10px;
  }

  .zt-action-grid,
  .zt-quick-card,
  .zt-talk-card {
    min-height: 0;
  }

  .zt-talk-chips {
    flex-wrap: wrap;
  }

  .zt-talk-card {
    padding: 10px 12px;
    gap: 6px;
  }

  .zt-talk-input {
    height: 42px;
  }

  .zt-quick-card {
    padding: 10px 12px 8px;
  }

  .zt-quick-row {
    margin-top: 8px;
  }

  .zt-main-grid {
    --zt-tip-reserve: 44px;
  }

  .zt-cap-tip-slot {
    min-height: 36px;
    height: 36px;
  }
}

/* 笔记本 / 中屏：收紧页面留白与协作卡高度硬顶 */
@media (max-width: 1440px) {
  .zt-page {
    padding: 18px 20px 20px;
    min-height: 100%;
    height: auto;
  }

  .zt-welcome h1 {
    font-size: 24px;
  }

  .zt-main-grid {
    flex: 0 0 auto;
    gap: 16px;
  }

  .zt-pair-col-wrap {
    height: auto;
    align-self: stretch;
  }

  .zt-pair-card {
    min-height: 0;
  }

  .zt-work-card {
    height: auto;
    min-height: 460px;
  }

  .zt-cap-tip {
    max-width: 100%;
    border-radius: 14px;
  }

  .zt-cap-ico {
    width: 32px;
    height: 32px;
  }

  .zt-cap-copy strong {
    font-size: 14px;
  }

  .zt-cap-copy em {
    font-size: 12px;
  }

  .zt-step {
    flex: 1 1 160px;
  }

  .zt-step-arrow {
    display: none;
  }

  .zt-quick-cta {
    margin-left: auto;
  }
}

/* 13–14 寸笔记本：保持左右分栏，给右侧演示卡更多宽度 */
@media (min-width: 1200px) and (max-width: 1440px) {
  .zt-page {
    padding: 12px 16px 16px;
    gap: 12px;
    justify-content: flex-start;
  }

  .zt-welcome h1 {
    font-size: 22px;
  }

  .zt-welcome p {
    margin-top: 4px;
    font-size: 13px;
  }

  .zt-welcome-btn {
    height: 34px;
    padding: 0 14px;
    font-size: 13px;
  }

  .zt-main-grid {
    grid-template-columns: minmax(0, 52fr) minmax(480px, 48fr);
    align-items: stretch;
    gap: 14px;
    height: 528px;
    min-height: 528px;
    max-height: 528px;
  }

  .zt-visual {
    padding: 0;
  }

  .zt-cap-copy {
    min-width: 0;
  }

  .zt-cap-copy strong,
  .zt-cap-copy em {
    white-space: normal;
  }

  .zt-cap-copy strong {
    font-size: 13px;
  }

  .zt-cap-copy em {
    font-size: 11px;
  }

  .zt-cap-btn {
    gap: 8px;
    padding: 7px 10px 7px 8px;
    min-height: 48px;
    height: 100%;
  }

  .zt-cap-ico {
    width: 28px;
    height: 28px;
  }

  .zt-cap.is-active .zt-cap-go {
    display: none;
  }

  .zt-action-grid {
    grid-template-columns: minmax(0, 1fr) minmax(340px, 30%);
    gap: 14px;
    min-height: 0;
  }

  .zt-quick-card,
  .zt-talk-card {
    min-height: 0;
    padding: 12px;
  }

  .zt-talk-input {
    height: 42px;
  }

  .zt-talk-greet p {
    padding: 6px 10px;
    font-size: 12px;
  }

  .zt-talk-greet svg {
    margin-top: 2px;
  }
}

@media (min-width: 1200px) and (max-width: 1440px) {
  .zt-orbit-stage {
    max-width: none;
    gap: 12px;
  }

  .zt-visual-img {
    max-width: 100%;
    max-height: 260px;
  }

  .zt-caps-board {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    grid-template-rows: repeat(3, auto);
    grid-auto-flow: column;
    gap: 10px;
  }

  .zt-pair-col-wrap.is-demo :deep(.zt-work-card) {
    min-height: 528px;
    height: 100%;
  }
}

@media (min-width: 1200px) and (max-width: 1366px) {
  .zt-page {
    padding: 10px 14px 14px;
    gap: 10px;
  }

  .zt-main-grid,
  .zt-action-grid {
    gap: 12px;
  }

  .zt-visual-img {
    max-height: 230px;
  }

  .zt-quick-card,
  .zt-talk-card {
    padding: 10px;
  }
}

@media (min-width: 1200px) and (max-width: 1280px) {
  .zt-action-grid {
    grid-template-columns: minmax(0, 1fr) minmax(310px, 30%);
  }
}

@media (max-width: 1023px) {
  .zt-page {
    padding: 16px 14px 20px;
  }

  .zt-step-arrow {
    display: none;
  }

  .zt-quick-cta {
    width: 100%;
    margin-left: 0;
  }
}

@media (max-width: 720px) {
  .zt-visual-img {
    max-height: 200px;
    max-width: min(320px, 78%);
  }

  .zt-caps-board {
    grid-template-columns: 1fr;
  }

  .zt-cap-copy em {
    white-space: normal;
  }

  .zt-pair-body {
    grid-template-columns: 1fr;
  }

  .zt-pair-plus {
    display: none;
  }

  .zt-pair-pillars {
    grid-template-columns: 1fr;
  }
}

.board {
  --chat-inline: 22px;
  display: grid;
  grid-template-columns: minmax(268px, 300px) minmax(0, 1.55fr) minmax(280px, 320px);
  gap: 12px;
  flex: 1;
  min-height: 0;
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  transition: grid-template-columns 0.28s ease;
}

.board.focus-collapsed {
  /* 右栏收起：中间白板铺满剩余宽度，与左栏顶底对齐 */
  grid-template-columns: minmax(240px, 300px) minmax(0, 1fr);
  align-items: stretch;
}

.board.is-cold-start.focus-collapsed {
  grid-template-columns: minmax(280px, 340px) minmax(0, 1fr);
}

.board.is-compact {
  grid-template-columns: minmax(220px, 260px) minmax(0, 1fr);
}

/* 引导工作台：沿用正式左栏，右侧铺满引导内容 */
.board.is-workbench {
  grid-template-columns: minmax(260px, 300px) minmax(0, 1fr);
  gap: 0;
  background: #f3f6fb;
}

.board.is-workbench > .col.left {
  height: auto;
  margin: 12px 0 12px 12px;
}

.col.right {
  animation: focus-panel-in 0.28s ease;
}

.col.right.right-as-drawer {
  position: fixed;
  right: 0;
  top: var(--layout-topbar-h, 56px);
  bottom: 0;
  z-index: 40;
  width: min(360px, 92vw);
  max-width: 100%;
  border-radius: 14px 0 0 14px;
  box-shadow: 0 25px 50px -12px rgba(15, 23, 42, 0.28);
  animation: right-drawer-in 0.22s ease;
}

@keyframes right-drawer-in {
  from {
    opacity: 0.6;
    transform: translateX(16px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.right-assist-mask {
  position: fixed;
  inset: var(--layout-topbar-h, 56px) 0 0 0;
  z-index: 39;
  border: none;
  padding: 0;
  margin: 0;
  background: rgba(15, 23, 42, 0.28);
  cursor: pointer;
}

.right-assist-fab {
  position: fixed;
  right: 16px;
  bottom: 24px;
  z-index: 35;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 10px 14px;
  border: 1px solid #dbeafe;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  box-shadow:
    0 10px 28px rgba(37, 99, 235, 0.22),
    0 2px 8px rgba(15, 23, 42, 0.08);
  transition:
    transform 0.15s ease,
    background 0.15s ease;
}

.right-assist-fab:hover {
  background: #dbeafe;
  transform: translateY(-1px);
}

@keyframes focus-panel-in {
  from {
    opacity: 0;
    transform: translateX(12px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.col {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  background: var(--admin-card, var(--white));
  border: 1px solid var(--ink-200);
  border-radius: 14px;
  box-shadow: none;
}

.col.left {
  align-self: stretch;
  height: 100%;
}

.col.left.is-onboarding {
  border-radius: 14px;
  border-color: var(--ink-a06);
  box-shadow:
    0 1px 2px var(--ink-a04),
    0 10px 28px var(--auto-rgba-152342007);
  background: linear-gradient(180deg, var(--white) 0%, var(--ink-25) 100%);
}

.left-boot {
  flex: 1;
  min-height: 220px;
  margin: 8px 4px 12px;
  border-radius: 12px;
}

.col.center {
  position: relative;
  /* 外层只做壳：白色主聊天卡由 chat-stage-inner 铺满剩余空间 */
  background: transparent;
  border: 0;
  box-shadow: none;
  align-self: stretch;
  height: 100%;
  min-height: 0;
  /* 建档弹窗局部遮罩的定位参照 */
  isolation: isolate;
  overflow: hidden;
}

.col.center.drop-active .chat-stage-inner {
  border-color: var(--brand-500);
}

.drop-mask {
  position: absolute;
  inset: 8px;
  z-index: 30;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  border: 2px dashed var(--brand-500);
  border-radius: 12px;
  background: var(--auto-rgba-255255255094);
  color: var(--brand-700, var(--brand-800));
  font-size: 16px;
  font-weight: 600;
  text-align: center;
  pointer-events: none;
}

.col-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 16px;
  border-bottom: 0 solid var(--ink-100);
  flex-shrink: 0;
}

.col-head-text {
  min-width: 0;
  flex: 1;
}

.col-head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 22px;
  color: var(--ink-800);
}

.col-head .sub {
  margin: 2px 0 0;
  font-size: 12px;
  color: var(--ink-500);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.col-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.col.left .col-head {
  padding: 16px 16px 4px;
}

.col.left .col-head h3 {
  font-size: 17px;
  font-weight: 700;
  line-height: 24px;
  color: var(--ink-900, var(--ink-800));
}

.col.left .col-actions {
  height: 24px;
}

.list-refresh {
  width: 22px;
  height: 22px;
  margin: 0;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  color: var(--gray-999);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  appearance: none;
  -webkit-appearance: none;
}

.list-refresh:hover:not(:disabled) {
  background: transparent;
  color: var(--ink-650);
}

.list-refresh:focus,
.list-refresh:focus-visible,
.list-refresh:active {
  outline: none;
  background: transparent;
  box-shadow: none;
}

.list-refresh:disabled {
  cursor: default;
}

.list-refresh svg {
  width: 16px;
  height: 16px;
  display: block;
}

.list-refresh.spinning svg {
  animation: list-refresh-spin 0.8s linear infinite;
}

@keyframes list-refresh-spin {
  to {
    transform: rotate(360deg);
  }
}

.icon-btn {
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--ink-500);
  display: grid;
  place-items: center;
  cursor: pointer;
  transition: var(--admin-transition);
}

.icon-btn:hover {
  background: var(--ink-100);
  color: var(--ink-800);
}

.icon-btn svg {
  width: 15px;
  height: 15px;
}

.priority-tabs {
  display: flex;
  gap: 2px;
  margin: 10px 12px 0;
  padding: 3px;
  background: #f1f4f8;
  border-radius: 10px;
  flex-shrink: 0;
}

.priority-tabs button {
  flex: 1 1 auto;
  min-width: 0;
  height: 30px;
  border: 0;
  background: transparent;
  padding: 0 4px;
  font-size: 12px;
  font-weight: 500;
  color: var(--ink-500);
  border-radius: 8px;
  cursor: pointer;
  transition: var(--admin-transition);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}

.priority-tabs button:not(.active):hover {
  color: var(--ink-800);
}

.priority-tabs .tab-label {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 聊天时左栏也保持可滚动，新手三步曲钉住不丢；撑满高度避免「断截」感 */
.onboarding-scroll {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  scrollbar-width: thin;
  background: linear-gradient(180deg, var(--auto-rgba-248250252035) 0%, transparent 42%);
}

.onboarding-checklist {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin: 14px;
  padding: 2px 0 18px;
  box-sizing: border-box;
}

.ob-step {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding: 12px 12px 14px;
  border-radius: 12px;
  border: 1px solid var(--ink-100, var(--gray-200));
  background: var(--white);
}

.ob-step.active {
  border-color: var(--brand-200);
  background: linear-gradient(160deg, var(--auto-f5f9ff) 0%, var(--white) 72%);
  box-shadow: 0 1px 2px var(--brand-a06);
}

.ob-step.active.pulse {
  animation: ob-step-pulse 1.1s ease-in-out 3;
}

@keyframes ob-step-pulse {
  0%,
  100% {
    box-shadow: 0 0 0 0 var(--ink-a12);
    border-color: var(--brand-200);
  }
  50% {
    box-shadow: 0 0 0 6px var(--brand-a12);
    border-color: var(--brand-400);
  }
}

.ob-step.done {
  border-color: var(--auto-d1fae5);
  background: var(--auto-f8fffb);
}

.ob-step.locked {
  opacity: 0.72;
  background: var(--gray-50);
}

.ob-mark {
  flex: 0 0 24px;
  width: 24px;
  height: 24px;
  margin-top: 0;
  border-radius: 999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  font-weight: 700;
  color: var(--white);
  background: var(--brand-500, var(--blue-500));
}

.ob-step.done .ob-mark {
  background: var(--success-500);
}

.ob-step.locked .ob-mark {
  background: var(--gray-300);
  color: var(--gray-500);
}

.ob-body {
  min-width: 0;
  flex: 1;
}

.ob-title {
  display: block;
  font-size: 14px;
  font-weight: 700;
  color: var(--ink-900, var(--ink-950));
  line-height: 1.35;
}

.ob-desc {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--ink-600, var(--ink-650));
}

.ob-step.active .ob-desc {
  margin-bottom: 10px;
}

.onboarding-cta {
  border: 0;
  border-radius: 999px;
  padding: 8px 14px;
  font-size: 13px;
  font-weight: 600;
  color: var(--white);
  background: var(--brand-600, var(--blue-600));
  cursor: pointer;
}

.onboarding-cta:hover {
  filter: brightness(1.05);
}

.empty-starter.locked {
  opacity: 0.5;
  cursor: not-allowed;
  color: var(--ink-400, var(--gray-400));
  background: var(--gray-100);
  border-style: dashed;
  box-shadow: none;
  filter: grayscale(0.35);
}

.empty-starter.locked:hover {
  border-color: var(--ink-200, var(--gray-200));
  background: var(--gray-100);
  color: var(--ink-400, var(--gray-400));
}

.empty-starter-lock {
  display: inline-flex;
  margin-right: 4px;
  vertical-align: -1px;
  color: var(--ink-400, var(--gray-400));
}

.composer-name-hint {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 0 0 8px;
  padding: 8px 12px;
  border-radius: 10px;
  background: linear-gradient(90deg, var(--auto-eef6ff), var(--auto-f4fbf8));
  border: 1px solid var(--auto-d7e6f8);
  font-size: 12px;
  line-height: 1.45;
  color: var(--ink-700);
}

.composer-name-hint-btn {
  flex-shrink: 0;
  border: 0;
  border-radius: 999px;
  padding: 6px 12px;
  font-size: 12px;
  font-weight: 600;
  color: var(--white);
  background: var(--brand-600, var(--blue-600));
  cursor: pointer;
}

.composer-name-hint-btn:hover:not(:disabled) {
  filter: brightness(1.05);
}

.composer-name-hint-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.empty-starters {
  margin: 8px 0 16px;
  padding: 0;
  border: 0;
  background: transparent;
  box-sizing: border-box;
}

.empty-starters.after-welcome {
  margin-top: 20px;
}

.empty-starters-title {
  margin: 0 0 10px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.4;
  color: var(--ink-400, #94a3b8);
  letter-spacing: 0.02em;
}

.empty-starter-list {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}

.empty-starter {
  text-align: left;
  border: 1px solid var(--ink-100, #e2e8f0);
  background: var(--ink-50, #f8fafc);
  border-radius: 999px;
  padding: 8px 14px;
  font-size: 13px;
  font-weight: 500;
  color: var(--ink-700);
  cursor: pointer;
  transition: var(--admin-transition);
  box-shadow: none;
}

.empty-starter:hover:not(:disabled) {
  border-color: var(--brand-400, var(--blue-400));
  background: var(--white);
  color: var(--brand-700, var(--blue-700));
  box-shadow: 0 1px 2px color-mix(in srgb, var(--ink-900) 6%, transparent);
}

.empty-starter:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.search-box {
  padding: 10px 12px 0;
  flex-shrink: 0;
}

.search-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.search-input {
  flex: 1;
  min-width: 0;
  height: 34px;
  box-sizing: border-box;
  border: 1px solid #e6eaf0;
  border-radius: 8px;
  padding: 0 12px;
  font-size: 12px;
  color: var(--ink-800);
  background: #f8fafc;
  outline: none;
  transition: var(--admin-transition);
}

.search-input:focus {
  background: var(--white);
  border-color: var(--brand-400);
  box-shadow: 0 0 0 3px var(--blue-a12);
}

.search-input::placeholder {
  color: var(--ink-400);
}

.new-team-btn {
  flex-shrink: 0;
  height: 34px;
  border: 1px solid #e6eaf0;
  background: var(--white);
  color: var(--brand-600, var(--blue-600));
  font-size: 12px;
  font-weight: 600;
  padding: 0 10px;
  cursor: pointer;
  white-space: nowrap;
  border-radius: 8px;
  transition: var(--admin-transition);
}

.new-team-btn:hover {
  color: var(--brand-700, var(--brand-800));
  border-color: var(--brand-200, #c9dcff);
  background: var(--brand-50, var(--blue-50));
}

/* 未分组入口：折起时只占一行，不把健管组顶出视口 */
.unassigned-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-shrink: 0;
  /* 与下方 card-list 贴紧，避免「待分组横幅」和组头之间再空一截 */
  margin: 8px 12px 0;
  padding: 9px 12px;
  border: 0;
  border-radius: 8px;
  background: var(--orange-50);
  color: var(--amber-700);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  text-align: left;
  line-height: 1.45;
}

.unassigned-banner:hover:not(:disabled) {
  border-color: var(--auto-fb923c);
  background: var(--orange-100);
}

.unassigned-banner.busy,
.unassigned-banner:disabled {
  border-color: var(--ink-200);
  background: var(--ink-100);
  color: var(--ink-500);
  cursor: default;
  opacity: 1;
}

.unassigned-banner-text {
  min-width: 0;
  flex: 1;
}

.unassigned-banner-arrow {
  flex-shrink: 0;
  margin-left: 4px;
  font-size: 14px;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.priority-tabs button.active {
  background: var(--white);
  color: var(--ink-900, var(--ink-800));
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}

.priority-tabs .count {
  flex-shrink: 0;
  color: var(--ink-400);
  font-size: 11px;
  font-weight: 500;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}

.priority-tabs .count.warn {
  color: #e5484d;
  font-weight: 600;
}

.card-list {
  flex: 1;
  min-height: 0;
  overflow: auto;
  /* 顶距交给 sticky 组头自己的 padding，避免 top: 0 吸顶后上方留缝、卡片从缝里钻出来 */
  padding: 0 8px 12px;
  display: flex;
  flex-direction: column;
  gap: 0;
  /* 隐藏细长滚动条，避免贴在组头旁显得杂乱；触控板/滚轮仍可滚 */
  scrollbar-width: none;
  -ms-overflow-style: none;
}

.card-list.is-flat {
  margin-top: 8px;
}

.team-group {
  display: flex;
  flex-direction: column;
  gap: 0;
  /* 组内独立层叠，避免人员卡盖过本组吸顶头 */
  isolation: isolate;
}

.team-group + .team-group {
  /* 组间距放在下一组 sticky 头的 padding-top 里，滚动时不会空出一条「透视缝」 */
  margin-top: 0;
}

.team-group-head-row {
  display: flex;
  align-items: center;
  gap: 4px;
  position: sticky;
  top: 0;
  z-index: 3;
  /* 左右拉满滚动区，盖住卡片边框；背景必须实心 */
  margin: 0 -8px;
  padding: 10px 12px 4px;
  background: var(--admin-card, var(--white));
  border-radius: 0;
}

.team-group + .team-group > .team-group-head-row {
  padding-top: 14px;
}

.team-group-body {
  display: flex;
  flex-direction: column;
  gap: 0;
  position: relative;
  z-index: 0;
}

.team-group-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: 1;
  min-width: 0;
  margin: 0;
  padding: 4px 2px;
  border: 0;
  background: transparent;
  cursor: pointer;
  text-align: left;
  font: inherit;
  border-radius: 6px;
}

.team-group-head:hover {
  background: #f5f7fa;
}

.team-group-add {
  flex: 0 0 26px;
  width: 26px;
  height: 26px;
  margin: 0;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--brand-600, var(--blue-600));
  font-size: 18px;
  font-weight: 600;
  line-height: 1;
  cursor: pointer;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.12s ease, background 0.12s ease;
}

.team-group-head-row:hover .team-group-add,
.team-group-add:focus-visible {
  opacity: 1;
  pointer-events: auto;
}

.team-group-add:hover {
  background: var(--auto-e0ecff);
}

.team-group-caret {
  display: inline-grid;
  place-items: center;
  width: 14px;
  height: 14px;
  color: var(--ink-400);
  flex-shrink: 0;
  transition: transform 0.15s ease;
}

.team-group-caret svg {
  width: 12px;
  height: 12px;
}

.team-group.collapsed .team-group-caret {
  transform: rotate(-90deg);
}

.team-group-name {
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.45;
  color: var(--ink-800);
}

.team-group-count {
  margin-left: -4px;
  font-weight: 500;
  color: var(--ink-500);
  white-space: nowrap;
}

.team-group-count.warn {
  color: var(--amber-700);
}

.team-group.unassigned .team-group-name {
  color: var(--amber-700);
}

.team-group-empty {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin: 0;
  padding: 8px 10px 10px 28px;
  font-size: 12px;
  color: var(--ink-400);
}

.team-group-empty-add {
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--brand-500, var(--blue-500));
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  opacity: 0.85;
}

.team-group-empty-add:hover {
  opacity: 1;
  text-decoration: underline;
}

.stage-bucket-head {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  flex-shrink: 0;
  margin: 0;
  padding: 8px 8px 8px 12px;
  border: 0;
  background: transparent;
  color: var(--ink-600);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  border-radius: 8px;
}
.stage-bucket-head:hover {
  background: #f5f7fa;
}
.stage-bucket-caret {
  display: inline-grid;
  place-items: center;
  width: 12px;
  height: 12px;
  flex-shrink: 0;
  color: var(--ink-500);
  transition: transform 0.15s ease;
}
.stage-bucket-caret svg {
  width: 11px;
  height: 11px;
}
.stage-bucket-caret.collapsed {
  transform: rotate(-90deg);
}
.stage-bucket-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex-shrink: 0;
  background: var(--ink-400);
}
.stage-bucket-head.tone-intake .stage-bucket-dot {
  background: var(--auto-f97316);
}
.stage-bucket-head.tone-intake {
  color: var(--amber-700);
}
.stage-bucket-head.tone-plan .stage-bucket-dot {
  background: var(--blue-500);
}
.stage-bucket-head.tone-plan {
  color: var(--brand-600, var(--blue-600));
}
.stage-bucket-head.tone-follow .stage-bucket-dot {
  background: var(--auto-22c55e);
}
.stage-bucket-head.tone-follow {
  color: var(--auto-15803d);
}
.stage-bucket-head.tone-other .stage-bucket-dot {
  background: var(--ink-400);
}
.stage-bucket-count {
  margin-left: -2px;
  font-weight: 500;
}
.team-expand-more {
  display: block;
  width: 100%;
  flex-shrink: 0;
  margin: 2px 0 4px;
  padding: 8px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--brand-600, var(--blue-600));
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}
.team-expand-more:hover {
  background: var(--blue-50);
}
.team-group-empty-hint {
  font-size: 12px;
  color: var(--ink-400);
  white-space: nowrap;
}

.card-list::-webkit-scrollbar {
  display: none;
  width: 0;
  height: 0;
}

.person-card {
  position: relative;
  z-index: 0;
  flex-shrink: 0;
  width: 100%;
  box-sizing: border-box;
  text-align: left;
  font: inherit;
  border: 0;
  background: transparent;
  border-radius: 10px;
  padding: 11px 8px;
  cursor: pointer;
  transition: background-color 0.15s ease;
}

/* 行间细分隔线，悬停或选中时隐藏 */
.person-card + .person-card::before {
  content: '';
  position: absolute;
  top: 0;
  left: 8px;
  right: 8px;
  height: 1px;
  background: #eef1f5;
}

.person-card:hover {
  background: #f6f8fb;
  /* 不用 transform：会新建层叠上下文，滚动时盖住 sticky 组头 */
}

.person-card.active {
  z-index: 0;
  background: #eef4ff;
}

.person-card:hover::before,
.person-card:hover + .person-card::before,
.person-card.active::before,
.person-card.active + .person-card::before {
  opacity: 0;
}

.person-card:focus-visible {
  outline: 2px solid var(--brand-400);
  outline-offset: -2px;
}

.card-top {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 0;
}

.avatar {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: #eaf1fd;
  color: #3b6fd4;
  font-size: 12px;
  font-weight: 600;
  flex-shrink: 0;
}

.person-card.active .avatar {
  background: var(--white);
}

.card-id {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.card-line {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
}

.card-id .name,
.card-top .name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  line-height: 20px;
  color: var(--ink-900, var(--ink-800));
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}

.card-reason {
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 3px 0 0;
  font-size: 12px;
  font-weight: 400;
  line-height: 1.4;
  color: var(--ink-500);
}

.card-reason .dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #c3cad5;
  flex-shrink: 0;
}

.card-reason.is-danger {
  font-weight: 600;
  color: #d93a3f;
}

.card-reason.is-danger .dot {
  background: #e5484d;
}

.card-reason.is-warn {
  font-weight: 500;
  color: #c26a12;
}

.card-reason.is-warn .dot {
  background: #f08c2e;
}

.card-meta {
  min-width: 0;
  font-size: 12px;
  line-height: 1.4;
  color: var(--ink-500);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.risk {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  line-height: 16px;
  padding: 2px 7px;
  border-radius: 6px;
  white-space: nowrap;
  font-weight: 600;
  flex-shrink: 0;
  margin-left: auto;
}

.risk .dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: currentColor;
}

.risk.high {
  background: var(--rose-50);
  color: var(--rose-500);
}

.risk.mid {
  background: var(--auto-f5f5f4);
  color: var(--auto-78716c);
}

.risk.plain {
  gap: 0;
}

.risk.low {
  background: var(--ink-100);
  color: var(--ink-500);
}

.risk.muted {
  background: var(--ink-50);
  color: var(--ink-500);
  font-weight: 500;
}

.card-chips {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  margin-top: 6px;
}

.card-chips .tag-row,
.card-chips .task-meta {
  display: contents;
}

.card-chips .task-meta {
  margin-top: 0;
}

.risk.ai {
  background: linear-gradient(90deg, var(--violet-50), var(--brand-50));
  color: var(--violet-500);
}

.risk-cta {
  border: 0;
  cursor: pointer;
  font-family: inherit;
  transition: var(--admin-transition);
  user-select: none;
}

.risk-cta:focus-visible {
  outline: 2px solid currentColor;
  outline-offset: 1px;
}

.risk.cta {
  background: #edf3ff;
  color: #2f63d0;
}

.risk.cta:hover {
  background: #dce8ff;
  color: var(--brand-800);
}

.risk.cta-danger,
.risk-cta.high {
  background: #fff0f0;
  color: #d93a3f;
}

.risk.cta-danger:hover,
.risk-cta.high:hover {
  background: #ffe1e1;
}

.risk.cta-mid {
  background: #fff4e8;
  color: #c26a12;
}

.risk.cta-mid:hover {
  background: #ffe8d0;
}

.risk.cta-muted {
  background: #f1f4f8;
  color: var(--ink-700);
}

.risk.cta-muted:hover {
  background: var(--ink-100);
  color: var(--ink-900);
}

.person-card.active .risk.cta {
  background: var(--white);
}

.person-card.active .risk.cta:hover {
  background: #dce8ff;
}

.tag-row {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-bottom: 8px;
}

.tag {
  display: inline-block;
  font-size: 11px;
  padding: 2px 6px;
  border-radius: 4px;
  font-weight: 600;
}

.tag.brand {
  background: var(--ink-100);
  color: var(--ink-500);
  font-weight: 500;
}

.tag.warn {
  background: var(--orange-100);
  color: var(--amber-700);
}

.tag.teal {
  background: var(--teal-50);
  color: var(--teal-600);
}

.tag.rose {
  background: var(--rose-50);
  color: var(--rose-500);
}

.tag.muted {
  background: var(--ink-100);
  color: var(--ink-500);
}

.note {
  margin: 0;
  font-size: 12px;
  color: var(--ink-500);
  line-height: 1.5;
  word-break: break-word;
}

.task-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
  font-size: 11px;
  color: var(--ink-500);
}

.task-meta .pri {
  font-weight: 600;
  padding: 2px 6px;
  border-radius: 4px;
  background: var(--ink-100);
  color: var(--ink-600);
}

.task-meta .pri.high {
  background: var(--rose-50);
  color: var(--rose-500);
}

.task-meta .pri.medium {
  background: var(--auto-f5f5f4);
  color: var(--auto-78716c);
}

.task-meta .pri.low {
  background: var(--ink-100);
  color: var(--ink-500);
}

.task-meta .overdue {
  font-weight: 600;
  color: var(--rose-500);
}

.card-foot {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
}

.card-foot.only-more {
  position: absolute;
  right: 6px;
  bottom: 6px;
  margin-top: 0;
}

.team-group-body .card-reason,
.team-group-body .card-meta:last-child {
  padding-right: 22px;
}

.team-group-body .card-line:only-child {
  min-height: 30px;
  padding-right: 26px;
}

.team-group-body .card-line:only-child .name {
  padding-top: 5px;
}

.team-group-body .card-line:only-child .risk {
  margin-top: 5px;
}

.team-group-body .person-card:has(.card-line:only-child) .card-foot.only-more {
  top: 14px;
  bottom: auto;
}

.card-foot .progress {
  flex: 1;
  min-width: 0;
  margin-top: 0;
}

.card-more {
  flex: 0 0 auto;
  width: 24px;
  height: 24px;
  margin: 0;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--ink-400);
  font-size: 16px;
  font-weight: 700;
  letter-spacing: 0.5px;
  line-height: 1;
  cursor: pointer;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.12s ease, background 0.12s ease, color 0.12s ease;
}

.person-card:hover .card-more,
.person-card.active .card-more,
.card-more[aria-expanded='true'],
.card-more:focus-visible {
  opacity: 1;
  pointer-events: auto;
}

.card-more:hover {
  background: var(--ink-100, var(--ink-200));
  color: var(--ink-700);
}

.progress {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
  font-size: 11px;
  color: var(--ink-500);
}

.progress .bar {
  flex: 1;
  height: 4px;
  background: var(--ink-100);
  border-radius: 2px;
  overflow: hidden;
}

.progress .fill {
  height: 100%;
  border-radius: 2px;
  background: linear-gradient(90deg, var(--brand-500), var(--teal-500));
}

.progress .pct {
  font-weight: 600;
  color: var(--ink-800);
  min-width: 32px;
  text-align: right;
}

.view-all {
  border: 0;
  border-top: 1px solid #eef1f5;
  background: var(--white);
  padding: 12px 16px;
  text-align: left;
  color: var(--brand-500);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  flex-shrink: 0;
}

.view-all:hover {
  background: #f6f8fb;
}

.chat-head {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 0;
  padding-top: 8px;
  padding-bottom: 8px;
  border-bottom: 0 solid var(--ink-100);
  flex-shrink: 0;
  box-sizing: border-box;
}

.chat-head > .chat-read-rail {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.chat-head-main {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  width: 100%;
}

.service-flow {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  width: 100%;
  min-width: 0;
  padding: 6px 8px;
  border-radius: 8px;
  background: var(--ink-50);
  border: 1px solid var(--ink-100);
  font-size: 12px;
  line-height: 1.2;
  box-sizing: border-box;
}

.sf-track {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 0;
  flex: 1 1 auto;
  min-width: 0;
}

.sf-step {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
  padding: 2px 6px;
  border-radius: 999px;
  border: none;
  background: transparent;
  color: var(--ink-400, var(--gray-400));
  font: inherit;
  font-style: normal;
  cursor: pointer;
}

.sf-step:hover {
  filter: brightness(0.96);
}

.sf-mark {
  display: inline-grid;
  place-items: center;
  width: 12px;
  height: 12px;
  flex-shrink: 0;
}

.sf-mark svg {
  width: 12px;
  height: 12px;
}

.sf-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.55;
}

.sf-label {
  font-style: normal;
  font-weight: 500;
}

.sf-step.done {
  color: var(--ink-600, var(--ink-650));
}

.sf-step.done .sf-mark {
  color: var(--green-600);
}

.sf-step.broken {
  color: var(--rose-700);
  background: var(--rose-150);
  box-shadow: none;
}

.sf-step.broken .sf-mark {
  color: var(--rose-600);
}

.sf-step.broken .sf-label {
  font-weight: 700;
}

.sf-step.current {
  color: var(--brand-800);
  background: var(--blue-100);
  box-shadow: none;
}

.sf-step.current .sf-label {
  font-weight: 700;
}

.sf-step.current .sf-dot {
  background: var(--blue-600);
  opacity: 1;
  box-shadow: 0 0 0 2px var(--brand-a18);
}

.sf-step.todo {
  color: var(--ink-300, var(--gray-300));
}

.sf-sep {
  width: 10px;
  height: 1px;
  margin: 0 0px;
  background: var(--ink-200, var(--gray-200));
  flex-shrink: 0;
  align-self: center;
}

.sf-sep.broken {
  background: var(--rose-300);
}

.sf-sep.done,
.sf-sep.current {
  background: var(--ink-300, var(--gray-300));
}

.sf-assign {
  flex-shrink: 0;
  margin-left: auto;
  border: 1px solid var(--amber-500);
  background: var(--amber-100);
  color: var(--amber-600);
  border-radius: 999px;
  padding: 2px 8px;
  font-size: 11px;
  cursor: pointer;
  white-space: nowrap;
}

.sf-assign:hover {
  background: var(--amber-150);
}

.chat-head-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-shrink: 0;
  margin-left: auto;
}

/* 中间对话工作台：白板铺满剩余空间；内部阅读区限宽居中 */
.chat-stage {
  flex: 1;
  min-height: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  background: transparent;
}

.chat-stage-inner {
  --chat-inline: 22px;
  --chat-read-max: 900px;
  flex: 1 1 auto;
  min-height: 0;
  width: 100%;
  max-width: none;
  margin: 0;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
  background: var(--admin-card, var(--white));
  border: 1px solid var(--ink-200);
  border-radius: 14px;
  box-shadow: none;
  overflow: hidden;
}

/* 顶栏 / 消息 / 输入：统一阅读轨，左侧垂直对齐 */
.chat-read-rail {
  width: 100%;
  max-width: var(--chat-read-max);
  margin: 0 auto;
  box-sizing: border-box;
}

.chat-head,
.chat-body,
.composer,
.session-banner {
  padding-left: var(--chat-inline);
  padding-right: var(--chat-inline);
}

.session-banner {
  margin: 0;
  padding-top: 8px;
  padding-bottom: 8px;
  border-radius: 0;
  background: var(--brand-50, var(--blue-50));
  color: var(--ink-700);
  font-size: 12px;
  flex-shrink: 0;
  box-sizing: border-box;
}

.session-banner-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.session-resume {
  border: 0;
  border-radius: 6px;
  padding: 4px 10px;
  background: var(--brand-500, var(--blue-500));
  color: var(--white);
  font-size: 12px;
  cursor: pointer;
  white-space: nowrap;
}

.session-resume:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.history-panel {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-height: 200px;
}

.history-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 4px;
}

.history-hint {
  margin: 0;
  font-size: 12px;
  color: var(--ink-500);
}

.history-new {
  border: 0;
  border-radius: 6px;
  padding: 4px 10px;
  background: var(--ink-800);
  color: var(--white);
  font-size: 12px;
  cursor: pointer;
}

.history-new:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.history-item {
  width: 100%;
  text-align: left;
  border: 1px solid var(--ink-100);
  border-radius: 10px;
  background: var(--white);
  padding: 10px 12px;
  cursor: pointer;
  transition: var(--admin-transition);
}

.history-item:hover:not(:disabled) {
  border-color: var(--brand-300, var(--blue-300));
  background: var(--brand-50, var(--blue-50));
}

.history-item.active {
  border-color: var(--brand-500, var(--blue-500));
  box-shadow: none;
}

.history-item:disabled {
  opacity: 0.65;
  cursor: wait;
}

.history-item-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.history-item-top strong {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-800);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.history-status {
  flex-shrink: 0;
  font-size: 11px;
  padding: 2px 6px;
  border-radius: 999px;
  border: 1px solid transparent;
}

.history-status.on {
  color: var(--success-600);
  background: var(--success-50);
  border-color: var(--green-200);
}

.history-status.off {
  color: var(--ink-500);
  background: var(--ink-50);
  border-color: var(--ink-100);
}

.history-preview {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--ink-500);
  line-height: 1.4;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.history-meta {
  margin-top: 8px;
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--ink-400);
}

.ai-avatar {
  position: relative;
  width: 32px;
  height: 32px;
  border-radius: 8px;
  background: var(--white);
  display: grid;
  place-items: center;
  flex-shrink: 0;
  overflow: hidden;
  box-shadow: 0 0 0 1px var(--ink-100);
}

.ai-avatar .ai-logo {
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center;
  display: block;
  background: var(--white);
}

.ai-info {
  flex: 1;
  min-width: 0;
}

.ai-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-800);
  line-height: 1.2;
}

.ctx {
  margin-top: 1px;
  font-size: 12px;
  color: var(--ink-500);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.icon-btn.quiet {
  opacity: 0.55;
}

.icon-btn.quiet:hover {
  opacity: 1;
}

.briefing {
  flex-shrink: 0;
  margin: 0 0 4px;
  padding: 24px;
  background: linear-gradient(
    135deg,
    color-mix(in srgb, var(--violet-50, #f5f3ff) 88%, var(--ink-50, #f8fafc)) 0%,
    color-mix(in srgb, var(--ink-50, #f8fafc) 70%, #eef2f7) 100%
  );
  border: 1px solid color-mix(in srgb, var(--violet-500, #8b5cf6) 14%, var(--ink-100, #e2e8f0));
  border-radius: 14px;
  box-shadow: 0 1px 2px color-mix(in srgb, var(--ink-900) 3%, transparent);
}

.briefing.collapsed {
  padding: 12px 16px;
}

.briefing-toggle {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  border: 0;
  background: transparent;
  padding: 0;
  cursor: pointer;
  text-align: left;
}

.briefing-label {
  font-size: 11px;
  font-weight: 600;
  color: var(--violet-500);
  text-transform: uppercase;
  letter-spacing: 0.8px;
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}

.briefing-label svg {
  width: 12px;
  height: 12px;
  flex-shrink: 0;
}

.briefing-label em {
  font-style: normal;
  font-weight: 500;
  text-transform: none;
  letter-spacing: 0;
  color: var(--ink-400);
}

.briefing-toggle-hint {
  flex-shrink: 0;
  font-size: 11px;
  font-weight: 500;
  color: var(--ink-500);
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--auto-rgba-25525525508);
  border: 1px solid var(--ink-100);
}

.briefing-preview {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--ink-500);
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.briefing-preview.roomy {
  -webkit-line-clamp: 2;
}

.briefing-loading {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  margin-top: 8px;
  padding: 2px 0;
}

.briefing-loading-hint {
  margin: 0;
  font-size: 12px;
  color: var(--ink-500);
}

.briefing-text {
  margin-top: 14px;
  font-size: 13px;
  color: var(--ink-700);
  line-height: 1.65;
}

.briefing-text.md-body :deep(.briefing-para) {
  margin: 0 0 8px;
  padding: 0;
  line-height: 1.65;
  color: var(--ink-700);
}

.briefing-text.md-body :deep(.briefing-para:last-child) {
  margin-bottom: 0;
}

.briefing-text.md-body :deep(.briefing-em) {
  font-weight: 600;
  color: var(--brand-600, var(--blue-600));
}

.briefing .briefing-actions {
  margin-top: 16px;
  padding-top: 16px;
  border-top: 1px solid color-mix(in srgb, var(--ink-200, #e2e8f0) 60%, transparent);
  gap: 10px;
  align-items: center;
}

.briefing .briefing-actions .action-chip {
  max-width: none;
  border-radius: 10px;
  padding: 8px 14px;
  font-size: 13px;
  font-weight: 600;
}

.briefing .briefing-actions .action-chip.primary {
  background: linear-gradient(135deg, var(--blue-600, #2563eb) 0%, var(--brand-600, #1d4ed8) 100%);
  border-color: transparent;
  color: var(--white);
  box-shadow:
    0 1px 2px color-mix(in srgb, var(--blue-900, #1e3a8a) 18%, transparent),
    0 4px 12px -2px color-mix(in srgb, var(--blue-600, #2563eb) 35%, transparent);
}

.briefing .briefing-actions .action-chip.primary:hover:not(:disabled) {
  background: linear-gradient(135deg, var(--blue-700, #1d4ed8) 0%, var(--brand-700, #1e40af) 100%);
  color: var(--white);
  border-color: transparent;
}

.briefing .briefing-actions .action-chip.ghost {
  background: transparent;
  border: 1px solid var(--ink-200, #e2e8f0);
  color: var(--ink-700, #334155);
  font-weight: 500;
  box-shadow: none;
}

.briefing .briefing-actions .action-chip.ghost:hover:not(:disabled) {
  border-color: var(--ink-300, #cbd5e1);
  background: color-mix(in srgb, var(--ink-100, #f1f5f9) 70%, transparent);
  color: var(--ink-800, #1e293b);
}

.briefing .briefing-actions .action-chip.more {
  margin-left: auto;
  border: 0;
  background: transparent;
  color: var(--ink-500, #64748b);
  font-weight: 500;
  font-size: 12px;
  padding: 6px 4px;
  box-shadow: none;
  max-width: none;
}

.briefing .briefing-actions .action-chip.more:hover {
  color: var(--brand-600, var(--blue-600));
  background: transparent;
  border: 0;
  text-decoration: underline;
  text-underline-offset: 2px;
}

.chat-body {
  flex: 1;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding-top: 16px;
  padding-bottom: 14px;
  display: flex;
  flex-direction: column;
  background: linear-gradient(180deg, var(--ink-25) 0%, var(--white) 100%);
  box-sizing: border-box;
}

.chat-body > .chat-read-rail {
  display: flex;
  flex-direction: column;
  gap: 14px;
  flex: 1 0 auto;
  min-height: 0;
  width: 100%;
}

/* 零对话空态：欢迎语 + 常见问题垂直居中，避免全挤在上方 */
.chat-body.is-empty-idle {
  justify-content: center;
}

.chat-body.is-empty-idle > .chat-read-rail {
  flex: 0 1 auto;
  margin-top: auto;
  margin-bottom: auto;
  padding-top: 12px;
  padding-bottom: 12px;
}

.chat-body::-webkit-scrollbar {
  width: 6px;
}

.chat-body::-webkit-scrollbar-thumb {
  background: var(--ink-200);
  border-radius: 4px;
}

.chat-end {
  width: 100%;
  height: 1px;
  flex-shrink: 0;
}

.msg-row {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  max-width: 92%;
  animation: fadeIn 0.3s ease;
}

@keyframes fadeIn {
  from {
    opacity: 0;
    transform: translateY(4px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.msg-row.assistant {
  align-self: flex-start;
  max-width: min(720px, 94%);
}

.msg-row.assistant.has-extract {
  max-width: 100%;
}

.msg-row.assistant.has-extract .bubble {
  width: 100%;
}

.msg-row.user {
  align-self: flex-end;
  flex-direction: row-reverse;
  max-width: min(420px, 86%);
}

.msg-row.user .bubble {
  max-width: 100%;
}

.msg-row.system {
  align-self: center;
  max-width: 92%;
}

.msg-avatar {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}

.msg-avatar.ai {
  background: var(--white);
  overflow: hidden;
  box-shadow: 0 0 0 1px var(--ink-100);
}

.msg-avatar .ai-logo {
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center;
  display: block;
  background: var(--white);
}

.bubble {
  min-width: 0;
  max-width: 100%;
  padding: 10px 14px;
  border-radius: 12px;
  font-size: 14px;
  line-height: 1.35;
}

.bubble.assistant {
  background: var(--ink-100);
  color: var(--ink-800);
  border-bottom-left-radius: 4px;
}

.bubble.user {
  background: var(--brand-500);
  color: var(--white);
  border-bottom-right-radius: 4px;
}

.bubble.user .md-body {
  color: var(--white);
  white-space: normal;
  word-break: break-word;
  line-height: 1.45;
}

.bubble.system {
  background: transparent;
  color: var(--ink-400);
  font-size: 12px;
  text-align: center;
  padding: 0;
}

.bubble-head {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--brand-600);
}

.bubble-head em {
  font-style: normal;
  font-weight: 400;
  color: var(--ink-400);
  font-size: 11px;
}

.bubble-text {
  word-break: break-word;
}

.bubble-tip {
  margin: 10px 0 0;
  padding: 0;
  font-size: 11px;
  line-height: 1.55;
  font-weight: 400;
  color: var(--gray-999);
}

.bubble-text.stream-live::after {
  content: '▍';
  display: inline-block;
  margin-left: 2px;
  animation: stream-caret 0.9s steps(1) infinite;
  color: var(--brand-500, var(--teal-700));
}

@keyframes stream-caret {
  0%,
  49% {
    opacity: 1;
  }
  50%,
  100% {
    opacity: 0;
  }
}

.msg-image {
  display: block;
  margin: 0 0 8px;
  border: 1px solid var(--auto-rgba-255255255018);
  border-radius: 10px;
  overflow: hidden;
  max-width: 220px;
  padding: 0;
  background: var(--ink-900);
  cursor: zoom-in;
}

.msg-row.user .msg-image {
  border-color: var(--auto-rgba-25525525502);
}

.msg-image img {
  display: block;
  width: 100%;
  max-height: 180px;
  object-fit: contain;
}

.ocr-card {
  margin-top: 10px;
  padding: 12px;
  border: 1px solid var(--ink-200);
  border-radius: 10px;
  background: var(--white);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.ocr-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.ocr-card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.ocr-card-head strong {
  font-size: 13px;
  color: var(--ink-900);
}

.ocr-kind {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--ink-100);
  color: var(--ink-600);
  flex-shrink: 0;
}

.ocr-view-link {
  border: 0;
  background: transparent;
  padding: 0;
  margin: 0;
  font: inherit;
  font-size: 12px;
  color: var(--brand-500);
  cursor: pointer;
  flex-shrink: 0;
}

.ocr-view-link:hover {
  text-decoration: underline;
}

.ocr-origin {
  display: block;
  width: 100%;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid var(--ink-200);
  background: var(--ink-50);
  padding: 0;
  margin: 0;
  line-height: 0;
  cursor: zoom-in;
  text-align: left;
}

.ocr-origin:hover {
  border-color: var(--brand-300, var(--blue-300));
}

.ocr-origin img {
  display: block;
  width: 100%;
  max-height: 200px;
  object-fit: contain;
  background: var(--ink-50);
}

.ocr-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  font-size: 12px;
  color: var(--ink-500);
}

.ocr-meta-field {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  min-width: 0;
}

.ocr-meta-label {
  flex-shrink: 0;
  color: var(--ink-500);
}

.ocr-dt {
  width: 168px;
}

.ocr-dt :deep(.el-input__wrapper) {
  padding-left: 8px;
  padding-right: 8px;
}

.ocr-table-wrap {
  overflow-x: auto;
  border: 1px solid var(--ink-100);
  border-radius: 8px;
}

.ocr-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}

.ocr-table th,
.ocr-table td {
  padding: 8px 8px;
  border-bottom: 0 solid var(--ink-100);
  text-align: left;
  vertical-align: top;
  white-space: nowrap;
}

.ocr-table th {
  background: var(--ink-50);
  color: var(--ink-600);
  font-weight: 600;
}

.ocr-table tbody tr:last-child td {
  border-bottom: 0;
}

.ocr-table td.hi {
  color: var(--rose-600);
  font-weight: 600;
}

.ocr-table td.lo {
  color: var(--blue-600);
  font-weight: 600;
}

.ocr-input,
.ocr-textarea {
  width: 100%;
  min-width: 72px;
  border: 1px solid var(--ink-200);
  border-radius: 6px;
  padding: 4px 6px;
  font-size: 12px;
  color: var(--ink-800);
  background: var(--white);
  box-sizing: border-box;
}

.ocr-input-sm {
  width: 52px;
  min-width: 48px;
  max-width: 56px;
  flex: 0 0 auto;
}

.ocr-table-med {
  table-layout: fixed;
}

.ocr-table-med th:nth-child(1),
.ocr-table-med td:nth-child(1) {
  width: 30%;
}

.ocr-table-med th:nth-child(2),
.ocr-table-med td:nth-child(2) {
  width: 28%;
}

.ocr-table-med th:nth-child(3),
.ocr-table-med td:nth-child(3) {
  width: 22%;
}

.ocr-table-med th:nth-child(4),
.ocr-table-med td:nth-child(4) {
  width: 20%;
}

.ocr-table-med td {
  overflow: hidden;
}

.ocr-dose-edit {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}

.ocr-unit-select {
  flex: 0 0 68px;
  width: 68px !important;
}

.ocr-freq-select,
.ocr-usage-select {
  width: 100%;
}

.ocr-unit-select :deep(.el-select__wrapper),
.ocr-freq-select :deep(.el-select__wrapper),
.ocr-usage-select :deep(.el-select__wrapper) {
  min-height: 28px;
  font-size: 12px;
}

.ocr-textarea {
  min-width: 160px;
  resize: vertical;
  white-space: pre-wrap;
}

.ocr-warn {
  margin: 0;
  font-size: 12px;
  color: var(--amber-600);
  line-height: 1.45;
}

.ocr-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 2px;
}

.ocr-status.ok {
  margin: 0;
  font-size: 12px;
  color: var(--green-600);
  font-weight: 600;
}

.bubble.assistant .md-body,
.briefing-text.md-body {
  white-space: normal;
  word-break: break-word;
  font-size: 12px;
  line-height: 1.65;
  color: var(--ink-700);
}

.bubble.system .md-body {
  white-space: normal;
  word-break: break-word;
}

.bubble.assistant .md-body :deep(.reply-sec),
.briefing-text.md-body :deep(.reply-sec) {
  margin: 0;
  padding: 0 0 0 16px;
  border-left: 2px solid color-mix(in srgb, var(--brand-500, var(--teal-700)) 42%, var(--ink-200));
}

.bubble.assistant .md-body :deep(ol),
.bubble.assistant .md-body :deep(ul),
.briefing-text.md-body :deep(ol),
.briefing-text.md-body :deep(ul) {
  margin: 4px 0 8px;
  padding-left: 20px;
}

.bubble.assistant .md-body :deep(li),
.briefing-text.md-body :deep(li) {
  margin-bottom: 6px;
  line-height: 1.55;
}

.bubble.assistant .md-body :deep(li:last-child),
.briefing-text.md-body :deep(li:last-child) {
  margin-bottom: 0;
}

.bubble.assistant .md-body :deep(.reply-sec + .reply-sec),
.briefing-text.md-body :deep(.reply-sec + .reply-sec) {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 0 solid color-mix(in srgb, var(--ink-200) 88%, transparent);
  border-left-color: color-mix(in srgb, var(--brand-500, var(--teal-700)) 28%, var(--ink-200));
}

.bubble.assistant .md-body :deep(.section-title),
.briefing-text.md-body :deep(.section-title) {
  display: flex;
  align-items: baseline;
  gap: 2px;
  margin: 0 0 6px;
  line-height: 1.35;
  color: var(--ink-900);
}

.bubble.assistant .md-body :deep(.sec-idx),
.briefing-text.md-body :deep(.sec-idx) {
  flex-shrink: 0;
  font-size: 13px;
  font-weight: 700;
  color: var(--brand-600, var(--teal-600));
  letter-spacing: 0.02em;
}

.bubble.assistant .md-body :deep(.sec-name),
.briefing-text.md-body :deep(.sec-name) {
  font-size: 14px;
  font-weight: 700;
  letter-spacing: 0.01em;
}

.bubble.assistant .md-body :deep(.reply-line),
.briefing-text.md-body :deep(.reply-line) {
  margin: 0;
  padding: 2px 0;
  line-height: 1.55;
  color: var(--ink-600);
}

.bubble.assistant .md-body :deep(.reply-line.is-item),
.briefing-text.md-body :deep(.reply-line.is-item) {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 1px 0 1px 2px;
  margin-bottom: 2px;
}

.bubble.assistant .md-body :deep(.reply-line.is-item:last-child),
.briefing-text.md-body :deep(.reply-line.is-item:last-child) {
  margin-bottom: 0;
}

.bubble.assistant .md-body :deep(.item-idx),
.briefing-text.md-body :deep(.item-idx) {
  flex-shrink: 0;
  min-width: 1.35em;
  margin-top: 0.05em;
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  color: var(--brand-500, var(--teal-700));
  line-height: 1.55;
}

.bubble.assistant .md-body :deep(.item-body),
.briefing-text.md-body :deep(.item-body) {
  flex: 1;
  min-width: 0;
}

.bubble.assistant .md-body :deep(.field-label),
.briefing-text.md-body :deep(.field-label) {
  font-weight: 700;
  color: var(--ink-900);
}

.bubble.assistant .bubble-actions {
  margin-top: 20px;
  padding-top: 0;
  border-top: 0;
}

.report-status {
  font-size: 12px;
  color: var(--ink-600);
  margin-bottom: 8px;
}

.report-card {
  border: 1px solid var(--ink-200);
  border-radius: 12px;
  background: var(--white);
  overflow: hidden;
  display: flex;
  flex-direction: column;
  gap: 0;
}

.report-card-head {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  background: linear-gradient(180deg, var(--ink-50), var(--white));
  border-bottom: 0 solid var(--ink-100);
}

.report-card-head strong {
  font-size: 13px;
  color: var(--ink-900);
  line-height: 1.35;
}

.report-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.report-chip {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 6px;
  border-radius: 999px;
  background: var(--ink-100);
  color: var(--ink-600);
}

.report-chip.ai {
  background: color-mix(in srgb, var(--brand-500, var(--teal-700)) 14%, var(--white));
  color: var(--brand-700, var(--teal-600));
}

.report-chip.tpl {
  background: var(--orange-50);
  color: var(--amber-700);
}

.report-sec {
  padding: 10px 12px;
  border-top: 0 solid var(--ink-100);
}

.report-sec:first-of-type,
.report-card-head + .report-sec {
  border-top: none;
}

.report-sec h4 {
  margin: 0 0 6px;
  font-size: 12px;
  font-weight: 700;
  color: var(--brand-700, var(--teal-600));
}

.report-sec p {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: var(--ink-800);
  white-space: pre-wrap;
}

.report-sec.focus {
  background: color-mix(in srgb, var(--brand-500, var(--teal-700)) 6%, var(--white));
}

.report-sec ol {
  margin: 0;
  padding-left: 1.2em;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.report-sec li {
  font-size: 12px;
  line-height: 1.45;
  color: var(--ink-800);
}

.report-note {
  margin: 0;
  padding: 8px 12px 10px;
  font-size: 12px;
  color: var(--ink-500);
  border-top: 0 solid var(--ink-100);
}

.md-body :deep(.field-label) {
  font-weight: 700;
  color: var(--ink-900);
}

.bubble-actions {
  margin-top: 20px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.action-chip {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 32px;
  padding: 0 16px;
  border-radius: 9999px;
  border: 1px solid transparent;
  font-size: 13px;
  font-weight: 500;
  line-height: 1;
  cursor: pointer;
  transition: var(--admin-transition);
  max-width: 100%;
  text-align: center;
  box-sizing: border-box;
  white-space: nowrap;
}

.action-chip-text {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
  max-width: 18em;
}

/* Primary：实心品牌蓝 */
.action-chip.primary {
  background: #3b82f6;
  border-color: #3b82f6;
  color: #fff;
}

.action-chip.primary:hover:not(:disabled) {
  background: #2563eb;
  border-color: #2563eb;
  color: #fff;
}

/* Secondary：白底浅灰边 */
.action-chip.secondary,
.action-chip.ghost {
  background: #fff;
  border-color: #e5e7eb;
  color: #374151;
}

.action-chip.secondary:hover:not(:disabled),
.action-chip.ghost:hover:not(:disabled) {
  background: #f9fafb;
  border-color: #d1d5db;
  color: #1f2937;
}

/* Outline：浅蓝底 + 蓝字蓝边 */
.action-chip.outline,
.action-chip.do:not(.primary) {
  background: #eaf2ff;
  border-color: #3b82f6;
  color: #2563eb;
}

.action-chip.outline:hover:not(:disabled),
.action-chip.do:not(.primary):hover:not(:disabled) {
  background: #dbeafe;
  border-color: #2563eb;
  color: #1d4ed8;
}

.action-chip.more {
  border-style: dashed;
  background: #fff;
  border-color: #e5e7eb;
  color: #6b7280;
  max-width: none;
}

.action-chip.more:hover:not(:disabled) {
  color: #2563eb;
  border-color: #93c5fd;
  background: #eff6ff;
}

.action-chip:disabled {
  opacity: 0.65;
  cursor: not-allowed;
}

.action-chip-tip-wrap {
  display: inline-flex;
  max-width: 100%;
}
.action-chip.locked,
.action-chip.locked:hover,
.action-chip.locked:disabled,
.action-chip.locked:disabled:hover {
  opacity: 0.55;
  cursor: not-allowed;
  color: var(--ink-400, var(--gray-400));
  background: var(--gray-100);
  border-color: var(--ink-200, var(--gray-200));
  box-shadow: none;
  filter: grayscale(0.35);
  transform: none;
}

.action-chip.done,
.action-chip.done:hover {
  background: var(--success-50);
  color: var(--success-600);
  border-color: var(--green-200);
  cursor: default;
  font-weight: 500;
  box-shadow: none;
  transform: none;
}

.typing {
  display: inline-flex;
  gap: 4px;
  padding: 4px 0;
}

.typing span {
  width: 6px;
  height: 6px;
  background: var(--ink-400);
  border-radius: 50%;
  animation: typing-pulse 1.2s ease-in-out infinite;
}

.typing span:nth-child(2) {
  animation-delay: 0.15s;
}

.typing span:nth-child(3) {
  animation-delay: 0.3s;
}

@keyframes typing-pulse {
  0%,
  100% {
    opacity: 0.35;
  }
  50% {
    opacity: 1;
  }
}

@media (prefers-reduced-motion: reduce) {
  .typing span {
    animation: none;
    opacity: 0.7;
  }
}

.composer {
  flex-shrink: 0;
  border-top: 0 solid var(--ink-100);
  background: var(--white);
  padding-top: 12px;
  padding-bottom: 14px;
  box-sizing: border-box;
}

.composer > .chat-read-rail {
  width: 100%;
}

.quick-rail {
  position: relative;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  margin-bottom: 10px;
  margin-top: -2px;
  min-height: 28px;
}

.quick-more {
  margin-top: 8px;
  width: 100%;
}

.quick-chip {
  border: 1px solid transparent;
  background: transparent;
  color: var(--ink-600, #475569);
  border-radius: 999px;
  padding: 6px 10px;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: var(--admin-transition);
  white-space: nowrap;
  box-shadow: none;
}

.quick-chip.primary {
  border-color: transparent;
  background: transparent;
  color: var(--ink-700, #334155);
  font-weight: 600;
}

.quick-chip.pulse {
  animation: archive-chip-pulse 1.4s ease-in-out 2;
}

@keyframes archive-chip-pulse {
  0%,
  100% {
    background: transparent;
  }
  50% {
    background: var(--ink-100, #f1f5f9);
  }
}

.quick-chip:hover:not(:disabled) {
  border-color: transparent;
  background: var(--ink-100, #f1f5f9);
  color: var(--ink-800, #1e293b);
}

.quick-chip.primary:hover:not(:disabled) {
  background: var(--ink-100, #f1f5f9);
  color: var(--brand-700, var(--blue-700));
}

.quick-chip.later {
  color: var(--ink-400);
  background: transparent;
  border-color: transparent;
  font-weight: 500;
}

.quick-chip.later:hover:not(:disabled) {
  color: var(--ink-500);
  background: var(--ink-50, #f8fafc);
  border-color: transparent;
}

.quick-chip:disabled,
.quick-chip.locked {
  opacity: 0.45;
  cursor: not-allowed;
  color: var(--ink-400, var(--gray-400));
  background: transparent;
  border-color: transparent;
  box-shadow: none;
  filter: grayscale(0.35);
}

.quick-chip.locked:hover,
.quick-chip.primary.locked:hover,
.quick-chip.later.locked:hover {
  border-color: transparent;
  background: transparent;
  color: var(--ink-400, var(--gray-400));
}

.composer-box {
  background: var(--ink-50);
  border: 1px solid var(--ink-200);
  border-radius: var(--admin-radius, 12px);
  padding: 10px 12px;
  transition: var(--admin-transition);
}

.composer-box:focus-within {
  background: var(--white);
  border-color: var(--brand-500);
  box-shadow: 0 0 0 3px var(--auto-rgba-4412624801);
}

.composer-box :deep(.el-textarea__inner) {
  box-shadow: none !important;
  border: 0 !important;
  background: transparent !important;
  padding: 0 !important;
  font-size: 14px;
  line-height: 1.55;
  color: var(--ink-800);
}

.composer-box :deep(.el-textarea__inner::placeholder) {
  color: var(--ink-300, #cbd5e1);
  opacity: 1;
}

.composer-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 8px;
}

.voice-btn {
  height: 28px;
  padding: 0 10px;
  border: 1px solid var(--ink-200);
  border-radius: 8px;
  background: var(--white);
  color: var(--ink-600, #475569);
  font-size: 12px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  cursor: pointer;
}

.voice-btn svg {
  width: 13px;
  height: 13px;
}

.voice-btn:hover:not(:disabled) {
  border-color: var(--brand-500);
  color: var(--brand-600, var(--brand-800));
}

.voice-btn.recording {
  border-color: #dc2626;
  color: #dc2626;
  background: #fef2f2;
}

.voice-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.voice-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #dc2626;
}

.composer-send {
  display: flex;
  align-items: center;
  gap: 8px;
}

.composer-send .hint {
  font-size: 11px;
  color: var(--ink-400);
}

.send-btn {
  height: 28px;
  padding: 0 12px;
  background: var(--ink-100, #f1f5f9);
  color: var(--ink-300, #cbd5e1);
  border: 0;
  border-radius: 8px;
  font-size: 12px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  cursor: not-allowed;
  transition: var(--admin-transition);
}

.send-btn.ready {
  background: var(--brand-500);
  color: var(--white);
  cursor: pointer;
}

.send-btn.ready:hover:not(:disabled) {
  background: var(--brand-600);
}

.send-btn:disabled {
  background: var(--ink-100, #f1f5f9) !important;
  color: var(--ink-300, #cbd5e1) !important;
  opacity: 1;
  cursor: not-allowed;
}

.send-btn.ghost:disabled {
  background: var(--gray-100);
  color: var(--gray-400);
  border-color: var(--gray-200);
}

.send-btn.ghost {
  background: var(--white);
  color: var(--brand-600, var(--brand-800));
  border: 1px solid var(--brand-200);
}

.send-btn.ghost:hover:not(:disabled) {
  background: var(--brand-50, var(--blue-50));
}

.send-btn svg {
  width: 12px;
  height: 12px;
}

.disclaimer {
  margin: 8px 0 0;
  font-size: 11px;
  color: var(--ink-400);
  line-height: 1.45;
}

.report-file-input {
  display: none;
}

.focus-body {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  scrollbar-width: thin;
}

.col.right .col-head.is-focus {
  align-items: center;
  padding: 12px 10px 6px 16px;
}

.col.right .col-head.is-focus h3 {
  font-size: 13px;
  font-weight: 500;
  color: var(--ink-500);
}

.col.right .col-head.is-focus .icon-btn svg {
  width: 17px;
  height: 17px;
}

.focus-panel {
  padding: 0 16px 16px;
}

.focus-panel > * {
  flex-shrink: 0;
}

.focus-top {
  display: flex;
  align-items: center;
  gap: 10px;
}

.focus-identity {
  flex: 1;
  min-width: 0;
}

.focus-avatar {
  width: 38px;
  height: 38px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: #eaf1fd;
  color: #3b6fd4;
  font-weight: 600;
  font-size: 15px;
  flex-shrink: 0;
}

.focus-name-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.focus-name {
  font-size: 16px;
  font-weight: 700;
  line-height: 22px;
  color: var(--ink-900);
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.focus-name-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.live {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--ink-300);
  flex-shrink: 0;
}

.live.on {
  background: var(--success-500);
}

.focus-meta {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.45;
  color: var(--ink-500);
}

.focus-name-actions {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
}

.focus-contact-link,
.fact-toggle,
.list-expand {
  flex-shrink: 0;
  border: 0;
  background: transparent;
  padding: 0;
  margin: 0;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-600, var(--blue-600));
  cursor: pointer;
}

.focus-contact-link:hover,
.fact-toggle:hover:not(:disabled),
.list-expand:hover {
  color: var(--brand-800);
  text-decoration: underline;
}

.eval-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 8px 0 0 48px;
}

.eval-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 7px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 500;
  line-height: 16px;
  color: var(--ink-600);
  background: #f1f4f8;
}

.eval-tag.danger {
  color: #c23a3f;
  background: #fdeeee;
}

.focus-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  margin-top: 14px;
  padding: 12px 0;
  border-top: 1px solid #eef1f5;
  border-bottom: 1px solid #eef1f5;
}

.metric {
  min-width: 0;
  padding: 0 10px;
  display: flex;
  flex-direction: column;
}

.metric:first-child {
  padding-left: 4px;
}

.metric:last-child {
  padding-right: 4px;
}

.metric + .metric {
  border-left: 1px solid #eef1f5;
}

.metric-label {
  font-size: 12px;
  color: var(--ink-500);
  margin-bottom: 4px;
  white-space: nowrap;
}

.metric-val {
  font-size: 16px;
  font-weight: 700;
  color: var(--ink-900);
  line-height: 22px;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.metric-bar {
  margin-top: 6px;
  height: 3px;
  border-radius: 999px;
  background: #eef1f5;
  overflow: hidden;
}

.metric-bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--brand-500, var(--blue-500));
  transition: width 0.2s ease;
}

.metric.good .metric-val {
  color: #15924a;
}

.metric.good .metric-bar i {
  background: #22b35e;
}

.metric.fair .metric-val,
.metric.poor .metric-val {
  color: #d9730d;
}

.metric.fair .metric-bar i,
.metric.poor .metric-bar i {
  background: #f08c2e;
}

.metric-val.empty {
  color: var(--ink-400);
}

.metric.pending .metric-val {
  color: var(--ink-500);
  font-size: 14px;
  font-weight: 600;
}

.focus-facts {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 6px 14px;
  margin: 0;
  font-size: 12px;
  line-height: 18px;
}

.focus-facts dt {
  color: var(--ink-500);
  white-space: nowrap;
}

.focus-facts dd {
  margin: 0;
  min-width: 0;
  color: var(--ink-800);
  font-weight: 400;
}

.focus-facts dd.bad {
  color: #d93a3f;
  font-weight: 600;
}

.focus-facts dd small {
  margin-left: 6px;
  font-size: 11px;
  font-weight: 400;
  color: var(--ink-400);
}

.fact-allergy {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}

.fact-allergy-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.fact-allergy.expanded .fact-allergy-text {
  white-space: normal;
  overflow-wrap: anywhere;
}

.fact-toggle {
  font-size: 12px;
  font-weight: 500;
}

.fact-toggle:disabled {
  opacity: 0.55;
  cursor: wait;
}

.section {
  padding: 10px 12px;
}

.section.compact {
  padding-top: 8px;
  padding-bottom: 8px;
}

.focus-panel .section {
  padding: 16px 0 0;
}

.inbox-body .section {
  padding: 4px 16px 8px;
}

.col.right .col-head.is-inbox {
  align-items: center;
  padding: 16px 12px 12px 16px;
}

.col.right .col-head.is-inbox h3 {
  font-size: 17px;
  font-weight: 700;
  line-height: 24px;
  color: var(--ink-900);
}

.inbox-total {
  margin-left: 4px;
  font-variant-numeric: tabular-nums;
}

.inbox-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  flex-shrink: 0;
  padding: 0 16px 4px;
}

.inbox-filter {
  height: 26px;
  padding: 0 11px;
  border: 1px solid #e6eaf0;
  border-radius: 999px;
  background: var(--white);
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  color: var(--ink-600);
  cursor: pointer;
  transition: var(--admin-transition);
}

.inbox-filter:hover {
  border-color: #c9dcff;
  color: var(--brand-700, var(--brand-800));
}

.inbox-filter.active {
  border-color: #d3e2ff;
  background: #eef4ff;
  color: var(--brand-600, var(--blue-600));
  font-weight: 600;
}

.inbox-panel > .section:first-child {
  padding-top: 0;
}

.inbox-filters + .inbox-panel > .section:first-child {
  padding-top: 12px;
}

.draft-meta.inbox-meta {
  display: flex;
  align-items: center;
  gap: 5px;
}

.inbox-summary {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}

.inbox-sep,
.inbox-due {
  flex-shrink: 0;
}

.inbox-due.overdue {
  color: #d9730d;
}

.section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-800);
  margin-bottom: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.section-title-main {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.section-title .count {
  font-size: 12px;
  color: var(--ink-500);
  font-weight: 400;
}

.today-board-close {
  flex-shrink: 0;
}

.inbox-hint {
  margin: 12px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  text-align: center;
}

.draft-list {
  display: flex;
  flex-direction: column;
  border-top: 1px solid #eef1f5;
}

.draft-item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  text-align: left;
  padding: 9px 0;
  background: transparent;
  border: 0;
  border-bottom: 1px solid #eef1f5;
  cursor: pointer;
  transition: background-color 0.15s ease;
  font: inherit;
  color: inherit;
}

.draft-item:hover {
  background: #f6f8fb;
}

.draft-item.handoff {
  background: #f2f7ff;
  box-shadow: inset 3px 0 0 #2c7ef8;
  padding-left: 8px;
  padding-right: 6px;
  border-radius: 6px;
}

.draft-kind.handoff {
  background: #1e63d9;
  color: #fff;
}

.draft-item:focus-visible,
.quick-tile:focus-visible {
  outline: 2px solid var(--brand-400);
  outline-offset: -2px;
}

.draft-kind {
  flex: 0 0 46px;
  padding: 2px 0;
  border-radius: 5px;
  text-align: center;
  font-size: 11px;
  font-weight: 500;
  line-height: 16px;
  white-space: nowrap;
}

.draft-kind.draft {
  background: #eef2f8;
  color: #4a5a75;
}

.draft-kind.task {
  background: #f5f1ea;
  color: #7a6a52;
}

.draft-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.draft-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-900);
  line-height: 18px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.draft-meta {
  font-size: 12px;
  line-height: 16px;
  color: var(--ink-500);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.draft-item.overdue .draft-meta {
  color: #d9730d;
}

.draft-cta {
  flex-shrink: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-600, var(--blue-600));
  white-space: nowrap;
}

.list-expand {
  display: block;
  margin-top: 10px;
}

.quick-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 6px;
}

.quick-tile {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 5px;
  min-width: 0;
  height: 54px;
  padding: 0 2px;
  margin: 0;
  background: #f8fafc;
  border: 1px solid #e6eaf0;
  border-radius: 8px;
  font: inherit;
  color: var(--ink-800);
  cursor: pointer;
  transition: var(--admin-transition);
}

.quick-tile:hover {
  background: #eef4ff;
  border-color: #c9dcff;
  color: var(--brand-700, #1d4ed8);
}

.quick-ico {
  display: grid;
  place-items: center;
  color: var(--ink-600);
}

.quick-tile:hover .quick-ico {
  color: currentColor;
}

.quick-ico svg {
  width: 15px;
  height: 15px;
}

.quick-tile-label {
  font-size: 12px;
  font-weight: 500;
  line-height: 1.2;
  white-space: nowrap;
}

.empty-hint {
  margin: 0;
  font-size: 12px;
  color: var(--ink-500);
}

.right-empty {
  flex: 1;
  display: grid;
  place-content: center;
  gap: 10px;
  justify-items: center;
  color: var(--ink-500);
  padding: 24px;
}

.empty-ico {
  width: 48px;
  height: 48px;
  border-radius: 50%;
  background: var(--ink-100);
  color: var(--ink-400);
  display: grid;
  place-items: center;
}

.empty-ico svg {
  width: 22px;
  height: 22px;
}

.right-empty p {
  margin: 0;
  font-size: 13px;
}

@media (max-width: 1279px) {
  .cockpit:not(.cockpit--zero-team) {
    padding: 12px 12px 16px;
  }

  .board,
  .board.focus-collapsed,
  .board.is-cold-start.focus-collapsed,
  .board.is-compact {
    grid-template-columns: minmax(200px, 240px) minmax(0, 1fr);
  }

  .board.is-compact .col.left {
    min-width: 0;
  }
}

@media (max-width: 860px) {
  .cockpit:not(.cockpit--zero-team) {
    padding: 10px;
  }
  .board,
  .board.focus-collapsed,
  .board.is-compact {
    grid-template-columns: 1fr;
  }
  .msg-row {
    max-width: 96%;
  }
  .col.right.right-as-drawer {
    width: 100%;
    border-radius: 0;
  }
}

.board.is-workbench.focus-collapsed,
.board.is-workbench.is-compact {
  grid-template-columns: minmax(240px, 300px) minmax(0, 1fr);
}

@media (max-width: 860px) {
  .board.is-workbench.focus-collapsed,
  .board.is-workbench.is-compact {
    grid-template-columns: 1fr;
    grid-template-rows: 280px minmax(0, 1fr);
  }
}
</style>

<style>
/* 首诊评估：单层白底主容器 + 暗色微毛玻璃遮罩。挂到 body，不能写在 scoped 里。 */
.el-overlay.intake-glass-overlay {
  background-color: rgba(15, 23, 42, 0.3) !important;
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
}

.intake-glass-overlay .el-overlay-dialog {
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}

.intake-glass-dialog.el-dialog {
  display: flex;
  flex-direction: column;
  width: 96vw !important;
  max-width: 1520px;
  height: 90vh;
  max-height: 960px;
  margin: 0;
  padding: 0;
  overflow: hidden;
  border-radius: 16px;
  border: 1px solid rgba(226, 232, 240, 0.8);
  background: #fff;
  box-shadow: 0 25px 50px -12px rgba(15, 23, 42, 0.25);
}

.intake-glass-dialog .el-dialog__header {
  display: none;
}

.intake-glass-dialog .el-dialog__body {
  flex: 1 1 auto;
  min-height: 0;
  padding: 0;
  overflow: hidden;
  background: #fff;
}

.intake-glass-dialog .el-dialog__body > .assess-shell,
.intake-glass-dialog .intake {
  height: 100%;
  background: #fff;
}
</style>
