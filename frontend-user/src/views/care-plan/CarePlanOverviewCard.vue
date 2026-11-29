<script setup lang="ts">
import { computed } from 'vue'
import { reviewLabel, statusLabel, validityLabel } from './carePlanDisplay'

const props = defineProps<{
  title: string
  status?: string | null
  signStatus?: string | null
  aiAssisted?: boolean
  publishedAt?: string | null
  horizonDays?: number | null
  /** 当前家庭成员姓名 */
  memberName?: string | null
  staffName?: string | null
  versionLabel?: string | null
  goalText?: string
  insightText?: string
  todayDone: number
  todayTotal: number
  todayTasks?: any[]
  exerciseSummary?: string
  dietSummary?: string
  historyMode?: boolean
}>()

const emit = defineEmits<{
  goModule: [name: 'today' | 'exercise' | 'diet' | 'execution']
}>()

/** 进度目标 0–100 */
const progressRate = computed(() => {
  if (!props.todayTotal) return 0
  return Math.min(100, Math.round((props.todayDone / props.todayTotal) * 100))
})
/** SVG 圆环 pathLength=100，dash 直接用百分数 */
const ringDashArray = computed(() => {
  const p = Math.max(0, Math.min(100, progressRate.value))
  return `${p} 100`
})

const statusText = computed(() => {
  const raw = statusLabel(props.status) || (props.historyMode ? '历史' : '已生效')
  return raw.replace(/^当前/, '') || '已生效'
})
const reviewText = computed(() => {
  const t = reviewLabel(props.signStatus, props.aiAssisted)
  if (!t || t === '已发布') return '健管师已审核'
  return t.replace(/发布$/, '')
})
/** 浅绿胶囊：生效 · 健管师已审核 */
const badgeText = computed(() => {
  const a = statusText.value === '已生效' ? '生效' : statusText.value
  const b = reviewText.value
  if (!b || b === a) return a
  return `${a} · ${b}`
})

const publishedDate = computed(() => {
  const raw = props.publishedAt ? String(props.publishedAt).slice(0, 10) : ''
  return raw
})
/** 元信息：{成员} · v7 · 2026-11-02 发布 */
const metaLine = computed(() => {
  const ver = String(props.versionLabel || '')
    .trim()
    .replace(/^V(?=\d)/i, 'v')
  const parts = [
    props.memberName ? String(props.memberName).trim() : '',
    ver,
    publishedDate.value ? `${publishedDate.value} 发布` : '',
  ].filter(Boolean)
  if (parts.length) return parts.join(' · ')
  return validityLabel(props.publishedAt, props.horizonDays)
})

/** 按方案标题匹配右侧插画主题 */
const artTheme = computed<'glucose' | 'bp' | 'general'>(() => {
  const t = String(props.title || '')
  if (/糖尿病|血糖|糖代谢|glucose/i.test(t)) return 'glucose'
  if (/高血压|血压|bp|血压管理/i.test(t)) return 'bp'
  return 'general'
})

const previewTasks = computed(() => (props.todayTasks || []).slice(0, 4))

const insight = computed(() => {
  const t = (props.insightText || props.goalText || '').trim()
  if (!t) return '按方案完成今日任务，稳步推进健康目标。'
  return t
})
function isDone(task: any) {
  return task?.checkinStatus === 'DONE'
}
</script>

<template>
  <div class="overview-page">
    <!-- 2. 顶部主方案卡 -->
    <section class="hero-card">
      <div class="hero-main">
        <span class="pill">
          <span class="pill-mark" aria-hidden="true">
            <van-icon name="success" size="10" />
          </span>
          {{ badgeText }}
        </span>
        <h2>{{ title }}</h2>
        <p v-if="metaLine" class="meta">{{ metaLine }}</p>
      </div>
      <div class="hero-art" :data-theme="artTheme" aria-hidden="true">
        <!-- 糖尿病 / 血糖：血糖仪 + 水滴 -->
        <svg v-if="artTheme === 'glucose'" class="art-svg" viewBox="0 0 120 100" fill="none">
          <ellipse cx="88" cy="72" rx="36" ry="22" fill="rgba(16,185,129,0.12)" />
          <path
            d="M38 28c-8 10-12 18-12 26a14 14 0 0028 0c0-8-4-16-12-26z"
            fill="url(#hxDrop)"
            opacity="0.92"
          />
          <path d="M35 36c2-1 5 0 6 2" stroke="#fff" stroke-width="2" stroke-linecap="round" opacity="0.7" />
          <g transform="translate(58 18) rotate(12)">
            <rect width="42" height="56" rx="10" fill="url(#hxMeter)" />
            <rect x="7" y="10" width="28" height="16" rx="4" fill="#0F172A" opacity="0.88" />
            <rect x="10" y="20" width="14" height="2.5" rx="1" fill="#34D399" />
            <circle cx="21" cy="40" r="6" fill="#E0F2FE" />
            <rect x="14" y="50" width="14" height="3" rx="1.5" fill="rgba(255,255,255,0.45)" />
          </g>
          <defs>
            <linearGradient id="hxDrop" x1="26" y1="28" x2="52" y2="68" gradientUnits="userSpaceOnUse">
              <stop stop-color="#5EEAD4" />
              <stop offset="1" stop-color="#0D9488" />
            </linearGradient>
            <linearGradient id="hxMeter" x1="0" y1="0" x2="42" y2="56" gradientUnits="userSpaceOnUse">
              <stop stop-color="#7DD3FC" />
              <stop offset="0.5" stop-color="#38BDF8" />
              <stop offset="1" stop-color="#0284C7" />
            </linearGradient>
          </defs>
        </svg>

        <!-- 高血压 / 血压：血压计 + 爱心 -->
        <svg v-else-if="artTheme === 'bp'" class="art-svg" viewBox="0 0 120 100" fill="none">
          <ellipse cx="86" cy="74" rx="34" ry="20" fill="rgba(22,119,255,0.1)" />
          <path
            d="M28 42c0-7 5.5-12 12-12 4 0 7.5 2 9 5 1.5-3 5-5 9-5 6.5 0 12 5 12 12 0 14-21 26-21 26S28 56 28 42z"
            fill="url(#hxHeart)"
            opacity="0.95"
          />
          <g transform="translate(62 16)">
            <rect x="8" y="8" width="40" height="52" rx="10" fill="url(#hxCuff)" />
            <rect x="16" y="18" width="24" height="14" rx="3" fill="#0F172A" opacity="0.85" />
            <path d="M20 40h16M24 46h8" stroke="#fff" stroke-width="2" stroke-linecap="round" opacity="0.55" />
            <circle cx="28" cy="4" r="6" fill="#FB7185" />
            <path d="M28 10v8" stroke="#FB7185" stroke-width="3" stroke-linecap="round" />
          </g>
          <defs>
            <linearGradient id="hxHeart" x1="28" y1="30" x2="58" y2="68" gradientUnits="userSpaceOnUse">
              <stop stop-color="#FDA4AF" />
              <stop offset="1" stop-color="#E11D48" />
            </linearGradient>
            <linearGradient id="hxCuff" x1="8" y1="8" x2="48" y2="60" gradientUnits="userSpaceOnUse">
              <stop stop-color="#93C5FD" />
              <stop offset="1" stop-color="#2563EB" />
            </linearGradient>
          </defs>
        </svg>

        <!-- 默认：医疗方案手册 + 绿色对勾 -->
        <svg v-else class="art-svg" viewBox="0 0 120 100" fill="none">
          <ellipse cx="88" cy="76" rx="36" ry="20" fill="rgba(16,185,129,0.1)" />
          <g transform="translate(44 14) rotate(-6)">
            <rect x="4" y="4" width="48" height="60" rx="6" fill="#fff" />
            <rect x="4" y="4" width="48" height="60" rx="6" stroke="#BAE6FD" stroke-width="1.4" />
            <path d="M12 4v60" stroke="#7DD3FC" stroke-width="3.2" />
            <path d="M22 22h22M22 30h18M22 38h20" stroke="#94A3B8" stroke-width="2" stroke-linecap="round" />
          </g>
          <circle cx="92" cy="62" r="16" fill="#10B981" />
          <path
            d="M84.5 62.5l5 5 10-11"
            stroke="#fff"
            stroke-width="3"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </div>
    </section>

    <!-- 3. 方案核心指导语 -->
    <section class="insight">
      <span class="insight-ico" aria-hidden="true">
        <!-- 实心面性小喇叭 -->
        <svg viewBox="0 0 24 24" fill="currentColor">
          <path
            d="M3.5 9.2v5.6c0 .7.5 1.2 1.2 1.2H7l5.2 3.6c.7.5 1.8 0 1.8-.9V5.3c0-.9-1.1-1.4-1.8-.9L7 8H4.7c-.7 0-1.2.5-1.2 1.2z"
          />
          <path
            d="M16.2 9.1a3.4 3.4 0 010 5.8 1 1 0 001.5 1.3 5.4 5.4 0 000-8.4 1 1 0 10-1.5 1.3z"
          />
          <path
            d="M17.9 6.2a6.6 6.6 0 010 11.6 1 1 0 001.5 1.3 8.6 8.6 0 000-14.2 1 1 0 10-1.5 1.3z"
          />
        </svg>
      </span>
      <p class="insight-text">{{ insight }}</p>
    </section>

    <!-- 4. 今日打卡任务 -->
    <section class="checkin-card" @click="emit('goModule', 'today')">
      <div class="checkin-top">
        <div class="checkin-title">
          <span class="cal-ico" aria-hidden="true">
            <svg viewBox="0 0 24 24">
              <rect x="3.5" y="5" width="17" height="15" rx="2.5" />
              <path d="M8 3.5v3M16 3.5v3M3.5 9.5h17" />
            </svg>
          </span>
          <strong>今日打卡任务</strong>
        </div>
        <button type="button" class="go-pill" @click.stop="emit('goModule', 'today')">
          去完成
          <span aria-hidden="true">›</span>
        </button>
      </div>

      <div class="checkin-body">
        <div class="ring-wrap" aria-hidden="true">
          <!-- 纯 SVG：0% 时 #EBEDF0 底环仍清晰可见 -->
          <svg class="ring-svg" viewBox="0 0 68 68" width="68" height="68" focusable="false">
            <circle
              cx="34"
              cy="34"
              r="29"
              fill="none"
              stroke="#EBEDF0"
              stroke-width="5"
            />
            <circle
              cx="34"
              cy="34"
              r="29"
              fill="none"
              stroke="#10B981"
              stroke-width="5"
              stroke-linecap="round"
              pathLength="100"
              :stroke-dasharray="ringDashArray"
              transform="rotate(-90 34 34)"
            />
          </svg>
          <div class="ring-label">
            <p class="ring-num">
              <span class="n">{{ todayTotal ? todayDone : 0 }}</span>
              <span class="d">/{{ todayTotal || 0 }}</span>
            </p>
            <p class="ring-cap">已完成</p>
          </div>
        </div>

        <div class="task-side">
          <van-empty v-if="!previewTasks.length" description="今日暂无任务" image-size="48" />
          <ul v-else class="preview-list">
            <li v-for="task in previewTasks" :key="task.id" :class="{ done: isDone(task) }">
              <span class="task-ck" :class="{ on: isDone(task) }" aria-hidden="true">
                <svg v-if="isDone(task)" viewBox="0 0 24 24">
                  <path d="M5.5 12.5l4.2 4.2L18.5 8" />
                </svg>
              </span>
              <span class="task-title">{{ task.title }}</span>
            </li>
          </ul>
        </div>
      </div>
    </section>

    <!-- 5. 三张入口卡 -->
    <nav class="entries" aria-label="方案模块">
      <button type="button" class="entry" @click="emit('goModule', 'exercise')">
        <span class="eico blue">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="12" cy="5" r="2" />
            <path d="M8 21l2-7 2 2 2-6 2 11" />
          </svg>
        </span>
        <span class="etxt">
          <strong>运动计划</strong>
          <em>{{ exerciseSummary || '查看每周安排与注意事项' }}</em>
        </span>
        <span class="chev" aria-hidden="true">›</span>
      </button>
      <button type="button" class="entry" @click="emit('goModule', 'diet')">
        <span class="eico orange">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path
              d="M6 3v8M9 3v8M6 7h3M7.5 11v10M16 3c-1.6 0-2.5 1.5-2.5 3.5S15 10 16 10v11M16 3c1.4 0 2.5 1.5 2.5 3.5S17.5 10 16 10"
            />
          </svg>
        </span>
        <span class="etxt">
          <strong>饮食计划</strong>
          <em>{{ dietSummary || '查看原则、食谱与推荐' }}</em>
        </span>
        <span class="chev" aria-hidden="true">›</span>
      </button>
      <button type="button" class="entry" @click="emit('goModule', 'execution')">
        <span class="eico purple">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M7 4h10a2 2 0 012 2v14l-7-3-7 3V6a2 2 0 012-2z" />
          </svg>
        </span>
        <span class="etxt">
          <strong>执行计划</strong>
          <em>目标说明与完整任务清单</em>
        </span>
        <span class="chev" aria-hidden="true">›</span>
      </button>
    </nav>

    <!-- 底部安全声明 -->
    <section class="disclaimer">
      <span class="shield" aria-hidden="true">
        <svg viewBox="0 0 24 24">
          <path d="M12 3l7 3v5c0 4.5-2.8 7.8-7 9-4.2-1.2-7-4.5-7-9V6l7-3z" />
          <path d="M9.2 12.2l1.8 1.8 3.8-3.8" />
        </svg>
      </span>
      <p>本方案仅用于健康管理参考，不作为诊断依据；如有不适请及时就医。</p>
    </section>
  </div>
</template>

<style scoped>
.overview-page {
  display: flex;
  flex-direction: column;
  padding: 0 0 8px;
  box-sizing: border-box;
}

/* —— 主方案卡 —— */
.hero-card {
  position: relative;
  overflow: hidden;
  margin: 12px 16px;
  padding: 18px 16px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
  min-height: 120px;
  box-sizing: border-box;
}
.hero-card::after {
  content: '';
  position: absolute;
  inset: 0;
  pointer-events: none;
  z-index: 0;
  background: radial-gradient(
    circle at right center,
    rgba(16, 185, 129, 0.14) 0%,
    rgba(22, 119, 255, 0.05) 55%,
    transparent 80%
  );
}
.hero-main {
  position: relative;
  z-index: 2;
  max-width: calc(100% - 118px);
}
.pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 10px 3px 4px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.2;
  color: #00b42a;
  background: #e8ffea;
}
.pill-mark {
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: #10b981;
  color: #fff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  line-height: 0;
}
.pill-mark :deep(.van-icon) {
  color: #fff;
  font-weight: 700;
}
.hero-main h2 {
  margin: 10px 0 6px;
  font-size: 22px;
  font-weight: 700;
  color: #1d2129;
  letter-spacing: -0.02em;
  line-height: 1.3;
}
.meta {
  margin: 0;
  font-size: 12px;
  color: #86909c;
  line-height: 1.4;
}

/* 右侧插画：无边框，自然融入卡片径向光晕 */
.hero-art {
  position: absolute;
  right: 0;
  top: 0;
  bottom: 0;
  width: 132px;
  pointer-events: none;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding-right: 6px;
  box-sizing: border-box;
}
.art-svg {
  width: 120px;
  height: 100px;
  display: block;
  filter: drop-shadow(0 8px 16px rgba(15, 23, 42, 0.1));
}

/* —— 核心指导语 —— */
.insight {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin: 0 16px 12px;
  padding: 14px 16px;
  border-radius: 16px;
  background: linear-gradient(135deg, #ebf9f3 0%, #f2f9f6 100%);
  border: 1px solid rgba(16, 185, 129, 0.14);
  box-shadow: 0 2px 10px rgba(16, 185, 129, 0.04);
  box-sizing: border-box;
}
.insight-ico {
  width: 28px;
  height: 28px;
  margin-top: -2px;
  border-radius: 50%;
  background: #d6f4e7;
  color: #10b981;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  line-height: 0;
}
.insight-ico svg {
  width: 15px;
  height: 15px;
  display: block;
}
.insight-text {
  margin: 0;
  flex: 1;
  min-width: 0;
  font-size: 13px;
  line-height: 1.6;
  color: #334155;
}

/* —— 今日打卡 —— */
.checkin-card {
  margin: 0 16px 12px;
  padding: 16px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
  cursor: pointer;
  box-sizing: border-box;
}
.checkin-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}
.checkin-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.cal-ico {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: #10b981;
  color: #fff;
  display: grid;
  place-items: center;
  flex: none;
}
.cal-ico svg {
  width: 15px;
  height: 15px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.85;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.checkin-title strong {
  font-size: 15px;
  font-weight: 700;
  color: #1d2129;
}
.go-pill {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  border: 0;
  border-radius: 999px;
  padding: 4px 12px;
  background: #1677ff;
  color: #fff;
  font-size: 12px;
  font-weight: 600;
  font-family: inherit;
  cursor: pointer;
}
.go-pill span {
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
}
.go-pill:active {
  opacity: 0.88;
}
.checkin-body {
  display: flex;
  align-items: center;
  gap: 16px;
}
.ring-wrap {
  position: relative;
  flex: none;
  width: 68px;
  height: 68px;
}
.ring-svg {
  display: block;
  width: 68px;
  height: 68px;
  overflow: visible;
}
.ring-label {
  position: absolute;
  inset: 0;
  z-index: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  margin: 0;
  pointer-events: none;
  line-height: 1;
}
.ring-num {
  margin: 0;
  display: flex;
  align-items: baseline;
}
.ring-num .n {
  font-size: 16px;
  font-weight: 700;
  color: #1d2129;
  letter-spacing: -0.03em;
}
.ring-num .d {
  font-size: 11px;
  font-weight: 600;
  color: #86909c;
}
.ring-cap {
  margin: 0;
  font-size: 10px;
  font-weight: 500;
  color: #86909c;
}
.task-side {
  min-width: 0;
  flex: 1;
}
.preview-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.preview-list li {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 3px 0;
  min-width: 0;
}
.preview-list li.done .task-title {
  color: #86909c;
}
.task-ck {
  width: 14px;
  height: 14px;
  border-radius: 50%;
  border: 1.5px solid #c9cdd4;
  background: transparent;
  flex: none;
  display: grid;
  place-items: center;
  box-sizing: border-box;
}
.task-ck.on {
  border-color: #10b981;
  background: #10b981;
  color: #fff;
}
.task-ck svg {
  width: 9px;
  height: 9px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2.6;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.task-title {
  min-width: 0;
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  font-weight: 500;
  color: #1d2129;
}

/* —— 入口卡 —— */
.entries {
  display: flex;
  flex-direction: column;
}
.entry {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: calc(100% - 32px);
  margin: 0 16px 10px;
  padding: 14px 16px;
  border: 0;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  box-sizing: border-box;
}
.entry:active {
  opacity: 0.92;
}
.eico {
  width: 40px;
  height: 40px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  flex: none;
  line-height: 0;
}
.eico svg {
  width: 18px;
  height: 18px;
  display: block;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.85;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.eico.blue {
  background: #e8f3ff;
  color: #1677ff;
}
.eico.orange {
  background: #fff3e8;
  color: #ff7d00;
}
.eico.purple {
  background: #f5e8ff;
  color: #722ed1;
}
.etxt {
  flex: 1;
  min-width: 0;
}
.etxt strong {
  display: block;
  font-size: 15px;
  font-weight: 700;
  color: #1d2129;
}
.etxt em {
  display: block;
  margin-top: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-style: normal;
  font-size: 12px;
  line-height: 1.4;
  color: #86909c;
}
.chev {
  flex: none;
  color: #c9cdd4;
  font-size: 18px;
  font-weight: 300;
  line-height: 1;
}

/* —— 安全声明 —— */
.disclaimer {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 12px 16px 32px;
  padding: 14px 16px;
  border-radius: 16px;
  background: #eaf9f2;
  box-sizing: border-box;
}
.shield {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: #10b981;
  color: #fff;
  display: grid;
  place-items: center;
  flex: none;
  line-height: 0;
}
.shield svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.85;
  stroke-linecap: round;
  stroke-linejoin: round;
  display: block;
}
.disclaimer p {
  margin: 0;
  flex: 1;
  min-width: 0;
  font-size: 12px;
  line-height: 1.55;
  color: #4e5969;
}
:deep(.van-empty) {
  padding: 8px 0;
}
</style>
