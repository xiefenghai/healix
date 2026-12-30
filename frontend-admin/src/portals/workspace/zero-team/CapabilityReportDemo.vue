<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { reportDemo } from './capability-catalog'
import { useCapabilityDemoPlay } from './useCapabilityDemoPlay'
import CapabilityWorkProcess from './CapabilityWorkProcess.vue'
import CapabilityDemoResult from './CapabilityDemoResult.vue'
import DemoColTitle from './DemoColTitle.vue'
import DemoOkMark from './DemoOkMark.vue'

const props = defineProps<{ play: boolean; playKey: number; steps: string[]; collab: string }>()

const mode = ref<'image' | 'text'>('image')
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
const flaggedCount = computed(() => reportDemo.metrics.filter((m) => m.tone !== 'ok').length)

const processSteps = computed(() =>
  mode.value === 'image'
    ? ['导入图片', 'AI 识别', '提取指标', '人工确认']
    : ['导入文字', 'AI 识别', '提取指标', '人工确认'],
)

function setMode(next: 'image' | 'text') {
  if (mode.value === next) return
  mode.value = next
  demoPlay.value = true
  modeTick.value += 1
}
</script>

<template>
  <div
    class="zt-work-demo zt-work-demo--report"
    :class="{ 'is-playing': demoPlay, 'is-image': mode === 'image', 'is-text': mode === 'text' }"
    :data-stage="visibleStage"
  >
    <div class="zt-demo-modes" role="tablist" aria-label="识别方式">
      <button type="button" role="tab" :aria-selected="mode === 'image'" :class="{ 'is-on': mode === 'image' }" @click="setMode('image')">图片识别</button>
      <button type="button" role="tab" :aria-selected="mode === 'text'" :class="{ 'is-on': mode === 'text' }" @click="setMode('text')">文字识别</button>
    </div>

    <CapabilityWorkProcess :steps="processSteps" :visible-stage="visibleStage" :playing="demoPlay" />

    <div class="zt-demo-board">
      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="in" :text="mode === 'image' ? '图片输入' : '文字输入'" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 1 }">
            {{ mode === 'image' ? '等待导入示例报告图片。' : '等待导入示例报告文字。' }}
          </p>
          <div
            v-if="mode === 'image'"
            class="zt-demo-input zt-demo-layer zt-report-source"
            :class="{ 'is-off': visibleStage < 1 }"
            :aria-hidden="visibleStage < 1"
            :inert="visibleStage < 1"
          >
            <figure class="zt-report-photo">
              <figcaption>图片 · {{ reportDemo.fileName }}</figcaption>
              <img src="/images/demo-lab-report.png" alt="示例检验报告照片" />
            </figure>
          </div>
          <div
            v-else
            class="zt-demo-input zt-demo-layer zt-report-source"
            :class="{ 'is-off': visibleStage < 1 }"
            :aria-hidden="visibleStage < 1"
            :inert="visibleStage < 1"
          >
            <div class="zt-report-text">
              <span>文字 · 报告原文</span>
              <p>{{ reportDemo.text }}</p>
            </div>
          </div>
        </div>
      </section>

      <div class="zt-demo-bridge" aria-hidden="true"><span>›</span></div>

      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="out" text="AI 提取结果" />
          <DemoOkMark :class="{ 'is-off': visibleStage < 3 }" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 2 }">等待 AI 开始识别。</p>
          <p class="zt-demo-wait zt-demo-layer is-working" :class="{ 'is-off': visibleStage !== 2 }">
            {{ mode === 'image' ? '正在识别报告图片，并对齐指标名称、结果、单位和参考范围' : '正在识别报告文字，并对齐指标名称、结果、单位和参考范围' }}
          </p>
          <ul class="zt-demo-rows zt-demo-layer" :class="{ 'is-off': visibleStage < 3, 'is-revealed': visibleStage >= 3 }" :aria-hidden="visibleStage < 3">
            <li v-for="metric in reportDemo.metrics" :key="metric.key" :class="{ 'is-pending': metric.tone !== 'ok' }">
              <i aria-hidden="true">
                <svg viewBox="0 0 16 16" width="14" height="14" fill="none">
                  <circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" />
                </svg>
              </i>
              <span>{{ metric.name }}</span>
              <b :class="{ 'is-pending': metric.tone !== 'ok' }">{{ metric.value }} · {{ metric.status }}</b>
            </li>
          </ul>
        </div>
      </section>
    </div>

    <div class="zt-demo-result-slot">
      <CapabilityDemoResult
        :show="ready"
        :title="mode === 'image' ? '图片识别完成，等待健管师核实' : '文字识别完成，等待健管师核实'"
        :summary="'已提取 ' + reportDemo.metrics.length + ' 项指标，其中 ' + flaggedCount + ' 项需对照原报告核实。'"
        details="异常标记均对照本演示参考范围，血肌酐落在参考范围内。展示识别和提取结果，由健管师核实，不作疾病诊断。"
        :play-key="playToken"
      />
    </div>
  </div>
</template>
