<script setup lang="ts">
import { computed, ref } from 'vue'
import { AGENT_LOGO, AGENT_NAME } from '../../shared/agent-brand'

export type TodaySuggest = { key: string; text: string; run?: () => void }
export type TodayTaskRow = {
  key: string
  title: string
  done: number
  total: number
  patientLine: string
  tag: string
  tagTone: 'amber' | 'green'
  cta: string
  iconTone: 'blue' | 'green' | 'purple'
  icon: string
  run?: () => void
}
export type TodayWeekDist = { label: string; done: number; total: number }
export type TodayWeekStats = {
  pct: number
  done: number
  total: number
  pending: number
  overdue: number
  deltaLabel: string
  dist: TodayWeekDist[]
}

const props = defineProps<{
  staffName: string
  briefDateLabel: string
  greetLead: string
  pendingCount: number
  focusCount: number
  doneCount: number
  suggestions: TodaySuggest[]
  tasks: TodayTaskRow[]
  week: TodayWeekStats
}>()

const emit = defineEmits<{
  viewAll: []
  suggestMore: []
  send: [text: string]
  chip: [key: string]
}>()

const draft = ref('')

const gaugeOffset = computed(() => {
  const circ = 235
  const pct = Math.max(0, Math.min(100, props.week.pct || 0))
  return circ * (1 - pct / 100)
})

const chips = [
  { key: 'organize', title: '整理患者资料', desc: '快速生成摘要', icon: '/images/capsule-icons/03-report-ocr.png' },
  { key: 'plan', title: '生成管理方案', desc: '个性化建议', icon: '/images/capsule-icons/04-personalized-plan.png' },
  { key: 'followup', title: '安排随访任务', desc: '智能提醒通知', icon: '/images/capsule-icons/05-followup-alert.png' },
  { key: 'effect', title: '分析管理效果', desc: '查看健康报告', icon: '/images/capsule-icons/06-dynamic-profile.png' },
] as const

function onSend() {
  const t = draft.value.trim()
  emit('send', t)
  if (t) draft.value = ''
}

function onChip(key: string) {
  emit('chip', key)
}
</script>

<template>
  <div class="today-ops" aria-label="今日任务安排">
    <div class="to-page">
      <section class="to-hero">
        <div class="to-greet">
          <img class="to-greet-bot" :src="AGENT_LOGO" :alt="AGENT_NAME" />
          <div class="to-greet-bubble">
            <h1>{{ greetLead }}，{{ staffName }}！</h1>
            <p>今天的健管工作我已经为你规划好了。</p>
            <p class="to-greet-date">
              这是你 <u>{{ briefDateLabel }}</u> 的工作简报
            </p>
          </div>
        </div>

        <div class="to-focus-card">
          <div class="to-card-title"><span class="to-ico-star" aria-hidden="true">✦</span> 今日重点</div>
          <div class="to-focus-stats">
            <div>
              <strong class="c-blue">{{ pendingCount }}</strong>
              <span>待完成</span>
            </div>
            <div>
              <strong class="c-amber">{{ focusCount }}</strong>
              <span>重点关注</span>
            </div>
            <div>
              <strong class="c-green">{{ doneCount }}</strong>
              <span>已完成</span>
            </div>
          </div>
        </div>

        <div class="to-suggest-card">
          <div class="to-card-title">
            <span class="to-ico-cal" aria-hidden="true">📅</span>
            建议优先处理
            <button type="button" class="to-more" aria-label="更多建议" @click="emit('suggestMore')">›</button>
          </div>
          <ol v-if="suggestions.length" class="to-suggest-list">
            <li v-for="(s, idx) in suggestions" :key="s.key">
              <i>{{ idx + 1 }}</i>
              <button type="button" class="to-suggest-btn" @click="s.run?.()">{{ s.text }}</button>
            </li>
          </ol>
          <p v-else class="to-empty">今天暂无必须马上处理的事项</p>
        </div>
      </section>

      <section class="to-mid">
        <div class="to-tasks-card">
          <div class="to-sec-head">
            <h2>今日工作任务</h2>
            <button type="button" class="to-link" @click="emit('viewAll')">查看全部 →</button>
          </div>
          <div v-if="!tasks.length" class="to-empty pad">今日任务已清空，可以从下方助手继续推进。</div>
          <div v-for="t in tasks" :key="t.key" class="to-task-row">
            <span class="to-task-ico" :class="t.iconTone" aria-hidden="true">{{ t.icon }}</span>
            <div class="to-task-main">
              <div class="to-task-top">
                <strong>{{ t.title }}</strong>
                <div class="to-bar" aria-hidden="true">
                  <i :style="{ width: `${t.total ? Math.round((t.done / t.total) * 100) : 0}%` }" />
                </div>
                <em class="tag" :class="t.tagTone">{{ t.tag }}</em>
              </div>
              <div class="to-task-sub">需完成 {{ t.done }} / {{ t.total }}</div>
              <div class="to-task-patient">
                <span class="av" aria-hidden="true" />
                {{ t.patientLine }}
              </div>
            </div>
            <button type="button" class="to-task-cta" @click="t.run?.()">{{ t.cta }}</button>
          </div>
        </div>

        <div class="to-week-card">
          <div class="to-sec-head">
            <h2>📊 本周工作进展</h2>
            <span class="to-week-sel">本周</span>
          </div>
          <div class="to-week-top">
            <div class="to-gauge">
              <svg viewBox="0 0 120 70" aria-hidden="true">
                <path
                  d="M10 60 A50 50 0 0 1 110 60"
                  fill="none"
                  stroke="#e2e8f0"
                  stroke-width="12"
                  stroke-linecap="round"
                />
                <path
                  d="M10 60 A50 50 0 0 1 110 60"
                  fill="none"
                  stroke="#3b82f6"
                  stroke-width="12"
                  stroke-linecap="round"
                  stroke-dasharray="235"
                  :stroke-dashoffset="gaugeOffset"
                />
              </svg>
              <div class="to-gauge-label">
                <strong>{{ week.pct }}%</strong>
                <span>{{ week.done }} / {{ week.total }} 项任务</span>
                <em v-if="week.deltaLabel">{{ week.deltaLabel }}</em>
              </div>
            </div>
            <ul class="to-week-legend">
              <li><i class="g" />已完成 <b>{{ week.done }}</b></li>
              <li><i class="b" />待处理 <b>{{ week.pending }}</b></li>
              <li><i class="a" />逾期 <b>{{ week.overdue }}</b></li>
            </ul>
          </div>
          <div class="to-dist">
            <h3>工作分布</h3>
            <div v-for="d in week.dist" :key="d.label" class="to-dist-row">
              <span>{{ d.label }}</span>
              <div class="to-dist-bar">
                <i :style="{ width: `${d.total ? Math.round((d.done / d.total) * 100) : 0}%` }" />
              </div>
              <em>{{ d.done }} / {{ d.total }}</em>
              <b>{{ d.total ? Math.round((d.done / d.total) * 100) : 0 }}%</b>
            </div>
          </div>
        </div>
      </section>

      <section class="to-ai">
        <div class="to-ai-left">
          <img :src="AGENT_LOGO" :alt="AGENT_NAME" />
          <div>
            <div class="to-ai-title">AI 智能协作助手 <em>随时为你服务</em></div>
            <p>你可以直接告诉我想完成的工作，或从下方快捷入口选择：</p>
            <div class="to-ai-input">
              <input
                v-model="draft"
                type="text"
                placeholder="💬 例如：帮我整理一份首诊评估摘要..."
                @keydown.enter.prevent="onSend"
              />
              <button type="button" aria-label="发送" @click="onSend">✈</button>
            </div>
          </div>
        </div>
        <div class="to-ai-chips">
          <button v-for="c in chips" :key="c.key" type="button" @click="onChip(c.key)">
            <img :src="c.icon" alt="" />
            <strong>{{ c.title }}</strong>
            <span>{{ c.desc }}</span>
          </button>
        </div>
      </section>
    </div>
  </div>
</template>

<style src="./today-ops.css"></style>

<style scoped>
.to-link {
  border: none;
  background: transparent;
  color: #2563eb;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  padding: 0;
}

.to-suggest-btn {
  border: none;
  background: transparent;
  padding: 0;
  text-align: left;
  font: inherit;
  color: inherit;
  cursor: pointer;
}

.to-suggest-btn:hover {
  color: #2563eb;
}

.to-empty {
  margin: 0;
  font-size: 13px;
  color: #64748b;
  line-height: 1.45;
}

.to-empty.pad {
  padding: 18px 8px;
}

.to-more {
  border: none;
  background: transparent;
  cursor: pointer;
}
</style>
