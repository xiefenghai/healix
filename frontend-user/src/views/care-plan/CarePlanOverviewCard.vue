<script setup lang="ts">
import { computed, ref } from 'vue'
import { validityLabel } from './carePlanDisplay'
import { isMaleGender } from '../../shared/patient-store'
import heroRunnerFemaleImg from '../../assets/images/hero-runner.png'
import heroRunnerMaleImg from '../../assets/images/hero-runner-male.png'
import doctorAvatarImg from '../../assets/images/doctor.png'

type CapsuleKind = 'weight' | 'bp' | 'glucose'
type GoalCapsule = {
  key: CapsuleKind
  label: string
  value: string
  tone: 'mint' | 'sky' | 'amber'
}

const props = defineProps<{
  title: string
  status?: string | null
  publishedAt?: string | null
  horizonDays?: number | null
  goalSummary?: string | null
  planSummary?: string | null
  goalItems?: any[] | null
  /** 全部目标数（用于「查看全部」） */
  goalTotal?: number | null
  gender?: string | null
  staffName?: string | null
  staffAvatarUrl?: string | null
  historyMode?: boolean
}>()

const emit = defineEmits<{
  goGoals: []
  goChat: []
}>()

/** 方案总览首屏：默认展开充实核心指导 */
const summaryOpen = ref(true)
const avatarBroken = ref(false)

const heroImg = computed(() =>
  isMaleGender(props.gender) ? heroRunnerMaleImg : heroRunnerFemaleImg,
)

const isActive = computed(() => {
  if (props.historyMode) return false
  const s = String(props.status || '').toUpperCase()
  return !s || s === 'ACTIVE'
})

const statusPill = computed(() => {
  if (props.historyMode) return '历史'
  return isActive.value ? '进行中' : '已结束'
})

const startDotDate = computed(() => {
  const raw = props.publishedAt ? String(props.publishedAt).slice(0, 10) : ''
  if (!raw) return ''
  return raw.replace(/-/g, '.')
})

const planDayIndex = computed(() => {
  const raw = props.publishedAt ? String(props.publishedAt).slice(0, 10) : ''
  if (!raw) return null
  const start = new Date(`${raw}T00:00:00`)
  if (Number.isNaN(start.getTime())) return null
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  const diff = Math.floor((today.getTime() - start.getTime()) / 86400000) + 1
  return Math.max(1, diff)
})

const heroMeta = computed(() => {
  const parts: string[] = []
  if (startDotDate.value) parts.push(`${startDotDate.value} 起`)
  if (planDayIndex.value != null) parts.push(`第 ${planDayIndex.value} 天`)
  return parts.join(' · ')
})

const periodParts = computed(() => {
  const label = validityLabel(props.publishedAt, props.horizonDays)
  if (!label) return { range: '—', days: '' }
  const dotted = label
    .replace(/(\d{4})-(\d{2})-(\d{2})/g, '$1.$2.$3')
    .replace(/\s*~\s*/g, ' — ')
  const m = dotted.match(/^(.+?)（(\d+)\s*天）$/)
  if (m) return { range: m[1].trim(), days: `${m[2]}天` }
  return { range: dotted, days: '' }
})

const staffDisplay = computed(() => String(props.staffName || '').trim())
const showStaff = computed(() => !!staffDisplay.value)
/** 与首页一致：无真实头像时用本地 doctor.png，不编造 */
const staffAvatar = computed(() => {
  if (avatarBroken.value) return doctorAvatarImg
  const u = String(props.staffAvatarUrl || '').trim()
  return u || doctorAvatarImg
})

function fmtNum(n: number) {
  const r = Math.round(n * 10) / 10
  return Number.isInteger(r) ? String(r) : String(r)
}

function metricKey(item: any): string {
  return String(item?.metric || item?.goalCategory || '')
    .toUpperCase()
    .replace('BLOOD_PRESSURE', 'BP')
    .replace('BLOOD_GLUCOSE', 'FPG')
}

function capsuleFromItem(item: any): GoalCapsule | null {
  const m = metricKey(item)
  const name = String(item?.goalName || '')
  const unit = String(item?.unit || item?.metricSpec?.unit || '').trim()
  const baselineRaw = item?.baseline ?? item?.metricSpec?.baselineValue
  const baseline = baselineRaw != null ? Number(baselineRaw) : null
  const targetRaw = item?.target ?? item?.metricSpec?.targetValue
  const target = targetRaw != null ? Number(targetRaw) : null
  const min =
    item?.min != null
      ? Number(item.min)
      : item?.metricSpec?.targetMin != null
        ? Number(item.metricSpec.targetMin)
        : null
  const max =
    item?.max != null
      ? Number(item.max)
      : item?.metricSpec?.targetMax != null
        ? Number(item.metricSpec.targetMax)
        : null

  if (m === 'WEIGHT' || /体重/.test(name)) {
    if (baseline != null && Number.isFinite(baseline) && target != null && Number.isFinite(target)) {
      return {
        key: 'weight',
        label: '体重',
        value: `${fmtNum(baseline)}kg → ${fmtNum(target)}kg`,
        tone: 'mint',
      }
    }
    if (min != null && max != null) {
      return {
        key: 'weight',
        label: '体重',
        value: `${fmtNum(min)}－${fmtNum(max)} kg`,
        tone: 'mint',
      }
    }
    if (target != null && Number.isFinite(target)) {
      return {
        key: 'weight',
        label: '体重',
        value: `目标 ${fmtNum(target)}${unit || 'kg'}`,
        tone: 'mint',
      }
    }
  }

  if (m === 'BP' || /血压/.test(name)) {
    const bpText = String(item?.targetText || item?.metricSpec?.targetText || '').trim()
    const fromName = name.match(/(\d{2,3})\s*[/／]\s*(\d{2,3})/)
    if (fromName) {
      return {
        key: 'bp',
        label: '血压',
        value: `目标 <${fromName[1]}/${fromName[2]} mmHg`,
        tone: 'sky',
      }
    }
    if (bpText && /\d{2,3}\s*[/／]\s*\d{2,3}/.test(bpText)) {
      const hit = bpText.match(/(\d{2,3})\s*[/／]\s*(\d{2,3})/)!
      return {
        key: 'bp',
        label: '血压',
        value: `目标 <${hit[1]}/${hit[2]} mmHg`,
        tone: 'sky',
      }
    }
    if (max != null && Number.isFinite(max) && min != null && Number.isFinite(min) && max > 200) {
      // unlikely; fall through
    }
    if (max != null && Number.isFinite(max) && String(unit).toLowerCase().includes('mm')) {
      return {
        key: 'bp',
        label: '血压',
        value: `目标 <${fmtNum(max)} mmHg`,
        tone: 'sky',
      }
    }
  }

  if (m === 'FPG' || m === 'HBA1C' || /血糖|糖化/.test(name)) {
    const u = unit || (m === 'HBA1C' ? '%' : 'mmol/L')
    if (target != null && Number.isFinite(target)) {
      return {
        key: 'glucose',
        label: '血糖',
        value: `稳定在 ${fmtNum(target)} ${u}`,
        tone: 'amber',
      }
    }
    if (max != null && Number.isFinite(max)) {
      return {
        key: 'glucose',
        label: '血糖',
        value: `稳定在 ${fmtNum(max)} ${u}`,
        tone: 'amber',
      }
    }
  }

  return null
}

function capsulesFromSummary(text: string): GoalCapsule[] {
  const out: GoalCapsule[] = []
  const weight =
    text.match(/体重从\s*约?\s*(\d+(?:\.\d+)?)\s*kg\s*(?:降至|减至|降到|减到)\s*约?\s*(\d+(?:\.\d+)?)\s*kg/i) ||
    text.match(/(\d+(?:\.\d+)?)\s*kg\s*(?:降至|减至|→)\s*约?\s*(\d+(?:\.\d+)?)\s*kg/i)
  if (weight) {
    out.push({
      key: 'weight',
      label: '体重',
      value: `${weight[1]}kg → ${weight[2]}kg`,
      tone: 'mint',
    })
  }
  const bp = text.match(/(?:血压|家庭血压)[^0-9]{0,16}<?\s*(\d{2,3})\s*[/／]\s*(\d{2,3})/i)
  if (bp) {
    out.push({
      key: 'bp',
      label: '血压',
      value: `目标 <${bp[1]}/${bp[2]} mmHg`,
      tone: 'sky',
    })
  }
  const glu =
    text.match(/(?:空腹血糖|血糖)[^0-9]{0,12}(?:稳定在|控制在|约)?\s*约?\s*(\d+(?:\.\d+)?)/i) ||
    text.match(/约\s*(\d+(?:\.\d+)?)\s*mmol/i)
  if (glu) {
    out.push({
      key: 'glucose',
      label: '血糖',
      value: `稳定在 ${glu[1]} mmol/L`,
      tone: 'amber',
    })
  }
  return out
}

const allCapsules = computed((): GoalCapsule[] => {
  const items = Array.isArray(props.goalItems) ? props.goalItems : []
  const fromItems: GoalCapsule[] = []
  const seen = new Set<string>()
  for (const item of items) {
    const c = capsuleFromItem(item)
    if (!c || seen.has(c.key)) continue
    seen.add(c.key)
    fromItems.push(c)
  }
  const fromText = capsulesFromSummary(String(props.goalSummary || ''))
  for (const c of fromText) {
    if (seen.has(c.key)) continue
    seen.add(c.key)
    fromItems.push(c)
  }
  return fromItems
})

/** 首屏双列优先：血压左 + 体重右；不足再补血糖 */
const goalCapsules = computed((): GoalCapsule[] => {
  const all = allCapsules.value
  const bp = all.find((c) => c.key === 'bp')
  const wt = all.find((c) => c.key === 'weight')
  const glu = all.find((c) => c.key === 'glucose')
  if (bp && wt) return [bp, wt]
  return [bp, wt, glu].filter(Boolean).slice(0, 2) as GoalCapsule[]
})

const goalTotal = computed(() => {
  const n = Number(props.goalTotal)
  if (Number.isFinite(n) && n > 0) return n
  const items = Array.isArray(props.goalItems) ? props.goalItems.length : 0
  return Math.max(items, allCapsules.value.length)
})

const showViewAllGoals = computed(() => goalTotal.value > 2)

const planBullets = computed(() => {
  const raw = String(props.planSummary || '').trim()
  if (!raw) return [] as string[]
  return raw
    .split(/[；;。\n]+/)
    .map((s) => s.trim())
    .filter((s) => s.length >= 4)
})

function highlightHtml(text: string): string {
  const escape = (s: string) =>
    s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  let html = escape(text)
  const patterns: Array<[RegExp, string]> = [
    [/(控糖[、,与和]?控压|控压[、,与和]?控糖|稳步减重|控糖|控压)/g, 'mark'],
    [/(\d{3,4}\s*千卡)/g, 'mark'],
    [/(低强度|中等强度|高强度)/g, 'mark'],
    [/(\d+\s*周后复评|2\s*周后复评|复评)/g, 'mark'],
    [/(低盐少油|餐后慢走|久坐每小时起身)/g, 'bold'],
    [/(\d+\s*–\s*\d+\s*分钟|\d+\s*分钟)/g, 'bold'],
    [/(约?\s*\d+\s*ml)/gi, 'bold'],
  ]
  for (const [re, cls] of patterns) {
    html = html.replace(re, `<span class="hl-${cls}">$1</span>`)
  }
  return html
}

const planBulletHtmls = computed(() => planBullets.value.map((b) => highlightHtml(b)))

/** 收起时单行摘要预览（首屏默认展开，用户收起后仍有引导） */
const summaryPreview = computed(() => planBullets.value[0] || '')
</script>

<template>
  <div class="overview-page">
    <section class="hero-card" aria-label="方案概要">
      <div class="hero-main">
        <span class="pill" :class="{ ended: !isActive }">
          <i class="pill-dot" aria-hidden="true" />
          {{ statusPill }}
        </span>
        <h2>{{ title }}</h2>
        <p v-if="heroMeta" class="hero-meta">{{ heroMeta }}</p>
      </div>
      <div class="hero-art" aria-hidden="true">
        <img class="hero-img" :src="heroImg" alt="" draggable="false" />
      </div>
    </section>

    <section class="period-card" aria-label="方案周期">
      <span class="row-ico cal" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none">
          <rect x="3.5" y="5" width="17" height="15" rx="2.4" stroke="currentColor" stroke-width="1.7" />
          <path d="M8 3.6v3M16 3.6v3M3.5 9.6h17" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
        </svg>
      </span>
      <div class="period-body">
        <em>方案周期</em>
        <p class="period-line">
          <b>{{ periodParts.range }}</b>
          <span v-if="periodParts.days">({{ periodParts.days }})</span>
        </p>
      </div>
    </section>

    <!-- 专属健管师：与首页卡片视觉一致；无真实姓名则隐藏 -->
    <section v-if="showStaff" class="staff-card" aria-label="专属健管师">
      <div class="staff-l">
        <span class="staff-avatar" :class="{ online: isActive }" aria-hidden="true">
          <img class="staff-avatar-img" :src="staffAvatar" alt="" @error="avatarBroken = true" />
          <i v-if="isActive" class="avatar-online" />
        </span>
        <div class="staff-tx">
          <b>{{ staffDisplay }}</b>
          <span class="staff-sub" :class="{ online: isActive }">
            <i class="online-dot" aria-hidden="true" />
            {{ isActive ? '在线 · 随时为您服务' : '历史方案健管师' }}
          </span>
        </div>
      </div>
      <button v-if="!historyMode" type="button" class="staff-cta" @click="emit('goChat')">
        去沟通 ›
      </button>
    </section>

    <section v-if="goalCapsules.length" class="caps-card" aria-label="核心目标">
      <header v-if="showViewAllGoals" class="caps-hd">
        <em>核心目标</em>
        <button type="button" class="caps-more" @click="emit('goGoals')">查看全部目标 ›</button>
      </header>
      <div class="caps-grid" :class="{ duo: goalCapsules.length === 2 }">
        <article v-for="c in goalCapsules" :key="c.key" class="cap" :class="`tone-${c.tone}`">
          <span class="cap-svg" aria-hidden="true">
            <!-- 血压：爱心十字 -->
            <svg v-if="c.key === 'bp'" viewBox="0 0 24 24" fill="none">
              <path
                d="M12 20.2S4.6 15.4 4.6 10.2A3.9 3.9 0 0112 7.1a3.9 3.9 0 017.4 3.1c0 5.2-7.4 10-7.4 10z"
                fill="#3B82F6"
              />
              <path d="M12 9.4v4.2M9.9 11.5h4.2" stroke="#fff" stroke-width="1.5" stroke-linecap="round" />
            </svg>
            <!-- 体重：秤 -->
            <svg v-else-if="c.key === 'weight'" viewBox="0 0 24 24" fill="none">
              <rect x="4.2" y="3.6" width="15.6" height="14.2" rx="3" fill="#239B72" />
              <circle cx="12" cy="10.2" r="4.4" fill="#fff" />
              <circle cx="12" cy="10.2" r="2.8" stroke="#239B72" stroke-width="1.3" fill="none" />
              <circle cx="12" cy="10.2" r="1" fill="#239B72" />
              <path d="M12 10.2l2.1-1.9" stroke="#239B72" stroke-width="1.4" stroke-linecap="round" />
              <rect x="9.2" y="18.4" width="5.6" height="1.5" rx="0.75" fill="#239B72" opacity="0.85" />
            </svg>
            <!-- 血糖：水滴 -->
            <svg v-else viewBox="0 0 24 24" fill="none">
              <path
                d="M12 3.8C9.4 7.4 7.4 10.4 7.4 13.2a4.6 4.6 0 009.2 0c0-2.8-2-5.8-4.6-9.4z"
                fill="#F59E0B"
              />
              <ellipse cx="10.2" cy="11.4" rx="1.4" ry="2.1" transform="rotate(-18 10.2 11.4)" fill="#fff" opacity="0.85" />
            </svg>
          </span>
          <em>{{ c.label }}</em>
          <b>{{ c.value }}</b>
        </article>
      </div>
      <button
        v-if="showViewAllGoals"
        type="button"
        class="caps-more-bottom"
        @click="emit('goGoals')"
      >
        查看全部目标 ›
      </button>
    </section>

    <section v-if="planBullets.length" class="summary-card" aria-label="方案总结">
      <button
        type="button"
        class="summary-toggle"
        :aria-expanded="summaryOpen"
        @click="summaryOpen = !summaryOpen"
      >
        <span class="summary-toggle-l">
          <span class="row-ico doc" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none">
              <path
                d="M7 3.8h7.2L19 8.6V20a1.8 1.8 0 01-1.8 1.8H7A1.8 1.8 0 015.2 20V5.6A1.8 1.8 0 017 3.8z"
                stroke="currentColor"
                stroke-width="1.7"
                stroke-linejoin="round"
              />
              <path d="M14 3.8V8h4.6M8.4 12.2h7.2M8.4 15.6h7.2M8.4 19h4.4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
            </svg>
          </span>
          <span class="summary-hd-tx">
            <span class="summary-title">方案总结</span>
            <span v-if="!summaryOpen && summaryPreview" class="summary-preview">{{ summaryPreview }}</span>
          </span>
        </span>
        <span class="summary-toggle-r">
          <small>{{ summaryOpen ? '收起' : '展开' }}</small>
          <span class="summary-chev" :class="{ open: summaryOpen }" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" width="16" height="16">
              <path
                d="M6 9l6 6 6-6"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </span>
        </span>
      </button>
      <ul v-show="summaryOpen" class="summary-list">
        <li v-for="(html, i) in planBulletHtmls" :key="i" v-html="html" />
      </ul>
    </section>

    <aside class="cheer-card" aria-label="健康寄语">
      <span class="cheer-ico" aria-hidden="true">
        <svg viewBox="0 0 48 48" fill="none">
          <ellipse cx="24" cy="40" rx="10" ry="3.2" fill="#86EFAC" opacity="0.45" />
          <path d="M24 38c0-8 1.2-14.5 2.4-19.2" stroke="#059669" stroke-width="2.4" stroke-linecap="round" />
          <path
            d="M25.2 22.5c4.8-6.2 12.2-8.8 16.2-7.2 1.2 6.4-4.2 14.2-12.2 17.2-1.8.7-3.1.2-4-1.2z"
            fill="url(#cheerLeafA)"
          />
          <path
            d="M23.5 26c-5.5-5.8-13-7.2-16.5-5.2-.2 6.6 5.8 13.8 13.6 15.8 1.9.5 3.1-.2 2.9-1.8z"
            fill="url(#cheerLeafB)"
          />
          <defs>
            <linearGradient id="cheerLeafA" x1="28" y1="14" x2="36" y2="34" gradientUnits="userSpaceOnUse">
              <stop stop-color="#34D399" />
              <stop offset="1" stop-color="#059669" />
            </linearGradient>
            <linearGradient id="cheerLeafB" x1="14" y1="20" x2="22" y2="38" gradientUnits="userSpaceOnUse">
              <stop stop-color="#6EE7B7" />
              <stop offset="1" stop-color="#10B981" />
            </linearGradient>
          </defs>
        </svg>
      </span>
      <p>坚持就是胜利，让我们一起，遇见更健康的自己！</p>
    </aside>
  </div>
</template>

<style scoped>
.overview-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 12px 16px calc(60px + env(safe-area-inset-bottom, 0px));
  box-sizing: border-box;
}

.hero-card {
  position: relative;
  overflow: hidden;
  min-height: 148px;
  aspect-ratio: 2.55 / 1;
  max-height: 168px;
  padding: 18px 16px 16px;
  border-radius: 24px;
  background: linear-gradient(to bottom right, #f7fcf9 0%, #e8f7f1 55%, #d8f3ea 100%);
  box-shadow: 0 4px 18px rgba(15, 118, 110, 0.08);
  box-sizing: border-box;
}
.hero-main {
  position: relative;
  z-index: 10;
  max-width: 58%;
}
.pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 22px;
  padding: 0 10px 0 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  color: #059669;
  background: rgba(16, 185, 129, 0.16);
}
.pill.ended {
  color: #64748b;
  background: #e2e8f0;
}
.pill-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
  flex: none;
}
.hero-main h2 {
  margin: 12px 0 8px;
  font-size: 22px;
  font-weight: 900;
  letter-spacing: -0.03em;
  color: #102a43;
  line-height: 1.28;
}
.hero-meta {
  margin: 0;
  font-size: 13px;
  font-weight: 500;
  color: #64748b;
  line-height: 1.4;
}
.hero-art {
  position: absolute;
  inset: 0;
  z-index: 1;
  pointer-events: none;
  /* 底部平滑渐隐，消除半身截断硬边 */
  -webkit-mask-image: linear-gradient(to bottom, #000 82%, transparent 100%);
  mask-image: linear-gradient(to bottom, #000 82%, transparent 100%);
}
.hero-img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: right center;
  user-select: none;
  -webkit-user-drag: none;
}

.row-ico {
  flex: none;
  width: 40px;
  height: 40px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: #ecfdf5;
  color: #059669;
}
.row-ico svg {
  width: 18px;
  height: 18px;
  display: block;
}

.period-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 8px 28px rgba(15, 23, 42, 0.05);
  box-sizing: border-box;
}
.staff-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 6px 20px rgba(15, 23, 42, 0.05);
  box-sizing: border-box;
}
.period-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.period-body em {
  font-style: normal;
  font-size: 12px;
  font-weight: 600;
  color: #94a3b8;
  line-height: 1.3;
}
.period-line {
  margin: 0;
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
}
.period-line b {
  font-size: 15px;
  font-weight: 800;
  color: #102a43;
  letter-spacing: -0.01em;
  line-height: 1.35;
}
.period-line span {
  font-size: 12px;
  font-weight: 500;
  color: #94a3b8;
}

.staff-l {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 12px;
}
.staff-avatar {
  position: relative;
  flex: none;
  width: 48px;
  height: 48px;
  border-radius: 50%;
  background: #e2e8f0;
  border: 2px solid #d1fae5;
  box-shadow: 0 2px 8px rgba(16, 185, 129, 0.14);
  box-sizing: border-box;
}
.staff-avatar-img {
  width: 100%;
  height: 100%;
  border-radius: 50%;
  object-fit: cover;
  object-position: center 18%;
  display: block;
}
.avatar-online {
  position: absolute;
  right: 1px;
  bottom: 1px;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #10b981;
  border: 2px solid #fff;
  box-sizing: border-box;
  box-shadow: 0 0 0 1px rgba(16, 185, 129, 0.2);
}
.staff-tx {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.staff-tx b {
  font-size: 16px;
  font-weight: 800;
  color: #102a43;
  line-height: 1.2;
  letter-spacing: -0.02em;
}
.staff-sub {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  font-weight: 500;
  color: #64748b;
  line-height: 1.3;
}
.staff-sub.online {
  color: #64748b;
  font-weight: 500;
}
.online-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
  flex: none;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.18);
}
.staff-cta {
  flex: none;
  align-self: center;
  border: 0;
  background: #e8f6f1;
  color: #239b72;
  font-size: 12px;
  font-weight: 700;
  font-family: inherit;
  border-radius: 999px;
  padding: 6px 12px;
  cursor: pointer;
  white-space: nowrap;
  -webkit-tap-highlight-color: transparent;
}
.staff-cta:active {
  opacity: 0.85;
}

.caps-card {
  padding: 14px;
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 8px 28px rgba(15, 23, 42, 0.05);
  box-sizing: border-box;
}
.caps-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 10px;
  padding: 0 2px;
}
.caps-hd em {
  font-style: normal;
  font-size: 13px;
  font-weight: 700;
  color: #64748b;
}
.caps-more,
.caps-more-bottom {
  border: 0;
  background: transparent;
  color: #239b72;
  font-size: 12px;
  font-weight: 700;
  font-family: inherit;
  padding: 0;
  cursor: pointer;
}
.caps-more-bottom {
  display: block;
  width: 100%;
  text-align: center;
  margin-top: 10px;
  padding-top: 8px;
}
.caps-hd + .caps-grid + .caps-more-bottom {
  display: none; /* 有顶部入口时隐藏底部重复 */
}
.caps-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.cap {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px 10px;
  border-radius: 14px;
  min-width: 0;
  box-sizing: border-box;
}
.cap.tone-mint {
  background: linear-gradient(180deg, #ecf9f3 0%, #f5fcf9 100%);
  border: 1px solid #ddf3e9;
}
.cap.tone-sky {
  background: linear-gradient(180deg, #f0f7ff 0%, #f7fbff 100%);
  border: 1px solid #e1effa;
}
.cap.tone-amber {
  background: linear-gradient(180deg, #fff7ed 0%, #fffbf5 100%);
  border: 1px solid #ffedd5;
}
.cap-svg {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
}
.cap-svg svg {
  width: 24px;
  height: 24px;
  display: block;
}
.cap em {
  font-style: normal;
  font-size: 12px;
  font-weight: 600;
  color: #627d98;
}
.cap b {
  font-size: 13.5px;
  font-weight: 800;
  color: #102a43;
  letter-spacing: -0.03em;
  line-height: 1.3;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.summary-card {
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 8px 28px rgba(15, 23, 42, 0.05);
  overflow: hidden;
  box-sizing: border-box;
}
.summary-toggle {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 16px;
  border: 0;
  background: transparent;
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.summary-toggle-l {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  flex: 1;
}
.summary-hd-tx {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.summary-title {
  font-size: 15px;
  font-weight: 800;
  color: #102a43;
  line-height: 1.3;
}
.summary-preview {
  display: block;
  max-width: 100%;
  font-size: 12px;
  font-weight: 500;
  color: #94a3b8;
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.summary-toggle-r {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
}
.summary-toggle-r small {
  font-size: 13px;
  font-weight: 700;
  color: #239b72;
  white-space: nowrap;
}
.summary-chev {
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: #e8f6f1;
  color: #239b72;
  display: grid;
  place-items: center;
  transition: transform 0.25s ease;
}
.summary-chev svg {
  display: block;
}
.summary-chev.open {
  transform: rotate(180deg);
  background: #e8f6f1;
  color: #239b72;
}
.summary-list {
  margin: 0;
  padding: 0 16px 16px 16px;
  list-style: none;
  display: block;
}
.summary-list li {
  position: relative;
  margin: 0 0 12px;
  padding-left: 12px;
  font-size: 14px;
  font-weight: 500;
  color: #334155;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
}
.summary-list li:last-child {
  margin-bottom: 0;
}
.summary-list li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0.72em;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: rgba(148, 163, 184, 0.55);
}
.summary-list :deep(p) {
  margin: 0 0 16px;
  font-size: 14px;
  font-weight: 500;
  color: #334155;
  line-height: 1.8;
  white-space: pre-wrap;
}
.summary-list :deep(p:last-child) {
  margin-bottom: 0;
}
.summary-list :deep(.hl-mark) {
  color: #059669;
  font-weight: 700;
}
.summary-list :deep(.hl-bold) {
  color: #334155;
  font-weight: 700;
}

.cheer-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px;
  border-radius: 18px;
  background:
    radial-gradient(120% 90% at 100% 0%, rgba(16, 185, 129, 0.12), transparent 55%),
    linear-gradient(105deg, #ecfdf5 0%, #f0fdf4 48%, #e8f5e9 100%);
  box-shadow: 0 6px 20px rgba(16, 185, 129, 0.08);
  box-sizing: border-box;
}
.cheer-ico {
  flex: none;
  width: 44px;
  height: 44px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.72);
  display: grid;
  place-items: center;
  box-shadow: 0 2px 8px rgba(15, 118, 110, 0.08);
}
.cheer-ico svg {
  width: 34px;
  height: 34px;
  display: block;
}
.cheer-card p {
  margin: 0;
  flex: 1;
  min-width: 0;
  font-size: 14px;
  font-weight: 700;
  font-style: italic;
  color: #166534;
  line-height: 1.55;
  letter-spacing: 0.01em;
}
</style>
