/** Healix 健康记录图标清单（源文件同目录 *.svg） */
export const HEALTH_ICON_TYPES = [
  'weight',
  'blood-pressure',
  'blood-glucose',
  'exercise',
  'diet',
  'water',
  'sleep',
  'medication',
  'mood',
  'diary',
] as const

export type HealthIconTypeId = (typeof HEALTH_ICON_TYPES)[number]

export const HEALTH_ICON_META: Record<
  HealthIconTypeId,
  { file: string; label: string; usage: string[] }
> = {
  weight: { file: 'weight.svg', label: '体重', usage: ['记录入口', '今日待办'] },
  'blood-pressure': { file: 'blood-pressure.svg', label: '血压', usage: ['记录入口', '今日待办'] },
  'blood-glucose': { file: 'blood-glucose.svg', label: '血糖', usage: ['记录入口', '今日待办'] },
  exercise: { file: 'exercise.svg', label: '运动', usage: ['记录入口', '今日待办'] },
  diet: { file: 'diet.svg', label: '饮食', usage: ['记录入口', '今日待办'] },
  water: { file: 'water.svg', label: '饮水', usage: ['记录入口', '今日待办'] },
  sleep: { file: 'sleep.svg', label: '睡眠', usage: ['记录入口', '今日待办'] },
  medication: { file: 'medication.svg', label: '用药', usage: ['记录入口', '今日待办'] },
  mood: { file: 'mood.svg', label: '心情', usage: ['记录入口', '今日待办'] },
  diary: { file: 'diary.svg', label: '日记', usage: ['记录入口', '今日待办'] },
}
