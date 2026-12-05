<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '../../../shared/http'
import ObsRangeBar from './ObsRangeBar.vue'
import { defaultRange } from './obsTime'

interface Item {
  traceId: string
  startTime: string
  tenantId: string
  agentType: string
  status: string
  durationMs: number
  detailSampled: boolean
  errorCode?: string | null
  modelCallCount: number
  toolCallCount: number
}

const route = useRoute()
const router = useRouter()
const r = defaultRange(24)
const from = ref((route.query.from as string) || r.from)
const to = ref((route.query.to as string) || r.to)
const traceId = ref((route.query.traceId as string) || '')
const tenantId = ref('')
const agentType = ref('')
const status = ref((route.query.status as string) || '')
const hasError = ref<boolean | ''>('')
const loading = ref(false)
const items = ref<Item[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)

async function load() {
  loading.value = true
  try {
    const q = new URLSearchParams({
      from: from.value,
      to: to.value,
      page: String(page.value),
      pageSize: String(pageSize.value),
    })
    if (traceId.value) q.set('traceId', traceId.value)
    if (tenantId.value) q.set('tenantId', tenantId.value)
    if (agentType.value) q.set('agentType', agentType.value)
    if (status.value) q.set('status', status.value)
    if (hasError.value !== '') q.set('hasError', String(hasError.value))
    const res = await api<{ data: { items: Item[]; total: number; pageSize: number } }>(
      `/api/ops/v1/ai-obs/traces?${q}`,
    )
    items.value = res.data.items
    total.value = res.data.total
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
  } finally {
    loading.value = false
  }
}

function open(row: Item) {
  router.push(`/ops/ai-obs/traces/${row.traceId}`)
}

onMounted(load)
</script>

<template>
  <div class="page">
    <h2>链路追踪</h2>
    <ObsRangeBar v-model:from="from" v-model:to="to" :loading="loading" max-hint="最长 7 天；pageSize≤100" @search="() => { page = 1; load() }" />
    <div class="filters">
      <el-input v-model="traceId" placeholder="Trace ID" clearable style="width: 220px" />
      <el-input v-model="tenantId" placeholder="Tenant ID" clearable style="width: 160px" />
      <el-select v-model="agentType" clearable placeholder="Agent" style="width: 140px">
        <el-option label="PATIENT" value="PATIENT" />
        <el-option label="CARE_COPILOT" value="CARE_COPILOT" />
      </el-select>
      <el-select v-model="status" clearable placeholder="状态" style="width: 140px">
        <el-option v-for="s in ['SUCCESS','FAILED','BLOCKED','DEGRADED','ABORTED']" :key="s" :label="s" :value="s" />
      </el-select>
      <el-select v-model="hasError" clearable placeholder="含错误" style="width: 120px">
        <el-option label="是" :value="true" />
        <el-option label="否" :value="false" />
      </el-select>
      <el-button type="primary" @click="() => { page = 1; load() }">筛选</el-button>
    </div>
    <el-table v-loading="loading" :data="items" size="small" @row-click="open">
      <el-table-column prop="startTime" label="开始" min-width="160" />
      <el-table-column prop="traceId" label="Trace" min-width="200" show-overflow-tooltip />
      <el-table-column prop="tenantId" label="租户" min-width="120" />
      <el-table-column prop="agentType" label="Agent" width="120" />
      <el-table-column prop="status" label="状态" width="100" />
      <el-table-column prop="durationMs" label="耗时ms" width="90" />
      <el-table-column label="明细" width="80">
        <template #default="{ row }">{{ row.detailSampled ? '已采样' : '未采样' }}</template>
      </el-table-column>
      <el-table-column label="M/T" width="80">
        <template #default="{ row }">{{ row.modelCallCount }}/{{ row.toolCallCount }}</template>
      </el-table-column>
    </el-table>
    <el-pagination
      class="pager"
      layout="total, prev, pager, next"
      :total="total"
      v-model:current-page="page"
      :page-size="pageSize"
      @current-change="load"
    />
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.filters { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.pager { margin-top: 12px; justify-content: flex-end; }
:deep(.el-table__row) { cursor: pointer; }
</style>
