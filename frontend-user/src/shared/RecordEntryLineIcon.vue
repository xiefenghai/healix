<script setup lang="ts">
/**
 * 记录入口：使用设计师切好的 3D 圆角底 PNG。
 */
import { computed } from 'vue'
import weightUrl from '../assets/icons/record-entry/weight.png'
import bloodPressureUrl from '../assets/icons/record-entry/blood-pressure.png'
import bloodGlucoseUrl from '../assets/icons/record-entry/blood-glucose.png'
import dietUrl from '../assets/icons/record-entry/diet.png'
import waterUrl from '../assets/icons/record-entry/water.png'
import sleepUrl from '../assets/icons/record-entry/sleep.png'
import exerciseUrl from '../assets/icons/record-entry/exercise.png'
import medicationUrl from '../assets/icons/record-entry/medication.png'
import moodUrl from '../assets/icons/record-entry/mood.png'

export type RecordEntryLineKind =
  | 'weight'
  | 'blood-pressure'
  | 'blood-glucose'
  | 'diet'
  | 'water'
  | 'sleep'
  | 'exercise'
  | 'medication'
  | 'mood'
  | 'diary'

const ICON_URL: Record<RecordEntryLineKind, string> = {
  weight: weightUrl,
  'blood-pressure': bloodPressureUrl,
  'blood-glucose': bloodGlucoseUrl,
  diet: dietUrl,
  water: waterUrl,
  sleep: sleepUrl,
  exercise: exerciseUrl,
  medication: medicationUrl,
  mood: moodUrl,
  diary: moodUrl,
}

const props = withDefaults(
  defineProps<{
    type: RecordEntryLineKind
    /** 显示边长（px），切图已含圆角底 */
    size?: number
  }>(),
  { size: 48 },
)

const src = computed(() => ICON_URL[props.type] || weightUrl)
const boxStyle = computed(() => ({
  width: `${props.size}px`,
  height: `${props.size}px`,
}))
</script>

<template>
  <span class="reli" :style="boxStyle" aria-hidden="true">
    <img class="reli-img" :src="src" alt="" draggable="false" />
  </span>
</template>

<style scoped>
.reli {
  display: block;
  flex: none;
  overflow: visible;
  box-sizing: border-box;
}
.reli-img {
  width: 100%;
  height: 100%;
  display: block;
  object-fit: contain;
  user-select: none;
  pointer-events: none;
}
</style>
