<script setup lang="ts">
import type { ZeroTeamCapabilityKey } from './capability-catalog'

defineProps<{
  name: ZeroTeamCapabilityKey
  size?: number
}>()
</script>

<template>
  <svg
    class="zt-glyph"
    :width="size ?? 18"
    :height="size ?? 18"
    viewBox="0 0 24 24"
    fill="none"
    aria-hidden="true"
  >
    <template v-if="name === 'archive'">
      <rect x="5.5" y="3" width="13" height="18" rx="2.4" fill="currentColor" />
      <path d="M8.6 8.2h6.8M8.6 12h6.8M8.6 15.8h4.4" stroke="#e7f1ff" stroke-width="1.7" stroke-linecap="round" />
    </template>
    <template v-else-if="name === 'assess-parse'">
      <path d="M5 19V10M10 19V6M15 19v-7M20 19V8" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
    </template>
    <template v-else-if="name === 'plan-gen'">
      <path
        d="M12 20s-7-4.4-7-9.2A3.8 3.8 0 0 1 12 8a3.8 3.8 0 0 1 7 2.8C19 15.6 12 20 12 20Z"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linejoin="round"
      />
    </template>
    <template v-else-if="name === 'followup'">
      <path
        d="M12 20s-7-4.4-7-9.2A3.8 3.8 0 0 1 12 8a3.8 3.8 0 0 1 7 2.8C19 15.6 12 20 12 20Z"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linejoin="round"
      />
      <path d="M8.2 12.2h2.1l1.1-2.2 1.4 4.2 1.1-2h2" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
    </template>
    <template v-else-if="name === 'report-ocr'">
      <rect x="4" y="5" width="16" height="14" rx="2" stroke="currentColor" stroke-width="1.8" />
      <circle cx="9" cy="10" r="1.4" fill="currentColor" />
      <path d="m7.5 16 3.2-3.4 2.2 2.2 2.1-2.6L16.5 16" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
    </template>
    <template v-else>
      <circle cx="9" cy="9" r="2.4" stroke="currentColor" stroke-width="1.8" />
      <circle cx="16" cy="10" r="2" stroke="currentColor" stroke-width="1.8" />
      <path d="M4.8 18.2c.6-2.6 2.4-4 4.2-4s3.6 1.4 4.2 4M13.4 18.2c.4-1.8 1.6-2.8 2.8-2.8 1.3 0 2.4 1 2.8 2.8" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
    </template>
  </svg>
</template>
