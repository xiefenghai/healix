<script setup lang="ts">
/**
 * 首页「记录入口」8 宫格图标：
 * 极浅渐变胶囊底托 + 同色系微渐变扁平 SVG，无外部切图。
 */
import { computed } from 'vue'

export type RecordEntryKind =
  | 'weight'
  | 'bp'
  | 'glucose'
  | 'diet'
  | 'water'
  | 'sleep'
  | 'exercise'
  | 'med'

export type RecordEntryTone = 'mint' | 'blue' | 'amber'

const props = defineProps<{
  kind: RecordEntryKind
  tone: RecordEntryTone
}>()

const uid = computed(() => `rei-${props.kind}-${props.tone}`)

const gMain = computed(() => `${uid.value}-main`)
const gSoft = computed(() => `${uid.value}-soft`)
const gSole = computed(() => `${uid.value}-sole`)

const stops = computed(() => {
  if (props.tone === 'mint') {
    return { a: '#2BB686', b: '#1E8E68', soft: 'rgba(43,182,134,0.28)', sole: '#1A7A5A' }
  }
  if (props.tone === 'blue') {
    return { a: '#529BF7', b: '#2F7CE5', soft: 'rgba(82,155,247,0.28)', sole: '#2563EB' }
  }
  return { a: '#F6A438', b: '#E58319', soft: 'rgba(246,164,56,0.28)', sole: '#D97706' }
})

/** 月牙实心剪影（单封闭路径，不会画成空心） */
const sleepMoonPath =
  'M20.9 14.85A8.55 8.55 0 019.55 4.2c-.5.14-.98.34-1.42.58A8.7 8.7 0 0012.85 21a8.7 8.7 0 008.05-6.15z'
const sleepStarPath =
  'M17.2 5.1l.72 1.72 1.78.58-1.78.58-.72 1.72-.72-1.72-1.78-.58 1.78-.58z'
</script>

<template>
  <span class="rei" :class="`tone-${tone}`" aria-hidden="true">
    <svg class="rei-svg" viewBox="0 0 24 24" width="36" height="36">
      <defs>
        <linearGradient :id="gMain" x1="0%" y1="0%" x2="100%" y2="100%">
          <stop offset="0%" :stop-color="stops.a" />
          <stop offset="100%" :stop-color="stops.b" />
        </linearGradient>
        <linearGradient :id="gSoft" x1="0%" y1="0%" x2="100%" y2="100%">
          <stop offset="0%" :stop-color="stops.a" stop-opacity="0.22" />
          <stop offset="100%" :stop-color="stops.b" stop-opacity="0.14" />
        </linearGradient>
        <linearGradient :id="gSole" x1="0%" y1="0%" x2="0%" y2="100%">
          <stop offset="0%" :stop-color="stops.b" />
          <stop offset="100%" :stop-color="stops.sole" />
        </linearGradient>
      </defs>

      <!-- 体重：圆角秤 + 白半圆刻度窗 + 指针 + 下半中缝 -->
      <g v-if="kind === 'weight'">
        <rect x="4" y="4.2" width="16" height="15.6" rx="3.4" :fill="`url(#${gMain})`" />
        <path d="M6.6 5.4h10.8v4.8c0 3-2.4 4.9-5.4 4.9S6.6 13.2 6.6 10.2V5.4z" fill="#fff" />
        <path d="M12 6.3v3.55" stroke="#1E8E68" stroke-width="1.55" stroke-linecap="round" />
        <circle cx="12" cy="10.1" r="1.2" fill="#1E8E68" />
        <path d="M12 15.2v4" stroke="#fff" stroke-width="1.4" stroke-linecap="round" opacity="0.58" />
      </g>

      <!-- 血压：爱心 + 白色心电折线 -->
      <g v-else-if="kind === 'bp'">
        <path
          d="M12 19.4S5.4 15.1 5.4 10.6A3.6 3.6 0 0112 8.4a3.6 3.6 0 016.6 2.2c0 4.5-6.6 8.8-6.6 8.8z"
          :fill="`url(#${gMain})`"
        />
        <path
          d="M7.6 12.1h2.1l1.15-2.2 1.55 4.1 1.2-1.9H16.4"
          fill="none"
          stroke="#fff"
          stroke-width="1.45"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
      </g>

      <!-- 血糖：水滴 + 白色十字 -->
      <g v-else-if="kind === 'glucose'">
        <path
          d="M12 3.4C9.1 7.2 7.1 10.3 7.1 13.2a4.9 4.9 0 009.8 0c0-2.9-2-6-4.9-9.8z"
          :fill="`url(#${gMain})`"
        />
        <path
          d="M12 10.2v5.2M9.4 12.8h5.2"
          fill="none"
          stroke="#fff"
          stroke-width="1.7"
          stroke-linecap="round"
        />
      </g>

      <!-- 饮食：并排叉勺，等高对齐 -->
      <g v-else-if="kind === 'diet'">
        <path
          d="M5.4 3.4h1.55v5.1H5.4zM7.35 3.4h1.55v5.1H7.35zM9.3 3.4h1.55v5.1H9.3z"
          :fill="`url(#${gMain})`"
        />
        <path d="M5.4 7.6h5.45v1.55H5.4z" :fill="`url(#${gMain})`" />
        <path d="M7.35 9.15h1.55V20.4a1 1 0 11-2 0V9.15h.45z" :fill="`url(#${gMain})`" />
        <path
          d="M16.15 3.35c1.7 0 2.8 1.45 2.8 3.3S17.6 9.85 16.15 9.85V20.4a1 1 0 11-2 0V9.85c-1.45 0-2.8-1.3-2.8-3.2s1.35-3.3 2.8-3.3z"
          :fill="`url(#${gMain})`"
        />
      </g>

      <!-- 饮水：圆角水杯 + 水体波浪 -->
      <g v-else-if="kind === 'water'">
        <path
          d="M7.2 4.4h9.6l-1.05 13.1a2.35 2.35 0 01-2.34 2.15H10.6a2.35 2.35 0 01-2.34-2.15z"
          :fill="`url(#${gSoft})`"
          stroke="none"
        />
        <path
          d="M7.2 4.4h9.6l-.35 4.2H7.55z"
          :fill="`url(#${gMain})`"
          opacity="0.35"
        />
        <path
          d="M7.55 11.2h8.9l-.7 6.15a1.55 1.55 0 01-1.54 1.35H9.8a1.55 1.55 0 01-1.54-1.35z"
          :fill="`url(#${gMain})`"
        />
        <path
          d="M8.1 11.35c1.3.95 2.45 1.35 3.9 1.35s2.6-.4 3.9-1.35"
          fill="none"
          stroke="#fff"
          stroke-width="1.35"
          stroke-linecap="round"
          opacity="0.92"
        />
        <path
          d="M6.4 4.4h11.2"
          fill="none"
          :stroke="`url(#${gMain})`"
          stroke-width="1.7"
          stroke-linecap="round"
        />
      </g>

      <!-- 睡眠：弯月 + 四角星 -->
      <g v-else-if="kind === 'sleep'">
        <path :d="sleepMoonPath" :fill="`url(#${gMain})`" />
        <path :d="sleepStarPath" fill="#fff" />
      </g>

      <!-- 运动：侧视跑鞋 -->
      <g v-else-if="kind === 'exercise'">
        <path
          d="M4.6 14.6c.4-2.2 1.6-3.6 3.4-4.2l2.2-3.4c.35-.55.95-.85 1.6-.8l3.1.25c1.15.1 2.1.85 2.55 1.9l1.05 2.45c2.35.55 3.55 1.85 3.7 3.55.1 1.15-.55 2.15-1.7 2.45H6.4c-1.35 0-2.15-.95-1.8-2.2z"
          :fill="`url(#${gMain})`"
        />
        <path
          d="M5.2 16.55h13.6c.85 0 1.45.55 1.35 1.2-.1.55-.65.95-1.35.95H6.1c-.95 0-1.55-.55-1.4-1.2.12-.5.7-.95 1.5-.95z"
          :fill="`url(#${gSole})`"
        />
        <path d="M9.2 9.2l1.5 2.6M11.1 8.85l1.15 2.55M13 8.95l.85 2.35" stroke="#fff" stroke-width="1.2" stroke-linecap="round" opacity="0.9" />
        <path d="M15.6 11.4h2.4" stroke="#fff" stroke-width="1.2" stroke-linecap="round" opacity="0.75" />
      </g>

      <!-- 用药：45° 胶囊，左下实心 / 右上半透明描边 -->
      <g v-else-if="kind === 'med'" transform="rotate(45 12 12)">
        <rect
          x="3.4"
          y="8.8"
          width="17.2"
          height="6.4"
          rx="3.2"
          fill="rgba(43,182,134,0.16)"
          stroke="#1E8E68"
          stroke-width="1.4"
        />
        <path
          d="M3.4 12c0-1.77 1.43-3.2 3.2-3.2H12v6.4H6.6C4.83 15.2 3.4 13.77 3.4 12z"
          :fill="`url(#${gMain})`"
        />
      </g>
    </svg>
  </span>
</template>

<style scoped>
.rei {
  flex: none;
  width: 68px;
  height: 48px;
  border-radius: 24px;
  display: grid;
  place-items: center;
  box-sizing: border-box;
}
.rei.tone-mint {
  background: linear-gradient(180deg, #e8f7f1 0%, #f2fbf7 100%);
}
.rei.tone-blue {
  background: linear-gradient(180deg, #ebf4fe 0%, #f4f9ff 100%);
}
.rei.tone-amber {
  background: linear-gradient(180deg, #fef4e6 0%, #fff9f0 100%);
}
.rei-svg {
  display: block;
  overflow: visible;
}
</style>
