/** 患者沟通页：头像、健康标签与关键指标的展示口径（与患者管理、指标页保持一致）。 */
import { planRateBand } from '../../shared/adherence-rate'
import {
  abnormalLabel,
  evaluateAbnormal,
  evaluateBloodPressureFlags,
  mergeMetricMeta,
  resolveGlucoseRange,
  type MetricDictMeta,
} from '../../shared/metric-ranges'
import { getPatientDefaultAvatar, patientAgeFromBirthday } from '../../shared/patient-avatar'

export interface AssessmentTagLike {
  engineCode?: string
  text: string
  tone?: string
  title?: string
}

export interface HealthTag {
  key: string
  text: string
  title: string
  tone: 'rose' | 'amber' | 'sky' | 'indigo' | 'mint'
}

export interface MetricSlot {
  metricType: string
  bpContext?: string | null
  mealContext?: string | null
  value?: number | null
  unit?: string | null
  recordedAt?: string | null
  groupId?: string | null
}

export interface AdherenceDay {
  date?: string
  planDue?: number
  planDone?: number
}

export interface MetricCard {
  key: string
  label: string
  value: string
  unit: string
  /** 主值下方的补充说明，如体重 */
  sub: string
  flag: string
  hint: string
  path: string
}

export function patientAvatar(gender?: string | null, birthday?: string | null) {
  return getPatientDefaultAvatar(gender, patientAgeFromBirthday(birthday))
}

/** 「年龄 · 性别」，缺一项只显示另一项，都缺返回空串 */
export function ageGenderText(gender?: string | null, birthday?: string | null) {
  const age = patientAgeFromBirthday(birthday)
  const sex = gender === 'MALE' ? '男' : gender === 'FEMALE' ? '女' : ''
  return [age != null ? `${age}岁` : '', sex].filter(Boolean).join(' · ')
}

export function formatChatTime(iso?: string | null) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return String(iso).slice(0, 16).replace('T', ' ')
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(d.getMonth() + 1)}/${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function tagTone(text: string, tone?: string): HealthTag['tone'] {
  if (/高风险|高危/.test(text) || tone === 'danger') return 'rose'
  if (text.includes('高血压') || tone === 'warning') return 'amber'
  if (text.includes('糖尿病')) return 'sky'
  if (text.includes('超重') || text.includes('肥胖')) return 'indigo'
  if (text.includes('体重正常') || tone === 'success') return 'mint'
  return 'sky'
}

function tagRank(tag: HealthTag, fromDisease: boolean) {
  if (tag.tone === 'rose') return 0
  if (fromDisease || /糖尿病|高血压|高脂血症|冠心病|脑卒中|慢阻肺|慢性肾病|痛风|骨质疏松|肥胖症/.test(tag.text)) {
    return 1
  }
  return 2
}

export function buildHealthTags(
  diseases?: string[] | null,
  assessments?: AssessmentTagLike[] | null,
): HealthTag[] {
  const out: Array<{ tag: HealthTag; rank: number; order: number }> = []
  const seen = new Set<string>()
  const push = (tag: HealthTag, fromDisease: boolean) => {
    seen.add(tag.text)
    out.push({ tag, rank: tagRank(tag, fromDisease), order: out.length })
  }
  for (const label of diseases ?? []) {
    const text = (label || '').trim()
    if (!text || seen.has(text)) continue
    push({ key: `d-${text}`, text, title: text, tone: tagTone(text) }, true)
  }
  for (const item of assessments ?? []) {
    const text = (item.text || '').trim()
    if (!text || seen.has(text)) continue
    push(
      { key: `a-${item.engineCode || text}`, text, title: item.title || text, tone: tagTone(text, item.tone) },
      false,
    )
  }
  return out.sort((a, b) => a.rank - b.rank || a.order - b.order).map((o) => o.tag)
}

function num(slot?: MetricSlot | null) {
  if (slot?.value == null) return null
  const n = Number(slot.value)
  return Number.isFinite(n) ? n : null
}

function fmt(n: number) {
  return String(Math.round(n * 10) / 10)
}

function latestOf(slots: MetricSlot[], type: string, pred: (s: MetricSlot) => boolean = () => true) {
  return slots
    .filter((s) => s.metricType === type && num(s) != null && pred(s))
    .sort((a, b) => String(b.recordedAt || '').localeCompare(String(a.recordedAt || '')))[0]
}

const GLUCOSE_LABELS: Record<string, string> = {
  FASTING: '空腹血糖',
  POSTPRANDIAL: '餐后血糖',
  RANDOM: '随机血糖',
}

export function buildMetricCards(input: {
  slots: MetricSlot[]
  dict: Record<string, string | undefined>
  fallbackBp?: string | null
  fallbackBpHigh?: boolean
  fallbackBpAt?: string | null
  days: AdherenceDay[]
  rate7d?: number | null
}): MetricCard[] {
  const { slots, dict } = input
  const meta = (type: string): MetricDictMeta => mergeMetricMeta(type, dict[type])
  const metricPath = '/observations/metrics'
  const measured = (at?: string | null) => (at ? `测量于 ${formatChatTime(at)}` : '')
  const empty = (key: string, label: string, path = metricPath): MetricCard => ({
    key, label, value: '-', unit: '', sub: '', flag: '', hint: '', path,
  })

  // 血压：取最近一次，并优先配对同组的舒张压
  let bp = empty('bp', '最近血压')
  const sys = latestOf(slots, 'BLOOD_PRESSURE_SYS')
  const dia =
    (sys?.groupId && latestOf(slots, 'BLOOD_PRESSURE_DIA', (s) => s.groupId === sys.groupId)) ||
    latestOf(slots, 'BLOOD_PRESSURE_DIA')
  const sysV = num(sys)
  const diaV = num(dia)
  if (sysV != null || diaV != null) {
    const flags = evaluateBloodPressureFlags(sysV, diaV, meta('BLOOD_PRESSURE_SYS'), meta('BLOOD_PRESSURE_DIA'))
    const flag = flags.sys === 'H' || flags.dia === 'H' ? 'H' : flags.sys || flags.dia
    bp = {
      ...bp,
      value: `${sysV != null ? fmt(sysV) : '-'}/${diaV != null ? fmt(diaV) : '-'}`,
      unit: 'mmHg',
      flag: abnormalLabel(flag),
      hint: measured(sys?.recordedAt || dia?.recordedAt),
    }
  } else if (input.fallbackBp) {
    bp = {
      ...bp,
      value: input.fallbackBp.replace(/\s*mmHg$/i, ''),
      unit: 'mmHg',
      flag: input.fallbackBpHigh ? '偏高' : '',
      hint: measured(input.fallbackBpAt),
    }
  }

  // 血糖：优先空腹；只有餐后或随机记录时如实标注场景
  let glucose = empty('glucose', '空腹血糖')
  const mealOf = (s: MetricSlot) => String(s.mealContext || '').toUpperCase()
  const g = latestOf(slots, 'BLOOD_GLUCOSE', (s) => mealOf(s) === 'FASTING') || latestOf(slots, 'BLOOD_GLUCOSE')
  const gV = num(g)
  if (g && gV != null) {
    const meal = mealOf(g)
    const range = resolveGlucoseRange(meta('BLOOD_GLUCOSE'), meal || undefined)
    glucose = {
      ...glucose,
      label: GLUCOSE_LABELS[meal] || '最近血糖',
      value: fmt(gV),
      unit: g.unit || 'mmol/L',
      flag: abnormalLabel(evaluateAbnormal(gV, range)),
      hint: measured(g.recordedAt),
    }
  }

  // BMI 由最近身高、体重计算；缺身高时只展示体重
  let body = empty('body', 'BMI / 体重')
  const weight = latestOf(slots, 'WEIGHT')
  const w = num(weight)
  const h = num(latestOf(slots, 'HEIGHT'))
  if (w != null && w > 0) {
    const wUnit = weight?.unit || 'kg'
    if (h != null && h > 0) {
      const bmi = Math.round((w / ((h / 100) ** 2)) * 10) / 10
      body = {
        ...body,
        label: 'BMI / 体重',
        value: bmi.toFixed(1),
        sub: `体重 ${fmt(w)} ${wUnit}`,
        flag: abnormalLabel(evaluateAbnormal(bmi, meta('BMI'))),
        hint: `体重 ${fmt(w)} ${wUnit}，身高 ${fmt(h)} cm。${measured(weight?.recordedAt)}`,
      }
    } else {
      body = { ...body, label: '体重', value: fmt(w), unit: wUnit, hint: measured(weight?.recordedAt) }
    }
  }

  // 近 7 天打卡：有应打任务的天数里，至少完成一项的天数
  let checkin = empty('checkin', '近 7 天打卡', '/adherence')
  const dueDays = input.days.filter((d) => (d.planDue || 0) > 0)
  const band = planRateBand(input.rate7d)
  const lowFlag = band === 'concern' || band === 'poor' ? '偏低' : ''
  const rateText = input.rate7d != null ? `${Math.round(input.rate7d * 100)}%` : ''
  if (dueDays.length) {
    const doneDays = dueDays.filter((d) => (d.planDone || 0) > 0).length
    checkin = {
      ...checkin,
      value: `${doneDays}/${dueDays.length}`,
      unit: '天',
      flag: lowFlag,
      hint: `近 7 天有 ${dueDays.length} 天需打卡，已打卡 ${doneDays} 天${rateText ? `，任务完成率 ${rateText}` : ''}`,
    }
  } else if (rateText) {
    checkin = { ...checkin, value: rateText, flag: lowFlag, hint: '近 7 天方案任务完成率' }
  }

  return [bp, glucose, body, checkin]
}

/** 消息流时间分组：今天 / 昨天 / M月D日，跨年补年份 */
export function formatGroupTime(iso?: string | null, now = new Date()) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return String(iso).slice(0, 16).replace('T', ' ')
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  const dayStart = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime()
  const diff = Math.round((dayStart(now) - dayStart(d)) / 86_400_000)
  if (diff === 0) return `今天 ${hm}`
  if (diff === 1) return `昨天 ${hm}`
  const md = `${d.getMonth() + 1}月${d.getDate()}日`
  return d.getFullYear() === now.getFullYear() ? `${md} ${hm}` : `${d.getFullYear()}年${md} ${hm}`
}

export interface SummaryCell {
  key: string
  label: string
  value: string
  unit: string
  flag: string
}

export interface HealthSummaryMessage {
  cells: SummaryCell[]
  /** 摘要之外附带的文字，原样保留 */
  extra: string
}

const SUMMARY_TITLE = '今日健康数据摘要'
const SUMMARY_FIELD = /(体重|血压|(?:空腹|餐后|随机)?血糖)\s*[：:]\s*/g

/**
 * 解析 C 端发来的「今日健康数据摘要」。
 * 只是在聊天里提到这个词、没有指标行时返回 null，仍按普通文本展示。
 */
export function parseHealthSummary(
  content?: string | null,
  dict: Record<string, string | undefined> = {},
): HealthSummaryMessage | null {
  const raw = (content || '').trim()
  const at = raw.indexOf(SUMMARY_TITLE)
  if (at < 0) return null
  const meta = (type: string) => mergeMetricMeta(type, dict[type])
  const fields: Record<string, { label: string; value: string }> = {}
  const extra: string[] = []
  const before = raw.slice(0, at).replace(/[\p{Extended_Pictographic}\uFE0F【\[]/gu, '').trim()
  if (before) extra.push(before)
  const body = raw.slice(at + SUMMARY_TITLE.length).replace(/^[】\]：:\s]+/, '')

  for (const line of body.split(/\n+/).map((l) => l.trim()).filter(Boolean)) {
    const hits = [...line.matchAll(SUMMARY_FIELD)]
    if (!hits.length) {
      extra.push(line)
      continue
    }
    const lead = line.slice(0, hits[0].index).replace(/^[\s·•\-]+|[\s·•\-]+$/g, '')
    if (lead) extra.push(lead)
    hits.forEach((hit, i) => {
      const end = hits[i + 1]?.index ?? line.length
      const value = line.slice(hit.index! + hit[0].length, end).replace(/[\s,，;；|]+$/, '').trim()
      const key = hit[1].endsWith('血糖') ? '血糖' : hit[1]
      fields[key] = { label: hit[1], value }
    })
  }
  if (!Object.keys(fields).length) return null

  const cell = (key: string, label: string, unit: string, pattern: RegExp) => {
    const text = fields[label]?.value || ''
    const out: SummaryCell = { key, label: fields[label]?.label || label, value: '-', unit: '', flag: '' }
    if (!text || /^[-—–]+$|^(暂无|无|未测)$/.test(text)) return { out, match: null }
    const match = text.match(pattern)
    // 无法识别的写法原样展示，避免丢信息
    out.value = match ? match[0].replace(/\s+/g, '') : text
    out.unit = match ? unit : ''
    return { out, match }
  }

  const weight = cell('weight', '体重', 'kg', /^\d+(?:\.\d+)?(?=\s*(?:kg|公斤|千克)?$)/i)
  const bp = cell('bp', '血压', 'mmHg', /^\d+(?:\.\d+)?\s*\/\s*\d+(?:\.\d+)?(?=\s*(?:mmhg)?$)/i)
  if (bp.match) {
    const [s, d] = bp.out.value.split('/').map(Number)
    const f = evaluateBloodPressureFlags(s, d, meta('BLOOD_PRESSURE_SYS'), meta('BLOOD_PRESSURE_DIA'))
    bp.out.flag = abnormalLabel(f.sys === 'H' || f.dia === 'H' ? 'H' : f.sys || f.dia)
  }

  const g = fields['血糖']
  const gText = g ? `${g.label}${g.value}` : ''
  const meal = /餐后/.test(gText) ? 'POSTPRANDIAL' : /随机/.test(gText) ? 'RANDOM' : /空腹/.test(gText) ? 'FASTING' : ''
  if (g && meal) {
    g.value = g.value.replace(/[（(]?\s*(空腹|餐后|随机)\s*[）)]?/, '').trim()
    g.label = GLUCOSE_LABELS[meal]
  }
  const glucose = cell('glucose', '血糖', 'mmol/L', /^\d+(?:\.\d+)?(?=\s*(?:mmol\/l)?$)/i)
  // C 端摘要默认不带测量场景，场景未知时不下异常结论
  if (glucose.match && meal) {
    glucose.out.flag = abnormalLabel(
      evaluateAbnormal(Number(glucose.out.value), resolveGlucoseRange(meta('BLOOD_GLUCOSE'), meal)),
    )
  }

  return { cells: [weight.out, bp.out, glucose.out], extra: extra.join('\n') }
}
