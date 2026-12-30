<script setup lang="ts">
withDefaults(defineProps<{ label?: string; tone?: 'ok' | 'pending' }>(), { label: '已完成', tone: 'ok' })
</script>

<template>
  <span class="zt-demo-ok" :class="{ 'is-pending': tone === 'pending' }">
    <svg v-if="tone === 'pending'" viewBox="0 0 16 16" width="20" height="20" fill="none" aria-hidden="true">
      <circle cx="8" cy="8" r="7" fill="#ea580c" />
      <path d="M8 4.6v3.6l2.2 1.4" stroke="#fff" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
    </svg>
    <svg v-else viewBox="0 0 16 16" width="20" height="20" fill="none" aria-hidden="true">
      <circle cx="8" cy="8" r="7" fill="#16a34a" />
      <path d="M4.8 8.1 7 10.2l4.3-4.6" stroke="#fff" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
    </svg>
    {{ label }}
  </span>
</template>
