<script setup lang="ts">
/**
 * Healix 健康记录统一图标：
 * SVG 主体来自 assets/icons/health，圆角底板由本组件 CSS 控制。
 */
import { computed } from 'vue'
import weightUrl from '../assets/icons/health/weight.svg'
import bloodPressureUrl from '../assets/icons/health/blood-pressure.svg'
import bloodGlucoseUrl from '../assets/icons/health/blood-glucose.svg'
import exerciseUrl from '../assets/icons/health/exercise.svg'
import dietUrl from '../assets/icons/health/diet.svg'
import waterUrl from '../assets/icons/health/water.svg'
import sleepUrl from '../assets/icons/health/sleep.svg'
import medicationUrl from '../assets/icons/health/medication.svg'
import moodUrl from '../assets/icons/health/mood.svg'
import diaryUrl from '../assets/icons/health/diary.svg'

export type HealthIconType =
  | 'weight'
  | 'blood-pressure'
  | 'blood-glucose'
  | 'exercise'
  | 'diet'
  | 'water'
  | 'sleep'
  | 'medication'
  | 'mood'
  | 'diary'

export type HealthIconVariant = 'default' | 'capsule' | 'disc'

const ICON_URL: Record<HealthIconType, string> = {
  weight: weightUrl,
  'blood-pressure': bloodPressureUrl,
  'blood-glucose': bloodGlucoseUrl,
  exercise: exerciseUrl,
  diet: dietUrl,
  water: waterUrl,
  sleep: sleepUrl,
  medication: medicationUrl,
  mood: moodUrl,
  diary: diaryUrl,
}

/** 业务色系：仅薄荷绿 / 清透蓝 / 温暖杏橙三套轻医疗底板 */
const TONE: Record<HealthIconType, 'mint' | 'blue' | 'amber'> = {
  weight: 'mint',
  'blood-pressure': 'blue',
  'blood-glucose': 'blue',
  exercise: 'mint',
  diet: 'amber',
  water: 'blue',
  sleep: 'mint',
  medication: 'amber',
  mood: 'amber',
  diary: 'mint',
}

const props = withDefaults(
  defineProps<{
    type: HealthIconType
    /** 图标主体边长（px） */
    size?: number
    /** 是否显示圆角底板 */
    background?: boolean
    /** default=圆角方块；capsule=横向胶囊；disc=圆形 */
    variant?: HealthIconVariant
  }>(),
  {
    size: 24,
    background: true,
    variant: 'default',
  },
)

const src = computed(() => ICON_URL[props.type] || ICON_URL.weight)
const tone = computed(() => TONE[props.type] || 'mint')

const shellStyle = computed(() => {
  if (!props.background) return undefined
  // 待办 24→约 40；记录入口 28→约 46，贴近规范底板尺寸
  const pad = Math.max(8, Math.round(props.size * 0.33))
  if (props.variant === 'capsule') {
    return {
      width: `${Math.round(props.size * 1.9)}px`,
      height: `${Math.round(props.size * 1.35)}px`,
      borderRadius: `${Math.round(props.size * 0.68)}px`,
    }
  }
  if (props.variant === 'disc') {
    const box = props.size + pad * 2
    return { width: `${box}px`, height: `${box}px`, borderRadius: '50%' }
  }
  const box = props.size + pad * 2
  return {
    width: `${box}px`,
    height: `${box}px`,
    borderRadius: `${Math.max(10, Math.round(box * 0.28))}px`,
  }
})
</script>

<template>
  <span
    class="health-icon"
    :class="[
      `tone-${tone}`,
      `variant-${variant}`,
      { 'no-bg': !background },
    ]"
    :style="shellStyle"
    aria-hidden="true"
  >
    <img class="health-icon-img" :src="src" :width="size" :height="size" alt="" draggable="false" />
  </span>
</template>

<style scoped>
.health-icon {
  flex: none;
  display: inline-grid;
  place-items: center;
  box-sizing: border-box;
  vertical-align: middle;
}
.health-icon.no-bg {
  width: auto !important;
  height: auto !important;
  background: transparent !important;
  border-radius: 0 !important;
  padding: 0;
}
.health-icon.tone-mint {
  background: linear-gradient(180deg, #eaf7f2 0%, #f2fbf7 100%);
}
.health-icon.tone-blue {
  background: linear-gradient(180deg, #ebf4fe 0%, #f4f9ff 100%);
}
.health-icon.tone-amber {
  background: linear-gradient(180deg, #fef4e6 0%, #fff9f0 100%);
}
.health-icon.variant-disc {
  background: #fff;
  box-shadow: 0 2px 8px rgba(16, 42, 67, 0.08);
}
.health-icon-img {
  display: block;
  object-fit: contain;
  user-select: none;
  pointer-events: none;
}
</style>
