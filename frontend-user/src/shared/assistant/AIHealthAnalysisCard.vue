<script setup lang="ts">
import { computed } from 'vue'
import type { AssistantAction } from './assistant-api'
import type { AssistantMdBlock } from './assistant-markdown'
import AIHealthConclusion from './AIHealthConclusion.vue'
import AIHealthMetrics from './AIHealthMetrics.vue'
import AIHealthAlert from './AIHealthAlert.vue'
import AIHealthTaskSummary from './AIHealthTaskSummary.vue'
import AIHealthActions from './AIHealthActions.vue'

/**
 * 健康分析回复卡：按设计图分区展示。
 * 数据仅来自消息 Markdown 块；无字段则不展示对应区域，不编造指标/状态/任务。
 */

const props = defineProps<{
  blocks: AssistantMdBlock[]
  actions?: AssistantAction[]
  blocked?: boolean
  streaming?: boolean
}>()

const emit = defineEmits<{ (e: 'action', path: string): void }>()

const ALERT_HEAD = /^(需要留意|异常提醒|风险提醒|需要关注的变化|需要留意的变化)/u
const TASK_HEAD = /^(今日执行|今日任务|任务完成|今日执行情况)/u

function plain(html: string) {
  return html.replace(/<[^>]+>/g, '').replace(/&nbsp;/g, ' ').trim()
}

function isAlertTitle(t: string) {
  return ALERT_HEAD.test(t.replace(/[:：]\s*$/, ''))
}
function isTaskTitle(t: string) {
  return TASK_HEAD.test(t.replace(/[:：]\s*$/, ''))
}

const partitioned = computed(() => {
  const list = props.blocks || []
  let conclusionHtml = ''
  const metricItems: string[] = []
  let metricsTitle = '相关数据'
  let alertTitle = ''
  let alertBody = ''
  let taskTitle = ''
  let taskBody = ''
  const restHtml: string[] = []

  let tookConclusion = false
  let i = 0
  while (i < list.length) {
    const b = list[i]!

    if (b.type === 'facts') {
      if (b.title) metricsTitle = b.title.replace(/[:：]\s*$/, '') || metricsTitle
      if (/目标|健康目标/.test(metricsTitle)) metricsTitle = '我的健康目标'
      metricItems.push(...b.lines)
      i += 1
      continue
    }

    if (!tookConclusion && b.type === 'p') {
      conclusionHtml = b.lines[0] || ''
      tookConclusion = true
      i += 1
      continue
    }

    if (b.type === 'p') {
      const t = plain(b.lines[0] || '')
      if (isAlertTitle(t) && t.length <= 16) {
        alertTitle = t.replace(/[:：]\s*$/, '')
        i += 1
        const parts: string[] = []
        while (i < list.length) {
          const n = list[i]!
          if (n.type === 'facts') break
          if (n.type === 'p' && (isAlertTitle(plain(n.lines[0] || '')) || isTaskTitle(plain(n.lines[0] || '')))) break
          if (n.type === 'p') parts.push(n.lines[0] || '')
          else if (n.type === 'ul' || n.type === 'ol') parts.push(...n.lines.map((li) => `• ${li}`))
          else break
          i += 1
        }
        alertBody = parts.join('<br>')
        continue
      }
      if (isTaskTitle(t) && t.length <= 16) {
        taskTitle = t.replace(/[:：]\s*$/, '')
        i += 1
        const parts: string[] = []
        while (i < list.length) {
          const n = list[i]!
          if (n.type === 'facts') break
          if (n.type === 'p' && (isAlertTitle(plain(n.lines[0] || '')) || isTaskTitle(plain(n.lines[0] || '')))) break
          if (n.type === 'p') parts.push(n.lines[0] || '')
          else if (n.type === 'ul' || n.type === 'ol') parts.push(...n.lines.map((li) => `• ${li}`))
          else break
          i += 1
        }
        taskBody = parts.join('<br>')
        continue
      }
      restHtml.push(b.lines[0] || '')
      i += 1
      continue
    }

    if (b.type === 'ul' || b.type === 'ol') {
      // 无标题的列表：若尚未有提醒/任务且含「留意/任务」字样，归入对应区；否则并入补充
      const joined = b.lines.map(plain).join(' ')
      if (!alertBody && /留意|偏高|偏低|核对记录|异常/.test(joined) && !/任务/.test(joined)) {
        alertTitle = alertTitle || '需要留意的变化'
        alertBody = b.lines.map((li) => `• ${li}`).join('<br>')
      } else if (!taskBody && /任务|已完成|未完成/.test(joined)) {
        taskTitle = taskTitle || '今日执行情况'
        taskBody = b.lines.map((li) => `• ${li}`).join('<br>')
      } else {
        restHtml.push(
          `<ul class="rest-ul">${b.lines.map((li) => `<li>${li}</li>`).join('')}</ul>`,
        )
      }
      i += 1
      continue
    }

    i += 1
  }

  return {
    conclusionHtml,
    metricsTitle,
    metricItems,
    alertTitle,
    alertBody,
    taskTitle,
    taskBody,
    restHtml,
  }
})
</script>

<template>
  <div class="card" :class="{ streaming }">
    <span v-if="blocked" class="safe">安全提示</span>

    <AIHealthConclusion v-if="partitioned.conclusionHtml" :html="partitioned.conclusionHtml" />

    <AIHealthMetrics
      v-if="partitioned.metricItems.length"
      :title="partitioned.metricsTitle"
      :items="partitioned.metricItems"
    />

    <AIHealthAlert
      v-if="partitioned.alertBody"
      :title="partitioned.alertTitle || '需要留意的变化'"
      :body-html="partitioned.alertBody"
    />

    <AIHealthTaskSummary
      v-if="partitioned.taskBody"
      :title="partitioned.taskTitle || '今日执行情况'"
      :body-html="partitioned.taskBody"
    />

    <section v-if="partitioned.restHtml.length" class="body" aria-label="补充说明">
      <div v-for="(html, i) in partitioned.restHtml" :key="i" class="p" v-html="html" />
    </section>

    <i v-if="streaming" class="caret" aria-hidden="true" />

    <AIHealthActions
      v-if="!streaming && actions?.length"
      :actions="actions"
      @action="emit('action', $event)"
    />
  </div>
</template>

<style scoped>
.card {
  width: 100%;
  max-width: 100%;
  padding: 14px;
  border-radius: 16px;
  border-top-left-radius: 6px;
  background: var(--as-card);
  border: 1px solid var(--as-line);
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);
  color: var(--as-ink);
  box-sizing: border-box;
}
.safe {
  display: inline-block;
  margin-bottom: 8px;
  padding: 0 8px;
  border-radius: 6px;
  background: var(--as-warn-soft);
  color: var(--as-warn-text);
  font-size: 11px;
  font-weight: 700;
}
.body {
  margin: 0 0 10px;
}
.body .p {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 1.55;
  color: var(--as-muted);
}
.body .p:last-child {
  margin-bottom: 0;
}
.body :deep(.rest-ul) {
  margin: 0;
  padding: 0;
  list-style: none;
}
.body :deep(.rest-ul li) {
  position: relative;
  margin: 0 0 6px;
  padding-left: 14px;
}
.body :deep(.rest-ul li::before) {
  content: '';
  position: absolute;
  left: 0;
  top: 0.55em;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #239b72;
}
.caret {
  display: inline-block;
  width: 2px;
  height: 1em;
  margin-left: 2px;
  vertical-align: text-bottom;
  background: var(--as-brand);
  animation: as-blink 1s steps(2, start) infinite;
}
@keyframes as-blink {
  to {
    visibility: hidden;
  }
}
@media (prefers-reduced-motion: reduce) {
  .caret {
    animation: none;
  }
}
</style>
