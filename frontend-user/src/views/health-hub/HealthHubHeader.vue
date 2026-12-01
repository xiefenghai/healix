<script setup lang="ts">
defineProps<{
  inCare: boolean
  patientName: string
}>()

const emit = defineEmits<{ (e: 'patient'): void }>()
</script>

<template>
  <header class="hh">
    <h1 class="title">我的健康</h1>
    <button type="button" class="patient-pill" @click="emit('patient')">
      <span class="nm">{{ patientName || '家庭成员' }}</span>
      <em class="st">{{ inCare ? '在管' : '自用' }}</em>
      <span class="chev" aria-hidden="true">▾</span>
    </button>
  </header>
</template>

<style scoped>
.hh {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  height: 48px;
  padding: 0 0 2px;
  box-sizing: border-box;
}
.title {
  margin: 0;
  font-size: 20px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: #102a43;
  line-height: 1.2;
  flex: none;
}
.patient-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  max-width: 62%;
  min-width: 0;
  height: 32px;
  padding: 0 10px 0 12px;
  border: 1px solid rgba(16, 42, 67, 0.08);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.72);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
  font-family: inherit;
  cursor: pointer;
  color: #102a43;
  -webkit-tap-highlight-color: transparent;
}
.nm {
  font-size: 12px;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.st {
  flex: none;
  font-style: normal;
  font-size: 10px;
  font-weight: 700;
  color: #239b72;
  background: #e8f6f1;
  padding: 1px 6px;
  border-radius: 999px;
}
.chev {
  flex: none;
  font-size: 10px;
  color: #94a3b8;
  line-height: 1;
}
</style>
