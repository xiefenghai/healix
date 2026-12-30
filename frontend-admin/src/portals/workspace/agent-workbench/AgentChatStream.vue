<script setup lang="ts">
import AgentAvatar from './AgentAvatar.vue'
import WorkflowCard from './WorkflowCard.vue'
import type { WbAction, WbMessage } from './workbench-data'

defineProps<{ messages: WbMessage[]; thinking: boolean }>()
defineEmits<{
  action: [action: WbAction]
  advance: [id: number]
  fill: [text: string]
}>()
</script>

<template>
  <div class="cs" role="log" aria-live="polite">
    <div v-for="m in messages" :key="m.id" class="cs-row" :class="`is-${m.role}`">
      <AgentAvatar v-if="m.role === 'assistant'" class="cs-avatar" />
      <div class="cs-body" :class="{ 'is-wide': m.workflow }">
        <p class="cs-text">{{ m.text }}</p>
        <WorkflowCard
          v-if="m.workflow"
          :workflow="m.workflow"
          @advance="$emit('advance', m.id)"
          @adjust="$emit('fill', `请调整${m.workflow.patientName}的方案：`)"
        />
        <div v-if="m.actions?.length" class="cs-actions">
          <button
            v-for="(a, i) in m.actions"
            :key="a.label"
            type="button"
            class="wb-btn is-sm"
            :class="i === 0 ? 'is-primary' : 'is-outline'"
            @click="$emit('action', a)"
          >
            {{ a.label }}
          </button>
        </div>
      </div>
    </div>
    <div v-if="thinking" class="cs-row is-assistant">
      <AgentAvatar class="cs-avatar" />
      <div class="cs-typing" aria-label="正在回复"><i /><i /><i /></div>
    </div>
  </div>
</template>

<style scoped>
.cs {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 8px 0 16px;
}

.cs-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  animation: cs-in 0.24s cubic-bezier(0.22, 1, 0.36, 1);
}

@keyframes cs-in {
  from { opacity: 0; transform: translateY(6px); }
}

.cs-row.is-user {
  justify-content: flex-end;
}

.cs-avatar {
  width: 32px;
  height: 32px;
  border-radius: 10px;
}

.cs-body {
  max-width: 78%;
  min-width: 0;
}

.cs-body.is-wide {
  flex: 1;
  max-width: none;
}

.cs-text {
  width: fit-content;
  max-width: 100%;
  box-sizing: border-box;
  margin: 0;
  padding: 10px 14px;
  border: 1px solid #e6ecf4;
  border-radius: 4px 12px 12px 12px;
  background: #fff;
  color: var(--wb-ink);
  font-size: 14px;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.is-user .cs-text {
  margin-left: auto;
  border-color: var(--wb-blue);
  border-radius: 12px 4px 12px 12px;
  background: var(--wb-blue);
  color: #fff;
}

.cs-files {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 6px;
  margin: 6px 0 0;
  padding: 0;
  list-style: none;
}

.cs-files li {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 6px;
  background: var(--wb-blue-soft);
  color: var(--wb-blue-ink);
  font-size: 12px;
}

.cs-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.cs-typing {
  display: flex;
  gap: 4px;
  padding: 14px;
  border: 1px solid #e6ecf4;
  border-radius: 4px 12px 12px 12px;
  background: #fff;
}

.cs-typing i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #94a3b8;
  animation: cs-blink 1s infinite ease-in-out;
}

.cs-typing i:nth-child(2) { animation-delay: 0.15s; }
.cs-typing i:nth-child(3) { animation-delay: 0.3s; }

@keyframes cs-blink {
  0%, 80%, 100% { opacity: 0.3; }
  40% { opacity: 1; }
}

@media (prefers-reduced-motion: reduce) {
  .cs-row,
  .cs-typing i {
    animation: none;
  }
}
</style>
