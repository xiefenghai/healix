<script setup lang="ts">
import { planDemo } from './capability-catalog'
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
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 1 }">等待整合示例资料。</p>
          <div class="zt-demo-input zt-demo-layer" :class="{ 'is-off': visibleStage < 1 }" :aria-hidden="visibleStage < 1" :inert="visibleStage < 1">
            <div class="zt-demo-file">
              <DemoFileIco />
              <div>
                <b>张女士健康档案与评估</b>
                <span>示例数据</span>
              </div>
            </div>
            <p class="zt-demo-note">已整合健康档案、评估关注点和体重、血压管理目标。</p>
          </div>
        </div>
      </section>

      <div class="zt-demo-bridge" aria-hidden="true"><span>›</span></div>

      <section class="zt-demo-col">
        <div class="zt-demo-col-head">
          <DemoColTitle kind="out" text="AI 方案草稿" />
          <DemoOkMark :class="{ 'is-off': visibleStage < 3 }" />
        </div>
        <div class="zt-demo-pane">
          <p class="zt-demo-wait zt-demo-layer" :class="{ 'is-off': visibleStage >= 2 }">等待 AI 开始起草。</p>
          <p class="zt-demo-wait zt-demo-layer is-working" :class="{ 'is-off': visibleStage !== 2 }">正在参考评估结果和管理目标，起草饮食、运动与执行安排。</p>
          <ul class="zt-demo-rows zt-demo-layer" :class="{ 'is-off': visibleStage < 3, 'is-revealed': visibleStage >= 3 }" :aria-hidden="visibleStage < 3">
          <li><i aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none"><circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" /></svg></i><span>方案目标</span><b>连续观察血压与体重</b></li>
          <li><i aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none"><circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" /></svg></i><span>饮食建议</span><b>三餐定时，多蔬菜少加工食品</b></li>
          <li><i aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none"><circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" /></svg></i><span>运动建议</span><b>快走为主，每周 3 次约 30 分钟</b></li>
          <li><i aria-hidden="true"><svg viewBox="0 0 16 16" width="14" height="14" fill="none"><circle cx="8" cy="8" r="5.2" stroke="currentColor" stroke-width="1.4" /></svg></i><span>阶段目标</span><b>12 周建立记录，每 4 周复盘</b></li>
          </ul>
        </div>
      </section>
    </div>

    <div class="zt-demo-result-slot">
      <CapabilityDemoResult
        :show="ready"
        title="方案草稿已生成，等待健管师确认"
        summary="已起草 12 周管理安排，含饮食、运动和执行计划。"
        :details="planDemo.title + ' · ' + planDemo.version + ' · ' + planDemo.period + '。执行计划：' + (planDemo.modules[3]?.items[0]?.value ?? '') + '。' + collab"
        :play-key="playKey"
      />
    </div>
  </div>
</template>
