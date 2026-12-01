<script setup lang="ts">
import { computed, ref } from 'vue'
import { buildWeekCalCells, buildWeeklyPlanRows } from './carePlanDisplay'
import {
  ageFromBirthday,
  isFemaleGender,
  isMaleGender,
  patientStore,
} from '../../shared/patient-store'
import exerciseGoalMaleImg from '../../assets/images/exercise-goal-male.jpg'
import exerciseGoalFemaleImg from '../../assets/images/exercise-goal-female.jpg'
import heroSeniorMaleImg from '../../assets/images/hero-senior-male.jpg'
import heroSeniorFemaleImg from '../../assets/images/hero-senior-female.jpg'
import heroBoyImg from '../../assets/images/hero-boy.jpg'
import heroGirlImg from '../../assets/images/hero-girl.jpg'
import { alignGoalNarrative } from '../../shared/care-plan-goal-metrics'

const props = defineProps<{
  exercise: Record<string, unknown>
  /** 与方案总览/目标同源，用于校正叙述中的体重靶值 */
  goalItems?: any[]
  precautions: string[]
  contraindications: string[]
  /** @deprecated 以 patientStore.currentPatient 为准 */
  gender?: string | null
}>()

/**
 * 运动目标底图：绑定当前就诊人性别 + 年龄，严禁写死固定人物。
 * ≥60 老年；其余青年运动插画；性别未知时青年男兜底。
 */
const goalHeroImg = computed(() => {
  const p = patientStore.currentPatient.value
  const gender = p.gender || props.gender || ''
  const age = p.age != null ? p.age : ageFromBirthday(p.birthday)
  const senior = age != null && age >= 60
  const child = age != null && age < 18
  const female = isFemaleGender(gender)
  const male = isMaleGender(gender)
  if (female && senior) return heroSeniorFemaleImg
  if (male && senior) return heroSeniorMaleImg
  if (female && child) return heroGirlImg
  if (male && child) return heroBoyImg
  if (female) return exerciseGoalFemaleImg
  if (male) return exerciseGoalMaleImg
  return exerciseGoalMaleImg
})

/** 禁忌默认只露首条；注意事项 / 复诊默认折叠 */
const showAllContraindications = ref(false)
const showPrecautions = ref(false)
const showReviewHint = ref(false)

const visibleContraindications = computed(() => {
  const list = props.contraindications || []
  if (showAllContraindications.value || list.length <= 1) return list
  return list.slice(0, 1)
})

const selectedDay = ref('')
const weekCalCells = computed(() =>
  buildWeekCalCells(Array.isArray(props.exercise.weeklyPlan) ? props.exercise.weeklyPlan : []),
)
const weeklyPlanRows = computed(() =>
  buildWeeklyPlanRows(Array.isArray(props.exercise.weeklyPlan) ? props.exercise.weeklyPlan : []),
)

const hasContent = computed(
  () =>
    !!(
      props.exercise.goal ||
      props.contraindications.length ||
      props.precautions.length ||
      weekCalCells.value.length ||
      props.exercise.reviewHint
    ),
)

const activeDay = computed(() => {
  if (selectedDay.value) return selectedDay.value
  const today = weekCalCells.value.find((c) => c.today)
  return today?.code || weekCalCells.value[0]?.code || ''
})

const dayDetailRows = computed(() => {
  const code = activeDay.value
  if (!code) return weeklyPlanRows.value
  const filtered = weeklyPlanRows.value.filter((r) => r.dayCode === code)
  return filtered.length ? filtered : weeklyPlanRows.value.filter((r) => r.showDay || r.rest)
})

const goalText = computed(() =>
  alignGoalNarrative(String(props.exercise.goal || '').trim(), props.goalItems),
)

/** 按句号/分号拆条，合并过短碎片，避免末尾单字孤立 */
const goalBullets = computed(() => {
  const raw = goalText.value
  if (!raw) return [] as string[]
  const parts = raw
    .split(/[。；;]+/)
    .map((s) => s.trim())
    .filter((s) => s.length > 0)
  if (!parts.length) return [raw]
  const merged: string[] = []
  for (const p of parts) {
    if (merged.length && p.length < 4) {
      merged[merged.length - 1] = `${merged[merged.length - 1]}${p}`
    } else {
      merged.push(p)
    }
  }
  return merged
})

function pickDay(code: string) {
  selectedDay.value = code
}

function dayLabel(code: string) {
  const map: Record<string, string> = {
    MON: '周一',
    TUE: '周二',
    WED: '周三',
    THU: '周四',
    FRI: '周五',
    SAT: '周六',
    SUN: '周日',
  }
  return map[code] || code
}

type ActKind = 'walk' | 'stretch' | 'strength' | 'cycle' | 'rest' | 'other'

function actKind(type: string, rest: boolean): ActKind {
  if (rest) return 'rest'
  const t = String(type || '')
  if (/步行|快走|慢走|WALK|有氧/.test(t)) return 'walk'
  if (/拉伸|柔韧|瑜伽|太极|STRETCH|YOGA|TAICHI/.test(t)) return 'stretch'
  if (/力量|抗阻|STRENGTH|RESIST/.test(t)) return 'strength'
  if (/骑行|单车|CYCL/.test(t)) return 'cycle'
  return 'other'
}

/** 禁忌文案：核心警示词暖珊瑚高亮，其余深灰 */
function warnHtml(text: string): string {
  const escape = (s: string) =>
    s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  let html = escape(text)
  const keys = [
    '禁止',
    '禁忌',
    '严禁',
    '停止',
    '立即',
    '胸痛',
    '眩晕',
    '心悸',
    '气促',
    '出血',
    '骨折',
    '高血压危象',
    '急性',
  ]
  for (const k of keys) {
    html = html.replace(new RegExp(k, 'g'), `<strong class="warn-em">${k}</strong>`)
  }
  return html
}
</script>

<template>
  <div class="ex-panel">
    <header class="sec-hd">
      <div class="sec-title-row">
        <span class="sec-ico" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <circle cx="12" cy="5.2" r="2" fill="currentColor" />
            <path
              d="M10.2 8.2l-1.4 4.2-2.6 1.4M10.2 8.2l2.2 3.6 3.4-.6M8.8 16.8l1.6-3 2.4 2.4 1.4 3.2M13.8 12.2l2.2 2.1 3-.4"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </span>
        <h3>运动计划</h3>
      </div>
      <p class="sec-sub">循序渐进科学运动，稳步增强身体活力</p>
    </header>

    <van-empty v-if="!hasContent" description="暂无运动方案" image-size="56" />
    <template v-else>
      <!-- 运动目标：整卡铺就诊人匹配插画 + 短句列表 -->
      <section
        v-if="goalBullets.length"
        class="goal-card"
        :style="{ backgroundImage: `url(${goalHeroImg})` }"
      >
        <div class="goal-copy">
          <span class="goal-kicker">运动目标</span>
          <ul class="goal-bullets">
            <li v-for="(line, i) in goalBullets" :key="i">{{ line }}</li>
          </ul>
        </div>
      </section>

      <!-- 本周运动安排 -->
      <section v-if="weekCalCells.length" class="card week-card">
        <div class="week-head">
          <strong>本周运动安排</strong>
          <span class="week-hint">点选查看当日</span>
        </div>
        <div class="week-cal">
          <button
            v-for="cell in weekCalCells"
            :key="cell.code"
            type="button"
            class="week-pill"
            :class="{ today: cell.today, active: activeDay === cell.code }"
            @click="pickDay(cell.code)"
          >
            <span class="d">周{{ cell.label }}</span>
            <span class="m">{{ cell.duration || '—' }}</span>
            <span class="a">{{ cell.activity || cell.text }}</span>
          </button>
        </div>

        <div v-if="dayDetailRows.length" class="day-detail">
          <div class="day-detail-title">{{ dayLabel(activeDay) }}详情</div>
          <div class="day-detail-rule" aria-hidden="true" />
          <article
            v-for="row in dayDetailRows"
            :key="row.key"
            class="act-card"
            :class="{ rest: row.rest }"
          >
            <span class="act-ico" :class="`k-${actKind(row.type, row.rest)}`" aria-hidden="true">
              <!-- 步行 -->
              <svg v-if="actKind(row.type, row.rest) === 'walk'" viewBox="0 0 24 24" fill="none">
                <circle cx="12" cy="5" r="2" fill="currentColor" />
                <path
                  d="M10.2 8l-1.2 4.2-2.8 1.5M10.2 8l2.4 3.4 3.2-.5M9 16.6l1.4-2.8 2.2 2.2 1.2 3M13.8 11.8l2 1.9 2.8-.3"
                  stroke="currentColor"
                  stroke-width="1.7"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </svg>
              <!-- 拉伸 -->
              <svg
                v-else-if="actKind(row.type, row.rest) === 'stretch'"
                viewBox="0 0 24 24"
                fill="none"
              >
                <circle cx="12" cy="5" r="2" fill="currentColor" />
                <path
                  d="M8 10.5h8M7 14h10M9.5 10.5v7.5M14.5 10.5v7.5"
                  stroke="currentColor"
                  stroke-width="1.7"
                  stroke-linecap="round"
                />
              </svg>
              <!-- 力量 -->
              <svg
                v-else-if="actKind(row.type, row.rest) === 'strength'"
                viewBox="0 0 24 24"
                fill="none"
              >
                <path
                  d="M4 10v4M7 8v8M10 11h4M17 8v8M20 10v4"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                />
              </svg>
              <!-- 骑行 -->
              <svg
                v-else-if="actKind(row.type, row.rest) === 'cycle'"
                viewBox="0 0 24 24"
                fill="none"
              >
                <circle cx="6.5" cy="16.5" r="3" stroke="currentColor" stroke-width="1.7" />
                <circle cx="17.5" cy="16.5" r="3" stroke="currentColor" stroke-width="1.7" />
                <path
                  d="M6.5 16.5l4-7h4l3 7M10.5 9.5h4.2"
                  stroke="currentColor"
                  stroke-width="1.7"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </svg>
              <!-- 休息 -->
              <svg
                v-else-if="actKind(row.type, row.rest) === 'rest'"
                viewBox="0 0 24 24"
                fill="none"
              >
                <path
                  d="M5 18V9.5A4.5 4.5 0 0114 9v9M5 14h9"
                  stroke="currentColor"
                  stroke-width="1.7"
                  stroke-linecap="round"
                />
                <path d="M17 18v-5.5a2.5 2.5 0 015 0V18" stroke="currentColor" stroke-width="1.7" />
              </svg>
              <!-- 其他 -->
              <svg v-else viewBox="0 0 24 24" fill="none">
                <circle cx="12" cy="5.2" r="2" fill="currentColor" />
                <path
                  d="M10.2 8.2l-1.4 4.2-2.6 1.4M10.2 8.2l2.2 3.6 3.4-.6M8.8 16.8l1.6-3 2.4 2.4 1.4 3.2M13.8 12.2l2.2 2.1 3-.4"
                  stroke="currentColor"
                  stroke-width="1.7"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </svg>
            </span>
            <div class="act-body">
              <div class="act-top">
                <strong>{{ row.type }}</strong>
                <span
                  v-if="!row.rest && row.intensity && row.intensity !== '—'"
                  class="int-pill"
                >{{ row.intensity }}</span>
              </div>
              <p class="act-meta">
                {{
                  row.rest
                    ? '休息日 · 充分恢复'
                    : row.duration !== '—'
                      ? row.duration
                      : '按计划完成'
                }}
              </p>
              <p v-if="row.note && !row.rest" class="act-note">{{ row.note }}</p>
            </div>
          </article>
        </div>
      </section>

      <!-- 运动禁忌：默认只露首条 -->
      <section v-if="contraindications.length" class="warn-card">
        <div class="card-title warn">
          <span class="badge-ico warn" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none">
              <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="1.8" />
              <path d="M12 7.5v5.2M12 16.2h.01" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" />
            </svg>
          </span>
          <span>运动禁忌</span>
        </div>
        <ul class="warn-list">
          <li
            v-for="(item, i) in visibleContraindications"
            :key="'c-' + i"
            v-html="warnHtml(item)"
          />
        </ul>
        <button
          v-if="contraindications.length > 1"
          type="button"
          class="warn-more"
          :aria-expanded="showAllContraindications"
          @click="showAllContraindications = !showAllContraindications"
        >
          {{ showAllContraindications ? '收起' : `查看全部 ${contraindications.length} 条` }}
          <span class="fold-chev sm" :class="{ open: showAllContraindications }" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" width="12" height="12">
              <path d="M6 9l6 6 6-6" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </span>
        </button>
      </section>

      <!-- 注意事项：统一手风琴 -->
      <section v-if="precautions.length" class="acc-card tip-card">
        <button
          type="button"
          class="acc-hd"
          :aria-expanded="showPrecautions"
          @click="showPrecautions = !showPrecautions"
        >
          <span class="fold-l">
            <span class="badge-ico tip" aria-hidden="true">
              <svg viewBox="0 0 24 24" fill="none">
                <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="1.8" />
                <path d="M12 10.2v5.2M12 7.6h.01" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" />
              </svg>
            </span>
            <span class="acc-title">注意事项</span>
            <em class="count-pill">共 {{ precautions.length }} 条</em>
          </span>
          <span class="fold-chev muted" :class="{ open: showPrecautions }" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" width="16" height="16">
              <path d="M6 9l6 6 6-6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </span>
        </button>
        <div v-show="showPrecautions" class="acc-body">
          <ul class="tip-list">
            <li v-for="(item, i) in precautions" :key="'p-' + i">
              <span class="check" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none">
                  <path d="M5 12.5l4.2 4.2L19 7" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </span>
              <span>{{ item }}</span>
            </li>
          </ul>
        </div>
      </section>

      <!-- 复诊提示：统一手风琴 -->
      <section v-if="exercise.reviewHint" class="acc-card review-card">
        <button
          type="button"
          class="acc-hd"
          :aria-expanded="showReviewHint"
          @click="showReviewHint = !showReviewHint"
        >
          <span class="fold-l">
            <span class="cal-ico" aria-hidden="true">
              <svg viewBox="0 0 24 24" fill="none">
                <rect x="3.5" y="5" width="17" height="15" rx="2.5" stroke="currentColor" stroke-width="1.7" />
                <path d="M8 3.5v3M16 3.5v3M3.5 9.5h17" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
              </svg>
            </span>
            <span class="acc-title">复诊提示</span>
          </span>
          <span class="fold-chev muted" :class="{ open: showReviewHint }" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" width="16" height="16">
              <path d="M6 9l6 6 6-6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </span>
        </button>
        <div v-show="showReviewHint" class="acc-body">
          <p class="review-body">{{ exercise.reviewHint }}</p>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.ex-panel {
  padding: 12px 16px calc(24px + env(safe-area-inset-bottom, 0px));
  display: flex;
  flex-direction: column;
  gap: 12px;
  box-sizing: border-box;
}

.sec-hd {
  margin: 0;
}
.sec-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.sec-hd h3 {
  margin: 0;
  font-size: 18px;
  font-weight: 800;
  color: #102a43;
  line-height: 1.25;
  letter-spacing: -0.02em;
}
.sec-ico {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  background: #e8f6f1;
  color: #239b72;
  flex: none;
}
.sec-ico svg {
  width: 20px;
  height: 20px;
  display: block;
}
.sec-sub {
  margin: 6px 0 4px;
  font-size: 13px;
  font-weight: 500;
  color: #627d98;
  line-height: 1.4;
}

.goal-card {
  position: relative;
  z-index: 0;
  isolation: isolate;
  overflow: hidden;
  min-height: 0;
  padding: 14px 16px;
  border-radius: 16px;
  box-sizing: border-box;
  background-color: #eef9f4;
  background-size: cover;
  background-position: right center;
  background-repeat: no-repeat;
}
/* 左侧柔和浅绿，与右侧人物底部绿叶自然融合；不压住插画 */
.goal-card::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: 1;
  pointer-events: none;
  background: linear-gradient(
    105deg,
    #e8f7f1 0%,
    rgba(232, 247, 241, 0.94) 38%,
    rgba(244, 251, 248, 0.45) 58%,
    transparent 76%
  );
}
.goal-copy {
  position: relative;
  z-index: 2;
  max-width: 65%;
  padding-right: 12px;
  box-sizing: border-box;
}
.goal-kicker {
  display: inline-block;
  margin-bottom: 8px;
  font-size: 13px;
  font-weight: 800;
  color: #239b72;
}
.goal-bullets {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.goal-bullets li {
  position: relative;
  padding-left: 12px;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.7;
  color: #334e68;
  text-align: left;
  word-break: break-word;
}
.goal-bullets li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0.58em;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #239b72;
}

.card {
  padding: 16px;
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
  box-sizing: border-box;
}
.week-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}
.week-head strong {
  font-size: 15px;
  font-weight: 800;
  color: #102a43;
}
.week-hint {
  font-size: 12px;
  font-weight: 600;
  color: #94a3b8;
}
.week-cal {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 5px;
}
.week-pill {
  min-width: 0;
  border: 1.5px solid transparent;
  background: #f7f9fa;
  border-radius: 12px;
  padding: 8px 1px;
  text-align: center;
  font-family: inherit;
  cursor: pointer;
  color: #64748b;
  box-sizing: border-box;
  -webkit-tap-highlight-color: transparent;
  transition:
    background 0.15s ease,
    border-color 0.15s ease,
    color 0.15s ease;
}
.week-pill .d,
.week-pill .m,
.week-pill .a {
  display: block;
  line-height: 1.2;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.week-pill .d {
  font-size: 11px;
  font-weight: 700;
}
.week-pill .m {
  margin-top: 4px;
  font-size: 12px;
  font-weight: 800;
  color: #475569;
}
.week-pill .a {
  margin-top: 3px;
  font-size: 10px;
  font-weight: 600;
  color: #94a3b8;
}
.week-pill.active {
  background: #e8f6f1;
  border: 1.5px solid #239b72;
}
.week-pill.active .d,
.week-pill.active .m,
.week-pill.active .a {
  color: #134e3a;
  font-weight: 800;
}
.week-pill.today:not(.active) {
  box-shadow: inset 0 0 0 1px rgba(35, 155, 114, 0.35);
}

.day-detail {
  margin-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.day-detail-title {
  font-size: 12px;
  font-weight: 700;
  color: #94a3b8;
  padding: 0 2px 0;
}
.day-detail-rule {
  height: 1px;
  background: #eef2f6;
  margin: 0 0 2px;
}
.act-card {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 16px 14px; /* py-4 级别，活动名更舒展 */
  border-radius: 12px;
  background: #f8fafc;
  box-sizing: border-box;
}
.act-card.rest {
  opacity: 0.92;
}
.act-ico {
  flex: none;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  background: #e8f6f1;
  color: #239b72;
  display: grid;
  place-items: center;
}
.act-ico.k-rest {
  background: #f1f5f9;
  color: #64748b;
}
.act-ico svg {
  width: 18px;
  height: 18px;
  display: block;
}
.act-body {
  flex: 1;
  min-width: 0;
}
.act-top {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}
.act-top strong {
  font-size: 14px;
  font-weight: 800;
  color: #102a43;
  line-height: 1.3;
}
.int-pill {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: #e8f6f1;
  color: #239b72;
  font-size: 11px;
  font-weight: 700;
  white-space: nowrap;
}
.act-meta {
  margin: 4px 0 0;
  font-size: 12px;
  font-weight: 500;
  color: #64748b;
  line-height: 1.4;
}
.act-note {
  margin: 6px 0 0;
  font-size: 12px;
  font-weight: 500;
  color: #475569;
  line-height: 1.5;
}

.warn-card,
.acc-card {
  padding: 14px 16px;
  border-radius: 16px;
  box-sizing: border-box;
}
.warn-card {
  background: #fff9f9;
  border: 1px solid #fde8e8;
}
.tip-card {
  background: #f5f9ff;
  border: 1px solid #e1effa;
}
.review-card {
  background: #ecfdf5;
  border: 1px solid #d8f3ea;
}
.card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 14px;
  font-weight: 800;
  color: #102a43;
}
.acc-hd {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  border: 0;
  background: transparent;
  padding: 0;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.fold-l {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.acc-title {
  font-size: 14px;
  font-weight: 800;
  color: #102a43;
  line-height: 1.3;
}
.count-pill {
  font-style: normal;
  font-size: 11px;
  font-weight: 600;
  color: #94a3b8;
  background: #f1f5f9;
  border-radius: 999px;
  padding: 2px 8px;
  white-space: nowrap;
}
.fold-chev {
  flex: none;
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  color: #94a3b8;
  transition: transform 0.25s ease;
}
.fold-chev.muted {
  color: #94a3b8;
}
.fold-chev.sm {
  width: 14px;
  height: 14px;
}
.fold-chev.open {
  transform: rotate(180deg);
}
.acc-body {
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid #e8eef4;
}
.badge-ico {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  flex: none;
}
.badge-ico.warn {
  background: #fde8e8;
  color: #d94854;
}
.badge-ico.tip {
  background: #ebf4fc;
  color: #3b82f6;
}
.badge-ico svg {
  width: 16px;
  height: 16px;
  display: block;
}
.warn-list {
  margin: 0;
  padding: 0 0 0 4px;
  list-style: none;
}
.warn-list li {
  position: relative;
  padding-left: 12px;
  font-size: 13px;
  line-height: 1.6;
  color: #334e68;
  font-weight: 500;
}
.warn-list li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0.65em;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: rgba(217, 72, 84, 0.45);
}
.warn-list li + li {
  margin-top: 8px;
}
.warn-list :deep(.warn-em) {
  color: #d94854;
  font-weight: 800;
}
.warn-more {
  align-self: flex-end;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  margin-top: 10px;
  border: 0;
  background: transparent;
  padding: 0;
  font-family: inherit;
  font-size: 12px;
  font-weight: 700;
  color: #d94854;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.warn-card {
  display: flex;
  flex-direction: column;
}
.tip-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.tip-list li {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  font-size: 13px;
  line-height: 1.8;
  color: #475569;
  font-weight: 500;
}
.tip-list li + li {
  margin-top: 8px;
}
.check {
  width: 18px;
  height: 18px;
  margin-top: 4px;
  border-radius: 50%;
  background: #ebf4fc;
  color: #3b82f6;
  display: grid;
  place-items: center;
  flex: none;
}
.check svg {
  width: 11px;
  height: 11px;
  display: block;
}
.cal-ico {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: #239b72;
  color: #fff;
  display: grid;
  place-items: center;
  flex: none;
}
.cal-ico svg {
  width: 15px;
  height: 15px;
  display: block;
}
.review-body {
  margin: 0;
  font-size: 13px;
  line-height: 1.8;
  color: #475569;
  font-weight: 500;
}
:deep(.van-empty) {
  padding: 36px 0;
}
</style>
