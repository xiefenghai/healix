<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '../../../shared/http'
import { fmtNum } from './obsTime'

const route = useRoute()
const router = useRouter()
const loading = ref(false)
const data = ref<any>(null)
const stages = ref<any>(null)
const stageDetail = ref<any>(null)
const stageLoading = ref(false)
const activeStageId = ref<string | null>(null)

const prettyInput = computed(() => formatJson(stageDetail.value?.inputPayload))
const prettyOutput = computed(() => formatJson(stageDetail.value?.outputPayload))
const hasStages = computed(() => (stages.value?.stages?.length || 0) > 0)

function formatJson(raw: string | null | undefined): string {
  if (raw == null || raw === '') return '—'
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
}

async function load() {
  loading.value = true
  try {
    const id = String(route.params.traceId)
    const [traceRes, stageRes] = await Promise.all([
      api<{ data: any }>(`/api/ops/v1/ai-obs/traces/${encodeURIComponent(id)}`).catch(() => ({ data: null })),
      api<{ data: any }>(`/api/ops/v1/ai-obs/traces/${encodeURIComponent(id)}/stages`),
    ])
    data.value = (traceRes as any).data
    stages.value = stageRes.data
    if (!data.value && !(stages.value?.stages?.length)) {
      ElMessage.error('Trace 与节点 I/O 均不可用')
    }
    await nextTick()
    const first = stages.value?.stages?.[0]
    if (first?.spanId) {
      await openStage(first.spanId)
    }
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
    data.value = null
    stages.value = null
  } finally {
    loading.value = false
  }
}

async function openStage(spanId: string) {
  activeStageId.value = spanId
  stageLoading.value = true
  stageDetail.value = null
  try {
    const id = String(route.params.traceId)
    const res = await api<{ data: any }>(
      `/api/ops/v1/ai-obs/traces/${encodeURIComponent(id)}/stages/${encodeURIComponent(spanId)}`,
    )
    stageDetail.value = res.data
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '节点详情加载失败')
  } finally {
    stageLoading.value = false
  }
}

async function copyText(text: string, label: string) {
  try {
    await navigator.clipboard.writeText(text || '')
    ElMessage.success(`已复制${label}`)
  } catch {
    ElMessage.error('复制失败')
  }
}

onMounted(load)
</script>

<template>
  <div class="page" v-loading="loading">
    <el-button text type="primary" @click="router.push('/ops/ai-obs/traces')">← 返回列表</el-button>
    <h2>链路详情</h2>
    <el-alert
      title="完整输入/输出在下方「节点时间线」。点某一行查看该节点 Input/Output JSON。上面的 Span/Model Tab 不含正文。"
      type="success"
      show-icon
      :closable="false"
      class="mt"
    />
    <el-alert v-if="data?.detailNote" :title="data.detailNote" type="info" show-icon :closable="false" class="mt" />
    <template v-if="data?.header">
      <el-descriptions :column="3" border size="small" class="mt">
        <el-descriptions-item label="Trace">{{ data.header.traceId }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ data.header.status }}</el-descriptions-item>
        <el-descriptions-item label="Agent">{{ data.header.agentType }}</el-descriptions-item>
        <el-descriptions-item label="租户">{{ data.header.tenantId }}</el-descriptions-item>
        <el-descriptions-item label="耗时ms">{{ data.header.durationMs }}</el-descriptions-item>
        <el-descriptions-item label="明细采样">{{ data.header.detailSampled ? '是' : '否' }}</el-descriptions-item>
        <el-descriptions-item label="Token">
          in {{ fmtNum(data.header.tokenPrompt) }} / out {{ fmtNum(data.header.tokenCompletion) }} /
          total {{ fmtNum(data.header.tokenTotal) }}
        </el-descriptions-item>
        <el-descriptions-item label="模型/Tool 计数">
          {{ data.header.modelCallCount }} / {{ data.header.toolCallCount }}
        </el-descriptions-item>
        <el-descriptions-item label="错误">{{ data.header.errorCode || '—' }} {{ data.header.errorMessage || '' }}</el-descriptions-item>
      </el-descriptions>
    </template>
    <el-alert
      v-else-if="stages"
      title="Trace 头信息不可用；下方仍展示节点真实 I/O（若有）"
      type="warning"
      show-icon
      :closable="false"
      class="mt"
    />

    <h3 class="mt">节点时间线（真实 I/O）· {{ stages?.stageCount || 0 }} 步</h3>
    <el-alert
      v-if="stages?.note"
      :title="stages.note"
      type="info"
      show-icon
      :closable="false"
      class="mb"
    />
    <el-empty
      v-if="!hasStages && !loading"
      description="无节点 I/O。请确认后端 healix.obs.stage-io.capture-level=REDACTED_DETAIL 且已重启，并用新请求的 TraceId。"
    />
    <el-table
      v-else
      :data="stages?.stages || []"
      size="small"
      highlight-current-row
      :current-row-key="activeStageId || undefined"
      row-key="spanId"
      @row-click="(row: any) => openStage(row.spanId)"
    >
      <el-table-column prop="stage" label="节点" width="140" />
      <el-table-column prop="status" label="状态" width="110" />
      <el-table-column prop="reasonCode" label="原因码" width="160" />
      <el-table-column prop="durationMs" label="耗时ms" width="90" />
      <el-table-column prop="captureStatus" label="采集" width="110" />
      <el-table-column prop="redactionStatus" label="脱敏" width="120" />
      <el-table-column prop="inputSummary" label="Input 摘要" show-overflow-tooltip />
      <el-table-column prop="outputSummary" label="Output 摘要" show-overflow-tooltip />
    </el-table>

    <div v-loading="stageLoading" class="stage-detail mt" v-if="activeStageId">
      <div class="stage-head">
        <h3>节点完整 I/O · {{ stageDetail?.meta?.stage || activeStageId }}</h3>
        <div class="actions">
          <el-button size="small" type="primary" @click="copyText(prettyInput, 'Input')">复制 Input</el-button>
          <el-button size="small" type="primary" @click="copyText(prettyOutput, 'Output')">复制 Output</el-button>
        </div>
      </div>
      <el-descriptions v-if="stageDetail?.meta" :column="3" border size="small">
        <el-descriptions-item label="spanId">{{ stageDetail.meta.spanId }}</el-descriptions-item>
        <el-descriptions-item label="status">{{ stageDetail.meta.status }}</el-descriptions-item>
        <el-descriptions-item label="reason">{{ stageDetail.meta.reasonCode || '—' }}</el-descriptions-item>
        <el-descriptions-item label="capture">{{ stageDetail.meta.captureStatus }}</el-descriptions-item>
        <el-descriptions-item label="redaction">{{ stageDetail.meta.redactionStatus }}</el-descriptions-item>
        <el-descriptions-item label="durationMs">{{ stageDetail.meta.durationMs }}</el-descriptions-item>
      </el-descriptions>
      <div class="io-grid">
        <div>
          <h4>Input（完整）</h4>
          <pre class="code">{{ prettyInput }}</pre>
        </div>
        <div>
          <h4>Output（完整）</h4>
          <pre class="code">{{ prettyOutput }}</pre>
        </div>
      </div>
    </div>

    <h3 class="mt">采样明细（非正文）</h3>
    <el-tabs v-if="data?.detailsLoaded" class="mt">
      <el-tab-pane :label="`Span (${data.spans?.length || 0})`">
        <el-alert title="此处通常为空：生产 Span 树尚未接线。看正文请用上方节点时间线。" type="warning" :closable="false" show-icon />
        <el-table :data="data.spans || []" size="small">
          <el-table-column prop="spanName" label="名称" />
          <el-table-column prop="spanType" label="类型" width="100" />
          <el-table-column prop="status" label="状态" width="100" />
          <el-table-column prop="durationMs" label="耗时" width="90" />
        </el-table>
      </el-tab-pane>
      <el-tab-pane :label="`Model (${data.models?.length || 0})`">
        <el-table :data="data.models || []" size="small">
          <el-table-column prop="modelCode" label="模型" />
          <el-table-column prop="source" label="source" width="140" />
          <el-table-column label="tokens" width="160">
            <template #default="{ row }">{{ fmtNum(row.promptTokens) }}/{{ fmtNum(row.completionTokens) }}</template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="100" />
        </el-table>
      </el-tab-pane>
      <el-tab-pane :label="`Tool (${data.tools?.length || 0})`">
        <el-table :data="data.tools || []" size="small">
          <el-table-column prop="toolCode" label="Tool" />
          <el-table-column prop="status" label="状态" width="100" />
          <el-table-column prop="durationMs" label="耗时" width="90" />
          <el-table-column prop="errorCode" label="错误码" />
        </el-table>
      </el-tab-pane>
      <el-tab-pane :label="`Event (${data.events?.length || 0})`">
        <el-table :data="data.events || []" size="small">
          <el-table-column prop="eventCategory" label="类别" width="140" />
          <el-table-column prop="eventCode" label="码" width="140" />
          <el-table-column prop="eventSummary" label="摘要" />
        </el-table>
      </el-tab-pane>
      <el-tab-pane :label="`Error (${data.errors?.length || 0})`">
        <el-table :data="data.errors || []" size="small">
          <el-table-column prop="errorType" label="类型" width="120" />
          <el-table-column prop="errorCode" label="码" width="120" />
          <el-table-column prop="errorMessage" label="消息" />
        </el-table>
      </el-tab-pane>
    </el-tabs>
    <el-empty
      v-else-if="data?.header && !data.detailsLoaded"
      description="采样明细未开：不影响上方节点 I/O。"
    />
  </div>
</template>

<style scoped>
.page { padding: 4px 0 32px; }
.mt { margin-top: 16px; }
.mb { margin-bottom: 12px; }
.stage-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.io-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  margin-top: 12px;
}
.code {
  margin: 0;
  padding: 12px;
  background: #0f172a;
  color: #e2e8f0;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.45;
  max-height: 560px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
}
@media (max-width: 1100px) {
  .io-grid { grid-template-columns: 1fr; }
}
</style>
