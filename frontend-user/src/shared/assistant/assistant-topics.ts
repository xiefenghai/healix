/** 快捷提问：预设句作为「用户消息」发送（技术方案 §4.3；文案对齐设计稿） */
export type AssistantTopic =
  | 'CAPABILITY'
  | 'STATUS'
  | 'GOAL'
  | 'EXERCISE'
  | 'DIET'
  | 'SLEEP'
  | 'OTHER'

export interface AssistantTopicDef {
  key: AssistantTopic
  label: string
  /** 卡片主标题（问句） */
  question: string
  /** 卡片副标题；GOAL 未入组时用 freeHint */
  hint: string
  /** 未入组时 GOAL 的主标题（严禁编造入组方案） */
  freeQuestion?: string
  freeHint?: string
  preset: string
  freePreset?: string
  /** 设计稿色调 */
  tone: 'green' | 'mint' | 'blue' | 'orange' | 'violet'
}

export const ASSISTANT_TOPICS: readonly AssistantTopicDef[] = [
  {
    key: 'CAPABILITY',
    label: '能看什么',
    question: '你能帮我看什么',
    hint: '了解助手能力边界',
    preset: '你能帮我看什么记录？',
    tone: 'mint',
  },
  {
    key: 'STATUS',
    label: '健康状况',
    question: '健康状况如何',
    hint: '查看健康数据分析',
    preset: '我最近的健康状况怎么样？',
    tone: 'green',
  },
  {
    key: 'GOAL',
    label: '健康目标',
    question: '健康目标',
    hint: '了解方案目标详情',
    freeQuestion: '设定健康目标',
    freeHint: '开启科学管理第一步',
    preset: '我的健康目标距离完成还有多远？',
    freePreset: '我还没有入组，该如何科学设定健康目标？',
    tone: 'mint',
  },
  {
    key: 'EXERCISE',
    label: '运动',
    question: '如何科学运动',
    hint: '获取运动建议',
    preset: '今天适合做什么运动？',
    tone: 'blue',
  },
  {
    key: 'DIET',
    label: '饮食',
    question: '饮食要注意什么',
    hint: '定制饮食建议',
    preset: '晚餐应该怎么吃？',
    tone: 'orange',
  },
  {
    key: 'SLEEP',
    label: '睡眠',
    question: '睡眠质量如何',
    hint: '分析睡眠情况',
    preset: '最近睡眠不太好，有什么建议？',
    tone: 'violet',
  },
  {
    key: 'OTHER',
    label: '其他',
    question: '其他健康问题',
    hint: '向我提问吧',
    preset: '',
    tone: 'blue',
  },
]

export function isAssistantTopic(v: unknown): v is AssistantTopic {
  return typeof v === 'string' && ASSISTANT_TOPICS.some((t) => t.key === v)
}

export function topicCopy(topic: AssistantTopicDef, inCare: boolean | null) {
  const free = inCare === false
  return {
    question: free && topic.freeQuestion ? topic.freeQuestion : topic.question,
    hint: free && topic.freeHint ? topic.freeHint : topic.hint,
  }
}

export function presetForTopic(topic: AssistantTopic, inCare: boolean | null = null): string {
  const def = ASSISTANT_TOPICS.find((t) => t.key === topic)
  if (!def) return ''
  if (inCare === false && def.freePreset) return def.freePreset
  return def.preset
}
