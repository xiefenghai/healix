<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../../../shared/http'
import ObsRangeBar from './ObsRangeBar.vue'
import { defaultRange, fmtNum } from './obsTime'

const r = defaultRange(24)
const from = ref(r.from)
const to = ref(r.to)
const loading = ref(false)
const data = ref<any>(null)

async function load() {
  loading.value = true
  try {
    const q = new URLSearchParams({ from: from.value, to: to.value })
    const res = await api<{ data: any }>(`/api/ops/v1/ai-obs/models?${q}`)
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
    <h2>模型分析</h2>
    <ObsRangeBar v-model:from="from" v-model:to="to" :loading="loading" max-hint="最长 7 天" @search="load" />
    <el-alert v-if="data?.note" :title="data.note" type="info" :closable="false" show-icon />
    <el-alert v-if="data?.coverageNote" class="mt" :title="data.coverageNote" type="warning" :closable="false" show-icon />
    <p class="meta">
      头表全量模型调用：{{ data?.headerModelCallSum ?? '—' }} ·
      Token 已知 in/out/total：{{ fmtNum(data?.tokenPromptKnown) }} /
      {{ fmtNum(data?.tokenCompletionKnown) }} / {{ fmtNum(data?.tokenTotalKnown) }}
      <span v-if="data?.tokenPartiallyMissing">（部分缺失）</span>
    </p>
    <el-table v-loading="loading" :data="data?.byModel || []" size="small" class="mt">
      <el-table-column prop="modelCode" label="模型" />
      <el-table-column prop="source" label="source" />
      <el-table-column prop="callCount" label="明细行数" />
      <el-table-column prop="okCount" label="OK" />
      <el-table-column prop="errorCount" label="错误" />
      <el-table-column label="promptΣ">
        <template #default="{ row }">{{ fmtNum(row.promptTokensSum) }}</template>
      </el-table-column>
      <el-table-column label="completionΣ">
        <template #default="{ row }">{{ fmtNum(row.completionTokensSum) }}</template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.mt { margin-top: 12px; }
.meta { font-size: 13px; color: var(--el-text-color-secondary); }
</style>
