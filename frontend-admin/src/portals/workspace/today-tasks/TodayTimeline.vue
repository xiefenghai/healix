<script setup lang="ts">
import { CATEGORY_COLOR, clock, type TodayActivity } from './today-tasks'

defineProps<{ items: TodayActivity[]; full?: boolean }>()
const emit = defineEmits<{ open: [item: TodayActivity] }>()
</script>

<template>
  <div class="timeline" :class="{ full }">
    <button
      v-for="item in items"
      :key="item.id"
      type="button"
      class="ev"
      :style="{ '--c': CATEGORY_COLOR[item.category] || CATEGORY_COLOR.other }"
      @click="emit('open', item)"
    >
      <time :datetime="item.at">{{ clock(item.at) }}</time>
      <span class="body">
        <b>{{ item.peopleName }}</b>{{ ' ' }}
        <span v-if="full" class="tt-type" :class="item.category">{{ item.label }}</span>
        <span v-else class="k">{{ item.kind === 'CHAT' ? '回复消息' : item.label }}</span>
        <span class="p">{{ item.summary }}</span>
      </span>
    </button>
  </div>
</template>

<style scoped>
.ev {
  position: relative;
  display: grid;
  grid-template-columns: 40px minmax(0, 1fr);
  gap: 22px;
  width: 100%;
  border: 0;
  background: none;
  text-align: left;
  padding: 0 0 12px;
  font: inherit;
  color: inherit;
  cursor: pointer;
}
.ev::before {
  content: '';
  position: absolute;
  left: 50px;
  top: 12px;
  bottom: -6px;
  width: 1.5px;
  background: #dfe6ef;
}
.ev::after {
  content: '';
  position: absolute;
  left: 46px;
  top: 5px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--c);
  box-shadow: 0 0 0 3px #fff, 0 0 0 4.5px #e6edf6;
  transform: translateX(0.5px);
}
.ev:last-child { padding-bottom: 4px; }
.ev:last-child::before { display: none; }
time { font-size: 12px; color: #5b6b80; font-variant-numeric: tabular-nums; line-height: 17px; }
.body { min-width: 0; line-height: 17px; }
b { font-weight: 600; font-size: 13px; }
.k { font-size: 13px; color: #334155; }
.p { display: block; margin-top: 2px; font-size: 12px; color: #5b6b80; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.ev:hover b { color: #1e63d9; }
.ev:focus-visible { outline: 2px solid #2c7ef8; outline-offset: 2px; border-radius: 4px; }

.full .ev { grid-template-columns: 56px minmax(0, 1fr); gap: 26px; padding-bottom: 16px; }
.full .ev:last-child { padding-bottom: 8px; }
.full .ev::before { left: 68px; top: 14px; }
.full .ev::after { left: 64px; top: 7px; }
.full time, .full .body { line-height: 22px; }
.full time { font-size: 13px; }
.full b { font-size: 14px; }
.full .tt-type { margin-left: 4px; }
.full .p { font-size: 13px; white-space: normal; margin-top: 4px; line-height: 1.5; color: #475569; }
</style>
