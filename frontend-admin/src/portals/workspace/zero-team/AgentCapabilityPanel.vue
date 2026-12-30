<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, provide, ref, watch } from 'vue'
import {
  serviceFlowStages,
  type ProfileDemoMode,
  type ZeroTeamCapability,
  type ZeroTeamCapabilityKey,
} from './capability-catalog'
import { capabilityDemoDoneKey } from './useCapabilityDemoPlay'
import CapabilityGlyph from './CapabilityGlyph.vue'
import CapabilityArchiveDemo from './CapabilityArchiveDemo.vue'
import CapabilityAssessmentDemo from './CapabilityAssessmentDemo.vue'
import CapabilityPlanDemo from './CapabilityPlanDemo.vue'
import CapabilityFollowupDemo from './CapabilityFollowupDemo.vue'
import CapabilityReportDemo from './CapabilityReportDemo.vue'
import CapabilityProfileDemo from './CapabilityProfileDemo.vue'
import './capability-demo.css'

const props = defineProps<{
  capability: ZeroTeamCapability
  play: boolean
  playKey: number
  flowIndex?: number
  profileMode?: ProfileDemoMode
}>()

const emit = defineEmits<{
  replay: []
  done: []
  interact: []
  'update:profileMode': [mode: ProfileDemoMode]
}>()

provide(capabilityDemoDoneKey, () => emit('done'))

const flowStage = computed(() =>
  props.flowIndex != null && props.flowIndex >= 0 ? serviceFlowStages[props.flowIndex] : null,
)

const profileBindings = computed(() =>
  props.capability.key === 'portrait'
    ? {
        profileMode: props.profileMode,
        'onUpdate:profileMode': (mode: ProfileDemoMode) => emit('update:profileMode', mode),
      }
    : {},
)

const demoMap = {
  archive: CapabilityArchiveDemo,
  'assess-parse': CapabilityAssessmentDemo,
  'plan-gen': CapabilityPlanDemo,
  followup: CapabilityFollowupDemo,
  'report-ocr': CapabilityReportDemo,
  portrait: CapabilityProfileDemo,
} as const

const demoComp = computed(() => demoMap[props.capability.key as ZeroTeamCapabilityKey])
const cardRef = ref<HTMLElement | null>(null)
const stageRef = ref<HTMLElement | null>(null)
const cardMinHeight = ref(0)
let stageObserver: MutationObserver | null = null
let cardObserver: ResizeObserver | null = null

function rememberCardHeight() {
  const card = cardRef.value
  if (!card) return
  const stage = stageRef.value
  // 切换动画的空档不要把瞬时高度记成下限
  if (!stage || stage.childElementCount === 0) return
  const height = Math.ceil(card.getBoundingClientRect().height)
  if (height > cardMinHeight.value + 1) cardMinHeight.value = height
}

function resetCardHeightFloor() {
  cardMinHeight.value = 0
  requestAnimationFrame(() => rememberCardHeight())
}

function resetStageScroll() {
  if (stageRef.value) stageRef.value.scrollTop = 0
}

function revealSettledResult() {
  requestAnimationFrame(() => {
    const stage = stageRef.value
    const result = stage?.querySelector('.zt-demo-done') as HTMLElement | null
    if (!stage || !result) return
    // 等结果淡入结束再判断，避免动画过程中的瞬时高度把演示区顶上去
    if (result.getAnimations().some((anim) => anim.playState === 'running')) {
      window.setTimeout(revealSettledResult, 240)
      return
    }
    if (result.classList.contains('is-off') || Number(getComputedStyle(result).opacity) < 0.99) return
    const stageBox = stage.getBoundingClientRect()
    const resultBox = result.getBoundingClientRect()
    if (resultBox.bottom > stageBox.bottom + 2) {
      stage.scrollTop += resultBox.bottom - stageBox.bottom + 4
      return
    }
    if (stage.scrollTop > 0 && stage.scrollHeight <= stage.clientHeight + 2) {
      stage.scrollTop = 0
    }
  })
}

watch(
  () => [props.capability.key, props.playKey, props.play] as const,
  async () => {
    await nextTick()
    resetStageScroll()
    rememberCardHeight()
  },
)

onMounted(() => {
  rememberCardHeight()
  window.addEventListener('resize', resetCardHeightFloor)
  if (cardRef.value) {
    cardObserver = new ResizeObserver(() => rememberCardHeight())
    cardObserver.observe(cardRef.value)
  }
  if (!stageRef.value) return
  stageObserver = new MutationObserver(() => {
    revealSettledResult()
    rememberCardHeight()
  })
  stageObserver.observe(stageRef.value, { childList: true, subtree: true, attributes: true, attributeFilter: ['class'] })
})

onUnmounted(() => {
  window.removeEventListener('resize', resetCardHeightFloor)
  cardObserver?.disconnect()
  cardObserver = null
  stageObserver?.disconnect()
  stageObserver = null
})
</script>

<template>
  <aside
    ref="cardRef"
    class="zt-work-card"
    aria-live="polite"
    :style="cardMinHeight ? { minHeight: `${cardMinHeight}px` } : undefined"
    @pointerdown="emit('interact')"
    @keydown="emit('interact')"
  >
    <header class="zt-work-head">
      <span class="zt-work-ico" aria-hidden="true">
        <CapabilityGlyph :name="capability.key" :size="38" />
      </span>
      <div>
        <div class="zt-work-title-row">
          <strong>{{ capability.title }}</strong>
          <span v-if="flowStage" class="zt-work-badge zt-work-flow-badge">
            阶段 {{ String((flowIndex ?? 0) + 1).padStart(2, '0') }} · {{ flowStage.title }}
          </span>
          <span v-else class="zt-work-badge">演示中</span>
        </div>
        <em>{{ capability.valueLine }}</em>
      </div>
      <button type="button" class="zt-work-replay" @click="emit('replay')">
        <span aria-hidden="true">↻</span>
        重新演示
      </button>
    </header>

    <div ref="stageRef" class="zt-work-stage">
      <Transition name="zt-work-switch" mode="out-in">
        <component
          :is="demoComp"
          :key="capability.key"
          :play="play"
          :play-key="playKey"
          :steps="capability.process"
          :collab="capability.collab"
          v-bind="profileBindings"
        />
      </Transition>
    </div>
  </aside>
</template>

<style scoped>
.zt-work-card {
  position: relative;
  flex: 1 0 auto;
  min-height: 0;
  height: auto;
  max-height: none;
  width: 100%;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 16px 16px 14px;
  border: 1px solid #e8eef8;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.96);
  box-shadow: 0 8px 28px rgba(15, 23, 42, 0.045);
  overflow: visible;
}

.zt-work-head {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  flex-shrink: 0;
}

.zt-work-ico {
  width: 46px;
  height: 46px;
  border-radius: 14px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  background: #e7f1ff;
  color: #1677ff;
}

.zt-work-ico :deep(svg) {
  width: 32px;
  height: 32px;
}

.zt-work-head div {
  min-width: 0;
  flex: 1;
}

.zt-work-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
  min-width: 0;
}

.zt-work-head strong {
  font-size: 16px;
  font-weight: 800;
  color: #0f172a;
  line-height: 1.3;
}

@media (min-width: 1680px) {
  .zt-work-card {
    gap: 10px;
    padding: 14px 18px 12px;
  }

  .zt-work-head strong {
    font-size: 18px;
  }

  .zt-work-ico {
    width: 52px;
    height: 52px;
    border-radius: 15px;
  }

  .zt-work-ico :deep(svg) {
    width: 38px;
    height: 38px;
  }
}

.zt-work-badge {
  flex-shrink: 0;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  background: #ecfdf3;
  color: #15803d;
  font-size: 11px;
  font-weight: 700;
  line-height: 20px;
}

.zt-work-flow-badge {
  padding: 0 8px;
  background: #e7f1ff;
  color: #1458c4;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.zt-work-head em {
  display: block;
  margin-top: 4px;
  font-style: normal;
  font-size: 12px;
  line-height: 1.5;
  color: #475569;
}

@media (min-width: 1441px) and (max-width: 1679px) {
  .zt-work-head em {
    font-size: 11px;
    line-height: 1.4;
  }
}

.zt-work-replay {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 32px;
  padding: 0 12px;
  border: 1px solid #bfdbfe;
  border-radius: 999px;
  background: #fff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.zt-work-replay:hover {
  background: #eef5ff;
}

.zt-work-replay:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.zt-work-stage {
  flex: 1 1 auto;
  min-height: 0;
  overflow: hidden;
  padding-right: 2px;
  display: flex;
  flex-direction: column;
}

.zt-work-stage :deep(.zt-work-demo) {
  flex: 1 0 auto;
  min-height: 100%;
}

.zt-work-stage :deep(.zt-demo-board) {
  flex: 1 0 auto;
}

.zt-work-stage :deep(.zt-demo-result-slot) {
  margin-top: auto;
  overflow: hidden;
}

.zt-work-stage :deep(.zt-demo-result-slot:has(.zt-demo-done:not(.is-off))) {
  overflow: visible;
}

.zt-work-switch-enter-active,
.zt-work-switch-leave-active {
  transition: opacity 0.18s ease;
}

.zt-work-switch-enter-from,
.zt-work-switch-leave-to {
  opacity: 0;
}

@media (max-width: 1440px) {
  .zt-work-card {
    min-height: 460px;
    height: auto;
  }
}

@media (min-width: 1441px) {
  .zt-work-card {
    height: 100%;
    min-height: 0;
    overflow: hidden;
  }
}

@media (min-width: 1441px) and (max-height: 980px) {
  .zt-work-card {
    gap: 6px;
    padding: 12px 12px 10px;
  }
}

@media (min-width: 1200px) and (max-width: 1440px) {
  .zt-work-card {
    gap: 8px;
    padding: 12px;
  }

  .zt-work-ico {
    width: 40px;
    height: 40px;
    border-radius: 12px;
  }

  .zt-work-ico :deep(svg) {
    width: 28px;
    height: 28px;
  }

  .zt-work-head strong {
    font-size: 15px;
  }

  .zt-work-head em {
    font-size: 12px;
    line-height: 1.4;
  }

  .zt-work-replay {
    height: 28px;
    padding: 0 10px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .zt-work-switch-enter-active,
  .zt-work-switch-leave-active {
    transition: none;
  }
}
</style>
