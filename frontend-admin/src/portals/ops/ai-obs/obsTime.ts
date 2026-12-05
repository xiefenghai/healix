/** 默认最近 24 小时；API 使用本地 ISO 无 Z（后端 LocalDateTime）。 */
export function defaultRange(hours = 24): { from: string; to: string } {
  const to = new Date()
  const from = new Date(to.getTime() - hours * 3600_000)
  return { from: toLocalIso(from), to: toLocalIso(to) }
}

export function toLocalIso(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

export function fmtPct(v: number | null | undefined): string {
  if (v == null || Number.isNaN(v)) return '—'
  return `${(v * 100).toFixed(1)}%`
}

export function fmtNum(v: number | null | undefined): string {
  if (v == null) return '未知'
  return String(v)
}
