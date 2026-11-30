/**
 * 首次进入健康助手的同意弹窗（技术方案 §0.3）。
 * 同意后才允许调用会触发模型的接口；同意态按账号 + 政策版本存本地，并尽力上报后端。
 */
import { showConfirmDialog } from 'vant'
import { getToken } from '../../api/http'
import { postAssistantConsent } from './assistant-api'

/** 政策文案变更时递增，会再次弹窗并写入审计 */
export const ASSISTANT_POLICY_VERSION = 'assistant-v1'

function accountKey(): string {
  const token = getToken()
  let sub = 'anon'
  try {
    const part = token?.split('.')[1]
    if (part) {
      const payload = JSON.parse(atob(part.replace(/-/g, '+').replace(/_/g, '/'))) as { sub?: string }
      if (payload.sub) sub = payload.sub
    }
  } catch {
    /* ignore */
  }
  return `healix_assistant_consent:${sub}:${ASSISTANT_POLICY_VERSION}`
}

export function hasAssistantConsent(): boolean {
  try {
    return localStorage.getItem(accountKey()) === '1'
  } catch {
    return false
  }
}

/** 后端已记录同意（home 回传）时同步到本地，避免重复弹窗 */
export function markAssistantConsented() {
  try {
    localStorage.setItem(accountKey(), '1')
  } catch {
    /* ignore */
  }
}

let inflight: Promise<boolean> | null = null

/** 已同意直接返回 true；否则弹窗。并发调用共用同一个弹窗。 */
export function ensureAssistantConsent(): Promise<boolean> {
  if (hasAssistantConsent()) return Promise.resolve(true)
  if (inflight) return inflight
  inflight = showConfirmDialog({
    title: '使用健康助手',
    message:
      '健康助手会读取当前家庭成员已记录的指标、已发布的健康管理方案等信息来回答你的问题。\n' +
      '回答仅供参考，不提供诊断，也不能替代医生或健管师；涉及用药调整请咨询专业人员。\n' +
      '同意后，你的提问和相关记录才会交给 AI 处理。',
    messageAlign: 'left',
    confirmButtonText: '同意并继续',
    cancelButtonText: '暂不使用',
    confirmButtonColor: '#10b981',
    closeOnClickOverlay: false,
  })
    .then(() => {
      markAssistantConsented()
      void postAssistantConsent(ASSISTANT_POLICY_VERSION).catch(() => undefined)
      return true
    })
    .catch(() => false)
    .finally(() => {
      inflight = null
    })
  return inflight
}
