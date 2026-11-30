<script setup lang="ts">
import { computed } from 'vue'
import AssistantMark from './AssistantMark.vue'

const props = defineProps<{
  name?: string
  greeting?: string
  title?: string
}>()

const shownTitle = computed(() => props.title?.trim() || 'AI 健康助手')
const headline = computed(() => `Hi，我是您的${shownTitle.value}`)
const shownGreeting = computed(() => {
  const g = props.greeting?.trim()
  if (g) return g
  const who = props.name?.trim()
  return who
    ? `${who}，随时为您解答健康问题，陪伴您的健康之旅`
    : '随时为您解答健康问题，陪伴您的健康之旅'
})
</script>

<template>
  <section class="welcome" aria-label="健康助手">
    <div class="tx">
      <h1>{{ headline }}</h1>
      <p class="greet">{{ shownGreeting }}</p>
    </div>
    <AssistantMark class="avatar" />
  </section>
</template>

<style scoped>
.welcome {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 8px var(--as-gutter) 0;
  padding: 8px 4px 4px;
}
.tx {
  flex: 1;
  min-width: 0;
}
h1 {
  margin: 0;
  font-size: 22px;
  font-weight: 800;
  line-height: 1.35;
  color: var(--as-ink);
  letter-spacing: -0.02em;
}
.greet {
  margin: 8px 0 0;
  font-size: 13px;
  line-height: 1.55;
  color: var(--as-muted);
}
.avatar {
  flex: none;
  width: 72px !important;
  height: 72px !important;
  filter: drop-shadow(0 8px 18px rgba(35, 155, 114, 0.22));
}
</style>
