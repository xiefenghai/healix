<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api/http'
import { ymd } from '../shared/diet'
import {
  hhmm,
  INTENSITY_LABELS,
  WEEKDAY_LABELS,
  type ExerciseFlag,
  type ExerciseSession,
  type ExerciseTaskItem,
  type ExerciseToday,
  type ExerciseWeek,
} from '../shared/exercise'
import { buildWeekCalCells, WEEK_DAY_ORDER, type WeekCalCell } from './care-plan/carePlanDisplay'
import sportRunnerImg from '../assets/images/sport-runner.png'

const router = useRouter()
const today = ymd(new Date())
const loading = ref(true)
const day = ref<ExerciseToday | null>(null)
const week = ref<ExerciseWeek | null>(null)
const careExercise = ref<Record<string, unknown> | null>(null)
const contraOpen = ref(false)
const cautionOpen = ref(false)

const planState = computed(() => day.value?.planState ?? 'NONE')
const ringPct = computed(() => {
  const w = week.value
  if (!w || !w.dueCount) return 0
  return Math.min(100, Math.round((w.doneCount / w.dueCount) * 100))
})
const ringDash = computed(() => `${Math.max(0, Math.min(100, ringPct.value))} 100`)

const contraText = computed(() => (day.value?.contraindications || []).filter(Boolean).join('；'))
const cautionText = computed(() => (day.value?.precautions || []).filter(Boolean).join('；'))
const reviewHint = computed(() => String(careExercise.value?.reviewHint || '').trim())

const weekCalCells = computed(() =>
  buildWeekCalCells(Array.isArray(careExercise.value?.weeklyPlan) ? (careExercise.value!.weeklyPlan as unknown[]) : []),
)

/** 周历：补上 MM/DD 与分钟文案 */
const weekSchedule = computed(() => {
  const start = week.value?.weekStart
  const dateByCode = new Map<string, { md: string; date: string }>()
  if (start) {
    const base = new Date(`${start}T00:00:00`)
    WEEK_DAY_ORDER.forEach((code, i) => {
      const d = new Date(base)
      d.setDate(base.getDate() + i)
      dateByCode.set(code, {
        date: ymd(d),
        md: `${d.getMonth() + 1}/${d.getDate()}`,
      })
    })
  }
  const cells: WeekCalCell[] =
    weekCalCells.value.length > 0
      ? weekCalCells.value
      : WEEK_DAY_ORDER.map((code, i) => {
          const dayRow = week.value?.days?.[i]
          const min = dayRow?.totalMin || 0
          return {
            code,
            label: WEEKDAY_LABELS[i] || code,
            text: min > 0 ? `${min}分钟` : '休息',
            duration: min > 0 ? `${min}′` : '—',
            activity: min > 0 ? '运动' : '休息',
            tone: min > 0 ? ('on' as const) : ('off' as const),
            today: dayRow?.date === today,
          }
        })
  const mapped = cells.map((c) => {
    const meta = dateByCode.get(c.code)
    const num = String(c.duration || '').replace(/[^\d]/g, '')
    const durationText = num ? `${num}分钟` : c.activity === '休息' ? '休息' : '—'
    return {
      ...c,
      md: meta?.md || '',
      date: meta?.date || '',
      durationText,
      isToday: c.today || meta?.date === today,
    }
  })
  // 工作日 5 列均分，保证周一/周五距卡片左右边距对称
  const weekdays = mapped.filter((c) =>
    (WEEK_DAY_ORDER.slice(0, 5) as readonly string[]).includes(c.code),
  )
  return weekdays.length === 5 ? weekdays : mapped
})

function taskDone(t: ExerciseTaskItem) {
  return t.checkinStatus === 'DONE'
}

function taskMeta(t: ExerciseTaskItem) {
  const intensity = INTENSITY_LABELS[t.intensity] || t.intensity
  return `目标 ${t.targetMin}分钟 · ${intensity} · 已累计 ${t.doneMin}分钟`
}

function taskIcon(t: ExerciseTaskItem): 'walk' | 'strength' | 'bike' | 'stretch' | 'generic' {
  const blob = `${t.title || ''} ${t.typeName || ''} ${t.typeCode || ''} ${t.category || ''}`.toUpperCase()
  if (/WALK|步行|散步|快走|慢跑|跑步/.test(blob)) return 'walk'
  if (/BIKE|CYCL|骑/.test(blob)) return 'bike'
  if (/STRETCH|YOGA|TAI|拉伸|柔韧|太极|瑜伽/.test(blob)) return 'stretch'
  if (/STRENGTH|RESIST|力量|抗阻|哑铃|弹力/.test(blob)) return 'strength'
  if (t.category === 'RESISTANCE') return 'strength'
  if (t.category === 'FLEXIBILITY' || t.category === 'BALANCE') return 'stretch'
  if (t.category === 'AEROBIC') return 'walk'
  return 'generic'
}

function flagClass(f: ExerciseFlag) {
  return f.level === 'RED' ? 'red' : f.level === 'YELLOW' ? 'yellow' : 'info'
}

async function load() {
  loading.value = true
  try {
    const [d, w, care] = await Promise.all([
      api<{ data: ExerciseToday }>('/api/c/v1/me/exercise/today'),
      api<{ data: ExerciseWeek }>('/api/c/v1/me/exercise/week'),
      api<{ data: any }>('/api/c/v1/me/care-plan').catch(() => null),
    ])
    day.value = d.data
    week.value = w.data
    const ex = care?.data?.activeVersion?.exercise
    careExercise.value = ex && typeof ex === 'object' ? ex : null
  } catch (e) {
    showToast(e instanceof Error ? e.message : '加载失败')
  } finally {
    loading.value = false
  }
}

function recordTask(t: ExerciseTaskItem) {
  router.push({
    path: '/exercise/add',
    query: {
      taskId: t.taskId,
      typeCode: t.typeCode || undefined,
      durationMin: String(Math.max(1, t.targetMin - t.doneMin)),
      intensity: t.intensity,
    },
  })
}

function openSession(s: ExerciseSession) {
  router.push({ path: '/exercise/add', query: { id: s.id } })
}

function goAdd() {
  router.push('/exercise/add')
}

onMounted(load)
</script>

<template>
  <div class="page">
    <van-nav-bar title="运动记录" left-arrow fixed placeholder :border="false" @click-left="router.back()">
      <template #right>
        <button type="button" class="nav-icon" aria-label="手动记录运动" @click="goAdd">
          <van-icon name="plus" size="20" />
        </button>
      </template>
    </van-nav-bar>

    <van-loading v-if="loading && !day" vertical class="loading">加载中</van-loading>

    <template v-else-if="day && week">
      <!-- 2. 顶部概览卡 -->
      <section class="summary-card">
        <div class="summary-main">
          <div class="ring-wrap" aria-hidden="true">
            <svg class="ring-svg" viewBox="0 0 68 68" width="68" height="68" focusable="false">
              <circle cx="34" cy="34" r="28" fill="none" stroke="#E2EFEA" stroke-width="6" />
              <circle
                cx="34"
                cy="34"
                r="28"
                fill="none"
                stroke="#10B981"
                stroke-width="6"
                stroke-linecap="round"
                pathLength="100"
                :stroke-dasharray="ringDash"
                transform="rotate(-90 34 34)"
                :opacity="planState === 'ACTIVE' && week.dueCount ? 1 : 0.45"
              />
            </svg>
            <div class="ring-label">
              <p class="ring-num">
                <template v-if="week.dueCount">
                  <span class="n">{{ week.doneCount }}</span>
                  <span class="d">/{{ week.dueCount }}</span>
                  <span class="u">次</span>
                </template>
                <span v-else class="n muted">—</span>
              </p>
              <p class="ring-cap">本周计划</p>
            </div>
          </div>

          <div class="stat-box">
            <div class="stat">
              <span>本周运动</span>
              <strong>
                {{ week.activeMin }}<template v-if="week.weeklyActiveMinTarget">/{{ week.weeklyActiveMinTarget }}</template>
              </strong>
              <em>分钟</em>
            </div>
            <div class="stat split">
              <span>本周达标</span>
              <strong>{{ week.totalMin }}</strong>
              <em>分钟</em>
            </div>
          </div>
        </div>

        <!-- 右侧跑步插画：正式切图替换 sport-runner.png 即可 -->
        <div class="hero-art" aria-hidden="true">
          <img
            :src="sportRunnerImg"
            alt=""
            class="runner-illustration"
            width="96"
            height="96"
          />
        </div>
      </section>

      <!-- 3. 今日运动计划 -->
      <section class="block">
        <div class="block-head">
          <div class="block-title">
            <i class="bar" aria-hidden="true" />
            <strong>今日运动计划</strong>
          </div>
          <button type="button" class="task-count" @click="goAdd">
            今日任务 {{ day.tasks.length }} 项
            <span aria-hidden="true">›</span>
          </button>
        </div>

        <p v-if="planState === 'EXPIRED'" class="notice">运动计划已到期，请联系健管师更新。您仍可以记录运动。</p>
        <p v-else-if="planState === 'NONE'" class="notice">暂无运动计划，可以先自由记录运动。</p>
        <p v-else-if="!day.tasks.length" class="empty-line">今天没有运动任务，适当活动即可。</p>

        <div
          v-for="t in day.tasks"
          :key="t.taskId"
          class="task-card"
          :class="{ done: taskDone(t) }"
        >
          <span class="task-ico" :data-kind="taskIcon(t)" aria-hidden="true">
            <svg v-if="taskIcon(t) === 'walk'" viewBox="0 0 24 24" fill="none">
              <circle cx="13.5" cy="4.2" r="2.1" stroke="currentColor" stroke-width="1.7" />
              <path
                d="M8.2 21l1.3-5.4 2.3 2.2V22h2v-6l-2.2-2.1.6-3.2c1.3 1.4 3.2 2.3 5.3 2.3v-2c-1.8 0-3.3-.9-4.1-2.2l-.9-1.5c-.3-.5-.9-.9-1.5-.9l-5.2 2.2v4.6h2v-3.2l1.8-.7-1.7 8.1-4.6-.9-.4 1.9 6.5 1.3z"
                stroke="currentColor"
                stroke-width="1.5"
                stroke-linejoin="round"
              />
            </svg>
            <svg v-else-if="taskIcon(t) === 'strength'" viewBox="0 0 24 24" fill="none">
              <path
                d="M4 9.5v5M7 8v8M17 8v8M20 9.5v5M7 12h10M4 12H2.5M20 12h1.5"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linecap="round"
              />
            </svg>
            <svg v-else-if="taskIcon(t) === 'bike'" viewBox="0 0 24 24" fill="none">
              <circle cx="6.5" cy="15.5" r="3.2" stroke="currentColor" stroke-width="1.7" />
              <circle cx="17.5" cy="15.5" r="3.2" stroke="currentColor" stroke-width="1.7" />
              <path d="M6.5 15.5l4-7h3l4 7M10.5 8.5h4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
            </svg>
            <svg v-else-if="taskIcon(t) === 'stretch'" viewBox="0 0 24 24" fill="none">
              <circle cx="12" cy="5" r="2" stroke="currentColor" stroke-width="1.7" />
              <path d="M12 8v5M9 22l3-9 3 9M7 12h10" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
            </svg>
            <svg v-else viewBox="0 0 24 24" fill="none">
              <circle cx="12" cy="12" r="8" stroke="currentColor" stroke-width="1.7" />
              <path d="M12 8v4l2.5 2.5" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
            </svg>
          </span>

          <div class="task-main">
            <strong>{{ t.title }}</strong>
            <p class="task-meta">
              <van-icon name="clock-o" size="12" />
              {{ taskMeta(t) }}
            </p>
          </div>

          <span v-if="taskDone(t)" class="btn-done">
            <van-icon name="success" size="12" />
            已完成
          </span>
          <button v-else type="button" class="btn-go" @click="recordTask(t)">
            <span class="play" aria-hidden="true">▶</span>
            去执行
          </button>
        </div>

        <!-- 4. 禁忌 / 注意事项 -->
        <div v-if="contraText || cautionText" class="advise">
          <button
            v-if="contraText"
            type="button"
            class="advise-card warn"
            @click="contraOpen = !contraOpen"
          >
            <span class="advise-ico" aria-hidden="true">!</span>
            <div class="advise-body">
              <strong>运动禁忌</strong>
              <p :class="{ clamp2: !contraOpen }">{{ contraText }}</p>
            </div>
            <van-icon :name="contraOpen ? 'arrow-up' : 'arrow-down'" class="advise-arrow" />
          </button>

          <button
            v-if="cautionText"
            type="button"
            class="advise-card tip"
            @click="cautionOpen = !cautionOpen"
          >
            <span class="advise-ico tip-ico" aria-hidden="true">
              <svg viewBox="0 0 24 24">
                <path
                  d="M9 18h6M10 21h4M12 3a6 6 0 00-3.5 10.8c.9.7 1.5 1.7 1.5 2.7h4c0-1 .6-2 1.5-2.7A6 6 0 0012 3z"
                />
              </svg>
            </span>
            <div class="advise-body">
              <strong>注意事项</strong>
              <p :class="{ clamp2: !cautionOpen }">{{ cautionText }}</p>
            </div>
            <van-icon :name="cautionOpen ? 'arrow-up' : 'arrow-down'" class="advise-arrow" />
          </button>
        </div>
      </section>

      <!-- 5. 本周运动安排 -->
      <section v-if="weekSchedule.length" class="block">
        <div class="block-head">
          <div class="block-title">
            <i class="bar" aria-hidden="true" />
            <strong>本周运动安排</strong>
          </div>
        </div>
        <div class="week-card">
          <div
            class="week-scroll"
            :class="{ 'cols-5': weekSchedule.length === 5 }"
          >
            <div
              v-for="cell in weekSchedule"
              :key="cell.code"
              class="day-pill"
              :class="{ today: cell.isToday }"
            >
              <span class="wd">周{{ cell.label }}</span>
              <span v-if="cell.md" class="md">{{ cell.md }}</span>
              <span class="act">{{ cell.activity || '休息' }}</span>
              <span class="dur">{{ cell.durationText }}</span>
            </div>
          </div>
        </div>
      </section>

      <!-- 今日记录（保留原能力） -->
      <section v-if="day.sessions.length" class="block">
        <div class="block-head">
          <div class="block-title">
            <i class="bar" aria-hidden="true" />
            <strong>今日记录</strong>
          </div>
        </div>
        <div class="session-list">
          <button
            v-for="s in day.sessions"
            :key="s.id"
            type="button"
            class="session-row"
            @click="openSession(s)"
          >
            <div class="session-main">
              <strong>{{ s.typeName }}</strong>
              <span>{{ hhmm(s.startedAt) }} · {{ s.durationMin }} 分钟 · {{ INTENSITY_LABELS[s.intensity] }}</span>
            </div>
            <van-icon name="arrow" />
            <p
              v-for="f in s.flags.filter((x) => x.level !== 'INFO')"
              :key="f.code"
              class="flag"
              :class="flagClass(f)"
            >
              {{ f.message }}
            </p>
            <p v-if="s.recordedByStaff" class="staff-note">健管师代录 · 不可修改</p>
          </button>
        </div>
      </section>

      <!-- 6. 复诊提示 -->
      <button
        v-if="reviewHint"
        type="button"
        class="review-card"
        @click="router.push('/care-plan')"
      >
        <span class="review-ico" aria-hidden="true">
          <svg viewBox="0 0 24 24">
            <rect x="3.5" y="5" width="17" height="15" rx="2.5" />
            <path d="M8 3.5v3M16 3.5v3M3.5 9.5h17" />
          </svg>
        </span>
        <div class="review-copy">
          <strong>复诊提示</strong>
          <p>{{ reviewHint }}</p>
        </div>
        <span class="review-chev" aria-hidden="true">›</span>
      </button>
      <div v-else class="review-card static">
        <span class="review-ico" aria-hidden="true">
          <svg viewBox="0 0 24 24">
            <rect x="3.5" y="5" width="17" height="15" rx="2.5" />
            <path d="M8 3.5v3M16 3.5v3M3.5 9.5h17" />
          </svg>
        </span>
        <div class="review-copy">
          <strong>复诊提示</strong>
          <p>2周后根据餐后血糖与体重变化调整运动计划</p>
        </div>
        <span class="review-chev" aria-hidden="true">›</span>
      </div>

      <p class="disclaimer">活跃分钟按世界卫生组织口径：中等强度 1 分钟计 1，较累计 2，轻松不计。</p>
    </template>
  </div>
</template>

<style scoped>
.page {
  min-height: 100dvh;
  background: linear-gradient(180deg, #e2f7f0 0%, #eef9f5 28%, #f6f8fa 55%);
  padding-bottom: calc(32px + env(safe-area-inset-bottom, 0px));
  box-sizing: border-box;
}
:deep(.van-nav-bar) {
  background: transparent;
}
:deep(.van-nav-bar__title) {
  font-size: 17px;
  font-weight: 700;
  color: #1d2129;
}
:deep(.van-nav-bar .van-icon) {
  color: #1d2129;
}
.nav-icon {
  border: 0;
  background: transparent;
  color: #1d2129;
  padding: 4px;
  display: grid;
  place-items: center;
  cursor: pointer;
}
.loading {
  padding: 48px 0;
}

/* —— 概览卡 —— */
.summary-card {
  position: relative;
  overflow: hidden;
  margin: 12px 16px;
  padding: 16px;
  border-radius: 16px;
  background: linear-gradient(135deg, rgba(255, 255, 255, 0.92) 0%, rgba(232, 249, 243, 0.95) 100%);
  box-shadow: 0 4px 16px rgba(16, 185, 129, 0.08);
  box-sizing: border-box;
  min-height: 112px;
}
.summary-main {
  position: relative;
  z-index: 2;
  width: 68%;
  display: flex;
  align-items: center;
  gap: 12px;
}
.ring-wrap {
  position: relative;
  flex: none;
  width: 68px;
  height: 68px;
}
.ring-svg {
  display: block;
}
.ring-label {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  line-height: 1;
  pointer-events: none;
}
.ring-num {
  margin: 0;
  display: flex;
  align-items: baseline;
}
.ring-num .n {
  font-size: 15px;
  font-weight: 700;
  color: #1d2129;
}
.ring-num .d,
.ring-num .u {
  font-size: 11px;
  font-weight: 600;
  color: #86909c;
}
.ring-num .muted {
  color: #c9cdd4;
}
.ring-cap {
  margin: 0;
  font-size: 11px;
  color: #86909c;
}
.stat-box {
  flex: 1;
  min-width: 0;
  display: grid;
  grid-template-columns: 1fr 1fr;
}
.stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.stat.split {
  border-left: 1px solid #e5e6eb;
  padding-left: 12px;
}
.stat span {
  font-size: 11px;
  color: #86909c;
}
.stat strong {
  font-size: 15px;
  font-weight: 700;
  color: #1d2129;
  font-variant-numeric: tabular-nums;
}
.stat em {
  font-style: normal;
  font-size: 11px;
  color: #c9cdd4;
}
.hero-art {
  position: absolute;
  right: 4px;
  bottom: 2px;
  z-index: 1;
  pointer-events: none;
  display: flex;
  align-items: flex-end;
  justify-content: flex-end;
}
.runner-illustration {
  width: 96px;
  height: auto;
  object-fit: contain;
  display: block;
  animation: runnerPulse 2.8s ease-in-out infinite;
}
@keyframes runnerPulse {
  0%,
  100% {
    transform: translateY(0) scale(1);
    filter: drop-shadow(0 4px 10px rgba(16, 185, 129, 0.18));
  }
  50% {
    transform: translateY(-2px) scale(1.03);
    filter: drop-shadow(0 8px 14px rgba(16, 185, 129, 0.28));
  }
}
@media (prefers-reduced-motion: reduce) {
  .runner-illustration {
    animation: none;
  }
}

/* —— 模块块 —— */
.block {
  margin: 8px 16px 0;
}
.block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 10px;
}
.block-title {
  display: flex;
  align-items: center;
  gap: 8px;
}
.block-title .bar {
  width: 4px;
  height: 16px;
  border-radius: 999px;
  background: #10b981;
  flex: none;
}
.block-title strong {
  font-size: 16px;
  font-weight: 700;
  color: #1d2129;
}
.task-count {
  border: 0;
  background: #f2f3f5;
  color: #86909c;
  border-radius: 999px;
  padding: 4px 10px;
  font-size: 12px;
  font-weight: 600;
  font-family: inherit;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  cursor: pointer;
}
.notice {
  margin: 0 0 10px;
  padding: 8px 12px;
  border-radius: 10px;
  background: #fff7ed;
  color: #b45309;
  font-size: 13px;
}
.empty-line {
  margin: 0 0 8px;
  font-size: 13px;
  color: #86909c;
}

/* —— 任务卡 —— */
.task-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 10px;
  padding: 14px;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.04);
  box-sizing: border-box;
}
.task-ico {
  flex: none;
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: #e8f8f2;
  color: #10b981;
  display: grid;
  place-items: center;
}
.task-ico svg {
  width: 22px;
  height: 22px;
  display: block;
}
.task-main {
  flex: 1 1 auto;
  min-width: 0;
  padding-right: 0;
  overflow: visible;
}
.task-main strong {
  display: block;
  font-size: 15px;
  font-weight: 700;
  color: #1d2129;
  line-height: 1.35;
  white-space: nowrap;
  overflow: visible;
  text-overflow: clip;
}
.task-card.done .task-main strong {
  color: #86909c;
}
.task-meta {
  margin: 4px 0 0;
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: #86909c;
  line-height: 1.35;
  white-space: nowrap;
  overflow: visible;
  text-overflow: clip;
}
.btn-done,
.btn-go {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  border-radius: 999px;
  padding: 5px 12px;
  font-size: 12px;
  font-weight: 600;
  font-family: inherit;
  white-space: nowrap;
  line-height: 1.2;
  border: 0;
  cursor: pointer;
}
.btn-done {
  background: #10b981;
  color: #fff;
  cursor: default;
  padding: 5px 12px;
}
.btn-go {
  background: #f0fbf7;
  color: #10b981;
  border: 1px solid #a7f3d0;
}
.btn-go .play {
  font-size: 10px;
  line-height: 1;
}
.btn-go:active {
  opacity: 0.88;
}

/* —— 禁忌 / 注意 —— */
.advise {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 4px;
}
.advise-card {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 100%;
  text-align: left;
  border-radius: 14px;
  padding: 10px 12px;
  font-family: inherit;
  cursor: pointer;
  box-sizing: border-box;
}
.advise-card.warn {
  background: #fff2f0;
  border: 1px solid #ffccc7;
}
.advise-card.tip {
  background: #effbf6;
  border: 1px solid #d1fae5;
}
.advise-ico {
  flex: none;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: #f53f3f;
  color: #fff;
  font-size: 13px;
  font-weight: 800;
  display: grid;
  place-items: center;
  margin-top: 1px;
  line-height: 1;
}
.advise-ico.tip-ico {
  background: #10b981;
  color: #fff;
}
.advise-ico.tip-ico svg {
  width: 12px;
  height: 12px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.advise-body {
  flex: 1;
  min-width: 0;
}
.advise-body strong {
  display: block;
  font-size: 13px;
  font-weight: 700;
  margin-bottom: 2px;
}
.advise-card.warn .advise-body strong {
  color: #f53f3f;
}
.advise-card.tip .advise-body strong {
  color: #059669;
}
.advise-body p {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: #4e5969;
}
.advise-card.warn .advise-body p {
  color: #f53f3f;
}
.advise-body p.clamp2 {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  overflow: hidden;
}
.advise-arrow {
  flex: none;
  color: #86909c;
  font-size: 14px;
  margin-top: 2px;
}

/* —— 周历 —— */
.week-card {
  padding: 14px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.04);
  box-sizing: border-box;
}
.week-scroll {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
}
.week-scroll::-webkit-scrollbar {
  display: none;
}
.week-scroll.cols-5 {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 8px;
  overflow: visible;
}
.day-pill {
  flex: none;
  min-width: 56px;
  border-radius: 12px;
  padding: 10px 4px;
  text-align: center;
  background: #f7f9fc;
  color: #4e5969;
  display: flex;
  flex-direction: column;
  gap: 3px;
  box-sizing: border-box;
}
.week-scroll.cols-5 .day-pill {
  min-width: 0;
  width: 100%;
}
.week-scroll.cols-5 .day-pill .act {
  max-width: 100%;
}
.day-pill.today {
  background: #10b981;
  color: #fff;
  box-shadow: 0 4px 10px rgba(16, 185, 129, 0.25);
}
.day-pill .wd {
  font-size: 11px;
  font-weight: 700;
}
.day-pill .md {
  font-size: 10px;
  opacity: 0.85;
}
.day-pill .act {
  font-size: 11px;
  font-weight: 600;
  margin-top: 2px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 56px;
  margin-left: auto;
  margin-right: auto;
}
.day-pill .dur {
  font-size: 10px;
  opacity: 0.9;
}

/* —— 今日记录 —— */
.session-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.session-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  width: 100%;
  text-align: left;
  border: 0;
  border-radius: 14px;
  padding: 12px 14px;
  background: #fff;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.04);
  font-family: inherit;
  cursor: pointer;
  box-sizing: border-box;
  color: #86909c;
}
.session-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.session-main strong {
  font-size: 14px;
  color: #1d2129;
}
.session-main span {
  font-size: 12px;
}
.flag {
  width: 100%;
  margin: 0;
  padding: 6px 8px;
  border-radius: 8px;
  font-size: 12px;
}
.flag.red {
  color: #f53f3f;
  background: #fff2f0;
}
.flag.yellow {
  color: #b45309;
  background: #fff7ed;
}
.staff-note {
  width: 100%;
  margin: 0;
  font-size: 11px;
  color: #c9cdd4;
}

/* —— 复诊提示 —— */
.review-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: calc(100% - 32px);
  margin: 12px 16px 0;
  padding: 12px 14px;
  border: 0;
  border-radius: 14px;
  background: #eaf9f2;
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  box-sizing: border-box;
}
.review-card.static {
  cursor: default;
}
.review-ico {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: #10b981;
  color: #fff;
  display: grid;
  place-items: center;
}
.review-ico svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.review-copy {
  flex: 1;
  min-width: 0;
}
.review-copy strong {
  display: block;
  font-size: 14px;
  font-weight: 700;
  color: #059669;
}
.review-copy p {
  margin: 2px 0 0;
  font-size: 12px;
  color: #4e5969;
  line-height: 1.45;
}
.review-chev {
  flex: none;
  color: #c9cdd4;
  font-size: 18px;
}
.disclaimer {
  margin: 12px 24px 0;
  padding-bottom: 32px;
  font-size: 11px;
  color: #86909c;
  text-align: center;
  line-height: 1.5;
}
</style>
