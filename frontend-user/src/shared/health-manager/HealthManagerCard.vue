<script setup lang="ts">
import { computed } from 'vue'
import HealthManagerAvatar from './HealthManagerAvatar.vue'
import HealthManagerInfo from './HealthManagerInfo.vue'
import HealthManagerStatus from './HealthManagerStatus.vue'
import ContactHealthManagerButton from './ContactHealthManagerButton.vue'
import type {
  ContactButtonVariant,
  HealthManagerDensity,
  HealthManagerPresence,
} from './types'

const props = withDefaults(
  defineProps<{
    name: string
    avatarUrl?: string | null
    tag?: string | null
    subtitle?: string | null
    status?: HealthManagerPresence
    /** 状态补充文案（如「随时咨询」「3 条新消息」） */
    statusLabel?: string | null
    /** 头像角标是否显示状态点 */
    showAvatarStatus?: boolean
    ctaLabel?: string
    ctaLoading?: boolean
    showCta?: boolean
    ctaVariant?: ContactButtonVariant
    ctaShowIcon?: boolean
    density?: HealthManagerDensity
  }>(),
  {
    avatarUrl: '',
    tag: '专属健管师',
    subtitle: '',
    status: 'none',
    statusLabel: '',
    showAvatarStatus: false,
    ctaLabel: '去沟通',
    ctaLoading: false,
    showCta: true,
    ctaVariant: undefined,
    ctaShowIcon: undefined,
    density: 'default',
  },
)

const emit = defineEmits<{ (e: 'contact'): void }>()

const avatarSize = computed(() => (props.density === 'compact' ? 48 : 72))

const resolvedCtaVariant = computed<ContactButtonVariant>(() => {
  if (props.ctaVariant) return props.ctaVariant
  return props.density === 'compact' ? 'soft' : 'solid'
})

const resolvedCtaIcon = computed(() => {
  if (props.ctaShowIcon != null) return props.ctaShowIcon
  return props.density === 'default'
})

/** 首页 default：状态行用「在线 · label」合成；unread 由 Status 组件拆分 */
const statusLineLabel = computed(() => {
  const extra = (props.statusLabel || '').trim()
  if (props.status === 'online' && extra) return `在线 · ${extra}`
  if (props.status === 'history' && !extra) return ''
  return extra
})
</script>

<template>
  <section
    class="hm-card"
    :class="density"
    :aria-label="`${name}${tag ? '，' + tag : ''}`"
  >
    <div class="hm-card-in">
      <HealthManagerAvatar
        :src="avatarUrl"
        :size="avatarSize"
        :show-status="showAvatarStatus"
        :status="status"
      />
      <div class="hm-card-mid">
        <HealthManagerInfo :name="name" :tag="tag" :subtitle="subtitle" :density="density" />
        <HealthManagerStatus :status="status" :label="statusLineLabel" />
      </div>
      <ContactHealthManagerButton
        v-if="showCta"
        :label="ctaLabel"
        :loading="ctaLoading"
        :variant="resolvedCtaVariant"
        :size="density === 'compact' ? 'sm' : 'md'"
        :show-icon="resolvedCtaIcon"
        @click="emit('contact')"
      />
    </div>
  </section>
</template>

<style scoped>
.hm-card {
  box-sizing: border-box;
}
.hm-card-in {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  text-align: left;
}
.hm-card-mid {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 3px;
}

/* 服务态首页：薄荷绿完整卡 */
.hm-card.default {
  margin: 10px 16px 0;
  padding: 16px 12px 16px 14px;
  border-radius: 20px;
  background: linear-gradient(90deg, #ecfdf5 0%, #f0fdfa 55%, #e6faf5 100%);
  border: 1px solid var(--hx-teal-100, #d1fae5);
  box-shadow: 0 8px 24px -6px rgba(16, 185, 129, 0.15);
  color: var(--hx-ink, #0f172a);
}
.hm-card.default .hm-card-in {
  gap: 8px;
}
.hm-card.default :deep(.hm-avatar) {
  border-width: 3px;
  box-shadow: 0 4px 14px rgba(16, 185, 129, 0.22);
}

/* 方案详情等：紧凑信息行 */
.hm-card.compact {
  padding: 12px 14px;
  border-radius: 16px;
  background: #fff;
  border: 1px solid var(--hx-n-200, #e6ecf0);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.hm-card.compact :deep(.hm-avatar) {
  border-color: var(--hx-teal-100, #d1fae5);
}

@media (max-width: 360px) {
  .hm-card.default {
    margin-left: 12px;
    margin-right: 12px;
    padding: 14px 12px;
  }
  .hm-card.default .hm-card-in {
    gap: 6px;
  }
}
</style>
