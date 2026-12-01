<script setup lang="ts">
export type ArchiveItem = {
  key: string
  label: string
  to?: string
  action?: 'device'
}

defineProps<{
  items: ArchiveItem[]
}>()

const emit = defineEmits<{
  (e: 'more'): void
  (e: 'open', item: ArchiveItem): void
}>()
</script>

<template>
  <section class="sec">
    <div class="sec-hd">
      <h2>健康档案</h2>
      <button type="button" class="link" @click="emit('more')">查看全部 ›</button>
    </div>
    <div class="row">
      <button
        v-for="it in items"
        :key="it.key"
        type="button"
        class="item"
        @click="emit('open', it)"
      >
        <span class="ico" :class="it.key">
          <slot :name="`icon-${it.key}`" />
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
  margin: 0 0 12px;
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
.row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  padding: 14px 10px;
  border-radius: 16px;
  background: #fff;
  border: 1px solid #e6eef5;
}
.item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  border: 0;
  background: transparent;
  padding: 0;
  cursor: pointer;
}
.ico {
  width: 44px;
  height: 44px;
  border-radius: 14px;
  display: grid;
  place-items: center;
  background: #e8f7f1;
  color: #239b72;
}
.ico.exam {
  background: #eaf2ff;
  color: #3b82f6;
}
.ico.followup {
  background: #fff4e8;
  color: #e58e26;
}
.ico.device {
  background: #eef2f6;
  color: #627d98;
}
.lab {
  font-size: 11px;
  font-weight: 700;
  color: #3d4f5f;
  text-align: center;
  line-height: 1.25;
}
</style>
