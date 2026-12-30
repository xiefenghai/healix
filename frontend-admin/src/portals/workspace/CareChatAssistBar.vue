<script lang="ts">
/** AI 未启用时，本次打开页面期间不再请求 */
let aiUnavailable = false
</script>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { api } from '../../shared/http'

interface Suggestion {
  label: string
  text: string
}

interface AiResult {
  enabled: boolean
  riskAlert?: string | null
  suggestions?: Suggestion[] | null
  lastMessageId?: string | null
  cached?: boolean
}

const props = defineProps<{
  peopleId: string
  lastMessage?: { id: string; senderType: string; recalled?: boolean } | null
  phrases: Array<{ label: string; text: string }>
  draft?: string
}>()
const emit = defineEmits<{ fill: [text: string]; resize: [] }>()

const unavailable = ref(aiUnavailable)
const loading = ref(false)
const suggestions = ref<Suggestion[]>([])
const riskAlert = ref('')
const riskClosed = ref(false)
const failed = ref(false)
const collapsed = ref(false)
/** 最近填入输入框的建议，用于高亮对应胶囊 */
const picked = ref('')
const menuOpen = ref(false)
const menuRef = ref<HTMLElement | null>(null)
const menuBtnRef = ref<HTMLButtonElement | null>(null)
let basedOn = ''
let generatedFor = ''
let seq = 0
let failTimer: ReturnType<typeof setTimeout> | undefined

const showAi = computed(() => !unavailable.value && !!props.lastMessage)
const showRisk = computed(() => !!riskAlert.value && !riskClosed.value)

function reset() {
  seq++
  basedOn = ''
  generatedFor = ''
  loading.value = false
  suggestions.value = []
  picked.value = ''
  riskAlert.value = ''
  riskClosed.value = false
  failed.value = false
  collapsed.value = false
}

/** 只由健管师点击触发；首次生成可命中后端缓存，换一批时强制重新生成 */
async function generate(forceRefresh = false) {
  if (loading.value || !props.lastMessage) return
  const mine = ++seq
  const requestedFor = props.lastMessage.id
  basedOn = requestedFor
  loading.value = true
  failed.value = false
  let ok = false
  try {
    const res = await api<{ data: AiResult }>(
      `/api/b/v1/patients/${props.peopleId}/care-chat/ai-suggestions`,
      { method: 'POST', body: JSON.stringify({ forceRefresh }) },
    )
    const data = res.data
    if (data && !data.enabled) {
      aiUnavailable = true
      unavailable.value = true
    }
    if (mine !== seq) return
    if (data?.enabled) {
      const list = (data.suggestions || []).filter((s) => s?.text)
      const risk = data.riskAlert?.trim() || ''
      ok = list.length > 0
      if (ok) {
        suggestions.value = list
        collapsed.value = false
        if (!list.some((s) => s.text === picked.value)) picked.value = ''
      }
      if (data.lastMessageId) basedOn = data.lastMessageId
      generatedFor = requestedFor
      if (ok || risk) {
        if (risk !== riskAlert.value || forceRefresh) riskClosed.value = false
        riskAlert.value = risk
      }
    }
  } catch {
    /* 静默降级，不影响正常发消息 */
  }
  if (mine !== seq) return
  loading.value = false
  if (!ok && !unavailable.value) {
    failed.value = true
    clearTimeout(failTimer)
    failTimer = setTimeout(() => (failed.value = false), 4000)
  }
}

// 机构侧已回复后，之前的建议作废，回到手动生成
watch(
  () => props.lastMessage?.id,
  (id) => {
    if (id && basedOn && id !== basedOn && props.lastMessage?.senderType === 'STAFF') reset()
  },
)

// 切换患者时清空上一位的建议与风险提示，并丢弃未返回的请求
watch(
  () => props.peopleId,
  () => {
    reset()
    menuOpen.value = false
  },
)

watch(showRisk, () => emit('resize'))

// 输入框清空（含发送后）即取消高亮；在原文上继续修改时保留
watch(
  () => props.draft,
  (d) => {
    if (!d?.trim()) picked.value = ''
  },
)

const expanded = computed(() => showAi.value && !loading.value && !collapsed.value && suggestions.value.length > 0)
const triggerText = computed(() => (failed.value ? '生成失败，点击重试' : 'AI 建议回复'))

/** 收起后消息没有变化时直接展开原结果，否则重新请求 */
function openAi() {
  if (collapsed.value && suggestions.value.length && generatedFor === props.lastMessage?.id) {
    collapsed.value = false
    return
  }
  void generate(false)
}

function collapseAi() {
  collapsed.value = true
  failed.value = false
}

function pickSuggestion(text: string) {
  picked.value = text
  emit('fill', text)
}

const menuAlignLeft = ref(false)

/** 菜单默认向左展开，左侧空间不够时改为向右 */
function toggleMenu() {
  if (!menuOpen.value && barRef.value && menuRef.value) {
    menuAlignLeft.value = menuRef.value.getBoundingClientRect().right - barRef.value.getBoundingClientRect().left < 268
  }
  menuOpen.value = !menuOpen.value
}

function closeMenu(restoreFocus = false) {
  menuOpen.value = false
  if (restoreFocus) menuBtnRef.value?.focus()
}

function pickPhrase(text: string) {
  closeMenu()
  picked.value = ''
  emit('fill', text)
}

function onDocPointer(e: PointerEvent) {
  if (menuOpen.value && !menuRef.value?.contains(e.target as Node)) closeMenu()
}

function onMenuFocusOut(e: FocusEvent) {
  const next = e.relatedTarget as Node | null
  if (next && !menuRef.value?.contains(next)) closeMenu()
}

/* ---------- 单行排布：放不下的话术收进「更多」 ---------- */
const barRef = ref<HTMLElement | null>(null)
const measureRef = ref<HTMLElement | null>(null)
const density = ref('')
const chipsOverflow = ref(false)
const visibleCount = ref(props.phrases.length)
const visiblePhrases = computed(() => props.phrases.slice(0, visibleCount.value))
const morePhrases = computed(() => props.phrases.slice(visibleCount.value))
let observer: ResizeObserver | null = null

function widthOf(el: Element | null | undefined) {
  return el ? el.getBoundingClientRect().width : 0
}

function layout() {
  const bar = barRef.value
  const measure = measureRef.value
  if (!bar || !measure) return
  const avail = bar.clientWidth - 32
  if (avail <= 0) return
  const total = props.phrases.length

  const fit = (level: string) => {
    measure.classList.toggle('compact', !!level)
    measure.classList.toggle('dense', level === 'dense')
    const left = showAi.value ? widthOf(measure.querySelector('.assist-main')) + widthOf(measure.querySelector('.divider-slot')) : 0
    const gap = parseFloat(getComputedStyle(measure.querySelector('.phrases')!).columnGap) || 0
    const widths = Array.from(measure.querySelectorAll('.phrase-chip'), widthOf)
    const sum = (n: number) => widths.slice(0, n).reduce((a, b) => a + b, 0) + gap * Math.max(0, n - 1)
    const room = avail - left
    if (sum(total) <= room) return total
    const more = widthOf(measure.querySelector('.more-toggle'))
    overflow = room < more
    let n = total - 1
    while (n > 0 && sum(n) + gap + more > room) n--
    return n
  }

  // 先尝试常规尺寸，再收紧间距，仍放不下才折叠
  let level = ''
  let overflow = false
  let n = fit(level)
  if (n < total) {
    level = 'compact'
    n = fit(level)
  }
  // 未展开时再收紧一档，尽量让话术全部平铺
  if (n < total && !expanded.value) {
    level = 'dense'
    n = fit(level)
  }
  density.value = level
  chipsOverflow.value = overflow
  visibleCount.value = n
  if (n >= total) menuOpen.value = false
}

watch([showAi, loading, expanded, suggestions, triggerText, () => props.phrases], () => void nextTick(layout))

/** AI 胶囊本身超出时，竖向滚轮也能横向浏览 */
function onChipsWheel(e: WheelEvent) {
  const el = e.currentTarget as HTMLElement
  if (el.scrollWidth > el.clientWidth && Math.abs(e.deltaY) > Math.abs(e.deltaX)) {
    el.scrollLeft += e.deltaY
    e.preventDefault()
  }
}

onMounted(() => {
  document.addEventListener('pointerdown', onDocPointer)
  layout()
  observer = new ResizeObserver(layout)
  if (barRef.value) observer.observe(barRef.value)
  void document.fonts?.ready.then(layout)
})

onBeforeUnmount(() => {
  seq++
  clearTimeout(failTimer)
  observer?.disconnect()
  document.removeEventListener('pointerdown', onDocPointer)
})
</script>

<template>
  <div v-if="showRisk" class="ai-risk" role="alert">
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M10.3 4.2 2.6 17.5A2 2 0 0 0 4.3 20.5h15.4a2 2 0 0 0 1.7-3L13.7 4.2a2 2 0 0 0-3.4 0z" />
      <path d="M12 9.5v4M12 17h.01" />
    </svg>
    <p><b>AI 风险提示：</b>{{ riskAlert }}</p>
    <button type="button" aria-label="关闭风险提示" title="关闭" @click="riskClosed = true">×</button>
  </div>

  <div ref="barRef" class="assist-bar" :class="{ compact: !!density, dense: density === 'dense' }">
    <template v-if="showAi">
      <div class="assist-main" aria-live="polite">
        <span v-if="loading" class="ai-loading">
          <svg class="spark" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 3.5v3M17 5h3M18.5 17v3M17 18.5h3" /></svg>
          <span class="ai-shimmer">AI 生成中…</span>
        </span>

        <template v-else-if="expanded">
          <span class="ai-mark"><svg class="spark" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 3.5v3M17 5h3M18.5 17v3M17 18.5h3" /></svg>AI 建议</span>
          <div class="ai-chips" :class="{ overflow: chipsOverflow }" role="group" aria-label="AI 建议回复" @wheel="onChipsWheel">
            <el-tooltip
              v-for="s in suggestions"
              :key="s.text"
              placement="top"
              effect="light"
              :show-after="150"
              :hide-after="0"
              :offset="10"
              :enterable="false"
              popper-class="care-chat-ai-tip"
            >
              <template #content>
                <div class="ai-tip">{{ s.text }}</div>
                <div class="ai-tip-foot">{{ picked === s.text ? '已填入输入框' : '点击填入输入框' }}</div>
              </template>
              <button
                type="button"
                class="ai-chip"
                :class="{ picked: picked === s.text }"
                :aria-label="`${s.label}：${s.text}`"
                :aria-pressed="picked === s.text"
                @click="pickSuggestion(s.text)"
              >{{ s.label || '建议回复' }}</button>
            </el-tooltip>
          </div>
          <span class="ai-tools">
            <button
              type="button"
              class="ai-tool"
              :class="{ failed }"
              :aria-label="failed ? '生成失败，重新换一批' : '换一批'"
              :title="failed ? '暂时没生成出来，点击重试' : '换一批'"
              @click="generate(true)"
            ><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M20 11a8 8 0 0 0-14.3-4.3L4 9M4 4v5h5M4 13a8 8 0 0 0 14.3 4.3L20 15M20 20v-5h-5" /></svg></button>
            <button type="button" class="ai-tool" aria-label="收起 AI 建议" title="收起" @click="collapseAi"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6 6 18" /></svg></button>
          </span>
        </template>

        <button v-else type="button" class="ai-generate" @click="openAi">
          <svg class="spark" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 3.5v3M17 5h3M18.5 17v3M17 18.5h3" /></svg>
          {{ triggerText }}
        </button>
      </div>
      <i class="divider-slot" aria-hidden="true" />
    </template>

    <div class="phrases" role="group" aria-label="常用话术">
      <el-tooltip
          v-for="s in visiblePhrases"
          :key="s.label"
          placement="top"
          effect="light"
          :show-after="150"
          :hide-after="0"
          :offset="10"
          :enterable="false"
          popper-class="care-chat-ai-tip"
        >
          <template #content>
            <div class="ai-tip">{{ s.text }}</div>
            <div class="ai-tip-foot">点击填入输入框</div>
          </template>
          <button
            type="button"
            class="phrase-chip"
            :aria-label="`${s.label}：${s.text}`"
            @click="pickPhrase(s.text)"
          >{{ s.label }}</button>
        </el-tooltip>
      <div
        v-if="morePhrases.length"
        ref="menuRef"
        class="more-menu"
        @keydown.esc.stop="closeMenu(true)"
        @focusout="onMenuFocusOut"
      >
        <button
          ref="menuBtnRef"
          type="button"
          class="more-toggle"
          :class="{ open: menuOpen }"
          aria-haspopup="true"
          aria-label="更多常用话术"
          :aria-expanded="menuOpen"
          @click="toggleMenu"
        >更多<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M6 9h12l-6 7z" /></svg></button>
        <div v-if="menuOpen" class="more-pop" :class="{ 'align-left': menuAlignLeft }" role="group" aria-label="更多常用话术">
          <button v-for="p in morePhrases" :key="p.label" type="button" @click="pickPhrase(p.text)">
            <b>{{ p.label }}</b>
            <span>{{ p.text }}</span>
          </button>
        </div>
      </div>
    </div>

    <!-- 仅用于测量各元素的自然宽度 -->
    <div class="measure" aria-hidden="true">
      <div ref="measureRef" class="measure-row">
        <div class="assist-main">
          <span v-if="loading" class="ai-loading"><svg class="spark" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 3.5v3M17 5h3M18.5 17v3M17 18.5h3" /></svg><span class="ai-shimmer">AI 生成中…</span></span>
          <template v-else-if="expanded">
            <span class="ai-mark"><svg class="spark" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 3.5v3M17 5h3M18.5 17v3M17 18.5h3" /></svg>AI 建议</span>
            <div class="ai-chips"><span v-for="s in suggestions" :key="s.text" class="ai-chip">{{ s.label || '建议回复' }}</span></div>
            <span class="ai-tools"><span class="ai-tool" /><span class="ai-tool" /></span>
          </template>
          <span v-else class="ai-generate"><svg class="spark" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 3.5v3M17 5h3M18.5 17v3M17 18.5h3" /></svg> {{ triggerText }}</span>
        </div>
        <i class="divider-slot" />
        <div class="phrases">
          <span v-for="p in phrases" :key="p.label" class="phrase-chip">{{ p.label }}</span>
          <span class="more-toggle">更多<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M6 9h12l-6 7z" /></svg></span>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.ai-risk {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 0 16px 10px;
  padding: 10px 14px;
  border: 1px solid #fde68a;
  border-radius: 12px;
  background: linear-gradient(90deg, #fffbeb 0%, #fef9e7 100%);
  box-shadow: 0 2px 8px rgba(217, 119, 6, 0.06);
  color: #92400e;
  font-size: 13px;
  line-height: 20px;
}

.ai-risk svg {
  width: 16px;
  height: 16px;
  flex: none;
  margin-top: 2px;
  color: #d97706;
}

.ai-risk p {
  flex: 1;
  min-width: 0;
  margin: 0;
  overflow-wrap: anywhere;
}

.ai-risk b {
  font-weight: 600;
}

.ai-risk button {
  flex: none;
  width: 20px;
  height: 20px;
  margin-right: -4px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font-size: 16px;
  line-height: 20px;
  cursor: pointer;
}

.ai-risk button:hover {
  background: #fef3c7;
}

.assist-bar {
  --gap: 8px;
  --sep: 12px;
  position: relative;
  display: flex;
  align-items: center;
  box-sizing: border-box;
  min-width: 0;
  height: 32px;
  padding: 0 16px;
  white-space: nowrap;
}

.compact {
  --gap: 6px;
  --sep: 8px;
}

.assist-bar button {
  font-family: inherit;
  cursor: pointer;
}

.assist-bar button:focus-visible,
.ai-risk button:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 1px;
}

.assist-main {
  display: flex;
  flex: 0 1 auto;
  align-items: center;
  gap: var(--gap);
  min-width: 0;
}

.spark {
  width: 15px;
  height: 15px;
  flex: none;
}

.ai-mark {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 4px;
  color: #2563eb;
  font-size: 12.5px;
  font-weight: 600;
}

.ai-loading {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  padding: 0 6px 0 2px;
  color: #2563eb;
  font-size: 13px;
}

.ai-loading .spark {
  animation: ai-breathe 1.4s ease-in-out infinite;
}

.ai-shimmer {
  overflow: hidden;
  text-overflow: ellipsis;
  background: linear-gradient(90deg, #64748b 35%, #93b4f5 50%, #64748b 65%);
  background-size: 250% 100%;
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  animation: ai-shimmer 2.2s linear infinite;
}

@keyframes ai-breathe {
  50% { opacity: 0.4; transform: scale(0.88); }
}

@keyframes ai-shimmer {
  from { background-position: 100% 0; }
  to { background-position: -150% 0; }
}

/* 极端窄屏下 AI 胶囊可横向滚动；内边距给焦点描边留位置 */
.ai-chips {
  display: flex;
  flex: 0 1 auto;
  gap: var(--gap);
  min-width: 0;
  margin: -3px;
  padding: 3px;
  overflow-x: auto;
  scrollbar-width: none;
}

.ai-chips::-webkit-scrollbar {
  display: none;
}

.ai-chips.overflow {
  mask-image: linear-gradient(90deg, #000 calc(100% - 16px), transparent);
}

.ai-chips.overflow::after {
  content: '';
  flex: none;
  width: 8px;
}

.ai-chip,
.ai-generate,
.phrase-chip,
.more-toggle {
  display: inline-flex;
  flex: none;
  align-items: center;
  box-sizing: border-box;
  border: 1px solid transparent;
  border-radius: 999px;
  font-family: inherit;
  white-space: nowrap;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}

.ai-chip,
.ai-generate {
  gap: 5px;
  padding: 6px 14px;
  border-color: #bfdbfe;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 13px;
  font-weight: 500;
  line-height: 18px;
}

.compact .ai-chip,
.compact .ai-generate {
  padding: 5px 10px;
}

.ai-chip:hover,
.ai-chip.picked,
.ai-generate:hover {
  border-color: #3b82f6;
  background: #dbeafe;
}

.ai-tools {
  display: inline-flex;
  flex: none;
  gap: 0;
  margin-left: -4px;
}

.ai-tool {
  display: grid;
  flex: none;
  place-items: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: #64748b;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.compact .ai-tool {
  width: 24px;
  height: 24px;
}

.ai-tool svg {
  width: 14px;
  height: 14px;
}

.ai-tool:hover {
  background: #e8f0fd;
  color: #2563eb;
}

.ai-tool.failed {
  color: #e11d48;
}

.divider-slot {
  display: flex;
  flex: none;
  padding: 0 var(--sep);
}

.divider-slot::before {
  content: '';
  width: 1px;
  height: 14px;
  background: #d8dfe9;
}

.phrases {
  display: flex;
  flex: none;
  align-items: center;
  gap: 6px;
}

.compact .phrases {
  gap: 4px;
}

/* 底色与画布相同，靠一圈浅描边勾出轮廓 */
.phrase-chip,
.more-toggle {
  gap: 1px;
  padding: 4px 11px;
  border-color: #e2e8f0;
  background: #f8fafc;
  color: #64748b;
  font-size: 12.5px;
  line-height: 18px;
}

.compact .phrase-chip,
.compact .more-toggle {
  padding: 4px 8px;
  font-size: 12px;
}

.more-toggle,
.compact .more-toggle {
  padding-right: 6px;
}

.dense {
  --gap: 4px;
  --sep: 5px;
}

.dense .ai-generate {
  gap: 3px;
  padding: 5px 8px;
  font-size: 12px;
}

.dense .phrases {
  gap: 3px;
}

.dense .phrase-chip {
  padding: 4px 6px;
}

.more-toggle svg {
  width: 13px;
  height: 13px;
  transition: transform 0.15s ease;
}

.phrase-chip:hover,
.more-toggle:hover,
.more-toggle.open {
  border-color: #cbd5e1;
  background: #fff;
  color: #334155;
}

.more-toggle.open svg {
  transform: rotate(180deg);
}

.ai-tip {
  color: #334155;
  font-size: 13px;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.ai-tip-foot {
  margin-top: 8px;
  padding-top: 7px;
  border-top: 1px solid #eef2f7;
  color: #94a3b8;
  font-size: 12px;
  line-height: 16px;
}

.more-menu {
  position: relative;
  flex: none;
}

.more-pop {
  position: absolute;
  right: 0;
  bottom: calc(100% + 8px);
  z-index: 20;
  display: flex;
  flex-direction: column;
  gap: 2px;
  box-sizing: border-box;
  width: 260px;
  padding: 6px;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 10px 30px rgba(15, 23, 42, 0.12);
  white-space: normal;
}

.more-pop.align-left {
  right: auto;
  left: 0;
}

.more-pop button {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 7px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  text-align: left;
}

.more-pop button:hover {
  background: #f1f6ff;
}

.more-pop b {
  color: #1e293b;
  font-size: 13px;
  font-weight: 600;
}

.more-pop span {
  color: #64748b;
  font-size: 12.5px;
  line-height: 1.5;
}

.measure {
  position: absolute;
  top: 0;
  left: 0;
  width: 0;
  height: 0;
  overflow: hidden;
  visibility: hidden;
  pointer-events: none;
}

.measure-row {
  display: flex;
  align-items: center;
  width: max-content;
}

.measure-row .assist-main,
.measure-row .ai-chips {
  flex: none;
}

.measure-row .ai-loading .spark,
.measure-row .ai-shimmer {
  animation: none;
}

@media (prefers-reduced-motion: reduce) {
  .ai-loading .spark,
  .ai-shimmer {
    animation: none;
  }
}
</style>

<style>
/* 浮层挂在 body 下，需用全局样式 */
.care-chat-ai-tip.el-popper.is-light {
  box-sizing: border-box;
  max-width: 340px;
  padding: 12px 14px 10px;
  border: 1px solid #e3ebf7;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 10px 30px rgba(15, 23, 42, 0.12), 0 2px 6px rgba(15, 23, 42, 0.04);
}

.care-chat-ai-tip.el-popper.is-light > .el-popper__arrow::before {
  border-color: #e3ebf7;
  background: #fff;
}
</style>
