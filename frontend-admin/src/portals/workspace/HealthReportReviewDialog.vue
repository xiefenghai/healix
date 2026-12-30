<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../shared/http'
import { emitAgentReportDraftSettled } from '../../shared/agent-events'
import HealthReportBody from '../../shared/HealthReportBody.vue'
import { resolveDisplayComment } from '../../shared/health-report-labels'
import { printReport } from '../../shared/health-report-print'
import {
  HIGHLIGHT_LABELS,
  INSIGHT_LABELS,
  ruleHighlights,
  type HighlightType,
  type ReportHighlight,
} from '../../shared/report-view'
import type { AssessmentGroup, AssessmentOverview } from '../../shared/assessment'

export interface HealthReportDetail {
  id: string
  peopleId?: string
  peopleName?: string
  title?: string
  periodType?: string
  periodStart?: string
  periodEnd?: string
  status?: string
  staffComment?: string | null
  publishedAt?: string
  publishedByName?: string
  workspaceTaskId?: string
  content?: Record<string, unknown> | null
}

export type ReportAiPrefill = {
  staffComment?: string
  nextFocus?: string
  quarterAdvice?: string
  insights?: Record<string, string> | null
  highlights?: ReportHighlight[] | null
  fromLlm?: boolean
  note?: string
}

const props = defineProps<{
  reportId: string | null
  /** 审阅模式：可刷新/发布/跳过；只读则仅看 */
  mode?: 'review' | 'readonly'
  /** 健管智能体对话带入的点评预填（不落库，人确认后发布） */
  aiPrefill?: ReportAiPrefill | null
  /** 患者 id 兜底（接口详情偶发未带 peopleId 时仍能通知驾驶舱） */
  peopleId?: string | null
}>()

const emit = defineEmits<{
  closed: []
  changed: []
  published: []
  /** 跳过本周期（驾驶舱应收掉确认发布气泡） */
  skipped: []
}>()

const open = ref(false)
const loading = ref(false)
const submitting = ref(false)
const report = ref<HealthReportDetail | null>(null)
const staffComment = ref('')
const nextFocus = ref('')
const quarterAdvice = ref('')
const aiLoading = ref(false)
const aiNote = ref('')
const exporting = ref(false)

const HIGHLIGHT_TYPES: HighlightType[] = ['GOOD', 'WATCH', 'FOCUS']
const insightDraft = ref<Record<string, string>>({})
const highlightDraft = ref<Record<HighlightType, string>>({ GOOD: '', WATCH: '', FOCUS: '' })
/** 只有 AI 生成或手动改过才随发布提交，避免把规则要点原样写进 narrative */
const extrasDirty = ref(false)

const insightKeys = computed(() =>
  Object.keys(INSIGHT_LABELS).filter((k) => k !== 'observations' || !!report.value?.content?.observations),
)

function setExtras(insights?: Record<string, string> | null, highlights?: ReportHighlight[] | null) {
  const next: Record<string, string> = {}
  for (const k of Object.keys(INSIGHT_LABELS)) next[k] = insights?.[k] || ''
  insightDraft.value = next
  const hl: Record<HighlightType, string> = { GOOD: '', WATCH: '', FOCUS: '' }
  for (const t of HIGHLIGHT_TYPES) {
    hl[t] = (highlights || []).filter((h) => h.type === t).map((h) => h.text).join('\n')
  }
  highlightDraft.value = hl
}

function extrasPayload() {
  if (!extrasDirty.value) return {}
  const insights: Record<string, string> = {}
  for (const [k, v] of Object.entries(insightDraft.value)) {
    if (v.trim()) insights[k] = v.trim()
  }
  const highlights = HIGHLIGHT_TYPES.flatMap((type) =>
    highlightDraft.value[type]
      .split('\n')
      .map((t) => t.trim())
      .filter(Boolean)
      .map((text) => ({ type, text })),
  )
  return { insights, highlights }
}

type AiSummary = ReportAiPrefill

const isReview = computed(() => props.mode !== 'readonly' && report.value?.status === 'DRAFT')
const isQuarter = computed(() => report.value?.periodType === 'QUARTER')
/** 发布门槛：必须有健管师寄语（可 AI 生成后改），避免空点评直接推给患者 */
const canPublish = computed(() => {
  if (!isReview.value) return false
  if (!staffComment.value.trim()) return false
  if (isQuarter.value && !quarterAdvice.value.trim()) return false
  return true
})
const publishBlockHint = computed(() => {
  if (!isReview.value) return ''
  if (!staffComment.value.trim()) return '请填写寄语后发布'
  if (isQuarter.value && !quarterAdvice.value.trim()) return '请填写阶段建议后再发布'
  return ''
})

const scrollRef = ref<HTMLElement | null>(null)
const sections = ref<Array<{ id: string; label: string }>>([])
const activeSec = ref('')
let spyLockUntil = 0

function sectionEl(id: string) {
  return scrollRef.value?.querySelector<HTMLElement>(`[data-sec="${id}"]`) || null
}

function collectSections() {
  const root = scrollRef.value
  if (!root) {
    sections.value = []
    return
  }
  sections.value = [...root.querySelectorAll<HTMLElement>('[data-sec]')].map((el) => ({
    id: el.dataset.sec || '',
    label: el.dataset.secLabel || el.dataset.sec || '',
  }))
  if (!sections.value.some((s) => s.id === activeSec.value)) activeSec.value = sections.value[0]?.id || ''
}

function jumpTo(id: string) {
  const root = scrollRef.value
  const el = sectionEl(id)
  if (!root || !el) return
  spyLockUntil = Date.now() + 600
  activeSec.value = id
  const top = el.getBoundingClientRect().top - root.getBoundingClientRect().top + root.scrollTop - 12
  root.scrollTo({ top, behavior: 'smooth' })
}

function onBodyScroll() {
  const root = scrollRef.value
  if (!root || Date.now() < spyLockUntil) return
  if (root.scrollTop + root.clientHeight >= root.scrollHeight - 4) {
    activeSec.value = sections.value[sections.value.length - 1]?.id || activeSec.value
    return
  }
  const line = root.getBoundingClientRect().top + 48
  let current = sections.value[0]?.id || ''
  for (const s of sections.value) {
    const el = sectionEl(s.id)
    if (el && el.getBoundingClientRect().top <= line) current = s.id
  }
  activeSec.value = current
}

watch(
  () => [report.value, loading.value, open.value],
  () => nextTick(collectSections),
  { flush: 'post' },
)

const commentPreview = computed(() => {
  if (!report.value || staffComment.value.trim()) return ''
  return resolveDisplayComment(null, report.value.content || null)
})

watch(
  () => props.reportId,
  async (id) => {
    if (!id) {
      open.value = false
      report.value = null
      return
    }
    open.value = true
    await load(id)
  },
)

const assessGroups = ref<AssessmentGroup[]>([])

async function loadAssessments(peopleId?: string) {
  assessGroups.value = []
  if (!peopleId) return
  try {
    const res = await api<{ data: AssessmentOverview }>(`/api/b/v1/patients/${peopleId}/assessments`)
    assessGroups.value = (res.data?.groups || []).filter((g) => g.applicable && g.latest)
  } catch {
    assessGroups.value = []
  }
}

function assessText(g: AssessmentGroup) {
  const s = g.latest
  if (!s) return ''
  if (s.status !== 'COMPLETE') return '资料不全'
  return s.levelLabel || s.tierLabel || ''
}

async function load(id: string) {
  loading.value = true
  try {
    const res = await api<{ data: HealthReportDetail }>(`/api/b/v1/health-reports/${id}`)
    report.value = res.data
    if (res.data.status === 'DRAFT' && props.mode !== 'readonly') void loadAssessments(res.data.peopleId)
    else assessGroups.value = []
    staffComment.value = res.data.staffComment || ''
    nextFocus.value = ''
    quarterAdvice.value = ''
    aiNote.value = ''
    const n = res.data.content?.narrative as
      | {
          nextFocus?: string
          quarterAdvice?: string
          insights?: Record<string, string> | null
          highlights?: ReportHighlight[] | null
        }
      | undefined
    if (n?.nextFocus) nextFocus.value = String(n.nextFocus)
    if (n?.quarterAdvice) quarterAdvice.value = String(n.quarterAdvice)
    extrasDirty.value = false
    setExtras(n?.insights, n?.highlights?.length ? n.highlights : ruleHighlights(res.data.content))
    applyAiPrefill(props.aiPrefill)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载报告失败')
    open.value = false
    emit('closed')
  } finally {
    loading.value = false
  }
}

function applyAiPrefill(p?: ReportAiPrefill | null) {
  if (!p || !report.value) return
  if (p.staffComment) staffComment.value = p.staffComment
  if (p.nextFocus) nextFocus.value = p.nextFocus
  if (p.quarterAdvice && isQuarter.value) {
    quarterAdvice.value = p.quarterAdvice
  }
  if (p.insights || p.highlights?.length) {
    setExtras(p.insights || insightDraft.value, p.highlights?.length ? p.highlights : null)
    extrasDirty.value = true
  }
  aiNote.value = p.note || '已从健管智能体填入点评草稿，请核对后发布'
}

watch(
  () => props.aiPrefill,
  (p) => {
    if (p && report.value && !loading.value) {
      applyAiPrefill(p)
    }
  },
)

/** 覆盖前先确认，避免冲掉健管师已写的内容 */
async function generateAiSummary() {
  if (!report.value) return
  const hasEdits = !!(staffComment.value.trim() || nextFocus.value.trim() || quarterAdvice.value.trim())
  if (hasEdits) {
    try {
      await ElMessageBox.confirm('将用 AI 草稿覆盖当前已填写内容，确认？', 'AI 生成点评', {
        type: 'warning',
        confirmButtonText: '覆盖',
        cancelButtonText: '取消',
      })
    } catch {
      return
    }
  }
  aiLoading.value = true
  aiNote.value = ''
  try {
    const res = await api<{ data: AiSummary }>(
      `/api/b/v1/health-reports/${report.value.id}/ai-summary`,
      { method: 'POST' },
    )
    const d = res.data || {}
    if (d.staffComment) staffComment.value = d.staffComment
    if (d.nextFocus) nextFocus.value = d.nextFocus
    if (isQuarter.value && d.quarterAdvice) quarterAdvice.value = d.quarterAdvice
    if (d.insights || d.highlights?.length) {
      setExtras(d.insights, d.highlights?.length ? d.highlights : ruleHighlights(report.value.content))
      extrasDirty.value = true
    }
    aiNote.value = d.fromLlm ? 'AI 草稿已填入，请核对后发布' : d.note || '已回退模板草稿'
    if (d.fromLlm) ElMessage.success('AI 草稿已生成')
    else ElMessage.warning(aiNote.value)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : 'AI 生成失败')
  } finally {
    aiLoading.value = false
  }
}

async function exportPdf() {
  if (!report.value) return
  exporting.value = true
  try {
    const ok = await printReport({
      id: report.value.id,
      title: report.value.title,
      peopleName: report.value.peopleName,
      periodType: report.value.periodType,
      periodStart: report.value.periodStart,
      periodEnd: report.value.periodEnd,
      status: report.value.status,
      staffComment: report.value.staffComment,
      publishedAt: report.value.publishedAt,
      publishedByName: report.value.publishedByName,
      content: report.value.content,
    })
    if (!ok) ElMessage.error('唤起打印失败，请检查浏览器设置')
  } finally {
    exporting.value = false
  }
}

async function refresh() {
  if (!report.value) return
  submitting.value = true
  try {
    const res = await api<{ data: HealthReportDetail }>(
      `/api/b/v1/health-reports/${report.value.id}/refresh`,
      { method: 'POST' },
    )
    report.value = res.data
    ElMessage.success('快照已刷新')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '刷新失败')
  } finally {
    submitting.value = false
  }
}

async function publish() {
  if (!report.value) return
  if (!staffComment.value.trim()) {
    ElMessage.warning('请先填写健管师寄语（可点「AI 生成点评」）后再发布给患者')
    return
  }
  if (isQuarter.value && !quarterAdvice.value.trim()) {
    ElMessage.warning('三个月报告须填写阶段建议')
    return
  }
  submitting.value = true
  try {
    const res = await api<{ data: HealthReportDetail }>(
      `/api/b/v1/health-reports/${report.value.id}/publish`,
      {
        method: 'POST',
        body: JSON.stringify({
          staffComment: staffComment.value.trim(),
          nextFocus: nextFocus.value || null,
          quarterAdvice: quarterAdvice.value || null,
          ...extrasPayload(),
        }),
      },
    )
    report.value = res.data
    ElMessage.success('已发布')
    const pid = String(report.value.peopleId || props.peopleId || '').trim()
    if (pid) {
      emitAgentReportDraftSettled({
        peopleId: pid,
        reason: 'published',
        reportId: report.value.id,
      })
    }
    emit('changed')
    emit('published')
    open.value = false
    emit('closed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '发布失败（请确认已领取任务）')
  } finally {
    submitting.value = false
  }
}

async function skip() {
  if (!report.value) return
  submitting.value = true
  try {
    const rid = report.value.id
    const pid = String(report.value.peopleId || props.peopleId || '').trim()
    await api(`/api/b/v1/health-reports/${rid}/skip`, {
      method: 'POST',
      body: JSON.stringify({ reason: null }),
    })
    ElMessage.success('已跳过本周期')
    if (pid) {
      emitAgentReportDraftSettled({
        peopleId: pid,
        reason: 'skipped',
        reportId: rid,
      })
    }
    emit('changed')
    emit('skipped')
    open.value = false
    emit('closed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '跳过失败（请确认已领取任务）')
  } finally {
    submitting.value = false
  }
}

function onClosed() {
  report.value = null
  emit('closed')
}
</script>

<template>
  <el-dialog
    v-model="open"
    :title="isReview ? '审阅管理报告' : '管理报告详情'"
    :width="isReview ? 'min(1440px, 96vw)' : 'min(1280px, 96vw)'"
    align-center
    destroy-on-close
    class="hr-review-dialog"
    @closed="onClosed"
  >
    <div v-if="loading" class="loading">加载中…</div>
    <div
      v-else-if="report"
      class="layout"
      :class="{ 'layout--review': isReview, 'layout--nav': sections.length > 2 }"
    >
      <nav v-if="sections.length > 2" class="sec-nav">
        <button
          v-for="s in sections"
          :key="s.id"
          type="button"
          class="sec-item"
          :class="{ on: activeSec === s.id }"
          @click="jumpTo(s.id)"
        >
          {{ s.label }}
        </button>
      </nav>
      <div ref="scrollRef" class="body-scroll" @scroll.passive="onBodyScroll">
        <HealthReportBody :report="report" :show-patient-comment="!isReview" />
      </div>
      <aside v-if="isReview" class="review-form">
        <div v-if="assessGroups.length" class="assess">
          <div class="review-form-title">疾病评估（仅内部参考，不进入报告）</div>
          <div v-for="g in assessGroups" :key="g.diseaseCode + g.engineCode" class="assess-row">
            <span class="assess-name">{{ g.diseaseLabel }}·{{ g.category === 'RISK' ? '患病风险' : '严重分层' }}</span>
            <div class="assess-tags">
              <span
                class="assess-tag"
                :data-tone="g.latest?.tone || 'info'"
              >{{ assessText(g) }}</span>
              <span v-if="g.latest?.suspicion" class="assess-tag" data-tone="danger">疑似</span>
            </div>
          </div>
        </div>
        <div class="review-form-title">发布前确认</div>
        <el-alert
          type="info"
          show-icon
          :closable="false"
          class="hint"
          title="须先填写健管师寄语再发布；建议先刷新快照，发布后内容冻结，患者端即可查看。"
        />
        <el-form label-position="top">
          <el-form-item required>
            <template #label>
              <div class="comment-label-row">
                <span>健管师寄语（必填）</span>
                <button
                  type="button"
                  class="ai-gen-btn"
                  :disabled="aiLoading || submitting"
                  @click="generateAiSummary"
                >
                  <span aria-hidden="true"></span>
                  {{ aiLoading ? '生成中…' : 'AI 生成点评' }}
                </button>
              </div>
            </template>
            <el-input
              v-model="staffComment"
              type="textarea"
              :autosize="{ minRows: 6, maxRows: 14 }"
              maxlength="1000"
              show-word-limit
              placeholder="写给患者看的寄语，用「您」说话；可先点「AI 生成点评」再改"
            />
            <p v-if="publishBlockHint" class="publish-hint">{{ publishBlockHint }}</p>
            <p v-else-if="aiNote" class="ai-hint-line">{{ aiNote }}</p>
            <div v-if="commentPreview" class="preview">
              <span class="preview-label">未填写时参考模板（发布前须改成正式寄语）：</span>{{ commentPreview }}
            </div>
          </el-form-item>
          <el-form-item label="下期关注（选填）">
            <el-input
              v-model="nextFocus"
              type="textarea"
              :autosize="{ minRows: 4, maxRows: 10 }"
              maxlength="500"
              show-word-limit
              placeholder="1–3 条请患者去做的动作，每条一行，例如：&#10;1. 建议您早餐后测血压并记录&#10;2. 漏打任务尽量当天补上"
            />
          </el-form-item>
          <el-form-item v-if="isQuarter" label="阶段建议（必填）" required>
            <el-input
              v-model="quarterAdvice"
              type="textarea"
              :autosize="{ minRows: 4, maxRows: 10 }"
              maxlength="1000"
              show-word-limit
              placeholder="对本季情况的小结，以及对您下阶段的建议（对患者说）"
            />
          </el-form-item>
          <el-collapse class="extras">
            <el-collapse-item name="extras">
              <template #title>
                要点卡与章节解读（选填）
                <span class="ai-hint extras-hint">{{ extrasDirty ? '将随发布更新' : '未修改则沿用当前内容' }}</span>
              </template>
              <div class="extras-grid">
                <el-form-item v-for="t in HIGHLIGHT_TYPES" :key="t" :label="HIGHLIGHT_LABELS[t]">
                  <el-input
                    v-model="highlightDraft[t]"
                    type="textarea"
                    :autosize="{ minRows: 2, maxRows: 5 }"
                    placeholder="每行一条，不超过 30 字"
                    @input="extrasDirty = true"
                  />
                </el-form-item>
              </div>
              <div class="extras-grid">
                <el-form-item v-for="k in insightKeys" :key="k" :label="`${INSIGHT_LABELS[k]}解读`">
                  <el-input
                    v-model="insightDraft[k]"
                    type="textarea"
                    :autosize="{ minRows: 1, maxRows: 4 }"
                    maxlength="120"
                    placeholder="一句话，显示在该章节顶部；留空则不显示"
                    @input="extrasDirty = true"
                  />
                </el-form-item>
              </div>
            </el-collapse-item>
          </el-collapse>
        </el-form>
      </aside>
    </div>
    <template #footer>
      <div class="footer">
        <template v-if="isReview">
          <button
            type="button"
            class="footer-ghost"
            :disabled="submitting"
            @click="refresh"
          >
            <span aria-hidden="true">↻</span>
            {{ submitting ? '刷新中…' : '刷新快照' }}
          </button>
          <div class="footer-right">
            <el-button class="footer-secondary" :loading="exporting" @click="exportPdf">
              导出 PDF
            </el-button>
            <el-button class="footer-secondary" :loading="submitting" @click="skip">
              跳过本周期
            </el-button>
            <el-tooltip
              :disabled="canPublish"
              :content="publishBlockHint"
              placement="top"
            >
              <span class="publish-wrap">
                <el-button
                  type="primary"
                  class="footer-primary"
                  :loading="submitting"
                  :disabled="!canPublish"
                  @click="publish"
                >
                  发布给患者
                </el-button>
              </span>
            </el-tooltip>
          </div>
        </template>
        <template v-else>
          <div class="footer-right">
            <el-button class="footer-secondary" :loading="exporting" @click="exportPdf">
              导出 PDF
            </el-button>
            <el-button @click="open = false">关闭</el-button>
          </div>
        </template>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.publish-wrap {
  display: inline-flex;
}
.loading {
  padding: 40px;
  text-align: center;
  color: var(--el-text-color-secondary);
}
.hint {
  margin-bottom: 12px;
}
.layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 14px;
  flex: 1 1 auto;
  min-height: 0;
}
.layout--review {
  grid-template-columns: minmax(0, 1fr) 380px;
}
.layout--nav {
  grid-template-columns: 84px minmax(0, 1fr);
}
.layout--nav.layout--review {
  grid-template-columns: 84px minmax(0, 1fr) 380px;
}
.sec-nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
  width: 84px;
  padding-left: 0;
  border-left: 2px solid var(--gray-200);
  overflow-y: auto;
}
.sec-item {
  position: relative;
  padding: 8px 10px;
  margin-left: -2px;
  border: none;
  border-left: 2px solid transparent;
  border-radius: 0;
  background: transparent;
  color: var(--gray-500);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
  transition: background 0.15s, color 0.15s, border-color 0.15s;
}
.sec-item:hover {
  background: var(--gray-100);
  color: var(--ink-750);
}
.sec-item.on {
  background: var(--blue-50);
  color: var(--el-color-primary, var(--blue-600));
  font-weight: 600;
  border-left-color: var(--el-color-primary, var(--blue-600));
}
.body-scroll {
  min-height: 0;
  overflow: auto;
  padding-right: 4px;
  scrollbar-gutter: stable;
}
.review-form {
  min-height: 0;
  overflow: auto;
  padding: 14px 14px 2px;
  border-radius: 14px;
  background: var(--el-fill-color-light);
}
@media (max-width: 1100px) {
  .sec-nav {
    display: none;
  }
  .layout,
  .layout--nav {
    grid-template-columns: minmax(0, 1fr);
  }
  .layout--review,
  .layout--nav.layout--review {
    grid-template-columns: minmax(0, 1fr) 340px;
  }
}
.review-form :deep(.el-textarea__inner) {
  line-height: 1.55;
  font-size: 13px;
}
.comment-label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
}
.ai-gen-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin: 0;
  padding: 2px 8px;
  border: 1px solid var(--blue-100);
  border-radius: 999px;
  background: var(--blue-50);
  color: var(--blue-600);
  font-size: 12px;
  font-weight: 500;
  line-height: 1.4;
  cursor: pointer;
}
.ai-gen-btn:hover:not(:disabled) {
  background: var(--blue-100);
}
.ai-gen-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.ai-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.ai-hint-line {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--gray-500);
  line-height: 1.4;
}
.publish-hint {
  margin: 6px 0 0;
  font-size: 12px;
  font-weight: 500;
  color: var(--rose-600);
  line-height: 1.4;
}
.assess {
  margin-bottom: 14px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--white);
  border: 1px solid var(--gray-200);
}
.assess-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 0;
  font-size: 12px;
}
.assess-name {
  flex: 1;
  min-width: 0;
  color: var(--ink-650);
}
.assess-tags {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 4px;
  flex-shrink: 0;
}
.assess-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--gray-100);
  color: var(--ink-650);
  font-size: 11px;
  font-weight: 600;
  line-height: 1.3;
}
.assess-tag[data-tone='danger'],
.assess-tag[data-tone='warning'] {
  background: var(--rose-100);
  color: var(--rose-700);
}
.assess-tag[data-tone='success'] {
  background: var(--success-50);
  color: var(--green-600);
}
.assess-tag[data-tone='info'] {
  background: var(--blue-50);
  color: var(--blue-600);
}
.review-form-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 8px;
}
.preview {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--white);
  font-size: 12px;
  line-height: 1.55;
  color: var(--el-text-color-regular);
}
.preview-label {
  color: var(--el-text-color-secondary);
}
.extras {
  margin-bottom: 12px;
  --el-collapse-header-bg-color: transparent;
  --el-collapse-content-bg-color: transparent;
}
.extras-hint {
  margin-left: 10px;
}
.extras-grid {
  display: grid;
  grid-template-columns: 1fr;
}
.footer {
  display: flex;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.footer-right {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
}
.footer-ghost {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin: 0;
  padding: 0 4px;
  border: 0;
  background: transparent;
  color: var(--gray-500);
  font-size: 13px;
  cursor: pointer;
  line-height: 32px;
}
.footer-ghost:hover:not(:disabled) {
  color: var(--el-color-primary);
}
.footer-ghost:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.footer-secondary {
  --el-button-bg-color: var(--white);
  --el-button-border-color: var(--gray-200);
  --el-button-text-color: var(--ink-650);
  --el-button-hover-bg-color: var(--gray-50);
  --el-button-hover-border-color: var(--gray-300);
  --el-button-hover-text-color: var(--ink-950);
}
.footer-primary {
  min-height: 36px;
  padding: 0 18px;
  font-weight: 600;
}
</style>
