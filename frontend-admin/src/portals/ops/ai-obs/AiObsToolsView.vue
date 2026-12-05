<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../../../shared/http'
import ObsRangeBar from './ObsRangeBar.vue'
import { defaultRange } from './obsTime'

const r = defaultRange(24)
const from = ref(r.from)
const to = ref(r.to)
const loading = ref(false)
const data = ref<any>(null)

async function load() {
  loading.value = true
  try {
    const q = new URLSearchParams({ from: from.value, to: to.value })
    const res = await api<{ data: any }>(`/api/ops/v1/ai-obs/tools?${q}`)
    data.value = res.data
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>

<template>
  <div class="page">
    <h2>Tool 分析</h2>
    <ObsRangeBar v-model:from="from" v-model:to="to" :loading="loading" max-hint="最长 7 天" @search="load" />
    <el-alert v-if="data?.note" :title="data.note" type="info" :closable="false" show-icon />
    <el-alert v-if="data?.coverageNote" class="mt" :title="data.coverageNote" type="warning" :closable="false" show-icon />
    <p class="meta">头表全量 Tool 调用合计：{{ data?.headerToolCallSum ?? '—' }}</p>
    <el-table v-loading="loading" :data="data?.byTool || []" size="small" class="mt">
      <el-table-column prop="toolCode" label="Tool" />
      <el-table-column prop="callCount" label="明细行数" />
      <el-table-column prop="okCount" label="OK" />
      <el-table-column prop="failedCount" label="失败" />
      <el-table-column prop="rejectedCount" label="拒绝" />
      <el-table-column label="均耗时">
        <template #default="{ row }">{{ row.avgDurationMs != null ? row.avgDurationMs.toFixed(0) : '—' }}</template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.mt { margin-top: 12px; }
.meta { font-size: 13px; color: var(--el-text-color-secondary); }
</style>
