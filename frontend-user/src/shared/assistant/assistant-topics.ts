/** 快捷提问：预设句作为「用户消息」发送（技术方案 §4.3；文案对齐设计稿） */
export type AssistantTopic = 'STATUS' | 'GOAL' | 'EXERCISE' | 'DIET' | 'SLEEP' | 'OTHER'

export interface AssistantTopicDef {
  key: AssistantTopic
  label: string
  /** 卡片上展示的完整问句 */
  question: string
  preset: string
  /** 设计稿色调：绿 / 蓝 / 橙 / 青 / 紫 / 灰 */
  tone: 'green' | 'blue' | 'orange' | 'teal' | 'violet' | 'gray'
}

export const ASSISTANT_TOPICS: readonly AssistantTopicDef[] = [
  {
    key: 'STATUS',
    label: '健康状况',
    question: '我的健康状况如何？',
    preset: '我最近的健康状况怎么样？',
    tone: 'green',
  },
  {
    key: 'GOAL',
    label: '健康目标',
    question: '我的健康目标有哪些？',
    preset: '我的健康目标距离完成还有多远？',
    tone: 'blue',
  },
  {
    key: 'EXERCISE',
    label: '运动',
    question: '如何科学运动？',
    preset: '今天适合做什么运动？',
    tone: 'orange',
  },
  {
    key: 'DIET',
    label: '饮食',
    question: '饮食上要注意什么？',
    preset: '晚餐应该怎么吃？',
    tone: 'teal',
  },
  {
    key: 'SLEEP',
    label: '睡眠',
    question: '睡眠质量怎么样？',
    preset: '最近睡眠不太好，有什么建议？',
    tone: 'violet',
  },
  {
    key: 'OTHER',
    label: '其他',
    question: '其他健康问题',
    preset: '',
    tone: 'gray',
  },
]

export function isAssistantTopic(v: unknown): v is AssistantTopic {
  return typeof v === 'string' && ASSISTANT_TOPICS.some((t) => t.key === v)
}

export function presetForTopic(topic: AssistantTopic): string {
  return ASSISTANT_TOPICS.find((t) => t.key === topic)?.preset ?? ''
}
