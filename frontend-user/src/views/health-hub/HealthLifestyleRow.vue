<script setup lang="ts">
export type LifestyleItem = {
  key: string
  label: string
  to: string
  done?: boolean
  bg: string
  fg: string
}

defineProps<{
  items: LifestyleItem[]
  /** Care 才展示今日完成 */
  showToday?: boolean
  doneCount?: number
  totalCount?: number
  linkLabel?: string
}>()

const emit = defineEmits<{
  (e: 'more'): void
  (e: 'open', to: string): void
}>()
</script>

<template>
  <section class="sec">
    <div class="sec-hd">
      <div class="left">
        <h2>生活行为</h2>
        <span v-if="showToday" class="today">今日完成 {{ doneCount ?? 0 }}/{{ totalCount ?? items.length }}</span>
      </div>
      <button type="button" class="link" @click="emit('more')">{{ linkLabel || '全部记录 ›' }}</button>
    </div>
    <div class="row">
      <button
        v-for="it in items"
        :key="it.key"
        type="button"
        class="item"
        @click="emit('open', it.to)"
      >
        <span class="ico">
          <slot :name="`icon-${it.key}`" />
          <span v-if="showToday && it.done" class="tick" aria-label="已完成">✓</span>
        </span>
        <span class="lab">{{ it.label }}</span>
      </button>
    </div>
  </section>
</template>

<style scoped>
.sec {
  margin: 0 0 18px;
}
.sec-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin: 0 0 12px;
}
.left {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}
.sec-hd h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: #1f2a37;
}
.today {
  font-size: 12px;
  font-weight: 700;
  color: #239b72;
  white-space: nowrap;
}
.link {
  border: 0;
  background: transparent;
  padding: 0;
  font-size: 13px;
  font-weight: 600;
  color: #239b72;
  cursor: pointer;
  flex: none;
}
.row {
  display: flex;
  justify-content: space-between;
  gap: 6px;
}
.item {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  border: 0;
  background: transparent;
  padding: 0;
  cursor: pointer;
}
.ico {
  position: relative;
  width: 48px;
  height: 48px;
  border-radius: 14px;
  display: grid;
  place-items: center;
  background: transparent;
  overflow: visible;
}
.tick {
  position: absolute;
  right: -2px;
  bottom: -2px;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: #239b72;
  color: #fff;
  font-size: 10px;
  font-weight: 800;
  display: grid;
  place-items: center;
  border: 1.5px solid #fff;
}
.lab {
  font-size: 11px;
  font-weight: 700;
  color: #3d4f5f;
  text-align: center;
}
</style>
