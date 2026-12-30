/** 手机端用到的标签与随访表单常量（对齐 admin followup-labels） */

export const FOLLOWUP_TYPE_OPTIONS = [
  { label: '常规健康回访', value: 'ROUTINE' },
  { label: '方案执行随访', value: 'PLAN_ADHERENCE' },
  { label: '用药随访', value: 'MEDICATION' },
  { label: '指标/症状随访', value: 'SYMPTOM_METRIC' },
  { label: '首诊评估', value: 'ONBOARDING' },
  { label: '其他随访', value: 'OTHER' },
] as const

export const TASK_TYPE_OPTIONS = [
  { value: 'TEAM_ASSIGN', label: '分配健管组' },
  { value: 'PLAN_CREATE', label: '制定方案' },
  { value: 'PLAN_REVIEW', label: '方案复核' },
  { value: 'METRIC_ALERT', label: '指标异常' },
  { value: 'EXERCISE_ALERT', label: '运动不适' },
  { value: 'FOLLOW_UP', label: '定期随访' },
  { value: 'REPORT_REVIEW', label: '报告审阅' },
  { value: 'MED_VERIFY', label: '用药核对' },
  { value: 'ASSESSMENT_ESCALATION', label: '评估升级' },
] as const

export const EXERCISE_DISPOSITION_OPTIONS = [
  { label: '已电话联系', value: 'CONTACTED' },
  { label: '建议就医', value: 'ADVISED_VISIT' },
  { label: '已就医', value: 'VISITED' },
  { label: '误报', value: 'FALSE_ALARM' },
] as const

export const FOLLOWUP_CONTACT_TARGET_OPTIONS = [
  { label: '患者本人', value: 'PATIENT' },
  { label: '父母', value: 'PARENT' },
  { label: '配偶', value: 'SPOUSE' },
  { label: '子女', value: 'CHILD' },
  { label: '朋友', value: 'FRIEND' },
  { label: '其他亲友', value: 'OTHER_RELATIVE' },
] as const

export const FOLLOWUP_METHOD_OPTIONS = [
  { label: '电话', value: 'PHONE' },
  { label: '面对面', value: 'FACE_TO_FACE' },
  { label: '在线沟通', value: 'ONLINE' },
  { label: '微信', value: 'WECHAT' },
  { label: '短信', value: 'SMS' },
  { label: '门诊', value: 'CLINIC' },
  { label: '家庭', value: 'HOME' },
] as const

export const LIFESTYLE_LEVEL_OPTIONS = [
  { label: '好', value: 'GOOD' },
  { label: '一般', value: 'FAIR' },
  { label: '差', value: 'POOR' },
] as const

export const PLAN_SATISFACTION_OPTIONS = [
  { label: '满意', value: 'SATISFIED' },
  { label: '一般', value: 'NEUTRAL' },
  { label: '不满意', value: 'UNSATISFIED' },
] as const

export const NUDGE_CHANNEL_OPTIONS = [
  { label: '电话', value: 'PHONE' },
  { label: '企微', value: 'WECOM' },
  { label: '当面', value: 'IN_PERSON' },
  { label: '其他', value: 'OTHER' },
] as const

const TASK_STATUS: Record<string, string> = {
  OPEN: '待处理',
  DONE: '已完成',
  CANCELLED: '已取消',
  EXPIRED: '已过期',
}

const FOLLOWUP_STATUS: Record<string, string> = {
  OPEN: '未完成',
  DONE: '已完成',
  CANCELLED: '已取消',
}

export function formatTaskStatus(code?: string | null) {
  if (!code) return ''
  return TASK_STATUS[code] ?? code
}

export function formatFollowupStatus(code?: string | null) {
  if (!code) return ''
  return FOLLOWUP_STATUS[code] ?? code
}

const FOLLOWUP_TYPE_LABELS: Record<string, string> = {
  ...Object.fromEntries(FOLLOWUP_TYPE_OPTIONS.map((o) => [o.value, o.label])),
  PLAN_COMMUNICATION: '方案沟通',
}

export function formatFollowupType(code?: string | null) {
  if (!code) return ''
  return FOLLOWUP_TYPE_LABELS[code] ?? code
}

export function formatFollowupMethod(code?: string | null) {
  if (!code) return ''
  return FOLLOWUP_METHOD_OPTIONS.find((o) => o.value === code)?.label ?? code
}

export function formatFollowupContactTarget(code?: string | null) {
  if (!code) return ''
  return FOLLOWUP_CONTACT_TARGET_OPTIONS.find((o) => o.value === code)?.label ?? code
}

export function buildRoutineFollowupPayload(input: {
  contactTarget: string
  followupMethod: string
  guidance?: string
  adherenceNote: string
  lifestyleLevel: string
  planSatisfaction: string
  lifestyleNote?: string
  unsatisfiedReason?: string
  symptomNote?: string
  suggestPlanAdjust?: boolean
}) {
  const section: Record<string, unknown> = {
    adherenceNote: input.adherenceNote.trim(),
    lifestyleLevel: input.lifestyleLevel,
    planSatisfaction: input.planSatisfaction,
  }
  if (input.lifestyleNote?.trim()) section.lifestyleNote = input.lifestyleNote.trim()
  if (input.unsatisfiedReason?.trim()) section.unsatisfiedReason = input.unsatisfiedReason.trim()
  if (input.symptomNote?.trim()) section.symptomNote = input.symptomNote.trim()

  return {
    followupType: 'ROUTINE',
    contactTarget: input.contactTarget,
    followupMethod: input.followupMethod,
    guidance: input.guidance?.trim() || undefined,
    suggestPlanAdjust: !!input.suggestPlanAdjust,
    section,
  }
}

export function validateRoutineForm(input: {
  contactTarget: string
  followupMethod: string
  adherenceNote: string
  lifestyleLevel: string
  planSatisfaction: string
  unsatisfiedReason?: string
}): string | null {
  if (!input.contactTarget) return '请选择联系对象'
  if (!input.followupMethod) return '请选择随访方式'
  if (!input.adherenceNote.trim()) return '请填写近期打卡概况'
  if (!input.lifestyleLevel) return '请选择生活习惯执行情况'
  if (!input.planSatisfaction) return '请选择方案满意度'
  if (input.planSatisfaction === 'UNSATISFIED' && !input.unsatisfiedReason?.trim()) {
    return '不满意时请填写原因'
  }
  return null
}

/** 方案执行随访 / 打卡跟进：主要未完成原因 */
export const PLAN_BLOCKER_OPTIONS = [
  { label: '没时间', value: 'NO_TIME' },
  { label: '忘记', value: 'FORGOT' },
  { label: '难度大', value: 'TOO_HARD' },
  { label: '身体不适', value: 'DISCOMFORT' },
  { label: '缺动力', value: 'NO_MOTIVATION' },
  { label: '环境限制', value: 'ENV_LIMIT' },
  { label: '其他', value: 'OTHER' },
] as const

export interface PlanAdherenceSection {
  selfRatePct: string
  mainBlocker: string
  blockerNote: string
  planChange: string
}

export function emptyPlanAdherenceSection(): PlanAdherenceSection {
  return { selfRatePct: '', mainBlocker: '', blockerNote: '', planChange: '' }
}

export function hydratePlanAdherenceSection(raw: unknown): PlanAdherenceSection {
  const s = (raw && typeof raw === 'object' ? raw : {}) as Record<string, unknown>
  const text = (v: unknown) => (typeof v === 'string' ? v : '')
  return {
    selfRatePct: s.selfRatePct == null ? '' : String(s.selfRatePct),
    mainBlocker: text(s.mainBlocker),
    blockerNote: text(s.blockerNote),
    planChange: text(s.planChange),
  }
}

export function validatePlanAdherenceSection(s: PlanAdherenceSection): string | null {
  const raw = String(s.selfRatePct ?? '').trim()
  const rate = Number(raw)
  if (!raw || !Number.isInteger(rate) || rate < 0 || rate > 100) return '请填写 0-100 的自评执行率'
  if (!s.mainBlocker) return '请选择主要未完成原因'
  if (s.mainBlocker === 'OTHER' && !s.blockerNote.trim()) return '选择「其他」时请说明原因'
  if (!s.planChange.trim()) return '请填写拟调整项'
  return null
}

export function buildPlanAdherencePayload(input: {
  contactTarget: string
  followupMethod: string
  guidance?: string
  section: PlanAdherenceSection
}) {
  const s = input.section
  const section: Record<string, unknown> = {}
  const raw = String(s.selfRatePct ?? '').trim()
  if (raw) section.selfRatePct = Number(raw)
  if (s.mainBlocker) section.mainBlocker = s.mainBlocker
  if (s.blockerNote.trim()) section.blockerNote = s.blockerNote.trim()
  if (s.planChange.trim()) section.planChange = s.planChange.trim()
  return {
    followupType: 'PLAN_ADHERENCE',
    contactTarget: input.contactTarget,
    followupMethod: input.followupMethod,
    guidance: input.guidance?.trim() || undefined,
    section,
  }
}
