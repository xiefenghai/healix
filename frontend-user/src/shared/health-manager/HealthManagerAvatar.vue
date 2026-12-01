<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { HEALTH_MANAGER_DEFAULT_AVATAR } from './defaults'
import type { HealthManagerPresence } from './types'

const props = withDefaults(
  defineProps<{
    /** 远端头像 URL；空则用默认图 */
    src?: string | null
    /** 边长 px，由调用方决定 */
    size?: number
    /** 是否显示角落状态点 */
    showStatus?: boolean
    /** 状态点语义；none / 未传则不显示点 */
    status?: HealthManagerPresence
    alt?: string
  }>(),
  {
    src: '',
    size: 48,
    showStatus: false,
    status: 'none',
    alt: '',
  },
)

const broken = ref(false)

watch(
  () => props.src,
  () => {
    broken.value = false
  },
)

const resolvedSrc = computed(() => {
  if (broken.value) return HEALTH_MANAGER_DEFAULT_AVATAR
  const u = (props.src || '').trim()
  return u || HEALTH_MANAGER_DEFAULT_AVATAR
})

const showDot = computed(() => {
  if (!props.showStatus) return false
  const s = props.status
  return s === 'online' || s === 'unread' || s === 'busy' || s === 'offline'
})

function onError() {
  if (!broken.value) broken.value = true
}
</script>

<template>
  <span
    class="hm-avatar"
    :class="{ 'has-dot': showDot, [`st-${status}`]: showDot }"
    :style="{ width: `${size}px`, height: `${size}px` }"
    :aria-hidden="alt ? undefined : true"
  >
    <img class="hm-avatar-img" :src="resolvedSrc" :alt="alt" @error="onError" />
    <i v-if="showDot" class="hm-avatar-dot" :class="status" />
  </span>
</template>

<style scoped>
.hm-avatar {
  position: relative;
  display: inline-block;
  flex: none;
  border-radius: 50%;
  background: var(--hx-n-300, #d5dee4);
  border: 2px solid #fff;
  box-shadow: 0 2px 8px rgba(16, 185, 129, 0.14);
  box-sizing: border-box;
  overflow: visible;
}
.hm-avatar-img {
  width: 100%;
  height: 100%;
  border-radius: 50%;
  object-fit: cover;
  object-position: center 18%;
  display: block;
  overflow: hidden;
}
.hm-avatar-dot {
  position: absolute;
  right: 1px;
  bottom: 1px;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  border: 2px solid #fff;
  box-sizing: border-box;
  box-shadow: 0 0 0 1px rgba(16, 185, 129, 0.2);
}
.hm-avatar-dot.online {
  background: var(--hx-teal-500, #10b981);
}
.hm-avatar-dot.unread {
  background: var(--hx-danger, #e0435a);
}
.hm-avatar-dot.busy {
  background: var(--hx-warn, #e5a100);
}
.hm-avatar-dot.offline {
  background: var(--hx-n-500, #9aa8b5);
}
</style>
