<script setup lang="ts">
import { AGENT_LOGO } from '../../../shared/agent-brand'
</script>

<template>
  <img class="agent-avatar" :src="AGENT_LOGO" alt="" aria-hidden="true" />
</template>

<style scoped>
.agent-avatar {
  flex-shrink: 0;
  display: block;
  object-fit: cover;
  background: #e8f1ff;
}
</style>
