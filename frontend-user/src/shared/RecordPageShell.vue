<script setup lang="ts">
import heroBg from '../assets/images/record/hero-bg.png'
import RecordTypeSwitcher from './RecordTypeSwitcher.vue'
import type { RecordTypeKey } from './record-type-switcher'

withDefaults(
  defineProps<{
    title: string
    headline: string
    subtitle: string
    artSrc: string
    decoSrc?: string
    showHistory?: boolean
    /** 是否展示记录类型快捷切换条 */
    showTypeSwitcher?: boolean
    /** 显式激活类型；缺省按路由识别 */
    activeType?: RecordTypeKey | null
    /** 表单脏状态：切换类型前确认 */
    isDirty?: boolean
  }>(),
  { showHistory: true, showTypeSwitcher: true, activeType: null, isDirty: false },
)

const emit = defineEmits<{ (e: 'back'): void; (e: 'history'): void }>()
</script>

<template>
  <div class="rps">
    <div class="rps-hero" :style="{ backgroundImage: `url(${heroBg})` }">
      <header class="rps-nav">
        <button type="button" class="nav-btn" aria-label="返回" @click="emit('back')">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M15 6l-6 6 6 6" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
        <h1 class="nav-title">{{ title }}</h1>
        <slot name="nav-right">
          <button
            v-if="showHistory"
            type="button"
            class="nav-btn"
            aria-label="历史记录"
            @click="emit('history')"
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <circle cx="12" cy="12" r="8" fill="none" stroke="currentColor" stroke-width="1.8" />
              <path d="M12 8v4.2l2.6 1.6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              <path d="M5.2 7.2l1.6-1.4M4.6 9.4H7" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
            </svg>
          </button>
          <span v-else class="nav-btn" aria-hidden="true" />
        </slot>
      </header>
      <RecordTypeSwitcher
        v-if="showTypeSwitcher"
        :active="activeType"
        :is-dirty="isDirty"
      />
      <div class="hero-row">
        <div class="hero-copy">
          <h2>{{ headline }}</h2>
          <p>{{ subtitle }}</p>
        </div>
        <div class="hero-art" aria-hidden="true">
          <img class="main" :src="artSrc" alt="" />
          <img v-if="decoSrc" class="deco" :src="decoSrc" alt="" />
        </div>
      </div>
    </div>
    <div class="rps-sheet">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.rps {
  box-sizing: border-box;
  min-height: var(--hx-app-height, 100dvh);
  background: #f3faf7;
  color: #1f2a37;
  overflow-x: hidden;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
}
.rps-hero {
  padding: env(safe-area-inset-top, 0px) 16px 56px;
  background-color: #e7f6f0;
  background-size: cover;
  background-position: center bottom;
  background-repeat: no-repeat;
}
.rps-nav {
  display: grid;
  grid-template-columns: 40px 1fr 40px;
  align-items: center;
  height: 44px;
  margin-bottom: 8px;
}
.rps-hero :deep(.rts) {
  margin-left: -16px;
  margin-right: -16px;
}
.nav-btn {
  width: 40px;
  height: 40px;
  border: 0;
  border-radius: 12px;
  background: transparent;
  color: #1f2a37;
  display: grid;
  place-items: center;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.nav-btn svg {
  width: 22px;
  height: 22px;
}
.nav-title {
  margin: 0;
  text-align: center;
  font-size: 17px;
  font-weight: 800;
}
.hero-row {
  position: relative;
  z-index: 2; /* 高于下方白卡片，避免插画底部被 sheet 上移盖住 */
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 8px;
  min-height: 110px;
  padding: 4px 4px 0;
}
.hero-copy {
  position: relative;
  z-index: 1;
  min-width: 0;
  flex: 1;
  padding-bottom: 10px;
}
.hero-copy h2 {
  margin: 0 0 6px;
  font-size: 26px;
  font-weight: 800;
  letter-spacing: -0.02em;
  line-height: 1.2;
}
.hero-copy p {
  margin: 0;
  font-size: 13px;
  line-height: 1.45;
  color: #5f7386;
  font-weight: 500;
  max-width: 12em;
}
.hero-art {
  position: relative;
  z-index: 2;
  flex: none;
  width: 132px;
  height: 118px;
  pointer-events: none;
}
.hero-art .main {
  position: absolute;
  right: 0;
  bottom: -8px; /* 略探出白卡上沿，像点缀浮在卡片外 */
  width: 108px;
  height: auto;
  display: block;
  filter: drop-shadow(0 8px 16px rgba(35, 155, 114, 0.16));
}
.hero-art .deco {
  position: absolute;
  left: 4px;
  bottom: 4px;
  width: 40px;
  height: auto;
  display: block;
}
.rps-sheet {
  position: relative;
  z-index: 1;
  margin: -36px 12px 0;
  padding: 20px 16px calc(20px + env(safe-area-inset-bottom, 0px));
  border-radius: 24px 24px 0 0;
  background: #fff;
  box-shadow: 0 -4px 24px rgba(15, 23, 42, 0.06);
  min-height: calc(100dvh - 220px);
  box-sizing: border-box;
}
@media (max-width: 360px) {
  .hero-copy h2 {
    font-size: 22px;
  }
  .hero-art {
    width: 112px;
    height: 100px;
  }
  .hero-art .main {
    width: 92px;
  }
}
</style>
