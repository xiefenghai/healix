/** 首次进入引导工作台的类型与配置；示例患者仅在本地演示。 */

export type WbIconName =
  | 'refresh'
  | 'search'
  | 'plus'
  | 'users'
  | 'arrow'
  | 'history'
  | 'edit'
  | 'file'
  | 'chart'
  | 'bell'
  | 'target'
  | 'clip'
  | 'mic'
  | 'send'
  | 'close'
  | 'check'
  | 'star'
  | 'info'

export interface WbPatient {
  id: string
  name: string
  gender: string
  age: number | null
  tags: string[]
  summary: string
  teamId: string | null
}

export interface WbTeam {
  id: string
  name: string
}

/** 与后端 CockpitPriorityCardDto 对齐的名单卡片 */
export interface WbRosterCard {
  peopleId: string
  displayName: string
  gender?: string | null
  age?: number | null
  diseaseLabels?: string[]
  topReason?: string
  careTeamId?: string | null
  careTeamName?: string | null
}

export interface WbRosterGroup {
  careTeamId: string
  careTeamName: string
  cards: WbRosterCard[]
}

export type WorkflowStage = 'plan' | 'followup' | 'done'

export interface WbWorkflow {
  patientName: string
  profile: string
  sample: boolean
  stage: WorkflowStage
  assessment: { label: string; value: string; warn?: boolean }[]
  plan: { label: string; value: string }[]
  followups: { when: string; what: string }[]
}

export type WbAction =
  | { kind: 'create-team'; label: string }
  | { kind: 'exit-sample'; label: string }

export interface WbMessage {
  id: number
  role: 'user' | 'assistant'
  text: string
  workflow?: WbWorkflow
  actions?: WbAction[]
}

export interface WbSession {
  id: string
  title: string
  preview: string
  at: string
  count: number
  status: string
  active: boolean
}

/** 驾驶舱提供的真实数据与会话能力 */
export interface WbBridge {
  teams: WbRosterGroup[]
  pool: WbRosterCard[]
  poolCount: number
  loading: boolean
  hasTeam: boolean
  chatOpen: boolean
  sending: boolean
  historyBusy: boolean
  historyLoading: boolean
  history: WbSession[]
  archived: boolean
  recording: boolean
  recognizing: boolean
  recordSeconds: number
  placeholder: string
}

export function toWbPatient(card: WbRosterCard, teamId?: string | null): WbPatient {
  const g = (card.gender || '').toUpperCase()
  return {
    id: card.peopleId,
    name: card.displayName || '未命名患者',
    gender: g === 'MALE' || g === '男' ? '男' : g === 'FEMALE' || g === '女' ? '女' : '',
    age: card.age ?? null,
    tags: (card.diseaseLabels || []).filter(Boolean),
    summary: teamId && card.topReason === '待分配健管组' ? '' : card.topReason || '',
    teamId: teamId ?? card.careTeamId ?? null,
  }
}

export function patientMeta(p: WbPatient) {
  return [p.gender, p.age != null ? `${p.age}岁` : ''].filter(Boolean).join(' · ')
}

export const teamNamePresets = ['高血压', '减重', '糖尿病']

const CN_ORDINALS = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十']

/** 生成「健管师的高血压管理一组」，机构内重名时依次顺延为二组、三组 */
export function buildTeamName(owner: string, kind: string, taken: (name: string) => boolean) {
  const prefix = owner ? `${owner}的` : ''
  for (let i = 0; i < 99; i++) {
    const candidate = `${prefix}${kind}管理${CN_ORDINALS[i] ?? i + 1}组`
    if (!taken(candidate)) return candidate
  }
  return `${prefix}${kind}管理组`
}

export const POOL_PROMPT = '认领公共池待认领患者'
export const ARCHIVE_PROMPT = '直接粘贴健康资料为新患者建档'

export const quickPrompts: { icon: WbIconName; text: string }[] = [
  { icon: 'plus', text: POOL_PROMPT },
  { icon: 'plus', text: ARCHIVE_PROMPT },
]

export function createSampleWorkflow(): WbWorkflow {
  return {
    patientName: '张女士',
    profile: '张女士，45岁，高血压病史，运动较少',
    sample: true,
    stage: 'plan',
    assessment: [
      { label: '血压', value: '148/94 mmHg，高于管理目标', warn: true },
      { label: '运动', value: '每周不足 1 次，久坐时间较长', warn: true },
      { label: '饮食', value: '口味偏咸，外卖频率较高' },
    ],
    plan: [
      { label: '饮食', value: '每日食盐控制在 5g 以内，增加蔬菜和全谷物' },
      { label: '运动', value: '从每周 3 次、每次 20 分钟快走开始，逐步加量' },
      { label: '监测', value: '早晚各记录一次血压，每周汇总趋势' },
    ],
    followups: [
      { when: '第 3 天', what: '确认血压记录是否开始执行' },
      { when: '第 7 天', what: '回顾饮食与运动打卡情况' },
      { when: '第 14 天', what: '复盘血压趋势并调整方案' },
    ],
  }
}
