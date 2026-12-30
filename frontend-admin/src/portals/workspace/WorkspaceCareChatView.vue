<script setup lang="ts">
import { computed, defineAsyncComponent, inject, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { emitAgentCarePlanUpdated } from '../../shared/agent-events'
import type { CareChatSseEvent, CareChatSseHandler } from '../../shared/care-chat-sse'
import { debounce } from '../../shared/debounce'
import { api, getCurrentOrgId, getStaffId } from '../../shared/http'
import { getStaffDefaultAvatar } from '../../shared/staff-avatar'
import { startVisiblePoll } from '../../shared/visible-poll'
import {
  ageGenderText,
  buildHealthTags,
  buildMetricCards,
  formatChatTime,
  patientAvatar,
  type AdherenceDay,
  type AssessmentTagLike,
  type MetricSlot,
} from './care-chat-summary'
import PatientChatView from './PatientChatView.vue'

const AgentDrawer = defineAsyncComponent(() => import('../../shared/AgentDrawer.vue'))

interface PatientItem {
  peopleId: string
  displayName: string
  gender?: string | null
  birthday?: string | null
  careTeamId?: string | null
  careTeamName?: string | null
  patientLinked?: boolean
  hasThread?: boolean
  staffUnreadCount: number
  lastMessagePreview?: string | null
  lastSenderType?: string | null
  lastSenderStaffId?: string | null
  lastSenderName?: string | null
  lastMessageAt?: string | null
}

interface Group {
  careTeamId?: string | null
  careTeamName: string
  /** 当前员工是否属于该组 */
  mine?: boolean
  unreadCount: number
  patientCount: number
  patients: PatientItem[]
}

interface Inbox {
  totalUnread: number
  patientWithUnread: number
  /** 管理员可看全机构 */
  orgWide?: boolean
  joinedTeam?: boolean
  recent: PatientItem[]
  groups: Group[]
}

interface FocusTask {
  id: string
  taskType: string
  taskTypeLabel: string
  summary?: string
  overdue: boolean
}

/** 复用驾驶舱 /cockpit/focus 快照 */
interface Focus {
  peopleId: string
  displayName: string
  gender?: string
  birthday?: string
  careTeamId?: string | null
  careTeamName?: string
  planRate7d?: number | null
  diseaseLabels?: string[]
  assessmentTags?: AssessmentTagLike[]
  bloodPressure?: string | null
  bloodPressureAt?: string | null
  bloodPressureHigh?: boolean
  openTasks: FocusTask[]
  archivePath: string
}

interface PatientBrief {
  peopleId: string
  displayName: string
  gender?: string
  birthday?: string | null
  careTeamId?: string | null
  careTeamName?: string | null
  diseaseLabels?: string[]
  assessmentTags?: AssessmentTagLike[]
  primaryCareManagerName?: string | null
  watched?: boolean | null
}

interface CareTeamBrief {
  id: string
  primaryCareManagerName?: string | null
  primaryDoctorName?: string | null
}

interface CarePlanBundle {
  plan?: { status?: string; title?: string } | null
  activeVersion?: { id: string; title?: string; publishedAt?: string } | null
}

interface AdherenceDetail {
  plan?: { rate7d?: number | null } | null
  days?: AdherenceDay[] | null
}

type ListMode = 'recent' | 'teams'

const PENDING_LIMIT = 5
const TASK_LIMIT = 3
const TAG_LIMIT = 4

const route = useRoute()
const router = useRouter()
const refreshMenuUnread = inject<() => void | Promise<void>>('refreshCareChatUnread', () => undefined)
const subscribeCareChatEvent = inject<(h: CareChatSseHandler) => () => void>(
  'subscribeCareChatEvent',
  () => () => undefined,
)

const loading = ref(false)
const inboxError = ref(false)
const inbox = ref<Inbox | null>(null)
const keyword = ref('')
const listMode = ref<ListMode>('recent')
const unreadOnly = ref(false)
/** 展开的健管组；未记录的一律折叠 */
const expandedTeams = ref<Record<string, boolean>>({})
/** 搜索或筛选时命中的组默认展开，这里只记用户临时收起的组 */
const filterCollapsed = ref<Record<string, boolean>>({})
let teamsInitialized = false
const tabPointerFocus = ref(false)

const focus = ref<Focus | null>(null)
const brief = ref<PatientBrief | null>(null)
const team = ref<CareTeamBrief | null>(null)
const slots = ref<MetricSlot[]>([])
const plan = ref<CarePlanBundle | null>(null)
const adherence = ref<AdherenceDetail | null>(null)
const focusLoading = ref(false)
const focusError = ref(false)
const planError = ref(false)
const tasksExpanded = ref(false)
const watching = ref(false)

const staffAvatars = ref<Record<string, string>>({})
const metricDict = ref<Record<string, string | undefined>>({})
const agentVisible = ref(false)
const chatRef = ref<InstanceType<typeof PatientChatView> | null>(null)
const canAskAgent = !!getCurrentOrgId()

let stopInboxPoll: (() => void) | null = null
let unsubSse: (() => void) | null = null
let disposed = false
let inboxSeq = 0
let summarySeq = 0
const scheduleInboxReload = debounce(() => {
  void loadInbox(true)
}, 400)

/** 选中项以路由为准；无未读时由 autoOpenLatest 写入路由 */
const selectedPeopleId = computed(() => {
  const id = route.params.peopleId
  return id ? String(id) : ''
})

const unreadCount = computed(() => inbox.value?.totalUnread || 0)
const recentList = computed(() => inbox.value?.recent ?? [])
const allPatients = computed(() => (inbox.value?.groups ?? []).flatMap((g) => g.patients || []))

/** 最近沟通最多 30 条，未读患者从全部分组里取，避免遗漏 */
const unreadPatients = computed(() =>
  allPatients.value
    .filter((p) => p.staffUnreadCount > 0)
    .sort((a, b) => String(b.lastMessageAt || '').localeCompare(String(a.lastMessageAt || ''))),
)
const pendingPatients = computed(() => unreadPatients.value.slice(0, PENDING_LIMIT))
const morePending = computed(() => Math.max(0, unreadPatients.value.length - PENDING_LIMIT))

const query = computed(() => keyword.value.trim().toLowerCase())
const filtering = computed(() => !!query.value || unreadOnly.value)
const noTeam = computed(() => inbox.value?.orgWide === false && inbox.value.joinedTeam === false)

function matches(p: PatientItem, teamName?: string | null) {
  // 仅看未读时保留当前打开的会话，避免点开后立刻从列表消失
  if (unreadOnly.value && p.staffUnreadCount <= 0 && p.peopleId !== selectedPeopleId.value) return false
  const q = query.value
  if (!q) return true
  return (
    (p.displayName || '').toLowerCase().includes(q) ||
    (teamName || p.careTeamName || '').toLowerCase().includes(q)
  )
}

/** 未读会话置顶，同组内按最新消息时间倒序；无消息的保持原顺序 */
function sortConversations(list: PatientItem[]) {
  return [...list].sort(
    (a, b) =>
      Number(b.staffUnreadCount > 0) - Number(a.staffUnreadCount > 0) ||
      String(b.lastMessageAt || '').localeCompare(String(a.lastMessageAt || '')),
  )
}

const recentConversations = computed(() => {
  const known = new Set(recentList.value.map((p) => p.peopleId))
  return sortConversations([
    ...recentList.value,
    ...unreadPatients.value.filter((p) => !known.has(p.peopleId)),
  ])
})

const filteredRecent = computed(() => recentConversations.value.filter((p) => matches(p)))

const filteredGroups = computed(() => {
  const groups = (inbox.value?.groups ?? [])
    .map((g) => ({ ...g, patients: sortConversations(g.patients) }))
    .sort((a, b) => Number(!a.careTeamId) - Number(!b.careTeamId))
  if (!filtering.value) return groups
  return groups
    .map((g) => ({ ...g, patients: g.patients.filter((p) => matches(p, g.careTeamName)) }))
    .filter((g) => g.patients.length > 0)
    .map((g) => ({
      ...g,
      patientCount: g.patients.length,
      unreadCount: g.patients.reduce((s, p) => s + (p.staffUnreadCount || 0), 0),
    }))
})

/** 两种视图共用同一套列表项渲染 */
const listSections = computed<Array<{ key: string; group: Group | null; patients: PatientItem[] }>>(() =>
  listMode.value === 'recent'
    ? filteredRecent.value.length
      ? [{ key: '__recent__', group: null, patients: filteredRecent.value }]
      : []
    : filteredGroups.value.map((g) => ({ key: teamKey(g), group: g, patients: g.patients })),
)

const listEmptyText = computed(() => {
  if (query.value) return '没有找到匹配的患者或健管组'
  if (unreadOnly.value) return '暂无未读会话'
  if (listMode.value === 'recent') return '暂无沟通过的患者'
  return inbox.value?.orgWide === false ? '所在健管组暂无患者' : '暂无患者'
})

const selectedItem = computed(() => allPatients.value.find((p) => p.peopleId === selectedPeopleId.value))
const patientName = computed(
  () => brief.value?.displayName || focus.value?.displayName || selectedItem.value?.displayName || '',
)
const patientGender = computed(
  () => brief.value?.gender || focus.value?.gender || selectedItem.value?.gender,
)
const patientBirthday = computed(
  () => brief.value?.birthday || focus.value?.birthday || selectedItem.value?.birthday,
)
const selectedAvatar = computed(() => patientAvatar(patientGender.value, patientBirthday.value))
const patientMeta = computed(() => ageGenderText(patientGender.value, patientBirthday.value))
const teamName = computed(
  () => brief.value?.careTeamName || focus.value?.careTeamName || selectedItem.value?.careTeamName || '',
)
const managerName = computed(
  () => brief.value?.primaryCareManagerName || team.value?.primaryCareManagerName || '',
)
const doctorName = computed(() => team.value?.primaryDoctorName || '')
const healthTags = computed(() =>
  buildHealthTags(
    [...(focus.value?.diseaseLabels ?? []), ...(brief.value?.diseaseLabels ?? [])],
    [...(focus.value?.assessmentTags ?? []), ...(brief.value?.assessmentTags ?? [])],
  ),
)
const metricCards = computed(() =>
  buildMetricCards({
    slots: slots.value,
    dict: metricDict.value,
    fallbackBp: focus.value?.bloodPressure,
    fallbackBpHigh: focus.value?.bloodPressureHigh,
    fallbackBpAt: focus.value?.bloodPressureAt,
    days: adherence.value?.days ?? [],
    rate7d: adherence.value?.plan?.rate7d ?? focus.value?.planRate7d,
  }),
)

/* —— 右栏收起与小屏紧凑头栏 —— */
const SUMMARY_KEY = 'healix.careChat.summaryCollapsed'
const HEAD_TAG_LIMIT = 3
const HEAD_TAG_GAP = 4

function readSummaryCollapsed() {
  try {
    return sessionStorage.getItem(SUMMARY_KEY) === '1'
  } catch {
    return false
  }
}

const summaryCollapsed = ref(readSummaryCollapsed())
const collapseBtn = ref<HTMLButtonElement | null>(null)
const expandBtn = ref<HTMLButtonElement | null>(null)

async function setSummaryCollapsed(v: boolean) {
  chatRef.value?.keepPinned()
  summaryCollapsed.value = v
  try {
    if (v) sessionStorage.setItem(SUMMARY_KEY, '1')
    else sessionStorage.removeItem(SUMMARY_KEY)
  } catch {
    // 存储不可用时只在当前页面内生效
  }
  await nextTick()
  ;(v ? expandBtn.value : collapseBtn.value)?.focus({ preventScroll: true })
}

const compactMq = window.matchMedia('(max-width: 1560px), (max-height: 840px)')
const compactHead = ref(compactMq.matches)
const onCompactChange = (e: MediaQueryListEvent) => {
  compactHead.value = e.matches
}
compactMq.addEventListener('change', onCompactChange)

const headTagsRef = ref<HTMLElement | null>(null)
const headMeasureRef = ref<HTMLElement | null>(null)
const headTagCount = ref(HEAD_TAG_LIMIT)
const headTags = computed(() => healthTags.value.slice(0, headTagCount.value))
const hiddenHeadTags = computed(() => Math.max(0, healthTags.value.length - headTagCount.value))

/** 按可用宽度决定头栏展示几个标签，其余收进 +N */
function fitHeadTags() {
  const box = headTagsRef.value
  const measure = headMeasureRef.value
  if (!box || !measure) return
  const widths = Array.from(measure.children, (c) => (c as HTMLElement).getBoundingClientRect().width)
  const more = widths.pop() ?? 0
  const total = healthTags.value.length
  const avail = box.clientWidth
  let n = widths.length
  for (; n > 1; n--) {
    let used = widths.slice(0, n).reduce((a, b) => a + b, 0) + HEAD_TAG_GAP * (n - 1)
    if (total > n) used += more + HEAD_TAG_GAP
    if (used <= avail) break
  }
  headTagCount.value = Math.max(1, n)
}

const headObserver = new ResizeObserver(fitHeadTags)
watch(headTagsRef, (el, old) => {
  if (old) headObserver.unobserve(old)
  if (el) {
    headObserver.observe(el)
    fitHeadTags()
  }
}, { flush: 'post' })
watch(healthTags, fitHeadTags, { flush: 'post' })

const activePlan = computed(() => {
  const version = plan.value?.activeVersion
  const status = plan.value?.plan?.status
  if (!version || status === 'ARCHIVED' || status === 'SUPERSEDED') return null
  return {
    title: version.title || plan.value?.plan?.title || '健康管理方案',
    meta: version.publishedAt ? `发布于 ${String(version.publishedAt).slice(0, 10)}` : '',
  }
})

/** 随访类待办排在前面 */
const openTasks = computed(() => {
  const rank = (t: FocusTask) => (t.taskType === 'FOLLOW_UP' || t.taskType === 'METRIC_ALERT' ? 0 : 1)
  return [...(focus.value?.openTasks ?? [])].sort((a, b) => rank(a) - rank(b))
})
const visibleTasks = computed(() =>
  tasksExpanded.value ? openTasks.value : openTasks.value.slice(0, TASK_LIMIT),
)
const watched = computed(() => !!brief.value?.watched)

function teamKey(g: Group) {
  return g.careTeamId || '__UNASSIGNED__'
}

function isCollapsed(g: Group) {
  const key = teamKey(g)
  return filtering.value ? !!filterCollapsed.value[key] : !expandedTeams.value[key]
}

function toggleTeam(g: Group) {
  const key = teamKey(g)
  if (filtering.value) filterCollapsed.value = { ...filterCollapsed.value, [key]: !isCollapsed(g) }
  else expandedTeams.value = { ...expandedTeams.value, [key]: isCollapsed(g) }
}

function latestMessageAt(g: Group) {
  return (g.patients || []).reduce((max, p) => {
    const at = String(p.lastMessageAt || '')
    return at > max ? at : max
  }, '')
}

/**
 * 首次拿到分组时只展开一个组：优先自己所属的组，取最近有消息的，否则取第一个。
 * 「未入组」始终默认折叠。只初始化一次，避免轮询刷新打乱用户的展开状态。
 */
function initExpandedTeams() {
  if (teamsInitialized) return
  const teams = (inbox.value?.groups ?? []).filter((g) => g.careTeamId)
  if (!teams.length) return
  teamsInitialized = true
  const mine = teams.filter((g) => g.mine)
  const candidates = mine.length ? mine : teams
  const target = candidates.reduce((best, g) => (latestMessageAt(g) > latestMessageAt(best) ? g : best))
  expandedTeams.value = { [teamKey(target)]: true }
  // 从链接直接进入其他组的患者时，同时展开该组，让选中项可见
  const current = teams.find((g) => g.patients.some((p) => p.peopleId === selectedPeopleId.value))
  if (current) expandedTeams.value[teamKey(current)] = true
}

watch([query, unreadOnly], () => {
  filterCollapsed.value = {}
})

function onTabFocusOut(event: FocusEvent) {
  const list = event.currentTarget as HTMLElement
  if (event.relatedTarget instanceof Node && list.contains(event.relatedTarget)) return
  tabPointerFocus.value = false
}

function badgeText(n: number) {
  return n > 99 ? '99+' : String(n)
}

const selfStaffId = getStaffId()

/** 会话为机构内共享：本人发送标「我」，同事发送标其姓名 */
function previewText(p: PatientItem) {
  const text = p.lastMessagePreview || ''
  if (!text || (p.lastSenderType || '').toUpperCase() !== 'STAFF') return text
  if (selfStaffId && p.lastSenderStaffId === selfStaffId) return `我：${text}`
  return `${p.lastSenderName?.trim() || '同事'}：${text}`
}

function taskTitle(t: FocusTask) {
  return t.summary || t.taskTypeLabel
}

function taskHint(t: FocusTask) {
  if (!t.summary || t.summary.includes(t.taskTypeLabel)) return taskTitle(t)
  return `${t.taskTypeLabel}：${t.summary}`
}

function showAllUnread() {
  keyword.value = ''
  listMode.value = 'recent'
  unreadOnly.value = true
}

async function fetchData<T>(path: string): Promise<T> {
  const res = await api<{ data: T }>(`/api/b/v1${path}`)
  return res.data
}

/** 无未读且有历史会话时直接打开最近一条；有未读则停在待回复卡片，避免自动标已读 */
function autoOpenLatest() {
  if (disposed || route.path !== '/workspace/care-chat' || selectedPeopleId.value) return
  if (unreadCount.value > 0) return
  const latest = recentConversations.value[0]
  // replace 避免返回键回到入口后又被自动打开
  if (latest) void router.replace(`/workspace/care-chat/${latest.peopleId}`)
}

async function loadInbox(silent = false) {
  const seq = ++inboxSeq
  if (!silent) loading.value = true
  try {
    const data = await fetchData<Inbox>('/care-chat/inbox')
    if (seq !== inboxSeq) return
    inbox.value = data
    inboxError.value = false
    initExpandedTeams()
    autoOpenLatest()
    void refreshMenuUnread()
  } catch (e) {
    if (seq !== inboxSeq) return
    if (!inbox.value) inboxError.value = true
    else autoOpenLatest()
    if (!silent) ElMessage.error(e instanceof Error ? e.message : '加载沟通列表失败')
  } finally {
    if (!silent) loading.value = false
  }
}

async function loadLookups() {
  const [staff, dict] = await Promise.allSettled([
    fetchData<Array<{ staffId: string; gender?: string | null; roles?: string[] }>>('/org-staff'),
    fetchData<Array<{ dictCode: string; content?: string }>>('/dict?dictType=OPTION&parentCode=metricType'),
  ])
  if (staff.status === 'fulfilled') {
    staffAvatars.value = Object.fromEntries(
      (staff.value || []).map((s) => [s.staffId, getStaffDefaultAvatar(s.roles, s.gender)]),
    )
  }
  if (dict.status === 'fulfilled') {
    metricDict.value = Object.fromEntries((dict.value || []).map((d) => [d.dictCode, d.content]))
  }
}

function resetSummary() {
  focus.value = null
  brief.value = null
  team.value = null
  slots.value = []
  plan.value = null
  adherence.value = null
  focusError.value = false
  planError.value = false
  tasksExpanded.value = false
}

function valueOf<T>(r: PromiseSettledResult<T>): T | null {
  return r.status === 'fulfilled' ? r.value ?? null : null
}

async function loadSummary(peopleId: string) {
  const seq = ++summarySeq
  focusLoading.value = true
  focusError.value = false
  const base = `/patients/${peopleId}`
  const [f, b, m, c, a] = await Promise.allSettled([
    fetchData<Focus>(`/cockpit/focus/${peopleId}`),
    fetchData<PatientBrief>(base),
    fetchData<MetricSlot[]>(`${base}/metrics/latest`),
    fetchData<CarePlanBundle>(`${base}/care-plan`),
    fetchData<AdherenceDetail>(`${base}/adherence?days=7`),
  ])
  if (seq !== summarySeq) return
  const teamId = valueOf(b)?.careTeamId || valueOf(f)?.careTeamId
  const t = teamId ? await fetchData<CareTeamBrief>(`/care-teams/${teamId}`).catch(() => null) : null
  if (seq !== summarySeq) return
  focus.value = valueOf(f)
  brief.value = valueOf(b)
  team.value = t
  slots.value = valueOf(m) ?? []
  plan.value = valueOf(c)
  adherence.value = valueOf(a)
  focusError.value = f.status === 'rejected' && b.status === 'rejected'
  planError.value = f.status === 'rejected' || c.status === 'rejected'
  focusLoading.value = false
}

/** 入档后静默刷新右栏指标与待办，不遮罩整栏 */
async function refreshAfterExtract(peopleId: string) {
  if (peopleId !== selectedPeopleId.value) return
  if (focusLoading.value) {
    void loadSummary(peopleId)
    return
  }
  const seq = ++summarySeq
  const base = `/patients/${peopleId}`
  const [f, m, a] = await Promise.allSettled([
    fetchData<Focus>(`/cockpit/focus/${peopleId}`),
    fetchData<MetricSlot[]>(`${base}/metrics/latest`),
    fetchData<AdherenceDetail>(`${base}/adherence?days=7`),
  ])
  if (seq !== summarySeq) return
  if (f.status === 'fulfilled') focus.value = f.value
  if (m.status === 'fulfilled') slots.value = m.value ?? []
  else ElMessage.warning('指标刷新失败，请稍后刷新页面查看')
  if (a.status === 'fulfilled') adherence.value = a.value
}

function refreshAll() {
  void loadInbox()
  if (selectedPeopleId.value) void loadSummary(selectedPeopleId.value)
}

function selectPatient(p: PatientItem) {
  if (p.peopleId === selectedPeopleId.value) return
  void router.push(`/workspace/care-chat/${p.peopleId}`)
}

function onChatRead(peopleId: string) {
  // 先在本地清零，徽章立即消失，再以服务端结果校准
  if (inbox.value) {
    let cleared = 0
    for (const g of inbox.value.groups) {
      for (const p of g.patients) {
        if (p.peopleId !== peopleId) continue
        cleared = p.staffUnreadCount
        g.unreadCount = Math.max(0, g.unreadCount - cleared)
        p.staffUnreadCount = 0
      }
    }
    for (const p of inbox.value.recent) if (p.peopleId === peopleId) p.staffUnreadCount = 0
    if (cleared) {
      inbox.value.totalUnread = Math.max(0, inbox.value.totalUnread - cleared)
      inbox.value.patientWithUnread = Math.max(0, inbox.value.patientWithUnread - 1)
    }
  }
  scheduleInboxReload()
}

async function toggleWatch() {
  const id = selectedPeopleId.value
  if (!id || !brief.value || watching.value) return
  const wasWatched = watched.value
  watching.value = true
  try {
    const res = await api<{ data: PatientBrief }>(`/api/b/v1/patients/${id}/watch`, {
      method: wasWatched ? 'DELETE' : 'POST',
    })
    if (brief.value && selectedPeopleId.value === id) {
      brief.value = { ...brief.value, watched: !!res.data?.watched }
    }
    ElMessage.success(wasWatched ? '已取消重点关注' : '已加入重点关注')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '操作失败')
  } finally {
    watching.value = false
  }
}

function onAgentVisible(v: boolean) {
  agentVisible.value = v
  if (!v) chatRef.value?.consumeAgentDraft()
}

function onAgentUpdated() {
  const id = selectedPeopleId.value
  if (!id) return
  emitAgentCarePlanUpdated(id)
  void loadSummary(id)
}

function goArchive() {
  if (focus.value?.archivePath) void router.push(focus.value.archivePath)
  else goPatientPath('/archive')
}

function goDetail() {
  if (!selectedPeopleId.value) return
  void router.push({
    path: `/workspace/patients/${selectedPeopleId.value}/persona`,
    query: patientName.value ? { name: patientName.value } : undefined,
  })
}

function goPatientPath(suffix: string) {
  if (!selectedPeopleId.value) return
  void router.push(`/workspace/patients/${selectedPeopleId.value}${suffix}`)
}

function openTodoTask(task: FocusTask) {
  const paths: Record<string, string> = {
    REPORT_REVIEW: '/health-reports',
    PLAN_CREATE: '/care-plan',
    PLAN_REVIEW: '/care-plan',
    FOLLOW_UP: '/followups',
    METRIC_ALERT: '/followups',
    EXERCISE_ALERT: '/exercise',
    MED_FEEDBACK: '/medications',
    MED_VERIFY: '/medications',
    ASSESSMENT_ESCALATION: '/assessments',
  }
  if (task.taskType === 'TEAM_ASSIGN') {
    void router.push('/workspace/tasks?pool=MINE&taskType=TEAM_ASSIGN')
    return
  }
  const path = paths[task.taskType]
  if (path) goPatientPath(path)
  else void router.push('/workspace/tasks')
}

watch(
  selectedPeopleId,
  (id) => {
    summarySeq++
    resetSummary()
    focusLoading.value = false
    agentVisible.value = false
    if (inbox.value) {
      // 从会话回到入口时先取最新未读，再决定是否自动打开
      if (id) scheduleInboxReload()
      else void loadInbox(true)
    }
    if (id) void loadSummary(id)
  },
  { immediate: true },
)

onMounted(async () => {
  void loadLookups()
  await loadInbox()
  if (disposed) return
  stopInboxPoll = startVisiblePoll(() => void loadInbox(true), 60_000)
  unsubSse = subscribeCareChatEvent((ev: CareChatSseEvent) => {
    if (ev.type === 'message' || ev.type === 'read' || ev.type === 'unread') {
      scheduleInboxReload()
    }
  })
})

onBeforeUnmount(() => {
  disposed = true
  compactMq.removeEventListener('change', onCompactChange)
  headObserver.disconnect()
  summarySeq++
  scheduleInboxReload.cancel()
  stopInboxPoll?.()
  stopInboxPoll = null
  unsubSse?.()
  unsubSse = null
})
</script>

<template>
  <div class="care-chat-page" :class="{ selected: !!selectedPeopleId, 'summary-off': summaryCollapsed }">
    <aside class="panel inbox" aria-label="会话列表">
      <div class="inbox-top">
        <div class="inbox-head">
          <h1>患者沟通</h1>
          <span v-if="unreadCount > 0" class="unread-pill">{{ unreadCount }} 条未读</span>
          <button
            type="button"
            class="refresh-btn"
            :class="{ spinning: loading }"
            :disabled="loading"
            aria-label="刷新会话列表"
            title="刷新"
            @click="refreshAll"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M20 11a8 8 0 0 0-14.3-4.3L4 9M4 4v5h5M4 13a8 8 0 0 0 14.3 4.3L20 15M20 20v-5h-5" />
            </svg>
          </button>
        </div>

        <label v-if="!noTeam" class="search">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true">
            <circle cx="11" cy="11" r="6.5" />
            <path d="M16 16l4 4" />
          </svg>
          <input
            v-model="keyword"
            type="search"
            placeholder="搜索患者姓名或健管组…"
            aria-label="搜索患者姓名或健管组"
          />
        </label>

        <div
          v-if="!noTeam"
          class="tab-list"
          :class="{ 'pointer-focus': tabPointerFocus }"
          role="tablist"
          aria-label="会话分组方式"
          @pointerdown="tabPointerFocus = true"
          @keydown="tabPointerFocus = false"
          @focusout="onTabFocusOut"
        >
          <button
            type="button"
            role="tab"
            :aria-selected="listMode === 'recent'"
            :class="{ on: listMode === 'recent' }"
            @click="listMode = 'recent'"
          >
            最近沟通 <em>{{ recentConversations.length }}</em>
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="listMode === 'teams'"
            :class="{ on: listMode === 'teams' }"
            @click="listMode = 'teams'"
          >
            按健管组
          </button>
        </div>
      </div>

      <div v-if="!noTeam" class="filter-row">
        <span>{{ unreadOnly ? '未读会话' : '全部会话' }}</span>
        <button
          type="button"
          class="filter-pill"
          :class="{ on: unreadOnly }"
          :aria-pressed="unreadOnly"
          @click="unreadOnly = !unreadOnly"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path v-if="unreadOnly" d="m5 12.5 4.5 4.5L19 7.5" />
            <path v-else d="M4 5h16l-6 7.5V19l-4-2v-4.5z" />
          </svg>
          仅看未读
        </button>
      </div>

      <div v-loading="loading && !inbox" class="inbox-list">
        <div v-if="inboxError" class="list-empty">
          <p>会话列表加载失败</p>
          <button type="button" class="soft-btn" @click="refreshAll">重新加载</button>
        </div>
        <div v-else-if="noTeam" class="list-empty no-team">
          <span class="no-team-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="9" cy="8" r="3.2" />
              <path d="M3.5 19a5.5 5.5 0 0 1 11 0M16 5.2a3.2 3.2 0 0 1 0 5.6M17.5 14a5.5 5.5 0 0 1 3 5" />
            </svg>
          </span>
          <p>您暂未加入健管组，可前往<span class="nowrap">「健管组」</span>创建或加入后开始患者沟通</p>
          <button type="button" class="soft-btn" @click="router.push('/workspace/care-teams')">前往健管组</button>
        </div>
        <div v-else-if="inbox && !listSections.length" class="list-empty">
          <p>{{ listEmptyText }}</p>
          <button
            v-if="listMode === 'recent' && !query && !unreadOnly && allPatients.length"
            type="button"
            class="soft-btn"
            @click="listMode = 'teams'"
          >按健管组查看患者</button>
        </div>

        <section v-for="sec in listSections" :key="sec.key" class="group">
          <button
            v-if="sec.group"
            type="button"
            class="group-head"
            :aria-expanded="!isCollapsed(sec.group)"
            @click="toggleTeam(sec.group)"
          >
            <svg class="caret" :class="{ open: !isCollapsed(sec.group) }" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="m9 6 6 6-6 6" />
            </svg>
            <strong :title="sec.group.careTeamName">{{ sec.group.careTeamName }}</strong>
            <span class="group-count">{{ sec.group.patientCount }}</span>
            <span
              v-if="sec.group.unreadCount > 0 && isCollapsed(sec.group)"
              class="badge group-unread"
              :title="`${sec.group.unreadCount} 条未读`"
              :aria-label="`${sec.group.unreadCount} 条未读`"
            >{{ badgeText(sec.group.unreadCount) }}</span>
          </button>
          <div v-show="!sec.group || !isCollapsed(sec.group)" class="patients">
            <button
              v-for="p in sec.patients"
              :key="p.peopleId"
              type="button"
              class="patient"
              :class="{ active: selectedPeopleId === p.peopleId, unread: p.staffUnreadCount > 0 }"
              :aria-current="selectedPeopleId === p.peopleId ? 'true' : undefined"
              :title="!sec.group && p.careTeamName ? `${p.displayName} · ${p.careTeamName}` : undefined"
              @click="selectPatient(p)"
            >
              <img class="avatar" :src="patientAvatar(p.gender, p.birthday)" alt="" loading="lazy" />
              <span class="patient-body">
                <span class="line">
                  <span class="name">{{ p.displayName || '-' }}</span>
                  <span class="time">{{ formatChatTime(p.lastMessageAt) }}</span>
                </span>
                <span class="line">
                  <span class="preview">{{ previewText(p) || '暂无消息' }}</span>
                  <span
                    v-if="p.staffUnreadCount > 0"
                    class="badge"
                    :aria-label="`${p.staffUnreadCount} 条未读`"
                  >{{ badgeText(p.staffUnreadCount) }}</span>
                </span>
              </span>
            </button>
          </div>
        </section>
      </div>
    </aside>

    <section
      v-if="!selectedPeopleId"
      v-loading="!inboxError && (!inbox || (unreadCount === 0 && recentConversations.length > 0))"
      class="panel stage"
      :aria-label="unreadCount > 0 ? '待回复概览' : '沟通概览'"
    >
      <div v-if="inbox && unreadCount > 0" class="pending-card">
        <header class="pending-head">
          <span class="pending-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M20 12a8 8 0 0 1-11.6 7.1L4 20l1-4.2A8 8 0 1 1 20 12z" />
              <path d="M8.5 12h.01M12 12h.01M15.5 12h.01" stroke-width="2.4" />
            </svg>
          </span>
          <div>
            <h2>待回复消息 ({{ unreadCount }})</h2>
            <p>点击以下患者或左侧会话开始回复，避免遗漏消息</p>
          </div>
        </header>
        <div class="pending-list">
          <button
            v-for="p in pendingPatients"
            :key="p.peopleId"
            type="button"
            class="pending-item"
            :aria-label="`回复 ${p.displayName}`"
            @click="selectPatient(p)"
          >
            <img class="avatar" :src="patientAvatar(p.gender, p.birthday)" alt="" />
            <span class="patient-body">
              <span class="line start">
                <span class="name">{{ p.displayName || '-' }}</span>
                <span class="time">{{ formatChatTime(p.lastMessageAt) }}</span>
              </span>
              <span class="line">
                <span class="preview">{{ previewText(p) || '-' }}</span>
              </span>
            </span>
            <span class="reply-btn" aria-hidden="true">回复</span>
          </button>
        </div>
        <button v-if="morePending > 0" type="button" class="pending-more" @click="showAllUnread">
          在左侧查看其余 {{ morePending }} 位患者的未读消息
        </button>
      </div>

      <div v-else-if="inbox && !recentConversations.length" class="empty-card">
        <span class="stage-mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M20 12a8 8 0 0 1-11.6 7.1L4 20l1-4.2A8 8 0 1 1 20 12z" />
            <path d="M8.5 12h.01M12 12h.01M15.5 12h.01" stroke-width="2.4" />
          </svg>
        </span>
        <h2>暂无沟通记录</h2>
        <p v-if="noTeam">加入健管组后，这里会显示组内患者的沟通消息</p>
        <p v-else-if="!allPatients.length">有患者加入健管组后，可在左侧选择患者发起首次沟通</p>
        <p v-else>可切换到左侧「按健管组」选择患者发起首次沟通</p>
      </div>
      <div v-else-if="inboxError" class="stage-empty">
        <p>暂时无法获取未读消息</p>
        <button type="button" class="soft-btn" @click="refreshAll">重新加载</button>
      </div>
    </section>

    <template v-else>
      <section class="panel detail" aria-label="对话工作区">
        <header class="chat-head" :class="{ compact: compactHead }">
          <img class="avatar head-avatar" :src="selectedAvatar" alt="" />
          <div v-if="compactHead" class="chat-id">
            <div class="chat-id-line">
              <h2 :title="patientName">{{ patientName || '-' }}</h2>
              <template v-if="patientMeta">
                <i aria-hidden="true">·</i>
                <span class="chat-meta">{{ patientMeta }}</span>
              </template>
              <i aria-hidden="true">·</i>
              <span class="chat-meta chat-id-team" :title="teamName || undefined">{{ teamName || '未入组' }}</span>
            </div>
            <div v-if="healthTags.length" ref="headTagsRef" class="chat-tags">
              <span
                v-for="tag in headTags"
                :key="tag.key"
                class="health-tag"
                :class="tag.tone"
                :title="tag.title"
              >{{ tag.text }}</span>
              <el-tooltip
                v-if="hiddenHeadTags"
                placement="bottom-start"
                effect="light"
                :show-arrow="false"
                :offset="6"
                popper-class="care-chat-tags-popper"
              >
                <template #content>
                  <div class="all-tags">
                    <span
                      v-for="tag in healthTags"
                      :key="tag.key"
                      class="health-tag"
                      :class="tag.tone"
                    >{{ tag.text }}</span>
                  </div>
                </template>
                <span class="health-tag more" tabindex="0" :aria-label="`查看全部 ${healthTags.length} 个健康标签`">+{{ hiddenHeadTags }}</span>
              </el-tooltip>
              <span ref="headMeasureRef" class="chat-tags-measure" aria-hidden="true">
                <span v-for="tag in healthTags.slice(0, HEAD_TAG_LIMIT)" :key="tag.key" class="health-tag">{{ tag.text }}</span>
                <span class="health-tag more">+{{ healthTags.length }}</span>
              </span>
            </div>
          </div>
          <div v-else class="chat-id">
            <h2 :title="patientName">{{ patientName || '-' }}</h2>
            <span v-if="patientMeta" class="chat-meta">{{ patientMeta }}</span>
            <span v-if="healthTags.length" class="chat-tags">
              <span
                v-for="tag in healthTags.slice(0, 3)"
                :key="tag.key"
                class="health-tag"
                :class="tag.tone"
                :title="tag.title"
              >{{ tag.text }}</span>
            </span>
            <i class="chat-break" aria-hidden="true" />
            <div class="chat-team">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <circle cx="9" cy="8" r="3.2" />
                <path d="M3.5 19a5.5 5.5 0 0 1 11 0M16 5.2a3.2 3.2 0 0 1 0 5.6M17.5 14a5.5 5.5 0 0 1 3 5" />
              </svg>
              <span>{{ teamName || '未入组' }}</span>
            </div>
          </div>
          <div class="chat-actions">
            <button
              type="button"
              class="extract-btn"
              title="从患者最近几条消息中提取指标并写入档案"
              @click="chatRef?.extractRecent()"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M12 4v10M8 10l4 4 4-4M5 15v3a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-3" />
              </svg>
              提取入档
            </button>
            <button v-if="canAskAgent" type="button" class="agent-btn" @click="agentVisible = true">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 3.5v3M17 5h3M18.5 17v3M17 18.5h3" />
              </svg>
              问 AI 助手
            </button>
            <button type="button" class="archive-btn" @click="goArchive">完整档案 ›</button>
            <button
              v-if="summaryCollapsed"
              ref="expandBtn"
              type="button"
              class="expand-btn"
              aria-expanded="false"
              @click="setSummaryCollapsed(false)"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="3" y="4" width="18" height="16" rx="3" />
                <path d="M15 4v16M10.5 9.5 8 12l2.5 2.5" />
              </svg>
              展开档案
            </button>
          </div>
        </header>

        <PatientChatView
          :key="selectedPeopleId"
          ref="chatRef"
          workspace
          :people-id="selectedPeopleId"
          :patient-avatar="selectedAvatar"
          :staff-avatars="staffAvatars"
          :metric-dict="metricDict"
          @read="onChatRead(selectedPeopleId)"
          @sent="scheduleInboxReload()"
          @extracted="refreshAfterExtract(selectedPeopleId)"
        />
      </section>

      <aside v-show="!summaryCollapsed" v-loading="focusLoading" class="panel summary" aria-label="患者档案摘要">
        <header class="summary-head">
          <h2>患者档案</h2>
          <button
            ref="collapseBtn"
            type="button"
            class="collapse-summary"
            aria-label="收起档案"
            aria-expanded="true"
            title="收起档案"
            @click="setSummaryCollapsed(true)"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <rect x="3" y="4" width="18" height="16" rx="3" />
              <path d="M15 4v16M8 9.5l2.5 2.5L8 14.5" />
            </svg>
          </button>
          <button type="button" class="link-btn" @click="goDetail">查看全部 ›</button>
        </header>

        <div v-if="focusError" class="list-empty">
          <p>患者档案加载失败</p>
          <button type="button" class="soft-btn" @click="loadSummary(selectedPeopleId)">重新加载</button>
        </div>

        <div v-else class="summary-body">
          <div class="summary-content">
          <section class="block">
            <h3>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true">
                <circle cx="12" cy="8" r="3.6" />
                <path d="M5 20a7 7 0 0 1 14 0" />
              </svg>
              基础画像
            </h3>
            <div class="profile-card">
              <img class="avatar" :src="selectedAvatar" alt="" />
              <div class="profile-id">
                <div class="profile-name">
                  <b :title="patientName">{{ patientName || '-' }}</b>
                  <span>{{ patientMeta || '-' }}</span>
                </div>
                <p>主责健管师：{{ managerName || '-' }}</p>
              </div>
            </div>
            <dl class="kv">
              <div>
                <dt>所属健管组</dt>
                <dd :class="{ unset: !teamName }">{{ teamName || '未分组' }}</dd>
              </div>
              <div>
                <dt>主责医生</dt>
                <dd :class="{ unset: !doctorName }">{{ doctorName || '未指定' }}</dd>
              </div>
              <div>
                <dt>健康标签</dt>
                <dd v-if="healthTags.length" class="kv-tags">
                  <span
                    v-for="tag in healthTags.slice(0, TAG_LIMIT)"
                    :key="tag.key"
                    class="health-tag"
                    :class="tag.tone"
                    :title="tag.title"
                  >{{ tag.text }}</span>
                  <el-tooltip
                    v-if="healthTags.length > TAG_LIMIT"
                    placement="bottom-end"
                    effect="light"
                    :show-arrow="false"
                    :offset="6"
                    popper-class="care-chat-tags-popper"
                  >
                    <template #content>
                      <div class="all-tags">
                        <span
                          v-for="tag in healthTags"
                          :key="tag.key"
                          class="health-tag"
                          :class="tag.tone"
                        >{{ tag.text }}</span>
                      </div>
                    </template>
                    <span class="health-tag more" tabindex="0" :aria-label="`查看全部 ${healthTags.length} 个健康标签`">+{{ healthTags.length - TAG_LIMIT }}</span>
                  </el-tooltip>
                </dd>
                <dd v-else class="dash">-</dd>
              </div>
            </dl>
          </section>

          <section class="block">
            <h3>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M3 12h4l2.5-6 4 12 2.5-6h5" />
              </svg>
              近期关键指标
            </h3>
            <div class="metrics">
              <button
                v-for="m in metricCards"
                :key="m.key"
                type="button"
                class="metric"
                :title="m.hint || undefined"
                @click="goPatientPath(m.path)"
              >
                <span class="metric-label">
                  <span>{{ m.label }}</span>
                  <em v-if="m.flag">{{ m.flag }}</em>
                </span>
                <span class="metric-value" :class="{ dash: m.value === '-' }">
                  <b>{{ m.value }}</b><small v-if="m.unit">{{ m.unit }}</small>
                </span>
                <span v-if="m.sub" class="metric-sub">{{ m.sub }}</span>
              </button>
            </div>
          </section>

          <section class="block">
            <h3>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="5" y="4.5" width="14" height="16" rx="2.5" />
                <path d="M9 4.5V3.5h6v1M9 11h6M9 15h4" />
              </svg>
              当前方案与待办
            </h3>
            <div v-if="activePlan || openTasks.length" class="todo-list">
              <button v-if="activePlan" type="button" class="todo plan" :title="activePlan.title" @click="goPatientPath('/care-plan')">
                <span class="todo-body">
                  <span class="todo-title">{{ activePlan.title }}</span>
                  <span v-if="activePlan.meta" class="todo-meta">{{ activePlan.meta }}</span>
                </span>
                <span class="todo-state">进行中</span>
              </button>
              <button
                v-for="t in visibleTasks"
                :key="t.id"
                type="button"
                class="todo"
                :class="{ overdue: t.overdue }"
                :title="taskHint(t)"
                @click="openTodoTask(t)"
              >
                <span class="todo-body">
                  <span class="todo-title">{{ taskTitle(t) }}</span>
                </span>
                <span class="todo-state">{{ t.overdue ? '已超期' : '待处理' }}</span>
              </button>
              <button
                v-if="openTasks.length > TASK_LIMIT"
                type="button"
                class="link-btn todo-more"
                :aria-expanded="tasksExpanded"
                @click="tasksExpanded = !tasksExpanded"
              >{{ tasksExpanded ? '收起' : `展开其余 ${openTasks.length - TASK_LIMIT} 项待办` }}</button>
            </div>
            <p v-else-if="!focusLoading && !planError" class="block-empty">暂无进行中方案或待办</p>
            <p v-if="planError" class="block-empty">
              部分方案或待办加载失败
              <button type="button" class="link-btn" @click="loadSummary(selectedPeopleId)">重试</button>
            </p>
          </section>
          </div>

          <footer class="quick-actions">
            <button type="button" class="quick-btn primary" @click="goPatientPath('/followups')">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="4" y="5" width="16" height="15" rx="2.5" />
                <path d="M4 10h16M8.5 3v4M15.5 3v4" />
              </svg>
              随访记录
            </button>
            <button
              type="button"
              class="quick-btn"
              :class="{ on: watched }"
              :disabled="!brief || watching"
              :aria-pressed="watched"
              :title="watched ? '点击取消重点关注' : undefined"
              @click="toggleWatch"
            >
              <svg viewBox="0 0 24 24" :fill="watched ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" aria-hidden="true">
                <path d="m12 3.8 2.5 5.1 5.6.8-4 4 .9 5.6-5-2.7-5 2.7.9-5.6-4-4 5.6-.8z" />
              </svg>
              {{ watched ? '已重点关注' : '标记重点关注' }}
            </button>
          </footer>
        </div>
      </aside>

      <AgentDrawer
        v-if="canAskAgent"
        :visible="agentVisible"
        :people-id="selectedPeopleId"
        @update:visible="onAgentVisible"
        @care-plan-updated="onAgentUpdated"
      />
    </template>
  </div>
</template>

<style scoped>
.care-chat-page {
  --inbox-w: 316px;
  --summary-w: 312px;
  display: grid;
  grid-template-columns: var(--inbox-w) minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  gap: 14px;
  box-sizing: border-box;
  width: 100%;
  height: 100%;
  min-height: 0;
  padding: 14px 24px 16px;
  overflow: hidden;
  background: #f4f7fb;
  color: #1e293b;
}

.care-chat-page.selected {
  grid-template-columns: var(--inbox-w) minmax(0, 1fr) var(--summary-w);
}

.care-chat-page.selected.summary-off {
  grid-template-columns: var(--inbox-w) minmax(0, 1fr);
}

.care-chat-page ::selection {
  background: #dbeafe;
}

.care-chat-page button {
  font-family: inherit;
  cursor: pointer;
}

.care-chat-page button:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.panel {
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.8);
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 8px 28px rgba(15, 23, 42, 0.04);
}

.avatar {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 50%;
  object-fit: cover;
  background: #eaf1fb;
}

/* 左栏 */
.inbox-top {
  display: flex;
  flex: none;
  flex-direction: column;
  gap: 12px;
  padding: 16px 16px 12px;
  /* 渐变在搜索框上方收尾，让无边框的浅色搜索框能显出轮廓 */
  background: linear-gradient(180deg, #f3f8ff 0, #ffffff 60px);
}

.inbox-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 32px;
}

.inbox-head h1 {
  margin: 0;
  color: #0f172a;
  font-size: 18px;
  font-weight: 700;
  line-height: 1.3;
  white-space: nowrap;
}

.unread-pill {
  padding: 3px 9px;
  border-radius: 999px;
  background: #fff1f2;
  color: #e11d48;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.3;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.refresh-btn {
  display: grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  margin-left: auto;
  padding: 0;
  border: 1px solid #e2eaf5;
  border-radius: 10px;
  background: #f8fafc;
  color: #475569;
  transition: background-color 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}

.refresh-btn:hover {
  border-color: #bfdbfe;
  background: #eff6ff;
  color: #2563eb;
}

.refresh-btn svg {
  width: 16px;
  height: 16px;
}

.refresh-btn.spinning svg {
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.search {
  display: flex;
  align-items: center;
  gap: 6px;
  box-sizing: border-box;
  height: 38px;
  padding: 0 12px;
  border: 1px solid transparent;
  border-radius: 12px;
  background: #f3f6fb;
  color: #64748b;
  transition: border-color 0.15s ease, background-color 0.15s ease, box-shadow 0.15s ease;
}

.search:focus-within {
  border-color: #3b82f6;
  background: #fff;
  box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.16);
}

.search svg {
  width: 15px;
  height: 15px;
  flex: none;
}

.search input {
  width: 100%;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: #1e293b;
  caret-color: #2563eb;
  font: inherit;
  font-size: 13px;
}

.search input::placeholder {
  color: #64748b;
}

.tab-list {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 5px;
  padding: 4px;
  border: 1px solid #d9e4f2;
  border-radius: 12px;
  background: #edf2f9;
  box-shadow: inset 0 1px 2px rgba(15, 23, 42, 0.04);
}

.tab-list button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 34px;
  padding: 0 8px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: #334155;
  font-size: 14px;
  font-weight: 500;
  white-space: nowrap;
  transition: background-color 0.15s ease;
}

.tab-list button:hover {
  background: rgba(255, 255, 255, 0.85);
}

.tab-list button.on,
.tab-list button.on:hover {
  background: linear-gradient(135deg, #2563eb, #3b82f6);
  color: #fff;
  font-weight: 600;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.26);
}

.care-chat-page .tab-list.pointer-focus button:focus {
  outline: none;
}

.tab-list em {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  border-radius: 999px;
  background: #e2e8f0;
  color: #475569;
  font-style: normal;
  font-size: 12px;
  font-weight: 650;
  line-height: 1;
}

.tab-list button.on em {
  background: rgba(255, 255, 255, 0.22);
  color: #fff;
}

.filter-row {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  padding: 2px 16px 10px;
  border-bottom: 1px solid #eef2f7;
  color: #94a3b8;
  font-size: 12px;
  font-weight: 400;
}

.filter-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 10px;
  border: 1px solid #dbe4f0;
  border-radius: 999px;
  background: #f8fafc;
  color: #475569;
  font-size: 12.5px;
  font-weight: 400;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}

.filter-pill svg {
  width: 13px;
  height: 13px;
}

.filter-pill:hover {
  border-color: #bfdbfe;
  background: #f1f6ff;
  color: #2563eb;
}

.filter-pill.on,
.filter-pill.on:hover {
  border-color: #bfdbfe;
  background: #eff6ff;
  color: #2563eb;
  font-weight: 600;
}

.inbox-list {
  flex: 1;
  min-height: 0;
  padding: 10px 10px 12px;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior: contain;
}

.list-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 48px 16px;
  color: #64748b;
  font-size: 13.5px;
  text-align: center;
}

.list-empty p {
  margin: 0;
}

.no-team {
  gap: 14px;
  padding: 40px 16px;
}

.no-team p {
  line-height: 1.7;
  text-wrap: balance;
}

.no-team .nowrap {
  white-space: nowrap;
}

.no-team-mark {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: 14px;
  background: #f1f6fd;
  color: #5b8def;
}

.no-team-mark svg {
  width: 22px;
  height: 22px;
}

.soft-btn {
  height: 32px;
  padding: 0 16px;
  border: 1px solid #bfdbfe;
  border-radius: 999px;
  background: #eff6ff;
  color: #2563eb;
  font-size: 13px;
  font-weight: 600;
}

.soft-btn:hover {
  background: #e0edff;
}

.group + .group {
  margin-top: 8px;
}

.group-head {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  height: 34px;
  padding: 0 8px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: #64748b;
  text-align: left;
}

.group-head:hover {
  background: #f4f7fb;
}

.group-head strong {
  min-width: 0;
  overflow: hidden;
  color: #334155;
  font-size: 13.5px;
  font-weight: 650;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.caret {
  width: 14px;
  height: 14px;
  flex: none;
  transition: transform 0.16s ease;
}

.caret.open {
  transform: rotate(90deg);
}

.group-count {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.badge.group-unread {
  min-width: 18px;
  height: 18px;
  margin-left: 2px;
  padding: 0 5px;
  font-size: 11.5px;
  line-height: 18px;
}

.patients {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.patient,
.pending-item {
  display: flex;
  align-items: center;
  gap: 10px;
  box-sizing: border-box;
  width: 100%;
  padding: 10px 9px;
  border: 1px solid transparent;
  border-radius: 14px;
  background: transparent;
  color: inherit;
  text-align: left;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}

.patient {
  position: relative;
  flex: none;
  gap: 12px;
  padding: 13px 14px;
  transition: background-color 0.15s ease, border-color 0.15s ease, box-shadow 0.15s ease;
}

.patient .avatar {
  width: 44px;
  height: 44px;
}

.patient .patient-body {
  gap: 3px;
}

/* 相邻未选中行之间的内缩分隔线，从姓名起始处开始 */
.patient:not(.active) + .patient:not(.active)::before {
  content: '';
  position: absolute;
  top: -3px;
  left: 70px;
  right: 14px;
  border-top: 1px solid #f1f5f9;
  pointer-events: none;
}

.patient:hover {
  background: #f4f8ff;
}

.pending-item:hover {
  background: #edf4ff;
}

.patient.active,
.patient.active:hover {
  border-color: #d6e6ff;
  background: #edf4ff;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.08);
}

.care-chat-page .patient:focus-visible,
.care-chat-page .group-head:focus-visible {
  outline-offset: -2px;
}

.patient-body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
  min-height: 20px;
}

.line.start {
  justify-content: flex-start;
}

.name {
  min-width: 0;
  overflow: hidden;
  color: #1e293b;
  font-size: 14.5px;
  font-weight: 600;
  line-height: 20px;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.patient .name,
.pending-item .name {
  color: #0f172a;
  font-weight: 700;
}

.patient .name {
  font-size: 15px;
  line-height: 22px;
}

.patient.active .name {
  color: #1d4ed8;
}

.time {
  flex: none;
  color: #64748b;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.patient .time {
  color: #94a3b8;
  font-size: 11.5px;
}

.preview {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  color: #64748b;
  font-size: 13px;
  line-height: 20px;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.pending-item .preview {
  color: #475569;
}

.patient.unread .preview {
  color: #1e293b;
  font-weight: 500;
}

.badge {
  box-sizing: border-box;
  flex: none;
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  border-radius: 999px;
  background: #e11d48;
  color: #fff;
  font-size: 12px;
  font-weight: 650;
  line-height: 20px;
  text-align: center;
  font-variant-numeric: tabular-nums;
}

/* 未选中态 */
.stage {
  padding: 24px;
  overflow-y: auto;
  background:
    radial-gradient(60% 50% at 50% 45%, #f1f6ff 0%, rgba(255, 255, 255, 0) 100%),
    #fff;
}

.pending-card {
  flex: none;
  box-sizing: border-box;
  width: 100%;
  max-width: 520px;
  margin: auto;
  overflow: hidden;
  border: 1px solid #e3edf9;
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 16px 40px rgba(37, 99, 235, 0.08);
}

.pending-head {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 20px 22px;
  background: linear-gradient(110deg, #ebf4ff 0%, #f7fbff 50%, #f1fbf8 100%);
}

.pending-mark {
  display: grid;
  place-items: center;
  flex: none;
  box-sizing: border-box;
  width: 46px;
  height: 46px;
  border: 1px solid #e2ecfb;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 6px 16px rgba(37, 99, 235, 0.08);
  color: #2563eb;
}

.pending-mark svg {
  width: 24px;
  height: 24px;
}

.pending-head h2 {
  margin: 0;
  color: #0f172a;
  font-size: 18px;
  font-weight: 700;
  line-height: 1.3;
}

.pending-head p {
  margin: 4px 0 0;
  color: #475569;
  font-size: 13.5px;
  line-height: 1.5;
}

.pending-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 10px;
}

.pending-item {
  gap: 12px;
  padding: 10px 12px;
}

.reply-btn {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 30px;
  padding: 0 16px;
  border: 1px solid #dbeafe;
  border-radius: 999px;
  background: #fff;
  color: #2563eb;
  font-size: 13px;
  font-weight: 650;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}

.pending-item:hover .reply-btn,
.pending-item:focus-visible .reply-btn {
  border-color: #93c5fd;
  background: #eff6ff;
}

.pending-more {
  display: block;
  width: 100%;
  padding: 12px;
  border: 0;
  border-top: 1px solid #eef2f7;
  background: transparent;
  color: #2563eb;
  font-size: 13px;
  font-weight: 600;
}

.pending-more:hover {
  background: #f8fbff;
}

.stage-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16px;
  margin: auto;
  text-align: center;
}

.empty-card {
  display: flex;
  flex: none;
  flex-direction: column;
  align-items: center;
  box-sizing: border-box;
  width: 100%;
  max-width: 420px;
  margin: auto;
  padding: 36px 32px 32px;
  border: 1px solid #e3edf9;
  border-radius: 20px;
  background:
    radial-gradient(70% 60% at 50% 0%, #eaf2ff 0%, rgba(255, 255, 255, 0) 100%),
    #fff;
  box-shadow: 0 0 48px rgba(59, 130, 246, 0.1), 0 12px 32px rgba(37, 99, 235, 0.06);
  text-align: center;
}

.stage-mark {
  display: grid;
  place-items: center;
  box-sizing: border-box;
  width: 52px;
  height: 52px;
  border: 1px solid #dbe8fc;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 6px 18px rgba(37, 99, 235, 0.12);
  color: #3b82f6;
}

.stage-mark svg {
  width: 26px;
  height: 26px;
}

.empty-card h2 {
  margin: 18px 0 0;
  color: #0f172a;
  font-size: 18px;
  font-weight: 700;
  line-height: 1.4;
}

.empty-card p {
  margin: 8px 0 0;
  color: #64748b;
  font-size: 14px;
  line-height: 1.6;
}

.stage-empty p {
  margin: 0;
  color: #475569;
  font-size: 14.5px;
  line-height: 1.6;
}

/* 对话头栏 */
.chat-head {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 12px;
  min-height: 72px;
  padding: 12px 18px;
  box-sizing: border-box;
}

.head-avatar {
  width: 38px;
  height: 38px;
}

/* 身份区不足 200px 时，操作按钮整体换到下一行 */
.chat-id {
  display: flex;
  flex: 1 1 200px;
  flex-wrap: wrap;
  align-items: center;
  column-gap: 8px;
  min-width: 0;
}

.chat-break {
  flex-basis: 100%;
  height: 0;
}

.chat-id h2 {
  flex: 0 1 auto;
  min-width: 0;
  margin: 0;
  overflow: hidden;
  color: #0f172a;
  font-size: 16px;
  font-weight: 700;
  line-height: 24px;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat-meta {
  flex: none;
  color: #64748b;
  font-size: 13px;
}

.chat-tags {
  display: flex;
  flex: 0 1 auto;
  flex-wrap: wrap;
  gap: 4px 6px;
  min-width: 0;
}

.chat-team {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  margin-top: 3px;
  color: #64748b;
  font-size: 12.5px;
  line-height: 18px;
}

.chat-team svg {
  width: 14px;
  height: 14px;
  flex: none;
}

.chat-team span {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat-actions {
  display: flex;
  flex: none;
  gap: 8px;
  margin-left: auto;
}

.agent-btn,
.extract-btn,
.archive-btn,
.expand-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 34px;
  padding: 0 14px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}

.agent-btn {
  border: 1px solid #bfdbfe;
  background: #eff6ff;
  color: #2563eb;
}

.agent-btn:hover {
  border-color: #93c5fd;
  background: #e0edff;
}

.extract-btn {
  border: 1px solid #c9dcf7;
  background: #fff;
  color: #2563eb;
  font-weight: 500;
}

.extract-btn:hover {
  border-color: #93c5fd;
  background: #f5f9ff;
}

.agent-btn svg,
.extract-btn svg,
.expand-btn svg {
  width: 15px;
  height: 15px;
}

.archive-btn,
.expand-btn {
  border: 1px solid #d9e4f2;
  background: #fff;
  color: #334155;
}

.archive-btn:hover,
.expand-btn:hover {
  border-color: #bfdbfe;
  background: #f8fbff;
  color: #2563eb;
}

.health-tag {
  display: inline-block;
  min-width: 0;
  max-width: 100%;
  box-sizing: border-box;
  padding: 3px 8px;
  overflow: hidden;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.25;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.health-tag.rose { background: #fee2e2; color: #dc2626; }
.health-tag.amber { background: #fef3c7; color: #b45309; }
.health-tag.sky { background: #e0f2fe; color: #0369a1; }
.health-tag.indigo { background: #eef2ff; color: #4f46e5; }
.health-tag.mint { background: #e8f8ef; color: #0f7a52; }
.health-tag.more {
  flex: none;
  background: #f1f5f9;
  color: #475569;
  cursor: default;
}

.health-tag.more:hover {
  background: #e2e8f0;
}

.health-tag.more:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.all-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  max-width: 240px;
}

/* 右栏 */
.summary-head {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding: 18px 18px 12px;
}

.summary-head .link-btn {
  margin-left: auto;
}

.collapse-summary {
  display: grid;
  place-items: center;
  flex: none;
  width: 26px;
  height: 26px;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #94a3b8;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.collapse-summary:hover {
  background: #eff6ff;
  color: #2563eb;
}

.collapse-summary svg {
  width: 17px;
  height: 17px;
}

.summary-head h2 {
  margin: 0;
  color: #0f172a;
  font-size: 17px;
  font-weight: 700;
  line-height: 28px;
}

.link-btn {
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #2563eb;
  font-size: 13px;
  font-weight: 600;
}

.link-btn:hover {
  color: #1d4ed8;
  text-decoration: underline;
  text-underline-offset: 3px;
}

.summary-body {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior: contain;
}

.summary-content {
  flex: 1 0 auto;
  padding: 0 16px 16px;
}

.block {
  padding: 14px 0;
  border-top: 1px solid #eef2f7;
}

.block:last-child {
  padding-bottom: 0;
}

.block h3 {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 0 0 10px;
  color: #0f172a;
  font-size: 14px;
  font-weight: 650;
  line-height: 20px;
}

.block h3 svg {
  width: 16px;
  height: 16px;
  color: #3b82f6;
}

.profile-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 14px;
  background: linear-gradient(110deg, #edf4ff 0%, #f5f8fd 100%);
}

.profile-id {
  flex: 1;
  min-width: 0;
}

.profile-name {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.profile-name b {
  min-width: 0;
  overflow: hidden;
  color: #0f172a;
  font-size: 15px;
  font-weight: 700;
  line-height: 22px;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.profile-name span {
  flex: none;
  color: #475569;
  font-size: 12.5px;
}

.profile-id p {
  margin: 2px 0 0;
  overflow: hidden;
  color: #475569;
  font-size: 12.5px;
  line-height: 18px;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.kv {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 12px 0 0;
  font-size: 13px;
  line-height: 20px;
}

.kv > div {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.kv dt {
  flex: none;
  color: #64748b;
}

.kv dd {
  min-width: 0;
  margin: 0;
  color: #1e293b;
  font-weight: 500;
  text-align: right;
  overflow-wrap: anywhere;
}

.kv dd.kv-tags {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 4px;
}

.dash,
.kv dd.dash {
  color: #94a3b8;
}

.kv dd.unset {
  color: #94a3b8;
  font-weight: 400;
}

.metrics {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.metric {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: 10px;
  border: 0;
  border-radius: 12px;
  background: #f8fafc;
  text-align: left;
  transition: background-color 0.15s ease;
}

.metric:hover {
  background: #edf4ff;
}

.metric-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 3px;
  color: #64748b;
  font-size: 12px;
  line-height: 18px;
  white-space: nowrap;
}

.metric-label > span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}

.metric-label em {
  flex: none;
  padding: 0 4px;
  border-radius: 6px;
  background: #fff1f2;
  color: #e11d48;
  font-size: 11px;
  font-style: normal;
  font-weight: 600;
  line-height: 17px;
}

.metric-value {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  column-gap: 4px;
  color: #0f172a;
}

.metric-value b {
  font-size: 18px;
  font-weight: 700;
  line-height: 24px;
  letter-spacing: -0.01em;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.metric-value.dash b {
  color: #b6c2d2;
  font-weight: 500;
}

.metric-value small {
  color: #94a3b8;
  font-size: 11.5px;
  font-weight: 400;
  line-height: 16px;
  white-space: nowrap;
}

.metric-sub {
  margin-top: -3px;
  color: #64748b;
  font-size: 11.5px;
  line-height: 16px;
  font-variant-numeric: tabular-nums;
}

.todo-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.todo {
  display: flex;
  align-items: center;
  gap: 8px;
  box-sizing: border-box;
  width: 100%;
  min-height: 38px;
  padding: 8px 10px;
  border: 0;
  border-radius: 12px;
  background: #f8fafc;
  text-align: left;
  transition: background-color 0.15s ease;
}

.todo.plan {
  background: #eff6ff;
}

.todo:hover {
  background: #e6efff;
}

.todo-body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.todo-title {
  display: block;
  overflow: hidden;
  color: #1e293b;
  font-size: 13px;
  font-weight: 500;
  line-height: 20px;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.todo.plan .todo-title {
  color: #1e3a8a;
  font-weight: 650;
}

.todo-meta {
  color: #64748b;
  font-size: 12px;
  line-height: 16px;
}

.todo.plan .todo-meta {
  color: #475569;
}

.todo-state {
  flex: none;
  padding: 2px 7px;
  border-radius: 999px;
  background: #fffbeb;
  color: #b45309;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 16px;
}

.todo.plan .todo-state {
  background: #dcfce7;
  color: #15803d;
}

.todo.overdue .todo-state {
  background: #fff1f2;
  color: #e11d48;
}

.todo-more {
  align-self: flex-start;
  margin: 2px 0 0 2px;
  font-size: 12.5px;
}

.block-empty {
  margin: 0;
  padding: 12px 10px;
  border-radius: 12px;
  background: #f8fafc;
  color: #64748b;
  font-size: 13px;
  text-align: center;
}

.todo-list + .block-empty {
  margin-top: 6px;
}

.quick-actions {
  position: sticky;
  bottom: 0;
  z-index: 2;
  display: grid;
  flex: none;
  background: #ffffff;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.25fr);
  gap: 8px;
  padding: 12px 16px 14px;
  border-top: 1px solid #eef2f7;
}

.quick-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  height: 36px;
  padding: 0 8px;
  border: 1px solid #d9e4f2;
  border-radius: 12px;
  background: #fff;
  color: #334155;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}

.quick-btn svg {
  width: 15px;
  height: 15px;
  flex: none;
}

.quick-btn:hover:not(:disabled) {
  background: #f4f7fb;
}

.quick-btn.primary {
  border-color: #bfdbfe;
  background: #eff6ff;
  color: #2563eb;
}

.quick-btn.primary:hover {
  background: #e0edff;
}

.quick-btn.on,
.quick-btn.on:hover:not(:disabled) {
  border-color: #fcd34d;
  background: #fffbeb;
  color: #b45309;
}

.care-chat-page .quick-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

@media (max-width: 1600px) {
  .care-chat-page {
    --inbox-w: 300px;
    --summary-w: 312px;
    gap: 12px;
    padding: 12px 20px 14px;
  }
  .chat-head {
    gap: 8px 10px;
    padding: 8px 16px;
    min-height: 64px;
  }
  /* 中栏较窄时，标签移到次行与健管组并排，保证完整可读 */
  .chat-break {
    order: 1;
  }
  .chat-team {
    order: 2;
  }
  .chat-tags {
    order: 3;
    gap: 4px;
    margin-top: 3px;
  }
  .chat-tags .health-tag {
    padding: 3px 7px;
  }
  .agent-btn,
  .extract-btn,
  .archive-btn,
  .expand-btn {
    padding: 0 12px;
  }
  .summary-head {
    padding: 16px 16px 10px;
  }
  .summary-content {
    padding: 0 14px 14px;
  }
  .block {
    padding: 12px 0;
  }
  .quick-actions {
    padding: 10px 14px 12px;
  }
}

/* 小屏紧凑头栏：身份信息固定两行，按钮同排；中栏过窄时按钮才换行 */
.chat-head.compact {
  gap: 8px 10px;
  min-height: 60px;
  padding: 8px 14px;
}

.compact .head-avatar {
  width: 36px;
  height: 36px;
}

.compact .chat-id {
  flex: 1 1 200px;
  flex-direction: column;
  flex-wrap: nowrap;
  align-items: stretch;
  row-gap: 3px;
}

.chat-id-line {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  white-space: nowrap;
}

.chat-id-line i {
  flex: none;
  color: #94a3b8;
  font-size: 12.5px;
  font-style: normal;
}

.compact .chat-id h2 {
  flex: 0 1 auto;
  font-size: 15px;
  line-height: 22px;
}

.compact .chat-meta {
  font-size: 12.5px;
}

.compact .chat-id-team {
  flex: 0 10 auto;
  min-width: 2.5em;
  overflow: hidden;
  text-overflow: ellipsis;
}

.compact .chat-tags {
  position: relative;
  flex: none;
  flex-wrap: nowrap;
  gap: 4px;
  margin: 0;
}

.compact .chat-tags .health-tag {
  flex: 0 1 auto;
  padding: 2px 7px;
  font-size: 11.5px;
}

.compact .chat-tags .health-tag.more {
  flex: none;
}

.chat-tags-measure {
  position: absolute;
  top: 0;
  left: 0;
  display: flex;
  width: 0;
  height: 0;
  overflow: hidden;
  visibility: hidden;
  pointer-events: none;
}

.compact .chat-tags .chat-tags-measure .health-tag {
  flex: none;
  max-width: none;
}

.compact .chat-actions {
  gap: 6px;
}

.compact .chat-actions button {
  gap: 4px;
  height: 30px;
  padding: 0 10px;
  font-size: 12.5px;
}

.compact .chat-actions svg {
  width: 14px;
  height: 14px;
}

@media (max-width: 1560px) {
  .care-chat-page {
    --inbox-w: 264px;
    --summary-w: 272px;
    gap: 12px;
    padding: 12px;
  }
  .panel {
    border-radius: 16px;
  }

  .inbox-top {
    gap: 10px;
    padding: 12px 12px 10px;
  }
  .inbox-head {
    min-height: 30px;
  }
  .inbox-head h1 {
    font-size: 17px;
  }
  .refresh-btn {
    width: 30px;
    height: 30px;
  }
  .search {
    height: 34px;
    padding: 0 10px;
  }
  .tab-list {
    gap: 4px;
    padding: 3px;
  }
  .tab-list button {
    gap: 5px;
    height: 30px;
    padding: 0 4px;
    font-size: 13px;
  }
  .filter-row {
    padding: 0 12px 8px;
  }
  .filter-pill {
    height: 24px;
    padding: 0 9px;
    font-size: 12px;
  }
  .inbox-list {
    padding: 8px 8px 10px;
  }
  .patient {
    gap: 10px;
    padding: 10px 12px;
    border-radius: 12px;
  }
  .patient .avatar {
    width: 40px;
    height: 40px;
  }
  .patient .patient-body {
    gap: 2px;
  }
  .patient .name {
    font-size: 14px;
    line-height: 20px;
  }
  .patient .line {
    gap: 6px;
  }
  .patient .preview {
    font-size: 12.5px;
  }
  .patient:not(.active) + .patient:not(.active)::before {
    left: 62px;
    right: 12px;
  }

  .summary-head {
    padding: 12px 12px 8px;
  }
  .summary-head h2 {
    font-size: 16px;
  }
  .summary-content {
    padding: 0 12px 12px;
  }
  .profile-card {
    padding: 9px 10px;
  }
  .profile-card .avatar {
    width: 36px;
    height: 36px;
  }
  .kv {
    gap: 6px;
    margin-top: 10px;
    font-size: 12.5px;
  }
  .kv > div {
    gap: 8px;
  }
  .metrics {
    gap: 6px;
  }
  .metric {
    gap: 3px;
    padding: 8px 7px;
    border-radius: 10px;
  }
  .metric-label {
    gap: 2px;
    font-size: 11.5px;
  }
  .metric-label em {
    padding: 0 3px;
    font-size: 10.5px;
  }
  .metric-value {
    flex-wrap: nowrap;
    column-gap: 2px;
    white-space: nowrap;
  }
  .metric-value b {
    font-size: 16px;
    line-height: 22px;
    letter-spacing: -0.03em;
  }
  .metric-value small {
    font-size: 10px;
  }
  .metric-sub {
    overflow: hidden;
    font-size: 11px;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
  .todo {
    gap: 6px;
    padding: 7px 8px;
  }
  .todo-title {
    font-size: 12.5px;
  }
  .todo-state {
    padding: 2px 6px;
    font-size: 11px;
  }
  .quick-actions {
    gap: 6px;
    padding: 10px 12px 12px;
  }
  .quick-btn {
    gap: 4px;
    height: 34px;
    padding: 0 4px;
    font-size: 12.5px;
  }
  .quick-btn svg {
    width: 14px;
    height: 14px;
  }
}

@media (max-height: 840px) {
  .block {
    padding: 10px 0;
  }
  .block h3 {
    margin-bottom: 8px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .refresh-btn.spinning svg {
    animation: none;
  }
}
</style>

<style>
.el-popper.care-chat-tags-popper {
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.1);
}
</style>
