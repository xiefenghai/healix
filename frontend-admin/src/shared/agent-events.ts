type StopHandle = () => void

const listeners = new Set<(peopleId: string) => void>()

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

const discardedListeners = new Set<(peopleId: string) => void>()

export function emitAgentCarePlanDraftDiscarded(peopleId: string) {
  discardedListeners.forEach((cb) => {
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
  const listener = (discardedPeopleId: string) => {
    if (discardedPeopleId && discardedPeopleId === resolveId()) cb(discardedPeopleId)
  }
  discardedListeners.add(listener)
  return () => {
    discardedListeners.delete(listener)
  }
}

export type AgentReportSettleReason = 'published' | 'skipped' | 'voided'

export interface AgentReportSettledEvent {
  peopleId: string
  reason: AgentReportSettleReason
  reportId?: string
}

const reportSettledListeners = new Set<(ev: AgentReportSettledEvent) => void>()

export function emitAgentReportDraftSettled(ev: AgentReportSettledEvent) {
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
    if (ev.peopleId && ev.peopleId === resolveId()) cb(ev)
  }
  reportSettledListeners.add(listener)
  return () => {
    reportSettledListeners.delete(listener)
  }
}
