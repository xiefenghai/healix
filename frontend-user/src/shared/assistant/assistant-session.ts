/**
 * 助手会话的内存态：当前 sessionId 与「首页 → 对话页」的待发送句。
 * 只放内存，不落 localStorage；切换就诊人时必须清空（技术方案 §6.2）。
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { currentPatientIdFromToken } from '../patient-context'
import { patientStore } from '../patient-store'
import type { AssistantTopic } from './assistant-topics'

interface SessionBinding {
  sessionId: string
  peopleId: string
}

export interface PendingSend {
  content: string
  topic?: AssistantTopic
  peopleId: string
}

let binding: SessionBinding | null = null
let pending: PendingSend | null = null

/** 取当前会话；绑定的就诊人与 Token 不一致时视为失效并清空 */
export function getAssistantSession(): SessionBinding | null {
  if (!binding) return null
  if (binding.peopleId !== currentPatientIdFromToken()) {
    binding = null
    return null
  }
  return binding
}

export function setAssistantSession(sessionId: string, peopleId: string) {
  binding = { sessionId, peopleId }
}

export function clearAssistantSession() {
  binding = null
}

/** 首页输入框 / 建议追问：先放内存，对话页挂载后取走并发送 */
export function setPendingSend(item: Omit<PendingSend, 'peopleId'>): boolean {
  const peopleId = currentPatientIdFromToken()
  if (!peopleId) return false
  pending = { ...item, peopleId }
  return true
}

/** 取走一次；就诊人不一致则丢弃 */
export function takePendingSend(): PendingSend | null {
  const p = pending
  pending = null
  if (!p || p.peopleId !== currentPatientIdFromToken()) return null
  return p
}

export function clearPendingSend() {
  pending = null
}

/** 生成幂等键；失败重试必须沿用同一个 */
export function newClientMsgId(): string {
  const c = globalThis.crypto as Crypto | undefined
  if (c?.randomUUID) return c.randomUUID()
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

/**
 * 监听 Token 里的 patientId。变化时先清掉会话与待发送内存，再回调页面做
 * 「中止 SSE、丢弃上一人的内容、重新拉取」。
 * Token 不是响应式的，因此用 storage / 回到前台 / 轻量轮询 / patientStore 兜底。
 */
export function useAssistantPatientWatch(onChange: (next: string | null, prev: string | null) => void) {
  const currentPatientId = ref<string | null>(currentPatientIdFromToken())
  let timer: ReturnType<typeof setInterval> | null = null

  function sync() {
    const next = currentPatientIdFromToken()
    if (next === currentPatientId.value) return
    const prev = currentPatientId.value
    currentPatientId.value = next
    clearAssistantSession()
    clearPendingSend()
    onChange(next, prev)
  }

  const onVisible = () => {
    if (document.visibilityState === 'visible') sync()
  }

  onMounted(() => {
    window.addEventListener('storage', sync)
    window.addEventListener('focus', sync)
    window.addEventListener('pageshow', sync)
    document.addEventListener('visibilitychange', onVisible)
    timer = setInterval(sync, 2000)
  })
  onBeforeUnmount(() => {
    window.removeEventListener('storage', sync)
    window.removeEventListener('focus', sync)
    window.removeEventListener('pageshow', sync)
    document.removeEventListener('visibilitychange', onVisible)
    if (timer) clearInterval(timer)
    timer = null
  })
  watch(() => patientStore.state.peopleId, sync)

  return { currentPatientId, sync }
}
