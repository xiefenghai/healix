<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

export interface PatientsFilterOption {
  value: string
  label: string
}

const props = withDefaults(
  defineProps<{
    modelValue: string
    options: PatientsFilterOption[]
    placeholder: string
    ariaLabel: string
    disabled?: boolean
  }>(),
  { disabled: false },
)

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()

const rootRef = ref<HTMLElement | null>(null)
const open = ref(false)
const alignEnd = ref(false)

// 空值代表「全部」，其余选项视为筛选已生效
const active = computed(() => !props.disabled && props.modelValue !== '')

const selectedLabel = computed(() => {
  const hit = props.options.find((opt) => opt.value === props.modelValue)
  return hit?.label || props.placeholder
})

function close() {
  open.value = false
}

function placePanel() {
  const root = rootRef.value
  if (!root) return
  const rect = root.getBoundingClientRect()
  alignEnd.value = rect.left + 196 > window.innerWidth - 12
}

function toggle() {
  if (props.disabled) return
  open.value = !open.value
  if (open.value) placePanel()
}

function choose(value: string) {
  emit('update:modelValue', value)
  close()
}

function onDocPointer(event: MouseEvent) {
  if (!open.value) return
  const root = rootRef.value
  if (root && event.target instanceof Node && root.contains(event.target)) return
  close()
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && open.value) {
    event.stopPropagation()
    close()
  }
}

watch(
  () => props.disabled,
  (disabled) => {
    if (disabled) close()
  },
)

onMounted(() => {
  document.addEventListener('click', onDocPointer)
  document.addEventListener('keydown', onKeydown)
  window.addEventListener('resize', placePanel)
})

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocPointer)
  document.removeEventListener('keydown', onKeydown)
  window.removeEventListener('resize', placePanel)
})
</script>

<template>
  <div
    ref="rootRef"
    class="filter-select"
    :class="{ open, active, disabled, 'align-end': alignEnd }"
    @click.stop
  >
    <button
      type="button"
      class="filter-select-btn"
      :disabled="disabled"
      :aria-label="ariaLabel"
      :aria-expanded="open"
      aria-haspopup="listbox"
      @click="toggle"
    >
      <span>{{ selectedLabel }}</span>
      <svg class="filter-select-caret" viewBox="0 0 16 16" fill="none" aria-hidden="true">
        <path d="M4 6.2L8 10l4-3.8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
      </svg>
    </button>
    <div v-if="open" class="filter-select-panel" role="listbox" :aria-label="ariaLabel">
      <button
        v-for="opt in options"
        :key="opt.value || 'all'"
        type="button"
        class="filter-select-option"
        :class="{ on: opt.value === modelValue }"
        role="option"
        :aria-selected="opt.value === modelValue"
        @click="choose(opt.value)"
      >
        <span>{{ opt.label }}</span>
        <svg v-if="opt.value === modelValue" class="filter-select-check" viewBox="0 0 16 16" fill="none" aria-hidden="true">
          <path d="M3.5 8.2l3 3 6-6.4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
      </button>
    </div>
  </div>
</template>

<style scoped>
.filter-select {
  position: relative;
  flex: none;
}

.filter-select-btn {
  display: inline-flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 118px;
  height: 38px;
  padding: 0 12px;
  border: 1px solid #d9e4f2;
  border-radius: 12px;
  background: #ffffff;
  color: #1e293b;
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}

.filter-select-btn span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.filter-select-caret {
  width: 14px;
  height: 14px;
  flex: none;
  color: #94a3b8;
}

.filter-select.active .filter-select-btn {
  border-color: #bfdbfe;
  background: #eff6ff;
  color: #2563eb;
}

.filter-select.active .filter-select-caret {
  color: #2563eb;
}

.filter-select.open .filter-select-btn {
  border-color: #3b82f6;
  box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.16);
}

.filter-select.open .filter-select-caret {
  color: #3b82f6;
  transform: rotate(180deg);
}

.filter-select-btn:disabled {
  color: #94a3b8;
  background: #f8fafc;
  cursor: not-allowed;
}

.filter-select-btn:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.filter-select-panel {
  position: absolute;
  top: calc(100% + 6px);
  left: 0;
  z-index: 50;
  min-width: 196px;
  max-height: 260px;
  overflow-y: auto;
  padding: 6px;
  border: 1px solid #e2e8f0;
  border-radius: 14px;
  background: #ffffff;
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.1);
  scrollbar-width: thin;
  scrollbar-color: #cbd5e1 transparent;
}

.filter-select.align-end .filter-select-panel {
  left: auto;
  right: 0;
}

.filter-select-panel::-webkit-scrollbar {
  width: 8px;
}

.filter-select-panel::-webkit-scrollbar-thumb {
  border-radius: 999px;
  background: #cbd5e1;
}

.filter-select-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  height: 36px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #1e293b;
  font: inherit;
  font-size: 13.5px;
  text-align: left;
  cursor: pointer;
}

.filter-select-option:hover {
  background: #f8fafc;
}

.filter-select-option.on {
  background: #eff6ff;
  color: #2563eb;
  font-weight: 650;
}

.filter-select-option:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: -2px;
}

.filter-select-check {
  width: 14px;
  height: 14px;
  flex: none;
  color: #2563eb;
}
</style>
