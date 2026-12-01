/** 记录类型快捷切换：路径与高亮匹配（不改动就诊人上下文） */

export type RecordTypeKey =
  | 'weight'
  | 'bp'
  | 'glucose'
  | 'diet'
  | 'water'
  | 'sleep'
  | 'exercise'
  | 'medication'

export type RecordTypeItem = {
  key: RecordTypeKey
  label: string
  path: string
  /** 用于高亮匹配的路径前缀（含列表/编辑子页） */
  match: RegExp
}

export const RECORD_TYPE_ITEMS: RecordTypeItem[] = [
  { key: 'weight', label: '体重', path: '/health/bmi', match: /^\/health\/bmi/ },
  { key: 'bp', label: '血压', path: '/health/bp', match: /^\/health\/bp/ },
  { key: 'glucose', label: '血糖', path: '/health/glucose', match: /^\/health\/glucose/ },
  { key: 'diet', label: '饮食', path: '/diet/add', match: /^\/diet(\/|$)/ },
  { key: 'water', label: '饮水', path: '/water', match: /^\/water(\/|$)/ },
  { key: 'sleep', label: '睡眠', path: '/sleep', match: /^\/sleep(\/|$)/ },
  { key: 'exercise', label: '运动', path: '/exercise/add', match: /^\/exercise(\/|$)/ },
  { key: 'medication', label: '用药', path: '/medications', match: /^\/medications(\/|$)/ },
]
