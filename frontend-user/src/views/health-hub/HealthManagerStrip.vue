<script setup lang="ts">
import { HealthManagerAvatar, ContactHealthManagerButton } from '../../shared/health-manager'

defineProps<{
  name: string
  avatarUrl?: string
}>()

const emit = defineEmits<{ (e: 'contact'): void }>()
</script>

<template>
  <section class="strip" aria-label="专属健管师">
    <HealthManagerAvatar :src="avatarUrl" :size="48" :show-status="true" status="online" />
    <div class="mid">
      <p class="tag">专属健管师</p>
      <p class="nm">{{ name }}</p>
    </div>
    <ContactHealthManagerButton label="联系TA" variant="solid" size="sm" @click="emit('contact')" />
  </section>
</template>

<style scoped>
.strip {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0 0 14px;
  padding: 12px 14px;
  border-radius: 16px;
  background: #fff;
  border: 1px solid var(--hx-n-100, #e6eef5);
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);
}
.mid {
  min-width: 0;
  flex: 1;
}
.tag {
  margin: 0 0 2px;
  font-size: 11px;
  font-weight: 600;
  color: #627d98;
}
.nm {
  margin: 0;
  font-size: 15px;
  font-weight: 800;
  color: #1f2a37;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
