<script setup lang="ts">
import RecordIcon, { type RecordIconName } from '../RecordIcon.vue'
import { ASSISTANT_TOPICS, topicCopy, type AssistantTopic } from './assistant-topics'

const props = withDefaults(
  defineProps<{
    /** grid：首页 2×3；strip：对话页横滑 */
    variant?: 'grid' | 'strip'
    disabled?: boolean
    /** 入组态；false 时 GOAL 文案切未入组版 */
    inCare?: boolean | null
  }>(),
  { variant: 'grid', disabled: false, inCare: null },
)

const emit = defineEmits<{ (e: 'select', topic: AssistantTopic): void }>()

/** 与首页「记录入口」同源的切图（运动 / 饮食） */
const RECORD_ICONS: Partial<Record<AssistantTopic, RecordIconName>> = {
  EXERCISE: 'exercise',
  DIET: 'diet',
}

/** 其余主题仍用轻量内联 SVG */
const ICONS: Partial<Record<AssistantTopic, string>> = {
  CAPABILITY:
    '<path d="M12 3.5l1.6 4.2H18l-3.5 2.7 1.3 4.3L12 12.7 8.2 14.7l1.3-4.3L6 7.7h4.4z" fill="currentColor" stroke="none"/>' +
    '<path d="M5 19.2h14" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/>',
  STATUS:
    '<rect x="4" y="13" width="3.6" height="7" rx="1.2" fill="currentColor" stroke="none"/>' +
    '<rect x="10.2" y="9" width="3.6" height="11" rx="1.2" fill="currentColor" stroke="none"/>' +
    '<rect x="16.4" y="5" width="3.6" height="15" rx="1.2" fill="currentColor" stroke="none"/>',
  GOAL:
    '<circle cx="12" cy="12" r="8" fill="none" stroke="currentColor" stroke-width="1.8"/>' +
    '<circle cx="12" cy="12" r="4.6" fill="none" stroke="currentColor" stroke-width="1.8"/>' +
    '<circle cx="12" cy="12" r="1.6" fill="currentColor" stroke="none"/>',
  SLEEP:
    '<path d="M19.4 13.1A7.2 7.2 0 019.8 4.9 6.4 6.4 0 1019.4 13.1z" fill="currentColor" stroke="none"/>' +
    '<path d="M15.1 6.1l.85.28.28.85.28-.85.85-.28-.85-.28-.28-.85-.28.85z" fill="currentColor" stroke="none"/>' +
    '<path d="M18.2 9l.55.18.18.55.18-.55.55-.18-.55-.18-.18-.55-.18.55z" fill="currentColor" stroke="none"/>',
  /** 与首页「记录入口」标题 icon 同源：2×2 圆点宫格 */
  OTHER:
    '<circle cx="8.2" cy="8.2" r="2.35" fill="currentColor" stroke="none"/>' +
    '<circle cx="15.8" cy="8.2" r="2.35" fill="currentColor" stroke="none"/>' +
    '<circle cx="8.2" cy="15.8" r="2.35" fill="currentColor" stroke="none"/>' +
    '<circle cx="15.8" cy="15.8" r="2.35" fill="currentColor" stroke="none"/>',
}

function copyOf(key: AssistantTopic) {
  const t = ASSISTANT_TOPICS.find((x) => x.key === key)!
  return topicCopy(t, props.inCare)
}

function recordIconOf(key: AssistantTopic): RecordIconName | null {
  return RECORD_ICONS[key] ?? null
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
        <span class="ico" :class="{ record: !!recordIconOf(t.key) }" aria-hidden="true">
          <RecordIcon v-if="recordIconOf(t.key)" :name="recordIconOf(t.key)!" :size="36" />
          <svg v-else-if="ICONS[t.key]" viewBox="0 0 24 24" v-html="ICONS[t.key]" />
        </span>
        <span v-if="variant === 'grid'" class="copy">
          <b>{{ copyOf(t.key).question }}</b>
          <em>{{ copyOf(t.key).hint }}</em>
        </span>
        <span v-else class="q">{{ t.label }}</span>
        <span v-if="variant === 'grid'" class="chev" aria-hidden="true">›</span>
      </button>
    </div>
  </section>
</template>

<style scoped>
.topics.grid {
  margin: 16px var(--as-gutter) 0;
  width: auto;
  max-width: 100%;
  box-sizing: border-box;
  overflow: hidden;
}
.hd {
  margin: 0 0 12px;
  padding: 0 2px;
  font-size: 16px;
  font-weight: 800;
  color: #102a43;
}
.topics.grid .row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  grid-auto-rows: 1fr;
  align-items: stretch;
  gap: 12px;
  width: 100%;
  box-sizing: border-box;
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
  align-items: center;
  gap: 8px;
  min-width: 0;
  width: 100%;
  height: 100%;
  min-height: 72px;
  padding: 12px;
  box-sizing: border-box;
  overflow: hidden;
  border: 0;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 2px 10px rgba(16, 42, 67, 0.03);
  text-align: left;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  font-family: inherit;
}
.chip.grid .ico {
  flex: none;
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  display: grid;
  place-items: center;
}
.chip.grid .ico.record {
  /* RecordIcon 自带圆角色底，避免叠双层底板 */
  background: transparent;
  border-radius: 0;
  overflow: visible;
}
.chip.grid .ico svg {
  width: 20px;
  height: 20px;
}
.chip.grid .ico.record :deep(.record-icon) {
  width: 36px;
  height: 36px;
}
.chip.grid .copy {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
  white-space: normal;
}
.chip.grid .copy b {
  font-size: 13px;
  font-weight: 800;
  color: #102a43;
  letter-spacing: -0.2px;
  line-height: 1.35;
  white-space: normal;
  overflow: hidden;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  word-break: break-word;
}
.chip.grid .copy em {
  font-style: normal;
  font-size: 11px;
  line-height: 1.35;
  color: #829ab1;
  overflow: hidden;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 1;
  white-space: normal;
  word-break: break-word;
}
.chip.grid .chev {
  flex: none;
  flex-shrink: 0;
  align-self: center;
  color: #3b82f6;
  font-size: 14px;
  font-weight: 500;
  line-height: 1;
  opacity: 0.85;
}
.chip.grid.green .ico { background: #e6f7f1; color: #239b72; }
.chip.grid.mint .ico { background: #e8f6f1; color: #239b72; }
.chip.grid.blue .ico { background: #ebf4fc; color: #3b82f6; }
.chip.grid.orange .ico { background: #fef4e8; color: #e58e26; }
.chip.grid.violet .ico { background: #f0eefe; color: #7c3aed; }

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
