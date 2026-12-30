import { computed, inject, onUnmounted, ref, watch, type InjectionKey } from 'vue'

/** 演示播完时通知外层面板，用于串联下一阶段。 */
export const capabilityDemoDoneKey: InjectionKey<() => void> = Symbol('capabilityDemoDone')

/** 各阶段停留时长：资料出现后尽快进入 AI 处理，避免两步之间停住。 */
const stageDelays = [280, 460, 980, 820]

/** 首次演示时按阶段点亮，再次进入直接展示结果。 */
export function useCapabilityDemoPlay(
  play: () => boolean,
  playKey: () => number,
  stageCount = 4,
  delays: number[] = stageDelays,
) {
  const visibleStage = ref(play() ? 0 : stageCount)
  const onDone = inject(capabilityDemoDoneKey, null)
  let timer: number | null = null

  function clearTimer() {
    if (timer != null) {
      window.clearTimeout(timer)
      timer = null
    }
  }

  function reducedMotion() {
    return typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
  }

  function run() {
    clearTimer()
    if (!play() || reducedMotion()) {
      visibleStage.value = stageCount
      return
    }
    visibleStage.value = 0
    const tick = () => {
      if (visibleStage.value >= stageCount) return
      visibleStage.value += 1
      if (visibleStage.value < stageCount) {
        timer = window.setTimeout(tick, delays[visibleStage.value] ?? 780)
      } else {
        timer = null
        onDone?.()
      }
    }
    timer = window.setTimeout(tick, stageDelays[0])
  }

  watch([play, playKey], run, { immediate: true })
  onUnmounted(clearTimer)

  return {
    visibleStage,
    ready: computed(() => visibleStage.value >= stageCount),
  }
}
