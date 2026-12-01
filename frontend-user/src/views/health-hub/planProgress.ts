/**
 * 本阶段方案进度：仅当有方案时点基线 B + 靶值 C + 当前值 D 才算 %。
 * 缺基线 → null（展示「监测中」），禁止伪造 0%/100%。
 */

export type PlanGoalItem = {
  metric?: string | null
  goalCategory?: string | null
  goalName?: string | null
  baseline?: number | null
  target?: number | null
  min?: number | null
  max?: number | null
  uiStatus?: string | null
  valueStatus?: string | null
  metricSpec?: {
    baselineValue?: number | null
    targetValue?: number | null
    targetMin?: number | null
    targetMax?: number | null
  } | null
}

export type PlanProgress = {
  pct: number | null
  /** 展示文案：如 60% 或 监测中 */
  label: string
  /** 距离目标还差 x%（仅有合法 pct 时） */
  remainLabel: string
  targetLabel: string
}

function num(v: unknown): number | null {
  if (v == null || v === '') return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}

export function pickPrimaryGoal(
  blob: { items?: PlanGoalItem[] | null; primaryMetric?: string | null } | null | undefined,
): PlanGoalItem | null {
  const items = blob?.items || []
  if (!items.length) return null
  const pm = String(blob?.primaryMetric || '')
    .toUpperCase()
    .replace('BLOOD_PRESSURE', 'BP')
    .replace('BLOOD_GLUCOSE', 'FPG')
  if (pm) {
    const hit = items.find((it) => {
      const m = String(it.metric || it.goalCategory || '')
        .toUpperCase()
        .replace('BLOOD_PRESSURE', 'BP')
        .replace('BLOOD_GLUCOSE', 'FPG')
      return m === pm || (pm === 'WEIGHT' && /体重/.test(String(it.goalName || '')))
    })
    if (hit) return hit
  }
  return items[0] || null
}

/** 结果型体重进度：B→C，当前 D */
export function weightProgressPct(baseline: number, target: number, current: number): number {
  if (target < baseline - 0.05) {
    const span = Math.max(0.1, baseline - target)
    const lost = Math.max(0, baseline - current)
    return Math.min(100, Math.max(0, Math.round((lost / span) * 100)))
  }
  if (target > baseline + 0.05) {
    const span = Math.max(0.1, target - baseline)
    const gained = Math.max(0, current - baseline)
    return Math.min(100, Math.max(0, Math.round((gained / span) * 100)))
  }
  // 维持：靠近基线即高分
  const drift = Math.abs(current - baseline)
  const tol = Math.max(1, Math.abs(baseline) * 0.03)
  return Math.min(100, Math.max(0, Math.round((1 - drift / (tol * 2)) * 100)))
}

export function computePlanProgress(
  item: PlanGoalItem | null,
  currentWeightKg: number | null,
): PlanProgress {
  const empty: PlanProgress = { pct: null, label: '监测中', remainLabel: '', targetLabel: '' }
  if (!item) return empty

  const needsBaseline =
    String(item.uiStatus || '').toUpperCase() === 'NEEDS_BASELINE' ||
    String(item.valueStatus || '').toUpperCase() === 'NEEDS_DATA'

  const baseline = num(item.baseline ?? item.metricSpec?.baselineValue)
  const target = num(item.target ?? item.metricSpec?.targetValue)
  const metric = String(item.metric || item.goalCategory || '')
    .toUpperCase()
    .replace('BLOOD_PRESSURE', 'BP')
    .replace('BLOOD_GLUCOSE', 'FPG')

  const targetLabel =
    target != null ? `目标 ${Number.isInteger(target) ? target : target.toFixed(1)} kg` : ''

  // 本页方案卡优先体重结果型；非体重或缺数 → 监测中
  const isWeight = metric === 'WEIGHT' || /体重/.test(String(item.goalName || ''))
  if (!isWeight) {
    return { ...empty, targetLabel }
  }
  if (needsBaseline || baseline == null || target == null || currentWeightKg == null) {
    return { ...empty, targetLabel }
  }

  const pct = weightProgressPct(baseline, target, currentWeightKg)
  const remain = Math.max(0, 100 - pct)
  return {
    pct,
    label: `${pct}%`,
    remainLabel: remain > 0 ? `距离目标还差 ${remain}%` : '已接近目标',
    targetLabel,
  }
}
