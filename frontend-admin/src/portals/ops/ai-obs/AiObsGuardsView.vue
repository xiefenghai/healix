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
    const res = await api<{ data: any }>(`/api/ops/v1/ai-obs/guards?${q}`)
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
    <h2>安全拦截</h2>
    <ObsRangeBar v-model:from="from" v-model:to="to" :loading="loading" max-hint="最长 7 天" @search="load" />
    <el-alert v-if="data?.coverageNote" :title="data.coverageNote" type="warning" show-icon :closable="false" />
    <h3 class="mt">安全 / 权限事件</h3>
    <el-table v-loading="loading" :data="data?.securityEvents || []" size="small">
      <el-table-column prop="eventTime" label="时间" width="170" />
      <el-table-column prop="eventCategory" label="类别" width="140" />
      <el-table-column prop="eventCode" label="码" width="140" />
      <el-table-column prop="eventSummary" label="摘要" />
      <el-table-column prop="severity" label="级别" width="80" />
    </el-table>
    <el-empty v-if="!loading && !(data?.securityEvents?.length)" description="无安全事件（Guard 未接线时属正常）" />
    <h3 class="mt">技术错误明细</h3>
    <el-table :data="data?.technicalErrors || []" size="small">
      <el-table-column prop="occurredAt" label="时间" width="170" />
      <el-table-column prop="errorType" label="类型" width="120" />
      <el-table-column prop="errorCode" label="码" width="120" />
      <el-table-column prop="errorMessage" label="消息（已脱敏）" />
    </el-table>
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.mt { margin-top: 16px; }
</style>
