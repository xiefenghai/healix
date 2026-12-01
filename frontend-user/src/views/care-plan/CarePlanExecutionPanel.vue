<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  CARE_PLAN_FREQUENCY_LABELS,
  CARE_PLAN_TIME_SLOT_LABELS,
  carePlanCategoryTone,
  carePlanTaskCategoryLabel,
  carePlanTaskHealthIconType,
  formatCarePlanLabel,
} from '../../shared/care-plan-labels'
import { resolveGoalMetrics } from '../../shared/care-plan-goal-metrics'
import RecordIcon from '../../shared/RecordIcon.vue'
import type { RecordIconName } from '../../shared/RecordIcon.vue'

const props = defineProps<{
  goalText?: string
  /** 与方案总览 / 方案目标同源的结构化目标 */
  goalItems?: any[]
  planTasks?: any[]
}>()

type FilterKey = 'all' | 'exercise' | 'diet' | 'monitor' | 'other'

const filter = ref<FilterKey>('all')

const tasks = computed(() => (Array.isArray(props.planTasks) ? props.planTasks : []))

const filterTabs = computed(() => {
  const counts = { exercise: 0, diet: 0, monitor: 0, other: 0 }
  for (const t of tasks.value) counts[bucketOf(t)] += 1
  return [
    { key: 'all' as const, label: '全部', count: tasks.value.length },
    { key: 'exercise' as const, label: '运动', count: counts.exercise },
    { key: 'diet' as const, label: '饮食', count: counts.diet },
    { key: 'monitor' as const, label: '监测', count: counts.monitor },
    { key: 'other' as const, label: '其它', count: counts.other },
  ].filter((t) => t.key === 'all' || t.count > 0)
})

const filteredTasks = computed(() => {
  if (filter.value === 'all') return tasks.value
  return tasks.value.filter((t) => bucketOf(t) === filter.value)
})

const goalMetrics = computed(() => resolveGoalMetrics(props.goalItems, props.goalText || ''))
const hasGoalMetrics = computed(() => goalMetrics.value.length >= 1)
/** 无法拆成网格时的兜底短句 */
const goalFallback = computed(() => {
  const raw = String(props.goalText || '').trim()
  if (!raw) return ''
  const parts = raw.split(/[。；;！!？?\n]+/).map((s) => s.trim()).filter(Boolean)
  return parts.find((p) => /\d/.test(p)) || parts[0] || raw
})

/** 与首页「记录入口 / 今日待办」同一套切图 */
function recordIconOf(task: any): RecordIconName {
  return carePlanTaskHealthIconType(task) as RecordIconName
}

/** 筛选桶：监测含血压/血糖/体重；运动含久坐起身；其余进「其它」 */
function bucketOf(task: any): Exclude<FilterKey, 'all'> {
  const icon = carePlanTaskHealthIconType(task)
  if (icon === 'blood-pressure' || icon === 'weight' || icon === 'blood-glucose') return 'monitor'
  if (icon === 'diet') return 'diet'
  if (
    icon === 'water' ||
    icon === 'sleep' ||
    icon === 'mood' ||
    icon === 'medication' ||
    icon === 'diary'
  ) {
    return 'other'
  }
  // exercise；未知项被 carePlanTaskHealthIconType 默认成 exercise，再按类目兜底
  const tone = carePlanCategoryTone(task?.category, task?.taskCode)
  const code = String(task?.taskCode || '').toUpperCase()
  const cat = String(task?.category || '').toUpperCase()
  if (
    tone === 'exercise' ||
    cat === 'EXERCISE' ||
    /SEDENTARY|STANDING|WALK|EXERCISE|SPORT|STRETCH/.test(code)
  ) {
    return 'exercise'
  }
  return 'other'
}

function subOf(task: any) {
  return [
    carePlanTaskCategoryLabel(task),
    formatCarePlanLabel(CARE_PLAN_FREQUENCY_LABELS, task?.frequency),
    formatCarePlanLabel(CARE_PLAN_TIME_SLOT_LABELS, task?.timeSlot),
  ]
    .filter(Boolean)
    .join(' · ')
}

function setFilter(key: FilterKey) {
  filter.value = key
}

watch(filterTabs, (tabs) => {
  if (!tabs.some((t) => t.key === filter.value)) filter.value = 'all'
})
</script>

<template>
  <div class="exec-panel">
    <section class="goal-card">
      <div class="goal-title">
        <span class="goal-ico" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <circle cx="12" cy="12" r="8.5" stroke="currentColor" stroke-width="1.6" />
            <circle cx="12" cy="12" r="5" stroke="currentColor" stroke-width="1.6" />
            <circle cx="12" cy="12" r="1.8" fill="currentColor" />
          </svg>
        </span>
        <span class="label">目标说明</span>
      </div>

      <div v-if="hasGoalMetrics" class="goal-grid">
        <article v-for="m in goalMetrics" :key="m.key" class="g-cell" :class="m.key">
          <span class="g-label">{{ m.label }}</span>
          <p class="g-value">
            <b>{{ m.value }}</b>
            <em v-if="m.unit">{{ m.unit }}</em>
          </p>
          <span class="g-hint">{{ m.hint || '\u00a0' }}</span>
        </article>
      </div>
      <p v-else class="goal-fallback">{{ goalFallback || '暂无目标说明' }}</p>
    </section>

    <section class="list-card">
      <div class="list-head">
        <strong>任务清单</strong>
        <span>{{ filteredTasks.length }} 项</span>
      </div>

      <div v-if="tasks.length" class="filter-tabs" role="tablist" aria-label="按类别筛选">
        <button
          v-for="tab in filterTabs"
          :key="tab.key"
          type="button"
          role="tab"
          class="ftab"
          :class="{ on: filter === tab.key }"
          :aria-selected="filter === tab.key"
          @click="setFilter(tab.key)"
        >
          {{ tab.label }}
          <em>{{ tab.count }}</em>
        </button>
      </div>

      <van-empty v-if="!tasks.length" description="暂无执行任务" image-size="56" />
      <van-empty
        v-else-if="!filteredTasks.length"
        description="该分类暂无任务"
        image-size="48"
      />
      <ul v-else class="task-list">
        <li v-for="(task, i) in filteredTasks" :key="task.id || i" class="task-row">
          <RecordIcon :name="recordIconOf(task)" :size="40" />
          <div class="tcopy">
            <strong>{{ task.title }}</strong>
            <p v-if="subOf(task)">{{ subOf(task) }}</p>
          </div>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.exec-panel {
  padding: 12px 16px calc(48px + env(safe-area-inset-bottom, 0px));
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.goal-card,
.list-card {
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 4px 20px rgba(0, 0, 0, 0.02);
  padding: 16px;
}
.goal-card {
  background: #f8fafc;
  box-shadow: none;
  border: 0;
  padding: 14px 14px 12px;
}
.goal-title {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 12px;
}
.goal-ico {
  flex: none;
  width: 18px;
  height: 18px;
  color: #0284c7;
  display: grid;
  place-items: center;
}
.goal-ico svg {
  width: 16px;
  height: 16px;
  display: block;
}
.label {
  font-size: 12px;
  font-weight: 700;
  color: #94a3b8;
}
.goal-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  align-items: stretch;
}
.g-cell {
  height: 100%;
  min-height: 92px;
  box-sizing: border-box;
  padding: 12px 10px;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 1px 4px rgba(15, 23, 42, 0.03);
  display: flex;
  flex-direction: column;
  justify-content: space-between;
}
.g-label {
  display: block;
  font-size: 11px;
  font-weight: 600;
  color: #94a3b8;
  line-height: 1.2;
}
.g-value {
  margin: 6px 0 0;
  display: flex;
  align-items: baseline;
  gap: 3px;
  line-height: 1.1;
}
.g-value b {
  font-size: 20px;
  font-weight: 800;
  color: #0f172a;
  letter-spacing: -0.03em;
}
.g-value em {
  font-style: normal;
  font-size: 11px;
  font-weight: 600;
  color: #64748b;
}
.g-hint {
  display: block;
  margin-top: auto;
  padding-top: 6px;
  font-size: 10px;
  font-weight: 500;
  color: #94a3b8;
  line-height: 1.35;
  min-height: 1.35em;
}
.g-cell.weight .g-value b {
  color: #0d9488;
}
.g-cell.bp .g-value b {
  color: #0284c7;
}
.g-cell.waist .g-value b {
  color: #7c3aed;
}
.g-cell.exercise .g-value b {
  color: #059669;
}
.g-cell.glucose .g-value b {
  color: #ea580c;
}
.goal-fallback {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.7;
  color: #334155;
}
.list-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}
.list-head strong {
  font-size: 15px;
  font-weight: 800;
  color: #0f172a;
}
.list-head span {
  font-size: 12px;
  font-weight: 600;
  color: #94a3b8;
}
.filter-tabs {
  display: flex;
  flex-wrap: nowrap; /* 窄屏禁止换行，改为横滑 */
  flex-shrink: 0;
  gap: 8px;
  margin: 0 -16px 8px;
  padding: 0 16px 4px;
  overflow-x: auto;
  overflow-y: hidden;
  white-space: nowrap;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
  -ms-overflow-style: none;
}
.filter-tabs::-webkit-scrollbar {
  display: none;
  width: 0;
  height: 0;
}
.ftab {
  flex: 0 0 auto;
  flex-shrink: 0;
  border: 0;
  border-radius: 999px;
  padding: 6px 12px;
  background: #f1f5f9;
  color: #64748b;
  font-size: 12px;
  font-weight: 700;
  font-family: inherit;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  line-height: 1.2;
  white-space: nowrap;
  -webkit-tap-highlight-color: transparent;
}
.ftab em {
  font-style: normal;
  font-weight: 600;
  opacity: 0.75;
}
.ftab.on {
  background: #ecfdf5;
  color: #059669;
}
.ftab.on em {
  opacity: 1;
}
.task-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.task-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px 0;
  border-bottom: 1px solid #f8fafc;
}
.task-row:last-child {
  border-bottom: 0;
  padding-bottom: 4px;
}
.tcopy {
  flex: 1;
  min-width: 0;
}
.tcopy strong {
  display: block;
  font-size: 15px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.35;
}
.tcopy p {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.4;
  color: #94a3b8;
}
:deep(.van-empty) {
  padding: 28px 0;
}
</style>
