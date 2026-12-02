/**
 * 健康助手接口封装：只包 /api/c/v1/me/assistant/**（技术方案 §12）。
 * 就诊人一律来自 JWT，请求里不传 patientId。
 * 后端字段尚在联调，这里对响应做容错归一，缺失字段按「空」处理，不编造数据。
 */
import { api, getToken } from '../../api/http'
import type { AssistantTopic } from './assistant-topics'

const BASE = '/api/c/v1/me/assistant'

/* ---------------- 类型 ---------------- */

export interface AssistantAdvice {
  id: string
  category?: string
  priority?: string
  origin?: string
  /** false = 通用建议（非个人数据） */
  personalized?: boolean
  title: string
  body?: string
  sourceLabel?: string
  insightId?: string | null
}

export type TrendDirection = 'UP' | 'DOWN' | 'FLAT' | 'UNKNOWN'

export interface AssistantTrendPoint {
  at: string
  value: number
}

export interface AssistantTrendCard {
  metric: string
  title: string
  unit?: string
  points: AssistantTrendPoint[]
  /** 数值；血压用 systolic / diastolic */
  latest: number | null
  systolic: number | null
  diastolic: number | null
  delta: number | null
  direction: TrendDirection
  pointCount: number
  sufficient: boolean
  stale: boolean
  refFlag: string | null
  linkPath: string
}

export type ServiceHandoff = 'CARE_CHAT' | 'JOIN' | 'NONE'

export interface AssistantServiceEntry {
  inCare: boolean
  mode?: 'CARE' | 'FREE'
  orgId?: string | null
  orgName?: string | null
  staffId?: string | null
  staffName?: string | null
  staffTitle?: string | null
  unreadCount: number
  handoff: ServiceHandoff
  ctaLabel?: string | null
}

export type BlockStatus = 'ready' | 'error'
export interface Block<T> {
  status: BlockStatus
  data: T
}

export interface AssistantHomeData {
  patient: { peopleId?: string; displayName?: string; inCare?: boolean } | null
  welcome: { title?: string; greeting?: string } | null
  advices: Block<AssistantAdvice[]>
  trends: Block<AssistantTrendCard[]>
  service: Block<AssistantServiceEntry | null>
  /** 后端若回传同意态则用，否则以本地为准 */
  consentAccepted: boolean
}

export interface AssistantAction {
  label: string
  path: string
}

export type AssistantMessageStatus = 'PENDING' | 'STREAMING' | 'COMPLETED' | 'FAILED' | 'BLOCKED'

export interface AssistantHistoryMessage {
  id: string
  role: 'USER' | 'ASSISTANT' | 'SYSTEM'
  status: AssistantMessageStatus
  content: string
  intent?: string
  errorCode?: string
  gmtCreated?: string
  clientMsgId?: string
  actions: AssistantAction[]
}

/** 对话页气泡所需字段（角色 USER / ASSISTANT，不是人工沟通的 STAFF / PATIENT） */
export interface AssistantBubbleMessage {
  key: string
  role: 'USER' | 'ASSISTANT'
  status: AssistantMessageStatus
  content: string
  /** 服务端意图：GOAL / STATUS / PLAN / CAPABILITY 等；用于分析卡软识别，不做医疗文本拆解 */
  intent?: string
  actions?: AssistantAction[]
  errorText?: string
  /** ReAct 工具进度（流式、尚无正文时展示） */
  progressHint?: string
  /** 失败后能否用同一 clientMsgId 重试 */
  retryable?: boolean
}

export interface AssistantSessionInfo {
  sessionId: string
  peopleId?: string
  title?: string
  status?: string
}

/* ---------------- 工具 ---------------- */

type Any = any // eslint-disable-line @typescript-eslint/no-explicit-any

function num(v: unknown): number | null {
  if (v == null || v === '') return null
  if (typeof v === 'object') {
    const o = v as Any
    return num(o.value ?? o.latest)
  }
  const n = typeof v === 'number' ? v : Number(v)
  return Number.isFinite(n) ? n : null
}

function str(v: unknown): string | undefined {
  return typeof v === 'string' && v.trim() ? v : undefined
}

/** 「请先添加或选择就诊人」类错误 */
export function isNoPatientError(e: unknown): boolean {
  return e instanceof Error && e.message.includes('就诊人')
}

/** 助手动作只允许跳已有页面（§10.4） */
const ACTION_PATH_ALLOW = [
  '/health',
  '/care-plan',
  '/medications',
  '/sleep',
  '/exercise',
  '/diet',
  '/followups',
  '/chat',
  '/join',
  '/record-hub',
]

export function isAllowedAssistantPath(path: string): boolean {
  if (!path.startsWith('/')) return false
  const clean = path.split('?')[0].split('#')[0]
  return ACTION_PATH_ALLOW.some((p) => clean === p || clean.startsWith(`${p}/`))
}

function normalizeActions(raw: unknown): AssistantAction[] {
  if (!Array.isArray(raw)) return []
  const out: AssistantAction[] = []
  for (const a of raw as Any[]) {
    const label = str(a?.label) ?? str(a?.title) ?? str(a?.text)
    const path = str(a?.path) ?? str(a?.route) ?? str(a?.to) ?? str(a?.link)
    if (label && path && isAllowedAssistantPath(path)) out.push({ label, path })
    if (out.length >= 3) break
  }
  return out
}

/* ---------------- 归一化 ---------------- */

function normalizeAdvice(a: Any, i: number): AssistantAdvice | null {
  const title = str(a?.title)
  if (!title) return null
  return {
    id: String(a.id ?? `advice-${i}`),
    category: str(a.category),
    priority: str(a.priority),
    origin: str(a.origin),
    personalized: a.personalized !== false,
    title,
    body: str(a.body),
    sourceLabel: str(a.sourceLabel),
    insightId: a.insightId ?? null,
  }
}

function normalizeTrend(t: Any): AssistantTrendCard | null {
  const metric = str(t?.metric)
  if (!metric) return null
  const points: AssistantTrendPoint[] = Array.isArray(t.points)
    ? (t.points as Any[])
        .map((p) => ({ at: String(p?.at ?? ''), value: num(p?.value) as number }))
        .filter((p) => p.at && Number.isFinite(p.value))
    : []
  const sufficient = t.sufficient === true
  const dirRaw = String(t.direction ?? 'UNKNOWN').toUpperCase()
  const direction: TrendDirection =
    sufficient && (dirRaw === 'UP' || dirRaw === 'DOWN' || dirRaw === 'FLAT') ? dirRaw : 'UNKNOWN'
  return {
    metric,
    title: str(t.title) ?? metric,
    unit: str(t.unit),
    points,
    latest: num(t.latest),
    systolic: num(t.systolic ?? t.latest?.systolic),
    diastolic: num(t.diastolic ?? t.latest?.diastolic),
    delta: sufficient ? num(t.delta) : null,
    direction,
    pointCount: Number(t.pointCount ?? points.length) || 0,
    sufficient,
    stale: t.stale === true,
    refFlag: str(t.refFlag) ?? null,
    linkPath: str(t.linkPath) ?? '/health',
  }
}

function normalizeService(s: Any): AssistantServiceEntry {
  const inCare = s?.inCare === true
  const handoffRaw = String(s?.handoff ?? '').toUpperCase()
  const handoff: ServiceHandoff =
    handoffRaw === 'CARE_CHAT' || handoffRaw === 'JOIN' || handoffRaw === 'NONE'
      ? handoffRaw
      : inCare
        ? 'CARE_CHAT'
        : 'JOIN'
  return {
    inCare,
    mode: s?.mode === 'CARE' || s?.mode === 'FREE' ? s.mode : undefined,
    orgId: s?.orgId ?? null,
    orgName: str(s?.orgName) ?? null,
    staffId: s?.staffId ?? null,
    staffName: str(s?.staffName) ?? null,
    staffTitle: str(s?.staffTitle) ?? null,
    unreadCount: Number(s?.unreadCount) || 0,
    handoff,
    ctaLabel: str(s?.ctaLabel) ?? null,
  }
}

function listBlock<T>(raw: Any, map: (x: Any, i: number) => T | null): Block<T[]> {
  if (raw == null) return { status: 'ready', data: [] }
  if (!Array.isArray(raw) && String(raw.status ?? '').toUpperCase() === 'ERROR') {
    return { status: 'error', data: [] }
  }
  const items: Any[] = Array.isArray(raw) ? raw : Array.isArray(raw.items) ? raw.items : []
  return { status: 'ready', data: items.map(map).filter((x): x is T => x != null) }
}

function serviceBlock(raw: Any): Block<AssistantServiceEntry | null> {
  if (raw == null) return { status: 'ready', data: null }
  if (String(raw.status ?? '').toUpperCase() === 'ERROR') return { status: 'error', data: null }
  return { status: 'ready', data: normalizeService(raw) }
}

function normalizeHome(raw: Any): AssistantHomeData {
  return {
    patient: raw?.patient ?? null,
    welcome: raw?.welcome ?? null,
    advices: listBlock(raw?.advices, normalizeAdvice),
    trends: listBlock(raw?.trends, normalizeTrend),
    service: serviceBlock(raw?.service),
    consentAccepted:
      raw?.consent?.consented === true ||
      raw?.consent?.accepted === true ||
      raw?.consentAccepted === true,
  }
}

/* ---------------- 读接口 ---------------- */

export async function getAssistantAdvices(): Promise<AssistantAdvice[]> {
  const res = await api<{ data: Any }>(`${BASE}/advices`)
  return listBlock(res.data, normalizeAdvice).data
}

export async function getAssistantTrends(windowDays: 7 | 30 = 7): Promise<AssistantTrendCard[]> {
  const res = await api<{ data: Any }>(`${BASE}/trends?windowDays=${windowDays}`)
  return listBlock(res.data, normalizeTrend).data
}

export async function getAssistantServiceEntry(): Promise<AssistantServiceEntry> {
  const res = await api<{ data: Any }>(`${BASE}/service-entry`)
  return normalizeService(res.data)
}

function settled<T>(r: PromiseSettledResult<T>, empty: T): Block<T> {
  return r.status === 'fulfilled' ? { status: 'ready', data: r.value } : { status: 'error', data: empty }
}

/**
 * 首页聚合。/home 整体失败时降级为三个独立接口，各块独立成败，首页不整页白屏。
 * 仅「无就诊人」继续抛出，由页面引导去添加。
 */
export async function loadAssistantHome(): Promise<AssistantHomeData> {
  try {
    const res = await api<{ data: Any }>(`${BASE}/home`)
    return normalizeHome(res.data)
  } catch (e) {
    if (isNoPatientError(e)) throw e
    const [adv, trends, svc] = await Promise.allSettled([
      getAssistantAdvices(),
      getAssistantTrends(7),
      getAssistantServiceEntry(),
    ])
    return {
      patient: null,
      welcome: null,
      advices: settled(adv, []),
      trends: settled(trends, []),
      service: settled(svc, null),
      consentAccepted: false,
    }
  }
}

/* ---------------- 同意 ---------------- */

/** 同意态上报（后端可能尚未提供，失败不影响本地同意） */
export async function postAssistantConsent(policyVersion: string): Promise<void> {
  await api(`${BASE}/consent`, { method: 'POST', body: JSON.stringify({ policyVersion }) })
}

/* ---------------- 会话与消息 ---------------- */

export async function createAssistantSession(title?: string): Promise<AssistantSessionInfo> {
  const res = await api<{ data: Any }>(`${BASE}/sessions`, {
    method: 'POST',
    body: JSON.stringify(title ? { title } : {}),
  })
  const d = res.data ?? {}
  const sessionId = str(d.sessionId) ?? str(d.id)
  if (!sessionId) throw new Error('未能创建会话')
  return { sessionId, peopleId: str(d.peopleId), title: str(d.title), status: str(d.status) }
}

export async function listAssistantSessions(limit = 20): Promise<AssistantSessionInfo[]> {
  const res = await api<{ data: Any }>(`${BASE}/sessions?limit=${limit}`)
  const items: Any[] = Array.isArray(res.data) ? res.data : Array.isArray(res.data?.items) ? res.data.items : []
  return items
    .map((s) => ({ sessionId: str(s?.sessionId) ?? str(s?.id) ?? '', title: str(s?.title) }))
    .filter((s) => s.sessionId)
}

function normalizeStatus(s: unknown): AssistantMessageStatus {
  const v = String(s ?? '').toUpperCase()
  return v === 'PENDING' || v === 'STREAMING' || v === 'FAILED' || v === 'BLOCKED' ? v : 'COMPLETED'
}

export async function getAssistantMessages(
  sessionId: string,
  opts: { before?: string; limit?: number } = {},
): Promise<AssistantHistoryMessage[]> {
  const q = new URLSearchParams()
  if (opts.before) q.set('before', opts.before)
  q.set('limit', String(opts.limit ?? 30))
  const res = await api<{ data: Any }>(
    `${BASE}/sessions/${encodeURIComponent(sessionId)}/messages?${q.toString()}`,
  )
  const items: Any[] = Array.isArray(res.data) ? res.data : Array.isArray(res.data?.items) ? res.data.items : []
  return items
    .filter((m) => m?.id != null && (m.role === 'USER' || m.role === 'ASSISTANT'))
    .map((m) => ({
      id: String(m.id),
      role: m.role as 'USER' | 'ASSISTANT',
      status: normalizeStatus(m.status),
      content: typeof m.content === 'string' ? m.content : '',
      intent: str(m.intent),
      errorCode: str(m.errorCode),
      gmtCreated: str(m.gmtCreated),
      clientMsgId: str(m.clientMsgId),
      actions: normalizeActions(m.actions),
    }))
}

/* ---------------- SSE（POST 流式，改自 care-chat-sse.ts） ---------------- */

export interface AssistantStreamBody {
  content: string
  clientMsgId: string
  topic?: AssistantTopic
}

/** 流式不可用时的同步发送（同一 Facade） */
async function sendAssistantMessageSync(
  sessionId: string,
  body: AssistantStreamBody,
  handlers: AssistantStreamHandlers,
  signal: AbortSignal,
): Promise<boolean> {
  const res = await api<{ data: Any }>(`${BASE}/sessions/${encodeURIComponent(sessionId)}/messages`, {
    method: 'POST',
    body: JSON.stringify(body),
    signal,
  } as Any)
  const m = res?.data?.assistantMessage
  if (!m) throw new Error('助手没有返回内容')
  handlers.onAck?.({
    userMessageId: str(res?.data?.userMessage?.id),
    assistantMessageId: str(m.id),
  })
  const content = typeof m.content === 'string' ? m.content : ''
  const status = str(m.status)
  if (status === 'FAILED' || !content.trim()) {
    handlers.onError?.({ code: str(m.errorCode) ?? 'FAILED', message: '这条回答没有生成成功' })
    return true
  }
  handlers.onDone?.({
    content,
    status,
    intent: str(m.intent),
    actions: normalizeActions(m.actions),
  })
  return true
}

function consumeSseText(raw: string, handlers: AssistantStreamHandlers): boolean {
  let terminal = false
  const dispatch = (b: SseBlock) => {
    const j = parseJson(b.data)
    switch (b.event) {
      case 'ack':
        handlers.onAck?.({
          userMessageId: str(j?.userMessageId),
          assistantMessageId: str(j?.assistantMessageId),
        })
        break
      case 'token': {
        const t = textOf(b.data)
        if (t) handlers.onToken?.(t)
        break
      }
      case 'replace':
        handlers.onReplace?.(textOf(b.data))
        break
      case 'progress': {
        const t = textOf(b.data) || str(j?.text) || str(j?.message)
        if (t) handlers.onProgress?.(t)
        break
      }
      case 'done':
        terminal = true
        handlers.onDone?.({
          content: str(j?.content) ?? str(j?.finalReply) ?? str(j?.text),
          status: str(j?.status),
          intent: str(j?.intent),
          actions: normalizeActions(j?.actions),
        })
        break
      case 'error':
        terminal = true
        handlers.onError?.({ code: str(j?.code), message: str(j?.message) })
        break
      default:
        break
    }
  }
  for (const block of raw.replace(/\r\n/g, '\n').split('\n\n')) {
    const parsed = parseSseBlock(block)
    if (parsed) dispatch(parsed)
  }
  return terminal
}

export interface AssistantDonePayload {
  content?: string
  status?: string
  intent?: string
  actions: AssistantAction[]
}

export interface AssistantStreamHandlers {
  onAck?: (d: { userMessageId?: string; assistantMessageId?: string }) => void
  onToken?: (text: string) => void
  onReplace?: (text: string) => void
  /** ReAct 工具进度（如「正在查看你的体征记录…」） */
  onProgress?: (text: string) => void
  onDone?: (d: AssistantDonePayload) => void
  onError?: (d: { code?: string; message?: string }) => void
}

/** 连接建立前就失败（HTTP 4xx/5xx、配额、会话不属于当前就诊人等） */
export class AssistantStreamHttpError extends Error {
  status: number
  constructor(message: string, status: number) {
    super(message)
    this.name = 'AssistantStreamHttpError'
    this.status = status
  }
}

function sseUrl(path: string): string {
  // 与 care-chat-sse 一致：开发环境直连后端，规避代理缓冲
  if (import.meta.env.DEV) return `http://127.0.0.1:8080${path}`
  return path
}

interface SseBlock {
  event: string
  data: string
}

function parseSseBlock(block: string): SseBlock | null {
  let event = ''
  const data: string[] = []
  for (const raw of block.split('\n')) {
    const line = raw.replace(/\r$/, '')
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) event = line.slice(6).trim()
    else if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''))
  }
  if (!event && !data.length) return null
  return { event, data: data.join('\n') }
}

function parseJson(s: string): Any {
  try {
    return JSON.parse(s)
  } catch {
    return null
  }
}

/** token / replace 的数据可能是 JSON（delta/text/content）或纯文本 */
function textOf(data: string): string {
  const j = parseJson(data)
  if (j == null) return data
  if (typeof j === 'string') return j
  return String(j.delta ?? j.text ?? j.content ?? '')
}

/**
 * 发送一条消息并消费 SSE。
 * @returns 是否收到终止事件（done / error）；false 表示断流，调用方应当按 FAILED 处理。
 * 被 signal 中止时抛出 AbortError。
 */
export async function streamAssistantMessage(
  sessionId: string,
  body: AssistantStreamBody,
  handlers: AssistantStreamHandlers,
  signal: AbortSignal,
): Promise<boolean> {
  const headers = new Headers({
    Accept: 'text/event-stream',
    'Content-Type': 'application/json',
    'Cache-Control': 'no-cache',
  })
  const token = getToken()
  if (token) headers.set('Authorization', `Bearer ${token}`)

  const res = await fetch(sseUrl(`${BASE}/sessions/${encodeURIComponent(sessionId)}/messages/stream`), {
    method: 'POST',
    headers,
    body: JSON.stringify(body),
    signal,
  })

  const ctype = (res.headers.get('content-type') || '').toLowerCase()
  // 部分环境下 SSE 会丢 Content-Type；明确 JSON 才走非流式分支，其余按 SSE 流式读
  const clearlyJson = ctype.includes('application/json')
  if (!res.ok || !res.body || clearlyJson) {
    // 非 SSE：业务 JSON / 错误体。先读文本再判断。
    const raw = await res.text().catch(() => '')
    const j = parseJson(raw) ?? {}
    if (res.ok && j?.data?.assistantMessage) {
      const m = j.data.assistantMessage
      handlers.onDone?.({
        content: typeof m.content === 'string' ? m.content : undefined,
        status: str(m.status),
        intent: str(m.intent),
        actions: normalizeActions(m.actions),
      })
      return true
    }
    // Content-Type 标成 JSON 但正文其实是 SSE
    if (res.ok && /(?:^|\n)(event:|data:|:)/.test(raw)) {
      return consumeSseText(raw, handlers)
    }
    // 同步降级：流式不可用时走普通 messages 接口
    if (res.ok || res.status >= 500) {
      try {
        return await sendAssistantMessageSync(sessionId, body, handlers, signal)
      } catch {
        // 继续抛出原始错误
      }
    }
    const bizMsg = str(j?.message)
    throw new AssistantStreamHttpError(
      bizMsg && bizMsg !== 'ok'
        ? bizMsg
        : `请求失败（${res.status}${ctype ? ` · ${ctype}` : ''}）`,
      res.ok ? 502 : res.status,
    )
  }

  const reader = res.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let terminal = false as boolean

  const dispatch = (b: SseBlock) => {
    const j = parseJson(b.data)
    switch (b.event) {
      case 'ack':
        handlers.onAck?.({
          userMessageId: str(j?.userMessageId) ?? (j?.userMessage?.id != null ? String(j.userMessage.id) : undefined),
          assistantMessageId:
            str(j?.assistantMessageId) ?? (j?.assistantMessage?.id != null ? String(j.assistantMessage.id) : undefined),
        })
        break
      case 'token': {
        const t = textOf(b.data)
        if (t) handlers.onToken?.(t)
        break
      }
      case 'replace':
        handlers.onReplace?.(textOf(b.data))
        break
      case 'progress': {
        const t = textOf(b.data) || str(j?.text) || str(j?.message)
        if (t) handlers.onProgress?.(t)
        break
      }
      case 'done':
        terminal = true
        handlers.onDone?.({
          content: str(j?.content) ?? str(j?.finalReply) ?? str(j?.text),
          status: str(j?.status),
          intent: str(j?.intent),
          actions: normalizeActions(j?.actions),
        })
        break
      case 'error':
        terminal = true
        handlers.onError?.({ code: str(j?.code), message: str(j?.message) })
        break
      default:
        break
    }
  }

  try {
    while (!terminal) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n')
      let boundary = buffer.indexOf('\n\n')
      while (boundary >= 0 && !terminal) {
        const block = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + 2)
        const parsed = parseSseBlock(block)
        if (parsed) dispatch(parsed)
        boundary = buffer.indexOf('\n\n')
      }
    }
    // 末尾可能缺最后一个空行
    if (!terminal && buffer.trim()) {
      const parsed = parseSseBlock(buffer)
      if (parsed) dispatch(parsed)
    }
  } finally {
    if (terminal) void reader.cancel().catch(() => undefined)
  }
  return terminal
}
