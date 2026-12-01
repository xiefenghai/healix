<script setup lang="ts">
/**
 * 兼容旧入口：内部转调 RecordIcon，保证全站记录图标同源。
 * 新代码请直接使用 <RecordIcon name="weight" />。
 */
import RecordIcon from './RecordIcon.vue'
import type { RecordIconName } from './RecordIcon.vue'

export type RecordEntryLineKind = RecordIconName

withDefaults(
  defineProps<{
    type: RecordEntryLineKind
    size?: number
  }>(),
  { size: 48 },
)
</script>

<template>
  <RecordIcon :name="type" :size="size" />
</template>
