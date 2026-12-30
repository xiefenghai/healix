<script setup lang="ts">
import { computed, inject, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { CareChatSseEvent, CareChatSseHandler } from '../../shared/care-chat-sse'
import { api, getStaffId, getToken } from '../../shared/http'
import { takeAgentDraft } from '../../shared/agent-draft-bus'
import { startVisiblePoll } from '../../shared/visible-poll'
import { avatarGradients } from '../../shared/palette'
import { getStaffDefaultAvatar } from '../../shared/staff-avatar'
import { formatGroupTime, parseHealthSummary } from './care-chat-summary'
import { checkMedia, MEDIA_ACCEPT, MEDIA_HINT, mediaKindOf, uploadMedia, type MediaFile } from '../../shared/media'
import CareChatAssistBar from './CareChatAssistBar.vue'
import CareChatAttachment from './CareChatAttachment.vue'
import CareChatPendingFiles, { type PendingFile } from './CareChatPendingFiles.vue'
import CareChatExtractDialog, { type ExtractTarget } from './CareChatExtractDialog.vue'

interface Thread {
  id: string
  peopleId: string
  peopleName?: string
  orgName?: string
  staffUnreadCount?: number
  patientUnreadCount?: number
  closed?: boolean
  lastMessagePreview?: string
}

interface ChatMessage {
  id: string
  senderType: 'STAFF' | 'PATIENT' | string
  senderStaffId?: string
  senderAccountId?: string
  senderName?: string
  contentType?: string
  mediaFileId?: string | null
  media?: MediaFile | null
  content: string
  gmtCreated?: string
  recalled?: boolean
  extracted?: boolean
}

interface Session {
  thread: Thread
  messages: ChatMessage[]
  patientLinked: boolean
  canSend: boolean
  blockReason?: string | null
}

interface FocusSnapshot {
  displayName?: string
  gender?: string
  birthday?: string
  careTeamName?: string
  clientLinked?: boolean
  bloodPressure?: string
  diseaseLabels?: string[]
  planRate7d?: number | null
  archiveCompletenessPercent?: number | null
  archiveFilledCount?: number | null
  archiveTotalCount?: number | null
  assessmentTags?: Array<{
    engineCode: string
    text: string
    tone?: string
    title?: string
  }>
}

const props = defineProps<{
  peopleId?: string
  /** 患者沟通工作区样式：头栏由外层提供，气泡配 3D 头像 */
  workspace?: boolean
  patientAvatar?: string
  staffAvatars?: Record<string, string>
  metricDict?: Record<string, string | undefined>
}>()
const route = useRoute()
const peopleId = computed(() => String(props.peopleId || route.params.peopleId || ''))
const emit = defineEmits<{ read: []; sent: []; extracted: [] }>()

/** 后端暂无快捷话术接口，这里只放不含医疗建议的通用礼貌用语 */
const POLITE_PHRASES = [
  { label: '问候', text: '您好，请问有什么可以帮您？' },
  { label: '稍后回复', text: '收到您的消息了，我稍后回复您。' },
  { label: '感谢反馈', text: '感谢您的反馈。' },
  { label: '随时联系', text: '不客气，有其他问题可以随时联系我。' },
]
const inputRef = ref<HTMLTextAreaElement | null>(null)
const loadError = ref('')
let disposed = false
const refreshMenuUnread = inject<() => void | Promise<void>>('refreshCareChatUnread', () => undefined)
const subscribeCareChatEvent = inject<(h: CareChatSseHandler) => () => void>(
  'subscribeCareChatEvent',
  () => () => undefined,
)

const loading = ref(false)
const sending = ref(false)
const session = ref<Session | null>(null)
const messages = ref<ChatMessage[]>([])
const draft = ref('')
const listRef = ref<HTMLElement | null>(null)
const endRef = ref<HTMLElement | null>(null)
const focus = ref<FocusSnapshot | null>(null)
let stopMessagePoll: (() => void) | null = null
let unsubSse: (() => void) | null = null

const canSend = computed(() => !!session.value?.canSend)
const blockReason = computed(() => session.value?.blockReason || '')
const patientName = computed(
  () => focus.value?.displayName || session.value?.thread?.peopleName || '患者沟通',
)
const patientAge = computed(() => ageFromBirthday(focus.value?.birthday))
const patientGender = computed(() => genderLabel(focus.value?.gender))
const patientMetaParts = computed(() => {
  const parts: string[] = []
  if (patientAge.value != null) parts.push(`${patientAge.value} 岁`)
  if (patientGender.value) parts.push(patientGender.value)
  if (focus.value?.careTeamName) parts.push(focus.value.careTeamName)
  return parts
})
const patientMetaLine = computed(() => patientMetaParts.value.join(' · '))
const diseaseChips = computed(() => (focus.value?.diseaseLabels || []).slice(0, 3))
const bloodPressure = computed(() => focus.value?.bloodPressure || '')
const nameInitial = computed(() => {
  const n = (patientName.value || '').trim()
  return n ? n.slice(0, 1) : '?'
})
const avatarTone = computed(() => {
  const s = peopleId.value || patientName.value || ''
  let h = 0
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0
  return avatarGradients[h % avatarGradients.length]
})
const assessmentTags = computed(() => focus.value?.assessmentTags || [])
const assessmentAlert = computed(() => assessmentTags.value.some((t) => t.tone === 'danger'))
const archivePercent = computed(() => focus.value?.archiveCompletenessPercent ?? null)
const archivePercentLabel = computed(() =>
  archivePercent.value != null ? `${archivePercent.value}%` : '—',
)
const archiveHint = computed(() => {
  const f = focus.value
  if (!f || f.archiveFilledCount == null || f.archiveTotalCount == null) return '档案字段'
  return `已填 ${f.archiveFilledCount}/${f.archiveTotalCount}`
})
const planRateLabel = computed(() => {
  const r = focus.value?.planRate7d
  if (r == null) return '—'
  return `${Math.round(r * 100)}%`
})
const planRatePct = computed(() => {
  const r = focus.value?.planRate7d
  if (r == null) return 0
  return Math.max(0, Math.min(100, Math.round(r * 100)))
})
const archiveTone = computed(() => {
  const p = archivePercent.value
  if (p == null) return ''
  if (p >= 80) return 'good'
  if (p >= 50) return 'fair'
  return 'poor'
})
const adherenceTone = computed(() => {
  const r = focus.value?.planRate7d
  if (r == null) return ''
  if (r < 0.7) return 'poor'
  if (r >= 0.85) return 'good'
  return ''
})
const linked = computed(() => !!(session.value?.patientLinked || focus.value?.clientLinked))

function ageFromBirthday(birthday?: string) {
  if (!birthday) return null
  const b = new Date(birthday)
  if (Number.isNaN(b.getTime())) return null
  const now = new Date()
  let age = now.getFullYear() - b.getFullYear()
  const md = now.getMonth() - b.getMonth()
  if (md < 0 || (md === 0 && now.getDate() < b.getDate())) age -= 1
  return age
}

function genderLabel(gender?: string) {
  if (gender === 'FEMALE') return '女'
  if (gender === 'MALE') return '男'
  return ''
}

function formatTime(iso?: string) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return String(iso).slice(0, 16).replace('T', ' ')
  const mm = String(d.getMonth() + 1).padStart(2, '0')
  const dd = String(d.getDate()).padStart(2, '0')
  const hh = String(d.getHours()).padStart(2, '0')
  const mi = String(d.getMinutes()).padStart(2, '0')
  return `${mm}/${dd} ${hh}:${mi}`
}

async function scrollBottom() {
  await nextTick()
  if (props.workspace) {
    const el = listRef.value
    if (el) el.scrollTop = el.scrollHeight
    return
  }
  const pin = () => {
    const el = listRef.value
    if (el && el.scrollHeight > el.clientHeight + 1) {
      el.scrollTop = el.scrollHeight
      return
    }
    endRef.value?.scrollIntoView({ block: 'end' })
  }
  pin()
  requestAnimationFrame(() => {
    pin()
    requestAnimationFrame(pin)
  })
}

async function markRead() {
  // 用户已切走时不再标记已读
  if (!peopleId.value || disposed) return
  try {
    await api(`/api/b/v1/patients/${peopleId.value}/care-chat/read`, { method: 'POST' })
    if (session.value?.thread) session.value.thread.staffUnreadCount = 0
    emit('read')
    void refreshMenuUnread()
  } catch {
    /* ignore */
  }
}

async function loadSession() {
  if (!peopleId.value) return
  loading.value = true
  loadError.value = ''
  try {
    const res = await api<{ data: Session }>(`/api/b/v1/patients/${peopleId.value}/care-chat`)
    session.value = res.data
    messages.value = [...(res.data.messages || [])]
    await markRead()
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '加载沟通失败'
    if (!props.workspace) ElMessage.error(loadError.value)
  } finally {
    loading.value = false
  }
  await scrollBottom()
}

async function loadFocusSnapshot() {
  if (!peopleId.value || props.workspace) {
    focus.value = null
    return
  }
  try {
    const res = await api<{ data: FocusSnapshot }>(`/api/b/v1/cockpit/focus/${peopleId.value}`)
    focus.value = res.data
  } catch {
    focus.value = null
  }
}

async function pollNew() {
  if (!peopleId.value || !messages.value.length) return
  const after = messages.value[messages.value.length - 1]?.id
  if (!after) return
  try {
    const res = await api<{ data: ChatMessage[] }>(
      `/api/b/v1/patients/${peopleId.value}/care-chat/messages?after=${encodeURIComponent(after)}&limit=50`,
    )
    const incoming = res.data || []
    if (!incoming.length) return
    const known = new Set(messages.value.map((m) => m.id))
    const appended = incoming.filter((m) => !known.has(m.id))
    if (appended.length) {
      messages.value = [...messages.value, ...appended]
      await markRead()
      await scrollBottom()
    }
  } catch {
    /* ignore poll errors */
  }
}

/* —— 待发送附件：选好后先放在输入框里，确认后再上传发送 —— */
const MAX_PENDING = 5
const pending = ref<PendingFile[]>([])
const fileRef = ref<HTMLInputElement | null>(null)
const hasDraft = computed(() => !!draft.value.trim() || pending.value.length > 0)

function newClientId() {
  return `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
}

function addFiles(files: File[]) {
  if (!canSend.value || sending.value) return
  const list = listRef.value
  const pinned = !!list && list.scrollHeight - list.scrollTop - list.clientHeight < 40
  for (const file of files) {
    if (pending.value.length >= MAX_PENDING) {
      ElMessage.warning(`一次最多发送 ${MAX_PENDING} 个文件`)
      break
    }
    const problem = checkMedia(file)
    const kind = mediaKindOf(file)
    if (problem || !kind) {
      ElMessage.warning(problem)
      continue
    }
    pending.value.push({
      key: newClientId(),
      file,
      kind,
      preview: kind === 'IMAGE' ? URL.createObjectURL(file) : '',
    })
  }
  void nextTick(() => inputRef.value?.focus())
  if (pinned) void scrollBottom()
}

function removePending(key: string) {
  const f = pending.value.find((x) => x.key === key)
  if (f?.preview) URL.revokeObjectURL(f.preview)
  pending.value = pending.value.filter((x) => x.key !== key)
}

function clearPending() {
  for (const f of pending.value) if (f.preview) URL.revokeObjectURL(f.preview)
  pending.value = []
}

function onPick(e: Event) {
  const input = e.target as HTMLInputElement
  addFiles(Array.from(input.files || []))
  input.value = ''
}

function onPaste(e: ClipboardEvent) {
  const files = Array.from(e.clipboardData?.files || [])
  if (!files.length) return
  // 从表格、文档复制时剪贴板同时带文字和图片，按文字处理
  const text = e.clipboardData?.getData('text/plain').trim()
  if (text && e.clipboardData?.types.includes('text/html')) return
  e.preventDefault()
  addFiles(files)
}

async function postMessage(target: string, body: Record<string, string>) {
  const res = await api<{ data: ChatMessage }>(`/api/b/v1/patients/${target}/care-chat/messages`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
  if (target === peopleId.value && !messages.value.some((m) => m.id === res.data.id)) {
    messages.value = [...messages.value, res.data]
  }
  emit('sent')
  await scrollBottom()
}

async function send() {
  const text = draft.value.trim()
  if (!hasDraft.value || !canSend.value || sending.value) return
  sending.value = true
  const target = peopleId.value
  const stale = () => disposed || target !== peopleId.value
  try {
    for (const f of [...pending.value]) {
      f.fileId ||= (await uploadMedia(f.file, target)).fileId
      if (stale()) return
      await postMessage(target, { mediaFileId: f.fileId, clientMsgId: f.key })
      if (stale()) return
      removePending(f.key)
    }
    if (text) {
      await postMessage(target, { content: text, clientMsgId: newClientId() })
      if (!stale()) draft.value = ''
    }
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '发送失败')
  } finally {
    sending.value = false
  }
}

function onKeydown(e: KeyboardEvent) {
  // 输入法选词时的回车不触发发送
  if (e.isComposing || e.keyCode === 229) return
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    void send()
  }
}

function staffAvatarOf(m: ChatMessage) {
  return (m.senderStaffId && props.staffAvatars?.[m.senderStaffId]) || getStaffDefaultAvatar()
}

const GROUP_GAP_MS = 5 * 60 * 1000
const selfStaffId = getStaffId()

function senderKey(m: ChatMessage) {
  return `${m.senderType}:${m.senderStaffId || m.senderAccountId || m.senderName || ''}`
}

/** 间隔超过 5 分钟插入时间分组；同一发送者在组内连发时合并头像 */
const streamRows = computed(() => {
  if (!props.workspace) return []
  const now = new Date()
  return messages.value.map((msg, i) => {
    const prev = messages.value[i - 1]
    const t = msg.gmtCreated ? new Date(msg.gmtCreated).getTime() : NaN
    const pt = prev?.gmtCreated ? new Date(prev.gmtCreated).getTime() : NaN
    const near = !!prev && Math.abs(t - pt) <= GROUP_GAP_MS
    const mine = msg.senderType === 'STAFF'
    const follow = near && senderKey(prev) === senderKey(msg)
    const sender = msg.senderName || (mine ? '健管师' : patientName.value)
    const fromColleague = mine && !(selfStaffId && msg.senderStaffId === selfStaffId)
    return {
      msg,
      mine,
      follow,
      sender,
      // 同事发送或家属代发时，在该组首条上方标注发送人
      showSender: !follow && (fromColleague || (!mine && sender.endsWith('（代发）'))),
      divider: near ? '' : formatGroupTime(msg.gmtCreated, now),
      hint: [sender, formatTime(msg.gmtCreated)].filter(Boolean).join(' · '),
      media: mediaOf(msg),
      image: isImage(msg),
      extractable: msg.senderType === 'PATIENT' && !msg.recalled && !!msg.content?.trim() && extractableFile(msg),
      summary: msg.recalled || isImage(msg) || msg.mediaFileId ? null : parseHealthSummary(msg.content, props.metricDict),
    }
  })
})

/* —— 提取入档 —— */
const RECENT_EXTRACT = 6
const extractTarget = ref<ExtractTarget | null>(null)
const reextract = ref(false)

function extractOne(m: ChatMessage) {
  reextract.value = !!m.extracted
  extractTarget.value = { messageIds: [m.id] }
}

function extractRecent() {
  reextract.value = false
  extractTarget.value = { recentCount: RECENT_EXTRACT }
}

function markExtracted(ids: string[]) {
  const set = new Set(ids)
  keepPinned()
  for (const m of messages.value) if (set.has(m.id)) m.extracted = true
}

function onExtracted(ids: string[]) {
  extractTarget.value = null
  markExtracted(ids)
  emit('extracted')
}

function mediaOf(m: ChatMessage) {
  return !m.recalled && m.media?.kind ? m.media : null
}

function extractableFile(m: ChatMessage) {
  if (!m.mediaFileId) return m.contentType !== 'FILE'
  return !!m.media?.url && (m.media.kind === 'IMAGE' || m.media.kind === 'PDF')
}

/* —— 旧版图片消息：content 为对象键，需带登录态读取 —— */
const imageUrls = ref<Record<string, string>>({})
const imageLoading = new Set<string>()

function isImage(m: ChatMessage) {
  return m.contentType === 'IMAGE' && !m.mediaFileId && !m.recalled
}

async function loadImage(key: string) {
  if (!key || imageLoading.has(key)) return
  imageLoading.add(key)
  try {
    const token = getToken()
    const res = await fetch(`/api/b/v1/patients/${peopleId.value}/images?key=${encodeURIComponent(key)}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    })
    if (!res.ok) throw new Error(String(res.status))
    const blob = await res.blob()
    if (!disposed) imageUrls.value[key] = URL.createObjectURL(blob)
  } catch {
    imageUrls.value[key] = ''
  }
}

watch(messages, (list) => {
  for (const m of list) if (isImage(m)) void loadImage(m.content)
})

/** 输入框随内容增高，上限 120px */
function fitInput() {
  const el = inputRef.value
  if (!el) return
  el.style.height = ''
  if (el.disabled) return
  const base = el.clientHeight
  if (el.scrollHeight > base) el.style.height = `${Math.min(el.scrollHeight, 120)}px`
}

watch([draft, canSend], () => void nextTick(fitInput))

const lastMessage = computed(() => messages.value[messages.value.length - 1] || null)
let lastFilled = ''

/** 只填入输入框，不发送；未改动的上一条可直接替换，手写内容则保留并追加 */
async function fillPhrase(text: string) {
  const current = draft.value.trim()
  const replaceable = !current || current === lastFilled || POLITE_PHRASES.some((p) => p.text === current)
  draft.value = replaceable ? text : `${current}\n${text}`.slice(0, 2000)
  lastFilled = replaceable ? text : ''
  await nextTick()
  const el = inputRef.value
  if (!el) return
  el.focus()
  el.setSelectionRange(draft.value.length, draft.value.length)
}

/** 风险提示或建议回复改变高度时，若原本停在底部则保持贴底 */
function keepPinned() {
  const el = listRef.value
  if (el && el.scrollHeight - el.scrollTop - el.clientHeight < 40) void scrollBottom()
}

function startPoll() {
  stopMessagePoll?.()
  if (disposed) return
  // SSE 为主；30s 兜底增量拉取
  stopMessagePoll = startVisiblePoll(() => void pollNew(), 30_000)
}

function clearPoll() {
  stopMessagePoll?.()
  stopMessagePoll = null
}

function onSseEvent(ev: CareChatSseEvent) {
  if (ev.type === 'extracted' && ev.peopleId === peopleId.value) {
    const ids = ev.messageIds || []
    // 自己刚确认的已在本地更新，这里只处理同事的入档
    const fresh = messages.value.some((m) => ids.includes(m.id) && !m.extracted)
    markExtracted(ids)
    if (fresh && !extractTarget.value) emit('extracted')
    return
  }
  if (ev.type !== 'message' || !ev.message?.id) return
  if (ev.peopleId && ev.peopleId !== peopleId.value) return
  if (messages.value.some((m) => m.id === ev.message!.id)) return
  messages.value = [
    ...messages.value,
    {
      id: ev.message.id,
      senderType: ev.message.senderType || 'PATIENT',
      senderStaffId: ev.message.senderStaffId,
      senderAccountId: ev.message.senderAccountId,
      senderName: ev.message.senderName,
      contentType: ev.message.contentType,
      mediaFileId: ev.message.mediaFileId,
      media: ev.message.media,
      content: ev.message.content || '',
      gmtCreated: ev.message.gmtCreated,
      recalled: !!ev.message.recalled,
    },
  ]
  void markRead()
  void scrollBottom()
}

watch(peopleId, async () => {
  clearPoll()
  extractTarget.value = null
  messages.value = []
  session.value = null
  draft.value = ''
  clearPending()
  focus.value = null
  await Promise.all([loadSession(), loadFocusSnapshot()])
  await scrollBottom()
  startPoll()
  consumeAgentDraft()
})

function consumeAgentDraft() {
  if (!peopleId.value) return
  const d = takeAgentDraft(peopleId.value, 'care-chat')
  if (d?.draftContent) {
    draft.value = d.draftContent
  }
}

onMounted(async () => {
  await Promise.all([loadSession(), loadFocusSnapshot()])
  await scrollBottom()
  if (disposed) return
  startPoll()
  unsubSse = subscribeCareChatEvent(onSseEvent)
  consumeAgentDraft()
})

defineExpose({ consumeAgentDraft, extractRecent, keepPinned })

onBeforeUnmount(() => {
  disposed = true
  clearPending()
  Object.values(imageUrls.value).forEach((u) => u && URL.revokeObjectURL(u))
  clearPoll()
  unsubSse?.()
  unsubSse = null
})
</script>

<template>
  <div v-if="workspace" v-loading="loading" class="ws-chat">
    <div ref="listRef" class="ws-stream" role="log" aria-label="消息记录">
      <div v-if="loadError" class="ws-empty">
        <p>{{ loadError }}</p>
        <button type="button" class="ws-retry" @click="loadSession">重新加载</button>
      </div>
      <div v-else-if="!loading && !messages.length" class="ws-empty">
        <p>{{ canSend ? '暂无消息，发送第一条沟通吧' : '暂无消息' }}</p>
      </div>
      <template v-for="row in streamRows" :key="row.msg.id">
        <div v-if="row.divider" class="ws-divider">
          <time :datetime="row.msg.gmtCreated">{{ row.divider }}</time>
        </div>
        <div class="ws-row" :class="{ mine: row.mine, follow: row.follow }">
          <img
            v-if="!row.follow"
            class="ws-avatar"
            :src="row.mine ? staffAvatarOf(row.msg) : patientAvatar"
            :alt="row.sender"
            :title="row.sender"
          />
          <span v-else class="ws-avatar-gap" aria-hidden="true" />
          <div class="ws-msg" :class="{ wide: !!row.summary }">
            <span v-if="row.showSender" class="ws-sender">{{ row.sender }}</span>
            <div class="ws-line">
            <CareChatAttachment v-if="row.media" :media="row.media" :title="row.hint" />
            <div v-else-if="row.image" class="ws-image" :title="row.hint">
              <el-image
                v-if="imageUrls[row.msg.content]"
                :src="imageUrls[row.msg.content]"
                :preview-src-list="[imageUrls[row.msg.content]]"
                fit="contain"
                alt="聊天图片"
                preview-teleported
                hide-on-click-modal
              />
              <span v-else>{{ row.msg.content in imageUrls ? '图片无法显示' : '图片加载中…' }}</span>
            </div>
            <div v-else-if="row.summary" class="ws-summary" :title="row.hint">
              <div class="ws-summary-head">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M3 12h4l2.5-6 4 12 2.5-6h5" />
                </svg>
                今日健康数据摘要
              </div>
              <div class="ws-summary-grid">
                <div v-for="c in row.summary.cells" :key="c.key" class="ws-cell" :class="{ abnormal: !!c.flag }">
                  <span class="ws-cell-label">{{ c.label }}</span>
                  <b :class="{ none: c.value === '-' }">{{ c.value }}</b>
                  <span v-if="c.unit" class="ws-cell-unit">
                    {{ c.unit }}<em v-if="c.flag">{{ c.flag }}</em>
                  </span>
                </div>
              </div>
              <p v-if="row.summary.extra" class="ws-summary-extra">{{ row.summary.extra }}</p>
            </div>
            <div v-else class="ws-bubble" :class="{ recalled: row.msg.recalled }" :title="row.hint">{{ row.msg.recalled ? '（已撤回）' : row.msg.content }}</div>
            <button
              v-if="row.extractable"
              type="button"
              class="ws-extract"
              :aria-label="row.msg.extracted ? '重新提取这条消息' : '提取这条消息入档'"
              @click="extractOne(row.msg)"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M12 4v10M8 10l4 4 4-4M5 15v3a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-3" />
              </svg>
              {{ row.msg.extracted ? '重新提取' : '提取入档' }}
            </button>
            </div>
            <span v-if="row.msg.extracted && !row.mine" class="ws-extracted">✓ 已入档</span>
          </div>
        </div>
      </template>
    </div>

    <div class="ws-composer">
      <p v-if="blockReason" class="ws-block" role="status">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true">
          <circle cx="12" cy="12" r="9" />
          <path d="M12 8v4.5M12 16h.01" />
        </svg>
        {{ blockReason }}
      </p>
      <CareChatAssistBar
        v-if="canSend"
        :key="peopleId"
        :people-id="peopleId"
        :last-message="lastMessage"
        :phrases="POLITE_PHRASES"
        :draft="draft"
        @fill="fillPhrase"
        @resize="keepPinned"
      />
      <div class="ws-input-area">
        <div class="ws-box" :class="{ disabled: !canSend }">
          <CareChatPendingFiles :files="pending" :busy="sending" @remove="removePending" />
          <textarea
            ref="inputRef"
            v-model="draft"
            rows="2"
            maxlength="2000"
            :disabled="!canSend"
            aria-label="输入消息"
            placeholder="输入消息，Enter 发送，Shift + Enter 换行…"
            @keydown="onKeydown"
            @paste="onPaste"
          />
          <div class="ws-toolbar">
            <input ref="fileRef" type="file" hidden multiple :accept="MEDIA_ACCEPT" @change="onPick" />
            <button type="button" class="attach-btn" :disabled="!canSend || sending" :title="MEDIA_HINT" @click="fileRef?.click()">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="3" y="4" width="18" height="16" rx="3" />
                <circle cx="8.5" cy="9.5" r="1.5" />
                <path d="m21 15-4.5-4.5L7 20" />
              </svg>
              图片 / 报告
            </button>
            <span class="ws-disclaimer" title="仅限健康管理沟通，请勿出具医疗诊断或处方；遇危急症状请引导患者立即就医。">仅限健康管理沟通，请勿出具医疗诊断或处方；<span>遇危急症状请引导患者立即就医。</span></span>
            <span v-if="draft.length > 1800" class="ws-count">{{ draft.length }}/2000</span>
            <button
              type="button"
              class="ws-send"
              :disabled="!canSend || !hasDraft || sending"
              @click="send"
            >
              {{ sending ? '发送中' : '发送' }}
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M20.5 3.5 10 14M20.5 3.5 14 20.5 10 14 3.5 10z" />
              </svg>
            </button>
          </div>
        </div>
      </div>
    </div>
    <CareChatExtractDialog
      :people-id="peopleId"
      :patient-name="patientName"
      :target="extractTarget"
      :reextract="reextract"
      :metric-dict="metricDict"
      @close="extractTarget = null"
      @written="onExtracted"
    />
  </div>

  <div v-else v-loading="loading" class="chat-page">
    <header class="patient-banner" aria-label="患者关键信息">
      <div class="id-row">
        <span class="avatar" :style="{ background: avatarTone }" aria-hidden="true">{{ nameInitial }}</span>
        <div class="id-main">
          <div class="name-row">
            <h2>{{ patientName }}</h2>
            <span class="link-pill" :class="linked ? 'on' : 'off'">
              {{ linked ? '已绑 C 端' : '未绑 C 端' }}
            </span>
          </div>
          <div v-if="patientMetaLine || bloodPressure || diseaseChips.length" class="meta-row">
            <span v-if="patientMetaLine" class="meta-text">{{ patientMetaLine }}</span>
            <span v-if="bloodPressure" class="meta-chip clinical">血压 {{ bloodPressure }}</span>
            <span v-for="d in diseaseChips" :key="d" class="meta-chip">{{ d }}</span>
          </div>
        </div>
      </div>

      <div v-if="assessmentTags.length || assessmentAlert" class="tags-block">
        <span class="block-label" :class="{ alert: assessmentAlert }">
          <i v-if="assessmentAlert" class="alert-dot" aria-hidden="true" />
          评估
        </span>
        <div v-if="assessmentTags.length" class="tag-list">
          <span
            v-for="t in assessmentTags"
            :key="t.engineCode"
            class="eval-chip"
            :class="t.tone"
            :title="t.title || t.text"
          >{{ t.text }}</span>
        </div>
        <span v-else class="muted">暂无</span>
      </div>
    </header>

    <div class="metric-strip" aria-label="关键指标">
      <div class="metric-pill" :class="archiveTone" :title="archiveHint">
        <span class="metric-k">档案</span>
        <span class="metric-v">{{ archivePercentLabel }}</span>
        <span class="metric-track" aria-hidden="true">
          <i :style="{ width: `${archivePercent ?? 0}%` }" />
        </span>
      </div>
      <div class="metric-pill" :class="adherenceTone">
        <span class="metric-k">依从</span>
        <span class="metric-v" :class="{ bad: focus?.planRate7d != null && focus.planRate7d < 0.7 }">
          {{ planRateLabel }}
        </span>
        <span class="metric-track" aria-hidden="true">
          <i :style="{ width: `${planRatePct}%` }" />
        </span>
      </div>
    </div>

    <div ref="listRef" class="chat-list">
      <el-empty v-if="!loading && !messages.length" description="暂无消息，发送第一条沟通吧" />
      <div
        v-for="m in messages"
        :key="m.id"
        class="bubble-row"
        :class="m.senderType === 'STAFF' ? 'mine' : 'theirs'"
      >
        <div class="bubble">
          <div class="meta">
            <span>{{ m.senderName || (m.senderType === 'STAFF' ? '健管师' : '患者') }}</span>
            <span>{{ formatTime(m.gmtCreated) }}</span>
          </div>
          <CareChatAttachment v-if="mediaOf(m)" :media="mediaOf(m)!" />
          <div v-else class="text">{{ m.recalled ? '（已撤回）' : isImage(m) ? '[图片]' : m.content }}</div>
        </div>
      </div>
      <div ref="endRef" />
    </div>

    <div class="composer">
      <el-alert
        v-if="blockReason"
        :title="blockReason"
        type="warning"
        :closable="false"
        show-icon
        class="block-tip"
      />
      <div class="composer-box">
        <CareChatPendingFiles :files="pending" :busy="sending" @remove="removePending" />
        <el-input
          v-model="draft"
          type="textarea"
          :rows="2"
          maxlength="2000"
          :disabled="!canSend"
          resize="none"
          placeholder="输入沟通内容，Enter 发送，Shift+Enter 换行"
          @keydown="onKeydown"
          @paste="onPaste"
        />
        <div class="composer-toolbar">
          <input ref="fileRef" type="file" hidden multiple :accept="MEDIA_ACCEPT" @change="onPick" />
            <button type="button" class="attach-btn" :disabled="!canSend || sending" :title="MEDIA_HINT" @click="fileRef?.click()">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="3" y="4" width="18" height="16" rx="3" />
                <circle cx="8.5" cy="9.5" r="1.5" />
                <path d="m21 15-4.5-4.5L7 20" />
              </svg>
              图片 / 报告
            </button>
          <span class="word-count">{{ draft.length }} / 2000</span>
          <el-button
            type="primary"
            size="small"
            class="send-btn"
            :disabled="!canSend || !hasDraft"
            :loading="sending"
            @click="send"
          >
            发送
          </el-button>
        </div>
      </div>
      <p class="disclaimer">
        沟通内容仅供健康管理联络，不构成诊断或处方；紧急情况请拨打当地急救电话或线下就诊。
      </p>
    </div>
  </div>
</template>

<style scoped>
.chat-page {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  height: 100%;
  background: var(--gray-50);
  border: 1px solid var(--ink-200);
  border-radius: 12px;
  overflow: hidden;
  box-shadow: var(--admin-shadow);
}

.patient-banner {
  flex-shrink: 0;
  padding: 12px 16px 10px;
  border-bottom: 0 solid var(--ink-100);
  background: var(--white);
}

.id-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.avatar {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  color: var(--white);
  font-size: 15px;
  font-weight: 700;
  box-shadow: 0 0 0 1px var(--ink-a06);
}

.id-main {
  min-width: 0;
  flex: 1;
}

.name-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.name-row h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: var(--ink-900);
  line-height: 1.25;
}

.link-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  border: 1px solid transparent;
}

.link-pill.on {
  color: var(--success-600);
  background: var(--success-50);
  border-color: var(--green-200);
}

.link-pill.off {
  color: var(--amber-600);
  background: var(--amber-100);
  border-color: var(--amber-200);
}

.meta-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 4px;
}

.meta-text {
  font-size: 12px;
  color: var(--ink-500);
}

.meta-chip {
  display: inline-flex;
  align-items: center;
  padding: 2px 6px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 550;
  color: var(--ink-600);
  background: var(--ink-50);
  border: 1px solid var(--ink-100);
}

.meta-chip.clinical {
  color: var(--brand-800);
  background: var(--blue-50);
  border-color: var(--brand-200);
}

.tags-block {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  min-width: 0;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 0 solid var(--ink-50, var(--ink-100));
}

.block-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  font-weight: 600;
  color: var(--ink-400);
  flex-shrink: 0;
}

.block-label.alert {
  color: var(--rose-700);
}

.alert-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--rose-500);
  box-shadow: 0 0 0 3px var(--rose-a16);
}

.tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.eval-chip {
  display: inline-flex;
  max-width: 140px;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 550;
  line-height: 1.35;
  background: var(--ink-100);
  color: var(--ink-700);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.eval-chip.danger {
  background: var(--rose-100);
  color: var(--rose-700);
}

.eval-chip.warning {
  background: var(--orange-50);
  color: var(--amber-700);
}

.eval-chip.success {
  background: var(--success-50);
  color: var(--success-600);
}

.eval-chip.info {
  background: var(--blue-50);
  color: var(--brand-800);
}

.eval-chip.muted {
  background: var(--ink-50);
  color: var(--ink-500);
}

.muted {
  font-size: 12px;
  color: var(--ink-400);
}

.metric-strip {
  display: flex;
  flex-shrink: 0;
  gap: 8px;
  padding: 10px 16px;
  background: var(--white);
  border-bottom: 0 solid var(--ink-100);
}

.metric-pill {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 0 1 160px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--gray-50);
  border: 1px solid var(--gray-200);
}

.metric-k {
  font-size: 11px;
  color: var(--gray-400);
  font-weight: 600;
  flex-shrink: 0;
}

.metric-v {
  font-size: 14px;
  font-weight: 700;
  color: var(--ink-800);
  line-height: 1.2;
  flex-shrink: 0;
}

.metric-v.bad {
  color: var(--rose-600);
}

.metric-track {
  display: block;
  flex: 1;
  min-width: 36px;
  height: 4px;
  border-radius: 999px;
  background: var(--gray-200);
  overflow: hidden;
}

.metric-track i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--brand-500, var(--blue-500));
}

.metric-pill.good .metric-track i {
  background: var(--success-500);
}

.metric-pill.fair .metric-track i {
  background: var(--amber-500);
}

.metric-pill.poor .metric-track i {
  background: var(--rose-500);
}

.metric-pill.good .metric-v {
  color: var(--success-600);
}

.metric-pill.poor .metric-v {
  color: var(--rose-600);
}

.chat-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 18px;
  background: var(--gray-50);
}

.bubble-row {
  display: flex;
  margin-bottom: 10px;
}

.bubble-row.mine {
  justify-content: flex-end;
}

.bubble {
  max-width: 60%;
  padding: 8px 12px;
  border-radius: 14px;
  background: var(--white);
  border: 1px solid var(--ink-a04);
  box-shadow: none;
}

.bubble-row.mine .bubble {
  background: var(--auto-e8f1ff);
  border-color: transparent;
}

.bubble .meta {
  display: flex;
  gap: 8px;
  margin-bottom: 4px;
  font-size: 11px;
  color: var(--ink-400);
}

.bubble .text {
  font-size: 14px;
  line-height: 1.5;
  color: var(--ink-800);
  white-space: pre-wrap;
  word-break: break-word;
}

.composer {
  flex-shrink: 0;
  padding: 8px 16px 10px;
  border-top: 0 solid var(--ink-100);
  background: var(--white);
}

.block-tip {
  margin-bottom: 8px;
}

.composer-box {
  position: relative;
  border: 1px solid var(--gray-200);
  border-radius: 10px;
  background: var(--gray-50);
  overflow: hidden;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.composer-box:focus-within {
  border-color: var(--blue-300);
  background: var(--white);
  box-shadow: 0 0 0 3px var(--blue-a12);
}

.composer-box :deep(.el-textarea__inner) {
  border: none !important;
  box-shadow: none !important;
  background: transparent !important;
  padding: 10px 12px 4px !important;
  min-height: 56px !important;
  font-size: 14px;
  line-height: 1.5;
  resize: none;
}

.composer-toolbar {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 12px;
  padding: 4px 10px 8px;
}

.word-count {
  font-size: 12px;
  color: var(--gray-400);
  font-variant-numeric: tabular-nums;
}

.send-btn {
  min-width: 64px;
}

.disclaimer {
  margin: 8px 0 0;
  font-size: 11px;
  line-height: 1.45;
  color: var(--gray-400);
}
/* —— 患者沟通工作区样式 —— */
.ws-chat {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  color: #1e293b;
}

.ws-chat button,
.ws-chat textarea {
  font-family: inherit;
}

.ws-chat button:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.ws-stream {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  padding: 20px 20px 16px;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior: contain;
  background: #f8fafc;
  border-top: 1px solid #eef2f7;
}

.ws-empty {
  margin: auto;
  text-align: center;
  color: #64748b;
  font-size: 13.5px;
}

.ws-empty p {
  margin: 0;
}

.ws-retry {
  margin-top: 12px;
  height: 32px;
  padding: 0 16px;
  border: 1px solid #bfdbfe;
  border-radius: 999px;
  background: #eff6ff;
  color: #2563eb;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.ws-divider {
  display: flex;
  flex: none;
  justify-content: center;
  margin: 20px 0 14px;
}

.ws-divider:first-child {
  margin-top: 0;
}

.ws-divider time {
  padding: 3px 10px;
  border-radius: 999px;
  background: #edf2f7;
  color: #64748b;
  font-size: 11.5px;
  line-height: 16px;
  font-variant-numeric: tabular-nums;
}

.ws-row {
  display: flex;
  flex: none;
  align-items: flex-start;
  gap: 10px;
}

.ws-row + .ws-row {
  margin-top: 16px;
}

.ws-row + .ws-row.follow {
  margin-top: 6px;
}

.ws-row.mine {
  flex-direction: row-reverse;
}

.ws-avatar,
.ws-avatar-gap {
  width: 34px;
  flex: none;
}

.ws-avatar {
  height: 34px;
  border-radius: 50%;
  object-fit: cover;
  background: #eaf1fb;
}

.ws-msg {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  min-width: 0;
  max-width: min(64%, 560px);
}

.ws-msg.wide {
  width: min(64%, 420px);
  min-width: min(340px, calc(100% - 44px));
  max-width: none;
}

.ws-row.mine .ws-msg {
  align-items: flex-end;
}

.ws-sender {
  max-width: 100%;
  padding: 0 2px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: #64748b;
  font-size: 12px;
  line-height: 16px;
}

.ws-bubble {
  box-sizing: border-box;
  max-width: 100%;
  padding: 11px 16px;
  border: 1px solid #e6edf7;
  border-radius: 4px 16px 16px 16px;
  background: #fff;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.04);
  color: #1e293b;
  font-size: 14px;
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.ws-row.follow .ws-bubble {
  border-radius: 16px;
}

.ws-row.mine .ws-bubble {
  border: 0;
  border-radius: 16px 4px 16px 16px;
  background: linear-gradient(135deg, #2563eb, #3b82f6);
  box-shadow: 0 3px 10px rgba(37, 99, 235, 0.16);
  color: #fff;
}

.ws-row.mine.follow .ws-bubble {
  border-radius: 16px;
}

.ws-row.mine .ws-bubble::selection {
  background: rgba(255, 255, 255, 0.35);
}

.ws-bubble.recalled,
.ws-row.mine .ws-bubble.recalled {
  border: 0;
  background: #eef2f7;
  box-shadow: none;
  color: #64748b;
}

.ws-summary {
  box-sizing: border-box;
  width: 100%;
  overflow: hidden;
  border: 1px solid #e0eaf7;
  border-radius: 4px 16px 16px 16px;
  background: #fff;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.04);
}

.ws-row.mine .ws-summary {
  border-radius: 16px 4px 16px 16px;
}

.ws-row.follow .ws-summary,
.ws-row.mine.follow .ws-summary {
  border-radius: 16px;
}

.ws-summary-head {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 9px 14px;
  background: linear-gradient(90deg, #e8f2ff, #f3f8ff);
  color: #1e40af;
  font-size: 13.5px;
  font-weight: 650;
  line-height: 20px;
}

.ws-summary-head svg {
  width: 16px;
  height: 16px;
  color: #2563eb;
}

.ws-summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  padding: 12px;
}

.ws-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 9px 10px;
  border-radius: 10px;
  background: #f6f9fd;
}

.ws-cell-label {
  color: #64748b;
  font-size: 12px;
  line-height: 16px;
}

.ws-cell b {
  color: #0f172a;
  font-size: 17px;
  font-weight: 700;
  line-height: 24px;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.ws-cell b.none {
  color: #b6c2d2;
  font-weight: 500;
}

.ws-cell.abnormal {
  background: #fff5f6;
}

.ws-cell-unit {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px 5px;
  color: #64748b;
  font-size: 11.5px;
  line-height: 16px;
}

.ws-cell-unit em {
  color: #e11d48;
  font-style: normal;
  font-weight: 600;
}

.ws-summary-extra {
  margin: 0;
  padding: 0 14px 12px;
  color: #334155;
  font-size: 14px;
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.ws-line {
  position: relative;
  display: flex;
  max-width: 100%;
  min-width: 0;
}

.ws-msg.wide .ws-line {
  width: 100%;
}

/* 窄屏时给右侧的提取按钮留出位置 */
.ws-row:not(.mine) .ws-msg {
  max-width: min(64%, 560px, calc(100% - 150px));
}

.ws-row:not(.mine) .ws-msg.wide {
  width: min(64%, 420px);
  min-width: min(340px, calc(100% - 150px));
  max-width: none;
}

.ws-extract {
  position: absolute;
  top: 50%;
  left: calc(100% + 8px);
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 10px;
  border: 1px solid #d6e4f7;
  border-radius: 999px;
  background: #fff;
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.05);
  color: #2563eb;
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  opacity: 0;
  pointer-events: none;
  transform: translate(-4px, -50%);
  transition: opacity 0.15s ease, transform 0.15s ease, background-color 0.15s ease;
}

/* 填补气泡与按钮之间的空隙，移过去时不丢失悬停 */
.ws-extract::before {
  content: '';
  position: absolute;
  inset: -6px 100% -6px -10px;
}

.ws-extract svg {
  width: 13px;
  height: 13px;
}

.ws-line:hover .ws-extract,
.ws-extract:focus-visible {
  opacity: 1;
  pointer-events: auto;
  transform: translate(0, -50%);
}

.ws-extract:hover {
  border-color: #93c5fd;
  background: #eff6ff;
}

@media (hover: none) {
  .ws-extract {
    opacity: 1;
    pointer-events: auto;
    transform: translate(0, -50%);
  }
}

.ws-extracted {
  padding: 0 4px;
  color: #3f9c78;
  font-size: 11.5px;
  line-height: 16px;
}

.ws-image {
  display: grid;
  place-items: center;
  width: 180px;
  height: 180px;
  overflow: hidden;
  border: 1px solid #e6edf7;
  border-radius: 14px;
  background: #eef2f7;
  color: #64748b;
  font-size: 12.5px;
}

.ws-image .el-image {
  width: 100%;
  height: 100%;
}

.ws-composer {
  display: flex;
  flex: none;
  flex-direction: column;
  padding-top: 4px;
  /* 与消息区同底色，让提示卡和输入卡浮在同一层画布上 */
  background: #f8fafc;
}

.ws-block {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 16px;
  padding: 10px 14px;
  border: 1px solid #fde68a;
  border-radius: 12px;
  background: #fffbeb;
  color: #92400e;
  font-size: 13px;
}

.ws-block svg {
  width: 16px;
  height: 16px;
  flex: none;
}

.ws-input-area {
  padding: 12px 16px 16px;
}

.ws-box {
  overflow: hidden;
  border: 1px solid #d9e4f2;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.ws-box:focus-within {
  border-color: #3b82f6;
  box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.14), 0 4px 16px rgba(15, 23, 42, 0.04);
}

.ws-box.disabled {
  border-color: #e8edf4;
  background: #fbfcfe;
  box-shadow: none;
}

.ws-box textarea {
  display: block;
  box-sizing: border-box;
  width: 100%;
  height: 68px;
  min-height: 68px;
  max-height: 120px;
  padding: 12px 16px 4px;
  overflow-y: auto;
  border: 0;
  outline: none;
  resize: none;
  background: transparent;
  color: #1e293b;
  caret-color: #2563eb;
  font-size: 14px;
  line-height: 1.6;
}

.ws-box textarea::placeholder {
  color: #64748b;
}

.ws-box textarea:disabled {
  height: 38px;
  min-height: 0;
  cursor: not-allowed;
}

.ws-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 0 10px 10px 16px;
}

.attach-btn {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 5px;
  height: 30px;
  margin-left: -8px;
  padding: 0 9px;
  border: 0;
  border-radius: 8px;
  background: none;
  color: #475569;
  font-size: 13px;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.attach-btn svg {
  width: 16px;
  height: 16px;
}

.attach-btn:hover:not(:disabled) {
  background: #eff6ff;
  color: #2563eb;
}

.attach-btn:focus-visible {
  outline: 2px solid #3b82f6;
}

.attach-btn:disabled {
  color: #a3b0c2;
  cursor: not-allowed;
}

.composer-toolbar .attach-btn {
  margin: 0 auto 0 0;
}

.ws-disclaimer {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  color: #94a3b8;
  font-size: 11.5px;
  line-height: 16px;
}

/* 宽度不足时在分号处换行 */
.ws-disclaimer span {
  display: inline-block;
}

.ws-count {
  flex: none;
  color: #64748b;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.ws-send {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 84px;
  height: 36px;
  padding: 0 16px;
  border: 0;
  border-radius: 10px;
  background: linear-gradient(135deg, #2563eb 0%, #3b82f6 100%);
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.22);
  color: #fff;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}

.ws-send svg {
  width: 15px;
  height: 15px;
}

.ws-send:hover:not(:disabled) {
  filter: brightness(1.05);
}

.ws-send:disabled {
  background: #e8eef6;
  box-shadow: none;
  color: #8a9bb3;
  cursor: not-allowed;
}

@media (min-height: 900px) {
  .ws-stream {
    padding: 20px 24px;
  }
  .ws-box textarea:not(:disabled) {
    min-height: 76px;
  }
}

@media (max-height: 840px) {
  .ws-stream {
    padding: 14px 20px 12px;
  }
  .ws-input-area {
    padding: 8px 16px 12px;
  }
  .ws-box textarea:not(:disabled) {
    height: 56px;
    min-height: 56px;
    padding: 9px 14px 3px;
  }
  .ws-toolbar {
    gap: 10px;
    padding: 0 8px 8px 14px;
  }
  .ws-disclaimer {
    font-size: 11px;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
  .ws-disclaimer span {
    display: inline;
  }
  .ws-box {
    container-type: inline-size;
  }
  .ws-send {
    min-width: 76px;
    height: 32px;
    padding: 0 14px;
    font-size: 13px;
  }
}

/* 中栏过窄、一行放不下时恢复换行，保证提示完整 */
@container (max-width: 640px) {
  @media (max-height: 840px) {
    .ws-disclaimer {
      white-space: normal;
    }
    .ws-disclaimer span {
      display: inline-block;
    }
  }
}
</style>
