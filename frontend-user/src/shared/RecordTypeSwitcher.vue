<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showConfirmDialog } from 'vant'
import {
  RECORD_TYPE_ITEMS,
  type RecordTypeItem,
  type RecordTypeKey,
} from './record-type-switcher'

/**
 * 记录类型快捷切换：仅做路由替换，不改动 patientStore.currentPatient，
 * 保证连续录入仍归属同一就诊人。
 */

const props = withDefaults(
  defineProps<{
    /** 显式指定当前类型；缺省则按路由自动识别 */
    active?: RecordTypeKey | null
    /** 表单已改未存：切换前确认 */
    isDirty?: boolean
  }>(),
  { active: null, isDirty: false },
)

const route = useRoute()
const router = useRouter()
const chipRefs = ref<Record<string, HTMLElement | null>>({})

const activeKey = computed<RecordTypeKey | null>(() => {
  if (props.active) return props.active
  const path = route.path
  const hit = RECORD_TYPE_ITEMS.find((it) => it.match.test(path))
  return hit?.key ?? null
})

function setChipRef(key: string, el: unknown) {
  chipRefs.value[key] = el instanceof HTMLElement ? el : null
}

function scrollActiveIntoView() {
  const key = activeKey.value
  if (!key) return
  const el = chipRefs.value[key]
  if (!el) return
  el.scrollIntoView({ behavior: 'smooth', inline: 'center', block: 'nearest' })
}

async function go(item: RecordTypeItem) {
  if (item.key === activeKey.value) {
    scrollActiveIntoView()
    return
  }

  if (props.isDirty) {
    try {
      await showConfirmDialog({
        title: '尚未保存',
        message: `当前录入内容尚未保存，确定切换至「${item.label}」记录吗？`,
        confirmButtonText: '确定切换',
        cancelButtonText: '继续编辑',
      })
    } catch {
      return
    }
  }

  // replace：避免记录页互相堆积历史；不触碰就诊人上下文
  void router.replace(item.path)
}

onMounted(() => {
  void nextTick(() => scrollActiveIntoView())
})

watch(activeKey, () => {
  void nextTick(() => scrollActiveIntoView())
})
</script>

<template>
  <div class="rts" aria-label="记录类型快捷切换">
    <div class="rts-scroll" role="tablist">
      <button
        v-for="item in RECORD_TYPE_ITEMS"
        :key="item.key"
        :ref="(el) => setChipRef(item.key, el)"
        type="button"
        class="rts-chip"
        :class="{ on: activeKey === item.key }"
        role="tab"
        :aria-selected="activeKey === item.key"
        @click="go(item)"
      >
        {{ item.label }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.rts {
  position: relative;
  margin: 0 0 10px;
  background: #f7f9fa;
  box-sizing: border-box;
}
.rts::after {
  content: '';
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  width: 24px;
  pointer-events: none;
  z-index: 2;
  background: linear-gradient(to right, rgba(247, 249, 250, 0), #f7f9fa 88%);
}
.rts-scroll {
  display: flex;
  flex-wrap: nowrap;
  gap: 8px;
  padding: 8px 28px 8px 16px;
  overflow-x: auto;
  overflow-y: hidden;
  white-space: nowrap;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
  -ms-overflow-style: none;
}
.rts-scroll::-webkit-scrollbar {
  display: none;
  width: 0;
  height: 0;
}
.rts-chip {
  flex: none;
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  padding: 5px 14px;
  background: #fff;
  color: #475569;
  font-size: 13px;
  font-weight: 600;
  font-family: inherit;
  line-height: 1.25;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  transition:
    background 0.15s ease,
    color 0.15s ease,
    border-color 0.15s ease;
}
.rts-chip.on {
  background: #239b72;
  border-color: #239b72;
  color: #fff;
  font-weight: 700;
}
.rts-chip:active:not(.on) {
  background: #f1f5f9;
}
</style>
