<script setup lang="ts">
import WbIcon from './WbIcon.vue'
import type { WbWorkflow } from './workbench-data'

defineProps<{ workflow: WbWorkflow }>()
defineEmits<{ advance: []; adjust: [] }>()
</script>

<template>
  <div class="wf">
    <header class="wf-head">
      <span class="wf-avatar">{{ workflow.patientName.slice(0, 1) }}</span>
      <div>
        <strong>{{ workflow.patientName }}</strong>
        <p>{{ workflow.profile }}</p>
      </div>
      <em>示例患者</em>
    </header>

    <div class="wf-grid">
      <section>
        <h4><WbIcon name="chart" :size="14" />评估要点</h4>
        <dl>
          <div v-for="a in workflow.assessment" :key="a.label">
            <dt>{{ a.label }}</dt>
            <dd :class="{ 'is-warn': a.warn }">{{ a.value }}</dd>
          </div>
        </dl>
      </section>
      <section>
        <h4><WbIcon name="file" :size="14" />管理方案初稿</h4>
        <dl>
          <div v-for="p in workflow.plan" :key="p.label">
            <dt>{{ p.label }}</dt>
            <dd>{{ p.value }}</dd>
          </div>
        </dl>
      </section>
    </div>

    <section v-if="workflow.stage !== 'plan'" class="wf-follow">
      <h4><WbIcon name="bell" :size="14" />随访安排</h4>
      <ol>
        <li v-for="f in workflow.followups" :key="f.when">
          <b>{{ f.when }}</b>
          <span>{{ f.what }}</span>
        </li>
      </ol>
    </section>

    <footer class="wf-foot">
      <template v-if="workflow.stage === 'plan'">
        <span>确认后将生成随访安排</span>
        <button type="button" class="wb-btn is-outline is-sm" @click="$emit('adjust')">调整方案</button>
        <button type="button" class="wb-btn is-primary is-sm" @click="$emit('advance')">确认方案</button>
      </template>
      <template v-else-if="workflow.stage === 'followup'">
        <span>方案已确认，请核对随访节点</span>
        <button type="button" class="wb-btn is-primary is-sm" @click="$emit('advance')">启用随访提醒</button>
      </template>
      <p v-else class="wf-done">
        <WbIcon name="check" :size="14" />示例：已为{{ workflow.patientName }}启用方案和随访提醒
      </p>
    </footer>
  </div>
</template>

<style scoped>
.wf {
  margin-top: 10px;
  border: 1px solid var(--wb-line);
  border-radius: 12px;
  background: #fff;
  overflow: hidden;
}

.wf-head {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 14px;
  background: var(--wb-blue-soft);
}

.wf-avatar {
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: #fff;
  color: var(--wb-blue-ink);
  font-weight: 600;
}

.wf-head div {
  flex: 1;
  min-width: 0;
}

.wf-head strong {
  font-size: 14px;
  color: var(--wb-ink);
}

.wf-head p {
  margin: 2px 0 0;
  font-size: 12px;
  color: #3b5b8f;
}

.wf-head em {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 999px;
  background: #fff;
  color: var(--wb-blue-ink);
  font-style: normal;
  font-size: 11px;
  font-weight: 600;
}

.wf-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.wf-grid section,
.wf-follow {
  padding: 12px 14px;
}

.wf-grid section + section {
  border-left: 1px solid var(--wb-line);
}

.wf-follow {
  border-top: 1px solid var(--wb-line);
}

h4 {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 10px;
  font-size: 13px;
  font-weight: 600;
  color: var(--wb-ink);
}

h4 svg {
  color: var(--wb-blue);
}

dl {
  display: grid;
  gap: 8px;
  margin: 0;
}

dl div {
  display: grid;
  grid-template-columns: 4.2em minmax(0, 1fr);
  gap: 8px;
  font-size: 13px;
  line-height: 1.5;
}

dt {
  color: var(--wb-mute);
}

dd {
  margin: 0;
  color: var(--wb-ink);
}

dd.is-warn {
  color: #b45309;
}

ol {
  display: grid;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 13px;
}

li {
  display: flex;
  gap: 12px;
}

li b {
  width: 4.5em;
  flex-shrink: 0;
  font-weight: 600;
  color: var(--wb-blue-ink);
}

.wf-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  border-top: 1px solid var(--wb-line);
  background: #fafbfc;
}

.wf-foot > span {
  flex: 1;
  font-size: 12px;
  color: var(--wb-mute);
}

.wf-done {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  color: #047857;
}

@media (max-width: 1100px) {
  .wf-grid {
    grid-template-columns: 1fr;
  }

  .wf-grid section + section {
    border-left: 0;
    border-top: 1px solid var(--wb-line);
  }
}
</style>
