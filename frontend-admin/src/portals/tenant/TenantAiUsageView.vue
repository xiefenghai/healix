<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts/core'
import { BarChart, LineChart, PieChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsType } from 'echarts/core'
import { api } from '../../shared/http'

echarts.use([BarChart, LineChart, PieChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

function toLocalIso(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

function defaultRange(hours = 24) {
  const to = new Date()
  const from = new Date(to.getTime() - hours * 3600_000)
  return { from: toLocalIso(from), to: toLocalIso(to) }
}

function fmtPct(v: number | null | undefined): string {
  if (v == null || Number.isNaN(v)) return '—'
  return `${(v * 100).toFixed(1)}%`
}

function fmtNum(v: number | null | undefined): string {
  if (v == null) return '未知'
  return String(v)
}

interface Summary {
  tenantScopedNote: string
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
  tokenPromptKnown: number | null
  tokenCompletionKnown: number | null
  tokenTotalKnown: number | null
  tokenIncompleteCount: number
  tokenPartiallyMissing: boolean
  byAgentType: Array<{
    agentType: string
    requestCount: number
    successCount: number
    failedCount: number
    blockedCount: number
    degradedCount: number
    abortedCount: number
    successRate: number | null
  }>
  hourlyTrend: Array<{
    bucketStart: string
    requestCount: number
    successCount: number
    failedCount: number
  }>
  empty: boolean
}

const r0 = defaultRange(24)
const from = ref(r0.from)
const to = ref(r0.to)
const loading = ref(false)
const data = ref<Summary | null>(null)
const trendRef = ref<HTMLDivElement | null>(null)
const statusRef = ref<HTMLDivElement | null>(null)
const agentRef = ref<HTMLDivElement | null>(null)
let trendChart: EChartsType | null = null
let statusChart: EChartsType | null = null
let agentChart: EChartsType | null = null

async function load() {
  loading.value = true
  try {
    const q = new URLSearchParams({ from: from.value, to: to.value })
    const res = await api<{ data: Summary }>(`/api/b/v1/ai-usage/summary?${q}`)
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
  if (!d || d.empty) {
    trendChart?.clear()
    statusChart?.clear()
    agentChart?.clear()
    return
  }
  const rangeTitle = `${String(d.from).slice(0, 16)} ~ ${String(d.to).slice(0, 16)}`
  if (trendRef.value) {
    if (!trendChart) trendChart = echarts.init(trendRef.value)
    const pts = d.hourlyTrend || []
    trendChart.setOption(
      {
        title: {
          text: `本租户请求趋势 · obs_trace_hourly · ${rangeTitle}`,
          left: 0,
          textStyle: { fontSize: 12, fontWeight: 500, color: '#64748b' },
        },
        grid: { left: 40, right: 16, top: 40, bottom: 28 },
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
  if (statusRef.value) {
    if (!statusChart) statusChart = echarts.init(statusRef.value)
    statusChart.setOption(
      {
        title: {
          text: '本租户状态分布',
          left: 0,
          textStyle: { fontSize: 12, fontWeight: 500, color: '#64748b' },
        },
        tooltip: { trigger: 'item' },
        series: [
          {
            type: 'pie',
            radius: ['40%', '68%'],
            label: { fontSize: 11 },
            data: [
              { name: '成功', value: d.successCount },
              { name: '失败', value: d.failedCount },
              { name: '拦截', value: d.blockedCount },
              { name: '降级', value: d.degradedCount },
              { name: '中断', value: d.abortedCount },
            ].filter((x) => x.value > 0),
          },
        ],
      },
      true,
    )
  }
  if (agentRef.value) {
    if (!agentChart) agentChart = echarts.init(agentRef.value)
    const rows = [...(d.byAgentType || [])].reverse()
    agentChart.setOption(
      {
        title: {
          text: '本租户 Agent 分布',
          left: 0,
          textStyle: { fontSize: 12, fontWeight: 500, color: '#64748b' },
        },
        grid: { left: 88, right: 24, top: 36, bottom: 24 },
        tooltip: { trigger: 'axis' },
        xAxis: { type: 'value', minInterval: 1 },
        yAxis: { type: 'category', data: rows.map((a) => a.agentType) },
        series: [{ type: 'bar', data: rows.map((a) => a.requestCount), itemStyle: { color: '#0f766e' }, barMaxWidth: 22 }],
      },
      true,
    )
  }
}

function reset24h() {
  const r = defaultRange(24)
  from.value = r.from
  to.value = r.to
  void load()
}

function onResize() {
  trendChart?.resize()
  statusChart?.resize()
  agentChart?.resize()
}

onMounted(() => {
  void load()
  window.addEventListener('resize', onResize)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  trendChart?.dispose()
  statusChart?.dispose()
  agentChart?.dispose()
  trendChart = null
  statusChart = null
  agentChart = null
})
</script>

<template>
  <div class="page">
    <h2>AI 使用分析</h2>
    <p class="sub">仅展示当前租户的 AI 请求统计，不包含其他租户对比或链路明细。</p>
    <div class="range-bar">
      <el-date-picker v-model="from" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="开始" :clearable="false" />
      <span class="sep">至</span>
      <el-date-picker v-model="to" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="结束" :clearable="false" />
      <el-button type="primary" :loading="loading" @click="load">查询</el-button>
      <el-button text @click="reset24h">近 24 小时</el-button>
      <span class="hint">最长 31 天 · 小时汇总</span>
    </div>

    <el-alert v-if="data" :title="data.tenantScopedNote" type="info" show-icon :closable="false" />

    <div v-loading="loading" class="cards">
      <el-card shadow="never"><div class="k">请求总量</div><div class="v">{{ data?.requestCount ?? '—' }}</div></el-card>
      <el-card shadow="never"><div class="k">成功</div><div class="v">{{ data?.successCount ?? '—' }}</div></el-card>
      <el-card shadow="never"><div class="k">失败</div><div class="v">{{ data?.failedCount ?? '—' }}</div></el-card>
      <el-card shadow="never"><div class="k">成功率</div><div class="v">{{ fmtPct(data?.successRate) }}</div></el-card>
      <el-card shadow="never">
        <div class="k">拦截 / 降级 / 中断</div>
        <div class="v sm">{{ data?.blockedCount ?? 0 }} / {{ data?.degradedCount ?? 0 }} / {{ data?.abortedCount ?? 0 }}</div>
      </el-card>
      <el-card shadow="never">
        <div class="k">平均耗时 ms</div>
        <div class="v">{{ data?.avgDurationMs != null ? data.avgDurationMs.toFixed(0) : '—' }}</div>
      </el-card>
      <el-card shadow="never">
        <div class="k">{{ data?.approxP95Label || '近似 P95' }}</div>
        <div class="v">{{ data?.approxP95Ms ?? '—' }}</div>
      </el-card>
      <el-card shadow="never">
        <div class="k">Token 已知合计</div>
        <div class="v sm">
          in {{ fmtNum(data?.tokenPromptKnown) }} · out {{ fmtNum(data?.tokenCompletionKnown) }}
          · total {{ fmtNum(data?.tokenTotalKnown) }}
          <span v-if="data?.tokenPartiallyMissing" class="warn">（部分不完整）</span>
        </div>
      </el-card>
    </div>

    <template v-if="data && !data.empty">
      <div class="charts">
        <div ref="trendRef" class="chart wide" />
        <div ref="statusRef" class="chart" />
        <div ref="agentRef" class="chart" />
      </div>
      <el-table :data="data.byAgentType" size="small" class="mt">
        <el-table-column prop="agentType" label="Agent" />
        <el-table-column prop="requestCount" label="请求" />
        <el-table-column prop="successCount" label="成功" />
        <el-table-column prop="failedCount" label="失败" />
        <el-table-column prop="blockedCount" label="拦截" />
        <el-table-column prop="degradedCount" label="降级" />
        <el-table-column prop="abortedCount" label="中断" />
        <el-table-column label="成功率">
          <template #default="{ row }">{{ fmtPct(row.successRate) }}</template>
        </el-table-column>
      </el-table>
    </template>
    <el-empty v-else-if="!loading" description="当前时间窗暂无本租户 AI 使用数据" />

    <div class="footnote">
      数据来源：obs_trace_hourly（按当前登录租户过滤）。不展示 Trace / 患者 / Prompt。Token 缺失显示「未知」。
    </div>
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.sub { margin: 0 0 12px; font-size: 13px; color: var(--el-text-color-secondary); }
.range-bar {
  display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 16px;
}
.sep { color: var(--el-text-color-secondary); }
.hint { font-size: 12px; color: var(--el-text-color-secondary); }
.cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(170px, 1fr));
  gap: 12px;
  margin-top: 16px;
}
.k { font-size: 12px; color: var(--el-text-color-secondary); }
.v { font-size: 22px; font-weight: 600; margin-top: 6px; }
.v.sm { font-size: 15px; }
.warn { color: var(--el-color-warning); font-size: 12px; }
.charts {
  display: grid;
  grid-template-columns: 1.4fr 1fr 1fr;
  gap: 12px;
  margin-top: 16px;
}
.chart {
  height: 260px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
}
.mt { margin-top: 16px; }
.footnote {
  margin-top: 16px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.5;
}
@media (max-width: 1100px) {
  .charts { grid-template-columns: 1fr; }
}
</style>
