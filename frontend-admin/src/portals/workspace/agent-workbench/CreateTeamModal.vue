<script setup lang="ts">
import { ref } from 'vue'
import TeamForm from './TeamForm.vue'
import WbOverlay from './WbOverlay.vue'
import type { WbTeam } from './workbench-data'

defineProps<{ open: boolean; presetName: string }>()
const emit = defineEmits<{ close: []; created: [team: WbTeam, own: boolean] }>()

const formRef = ref<InstanceType<typeof TeamForm> | null>(null)

function close() {
  if (!formRef.value?.creating) emit('close')
}
</script>

<template>
  <WbOverlay :open="open" title="创建健管组" desc="建立服务分组后，可随时添加协作健管师、医生并认领患者" @close="close">
    <TeamForm ref="formRef" :preset-name="presetName" autofocus @created="(team, own) => emit('created', team, own)" />
    <template #footer>
      <button type="button" class="wb-btn is-ghost" :disabled="formRef?.creating" @click="close">取消</button>
      <button
        type="submit"
        class="wb-btn is-primary"
        :form="formRef?.formId"
        :disabled="!formRef || formRef.creating || formRef.loading"
      >
        {{ formRef?.creating ? '创建中…' : '创建健管组' }}
      </button>
    </template>
  </WbOverlay>
</template>
