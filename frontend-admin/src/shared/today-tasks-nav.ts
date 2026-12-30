/** 今日任务 → 智能驾驶舱的来回衔接。sessionStorage 保留返回入口，跨制定方案页也不丢。 */

const KEY = 'healix.todayTasks.cockpitReturn'

export function markCockpitFromTodayTasks() {
  try {
    sessionStorage.setItem(KEY, '1')
  } catch {
    /* ignore */
  }
}

export function hasCockpitTodayTasksReturn() {
  try {
    return sessionStorage.getItem(KEY) === '1'
  } catch {
    return false
  }
}

export function clearCockpitTodayTasksReturn() {
  try {
    sessionStorage.removeItem(KEY)
  } catch {
    /* ignore */
  }
}
