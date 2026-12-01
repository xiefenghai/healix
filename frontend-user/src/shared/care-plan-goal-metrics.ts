/** 从方案目标长文 / 结构化目标项拆解核心指标，供执行计划「目标说明」网格展示 */

export type GoalMetric = {
  key: 'weight' | 'bp' | 'waist' | 'exercise' | 'glucose' | 'other'
  label: string
  value: string
  unit?: string
  hint?: string
}

function fmtNum(n: number) {
  if (!Number.isFinite(n)) return ''
  const r = Math.round(n * 10) / 10
  return Number.isInteger(r) ? String(r) : String(r)
}

function metricKeyOf(item: any): string {
  return String(item?.metric || item?.goalCategory || '')
    .toUpperCase()
    .replace('BLOOD_PRESSURE', 'BP')
    .replace('BLOOD_GLUCOSE', 'FPG')
}

/** 与方案总览 / 方案目标同源：优先结构化 phaseGoals.items */
export function metricsFromGoalItems(items: any[]): GoalMetric[] {
  const list = Array.isArray(items) ? items : []
  const out: GoalMetric[] = []
  const seen = new Set<string>()

  for (const item of list) {
    if (!item || typeof item !== 'object') continue
    const m = metricKeyOf(item)
    const name = String(item?.goalName || item?.display || '')
    const unit = String(item?.unit || item?.metricSpec?.unit || '').trim()
    const baseline = Number(item?.baseline ?? item?.metricSpec?.baselineValue)
    const target = Number(item?.target ?? item?.metricSpec?.targetValue)
    const min = Number(item?.min ?? item?.metricSpec?.targetMin)
    const max = Number(item?.max ?? item?.metricSpec?.targetMax)
    const sysMax = Number(item?.sysMax ?? item?.metricSpec?.sysMax)
    const diaMax = Number(item?.diaMax ?? item?.metricSpec?.diaMax)
    const blob = [
      name,
      item?.targetText,
      item?.metricSpec?.targetText,
      item?.display,
      item?.evidence,
    ]
      .map((x) => String(x || ''))
      .join(' ')

    if ((m === 'WEIGHT' || /体重|BMI/.test(name)) && !seen.has('weight')) {
      if (Number.isFinite(target)) {
        seen.add('weight')
        out.push({
          key: 'weight',
          label: '体重目标',
          value: fmtNum(target),
          unit: unit || 'kg',
          hint: Number.isFinite(baseline)
            ? `阶段 ${fmtNum(baseline)} → ${fmtNum(target)} kg`
            : '稳步减至目标体重',
        })
        continue
      }
      if (Number.isFinite(min) && Number.isFinite(max)) {
        seen.add('weight')
        out.push({
          key: 'weight',
          label: '体重目标',
          value: `${fmtNum(min)}–${fmtNum(max)}`,
          unit: unit || 'kg',
          hint: '阶段目标区间',
        })
        continue
      }
    }

    if ((m === 'BP' || /血压/.test(name)) && !seen.has('bp')) {
      let sys = ''
      let dia = ''
      if (Number.isFinite(sysMax) && Number.isFinite(diaMax)) {
        sys = fmtNum(sysMax)
        dia = fmtNum(diaMax)
      } else {
        const hit = blob.match(/(\d{2,3})\s*[/／]\s*(\d{2,3})/)
        if (hit) {
          sys = hit[1]
          dia = hit[2]
        }
      }
      if (sys && dia) {
        seen.add('bp')
        out.push({
          key: 'bp',
          label: '血压目标',
          value: `< ${sys}/${dia}`,
          unit: 'mmHg',
          hint: '控制在该值以下',
        })
        continue
      }
    }

    if ((m === 'FPG' || m === 'HBA1C' || /血糖|糖化|空腹/.test(name)) && !seen.has('glucose')) {
      const u = unit || (m === 'HBA1C' ? '%' : 'mmol/L')
      const n = Number.isFinite(target) ? target : Number.isFinite(max) ? max : NaN
      if (Number.isFinite(n)) {
        seen.add('glucose')
        out.push({
          key: 'glucose',
          label: '血糖目标',
          value: fmtNum(n),
          unit: u,
          hint: '空腹参考',
        })
      }
    }
  }

  return out.slice(0, 4)
}

/** 结构化目标优先；缺项再用摘要文案补齐，避免同一方案内数值打架 */
export function resolveGoalMetrics(items: any[] | null | undefined, rawText: string): GoalMetric[] {
  const fromItems = metricsFromGoalItems(items || [])
  if (!fromItems.length) return parseGoalMetrics(rawText)
  const keys = new Set(fromItems.map((m) => m.key))
  const extras = parseGoalMetrics(rawText).filter((m) => !keys.has(m.key))
  return [...fromItems, ...extras].slice(0, 4)
}

/**
 * 用结构化 phaseGoals 校正叙述文案中的体重/血压靶值，
 * 避免运动计划「降至约84kg」与总览「目标70kg」打架。
 */
export function alignGoalNarrative(raw: string, items: any[] | null | undefined): string {
  let text = String(raw || '').trim()
  if (!text) return ''
  const fromItems = metricsFromGoalItems(items || [])
  const fromText = parseGoalMetrics(text)
  const weight = fromItems.find((m) => m.key === 'weight') || fromText.find((m) => m.key === 'weight')
  const bp = fromItems.find((m) => m.key === 'bp') || fromText.find((m) => m.key === 'bp')

  if (weight?.value && !/[–-]/.test(weight.value)) {
    const w = weight.value
    text = text.replace(
      /(降至|减至|降到|减到)\s*约?\s*\d+(?:\.\d+)?\s*kg/gi,
      `$1约${w}kg`,
    )
    text = text.replace(
      /(体重从\s*约?\s*\d+(?:\.\d+)?\s*kg\s*(?:降至|减至|降到|减到)\s*)约?\s*\d+(?:\.\d+)?\s*kg/gi,
      `$1约${w}kg`,
    )
    text = text.replace(
      /(体重(?:目标|控制在)?\s*)约?\s*\d+(?:\.\d+)?\s*kg/gi,
      `$1约${w}kg`,
    )
  }

  if (bp?.value) {
    const nums = bp.value.replace(/[^\d/]/g, '')
    if (/^\d{2,3}\/\d{2,3}$/.test(nums)) {
      text = text.replace(
        /(家庭血压|血压目标|血压控制|血压)([^0-9]{0,16})<?\s*\d{2,3}\s*[/／]\s*\d{2,3}/gi,
        `$1$2<${nums}`,
      )
    }
  }

  return text
}

export function parseGoalMetrics(raw: string): GoalMetric[] {
  const text = String(raw || '').trim()
  if (!text) return []
  const out: GoalMetric[] = []

  // 体重：多处「降至 xx kg」时取最小终值，避免误用阶段中间值（如 84 vs 70）
  const weightHits = [
    ...text.matchAll(/(?:降至|减至|降到|减到)\s*约?\s*(\d+(?:\.\d+)?)\s*kg/gi),
  ].map((m) => Number(m[1]))
  const weightFrom =
    text.match(/体重从\s*\d+(?:\.\d+)?\s*kg\s*(?:降至|减至|降到|减到)\s*约?\s*(\d+(?:\.\d+)?)\s*kg/i) ||
    text.match(/体重(?:目标|控制在)?\s*约?\s*(\d+(?:\.\d+)?)\s*kg/i)
  const weightNums = weightHits.filter((n) => Number.isFinite(n))
  if (weightFrom?.[1]) weightNums.push(Number(weightFrom[1]))
  const weightTarget = weightNums.length ? Math.min(...weightNums) : NaN
  if (Number.isFinite(weightTarget)) {
    const weekly = text.match(/每周(?:约)?(?:减重|减)\s*约?\s*([\d.]+)\s*kg/i)
    out.push({
      key: 'weight',
      label: '体重目标',
      value: fmtNum(weightTarget),
      unit: 'kg',
      hint: weekly ? `每周约减 ${weekly[1]}kg` : '稳步减至目标体重',
    })
  }

  // 血压：优先「家庭血压 / 目标 <130/80」；避免误抓病史里的 140/90
  const bp =
    text.match(/(?:家庭血压|血压目标|血压控制)[^0-9]{0,16}<?\s*(\d{2,3})\s*[/／]\s*(\d{2,3})\s*(?:mmHg)?/i) ||
    text.match(/血压[^0-9]{0,12}<\s*(\d{2,3})\s*[/／]\s*(\d{2,3})\s*(?:mmHg)?/i) ||
    text.match(/<\s*(\d{2,3})\s*[/／]\s*(\d{2,3})\s*mmHg/i)
  if (bp) {
    out.push({
      key: 'bp',
      label: '血压目标',
      value: `< ${bp[1]}/${bp[2]}`,
      unit: 'mmHg',
      hint: '控制在该值以下',
    })
  }

  // 腰围：80 cm / 减少约 5cm（优先绝对值）
  const waistAbs =
    text.match(/腰围(?:目标|控制在|降至|减至)?[^0-9]{0,8}约?\s*(\d+(?:\.\d+)?)\s*cm/i) ||
    text.match(/腰围\s*[<>≤＜]\s*约?\s*(\d+(?:\.\d+)?)\s*cm/i)
  const waistDrop = text.match(/腰围(?:减少|缩小)\s*约?\s*(\d+(?:\.\d+)?)\s*cm/i)
  if (waistAbs) {
    out.push({
      key: 'waist',
      label: '腰围目标',
      value: waistAbs[1],
      unit: 'cm',
      hint: '控制在该值以内',
    })
  } else if (waistDrop) {
    out.push({
      key: 'waist',
      label: '腰围目标',
      value: `−${waistDrop[1]}`,
      unit: 'cm',
      hint: '较当前减少约该值',
    })
  }

  // 运动：每周 150 分钟
  const ex =
    text.match(/每周[^。；;]{0,24}?(\d{2,3})\s*分钟/i) ||
    text.match(/(\d{2,3})\s*分钟[^。；;]{0,12}(?:中等|有氧|运动)/i)
  if (ex) {
    const intensity = /中等/.test(text) ? '中等强度' : /有氧/.test(text) ? '有氧运动' : '规律运动'
    out.push({
      key: 'exercise',
      label: '运动习惯',
      value: String(ex[1]),
      unit: '分钟/周',
      hint: intensity,
    })
  }

  // 血糖（可选）
  const glu =
    text.match(/空腹血糖[^0-9]{0,8}(\d+(?:\.\d+)?)\s*[–\-～~到至]\s*(\d+(?:\.\d+)?)/i) ||
    text.match(/空腹血糖(?:目标)?\s*约?\s*(\d+(?:\.\d+)?)\s*mmol/i)
  if (glu && out.length < 4) {
    out.push({
      key: 'glucose',
      label: '血糖目标',
      value: glu[2] ? `${glu[1]}–${glu[2]}` : glu[1],
      unit: 'mmol/L',
      hint: '空腹参考区间',
    })
  }

  return out.slice(0, 4)
}
