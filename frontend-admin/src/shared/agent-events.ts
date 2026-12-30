type StopHandle = () => void

const listeners = new Set<(peopleId: string) => void>()
const draftDiscardListeners = new Set<(peopleId: string) => void>()
const reportSettledListeners = new Set<(ev: AgentReportSettledEvent) => void>()

export type AgentReportSettleReason = 'published' | 'skipped' | 'voided'

export interface AgentReportSettledEvent {
  peopleId: string
  reason: AgentReportSettleReason
  reportId?: string
}

/** 兼容本地旧名 */
export type AgentReportDraftSettledEvent = AgentReportSettledEvent

export function emitAgentCarePlanUpdated(peopleId: string) {
  listeners.forEach((cb) => {
    try {
      cb(peopleId)
    } catch {
      // ignore listener errors
    }
  })
}

/**
 * 订阅 Agent 方案更新。
 * @param peopleId 固定 id，或返回当前 peopleId 的 getter（推荐）
 */
export function onAgentCarePlanUpdated(
  peopleId: string | (() => string),
  cb: () => void,
): StopHandle {
  const resolveId = typeof peopleId === 'function' ? peopleId : () => peopleId
  const listener = (updatedPeopleId: string) => {
    if (updatedPeopleId && updatedPeopleId === resolveId()) cb()
  }
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

/** 未发布方案草稿已丢弃（驾驶舱应收掉确认发布气泡） */
export function emitAgentCarePlanDraftDiscarded(peopleId: string) {
  draftDiscardListeners.forEach((cb) => {
    try {
      cb(peopleId)
    } catch {
      // ignore listener errors
    }
  })
}

export function onAgentCarePlanDraftDiscarded(
  peopleId: string | (() => string),
  cb: (peopleId: string) => void,
): StopHandle {
  const resolveId = typeof peopleId === 'function' ? peopleId : () => peopleId
  const listener = (updatedPeopleId: string) => {
    if (!updatedPeopleId) return
    const current = resolveId()
    if (current && updatedPeopleId !== current) return
    cb(updatedPeopleId)
  }
  draftDiscardListeners.add(listener)
  return () => {
    draftDiscardListeners.delete(listener)
  }
}

/** 管理报告草稿已发布/跳过/作废（会话应收掉确认发布，且勿误标「已发布」） */
export function emitAgentReportDraftSettled(ev: AgentReportSettledEvent) {
  if (!ev.peopleId) return
  reportSettledListeners.forEach((cb) => {
    try {
      cb(ev)
    } catch {
      // ignore listener errors
    }
  })
}

export function onAgentReportDraftSettled(
  peopleId: string | (() => string),
  cb: (ev: AgentReportSettledEvent) => void,
): StopHandle {
  const resolveId = typeof peopleId === 'function' ? peopleId : () => peopleId
  const listener = (ev: AgentReportSettledEvent) => {
    if (!ev.peopleId) return
    const current = resolveId()
    if (current && ev.peopleId !== current) return
    cb(ev)
  }
  reportSettledListeners.add(listener)
  return () => {
    reportSettledListeners.delete(listener)
  }
}
