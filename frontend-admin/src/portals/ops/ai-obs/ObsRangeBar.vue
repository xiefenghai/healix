<script setup lang="ts">
import { defaultRange } from './obsTime'

const from = defineModel<string>('from', { required: true })
const to = defineModel<string>('to', { required: true })

const props = defineProps<{ loading?: boolean; maxHint?: string }>()
const emit = defineEmits<{ search: [] }>()

function reset24h() {
  const r = defaultRange(24)
  from.value = r.from
  to.value = r.to
  emit('search')
}
</script>

<template>
  <div class="range-bar">
    <el-date-picker
      v-model="from"
      type="datetime"
      value-format="YYYY-MM-DDTHH:mm:ss"
      placeholder="开始"
      :clearable="false"
    />
    <span class="sep">至</span>
    <el-date-picker
      v-model="to"
      type="datetime"
      value-format="YYYY-MM-DDTHH:mm:ss"
      placeholder="结束"
      :clearable="false"
    />
    <el-button type="primary" :loading="props.loading" @click="emit('search')">查询</el-button>
    <el-button text @click="reset24h">近 24 小时</el-button>
    <span v-if="props.maxHint" class="hint">{{ props.maxHint }}</span>
  </div>
</template>

<style scoped>
.range-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 16px;
}
.sep {
  color: var(--el-text-color-secondary);
}
.hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
