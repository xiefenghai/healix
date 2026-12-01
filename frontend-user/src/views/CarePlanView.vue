<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import {
  asFoodList,
  asStringList,
  CARE_PLAN_CHECKIN_STATUS_LABELS,
  CARE_PLAN_TASK_CATEGORY_LABELS,
  CARE_PLAN_TIME_SLOT_LABELS,
  formatCarePlanLabel,
  formatCarePlanSource,
} from '../shared/care-plan-labels'
import { printCarePlan } from '../shared/care-plan-print'
import { patientDietNoteLines } from '../shared/care-plan-diet-notes'
import { alignGoalNarrative } from '../shared/care-plan-goal-metrics'
import ScienceSheet from '../shared/ScienceSheet.vue'
import { claimScienceOffer, type ScienceToday } from '../shared/science'
import CarePlanOverviewCard from './care-plan/CarePlanOverviewCard.vue'
import CarePlanGoalsPanel from './care-plan/CarePlanGoalsPanel.vue'
import CarePlanCheckinsPanel from './care-plan/CarePlanCheckinsPanel.vue'
import CarePlanTodayPanel from './care-plan/CarePlanTodayPanel.vue'
import CarePlanExecutionPanel from './care-plan/CarePlanExecutionPanel.vue'
import CarePlanExercisePanel from './care-plan/CarePlanExercisePanel.vue'
import CarePlanDietPanel from './care-plan/CarePlanDietPanel.vue'
import { statusLabel } from './care-plan/carePlanDisplay'
import { patientStore } from '../shared/patient-store'
import { currentPatientIdFromToken } from '../shared/patient-context'

const router = useRouter()
const route = useRoute()
type ModuleTab = 'overview' | 'goals' | 'exercise' | 'diet' | 'execution' | 'checkins' | 'today'
const MODULE_TABS: ModuleTab[] = [
  'overview',
  'goals',
  'exercise',
  'diet',
  'execution',
  'checkins',
]

function parseModuleTab(raw: unknown): ModuleTab {
  const t = String(raw || '').toLowerCase()
  if (t === 'today' || t === 'tasks') return 'today'
  if (t === 'goals' || t === 'goal' || t === 'health-goals') return 'goals'
  if (t === 'exercise' || t === 'sport') return 'exercise'
  if (t === 'diet' || t === 'food') return 'diet'
  if (t === 'execution' || t === 'exec') return 'execution'
  if (t === 'checkins' || t === 'checkin' || t === 'punch') return 'checkins'
  if (t === 'overview' || t === 'plan') return 'overview'
  return 'overview'
}

/** overview 为首屏；history 为次要入口全屏态；支持 ?tab= 深链 */
const moduleTab = ref<ModuleTab>(parseModuleTab(route.query.tab))
const viewMode = ref<'main' | 'historyList' | 'historyDetail'>('main')
const dayOffset = ref<0 | 1>(route.query.day === 'yesterday' ? 1 : 0)
const loading = ref(true)
const today = ref<any>(null)
const overview = ref<any>(null)
const busyId = ref<string | null>(null)
const scienceOffer = ref<ScienceToday | null>(null)
const historyList = ref<any[]>([])
const historyLoading = ref(false)
const historyDetail = ref<any>(null)
const historyDetailLoading = ref(false)
const historyCheckins = ref<any[]>([])
const historyCheckinsLoading = ref(false)
const exporting = ref(false)
const showCheckins = ref(false)
const mainCheckins = ref<any[]>([])
const mainCheckinsLoading = ref(false)

const moduleTabs = [
  { name: 'overview' as const, title: '方案总览' },
  { name: 'goals' as const, title: '方案目标' },
  { name: 'exercise' as const, title: '运动计划' },
  { name: 'diet' as const, title: '饮食计划' },
  { name: 'execution' as const, title: '执行计划' },
  { name: 'checkins' as const, title: '打卡详情' },
]

const viewingHistoryDetail = computed(() => viewMode.value === 'historyDetail' && !!historyDetail.value)

const planTitle = computed(() => {
  if (viewingHistoryDetail.value) return historyDetail.value.title || '历史方案'
  return today.value?.planTitle || overview.value?.plan?.title || '管理方案'
})
/** 概览主标题：取「·」前短名，贴近稿面子短标题 */
const overviewTitle = computed(() => {
  const raw = String(planTitle.value || '').trim()
  const head = raw.split(/[·|｜]/)[0]?.trim()
  if (head && head.length >= 2 && head.length < raw.length) return head
  return raw.length > 22 ? raw.slice(0, 22) + '…' : raw || '管理方案'
})
const navTitle = computed(() => {
  if (viewMode.value === 'historyList') return '历史方案'
  if (viewMode.value === 'historyDetail') return planTitle.value
  return '健康管理方案详情'
})
/** 当前家庭成员姓名（副标题归属） */
const memberName = ref('')
/** 就诊人性别，用于总览头图男女插画 */
const memberGender = ref('')
/** 专属健管师（真实姓名，无则总览隐藏） */
const staffName = ref('')
const staffAvatarUrl = ref('')

const version = computed(() => {
  if (viewingHistoryDetail.value) return historyDetail.value
  return overview.value?.activeVersion || null
})

const exercise = computed(() => (version.value?.exercise as Record<string, unknown>) || {})
const diet = computed(() => (version.value?.diet as Record<string, unknown>) || {})
const execution = computed(() => (version.value?.execution as Record<string, unknown>) || {})
const tasks = computed(() => {
  const fromVersion = version.value?.tasks
  if (Array.isArray(fromVersion) && fromVersion.length) return fromVersion
  return Array.isArray(execution.value.tasks) ? execution.value.tasks : []
})

const exercisePrecautions = computed(() => asStringList(exercise.value.precautions))
const exerciseContraindications = computed(() => asStringList(exercise.value.contraindications))
const dietPrinciples = computed(() => asStringList(diet.value.principles))
const dietRecommended = computed(() => asFoodList(diet.value.recommended))
const dietLimited = computed(() => asFoodList(diet.value.limited))
const dietNoteLines = computed(() => patientDietNoteLines(String(diet.value.notes || '')))
const dietCalorieHint = computed(() => String(diet.value.calorieHint || '').trim())
const dietEnergy = computed(() => {
  const t = diet.value.energyTarget as
    | { energyKcal?: number; carbG?: number; proteinG?: number; fatG?: number }
    | undefined
  return t && typeof t.energyKcal === 'number' && t.energyKcal > 0 ? t : null
})
const planTasks = computed(() =>
  (tasks.value as any[]).filter((t) => t && t.enabled !== false && String(t.title || '').trim()),
)

const todayTasks = computed(() => (Array.isArray(today.value?.tasks) ? today.value.tasks : []))
const todayTotal = computed(() => Number(today.value?.totalTasks || todayTasks.value.length || 0))
const todayDone = computed(() => {
  if (today.value?.doneTasks != null) return Number(today.value.doneTasks)
  return todayTasks.value.filter((t: any) => t.checkinStatus === 'DONE').length
})

/** B 端目标摘要：展示前用结构化 phaseGoals 校正体重/血压，避免页间打架 */
const goalText = computed(() => {
  const raw = viewingHistoryDetail.value
    ? historyDetail.value?.goalSummary || (exercise.value.goal as string) || ''
    : overview.value?.plan?.goalSummary || (exercise.value.goal as string) || ''
  return alignGoalNarrative(String(raw || ''), phaseGoalItems.value)
})

/** B 端方案总结 contextSnapshot.summary */
const planSummaryText = computed(() => {
  const snap = version.value?.contextSnapshot
  const raw = snap && typeof snap === 'object' ? (snap as { summary?: unknown }).summary : null
  return typeof raw === 'string' ? raw.trim() : ''
})

const hasOverview = computed(() => !!(overview.value?.plan || overview.value?.activeVersion))
const canExport = computed(() => {
  if (loading.value) return false
  if (viewMode.value === 'historyList') return false
  if (viewMode.value === 'historyDetail' && !historyDetail.value) return false
  return !!(version.value || overview.value?.plan)
})

const planStatus = computed(() => {
  if (viewingHistoryDetail.value) return historyDetail.value?.status || 'ARCHIVED'
  return overview.value?.activeVersion ? 'ACTIVE' : overview.value?.plan?.status
})

/** phaseGoals / healthGoals 统一取出 */
function pickGoalsBlob(src: any): { items?: any[]; primaryGoalId?: string; primaryMetric?: string } | null {
  const hg = src?.healthGoals
  if (hg && typeof hg === 'object') return hg
  const pg = src?.phaseGoals
  if (pg && typeof pg === 'object') return pg
  return null
}

const phaseGoals = computed(() => {
  return (
    pickGoalsBlob(version.value) ||
    pickGoalsBlob(overview.value?.activeVersion) ||
    pickGoalsBlob(overview.value?.plan) ||
    null
  )
})

const phaseGoalItems = computed(() => {
  const items = phaseGoals.value?.items
  return Array.isArray(items) ? items.filter((i) => i && typeof i === 'object') : []
})

const checkinRows = computed(() =>
  viewingHistoryDetail.value ? historyCheckins.value : mainCheckins.value,
)
const checkinsLoading = computed(() =>
  viewingHistoryDetail.value ? historyCheckinsLoading.value : mainCheckinsLoading.value,
)
const checkinRangeDays = ref<7 | 30 | 90>(7)

interface FoodAllergyItem {
  allergenName: string
  category: string
  allergyType: string
  highRisk: boolean
  effective: boolean
}
const allergyItems = ref<FoodAllergyItem[]>([])

const allergyReminder = computed(() => {
  const food = allergyItems.value.filter(
    (i) => i.effective && (i.category === 'FOOD' || i.category === 'OTHER'),
  )
  const avoid = food
    .filter((i) => i.allergyType !== 'INTOLERANCE')
    .map((i) => ({ name: i.allergenName, highRisk: i.highRisk }))
  const intolerances = food.filter((i) => i.allergyType === 'INTOLERANCE').map((i) => i.allergenName)
  const planAvoid = Array.isArray(diet.value.allergensAvoid) ? (diet.value.allergensAvoid as any[]) : []
  for (const x of planAvoid) {
    if (x?.source === 'ARCHIVE') continue
    const name = String(typeof x === 'string' ? x : x?.label || '').trim()
    if (name && !avoid.some((a) => a.name === name)) avoid.push({ name, highRisk: false })
  }
  return { avoid, intolerances, highRisk: avoid.some((a) => a.highRisk) }
})

function ymd(d: Date) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

function checkinDay() {
  const d = new Date()
  if (dayOffset.value) d.setDate(d.getDate() - dayOffset.value)
  return ymd(d)
}

function fetchDay() {
  return api<{ data: any }>(`/api/c/v1/me/care-plan/today?date=${checkinDay()}`)
}

async function switchDay(offset: 0 | 1) {
  if (dayOffset.value === offset) return
  dayOffset.value = offset
  try {
    today.value = (await fetchDay()).data
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载失败')
  }
}

function formatHistoryTime(iso?: string) {
  if (!iso) return ''
  return String(iso).replace('T', ' ').slice(0, 16)
}

async function loadHistoryList() {
  historyLoading.value = true
  try {
    const res = await api<{ data: any[] }>('/api/c/v1/me/care-plan/versions')
    historyList.value = res.data || []
  } catch (e) {
    historyList.value = []
    showToast(e instanceof Error ? e.message : '历史方案加载失败')
  } finally {
    historyLoading.value = false
  }
}

async function openHistory(item: any) {
  if (!item?.id) return
  historyDetailLoading.value = true
  historyCheckins.value = []
  showCheckins.value = false
  try {
    const res = await api<{ data: any }>(`/api/c/v1/me/care-plan/versions/${item.id}`)
    historyDetail.value = {
      ...res.data,
      title: res.data?.title || item.title,
      status: item.status,
      goalSummary: item.goalSummary || res.data?.goalSummary || '',
    }
    viewMode.value = 'historyDetail'
    moduleTab.value = 'overview'
    void loadHistoryCheckins(item.id, res.data?.publishedAt)
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载失败')
  } finally {
    historyDetailLoading.value = false
  }
}

async function loadHistoryCheckins(versionId: string, publishedAt?: string) {
  historyCheckinsLoading.value = true
  try {
    const params = new URLSearchParams()
    if (publishedAt) {
      const from = String(publishedAt).slice(0, 10)
      if (/^\d{4}-\d{2}-\d{2}$/.test(from)) params.set('from', from)
    }
    params.set('to', new Date().toISOString().slice(0, 10))
    const qs = params.toString()
    const res = await api<{ data: any[] }>(
      `/api/c/v1/me/care-plan/versions/${versionId}/checkins${qs ? `?${qs}` : ''}`,
    )
    historyCheckins.value = res.data || []
  } catch (e) {
    historyCheckins.value = []
    showToast(e instanceof Error ? e.message : '打卡记录加载失败')
  } finally {
    historyCheckinsLoading.value = false
  }
}

function openHistoryList() {
  viewMode.value = 'historyList'
  historyDetail.value = null
  if (!historyList.value.length) void loadHistoryList()
}

function closeHistoryDetail() {
  historyDetail.value = null
  historyCheckins.value = []
  showCheckins.value = false
  viewMode.value = 'historyList'
}

function onNavBack() {
  if (viewMode.value === 'historyDetail') {
    closeHistoryDetail()
    return
  }
  if (viewMode.value === 'historyList') {
    viewMode.value = 'main'
    return
  }
  if (moduleTab.value !== 'overview') {
    moduleTab.value = 'overview'
    void router.replace({ query: { ...route.query, tab: undefined } })
    return
  }
  // 无历史栈时兜底回首页
  if (typeof window !== 'undefined' && window.history.length > 1) {
    router.back()
    return
  }
  void router.replace('/')
}

/** 与首页一致：先跳沟通页，会话预热放后台 */
function goChat() {
  void api<{ data: { thread?: { id?: string } } }>('/api/c/v1/care-chat/contact', {
    method: 'POST',
  }).catch(() => null)
  void router.push('/chat')
}

async function resolveStaffNameFromThread(threadId: string): Promise<string> {
  try {
    const res = await api<{
      data: { messages?: Array<{ senderType?: string; senderName?: string }> }
    }>(`/api/c/v1/care-chat/threads/${threadId}`)
    const msgs = res.data?.messages || []
    for (let i = msgs.length - 1; i >= 0; i--) {
      const m = msgs[i]
      if ((m.senderType || '').toUpperCase() === 'STAFF' && m.senderName?.trim()) {
        return m.senderName.trim()
      }
    }
  } catch {
    /* ignore */
  }
  return ''
}

function rangeFromDate(days: 7 | 30 | 90) {
  const d = new Date()
  d.setHours(0, 0, 0, 0)
  d.setDate(d.getDate() - (days - 1))
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

async function loadMainCheckins(days: 7 | 30 | 90 = checkinRangeDays.value) {
  const versionId = overview.value?.activeVersion?.id || version.value?.id
  if (!versionId || viewingHistoryDetail.value) return
  checkinRangeDays.value = days
  mainCheckinsLoading.value = true
  try {
    const params = new URLSearchParams()
    let from = rangeFromDate(days)
    const publishedAt = version.value?.publishedAt
    if (publishedAt) {
      const pub = String(publishedAt).slice(0, 10)
      if (/^\d{4}-\d{2}-\d{2}$/.test(pub) && pub > from) from = pub
    }
    params.set('from', from)
    params.set('to', new Date().toISOString().slice(0, 10))
    const qs = params.toString()
    const res = await api<{ data: any[] }>(
      `/api/c/v1/me/care-plan/versions/${versionId}/checkins?${qs}`,
    )
    mainCheckins.value = res.data || []
  } catch {
    mainCheckins.value = []
  } finally {
    mainCheckinsLoading.value = false
  }
}

function ensureMainCheckins() {
  void loadMainCheckins(checkinRangeDays.value)
}

function onCheckinRangeChange(days: 7 | 30 | 90) {
  if (viewingHistoryDetail.value) {
    checkinRangeDays.value = days
    return
  }
  void loadMainCheckins(days)
}

function goModule(name: ModuleTab, ev?: Event) {
  moduleTab.value = name
  showCheckins.value = false
  const nextQuery: Record<string, string | string[]> = { ...route.query } as Record<
    string,
    string | string[]
  >
  if (name === 'overview') delete nextQuery.tab
  else nextQuery.tab = name
  void router.replace({ query: nextQuery })
  if (name === 'checkins' && !viewingHistoryDetail.value) void ensureMainCheckins()
  const tabEl = ev?.currentTarget
  if (tabEl instanceof HTMLElement) {
    tabEl.scrollIntoView({ behavior: 'smooth', inline: 'center', block: 'nearest' })
  }
  if (typeof window !== 'undefined') {
    window.scrollTo({ top: 0, behavior: 'smooth' })
  }
}

watch(
  () => String(route.query.tab || ''),
  (tab) => {
    if (viewMode.value !== 'main') return
    const next = parseModuleTab(tab)
    if ((MODULE_TABS as string[]).includes(next) || next === 'today') {
      if (moduleTab.value !== next) {
        moduleTab.value = next
        showCheckins.value = false
      }
      if (next === 'checkins') void ensureMainCheckins()
    }
  },
)

async function exportPdf() {
  if (!canExport.value || exporting.value) return
  if (viewingHistoryDetail.value && historyCheckinsLoading.value) {
    showToast('打卡记录还在加载，请稍后再导出')
    return
  }
  exporting.value = true
  try {
    const current = version.value
    const healthGoals = current?.healthGoals || current?.phaseGoals || null
    const ok = await printCarePlan({
      title: planTitle.value,
      peopleName: memberName.value || undefined,
      goalSummary: goalText.value,
      source: current?.source,
      status: current?.status || (overview.value?.activeVersion ? 'ACTIVE' : undefined),
      signStatus: current?.signStatus,
      versionLabel: current?.versionLabel,
      publishedAt: current?.publishedAt,
      healthGoals,
      exercise: current?.exercise,
      diet: current?.diet,
      execution: {
        horizonDays: typeof execution.value?.horizonDays === 'number' ? execution.value.horizonDays : undefined,
        tasks: planTasks.value,
      },
      checkins: viewingHistoryDetail.value ? historyCheckins.value : undefined,
      allergyAlert: {
        avoid: allergyReminder.value.avoid,
        intolerances: allergyReminder.value.intolerances,
      },
      audience: 'patient',
    })
    if (!ok) showToast('唤起打印失败，请检查浏览器设置')
  } finally {
    exporting.value = false
  }
}

onMounted(async () => {
  try {
    const [t, o, a, p, versions] = await Promise.all([
      fetchDay(),
      api<{ data: any }>('/api/c/v1/me/care-plan'),
      api<{ data: { items: FoodAllergyItem[] } }>('/api/c/v1/me/allergies').catch(() => null),
      api<{ data: { displayName?: string; gender?: string } }>('/api/c/v1/profile').catch(() => null),
      api<{ data: Array<{ staffName?: string | null; staffAvatarUrl?: string | null }> }>(
        '/api/c/v1/me/care-plan/versions',
      ).catch(() => null),
    ])
    today.value = t.data
    overview.value = o.data
    allergyItems.value = a?.data?.items || []
    memberName.value = String(p?.data?.displayName || '').trim()
    memberGender.value = String(p?.data?.gender || patientStore.state.gender || '').trim()
    const fromVer = (versions?.data || [])
      .map((v) => ({
        name: String(v.staffName || '').trim(),
        avatar: String(v.staffAvatarUrl || '').trim(),
      }))
      .find((v) => v.name)
    let name =
      fromVer?.name ||
      String(o.data?.activeVersion?.staffName || o.data?.plan?.staffName || '').trim()
    // 与首页一致：方案无姓名时从当前就诊人会话补档
    if (!name) {
      try {
        const patientId = currentPatientIdFromToken()
        const threadsRes = await api<{
          data: Array<{ id?: string; peopleId?: string }>
        }>('/api/c/v1/care-chat/threads').catch(() => null)
        const list = threadsRes?.data || []
        const mine = patientId ? list.filter((t) => t.peopleId === patientId) : list
        const threadId = mine.map((t) => t.id).find(Boolean)
        if (threadId) name = await resolveStaffNameFromThread(threadId)
      } catch {
        /* ignore */
      }
    }
    staffName.value = name
    staffAvatarUrl.value =
      fromVer?.avatar ||
      String(o.data?.activeVersion?.staffAvatarUrl || o.data?.plan?.staffAvatarUrl || '').trim()
    if (!dayOffset.value) await offerScience()
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载失败')
  } finally {
    loading.value = false
  }
})

async function offerScience() {
  if (scienceOffer.value) return
  const offer = await claimScienceOffer()
  if (offer) scienceOffer.value = offer
}

async function checkin(taskId: string, status: string) {
  busyId.value = taskId
  try {
    await api(`/api/c/v1/me/care-plan/tasks/${taskId}/checkins`, {
      method: 'POST',
      body: JSON.stringify({ status, checkinDate: checkinDay() }),
    })
    showToast({
      type: 'success',
      message: status === 'DONE' ? (dayOffset.value ? '已补打' : '已完成') : '已跳过',
    })
    today.value = (await fetchDay()).data
    if (status === 'DONE' && !dayOffset.value) await offerScience()
  } catch (e) {
    showToast(e instanceof Error ? e.message : '操作失败')
  } finally {
    busyId.value = null
  }
}

watch(viewMode, (m) => {
  if (m === 'historyList' && !historyList.value.length && !historyLoading.value) {
    void loadHistoryList()
  }
})
</script>

<template>
  <div
    class="page"
    :class="{ 'page-overview': viewMode === 'main' && moduleTab === 'overview' && !loading }"
  >
    <ScienceSheet v-if="scienceOffer" :offer="scienceOffer" @close="scienceOffer = null" />
    <van-nav-bar
      :title="navTitle"
      fixed
      placeholder
      :border="false"
      :class="{ 'nav-clear': viewMode === 'main' && moduleTab === 'overview' }"
    >
      <template #left>
        <button type="button" class="nav-back" aria-label="返回" @click="onNavBack">
          <span class="nav-back-ico" aria-hidden="true">‹</span>
        </button>
      </template>
      <template #right>
        <div v-if="viewMode === 'main'" class="nav-right">
          <button
            type="button"
            class="nav-icon"
            aria-label="历史版本"
            @click="openHistoryList"
          >
            <van-icon name="notes-o" size="20" />
          </button>
          <button
            v-if="canExport"
            type="button"
            class="nav-icon"
            :disabled="exporting"
            :aria-label="exporting ? '导出中' : '分享方案'"
            @click="exportPdf"
          >
            <van-icon :name="exporting ? 'loading' : 'share-o'" size="20" />
          </button>
        </div>
        <button
          v-else-if="viewMode === 'historyDetail' && canExport"
          type="button"
          class="nav-icon"
          :disabled="exporting"
          :aria-label="exporting ? '导出中' : '分享方案'"
          @click="exportPdf"
        >
          <van-icon :name="exporting ? 'loading' : 'share-o'" size="20" />
        </button>
      </template>
    </van-nav-bar>

    <van-loading v-if="loading" vertical class="loading">加载中</van-loading>

    <template v-else>
      <!-- 历史列表 -->
      <template v-if="viewMode === 'historyList'">
        <van-loading v-if="historyLoading" vertical class="loading">加载中</van-loading>
        <van-empty v-else-if="!historyList.length" description="暂无历史方案" image-size="64" />
        <section v-else class="card list-card">
          <button
            v-for="item in historyList"
            :key="item.id"
            type="button"
            class="history-item"
            @click="openHistory(item)"
          >
            <div class="history-main">
              <div class="history-title-row">
                <strong>{{ item.title || '管理方案' }}</strong>
                <span class="tag" :class="{ active: item.status === 'ACTIVE' }">
                  {{ statusLabel(item.status) }}
                </span>
              </div>
              <p v-if="item.goalSummary" class="history-summary">{{ item.goalSummary }}</p>
              <p class="meta">
                {{
                  [formatCarePlanSource(item.source), formatHistoryTime(item.createdAt)]
                    .filter(Boolean)
                    .join(' · ')
                }}
              </p>
            </div>
            <van-icon name="arrow" class="history-arrow" />
          </button>
        </section>
      </template>

      <!-- 主内容 / 历史详情 -->
      <template v-else>
        <van-loading v-if="historyDetailLoading" vertical class="loading">加载中</van-loading>
        <van-empty
          v-else-if="viewMode === 'main' && !hasOverview && !todayTasks.length"
          description="暂无已发布方案"
          image-size="64"
        />

        <template v-else>
          <div v-if="viewingHistoryDetail" class="history-actions">
            <button type="button" class="chip-btn" :class="{ on: !showCheckins }" @click="showCheckins = false">
              方案内容
            </button>
            <button type="button" class="chip-btn" :class="{ on: showCheckins }" @click="showCheckins = true">
              打卡记录
              <span v-if="historyCheckins.length">{{ historyCheckins.length }}</span>
            </button>
          </div>

          <template v-if="showCheckins && viewingHistoryDetail">
            <section class="card">
              <van-loading v-if="historyCheckinsLoading" vertical class="loading">加载中</van-loading>
              <van-empty
                v-else-if="!historyCheckins.length"
                description="该版本暂无打卡记录"
                image-size="56"
              />
              <div v-else class="checkin-history-list">
                <div
                  v-for="row in historyCheckins"
                  :key="row.id || `${row.checkinDate}-${row.taskId}-${row.timeSlot}`"
                  class="checkin-history-item"
                >
                  <div class="checkin-history-main">
                    <strong>{{ row.taskTitle || '任务' }}</strong>
                    <span
                      class="checkin-status"
                      :class="{
                        done: row.status === 'DONE',
                        skipped: row.status === 'SKIPPED',
                        missed: row.status === 'MISSED',
                      }"
                    >
                      {{ formatCarePlanLabel(CARE_PLAN_CHECKIN_STATUS_LABELS, row.status) }}
                    </span>
                  </div>
                  <p class="meta">
                    {{
                      [
                        row.checkinDate,
                        formatCarePlanLabel(CARE_PLAN_TASK_CATEGORY_LABELS, row.taskCategory),
                        formatCarePlanLabel(CARE_PLAN_TIME_SLOT_LABELS, row.timeSlot),
                      ]
                        .filter(Boolean)
                        .join(' · ')
                    }}
                  </p>
                  <p v-if="row.note" class="checkin-note">{{ row.note }}</p>
                </div>
              </div>
            </section>
          </template>

          <template v-else>
            <!-- 设计稿顶栏 6 Tab（横向滑动 + 右侧渐隐暗示） -->
            <nav class="plan-tabs" aria-label="方案模块">
              <div class="plan-tabs-track">
                <button
                  v-for="t in moduleTabs"
                  :key="t.name"
                  type="button"
                  class="plan-tab"
                  :class="{ active: moduleTab === t.name }"
                  @click="goModule(t.name, $event)"
                >
                  <span class="plan-tab-label">{{ t.title }}</span>
                </button>
              </div>
              <div class="plan-tabs-fade" aria-hidden="true" />
            </nav>

            <CarePlanOverviewCard
              v-if="moduleTab === 'overview' && (hasOverview || viewingHistoryDetail)"
              :title="overviewTitle"
              :status="planStatus"
              :published-at="version?.publishedAt"
              :horizon-days="typeof execution.horizonDays === 'number' ? execution.horizonDays : null"
              :goal-summary="goalText"
              :plan-summary="planSummaryText"
              :goal-items="phaseGoalItems"
              :goal-total="phaseGoalItems.length"
              :gender="memberGender"
              :staff-name="staffName"
              :staff-avatar-url="staffAvatarUrl"
              :history-mode="viewingHistoryDetail"
              @go-goals="goModule('goals')"
              @go-chat="goChat"
            />

            <CarePlanGoalsPanel
              v-else-if="moduleTab === 'goals'"
              :items="phaseGoalItems"
              :tip-text="goalText"
            />

            <CarePlanExecutionPanel
              v-else-if="moduleTab === 'execution'"
              :goal-text="goalText"
              :goal-items="phaseGoalItems"
              :plan-tasks="planTasks"
            />

            <CarePlanTodayPanel
              v-else-if="moduleTab === 'today'"
              :tasks="todayTasks"
              :day-offset="dayOffset"
              :today-done="todayDone"
              :today-total="todayTotal"
              :busy-id="busyId"
              @switch-day="switchDay"
              @checkin="checkin"
              @record="(p) => router.push(p)"
            />

            <CarePlanExercisePanel
              v-else-if="moduleTab === 'exercise'"
              :exercise="exercise"
              :goal-items="phaseGoalItems"
              :precautions="exercisePrecautions"
              :contraindications="exerciseContraindications"
              :gender="memberGender"
            />

            <CarePlanDietPanel
              v-else-if="moduleTab === 'diet'"
              :diet="diet"
              :principles="dietPrinciples"
              :recommended="dietRecommended"
              :limited="dietLimited"
              :note-lines="dietNoteLines"
              :calorie-hint="dietCalorieHint"
              :energy="dietEnergy"
              :allergy="allergyReminder"
              @go-diet="router.push('/diet')"
              @prefill="router.push({ path: '/diet/add', query: { prefill: '1' } })"
            />

            <CarePlanCheckinsPanel
              v-else-if="moduleTab === 'checkins'"
              :rows="checkinRows"
              :loading="checkinsLoading"
              :expected-daily="planTasks.length"
              :plan-started-at="version?.publishedAt"
              :horizon-days="typeof execution.horizonDays === 'number' ? execution.horizonDays : null"
              @change-range="onCheckinRangeChange"
            />
          </template>
        </template>
      </template>
    </template>
  </div>
</template>

<style scoped>
.page {
  min-height: 100dvh;
  background: #f8fafc;
  padding-bottom: calc(32px + env(safe-area-inset-bottom, 0px));
  box-sizing: border-box;
}
.page-overview {
  background: #f8fafc;
}
.loading {
  padding: 48px 0;
}
:deep(.van-nav-bar) {
  z-index: 30;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(10px);
}
:deep(.van-nav-bar.nav-clear) {
  background: transparent;
  backdrop-filter: none;
}
:deep(.van-nav-bar__title) {
  font-size: 16px;
  font-weight: 700;
  color: #1d2129;
  max-width: 200px;
}
:deep(.van-nav-bar .van-icon) {
  color: #102a43;
}
:deep(.van-nav-bar__left) {
  padding: 0;
  margin: 0;
}
.nav-back {
  display: grid;
  place-items: center;
  width: 36px;
  height: 36px;
  margin-left: -6px;
  border: 0;
  background: transparent;
  color: #102a43;
  padding: 0;
  font-family: inherit;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.nav-back:active {
  opacity: 0.72;
}
.nav-back-ico {
  display: block;
  font-size: 28px;
  font-weight: 400;
  line-height: 1;
  transform: translateY(-1px);
}
.nav-right {
  display: flex;
  align-items: center;
  gap: 8px;
}
.nav-icon {
  border: 0;
  background: transparent;
  color: #1d2129;
  padding: 4px;
  display: grid;
  place-items: center;
  font-family: inherit;
  cursor: pointer;
}
.nav-icon:disabled {
  opacity: 0.6;
}
.nav-icon:active {
  opacity: 0.72;
}
.plan-tabs {
  position: sticky;
  top: 46px;
  z-index: 20;
  height: 46px;
  background: #ffffff;
  border-bottom: 1px solid #eef2f6;
  box-sizing: border-box;
  /* 防止下方卡片/装饰层的 z-index 盖住吸顶 Tab */
  isolation: isolate;
}
.plan-tabs-track {
  display: flex;
  flex-wrap: nowrap;
  align-items: stretch;
  gap: 2px;
  height: 100%;
  overflow-x: auto;
  overflow-y: hidden;
  white-space: nowrap;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
  -ms-overflow-style: none;
  /* 右侧多留空间，末项可滑出渐隐遮罩 */
  padding: 0 28px 0 8px;
  box-sizing: border-box;
}
.plan-tabs-track::-webkit-scrollbar {
  display: none;
  width: 0;
  height: 0;
  background: transparent;
}
/* 右侧渐隐：暗示还可横向滑动 */
.plan-tabs-fade {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 1px;
  width: 30px;
  pointer-events: none;
  background: linear-gradient(to right, rgba(255, 255, 255, 0), #ffffff 72%, #f8fafc);
  z-index: 1;
}
.plan-tab {
  flex: 0 0 auto;
  flex-shrink: 0;
  border: 0;
  background: transparent;
  color: #64748b;
  font-size: 14px;
  font-weight: 600;
  line-height: 1;
  height: 100%;
  padding: 0 12px;
  font-family: inherit;
  position: relative;
  white-space: nowrap;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
.plan-tab-label {
  display: inline-block;
  white-space: nowrap;
}
.plan-tab.active {
  color: #239b72;
  font-weight: 800;
}
/* 下划线贴合文字：左右各留 10px padding 内缩，略宽于字但不越界 */
.plan-tab.active::after {
  content: '';
  position: absolute;
  left: 10px;
  right: 10px;
  bottom: 0;
  height: 2.5px;
  border-radius: 999px;
  background: #239b72;
}
.history-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 12px 16px 0;
}
.chip-btn {
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #64748b;
  border-radius: 999px;
  padding: 7px 12px;
  font-size: 12px;
  font-weight: 700;
  font-family: inherit;
}
.chip-btn.on {
  border-color: transparent;
  background: #ecfdf5;
  color: #059669;
}
.chip-btn.ghost {
  color: #1677ff;
  border-color: #bfdbfe;
}
.chip-btn span {
  margin-left: 4px;
  color: #94a3b8;
}
.card {
  margin: 12px 16px 0;
  padding: 16px;
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(0, 0, 0, 0.03);
}
.list-card {
  padding: 4px 16px 8px;
}
.history-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  border: 0;
  background: transparent;
  text-align: left;
  padding: 12px 0;
  color: inherit;
  font-family: inherit;
}
.history-item + .history-item {
  border-top: 1px solid #f1f5f9;
}
.history-main {
  flex: 1;
  min-width: 0;
}
.history-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.history-title-row strong {
  font-size: 15px;
  font-weight: 800;
}
.tag {
  display: inline-block;
  font-size: 11px;
  font-weight: 600;
  color: #0f766e;
  background: #ecfdf5;
  border-radius: 999px;
  padding: 2px 8px;
}
.tag.active {
  color: #047857;
  background: #d1fae5;
}
.history-summary {
  margin: 4px 0 0;
  font-size: 13px;
  color: #475569;
  line-height: 1.45;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
}
.meta {
  margin: 4px 0 0;
  font-size: 12px;
  color: #94a3b8;
}
.history-arrow {
  color: #cbd5e1;
  flex-shrink: 0;
}
.checkin-history-item {
  padding: 12px 0;
}
.checkin-history-item + .checkin-history-item {
  border-top: 1px solid #f1f5f9;
}
.checkin-history-main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.checkin-history-main strong {
  font-size: 14px;
  font-weight: 700;
}
.checkin-status {
  flex-shrink: 0;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #f8fafc;
  color: #94a3b8;
}
.checkin-status.done {
  background: #ecfdf5;
  color: #047857;
}
.checkin-status.skipped {
  background: #eff6ff;
  color: #1d4ed8;
}
.checkin-status.missed {
  background: #fff1f2;
  color: #be123c;
}
.checkin-note {
  margin: 6px 0 0;
  font-size: 13px;
  color: #475569;
  line-height: 1.45;
}
:deep(.van-empty) {
  padding: 36px 0;
}
:deep(.van-empty__description) {
  color: #94a3b8;
  font-size: 13px;
}
</style>
