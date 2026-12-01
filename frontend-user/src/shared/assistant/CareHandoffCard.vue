<script setup lang="ts">
import { computed } from 'vue'
import {
  ContactHealthManagerButton,
  HealthManagerAvatar,
  HealthManagerInfo,
} from '../health-manager'
import type { AssistantServiceEntry } from './assistant-api'

const props = defineProps<{
  service: AssistantServiceEntry | null
  /** 当前是否在管；null = 未知，此时不渲染（避免把自用用户展示成有健管师） */
  inCare: boolean | null
  status: 'loading' | 'ready' | 'error'
  contacting?: boolean
}>()

const emit = defineEmits<{ (e: 'contact'): void; (e: 'join'): void }>()

const mode = computed<'care' | 'free' | 'none'>(() => {
  if (props.status === 'loading') return 'none'
  if (props.inCare === null) return 'none'
  if (props.service?.handoff === 'NONE') return 'none'
  return props.inCare ? 'care' : 'free'
})

const careName = computed(() => props.service?.staffName?.trim() || '健康管理团队')
const careSub = computed(() => {
  const parts = [props.service?.staffTitle, props.service?.orgName].filter((x) => !!x?.trim())
  return parts.length ? parts.join(' · ') : '专属健康管理服务'
})
const unread = computed(() => props.service?.unreadCount ?? 0)
const careCta = computed(() => props.service?.ctaLabel?.trim() || '联系健管师')
</script>

<template>
  <section v-if="status === 'loading'" class="wrap skel" aria-busy="true" aria-label="加载中" />

  <section v-else-if="mode === 'care'" class="wrap care" aria-label="专属服务">
    <div class="row">
      <HealthManagerAvatar :size="44" />
      <HealthManagerInfo
        class="mid"
        density="compact"
        :name="careName"
        tag="人工服务"
        :subtitle="careSub"
      />
      <div class="cta-wrap">
        <ContactHealthManagerButton
          :label="careCta"
          :loading="contacting"
          variant="solid"
          size="sm"
          @click="emit('contact')"
        />
        <i v-if="unread > 0 && !contacting" class="badge">{{ unread > 99 ? '99+' : unread }}</i>
      </div>
    </div>
  </section>

  <section v-else-if="mode === 'free'" class="wrap free" aria-label="专属服务">
    <div class="free-row">
      <span class="clip" aria-hidden="true">
        <svg viewBox="0 0 48 48" fill="none">
          <rect x="10" y="8" width="22" height="30" rx="4" fill="#fff" stroke="#a7f3d0" stroke-width="1.5" />
          <rect x="15" y="5" width="12" height="6" rx="2" fill="#6ee7b7" />
          <path d="M16 20h10M16 25h10M16 30h7" stroke="#10b981" stroke-width="2" stroke-linecap="round" />
          <circle cx="33" cy="33" r="9" fill="#10b981" />
          <path
            d="M33 28.8c-1.7-1.6-4.2.1-4.2 2.2 0 2.6 4.2 5.2 4.2 5.2s4.2-2.6 4.2-5.2c0-2.1-2.5-3.8-4.2-2.2z"
            fill="#fff"
          />
        </svg>
      </span>
      <div class="free-tx">
        <b>需要更专业的健康管理服务？</b>
        <p>加入健康管理服务，获得专属健管师服务</p>
      </div>
      <button type="button" class="join" @click="emit('join')">立即加入 ›</button>
    </div>
  </section>
</template>

<style scoped>
.wrap {
  margin: 14px var(--as-gutter, 16px) 0;
  border-radius: 16px;
  overflow: hidden;
}
.wrap.skel {
  height: 88px;
  background: #e9eef2;
}
.care {
  padding: 14px 16px;
  background: #fff;
  border: 1px solid #edf1f5;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.row {
  display: flex;
  align-items: center;
  gap: 12px;
}
.mid {
  flex: 1;
  min-width: 0;
}
.mid :deep(.hm-tag) {
  background: var(--as-brand-soft, #e8f7f1);
  color: var(--as-brand-deep, #1a7a58);
}
.cta-wrap {
  position: relative;
  flex: none;
}
.badge {
  position: absolute;
  top: -6px;
  right: -4px;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 8px;
  background: var(--as-danger, #e0435a);
  color: #fff;
  font-size: 10px;
  font-style: normal;
  line-height: 16px;
  text-align: center;
}

.free {
  padding: 14px 14px 14px 12px;
  background: linear-gradient(105deg, #d1fae5 0%, #ecfdf5 48%, #f0fdf4 100%);
  border: 1px solid rgba(16, 185, 129, 0.12);
}
.free-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.clip {
  flex: none;
  width: 48px;
  height: 48px;
}
.clip svg {
  width: 100%;
  height: 100%;
  display: block;
}
.free-tx {
  flex: 1;
  min-width: 0;
}
.free-tx b {
  display: block;
  font-size: 14px;
  font-weight: 800;
  color: #065f46;
  line-height: 1.35;
}
.free-tx p {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.4;
  color: #047857;
}
.join {
  flex: none;
  height: 34px;
  padding: 0 14px;
  border: 0;
  border-radius: 999px;
  background: #239b72;
  color: #fff;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
  white-space: nowrap;
  font-family: inherit;
  box-shadow: 0 4px 12px rgba(35, 155, 114, 0.28);
}
</style>
