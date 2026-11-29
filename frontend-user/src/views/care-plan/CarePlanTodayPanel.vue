<script setup lang="ts">
import { computed } from 'vue'
import {
  CARE_PLAN_CHECKIN_STATUS_LABELS,
  CARE_PLAN_TIME_SLOT_LABELS,
  carePlanCategoryTone,
  carePlanTaskRecordLabel,
  carePlanTaskRecordPath,
  formatCarePlanLabel,
} from '../../shared/care-plan-labels'
import { exerciseHowTo } from '../../shared/exercise'

const props = defineProps<{
  tasks: any[]
  dayOffset: 0 | 1
  todayDone: number
  todayTotal: number
  busyId: string | null
}>()

const emit = defineEmits<{
  switchDay: [offset: 0 | 1]
  checkin: [taskId: string, status: string]
  record: [path: string]
}>()

function pending(task: any) {
  return task.checkinStatus !== 'DONE' && task.checkinStatus !== 'SKIPPED'
}
function skipped(task: any) {
  return task.checkinStatus === 'SKIPPED'
}
function done(task: any) {
  return task.checkinStatus === 'DONE'
}

/** 未完成在前，已完成在后，同组保持原序 */
const orderedTasks = computed(() => {
  const pend = props.tasks.filter((t) => pending(t) || skipped(t))
  const fin = props.tasks.filter((t) => done(t))
  return [...pend, ...fin]
})

const progressPct = computed(() => {
  if (!props.todayTotal) return 0
  return Math.min(100, Math.round((props.todayDone / props.todayTotal) * 100))
})

function slotLabel(task: any) {
  return formatCarePlanLabel(CARE_PLAN_TIME_SLOT_LABELS, task.timeSlot) || ''
}

function detailText(task: any) {
  return exerciseHowTo(task.title) || ''
}

function iconTone(task: any) {
  if (done(task)) return 'done'
  const ref = String(task.metricRef || '').toUpperCase()
  const code = String(task.taskCode || '').toUpperCase()
  const title = String(task.title || '')
  if (ref === 'WEIGHT' || code === 'WEIGHT_LOG' || /体重|体脂/.test(title)) return 'weight'
  if (ref === 'BLOOD_PRESSURE' || ref.startsWith('BLOOD_PRESSURE') || code === 'BP_HOME' || /血压/.test(title)) {
    return 'bp'
  }
  if (ref === 'BLOOD_GLUCOSE' || code === 'GLUCOSE_CHECK' || /血糖/.test(title)) return 'glucose'
  if (code === 'SLEEP_LOG' || task.category === 'SLEEP' || /睡眠|昨夜/.test(title)) return 'sleep'
  if (code === 'WATER_LOG' || task.category === 'WATER' || /饮水|喝水/.test(title)) return 'water'
  if (task.metricRef) return 'monitor'
  return carePlanCategoryTone(task.category, task.taskCode)
}

function primaryActionLabel(task: any) {
  if (carePlanTaskRecordPath(task) && !props.dayOffset) {
    const raw = carePlanTaskRecordLabel(task)
    return raw === '去测' ? '去测' : '去记录'
  }
  if (skipped(task)) return '改为完成'
  return '去打卡'
}

/** 压缩「足量饮水，每日约 3000 ml」类标题，避免单位单独折行 */
function displayTitle(task: any) {
  const raw = String(task?.title || '').trim()
  if (!raw) return raw
  return raw
    .replace(/，?\s*每日约\s*(\d+)\s*ml\b/i, '（约 $1ml）')
    .replace(/约\s*(\d+)\s*ml\b/gi, '约$1ml')
    .replace(/(\d+)\s+ml\b/gi, '$1ml')
}

function onPrimary(task: any) {
  const path = carePlanTaskRecordPath(task)
  if (path && !props.dayOffset) {
    emit('record', path)
    return
  }
  emit('checkin', task.id, 'DONE')
}
</script>

<template>
  <div class="today-panel">
    <p v-if="dayOffset === 1" class="day-hint">漏打的任务今天还能补，补打可续火苗，但不计全勤日</p>

    <!-- 今天/昨天 + 进度合并卡 -->
    <section class="progress-banner">
      <div class="pb-top">
        <div class="day-switch" role="tablist" aria-label="日期切换">
          <button type="button" :class="{ active: dayOffset === 0 }" @click="emit('switchDay', 0)">今天</button>
          <button type="button" :class="{ active: dayOffset === 1 }" @click="emit('switchDay', 1)">昨天</button>
        </div>
        <div class="pb-num">
          <template v-if="todayTotal">
            <span class="n">{{ todayDone }}</span>
            <span class="d"> / {{ todayTotal }}</span>
          </template>
          <span v-else class="d">暂无</span>
        </div>
      </div>
      <div class="pb-track" aria-hidden="true">
        <i :style="{ width: `${progressPct}%` }" />
      </div>
      <p class="pb-caption">{{ dayOffset ? '昨日任务完成进度' : '今日任务完成进度' }}</p>
    </section>

    <van-empty v-if="!tasks.length" :description="dayOffset ? '昨日无任务' : '今日暂无任务'" image-size="64" />

    <section v-else class="list-card">
      <div
        v-for="task in orderedTasks"
        :key="task.id"
        class="item"
        :class="{ done: done(task), skipped: skipped(task) }"
      >
        <span class="task-ico" :class="iconTone(task)" aria-hidden="true">
          <!-- 已完成 -->
          <svg v-if="done(task)" viewBox="0 0 24 24">
            <path d="M5 12.5l4.2 4.2L19 7" />
          </svg>
          <!-- 运动 -->
          <svg v-else-if="iconTone(task) === 'exercise'" viewBox="0 0 24 24" fill="none">
            <circle cx="13.5" cy="4.2" r="2" stroke="currentColor" stroke-width="1.7" />
            <path
              d="M8.5 21l1.2-5.2 2.2 2.1V22h1.9v-5.8l-2.1-2 .6-3.1c1.3 1.4 3.2 2.3 5.3 2.3v-1.9c-1.8 0-3.3-.9-4.1-2.2l-.9-1.5c-.3-.5-.9-.9-1.5-.9-.3 0-.5 0-.8.1L5.8 9.2v4.5h1.9v-3.2l1.7-.7-1.6 7.9-4.5-.9-.4 1.9 6.4 1.3z"
              stroke="currentColor"
              stroke-width="1.5"
              stroke-linejoin="round"
            />
          </svg>
          <!-- 饮食 -->
          <svg v-else-if="iconTone(task) === 'diet'" viewBox="0 0 24 24" fill="none">
            <path d="M6 3v8M9 3v8M6 7h3M7.5 11v10" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
            <path
              d="M16 3c-1.6 0-2.5 1.5-2.5 3.5S15 10 16 10v11M16 3c1.4 0 2.5 1.5 2.5 3.5S17.5 10 16 10"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linecap="round"
            />
          </svg>
          <!-- 饮水 -->
          <svg v-else-if="iconTone(task) === 'water'" viewBox="0 0 24 24" fill="none">
            <path
              d="M12 3.5C9.4 7.2 7.5 10 7.5 13a4.5 4.5 0 009 0c0-3-1.9-5.8-4.5-9.5z"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linejoin="round"
            />
          </svg>
          <!-- 血压 -->
          <svg v-else-if="iconTone(task) === 'bp' || iconTone(task) === 'monitor'" viewBox="0 0 24 24" fill="none">
            <rect x="4" y="6" width="16" height="12" rx="2.5" stroke="currentColor" stroke-width="1.7" />
            <path d="M4 12h16" stroke="currentColor" stroke-width="1.7" />
            <path d="M8 9.5h.01M12 9.5h.01M16 9.5h.01" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" />
          </svg>
          <!-- 血糖 -->
          <svg v-else-if="iconTone(task) === 'glucose'" viewBox="0 0 24 24" fill="none">
            <path
              d="M12 3.5C9.4 7.2 7.5 10 7.5 13a4.5 4.5 0 009 0c0-3-1.9-5.8-4.5-9.5z"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linejoin="round"
            />
            <path d="M12 11v4M10 13h4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
          </svg>
          <!-- 体重 -->
          <svg v-else-if="iconTone(task) === 'weight'" viewBox="0 0 24 24" fill="none">
            <rect x="4.5" y="5" width="15" height="14" rx="2.5" stroke="currentColor" stroke-width="1.7" />
            <circle cx="12" cy="12" r="3.2" stroke="currentColor" stroke-width="1.7" />
            <path d="M12 12l2.2-1.6" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
          </svg>
          <!-- 睡眠：月亮 -->
          <svg v-else-if="iconTone(task) === 'sleep'" viewBox="0 0 24 24" fill="none">
            <path
              d="M20 13.2A7.8 7.8 0 019.8 4 7.5 7.5 0 0012 18.5 7.7 7.7 0 0020 13.2z"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linejoin="round"
            />
          </svg>
          <!-- 心情 -->
          <svg v-else-if="iconTone(task) === 'mood'" viewBox="0 0 24 24" fill="none">
            <circle cx="12" cy="12" r="8" stroke="currentColor" stroke-width="1.7" />
            <circle cx="9" cy="10.5" r="1.1" fill="currentColor" />
            <circle cx="15" cy="10.5" r="1.1" fill="currentColor" />
            <path
              d="M8.5 14.2c1.1 1.4 2.6 2.1 3.5 2.1s2.4-.7 3.5-2.1"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linecap="round"
            />
          </svg>
          <!-- 用药 -->
          <svg v-else-if="iconTone(task) === 'med'" viewBox="0 0 24 24" fill="none">
            <rect x="7.2" y="3.5" width="9.6" height="17" rx="4.8" stroke="currentColor" stroke-width="1.7" />
            <path d="M7.2 12h9.6" stroke="currentColor" stroke-width="1.7" />
          </svg>
          <!-- 默认 -->
          <svg v-else viewBox="0 0 24 24" fill="none">
            <rect x="5" y="4" width="14" height="16" rx="2.5" stroke="currentColor" stroke-width="1.7" />
            <path d="M8.5 9h7M8.5 12.5h7M8.5 16h4.5" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
          </svg>
        </span>

        <div class="item-main">
          <strong>{{ displayTitle(task) }}</strong>
          <p v-if="slotLabel(task)" class="slot">{{ slotLabel(task) }}</p>
          <p v-if="detailText(task)" class="detail">{{ detailText(task) }}</p>
          <p v-else-if="skipped(task)" class="detail">
            {{ formatCarePlanLabel(CARE_PLAN_CHECKIN_STATUS_LABELS, task.checkinStatus) }}
          </p>
        </div>

        <div class="item-actions" :class="{ done: done(task) }">
          <span v-if="done(task)" class="done-pill">✓ 已完成</span>
          <template v-else>
            <button
              v-if="pending(task)"
              type="button"
              class="btn-skip"
              :disabled="!!busyId"
              @click="emit('checkin', task.id, 'SKIPPED')"
            >
              跳过
            </button>
            <span v-else class="btn-skip-ph" aria-hidden="true" />
            <button type="button" class="btn-go" :disabled="busyId === task.id" @click="onPrimary(task)">
              {{ primaryActionLabel(task) }}
            </button>
          </template>
        </div>
      </div>
    </section>

    <section class="tip">
      <span class="tip-ico" aria-hidden="true">
        <svg viewBox="0 0 24 24">
          <path
            d="M9 18h6M10 21h4M12 3a6 6 0 00-3.5 10.8c.9.7 1.5 1.7 1.5 2.7h4c0-1 .6-2 1.5-2.7A6 6 0 0012 3z"
          />
        </svg>
      </span>
      <div>
        <strong>小贴士</strong>
        <p>先完成容易的一项，保持节奏比一次做完更重要。</p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.today-panel {
  padding-bottom: calc(32px + env(safe-area-inset-bottom, 0px));
}
.day-hint {
  margin: 10px 16px 0;
  font-size: 12px;
  color: #b45309;
  line-height: 1.4;
}

/* —— 今天/昨天 + 进度合并 —— */
.progress-banner {
  margin: 12px 16px 0;
  padding: 12px 14px;
  border-radius: 14px;
  background: linear-gradient(135deg, #ebf9f3 0%, #f2f9f6 100%);
  border: 1px solid rgba(16, 185, 129, 0.16);
  box-sizing: border-box;
}
.pb-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.day-switch {
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.85);
  box-shadow: inset 0 0 0 1px rgba(16, 185, 129, 0.12);
}
.day-switch button {
  border: 0;
  background: transparent;
  color: #86909c;
  font-size: 12px;
  font-weight: 600;
  padding: 5px 12px;
  border-radius: 999px;
  font-family: inherit;
  cursor: pointer;
  line-height: 1.2;
}
.day-switch button.active {
  background: #10b981;
  color: #fff;
  box-shadow: 0 2px 6px rgba(16, 185, 129, 0.28);
}
.pb-num {
  flex: none;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.pb-num .n {
  font-size: 20px;
  font-weight: 700;
  color: #059669;
}
.pb-num .d {
  font-size: 13px;
  font-weight: 600;
  color: #86efac;
}
.pb-track {
  margin-top: 10px;
  height: 4px;
  border-radius: 999px;
  background: rgba(16, 185, 129, 0.16);
  overflow: hidden;
}
.pb-track i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #34d399, #10b981);
  transition: width 0.35s ease;
}
.pb-caption {
  margin: 8px 0 0;
  font-size: 12px;
  font-weight: 600;
  color: #059669;
}

/* —— 任务列表 —— */
.list-card {
  margin: 12px 16px 0;
  padding: 2px 12px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
}
.item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px solid #f8fafc;
  min-height: 52px;
  box-sizing: border-box;
}
.item:last-child {
  border-bottom: 0;
}
.item.done .item-main strong {
  color: #94a3b8;
  font-weight: 600;
}

/* 36×36 浅色底衬 + 主题色线图标 */
.task-ico {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  color: #64748b;
  background: rgba(100, 116, 139, 0.12);
  align-self: center;
}
.task-ico svg {
  width: 18px;
  height: 18px;
  display: block;
}
.task-ico.done {
  background: #10b981;
  color: #fff;
}
.task-ico.done svg {
  fill: none;
  stroke: currentColor;
  stroke-width: 2.4;
  stroke-linecap: round;
  stroke-linejoin: round;
  width: 16px;
  height: 16px;
}
.task-ico.exercise {
  background: rgba(16, 185, 129, 0.15);
  color: #10b981;
}
.task-ico.diet {
  background: rgba(234, 88, 12, 0.12);
  color: #ea580c;
}
.task-ico.water {
  background: rgba(22, 119, 255, 0.12);
  color: #1677ff;
}
.task-ico.bp,
.task-ico.monitor {
  background: rgba(37, 99, 235, 0.12);
  color: #2563eb;
}
.task-ico.glucose {
  background: rgba(14, 165, 233, 0.14);
  color: #0284c7;
}
.task-ico.weight {
  background: rgba(13, 148, 136, 0.14);
  color: #0d9488;
}
.task-ico.sleep {
  background: rgba(99, 102, 241, 0.14);
  color: #6366f1;
}
.task-ico.mood {
  background: rgba(219, 39, 119, 0.12);
  color: #db2777;
}
.task-ico.med {
  background: rgba(124, 58, 237, 0.12);
  color: #7c3aed;
}
.task-ico.other {
  background: rgba(100, 116, 139, 0.12);
  color: #64748b;
}

.item-main {
  min-width: 0;
  flex: 1;
}
.item-main strong {
  display: block;
  font-size: 14px;
  font-weight: 600;
  color: #1d2129;
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.slot {
  margin: 2px 0 0;
  font-size: 12px;
  color: #86909c;
  line-height: 1.3;
}
.detail {
  margin: 2px 0 0;
  font-size: 11px;
  color: #c9cdd4;
  line-height: 1.35;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  overflow: hidden;
}

/* 右侧：跳过 | 去记录 横向并排；按钮定宽保证竖线对齐 */
.item-actions {
  flex: none;
  display: grid;
  grid-template-columns: 28px 60px;
  align-items: center;
  justify-items: stretch;
  column-gap: 10px;
  align-self: center;
}
.item-actions.done {
  display: flex;
  justify-content: flex-end;
  grid-template-columns: none;
}
.done-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 4px 10px;
  border-radius: 999px;
  background: #ecfdf5;
  color: #059669;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}
.btn-skip,
.btn-skip-ph {
  border: 0;
  background: transparent;
  padding: 0;
  color: #86909c;
  font-size: 12px;
  font-weight: 500;
  font-family: inherit;
  line-height: 1.2;
  cursor: pointer;
  white-space: nowrap;
  text-align: left;
  width: 28px;
}
.btn-skip-ph {
  visibility: hidden;
  pointer-events: none;
}
.btn-skip:disabled {
  opacity: 0.5;
}
.btn-go {
  box-sizing: border-box;
  width: 60px;
  border: 0;
  padding: 4px 0;
  border-radius: 999px;
  background: #e8f3ff;
  color: #1677ff;
  font-size: 12px;
  font-weight: 600;
  font-family: inherit;
  white-space: nowrap;
  line-height: 1.2;
  cursor: pointer;
  text-align: center;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
.btn-go:disabled {
  opacity: 0.55;
}

.tip {
  margin: 12px 16px 0;
  padding: 12px 14px;
  border-radius: 14px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  display: flex;
  gap: 10px;
  align-items: flex-start;
}
.tip-ico {
  width: 28px;
  height: 28px;
  border-radius: 10px;
  background: #fef3c7;
  color: #d97706;
  display: grid;
  place-items: center;
  flex: none;
}
.tip-ico svg {
  width: 16px;
  height: 16px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.tip strong {
  display: block;
  font-size: 13px;
  color: #92400e;
}
.tip p {
  margin: 2px 0 0;
  font-size: 12px;
  color: #a16207;
  line-height: 1.45;
}
:deep(.van-empty) {
  padding: 36px 0;
}
</style>
