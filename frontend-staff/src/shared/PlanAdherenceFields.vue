<script setup lang="ts">
import { ref } from 'vue'
import { PLAN_BLOCKER_OPTIONS, type PlanAdherenceSection } from './labels'

const model = defineModel<PlanAdherenceSection>({ required: true })
const showPicker = ref(false)

function set<K extends keyof PlanAdherenceSection>(key: K, value: PlanAdherenceSection[K]) {
  model.value = { ...model.value, [key]: value }
}

function blockerLabel(value: string) {
  return PLAN_BLOCKER_OPTIONS.find((o) => o.value === value)?.label || '请选择'
}

function pick(value: string) {
  set('mainBlocker', value)
  showPicker.value = false
}
</script>

<template>
  <van-cell
    title="未完成原因"
    is-link
    required
    :value="blockerLabel(model.mainBlocker)"
    @click="showPicker = true"
  />
  <van-field
    :model-value="model.blockerNote"
    rows="2"
    autosize
    type="textarea"
    label="原因说明"
    maxlength="400"
    :required="model.mainBlocker === 'OTHER'"
    :placeholder="model.mainBlocker === 'OTHER' ? '请说明具体原因' : '选填，可补充具体情况'"
    @update:model-value="(v: string) => set('blockerNote', v)"
  />
  <van-field
    :model-value="model.selfRatePct"
    type="digit"
    label="自评执行率"
    required
    maxlength="3"
    placeholder="患者自评 0-100"
    @update:model-value="(v: string) => set('selfRatePct', v)"
  >
    <template #extra>%</template>
  </van-field>
  <van-field
    :model-value="model.planChange"
    rows="2"
    autosize
    type="textarea"
    label="拟调整项"
    required
    maxlength="400"
    placeholder="如降低运动强度、调整打卡时段等"
    @update:model-value="(v: string) => set('planChange', v)"
  />

  <van-popup v-model:show="showPicker" position="bottom" round teleport="body">
    <div class="picker-title">主要未完成原因</div>
    <van-cell
      v-for="o in PLAN_BLOCKER_OPTIONS"
      :key="o.value"
      :title="o.label"
      clickable
      @click="pick(o.value)"
    />
  </van-popup>
</template>

<style scoped>
.picker-title {
  padding: 16px;
  font-weight: 650;
  text-align: center;
  color: var(--hx-ink);
}
</style>
