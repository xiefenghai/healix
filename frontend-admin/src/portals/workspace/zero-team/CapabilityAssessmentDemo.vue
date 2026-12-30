<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { assessmentDemo } from './capability-catalog'
import { useCapabilityDemoPlay } from './useCapabilityDemoPlay'
import CapabilityWorkProcess from './CapabilityWorkProcess.vue'
import CapabilityDemoResult from './CapabilityDemoResult.vue'
import DemoColTitle from './DemoColTitle.vue'
import DemoFileIco from './DemoFileIco.vue'
import DemoOkMark from './DemoOkMark.vue'

const props = defineProps<{ play: boolean; playKey: number; steps: string[]; collab: string }>()
const { visibleStage } = useCapabilityDemoPlay(() => props.play, () => props.playKey, 7, [280, 780, 1100, 2400, 2100, 480, 860])

const showParse = computed(() => visibleStage.value === 2)
const showRecognized = computed(() => visibleStage.value === 3)
const showQuiz = computed(() => visibleStage.value === 4 || visibleStage.value === 5)
const showGenerating = computed(() => visibleStage.value === 5)
const showSummary = computed(() => visibleStage.value >= 6)
const showResult = computed(() => visibleStage.value >= 7)
const quiz = assessmentDemo.quiz
const quizCount = quiz.questions.length

const confirmPressed = ref(false)
const quizFill = ref(0)
const bpTyped = ref('')
const quizConfirmPressed = ref(false)
const bpQuestion = quiz.questions.find((item) => item.type === 'number')
let confirmTimer: number | null = null
const quizTimers: number[] = []

const quizCompleteness = computed(() => {
  if (!props.play) return quiz.completeness
  if (quizFill.value >= quizCount) return quiz.completeness
  return 28 + quizFill.value * 4
})

const quizSaveText = computed(() => {
  if (showGenerating.value) return '正在生成评估摘要'
  if (!props.play || quizFill.value >= quizCount) return quiz.saveText
  return '正在逐项录入'
})

function clearConfirmTimer() {
  if (confirmTimer != null) {
    window.clearTimeout(confirmTimer)
    confirmTimer = null
  }
}

function clearQuizTimers() {
  while (quizTimers.length) {
    const id = quizTimers.pop()
    if (id != null) window.clearTimeout(id)
  }
}

function bpDisplay(idx: number) {
  if (quizFill.value <= idx) return ''
  if (!props.play) return bpQuestion?.value ?? ''
  return bpTyped.value
}

function typeBloodPressure() {
  const digits = (bpQuestion?.value ?? '').split('')
  bpTyped.value = ''
  digits.forEach((_, index) => {
    quizTimers.push(window.setTimeout(() => {
      bpTyped.value = digits.slice(0, index + 1).join('')
    }, 80 * (index + 1)))
  })
}

watch(
  [showRecognized, () => props.play, () => props.playKey],
  ([on]) => {
    clearConfirmTimer()
    confirmPressed.value = false
    if (!on || !props.play) return
    confirmTimer = window.setTimeout(() => {
      confirmPressed.value = true
    }, 1500)
  },
)

watch(
  [showQuiz, () => props.play, () => props.playKey],
  ([on]) => {
    clearQuizTimers()
    quizConfirmPressed.value = false
    bpTyped.value = ''
    if (!on) {
      quizFill.value = 0
      return
    }
    if (!props.play) {
      quizFill.value = quizCount
      bpTyped.value = bpQuestion?.value ?? ''
      return
    }
    if (showGenerating.value) {
      quizFill.value = quizCount
      quizConfirmPressed.value = true
      bpTyped.value = bpQuestion?.value ?? ''
      return
    }
    quizFill.value = 0
    quizTimers.push(window.setTimeout(() => { quizFill.value = 1 }, 280))
    quizTimers.push(window.setTimeout(() => {
      quizFill.value = 2
      typeBloodPressure()
    }, 620))
    quizTimers.push(window.setTimeout(() => { quizFill.value = 3 }, 960))
    quizTimers.push(window.setTimeout(() => { quizFill.value = 4 }, 1300))
    quizTimers.push(window.setTimeout(() => { quizConfirmPressed.value = true }, 1680))
  },
)

onUnmounted(() => {
  clearConfirmTimer()
  clearQuizTimers()
})

/** 解析、识别确认和问卷页都落在「问卷录入」这一步。 */
const processStage = computed(() => {
  const stage = visibleStage.value
  if (stage <= 1) return stage
  if (stage <= 4) return 2
  if (stage <= 6) return 3
  return 4
})
</script>

<template>
  <div
    class="zt-work-demo zt-work-demo--assess"
    :class="{ 'is-playing': play, 'is-summary-view': showSummary }"
    :data-stage="visibleStage"
  >
    <CapabilityWorkProcess :steps="steps" :visible-stage="processStage" :playing="play" />

    <div class="zt-demo-board" :class="{ 'is-quiz-stage': showQuiz, 'is-summary-stage': showSummary, 'is-full': showQuiz || showSummary }">
      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="in" text="资料输入" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 1 }">等待汇总示例资料。</p>
          <div class="zt-demo-input zt-demo-layer" :class="{ 'is-off': visibleStage < 1 }" :aria-hidden="visibleStage < 1" :inert="visibleStage < 1">
            <div class="zt-demo-file">
              <DemoFileIco />
              <div>
                <b>{{ assessmentDemo.patient }} · {{ assessmentDemo.age }}</b>
                <span>示例数据</span>
              </div>
            </div>
            <p class="zt-demo-note">资料来源：{{ assessmentDemo.sources }}。面谈提到高血压病史、运动较少，并希望改善体重和血压管理。</p>
          </div>
        </div>
      </section>

      <div class="zt-demo-bridge" aria-hidden="true"><span>›</span></div>

      <section class="zt-demo-col" :class="{ 'is-quiz-col': showQuiz || showSummary }">
        <div v-if="!showQuiz && !showSummary" class="zt-demo-col-head">
          <DemoColTitle kind="quiz" text="首诊问卷" />
          <span v-if="showParse" class="zt-demo-quiz-state">解析中</span>
          <span v-else-if="showRecognized" class="zt-demo-quiz-state">待确认</span>
          <span v-else class="zt-demo-quiz-state" :class="{ 'is-off': visibleStage < 4 }">录入中</span>
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 2 }">等待开始录入问卷。</p>
          <p class="zt-demo-wait zt-demo-layer is-working" :class="{ 'is-off': !showParse }">健管智能体正在解析题目</p>
          <div
            class="zt-demo-layer zt-demo-recog"
            :class="{ 'is-off': !showRecognized, 'is-revealed': showRecognized }"
            :aria-hidden="!showRecognized"
            :inert="!showRecognized"
          >
            <p class="zt-demo-recog-lead">已从资料中识别出以下内容。</p>
            <ul class="zt-demo-recog-list">
              <li v-for="item in assessmentDemo.recognized" :key="item.label" :class="{ 'is-pending': item.pending }">
                <span>{{ item.label }}</span>
                <b>{{ item.value }}</b>
              </li>
            </ul>
            <button
              type="button"
              class="zt-demo-recog-confirm"
              :class="{ 'is-click': confirmPressed }"
              tabindex="-1"
              aria-hidden="true"
            >{{ confirmPressed ? '已确认' : '确认' }}</button>
          </div>
          <div
            class="zt-demo-layer zt-demo-quiz"
            :class="{ 'is-off': !showQuiz, 'is-revealed': showQuiz }"
            :aria-hidden="!showQuiz"
            :inert="!showQuiz"
          >
            <div class="zt-intake" aria-label="首诊问卷示例，不会写入真实档案">
              <header class="zt-intake-top">
                <div class="zt-intake-meter">
                  <span
                    class="zt-intake-ring"
                    :style="{ background: `conic-gradient(#2563eb ${quizCompleteness * 3.6}deg, #e2e8f0 0deg)` }"
                  >
                    <span>{{ quizCompleteness }}%</span>
                  </span>
                  <div class="zt-intake-meter-copy">
                    <strong>评估完整度</strong>
                    <i aria-hidden="true"><b :style="{ width: quizCompleteness + '%' }" /></i>
                  </div>
                </div>
                <div class="zt-intake-mode" aria-hidden="true">
                  <span class="is-on">快速问卷（推荐）</span>
                  <span>完整问卷</span>
                </div>
                <span class="zt-intake-save">{{ quizSaveText }}</span>
              </header>
              <div class="zt-intake-body">
                <aside class="zt-intake-nav">
                  <div class="zt-intake-nav-head">模块</div>
                  <div
                    v-for="mod in quiz.modules"
                    :key="mod.title"
                    class="zt-intake-mod"
                    :class="{ on: mod.on }"
                  >
                    <span>{{ mod.title }}</span>
                    <i class="zt-intake-mark" :class="'is-' + mod.tone" aria-hidden="true" />
                  </div>
                </aside>
                <div class="zt-intake-form">
                  <div class="zt-intake-form-head">
                    <strong>{{ quiz.moduleTitle }}</strong>
                    <span>{{ quiz.progress }}</span>
                  </div>
                  <p class="zt-intake-script">
                    <svg viewBox="0 0 20 20" width="14" height="14" fill="none" aria-hidden="true">
                      <path
                        d="M6.5 4.5h7A1.5 1.5 0 0 1 15 6v6.5A1.5 1.5 0 0 1 13.5 14H10l-3.2 2.4V14H6.5A1.5 1.5 0 0 1 5 12.5V6A1.5 1.5 0 0 1 6.5 4.5Z"
                        stroke="currentColor"
                        stroke-width="1.4"
                        stroke-linejoin="round"
                      />
                    </svg>
                    <span>{{ quiz.script }}</span>
                  </p>
                  <section
                    v-for="(item, idx) in quiz.questions"
                    :key="item.label"
                    class="zt-intake-q"
                    :class="{
                      'is-pending': item.pending && quizFill > idx,
                      'is-filling': play && quizFill === idx,
                      'is-filled': quizFill > idx,
                    }"
                  >
                    <div class="zt-intake-q-label">
                      <i v-if="item.required" aria-hidden="true">*</i>
                      <span>{{ item.label }}</span>
                      <em v-if="item.pending && quizFill > idx">待补充</em>
                    </div>
                    <div v-if="item.type === 'enum'" class="zt-intake-opts">
                      <span
                        v-for="opt in item.options"
                        :key="opt"
                        :class="{ on: quizFill > idx && item.selected === opt }"
                      >{{ opt }}</span>
                    </div>
                    <div v-else class="zt-intake-num">
                      <span class="zt-intake-num-box">{{ bpDisplay(idx) }}</span>
                      <span class="zt-intake-unit">{{ item.unit }}</span>
                    </div>
                  </section>
                  <div class="zt-intake-foot">
                    <button
                      type="button"
                      class="zt-intake-confirm"
                      :class="{ 'is-click': quizConfirmPressed, 'is-ready': quizFill >= quizCount }"
                      tabindex="-1"
                      aria-hidden="true"
                    >{{ quizConfirmPressed ? '已确认' : '确认' }}</button>
                  </div>
                </div>
              </div>
            </div>
          </div>
          <div
            class="zt-demo-layer zt-demo-summary"
            :class="{ 'is-off': !showSummary, 'is-revealed': showSummary }"
            :aria-hidden="!showSummary"
            :inert="!showSummary"
          >
            <div class="zt-ai-summary" aria-label="首诊 AI 总结示例，不会写入真实档案">
              <header class="zt-ai-summary-head">
                <strong>AI 总结</strong>
                <span>{{ assessmentDemo.aiSummary.source }}</span>
                <DemoOkMark label="已生成" />
              </header>
              <div class="zt-ai-summary-body">
                <section class="zt-ai-sec is-overview">
                  <h3>概况</h3>
                  <p>{{ assessmentDemo.aiSummary.overview }}</p>
                </section>
                <section class="zt-ai-sec is-points">
                  <h3>要点</h3>
                  <ol>
                    <li v-for="item in assessmentDemo.aiSummary.keyPoints" :key="item">{{ item }}</li>
                  </ol>
                </section>
                <section class="zt-ai-sec is-risks">
                  <h3>风险与禁忌</h3>
                  <ul>
                    <li v-for="item in assessmentDemo.aiSummary.risks" :key="item">{{ item }}</li>
                  </ul>
                </section>
                <section class="zt-ai-sec is-next">
                  <h3>建议下一步</h3>
                  <ol>
                    <li v-for="item in assessmentDemo.aiSummary.nextActions" :key="item">{{ item }}</li>
                  </ol>
                </section>
              </div>
            </div>
          </div>
        </div>
      </section>
    </div>

    <div class="zt-demo-result-slot">
      <CapabilityDemoResult
        :show="showResult"
        title="评估摘要已生成，等待健管师审核"
        summary="问卷已提交，已整理血压、体重和运动三类关注点。"
        :details="assessmentDemo.summary + ' 建议核实：近期血压记录、过敏史。' + collab"
        :play-key="playKey"
      />
    </div>
  </div>
</template>
