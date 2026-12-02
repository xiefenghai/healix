import { getToken, redirectToLogin } from './http'

export interface StreamEnvelope {
  type: string
  data: Record<string, unknown>
}

export interface StreamToolEvent {
  name: string
  status: string
  detail: string
}

export interface StreamSkillEvent {
  name: string
  detail: string
}

export interface StreamThinkingEvent {
  status: 'start' | 'delta' | 'done' | string
  text?: string
  elapsedMs?: number
}

export interface StreamDoneMeta {
  elapsedMs?: number
}

export interface StreamHandlers {
  onProgress?: (message: string, index: number) => void
  onTool?: (event: StreamToolEvent) => void
  onSkill?: (event: StreamSkillEvent) => void
  onThinking?: (event: StreamThinkingEvent) => void
  onToken?: (text: string) => void
  onResult?: (payload: unknown) => void
  onError?: (message: string) => void
  onDone?: (meta?: StreamDoneMeta) => void
  /** 切换患者/清除焦点时传入，用于中断未完成的 SSE */
  signal?: AbortSignal
}

export function isAbortError(e: unknown): boolean {
  if (!e || typeof e !== 'object') return false
  const name = (e as { name?: string }).name
  return name === 'AbortError'
}

/**
 * 开发环境直连后端流式接口（按当前页面 hostname，支持局域网 IP）。
 * 不走 Vite 代理，避免 http-proxy 缓冲 SSE 导致「只有提问没有回答」。
 */
function sseUrl(path: string): string {
  if (import.meta.env.DEV) {
    const host =
      typeof window !== 'undefined' && window.location.hostname
        ? window.location.hostname
        : '127.0.0.1'
    return `http://${host}:8080${path}`
  }
  return path
}

export interface PostSseOutcome {
  /** 是否收到 result / error / done 之一（正常业务收尾） */
  terminal: boolean
  gotResult: boolean
  gotError: boolean
  gotDone: boolean
}

export async function postSse(
  path: string,
  body: unknown,
  handlers: StreamHandlers,
): Promise<PostSseOutcome> {
  const headers = new Headers({
    'Content-Type': 'application/json',
    Accept: 'text/event-stream',
    'Cache-Control': 'no-cache',
  })
  const token = getToken()
  if (token) {
    headers.set('Authorization', `Bearer ${token}`)
  }

  const signal = handlers.signal
  if (signal?.aborted) {
    throw new DOMException('Aborted', 'AbortError')
  }

  const res = await fetch(sseUrl(path), {
    method: 'POST',
    headers,
    body: JSON.stringify(body),
    signal,
  })
  if (!res.ok) {
    const err = await res.json().catch(() => ({}))
    const msg = String((err as { message?: string }).message || `HTTP ${res.status}`)
    if (
      res.status === 401
      || /jwt expired|token expired|unauthorized|登录已过期/i.test(msg)
    ) {
      redirectToLogin()
      throw new Error('登录已过期，请重新登录')
    }
    throw new Error(msg)
  }
  if (!res.body) {
    throw new Error('无流式响应')
  }

  const reader = res.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let progressIndex = 0
  let gotResult = false
  let gotError = false
  let gotDone = false

  const tracked: StreamHandlers = {
    ...handlers,
    onResult: (payload) => {
      gotResult = true
      handlers.onResult?.(payload)
    },
    onError: (message) => {
      gotError = true
      handlers.onError?.(message)
    },
    onDone: (meta) => {
      gotDone = true
      handlers.onDone?.(meta)
    },
  }

  const handleEvent = (event: StreamEnvelope) => {
    dispatch(event, tracked, () => {
      progressIndex += 1
      return progressIndex
    })
  }

  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })

      let boundary = buffer.indexOf('\n\n')
      while (boundary >= 0) {
        const block = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + 2)
        const event = parseSseBlock(block)
        if (event) handleEvent(event)
        boundary = buffer.indexOf('\n\n')
      }
    }

    if (buffer.trim()) {
      const event = parseSseBlock(buffer)
      if (event) handleEvent(event)
    }
  } catch (e) {
    if (isAbortError(e) || signal?.aborted) {
      try {
        await reader.cancel()
      } catch {
        /* ignore */
      }
      throw e instanceof DOMException ? e : new DOMException('Aborted', 'AbortError')
    }
    throw e
  }

  return {
    terminal: gotResult || gotError || gotDone,
    gotResult,
    gotError,
    gotDone,
  }
}

function parseSseBlock(block: string): StreamEnvelope | null {
  const lines = block.split('\n')
  let dataLine = ''
  for (const line of lines) {
    const trimmed = line.trim()
    if (trimmed.startsWith('data:')) {
      dataLine += trimmed.slice(5).trim()
    }
  }
  if (!dataLine) return null
  try {
    return JSON.parse(dataLine) as StreamEnvelope
  } catch {
    return null
  }
}

function asNumber(v: unknown): number | undefined {
  if (typeof v === 'number' && Number.isFinite(v)) return v
  if (typeof v === 'string' && v.trim() && Number.isFinite(Number(v))) return Number(v)
  return undefined
}

function dispatch(
  event: StreamEnvelope,
  handlers: StreamHandlers,
  nextProgressIndex: () => number,
) {
  const data = event.data || {}
  switch (event.type) {
    case 'progress':
      handlers.onProgress?.(String(data.message || ''), nextProgressIndex())
      break
    case 'tool':
      handlers.onTool?.({
        name: String(data.name || ''),
        status: String(data.status || ''),
        detail: String(data.detail || ''),
      })
      break
    case 'skill':
      handlers.onSkill?.({
        name: String(data.name || ''),
        detail: String(data.detail || ''),
      })
      break
    case 'thinking':
      handlers.onThinking?.({
        status: String(data.status || 'delta'),
        text: data.text != null ? String(data.text) : undefined,
        elapsedMs: asNumber(data.elapsedMs),
      })
      break
    case 'token':
      handlers.onToken?.(String(data.text || ''))
      break
    case 'result':
      handlers.onResult?.(data.payload ?? data)
      break
    case 'error':
      handlers.onError?.(String(data.message || '未知错误'))
      break
    case 'done':
      handlers.onDone?.({ elapsedMs: asNumber(data.elapsedMs) })
      break
    default:
      break
  }
}
