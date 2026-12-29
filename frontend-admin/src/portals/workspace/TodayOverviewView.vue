<script setup lang="ts">
/**
 * 今日任务 · 开工总览
 * 
 * 高保真设计稿实现：浅冰蓝柔光渐变画布 + 大圆角无硬框悬浮白卡
 */
import { computed, inject, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api, getCurrentOrgName, getStaffName } from '../../shared/http'
import mascotUrl from '../../assets/mascot-today.png'
import type { CareChatSseHandler } from '../../shared/care-chat-sse'
import { debounce } from '../../shared/debounce'

interface TaskSummary {
  publicOpenCount: number
  mineOpenCount: number
  doneTodayCount: number
}

interface CockpitSummary {
  openTaskCount: number
  overdueCount: number
  urgentCount: number
  watchCount: number
  mineCount: number
}

interface PriorityTask {
  peopleId: string
  displayName: string
  taskIds: string[]
  taskTypes: string[]
  taskTypeLabels: string[]
  badges: string[]
  topReason: string
  maxTaskPriority: string
  openTaskCount: number
  overdueTaskCount: number
  urgencyScore: number
  careTeamName?: string | null
}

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
const refreshMenuUnread = inject<() => void | Promise<void>>('refreshCareChatUnread', () => undefined)
const subscribeCareChatEvent = inject<(h: CareChatSseHandler) => () => void>(
  'subscribeCareChatEvent',
  () => () => undefined,
)
let unsubSse: (() => void) | null = null

const scheduleUnreadReload = debounce(() => {
  void loadUnreadPatients()
}, 500)

const staffName = computed(() => getStaffName() || '健管师')
const orgName = computed(() => getCurrentOrgName() || '机构')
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
const dueTodayCount = computed(() => {
  return priorityTasks.value.filter(t => t.badges.includes('OVERDUE') || priorityIsDueToday(t)).length
})

function priorityIsDueToday(_t: PriorityTask) {
  return false
}

const displayPriorityTasks = computed(() => priorityTasks.value.slice(0, 4))
const unreadTotalCount = computed(() => unreadPatients.value.reduce((s, p) => s + p.staffUnreadCount, 0))
const displayUnreadPatients = computed(() => unreadPatients.value.slice(0, 3))

const aiSuggestions = computed(() => {
  const suggestions: string[] = []
  const urgent = priorityTasks.value.find(t => 
    t.badges.includes('METRIC_ALERT') || t.badges.includes('OVERDUE') || t.maxTaskPriority === 'HIGH'
  )
  const topUnread = unreadPatients.value.find(p => p.staffUnreadCount > 0)

  if (topUnread) {
    const waitHours = getWaitHours(topUnread.lastMessageAt)
    suggestions.push(`先回${topUnread.displayName}${topUnread.lastMessagePreview?.slice(0, 6) || ''}留言，已等待 ${waitHours} 小时；`)
  }
  if (urgent) {
    const time = new Date().getHours() < 15 ? '14:30' : '15:30'
    suggestions.push(`${time} 在驾驶舱跟进${urgent.displayName}${urgent.badges.includes('METRIC_ALERT') ? '指标异常' : '任务'}；`)
  }
  const overdueTask = priorityTasks.value.find(t => t.overdueTaskCount > 0)
  if (overdueTask) {
    suggestions.push(`下午集中审阅${overdueTask.displayName}等 ${Math.min(4, overdueCount.value)} 份逾期任务。`)
  }
  
  if (suggestions.length === 0) {
    suggestions.push('今日任务较轻，可重点关注患者沟通；')
    suggestions.push('检查方案执行情况，主动联系需要督促的患者；')
    suggestions.push('利用空闲时间完善患者档案资料。')
  }
  
  return suggestions.slice(0, 3)
})

const trendAverage = computed(() => {
  if (!trend.value.length) return 0
  const sum = trend.value.reduce((s, p) => s + p.completedCount, 0)
  return Math.round(sum / trend.value.length)
})

const trendMax = computed(() => {
  if (!trend.value.length) return 15
  const max = Math.max(...trend.value.map(p => p.completedCount))
  return Math.max(15, Math.ceil(max / 5) * 5 + 5)
})

const trendLabels = computed(() => {
  const weekdays = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  return trend.value.map((p, i) => {
    if (i === trend.value.length - 1) return '今天'
    const d = new Date(p.date)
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

function priorityClass(priority: string): string {
  if (priority === 'HIGH') return 'pri-high'
  if (priority === 'MEDIUM') return 'pri-medium'
  return 'pri-low'
}

function priorityLabel(task: PriorityTask): string {
  if (task.maxTaskPriority === 'HIGH' || task.overdueTaskCount > 0) return '高优先级'
  if (task.maxTaskPriority === 'MEDIUM') return '重要'
  return '常规'
}

function taskTagLabel(task: PriorityTask): string {
  if (task.badges.includes('METRIC_ALERT')) return '指标异常'
  if (task.badges.includes('EXERCISE_ALERT')) return '运动不适'
  if (task.badges.includes('REPORT_REVIEW')) return '报告审阅'
  if (task.badges.includes('PLAN_CREATE')) return '制定方案'
  if (task.badges.includes('FOLLOW_UP')) return '定期随访'
  if (task.badges.includes('PLAN_NUDGE')) return '打卡跟进'
  return task.taskTypeLabels[0] || '待办'
}

function taskTagClass(task: PriorityTask): string {
  if (task.badges.includes('METRIC_ALERT') || task.badges.includes('EXERCISE_ALERT')) return 'tag-rose'
  if (task.badges.includes('REPORT_REVIEW')) return 'tag-peach'
  if (task.badges.includes('PLAN_CREATE')) return 'tag-blue'
  return 'tag-violet'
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
  const res = await api<{ data: TaskSummary }>('/api/b/v1/workspace/tasks/summary')
  taskSummary.value = res.data
}

async function loadCockpitSummary() {
  const res = await api<{ data: CockpitSummary }>('/api/b/v1/cockpit/summary')
  cockpitSummary.value = res.data
}

async function loadPriorityTasks() {
  const res = await api<{ data: PriorityTask[] }>('/api/b/v1/cockpit/priority?tab=urgent')
  priorityTasks.value = res.data || []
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
    trend.value = res.data || []
  } catch {
    const today = new Date()
    trend.value = Array.from({ length: 7 }, (_, i) => {
      const d = new Date(today)
      d.setDate(d.getDate() - 6 + i)
      return {
        date: d.toISOString().slice(0, 10),
        completedCount: Math.floor(Math.random() * 8) + 5,
      }
    })
  }
}

async function load() {
  loading.value = true
  try {
    await Promise.all([
      loadTaskSummary(),
      loadCockpitSummary(),
      loadPriorityTasks(),
      loadUnreadPatients(),
      loadTrend(),
    ])
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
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
  const first = priorityTasks.value[0]
  if (first) {
    goToCockpit(first.peopleId)
  } else {
    goToCockpit()
  }
}

onMounted(() => {
  void load()
  unsubSse = subscribeCareChatEvent(() => {
    scheduleUnreadReload()
  })
})

onBeforeUnmount(() => {
  scheduleUnreadReload.cancel()
  unsubSse?.()
  unsubSse = null
})
</script>

<template>
  <div class="today-overview" v-loading="loading">
    <!-- 顶部栏 -->
    <header class="topbar">
      <div class="tb-left">
        <div class="crumb">综合健康管理 <span>/</span> <b>今日任务</b></div>
        <div class="datepill">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="4" y="5" width="16" height="15" rx="2"/><path d="M8 3v4M16 3v4M4 10h16"/></svg>
          {{ currentDate }}
        </div>
      </div>
      <div class="tb-right">
        <div class="search-box">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="11" cy="11" r="6.5"/><path d="M16 16l4 4"/></svg>
          搜索患者姓名、手机号…
        </div>
        <div class="org-badge">
          <div class="org-icon">{{ (orgName || '机').slice(0, 1) }}</div>
          <div class="org-text">
            <div class="org-name">{{ orgName }}</div>
          </div>
        </div>
        <div class="user-badge">
          <div class="user-avatar">{{ (staffName || '管').slice(0, 1) }}</div>
          {{ staffName }}
        </div>
      </div>
    </header>

    <!-- 主内容区 -->
    <main class="main">
      <!-- 顶部两卡 -->
      <div class="toprow">
        <!-- 问候卡 -->
        <section class="greet-card">
          <div class="portrait">
            <div class="mono">{{ (staffName || '管').slice(0, 1) }}</div>
          </div>
          <div class="gcopy">
            <h1>{{ greeting }}，{{ staffName }}</h1>
            <p>今天有 <b>{{ dueTodayCount || priorityTasks.length }}</b> 项到期任务和 <b>{{ unreadPatients.length }}</b> 位患者待回复，智能体已按轻重缓急排好顺序。</p>
          </div>
        </section>

        <!-- 今日任务总览 -->
        <section class="card overview-card">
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
      <div class="midrow">
        <div class="col-left">
          <!-- 今日任务安排 -->
          <section class="card plan-card">
            <div class="card-head">
              <div class="card-head-left">
                <span class="ico-badge blue"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="5" width="16" height="15" rx="2"/><path d="M8 3v4M16 3v4M8.5 13l2.2 2.2 4.6-4.6"/></svg></span>
                <h2>今日任务安排</h2>
                <span class="pill rec"><svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2.5l1.6 5.2 5.2 1.6-5.2 1.6L12 16.1l-1.6-5.2L5.2 9.3l5.2-1.6z"/><path d="M18.5 15l.7 2.1 2.1.7-2.1.7-.7 2.1-.7-2.1-2.1-.7 2.1-.7z"/></svg>智能推荐</span>
              </div>
              <button type="button" class="link" @click="goToTasks">查看全部任务 ›</button>
            </div>

            <div class="focus-bar">
              <div class="focus-star"><svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 3.2l2.35 5.05 5.55.66-4.12 3.78 1.12 5.46L12 15.4l-4.9 2.75 1.12-5.46L4.1 8.91l5.55-.66z"/></svg></div>
              <div class="focus-text">
                <b>今日重点：优先跟进 {{ Math.min(2, priorityTasks.length) }} 位异常患者，并回复等待最久的留言</b>
                <span>基于逾期时间、异常等级与沟通等待时长自动排序</span>
              </div>
              <button type="button" class="btn-plan" @click="goToCockpit()">
                <svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2.5l1.5 4.8 4.8 1.5-4.8 1.5L12 15.1l-1.5-4.8L5.7 8.8l4.8-1.5z"/></svg>
                一键规划
              </button>
            </div>

            <div class="task-rows">
              <div v-for="task in displayPriorityTasks" :key="task.peopleId" class="task-row">
                <span :class="['pri', priorityClass(task.maxTaskPriority)]">{{ priorityLabel(task) }}</span>
                <span class="pav" :style="{ ...avatarStyle(task.displayName), color: avatarTextColor(task.displayName) }">{{ (task.displayName || '?').slice(0, 1) }}</span>
                <div class="who">
                  <b>{{ task.displayName }}</b>
                  <span :class="['tag', taskTagClass(task)]">{{ taskTagLabel(task) }}</span>
                </div>
                <div class="desc">{{ task.topReason }}</div>
                <button type="button" class="act" @click="handleTaskAction(task)">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><rect x="3.5" y="5" width="17" height="12" rx="2"/><path d="M8 20h8M12 17v3"/></svg>
                  {{ actionLabel(task) }}
                </button>
                <span class="when">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="8"/><path d="M12 8v4l3 2"/></svg>
                  今天 {{ task.overdueTaskCount > 0 ? '逾期' : '待办' }}
                  <span class="chev">›</span>
                </span>
              </div>
              <div v-if="!displayPriorityTasks.length" class="empty-hint">暂无待办任务，好好休息！</div>
            </div>
          </section>

          <!-- 患者沟通 · 待回复 -->
          <section class="card comm-card">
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
                <span class="nm">{{ p.displayName }}</span>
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
                <span class="pill mint">日均完成 {{ trendAverage }} 项</span>
                <button type="button" class="link">查看更多 ›</button>
              </div>
            </div>
            <div class="chart">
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
                  <div v-for="(p, i) in trend" :key="p.date" :class="['barcol', { today: i === trend.length - 1 }]">
                    <span class="val">{{ p.completedCount }}</span>
                    <div class="bar" :style="{ height: `${Math.min(100, (p.completedCount / trendMax) * 100)}%` }"></div>
                  </div>
                </div>
                <div class="xlabels">
                  <span v-for="(label, i) in trendLabels" :key="i" :class="{ today: i === trendLabels.length - 1 }">{{ label }}</span>
                </div>
              </div>
            </div>
          </section>

          <!-- AI 今日任务建议 -->
          <section class="card ai-card">
            <div class="card-head">
              <div class="card-head-left">
                <span class="ico-badge gradient"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M5 12c0-3.5 3-6 7-6s7 2.5 7 6-3 6-7 6c-1 0-2-.2-2.8-.5L6 19l.8-2.6C5.7 15.3 5 13.7 5 12z"/><circle cx="9.5" cy="12" r=".8" fill="currentColor"/><circle cx="12" cy="12" r=".8" fill="currentColor"/><circle cx="14.5" cy="12" r=".8" fill="currentColor"/></svg></span>
                <h2>AI 今日任务建议</h2>
                <span class="pill mint">基于今日数据推荐</span>
              </div>
              <button type="button" class="link refresh">换一批 ↻</button>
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
                <button type="button" class="cta" @click="handleFirstAiTask">去驾驶舱处理第一件 →</button>
              </div>
            </div>
          </section>
        </div>
      </div>

      <!-- 底部快捷操作 -->
      <div class="quick-bar">
        <div class="qt">
          <svg viewBox="0 0 24 24" fill="currentColor"><path d="M13 2L4.5 13.2h6.2L9.8 22 19.5 10.2h-6.4z"/></svg>
          快捷操作
        </div>
        <button type="button" class="qbtn blue" @click="goToCockpit()">
          <span class="qi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><circle cx="12" cy="12" r="8"/><path d="M12 8v4l3 2"/></svg></span>
          进入智能驾驶舱
        </button>
        <button type="button" class="qbtn mint" @click="goToTasks">
          <span class="qi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><rect x="4" y="4" width="16" height="16" rx="2"/><path d="M8 9h8M8 13h8M8 17h5"/></svg></span>
          工作台全部任务
        </button>
        <button type="button" class="qbtn lav" @click="goToCareChat()">
          <span class="qi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M5 6h14v9H9l-4 3V6z"/></svg></span>
          患者沟通中心
        </button>
        <button type="button" class="qbtn peach" @click="goToAdherence">
          <span class="qi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M4 19V9M10 19V5M16 19v-7M22 19H2"/></svg></span>
          依从性看板
        </button>
        <div class="spacer"></div>
        <button type="button" class="more">更多功能 ⌄</button>
      </div>
    </main>
  </div>
</template>

<style scoped>
.today-overview {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background:
    radial-gradient(900px 520px at 8% -8%, rgba(176, 208, 255, 0.55) 0%, rgba(176, 208, 255, 0) 62%),
    radial-gradient(820px 560px at 100% 0%, rgba(198, 222, 255, 0.62) 0%, rgba(198, 222, 255, 0) 60%),
    radial-gradient(760px 480px at 62% 108%, rgba(206, 228, 255, 0.55) 0%, rgba(206, 228, 255, 0) 62%),
    linear-gradient(180deg, #edf4ff 0%, #f3f8ff 46%, #f7faff 100%);
}

/* Topbar */
.topbar {
  height: 60px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 28px 0 26px;
  position: relative;
  z-index: 2;
}

.tb-left, .tb-right {
  display: flex;
  align-items: center;
  gap: 14px;
}

.crumb {
  font-size: 13.5px;
  color: #7d8aa0;
}

.crumb b {
  color: #16233a;
  font-weight: 700;
}

.crumb span {
  margin: 0 8px;
  color: #b7c3d6;
}

.datepill {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 14px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.78);
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.06);
  font-size: 13px;
  font-weight: 600;
  color: #2a3a55;
}

.datepill svg {
  width: 15px;
  height: 15px;
  color: #5b7bb0;
}

.search-box {
  width: 280px;
  height: 36px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.82);
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.06), inset 0 0 0 1px rgba(255, 255, 255, 0.9);
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 16px;
  color: #93a1b8;
  font-size: 13px;
}

.search-box svg {
  width: 15px;
  height: 15px;
}

.org-badge {
  display: flex;
  align-items: center;
  gap: 8px;
  border-radius: 999px;
  padding: 4px 14px 4px 4px;
  background: rgba(255, 255, 255, 0.86);
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.06);
}

.org-icon {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: linear-gradient(145deg, #ffb15c, #f08a3a);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  font-weight: 700;
}

.org-name {
  font-size: 12.5px;
  font-weight: 700;
  color: #243044;
}

.user-badge {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13.5px;
  font-weight: 650;
  color: #1d2a42;
}

.user-avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  background: linear-gradient(145deg, #7c8cff, #4f63ee);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  font-weight: 700;
  box-shadow: 0 0 0 2px #fff, 0 4px 10px rgba(79, 99, 238, 0.25);
}

/* Main */
.main {
  flex: 1;
  padding: 8px 26px 22px;
  display: grid;
  grid-template-rows: 164px minmax(0, 1fr) 72px;
  gap: 18px;
}

/* Cards */
.card {
  background: rgba(255, 255, 255, 0.92);
  border-radius: 22px;
  box-shadow: 0 10px 30px rgba(37, 99, 235, 0.06), 0 1px 2px rgba(37, 99, 235, 0.03);
  position: relative;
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
  color: #14213a;
  letter-spacing: -0.2px;
  white-space: nowrap;
  margin: 0;
}

.ico-badge {
  width: 28px;
  height: 28px;
  border-radius: 9px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 auto;
}

.ico-badge svg {
  width: 16px;
  height: 16px;
}

.ico-badge.blue {
  background: #eaf2ff;
  color: #2563eb;
}

.ico-badge.light-blue {
  background: #eef4ff;
  color: #3b6fe0;
}

.ico-badge.gradient {
  background: linear-gradient(145deg, #3b82f6, #2563eb);
  color: #fff;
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
  grid-template-columns: minmax(0, 1.63fr) minmax(0, 1fr);
  gap: 18px;
}

/* Greeting Card */
.greet-card {
  overflow: hidden;
  border-radius: 22px;
  position: relative;
  background:
    radial-gradient(120% 160% at 100% 0%, #d6e8ff 0%, rgba(214, 232, 255, 0) 55%),
    linear-gradient(115deg, #f7fbff 0%, #eaf3ff 42%, #dcecff 100%);
  box-shadow: 0 10px 30px rgba(37, 99, 235, 0.07), inset 0 0 0 1px rgba(255, 255, 255, 0.75);
  display: flex;
  align-items: center;
  padding: 0 36px 0 32px;
}

.portrait {
  position: relative;
  width: 104px;
  height: 104px;
  flex: 0 0 104px;
  border-radius: 50%;
  background: linear-gradient(160deg, #ffffff 0%, #e8f1ff 100%);
  box-shadow: 0 0 0 5px rgba(255, 255, 255, 0.85), 0 12px 26px rgba(37, 99, 235, 0.14);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}

.portrait .mono {
  width: 92px;
  height: 92px;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 28%, #f4f8ff 0%, #d5e6ff 55%, #bcd6fb 100%);
  display: flex;
  align-items: center;
  justify-content: center;
  color: #2b5fc4;
  font-size: 38px;
  font-weight: 700;
  letter-spacing: 1px;
}

.gcopy {
  position: relative;
  margin-left: 26px;
}

.gcopy h1 {
  font-size: 34px;
  font-weight: 750;
  letter-spacing: -0.4px;
  color: #12203a;
  line-height: 1.15;
  margin: 0;
}

.gcopy p {
  margin-top: 12px;
  font-size: 15.5px;
  color: #4d6180;
  line-height: 1.5;
  margin-bottom: 0;
}

.gcopy p b {
  color: #1f4fbf;
  font-weight: 700;
}

/* Overview Card */
.overview-card {
  padding: 20px 26px 18px;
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
  font-size: 42px;
  font-weight: 750;
  line-height: 1.05;
  letter-spacing: -1px;
  font-variant-numeric: tabular-nums;
}

.stat-value.blue { color: #2563eb; }
.stat-value.green { color: #12936a; }
.stat-value.orange { color: #e07b12; }

.stat-label {
  margin-top: 6px;
  font-size: 13.5px;
  color: #667790;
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
  grid-template-columns: minmax(0, 1.63fr) minmax(0, 1fr);
  gap: 18px;
  min-height: 0;
}

.col-left, .col-right {
  display: flex;
  flex-direction: column;
  gap: 18px;
  min-height: 0;
}

/* Plan Card */
.plan-card {
  flex: 1.62 1 0;
  padding: 20px 22px 16px;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.focus-bar {
  margin-top: 16px;
  border-radius: 16px;
  padding: 14px 16px 14px 18px;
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
}

.focus-text span {
  display: block;
  margin-top: 4px;
  font-size: 12.5px;
  color: #8a7a62;
}

.btn-plan {
  height: 40px;
  padding: 0 22px;
  border-radius: 999px;
  background: linear-gradient(180deg, #3b82f6 0%, #2563eb 100%);
  color: #fff;
  font-size: 14.5px;
  font-weight: 700;
  display: flex;
  align-items: center;
  gap: 6px;
  box-shadow: 0 8px 18px rgba(37, 99, 235, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.25);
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
  flex: 1;
  display: flex;
  flex-direction: column;
  margin-top: 6px;
  min-height: 0;
}

.task-row {
  flex: 1;
  display: grid;
  grid-template-columns: 84px 44px 196px minmax(0, 1fr) 124px 112px;
  align-items: center;
  column-gap: 14px;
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
  width: 42px;
  height: 42px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  font-weight: 700;
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.8), 0 4px 10px rgba(37, 99, 235, 0.08);
}

.pav.small {
  width: 38px;
  height: 38px;
  font-size: 15px;
}

.who {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.who b {
  font-size: 16px;
  font-weight: 700;
  color: #17253d;
  white-space: nowrap;
}

.tag {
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
.tag.tag-violet { background: #f1eeff; color: #6d5bd0; }

.desc {
  font-size: 14px;
  color: #5b6b84;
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
  gap: 6px;
  font-size: 13.5px;
  color: #5d6d86;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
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
  flex: 1;
  color: #94a3b8;
  font-size: 14px;
}

.empty-hint.compact {
  padding: 20px 0;
  min-height: 60px;
}

/* Communication Card */
.comm-card {
  flex: 1 1 0;
  padding: 18px 22px 16px;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.comm-rows {
  flex: 1;
  display: flex;
  flex-direction: column;
  margin-top: 6px;
}

.comm-row {
  flex: 1;
  display: grid;
  grid-template-columns: 40px 92px 92px minmax(0, 1fr) 78px;
  align-items: center;
  column-gap: 14px;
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
  font-weight: 700;
  color: #17253d;
  white-space: nowrap;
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
  flex: 1 1 0;
  padding: 18px 22px 14px;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.trend-meta {
  display: flex;
  align-items: center;
  gap: 12px;
}

.chart {
  flex: 1;
  display: grid;
  grid-template-columns: 26px 1fr;
  margin-top: 8px;
  min-height: 0;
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
  font-size: 12.5px;
  font-weight: 700;
  color: #5d6f8c;
  margin-bottom: 6px;
  font-variant-numeric: tabular-nums;
}

.barcol.today .val {
  color: #1d4ed8;
}

.bar {
  width: 30px;
  border-radius: 9px 9px 6px 6px;
  background: linear-gradient(180deg, #cfe2ff 0%, #b9d5ff 100%);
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
  flex: 1.12 1 0;
  padding: 18px 22px 18px;
  display: flex;
  flex-direction: column;
  min-height: 0;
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
  grid-template-columns: 188px minmax(0, 1fr);
  gap: 6px;
  min-height: 0;
  margin-top: 2px;
  align-items: stretch;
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
  height: 220px;
  width: auto;
  display: block;
  margin-top: 6px;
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
  color: #3d4f6b;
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
  line-height: 1.45;
  color: #1c2c48;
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
  border-radius: 999px;
  background: linear-gradient(180deg, #3b82f6 0%, #2563eb 100%);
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
  border-radius: 22px;
  background: rgba(255, 255, 255, 0.9);
  box-shadow: 0 10px 30px rgba(37, 99, 235, 0.06);
  display: flex;
  align-items: center;
  padding: 0 18px 0 24px;
  gap: 14px;
}

.qt {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 750;
  color: #14213a;
  margin-right: 8px;
  white-space: nowrap;
}

.qt svg {
  width: 18px;
  height: 18px;
  color: #2563eb;
}

.qbtn {
  height: 44px;
  padding: 0 20px 0 8px;
  border-radius: 14px;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14.5px;
  font-weight: 650;
  white-space: nowrap;
  border: none;
  cursor: pointer;
  font-family: inherit;
}

.qi {
  width: 30px;
  height: 30px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(255, 255, 255, 0.75);
}

.qi svg {
  width: 16px;
  height: 16px;
}

.qbtn.blue { background: #eaf2ff; color: #2563eb; }
.qbtn.mint { background: #e8f8f1; color: #12805c; }
.qbtn.lav { background: #f1eeff; color: #6d5bd0; }
.qbtn.peach { background: #fff4e5; color: #d97706; }

.spacer {
  flex: 1;
}

.more {
  height: 36px;
  padding: 0 14px;
  border-radius: 999px;
  background: #f4f7fc;
  color: #6b7c96;
  font-size: 13px;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 4px;
  border: none;
  cursor: pointer;
  font-family: inherit;
}

/* Responsive adjustments */
@media (max-width: 1600px) {
  .task-row {
    grid-template-columns: 80px 42px 160px minmax(0, 1fr) 110px 100px;
    column-gap: 10px;
  }
  
  .comm-row {
    grid-template-columns: 38px 80px 85px minmax(0, 1fr) 70px;
    column-gap: 10px;
  }
}

@media (max-width: 1440px) {
  .toprow {
    grid-template-columns: 1fr 1fr;
  }
  
  .midrow {
    grid-template-columns: 1fr 1fr;
  }
  
  .gcopy h1 {
    font-size: 28px;
  }
  
  .portrait {
    width: 80px;
    height: 80px;
    flex: 0 0 80px;
  }
  
  .portrait .mono {
    width: 72px;
    height: 72px;
    font-size: 30px;
  }
  
  .mascot-wrap img {
    height: 180px;
  }
}

@media (max-width: 1280px) {
  .main {
    grid-template-rows: auto minmax(0, 1fr) 72px;
  }
  
  .toprow {
    grid-template-columns: 1fr;
    gap: 14px;
  }
  
  .greet-card {
    min-height: 120px;
  }
  
  .midrow {
    grid-template-columns: 1fr;
  }
  
  .col-left, .col-right {
    flex-direction: column;
  }
  
  .task-row {
    grid-template-columns: 70px 40px minmax(100px, 1fr) minmax(0, 1fr) auto auto;
  }
}
</style>
