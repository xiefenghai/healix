<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  applyWeightUnit,
  joinWhen,
  refreshRow,
  splitWhen,
  type ChatExtractIgnored,
  type ChatExtractReview,
  type ChatExtractRow,
} from '../../shared/chat-extract'
import { api } from '../../shared/http'
import {
  abnormalLabel,
  evaluateAbnormal,
  evaluateBloodPressureFlags,
  mergeMetricMeta,
  resolveGlucoseRange,
} from '../../shared/metric-ranges'
import { formatChatTime } from './care-chat-summary'

export interface ExtractTarget {
  messageIds?: string[]
  recentCount?: number
}

interface Row extends ChatExtractRow {
  sourceMessageId?: string
  sourceType?: string
  sourceAt?: string
  timeFromMessage?: boolean
  /** 后端给出的重复提示，用户改动后清除 */
  dupText?: string
}

interface Preview {
  enabled: boolean
  card?: ChatExtractReview | null
  notices?: string[]
  messageCount?: number
}

const props = defineProps<{
  peopleId: string
  patientName?: string
  target: ExtractTarget | null
  reextract?: boolean
  metricDict?: Record<string, string | undefined>
}>()
const emit = defineEmits<{ close: []; written: [messageIds: string[]] }>()

const MEALS = [
  { value: 'FASTING', label: '空腹' },
  { value: 'POSTPRANDIAL', label: '餐后' },
  { value: 'RANDOM', label: '随机' },
]
const BP_SCENES = [
  { value: 'HOME', label: '家庭自测' },
  { value: 'CLINIC', label: '诊室测量' },
]
const ARCHIVE_NUM: Record<string, [number, number, string]> = {
  'exercise.durationMin': [1, 300, '分钟'],
  'sleep.hours': [0.5, 24, '小时'],
  'lifestyle.smoking.cigarettesPerDay': [0, 100, '支'],
  'lifestyle.smoking.years': [0, 80, '年'],
  'lifestyle.smoking.quitYear': [1900, 2100, '年'],
}
const REASONS: Record<string, string> = {
  LAB_PANEL: '检查检验',
  MEDICATION: '用药',
  SYMPTOM: '症状',
  NOT_HABIT: '单次情况',
  INCOMPLETE_BP: '血压不完整',
  TOO_LONG: '内容过长',
}

const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const saveError = ref('')
const enabled = ref(true)
const notices = ref<string[]>([])
const messageCount = ref(0)
const cardId = ref('')
const rows = ref<Row[]>([])
const ignored = ref<ChatExtractIgnored[]>([])
const ignoredOpen = ref(false)
let seq = 0
let abort: AbortController | null = null

const groups = computed(() =>
  [
    { key: 'VITAL', title: '体征指标' },
    { key: 'ARCHIVE', title: '生活习惯' },
  ]
    .map((g) => ({ ...g, rows: rows.value.filter((r) => r.target === g.key) }))
    .filter((g) => g.rows.length),
)
const picked = computed(() => rows.value.filter((r) => !r.removed))
const blocked = computed(() => picked.value.filter((r) => r.status !== 'READY').length)
const subtitle = computed(() => {
  const scope = props.target?.messageIds?.length
    ? props.target.messageIds.length > 1
      ? `${props.target.messageIds.length} 条消息`
      : '单条消息'
    : messageCount.value
      ? `最近 ${messageCount.value} 条患者消息`
      : '最近的患者消息'
  return [props.patientName, scope].filter(Boolean).join(' · ')
})
const emptyTitle = computed(() => (enabled.value ? '未识别到可入档的指标或检查数据' : '暂时无法提取'))
const emptyText = computed(() => {
  if (notices.value.length) return notices.value.join('；')
  return '目前支持提取血压、血糖、心率、体重、腰围，以及饮食、运动、睡眠、烟酒等生活习惯。'
})

function num(v: unknown): number | null {
  if (v === '' || v == null) return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}

function check() {
  const seen = new Set<string>()
  for (const row of rows.value) {
    row.value = num(row.value)
    row.systolic = num(row.systolic)
    row.diastolic = num(row.diastolic)
    row.status = ''
    row.statusText = ''
    if (row.removed) continue
    refreshRow(row, rows.value)
    if (row.status !== 'READY') continue
    let problem = ''
    if (row.target === 'VITAL') {
      const key = `${row.code}|${row.measuredAt}`
      if (new Date(row.measuredAt!).getTime() > Date.now() + 60_000) problem = '测量时间不能晚于现在'
      else if (seen.has(key)) problem = '与另一条同一时刻，请调整时间'
      seen.add(key)
    } else if (ARCHIVE_NUM[row.code]) {
      const [min, max] = ARCHIVE_NUM[row.code]
      const n = num(row.archiveValue)
      if (n == null || n < min || n > max) problem = `请填写 ${min}–${max} 之间的数值`
    }
    if (problem) {
      row.status = 'INVALID'
      row.statusText = problem
    }
  }
}

function edited(row: Row) {
  row.dupText = ''
  saveError.value = ''
  check()
}

function toggle(row: Row) {
  row.removed = !row.removed
  saveError.value = ''
  check()
}

function setWhen(row: Row, part: 'date' | 'time', value: string | null) {
  const w = splitWhen(row.measuredAt)
  w[part] = value || ''
  row.measuredAt = joinWhen(w.date, w.time)
  row.timeFromMessage = false
  edited(row)
}

function chooseUnit(row: Row, unit: string) {
  if (unit !== 'kg' && unit !== '斤') return
  applyWeightUnit(row, unit)
  edited(row)
}

function flagOf(row: Row) {
  const meta = (t: string) => mergeMetricMeta(t, props.metricDict?.[t])
  if (row.code === 'BLOOD_PRESSURE') {
    const f = evaluateBloodPressureFlags(row.systolic, row.diastolic, meta('BLOOD_PRESSURE_SYS'), meta('BLOOD_PRESSURE_DIA'))
    return abnormalLabel(f.sys === 'H' || f.dia === 'H' ? 'H' : f.sys || f.dia)
  }
  if (row.value == null) return ''
  if (row.code === 'BLOOD_GLUCOSE') {
    return row.mealContext
      ? abnormalLabel(evaluateAbnormal(row.value, resolveGlucoseRange(meta(row.code), row.mealContext)))
      : ''
  }
  return row.code === 'HEART_RATE' ? abnormalLabel(evaluateAbnormal(row.value, meta(row.code))) : ''
}

function reasonOf(reason?: string) {
  if (!reason) return '暂不支持'
  if (REASONS[reason]) return REASONS[reason]
  return /[\u4e00-\u9fa5]/.test(reason) ? reason : '暂不支持'
}

function sourceOf(row: Row) {
  return [row.sourceType === 'IMAGE' ? '图片识别' : row.sourceType === 'FILE' ? '报告识别' : '原文', formatChatTime(row.sourceAt)].filter(Boolean).join(' · ')
}

const future = (d: Date) => d.getTime() > Date.now()

function prepare(items: ChatExtractRow[]): Row[] {
  const list: Row[] = items.map((r) => ({
    ...r,
    removed: r.status === 'DUPLICATE',
    dupText: r.status === 'DUPLICATE' ? r.statusText || '档案中已有相同记录' : '',
  }))
  // 同一档案字段有多个说法时默认只勾选最新的一条
  const taken = new Set<string>()
  for (const r of [...list].reverse()) {
    if (r.target !== 'ARCHIVE') continue
    if (taken.has(r.code)) r.removed = true
    taken.add(r.code)
  }
  return list
}

async function load() {
  const target = props.target
  abort?.abort()
  const mine = ++seq
  rows.value = []
  ignored.value = []
  notices.value = []
  cardId.value = ''
  messageCount.value = 0
  loadError.value = ''
  saveError.value = ''
  ignoredOpen.value = false
  enabled.value = true
  if (!target) {
    loading.value = false
    return
  }
  loading.value = true
  abort = new AbortController()
  try {
    const res = await api<{ data: Preview }>(`/api/b/v1/patients/${props.peopleId}/care-chat/extract`, {
      method: 'POST',
      body: JSON.stringify(target),
      signal: abort.signal,
    })
    if (mine !== seq) return
    const d = res.data
    enabled.value = d?.enabled !== false
    notices.value = d?.notices || []
    messageCount.value = d?.messageCount || 0
    cardId.value = d?.card?.messageId || ''
    rows.value = prepare(d?.card?.items || [])
    ignored.value = (d?.card?.ignored || []).filter((i) => i.quote)
    ignoredOpen.value = !rows.value.length
    check()
  } catch (e) {
    if (mine !== seq) return
    loadError.value = e instanceof Error && e.message ? e.message : '提取失败'
  } finally {
    if (mine === seq) loading.value = false
  }
}

watch(() => props.target, load, { immediate: true })
onBeforeUnmount(() => {
  seq++
  abort?.abort()
})

function close() {
  if (!saving.value) emit('close')
}

async function confirm() {
  check()
  if (saving.value || !cardId.value || !picked.value.length || blocked.value) return
  saving.value = true
  saveError.value = ''
  const chosen = picked.value
  try {
    await api(`/api/b/v1/cockpit/patients/${props.peopleId}/chat-extract/confirm`, {
      method: 'POST',
      body: JSON.stringify({
        messageId: cardId.value,
        rows: chosen.map((r) => ({
          id: r.id,
          target: r.target,
          code: r.code,
          quote: r.quote,
          value: r.value,
          systolic: r.systolic,
          diastolic: r.diastolic,
          unit: r.unit,
          sourceUnit: r.sourceUnit,
          measuredAt: r.measuredAt,
          mealContext: r.mealContext,
          bpContext: r.bpContext,
          archiveValue: r.archiveValue == null ? r.archiveValue : String(r.archiveValue).trim(),
          derived: r.derived,
        })),
        discardIds: rows.value.filter((r) => r.removed).map((r) => r.id),
      }),
    })
    ElMessage.success('已写入患者档案')
    emit('written', [...new Set(chosen.map((r) => r.sourceMessageId).filter((id): id is string => !!id))])
  } catch (e) {
    saveError.value = e instanceof Error && e.message ? e.message : '写入失败，请重试'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="!!target"
    width="760px"
    align-center
    append-to-body
    destroy-on-close
    class="care-extract-dialog"
    modal-class="care-extract-overlay"
    :show-close="false"
    :close-on-click-modal="!rows.length"
    :close-on-press-escape="!saving"
    :before-close="close"
  >
    <template #header="{ titleId }">
      <div class="ex-head">
        <span class="ex-mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 3.5v3M17 5h3M18.5 17v3M17 18.5h3" />
          </svg>
        </span>
        <div class="ex-head-copy">
          <h2 :id="titleId">提取数据入档</h2>
          <p>{{ subtitle }}</p>
        </div>
        <button type="button" class="ex-close" aria-label="关闭" :disabled="saving" @click="close">
          <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true">
            <path d="M4 4l8 8M12 4l-8 8" />
          </svg>
        </button>
      </div>
    </template>

    <div class="ex-body">
      <div v-if="loading" class="ex-loading" role="status">
        <p><i class="ex-dots" aria-hidden="true"><b /><b /><b /></i>AI 正在识别聊天与报告数据…</p>
        <div v-for="n in 3" :key="n" class="ex-skel" aria-hidden="true"><i /><i /></div>
      </div>

      <div v-else-if="loadError" class="ex-empty">
        <strong>这次没有提取成功</strong>
        <p>{{ loadError }}</p>
        <button type="button" class="ex-soft" @click="load">重新提取</button>
      </div>

      <template v-else>
        <div v-if="!rows.length" class="ex-empty">
          <span class="ex-empty-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <rect x="5" y="4" width="14" height="16" rx="3" /><path d="M9 10h6M9 14h3.5" />
            </svg>
          </span>
          <strong>{{ emptyTitle }}</strong>
          <p>{{ emptyText }}</p>
        </div>

        <template v-else>
          <p v-if="reextract" class="ex-note warn">这条消息此前已入档，请确认没有重复录入。</p>
          <p v-for="n in notices" :key="n" class="ex-note">{{ n }}</p>
        </template>

        <section v-for="g in groups" :key="g.key" class="ex-group">
          <h3>{{ g.title }}<span>{{ g.rows.length }}</span></h3>
          <article v-for="row in g.rows" :key="row.id" class="ex-row" :class="{ off: row.removed }">
            <input
              type="checkbox"
              class="ex-check"
              :checked="!row.removed"
              :disabled="saving"
              :aria-label="`写入${row.label}`"
              @change="toggle(row)"
            />
            <div class="ex-main">
              <div class="ex-line">
                <label class="ex-label" @click="!saving && toggle(row)">{{ row.label }}</label>

                <fieldset class="ex-fields" :disabled="row.removed || saving">
                  <template v-if="row.target === 'VITAL'">
                    <span class="ex-value">
                      <template v-if="row.code === 'BLOOD_PRESSURE'">
                        <input v-model="row.systolic" class="ex-input num" type="number" aria-label="收缩压" @input="edited(row)" />
                        <span class="ex-slash">/</span>
                        <input v-model="row.diastolic" class="ex-input num" type="number" aria-label="舒张压" @input="edited(row)" />
                      </template>
                      <input v-else v-model="row.value" class="ex-input num" type="number" step="0.1" :aria-label="`${row.label}数值`" @input="edited(row)" />
                      <select
                        v-if="row.code === 'WEIGHT' && row.unit !== 'kg'"
                        class="ex-input need"
                        value=""
                        aria-label="体重单位"
                        @change="chooseUnit(row, ($event.target as HTMLSelectElement).value)"
                      >
                        <option value="" disabled>单位</option>
                        <option value="kg">kg</option>
                        <option value="斤">斤</option>
                      </select>
                      <span v-else class="ex-unit">{{ row.unit }}</span>
                      <em v-if="flagOf(row)" class="ex-flag">{{ flagOf(row) }}</em>
                    </span>
                    <select
                      v-if="row.code === 'BLOOD_PRESSURE'"
                      v-model="row.bpContext"
                      class="ex-input"
                      aria-label="血压测量场景"
                      @change="edited(row)"
                    >
                      <option v-for="o in BP_SCENES" :key="o.value" :value="o.value">{{ o.label }}</option>
                    </select>
                    <select
                      v-else-if="row.code === 'BLOOD_GLUCOSE'"
                      :value="row.mealContext || ''"
                      class="ex-input"
                      :class="{ need: !row.mealContext }"
                      aria-label="血糖测量场景"
                      @change="row.mealContext = ($event.target as HTMLSelectElement).value; edited(row)"
                    >
                      <option value="" disabled>选择场景</option>
                      <option v-for="o in MEALS" :key="o.value" :value="o.value">{{ o.label }}</option>
                    </select>
                    <span class="ex-when">
                      <el-date-picker
                        :model-value="splitWhen(row.measuredAt).date || undefined"
                        type="date"
                        placeholder="日期"
                        format="YYYY-MM-DD"
                        value-format="YYYY-MM-DD"
                        :clearable="false"
                        :disabled="row.removed || saving"
                        :disabled-date="future"
                        :class="{ need: !splitWhen(row.measuredAt).date }"
                        class="ex-date"
                        aria-label="测量日期"
                        @update:model-value="setWhen(row, 'date', $event)"
                      />
                      <el-time-picker
                        :model-value="splitWhen(row.measuredAt).time || undefined"
                        placeholder="时刻"
                        format="HH:mm"
                        value-format="HH:mm"
                        :clearable="false"
                        :disabled="row.removed || saving"
                        :class="{ need: !splitWhen(row.measuredAt).time }"
                        class="ex-time"
                        aria-label="测量时刻"
                        @update:model-value="setWhen(row, 'time', $event)"
                      />
                    </span>
                  </template>
                  <template v-else>
                    <select v-if="row.options?.length" v-model="row.archiveValue" class="ex-input wide" :aria-label="row.label" @change="edited(row)">
                      <option v-for="o in row.options" :key="o.value" :value="o.value">{{ o.label }}</option>
                    </select>
                    <span v-else-if="ARCHIVE_NUM[row.code]" class="ex-value">
                      <input v-model="row.archiveValue" class="ex-input num" type="number" step="any" :aria-label="row.label" @input="edited(row)" />
                      <span class="ex-unit">{{ ARCHIVE_NUM[row.code][2] }}</span>
                    </span>
                    <input v-else v-model="row.archiveValue" class="ex-input wide" maxlength="40" :aria-label="row.label" @input="edited(row)" />
                    <span class="ex-current">档案现值：{{ row.currentDisplay || '空' }}</span>
                  </template>
                </fieldset>
              </div>

              <p class="ex-source" :title="row.quote">
                <span>{{ sourceOf(row) }}</span>{{ row.quote }}{{ row.quoteTruncated ? '…' : '' }}
              </p>
              <p v-if="row.dupText" class="ex-hint">{{ row.dupText }}{{ row.removed ? '，默认不写入' : '' }}</p>
              <p v-else-if="!row.removed && row.status !== 'READY'" class="ex-hint warn">{{ row.statusText }}</p>
              <p v-else-if="!row.removed && (row.timeFromMessage || row.sourceUnit === '斤' || row.derived)" class="ex-hint">
                {{
                  [
                    row.sourceUnit === '斤' ? `原文 ${row.sourceValue} 斤，已换算为 kg` : '',
                    row.timeFromMessage ? '原文未写明测量时间，已按消息发送时间预填' : '',
                    row.derived ? '按原文推算，可修改' : '',
                  ].filter(Boolean).join('；')
                }}
              </p>
            </div>
          </article>
        </section>

        <section v-if="ignored.length" class="ex-ignored">
          <button type="button" :aria-expanded="ignoredOpen" @click="ignoredOpen = !ignoredOpen">
            {{ ignored.length }} 条内容暂不支持从这里入档
            <span>{{ ignoredOpen ? '收起' : '查看' }}</span>
          </button>
          <ul v-if="ignoredOpen">
            <li v-for="(i, idx) in ignored" :key="idx"><span>{{ reasonOf(i.reason) }}</span>{{ i.quote }}</li>
          </ul>
        </section>
      </template>
    </div>

    <template #footer>
      <div class="ex-foot">
        <p v-if="saveError" class="ex-foot-msg err" role="alert">
          {{ saveError }}
          <button v-if="/重新提取|已作废/.test(saveError)" type="button" @click="load">重新提取</button>
        </p>
        <p v-else-if="rows.length" class="ex-foot-msg">
          已选 {{ picked.length }} / {{ rows.length }} 项<template v-if="blocked">，{{ blocked }} 项待补充</template>
        </p>
        <button type="button" class="ex-btn" :disabled="saving" @click="close">取消</button>
        <button
          type="button"
          class="ex-btn primary"
          :disabled="saving || loading || !picked.length || blocked > 0"
          @click="confirm"
        >{{ saving ? '写入中…' : '确认写入档案' }}</button>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.ex-head,
.ex-body,
.ex-foot {
  color: #1e293b;
}
.ex-head button,
.ex-body button,
.ex-body input,
.ex-body select,
.ex-foot button {
  font-family: inherit;
}
.ex-head button:focus-visible,
.ex-body button:focus-visible,
.ex-body input:focus-visible,
.ex-foot button:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.ex-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.ex-mark {
  display: grid;
  place-items: center;
  flex: none;
  width: 40px;
  height: 40px;
  border-radius: 12px;
  background: linear-gradient(135deg, #2563eb, #60a5fa);
  box-shadow: 0 6px 14px rgb(37 99 235 / 0.2);
  color: #fff;
}
.ex-mark svg {
  width: 21px;
  height: 21px;
}
.ex-head-copy {
  flex: 1;
  min-width: 0;
}
.ex-head h2 {
  margin: 0;
  color: #0f172a;
  font-size: 18px;
  font-weight: 700;
  line-height: 1.35;
}
.ex-head p {
  margin: 3px 0 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.45;
}
.ex-close {
  display: grid;
  place-items: center;
  flex: none;
  align-self: flex-start;
  width: 32px;
  height: 32px;
  margin: -4px -8px 0 0;
  padding: 0;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: #64748b;
  cursor: pointer;
}
.ex-close svg {
  width: 16px;
  height: 16px;
}
.ex-close:hover {
  background: #e3edfb;
  color: #1e293b;
}

.ex-loading p {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  margin: 8px 0 20px;
  color: #2563eb;
  font-size: 14px;
  font-weight: 500;
}
.ex-dots {
  display: inline-flex;
  gap: 4px;
}
.ex-dots b {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #3b82f6;
  animation: ex-pulse 1.2s ease-in-out infinite;
}
.ex-dots b:nth-child(2) { animation-delay: 0.15s; }
.ex-dots b:nth-child(3) { animation-delay: 0.3s; }
.ex-skel {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 10px;
  padding: 16px;
  border: 1px solid #edf2f9;
  border-radius: 14px;
}
.ex-skel i {
  width: 70%;
  height: 12px;
  border-radius: 6px;
  background: linear-gradient(90deg, #eef3fa 25%, #f7fafe 50%, #eef3fa 75%);
  background-size: 200% 100%;
  animation: ex-shimmer 1.6s linear infinite;
}
.ex-skel i + i {
  width: 45%;
  height: 10px;
}
@keyframes ex-pulse {
  0%, 100% { opacity: 0.3; transform: scale(0.8); }
  50% { opacity: 1; transform: scale(1); }
}
@keyframes ex-shimmer {
  from { background-position: 200% 0; }
  to { background-position: -200% 0; }
}

.ex-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 28px 24px;
  text-align: center;
}
.ex-empty-mark {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  margin-bottom: 14px;
  border-radius: 16px;
  background: #f1f6fd;
  color: #7c9cc7;
}
.ex-empty-mark svg {
  width: 26px;
  height: 26px;
}
.ex-empty strong {
  color: #1e293b;
  font-size: 15px;
  font-weight: 600;
}
.ex-empty p {
  max-width: 420px;
  margin: 8px 0 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.6;
}
.ex-soft {
  height: 32px;
  margin-top: 16px;
  padding: 0 16px;
  border: 1px solid #bfdbfe;
  border-radius: 999px;
  background: #eff6ff;
  color: #2563eb;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.ex-note {
  margin: 0 0 12px;
  padding: 9px 12px;
  border-radius: 10px;
  background: #f1f6fd;
  color: #475569;
  font-size: 13px;
  line-height: 1.5;
}
.ex-note.warn {
  background: #fff8eb;
  color: #92400e;
}

.ex-group + .ex-group {
  margin-top: 20px;
}
.ex-group h3 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 10px;
  color: #0f172a;
  font-size: 14px;
  font-weight: 650;
}
.ex-group h3 span {
  min-width: 20px;
  padding: 0 6px;
  box-sizing: border-box;
  border-radius: 999px;
  background: #eaf2ff;
  color: #2563eb;
  font-size: 12px;
  line-height: 20px;
  text-align: center;
}

.ex-row {
  display: flex;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid #d6e4f7;
  border-radius: 14px;
  background: #fff;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}
.ex-row + .ex-row {
  margin-top: 8px;
}
.ex-row.off {
  border-color: #edf1f6;
  background: #fafbfd;
}
.ex-row.off .ex-label,
.ex-row.off .ex-fields {
  opacity: 0.55;
}
.ex-check {
  flex: none;
  width: 16px;
  height: 16px;
  margin: 9px 0 0;
  accent-color: #2563eb;
  cursor: pointer;
}
.ex-main {
  flex: 1;
  min-width: 0;
}
.ex-line {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}
.ex-label {
  flex: none;
  width: 84px;
  color: #0f172a;
  font-size: 14px;
  font-weight: 600;
  line-height: 34px;
  cursor: pointer;
}
.ex-fields {
  display: flex;
  flex: 1;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}
.ex-value,
.ex-when {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.ex-when {
  margin-left: auto;
}
.ex-input {
  box-sizing: border-box;
  height: 34px;
  padding: 0 10px;
  border: 1px solid #dbe4f0;
  border-radius: 10px;
  outline: none;
  background: #f8fafc;
  color: #1e293b;
  font-size: 13.5px;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}
.ex-input:focus {
  border-color: #3b82f6;
  background: #fff;
  box-shadow: 0 0 0 3px rgb(59 130 246 / 0.14);
}
.ex-body .ex-input:focus-visible {
  outline: none;
}
.ex-input.num {
  width: 68px;
  padding: 0 6px;
  font-weight: 600;
  text-align: center;
  font-variant-numeric: tabular-nums;
  appearance: textfield;
  -moz-appearance: textfield;
}
.ex-input.num::-webkit-inner-spin-button,
.ex-input.num::-webkit-outer-spin-button {
  margin: 0;
  -webkit-appearance: none;
}
.ex-input.wide {
  width: 220px;
}
.ex-fields:not(:disabled) .ex-input.need {
  border-color: #f5c46b;
  background: #fffbeb;
  color: #92400e;
}
.ex-slash {
  color: #94a3b8;
}
.ex-unit,
.ex-current {
  color: #64748b;
  font-size: 12.5px;
  white-space: nowrap;
}
.ex-flag {
  color: #e11d48;
  font-size: 12px;
  font-style: normal;
  font-weight: 600;
  white-space: nowrap;
}

.ex-source {
  margin: 8px 0 0;
  overflow: hidden;
  color: #64748b;
  font-size: 12.5px;
  line-height: 18px;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.ex-source span {
  margin-right: 8px;
  color: #5b7aa6;
  font-variant-numeric: tabular-nums;
}
.ex-hint {
  margin: 4px 0 0;
  color: #8494a9;
  font-size: 12px;
  line-height: 18px;
}
.ex-hint.warn {
  color: #b45309;
}

.ex-ignored {
  margin-top: 16px;
  padding: 10px 14px;
  border-radius: 12px;
  background: #f6f8fb;
}
.ex-ignored button {
  display: flex;
  justify-content: space-between;
  width: 100%;
  padding: 0;
  border: 0;
  background: none;
  color: #64748b;
  font-size: 13px;
  cursor: pointer;
}
.ex-ignored button span {
  color: #2563eb;
}
.ex-ignored ul {
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}
.ex-ignored li {
  padding: 4px 0;
  color: #475569;
  font-size: 13px;
  line-height: 20px;
}
.ex-ignored li span {
  display: inline-block;
  margin-right: 8px;
  padding: 0 7px;
  border-radius: 6px;
  background: #e9eef5;
  color: #64748b;
  font-size: 12px;
}

.ex-foot {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
}
.ex-foot-msg {
  flex: 1;
  margin: 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.5;
  text-align: left;
}
.ex-foot-msg.err {
  color: #be123c;
}
.ex-foot-msg button {
  padding: 0 4px;
  border: 0;
  background: none;
  color: #2563eb;
  font-size: 13px;
  cursor: pointer;
}
.ex-btn {
  flex: none;
  height: 40px;
  padding: 0 20px;
  border: 1px solid #dbe4f0;
  border-radius: 12px;
  background: #fff;
  color: #475569;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}
.ex-btn:hover:not(:disabled) {
  border-color: #bfdbfe;
  background: #f8fafc;
  color: #2563eb;
}
.ex-btn.primary {
  min-width: 132px;
  border: 0;
  background: linear-gradient(135deg, #2563eb, #3b82f6);
  box-shadow: 0 6px 14px rgb(37 99 235 / 0.22);
  color: #fff;
}
.ex-btn.primary:hover:not(:disabled) {
  background: linear-gradient(135deg, #2563eb, #3b82f6);
  color: #fff;
  filter: brightness(1.06);
}
.ex-btn.primary:disabled {
  opacity: 0.5;
  box-shadow: none;
  cursor: not-allowed;
}

@media (prefers-reduced-motion: reduce) {
  .ex-dots b,
  .ex-skel i {
    animation: none;
  }
}
</style>

<style>
.el-overlay.care-extract-overlay {
  background-color: rgb(15 23 42 / 0.35) !important;
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
}
.care-extract-dialog.el-dialog {
  display: flex;
  flex-direction: column;
  max-width: calc(100vw - 32px);
  max-height: min(820px, calc(100vh - 48px));
  padding: 0;
  overflow: hidden;
  border-radius: 20px;
  box-shadow: 0 24px 60px rgb(15 23 42 / 0.16);
}
.care-extract-dialog .el-dialog__header {
  flex: none;
  margin: 0;
  padding: 22px 28px 18px;
  border-bottom: 1px solid #e6effa;
  background: linear-gradient(135deg, #e8f2ff 0%, #f8fbff 100%);
}
.care-extract-dialog .el-dialog__body {
  flex: 1 1 auto;
  min-height: 0;
  padding: 20px 28px 24px;
  overflow-x: hidden;
  overflow-y: auto;
}
.care-extract-dialog .el-dialog__footer {
  flex: none;
  padding: 16px 28px;
  border-top: 1px solid #edf2f7;
  background: #fafcff;
}
.care-extract-dialog .el-date-editor.ex-date { width: 128px; }
.care-extract-dialog .el-date-editor.ex-time { width: 92px; }
.care-extract-dialog .el-date-editor.el-input { height: 34px; }
.care-extract-dialog .el-date-editor .el-input__wrapper {
  padding: 0 10px;
  border-radius: 10px;
  background: #f8fafc;
  box-shadow: 0 0 0 1px #dbe4f0 inset;
}
.care-extract-dialog .el-date-editor .el-input__wrapper.is-focus {
  background: #fff;
  box-shadow: 0 0 0 1px #3b82f6 inset, 0 0 0 3px rgb(59 130 246 / 0.14);
}
.care-extract-dialog .el-date-editor.need:not(.is-disabled) .el-input__wrapper {
  background: #fffbeb;
  box-shadow: 0 0 0 1px #f5c46b inset;
}
.care-extract-dialog .el-date-editor .el-input__inner {
  color: #1e293b;
  font-size: 13.5px;
  font-variant-numeric: tabular-nums;
}
</style>
