<script setup lang="ts">
defineProps<{
  steps: string[]
  visibleStage: number
  playing?: boolean
}>()
</script>

<template>
  <ol class="zt-work-steps" aria-label="AI 工作过程">
    <li
      v-for="(step, idx) in steps"
      :key="step"
      :class="{
        'is-on': visibleStage > idx,
        'is-now': visibleStage === idx + 1,
        'is-confirm': idx === steps.length - 1 && visibleStage >= steps.length,
      }"
    >
      <span class="zt-work-steps-n">{{ idx + 1 }}</span>
      <span>{{ step }}</span>
      <i
        v-if="idx < steps.length - 1"
        class="zt-work-steps-arrow"
        :class="{ 'is-flow': playing && visibleStage === idx + 1 }"
        aria-hidden="true"
      >
        <svg viewBox="0 0 20 16" fill="none">
          <path d="M1.4 6.15h8.15V3.2L18.4 8 9.55 12.8V9.85H1.4V6.15Z" fill="currentColor" />
        </svg>
      </i>
    </li>
  </ol>
</template>
