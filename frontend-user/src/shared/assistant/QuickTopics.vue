<script setup lang="ts">
import { ASSISTANT_TOPICS, type AssistantTopic } from './assistant-topics'

withDefaults(
  defineProps<{
    /** grid：首页 2×3；strip：对话页横滑 */
    variant?: 'grid' | 'strip'
    disabled?: boolean
  }>(),
  { variant: 'grid', disabled: false },
)

const emit = defineEmits<{ (e: 'select', topic: AssistantTopic): void }>()

const ICONS: Record<AssistantTopic, string> = {
  STATUS: '<path d="M3 12h4l2.2-5.5 4 11 2.3-5.5H21"/>',
  GOAL: '<circle cx="12" cy="12" r="8.2"/><circle cx="12" cy="12" r="3.6"/>',
  EXERCISE:
    '<circle cx="13" cy="4.5" r="1.6"/><path d="M11.5 8l-1.5 6 3 1.5 1.5-3 2 1.8M8 21l3-7M14.5 15.5L16 21"/>',
  DIET: '<path d="M6 3v8M9 3v8M6 7h3M7.5 11v10M16 3c-1.6 0-2.5 1.5-2.5 3.5S15 10 16 10v11M16 3c1.4 0 2.5 1.5 2.5 3.5S17.5 10 16 10"/>',
  SLEEP: '<path d="M20 13.5A8 8 0 019.5 4 7 7 0 1020 13.5z"/>',
  OTHER: '<circle cx="12" cy="12" r="8"/><path d="M9.2 9.5a2.8 2.8 0 015.4 1c0 1.6-1.5 2.2-2.6 2.8-.7.4-1 1-.9 1.7"/><circle cx="12" cy="17.2" r=".9" fill="currentColor" stroke="none"/>',
}
</script>

<template>
  <section class="topics" :class="variant" aria-label="你可以这样问我">
    <h2 v-if="variant === 'grid'" class="hd">你可以这样问我</h2>
    <div class="row">
      <button
        v-for="t in ASSISTANT_TOPICS"
        :key="t.key"
        type="button"
        class="chip"
        :class="[t.tone, variant]"
        :disabled="disabled"
        @click="emit('select', t.key)"
      >
        <span class="ico" aria-hidden="true">
          <svg viewBox="0 0 24 24" v-html="ICONS[t.key]" />
        </span>
        <span class="q">{{ variant === 'grid' ? t.question : t.label }}</span>
      </button>
    </div>
  </section>
</template>

<style scoped>
.topics.grid {
  margin: 18px var(--as-gutter) 0;
}
.hd {
  margin: 0 0 12px;
  padding: 0 2px;
  font-size: 16px;
  font-weight: 800;
  color: var(--as-ink);
}
.topics.grid .row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.topics.strip .row {
  display: flex;
  flex-wrap: nowrap;
  gap: 8px;
  overflow-x: auto;
  padding: 0 var(--as-gutter);
  scrollbar-width: none;
  -webkit-overflow-scrolling: touch;
}
.topics.strip .row::-webkit-scrollbar {
  display: none;
}

.chip.grid {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-height: 72px;
  padding: 14px 12px;
  border: 0;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  text-align: left;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  font-family: inherit;
}
.chip.grid .ico {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 12px;
  display: grid;
  place-items: center;
}
.chip.grid .ico svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.chip.grid .q {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 700;
  line-height: 1.4;
  color: var(--as-ink);
  padding-top: 2px;
}
.chip.grid.green .ico { background: #ecfdf5; color: #059669; }
.chip.grid.blue .ico { background: #e8f3ff; color: #1677ff; }
.chip.grid.orange .ico { background: #fff4e8; color: #e67e22; }
.chip.grid.teal .ico { background: #e6faf6; color: #0d9488; }
.chip.grid.violet .ico { background: #f3e8ff; color: #7c3aed; }
.chip.grid.gray .ico { background: #f1f5f9; color: #64748b; }

.chip.strip {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  padding: 0 14px;
  border: 1px solid var(--as-line);
  border-radius: 999px;
  background: var(--as-card);
  color: var(--as-ink);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.chip.strip .ico {
  display: none;
}
.chip:active:not(:disabled) {
  transform: scale(0.98);
}
.chip:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
</style>
