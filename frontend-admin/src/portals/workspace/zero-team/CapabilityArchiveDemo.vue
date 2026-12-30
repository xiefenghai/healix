<script setup lang="ts">
import { archiveDemo } from './capability-catalog'
import { useCapabilityDemoPlay } from './useCapabilityDemoPlay'
import CapabilityWorkProcess from './CapabilityWorkProcess.vue'
import CapabilityDemoResult from './CapabilityDemoResult.vue'
import DemoColTitle from './DemoColTitle.vue'
import DemoFileIco from './DemoFileIco.vue'
import DemoOkMark from './DemoOkMark.vue'

const props = defineProps<{ play: boolean; playKey: number; steps: string[]; collab: string }>()
const { visibleStage, ready } = useCapabilityDemoPlay(() => props.play, () => props.playKey)

const rowIcons: Record<string, string> = {
  基本信息: 'person',
  健康情况: 'heart',
  生活习惯: 'walk',
  健康诉求: 'doc',
  过敏史: 'warn',
}
</script>

<template>
  <div class="zt-work-demo zt-work-demo--archive" :class="{ 'is-playing': play }" :data-stage="visibleStage">
    <CapabilityWorkProcess :steps="steps" :visible-stage="visibleStage" :playing="play" />

    <div class="zt-demo-board">
      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="in" text="资料输入" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 1 }">等待接收示例资料。</p>
          <div
            class="zt-demo-input zt-demo-layer"
            :class="{ 'is-off': visibleStage < 1 }"
            :aria-hidden="visibleStage < 1"
            :inert="visibleStage < 1"
          >
            <div class="zt-demo-file">
              <DemoFileIco />
              <div>
                <b>{{ archiveDemo.fileName }}</b>
                <span>2.4 KB · 示例文件</span>
              </div>
            </div>
            <p class="zt-demo-note">女性、45岁，有高血压病史，平时运动较少，希望改善体重和血压管理。</p>
          </div>
        </div>
      </section>

      <div class="zt-demo-bridge" aria-hidden="true"><span>›</span></div>

      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="archive" text="患者档案" />
          <DemoOkMark label="待确认" tone="pending" :class="{ 'is-off': visibleStage < 3 }" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 2 }">等待健管智能体开始整理。</p>
          <p class="zt-demo-wait zt-demo-layer is-working" :class="{ 'is-off': visibleStage !== 2 }">正在整理资料，生成结构化档案。</p>
          <div
            class="zt-demo-layer zt-demo-archive"
            :class="{ 'is-off': visibleStage < 3 }"
            :aria-hidden="visibleStage < 3"
            :inert="visibleStage < 3"
          >
          <p class="zt-demo-archive-name">AI 已整理出结构化档案，等待健管师核实</p>
          <ul
            class="zt-demo-rows"
            :class="{ 'is-revealed': visibleStage >= 3 }"
          >
          <li v-for="row in archiveDemo.extracted" :key="row.label" :class="{ 'is-pending': row.value === '待补充' }">
            <i aria-hidden="true">
              <svg v-if="rowIcons[row.label] === 'warn'" viewBox="0 0 16 16" width="20" height="20" fill="none">
                <path d="M8 1.8 14.6 13.4H1.4L8 1.8Z" fill="currentColor" />
                <path d="M8 6.2v3.4M8 11.6h.01" stroke="#fff7ed" stroke-width="1.5" stroke-linecap="round" />
              </svg>
              <svg v-else-if="rowIcons[row.label] === 'person'" viewBox="0 0 16 16" width="20" height="20" fill="none">
                <circle cx="8" cy="5" r="2.5" fill="currentColor" />
                <path d="M3.2 13.4c.5-2.7 2.3-4.1 4.8-4.1s4.3 1.4 4.8 4.1" fill="currentColor" />
              </svg>
              <svg v-else-if="rowIcons[row.label] === 'heart'" viewBox="0 0 16 16" width="20" height="20" fill="none">
                <path d="M8 2.2 13.2 4v4.1c0 3.1-2.1 5.2-5.2 6.3C4.9 13.3 2.8 11.2 2.8 8.1V4L8 2.2Z" fill="currentColor" />
                <path d="M5.6 8.1 7.3 9.7l3.3-3.4" stroke="#fff" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              <svg v-else-if="rowIcons[row.label] === 'walk'" viewBox="0 0 16 16" width="20" height="20" fill="none">
                <circle cx="9.1" cy="3.1" r="1.5" fill="currentColor" />
                <path d="M5.4 14.2 7 9.2 5.2 8.1l1.3-2.8 2.4 1.3 1.9 2.3" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
                <path d="M7 9.2 9.6 10.5l.9 3.7" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              <svg v-else viewBox="0 0 16 16" width="20" height="20" fill="none">
                <rect x="3.2" y="2.4" width="9.6" height="11.2" rx="1.6" fill="currentColor" />
                <path d="M5.6 6h4.8M5.6 8.4h4.8M5.6 10.8h3.2" stroke="#fff" stroke-width="1.3" stroke-linecap="round" />
              </svg>
            </i>
            <span>{{ row.label }}</span>
            <b :class="{ 'is-pending': row.value === '待补充' }">{{ row.value }}</b>
          </li>
          </ul>
          </div>
        </div>
      </section>
    </div>

    <div class="zt-demo-result-slot">
      <CapabilityDemoResult
        :show="ready"
        title="AI 已完成资料整理，等待健管师确认"
        summary="核实信息无误后，即可确认写入正式患者档案。"
        :details="'缺失信息：' + archiveDemo.missing + '。当前为产品演示，确认操作不会写入真实患者档案。'"
        :play-key="playKey"
      />
    </div>
  </div>
</template>
