<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts/core'
import { BarChart, LineChart, PieChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsType } from 'echarts/core'
import { api } from '../../../shared/http'
import ObsRangeBar from './ObsRangeBar.vue'
import { defaultRange, fmtNum, fmtPct } from './obsTime'

echarts.use([BarChart, LineChart, PieChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

interface HourlyPoint {
  bucketStart: string
  requestCount: number
  successCount: number
  failedCount: number
  abortedCount: number
}

interface Overview {
  collectionEnabled: boolean
  collectionState: string
  note: string
  from: string
  to: string
  requestCount: number
  successCount: number
  failedCount: number
  blockedCount: number
  degradedCount: number
  abortedCount: number
  successRate: number | null
  avgDurationMs: number | null
  approxP95Label: string
  approxP95Ms: number | null
  modelCallCount: number
  toolCallCount: number
  tokenPromptKnown: number | null
  tokenCompletionKnown: number | null
  tokenTotalKnown: number | null
  tokenPartiallyMissing: boolean
  coreDropWarning: boolean
  latestTraceStart: string | null
  agentTypeDistribution: { agentType: string; requestCount: number; successCount: number }[]
  hourlyTrend: HourlyPoint[]
}

const router = useRouter()
const range = defaultRange(24)
const from = ref(range.from)
const to = ref(range.to)
const loading = ref(false)
const data = ref<Overview | null>(null)
const trendRef = ref<HTMLDivElement | null>(null)
const statusRef = ref<HTMLDivElement | null>(null)
let trendChart: EChartsType | null = null
let statusChart: EChartsType | null = null

async function load() {
  loading.value = true
  try {
    const q = new URLSearchParams({ from: from.value, to: to.value })
    const res = await api<{ data: Overview }>(`/api/ops/v1/ai-obs/overview?${q}`)
    data.value = res.data
    await nextTick()
    renderCharts()
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
    data.value = null
  } finally {
    loading.value = false
  }
}

function renderCharts() {
  const d = data.value
  if (!d) return
  if (trendRef.value) {
    if (!trendChart) trendChart = echarts.init(trendRef.value)
    const pts = d.hourlyTrend || []
    trendChart.setOption(
      {
        title: {
          text: `错误趋势 · 口径：obs_trace_hourly · ${d.from?.slice(0, 16) || ''} ~ ${d.to?.slice(0, 16) || ''}`,
          left: 0,
          textStyle: { fontSize: 12, fontWeight: 500, color: '#64748b' },
        },
        grid: { left: 40, right: 16, top: 36, bottom: 28 },
        tooltip: { trigger: 'axis' },
        legend: { top: 0, right: 0, textStyle: { fontSize: 11 } },
        xAxis: {
          type: 'category',
          data: pts.map((p) => (p.bucketStart || '').slice(5, 16)),
          axisLabel: { fontSize: 10 },
        },
        yAxis: { type: 'value', minInterval: 1 },
        series: [
          { name: '失败', type: 'bar', stack: 'err', data: pts.map((p) => p.failedCount), itemStyle: { color: '#dc2626' } },
          { name: '中断', type: 'bar', stack: 'err', data: pts.map((p) => p.abortedCount), itemStyle: { color: '#f59e0b' } },
          { name: '请求', type: 'line', data: pts.map((p) => p.requestCount), itemStyle: { color: '#0f766e' }, smooth: true },
        ],
      },
      true,
    )
  }
  if (statusRef.value) {
    if (!statusChart) statusChart = echarts.init(statusRef.value)
    statusChart.setOption(
      {
        title: {
          text: '状态分布 · 小时汇总全量',
          left: 0,
          textStyle: { fontSize: 12, fontWeight: 500, color: '#64748b' },
        },
        tooltip: { trigger: 'item' },
        series: [
          {
            type: 'pie',
            radius: ['42%', '68%'],
            label: { fontSize: 11 },
            data: [
              { name: '成功', value: d.successCount },
              { name: '失败', value: d.failedCount },
              { name: '阻断', value: d.blockedCount },
              { name: '降级', value: d.degradedCount },
              { name: '中断', value: d.abortedCount },
            ].filter((x) => x.value > 0),
          },
        ],
      },
      true,
    )
  }
}

function openFailed() {
  router.push({ path: '/ops/ai-obs/traces', query: { status: 'FAILED', from: from.value, to: to.value } })
}

function onResize() {
  trendChart?.resize()
  statusChart?.resize()
}

onMounted(() => {
  load()
  window.addEventListener('resize', onResize)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  trendChart?.dispose()
  statusChart?.dispose()
  trendChart = null
  statusChart = null
})
watch([from, to], () => {
  /* range bar triggers search explicitly */
})
</script>

<template>
  <div class="page">
    <h2>运行总览</h2>
    <ObsRangeBar v-model:from="from" v-model:to="to" :loading="loading" max-hint="最长 31 天（小时汇总）" @search="load" />
    <el-alert v-if="data" :title="data.note" :type="data.collectionEnabled ? 'info' : 'warning'" show-icon :closable="false" />
    <el-alert
      v-if="data?.coreDropWarning"
      class="mt"
      title="本时段有核心计数被丢弃，数字偏少"
      type="warning"
      show-icon
      :closable="false"
    />
    <div v-loading="loading" class="cards">
      <el-card shadow="never"><div class="k">请求总量</div><div class="v">{{ data?.requestCount ?? '—' }}</div></el-card>
      <el-card shadow="never"><div class="k">成功率</div><div class="v">{{ fmtPct(data?.successRate) }}</div></el-card>
      <el-card shadow="never" class="clickable" @click="openFailed">
        <div class="k">失败</div><div class="v">{{ data?.failedCount ?? '—' }}</div>
      </el-card>
      <el-card shadow="never"><div class="k">阻断 / 降级 / 中断</div>
        <div class="v sm">{{ data?.blockedCount ?? 0 }} / {{ data?.degradedCount ?? 0 }} / {{ data?.abortedCount ?? 0 }}</div>
      </el-card>
      <el-card shadow="never"><div class="k">平均耗时 ms</div><div class="v">{{ data?.avgDurationMs != null ? data.avgDurationMs.toFixed(0) : '—' }}</div></el-card>
      <el-card shadow="never"><div class="k">{{ data?.approxP95Label || '近似 P95' }}</div><div class="v">{{ data?.approxP95Ms ?? '—' }}</div></el-card>
      <el-card shadow="never"><div class="k">模型 / Tool 调用（头计数）</div>
        <div class="v sm">{{ data?.modelCallCount ?? 0 }} / {{ data?.toolCallCount ?? 0 }}</div>
      </el-card>
      <el-card shadow="never">
        <div class="k">Token 已知合计</div>
        <div class="v sm">
          in {{ fmtNum(data?.tokenPromptKnown) }} · out {{ fmtNum(data?.tokenCompletionKnown) }}
          · total {{ fmtNum(data?.tokenTotalKnown) }}
          <span v-if="data?.tokenPartiallyMissing" class="warn">（部分缺失）</span>
        </div>
      </el-card>
    </div>
    <p class="meta">最近观测时间：{{ data?.latestTraceStart || '无' }} · 状态 {{ data?.collectionState }}</p>
    <div class="charts" v-if="data && data.requestCount > 0">
      <div ref="trendRef" class="chart" />
      <div ref="statusRef" class="chart pie" />
    </div>
    <el-table v-if="data?.agentTypeDistribution?.length" :data="data.agentTypeDistribution" size="small" class="mt">
      <el-table-column prop="agentType" label="Agent" />
      <el-table-column prop="requestCount" label="请求" />
      <el-table-column prop="successCount" label="成功" />
    </el-table>
    <el-empty v-else-if="!loading" description="窗口内无汇总数据" />
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(180px, 1fr)); gap: 12px; margin-top: 16px; }
.k { font-size: 12px; color: var(--el-text-color-secondary); }
.v { font-size: 22px; font-weight: 600; margin-top: 6px; }
.v.sm { font-size: 16px; }
.mt { margin-top: 12px; }
.meta { margin-top: 12px; font-size: 12px; color: var(--el-text-color-secondary); }
.clickable { cursor: pointer; }
.warn { color: var(--el-color-warning); font-size: 12px; }
.charts { display: grid; grid-template-columns: 1.6fr 1fr; gap: 12px; margin-top: 16px; }
.chart { height: 260px; background: var(--el-fill-color-blank); border: 1px solid var(--el-border-color-lighter); border-radius: 8px; }
.chart.pie { height: 260px; }
@media (max-width: 960px) {
  .charts { grid-template-columns: 1fr; }
}
</style>
