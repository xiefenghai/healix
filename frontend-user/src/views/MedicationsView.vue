<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import MedBoxPanel from './medication/MedBoxPanel.vue'
import MedRecordPanel from './medication/MedRecordPanel.vue'
import MedTodayPanel from './medication/MedTodayPanel.vue'
import RecordPageShell from '../shared/RecordPageShell.vue'
import medArt from '../assets/images/record/med-art.png'
import leafArt from '../assets/images/record/leaf-art.png'

type Tab = 'today' | 'box' | 'record'
const TABS: { key: Tab; label: string }[] = [
  { key: 'today', label: '今日服药' },
  { key: 'box', label: '我的药箱' },
  { key: 'record', label: '服药记录' },
]

const route = useRoute()
const router = useRouter()
const tab = ref<Tab>(TABS.some((t) => t.key === route.query.tab) ? (route.query.tab as Tab) : 'today')
watch(tab, (t) => {
  void router.replace({ query: { ...route.query, tab: t === 'today' ? undefined : t } })
})
</script>

<template>
  <RecordPageShell
    title="用药管理"
    headline="记录用药"
    subtitle="关注服药情况，助力健康管理"
    :art-src="medArt"
    :deco-src="leafArt"
    :show-history="false"
    active-type="medication"
    @back="router.back()"
  >
    <template #nav-right>
      <button type="button" class="nav-text" @click="router.push('/medications/reminder')">提醒</button>
    </template>

    <div class="tabs">
      <button v-for="t in TABS" :key="t.key" type="button" :class="{ active: tab === t.key }" @click="tab = t.key">
        {{ t.label }}
      </button>
    </div>

    <div class="panel">
      <KeepAlive>
        <MedTodayPanel v-if="tab === 'today'" @go-box="tab = 'box'" />
        <MedBoxPanel v-else-if="tab === 'box'" />
        <MedRecordPanel v-else />
      </KeepAlive>
    </div>
  </RecordPageShell>
</template>

<style scoped>
.nav-text {
  min-width: 40px;
  height: 40px;
  border: 0;
  background: transparent;
  font-size: 14px;
  font-weight: 600;
  color: #1f2a37;
}
.tabs {
  display: flex;
  gap: 6px;
  margin: 0 0 4px;
  padding: 4px;
  border-radius: 999px;
  background: #f3faf7;
  border: 1px solid #e6eef5;
}
.tabs button {
  flex: 1;
  border: 0;
  background: transparent;
  color: var(--hx-muted);
  font-size: 14px;
  font-weight: 700;
  padding: 9px 4px;
  border-radius: 999px;
}
.tabs button.active {
  color: #fff;
  background: var(--hx-grad);
  box-shadow: 0 6px 14px rgba(35, 155, 114, 0.18);
}
.panel {
  margin-top: 8px;
}
.panel :deep(.page),
.panel :deep(.panel-root) {
  min-height: 0;
  background: transparent;
  padding-bottom: 0;
}
</style>
