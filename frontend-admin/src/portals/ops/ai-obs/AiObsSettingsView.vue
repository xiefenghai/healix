<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../../../shared/http'

const loading = ref(false)
const data = ref<any>(null)

async function load() {
  loading.value = true
  try {
    const res = await api<{ data: any }>('/api/ops/v1/ai-obs/settings')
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
  <div class="page" v-loading="loading">
    <h2>观测配置</h2>
    <el-alert v-if="data?.note" :title="data.note" type="info" show-icon :closable="false" />
    <el-descriptions v-if="data" :column="2" border size="small" class="mt">
      <el-descriptions-item label="采集开关">{{ data.collectionEnabled ? '开启' : '关闭' }}</el-descriptions-item>
      <el-descriptions-item label="运行状态">{{ data.collectionState }}</el-descriptions-item>
      <el-descriptions-item label="观测池">{{ data.poolCreated ? '已创建' : '未创建' }}</el-descriptions-item>
      <el-descriptions-item label="降级原因">{{ data.degradeReason || '—' }}</el-descriptions-item>
    </el-descriptions>
    <h3 class="mt">写入计数</h3>
    <pre class="box">{{ JSON.stringify(data?.writeCounters || {}, null, 2) }}</pre>
    <h3>内核队列 / 丢弃（进程内）</h3>
    <pre class="box">{{ JSON.stringify(data?.kernelCounters || {}, null, 2) }}</pre>
    <h3>维护任务（只读）</h3>
    <el-table :data="data?.maintenanceJobs || []" size="small">
      <el-table-column prop="jobCode" label="代码" min-width="180" />
      <el-table-column prop="displayName" label="名称" />
      <el-table-column label="启用" width="80">
        <template #default="{ row }">{{ row.enabled ? '是' : '否' }}</template>
      </el-table-column>
      <el-table-column prop="lastStatus" label="上次状态" width="100" />
      <el-table-column prop="lastMessage" label="消息" min-width="160" show-overflow-tooltip />
      <el-table-column prop="lastFireAt" label="上次执行" min-width="160" />
    </el-table>
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.mt { margin-top: 12px; }
.box {
  background: var(--el-fill-color-light);
  padding: 12px;
  border-radius: 6px;
  font-size: 12px;
  overflow: auto;
}
</style>
