/**
 * 首次进入健康助手的同意弹窗（技术方案 §0.3）。
 * 同意后才允许调用会触发模型的接口；同意态按「账号 + 就诊人 + 政策版本」存本地，并必须先上报后端成功。
 */
import { showConfirmDialog, showToast } from 'vant'
import { getToken } from '../../api/http'
import { currentPatientIdFromToken } from '../patient-context'
import { postAssistantConsent } from './assistant-api'

/**
 * 必须与后端 AssistantConstants.POLICY_VERSION 一致。
 * 旧值 `assistant-v1` 会导致 POST /consent 被拒，本地却已标同意，发消息再被 403。
 */
export const ASSISTANT_POLICY_VERSION = '2026-11-29'

function accountSub(): string {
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
  return sub
}

function consentKey(): string {
  const peopleId = currentPatientIdFromToken() || 'none'
  return `healix_assistant_consent:${accountSub()}:${peopleId}:${ASSISTANT_POLICY_VERSION}`
}

export function hasAssistantConsent(): boolean {
  try {
    return localStorage.getItem(consentKey()) === '1'
  } catch {
    return false
  }
}

/** 后端已记录同意（home 回传）时同步到本地，避免重复弹窗 */
export function markAssistantConsented() {
  try {
    localStorage.setItem(consentKey(), '1')
  } catch {
    /* ignore */
  }
}

/** 本地闸门与后端不一致时清掉，下次发送会再弹确认 */
export function clearAssistantConsent() {
  try {
    localStorage.removeItem(consentKey())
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
    .then(async () => {
      try {
        // 必须先写后端成功再标本地；否则会出现「本地已同意、发消息仍 403」
        await postAssistantConsent(ASSISTANT_POLICY_VERSION)
        markAssistantConsented()
        return true
      } catch (e) {
        showToast(e instanceof Error ? e.message : '确认失败，请重试')
        return false
      }
    })
    .catch(() => false)
    .finally(() => {
      inflight = null
    })
  return inflight
}
