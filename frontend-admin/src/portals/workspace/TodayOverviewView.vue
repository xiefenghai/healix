<script setup lang="ts">
/**
 * 今日任务 · 开工总览
 * 
 * 高保真设计稿实现：浅冰蓝柔光渐变画布 + 大圆角无硬框悬浮白卡
 */
import { computed, inject, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api, getStaffDisplayName, getStaffName, orgSessionTick } from '../../shared/http'
import mascotUrl from '../../assets/mascot-today.png'
import avatarManagerFemaleUrl from '../../assets/avatar-manager-female.jpg'
import avatarManagerMaleUrl from '../../assets/avatar-manager-male.jpg'
import type { CareChatSseHandler } from '../../shared/care-chat-sse'
import { debounce } from '../../shared/debounce'

interface TaskSummary {
  publicOpenCount: number
  mineOpenCount: number
  doneTodayCount: number
  dueTodayCount?: number
}

interface CockpitSummary {
  openTaskCount: number
  overdueCount: number
  urgentCount: number
  watchCount: number
  mineCount: number
  primaryCareTeamCount?: number
}

interface MinePatientGroup {
  careTeamId?: string | null
  patients?: unknown[] | null
}

interface PriorityTask {
  peopleId: string
  displayName: string
  taskIds: string[]
  taskTypes: string[]
  taskTypeLabels: string[]
  badges: string[]
  topReason: string
  reasonDetails?: string[]
  maxTaskPriority: string
  openTaskCount: number
  overdueTaskCount: number
  earliestOverdueAt?: string | null
  earliestOverdueDueAt?: string | null
  focusDueAt?: string | null
  scheduledAt?: string | null
  focusSummary?: string | null
  focusTitle?: string | null
  focusTaskType?: string | null
  urgencyScore: number
  careTeamName?: string | null
}

type TaskTone = 'alert' | 'report' | 'plan' | 'follow' | 'check'

interface UnreadInboxPatient {
  peopleId: string
  displayName: string
  staffUnreadCount: number
  lastMessagePreview?: string | null
  lastMessageAt?: string | null
}

interface TrendPoint {
  date: string
  completedCount: number
}

const router = useRouter()
const loading = ref(false)
const taskSummary = ref<TaskSummary | null>(null)
const cockpitSummary = ref<CockpitSummary | null>(null)
const priorityTasks = ref<PriorityTask[]>([])
const unreadPatients = ref<UnreadInboxPatient[]>([])
const trend = ref<TrendPoint[]>([])
const suggestionOffset = ref(0)
const refreshMenuUnread = inject<() => void | Promise<void>>('refreshCareChatUnread', () => undefined)
const subscribeCareChatEvent = inject<(h: CareChatSseHandler) => () => void>(
  'subscribeCareChatEvent',
  () => () => undefined,
)
let unsubSse: (() => void) | null = null

const scheduleUnreadReload = debounce(() => {
  void loadUnreadPatients()
}, 500)

const staffName = computed(() => {
  void orgSessionTick.value
  return getStaffDisplayName() || getStaffName() || '健管师'
})
const staffAvatarUrl = ref('')
const staffGender = ref('')
const staffAvatarFailed = ref(false)

function readStaffText(value: unknown): string {
  return typeof value === 'string' ? value.trim() : ''
}

function readStaffAvatarUrl(data: Record<string, unknown> | null | undefined): string {
  if (!data) return ''
  for (const key of ['avatarUrl', 'avatar', 'photoUrl', 'portraitUrl']) {
    const value = readStaffText(data[key])
    if (value) return value
  }
  return ''
}

function readStaffGender(data: Record<string, unknown> | null | undefined): string {
  if (!data) return ''
  const raw = readStaffText(data.gender) || readStaffText(data.sex)
  const normalized = raw.toUpperCase()
  if (normalized === 'MALE' || raw === '男' || normalized === 'M') return 'MALE'
  if (normalized === 'FEMALE' || raw === '女' || normalized === 'F') return 'FEMALE'
  return ''
}

const staffAvatarSrc = computed(() => {
  if (!staffAvatarFailed.value && staffAvatarUrl.value) return staffAvatarUrl.value
  return staffGender.value === 'MALE' ? avatarManagerMaleUrl : avatarManagerFemaleUrl
})

function onStaffAvatarError() {
  if (staffAvatarUrl.value) staffAvatarFailed.value = true
}

async function loadStaffPortrait() {
  staffAvatarFailed.value = false
  try {
    const res = await api<{ data?: Record<string, unknown> | null }>('/api/b/v1/session/me')
    const data = res.data ?? null
    staffAvatarUrl.value = readStaffAvatarUrl(data)
    staffGender.value = readStaffGender(data)
  } catch {
    staffAvatarUrl.value = ''
    staffGender.value = ''
  }
}
const currentDate = computed(() => {
  const now = new Date()
  const y = now.getFullYear()
  const m = String(now.getMonth() + 1).padStart(2, '0')
  const d = String(now.getDate()).padStart(2, '0')
  const weekdays = ['日', '一', '二', '三', '四', '五', '六']
  const w = weekdays[now.getDay()]
  return `${y}年${m}月${d}日 周${w}`
})

const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '凌晨好'
  if (h < 9) return '早上好'
  if (h < 12) return '上午好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  if (h < 22) return '晚上好'
  return '夜深了'
})

const pendingCount = computed(() => {
  return (taskSummary.value?.publicOpenCount || 0) + (taskSummary.value?.mineOpenCount || 0)
})

const completedTodayCount = computed(() => taskSummary.value?.doneTodayCount || 0)
const overdueCount = computed(() => cockpitSummary.value?.overdueCount || 0)
const dueTodayCount = computed(() => taskSummary.value?.dueTodayCount || 0)

function isAlertTask(task: PriorityTask): boolean {
  return task.badges.includes('METRIC_ALERT') || task.badges.includes('EXERCISE_ALERT')
}

/** 异常类任务排在最前，其余保持接口原有的逾期与优先级顺序。 */
const rankedPriorityTasks = computed(() => {
  return priorityTasks.value
    .map((task, index) => ({ task, index }))
    .sort((a, b) => {
      const alertDelta = Number(isAlertTask(b.task)) - Number(isAlertTask(a.task))
      if (alertDelta !== 0) return alertDelta
      const scoreDelta = (b.task.urgencyScore || 0) - (a.task.urgencyScore || 0)
      if (scoreDelta !== 0) return scoreDelta
      return a.index - b.index
    })
    .map((item) => item.task)
})

const viewportHeight = ref(typeof window === 'undefined' ? 900 : window.innerHeight)

function syncViewportHeight() {
  viewportHeight.value = window.innerHeight
}

/** 13 寸紧凑档展示 4 条；空间充足时展示 5–6 条真实任务。 */
const taskDisplayLimit = computed(() => {
  if (viewportHeight.value <= 860) return 4
  if (viewportHeight.value >= 960) return 6
  return 5
})

const taskPage = ref(1)
const taskQueueTotal = computed(() => rankedPriorityTasks.value.length)
const taskPageCount = computed(() => Math.max(1, Math.ceil(taskQueueTotal.value / taskDisplayLimit.value)))
const displayPriorityTasks = computed(() => {
  const size = taskDisplayLimit.value
  const start = (taskPage.value - 1) * size
  return rankedPriorityTasks.value.slice(start, start + size)
})
const allTaskLinkLabel = computed(() => {
  const total = pendingCount.value
  return total > 0 ? `查看全部 ${total} 项 ›` : '查看全部任务 ›'
})

watch([taskDisplayLimit, taskQueueTotal], () => {
  if (taskPage.value > taskPageCount.value) taskPage.value = taskPageCount.value
  if (taskPage.value < 1) taskPage.value = 1
})

watch(orgSessionTick, () => {
  void load()
})

function goTaskPage(next: number) {
  taskPage.value = Math.min(taskPageCount.value, Math.max(1, next))
}
const unreadTotalCount = computed(() => unreadPatients.value.reduce((s, p) => s + p.staffUnreadCount, 0))
const displayUnreadPatients = computed(() => unreadPatients.value.slice(0, 3))

const alertPatientCount = computed(() => rankedPriorityTasks.value.filter(isAlertTask).length)

/** 主责健管组内患者；公共池和未分组档案不算已绑定。接口失败时保持未知，避免误进冷启动态。 */
const boundPatientCount = ref<number | null>(null)
const boundPatientsReady = ref(false)
const joinedCareTeam = ref(false)
const coldStart = computed(() => boundPatientsReady.value && boundPatientCount.value === 0)
const quietBoard = computed(() => boundPatientsReady.value && (boundPatientCount.value ?? 0) > 0 && pendingCount.value === 0 && rankedPriorityTasks.value.length === 0)
const showWorkBoard = computed(() => boundPatientsReady.value && !coldStart.value)
const boardReady = computed(() => boundPatientsReady.value)
const aiCockpitLabel = computed(() => (rankedPriorityTasks.value.length ? '去驾驶舱处理第一件 →' : '进入智能驾驶舱 →'))
const startGuideCopy = computed(() => (
  joinedCareTeam.value
    ? '目前您已加入健管组，但还没有负责的患者，请先认领患者或新建档案，开启您的健康管理之旅吧！'
    : '目前您还没有加入健管组，也没有负责的患者，请先完成工作初始化，开启您的健康管理之旅吧！'
))

/** 今日重点按真实队列生成：先异常，再逾期，再到期与待回复。 */
const focusHeadline = computed(() => {
  const unreadTail = unreadPatients.value.length ? '，并回复等待最久的患者留言' : ''
  if (alertPatientCount.value > 0) {
    return `今日重点：优先跟进 ${alertPatientCount.value} 位异常患者${unreadTail}`
  }
  if (overdueCount.value > 0) {
    return `今日重点：优先处理 ${overdueCount.value} 项已逾期任务${unreadTail}`
  }
  if (dueTodayCount.value > 0) {
    return `今日重点：今天有 ${dueTodayCount.value} 项任务到期${unreadTail}`
  }
  if (unreadPatients.value.length) {
    return `今日重点：回复等待最久的患者留言`
  }
  return '今日重点：当前没有必须马上处理的任务'
})

function waitPhrase(isoTime?: string | null): string {
  const hours = getWaitHours(isoTime)
  if (hours >= 24) return `已等待 ${Math.floor(hours / 24)} 天`
  return `已等待 ${hours} 小时`
}

const suggestionPool = computed(() => {
  const suggestions: string[] = []
  const topUnread = unreadPatients.value.find((p) => p.staffUnreadCount > 0)
  const alertTask = rankedPriorityTasks.value.find(isAlertTask)
  const planTask = rankedPriorityTasks.value.find((t) => t.badges.includes('PLAN_CREATE'))
  const reportTask = rankedPriorityTasks.value.find((t) => t.badges.includes('REPORT_REVIEW'))

  if (topUnread) {
    suggestions.push(`优先回复${topUnread.displayName}的健康咨询留言（${waitPhrase(topUnread.lastMessageAt)}）`)
  }
  if (alertTask) {
    suggestions.push(`优先处理${alertTask.displayName}的${taskTagLabel(alertTask)}，先到驾驶舱跟进`)
  }
  if (overdueCount.value > 0) {
    suggestions.push(`${overdueCount.value} 项逾期任务待处理，先做优先级更高的`)
  }
  if (planTask) {
    suggestions.push(`${planTask.displayName}的方案待制定，建议安排一段时间集中处理`)
  }
  if (reportTask) {
    suggestions.push(`${reportTask.displayName}的健康报告待审阅，可在驾驶舱逐份确认`)
  }
  if (dueTodayCount.value > 0 && overdueCount.value === 0) {
    suggestions.push(`今天有 ${dueTodayCount.value} 项任务到期，建议按优先级依次完成`)
  }
  if (suggestions.length === 0) {
    suggestions.push('今日待办较轻，可抽空查看患者沟通记录')
    suggestions.push('检查方案执行情况，联系需要督促的患者')
    suggestions.push('利用空闲时间完善患者档案资料')
  }
  return suggestions
})

const aiSuggestions = computed(() => {
  const pool = suggestionPool.value
  if (pool.length <= 3) return pool
  const start = suggestionOffset.value % pool.length
  return [0, 1, 2].map((i) => pool[(start + i) % pool.length])
})

function rotateSuggestions() {
  if (suggestionPool.value.length <= 3) return
  suggestionOffset.value = (suggestionOffset.value + 1) % suggestionPool.value.length
}

/** 趋势「今天」柱与顶部「今日已完成」同源，避免两处数字不一致 */
const displayTrend = computed(() => {
  if (!trend.value.length) return []
  const points = trend.value.map((p) => ({ ...p }))
  const last = points[points.length - 1]
  if (last) last.completedCount = completedTodayCount.value
  return points
})

const trendHasRecords = computed(() => displayTrend.value.length > 0)
const coldTrendEmpty = computed(() => coldStart.value && displayTrend.value.every((p) => (p.completedCount || 0) <= 0))

function barHeight(count: number): string {
  if (count <= 0) return '5px'
  const pct = Math.min(100, (count / trendMax.value) * 100)
  return `${Math.max(12, pct)}%`
}

const trendAverage = computed(() => {
  if (!displayTrend.value.length) return 0
  const sum = displayTrend.value.reduce((s, p) => s + p.completedCount, 0)
  return Math.round(sum / displayTrend.value.length)
})

const trendMax = computed(() => {
  if (!displayTrend.value.length) return 15
  const max = Math.max(...displayTrend.value.map((p) => p.completedCount), 0)
  if (max <= 0) return 5
  return Math.max(5, Math.ceil(max / 5) * 5)
})

const trendLabels = computed(() => {
  const weekdays = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  return displayTrend.value.map((p, i) => {
    if (i === displayTrend.value.length - 1) return '今天'
    const d = new Date(`${p.date}T00:00:00`)
    return weekdays[d.getDay()]
  })
})

function getWaitHours(isoTime?: string | null): number {
  if (!isoTime) return 0
  const diff = Date.now() - new Date(isoTime).getTime()
  return Math.max(1, Math.round(diff / (1000 * 60 * 60)))
}

function formatWaitTime(isoTime?: string | null): string {
  const hours = getWaitHours(isoTime)
  if (hours >= 24) return `已等 ${Math.floor(hours / 24)} 天`
  return `已等 ${hours} 小时`
}

function priorityClass(task: PriorityTask): string {
  if (task.maxTaskPriority === 'HIGH' || task.overdueTaskCount > 0) return 'pri-high'
  if (task.maxTaskPriority === 'MEDIUM') return 'pri-medium'
  return 'pri-low'
}

function priorityLabel(task: PriorityTask): string {
  if (task.maxTaskPriority === 'HIGH' || task.overdueTaskCount > 0) return '高优先级'
  if (task.maxTaskPriority === 'MEDIUM') return '重要'
  return '常规'
}

function taskTone(task: PriorityTask): TaskTone {
  if (task.badges.includes('METRIC_ALERT') || task.badges.includes('EXERCISE_ALERT')) return 'alert'
  if (task.badges.includes('REPORT_REVIEW')) return 'report'
  if (task.badges.includes('PLAN_CREATE') || task.badges.includes('PLAN_REVIEW')) return 'plan'
  if (task.badges.includes('FOLLOW_UP') || task.badges.includes('PATIENT_REQUEST')) return 'follow'
  if (
    task.badges.includes('PLAN_NUDGE') ||
    task.badges.includes('MED_VERIFY') ||
    task.badges.includes('MED_FEEDBACK')
  ) {
    return 'check'
  }
  return 'follow'
}

function taskTagLabel(task: PriorityTask): string {
  if (task.badges.includes('METRIC_ALERT')) return '指标异常'
  if (task.badges.includes('EXERCISE_ALERT')) return '运动不适'
  if (task.badges.includes('REPORT_REVIEW')) return '报告审阅'
  if (task.badges.includes('PLAN_CREATE')) return '制定方案'
  if (task.badges.includes('FOLLOW_UP')) return '定期随访'
  if (task.badges.includes('PLAN_NUDGE')) return '打卡跟进'
  if (task.badges.includes('MED_VERIFY')) return '用药核对'
  if (task.badges.includes('MED_FEEDBACK')) return '用药反馈'
  return task.taskTypeLabels[0] || '待办'
}

function taskTagClass(task: PriorityTask): string {
  const tone = taskTone(task)
  if (tone === 'alert') return 'tag-rose'
  if (tone === 'report') return 'tag-peach'
  if (tone === 'plan') return 'tag-blue'
  if (tone === 'follow') return 'tag-mint'
  return 'tag-violet'
}

function parseTaskTime(iso?: string | null): Date | null {
  if (!iso) return null
  const value = new Date(iso)
  return Number.isNaN(value.getTime()) ? null : value
}

function startOfDay(value: Date): number {
  return new Date(value.getFullYear(), value.getMonth(), value.getDate()).getTime()
}

function pad2(value: number): string {
  return String(value).padStart(2, '0')
}

function clockText(value: Date): string {
  return `${pad2(value.getHours())}:${pad2(value.getMinutes())}`
}

/** 日终 23:59 与零点不当成具体排程时刻。 */
function hasMeaningfulClock(value: Date): boolean {
  const minutes = value.getHours() * 60 + value.getMinutes()
  return minutes !== 0 && minutes !== 23 * 60 + 59
}

function formatDueLabel(value: Date, now: Date): string {
  const dayDiff = Math.round((startOfDay(value) - startOfDay(now)) / 86400000)
  const clock = hasMeaningfulClock(value) ? ` ${clockText(value)}` : ''
  if (dayDiff === 0) return clock ? `今天${clock}` : '今天到期'
  if (dayDiff === 1) return clock ? `明天${clock}` : '明天到期'
  const dateText = value.getFullYear() === now.getFullYear()
    ? `${value.getMonth() + 1}月${value.getDate()}日`
    : `${value.getFullYear()}年${value.getMonth() + 1}月${value.getDate()}日`
  return `${dateText}${clock}`
}

function formatOverdueLabel(due: Date, now: Date): string {
  const elapsedMs = now.getTime() - due.getTime()
  if (elapsedMs < 3600000) return '已超期'
  const hours = Math.floor(elapsedMs / 3600000)
  if (hours < 24) return `已逾期 ${hours} 小时`
  const days = Math.max(1, Math.round((startOfDay(now) - startOfDay(due)) / 86400000))
  return `已逾期 ${days} 天`
}

function taskDueAt(task: PriorityTask): Date | null {
  return parseTaskTime(task.focusDueAt || task.earliestOverdueAt || task.earliestOverdueDueAt)
}

function taskIsOverdue(task: PriorityTask, now = new Date()): boolean {
  if ((task.overdueTaskCount || 0) > 0) return true
  const due = taskDueAt(task)
  return !!due && due.getTime() < now.getTime()
}

function isGenericReason(text: string): boolean {
  return !text || text === '任务已超期' || text === '今天 逾期' || text === '今天 待办' || text.startsWith('已逾期') || text === '已超期'
}

function reasonFallback(task: PriorityTask): string {
  const type = task.focusTaskType || ''
  if (task.badges.includes('METRIC_ALERT') || type === 'METRIC_ALERT') return '指标异常待跟进'
  if (task.badges.includes('EXERCISE_ALERT') || type === 'EXERCISE_ALERT') return '运动不适待跟进'
  if (task.badges.includes('REPORT_REVIEW') || type === 'REPORT_REVIEW') return '报告待审阅'
  if (task.badges.includes('PLAN_CREATE') || type === 'PLAN_CREATE') return '管理方案待制定'
  if (task.badges.includes('FOLLOW_UP') || type === 'FOLLOW_UP') return '阶段随访待跟进'
  if (task.badges.includes('MED_VERIFY') || type === 'MED_VERIFY') return '用药待核对'
  if (task.badges.includes('MED_FEEDBACK') || type === 'MED_FEEDBACK') return '用药反馈待处理'
  return task.taskTypeLabels?.[0] || '待办跟进'
}

function taskReason(task: PriorityTask): string {
  const focus = (task.focusSummary || '').trim()
  if (focus && !isGenericReason(focus) && (focus.startsWith('指标异常') || focus.startsWith('运动不适'))) {
    return focus
  }
  const request = (task.reasonDetails || [])
    .map((item) => item.trim())
    .find((item) => item.includes('患者申请') && !isGenericReason(item))
  if (request) return request.replace(/^[^：]+：(?=患者申请)/, '')
  if (focus && !isGenericReason(focus)) return focus
  const detail = (task.reasonDetails || []).map((item) => item.trim()).find((item) => item && !isGenericReason(item))
  if (detail) return detail
  const title = (task.focusTitle || '').trim()
  if (title && !isGenericReason(title)) return title
  const reason = (task.topReason || '').trim()
  if (reason && !isGenericReason(reason)) return reason
  return reasonFallback(task)
}

function taskWhenLabel(task: PriorityTask): string {
  const now = new Date()
  const due = taskDueAt(task)
  const scheduled = parseTaskTime(task.scheduledAt)
  const overdue = taskIsOverdue(task, now)
  if (scheduled && !overdue) return formatDueLabel(scheduled, now)
  if (overdue) return due ? formatOverdueLabel(due, now) : '已超期'
  if (due) return formatDueLabel(due, now)
  return '待办'
}

function taskWhenTitle(task: PriorityTask): string {
  const scheduled = parseTaskTime(task.scheduledAt)
  const label = taskWhenLabel(task)
  if (!scheduled) return label
  return `${label} · 排程 ${formatDueLabel(scheduled, new Date())}`
}

function avatarStyle(name: string, color?: string): Record<string, string> {
  if (color) return { background: color }
  const colors = [
    'linear-gradient(160deg,#ffe4e8,#ffd0d8)',
    'linear-gradient(160deg,#e4edff,#d3e2ff)',
    'linear-gradient(160deg,#fff0dc,#ffe2bf)',
    'linear-gradient(160deg,#e3f7ef,#cdeedf)',
    'linear-gradient(160deg,#f1ecff,#e8e0ff)',
  ]
  const hash = Array.from(name).reduce((h, c) => (h * 31 + c.charCodeAt(0)) >>> 0, 0)
  return { background: colors[hash % colors.length] }
}

function avatarTextColor(name: string): string {
  const colors = ['#c2415a', '#2f5fc4', '#c26d08', '#12805c', '#6d5bd0']
  const hash = Array.from(name).reduce((h, c) => (h * 31 + c.charCodeAt(0)) >>> 0, 0)
  return colors[hash % colors.length]
}

function actionLabel(task: PriorityTask): string {
  if (task.badges.includes('METRIC_ALERT') || task.badges.includes('EXERCISE_ALERT')) return '进驾驶舱'
  if (task.badges.includes('REPORT_REVIEW')) return '审阅报告'
  if (task.badges.includes('PLAN_CREATE')) return '制定方案'
  return '进驾驶舱'
}

async function loadTaskSummary() {
  try {
    const res = await api<{ data: TaskSummary }>('/api/b/v1/workspace/tasks/summary')
    taskSummary.value = res.data
  } catch {
    taskSummary.value = { publicOpenCount: 0, mineOpenCount: 0, doneTodayCount: 0, dueTodayCount: 0 }
  }
}

async function loadCockpitSummary() {
  try {
    const res = await api<{ data: CockpitSummary }>('/api/b/v1/cockpit/summary')
    cockpitSummary.value = res.data
  } catch {
    cockpitSummary.value = { openTaskCount: 0, overdueCount: 0, urgentCount: 0, watchCount: 0, mineCount: 0, primaryCareTeamCount: 0 }
  }
}

async function loadPriorityTasks() {
  try {
    const res = await api<{ data: PriorityTask[] }>('/api/b/v1/cockpit/priority?tab=urgent')
    priorityTasks.value = res.data || []
  } catch {
    priorityTasks.value = []
  }
}

async function loadUnreadPatients() {
  try {
    const res = await api<{ data: { recent: UnreadInboxPatient[] } }>('/api/b/v1/care-chat/inbox')
    const all = res.data?.recent || []
    unreadPatients.value = all.filter(p => p.staffUnreadCount > 0)
    void refreshMenuUnread()
  } catch {
    unreadPatients.value = []
  }
}

async function loadTrend() {
  try {
    const res = await api<{ data: TrendPoint[] }>('/api/b/v1/workspace/tasks/trend?days=7')
    trend.value = Array.isArray(res.data) ? res.data : []
  } catch {
    trend.value = []
  }
}

async function loadBoundPatients() {
  try {
    const res = await api<{ data: MinePatientGroup[] }>('/api/b/v1/cockpit/my-patient-groups')
    const groups = Array.isArray(res.data) ? res.data : []
    let count = 0
    let joined = (cockpitSummary.value?.primaryCareTeamCount ?? 0) > 0
    for (const group of groups) {
      if (!group || group.careTeamId === '__UNASSIGNED__') continue
      joined = true
      count += Array.isArray(group.patients) ? group.patients.length : 0
    }
    boundPatientCount.value = count
    joinedCareTeam.value = joined
  } catch {
    boundPatientCount.value = null
    joinedCareTeam.value = (cockpitSummary.value?.primaryCareTeamCount ?? 0) > 0
  } finally {
    boundPatientsReady.value = true
  }
}

async function load() {
  loading.value = true
  boundPatientsReady.value = false
  try {
    await Promise.all([
      loadTaskSummary(),
      loadCockpitSummary(),
      loadPriorityTasks(),
      loadUnreadPatients(),
      loadTrend(),
      loadBoundPatients(),
    ])
  } finally {
    loading.value = false
  }
}

function goToCockpit(peopleId?: string) {
  if (peopleId) {
    router.push(`/workspace/cockpit?peopleId=${peopleId}`)
  } else {
    router.push('/workspace/cockpit')
  }
}

function goToTasks() {
  router.push('/workspace/tasks')
}

function goToPublicPool() {
  router.push('/workspace/care-teams?tab=pool')
}

function goToCareTeams() {
  router.push('/workspace/care-teams')
}

function goToCareChat(peopleId?: string) {
  if (peopleId) {
    router.push(`/workspace/care-chat/${peopleId}`)
  } else {
    router.push('/workspace/care-chat')
  }
}

function goToAdherence() {
  router.push('/workspace/adherence')
}

function handleTaskAction(task: PriorityTask) {
  goToCockpit(task.peopleId)
}

function handleReply(patient: UnreadInboxPatient) {
  goToCareChat(patient.peopleId)
}

function handleFirstAiTask() {
  const first = rankedPriorityTasks.value[0]
  if (first) {
    goToCockpit(first.peopleId)
  } else {
    goToCockpit()
  }
}

watch(orgSessionTick, () => {
  void loadStaffPortrait()
})

onMounted(() => {
  syncViewportHeight()
  window.addEventListener('resize', syncViewportHeight)
  void loadStaffPortrait()
  void load()
  unsubSse = subscribeCareChatEvent(() => {
    scheduleUnreadReload()
  })
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncViewportHeight)
  scheduleUnreadReload.cancel()
  unsubSse?.()
  unsubSse = null
})
</script>

<template>
  <div class="today-overview" v-loading="loading">
    <!-- 主内容区：面包屑 / 机构 / 头像复用 WorkspaceLayout 顶栏 -->
    <main class="main">
      <!-- 顶部两卡 -->
      <div class="toprow" :class="{ solo: !boardReady }">
        <!-- 问候卡 -->
        <section class="greet-card">
          <div class="portrait">
            <img
              class="portrait-img"
              :src="staffAvatarSrc"
              :alt="`${staffName}的头像`"
              @error="onStaffAvatarError"
            />
          </div>
          <div class="gcopy">
            <div class="ghead">
              <h1>{{ greeting }}，{{ staffName }}</h1>
              <div class="datepill">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="4" y="5" width="16" height="15" rx="2"/><path d="M8 3v4M16 3v4M4 10h16"/></svg>
                {{ currentDate }}
              </div>
            </div>
            <p v-if="coldStart">当前还未绑定患者，先认领患者或新建档案即可开始今日工作。</p>
            <p v-else-if="showWorkBoard">今天有 <b>{{ dueTodayCount }}</b> 项到期、<b>{{ unreadPatients.length }}</b> 位患者待回复，已按优先级排好。</p>
          </div>
          <div class="greet-aside" aria-hidden="true">
            <div class="greet-slogan">
              <p><span>用专业守护健康</span><span>用陪伴创造价值</span></p>
              <svg class="slogan-brush" viewBox="0 0 130 14" width="130" height="14" aria-hidden="true">
                <defs>
                  <linearGradient id="greetingSloganBrush" x1="0" y1="0" x2="1" y2="0">
                    <stop offset="0%" stop-color="#34d399" />
                    <stop offset="100%" stop-color="#38bdf8" stop-opacity="0.18" />
                  </linearGradient>
                </defs>
                <path d="M3 9.2 C 34 3.2, 72 12.4, 127 5.4" fill="none" stroke="url(#greetingSloganBrush)" stroke-width="2.2" stroke-linecap="round" />
              </svg>
            </div>
          </div>
        </section>

        <!-- 今日任务总览 -->
        <section v-if="boardReady" class="card overview-card">
          <div class="card-head">
            <div class="card-head-left">
              <span class="ico-badge blue"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M9 6h11M9 12h11M9 18h11"/><path d="M4.5 6.2l1 1 1.8-2M4.5 12.2l1 1 1.8-2M4.5 18.2l1 1 1.8-2"/></svg></span>
              <h2>今日任务总览</h2>
            </div>
          </div>
          <div class="stats">
            <div class="stat">
              <div class="stat-value blue">{{ pendingCount }}</div>
              <div class="stat-label">待处理</div>
            </div>
            <div class="stat">
              <div class="stat-value green">{{ completedTodayCount }}</div>
              <div class="stat-label">
                <svg viewBox="0 0 24 24" fill="none" stroke="#12936a" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="8.5"/><path d="M8.5 12.2l2.3 2.3 4.7-4.8"/></svg>
                今日已完成
              </div>
            </div>
            <div class="stat">
              <div class="stat-value orange">{{ overdueCount }}</div>
              <div class="stat-label">
                <svg viewBox="0 0 24 24" fill="none" stroke="#e07b12" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="8.5"/><path d="M12 8v4.5M12 16h.01"/></svg>
                已逾期
              </div>
              <div v-if="dueTodayCount > 0" class="due-badge">今天到期 {{ dueTodayCount }}</div>
            </div>
          </div>
        </section>
      </div>

      <!-- 中间区 -->
      <div v-if="boardReady" class="midrow">
        <div class="col-left">
          <!-- 未绑定患者：左列引导卡 -->
          <section v-if="coldStart" class="card start-card">
            <div class="start-mascot">
              <img :src="mascotUrl" alt="Healix 智能体" />
            </div>
            <div class="start-body">
              <h2>欢迎来到 Healix！</h2>
              <p class="start-lead">{{ startGuideCopy }}</p>
              <div class="start-steps">
                <article class="start-step">
                  <span class="step-no">1</span>
                  <span class="step-ico" aria-hidden="true">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="8" r="3.2"/><path d="M5.5 19c.8-3.2 3.2-5 6.5-5s5.7 1.8 6.5 5"/></svg>
                  </span>
                  <h3>加入健管组</h3>
                  <p>确认您的服务团队，开始健康管理工作</p>
                  <span v-if="joinedCareTeam" class="step-done">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.2 4.2L19 7"/></svg>
                    已完成
                  </span>
                  <button v-else type="button" class="start-btn solid" @click="goToCareTeams">立即加入 ›</button>
                </article>
                <span class="step-arrow" aria-hidden="true">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12h12M13 6l6 6-6 6"/></svg>
                </span>
                <article class="start-step">
                  <span class="step-no">2</span>
                  <span class="step-ico" aria-hidden="true">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="8" r="3.2"/><path d="M5.5 19c.8-3.2 3.2-5 6.5-5s5.7 1.8 6.5 5"/><path d="M17.5 8.2h3.2M19.1 6.6v3.2"/></svg>
                  </span>
                  <h3>认领患者</h3>
                  <p>从机构患者池中接收待管理的患者</p>
                  <button type="button" class="start-btn solid" @click="goToPublicPool">去认领 ›</button>
                </article>
                <span class="step-arrow" aria-hidden="true">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12h12M13 6l6 6-6 6"/></svg>
                </span>
                <article class="start-step">
                  <span class="step-no">3</span>
                  <span class="step-ico" aria-hidden="true">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="6" y="4.5" width="12" height="15" rx="2"/><path d="M9 9h6M9 12.5h6M9 16h3.5"/></svg>
                  </span>
                  <h3>新建患者档案</h3>
                  <p>为新用户建立档案纳入健康管理</p>
                  <button type="button" class="start-btn solid" @click="goToCockpit()">去新建 ›</button>
                </article>
              </div>
              <p class="start-hint">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 18h6M10 21h4"/><path d="M8.2 14.2A5.2 5.2 0 1 1 15.8 14c-.7.8-1.3 1.6-1.5 2.6H9.7c-.2-1-.8-1.8-1.5-2.4z"/></svg>
                <span>完成初始化后，系统将为您智能安排今日任务，并提供个性化的工作建议</span>
                <span class="hint-chev" aria-hidden="true">›</span>
              </p>
            </div>
          </section>

          <!-- 今日任务安排 -->
          <section v-else class="card plan-card" :class="{ stretch: quietBoard }">
            <div class="card-head">
              <div class="card-head-left">
                <span class="ico-badge blue"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="5" width="16" height="15" rx="2"/><path d="M8 3v4M16 3v4M8.5 13l2.2 2.2 4.6-4.6"/></svg></span>
                <h2>今日任务安排</h2>
                <span class="pill rec"><svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2.5l1.6 5.2 5.2 1.6-5.2 1.6L12 16.1l-1.6-5.2L5.2 9.3l5.2-1.6z"/><path d="M18.5 15l.7 2.1 2.1.7-2.1.7-.7 2.1-.7-2.1-2.1-.7 2.1-.7z"/></svg>智能推荐</span>
              </div>
              <button type="button" class="link" @click="goToTasks">{{ allTaskLinkLabel }}</button>
            </div>

            <div class="focus-bar">
              <div class="focus-star"><svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 3.2l2.35 5.05 5.55.66-4.12 3.78 1.12 5.46L12 15.4l-4.9 2.75 1.12-5.46L4.1 8.91l5.55-.66z"/></svg></div>
              <div class="focus-text">
                <b>{{ focusHeadline }}</b>
                <span>基于逾期时间、异常等级与沟通等待时长自动排序</span>
              </div>
              <button type="button" class="btn-plan" @click="goToCockpit()">
                <svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2.5l1.5 4.8 4.8 1.5-4.8 1.5L12 15.1l-1.5-4.8L5.7 8.8l4.8-1.5z"/></svg>
                一键规划
              </button>
            </div>

            <div class="task-rows" :style="{ '--task-page-size': String(taskDisplayLimit) }">
              <div v-for="task in displayPriorityTasks" :key="task.peopleId" class="task-row">
                <span :class="['pri', priorityClass(task)]">{{ priorityLabel(task) }}</span>
                <span :class="['task-ico', 'ico-' + taskTone(task)]" aria-hidden="true">
                  <svg v-if="taskTone(task) === 'alert'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M3.5 13.5h3.2l1.8-5.2 2.6 9.2 2.2-6.4 1.5 2.4H20.5"/>
                  </svg>
                  <svg v-else-if="taskTone(task) === 'report'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M7 3.8h7.2L18.5 8v12.2H7z"/>
                    <path d="M14.2 3.8V8h4.3"/>
                    <path d="M9.4 12.2h5.4M9.4 15.6h5.4"/>
                  </svg>
                  <svg v-else-if="taskTone(task) === 'plan'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="6" y="4.5" width="12" height="15" rx="2"/>
                    <path d="M9.2 4.5V3.6h5.6v.9"/>
                    <path d="M9 10h6M9 13.4h6M9 16.8h3.6"/>
                  </svg>
                  <svg v-else-if="taskTone(task) === 'follow'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M5 6.2h14v8.4H9.2L5 18.2z"/>
                    <path d="M8.4 10.2h7.2"/>
                  </svg>
                  <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="5" y="4.5" width="14" height="15" rx="2"/>
                    <path d="M8.6 12.2l2.3 2.3 4.6-4.8"/>
                  </svg>
                </span>
                <b class="task-name" :title="task.displayName">{{ task.displayName }}</b>
                <span :class="['tag', taskTagClass(task)]">{{ taskTagLabel(task) }}</span>
                <div class="desc" :title="taskReason(task)">{{ taskReason(task) }}</div>
                <button type="button" class="act" @click="handleTaskAction(task)">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><rect x="3.5" y="5" width="17" height="12" rx="2"/><path d="M8 20h8M12 17v3"/></svg>
                  {{ actionLabel(task) }}
                </button>
                <span :class="['when', { overdue: taskIsOverdue(task), due: !taskIsOverdue(task) }]" :title="taskWhenTitle(task)">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="8"/><path d="M12 8v4l3 2"/></svg>
                  {{ taskWhenLabel(task) }}
                  <span class="chev">›</span>
                </span>
              </div>
              <div v-if="!displayPriorityTasks.length" class="empty-hint compact">暂无待办任务，好好休息！</div>
            </div>
            <div v-if="taskQueueTotal > 0" class="task-pager">
              <span>共 {{ taskQueueTotal }} 项 · 第 {{ taskPage }} / {{ taskPageCount }} 页</span>
              <button type="button" class="pager-btn" :disabled="taskPage <= 1" aria-label="上一页" @click="goTaskPage(taskPage - 1)">‹</button>
              <button type="button" class="pager-btn" :disabled="taskPage >= taskPageCount" aria-label="下一页" @click="goTaskPage(taskPage + 1)">›</button>
            </div>
          </section>

          <!-- 患者沟通 · 待回复 -->
          <section v-if="!coldStart" class="card comm-card">
            <div class="card-head">
              <div class="card-head-left">
                <span class="ico-badge light-blue"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M5 6h14v9H9l-4 3V6z"/></svg></span>
                <h2>患者沟通 · 待回复</h2>
                <span class="pill soft">{{ unreadPatients.length }} 位患者 · {{ unreadTotalCount }} 条未读</span>
              </div>
              <button type="button" class="link" @click="goToCareChat()">全部对话 ›</button>
            </div>
            <div class="comm-rows">
              <div v-for="p in displayUnreadPatients" :key="p.peopleId" class="comm-row">
                <span class="pav small" :style="{ ...avatarStyle(p.displayName), color: avatarTextColor(p.displayName) }">{{ (p.displayName || '?').slice(0, 1) }}</span>
                <span class="nm" :title="p.displayName">{{ p.displayName }}</span>
                <span :class="['wait', getWaitHours(p.lastMessageAt) >= 10 ? 'long' : 'norm']">{{ formatWaitTime(p.lastMessageAt) }}</span>
                <span class="msg">{{ p.lastMessagePreview || '暂无消息' }}</span>
                <button type="button" class="reply" @click="handleReply(p)">回复</button>
              </div>
              <div v-if="!displayUnreadPatients.length" class="empty-hint compact">暂无待回复留言</div>
            </div>
          </section>
        </div>

        <div class="col-right">
          <!-- 近 7 天任务完成趋势 -->
          <section class="card trend-card">
            <div class="card-head">
              <div class="card-head-left">
                <span class="ico-badge blue"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M5 19V11M12 19V6M19 19v-5"/></svg></span>
                <h2>近 7 天任务完成趋势</h2>
              </div>
              <div class="trend-meta">
                <span v-if="!coldStart" class="pill mint">日均完成 {{ trendAverage }} 项</span>
                <button type="button" class="link" @click="goToTasks">查看更多 ›</button>
              </div>
            </div>
            <div v-if="trendHasRecords && !coldTrendEmpty" class="chart">
              <div class="yaxis">
                <span>{{ trendMax }}</span>
                <span>{{ Math.round(trendMax * 2 / 3) }}</span>
                <span>{{ Math.round(trendMax / 3) }}</span>
                <span>0</span>
              </div>
              <div class="plot">
                <div class="gridlines">
                  <i></i><i></i><i></i><i></i>
                </div>
                <div class="bars">
                  <div v-for="(p, i) in displayTrend" :key="p.date" :class="['barcol', { today: i === displayTrend.length - 1 }]">
                    <span class="val">{{ p.completedCount }}</span>
                    <div class="bar" :class="{ zero: p.completedCount <= 0 }" :style="{ height: barHeight(p.completedCount) }"></div>
                  </div>
                </div>
                <div class="xlabels">
                  <span v-for="(label, i) in trendLabels" :key="i" :class="{ today: i === trendLabels.length - 1 }">{{ label }}</span>
                </div>
              </div>
            </div>
            <div v-else-if="coldStart" class="trend-empty">
              <span class="trend-empty-ico" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><rect x="5" y="3.8" width="11" height="14" rx="2"/><path d="M8 8h5M8 11.2h5M8 14.4h3"/><circle cx="16.2" cy="16.2" r="3.3"/><path d="M18.6 18.6L21 21"/></svg>
              </span>
              <b>暂无任务数据</b>
              <span>完成初始化后即可查看</span>
            </div>
            <div v-else class="empty-hint compact">暂无近 7 天完成记录</div>
          </section>

          <!-- AI 今日任务建议 / 冷启动工作助手 -->
          <section class="card ai-card">
            <template v-if="coldStart">
              <div class="card-head">
                <div class="card-head-left">
                  <span class="ico-badge gradient"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M5 12c0-3.5 3-6 7-6s7 2.5 7 6-3 6-7 6c-1 0-2-.2-2.8-.5L6 19l.8-2.6C5.7 15.3 5 13.7 5 12z"/><circle cx="9.5" cy="12" r=".8" fill="currentColor"/><circle cx="12" cy="12" r=".8" fill="currentColor"/><circle cx="14.5" cy="12" r=".8" fill="currentColor"/></svg></span>
                  <h2>AI 工作助手</h2>
                  <span class="pill mint">在线</span>
                </div>
              </div>
              <div class="assist-body">
                <div class="assist-intro">我将帮助您：</div>
                <ul class="assist-list">
                  <li>
                    <span class="assist-ico" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="5" width="16" height="15" rx="2"/><path d="M8 3v4M16 3v4M4 10h16M8 14h3M8 17h6"/></svg></span>
                    <span class="assist-name">每日任务规划</span>
                    <span class="assist-hint">按紧急度自动排序</span>
                  </li>
                  <li>
                    <span class="assist-ico" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M6 9.5a6 6 0 1 1 12 0c0 4 1.5 5.5 1.5 5.5H4.5S6 13.5 6 9.5z"/><path d="M10 19a2 2 0 0 0 4 0"/></svg></span>
                    <span class="assist-name">重要随访提醒</span>
                    <span class="assist-hint">逾期与异常优先提示</span>
                  </li>
                  <li>
                    <span class="assist-ico" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M8 4.5h8a2 2 0 0 1 2 2V19l-6-2.5L6 19V6.5a2 2 0 0 1 2-2z"/><path d="M9.5 9h5M9.5 12.5h3.5"/></svg></span>
                    <span class="assist-name">专业管理建议</span>
                    <span class="assist-hint">结合档案生成方案</span>
                  </li>
                </ul>
                <button type="button" class="assist-cta" @click="goToCockpit()">开始对话 →</button>
              </div>
            </template>
            <template v-else>
              <div class="card-head">
                <div class="card-head-left">
                  <span class="ico-badge gradient"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M5 12c0-3.5 3-6 7-6s7 2.5 7 6-3 6-7 6c-1 0-2-.2-2.8-.5L6 19l.8-2.6C5.7 15.3 5 13.7 5 12z"/><circle cx="9.5" cy="12" r=".8" fill="currentColor"/><circle cx="12" cy="12" r=".8" fill="currentColor"/><circle cx="14.5" cy="12" r=".8" fill="currentColor"/></svg></span>
                  <h2>AI 今日任务建议</h2>
                  <span class="pill mint">基于今日数据推荐</span>
                </div>
                <button type="button" class="link refresh" @click="rotateSuggestions">换一批 ↻</button>
              </div>
              <div class="ai-body">
                <div class="mascot-wrap">
                  <img :src="mascotUrl" alt="Healix 智能体" />
                </div>
                <div class="speech">
                  <div class="intro">根据今日待办与留言，建议先处理：</div>
                  <ul>
                    <li v-for="(sug, i) in aiSuggestions" :key="i">
                      <span class="ck"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.2 4.2L19 7"/></svg></span>
                      <span>{{ sug }}</span>
                    </li>
                  </ul>
                  <button type="button" class="cta" @click="handleFirstAiTask">{{ aiCockpitLabel }}</button>
                </div>
              </div>
            </template>
          </section>
        </div>
      </div>

      <!-- 底部快捷操作 -->
      <div class="quick-bar">
        <div class="qt">
          <svg viewBox="0 0 24 24" fill="currentColor"><path d="M13 2L4.5 13.2h6.2L9.8 22 19.5 10.2h-6.4z"/></svg>
          快捷操作
        </div>
        <div class="qcards">
          <button type="button" class="qcard blue" @click="goToCockpit()">
            <span class="qi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><circle cx="12" cy="12" r="8"/><path d="M12 8v4l3 2"/></svg></span>
            <span class="qcopy"><b>进入智能驾驶舱</b><small>查看患者全貌并处理当前任务</small></span>
            <span class="qchev">›</span>
          </button>
          <button type="button" class="qcard mint" @click="goToTasks">
            <span class="qi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><rect x="4" y="4" width="16" height="16" rx="2"/><path d="M8 9h8M8 13h8M8 17h5"/></svg></span>
            <span class="qcopy"><b>工作台全部任务</b><small>查找、分派并查看全部待办</small></span>
            <span class="qchev">›</span>
          </button>
          <button type="button" class="qcard lav" @click="goToCareChat()">
            <span class="qi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M5 6h14v9H9l-4 3V6z"/></svg></span>
            <span class="qcopy"><b>患者沟通中心</b><small>回复留言并跟进沟通进度</small></span>
            <span class="qchev">›</span>
          </button>
          <button type="button" class="qcard peach" @click="goToAdherence">
            <span class="qi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M4 19V9M10 19V5M16 19v-7M22 19H2"/></svg></span>
            <span class="qcopy"><b>依从性看板</b><small>查看打卡与方案执行情况</small></span>
            <span class="qchev">›</span>
          </button>
        </div>
      </div>
    </main>
  </div>
</template>

<style scoped>
.today-overview {
  flex: 1 1 auto;
  min-height: 100%;
  height: auto;
  max-height: 100%;
  display: flex;
  flex-direction: column;
  overflow-x: hidden;
  overflow-y: auto;
  background: linear-gradient(180deg, #f4f7fc 0%, #f8faff 100%);
}

.datepill {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 30px;
  padding: 0 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.78);
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.06);
  font-size: 12.5px;
  font-weight: 600;
  color: #2a3a55;
  white-space: nowrap;
  flex: 0 0 auto;
}

.datepill svg {
  width: 14px;
  height: 14px;
  color: #5b7bb0;
}

/* Main */
.main {
  width: 100%;
  min-height: min-content;
  height: auto;
  flex: 0 0 auto;
  padding: 20px 24px 22px;
  display: grid;
  grid-template-rows: auto auto auto;
  align-content: start;
  gap: 14px;
  box-sizing: border-box;
}

/* Cards */
.card {
  background: rgba(255, 255, 255, 0.92);
  border-radius: 20px;
  box-shadow: 0 10px 30px rgba(37, 99, 235, 0.06), 0 1px 2px rgba(37, 99, 235, 0.03);
  position: relative;
  flex-shrink: 0;
  min-height: min-content;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-head-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.card-head h2 {
  font-size: 18px;
  font-weight: 750;
  color: #12203a;
  letter-spacing: -0.2px;
  white-space: nowrap;
  margin: 0;
}

.ico-badge {
  width: 32px;
  height: 32px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 auto;
  color: #fff;
  box-shadow: 0 6px 14px rgba(37, 99, 235, 0.18);
}

.ico-badge svg {
  width: 16px;
  height: 16px;
}

.ico-badge.blue {
  background: linear-gradient(145deg, #6aa8ff 0%, #2563eb 100%);
}

.ico-badge.light-blue {
  background: linear-gradient(145deg, #5ec8e8 0%, #2f7de1 100%);
  box-shadow: 0 6px 14px rgba(47, 125, 225, 0.18);
}

.ico-badge.gradient {
  background: linear-gradient(145deg, #7c8cff 0%, #3b6fe0 55%, #2563eb 100%);
}

.link {
  font-size: 13px;
  color: #3b6fe0;
  font-weight: 600;
  white-space: nowrap;
  display: flex;
  align-items: center;
  gap: 2px;
  background: none;
  border: none;
  cursor: pointer;
  font-family: inherit;
}

.pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 9px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 650;
  white-space: nowrap;
}

.pill svg {
  width: 12px;
  height: 12px;
}

.pill.rec {
  background: linear-gradient(90deg, #eaf2ff, #f1ecff);
  color: #4b63d8;
}

.pill.mint {
  background: #e6f7f0;
  color: #12805c;
}

.pill.soft {
  background: #eef4ff;
  color: #5b74a6;
  font-weight: 600;
}

/* Toprow */
.toprow {
  display: grid;
  grid-template-columns: minmax(0, 64fr) minmax(0, 36fr);
  grid-auto-rows: auto;
  gap: 14px;
  min-height: min-content;
  flex-shrink: 0;
}

.toprow.solo {
  grid-template-columns: 1fr;
}

/* Greeting Card */
.greet-card {
  overflow: hidden;
  flex-shrink: 0;
  min-height: min-content;
  border-radius: 20px;
  position: relative;
  background-color: #f7fbff;
  background-image:
    linear-gradient(90deg, rgba(228, 240, 255, 0.86) 0%, rgba(236, 245, 255, 0.52) 48%, rgba(236, 245, 255, 0) 80%),
    url('../../assets/greeting-banner-bg.jpg');
  background-size: 100% 100%, cover;
  background-position: center, right center;
  background-repeat: no-repeat;
  border: 1px solid rgba(255, 255, 255, 0.85);
  box-shadow: 0 10px 30px rgba(37, 99, 235, 0.07);
  display: flex;
  align-items: center;
  padding: 18px 22px 18px 24px;
  gap: 8px;
}

.portrait {
  position: relative;
  z-index: 1;
  width: 64px;
  height: 64px;
  flex: 0 0 64px;
  box-sizing: border-box;
  border-radius: 50%;
  border: 3px solid rgba(255, 255, 255, 0.92);
  background: #eef5ff;
  box-shadow: 0 8px 18px rgba(96, 156, 214, 0.24);
  overflow: hidden;
}

.portrait-img {
  display: block;
  width: 100%;
  height: 100%;
  border-radius: 50%;
  object-fit: cover;
  object-position: center top;
}

.gcopy {
  position: relative;
  z-index: 1;
  margin-left: 22px;
  min-width: 0;
  flex: 1;
  padding-right: 196px;
}

.ghead {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.gcopy h1 {
  font-size: 28px;
  font-weight: 800;
  letter-spacing: -0.03em;
  color: #163a6b;
  line-height: 1.15;
  margin: 0;
}

.gcopy p {
  margin-top: 8px;
  font-size: 15px;
  color: #3d5a80;
  line-height: 1.5;
  margin-bottom: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.greet-aside {
  position: absolute;
  z-index: 1;
  top: 0;
  right: 0;
  bottom: 0;
  width: 236px;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding-right: 42px;
  pointer-events: none;
}

.greet-slogan {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  transform: rotate(-5deg);
  transform-origin: right center;
}

.greet-aside p {
  position: relative;
  margin: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  text-align: right;
  font-family: 'Kaiti SC', 'STKaiti', 'Songti SC', serif;
  font-size: 18px;
  font-weight: 500;
  line-height: 1.55;
  letter-spacing: 0.08em;
  color: #3b6ea8;
  opacity: 0.9;
}

.slogan-brush {
  display: block;
  width: 130px;
  height: 14px;
  margin-top: 1px;
}

.greet-aside p span {
  white-space: nowrap;
}

.gcopy p b {
  color: #1f4fbf;
  font-weight: 700;
}

/* Overview Card */
.overview-card {
  padding: 14px 22px 12px;
  display: flex;
  flex-direction: column;
}

.stats {
  flex: 1;
  display: grid;
  grid-template-columns: 1fr 1fr 1fr;
  align-items: center;
  margin-top: 6px;
}

.stat {
  text-align: center;
  position: relative;
  padding-top: 2px;
}

.stat + .stat::before {
  content: "";
  position: absolute;
  left: 0;
  top: 12px;
  bottom: 10px;
  width: 1px;
  background: linear-gradient(180deg, rgba(203, 216, 236, 0), rgba(203, 216, 236, 0.95) 30%, rgba(203, 216, 236, 0.95) 70%, rgba(203, 216, 236, 0));
}

.stat-value {
  font-size: 36px;
  font-weight: 800;
  line-height: 1.05;
  letter-spacing: -1px;
  font-variant-numeric: tabular-nums;
}

.stat-value.blue { color: #2563eb; }
.stat-value.green { color: #12936a; }
.stat-value.orange { color: #e07b12; }

.stat-label {
  margin-top: 6px;
  font-size: 14px;
  color: #4d6180;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
}

.stat-label svg {
  width: 14px;
  height: 14px;
}

.due-badge {
  display: inline-flex;
  margin-top: 6px;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: #fff4e5;
  color: #c26d08;
  font-size: 11px;
  font-weight: 650;
  align-items: center;
}

/* Midrow */
.midrow {
  display: grid;
  grid-template-columns: minmax(0, 64fr) minmax(0, 36fr);
  grid-auto-rows: auto;
  gap: 14px;
  align-items: stretch;
  min-height: min-content;
  flex-shrink: 0;
}

.col-left, .col-right {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: min-content;
  flex-shrink: 0;
}

/* Plan Card */
.plan-card {
  padding: 16px 18px 10px;
  display: flex;
  flex-direction: column;
}

.plan-card.stretch {
  flex: 1;
}

.start-card {
  flex: 1 1 auto;
  display: grid;
  grid-template-columns: minmax(168px, 220px) minmax(0, 1fr);
  align-items: stretch;
  gap: 8px 12px;
  padding: 22px 20px 18px 12px;
  min-height: 100%;
  background:
    radial-gradient(80% 90% at 8% 80%, rgba(186, 216, 255, 0.72) 0%, rgba(186, 216, 255, 0) 62%),
    radial-gradient(70% 80% at 100% 0%, rgba(214, 232, 255, 0.78) 0%, rgba(214, 232, 255, 0) 58%),
    linear-gradient(165deg, #ffffff 0%, #f4f9ff 58%, #e7f2ff 100%);
  box-shadow: 0 12px 32px rgba(37, 99, 235, 0.08), 0 1px 2px rgba(37, 99, 235, 0.04);
}

.start-mascot {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
}

.start-mascot::before {
  content: "";
  position: absolute;
  left: 50%;
  top: 54%;
  width: 196px;
  height: 196px;
  transform: translate(-50%, -50%);
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.98) 0%, rgba(255, 255, 255, 0.4) 50%, rgba(255, 255, 255, 0) 72%);
}

.start-mascot img {
  position: relative;
  height: 204px;
  width: auto;
  display: block;
  filter: drop-shadow(0 16px 20px rgba(37, 99, 235, 0.16));
}

.start-body {
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 6px 0 2px;
}

.start-body h2 {
  margin: 0;
  font-size: 28px;
  font-weight: 800;
  letter-spacing: -0.03em;
  line-height: 1.2;
  color: #163a6b;
  text-align: center;
  text-wrap: balance;
}

.start-lead {
  margin: 8px auto 16px;
  max-width: none;
  width: 100%;
  font-size: 14px;
  line-height: 1.6;
  color: #3d5a80;
  text-align: center;
}

.start-steps {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 22px minmax(0, 1fr) 22px minmax(0, 1fr);
  align-items: stretch;
  gap: 6px;
}

.start-step {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  min-width: 0;
  padding: 18px 10px 12px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.92);
  box-shadow: 0 8px 18px rgba(37, 99, 235, 0.06);
  text-align: center;
}

.step-no {
  position: absolute;
  top: -8px;
  left: 50%;
  transform: translateX(-50%);
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: #2563eb;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  line-height: 22px;
}

.step-ico {
  width: 48px;
  height: 48px;
  margin-top: 4px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: #e8f7ef;
  color: #12805c;
}

.step-ico svg {
  width: 24px;
  height: 24px;
}

.start-step h3 {
  margin: 8px 0 0;
  font-size: 15px;
  font-weight: 750;
  color: #1a4478;
  white-space: nowrap;
}

.start-step p {
  margin: 6px 0 12px;
  min-height: 36px;
  font-size: 12.5px;
  line-height: 1.45;
  color: #3d5a80;
}

.step-arrow {
  align-self: center;
  color: #4d94f6;
  display: inline-flex;
}

.step-arrow svg {
  width: 18px;
  height: 18px;
}

.step-done {
  margin-top: auto;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 32px;
  padding: 0 12px;
  border-radius: 999px;
  background: #e7f7ef;
  color: #12805c;
  font-size: 13px;
  font-weight: 700;
}

.step-done svg {
  width: 14px;
  height: 14px;
}

.start-btn {
  margin-top: auto;
  width: auto;
  min-width: 120px;
  height: auto;
  padding: 8px 24px;
  border: none;
  border-radius: 999px;
  font-family: inherit;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
}

.start-btn.solid {
  background: linear-gradient(180deg, #4d94f6 0%, #2563eb 100%);
  color: #fff;
  box-shadow: 0 8px 16px rgba(37, 99, 235, 0.22);
}

.start-btn:hover {
  filter: brightness(0.98);
}

.start-btn:focus-visible,
.assist-cta:focus-visible {
  outline: 2px solid #2563eb;
  outline-offset: 2px;
}

.start-hint {
  margin: 16px 0 0;
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 40px;
  padding: 8px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.78);
  color: #3d5a80;
  font-size: 13px;
  line-height: 1.4;
}

.start-hint svg {
  width: 16px;
  height: 16px;
  flex: 0 0 16px;
  color: #2563eb;
}

.start-hint span:first-of-type {
  flex: 1;
  min-width: 0;
}

.hint-chev {
  color: #7d93b5;
  font-size: 16px;
}

.trend-empty {
  flex: 1;
  min-height: 148px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  color: #3d5a80;
  text-align: center;
}

.trend-empty-ico {
  width: 52px;
  height: 52px;
  margin-bottom: 6px;
  border-radius: 16px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: #eef4ff;
  color: #2563eb;
}

.trend-empty-ico svg {
  width: 28px;
  height: 28px;
}

.trend-empty b {
  font-size: 14px;
  font-weight: 700;
  color: #1a4478;
}

.trend-empty span {
  font-size: 13px;
  color: #3d5a80;
}

.assist-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
  margin-top: 12px;
}

.assist-intro {
  font-size: 13px;
  line-height: 1.4;
  color: #3d5a80;
}

.assist-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}

.assist-list li {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  min-width: 0;
  box-sizing: border-box;
  padding: 14px 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.78);
  text-align: center;
}

.assist-ico {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: #e7f1ff;
  color: #2563eb;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.assist-ico svg {
  width: 15px;
  height: 15px;
}

.assist-name {
  font-size: 14px;
  font-weight: 700;
  line-height: 1.35;
  color: #1a4478;
  white-space: nowrap;
}

.assist-hint {
  max-width: 100%;
  font-size: 12px;
  line-height: 1.4;
  color: #4d6584;
  white-space: nowrap;
}

.assist-cta {
  align-self: center;
  min-width: 168px;
  padding: 10px 28px;
  border: none;
  border-radius: 999px;
  background: linear-gradient(180deg, #4d94f6 0%, #2563eb 100%);
  color: #fff;
  box-shadow: 0 8px 16px rgba(37, 99, 235, 0.22);
  font-family: inherit;
  font-size: 14px;
  font-weight: 700;
  cursor: pointer;
}

.assist-cta:hover {
  filter: brightness(0.98);
}

.focus-bar {
  margin-top: 10px;
  border-radius: 14px;
  padding: 10px 14px 10px 14px;
  display: flex;
  align-items: center;
  gap: 14px;
  background: linear-gradient(90deg, #fff8ec 0%, #fffaf3 55%, #fffdf9 100%);
  box-shadow: inset 0 0 0 1px rgba(255, 214, 150, 0.35);
}

.focus-star {
  width: 40px;
  height: 40px;
  border-radius: 13px;
  flex: 0 0 40px;
  background: linear-gradient(145deg, #ffc35a, #f59e0b);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6px 14px rgba(245, 158, 11, 0.28);
}

.focus-star svg {
  width: 20px;
  height: 20px;
}

.focus-text {
  flex: 1;
  min-width: 0;
}

.focus-text b {
  display: block;
  font-size: 16px;
  font-weight: 750;
  color: #1b2a44;
  letter-spacing: -0.1px;
  line-height: 1.4;
}

.focus-text span {
  display: block;
  margin-top: 4px;
  font-size: 12.5px;
  color: #8a7a62;
}

.btn-plan {
  height: 40px;
  padding: 0 20px;
  border-radius: 999px;
  background: linear-gradient(180deg, #8ec2ff 0%, #4d94f6 46%, #2f7aef 100%);
  color: #fff;
  font-size: 14.5px;
  font-weight: 700;
  box-shadow: 0 8px 18px rgba(59, 130, 246, 0.24), inset 0 1px 0 rgba(255, 255, 255, 0.45);
  display: flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
  border: none;
  cursor: pointer;
  font-family: inherit;
}

.btn-plan svg {
  width: 15px;
  height: 15px;
}

/* Task Rows */
.task-rows {
  display: flex;
  flex-direction: column;
  margin-top: 8px;
  min-height: calc(var(--task-page-size, 5) * 68px);
}

.task-pager {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 6px;
  min-height: 28px;
  color: #4a5d78;
  font-size: 12.5px;
  font-variant-numeric: tabular-nums;
}

.pager-btn {
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 8px;
  background: #eef4ff;
  color: #2563eb;
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
  font-family: inherit;
}

.pager-btn:hover:not(:disabled) {
  background: #e2ecff;
}

.pager-btn:focus-visible {
  outline: 2px solid #93b7f5;
  outline-offset: 2px;
}

.pager-btn:disabled {
  background: #f3f6fb;
  color: #9aabc2;
  cursor: default;
}

.task-row {
  height: 68px;
  display: grid;
  grid-template-columns: 76px 38px 96px 86px minmax(140px, 1fr) 112px 118px;
  align-items: center;
  column-gap: 10px;
  padding: 0 6px;
  position: relative;
}

.task-row + .task-row::before {
  content: "";
  position: absolute;
  left: 6px;
  right: 6px;
  top: 0;
  height: 1px;
  background: linear-gradient(90deg, rgba(226, 234, 246, 0), rgba(226, 234, 246, 0.95) 8%, rgba(226, 234, 246, 0.95) 92%, rgba(226, 234, 246, 0));
}

.pri {
  justify-self: start;
  height: 26px;
  padding: 0 11px;
  border-radius: 999px;
  font-size: 12.5px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  white-space: nowrap;
}

.pri.pri-high { background: #ffeef0; color: #d9485f; }
.pri.pri-medium { background: #fff4e5; color: #d97706; }
.pri.pri-low { background: #edf4ff; color: #2563eb; }

.pav {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
  font-weight: 700;
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.8), 0 4px 10px rgba(37, 99, 235, 0.08);
}

.pav.small {
  width: 38px;
  height: 38px;
  font-size: 15px;
}

.task-ico {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  justify-self: center;
}

.task-ico svg {
  width: 18px;
  height: 18px;
}

.task-ico.ico-alert { background: #ffe8ec; color: #c2415a; }
.task-ico.ico-report { background: #fff4e5; color: #b86a08; }
.task-ico.ico-plan { background: #e8f1ff; color: #2563eb; }
.task-ico.ico-follow { background: #e5f7ef; color: #0f7a58; }
.task-ico.ico-check { background: #f1eeff; color: #5b4bc4; }

.task-name {
  min-width: 0;
  font-size: 16px;
  font-weight: 750;
  color: #12203a;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.tag {
  justify-self: start;
  height: 22px;
  padding: 0 8px;
  border-radius: 7px;
  font-size: 12px;
  font-weight: 650;
  display: inline-flex;
  align-items: center;
  white-space: nowrap;
}

.tag.tag-rose { background: #ffeef0; color: #d9485f; }
.tag.tag-peach { background: #fff4e5; color: #d97706; }
.tag.tag-blue { background: #edf4ff; color: #2563eb; }
.tag.tag-mint { background: #e5f7ef; color: #0f7a58; }
.tag.tag-violet { background: #f1eeff; color: #6d5bd0; }

.desc {
  font-size: 14px;
  color: #4a5d78;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.act {
  justify-self: start;
  height: 34px;
  padding: 0 14px 0 12px;
  border-radius: 999px;
  background: #eaf2ff;
  color: #2563eb;
  font-size: 13.5px;
  font-weight: 650;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
  border: none;
  cursor: pointer;
  font-family: inherit;
}

.act svg {
  width: 15px;
  height: 15px;
}

.when {
  justify-self: end;
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  color: #5d6d86;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.when.overdue {
  color: #c2415a;
  font-weight: 650;
}

.when.overdue svg {
  color: #c2415a;
}

.when.due {
  color: #9a5b12;
}

.when svg {
  width: 14px;
  height: 14px;
  color: #8ea0ba;
}

.when .chev {
  color: #b3c0d4;
  font-size: 16px;
  margin-left: 2px;
  line-height: 1;
}

.empty-hint {
  display: flex;
  align-items: center;
  justify-content: center;
  color: #94a3b8;
  font-size: 14px;
}

.empty-hint.compact {
  padding: 16px 0 10px;
  min-height: 48px;
}

/* Communication Card */
.comm-card {
  padding: 14px 18px 10px;
  display: flex;
  flex-direction: column;
}

.comm-rows {
  display: flex;
  flex-direction: column;
  margin-top: 6px;
}

.comm-row {
  height: 56px;
  display: grid;
  grid-template-columns: 36px minmax(72px, 148px) 92px minmax(0, 1fr) 78px;
  align-items: center;
  column-gap: 12px;
  padding: 0 6px;
  position: relative;
}

.comm-row + .comm-row::before {
  content: "";
  position: absolute;
  left: 6px;
  right: 6px;
  top: 0;
  height: 1px;
  background: linear-gradient(90deg, rgba(226, 234, 246, 0), rgba(226, 234, 246, 0.95) 8%, rgba(226, 234, 246, 0.95) 92%, rgba(226, 234, 246, 0));
}

.nm {
  font-size: 15px;
  font-weight: 750;
  color: #12203a;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  min-width: 0;
}

.wait {
  justify-self: start;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 650;
  display: inline-flex;
  align-items: center;
  white-space: nowrap;
}

.wait.long { background: #ffeef0; color: #d9485f; }
.wait.norm { background: #f3f6fb; color: #6b7c96; }

.msg {
  font-size: 14px;
  color: #4d5d76;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.reply {
  justify-self: end;
  height: 32px;
  padding: 0 16px;
  border-radius: 999px;
  background: #eaf2ff;
  color: #2563eb;
  font-size: 13.5px;
  font-weight: 650;
  display: inline-flex;
  align-items: center;
  border: none;
  cursor: pointer;
  font-family: inherit;
}

/* Trend Card */
.trend-card {
  padding: 14px 18px 12px;
  display: flex;
  flex-direction: column;
}

.trend-meta {
  display: flex;
  align-items: center;
  gap: 12px;
}

.chart {
  display: grid;
  grid-template-columns: 28px 1fr;
  margin-top: 8px;
  height: 188px;
}

.yaxis {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  font-size: 11px;
  color: #9aa8bd;
  text-align: right;
  padding-right: 8px;
  padding-bottom: 26px;
  font-variant-numeric: tabular-nums;
}

.plot {
  position: relative;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.gridlines {
  position: absolute;
  left: 0;
  right: 0;
  top: 8px;
  bottom: 26px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  pointer-events: none;
}

.gridlines i {
  display: block;
  height: 1px;
  background: #edf2f9;
}

.gridlines i:last-child {
  background: #e3ebf6;
}

.bars {
  position: absolute;
  left: 0;
  right: 0;
  top: 8px;
  bottom: 26px;
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  align-items: end;
}

.barcol {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  position: relative;
}

.barcol .val {
  font-size: 13px;
  font-weight: 750;
  color: #3d5270;
  margin-bottom: 6px;
  font-variant-numeric: tabular-nums;
}

.barcol.today .val {
  color: #1d4ed8;
}

.bar {
  width: 28px;
  border-radius: 10px 10px 7px 7px;
  background: linear-gradient(180deg, #b9d6ff 0%, #8fbcff 100%);
}

.bar.zero {
  width: 28px;
  border-radius: 6px;
  background: #e7f0fb;
}

.barcol.today .bar {
  background: linear-gradient(180deg, #60a5fa 0%, #2563eb 100%);
  box-shadow: 0 8px 16px rgba(37, 99, 235, 0.25);
}

.xlabels {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 22px;
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  align-items: end;
}

.xlabels span {
  text-align: center;
  font-size: 12px;
  color: #7d8ca4;
  font-variant-numeric: tabular-nums;
}

.xlabels span.today {
  color: #1d4ed8;
  font-weight: 700;
}

/* AI Card */
.ai-card {
  flex: 1 0 auto;
  padding: 14px 18px 16px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background:
    radial-gradient(70% 90% at 12% 80%, rgba(186, 216, 255, 0.75) 0%, rgba(186, 216, 255, 0) 62%),
    radial-gradient(60% 70% at 100% 0%, rgba(214, 232, 255, 0.8) 0%, rgba(214, 232, 255, 0) 60%),
    linear-gradient(160deg, #ffffff 0%, #f4f9ff 55%, #e8f2ff 100%);
  box-shadow: 0 10px 30px rgba(37, 99, 235, 0.07), inset 0 0 0 1px rgba(255, 255, 255, 0.8);
}

.ai-body {
  flex: 1;
  display: grid;
  grid-template-columns: 168px minmax(0, 1fr);
  gap: 8px;
  margin-top: 6px;
  align-items: center;
}

.mascot-wrap {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
}

.mascot-wrap::before {
  content: "";
  position: absolute;
  left: 50%;
  top: 52%;
  width: 190px;
  height: 190px;
  transform: translate(-50%, -50%);
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.98) 0%, rgba(255, 255, 255, 0.42) 48%, rgba(255, 255, 255, 0) 72%);
}

.mascot-wrap img {
  position: relative;
  height: 162px;
  width: auto;
  display: block;
  margin-top: 2px;
  filter: drop-shadow(0 14px 18px rgba(37, 99, 235, 0.14));
}

.speech {
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 4px 0 2px 4px;
}

.speech .intro {
  font-size: 14px;
  color: #34506e;
  margin-bottom: 12px;
}

.speech ul {
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 11px;
  margin: 0;
  padding: 0;
}

.speech li {
  display: flex;
  gap: 9px;
  font-size: 14px;
  line-height: 1.5;
  color: #17304c;
}

.speech li .ck {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #e5f7ef;
  color: #12a06f;
  display: flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 18px;
  margin-top: 1px;
}

.speech li .ck svg {
  width: 11px;
  height: 11px;
}

.cta {
  margin-top: 16px;
  height: 42px;
  max-width: 260px;
  width: max-content;
  padding: 0 18px;
  border-radius: 999px;
  background: linear-gradient(180deg, #4d94f6 0%, #2563eb 100%);
  color: #fff;
  font-size: 14.5px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  box-shadow: 0 10px 20px rgba(37, 99, 235, 0.26), inset 0 1px 0 rgba(255, 255, 255, 0.28);
  border: none;
  cursor: pointer;
  font-family: inherit;
}

/* Quick Bar */
.quick-bar {
  flex-shrink: 0;
  min-height: min-content;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.92);
  box-shadow: 0 10px 30px rgba(37, 99, 235, 0.06);
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px 16px 16px;
  box-sizing: border-box;
}

.qt {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 750;
  color: #14213a;
  white-space: nowrap;
}

.qt svg {
  width: 18px;
  height: 18px;
  color: #2563eb;
}

.qcards {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.qcard {
  min-height: 72px;
  padding: 12px 12px 12px 12px;
  border-radius: 16px;
  display: flex;
  align-items: center;
  gap: 12px;
  text-align: left;
  border: none;
  cursor: pointer;
  font-family: inherit;
  background: #f7faff;
  box-shadow: inset 0 0 0 1px rgba(214, 226, 244, 0.9);
}

.qi {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 40px;
  color: #fff;
}

.qi svg {
  width: 18px;
  height: 18px;
}

.qcopy {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.qcopy b {
  font-size: 15px;
  font-weight: 750;
  color: #14213a;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.qcopy small {
  font-size: 12.5px;
  color: #5b6f8c;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.qchev {
  margin-left: auto;
  color: #8aa0bd;
  font-size: 18px;
  line-height: 1;
}

.qcard.blue .qi { background: linear-gradient(145deg, #6aa8ff, #2563eb); }
.qcard.mint .qi { background: linear-gradient(145deg, #4ecb9a, #12805c); }
.qcard.lav .qi { background: linear-gradient(145deg, #a894f0, #6d5bd0); }
.qcard.peach .qi { background: linear-gradient(145deg, #f0b45a, #d97706); }

/* Responsive adjustments */
@media (max-width: 1600px) {
  .task-row {
    grid-template-columns: 76px 38px 92px 82px minmax(120px, 1fr) 108px 118px;
    column-gap: 8px;
  }

  .comm-row {
    grid-template-columns: 36px minmax(68px, 120px) 88px minmax(0, 1fr) 70px;
    column-gap: 10px;
  }
}

@media (max-width: 1440px) {
  .main {
    padding: 20px 24px 22px;
    gap: 12px;
  }

  .greet-aside {
    width: 220px;
    padding-right: 36px;
  }

  .gcopy {
    padding-right: 184px;
  }

  .gcopy h1 {
    font-size: 26px;
  }

  .assist-list li {
    padding: 12px 8px;
  }

  .stat-value {
    font-size: 34px;
  }

  .mascot-wrap img {
    height: 150px;
  }

  .task-row {
    height: 64px;
    grid-template-columns: 72px 36px 88px 80px minmax(112px, 1fr) 104px 114px;
    column-gap: 8px;
  }

  .task-name {
    font-size: 15px;
  }

  .qcards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 1360px) {
  .assist-list li {
    padding: 12px 6px;
  }

  .assist-hint {
    white-space: normal;
    text-wrap: balance;
  }

  .task-row {
    grid-template-columns: 68px 34px 70px 72px minmax(120px, 1fr) 96px 90px;
    column-gap: 4px;
    padding: 0 4px;
  }

  .pri {
    padding: 0 8px;
    font-size: 12px;
  }

  .act {
    padding: 0 8px;
    font-size: 12.5px;
  }

  .when {
    gap: 0;
    font-size: 12.5px;
  }

  .when svg,
  .when .chev {
    display: none;
  }
}

@media (max-height: 900px) {
  .main {
    padding: 20px 24px 22px;
    gap: 12px;
  }

  .task-row {
    height: 64px;
  }

  .task-rows {
    min-height: calc(var(--task-page-size, 5) * 64px);
  }

  .chart {
    height: 168px;
  }
}

/* 13 寸及偏矮视口：收紧首屏，快捷操作保持单行 */
@media (max-height: 860px) {
  .main {
    padding: 12px 24px 14px;
    gap: 12px;
  }

  .toprow,
  .midrow,
  .col-left,
  .col-right {
    gap: 12px;
  }

  .greet-card,
  .overview-card {
    height: 96px;
    min-height: 96px;
    max-height: 96px;
    box-sizing: border-box;
  }

  .greet-card {
    padding: 10px 16px 10px 16px;
  }

  .portrait {
    width: 56px;
    height: 56px;
    flex-basis: 56px;
  }

  .gcopy h1 {
    font-size: 22px;
  }

  .gcopy p {
    margin-top: 4px;
    font-size: 13px;
    line-height: 1.35;
  }

  .greet-aside {
    width: 200px;
    padding-right: 28px;
  }

  .gcopy {
    padding-right: 168px;
  }

  .greet-aside p {
    font-size: 18px;
    line-height: 1.4;
  }

  .slogan-brush {
    width: 108px;
    height: 12px;
  }

  .overview-card {
    padding: 6px 14px 6px;
    overflow: hidden;
  }

  .overview-card .ico-badge {
    width: 26px;
    height: 26px;
  }

  .overview-card .card-head h2 {
    font-size: 15px;
  }

  .stats {
    margin-top: 0;
  }

  .stat {
    padding-top: 0;
  }

  .stat-value {
    font-size: 26px;
    line-height: 1;
  }

  .stat-label {
    margin-top: 1px;
    font-size: 12px;
  }

  .due-badge {
    margin-top: 1px;
    height: 16px;
    font-size: 10px;
  }

  .plan-card,
  .comm-card,
  .trend-card,
  .ai-card {
    padding-top: 10px;
    padding-bottom: 8px;
  }

  .focus-bar {
    margin-top: 8px;
    padding: 8px 12px;
  }

  .focus-star {
    width: 32px;
    height: 32px;
    flex-basis: 32px;
  }

  .focus-text b {
    font-size: 14px;
  }

  .focus-text span {
    margin-top: 2px;
    font-size: 12px;
  }

  .btn-plan {
    height: 34px;
    padding: 0 14px;
    font-size: 13.5px;
  }

  .task-row {
    height: 52px;
  }

  .task-rows {
    min-height: calc(var(--task-page-size, 4) * 52px);
  }

  .task-pager {
    margin-top: 4px;
    min-height: 26px;
  }

  .pager-btn {
    width: 26px;
    height: 26px;
  }

  .comm-row {
    height: 46px;
  }

  .chart {
    height: 118px;
    margin-top: 4px;
  }

  .mascot-wrap img {
    height: 112px;
  }

  .start-card {
    min-height: 0;
    padding: 12px 12px 10px 8px;
  }

  .start-mascot img {
    height: 190px;
  }

  .start-body h2 {
    font-size: 26px;
  }

  .start-lead {
    margin: 6px 0 12px;
    font-size: 13px;
  }

  .start-step {
    padding: 14px 8px 10px;
  }

  .start-step p {
    margin-bottom: 8px;
    min-height: 0;
  }

  .start-hint {
    margin-top: 10px;
    min-height: 34px;
    font-size: 12px;
  }

  .trend-empty {
    min-height: 96px;
  }

  .speech .intro {
    margin-bottom: 6px;
  }

  .speech ul {
    gap: 6px;
  }

  .cta {
    height: 34px;
    margin-top: 8px;
  }

  .quick-bar {
    height: 56px;
    min-height: 56px;
    flex-direction: row;
    align-items: center;
    gap: 10px;
    padding: 6px 12px;
  }

  .qt {
    font-size: 14px;
  }

  .qcards {
    flex: 1;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 8px;
  }

  .qcard {
    min-height: 0;
    height: 44px;
    padding: 4px 8px;
    gap: 8px;
    border-radius: 12px;
  }

  .qi {
    width: 28px;
    height: 28px;
    flex-basis: 28px;
    border-radius: 8px;
  }

  .qcopy small,
  .qchev {
    display: none;
  }

  .qcopy b {
    font-size: 13px;
  }
}

/* 大高屏：主区温和伸展，快捷操作贴底，任务用真实条数填高 */
@media (min-height: 960px) {
  .today-overview {
    min-height: 100%;
  }

  .main {
    flex: 1 0 auto;
    min-height: 100%;
    grid-template-rows: auto minmax(min-content, 1fr) auto;
  }

  .midrow {
    align-items: stretch;
    min-height: 0;
  }

  .start-card {
    align-items: stretch;
    min-height: 100%;
  }

  .trend-card,
  .ai-card {
    flex: 1 0 auto;
  }

  .chart {
    height: 208px;
  }
}

@media (max-width: 1100px) and (max-height: 860px) {
  .quick-bar {
    height: auto;
    min-height: 56px;
    flex-direction: column;
    align-items: stretch;
  }

  .qcards {
    grid-template-columns: 1fr 1fr;
  }

  .qcard {
    height: 44px;
  }
}

@media (max-width: 1319px) {
  .greet-aside {
    display: none;
  }

  .gcopy {
    padding-right: 0;
  }
}

@media (max-width: 1100px) {
  .assist-list li {
    padding: 14px 12px;
  }

  .assist-hint {
    white-space: nowrap;
  }

  .toprow,
  .midrow {
    grid-template-columns: 1fr;
    gap: 12px;
  }

  .start-card {
    grid-template-columns: 1fr;
    justify-items: center;
    padding: 18px 16px 16px;
  }

  .start-body,
  .start-lead {
    width: 100%;
    text-align: center;
  }

  .start-steps {
    grid-template-columns: 1fr;
    width: 100%;
  }

  .step-arrow {
    justify-self: center;
    transform: rotate(90deg);
  }

  .start-step p {
    min-height: 0;
  }

  .start-mascot img {
    height: 180px;
  }

  .qcards {
    grid-template-columns: 1fr 1fr;
  }

  .task-row {
    grid-template-columns: 76px 38px 96px 86px minmax(140px, 1fr) 112px 118px;
    column-gap: 10px;
    padding: 0 6px;
  }

  .pri {
    padding: 0 11px;
    font-size: 12.5px;
  }

  .act {
    padding: 0 14px 0 12px;
    font-size: 13.5px;
  }

  .when {
    gap: 4px;
    font-size: 13px;
  }

  .when svg,
  .when .chev {
    display: block;
  }
}
</style>
