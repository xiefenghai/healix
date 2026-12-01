<script setup lang="ts">
/**
 * Healix 品牌标：心形图标 + 叶点字标（可选 slogan）。
 * nav：顶栏紧凑；hero：登录/欢迎区；lockup：完整横版（图标+字标+口号）。
 */
import healixMark from '../assets/images/brand/healix-mark.png'
import healixWordmark from '../assets/images/brand/healix-wordmark.png'
import healixSlogan from '../assets/images/brand/healix-slogan.png'
import healixLockup from '../assets/images/brand/healix-lockup.png'

withDefaults(
  defineProps<{
    variant?: 'nav' | 'hero' | 'lockup' | 'mark'
  }>(),
  { variant: 'nav' },
)
</script>

<template>
  <span class="hx-brand" :class="variant" role="img" aria-label="Healix">
    <img v-if="variant === 'lockup'" class="lockup" :src="healixLockup" alt="" draggable="false" />
    <img v-else-if="variant === 'mark'" class="mark" :src="healixMark" alt="" draggable="false" />
    <template v-else>
      <img class="mark" :src="healixMark" alt="" draggable="false" />
      <span class="copy">
        <img class="word" :src="healixWordmark" alt="" draggable="false" />
        <img v-if="variant === 'hero'" class="slogan" :src="healixSlogan" alt="" draggable="false" />
      </span>
    </template>
  </span>
</template>

<style scoped>
.hx-brand {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  line-height: 0;
  flex: none;
}
.hx-brand .mark {
  display: block;
  flex: none;
  object-fit: contain;
}
.hx-brand .copy {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  min-width: 0;
}
.hx-brand .word,
.hx-brand .slogan,
.hx-brand .lockup {
  display: block;
  object-fit: contain;
}

.hx-brand.nav .mark {
  width: 26px;
  height: 26px;
}
.hx-brand.nav .word {
  height: 18px;
  width: auto;
  max-width: 92px;
}

.hx-brand.hero {
  gap: 10px;
  align-items: center;
}
.hx-brand.hero .mark {
  width: 44px;
  height: 44px;
}
.hx-brand.hero .word {
  height: 28px;
  width: auto;
  max-width: 148px;
}
.hx-brand.hero .slogan {
  height: 12px;
  width: auto;
  max-width: 168px;
  margin-top: 2px;
  opacity: 0.92;
}

.hx-brand.lockup .lockup {
  height: 56px;
  width: auto;
  max-width: min(280px, 78vw);
}

.hx-brand.mark .mark {
  width: 28px;
  height: 28px;
}
</style>
