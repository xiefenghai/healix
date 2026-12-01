/** 已入组时，是否在助手气泡下展示「联系健管师」（只做 UI 提示，不做诊断推断） */

const CARE_MENTION = /健管师|健康管理师|转人工|联系.*健管/
/** 文案中已出现的异常表述（模型据事实表写出），非前端自行判定临床意义 */
const ABNORMAL_HINT =
  /偏高|偏低|高于参考|低于参考|明显异常|需要关注|风险提醒|血压偏高|血糖偏高/

export function shouldOfferCareContact(content: string, intent?: string): boolean {
  if ((intent || '').toUpperCase() === 'BLOCKED') return true
  const t = content || ''
  return CARE_MENTION.test(t) || ABNORMAL_HINT.test(t)
}

export function buildCareChatPrefill(content: string): string {
  const plain = (content || '')
    .replace(/\*\*/g, '')
    .replace(/^[-*•]\s+/gm, '')
    .replace(/\n{2,}/g, '\n')
    .trim()
  const clip = plain.length > 160 ? `${plain.slice(0, 160)}…` : plain
  return clip ? `【来自健康助手】\n${clip}` : '【来自健康助手】想和你同步一下我的健康情况'
}

export const CARE_CHAT_PREFILL_KEY = 'healix_care_chat_prefill'
