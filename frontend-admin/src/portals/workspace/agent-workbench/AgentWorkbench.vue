<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import AgentAvatar from './AgentAvatar.vue'
import AgentChatStream from './AgentChatStream.vue'
import AgentComposer from './AgentComposer.vue'
import CreateTeamModal from './CreateTeamModal.vue'
import OnboardingCard from './OnboardingCard.vue'
import PublicPoolDrawer from './PublicPoolDrawer.vue'
import WbIcon from './WbIcon.vue'
import WbOverlay from './WbOverlay.vue'
import { useAgentWorkbench } from './useAgentWorkbench'
import { ARCHIVE_PROMPT, type WbAction, type WbBridge, type WbTeam } from './workbench-data'

const props = defineProps<{ bridge: WbBridge }>()
const draft = defineModel<string>('draft', { required: true })
const emit = defineEmits<{
  send: [text: string]
  refresh: []
  voice: []
  history: []
  openSession: [id: string]
  newChat: []
  resume: []
  guide: []
  teamCreated: [team: WbTeam]
  openPool: [teamId?: string]
  claimed: [payload: { peopleIds: string[]; careTeamId: string; careTeamName: string }]
  manage: [peopleId: string]
  createArchive: [team?: WbTeam]
  exit: []
}>()

const wb = useAgentWorkbench(() => props.bridge)
const {
  teams,
  pool,
  mine,
  step,
  inSample,
  sampleMessages,
  sampleThinking,
  sampleDraft,
} = wb

const composerRef = ref<InstanceType<typeof AgentComposer> | null>(null)
const scrollRef = ref<HTMLElement | null>(null)
const guideRef = ref<InstanceType<typeof OnboardingCard> | null>(null)
const pasteHint = ref(false)

const teamOpen = ref(false)
const teamPreset = ref('')
const poolOpen = ref(false)
/** 已有患者后再打开公共池，沿用内嵌认领面板 */
const claimMore = ref(false)
const claiming = ref(false)
const claimError = ref('')
const historyOpen = ref(false)
const notice = ref('')
let noticeTimer: number | undefined

const inChat = computed(() => inSample.value || props.bridge.chatOpen)
const poolCount = computed(() => pool.value.length || props.bridge.poolCount)
const showClaim = computed(() => false)

const composerDraft = computed({
  get: () => (inSample.value ? sampleDraft.value : draft.value),
  set: (v: string) => {
    if (inSample.value) sampleDraft.value = v
    else draft.value = v
  },
})

function flash(text: string) {
  notice.value = text
  window.clearTimeout(noticeTimer)
  noticeTimer = window.setTimeout(() => (notice.value = ''), 2600)
}
onBeforeUnmount(() => window.clearTimeout(noticeTimer))

function openCreateTeam(name = '') {
  wb.exitSample()
  if (!name && step.value === 1 && !inChat.value && guideRef.value && !poolOpen.value) {
    guideRef.value.focus()
    return
  }
  teamPreset.value = name
  teamOpen.value = true
}

function openPool() {
  wb.exitSample()
  claimError.value = ''
  if (teams.value.length) {
    emit('openPool', teams.value[0]?.id)
  } else {
    poolOpen.value = true
  }
  emit('refresh')
}

function onCreateTeam(team: WbTeam, own: boolean) {
  teamOpen.value = false
  if (!own) {
    ElMessage.success(`已为所选健管师创建「${team.name}」`)
    emit('refresh')
    return
  }
  flash(`已创建「${team.name}」`)
  poolOpen.value = false
  emit('teamCreated', team)
}

/** 引导卡「创建并认领患者」：建组后直接进入认领或建档 */
function onGuideTeamCreated(team: WbTeam, own: boolean) {
  onCreateTeam(team, own)
  if (own && !poolCount.value) emit('createArchive', team)
}

async function onClaim(ids: string[], teamId: string) {
  if (claiming.value) return
  claiming.value = true
  claimError.value = ''
  const team = teams.value.find((t) => t.id === teamId)
  const { ok, failed } = await wb.claim(ids, teamId)
  claiming.value = false
  if (!ok.length) {
    claimError.value = '认领失败，请稍后重试'
    return
  }
  poolOpen.value = false
  claimMore.value = false
  if (failed.length) ElMessage.warning(`已认领 ${ok.length} 位，${failed.length} 位认领失败：${failed.join('、')}`)
  else flash(`已认领 ${ok.length} 位患者`)
  emit('claimed', { peopleIds: ok, careTeamId: teamId, careTeamName: team?.name ?? '' })
}

function createArchive(team?: WbTeam) {
  poolOpen.value = false
  emit('createArchive', team ?? teams.value[0])
}

function onPrimary() {
  if (step.value === 2) {
    if (poolCount.value) openPool()
    else createArchive()
  } else if (mine.value[0]) emit('manage', mine.value[0].id)
}

function send(text?: string) {
  const body = (text ?? composerDraft.value).trim()
  if (!body) return
  if (inSample.value && text === undefined) {
    wb.sendSample(body)
    return
  }
  wb.exitSample()
  if (body === ARCHIVE_PROMPT) {
    pasteHint.value = true
    composerRef.value?.focus()
    return
  }
  pasteHint.value = false
  emit('send', body)
}

function fill(text: string) {
  composerDraft.value = text
  composerRef.value?.focus()
}

function onAction(action: WbAction) {
  if (action.kind === 'create-team') openCreateTeam()
  else wb.exitSample()
}

function onAttach() {
  ElMessage.info(
    mine.value.length
      ? '请先在左侧选择一位患者，进入患者管理后再上传检查报告'
      : '认领或新建患者并进入患者管理后，即可上传检查报告',
  )
}

function openHistory() {
  historyOpen.value = true
  emit('history')
}

function onSession(id: string) {
  wb.exitSample()
  historyOpen.value = false
  emit('openSession', id)
}

function newChat() {
  claimMore.value = false
  if (inSample.value) {
    wb.exitSample()
    emit('guide')
    return
  }
  emit('newChat')
}

watch(
  () => [sampleMessages.value.length, sampleThinking.value, sampleMessages.value.map((m) => m.workflow?.stage).join()],
  async () => {
    await nextTick()
    const el = scrollRef.value
    if (el && inSample.value) el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' })
  },
)

watch(inChat, async (on) => {
  await nextTick()
  const el = scrollRef.value
  if (el) el.scrollTop = on ? el.scrollHeight : 0
})

defineExpose({
  send: (text: string) => send(text),
  fill,
  focus: () => composerRef.value?.focus(),
  openCreateTeam,
  openPool,
})
</script>

<template>
  <div class="wb">
    <main id="cockpit-workbench" class="wb-main">
      <header class="wb-top">
        <AgentAvatar class="wb-logo" />
        <div class="wb-title">
          <div>
            <h1>健管智能体</h1>
            <span class="wb-online">在线</span>
          </div>
          <p>帮你整理患者资料、生成方案和安排随访</p>
        </div>
        <div class="wb-top-actions">
          <button v-if="inChat" type="button" class="wb-btn is-ghost is-sm" @click="wb.exitSample(); emit('guide')">
            <WbIcon name="target" :size="14" />{{ inSample ? '退出示例' : '返回引导' }}
          </button>
          <button v-if="step > 1" type="button" class="wb-btn is-ghost is-sm" @click="emit('exit')">
            进入工作台<WbIcon name="arrow" :size="14" />
          </button>
          <button type="button" class="wb-btn is-ghost is-sm" @click="openHistory">
            <WbIcon name="history" :size="14" />历史记录
          </button>
          <button
            type="button"
            class="wb-btn is-ghost is-sm"
            :disabled="bridge.sending || bridge.historyBusy"
            @click="newChat"
          >
            <WbIcon name="edit" :size="14" />新对话
          </button>
        </div>
      </header>

      <div ref="scrollRef" class="wb-scroll">
        <div class="wb-inner" :class="{ 'is-chat': inChat, 'is-claim': showClaim }">
          <template v-if="inSample">
            <p class="wb-sample-bar">
              <WbIcon name="info" :size="14" />示例患者体验，以下内容仅作演示，不会写入真实档案
            </p>
            <AgentChatStream
              :messages="sampleMessages"
              :thinking="sampleThinking"
              @action="onAction"
              @advance="wb.advanceWorkflow"
              @fill="fill"
            />
          </template>
          <slot v-else-if="bridge.chatOpen" name="chat" />
          <OnboardingCard
            v-show="!inChat && !showClaim"
            ref="guideRef"
            :step="step"
            :team-name="teams[0]?.name"
            :pool-count="poolCount"
            :mine-count="mine.length"
            @created="onGuideTeamCreated"
            @primary="onPrimary"
            @archive="createArchive()"
          />
        </div>
      </div>

      <div class="wb-dock" :class="{ 'is-chat': inChat }">
        <div v-if="bridge.archived && bridge.chatOpen && !inSample" class="wb-resume">
          <span>当前为历史会话，发送前请先继续</span>
          <button type="button" class="wb-btn is-outline is-sm" :disabled="bridge.historyBusy" @click="emit('resume')">
            继续此会话
          </button>
        </div>
        <div v-if="!inSample" class="wb-hint">
          <slot name="hint" />
          <p v-if="pasteHint" class="wb-sample-bar" role="status">
            <WbIcon name="info" :size="14" />
            <span>把患者的健康资料粘贴到下方输入框，发送后智能体会为你建档</span>
            <button type="button" class="wb-hint-close" aria-label="关闭提示" @click="pasteHint = false">
              <WbIcon name="close" :size="13" />
            </button>
          </p>
        </div>
        <AgentComposer
          ref="composerRef"
          v-model:draft="composerDraft"
          :busy="inSample ? sampleThinking : bridge.sending || bridge.historyBusy"
          :locked="!inSample && bridge.archived && bridge.chatOpen"
          :recording="bridge.recording"
          :recognizing="bridge.recognizing"
          :record-seconds="bridge.recordSeconds"
          :placeholder="
            inSample
              ? '试试对示例患者说：请调整张女士的方案'
              : pasteHint
                ? '在这里粘贴患者的姓名、年龄、健康情况和近期指标，发送后为你建档'
                : bridge.placeholder
          "
          :sample="inSample"
          @send="send"
          @voice="emit('voice')"
          @attach="onAttach"
        />
      </div>

      <Transition name="wb-fade">
        <div v-if="notice" class="wb-notice" role="status">
          <WbIcon name="check" :size="14" />{{ notice }}
        </div>
      </Transition>
    </main>

    <PublicPoolDrawer
      :open="poolOpen"
      :patients="pool"
      :teams="teams"
      :loading="bridge.loading"
      :busy="claiming"
      :error="claimError"
      @close="!claiming && (poolOpen = false)"
      @claim="onClaim"
      @create-team="openCreateTeam()"
      @create-archive="createArchive()"
    />
    <CreateTeamModal
      :open="teamOpen"
      :preset-name="teamPreset"
      @close="teamOpen = false"
      @created="onCreateTeam"
    />
    <WbOverlay :open="historyOpen" side title="历史记录" @close="historyOpen = false">
      <p v-if="bridge.historyLoading" class="wb-history-empty">正在加载历史记录…</p>
      <ul v-else-if="bridge.history.length" class="wb-history">
        <li v-for="s in bridge.history" :key="s.id">
          <button
            type="button"
            :class="{ 'is-on': s.active }"
            :disabled="bridge.historyBusy || bridge.sending"
            @click="onSession(s.id)"
          >
            <strong>{{ s.title }}</strong>
            <em>{{ s.preview }}</em>
            <span>{{ s.status }} · {{ s.at }} · {{ s.count }} 条消息</span>
          </button>
        </li>
      </ul>
      <p v-else class="wb-history-empty">暂无历史对话。开始新对话后，之前的对话会保存在这里。</p>
    </WbOverlay>
  </div>
</template>

<style scoped>
.wb {
  --wb-blue: #1677ff;
  --wb-blue-ink: #0f62d6;
  --wb-blue-soft: #eff5ff;
  --wb-blue-line: #bcd6fb;
  --wb-line: #e5e7eb;
  --wb-ink: #111827;
  --wb-sub: #4b5563;
  --wb-mute: #6b7280;
  --wb-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);

  flex: 1;
  min-height: 0;
  min-width: 0;
  display: flex;
  box-sizing: border-box;
  background: #f3f6fb;
  color: var(--wb-ink);
  font-size: 14px;
}

.wb :deep(button) {
  font-family: inherit;
}

.wb :deep(:focus-visible) {
  outline: 2px solid #8bb8fb;
  outline-offset: 2px;
}

.wb :deep(input:focus-visible),
.wb :deep(textarea:focus-visible) {
  outline: 0;
}

.wb :deep(::selection) {
  background: #d6e6ff;
}

.wb :deep(*) {
  scrollbar-width: thin;
  scrollbar-color: #d1d5db transparent;
}

.wb-main {
  position: relative;
  isolation: isolate;
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.wb-top {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 20px;
  background: #fff;
  border-bottom: 1px solid #e6ecf4;
}

.wb-logo {
  width: 40px;
  height: 40px;
  border-radius: 12px;
}

.wb-title {
  flex: 1;
  min-width: 0;
}

.wb-title div {
  display: flex;
  align-items: center;
  gap: 8px;
}

.wb-title h1 {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.3;
}

.wb-title p {
  margin: 2px 0 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--wb-mute);
}

.wb-online {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 8px;
  border-radius: 999px;
  background: #e8f8ef;
  color: #047857;
  font-size: 11px;
  font-weight: 600;
}

.wb-online::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
}

.wb-top-actions {
  display: flex;
  gap: 8px;
}

.wb-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 20px;
}

.wb-inner {
  max-width: 1680px;
  min-height: 100%;
  margin: 0 auto;
  padding: 14px 0 4px;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
}

.wb-inner.is-chat {
  max-width: 1080px;
}

.wb-inner.is-claim {
  height: 100%;
  padding-bottom: 8px;
}

.wb-dock {
  flex-shrink: 0;
  padding: 0 20px;
}

.wb-dock.is-chat > :deep(.cp),
.wb-dock.is-chat > .wb-hint {
  max-width: 1080px;
}

.wb-hint {
  max-width: 1680px;
  margin: 0 auto;
}

.wb-hint-close {
  margin-left: auto;
  display: grid;
  place-items: center;
  padding: 2px;
  border: 0;
  background: none;
  color: inherit;
  cursor: pointer;
}

.wb-notice {
  position: absolute;
  top: 80px;
  left: 50%;
  z-index: 5;
  transform: translateX(-50%);
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 14px;
  border: 1px solid #bfe8d6;
  border-radius: 10px;
  background: #ecfdf5;
  color: #047857;
  font-size: 13px;
  font-weight: 600;
  box-shadow: 0 6px 18px rgba(15, 23, 42, 0.08);
}

.wb-fade-enter-active,
.wb-fade-leave-active {
  transition: opacity 0.2s ease;
}

.wb-fade-enter-from,
.wb-fade-leave-to {
  opacity: 0;
}

.wb-history {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.wb-history button {
  width: 100%;
  display: grid;
  gap: 4px;
  padding: 12px;
  border: 1px solid var(--wb-line);
  border-radius: 10px;
  background: #fff;
  text-align: left;
  cursor: pointer;
}

.wb-history button:hover {
  border-color: var(--wb-blue-line);
  background: var(--wb-blue-soft);
}

.wb-history strong {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  color: var(--wb-ink);
}

.wb-history span {
  font-size: 12px;
  color: var(--wb-mute);
}

.wb-history button.is-on {
  border-color: var(--wb-blue);
  background: var(--wb-blue-soft);
}

.wb-history em {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-style: normal;
  font-size: 12px;
  color: var(--wb-sub);
}

.wb-sample-bar,
.wb-resume {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 8px;
  padding: 8px 12px;
  border-radius: 10px;
  background: var(--wb-blue-soft);
  color: #1e3a8a;
  font-size: 13px;
}

.wb-resume {
  max-width: 1080px;
  margin: 0 auto 8px;
  box-sizing: border-box;
  justify-content: space-between;
}

.wb-history-empty {
  margin: 48px 16px;
  text-align: center;
  font-size: 13px;
  line-height: 1.6;
  color: var(--wb-mute);
}

.wb :deep(.wb-btn) {
  height: 38px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 0 18px;
  border: 1px solid transparent;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}

.wb :deep(.wb-btn.is-sm) {
  height: 32px;
  padding: 0 12px;
  border-radius: 8px;
  font-size: 13px;
}

.wb :deep(.wb-btn.is-primary) {
  background: var(--wb-blue);
  color: #fff;
  box-shadow: 0 4px 12px rgba(22, 119, 255, 0.22);
}

.wb :deep(.wb-btn.is-primary:hover:not(:disabled)) {
  background: var(--wb-blue-ink);
}

.wb :deep(.wb-btn.is-outline) {
  border-color: var(--wb-blue-line);
  background: #fff;
  color: var(--wb-blue-ink);
}

.wb :deep(.wb-btn.is-outline:hover:not(:disabled)) {
  border-color: var(--wb-blue);
  background: var(--wb-blue-soft);
}

.wb :deep(.wb-btn.is-ghost) {
  border-color: var(--wb-line);
  background: #fff;
  color: var(--wb-sub);
  font-weight: 500;
}

.wb :deep(.wb-btn.is-ghost:hover:not(:disabled)) {
  border-color: var(--wb-blue-line);
  color: var(--wb-blue-ink);
}

.wb :deep(.wb-btn:disabled) {
  opacity: 0.5;
  box-shadow: none;
  cursor: not-allowed;
}

@media (max-height: 800px) {
  .wb-top {
    padding: 8px 16px;
  }

  .wb-scroll,
  .wb-dock {
    padding: 0 16px;
  }

  .wb-inner {
    padding: 10px 0 2px;
  }
}

</style>
