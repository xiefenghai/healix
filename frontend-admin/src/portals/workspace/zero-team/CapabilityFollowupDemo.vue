<script setup lang="ts">
import { followupDemo } from './capability-catalog'
import { useCapabilityDemoPlay } from './useCapabilityDemoPlay'
import CapabilityWorkProcess from './CapabilityWorkProcess.vue'
import CapabilityDemoResult from './CapabilityDemoResult.vue'
import DemoColTitle from './DemoColTitle.vue'
import DemoFileIco from './DemoFileIco.vue'
import DemoOkMark from './DemoOkMark.vue'

const props = defineProps<{ play: boolean; playKey: number; steps: string[]; collab: string }>()
const { visibleStage, ready } = useCapabilityDemoPlay(() => props.play, () => props.playKey)
</script>

<template>
  <div class="zt-work-demo" :class="{ 'is-playing': play }" :data-stage="visibleStage">
    <CapabilityWorkProcess :steps="steps" :visible-stage="visibleStage" :playing="play" />

    <div class="zt-demo-board">
      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="in" text="资料输入" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 1 }">等待汇总示例计划。</p>
          <div class="zt-demo-input zt-demo-layer" :class="{ 'is-off': visibleStage < 1 }" :aria-hidden="visibleStage < 1" :inert="visibleStage < 1">
            <div class="zt-demo-file">
              <DemoFileIco />
              <div>
                <b>管理计划与执行记录</b>
                <span>示例数据</span>
              </div>
            </div>
            <p class="zt-demo-note">已汇总管理计划、近期指标和任务执行记录，用于识别今日待办。</p>
          </div>
        </div>
      </section>

      <div class="zt-demo-bridge" aria-hidden="true"><span>›</span></div>

      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="out" text="AI 整理结果" />
          <DemoOkMark :class="{ 'is-off': visibleStage < 3 }" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 2 }">等待 AI 开始识别。</p>
          <p class="zt-demo-wait zt-demo-layer is-working" :class="{ 'is-off': visibleStage !== 2 }">正在识别待执行随访，并检查需要关注的指标变化。</p>
          <ul class="zt-demo-rows zt-demo-layer" :class="{ 'is-off': visibleStage < 3, 'is-revealed': visibleStage >= 3 }" :aria-hidden="visibleStage < 3">
          <li v-for="task in followupDemo.tasks" :key="task.id">
            <i aria-hidden="true">
              <svg viewBox="0 0 16 16" width="14" height="14" fill="none">
                <circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" />
              </svg>
            </i>
            <span>{{ task.name }}</span>
            <b>
              {{ task.title }}
              <span class="zt-work-tag" :class="'is-' + task.tone">{{ task.priority }}</span>
            </b>
          </li>
          </ul>
        </div>
      </section>
    </div>

    <div class="zt-demo-result-slot">
      <CapabilityDemoResult
        :show="ready"
        title="待办已整理，等待健管师判断"
        summary="今日待随访 1 人，待完成任务 3 项，需要关注 2 项。"
        details="下一步建议：先核对张女士近期血压记录，再确认李先生运动完成情况，并核实王女士的示例异常记录。AI 负责提醒和整理，健管师负责专业判断和干预。"
        :play-key="playKey"
      />
    </div>
  </div>
</template>
