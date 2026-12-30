<script setup lang="ts">
/**
 * 机构工作台壳：侧栏菜单 + 驾驶舱顶栏 chips（provide cockpitChipHandler 给 CockpitView）。
 */
import { computed, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AdminShell from '../../shared/AdminShell.vue'
import AgentFloatingRobot from '../../shared/AgentFloatingRobot.vue'
import { subscribeCareChatSse, type CareChatSseEvent, type CareChatSseHandler } from '../../shared/care-chat-sse'
import { debounce } from '../../shared/debounce'
import { api, getCurrentOrgId, orgSessionTick } from '../../shared/http'
import { patientDetailCrumbName } from '../../shared/patient-detail-crumb'
import { startVisiblePoll } from '../../shared/visible-poll'

const route = useRoute()
const router = useRouter()

const BIZ_MENUS = [
  { path: '/workspace/cockpit', label: '智能驾驶舱', icon: 'cockpit', group: '' },
  { path: '/workspace/today', label: '今日任务', icon: 'today', group: '日常工作' },
  { path: '/workspace/tasks', label: '工作台任务', icon: 'tasks', group: '日常工作' },
  { path: '/workspace/patients', label: '患者管理', icon: 'patients', group: '日常工作' },
  { path: '/workspace/care-chat', label: '患者沟通', icon: 'chat', group: '日常工作' },
  { path: '/workspace/adherence', label: '依从性看板', icon: 'adherence', group: '日常工作' },
  { path: '/workspace/recipes', label: '食谱库', icon: 'recipes', group: '知识库' },
  { path: '/workspace/guidelines', label: '依据来源', icon: 'evidence', group: '知识库' },
  { path: '/workspace/care-teams', label: '健管组', icon: 'groups', group: '组织管理' },
  { path: '/workspace/staff', label: '成员管理', icon: 'members', group: '组织管理' },
  { path: '/workspace/ops-stats', label: '运营统计', icon: 'analytics', group: '组织管理' },
]

interface CockpitSummary {
  openTaskCount: number
  overdueCount: number
}

const summary = ref<CockpitSummary>({ openTaskCount: 0, overdueCount: 0 })
const chatUnread = ref(0)
const chipHandler = ref<((kind: 'tasks' | 'overdue') => void) | null>(null)

provide('cockpitChipHandler', chipHandler)

/** 选机构阶段：无侧栏；进入机构且不在选机构页时展示业务菜单 */
const inOrgWorkspace = computed(() => {
  void orgSessionTick.value
  return !!getCurrentOrgId() && route.path !== '/workspace/orgs'
})

const menus = computed(() => {
  if (!inOrgWorkspace.value) return []
  return BIZ_MENUS.map((m) =>
    m.path === '/workspace/care-chat' ? { ...m, badge: chatUnread.value > 0 ? chatUnread.value : false } : m,
  )
})
const hideSider = computed(() => !inOrgWorkspace.value)
const orgSwitchable = computed(() => {
  void orgSessionTick.value
  return !!getCurrentOrgId()
})
const isCockpit = computed(() => route.path.startsWith('/workspace/cockpit'))
const isToday = computed(() => route.path.startsWith('/workspace/today'))
const isCareTeams = computed(() => route.path.startsWith('/workspace/care-teams'))
const isStaff = computed(() => route.path.startsWith('/workspace/staff'))
const isPatientsHub = computed(() => route.path === '/workspace/patients')
const isCareChat = computed(() => route.path.startsWith('/workspace/care-chat'))
const isIntakeWorkspace = computed(
  () =>
    /\/workspace\/patients\/[^/]+\/intake(?:\/|$)/.test(route.path) ||
    /\/workspace\/intake-responses\/[^/]+/.test(route.path),
)
const isCarePlanComposeWorkspace = computed(() =>
  /\/workspace\/patients\/[^/]+\/care-plan\/compose(?:\/|$)/.test(route.path),
)
const isFullscreenWorkspace = computed(
  () => isIntakeWorkspace.value || isCarePlanComposeWorkspace.value,
)
const isOrgPicker = computed(() => route.path.startsWith('/workspace/orgs'))
const hideSiderEffective = computed(() => hideSider.value || isFullscreenWorkspace.value)
const flushContent = computed(
  () =>
    isCockpit.value
    || isToday.value
    || isCareTeams.value
    || isStaff.value
    || isPatientsHub.value
    || isCareChat.value
    || isFullscreenWorkspace.value
    || isOrgPicker.value,
)
const hideCrumbs = computed(() => isOrgPicker.value)

const pageTitle = computed(() => {
  if (/\/workspace\/intake-responses\//.test(route.path)) return '首诊详情'
  if (isIntakeWorkspace.value) return '首诊问卷'
  if (isCarePlanComposeWorkspace.value) return 'AI 重新生成方案预览'
  if (route.path.startsWith('/workspace/cockpit')) return '智能驾驶舱'
  if (route.path.startsWith('/workspace/today')) return '今日任务'
  if (route.path.startsWith('/workspace/tasks')) return '工作台任务'
  if (route.path.startsWith('/workspace/care-chat')) return '患者沟通'
  if (route.path.startsWith('/workspace/adherence')) return '依从性看板'
  if (route.path.startsWith('/workspace/recipes')) return '食谱库'
  if (route.path.startsWith('/workspace/guidelines')) return '依据来源'
  if (route.path.startsWith('/workspace/patients')) return '患者管理'
  if (route.path.startsWith('/workspace/care-teams')) return '健管组'
  if (route.path.startsWith('/workspace/staff')) return '成员管理'
  if (route.path.startsWith('/workspace/ops-stats')) return '运营统计'
  if (route.path.startsWith('/workspace/security')) return '系统设置'
  if (route.path.startsWith('/workspace/orgs')) return '选择机构'
  return '机构工作台'
})

/** 患者详情：顶栏展示 患者管理 / 姓名，避免页内再占一行面包屑 */
const isPatientDetail = computed(
  () =>
    /^\/workspace\/patients\/[^/]+/.test(route.path)
    && !isFullscreenWorkspace.value,
)

const crumbItems = computed(() => {
  if (!isPatientDetail.value || !patientDetailCrumbName.value) return []
  return [
    { label: '患者管理', to: '/workspace/patients' },
    { label: patientDetailCrumbName.value },
  ]
})

async function loadSummary() {
  if (!getCurrentOrgId() || !inOrgWorkspace.value) return
  try {
    const res = await api<{ data: CockpitSummary }>('/api/b/v1/cockpit/summary')
    summary.value = res.data
  } catch {
    /* 非驾驶舱页也可静默失败 */
  }
}

async function loadChatUnread() {
  if (!getCurrentOrgId() || !inOrgWorkspace.value) return
  try {
    const res = await api<{ data: { count: number } }>('/api/b/v1/care-chat/unread-count')
    chatUnread.value = Number(res.data?.count || 0)
  } catch {
    /* ignore */
  }
}

const scheduleChatUnreadReload = debounce(() => {
  void loadChatUnread()
}, 300)

provide('refreshCareChatUnread', loadChatUnread)

/** 子页面订阅同一条机构 SSE（避免重复连接） */
const careChatListeners = new Set<CareChatSseHandler>()
provide('subscribeCareChatEvent', (handler: CareChatSseHandler) => {
  careChatListeners.add(handler)
  return () => careChatListeners.delete(handler)
})

function switchOrg() {
  router.push({ path: '/workspace/orgs', query: { from: 'switch' } })
}

function onChip(kind: 'tasks' | 'overdue') {
  if (chipHandler.value) {
    chipHandler.value(kind)
    return
  }
  router.push('/workspace/tasks')
}

watch(
  () => [route.path, orgSessionTick.value] as const,
  () => {
    if (inOrgWorkspace.value) {
      void loadSummary()
      void loadChatUnread()
    }
  },
)

watch(
  () => [inOrgWorkspace.value, orgSessionTick.value, getCurrentOrgId()] as const,
  () => {
    if (inOrgWorkspace.value) restartCareChatRealtime()
    else stopCareChatRealtime()
  },
)

let stopSse: (() => void) | null = null
let stopFallbackPoll: (() => void) | null = null
let sseConnected = false

function stopCareChatRealtime() {
  stopSse?.()
  stopSse = null
  stopFallbackPoll?.()
  stopFallbackPoll = null
  sseConnected = false
}

function armFallbackPoll() {
  stopFallbackPoll?.()
  // SSE 正常时 60s 兜底；断开时 5s 轮询
  const ms = sseConnected ? 60_000 : 5_000
  stopFallbackPoll = startVisiblePoll(() => {
    if (inOrgWorkspace.value) void loadChatUnread()
  }, ms)
}

function onCareChatSse(ev: CareChatSseEvent) {
  if (typeof ev.staffUnreadTotal === 'number') {
    chatUnread.value = Number(ev.staffUnreadTotal)
  } else if (ev.type === 'message' || ev.type === 'read' || ev.type === 'unread') {
    scheduleChatUnreadReload()
  }
  careChatListeners.forEach((h) => {
    try {
      h(ev)
    } catch {
      /* ignore listener errors */
    }
  })
}

function restartCareChatRealtime() {
  stopCareChatRealtime()
  if (!inOrgWorkspace.value) return
  stopSse = subscribeCareChatSse('/api/b/v1/care-chat/events', onCareChatSse, {
    onStatus: (ok) => {
      sseConnected = ok
      armFallbackPoll()
    },
  })
  armFallbackPoll()
}

onMounted(() => {
  if (inOrgWorkspace.value) {
    void loadSummary()
    void loadChatUnread()
  }
  restartCareChatRealtime()
})

onBeforeUnmount(() => {
  scheduleChatUnreadReload.cancel()
  stopCareChatRealtime()
  careChatListeners.clear()
})
</script>

<template>
  <AdminShell
    :title="pageTitle"
    :menus="menus"
    :hide-sider="hideSiderEffective"
    :hide-topbar="isFullscreenWorkspace"
    :hide-crumbs="hideCrumbs"
    :crumb-items="crumbItems"
    :org-switchable="orgSwitchable && !isFullscreenWorkspace"
    :flush-content="flushContent"
    @switch-org="switchOrg"
  >
    <template v-if="isCockpit" #chips>
      <button
        v-if="summary.openTaskCount > 0"
        type="button"
        class="sum-chip"
        title="查看立即处理名单"
        @click="onChip('tasks')"
      >
        待办 <strong>{{ summary.openTaskCount }}</strong>
      </button>
      <button
        v-if="summary.overdueCount > 0"
        type="button"
        class="sum-chip warn"
        title="查看逾期待办名单"
        @click="onChip('overdue')"
      >
        超期 <strong>{{ summary.overdueCount }}</strong>
      </button>
    </template>
    <RouterView />
    <AgentFloatingRobot v-if="!isCockpit && !isToday && !isCareTeams && !isCareChat && !isFullscreenWorkspace" />
  </AdminShell>
</template>

<style scoped>
.sum-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  border-radius: 6px;
  padding: 4px 8px;
  font-size: 12px;
  font-weight: 500;
  color: var(--ink-600);
  cursor: pointer;
  white-space: nowrap;
  transition: var(--admin-transition, 150ms ease);
}

.sum-chip:hover {
  background: var(--ink-50);
  color: var(--ink-800);
}

.sum-chip strong {
  color: var(--ink-900);
  font-size: 13px;
  font-weight: 700;
}

.sum-chip.warn {
  color: var(--amber-700);
}

.sum-chip.warn:hover {
  background: var(--amber-50);
}

.sum-chip.warn strong {
  color: var(--amber-700);
}
</style>
