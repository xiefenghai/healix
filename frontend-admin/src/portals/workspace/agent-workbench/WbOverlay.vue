<script setup lang="ts">
import { nextTick, onMounted, ref, useId, watch } from 'vue'
import WbIcon from './WbIcon.vue'

const props = withDefaults(defineProps<{ open: boolean; title: string; desc?: string; side?: boolean }>(), {
  desc: '',
  side: false,
})
const emit = defineEmits<{ close: [] }>()

const dialogRef = ref<HTMLDialogElement | null>(null)
const titleId = useId()

async function sync(open: boolean) {
  await nextTick()
  const el = dialogRef.value
  if (!el) return
  if (open && !el.open) el.showModal()
  if (!open && el.open) el.close()
}

watch(() => props.open, sync)
onMounted(() => sync(props.open))

function onBackdrop(e: MouseEvent) {
  if (e.target === dialogRef.value) emit('close')
}
</script>

<template>
  <dialog
    ref="dialogRef"
    class="ov"
    :class="{ 'is-side': side }"
    :aria-labelledby="titleId"
    @cancel.prevent="emit('close')"
    @click="onBackdrop"
  >
    <div v-if="open" class="ov-panel">
      <header class="ov-head">
        <div>
          <h2 :id="titleId">{{ title }}</h2>
          <p v-if="desc">{{ desc }}</p>
        </div>
        <button type="button" class="ov-close" aria-label="关闭" @click="emit('close')">
          <WbIcon name="close" :size="16" />
        </button>
      </header>
      <div class="ov-body"><slot /></div>
      <footer v-if="$slots.footer" class="ov-foot"><slot name="footer" /></footer>
    </div>
  </dialog>
</template>

<style scoped>
.ov {
  width: min(460px, calc(100vw - 32px));
  max-height: calc(100vh - 48px);
  padding: 0;
  border: 1px solid var(--wb-line);
  border-radius: 16px;
  background: #fff;
  color: var(--wb-ink);
  box-shadow: 0 20px 48px rgba(15, 23, 42, 0.16);
  overflow: hidden;
}

.ov::backdrop {
  background: rgba(15, 23, 42, 0.32);
}

.ov[open] {
  display: flex;
  animation: ov-in 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}

.ov.is-side {
  width: min(440px, 100vw);
  height: 100vh;
  max-width: none;
  max-height: none;
  margin: 0 0 0 auto;
  border-width: 0 0 0 1px;
  border-radius: 0;
}

.ov.is-side[open] {
  animation-name: ov-side;
}

@keyframes ov-in {
  from { opacity: 0; transform: translateY(8px); }
}

@keyframes ov-side {
  from { transform: translateX(32px); opacity: 0; }
}

.ov-panel {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.ov-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 18px 20px 12px;
}

.ov-head h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
}

.ov-head p {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--wb-mute);
}

.ov-close {
  width: 30px;
  height: 30px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--wb-sub);
  cursor: pointer;
}

.ov-close:hover {
  background: #f1f4f8;
}

.ov-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 4px 20px 20px;
}

.ov-foot {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  padding: 12px 20px;
  border-top: 1px solid var(--wb-line);
}

@media (prefers-reduced-motion: reduce) {
  .ov[open] {
    animation: none;
  }
}
</style>
