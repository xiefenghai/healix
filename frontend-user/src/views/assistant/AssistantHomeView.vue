<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { showToast } from 'vant'
import { useRouter } from 'vue-router'
import { api } from '../../api/http'
import { currentPatientIdFromToken } from '../../shared/patient-context'
import { patientStore } from '../../shared/patient-store'
import PatientCapsuleBar from '../../shared/PatientCapsuleBar.vue'
import AdviceList from '../../shared/assistant/AdviceList.vue'
import AssistantComposer from '../../shared/assistant/AssistantComposer.vue'
import AssistantWelcome from '../../shared/assistant/AssistantWelcome.vue'
import CareHandoffCard from '../../shared/assistant/CareHandoffCard.vue'
import QuickTopics from '../../shared/assistant/QuickTopics.vue'
import TrendStrip from '../../shared/assistant/TrendStrip.vue'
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

let loadSeq = 0

const shownName = computed(() => displayName.value || (patientStore.state.loaded ? patientStore.state.name : ''))
const inCare = computed<boolean | null>(() => {
  if (serviceInCare.value !== null) return serviceInCare.value
  return patientStore.state.loaded ? patientStore.state.inCare : null
})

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

async function load() {
  const my = ++loadSeq
  noPatient.value = !currentPatientIdFromToken()
  if (noPatient.value) return
  resetBlocks()
  try {
    const d = await loadAssistantHome()
    if (my !== loadSeq) return
    applyHome(d)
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
    const preset = presetForTopic(opts.topic)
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
    <PatientCapsuleBar :in-care="patientStore.state.inCare" :display-name="patientStore.state.name" />

    <div v-if="noPatient" class="scroll">
      <section class="gate">
        <p class="t">请先添加或选择家庭成员</p>
        <p class="s">健康助手需要知道在为谁解答。</p>
        <button type="button" class="gate-btn" @click="router.push('/patient-cards')">去选择</button>
      </section>
    </div>

    <template v-else>
      <div class="scroll">
        <AssistantWelcome :name="shownName" :greeting="welcome?.greeting" :title="welcome?.title" />

        <AdviceList
          :items="advices"
          :status="advicesState"
          @retry="reloadAll"
          @record="router.push('/record-hub')"
          @ask="onAsk"
        />

        <QuickTopics variant="grid" @select="onTopic" />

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
        placeholder="有什么健康问题尽管问我…"
        @send="onComposerSend"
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
  /* 设计稿：顶部淡绿氛围，非整页平色 */
  background:
    radial-gradient(120% 60% at 80% -10%, rgba(16, 185, 129, 0.16), transparent 55%),
    linear-gradient(180deg, #eefaf4 0%, var(--as-page) 42%);
}
.home-root :deep(.capsule-bar) {
  flex: none;
  padding-top: calc(8px + env(safe-area-inset-top, 0px));
  background: transparent;
}
.scroll {
  flex: 1;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  padding-bottom: 12px;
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
  background: var(--as-brand);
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
  color: var(--as-subtle);
}
</style>
