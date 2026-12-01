<script setup lang="ts">
/**
 * Healix C 端记录入口统一 SVG 图标。
 * 矢量资源：assets/icons/record/record-icons.svg（禁止转 PNG / Emoji）。
 * 首次挂载时注入全局 sprite，页面只通过 name 引用。
 */
import { computed, onMounted } from 'vue'
import spriteRaw from '../assets/icons/record/record-icons.svg?raw'

export type RecordIconName =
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

const SPRITE_HOST_ID = 'healix-record-icons-sprite'

function ensureSpriteMounted() {
  if (typeof document === 'undefined') return
  let host = document.getElementById(SPRITE_HOST_ID)
  if (!host) {
    host = document.createElement('div')
    host.id = SPRITE_HOST_ID
    host.setAttribute('aria-hidden', 'true')
    host.style.cssText =
      'position:absolute;width:0;height:0;overflow:hidden;visibility:hidden;pointer-events:none'
    document.body.prepend(host)
  }
  // 允许 HMR / 资源更新后覆盖 sprite 内容
  if (host.innerHTML !== spriteRaw) host.innerHTML = spriteRaw
}

const props = withDefaults(
  defineProps<{
    name: RecordIconName
    /** 画布边长，默认 48 */
    size?: number
  }>(),
  { size: 48 },
)

ensureSpriteMounted()
onMounted(ensureSpriteMounted)

/** diary 与 mood 共用心情 symbol */
const href = computed(() => {
  const key = props.name === 'diary' ? 'mood' : props.name
  return `#icon-${key}`
})

const boxStyle = computed(() => ({
  width: `${props.size}px`,
  height: `${props.size}px`,
}))
</script>

<template>
  <span class="record-icon" :style="boxStyle" aria-hidden="true">
    <svg
      class="record-icon-svg"
      viewBox="0 0 48 48"
      width="100%"
      height="100%"
      xmlns="http://www.w3.org/2000/svg"
    >
      <use :href="href" />
    </svg>
  </span>
</template>

<style scoped>
.record-icon {
  display: block;
  flex: none;
  overflow: hidden;
  box-sizing: border-box;
  line-height: 0;
}
.record-icon-svg {
  display: block;
  width: 100%;
  height: 100%;
}
</style>
