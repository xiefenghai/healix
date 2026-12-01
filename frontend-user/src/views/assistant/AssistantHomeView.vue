<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { showToast } from 'vant'
import { useRouter } from 'vue-router'
import { api } from '../../api/http'
import { currentPatientIdFromToken } from '../../shared/patient-context'
import { patientStore } from '../../shared/patient-store'
import AdviceList from '../../shared/assistant/AdviceList.vue'
import AssistantComposer from '../../shared/assistant/AssistantComposer.vue'
import AssistantWelcome from '../../shared/assistant/AssistantWelcome.vue'
import CareHandoffCard from '../../shared/assistant/CareHandoffCard.vue'
import QuickTopics from '../../shared/assistant/QuickTopics.vue'
import TrendStrip from '../../shared/assistant/TrendStrip.vue'
import HealixBrand from '../../shared/HealixBrand.vue'
import {
  isAllowedAssistantPath,
  isNoPatientError,
  loadAssistantHome,
  type AssistantAdvice,
  type AssistantHomeData,
  type AssistantServiceEntry,
  type AssistantTrendCard,
} from '../../shared/assistant/assistant-api'
import {
  clearAssistantConsent,
  ensureAssistantConsent,
  markAssistantConsented,
} from '../../shared/assistant/assistant-consent'
import {
  clearAssistantSession,
  clearPendingSend,
  setPendingSend,
  useAssistantPatientWatch,
} from '../../shared/assistant/assistant-session'
import { presetForTopic, type AssistantTopic } from '../../shared/assistant/assistant-topics'
import '../../shared/assistant/assistant-theme.css'

type BlockView = 'loading' | 'ready' | 'error'

const router = useRouter()

const noPatient = ref(!currentPatientIdFromToken())
const displayName = ref('')
const welcome = ref<{ title?: string; greeting?: string } | null>(null)
const advices = ref<AssistantAdvice[]>([])
const trends = ref<AssistantTrendCard[]>([])
const service = ref<AssistantServiceEntry | null>(null)
const advicesState = ref<BlockView>('loading')
const trendsState = ref<BlockView>('loading')
const serviceState = ref<BlockView>('loading')
const serviceInCare = ref<boolean | null>(null)
const contacting = ref(false)
const draft = ref('')
const noticeCount = ref(0)

let loadSeq = 0

const shownName = computed(
  () => displayName.value || (patientStore.state.loaded ? patientStore.state.name : '') || '家庭成员',
)
const inCare = computed<boolean | null>(() => {
  if (serviceInCare.value !== null) return serviceInCare.value
  return patientStore.state.loaded ? patientStore.state.inCare : null
})
const careBadge = computed(() => (inCare.value ? '在管' : '自用'))

function resetBlocks() {
  displayName.value = ''
  welcome.value = null
  advices.value = []
  trends.value = []
  service.value = null
  serviceInCare.value = null
  advicesState.value = 'loading'
  trendsState.value = 'loading'
  serviceState.value = 'loading'
}

function applyHome(d: AssistantHomeData) {
  displayName.value = d.patient?.displayName?.trim() || ''
  welcome.value = d.welcome
  advices.value = d.advices.data
  advicesState.value = d.advices.status === 'ready' ? 'ready' : 'error'
  trends.value = d.trends.data
  trendsState.value = d.trends.status === 'ready' ? 'ready' : 'error'
  service.value = d.service.data
  serviceInCare.value = d.service.data ? d.service.data.inCare : (d.patient?.inCare ?? null)
  serviceState.value = d.service.status === 'ready' ? 'ready' : 'error'
  if (d.consentAccepted) markAssistantConsented()
  else clearAssistantConsent()
}

async function loadNotice() {
  if (!currentPatientIdFromToken()) {
    noticeCount.value = 0
    return
  }
  try {
    const res = await api<{ data: { count?: number } }>('/api/c/v1/notifications/unread-count')
    noticeCount.value = Number(res.data?.count || 0)
  } catch {
    noticeCount.value = 0
  }
}

async function load() {
  const my = ++loadSeq
  noPatient.value = !currentPatientIdFromToken()
  if (noPatient.value) return
  resetBlocks()
  try {
    const d = await loadAssistantHome()
    if (my !== loadSeq) return
    applyHome(d)
    void loadNotice()
  } catch (e) {
    if (my !== loadSeq) return
    if (isNoPatientError(e)) {
      noPatient.value = true
      return
    }
    advicesState.value = 'error'
    trendsState.value = 'error'
    serviceState.value = 'error'
  }
}

async function reloadAll() {
  await load()
}

useAssistantPatientWatch((next) => {
  loadSeq++
  clearAssistantSession()
  clearPendingSend()
  draft.value = ''
  contacting.value = false
  resetBlocks()
  noPatient.value = !next
  void patientStore.refresh()
  if (next) void load()
})

onMounted(() => {
  if (!patientStore.state.loaded && !patientStore.state.loading) void patientStore.refresh()
  void load()
  void ensureAssistantConsent()
})

onBeforeUnmount(() => {
  loadSeq++
})

async function goChat(opts: { topic?: AssistantTopic; content?: string }) {
  if (!(await ensureAssistantConsent())) return
  if (opts.content) {
    if (!setPendingSend({ content: opts.content, topic: opts.topic })) {
      noPatient.value = true
      return
    }
    await router.push('/assistant/chat')
    return
  }
  if (opts.topic && opts.topic !== 'OTHER') {
    const preset = presetForTopic(opts.topic, inCare.value)
    if (preset) {
      if (!setPendingSend({ content: preset, topic: opts.topic })) {
        noPatient.value = true
        return
      }
    }
  }
  await router.push({
    path: '/assistant/chat',
    query: opts.topic && opts.topic !== 'OTHER' ? { topic: opts.topic } : {},
  })
}

function onTopic(topic: AssistantTopic) {
  void goChat({ topic })
}

function onComposerSend(text: string) {
  draft.value = ''
  void goChat({ content: text })
}

function onAsk(a: AssistantAdvice) {
  void goChat({ content: `关于「${a.title}」，能结合我的情况再说说吗？` })
}

function onOpenTrend(c: AssistantTrendCard) {
  void router.push(isAllowedAssistantPath(c.linkPath) ? c.linkPath : '/health')
}

async function onContact() {
  if (contacting.value) return
  contacting.value = true
  try {
    await api('/api/c/v1/care-chat/contact', { method: 'POST' })
    await router.push('/chat')
  } catch (e) {
    showToast(e instanceof Error ? e.message : '暂时无法联系，请稍后再试')
  } finally {
    contacting.value = false
  }
}
</script>

<template>
  <div class="assistant-theme home-root">
    <div class="hero-shell">
      <header class="top">
        <HealixBrand variant="nav" />
        <div class="top-actions">
          <button
            v-if="!noPatient"
            type="button"
            class="patient-capsule"
            :aria-label="`切换家庭成员，当前 ${shownName}`"
            @click="router.push('/patient-cards')"
          >
            <span class="pc-nm">{{ shownName }}</span>
            <span class="pc-dot" aria-hidden="true">·</span>
            <span class="pc-badge" :class="inCare ? 'care' : 'free'">
              <i v-if="inCare" class="pc-live" aria-hidden="true" />
              {{ careBadge }}
            </span>
            <svg class="pc-chev" viewBox="0 0 24 24" aria-hidden="true">
              <path d="M6 9l6 6 6-6" />
            </svg>
          </button>
          <button
            type="button"
            class="bell"
            :aria-label="noticeCount > 0 ? `通知，未读 ${noticeCount} 条` : '通知'"
            @click="router.push('/notifications')"
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M6 16V10a6 6 0 0112 0v6" />
              <path d="M4.5 16h15" />
              <path d="M10 19a2 2 0 004 0" />
            </svg>
            <i v-if="noticeCount > 0" class="dot" />
          </button>
        </div>
      </header>

      <div v-if="noPatient" class="gate-wrap">
        <section class="gate">
          <p class="t">请先添加或选择家庭成员</p>
          <p class="s">健康助手需要知道在为谁解答。</p>
          <button type="button" class="gate-btn" @click="router.push('/patient-cards')">去选择</button>
        </section>
      </div>

      <AssistantWelcome
        v-else
        :name="shownName"
        :greeting="welcome?.greeting"
        :title="welcome?.title"
      />
    </div>

    <template v-if="!noPatient">
      <div class="scroll">
        <AdviceList
          :items="advices"
          :status="advicesState"
          @retry="reloadAll"
          @record="router.push('/record-hub')"
          @ask="onAsk"
        />

        <QuickTopics variant="grid" :in-care="inCare" @select="onTopic" />

        <TrendStrip
          :cards="trends"
          :status="trendsState"
          @retry="reloadAll"
          @record="router.push('/record-hub')"
          @open="onOpenTrend"
        />

        <CareHandoffCard
          :service="service"
          :in-care="inCare"
          :status="serviceState"
          :contacting="contacting"
          @contact="onContact"
          @join="router.push('/join')"
        />

        <p class="foot">回答仅供参考，不提供诊断，也不能替代医生或健管师。</p>
      </div>

      <AssistantComposer
        v-model="draft"
        placeholder="有什么健康问题，尽管问我吧~"
        show-tools
        @send="onComposerSend"
        @tools="router.push('/record-hub')"
      />
    </template>
  </div>
</template>

<style scoped>
.home-root {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  overflow: hidden;
  box-sizing: border-box;
  /* 壳层已按 visualViewport 钉住，此处不再二次 padding 键盘高度 */
  background: linear-gradient(165deg, #d8ecfa 0%, #e6f4fc 50%, #f6f8f9 100%);
}
.hero-shell {
  position: relative;
  z-index: 1;
  flex: none;
  overflow: visible;
  background: linear-gradient(165deg, #d8ecfa 0%, #e6f4fc 50%, #f6f8f9 100%);
}
.top {
  position: relative;
  z-index: 4;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: calc(10px + env(safe-area-inset-top, 0px)) var(--as-gutter) 4px;
}
.gate-wrap {
  position: relative;
  z-index: 2;
  padding-bottom: 16px;
}
.top-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.patient-capsule {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 158px;
  height: 30px;
  padding: 0 8px 0 10px;
  border: 1px solid rgba(255, 255, 255, 0.95);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.85);
  box-shadow: 0 2px 10px rgba(16, 42, 67, 0.06);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
  font-family: inherit;
  cursor: pointer;
}
.pc-nm {
  font-size: 12px;
  font-weight: 700;
  color: #102a43;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.pc-dot {
  flex: none;
  color: #829ab1;
  font-size: 12px;
  font-weight: 700;
  line-height: 1;
}
.pc-badge {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 10px;
  font-weight: 700;
  background: #eef2f6;
  color: #627d98;
}
.pc-badge.care {
  background: #e8f6f1;
  color: #239b72;
}
.pc-live {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #239b72;
}
.pc-chev {
  width: 12px;
  height: 12px;
  flex: none;
  fill: none;
  stroke: #829ab1;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.bell {
  position: relative;
  width: 36px;
  height: 36px;
  border: 0;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.85);
  color: #334155;
  display: grid;
  place-items: center;
  cursor: pointer;
  padding: 0;
  box-shadow: 0 2px 10px rgba(16, 42, 67, 0.06);
}
.bell svg {
  width: 20px;
  height: 20px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.bell .dot {
  position: absolute;
  top: 8px;
  right: 9px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #ef4444;
  border: 1.5px solid #fff;
}
.scroll {
  position: relative;
  z-index: 3;
  flex: 1;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  margin-top: -18px;
  padding-bottom: 12px;
  background: transparent;
}
.gate {
  margin: 24px var(--as-gutter) 0;
  padding: 28px 20px;
  border-radius: var(--as-radius);
  background: var(--as-card);
  box-shadow: var(--as-elev);
  text-align: center;
}
.gate .t {
  margin: 0;
  font-size: 15px;
  font-weight: 800;
}
.gate .s {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--as-muted);
}
.gate-btn {
  margin-top: 16px;
  height: 38px;
  padding: 0 24px;
  border: 0;
  border-radius: 999px;
  background: #239b72;
  color: #fff;
  font-size: 14px;
  font-weight: 700;
  cursor: pointer;
}
.foot {
  margin: 16px var(--as-gutter) 8px;
  text-align: center;
  font-size: 11px;
  line-height: 1.5;
  color: #94a3b8;
}
</style>
