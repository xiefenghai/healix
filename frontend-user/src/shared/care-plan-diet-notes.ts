/** 患者端：执行提醒拆条，过滤内部质检话术与非饮食内容 */

const STAFF_ONLY_RE =
  /过敏忌口尚未采集|过敏史未(?:采集|录入|确认)|无法排除[^。；;]{0,12}过敏|请尽快补(?:全|采)[^。；;]{0,8}过敏|如已知对[^。；;]{0,20}过敏|饮食建议无法排除过敏风险/

/** 睡眠呼吸等与饮食页无关，C 端饮食注意事项不展示 */
const NON_DIET_RE =
  /睡眠呼吸|多导睡眠|打鼾|打呼噜|呼吸暂停|耳鼻喉科|呼吸内科|OSA|睡眠监测/

export type DietNoteSection = { title: string; lines: string[] }

const NOTE_SECTION_RULES: Array<{ title: string; re: RegExp }> = [
  { title: '进餐顺序', re: /进餐顺序|先吃蔬|先吃菜|最后吃主食/ },
  { title: '外食技巧', re: /外食|外出就餐|少盐少油|酱料/ },
  { title: '火锅 / 外卖', re: /火锅|外卖|点餐|涮|麻辣烫|烧烤/ },
  { title: '服药配合', re: /服药|随餐|第一口饭|跟餐|阿卡波糖/ },
  { title: '日常习惯', re: /降压|起身|按时服用|宵夜|零食|饮水/ },
]

function normalize(raw: string): string {
  let t = String(raw || '')
    .replace(/^[☑✓✔☐□]\s*/, '')
    .trim()
  if (!t || STAFF_ONLY_RE.test(t) || NON_DIET_RE.test(t)) return ''
  t = t
    .replace(/遵医嘱/g, '按医生建议') // sensitive-ok: 清洗输入侧旧表述
    .replace(/按医嘱/g, '按医生建议') // sensitive-ok
    .replace(/医嘱/g, '医生建议') // sensitive-ok
  return t.replace(/^[；;，,。]+|[；;，,。]+$/g, '').trim()
}

export function patientDietNoteLines(raw: string): string[] {
  return String(raw || '')
    .split(/[；;\n。！？.]+/)
    .map((x) => x.trim())
    .map(normalize)
    .filter(Boolean)
    .filter((t, i, arr) => arr.indexOf(t) === i)
}

/** 注意事项按主题分段，便于折叠展开后扫读 */
export function groupDietNoteSections(lines: string[]): DietNoteSection[] {
  const buckets = new Map<string, string[]>()
  const order: string[] = []
  const push = (title: string, line: string) => {
    if (!buckets.has(title)) {
      buckets.set(title, [])
      order.push(title)
    }
    buckets.get(title)!.push(line)
  }
  for (const line of lines) {
    const hit = NOTE_SECTION_RULES.find((r) => r.re.test(line))
    push(hit?.title || '其他提醒', line.replace(/^[^：:]{1,12}[：:]\s*/, ''))
  }
  return order.map((title) => ({ title, lines: buckets.get(title)! }))
}

export type DietPrincipleCard = {
  key: string
  title: string
  body: string
  tone:
    | 'salt'
    | 'sugar'
    | 'oil'
    | 'veg'
    | 'staple'
    | 'protein'
    | 'water'
    | 'meal'
    | 'other'
}

/**
 * 按内容动态匹配 2 字分类标签（顺序即优先级，首条命中即停）：
 * 低盐 / 控糖 / 控油 / 多蔬 / 主食 / 要点
 */
const PRINCIPLE_RULES: Array<{
  tone: DietPrincipleCard['tone']
  title: string
  re: RegExp
}> = [
  { tone: 'salt', title: '低盐', re: /盐|钠|腌|酱菜|咸/ },
  // 烹调油须先于控糖，避免 B 端误标「控糖：…烹调油…」仍显示控糖
  { tone: 'oil', title: '控油', re: /烹调油|食用油|少油|控油|油炸|肥腻|煎炸|用油|油脂|每日.{0,8}油\s*\d/ },
  { tone: 'sugar', title: '控糖', re: /精制糖|添加糖|含糖|升糖|控糖|甜食|血糖|蔗糖|果糖/ },
  { tone: 'veg', title: '多蔬', re: /蔬菜|水果|绿叶|多蔬|果蔬|蔬果/ },
  { tone: 'staple', title: '主食', re: /杂粮|主食|粥|粗粮|全谷|精米|白面|米饭|面食/ },
  { tone: 'protein', title: '要点', re: /蛋白|鱼|豆|瘦肉|蛋/ },
  { tone: 'water', title: '要点', re: /饮水|喝水|水分/ },
  { tone: 'meal', title: '要点', re: /规律|宵夜|零食|少食多餐|细嚼/ },
]

const PRINCIPLE_PRIORITY: DietPrincipleCard['tone'][] = [
  'salt',
  'sugar',
  'oil',
  'veg',
  'staple',
  'protein',
  'meal',
  'water',
  'other',
]

/** 剥离已有分类前缀，避免「控糖：控糖：…」重复（兼容多种冒号） */
const PRINCIPLE_PREFIX_RE =
  /^(低盐|控糖|控油|少油|多蔬|主食|要点|优质蛋白|足量饮水|规律进餐)[：:﹕︰\s]*/

/** @deprecated 保留兼容；新 UI 用 toDietPrincipleItems */
export function toDietPrincipleCards(principles: string[]): DietPrincipleCard[] {
  return toDietPrincipleItems(principles).map((item) => ({
    key: item.key,
    title: item.title,
    body: item.body,
    tone: item.tone,
  }))
}

export type DietPrincipleItem = {
  key: string
  title: string
  body: string
  /** 展示用完整短句，不截断 */
  label: string
  tone: DietPrincipleCard['tone']
}

/** 原则清单：每条提炼「标题：要点」，完整展示不截断 */
export function toDietPrincipleItems(principles: string[]): DietPrincipleItem[] {
  const used = new Set<string>()
  const items: DietPrincipleItem[] = []
  principles.forEach((raw, i) => {
    const text = String(raw || '').trim()
    if (!text) return
    // 先剥已知前缀再按正文重分类，纠正 B 端误标（如「控糖：…烹调油…」）
    const stripped = text.replace(PRINCIPLE_PREFIX_RE, '').trim() || text
    const hit = PRINCIPLE_RULES.find((r) => r.re.test(stripped))
    const tone = hit?.tone || 'other'
    const title = hit?.title || '要点'
    // 正文若又以同名分类词开头（如「主食以杂粮…」），去掉以免「主食：主食以…」
    let body = stripped
    if (body.startsWith(title) && body.length > title.length) {
      const rest = body.slice(title.length).replace(/^[：:\s]+/, '').trim()
      if (rest) body = rest
    }
    const label = `${title}：${body}`
    const key = `${tone}-${i}`
    if (used.has(label)) return
    used.add(label)
    items.push({ key, title, body, label, tone })
  })
  return items.sort((a, b) => {
    const pa = PRINCIPLE_PRIORITY.indexOf(a.tone)
    const pb = PRINCIPLE_PRIORITY.indexOf(b.tone)
    return (pa < 0 ? 99 : pa) - (pb < 0 ? 99 : pb)
  })
}

/** 热量摘要精简为一行，去掉括号宏量说明 */
export function shortCalorieHint(
  hint: string,
  energyKcal?: number | null,
): string {
  const raw = String(hint || '').trim()
  const kcal =
    energyKcal && energyKcal > 0
      ? energyKcal
      : Number((raw.match(/(\d{3,4})\s*(?:千卡|大卡|kcal)/i) || [])[1] || 0) || null
  const rate = (raw.match(/每周减重\s*([\d.]+)\s*kg/i) || [])[1]
  const parts: string[] = []
  if (kcal) parts.push(`每日约 ${kcal} 千卡`)
  if (rate) parts.push(`每周减重 ${rate}kg`)
  if (parts.length) return parts.join(' · ')
  return raw
    .replace(/（[^）]*）|\([^)]*\)/g, '')
    .replace(/[，,；;].*$/, '')
    .trim() || raw
}
