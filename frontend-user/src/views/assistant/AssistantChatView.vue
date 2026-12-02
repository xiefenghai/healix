<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { showToast } from 'vant'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../../api/http'
import { currentPatientIdFromToken } from '../../shared/patient-context'
import { patientStore } from '../../shared/patient-store'
import AssistantComposer from '../../shared/assistant/AssistantComposer.vue'
import AssistantMessageBubble from '../../shared/assistant/AssistantMessageBubble.vue'
import AssistantWelcome from '../../shared/assistant/AssistantWelcome.vue'
import QuickTopics from '../../shared/assistant/QuickTopics.vue'
import {
  AssistantStreamHttpError,
  createAssistantSession,
  getAssistantMessages,
  isAllowedAssistantPath,
  isNoPatientError,
  listAssistantSessions,
  streamAssistantMessage,
  type AssistantBubbleMessage,
  type AssistantHistoryMessage,
} from '../../shared/assistant/assistant-api'
import {
  clearAssistantConsent,
  ensureAssistantConsent,
} from '../../shared/assistant/assistant-consent'
import {
  clearAssistantSession,
  clearPendingSend,
  getAssistantSession,
  newClientMsgId,
  setAssistantSession,
  takePendingSend,
  useAssistantPatientWatch,
} from '../../shared/assistant/assistant-session'
import {
  isAssistantTopic,
  presetForTopic,
  type AssistantTopic,
} from '../../shared/assistant/assistant-topics'
import '../../shared/assistant/assistant-theme.css'

/** 本页消息：在气泡字段之外，保留重试所需的原句与幂等键 */
interface ChatMsg extends AssistantBubbleMessage {
  id?: string
  retry?: { content: string; clientMsgId: string; topic?: AssistantTopic }
}

const PAGE_SIZE = 30
const FAIL_DEFAULT = '请稍后重试'

const route = useRoute()
const router = useRouter()

const messages = ref<ChatMsg[]>([])
const draft = ref('')
const sending = ref(false)
const historyLoading = ref(true)
const hasMore = ref(false)
const loadingMore = ref(false)
const noPatient = ref(!currentPatientIdFromToken())
const listRef = ref<HTMLElement | null>(null)

/** 每次切换人 / 新对话自增；异步回调发现不一致就丢弃，防止串到上一个人 */
let epoch = 0
let abort: AbortController | null = null
let localSeq = 0
let pinned = true
let scrollRaf = 0

const isEmpty = computed(() => !historyLoading.value && messages.value.length === 0)
const lastFailedRetryable = computed(() => {
  const last = messages.value[messages.value.length - 1]
  return !!last && last.role === 'ASSISTANT' && last.status === 'FAILED' && !!last.retry
})

/* ---------------- 滚动 ---------------- */

function onScroll() {
  const el = listRef.value
  if (!el) return
  pinned = el.scrollHeight - el.scrollTop - el.clientHeight < 80
}

function scrollBottom(force = false) {
  if (!force && !pinned) return
  if (scrollRaf) return
  scrollRaf = requestAnimationFrame(() => {
    scrollRaf = 0
    const el = listRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

/* ---------------- 历史 ---------------- */

function mapHistory(list: AssistantHistoryMessage[]): ChatMsg[] {
  const sorted = [...list]
  if (sorted.every((m) => m.gmtCreated)) {
    sorted.sort((a, b) => (a.gmtCreated! < b.gmtCreated! ? -1 : a.gmtCreated! > b.gmtCreated! ? 1 : 0))
  }
  const out: ChatMsg[] = []
  let lastUser: AssistantHistoryMessage | null = null
  for (const m of sorted) {
    if (m.role === 'USER') {
      lastUser = m
      out.push({ key: `h-${m.id}`, id: m.id, role: 'USER', status: 'COMPLETED', content: m.content })
      continue
    }
    // 历史里没有挂着实时流的 PENDING / STREAMING，一律按未完成处理，不当作成功回答
    const failed = m.status === 'FAILED' || m.status === 'PENDING' || m.status === 'STREAMING'
    const clientMsgId = m.clientMsgId || lastUser?.clientMsgId
    out.push({
      key: `h-${m.id}`,
      id: m.id,
      role: 'ASSISTANT',
      status: failed ? 'FAILED' : m.status,
      content: failed ? '' : m.content,
      intent: m.intent,
      actions: m.actions,
      errorText: failed ? m.errorCode === 'GROUNDING_FAIL' ? '回答未通过数据核对，请重试' : undefined : undefined,
      retryable: failed && !!clientMsgId && !!lastUser,
      retry: failed && clientMsgId && lastUser ? { content: lastUser.content, clientMsgId } : undefined,
    })
  }
  return out
}

async function loadHistory() {
  const my = epoch
  historyLoading.value = true
  try {
    const pid = currentPatientIdFromToken()
    if (!pid) return
    let sid = getAssistantSession()?.sessionId
    if (!sid) {
      // 默认复用该就诊人最近一条会话；接口未就绪或没有会话时按空会话处理
      const list = await listAssistantSessions(1).catch(() => [])
      if (my !== epoch) return
      sid = list[0]?.sessionId
      if (sid) setAssistantSession(sid, pid)
    }
    if (!sid) return
    const page = await getAssistantMessages(sid, { limit: PAGE_SIZE })
    if (my !== epoch) return
    messages.value = mapHistory(page)
    hasMore.value = page.length >= PAGE_SIZE
    pinned = true
    await nextTick()
    scrollBottom(true)
  } catch {
    if (my === epoch) clearAssistantSession()
  } finally {
    if (my === epoch) historyLoading.value = false
  }
}

async function loadEarlier() {
  const sid = getAssistantSession()?.sessionId
  const first = messages.value.find((m) => m.id)
  if (!sid || !first?.id || loadingMore.value) return
  const my = epoch
  loadingMore.value = true
  try {
    const page = await getAssistantMessages(sid, { before: first.id, limit: PAGE_SIZE })
    if (my !== epoch) return
    const el = listRef.value
    const prevHeight = el?.scrollHeight ?? 0
    const known = new Set(messages.value.map((m) => m.id).filter(Boolean))
    messages.value = [...mapHistory(page.filter((m) => !known.has(m.id))), ...messages.value]
    hasMore.value = page.length >= PAGE_SIZE
    await nextTick()
    if (el) el.scrollTop += el.scrollHeight - prevHeight
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载失败')
  } finally {
    loadingMore.value = false
  }
}

/* ---------------- 发送 ---------------- */

function pushLocal(role: 'USER' | 'ASSISTANT', status: ChatMsg['status'], content: string): ChatMsg {
  messages.value.push({ key: `l-${++localSeq}`, role, status, content })
  // 取响应式代理，后续流式更新才会触发渲染
  return messages.value[messages.value.length - 1]
}

function failMsg(m: ChatMsg, text?: string) {
  m.status = 'FAILED'
  m.content = ''
  m.intent = undefined
  m.actions = undefined
  m.errorText = text || FAIL_DEFAULT
  m.retryable = !!m.retry
}

async function ensureSession(pid: string): Promise<string> {
  const cached = getAssistantSession()
  if (cached) return cached.sessionId
  const created = await createAssistantSession()
  // 回显的 peopleId 必须与 Token 一致，否则宁可失败也不继续
  if (created.peopleId && created.peopleId !== pid) throw new Error('当前家庭成员已变化，请重试')
  setAssistantSession(created.sessionId, pid)
  return created.sessionId
}

function isConsentRequiredError(e: unknown): boolean {
  return (
    e instanceof AssistantStreamHttpError &&
    e.status === 403 &&
    /健康数据作答/.test(e.message || '')
  )
}

async function send(
  content: string,
  topic?: AssistantTopic,
  retryTarget?: ChatMsg,
  consentRetried = false,
) {
  const text = content.trim()
  if (!text || sending.value) return
  // 先占位，避免同意弹窗期间重复触发
  sending.value = true
  const my = epoch
  if (!(await ensureAssistantConsent())) {
    if (my === epoch) sending.value = false
    return
  }
  if (my !== epoch) return

  const pid = currentPatientIdFromToken()
  if (!pid) {
    noPatient.value = true
    sending.value = false
    return
  }

  let asst: ChatMsg
  let clientMsgId: string
  if (retryTarget?.retry) {
    // 重试：沿用同一条用户消息与同一个 clientMsgId，只重置助手气泡
    asst = retryTarget
    clientMsgId = retryTarget.retry.clientMsgId
    asst.status = 'STREAMING'
    asst.content = ''
    asst.intent = undefined
    asst.errorText = undefined
    asst.actions = undefined
    asst.progressHint = '正在思考并查看你的记录…'
    asst.retryable = false
  } else {
    clientMsgId = newClientMsgId()
    pushLocal('USER', 'COMPLETED', text)
    asst = pushLocal('ASSISTANT', 'STREAMING', '')
    asst.progressHint = '正在思考并查看你的记录…'
    asst.retry = { content: text, clientMsgId, topic }
  }
  pinned = true
  scrollBottom(true)

  let terminal = false
  try {
    const sid = await ensureSession(pid)
    if (my !== epoch) return
    abort = new AbortController()
    terminal = await streamAssistantMessage(
      sid,
      { content: text, clientMsgId, topic },
      {
        onAck: (d) => {
          if (my === epoch && d.assistantMessageId) asst.id = d.assistantMessageId
        },
        onToken: (t) => {
          if (my !== epoch) return
          asst.status = 'STREAMING'
          asst.content += t
          asst.progressHint = undefined
          scrollBottom()
        },
        onReplace: (t) => {
          if (my !== epoch) return
          asst.content = t
          asst.progressHint = undefined
          scrollBottom()
        },
        onProgress: (t) => {
          if (my !== epoch) return
          asst.status = 'STREAMING'
          asst.progressHint = t
          scrollBottom()
        },
        onDone: (d) => {
          if (my !== epoch) return
          const final = d.content ?? asst.content
          if (!final.trim()) {
            failMsg(asst)
            return
          }
          asst.content = final
          asst.status = d.status === 'BLOCKED' ? 'BLOCKED' : 'COMPLETED'
          asst.intent = d.intent
          asst.actions = d.actions
          asst.progressHint = undefined
          asst.errorText = undefined
          scrollBottom()
        },
        onError: (d) => {
          if (my === epoch) failMsg(asst, d.message)
        },
      },
      abort.signal,
    )
    // 断流且没有 done：半截内容不当作最终建议
    if (my === epoch && !terminal && asst.status === 'STREAMING') failMsg(asst, '连接中断了')
  } catch (e) {
    if (my !== epoch) return
    if (e instanceof DOMException && e.name === 'AbortError') return
    if (isNoPatientError(e)) noPatient.value = true
    // 本地误标同意、后端仍未授权：清闸门后弹窗，再沿原气泡重发一次
    if (!consentRetried && isConsentRequiredError(e)) {
      clearAssistantConsent()
      sending.value = false
      abort = null
      if (my === epoch && (await ensureAssistantConsent())) {
        await send(text, topic, asst, true)
      } else if (my === epoch) {
        failMsg(asst, '请先确认将使用你的健康数据作答')
      }
      return
    }
    // 会话不属于当前人 / 已失效：下次发送新建会话
    if (e instanceof AssistantStreamHttpError && (e.status === 403 || e.status === 404)) clearAssistantSession()
    failMsg(asst, e instanceof Error && e.message ? e.message : '网络不太稳定')
  } finally {
    if (my === epoch) {
      sending.value = false
      abort = null
      scrollBottom()
    }
  }
}

function onComposerSend(text: string) {
  draft.value = ''
  void send(text)
}

function onTopic(topic: AssistantTopic) {
  const preset = presetForTopic(topic, patientStore.state.inCare)
  if (!preset) {
    // 「其他健康问题」：只进入对话，由用户自行输入
    return
  }
  void send(preset, topic)
}

function retryMessage(m: ChatMsg) {
  if (!m.retry) return
  void send(m.retry.content, m.retry.topic, m)
}

function retryLast() {
  const last = messages.value[messages.value.length - 1]
  if (last) retryMessage(last)
}

async function onAction(path: string) {
  if (path === '/chat') {
    try {
      await api('/api/c/v1/care-chat/contact', { method: 'POST' })
      await router.push('/chat')
    } catch (e) {
      showToast(e instanceof Error ? e.message : '暂时无法联系，请稍后再试')
    }
    return
  }
  if (isAllowedAssistantPath(path)) void router.push(path)
}

/* ---------------- 会话 / 就诊人 ---------------- */

function resetConversation() {
  epoch++
  abort?.abort()
  abort = null
  sending.value = false
  messages.value = []
  hasMore.value = false
  draft.value = ''
  clearAssistantSession()
}

function newChat() {
  if (sending.value) return
  resetConversation()
  historyLoading.value = false
}

useAssistantPatientWatch((next) => {
  resetConversation()
  clearPendingSend()
  noPatient.value = !next
  historyLoading.value = !!next
  void patientStore.refresh()
  if (next) void init()
})

/** 入口：快捷主题（query.topic）或首页输入框（内存待发送） */
async function consumeEntry() {
  const raw = route.query.topic
  const topicQ = Array.isArray(raw) ? raw[0] : raw
  if (isAssistantTopic(topicQ)) {
    await router.replace({ path: '/assistant/chat' })
    const preset = presetForTopic(topicQ, patientStore.state.inCare)
    if (preset) void send(preset, topicQ)
    return
  }
  const pending = takePendingSend()
  if (pending?.content) void send(pending.content, pending.topic)
}

async function init() {
  if (!currentPatientIdFromToken()) {
    noPatient.value = true
    historyLoading.value = false
    return
  }
  noPatient.value = false
  await loadHistory()
  await consumeEntry()
}

watch(
  () => route.query.topic,
  (v) => {
    if (isAssistantTopic(Array.isArray(v) ? v[0] : v) && !historyLoading.value) void consumeEntry()
  },
)

onMounted(() => {
  if (!patientStore.state.loaded && !patientStore.state.loading) void patientStore.refresh()
  void init()
})

onBeforeUnmount(() => {
  epoch++
  abort?.abort()
  abort = null
  if (scrollRaf) cancelAnimationFrame(scrollRaf)
})

function goBack() {
  if (window.history.state?.back) router.back()
  else void router.replace('/assistant')
}
</script>

<template>
  <div class="assistant-theme chat-root">
    <!-- 单层顶栏：返回 + 标题/就诊人 + 新对话（不再叠 PatientCapsuleBar） -->
    <nav class="nav" aria-label="对话导航">
      <button type="button" class="back" aria-label="返回" @click="goBack">
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M15 6l-6 6 6 6" /></svg>
      </button>
      <div class="head">
        <span class="title">健康助手</span>
        <button
          v-if="!noPatient"
          type="button"
          class="who"
          :aria-label="`切换家庭成员，当前 ${patientStore.state.name || '家庭成员'}`"
          @click="router.push('/patient-cards')"
        >
          <span class="nm">{{ patientStore.state.name || '家庭成员' }}</span>
          <span class="badge">{{ patientStore.state.inCare ? '在管' : '自用' }}</span>
          <svg class="chev" viewBox="0 0 24 24" aria-hidden="true"><path d="M6 9l6 6 6-6" /></svg>
        </button>
      </div>
      <button type="button" class="new" :disabled="sending || isEmpty" @click="newChat">新对话</button>
    </nav>

    <div v-if="noPatient" class="list">
      <section class="gate">
        <p class="t">请先添加或选择家庭成员</p>
        <p class="s">健康助手需要知道在为谁解答。</p>
        <button type="button" class="gate-btn" @click="router.push('/patient-cards')">去选择</button>
      </section>
    </div>

    <template v-else>
      <div ref="listRef" class="list" @scroll.passive="onScroll">
        <div v-if="historyLoading" class="skel" aria-busy="true" aria-label="加载中">
          <i class="as-skel l" />
          <i class="as-skel r" />
          <i class="as-skel l2" />
        </div>

        <template v-else-if="isEmpty">
          <AssistantWelcome :name="patientStore.state.name" />
          <QuickTopics
            variant="grid"
            :disabled="sending"
            :in-care="patientStore.state.inCare"
            @select="onTopic"
          />
        </template>

        <div v-else class="msgs">
          <button v-if="hasMore" type="button" class="more" :disabled="loadingMore" @click="loadEarlier">
            {{ loadingMore ? '加载中…' : '查看更早的消息' }}
          </button>
          <AssistantMessageBubble
            v-for="m in messages"
            :key="m.key"
            :message="m"
            :in-care="patientStore.state.inCare"
            @retry="retryMessage(m)"
            @action="onAction"
          />
        </div>
      </div>

      <div class="bottom">
        <QuickTopics v-if="!isEmpty && !historyLoading" variant="strip" :disabled="sending" @select="onTopic" />
        <AssistantComposer
          v-model="draft"
          :sending="sending"
          :failed="lastFailedRetryable"
          placeholder="继续追问健康问题..."
          @send="onComposerSend"
          @retry="retryLast"
        />
        <p class="disclaimer">回答由 AI 根据你的记录生成，仅供参考，不提供诊断，也不能替代医生或健管师。</p>
      </div>
    </template>
  </div>
</template>

<style scoped>
.chat-root {
  display: flex;
  flex-direction: column;
  /* 无 Dock：高度 + 顶偏移跟随 visualViewport，键盘弹出时不整页乱顶 */
  height: var(--hx-app-height, 100dvh);
  min-height: 0;
  overflow: hidden;
  box-sizing: border-box;
  transform: translate3d(0, var(--hx-vv-top, 0px), 0);
  transform-origin: top center;
}
.nav {
  flex: none;
  display: grid;
  grid-template-columns: 40px 1fr auto;
  align-items: center;
  gap: 4px;
  padding: calc(6px + env(safe-area-inset-top, 0px)) calc(var(--as-gutter) - 4px) 8px;
  background: var(--as-page);
}
.back {
  width: 34px;
  height: 34px;
  border: 0;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: var(--as-card);
  box-shadow: var(--as-elev);
  cursor: pointer;
  padding: 0;
}
.back svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: var(--as-ink);
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.head {
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 1px;
}
.title {
  text-align: center;
  font-size: 16px;
  font-weight: 800;
  color: var(--as-ink);
  line-height: 1.2;
}
.who {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 0 4px;
  border: 0;
  background: none;
  color: var(--as-muted);
  font-size: 11px;
  font-weight: 600;
  line-height: 1.2;
  cursor: pointer;
}
.who .nm {
  max-width: 7em;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.who .badge {
  flex: none;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--as-brand-soft);
  color: var(--as-brand-deep);
  font-size: 10px;
  font-weight: 700;
}
.who .chev {
  width: 12px;
  height: 12px;
  flex: none;
  fill: none;
  stroke: currentColor;
  stroke-width: 2.4;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.new {
  justify-self: end;
  padding: 6px 8px;
  border: 0;
  background: none;
  font-size: 13px;
  font-weight: 700;
  color: var(--as-brand-deep);
  cursor: pointer;
}
.new:disabled {
  color: var(--as-subtle);
  cursor: default;
}
.list {
  flex: 1;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior: contain;
  -webkit-overflow-scrolling: touch;
  padding: 4px 0 12px;
}
.msgs {
  padding: 4px var(--as-gutter) 0;
}
.more {
  display: block;
  margin: 0 auto 12px;
  padding: 4px 12px;
  border: 0;
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.16);
  font-size: 12px;
  font-weight: 600;
  color: var(--as-muted);
  cursor: pointer;
}
.skel {
  display: grid;
  gap: 14px;
  padding: 8px var(--as-gutter);
}
.skel .l {
  height: 52px;
  width: 70%;
  border-radius: 16px;
}
.skel .r {
  height: 40px;
  width: 50%;
  justify-self: end;
  border-radius: 16px;
}
.skel .l2 {
  height: 72px;
  width: 78%;
  border-radius: 16px;
}
.bottom {
  flex: none;
  z-index: 5;
  background: var(--as-card);
  border-top: 1px solid var(--as-line);
  box-shadow: 0 -4px 16px rgba(16, 42, 67, 0.04);
}
.bottom :deep(.topics.strip) {
  padding: 8px 0 4px;
  background: var(--as-card);
}
.bottom :deep(.composer-wrap) {
  /* 底部安全区由下方免责声明承担，避免叠两次 */
  padding-bottom: 6px;
  background: var(--as-card);
}
.bottom :deep(.composer-wrap .send),
.bottom :deep(.composer-wrap .send.on) {
  background: #239b72;
  color: #fff;
}
.disclaimer {
  margin: 0;
  padding: 0 var(--as-gutter) calc(8px + env(safe-area-inset-bottom, 0px));
  background: var(--as-card);
  text-align: center;
  font-size: 11px;
  line-height: 1.4;
  color: var(--as-subtle);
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
</style>
