<script setup lang="ts">
defineProps<{
  kind: 'in' | 'out' | 'archive' | 'quiz'
  text: string
}>()
</script>

<template>
  <strong>
    <svg v-if="kind === 'in'" viewBox="0 0 16 16" width="20" height="20" fill="none" aria-hidden="true">
      <path d="M4.2 2.4h5.1L12 5.1v8.1A1.2 1.2 0 0 1 10.8 14.4H4.2A1.2 1.2 0 0 1 3 13.2V3.6A1.2 1.2 0 0 1 4.2 2.4Z" fill="#1677ff" />
      <path d="M9.2 2.5V5h2.6" stroke="#dbeafe" stroke-width="1.1" />
    </svg>
    <svg v-else-if="kind === 'archive'" viewBox="0 0 16 16" width="20" height="20" fill="none" aria-hidden="true">
      <rect x="2.4" y="2.6" width="11.2" height="10.8" rx="1.8" fill="#1677ff" />
      <path d="M5 6.2h6M5 8.4h6M5 10.6h3.6" stroke="#fff" stroke-width="1.2" stroke-linecap="round" />
    </svg>
    <svg v-else-if="kind === 'quiz'" viewBox="0 0 16 16" width="20" height="20" fill="none" aria-hidden="true">
      <rect x="2.6" y="2.2" width="10.8" height="11.6" rx="1.8" fill="#1677ff" />
      <path d="M5.2 5.6h5.6M5.2 8h5.6M5.2 10.4h3.4" stroke="#fff" stroke-width="1.2" stroke-linecap="round" />
      <circle cx="11.4" cy="11.6" r="2.3" fill="#93c5fd" />
      <path d="M10.5 11.6 11.2 12.3 12.5 10.9" stroke="#fff" stroke-width="1" stroke-linecap="round" stroke-linejoin="round" />
    </svg>
    <svg v-else viewBox="0 0 16 16" width="20" height="20" fill="none" aria-hidden="true">
      <path d="M8 1.6 9.1 5.2 12.8 6.3 9.1 7.4 8 11 6.9 7.4 3.2 6.3 6.9 5.2 8 1.6Z" fill="#1677ff" />
      <path d="M12.6 9.2 13.2 11l1.8.6-1.8.6-.6 1.8-.6-1.8-1.8-.6 1.8-.6.6-1.8Z" fill="#60a5fa" />
    </svg>
    {{ text }}
  </strong>
</template>
