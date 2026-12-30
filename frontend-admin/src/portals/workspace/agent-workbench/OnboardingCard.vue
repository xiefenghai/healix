<script setup lang="ts">
import { computed, ref } from 'vue'
import AgentAvatar from './AgentAvatar.vue'
import TeamForm from './TeamForm.vue'
import type { WbTeam } from './workbench-data'

const props = defineProps<{ step: number; teamName?: string; poolCount: number; mineCount: number }>()

defineEmits<{
  created: [team: WbTeam, own: boolean]
  primary: []
  archive: []
}>()

const formRef = ref<InstanceType<typeof TeamForm> | null>(null)

const copy = computed(() => {
  const team = props.teamName ? `「${props.teamName}」` : '健管组'
  if (props.step === 2) {
    return props.poolCount
      ? {
          title: '认领你的第一位患者',
          desc: `${team}已创建，公共池有 ${props.poolCount} 位患者待认领`,
          action: '从公共池认领患者',
        }
      : {
          title: '新建你的第一位患者',
          desc: `${team}已创建，公共池暂无待认领患者`,
          action: '新建患者档案',
        }
  }
  if (props.step === 3) {
    return {
      title: '开始管理患者',
      desc: `${team}里已有 ${props.mineCount} 位患者，也可以在左侧选择任意一位`,
      action: '开始管理第一位患者',
    }
  }
  return {
    title: '创建健管组',
    desc: '健管组可以邀请机构内的其他健管师、医生一起协作管理患者',
    action: props.poolCount ? '创建并认领患者' : '创建并新建患者',
  }
})

defineExpose({ focus: () => formRef.value?.focus() })
</script>

<template>
  <section class="ob" aria-labelledby="ob-title">
    <header class="ob-head">
      <AgentAvatar class="ob-logo" />
      <h2 id="ob-title">{{ copy.title }}</h2>
      <p>{{ copy.desc }}</p>
    </header>

    <TeamForm v-if="step === 1" ref="formRef" @created="(team, own) => $emit('created', team, own)">
      <template #default="{ creating, loading }">
        <button type="submit" class="wb-btn is-primary ob-submit" :disabled="creating || loading">
          {{ creating ? '创建中…' : copy.action }}
        </button>
      </template>
    </TeamForm>

    <div v-else class="ob-next">
      <button type="button" class="wb-btn is-primary ob-submit" @click="$emit('primary')">{{ copy.action }}</button>
      <button
        v-if="step === 2 && poolCount"
        type="button"
        class="wb-btn is-outline ob-submit"
        @click="$emit('archive')"
      >
        新建患者档案
      </button>
    </div>
  </section>
</template>

<style scoped>
.ob {
  width: 100%;
  max-width: 460px;
  margin: auto;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  padding: 32px 36px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04), 0 12px 40px rgba(30, 64, 120, 0.1);
  animation: ob-in 0.32s cubic-bezier(0.22, 1, 0.36, 1);
}

@keyframes ob-in {
  from { opacity: 0; transform: translateY(8px); }
}

.ob-head {
  display: flex;
  flex-direction: column;
  align-items: center;
  margin-bottom: 24px;
  text-align: center;
}

.ob-logo {
  width: 56px;
  height: 56px;
  margin-bottom: 14px;
  border-radius: 14px;
}

.ob-head h2 {
  margin: 0;
  font-size: 22px;
  font-weight: 700;
  line-height: 1.3;
  color: var(--wb-ink);
}

.ob-head p {
  margin: 6px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--wb-mute);
  text-wrap: balance;
}

.ob-next {
  display: grid;
  gap: 10px;
}

.ob .ob-submit {
  width: 100%;
  height: 44px;
  font-size: 15px;
}

.ob :deep(.tf) .ob-submit {
  margin-top: 8px;
}

@media (max-height: 860px) {
  .ob {
    padding: 20px 28px;
  }

  .ob-head {
    margin-bottom: 16px;
  }

  .ob-logo {
    width: 44px;
    height: 44px;
    margin-bottom: 8px;
    border-radius: 12px;
  }

  .ob-head h2 {
    font-size: 20px;
  }

  .ob :deep(.tf) {
    gap: 12px;
  }

  .ob :deep(.tf-field) {
    gap: 6px;
  }

  .ob :deep(.tf input),
  .ob :deep(.tf select) {
    height: 36px;
  }

  .ob .ob-submit {
    height: 40px;
  }

  .ob :deep(.tf) .ob-submit {
    margin-top: 4px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ob {
    animation: none;
  }
}
</style>
