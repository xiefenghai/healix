<script setup lang="ts">
import RecordIcon from '../../shared/RecordIcon.vue'
import type { RecordIconName } from '../../shared/RecordIcon.vue'

export type RecentItem = {
  key: string
  title: string
  time: string
  value: string
  to: string
}

defineProps<{
  items: RecentItem[]
}>()

const emit = defineEmits<{
  (e: 'more'): void
  (e: 'open', to: string): void
}>()

function iconOf(it: RecentItem): RecordIconName {
  const to = String(it.to || '')
  if (to.includes('/bp')) return 'blood-pressure'
  if (to.includes('/glucose')) return 'blood-glucose'
  if (to.includes('/sleep')) return 'sleep'
  if (to.includes('/diet')) return 'diet'
  if (to.includes('/water')) return 'water'
  if (to.includes('/exercise')) return 'exercise'
  if (to.includes('/mood')) return 'mood'
  return 'weight'
}
</script>

<template>
  <section class="sec">
    <div class="sec-hd">
      <h2>最近健康记录</h2>
      <button type="button" class="link" @click="emit('more')">全部记录 ›</button>
    </div>
    <div v-if="items.length" class="list">
      <button
        v-for="it in items"
        :key="it.key"
        type="button"
        class="row"
        @click="emit('open', it.to)"
      >
        <span class="ico" aria-hidden="true">
          <RecordIcon :name="iconOf(it)" :size="36" />
        </span>
        <span class="mid">
          <strong>{{ it.title }}</strong>
          <em>{{ it.time }}</em>
        </span>
        <span class="val">{{ it.value }}</span>
      </button>
    </div>
    <p v-else class="empty">暂无最近记录，去记一笔吧</p>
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
  margin: 0 0 10px;
}
.sec-hd h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: #1f2a37;
}
.link {
  border: 0;
  background: transparent;
  padding: 0;
  font-size: 13px;
  font-weight: 600;
  color: #239b72;
  cursor: pointer;
}
.list {
  border-radius: 16px;
  background: #fff;
  border: 1px solid #e6eef5;
  overflow: hidden;
}
.row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 12px 14px;
  border: 0;
  border-bottom: 1px solid #eef2f6;
  background: #fff;
  text-align: left;
  cursor: pointer;
}
.row:last-child {
  border-bottom: 0;
}
.ico {
  flex: none;
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  background: transparent;
}
.mid {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.mid strong {
  font-size: 14px;
  font-weight: 700;
  color: #1f2a37;
}
.mid em {
  font-style: normal;
  font-size: 12px;
  color: #627d98;
}
.val {
  flex: none;
  font-size: 14px;
  font-weight: 800;
  color: #1f2a37;
}
.empty {
  margin: 0;
  padding: 16px;
  border-radius: 16px;
  background: #fff;
  border: 1px dashed #d5dee4;
  text-align: center;
  font-size: 13px;
  color: #627d98;
}
</style>
