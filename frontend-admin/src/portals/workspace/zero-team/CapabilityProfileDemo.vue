<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import MetricSparklineChart from '../../../shared/MetricSparklineChart.vue'
import { profileDemo, type ProfileDemoMode } from './capability-catalog'
import { useCapabilityDemoPlay } from './useCapabilityDemoPlay'
import CapabilityWorkProcess from './CapabilityWorkProcess.vue'
import CapabilityDemoResult from './CapabilityDemoResult.vue'
import DemoColTitle from './DemoColTitle.vue'
import DemoFileIco from './DemoFileIco.vue'
import DemoOkMark from './DemoOkMark.vue'

const props = defineProps<{
  play: boolean
  playKey: number
  steps: string[]
  collab: string
  profileMode?: ProfileDemoMode
}>()
const emit = defineEmits<{ 'update:profileMode': [mode: ProfileDemoMode] }>()

const mode = ref<ProfileDemoMode>(props.profileMode ?? 'summary')
const modeTick = ref(0)
const demoPlay = ref(props.play)
const playToken = computed(() => props.playKey + modeTick.value)
const { visibleStage, ready } = useCapabilityDemoPlay(() => demoPlay.value, () => playToken.value)

watch(
  () => [props.play, props.playKey] as const,
  ([play]) => {
    demoPlay.value = play
  },
)

const processSteps = computed(() =>
  mode.value === 'portrait'
    ? ['汇总资料', 'AI 整理', '生成画像', '人工确认']
    : ['汇总数据', 'AI 分析', '整理近况', '人工确认'],
)

watch(
  () => props.profileMode,
  (next) => {
    if (next) mode.value = next
  },
)

function setMode(next: ProfileDemoMode) {
  if (mode.value === next) return
  mode.value = next
  demoPlay.value = true
  modeTick.value += 1
  emit('update:profileMode', next)
}
</script>

<template>
  <div
    class="zt-work-demo zt-work-demo--portrait"
    :class="{ 'is-playing': demoPlay, 'is-portrait': mode === 'portrait', 'is-summary': mode === 'summary' }"
    :data-stage="visibleStage"
  >
    <div class="zt-demo-modes" role="tablist" aria-label="画像与总结">
      <button type="button" role="tab" :aria-selected="mode === 'summary'" :class="{ 'is-on': mode === 'summary' }" @click="setMode('summary')">阶段总结</button>
      <button type="button" role="tab" :aria-selected="mode === 'portrait'" :class="{ 'is-on': mode === 'portrait' }" @click="setMode('portrait')">用户画像</button>
    </div>

    <CapabilityWorkProcess :steps="processSteps" :visible-stage="visibleStage" :playing="demoPlay" />

    <div class="zt-demo-board">
      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="in" text="资料输入" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 1 }">
            {{ mode === 'portrait' ? '等待汇总示例档案。' : '等待汇总示例记录。' }}
          </p>
          <div class="zt-demo-input zt-demo-layer" :class="{ 'is-off': visibleStage < 1 }" :aria-hidden="visibleStage < 1" :inert="visibleStage < 1">
            <div class="zt-demo-file">
              <DemoFileIco />
              <div>
                <b>{{ profileDemo.patient }} · {{ profileDemo.stage }}</b>
                <span>示例数据，非实时测量</span>
              </div>
            </div>
            <p class="zt-demo-note">
              {{ mode === 'portrait' ? profileDemo.portrait.inputNote : '汇总体重、血压和执行记录。' }}
            </p>
          </div>
        </div>
      </section>

      <div class="zt-demo-bridge" aria-hidden="true"><span>›</span></div>

      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="out" :text="mode === 'portrait' ? '用户画像' : 'AI 整理结果'" />
          <DemoOkMark :class="{ 'is-off': visibleStage < 3 }" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 2 }">等待 AI 开始分析。</p>
          <p class="zt-demo-wait zt-demo-layer is-working" :class="{ 'is-off': visibleStage !== 2 }">
            {{ mode === 'portrait' ? '正在汇总档案和执行情况，整理案头画像。' : '正在汇总执行记录，并分析本阶段变化。' }}
          </p>
          <ul
            v-if="mode === 'portrait'"
            class="zt-demo-rows zt-demo-layer"
            :class="{ 'is-off': visibleStage < 3, 'is-revealed': visibleStage >= 3 }"
            :aria-hidden="visibleStage < 3"
          >
            <li v-for="row in profileDemo.portrait.rows" :key="row.label" :class="{ 'is-pending': row.label === '当前焦点' }">
              <i aria-hidden="true">
                <svg viewBox="0 0 16 16" width="14" height="14" fill="none">
                  <circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" />
                </svg>
              </i>
              <span>{{ row.label }}</span>
              <b :class="{ 'is-pending': row.label === '当前焦点' }">{{ row.value }}</b>
            </li>
          </ul>
          <div
            v-else
            class="zt-demo-layer"
            :class="{ 'is-off': visibleStage < 3, 'is-revealed': visibleStage >= 3 }"
            :aria-hidden="visibleStage < 3"
          >
            <ul class="zt-demo-rows" :class="{ 'is-revealed': visibleStage >= 3 }">
              <li><i aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none"><circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" /></svg></i><span>体重</span><b>{{ profileDemo.weight.value }}，下降 1.5kg</b></li>
              <li><i aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none"><circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" /></svg></i><span>血压</span><b>{{ profileDemo.bp.value }}</b></li>
              <li><i aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none"><circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" /></svg></i><span>执行率</span><b>{{ profileDemo.completion }}%</b></li>
            </ul>
            <div class="zt-demo-chart">
              <MetricSparklineChart
                :categories="profileDemo.weight.categories"
                :values="profileDemo.weight.series"
                unit="kg"
                color="#1677ff"
                :precision="1"
                compact
              />
            </div>
          </div>
        </div>
      </section>
    </div>

    <div class="zt-demo-result-slot">
      <CapabilityDemoResult
        :show="ready"
        :title="mode === 'portrait' ? '用户画像已整理，等待健管师确认' : '阶段总结已整理，等待健管师确认'"
        :summary="mode === 'portrait' ? '张女士当前以体重和血压管理为主，饮食执行需继续关注。' : '体重较起始记录下降 1.5kg，本阶段任务完成率 78%。'"
        :details="mode === 'portrait'
          ? '示例画像用于帮助健管师快速了解患者近况。当前为产品演示，确认操作不会写入真实患者档案。' + collab
          : profileDemo.summary + ' 下一阶段关注饮食执行情况和后续目标沟通。' + collab"
        :play-key="playToken"
      />
    </div>
  </div>
</template>
