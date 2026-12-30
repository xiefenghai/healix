export type Category = 'risk' | 'fu' | 'plan' | 'med' | 'other' | 'chat'

export interface TodayTask {
  id: string
  peopleId: string
  peopleName: string
  diseaseLabels: string[]
  careTeamId?: string | null
  careTeamName?: string | null
  taskType: string
  taskTypeLabel: string
  category: Category
  summary: string
  priority: string
  dueAt?: string | null
  openedAt?: string | null
  followupType?: string | null
  followupId?: string | null
  checkinFollowup: boolean
  intakeReview: boolean
  healthReportId?: string | null
}

export interface TodayBoard {
  today: string
  openCount: number
  publicOpenCount: number
  doneWeek: number[]
  tasks: TodayTask[]
}

export interface TodayActivity {
  id: string
  kind: 'TASK' | 'FOLLOWUP' | 'CHAT'
  peopleId: string
  peopleName: string
  careTeamName?: string | null
  taskType?: string | null
  label: string
  category: Category
  summary: string
  detail?: string | null
  at: string
  taskId?: string | null
  followupId?: string | null
  healthReportId?: string | null
  messageCount: number
}

export interface TodayChat {
  peopleId: string
  peopleName: string
  diseaseLabels: string[]
  careTeamName?: string | null
  unreadCount: number
  lastMessagePreview?: string | null
  lastMessageAt?: string | null
}

export interface TodayChatList {
  hasTeam: boolean
  totalUnread: number
  items: TodayChat[]
}

export interface TodayTrendDay {
  day: string
  opened: number
  done: number
  backlog: number
}

export type Bucket = 'over' | 'today' | 'later'

export const CATEGORIES: { key: Category; label: string }[] = [
  { key: 'risk', label: '风险预警' },
  { key: 'chat', label: '沟通' },
  { key: 'fu', label: '随访' },
  { key: 'plan', label: '方案与评估' },
  { key: 'med', label: '用药' },
  { key: 'other', label: '其他' },
]

export const CATEGORY_COLOR: Record<Category, string> = {
  risk: '#e05252',
  fu: '#2c7ef8',
  plan: '#15937e',
  med: '#d9871a',
  chat: '#8b5cf6',
  other: '#94a3b8',
}

export const BUCKETS: { key: Bucket; label: string; color: string }[] = [
  { key: 'over', label: '已逾期', color: '#c62f2f' },
  { key: 'today', label: '今天到期', color: '#e0a21b' },
  { key: 'later', label: '后续到期', color: '#94a3b8' },
]

/** 需要结合患者全貌判断的任务，主操作带去驾驶舱 */
const COCKPIT_TASK_TYPES = new Set([
  'METRIC_ALERT',
  'EXERCISE_ALERT',
  'MED_FEEDBACK',
  'ASSESSMENT_ESCALATION',
  'PLAN_CREATE',
  'PLAN_REVIEW',
])

export function needsCockpit(t: TodayTask) {
  return t.intakeReview || COCKPIT_TASK_TYPES.has(t.taskType)
}

export function actionLabel(t: TodayTask) {
  if (t.checkinFollowup) return '跟进'
  switch (t.taskType) {
    case 'FOLLOW_UP':
      return '填写'
    case 'REPORT_REVIEW':
      return '审阅'
    case 'MED_VERIFY':
    case 'PROFILE_LINK':
    case 'ASSESSMENT_ESCALATION':
      return '核对'
    case 'TEAM_ASSIGN':
      return '分配'
    default:
      return '处理'
  }
}

export function tagTone(t: TodayTask): Category {
  return t.priority === 'HIGH' && t.taskType !== 'TEAM_ASSIGN' ? 'risk' : t.category
}

/** 按后端墙钟时间解析，不随浏览器时区偏移 */
export function parseWall(v?: string | null): Date | null {
  if (!v) return null
  const m = String(v).match(/^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2}))?)?/)
  if (!m) return null
  return new Date(+m[1], +m[2] - 1, +m[3], +(m[4] || 0), +(m[5] || 0), +(m[6] || 0))
}

function dayIndex(d: Date) {
  return Math.round(new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime() / 86_400_000)
}

/** 相对今天的到期天数；无截止时间视为后续 */
export function dueOffset(t: TodayTask, today: Date, now: number): number | null {
  const due = parseWall(t.dueAt)
  if (!due) return null
  const diff = dayIndex(due) - dayIndex(today)
  // 当天内已过具体截止时刻也算逾期
  if (diff === 0 && due.getTime() < now) return -0.5
  return diff
}

export function bucketOf(offset: number | null): Bucket {
  if (offset == null) return 'later'
  if (offset < 0) return 'over'
  return offset === 0 ? 'today' : 'later'
}

export function dueText(offset: number | null) {
  if (offset == null) return '不限时'
  if (offset < 0) return offset > -1 ? '已逾期' : `逾期 ${-offset} 天`
  if (offset === 0) return '今天'
  if (offset === 1) return '明天'
  return `${offset} 天后`
}

export interface RankedTask extends TodayTask {
  offset: number | null
  bucket: Bucket
  dueMs: number
  rank: number
}

const BUCKET_ORDER: Record<Bucket, number> = { over: 0, today: 1, later: 2 }
const PRIORITY: Record<string, number> = { HIGH: 0, MEDIUM: 1, LOW: 2 }

export function rankTasks(tasks: TodayTask[], today: Date, now: number): RankedTask[] {
  return tasks
    .map((t) => {
      const offset = dueOffset(t, today, now)
      return {
        ...t,
        offset,
        bucket: bucketOf(offset),
        dueMs: parseWall(t.dueAt)?.getTime() ?? Number.MAX_SAFE_INTEGER,
        rank: PRIORITY[t.priority] ?? 1,
      }
    })
    .sort((a, b) => {
      const o = BUCKET_ORDER[a.bucket] - BUCKET_ORDER[b.bucket]
      if (o) return o
      if (a.bucket === 'later') return a.dueMs - b.dueMs || a.rank - b.rank
      return a.rank - b.rank || a.dueMs - b.dueMs
    })
}

export interface TaskGroup {
  bucket: Bucket
  label: string
  color: string
  count: number
  patients: { peopleId: string; tasks: RankedTask[] }[]
}

/** 同一到期分组内把同一患者的任务叠在一起，患者顺序以其最靠前的任务为准 */
export function groupTasks(rows: RankedTask[]): TaskGroup[] {
  const byBucket = new Map<Bucket, Map<string, RankedTask[]>>()
  for (const t of rows) {
    let patients = byBucket.get(t.bucket)
    if (!patients) byBucket.set(t.bucket, (patients = new Map()))
    const list = patients.get(t.peopleId)
    if (list) list.push(t)
    else patients.set(t.peopleId, [t])
  }
  return BUCKETS.flatMap((b) => {
    const patients = byBucket.get(b.key)
    if (!patients) return []
    const list = [...patients].map(([peopleId, tasks]) => ({
      peopleId,
      // 患者内部：逾期越久越靠前
      tasks: b.key === 'over' ? tasks.sort((x, y) => x.dueMs - y.dueMs || x.rank - y.rank) : tasks,
    }))
    return [{
      bucket: b.key,
      label: b.label,
      color: b.color,
      count: list.reduce((n, p) => n + p.tasks.length, 0),
      patients: list,
    }]
  })
}

/** 同一患者默认展示的任务条数 */
export const PATIENT_TASK_PREVIEW = 2

/** 折叠行文案，隐藏任务集中在某一类型时顺带说明 */
export function foldText(hidden: RankedTask[]) {
  const counts = new Map<string, number>()
  let top = ''
  for (const t of hidden) {
    const n = (counts.get(t.taskTypeLabel) || 0) + 1
    counts.set(t.taskTypeLabel, n)
    if (n > (counts.get(top) || 0)) top = t.taskTypeLabel
  }
  const n = counts.get(top) || 0
  let hint = ''
  if (hidden.length === 1) hint = `（${top}）`
  else if (n === hidden.length) hint = `（均为${top}）`
  else if (n * 2 > hidden.length) hint = `（多为${top}）`
  return `展开其余 ${hidden.length} 项${hint}`
}

export function clock(v?: string | null) {
  const d = parseWall(v)
  if (!d) return ''
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

export function chatWaitText(v: string | null | undefined, today: Date) {
  const d = parseWall(v)
  if (!d) return ''
  const diff = dayIndex(today) - dayIndex(d)
  if (diff <= 0) return clock(v)
  if (diff === 1) return '昨天'
  return `${d.getMonth() + 1}月${d.getDate()}日`
}

export function waitLabel(ms: number) {
  const min = Math.max(0, Math.floor(ms / 60_000))
  if (min < 1) return '刚刚'
  if (min < 60) return `${min} 分钟`
  const h = Math.floor(min / 60)
  if (h < 24) return min % 60 ? `${h} 小时 ${min % 60} 分` : `${h} 小时`
  return `${Math.floor(h / 24)} 天`
}

export function diseaseText(labels?: string[] | null) {
  return labels?.length ? labels.join('、') : '未建病种档案'
}

const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

export function dayHeading(d: Date) {
  return `${d.getMonth() + 1}月${d.getDate()}日 ${WEEKDAYS[d.getDay()]}`
}
