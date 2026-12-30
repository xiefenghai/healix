<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { MagicStick, Promotion } from '@element-plus/icons-vue'

export type ReviseChatRole = 'user' | 'assistant' | 'system'
export type ReviseChatTone = 'default' | 'success' | 'danger' | 'muted'
export type ReviseProposalStatus = 'pending' | 'applied' | 'rejected'

/** 结构化修订卡：前后对比 + 真实待确认状态 */
export interface ReviseProposal {
  id: string
  moduleKey: string
  moduleLabel: string
  beforeText: string
  afterText: string
  reason: string
  status: ReviseProposalStatus
}

export interface ReviseChatMessage {
  id: string
  role: ReviseChatRole
  content: string
  tone?: ReviseChatTone
  at?: number
  proposals?: ReviseProposal[]
}

const QUICK_PROMPTS = [
  '优化运动计划',
  '调整饮食结构',
  '添加血糖监测任务',
] as const

const props = withDefaults(
  defineProps<{
    messages: ReviseChatMessage[]
    sending?: boolean
    progress?: string
    /** 手动编辑中：禁用输入，避免与就地改字抢写 */
    disabled?: boolean
    /** 标题区关联患者（展示用） */
    patientName?: string
    /** 标题区关联方案版本标签，如「草稿 v3」 */
    draftLabel?: string
  }>(),
  { sending: false, progress: '', disabled: false, patientName: '', draftLabel: '' },
)

const inputLocked = computed(() => props.sending || props.disabled)

const emit = defineEmits<{
  send: [text: string]
  'apply-proposal': [messageId: string]
  'reject-proposal': [messageId: string]
}>()

const STATUS_LABEL: Record<ReviseProposalStatus, string> = {
  pending: '待确认',
  applied: '已应用',
  rejected: '已拒绝',
}

function messageHasPending(msg: ReviseChatMessage) {
  return !!msg.proposals?.some((p) => p.status === 'pending')
}

const input = ref('')
const inputFocused = ref(false)
const collapsed = ref(false)
const listEl = ref<HTMLElement | null>(null)
const textareaRef = ref<{ focus?: () => void; $el?: HTMLElement } | null>(null)

const hasText = computed(() => input.value.trim().length > 0)
/** 聚焦或已输入时，发送钮“苏醒” */
const sendAwake = computed(() => inputFocused.value || hasText.value)

/** 仅欢迎语时展示快捷建议 */
const showQuickPrompts = computed(() => {
  if (props.sending || props.disabled) return false
  if (props.messages.length === 0) return true
  if (props.messages.length === 1 && props.messages[0]?.role === 'assistant') return true
  return false
})

watch(
  () => [props.messages.length, props.progress, props.sending] as const,
  async () => {
    await nextTick()
    const el = listEl.value
    if (el) el.scrollTop = el.scrollHeight
  },
)

function onFocus() {
  inputFocused.value = true
}

function onBlur() {
  inputFocused.value = false
}

function submit() {
  if (inputLocked.value) return
  const text = input.value.trim()
  if (!text) {
    ElMessage.info('请先输入要修改的内容')
    void focusInput()
    return
  }
  emit('send', text)
  input.value = ''
}

function applyQuickPrompt(text: string) {
  if (inputLocked.value) return
  input.value = text
  void focusInput()
}

/** 供顶栏「AI 协助修改」聚焦输入框 */
async function focusInput() {
  if (props.disabled) {
    ElMessage.info('请先点「完成编辑」退出手动编辑，再使用 AI 修订')
    return
  }
  await nextTick()
  const inst = textareaRef.value as unknown as {
    focus?: () => void
    textarea?: HTMLTextAreaElement
    $el?: HTMLElement
  } | null
  if (inst?.focus) {
    inst.focus()
    inputFocused.value = true
    return
  }
  const native =
    inst?.textarea ||
    (inst?.$el?.querySelector?.('textarea') as HTMLTextAreaElement | null) ||
    null
  native?.focus()
  if (native) inputFocused.value = true
}

defineExpose({ focusInput })
</script>

<template>
  <section
    class="revise-panel"
    :class="{ 'is-disabled': disabled, 'is-collapsed': collapsed }"
    aria-label="AI 方案修订助手"
  >
    <header class="revise-panel__head">
      <div class="revise-panel__title-row">
        <span class="revise-panel__icon" aria-hidden="true">
          <el-icon :size="15"><MagicStick /></el-icon>
        </span>
        <div class="revise-panel__titles">
          <h4 class="revise-panel__title">AI 方案修订助手</h4>
          <p v-if="!collapsed" class="revise-panel__sub">
            {{
              disabled
                ? '手动编辑中，完成后可再使用 AI 修订'
                : '基于患者资料和当前方案，协助你生成、调整和完善健康管理措施。'
            }}
          </p>
        </div>
      </div>
      <button
        type="button"
        class="revise-panel__collapse"
        :aria-expanded="!collapsed"
        @click="collapsed = !collapsed"
      >
        {{ collapsed ? '展开' : '收起' }}
      </button>
    </header>

    <div v-show="!collapsed" ref="listEl" class="revise-panel__chat" aria-live="polite">
      <template v-for="msg in messages" :key="msg.id">
        <div
          v-if="msg.content && !(msg.proposals?.length && !msg.content.trim())"
          class="revise-panel__bubble"
          :data-role="msg.role"
          :data-tone="msg.tone || 'default'"
        >
          <div class="revise-panel__bubble-body">{{ msg.content }}</div>
        </div>
        <div v-if="msg.proposals?.length" class="revise-panel__proposals">
          <article
            v-for="p in msg.proposals"
            :key="p.id"
            class="revise-card"
            :data-status="p.status"
          >
            <header class="revise-card__head">
              <div class="revise-card__titles">
                <h5 class="revise-card__title">{{ p.moduleLabel }}调整建议</h5>
                <p class="revise-card__module">修改模块：{{ p.moduleLabel }}</p>
              </div>
              <span class="revise-card__status" :data-status="p.status">
                {{ STATUS_LABEL[p.status] }}
              </span>
            </header>
            <div class="revise-card__block">
              <span class="revise-card__label">原方案</span>
              <p class="revise-card__text">{{ p.beforeText || '（无）' }}</p>
            </div>
            <div class="revise-card__block is-after">
              <span class="revise-card__label">建议修改</span>
              <p class="revise-card__text">{{ p.afterText || '（无）' }}</p>
            </div>
            <div v-if="p.reason" class="revise-card__block">
              <span class="revise-card__label">修改原因</span>
              <p class="revise-card__text">{{ p.reason }}</p>
            </div>
          </article>
          <div v-if="messageHasPending(msg)" class="revise-panel__proposal-actions">
            <button
              type="button"
              class="revise-panel__action is-ghost"
              :disabled="inputLocked"
              @click="emit('reject-proposal', msg.id)"
            >
              拒绝
            </button>
            <button
              type="button"
              class="revise-panel__action is-primary"
              :disabled="inputLocked"
              @click="emit('apply-proposal', msg.id)"
            >
              确认应用
            </button>
          </div>
        </div>
      </template>
      <div
        v-if="sending"
        class="revise-panel__bubble"
        data-role="assistant"
        data-tone="muted"
      >
        <div class="revise-panel__bubble-body">{{ progress || '正在按你的意见修订…' }}</div>
      </div>

      <div v-if="showQuickPrompts" class="revise-panel__hints">
        <p class="revise-panel__hints-lead">
          你可以直接告诉我希望调整的方案内容，我会结合当前患者资料和方案草稿，为你提供修改建议。
        </p>
        <div class="revise-panel__chips" role="list">
          <button
            v-for="chip in QUICK_PROMPTS"
            :key="chip"
            type="button"
            class="revise-panel__chip"
            role="listitem"
            :disabled="inputLocked"
            @click="applyQuickPrompt(chip)"
          >
            {{ chip }}
          </button>
        </div>
      </div>
    </div>

    <div v-show="!collapsed" class="revise-panel__composer">
      <el-input
        ref="textareaRef"
        v-model="input"
        type="textarea"
        :autosize="{ minRows: 2, maxRows: 5 }"
        maxlength="500"
        resize="none"
        :placeholder="
          disabled
            ? '手动编辑中，请先点「完成编辑」'
            : '请输入你的修订需求…'
        "
        :disabled="inputLocked"
        class="revise-panel__textarea"
        @focus="onFocus"
        @blur="onBlur"
        @keydown.enter.exact.prevent="submit"
      />
      <button
        type="button"
        class="revise-panel__send"
        :class="{
          'is-awake': sendAwake && !inputLocked,
          'is-idle': !sendAwake && !inputLocked,
        }"
        :disabled="inputLocked"
        :aria-label="sending ? '修订中' : disabled ? '手动编辑中' : '发送'"
        @click="submit"
      >
        <el-icon v-if="!sending" :size="16"><Promotion /></el-icon>
        <span v-else class="revise-panel__send-spin" />
      </button>
    </div>
  </section>
</template>

<style scoped>
.revise-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
  height: 100%;
  background: #fff;
  border: 1px solid #c6e2ff;
  border-radius: 12px;
  box-shadow: 0 1px 2px rgba(22, 119, 255, 0.04);
  overflow: hidden;
}

.revise-panel.is-collapsed {
  height: auto;
  flex: 0 0 auto;
}

.revise-panel.is-disabled {
  opacity: 0.72;
}

.revise-panel__collapse {
  flex-shrink: 0;
  border: 0;
  background: transparent;
  color: #1677ff;
  font-size: 12px;
  font-weight: 650;
  cursor: pointer;
  padding: 0;
}

.revise-panel.is-disabled .revise-panel__composer {
  pointer-events: none;
}

.revise-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex: 0 0 auto;
  padding: 14px 16px 12px;
  border-bottom: 1px solid #e8f3ff;
  background: #fff;
}

.revise-panel__title-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.revise-panel__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  margin-top: 1px;
  border-radius: 8px;
  color: var(--brand-600, #1e63d9);
  background: var(--brand-50, #eaf2ff);
  flex-shrink: 0;
}

.revise-panel__titles {
  min-width: 0;
  flex: 1;
}

.revise-panel__title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--ink-900, #0f172a);
  letter-spacing: 0.01em;
  line-height: 1.35;
}

.revise-panel__sub {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--ink-500, #64748b);
}

.revise-panel__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
}

.revise-panel__meta-chip {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  color: var(--brand-700, #174db0);
  background: var(--brand-50, #eaf2ff);
  border: 1px solid var(--brand-100, #d6e6ff);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.revise-panel__meta-chip.is-muted {
  color: var(--ink-600, #475569);
  background: var(--ink-50, #f8fafc);
  border-color: var(--ink-200, #e2e8f0);
  font-weight: 500;
}

.revise-panel__chat {
  flex: 1 1 auto;
  min-height: 180px;
  overflow-y: auto;
  padding: 14px 14px 10px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  background: var(--ink-35, #f6f8fa);
}

.revise-panel__bubble {
  max-width: 94%;
  display: flex;
}

.revise-panel__bubble[data-role='user'] {
  align-self: flex-end;
}

.revise-panel__bubble[data-role='assistant'],
.revise-panel__bubble[data-role='system'] {
  align-self: start;
}

.revise-panel__bubble-body {
  padding: 9px 12px;
  border-radius: 12px;
  font-size: 13px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
}

.revise-panel__bubble[data-role='user'] .revise-panel__bubble-body {
  background: var(--brand-500, #2c7ef8);
  color: #fff;
  border-bottom-right-radius: 4px;
}

.revise-panel__bubble[data-role='assistant'] .revise-panel__bubble-body,
.revise-panel__bubble[data-role='system'] .revise-panel__bubble-body {
  background: var(--white, #fff);
  color: var(--ink-800, #1e293b);
  border: 1px solid var(--ink-200, #e2e8f0);
  border-bottom-left-radius: 4px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}

.revise-panel__bubble[data-tone='success'] .revise-panel__bubble-body {
  background: var(--success-50, #ecfdf5);
  color: var(--success-800, #065f46);
  border-color: var(--success-200, #a7f3d0);
}

.revise-panel__bubble[data-tone='danger'] .revise-panel__bubble-body {
  background: #fef2f2;
  color: #b91c1c;
  border-color: #fecaca;
}

.revise-panel__bubble[data-tone='muted'] .revise-panel__bubble-body {
  background: var(--white, #fff);
  color: var(--ink-600, #475569);
  border-color: var(--ink-200, #e2e8f0);
}

.revise-panel__proposals {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
}

.revise-card {
  width: 100%;
  padding: 12px;
  border-radius: 12px;
  border: 1px solid var(--ink-200, #e2e8f0);
  background: var(--white, #fff);
  box-sizing: border-box;
}

.revise-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}

.revise-card__titles {
  min-width: 0;
}

.revise-card__title {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: var(--ink-900, #0f172a);
  line-height: 1.35;
}

.revise-card__module {
  margin: 4px 0 0;
  font-size: 11px;
  color: var(--ink-500, #64748b);
}

.revise-card__status {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.4;
  background: var(--amber-50, #fffbeb);
  color: var(--amber-800, #92400e);
  border: 1px solid var(--amber-200, #fde68a);
}

.revise-card__status[data-status='applied'] {
  background: var(--success-50, #ecfdf5);
  color: var(--success-800, #065f46);
  border-color: var(--success-200, #a7f3d0);
}

.revise-card__status[data-status='rejected'] {
  background: var(--ink-50, #f8fafc);
  color: var(--ink-500, #64748b);
  border-color: var(--ink-200, #e2e8f0);
}

.revise-card__block {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--ink-50, #f8fafc);
}

.revise-card__block.is-after {
  background: var(--brand-50, #eaf2ff);
}

.revise-card__label {
  display: block;
  margin-bottom: 4px;
  font-size: 11px;
  font-weight: 700;
  color: var(--ink-500, #64748b);
}

.revise-card__text {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--ink-800, #1e293b);
  white-space: pre-wrap;
  word-break: break-word;
}

.revise-panel__proposal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.revise-panel__action {
  min-width: 84px;
  padding: 7px 12px;
  border-radius: 8px;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  border: 1px solid transparent;
}

.revise-panel__action.is-ghost {
  background: var(--white, #fff);
  border-color: var(--ink-200, #e2e8f0);
  color: var(--ink-600, #475569);
}

.revise-panel__action.is-ghost:hover:not(:disabled) {
  border-color: var(--ink-300, #cbd5e1);
  color: var(--ink-800, #1e293b);
}

.revise-panel__action.is-primary {
  background: var(--brand-500, #2c7ef8);
  color: #fff;
}

.revise-panel__action.is-primary:hover:not(:disabled) {
  background: var(--brand-600, #1e63d9);
}

.revise-panel__action:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.revise-panel__hints {
  margin-top: 4px;
  padding: 2px 2px 4px;
}

.revise-panel__hints-lead {
  margin: 0 0 10px;
  font-size: 12px;
  line-height: 1.55;
  color: var(--ink-500, #64748b);
}

.revise-panel__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.revise-panel__chip {
  max-width: 100%;
  padding: 6px 10px;
  border-radius: 999px;
  border: 1px solid var(--ink-200, #e2e8f0);
  background: var(--white, #fff);
  color: var(--ink-700, #334155);
  font-size: 12px;
  line-height: 1.35;
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    background 0.15s ease,
    color 0.15s ease;
}

.revise-panel__chip:hover:not(:disabled) {
  border-color: var(--brand-300, #7ba9fb);
  background: var(--brand-50, #eaf2ff);
  color: var(--brand-700, #174db0);
}

.revise-panel__chip:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.revise-panel__composer {
  position: relative;
  flex: 0 0 auto;
  padding: 12px 14px 14px;
  border-top: 1px solid var(--ink-100, #f1f5f9);
  background: var(--white, #fff);
}

.revise-panel__textarea :deep(.el-textarea__inner) {
  padding: 10px 48px 10px 12px;
  min-height: 76px !important;
  font-size: 13px;
  line-height: 1.5;
  color: var(--ink-900, #0f172a);
  border: 1px solid var(--ink-200, #e2e8f0) !important;
  border-radius: 10px;
  box-shadow: none !important;
  outline: none !important;
  background: var(--ink-50, #f8fafc);
  resize: none;
  transition:
    border-color 0.15s ease,
    box-shadow 0.15s ease,
    background 0.15s ease;
}

.revise-panel__textarea :deep(.el-textarea__inner:hover) {
  border-color: var(--ink-300, #cbd5e1) !important;
}

.revise-panel__textarea :deep(.el-textarea__inner:focus),
.revise-panel__textarea.is-focus :deep(.el-textarea__inner),
.revise-panel__textarea :deep(.el-textarea.is-focus .el-textarea__inner) {
  border-color: var(--brand-400, #60a5fa) !important;
  background: var(--white, #fff) !important;
  box-shadow: 0 0 0 2px var(--brand-a12, rgba(37, 99, 235, 0.12)) !important;
  outline: none !important;
}

.revise-panel__textarea :deep(.el-textarea__inner::placeholder) {
  color: var(--ink-400, #94a3b8);
  opacity: 1;
}

.revise-panel__send {
  position: absolute;
  right: 22px;
  bottom: 22px;
  width: 34px;
  height: 34px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 10px;
  color: #fff;
  cursor: pointer;
  transition:
    background 0.18s ease,
    opacity 0.18s ease,
    box-shadow 0.18s ease,
    transform 0.18s ease;
}

.revise-panel__send.is-idle {
  background: var(--ink-300, #cbd5e1);
  color: #f8fafc;
  box-shadow: none;
  opacity: 0.9;
}

.revise-panel__send.is-awake {
  background: var(--brand-500, #2c7ef8);
  color: #fff;
  box-shadow: 0 2px 8px rgba(44, 126, 248, 0.28);
}

.revise-panel__send.is-awake:hover {
  background: var(--brand-600, #1e63d9);
  box-shadow: 0 3px 10px rgba(44, 126, 248, 0.36);
  transform: translateY(-1px);
}

.revise-panel__send:disabled {
  background: var(--ink-400, #94a3b8);
  opacity: 0.55;
  cursor: wait;
  box-shadow: none;
  transform: none;
}

.revise-panel__send-spin {
  width: 14px;
  height: 14px;
  border: 2px solid rgba(255, 255, 255, 0.35);
  border-top-color: #fff;
  border-radius: 50%;
  animation: revise-spin 0.7s linear infinite;
}

@keyframes revise-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
