/** 健康管理方案枚举展示文案 */

export const CARE_PLAN_FOOD_CODE_LABELS: Record<string, string> = {
  VEGETABLES: '蔬菜',
  WHOLE_GRAINS: '全谷物',
  LEAN_PROTEIN: '优质蛋白',
  LOW_FAT_DAIRY: '低脂奶制品',
  FRUITS_LOW_SUGAR: '低糖水果',
  OATS: '燕麦',
  LEAFY_GREENS: '绿叶菜',
  HIGH_PURINE: '高嘌呤食物',
  SALTED_FOOD: '腌制食品',
  SUGARY_DRINKS: '含糖饮料',
  SUGARY_DRINK: '含糖饮料',
  ALCOHOL: '酒精',
  HIGH_FAT: '高脂肪食物',
  PICKLED: '高盐腌制品',
}

export const CARE_PLAN_EXERCISE_TYPE_OPTIONS = [
  { value: 'WALKING', label: '步行' },
  { value: 'BRISK_WALKING', label: '快走' },
  { value: 'NORDIC_WALKING', label: '健走' },
  { value: 'JOGGING', label: '慢跑' },
  { value: 'RUNNING', label: '跑步' },
  { value: 'STAIRS', label: '爬楼梯' },
  { value: 'HIKING', label: '徒步' },
  { value: 'CYCLING', label: '骑行' },
  { value: 'STATIONARY_BIKE', label: '健身车' },
  { value: 'ELLIPTICAL', label: '椭圆机' },
  { value: 'ROWING', label: '划船机' },
  { value: 'SWIMMING', label: '游泳' },
  { value: 'WATER_AEROBICS', label: '水中健身' },
  { value: 'AEROBIC', label: '有氧' },
  { value: 'HOME_AEROBIC', label: '居家有氧' },
  { value: 'AEROBICS', label: '健身操' },
  { value: 'SQUARE_DANCE', label: '广场舞' },
  { value: 'DANCING', label: '跳舞' },
  { value: 'TAICHI', label: '太极' },
  { value: 'TAI_CHI', label: '太极' },
  { value: 'BADUANJIN', label: '八段锦' },
  { value: 'WUQINXI', label: '五禽戏' },
  { value: 'YOGA', label: '瑜伽' },
  { value: 'PILATES', label: '普拉提' },
  { value: 'STRETCHING', label: '拉伸/柔韧' },
  { value: 'STRETCH', label: '拉伸' },
  { value: 'RELAXATION', label: '放松' },
  { value: 'RELAX', label: '放松' },
  { value: 'MEDITATION', label: '冥想放松' },
  { value: 'MINDFULNESS', label: '正念放松' },
  { value: 'COOL_DOWN', label: '放松整理' },
  { value: 'COOLDOWN', label: '放松整理' },
  { value: 'FLEXIBILITY', label: '拉伸/柔韧' },
  { value: 'MOBILITY', label: '活动度练习' },
  { value: 'STRENGTH', label: '力量训练' },
  { value: 'SEATED_STRENGTH', label: '坐姿力量' },
  { value: 'RESISTANCE', label: '抗阻训练' },
  { value: 'BODYWEIGHT', label: '徒手力量' },
  { value: 'MACHINE_STRENGTH', label: '器械力量' },
  { value: 'ELASTIC_BAND', label: '弹力带' },
  { value: 'PLANK', label: '平板支撑' },
  { value: 'BALANCE', label: '平衡训练' },
  { value: 'BALANCE_TRAINING', label: '平衡训练' },
  { value: 'BADMINTON', label: '羽毛球' },
  { value: 'TABLE_TENNIS', label: '乒乓球' },
  { value: 'TENNIS', label: '网球' },
  { value: 'BASKETBALL', label: '篮球' },
  { value: 'FOOTBALL', label: '足球' },
  { value: 'VOLLEYBALL', label: '气排球' },
  { value: 'GATEBALL', label: '门球' },
  { value: 'GOLF', label: '高尔夫' },
  { value: 'ROPE_SKIPPING', label: '跳绳' },
  { value: 'SHUTTLECOCK', label: '踢毽子' },
  { value: 'BED_EXERCISE', label: '床旁活动' },
  { value: 'SEATED_ACTIVITY', label: '坐位活动' },
  { value: 'SEATED_EXERCISE', label: '坐姿运动' },
  { value: 'SEATED_WORKOUT', label: '坐姿运动' },
  { value: 'CHAIR_EXERCISE', label: '坐姿运动' },
  { value: 'BED_MOBILITY', label: '床上活动' },
  { value: 'ANKLE_PUMP', label: '踝泵' },
  { value: 'BEDSIDE_ANKLE_PUMP', label: '床旁踝泵' },
  { value: 'UPPER_LIMB_ROM', label: '上肢活动' },
  { value: 'BEDSIDE_UPPER_LIMB', label: '床旁上肢活动' },
  { value: 'PASSIVE_ROM', label: '被动活动' },
  { value: 'POSITION_CHANGE', label: '体位变换' },
  { value: 'BREATHING', label: '呼吸训练' },
  { value: 'BREATHING_TRAINING', label: '呼吸训练' },
  { value: 'LIGHT_INDOOR_ACTIVITY', label: '室内轻活动' },
  { value: 'INDOOR_WALKING', label: '室内步行' },
  { value: 'INDOOR_STEPPING', label: '室内踏步' },
  { value: 'STEPPING', label: '踏步' },
  { value: 'MARCHING_IN_PLACE', label: '原地踏步' },
  { value: 'SLOW_WALKING', label: '慢走' },
  { value: 'LIGHT_WALKING', label: '慢走' },
  { value: 'LIGHT_ACTIVITY', label: '轻度活动' },
  { value: 'SEDENTARY_BREAK', label: '久坐起身' },
  { value: 'STANDING_BREAK', label: '久坐起身' },
  { value: 'SIT_BREAK', label: '久坐起身' },
  { value: 'HOUSEWORK', label: '家务' },
  { value: 'GARDENING', label: '园艺' },
  { value: 'REST', label: '休息' },
  { value: 'OTHER', label: '其他' },
]

export const CARE_PLAN_INTENSITY_OPTIONS = [
  { value: 'LIGHT', label: '低' },
  { value: 'MODERATE', label: '中' },
  { value: 'VIGOROUS', label: '高' },
]

export const CARE_PLAN_FREQUENCY_OPTIONS = [
  { value: 'QD', label: '每日1次' },
  { value: 'BID', label: '每日2次' },
  { value: 'TID', label: '每日3次' },
  { value: 'TIW', label: '每周3次' },
  { value: 'QOD', label: '隔日1次' },
  { value: 'QW', label: '每周1次' },
  { value: 'HABIT', label: '全天微习惯' },
  { value: 'PRN', label: '必要时' },
]

export const CARE_PLAN_TIME_SLOT_OPTIONS = [
  { value: 'MORNING', label: '早晨' },
  { value: 'AFTERNOON', label: '下午' },
  { value: 'EVENING', label: '晚上' },
  { value: 'AFTER_DINNER', label: '餐后' },
  { value: 'BEDTIME', label: '睡前' },
  { value: 'ALL', label: '全天' },
  { value: 'OTHER', label: '其他' },
]

export const CARE_PLAN_TASK_CATEGORY_OPTIONS = [
  { value: 'EXERCISE', label: '运动' },
  { value: 'DIET', label: '饮食' },
  { value: 'WATER', label: '饮水' },
  { value: 'MEDICATION', label: '用药' },
  { value: 'SLEEP', label: '睡眠' },
  { value: 'MOOD', label: '心情' },
  { value: 'OTHER', label: '其他' },
]

/** 稳定 taskCode → 健管师可读中文名（健康目标关联任务等） */
export const CARE_PLAN_TASK_CODE_LABELS: Record<string, string> = {
  WEIGHT_LOG: '每日晨起称重',
  BP_HOME: '家庭血压测量',
  GLUCOSE_CHECK: '按时监测血糖',
  SLEEP_LOG: '记录睡眠',
  MOOD_LOG: '记录情绪',
  WATER_LOG: '足量饮水打卡',
  DIET_LOG: '饮食记录',
  WALK_POST_MEAL: '餐后慢走',
  MED_REMINDER: '用药提醒',
  SEDENTARY_BREAK: '久坐起身活动',
}

const FREQUENCY_LABELS: Record<string, string> = {
  ...Object.fromEntries(CARE_PLAN_FREQUENCY_OPTIONS.map((o) => [o.value, o.label])),
  /** 模板 / LLM 偶发英文码，仅用于展示映射 */
  DAILY: '每日1次',
  WEEKLY: '每周1次',
  EVERY_WEEK: '每周1次',
  BIWEEKLY: '每两周1次',
  EVERY_2_WEEKS: '每两周1次',
  MONTHLY: '每月1次',
}
const TIME_SLOT_LABELS = Object.fromEntries(CARE_PLAN_TIME_SLOT_OPTIONS.map((o) => [o.value, o.label]))
const TASK_CATEGORY_LABELS = Object.fromEntries(
  CARE_PLAN_TASK_CATEGORY_OPTIONS.map((o) => [o.value, o.label]),
)
const EXERCISE_TYPE_LABELS = Object.fromEntries(
  CARE_PLAN_EXERCISE_TYPE_OPTIONS.map((o) => [o.value, o.label]),
)

function lookup(map: Record<string, string>, code?: string | null): string {
  if (!code) return ''
  const raw = String(code).trim()
  return map[raw] ?? map[raw.toUpperCase()] ?? raw
}

export function formatCarePlanFoodCode(code?: string | null): string {
  return lookup(CARE_PLAN_FOOD_CODE_LABELS, code)
}

/** 食物展示：优先中文 label；若 label 为空或等同英文 code，则用 code 中文映射 */
export function formatCarePlanFoodItem(item?: { code?: string; label?: string } | string | null): string {
  if (item == null) return ''
  if (typeof item === 'string') return formatCarePlanFoodCode(item) || item
  const code = (item.code || '').trim()
  const label = (item.label || '').trim()
  if (label && label !== code && !/^[A-Z][A-Z0-9_]*$/.test(label)) return label
  return formatCarePlanFoodCode(code) || label || code
}

export function formatCarePlanFrequency(code?: string | null): string {
  return lookup(FREQUENCY_LABELS, code)
}

export function formatCarePlanTimeSlot(code?: string | null): string {
  return lookup(TIME_SLOT_LABELS, code)
}

export function formatCarePlanTaskCategory(code?: string | null): string {
  return lookup(TASK_CATEGORY_LABELS, code)
}

export function formatCarePlanTaskCode(code?: string | null): string {
  if (!code) return ''
  const raw = String(code).trim()
  const mapped = CARE_PLAN_TASK_CODE_LABELS[raw] || CARE_PLAN_TASK_CODE_LABELS[raw.toUpperCase()]
  if (mapped) return mapped
  // 未知稳定码：去掉前缀噪声后尽量可读，避免直接露 SCREAMING_SNAKE
  if (/^[A-Z][A-Z0-9_]*$/.test(raw)) {
    return raw
      .toLowerCase()
      .split('_')
      .filter(Boolean)
      .join(' ')
  }
  return raw
}

export type CarePlanTaskCategoryTone = 'bp' | 'glucose' | 'weight' | 'exercise' | 'diet' | 'water' | 'med' | 'sleep' | 'mood' | 'other'

/** 按 taskCode / relatedRef / 标题细化类别（避免血压血糖体重都落成「其他」） */
export function resolveCarePlanTaskCategoryDisplay(task?: {
  category?: string | null
  code?: string | null
  taskCode?: string | null
  relatedRef?: string | null
  metricRef?: string | null
  title?: string | null
} | null): { label: string; tone: CarePlanTaskCategoryTone } {
  const code = String(task?.code || task?.taskCode || '').trim().toUpperCase()
  const ref = String(task?.relatedRef || task?.metricRef || '').trim().toUpperCase()
  const title = String(task?.title || '')
  if (ref === 'WEIGHT' || code === 'WEIGHT_LOG' || /体重|体脂/.test(title)) {
    return { label: '体重', tone: 'weight' }
  }
  if (ref === 'BLOOD_PRESSURE' || ref.startsWith('BLOOD_PRESSURE') || code === 'BP_HOME' || /血压/.test(title)) {
    return { label: '血压', tone: 'bp' }
  }
  if (
    ref === 'BLOOD_GLUCOSE' ||
    ref.startsWith('BLOOD_GLUCOSE') ||
    code === 'GLUCOSE_CHECK' ||
    /血糖|糖化/.test(title)
  ) {
    return { label: '血糖', tone: 'glucose' }
  }
  const cat = String(task?.category || '').trim().toUpperCase()
  if (cat === 'EXERCISE' || code === 'WALK_POST_MEAL' || code === 'SEDENTARY_BREAK') {
    return { label: '运动', tone: 'exercise' }
  }
  if (cat === 'DIET' || code === 'DIET_LOG') return { label: '饮食', tone: 'diet' }
  if (cat === 'WATER' || code === 'WATER_LOG') return { label: '饮水', tone: 'water' }
  if (cat === 'MEDICATION' || code === 'MED_REMINDER') return { label: '用药', tone: 'med' }
  if (cat === 'SLEEP' || code === 'SLEEP_LOG') return { label: '睡眠', tone: 'sleep' }
  if (cat === 'MOOD' || code === 'MOOD_LOG') return { label: '心情', tone: 'mood' }
  const fallback = formatCarePlanTaskCategory(task?.category) || '其他'
  return { label: fallback, tone: 'other' }
}

/** 执行计划「目标要求」列：饮水 ml / 运动时长 / 体征按时打卡 */
export function formatCarePlanTaskTargetRequirement(task?: {
  category?: string | null
  code?: string | null
  taskCode?: string | null
  relatedRef?: string | null
  metricRef?: string | null
  title?: string | null
  targetMl?: number | null
  durationMin?: number | null
} | null): string {
  if (!task) return '—'
  const code = String(task.code || task.taskCode || '').trim().toUpperCase()
  const cat = String(task.category || '').trim().toUpperCase()
  const title = String(task.title || '')
  const ml = Number(task.targetMl)
  if ((cat === 'WATER' || code === 'WATER_LOG' || Number.isFinite(ml)) && Number.isFinite(ml) && ml > 0) {
    return `${Math.round(ml)} ml`
  }
  const durNum = Number(task.durationMin)
  if (Number.isFinite(durNum) && durNum > 0) return `${Math.round(durNum)} 分钟`
  const durFromTitle = title.match(/(\d+\s*[-–~～至到]\s*\d+\s*分钟|\d+\s*(?:[-–~～]\s*)?分钟)/)
  if (durFromTitle) return durFromTitle[1]!.replace(/\s+/g, ' ').trim()
  const kind = resolveCarePlanTaskCategoryDisplay(task)
  if (kind.tone === 'exercise') return '按时打卡'
  if (kind.tone === 'bp' || kind.tone === 'glucose' || kind.tone === 'weight') return '按时打卡'
  return '按时打卡'
}

/**
 * 清洗方案块「依据」中泄露的英文 schema / 生成规则碎片，保留中文临床表述。
 */
export function sanitizeCarePlanStaffRationale(raw?: string | null): string {
  let t = String(raw || '').trim()
  if (!t) return ''
  const fieldMap: Array<[RegExp, string]> = [
    [/\bnotes?\b/gi, '执行提醒'],
    [/\bintolerances?\b/gi, '不耐受'],
    [/\blimited\b/gi, '限制食物'],
    [/\brecommended\b/gi, '推荐食物'],
    [/\ballergens?Avoid\b/gi, '过敏回避'],
    [/\ballergens?\b/gi, '过敏原'],
    [/\bprinciples?\b/gi, '饮食原则'],
    [/\bsampleDay\b/gi, '示例日'],
    [/\bsampleWeek\b/gi, '一周示例'],
    [/\benergyTarget\b/gi, '热量目标'],
    [/\bcalorieHint\b/gi, '热量提示'],
    [/\brationale\b/gi, '依据'],
    [/\bweeklyPlan\b/gi, '周计划'],
    [/\btaskCode\b/gi, '任务'],
    [/\brelatedRef\b/gi, '关联指标'],
  ]
  for (const [re, zh] of fieldMap) t = t.replace(re, zh)
  // 去掉「字段名...」「字段:」这类生成规则尾巴
  t = t.replace(/\b[a-z][a-zA-Z0-9_]{1,24}\s*\.{2,}/g, '')
  t = t.replace(/(^|[，,；;：:\s])[a-z][a-zA-Z0-9_]{2,24}(?=\s*[，,；;：:]|$)/g, '$1')
  t = t.replace(/[（(]\s*[)）]/g, '')
  t = t.replace(/[，,；;：:\s]{2,}/g, (m) => (m.includes('；') || m.includes(';') ? '；' : '，'))
  t = t.replace(/^[，,；;：:\s]+|[，,；;：:\s]+$/g, '').trim()
  return t
}

export function formatCarePlanExerciseType(code?: string | null): string {
  if (!code) return ''
  const raw = String(code).trim()
  const mapped = EXERCISE_TYPE_LABELS[raw] || EXERCISE_TYPE_LABELS[raw.toUpperCase()]
  if (mapped) return mapped
  // 未知枚举：尽量把 SNAKE_CASE 转成可读短语，避免表格直接露英文码
  if (/^[A-Z][A-Z0-9_]*$/.test(raw)) {
    const wordZh: Record<string, string> = {
      indoor: '室内',
      outdoor: '户外',
      seated: '坐姿',
      sitting: '坐姿',
      chair: '坐姿',
      stepping: '踏步',
      walking: '步行',
      exercise: '运动',
      workout: '运动',
      activity: '活动',
      training: '训练',
      breathing: '呼吸',
      strength: '力量',
      stretch: '拉伸',
      stretching: '拉伸',
      relaxation: '放松',
      relax: '放松',
      relaxing: '放松',
      meditation: '冥想',
      mindfulness: '正念',
      cool: '整理',
      cooldown: '放松整理',
      flexibility: '柔韧',
      mobility: '活动度',
      light: '轻度',
      moderate: '中等',
      bedside: '床旁',
      bed: '床上',
      ankle: '踝',
      pump: '泵',
      upper: '上肢',
      limb: '肢体',
      rom: '活动度',
      balance: '平衡',
      marching: '踏步',
      place: '原地',
    }
    const phrase = raw
      .toLowerCase()
      .split('_')
      .filter((w) => w && w !== 'in' && w !== 'of')
      .map((w) => wordZh[w] ?? w)
      .join('')
    if (phrase && phrase !== raw.toLowerCase().replace(/_/g, '')) return phrase
  }
  return raw
}

export function formatCarePlanIntensity(code?: string | null): string {
  return lookup(
    Object.fromEntries(CARE_PLAN_INTENSITY_OPTIONS.map((o) => [o.value, o.label])),
    code,
  )
}

/** 周计划条目归类：力量 / 拉伸放松 / 有氧（其余） */
export type CarePlanExerciseKind = 'aerobic' | 'strength' | 'stretch'

const STRENGTH_TYPES = new Set([
  'STRENGTH',
  'SEATED_STRENGTH',
  'RESISTANCE',
  'BODYWEIGHT',
  'MACHINE_STRENGTH',
  'ELASTIC_BAND',
  'PLANK',
])
const STRETCH_TYPES = new Set([
  'STRETCHING',
  'STRETCH',
  'YOGA',
  'PILATES',
  'BALANCE',
  'BALANCE_TRAINING',
  'TAICHI',
  'TAI_CHI',
  'BADUANJIN',
  'WUQINXI',
  'BREATHING',
  'BREATHING_TRAINING',
  'PASSIVE_ROM',
  'ANKLE_PUMP',
  'BEDSIDE_ANKLE_PUMP',
  'UPPER_LIMB_ROM',
  'BEDSIDE_UPPER_LIMB',
  'POSITION_CHANGE',
  'RELAXATION',
  'RELAX',
  'MEDITATION',
  'MINDFULNESS',
  'COOL_DOWN',
  'COOLDOWN',
  'FLEXIBILITY',
  'MOBILITY',
])

export function carePlanExerciseKind(type?: string | null): CarePlanExerciseKind {
  const t = String(type || '')
    .trim()
    .toUpperCase()
  if (!t) return 'aerobic'
  if (STRENGTH_TYPES.has(t) || /STRENGTH|RESIST|力量|抗阻/.test(t)) return 'strength'
  if (
    STRETCH_TYPES.has(t) ||
    /STRETCH|YOGA|RELAX|MEDITAT|MINDFUL|FLEXIB|MOBILITY|拉伸|柔韧|放松|太极|八段锦/.test(t)
  ) {
    return 'stretch'
  }
  return 'aerobic'
}

/** 指南口径：中等强度计全长，高强度 ×2，低强度不计；力量/拉伸单独统计不进有氧折算 */
export function carePlanModerateEquivMin(
  item: { type?: string | null; intensity?: string | null; durationMin?: number | null },
): number {
  if (carePlanExerciseKind(item.type) !== 'aerobic') return 0
  const min = Number(item.durationMin) || 0
  if (min <= 0) return 0
  const level = String(item.intensity || '')
    .trim()
    .toUpperCase()
  if (level === 'MODERATE' || level === '中') return min
  if (level === 'VIGOROUS' || level === 'HIGH' || level === '高') return min * 2
  return 0
}

/** 解析 sampleDay 餐次：字符串或 { text, swapHint } */
export function parseSampleMeal(raw: unknown): { text: string; swapHint: string } {
  if (raw == null) return { text: '', swapHint: '' }
  if (typeof raw === 'string') return { text: raw.trim(), swapHint: '' }
  if (typeof raw === 'object') {
    const o = raw as { text?: string; swapHint?: string | null }
    return {
      text: String(o.text || '').trim(),
      swapHint: o.swapHint ? String(o.swapHint).trim() : '',
    }
  }
  return { text: '', swapHint: '' }
}

/** 保存用：无替换提示时仍写字符串，兼容旧结构 */
export function sampleMealPayload(meal: { text?: string; swapHint?: string }): string | { text: string; swapHint: string } {
  const text = String(meal?.text || '').trim()
  const swapHint = String(meal?.swapHint || '').trim()
  if (!swapHint) return text
  return { text, swapHint }
}

export const CARE_PLAN_TEMPLATE_OPTIONS = [
  { value: 'COMPREHENSIVE', label: '综合管理' },
  { value: 'DIABETES', label: '糖尿病管理' },
  { value: 'HYPERTENSION', label: '高血压管理' },
  { value: 'OBESITY', label: '肥胖管理' },
  { value: 'WELLNESS', label: '健康管理' },
] as const

const TEMPLATE_KEY_LABELS: Record<string, string> = {
  COMPREHENSIVE: '综合管理',
  DIABETES: '糖尿病管理',
  HYPERTENSION: '高血压管理',
  OBESITY: '肥胖管理',
  WELLNESS: '健康管理',
  // 旧键兼容
  GENERAL: '健康管理',
  DIABETES_HYPERTENSION: '综合管理',
}

export function formatCarePlanTemplateKey(code?: string | null): string {
  return lookup(TEMPLATE_KEY_LABELS, code)
}

/** LLM 直接生成，或 AI 生成后经人工编辑 */
export function isAiGeneratedCarePlanSource(source?: string | null): boolean {
  return source === 'LLM' || source === 'LLM_THEN_EDIT'
}
