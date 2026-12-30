<script setup lang="ts">
import { computed, ref } from 'vue'
import { api } from '../../../shared/http'
import { parseWall, type TodayTrendDay } from './today-tasks'

const props = defineProps<{ week: number[]; version: number }>()

const open = ref(false)
const loading = ref(false)
const failed = ref(false)
const days = ref<TodayTrendDay[]>([])
let loadedVersion = -1

const sparkMax = computed(() => Math.max(1, ...props.week))
const chartMax = computed(() => Math.max(1, ...days.value.flatMap((d) => [d.opened, d.done])))

function sparkTitle(v: number, i: number) {
  const ago = props.week.length - 1 - i
  return `${ago === 0 ? '今天' : `${ago} 天前`}办结 ${v} 项`
}

function dayLabel(d: TodayTrendDay, i: number) {
  if (i === days.value.length - 1) return '今天'
  const date = parseWall(d.day)
  return date ? `${date.getDate()}日` : d.day
}

async function load() {
  if (loadedVersion === props.version && days.value.length) return
  const v = props.version
  loading.value = true
  failed.value = false
  try {
    const res = await api<{ data: TodayTrendDay[] }>('/api/b/v1/workspace/today-tasks/trend')
    days.value = res.data || []
    loadedVersion = v
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}

function pct(v: number, max: number) {
  return `${(v / max) * 100}%`
}
</script>

<template>
  <el-popover
    v-model:visible="open"
    trigger="click"
    placement="bottom"
    :width="440"
    popper-class="today-trend-pop"
    @before-enter="load"
  >
    <template #reference>
      <button type="button" class="spark" title="查看近 7 天任务趋势" :aria-expanded="open">
        <span class="bars" aria-hidden="true">
          <i
            v-for="(v, i) in week"
            :key="i"
            :title="sparkTitle(v, i)"
            :style="{ height: pct(v, sparkMax) }"
          />
        </span>
        <span class="cap">
          近 7 天趋势
          <svg viewBox="0 0 12 12" aria-hidden="true"><path d="m3 4.5 3 3 3-3" /></svg>
        </span>
      </button>
    </template>
    <div class="trend">
      <h3>近 7 天任务趋势</h3>
      <div v-if="loading && !days.length" class="state">正在统计…</div>
      <div v-else-if="failed" class="state">
        趋势加载失败
        <button type="button" class="tt-link" @click="load">重试</button>
      </div>
      <template v-else-if="days.length">
        <div class="lg">
          <span><i style="background: #c5d3e6" />新进</span>
          <span><i style="background: #2c7ef8" />完成</span>
        </div>
        <div class="chart">
          <div
            v-for="(d, i) in days"
            :key="d.day"
            class="col"
            :title="`${dayLabel(d, i)}：新进 ${d.opened} 项，完成 ${d.done} 项，日终积压 ${d.backlog} 项`"
          >
            <i class="in" :style="{ height: pct(d.opened, chartMax) }" />
            <i class="fin" :style="{ height: pct(d.done, chartMax) }" />
          </div>
        </div>
        <div class="days">
          <span v-for="(d, i) in days" :key="d.day">{{ dayLabel(d, i) }}</span>
        </div>
        <p class="expl">日终积压</p>
        <div class="back">
          <span v-for="d in days" :key="d.day">{{ d.backlog }}</span>
        </div>
        <p class="expl note">完成按本人办结统计，新进和积压按任务当前归属人回推。</p>
      </template>
    </div>
  </el-popover>
</template>

<style scoped>
.spark {
  width: 108px;
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 5px;
  border: 1px solid #dbe6f5;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.8);
  padding: 9px 10px 7px;
  font: inherit;
  cursor: pointer;
}
.spark:hover, .spark[aria-expanded='true'] { background: #fff; border-color: #b9d2fa; }
.spark:focus-visible { outline: 2px solid #2c7ef8; outline-offset: 1px; }
.bars { height: 34px; width: 100%; display: flex; align-items: flex-end; gap: 3px; }
.bars i { flex: 1; background: #cbd8ea; border-radius: 2px 2px 0 0; min-height: 2px; }
.bars i:last-child { background: #2c7ef8; }
.cap { display: flex; align-items: center; gap: 2px; font-size: 12px; white-space: nowrap; color: #5b6b80; }
.cap svg { width: 10px; height: 10px; transition: transform 0.15s; }
.spark[aria-expanded='true'] .cap svg { transform: rotate(180deg); }

.trend { color: #0f172a; font-variant-numeric: tabular-nums; }
h3 { margin: 0 0 4px; font-size: 15px; color: #0f172a; }
.state { padding: 40px 0; text-align: center; color: #5b6b80; font-size: 13px; }
.lg { display: flex; gap: 14px; font-size: 12px; color: #5b6b80; margin: 8px 0 12px; }
.lg i { display: inline-block; width: 9px; height: 9px; border-radius: 2px; margin-right: 5px; }
.chart { display: flex; gap: 8px; align-items: flex-end; height: 140px; border-bottom: 1px solid #e3e9f1; }
.col { flex: 1; display: flex; align-items: flex-end; justify-content: center; gap: 3px; height: 100%; }
.col:hover { background: #f6f8fb; }
.col i { width: 12px; border-radius: 3px 3px 0 0; }
.in { background: #c5d3e6; }
.fin { background: #2c7ef8; }
.days, .back { display: flex; gap: 8px; text-align: center; font-size: 12px; color: #5b6b80; margin-top: 6px; }
.days span, .back span { flex: 1; }
.back { color: #334155; font-weight: 600; }
.expl { font-size: 12px; color: #5b6b80; margin: 10px 0 0; }
.note { padding-top: 8px; border-top: 1px solid #edf1f6; }
</style>
