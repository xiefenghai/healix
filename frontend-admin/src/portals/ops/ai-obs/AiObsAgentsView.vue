<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts/core'
import { BarChart, LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsType } from 'echarts/core'
import { api } from '../../../shared/http'
import ObsRangeBar from './ObsRangeBar.vue'
import { defaultRange, fmtPct } from './obsTime'

echarts.use([BarChart, LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

const r = defaultRange(24)
const from = ref(r.from)
const to = ref(r.to)
const loading = ref(false)
const rows = ref<any[]>([])
const note = ref('')
const rangeLabel = ref('')
const trendRef = ref<HTMLDivElement | null>(null)
let trendChart: EChartsType | null = null

async function load() {
  loading.value = true
  try {
    const q = new URLSearchParams({ from: from.value, to: to.value })
    const res = await api<{ data: any }>(`/api/ops/v1/ai-obs/agents?${q}`)
    note.value = res.data.note || ''
    rangeLabel.value = `${res.data.from || from.value} ~ ${res.data.to || to.value}`
    rows.value = (res.data.byAgentType || []).map((a: any) => ({
      ...a,
      successRate: a.requestCount ? a.successCount / a.requestCount : null,
    }))
    await nextTick()
    renderTrend(res.data.hourlyTrend || [])
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
  } finally {
    loading.value = false
  }
}

function renderTrend(pts: any[]) {
  if (!trendRef.value) return
  if (!trendChart) trendChart = echarts.init(trendRef.value)
  trendChart.setOption(
    {
      title: {
        text: `请求/失败趋势 · 口径：obs_trace_hourly · ${rangeLabel.value}`,
        left: 0,
        textStyle: { fontSize: 12, fontWeight: 500, color: '#64748b' },
      },
      grid: { left: 40, right: 16, top: 36, bottom: 28 },
      tooltip: { trigger: 'axis' },
      legend: { top: 0, right: 0, textStyle: { fontSize: 11 } },
      xAxis: {
        type: 'category',
        data: pts.map((p) => String(p.bucketStart || '').slice(5, 16)),
        axisLabel: { fontSize: 10 },
      },
      yAxis: { type: 'value', minInterval: 1 },
      series: [
        { name: '请求', type: 'bar', data: pts.map((p) => p.requestCount), itemStyle: { color: '#0f766e' } },
        { name: '成功', type: 'line', data: pts.map((p) => p.successCount), smooth: true, itemStyle: { color: '#16a34a' } },
        { name: '失败', type: 'line', data: pts.map((p) => p.failedCount), smooth: true, itemStyle: { color: '#dc2626' } },
      ],
    },
    true,
  )
}

function onResize() {
  trendChart?.resize()
}

onMounted(() => {
  load()
  window.addEventListener('resize', onResize)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  trendChart?.dispose()
  trendChart = null
})
</script>

<template>
  <div class="page">
    <h2>Agent 分析</h2>
    <ObsRangeBar v-model:from="from" v-model:to="to" :loading="loading" max-hint="小时汇总 · 最长 31 天" @search="load" />
    <el-alert v-if="note" :title="note" type="info" :closable="false" show-icon />
    <div ref="trendRef" class="chart mt" v-show="rows.length" />
    <el-table v-loading="loading" :data="rows" class="mt" size="small">
      <el-table-column prop="agentType" label="Agent" />
      <el-table-column prop="requestCount" label="请求" />
      <el-table-column prop="successCount" label="成功" />
      <el-table-column prop="failedCount" label="失败" />
      <el-table-column prop="blockedCount" label="阻断" />
      <el-table-column prop="degradedCount" label="降级" />
      <el-table-column prop="abortedCount" label="中断" />
      <el-table-column label="成功率">
        <template #default="{ row }">{{ fmtPct(row.successRate) }}</template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!loading && !rows.length" description="窗口内无 Agent 汇总" />
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.mt { margin-top: 12px; }
.chart {
  height: 260px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
}
</style>
