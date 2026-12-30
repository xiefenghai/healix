<script setup lang="ts">
/**
 * 日常工作 · 今日任务：以健管师本人任务为中心的执行台。
 * 常规任务页内处理；需结合患者全貌判断的任务带去智能驾驶舱。
 */
import { computed, defineAsyncComponent, inject, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api, getCurrentOrgId, getStaffDisplayName, orgSessionTick } from '../../shared/http'
import { debounce } from '../../shared/debounce'
import type { CareChatSseEvent, CareChatSseHandler } from '../../shared/care-chat-sse'
import { onCockpitTasksPossiblyChanged } from '../../shared/cockpit-tasks-refresh'
import { markCockpitFromTodayTasks } from '../../shared/today-tasks-nav'
import type { CockpitSheetMode, IntakeSheetOpts } from '../../shared/CockpitPatientSheet.vue'
import WorkspaceTaskFormDialog from './WorkspaceTaskFormDialog.vue'
import JoinCareTeamDialog from './JoinCareTeamDialog.vue'
import HealthReportReviewDialog from './HealthReportReviewDialog.vue'
import FollowupRecordDetailDialog from './FollowupRecordDetailDialog.vue'
import TodayTimeline from './today-tasks/TodayTimeline.vue'
import TodayTrend from './today-tasks/TodayTrend.vue'
import {
  CATEGORIES,
  PATIENT_TASK_PREVIEW,
  actionLabel,
  foldText,
  chatWaitText,
  clock,
  dayHeading,
  diseaseText,
  dueText,
  groupTasks,
  needsCockpit,
  parseWall,
  rankTasks,
  tagTone,
  waitLabel,
  type Bucket,
  type Category,
  type RankedTask,
  type TodayActivity,
  type TodayBoard,
  type TodayChat,
  type TodayChatList,
  type TodayTask,
} from './today-tasks/today-tasks'

const CockpitPatientSheet = defineAsyncComponent(() => import('../../shared/CockpitPatientSheet.vue'))
const PatientChatView = defineAsyncComponent(() => import('./PatientChatView.vue'))

const API = '/api/b/v1/workspace/today-tasks'
const AGENT_ICON = '/images/agent-logo-sm.png'

const router = useRouter()

/* ---------- 数据 ---------- */
const board = shallowRef<TodayBoard | null>(null)
const boardLoading = ref(true)
const boardError = ref('')
const activities = shallowRef<TodayActivity[]>([])
const activityLoading = ref(true)
const activityError = ref('')
const chatData = shallowRef<TodayChatList | null>(null)
const chatError = ref('')
const nowMs = ref(Date.now())
const version = ref(0)

let boardSeq = 0
let activitySeq = 0
let chatSeq = 0

function errText(e: unknown, fallback: string) {
  return e instanceof Error && e.message ? e.message : fallback
}

async function loadBoard() {
  const seq = ++boardSeq
  try {
    const res = await api<{ data: TodayBoard }>(API)
    if (seq !== boardSeq) return
    board.value = res.data
    boardError.value = ''
    nowMs.value = Date.now()
    version.value++
  } catch (e) {
    if (seq === boardSeq) boardError.value = errText(e, '待办加载失败')
  } finally {
    if (seq === boardSeq) boardLoading.value = false
  }
}

async function loadActivities() {
  const seq = ++activitySeq
  try {
    const res = await api<{ data: TodayActivity[] }>(`${API}/activities`)
    if (seq !== activitySeq) return
    activities.value = res.data || []
    activityError.value = ''
  } catch (e) {
    if (seq === activitySeq) activityError.value = errText(e, '今日记录加载失败')
  } finally {
    if (seq === activitySeq) activityLoading.value = false
  }
}

/** 本次停留期间处理过的会话，读后仍留在列表底部便于回看 */
const handledChats = ref<Record<string, TodayChat & { replied: boolean }>>({})

async function loadChats() {
  const seq = ++chatSeq
  try {
    const res = await api<{ data: TodayChatList }>(`${API}/chats`)
    if (seq !== chatSeq) return
    chatData.value = res.data
    chatError.value = ''
  } catch (e) {
    if (seq === chatSeq) chatError.value = errText(e, '患者沟通加载失败')
  }
}

function loadAll() {
  if (!getCurrentOrgId()) return
  void loadBoard()
  void loadActivities()
  void loadChats()
}

/** 任务变动后只刷新待办和记录 */
const refreshTasks = debounce(() => {
  void loadBoard()
  void loadActivities()
}, 250)
const refreshChats = debounce(() => void loadChats(), 600)

function dropTask(id: string) {
  const b = board.value
  if (!b) return
  const tasks = b.tasks.filter((t) => t.id !== id)
  if (tasks.length === b.tasks.length) return
  board.value = { ...b, tasks, openCount: Math.max(0, b.openCount - 1) }
}

/* ---------- 概况 ---------- */
const today = computed(() => parseWall(board.value?.today) || new Date())
const ranked = computed(() => rankTasks(board.value?.tasks || [], today.value, nowMs.value))
const openCount = computed(() => board.value?.openCount || 0)
const publicCount = computed(() => board.value?.publicOpenCount || 0)
const week = computed(() => board.value?.doneWeek || [0, 0, 0, 0, 0, 0, 0])
const doneCount = computed(() => {
  if (!activityLoading.value && !activityError.value) {
    return Math.max(activities.value.filter((a) => a.kind === 'TASK').length, week.value[week.value.length - 1] || 0)
  }
  return week.value[week.value.length - 1] || 0
})
/** 本周一至今本人办结数；当日口径与今日进度一致 */
const weekDone = computed(() => {
  const span = ((today.value.getDay() + 6) % 7) + 1
  const days = week.value.slice(-span)
  return days.slice(0, -1).reduce((n, v) => n + v, 0) + doneCount.value
})
const progressTotal = computed(() => doneCount.value + openCount.value)
const progressPct = computed(() => (progressTotal.value ? Math.round((doneCount.value / progressTotal.value) * 100) : 0))
const overdueCount = computed(() => ranked.value.filter((t) => t.bucket === 'over').length)
const todayCount = computed(() => ranked.value.filter((t) => t.bucket === 'today').length)
const nextTask = computed(() => ranked.value[0] || null)

const lead = computed(() => {
  if (boardLoading.value) return '正在加载今日待办…'
  if (boardError.value && !board.value) return '待办暂时无法加载'
  const t = nextTask.value
  if (t) return `下一件：${t.peopleName}的${t.taskTypeLabel}`
  return doneCount.value ? '我的待办已全部处理完' : '当前没有分给我的待办'
})

const patientTaskCount = computed(() => {
  const m = new Map<string, RankedTask[]>()
  for (const t of ranked.value) {
    const list = m.get(t.peopleId)
    if (list) list.push(t)
    else m.set(t.peopleId, [t])
  }
  return m
})

/* ---------- 筛选 ---------- */
const tab = ref<'open' | 'done'>('open')
const category = ref<Category | 'all'>('all')
const dueFilter = ref<Bucket | null>(null)
const patientFilter = ref<{ id: string; name: string } | null>(null)
const keyword = ref('')
const listRef = ref<HTMLElement | null>(null)
const q = computed(() => keyword.value.trim().toLowerCase())

function hit(...parts: (string | null | undefined)[]) {
  return !q.value || parts.some((p) => !!p && p.toLowerCase().includes(q.value))
}

const baseTasks = computed(() =>
  ranked.value.filter(
    (t) =>
      (!patientFilter.value || t.peopleId === patientFilter.value.id) &&
      (!dueFilter.value || t.bucket === dueFilter.value) &&
      hit(t.peopleName, t.taskTypeLabel, t.summary),
  ),
)
const baseActivities = computed(() =>
  activities.value.filter((a) => hit(a.peopleName, a.label, a.summary, a.detail)),
)

const baseRows = computed<{ category: Category }[]>(() => (tab.value === 'open' ? baseTasks.value : baseActivities.value))
const categoryChips = computed(() => {
  const counts = new Map<Category, number>()
  for (const r of baseRows.value) counts.set(r.category, (counts.get(r.category) || 0) + 1)
  return CATEGORIES.filter((c) => c.key !== 'chat' || tab.value === 'done')
    .map((c) => ({ ...c, count: counts.get(c.key) || 0 }))
    .filter((c) => c.count > 0 || category.value === c.key)
})

const shownTasks = computed(() =>
  category.value === 'all' ? baseTasks.value : baseTasks.value.filter((t) => t.category === category.value),
)
const groups = computed(() => groupTasks(shownTasks.value))

/** 手动展开的患者分组 */
const unfolded = ref(new Set<string>())

function foldKey(bucket: Bucket, peopleId: string) {
  return `${bucket}:${peopleId}`
}

function canFold(tasks: RankedTask[]) {
  return !patientFilter.value && tasks.length > PATIENT_TASK_PREVIEW
}

function visibleTasks(bucket: Bucket, p: { peopleId: string; tasks: RankedTask[] }) {
  return canFold(p.tasks) && !unfolded.value.has(foldKey(bucket, p.peopleId))
    ? p.tasks.slice(0, PATIENT_TASK_PREVIEW)
    : p.tasks
}

function toggleFold(bucket: Bucket, peopleId: string) {
  const key = foldKey(bucket, peopleId)
  if (unfolded.value.has(key)) unfolded.value.delete(key)
  else unfolded.value.add(key)
}


const shownActivities = computed(() =>
  category.value === 'all' ? baseActivities.value : baseActivities.value.filter((a) => a.category === category.value),
)
const activityParts = computed(() => {
  const pm: TodayActivity[] = []
  const am: TodayActivity[] = []
  for (const a of shownActivities.value) ((parseWall(a.at)?.getHours() ?? 0) >= 12 ? pm : am).push(a)
  return [
    { label: '下午', items: pm },
    { label: '上午', items: am },
  ].filter((p) => p.items.length)
})

const filtered = computed(() => category.value !== 'all' || !!dueFilter.value || !!patientFilter.value || !!q.value)

const footText = computed(() => {
  if (tab.value === 'open') {
    const n = shownTasks.value.length
    const people = new Set(shownTasks.value.map((t) => t.peopleId)).size
    const cut = board.value && board.value.openCount > board.value.tasks.length
      ? `，仅展示最紧急的 ${board.value.tasks.length} 项`
      : ''
    return `${n} 项待办，涉及 ${people} 位患者${cut}`
  }
  const done = shownActivities.value.filter((a) => a.kind === 'TASK').length
  return `${shownActivities.value.length} 条记录，其中办结任务 ${done} 项`
})

function toTop() {
  if (listRef.value) listRef.value.scrollTop = 0
}

function setTab(next: 'open' | 'done') {
  tab.value = next
  category.value = 'all'
  dueFilter.value = null
  patientFilter.value = null
  toTop()
}

function toggleDue(b: Bucket) {
  const same = tab.value === 'open' && dueFilter.value === b
  setTab('open')
  dueFilter.value = same ? null : b
}

function onlyPatient(t: RankedTask) {
  category.value = 'all'
  dueFilter.value = null
  keyword.value = ''
  patientFilter.value = { id: t.peopleId, name: t.peopleName }
  toTop()
}

function resetFilters() {
  category.value = 'all'
  dueFilter.value = null
  patientFilter.value = null
  keyword.value = ''
}

function others(id: string) {
  return patientTaskCount.value.get(id)?.length || 0
}

/* ---------- 操作 ---------- */
function goCockpit(peopleId: string, taskId?: string) {
  markCockpitFromTodayTasks()
  void router.push({
    path: '/workspace/cockpit',
    query: { peopleId, from: 'today-tasks', ...(taskId ? { taskId } : {}) },
  })
}

function handleTask(t: TodayTask) {
  if (needsCockpit(t)) goCockpit(t.peopleId, t.id)
  else openTask(t)
}

function onNext() {
  if (nextTask.value) handleTask(nextTask.value)
}

const formTaskId = ref<string | null>(null)
const joinTask = ref<TodayTask | null>(null)
const report = ref<{ id: string; peopleId: string; mode: 'review' | 'readonly'; taskId?: string } | null>(null)
const followupDetailId = ref<string | null>(null)

function openTask(t: TodayTask) {
  chatOpen.value = false
  switch (t.taskType) {
    case 'FOLLOW_UP':
      if (t.followupType === 'ONBOARDING' && t.followupId) {
        openSheet('intake', t.peopleId, t.peopleName, t.followupId)
        return
      }
      formTaskId.value = t.id
      return
    case 'METRIC_ALERT':
    case 'EXERCISE_ALERT':
      formTaskId.value = t.id
      return
    case 'REPORT_REVIEW':
      if (t.healthReportId) {
        report.value = { id: t.healthReportId, peopleId: t.peopleId, mode: 'review', taskId: t.id }
        return
      }
      openSheet('reports', t.peopleId, t.peopleName)
      return
    case 'TEAM_ASSIGN':
      joinTask.value = t
      return
    case 'PROFILE_LINK':
      openLink(t)
      return
    case 'MED_VERIFY':
    case 'MED_FEEDBACK':
      openSheet('medications', t.peopleId, t.peopleName)
      return
    default:
      goCockpit(t.peopleId, t.id)
  }
}

function onFormSubmitted() {
  const id = formTaskId.value
  formTaskId.value = null
  if (id) dropTask(id)
  refreshTasks()
}

function onFormIntake(opts: { peopleId: string; followupRecordId?: string | null }) {
  formTaskId.value = null
  const name = patientTaskCount.value.get(opts.peopleId)?.[0]?.peopleName || ''
  openSheet('intake', opts.peopleId, name, opts.followupRecordId || null)
}

function onJoined() {
  const t = joinTask.value
  if (t) dropTask(t.id)
  joinTask.value = null
  refreshTasks()
}

function onReportSettled() {
  const r = report.value
  if (r?.taskId) dropTask(r.taskId)
  refreshTasks()
}


/* 关联就诊人 */
const linkTask = ref<TodayTask | null>(null)
const linkPayload = ref<Record<string, string>>({})
const linkLoading = ref(false)
const linkBusy = ref(false)

async function openLink(t: TodayTask) {
  linkTask.value = t
  linkPayload.value = {}
  linkLoading.value = true
  try {
    const res = await api<{ data: { payload?: Record<string, string> } }>(`/api/b/v1/workspace/tasks/${t.id}`)
    linkPayload.value = res.data.payload || {}
  } catch (e) {
    ElMessage.error(errText(e, '申请信息加载失败'))
    linkTask.value = null
  } finally {
    linkLoading.value = false
  }
}

async function decideLink(approve: boolean) {
  const t = linkTask.value
  if (!t || linkLoading.value) return
  linkBusy.value = true
  try {
    await api(`/api/b/v1/workspace/tasks/${t.id}/link-decision`, {
      method: 'POST',
      body: JSON.stringify({ approve }),
    })
    ElMessage.success(approve ? '已关联' : '已拒绝')
    linkTask.value = null
    dropTask(t.id)
    refreshTasks()
  } catch (e) {
    ElMessage.error(errText(e, '处理失败'))
  } finally {
    linkBusy.value = false
  }
}

/* 患者抽屉 */
const sheetMounted = ref(false)
const sheetOpen = ref(false)
const sheetMode = ref<CockpitSheetMode>('medications')
const sheetPeople = ref({ id: '', name: '' })
const sheetFollowupId = ref<string | null>(null)
const sheetPurpose = ref<string | null>(null)

function openSheet(mode: CockpitSheetMode, id: string, name: string, followupId: string | null = null, purpose: string | null = null) {
  sheetMounted.value = true
  sheetMode.value = mode
  sheetPeople.value = { id, name }
  sheetFollowupId.value = followupId
  sheetPurpose.value = purpose
  sheetOpen.value = true
}

function onSheetIntake(opts: IntakeSheetOpts) {
  openSheet('intake', sheetPeople.value.id, sheetPeople.value.name, opts.followupRecordId || null, opts.purpose || null)
}

watch(sheetOpen, (open, was) => {
  if (was && !open) refreshTasks()
})

/* ---------- 今日记录详情 ---------- */
const activityDetail = ref<TodayActivity | null>(null)
const staffName = computed(() => {
  void orgSessionTick.value
  return getStaffDisplayName() || '我'
})

function openActivity(a: TodayActivity) {
  if (a.kind === 'CHAT') {
    openChat({
      peopleId: a.peopleId,
      peopleName: a.peopleName,
      diseaseLabels: patientTaskCount.value.get(a.peopleId)?.[0]?.diseaseLabels || [],
      careTeamName: a.careTeamName,
      unreadCount: 0,
    })
    return
  }
  if (a.followupId) {
    followupDetailId.value = a.followupId
    return
  }
  if (a.healthReportId) {
    report.value = { id: a.healthReportId, peopleId: a.peopleId, mode: 'readonly' }
    return
  }
  activityDetail.value = a
}

const ACTIVITY_SHEET: Record<string, { mode: CockpitSheetMode; label: string }> = {
  PLAN_CREATE: { mode: 'care-plan', label: '查看管理方案' },
  PLAN_REVIEW: { mode: 'care-plan', label: '查看管理方案' },
  MED_FEEDBACK: { mode: 'medications', label: '查看用药管理' },
  MED_VERIFY: { mode: 'medications', label: '查看用药管理' },
  ASSESSMENT_ESCALATION: { mode: 'assessments', label: '查看疾病评估' },
  TEAM_ASSIGN: { mode: 'archive', label: '查看患者档案' },
  PROFILE_LINK: { mode: 'archive', label: '查看患者档案' },
}

function openActivitySheet(a: TodayActivity) {
  const target = ACTIVITY_SHEET[a.taskType || '']
  if (!target) return
  activityDetail.value = null
  openSheet(target.mode, a.peopleId, a.peopleName)
}

/* ---------- 沟通 ---------- */
const chatOpen = ref(false)
const chatTarget = ref<TodayChat | null>(null)

interface ChatRow extends TodayChat {
  replied?: boolean
}

const chatRows = computed<ChatRow[]>(() => {
  const unread = chatData.value?.items || []
  const ids = new Set(unread.map((c) => c.peopleId))
  const done = Object.values(handledChats.value).filter((c) => !ids.has(c.peopleId)).reverse()
  return [...unread, ...done]
})

const chatNote = computed(() => {
  if (chatError.value) return chatError.value
  const d = chatData.value
  if (!d) return '正在加载…'
  if (!d.hasTeam) return '你暂未加入任何健管组，机构内的消息可在全部对话中查看'
  return d.totalUnread ? `我所在健管组有 ${d.totalUnread} 条未读，按等待时长排序` : '我所在健管组暂无未读消息'
})

function waitedMs(c: ChatRow) {
  const d = parseWall(c.lastMessageAt)
  return d && c.unreadCount ? nowMs.value - d.getTime() : 0
}

function openChat(c: ChatRow) {
  chatTarget.value = c
  chatOpen.value = true
  if (c.unreadCount > 0 || handledChats.value[c.peopleId]) {
    handledChats.value = {
      ...handledChats.value,
      [c.peopleId]: { ...c, unreadCount: 0, replied: !!c.replied },
    }
  }
}

const chatTasks = computed(() => (chatTarget.value ? patientTaskCount.value.get(chatTarget.value.peopleId) || [] : []))

watch(chatOpen, (open, was) => {
  if (was && !open) {
    void loadChats()
    void loadActivities()
  }
})

function onChatRead() {
  refreshChats()
}

function onChatEvent(ev: CareChatSseEvent) {
  if (ev.type !== 'message' && ev.type !== 'read' && ev.type !== 'unread') return
  const pid = ev.peopleId
  if (pid && ev.type === 'message' && ev.message?.senderType === 'STAFF' && handledChats.value[pid]) {
    handledChats.value = {
      ...handledChats.value,
      [pid]: { ...handledChats.value[pid], replied: true, lastMessagePreview: ev.message.content || '' },
    }
  }
  refreshChats()
}

/* ---------- 公共池 ---------- */
const poolOpen = ref(false)
const poolLoading = ref(false)
const poolError = ref('')
const poolTasks = shallowRef<TodayTask[]>([])
const poolTotal = ref(0)
const claiming = ref<string | null>(null)
const rankedPool = computed(() => rankTasks(poolTasks.value, today.value, nowMs.value))

async function loadPool() {
  poolLoading.value = true
  poolError.value = ''
  try {
    const res = await api<{ data: { total: number; tasks: TodayTask[] } }>(`${API}/public-pool`)
    poolTasks.value = res.data.tasks || []
    poolTotal.value = res.data.total || 0
    if (board.value) board.value = { ...board.value, publicOpenCount: poolTotal.value }
  } catch (e) {
    poolError.value = errText(e, '公共池加载失败')
  } finally {
    poolLoading.value = false
  }
}

function openPool() {
  poolOpen.value = true
  void loadPool()
}

async function claim(t: TodayTask) {
  if (claiming.value) return
  claiming.value = t.id
  try {
    await api(`/api/b/v1/workspace/tasks/${t.id}/claim`, { method: 'POST' })
    poolTasks.value = poolTasks.value.filter((x) => x.id !== t.id)
    poolTotal.value = Math.max(0, poolTotal.value - 1)
    if (board.value) {
      board.value = {
        ...board.value,
        openCount: board.value.openCount + 1,
        publicOpenCount: poolTotal.value,
        tasks: [...board.value.tasks, t],
      }
    }
    version.value++
    ElMessage.success(`已领取，${t.peopleName}的${t.taskTypeLabel}已加入我的待办`)
    if (!poolTasks.value.length && poolTotal.value > 0) void loadPool()
  } catch (e) {
    ElMessage.error(errText(e, '领取失败'))
    void loadPool()
  } finally {
    claiming.value = null
  }
}

/* ---------- 生命周期 ---------- */
const subscribeChat = inject<(h: CareChatSseHandler) => () => void>('subscribeCareChatEvent', () => () => undefined)
let stopChat: (() => void) | null = null
let stopTasks: (() => void) | null = null
let tick: ReturnType<typeof setInterval> | null = null
let lastSync = Date.now()

function onVisible() {
  if (document.visibilityState !== 'visible' || Date.now() - lastSync < 60_000) return
  lastSync = Date.now()
  loadAll()
}

let currentOrg = getCurrentOrgId()
watch(orgSessionTick, () => {
  const org = getCurrentOrgId()
  if (!org || org === currentOrg) return
  currentOrg = org
  board.value = null
  activities.value = []
  chatData.value = null
  handledChats.value = {}
  unfolded.value.clear()
  boardLoading.value = true
  activityLoading.value = true
  resetFilters()
  loadAll()
})

onMounted(() => {
  loadAll()
  stopChat = subscribeChat(onChatEvent)
  stopTasks = onCockpitTasksPossiblyChanged(() => refreshTasks())
  tick = setInterval(() => (nowMs.value = Date.now()), 60_000)
  document.addEventListener('visibilitychange', onVisible)
})

onBeforeUnmount(() => {
  stopChat?.()
  stopTasks?.()
  if (tick) clearInterval(tick)
  refreshTasks.cancel()
  refreshChats.cancel()
  document.removeEventListener('visibilitychange', onVisible)
})
</script>

<template>
  <div class="today-tasks">
    <section class="bar" aria-label="今日概况">
      <div class="bar-in">
        <div class="hello">
          <img src="/images/today-tasks-robot.png" alt="" width="80" height="96" />
          <div class="hello-copy">
            <h1>今日任务<small>{{ dayHeading(today) }}</small></h1>
            <p v-if="board" class="weekly" title="本周一至今由我办结的任务数">
              <svg viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="8" /><path d="m4.8 8.2 2.1 2.1 4.3-4.4" /></svg>
              <span>本周已完结 <b class="num">{{ weekDone }}</b> 项</span>
            </p>
          </div>
        </div>
        <div class="metrics">
          <button
            type="button"
            class="pb1"
            title="进度 = 本人今日已办结 ÷（本人今日已办结 + 当前我的待办）"
            @click="setTab('done')"
          >
            <span class="t">今日任务进度</span>
            <span class="vr">
              <span class="v num">{{ doneCount }}<small> / {{ progressTotal }}</small></span>
              <span class="pct num">{{ progressPct }}%</span>
            </span>
            <span class="track"><i :style="{ width: `${progressPct}%` }" /></span>
          </button>
          <div class="stats">
            <button
              type="button"
              class="stat"
              :class="{ red: overdueCount > 0, on: tab === 'open' && dueFilter === 'over' }"
              :aria-pressed="tab === 'open' && dueFilter === 'over'"
              @click="toggleDue('over')"
            >
              <span>已逾期</span><em class="nv"><b class="num">{{ overdueCount }}</b><svg viewBox="0 0 12 12" aria-hidden="true"><path d="m4.5 3 3 3-3 3" /></svg></em>
            </button>
            <button
              type="button"
              class="stat"
              :class="{ amber: todayCount > 0, on: tab === 'open' && dueFilter === 'today' }"
              :aria-pressed="tab === 'open' && dueFilter === 'today'"
              @click="toggleDue('today')"
            >
              <span>今天到期</span><em class="nv"><b class="num">{{ todayCount }}</b><svg viewBox="0 0 12 12" aria-hidden="true"><path d="m4.5 3 3 3-3 3" /></svg></em>
            </button>
            <button type="button" class="stat" title="查看公共任务池" @click="openPool">
              <span>公共池待领取</span><em class="nv"><b class="num">{{ publicCount }}</b><svg viewBox="0 0 12 12" aria-hidden="true"><path d="m4.5 3 3 3-3 3" /></svg></em>
            </button>
          </div>
          <TodayTrend :week="week" :version="version" />
        </div>
        <div class="next">
          <p :title="lead">
            <i v-if="nextTask" :class="nextTask.bucket" aria-hidden="true" /><span>{{ lead }}</span>
          </p>
          <button type="button" class="cta" :disabled="!nextTask" @click="onNext">
            {{ nextTask && needsCockpit(nextTask) ? '去驾驶舱处理下一件' : '开始处理下一件' }}
            <svg v-if="nextTask" viewBox="0 0 16 16" aria-hidden="true"><path d="M3 8h10M9 4l4 4-4 4" /></svg>
          </button>
        </div>
      </div>
    </section>

    <div class="cols">
      <section class="panel main">
        <div class="qh">
          <div class="tabs" role="tablist">
            <button type="button" role="tab" :aria-selected="tab === 'open'" :class="{ on: tab === 'open' }" @click="setTab('open')">
              我的待办 <span class="num">{{ openCount }}</span>
            </button>
            <button type="button" role="tab" :aria-selected="tab === 'done'" :class="{ on: tab === 'done' }" @click="setTab('done')">
              今日记录 <span class="num">{{ activities.length }}</span>
            </button>
          </div>
          <label class="search">
            <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" /></svg>
            <input
              v-model="keyword"
              type="search"
              :placeholder="tab === 'open' ? '搜索患者姓名或任务内容' : '搜索患者姓名或记录内容'"
              :aria-label="tab === 'open' ? '搜索任务' : '搜索今日记录'"
            />
          </label>
        </div>
        <div class="cats">
          <button type="button" class="cat" :class="{ on: category === 'all' }" :aria-pressed="category === 'all'" @click="category = 'all'">
            全部 <i class="num">{{ baseRows.length }}</i>
          </button>
          <button
            v-for="c in categoryChips"
            :key="c.key"
            type="button"
            class="cat"
            :class="{ on: category === c.key }"
            :aria-pressed="category === c.key"
            @click="category = c.key"
          >
            {{ c.label }} <i class="num">{{ c.count }}</i>
          </button>
          <button v-if="patientFilter" type="button" class="chipf" @click="patientFilter = null">
            仅看{{ patientFilter.name }} ×
          </button>
          <button v-if="dueFilter" type="button" class="chipf" @click="dueFilter = null">
            仅看{{ dueFilter === 'over' ? '已逾期' : '今天到期' }} ×
          </button>
        </div>

        <div ref="listRef" class="list">
          <template v-if="tab === 'open'">
            <div v-if="boardLoading && !board" class="skeleton" aria-busy="true" aria-label="正在加载待办">
              <span v-for="i in 6" :key="i" />
            </div>
            <div v-else-if="boardError && !board" class="empty">
              <b>待办加载失败</b>{{ boardError }}<br />
              <button type="button" class="tt-btn" @click="boardLoading = true; loadBoard()">重新加载</button>
            </div>
            <div v-else-if="!shownTasks.length" class="empty">
              <template v-if="filtered">
                <b>没有符合条件的任务</b>换个筛选条件试试<br />
                <button type="button" class="tt-btn" @click="resetFilters">清除筛选</button>
              </template>
              <template v-else>
                <b>{{ doneCount ? '我的待办已处理完' : '当前没有分给你的待办' }}</b>
                <template v-if="publicCount">
                  公共池还有 {{ publicCount }} 项任务待领取<br />
                  <button type="button" class="tt-btn" @click="openPool">查看公共池</button>
                </template>
                <template v-else>有新任务时会出现在这里</template>
              </template>
            </div>
            <div v-for="g in groups" :key="g.bucket" class="bucket">
              <div class="grp" :style="{ '--c': g.color }">{{ g.label }}<span>{{ g.count }} 项</span></div>
              <div v-for="p in g.patients" :key="p.peopleId" class="pt">
                <div
                  v-for="(t, i) in visibleTasks(g.bucket, p)"
                  :key="t.id"
                  class="row"
                  :class="{ sub: i > 0 }"
                  tabindex="0"
                  role="group"
                  :aria-label="`${t.peopleName}，${t.taskTypeLabel}，${dueText(t.offset)}`"
                  @click="handleTask(t)"
                  @keydown.enter.self="handleTask(t)"
                >
                  <div v-if="i > 0" class="who" aria-hidden="true" />
                  <div v-else class="who">
                    <span class="av" aria-hidden="true">{{ t.peopleName.slice(0, 1) }}</span>
                    <div>
                      <b>
                        <span class="nm" :title="t.peopleName">{{ t.peopleName }}</span>
                        <button
                          v-if="!patientFilter && others(p.peopleId) > 1"
                          type="button"
                          class="more"
                          :title="`查看${t.peopleName}的全部待办`"
                          @click.stop="onlyPatient(t)"
                        >
                          共 {{ others(p.peopleId) }} 项
                        </button>
                      </b>
                      <small :title="`${diseaseText(t.diseaseLabels)}，${t.careTeamName || '未入组'}`">
                        {{ diseaseText(t.diseaseLabels) }}
                      </small>
                    </div>
                  </div>
                  <span class="tt-type" :class="tagTone(t)" :title="t.taskTypeLabel">{{ t.taskTypeLabel }}</span>
                  <span class="sum" :title="t.summary">{{ t.summary }}</span>
                  <span class="due" :class="t.bucket">{{ dueText(t.offset) }}</span>
                  <span class="acts">
                    <button v-if="needsCockpit(t)" type="button" class="act cock" @click.stop="goCockpit(t.peopleId, t.id)">
                      <img :src="AGENT_ICON" alt="" width="18" height="18" />去驾驶舱
                    </button>
                    <template v-else>
                      <button
                        type="button"
                        class="ck"
                        title="让智能体看看这位患者"
                        :aria-label="`让智能体看看${t.peopleName}`"
                        @click.stop="goCockpit(t.peopleId, t.id)"
                      >
                        <img :src="AGENT_ICON" alt="" width="20" height="20" />
                      </button>
                      <button type="button" class="act" @click.stop="openTask(t)">{{ actionLabel(t) }}</button>
                    </template>
                  </span>
                </div>
                <div v-if="canFold(p.tasks)" class="fold">
                  <button
                    type="button"
                    :aria-expanded="unfolded.has(foldKey(g.bucket, p.peopleId))"
                    @click="toggleFold(g.bucket, p.peopleId)"
                  >
                    {{ unfolded.has(foldKey(g.bucket, p.peopleId)) ? '收起' : foldText(p.tasks.slice(PATIENT_TASK_PREVIEW)) }}
                    <svg viewBox="0 0 12 12" aria-hidden="true"><path d="m3 4.5 3 3 3-3" /></svg>
                  </button>
                </div>
              </div>
            </div>
          </template>

          <template v-else>
            <div v-if="activityLoading && !activities.length" class="skeleton" aria-busy="true" aria-label="正在加载今日记录">
              <span v-for="i in 4" :key="i" />
            </div>
            <div v-else-if="activityError && !activities.length" class="empty">
              <b>今日记录加载失败</b>{{ activityError }}<br />
              <button type="button" class="tt-btn" @click="activityLoading = true; loadActivities()">重新加载</button>
            </div>
            <div v-else-if="!shownActivities.length" class="empty">
              <template v-if="filtered">
                <b>没有符合条件的记录</b>换个筛选条件试试<br />
                <button type="button" class="tt-btn" @click="resetFilters">清除筛选</button>
              </template>
              <template v-else>
                <b>今天还没有工作记录</b>办结的任务、完成的随访和发给患者的消息会按时间记在这里
              </template>
            </div>
            <div v-else class="logfull">
              <section v-for="part in activityParts" :key="part.label">
                <div class="part">{{ part.label }}</div>
                <TodayTimeline :items="part.items" full @open="openActivity" />
              </section>
            </div>
          </template>
        </div>

        <div class="qf">
          <span class="foot">
            <span>{{ footText }}</span>
            <span v-if="tab === 'open' && shownTasks.length" class="leg">
              <img :src="AGENT_ICON" alt="" width="16" height="16" />可请智能体分析该患者
            </span>
          </span>
          <RouterLink class="tt-link" :to="{ path: '/workspace/tasks', query: { pool: tab === 'open' ? 'MINE' : 'DONE' } }">
            {{ tab === 'open' ? '在工作台任务中分派或查看全部' : '在工作台任务中查看已办' }}
          </RouterLink>
        </div>
      </section>

      <aside class="rail">
        <section class="panel chat-panel" :class="{ idle: !chatRows.length }">
          <div class="ph">
            <h2>患者沟通</h2>
            <RouterLink class="tt-link" to="/workspace/care-chat">全部对话</RouterLink>
          </div>
          <div class="note">
            {{ chatNote }}
            <button v-if="chatError" type="button" class="tt-link" @click="loadChats">重新加载</button>
          </div>
          <div v-if="chatRows.length" class="clist">
            <button
              v-for="c in chatRows"
              :key="c.peopleId"
              type="button"
              class="ci"
              :class="{ read: !c.unreadCount }"
              :title="c.unreadCount ? `已等待 ${waitLabel(waitedMs(c))}` : undefined"
              @click="openChat(c)"
            >
              <span class="av" aria-hidden="true">{{ c.peopleName.slice(0, 1) }}</span>
              <span class="cbody">
                <b>{{ c.peopleName }}</b>
                <span v-if="c.unreadCount" class="u num">{{ c.unreadCount > 99 ? '99+' : c.unreadCount }}</span>
                <span class="m">{{ c.replied ? '我：' : '' }}{{ c.lastMessagePreview || '' }}</span>
              </span>
              <span class="w" :class="{ long: waitedMs(c) >= 3_600_000 }">
                <template v-if="c.unreadCount">
                  {{ chatWaitText(c.lastMessageAt, today) }}<span class="rep">回复</span>
                </template>
                <template v-else>{{ c.replied ? '已回复' : '已读' }}</template>
              </span>
            </button>
          </div>
        </section>

        <section v-if="tab === 'open'" class="panel log-panel">
          <div class="ph">
            <h2>今日记录</h2>
            <button v-if="activities.length" type="button" class="tt-link" @click="setTab('done')">查看全部</button>
          </div>
          <div class="mini">
            <TodayTimeline v-if="activities.length" :items="activities.slice(0, 4)" @open="openActivity" />
            <p v-else-if="activityError" class="mini-empty">
              {{ activityError }} <button type="button" class="tt-link" @click="loadActivities">重试</button>
            </p>
            <p v-else-if="!activityLoading" class="mini-empty">今天还没有工作记录</p>
          </div>
        </section>
      </aside>
    </div>

    <!-- 沟通抽屉 -->
    <el-drawer v-model="chatOpen" size="560px" append-to-body destroy-on-close class="tt-drawer">
      <template #header>
        <div v-if="chatTarget" class="oh">
          <h3>与{{ chatTarget.peopleName }}沟通</h3>
        </div>
      </template>
      <div v-if="chatTarget" class="chat-drawer">
        <div v-if="chatTasks.length" class="hintbar">
          <span>这位患者还有 {{ chatTasks.length }} 项待办：{{ chatTasks.map((t) => t.taskTypeLabel).join('、') }}</span>
          <button type="button" class="tt-link" @click="handleTask(chatTasks[0])">
            {{ needsCockpit(chatTasks[0]) ? '去驾驶舱' : '去处理' }}
          </button>
        </div>
        <div class="chat-host">
          <PatientChatView :people-id="chatTarget.peopleId" @read="onChatRead" />
        </div>
        <div class="chat-foot">
          <RouterLink class="tt-link" :to="`/workspace/care-chat/${chatTarget.peopleId}`">在患者沟通中查看</RouterLink>
          <button
            v-if="!chatTasks.length || !needsCockpit(chatTasks[0])"
            type="button"
            class="tt-link"
            @click="goCockpit(chatTarget.peopleId)"
          >
            去驾驶舱
          </button>
        </div>
      </div>
    </el-drawer>

    <!-- 公共池 -->
    <el-drawer v-model="poolOpen" size="460px" append-to-body class="tt-drawer">
      <template #header>
        <div class="oh"><h3>公共任务池</h3><small>机构内尚未领取的任务</small></div>
      </template>
      <div v-loading="poolLoading" class="ob">
        <div v-if="poolError" class="empty">
          <b>公共池加载失败</b>{{ poolError }}<br />
          <button type="button" class="tt-btn" @click="loadPool">重新加载</button>
        </div>
        <div v-else-if="!poolLoading && !rankedPool.length" class="empty">
          <b>公共池已清空</b>暂时没有待领取的任务
        </div>
        <div v-for="t in rankedPool" :key="t.id" class="pool">
          <div><b>{{ t.peopleName }}</b><span class="tt-type" :class="tagTone(t)">{{ t.taskTypeLabel }}</span></div>
          <p>{{ t.summary }}，<span class="due" :class="t.bucket">{{ dueText(t.offset) }}{{ (t.offset ?? -1) >= 0 ? '到期' : '' }}</span></p>
          <button type="button" class="tt-btn p s" :disabled="!!claiming" @click="claim(t)">
            {{ claiming === t.id ? '领取中' : '领取' }}
          </button>
        </div>
        <p v-if="poolTotal > rankedPool.length && rankedPool.length" class="pool-more">
          还有 {{ poolTotal - rankedPool.length }} 项，
          <RouterLink class="tt-link" :to="{ path: '/workspace/tasks', query: { pool: 'PUBLIC' } }">去工作台任务查看</RouterLink>
        </p>
      </div>
    </el-drawer>

    <!-- 记录详情 -->
    <el-drawer
      :model-value="!!activityDetail"
      size="420px"
      append-to-body
      class="tt-drawer"
      @update:model-value="(v: boolean) => !v && (activityDetail = null)"
    >
      <template #header>
        <div v-if="activityDetail" class="oh">
          <h3>{{ activityDetail.label }}</h3>
          <small>{{ activityDetail.peopleName }}，记录于 {{ clock(activityDetail.at) }}</small>
        </div>
      </template>
      <div v-if="activityDetail" class="ob">
        <dl class="tt-kv">
          <dt>处理结果</dt><dd>{{ activityDetail.summary }}</dd>
          <template v-if="activityDetail.detail && activityDetail.detail !== activityDetail.summary">
            <dt>原任务</dt><dd>{{ activityDetail.detail }}</dd>
          </template>
          <dt>操作人</dt><dd>{{ staffName }}</dd>
          <dt>健管组</dt><dd>{{ activityDetail.careTeamName || '未入组' }}</dd>
        </dl>
        <button
          v-if="ACTIVITY_SHEET[activityDetail.taskType || '']"
          type="button"
          class="tt-btn mt"
          @click="openActivitySheet(activityDetail)"
        >
          {{ ACTIVITY_SHEET[activityDetail.taskType || ''].label }}
        </button>
      </div>
    </el-drawer>

    <!-- 关联就诊人 -->
    <el-dialog
      :model-value="!!linkTask"
      title="关联就诊人"
      width="480px"
      append-to-body
      @update:model-value="(v: boolean) => !v && (linkTask = null)"
    >
      <dl v-loading="linkLoading" class="tt-kv">
        <dt>手机号</dt><dd>尾号 {{ linkPayload.mobileTail || '—' }} 一致</dd>
        <dt>申请信息</dt><dd>{{ [linkPayload.applicantName, linkPayload.applicantGender, linkPayload.applicantBirthday].filter(Boolean).join('，') || '—' }}</dd>
        <dt>已有档案</dt><dd>{{ [linkPayload.archiveName, linkPayload.archiveGender, linkPayload.archiveBirthday].filter(Boolean).join('，') || '—' }}</dd>
      </dl>
      <p class="tt-dlg-note">确认是同一人后再关联，拒绝后不会新建档案。</p>
      <template #footer>
        <el-button :loading="linkBusy" :disabled="linkLoading" @click="decideLink(false)">不是同一人</el-button>
        <el-button type="primary" :loading="linkBusy" :disabled="linkLoading" @click="decideLink(true)">关联此人</el-button>
      </template>
    </el-dialog>

    <WorkspaceTaskFormDialog
      :task-id="formTaskId"
      @closed="formTaskId = null"
      @submitted="onFormSubmitted"
      @saved="loadBoard"
      @open-intake="onFormIntake"
    />
    <JoinCareTeamDialog
      :people-id="joinTask?.peopleId || null"
      :people-name="joinTask?.peopleName || null"
      @closed="joinTask = null"
      @joined="onJoined"
      @create="joinTask = null; router.push('/workspace/care-teams')"
    />
    <HealthReportReviewDialog
      :report-id="report?.id || null"
      :mode="report?.mode || 'readonly'"
      :people-id="report?.peopleId || ''"
      @closed="report = null"
      @published="onReportSettled"
      @skipped="onReportSettled"
    />
    <FollowupRecordDetailDialog :followup-id="followupDetailId" @closed="followupDetailId = null" />
    <CockpitPatientSheet
      v-if="sheetMounted"
      v-model="sheetOpen"
      :people-id="sheetPeople.id"
      :patient-name="sheetPeople.name"
      :mode="sheetMode"
      :intake-followup-record-id="sheetFollowupId"
      :intake-purpose="sheetPurpose"
      intake-back-label="返回今日任务"
      @open-intake="onSheetIntake"
      @intake-submitted="sheetOpen = false"
    />
  </div>
</template>

<style src="./today-tasks/today-tasks.css"></style>
