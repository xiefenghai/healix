<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import targetBgImg from '../../assets/images/target-bg.png'
import RecordIcon from '../../shared/RecordIcon.vue'
import type { RecordIconName } from '../../shared/RecordIcon.vue'

const props = defineProps<{
  items?: any[]
  tipText?: string | null
}>()

const router = useRouter()

type GoalKind = 'weight' | 'bp' | 'glucose' | 'sleep' | 'exercise' | 'habit' | 'other'

type GoalCard = {
  key: string
  kind: GoalKind
  icon: RecordIconName
  title: string
  /** 主数值区（含比较符与数字），不含单位 */
  valueMain: string
  /** 医疗单位，单独小号展示 */
  valueUnit: string
  currentLabel: string
  hasCurrent: boolean
  recordPath: string | null
}

function formatNum(n: number, opts?: { forceOneDecimal?: boolean }) {
  if (!Number.isFinite(n)) return ''
  const r = Math.round(n * 10) / 10
  if (opts?.forceOneDecimal) return r.toFixed(1)
  return Number.isInteger(r) ? String(r) : String(r)
}

function metricOf(item: any): string {
  return String(item?.metric || item?.goalCategory || '')
    .toUpperCase()
    .replace('BLOOD_PRESSURE', 'BP')
    .replace('BLOOD_GLUCOSE', 'FPG')
    .replace('HABIT_ADHERENCE', 'HABIT')
}

function kindOf(item: any): GoalKind {
  const m = metricOf(item)
  const name = String(item?.goalName || item?.display || '')
  if (m === 'WEIGHT' || /体重|BMI|体脂/.test(name)) return 'weight'
  if (m === 'BP' || /血压/.test(name)) return 'bp'
  if (m === 'FPG' || m === 'HBA1C' || /血糖|糖化|空腹/.test(name)) return 'glucose'
  if (m === 'SLEEP' || /睡眠/.test(name)) return 'sleep'
  if (m === 'EXERCISE' || /运动|有氧|步数|慢走|步行|跑/.test(name)) return 'exercise'
  if (m === 'HABIT' || /习惯|打卡|依从/.test(name)) return 'habit'
  return 'other'
}

/** 与首页「记录入口」同一套 SVG */
function iconOf(kind: GoalKind): RecordIconName {
  if (kind === 'weight') return 'weight'
  if (kind === 'bp') return 'blood-pressure'
  if (kind === 'glucose') return 'blood-glucose'
  if (kind === 'sleep') return 'sleep'
  if (kind === 'exercise') return 'exercise'
  if (kind === 'habit') return 'mood'
  return 'weight'
}

/** 精炼指标名：禁止截断长句 */
function titleOf(item: any, kind: GoalKind): string {
  const m = metricOf(item)
  if (kind === 'weight' || m === 'WEIGHT') return '体重管理目标'
  if (kind === 'bp' || m === 'BP') return '血压目标'
  if (m === 'HBA1C') return '糖化血红蛋白目标'
  if (kind === 'glucose' || m === 'FPG') return '空腹血糖目标'
  if (kind === 'sleep') return '睡眠目标'
  if (kind === 'exercise') return '日常运动目标'
  if (kind === 'habit') return '日常执行目标'
  const name = String(item?.goalName || '').trim()
  if (name && name.length <= 10 && !/\d/.test(name)) return name.endsWith('目标') ? name : `${name}目标`
  return '健康目标'
}

function num(v: unknown): number | null {
  if (v == null || v === '') return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}

function unitOf(item: any, kind: GoalKind): string {
  const u = String(item?.unit || item?.metricSpec?.unit || '').trim()
  if (u) return u
  if (kind === 'weight') return 'kg'
  if (kind === 'bp') return 'mmHg'
  if (kind === 'glucose') {
    return metricOf(item) === 'HBA1C' ? '%' : 'mmol/L'
  }
  if (kind === 'sleep') return '小时'
  if (kind === 'exercise') return '分钟'
  if (kind === 'habit') return '%'
  return ''
}

function opPrefix(item: any): string {
  const op = String(item?.operator || item?.metricSpec?.operator || '').toUpperCase()
  if (op === 'LT' || op === '<') return '<'
  if (op === 'LTE' || op === '<=') return '≤'
  if (op === 'GT' || op === '>') return '>'
  if (op === 'GTE' || op === '>=') return '≥'
  return ''
}

/** 从叙述文案提取血糖阈值，如「稳定在约6 mmol/L」→ 约 6.0 + mmol/L */
function parseGlucoseFromText(blob: string): { main: string; unit: string } | null {
  const text = String(blob || '')
  if (!text) return null
  const hit =
    text.match(
      /(?:稳定在|控制在|维持在|降至|降到|目标)\s*(约)?\s*(≤|≥|<|>)?\s*(约)?\s*(\d+(?:\.\d+)?)\s*(mmol\s*\/?\s*L|%)?/i,
    ) ||
    text.match(/(约)\s*(\d+(?:\.\d+)?)\s*(mmol\s*\/?\s*L)/i) ||
    text.match(/(\d+(?:\.\d+)?)\s*(mmol\s*\/?\s*L)/i)
  if (!hit) return null
  const nums = hit.filter((x) => x != null && /^\d+(?:\.\d+)?$/.test(x))
  const n = nums[0]
  if (!n) return null
  const idx = text.indexOf(n)
  const nearby = text.slice(Math.max(0, idx - 6), idx + n.length + 10)
  const hasAbout = /约/.test(nearby)
  const op = nearby.match(/(≤|≥|<|>)/)?.[1]
  const unit = /%/i.test(nearby) && !/mmol/i.test(nearby) ? '%' : 'mmol/L'
  const shown = formatNum(Number(n), { forceOneDecimal: true })
  const main = op ? `${op} ${shown}` : hasAbout ? `约 ${shown}` : shown
  return { main, unit }
}

function parseTarget(item: any, kind: GoalKind): { main: string; unit: string } {
  const unit = unitOf(item, kind)
  const baseline = num(item?.baseline ?? item?.metricSpec?.baselineValue)
  const target = num(item?.target ?? item?.metricSpec?.targetValue)
  const min = num(item?.min ?? item?.metricSpec?.targetMin)
  const max = num(item?.max ?? item?.metricSpec?.targetMax)
  const sysMax = num(item?.sysMax ?? item?.metricSpec?.sysMax)
  const diaMax = num(item?.diaMax ?? item?.metricSpec?.diaMax)
  const prefix = opPrefix(item)
  const name = String(item?.goalName || '')
  const targetText = String(
    item?.targetText || item?.metricSpec?.targetText || item?.display || item?.evidence || '',
  ).trim()
  const blob = [name, targetText, String(item?.rationale || ''), String(item?.evidence || '')].join(' ')

  if (kind === 'bp') {
    if (sysMax != null && diaMax != null) {
      return { main: `< ${formatNum(sysMax)}/${formatNum(diaMax)}`, unit: 'mmHg' }
    }
    const fromName = name.match(/(\d{2,3})\s*[/／]\s*(\d{2,3})/)
    if (fromName) return { main: `< ${fromName[1]}/${fromName[2]}`, unit: 'mmHg' }
    const fromText = blob.match(/(\d{2,3})\s*[/／]\s*(\d{2,3})/)
    if (fromText) return { main: `< ${fromText[1]}/${fromText[2]}`, unit: 'mmHg' }
  }

  if (kind === 'weight') {
    if (baseline != null && target != null) {
      return { main: `${formatNum(baseline)} → ${formatNum(target)}`, unit: unit || 'kg' }
    }
    if (target != null) {
      const p = prefix || ''
      return { main: `${p ? `${p} ` : ''}${formatNum(target)}`, unit: unit || 'kg' }
    }
    if (min != null && max != null) {
      return { main: `${formatNum(min)} - ${formatNum(max)}`, unit: unit || 'kg' }
    }
    // 从叙述提取「降至 70 kg / 目标 70kg」；拒绝把 BMI 评估/称重频次整段塞进主数值
    const keyed = blob.match(
      /(?:降至|降到|减至|减到|目标|控制在|维持在)\s*(约)?\s*(≤|≥|<|>)?\s*(\d+(?:\.\d+)?)\s*(?:kg|公斤)?/i,
    )
    const plain = keyed ? null : blob.match(/(\d+(?:\.\d+)?)\s*(?:kg|公斤)/i)
    const hit = keyed || plain
    if (hit) {
      const n = keyed ? keyed[3] : plain![1]
      const shown = formatNum(Number(n))
      if (shown) {
        const op = keyed?.[2] || ''
        const about = !!keyed?.[1]
        return {
          main: op ? `${op} ${shown}` : about ? `约 ${shown}` : shown,
          unit: 'kg',
        }
      }
    }
    return { main: '待设定', unit: '' }
  }

  if (min != null && max != null) {
    return { main: `${formatNum(min)} - ${formatNum(max)}`, unit }
  }

  if (kind === 'glucose' && target != null) {
    const about = /约/.test(blob)
    const p = prefix || (about ? '' : '≤')
    const shown = formatNum(target, { forceOneDecimal: true })
    return {
      main: about && !prefix ? `约 ${shown}` : `${p ? `${p} ` : ''}${shown}`,
      unit: unit || 'mmol/L',
    }
  }

  if (target != null) {
    const p = prefix || (kind === 'bp' ? '≤' : kind === 'exercise' ? '≥' : '')
    return { main: `${p ? `${p} ` : ''}${formatNum(target)}`, unit }
  }

  if (max != null) {
    const shown = kind === 'glucose' ? formatNum(max, { forceOneDecimal: true }) : formatNum(max)
    return { main: `${prefix || '≤'} ${shown}`, unit: unit || (kind === 'glucose' ? 'mmol/L' : '') }
  }

  if (min != null) {
    return { main: `${prefix || '≥'} ${formatNum(min)}`, unit }
  }

  // 无结构化靶值时，从「稳定在约6 mmol/L」等叙述提取
  if (kind === 'glucose') {
    const fromGlu = parseGlucoseFromText(blob)
    if (fromGlu) return fromGlu
  }

  // 运动类：从名称解析「15 分钟」
  if (kind === 'exercise') {
    const mins = name.match(/(\d+)\s*分钟/) || targetText.match(/(\d+)\s*分钟/) || blob.match(/(\d+)\s*分钟/)
    if (mins) {
      const meal = /餐后/.test(blob)
      return { main: `≥ ${mins[1]}`, unit: meal ? '分钟/餐后' : '分钟' }
    }
  }

  // 短靶值文案可直接用；含 BMI/风险/频次/长叙述的一律不进主数值
  if (
    targetText &&
    targetText.length <= 18 &&
    !/逐步|建议|管理|BMI|风险|称重|每周|记录|习惯/.test(targetText)
  ) {
    const uHit = unit ? targetText.replace(new RegExp(`\\s*${unit}\\s*$`, 'i'), '').trim() : targetText
    return { main: uHit || targetText, unit }
  }

  return { main: '待设定', unit: '' }
}

function parseCurrent(item: any, kind: GoalKind): { label: string; has: boolean } {
  const unit = unitOf(item, kind)
  const text =
    item?.currentText ||
    item?.latestText ||
    item?.metricSpec?.latestText ||
    item?.latestDisplay
  if (typeof text === 'string' && text.trim()) {
    const t = text.trim()
    return { label: /当前/.test(t) ? t : `当前：${t}`, has: true }
  }

  if (kind === 'bp') {
    const sys = num(item?.currentSys ?? item?.latestSys ?? item?.systolic)
    const dia = num(item?.currentDia ?? item?.latestDia ?? item?.diastolic)
    if (sys != null && dia != null) {
      return { label: `当前：${formatNum(sys)}/${formatNum(dia)} mmHg`, has: true }
    }
  }

  const current = num(item?.current ?? item?.latestValue ?? item?.currentValue ?? item?.metricSpec?.latestValue)
  if (current != null) {
    return {
      label: `当前：${formatNum(current)}${unit ? ` ${unit}` : ''}`,
      has: true,
    }
  }
  return { label: '当前：暂无读数', has: false }
}

/** 仅核心体征保留「去记录」，避免四卡全是催办感 */
function recordPathOf(kind: GoalKind): string | null {
  if (kind === 'weight') return '/health/bmi'
  if (kind === 'bp') return '/health/bp'
  return null
}

const cards = computed<GoalCard[]>(() => {
  const list = Array.isArray(props.items) ? props.items : []
  return list
    .filter((i) => i && typeof i === 'object')
    .map((item, idx) => {
      const kind = kindOf(item)
      const target = parseTarget(item, kind)
      const current = parseCurrent(item, kind)
      // 体重箭头统一为简洁 →，收紧字距
      const valueMain =
        kind === 'weight' ? target.main.replace(/\s*→\s*|\s*->\s*|\s*—\s*/g, ' → ') : target.main
      return {
        key: String(item.goalId || item.metric || idx),
        kind,
        icon: iconOf(kind),
        title: titleOf(item, kind),
        valueMain,
        valueUnit: target.unit,
        currentLabel: current.label,
        hasCurrent: current.has,
        recordPath: current.has ? null : recordPathOf(kind),
      }
    })
})

const tip = computed(() => {
  let t = String(props.tipText || '').trim()
  if (!t && cards.value.length) {
    t = '建议您保持当前的健康生活方式，按方案执行，逐步达成健康目标。'
  }
  if (!t) return ''
  // 去掉后端摘要里的列表符号，避免「粉色圆点」残留观感
  return t
    .replace(/^[\s•●◆▪►▶·‧∙・]+/gm, '')
    .replace(/\n[\s•●◆▪►▶·‧∙・]+/g, '\n')
    .trim()
})

function goRecord(path: string) {
  void router.push(path)
}
</script>

<template>
  <section class="goals-page" aria-label="方案目标">
    <header class="sec-hd">
      <div class="sec-title-row">
        <span class="sec-ico" aria-hidden="true">
          <!-- 1:1 设计稿：双环靶心 + 右上箭矢 -->
          <svg viewBox="0 0 48 48" fill="none">
            <circle cx="22" cy="26" r="14" stroke="currentColor" stroke-width="3.2" />
            <circle cx="22" cy="26" r="7" stroke="currentColor" stroke-width="3.2" />
            <circle cx="22" cy="26" r="2.2" fill="currentColor" />
            <path
              d="M36.5 9.5L22 26"
              stroke="currentColor"
              stroke-width="3.2"
              stroke-linecap="round"
            />
            <path
              d="M29.8 9.2h7.4v7.4"
              stroke="currentColor"
              stroke-width="3.2"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </span>
        <h3>方案目标</h3>
      </div>
      <p class="sec-sub">多维度健康目标，助您科学管理健康</p>
    </header>

    <van-empty v-if="!cards.length" description="暂无已确认的方案目标" image-size="56" />

    <div v-else class="goals-grid">
      <article v-for="c in cards" :key="c.key" class="goal-card">
        <div class="goal-ico" aria-hidden="true">
          <RecordIcon :name="c.icon" :size="40" />
        </div>

        <em class="goal-name">{{ c.title }}</em>

        <p class="goal-val" :class="{ 'is-weight': c.kind === 'weight' }">
          <b>{{ c.valueMain }}</b>
          <span v-if="c.valueUnit" class="goal-unit">{{ c.valueUnit }}</span>
        </p>

        <div class="goal-cur">
          <span :class="{ empty: !c.hasCurrent }">{{ c.currentLabel }}</span>
          <button
            v-if="c.recordPath"
            type="button"
            class="goal-record"
            @click="goRecord(c.recordPath)"
          >
            去记录 ›
          </button>
        </div>
      </article>
    </div>

    <aside
      v-if="tip"
      class="tip-card"
      aria-label="目标说明"
      :style="{ backgroundImage: `url(${targetBgImg})` }"
    >
      <div class="tip-content target-note-text">
        <header class="tip-hd">
          <span class="tip-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none">
              <circle cx="12" cy="12" r="7.2" stroke="currentColor" stroke-width="1.8" />
              <circle cx="12" cy="12" r="3.6" stroke="currentColor" stroke-width="1.8" />
              <circle cx="12" cy="12" r="1.2" fill="currentColor" />
            </svg>
          </span>
          <strong>目标说明</strong>
        </header>
        <p class="tip-body">{{ tip }}</p>
      </div>
    </aside>
  </section>
</template>

<style scoped>
.goals-page {
  padding: 12px 16px calc(24px + env(safe-area-inset-bottom, 0px));
  box-sizing: border-box;
}

.sec-hd {
  margin-bottom: 0;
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
  box-sizing: border-box;
}
.sec-ico svg {
  width: 22px;
  height: 22px;
  display: block;
}
.sec-sub {
  margin: 6px 0 16px;
  font-size: 13px;
  font-weight: 500;
  color: #627d98;
  line-height: 1.4;
}

.goals-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  align-items: stretch;
}

.goal-card {
  padding: 16px 12px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.05);
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  align-items: center;
  text-align: center;
  gap: 8px;
  min-width: 0;
  height: 100%;
  min-height: 168px;
  box-sizing: border-box;
}

.goal-ico {
  display: grid;
  place-items: center;
  flex: none;
  line-height: 0;
}

.goal-name {
  margin: 0;
  font-style: normal;
  font-size: 13px;
  font-weight: 600;
  color: #627d98;
  line-height: 1.3;
  white-space: nowrap;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
}

.goal-val {
  margin: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: center;
  gap: 3px;
  max-width: 100%;
  line-height: 1.25;
  text-align: center;
}
.goal-val b {
  font-size: 20px;
  font-weight: 800;
  color: #102a43;
  letter-spacing: -0.04em;
  word-break: break-word;
}
.goal-val.is-weight b {
  font-size: 18px;
  letter-spacing: -0.05em;
}
.goal-unit {
  font-size: 12px;
  font-weight: 500;
  font-style: normal;
  color: #94a3b8;
  white-space: nowrap;
}

.goal-cur {
  margin-top: auto;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 0;
  width: 100%;
}
.goal-cur > span {
  font-size: 12px;
  font-weight: 500;
  color: #64748b; /* slate-500 */
  line-height: 1.35;
  word-break: break-word;
  text-align: center;
}
.goal-cur > span.empty {
  font-size: 12px;
  font-weight: 500;
  color: #64748b; /* slate-500，存在感更强 */
}
.goal-record {
  margin-top: 8px;
  border: 0;
  background: #f1f5f9;
  color: #64748b;
  font-family: inherit;
  font-size: 11px;
  font-weight: 600;
  border-radius: 999px;
  padding: 3px 10px;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.goal-record:active {
  opacity: 0.75;
}

.tip-card {
  position: relative;
  z-index: 0;
  isolation: isolate;
  margin-top: 14px;
  min-height: 150px;
  border-radius: 20px;
  overflow: hidden;
  box-sizing: border-box;
  background-color: #eef9f4;
  background-size: cover;
  background-position: right center;
  background-repeat: no-repeat;
}
/* 遮住底图左上角黄色灯泡，仅保留右侧箭靶氛围 */
.tip-card::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: 1;
  pointer-events: none;
  background: linear-gradient(
    90deg,
    #f3fbf7 0%,
    #f3fbf7 38%,
    rgba(243, 251, 247, 0.72) 52%,
    rgba(243, 251, 247, 0) 68%
  );
}
.tip-card::after {
  display: none;
  content: none;
}
.target-note-text {
  position: relative;
  z-index: 1;
  max-width: 70%;
  padding: 22px 60px 22px 20px;
  box-sizing: border-box;
}
.tip-hd {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 28px;
  margin-bottom: 10px;
}
.tip-mark {
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: #e8f6f1;
  color: #239b72;
  display: grid;
  place-items: center;
}
.tip-mark svg {
  width: 16px;
  height: 16px;
  display: block;
}
.tip-hd strong {
  font-size: 14px;
  font-weight: 800;
  color: #102a43;
  line-height: 1.3;
}
.tip-body,
.tip-body * {
  list-style: none !important;
}
.tip-body::before,
.tip-body::after,
.target-note-text::before,
.target-note-text::after,
.tip-content::before,
.tip-content::after {
  content: none !important;
  display: none !important;
}
.tip-body {
  position: relative;
  z-index: 1;
  margin: 0;
  padding: 0;
  max-width: 100%;
  font-size: 13px;
  font-weight: 500;
  color: #334e68;
  line-height: 1.8;
  text-align: left;
  text-align-last: left;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
