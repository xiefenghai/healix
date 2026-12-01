<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '../api/http'
import { showToast } from 'vant'
import {
  ledgerDayLabel,
  loadRewardSummary,
  REWARD_TYPE_ICONS,
  setPeerOptOut,
  type RewardBadge,
  type RewardLedgerDay,
  type RewardSummary,
} from '../shared/rewards'
import { loadScienceOverview, type ScienceOverview } from '../shared/science'
import { patientStore } from '../shared/patient-store'

const router = useRouter()
const loading = ref(true)
const summary = ref<RewardSummary | null>(null)
const badges = ref<RewardBadge[]>([])
const ledger = ref<RewardLedgerDay[]>([])
const activeBadge = ref<RewardBadge | null>(null)
const ledgerOpen = ref(false)
const science = ref<ScienceOverview | null>(null)

const patientName = computed(() => {
  const n = String(patientStore.currentPatient.value.name || '').trim()
  return n || ''
})

const earnedCount = computed(() => badges.value.filter((b) => b.earned).length)
const levelPct = computed(() => Math.round((summary.value?.level?.progress ?? 0) * 100))
const toNext = computed(() => {
  const lv = summary.value?.level
  if (!lv?.nextThreshold) return null
  return Math.max(0, lv.nextThreshold - lv.lifetime)
})

const challengePct = computed(() => {
  const c = summary.value?.challenge
  if (!c) return 0
  const r = Number(c.progressRatio)
  if (Number.isFinite(r) && r >= 0) return Math.min(100, Math.round(r * 100))
  if (c.target > 0) return Math.min(100, Math.round((c.progress / c.target) * 100))
  return 0
})

const challengeDone = computed(() => String(summary.value?.challenge?.status || '').toUpperCase() === 'DONE')

const flameTip = computed(() => {
  const s = summary.value
  if (!s) return ''
  if (s.todayActive) return '今天已打卡，火苗续上了'
  if (s.streak > 0) return '今天完成任意 1 项方案任务、服药或测量，火苗 +1'
  return '完成任意 1 项方案任务、服药或测量，点燃火苗'
})

/** 周挑战 → 真实记录入口（按 kind，不编造路径） */
function challengeActionPath(kind?: string | null): string {
  const k = String(kind || '').toUpperCase()
  if (k.includes('PHOTO') || k.includes('MEAL') || k.includes('DIET')) return '/diet/add'
  if (k.includes('VITAL') || k.includes('BP') || k.includes('GLUCOSE')) return '/record-hub'
  if (k.includes('FULL') || k.includes('PLAN')) return '/care-plan'
  return '/record-hub'
}

onMounted(async () => {
  try {
    void patientStore.refresh()
    summary.value = await loadRewardSummary()
    if (!summary.value) return
    const [b, l, s] = await Promise.all([
      api<{ data: RewardBadge[] }>('/api/c/v1/rewards/badges'),
      api<{ data: RewardLedgerDay[] }>('/api/c/v1/rewards/ledger?days=30'),
      loadScienceOverview(),
    ])
    badges.value = b.data || []
    ledger.value = l.data || []
    science.value = s
  } finally {
    loading.value = false
  }
})

function badgeDate(d?: string | null) {
  return d ? String(d).slice(0, 10).replace(/-/g, '.') : ''
}

function itemTime(createdAt?: string | null) {
  const raw = String(createdAt || '')
  const m = raw.match(/T(\d{2}:\d{2})/) || raw.match(/\s(\d{2}:\d{2})/)
  return m?.[1] || ''
}

function openScience() {
  void router.push('/science')
}

function goChallenge() {
  const kind = summary.value?.challenge?.kind
  void router.push(challengeActionPath(kind))
}

async function togglePeer() {
  if (!summary.value?.peer) return
  const next = !summary.value.peer.optOut
  const peer = await setPeerOptOut(next)
  if (peer && summary.value) {
    summary.value = { ...summary.value, peer }
    showToast(next ? '已关闭同期对比' : '已开启同期对比')
  }
}
</script>

<template>
  <div class="ach-page">
    <van-nav-bar left-arrow :border="false" class="nav" @click-left="router.back()">
      <template #title>
        <span class="nav-title-row">
          <span>我的成就</span>
          <em v-if="patientName" class="patient-pill">{{ patientName }}</em>
        </span>
      </template>
    </van-nav-bar>

    <van-loading v-if="loading" vertical class="loading">加载中</van-loading>

    <van-empty v-else-if="!summary" description="所在机构暂未开启成就激励" image-size="72" />

    <template v-else>
      <section class="flame-card">
        <div class="flame-main">
          <span class="flame-icon" :class="{ dim: !summary.todayActive }">🔥</span>
          <div>
            <p class="flame-num"><strong>{{ summary.streak }}</strong> 天</p>
            <p class="flame-label">连续打卡</p>
          </div>
        </div>
        <div class="freeze" aria-label="保护卡">
          <span v-for="i in 2" :key="i" class="freeze-card" :class="{ on: i <= summary.freezeCards }">🛡️</span>
          <em>保护卡 {{ summary.freezeCards }}/2</em>
        </div>
        <p class="flame-tip">{{ flameTip }}</p>
        <p class="flame-sub">最长 {{ summary.bestStreak }} 天 · 每连续 7 天得 1 张保护卡，漏打一天自动使用</p>
      </section>

      <button
        v-if="science?.enabled"
        type="button"
        class="science-card"
        @click="openScience"
      >
        <span class="sci-ico" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <path
              d="M5 5.5A2.5 2.5 0 017.5 3H11v15.2H7.5A2.5 2.5 0 005 15.7V5.5z"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linejoin="round"
            />
            <path
              d="M19 5.5A2.5 2.5 0 0016.5 3H13v15.2h3.5a2.5 2.5 0 002.5-2.5V5.5z"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linejoin="round"
            />
            <path d="M13 6.5h2.2M13 10h2.2" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
          </svg>
        </span>
        <span class="sci-copy">
          <template v-if="science.holdText">{{ science.holdText }}</template>
          <template v-else-if="science.canOpen && science.today">
            今日科普：{{ science.today.title }}
          </template>
          <template v-else-if="science.canOpen">今日科普：完成待办后可阅读</template>
          <template v-else-if="science.today">今日科普：{{ science.today.title }}</template>
          <template v-else>今日科普：已看 {{ science.watchedCount }}/{{ science.totalCount }}</template>
        </span>
        <span class="sci-cta">去阅读 ›</span>
      </button>

      <section v-if="summary.level" class="card level-card">
        <div class="level-head">
          <span class="lv">Lv{{ summary.level.level }}</span>
          <strong>{{ summary.level.title }}</strong>
          <span v-if="summary.level.nextTitle" class="next">下一级 · {{ summary.level.nextTitle }}</span>
          <span v-else class="next">已满级</span>
        </div>
        <div class="bar"><i :style="{ width: levelPct + '%' }" /></div>
        <p class="level-foot">
          累计 {{ summary.level.lifetime }} 健康豆
          <template v-if="toNext != null"> · 再得 {{ toNext }} 豆升级</template>
        </p>
      </section>

      <section class="card beans">
        <div class="bean">
          <span>健康豆</span>
          <strong>{{ summary.points }}</strong>
        </div>
        <div class="bean">
          <span>本周获得</span>
          <strong>+{{ summary.weekPoints }}</strong>
        </div>
        <div class="bean">
          <span>今日获得</span>
          <strong>+{{ summary.todayPoints }}</strong>
        </div>
      </section>

      <section v-if="summary.challenge" class="card challenge-card">
        <div class="sec-head">
          <h2><span>本周挑战</span></h2>
          <em class="ch-reward">达成 +50 豆</em>
        </div>
        <div class="ch-body">
          <span class="ch-ico" aria-hidden="true">
            <svg viewBox="0 0 48 48" fill="none">
              <circle cx="24" cy="24" r="18" stroke="#239B72" stroke-width="2.4" opacity=".28" />
              <circle cx="24" cy="24" r="12" stroke="#239B72" stroke-width="2.4" opacity=".55" />
              <circle cx="24" cy="24" r="5.2" fill="#239B72" />
              <path
                d="M24 6v4.5M24 37.5V42M6 24h4.5M37.5 24H42"
                stroke="#239B72"
                stroke-width="2.2"
                stroke-linecap="round"
                opacity=".7"
              />
            </svg>
          </span>
          <div class="ch-copy">
            <strong>{{ summary.challenge.title }}</strong>
            <p>
              {{ summary.challenge.progress }} / {{ summary.challenge.target }}
              <template v-if="challengeDone"> · 已完成</template>
              <template v-else> · 周日结束</template>
            </p>
            <div class="ch-bar" aria-hidden="true">
              <i :style="{ width: `${challengePct}%` }" />
            </div>
          </div>
          <span v-if="challengeDone" class="ch-done">已达成</span>
          <button v-else type="button" class="ch-cta" @click="goChallenge">去完成 ›</button>
        </div>
      </section>

      <section v-if="summary.peer" class="card peer-card">
        <div class="sec-head">
          <h2><span>同期对比</span></h2>
          <button type="button" class="peer-toggle" @click="togglePeer">
            {{ summary.peer.optOut ? '开启对比' : '关闭对比' }}
          </button>
        </div>
        <p v-if="summary.peer.optOut" class="peer-muted">你已关闭对比，也不再计入他人的百分位计算</p>
        <p v-else-if="summary.peer.available" class="peer-main">
          本周打卡天数超过 <strong>{{ summary.peer.percentile }}%</strong> 的同期伙伴
          <em>（同机构入组 ±30 天，共 {{ summary.peer.poolSize }} 人，匿名）</em>
        </p>
        <p v-else class="peer-muted">同期人数不足 10 人时暂不展示对比</p>
      </section>

      <section class="card">
        <div class="sec-head">
          <h2><span>徽章墙</span></h2>
          <em>{{ earnedCount }}/{{ badges.length }}</em>
        </div>
        <div class="badge-grid">
          <button
            v-for="b in badges"
            :key="b.code"
            type="button"
            class="badge"
            :class="{ off: !b.earned, outcome: b.kind === 'OUTCOME' }"
            @click="activeBadge = b"
          >
            <span class="badge-icon">{{ b.icon }}</span>
            <span class="badge-name">{{ b.name }}</span>
          </button>
        </div>
      </section>

      <section class="card ledger-fold">
        <button
          type="button"
          class="ledger-toggle"
          :aria-expanded="ledgerOpen"
          @click="ledgerOpen = !ledgerOpen"
        >
          <div class="ledger-toggle-main">
            <strong>健康豆明细</strong>
            <span>近 30 天</span>
          </div>
          <em class="chev" :class="{ open: ledgerOpen }">›</em>
        </button>
        <div v-show="ledgerOpen" class="ledger-body">
          <van-empty v-if="!ledger.length" description="还没有健康豆，完成今天的任务试试" image-size="56" />
          <div v-for="day in ledger" :key="day.date" class="ledger-day">
            <div class="ledger-date">
              <span>{{ ledgerDayLabel(day.date) }}</span>
              <strong :class="{ neg: day.total < 0 }">{{ day.total >= 0 ? '+' : '' }}{{ day.total }}</strong>
            </div>
            <ul>
              <li v-for="(it, i) in day.items" :key="i">
                <span class="ico">{{ REWARD_TYPE_ICONS[it.bizType] || '•' }}</span>
                <div class="li-main">
                  <span class="ttl">{{ it.title }}</span>
                  <em v-if="itemTime(it.createdAt)" class="li-time">{{ itemTime(it.createdAt) }}</em>
                </div>
                <span class="pts" :class="{ neg: it.points < 0 }">{{ it.points > 0 ? '+' : '' }}{{ it.points }}</span>
              </li>
            </ul>
          </div>
          <p class="rules">
            每完成 1 项方案任务、服药、测量、饮食或运动记录 +5；阅读管理报告 +10；全勤日 +20；新徽章 +30；完成周挑战 +50；每日最多 80（全勤日、徽章、周挑战不计入上限）。
            健管师代录不计；超过 24 小时补录不计；明显不合理的测量值不计。昨天漏打的任务今天可在「管理方案」里补打。
          </p>
        </div>
      </section>
    </template>

    <van-popup :show="!!activeBadge" round class="badge-pop" @update:show="(v: boolean) => !v && (activeBadge = null)">
      <div v-if="activeBadge" class="pop">
        <span class="pop-icon" :class="{ off: !activeBadge.earned }">{{ activeBadge.icon }}</span>
        <h3>{{ activeBadge.name }}</h3>
        <p v-if="activeBadge.earned">{{ badgeDate(activeBadge.earnedDate) }} 获得</p>
        <p v-else>未解锁</p>
        <p class="cond">
          <template v-if="activeBadge.earned">徽章说明</template>
          <template v-else>解锁条件</template>
          · {{ activeBadge.condition || '完成对应健康行为后自动解锁' }}
        </p>
      </div>
    </van-popup>
  </div>
</template>

<style scoped>
.ach-page {
  min-height: 100vh;
  padding-bottom: 28px;
  background: var(--hx-bg);
}
.nav {
  background: transparent;
}
.nav-title-row {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  max-width: 78vw;
}
.patient-pill {
  max-width: 7.5em;
  padding: 2px 8px;
  border-radius: 999px;
  background: #e8f6f1;
  color: #239b72;
  font-style: normal;
  font-size: 11px;
  font-weight: 700;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.loading {
  padding: 60px 0;
}
.flame-card {
  margin: 8px 16px 14px;
  padding: 18px 18px 14px;
  border-radius: var(--hx-card-radius, 16px);
  color: #fff;
  background: linear-gradient(135deg, #28ad7f 0%, #1b8762 100%);
  box-shadow: 0 8px 20px rgba(27, 135, 98, 0.28);
  position: relative;
}
.science-card {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  margin: 0 16px 14px;
  padding: 12px 14px;
  border: 0;
  border-radius: 14px;
  background: #e8f6f1;
  box-sizing: border-box;
  text-align: left;
  cursor: pointer;
  font-family: inherit;
  -webkit-tap-highlight-color: transparent;
}
.sci-ico {
  flex: none;
  width: 30px;
  height: 30px;
  border-radius: 9px;
  background: #ecfdf5; /* emerald-50 */
  color: #059669; /* emerald-600，对比更实 */
  display: grid;
  place-items: center;
  box-shadow: inset 0 0 0 1px rgba(5, 150, 105, 0.12);
}
.sci-ico svg {
  width: 16px;
  height: 16px;
  display: block;
  stroke-width: 2;
}
.sci-copy {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  color: #134e3a;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sci-cta {
  flex: none;
  color: #94a3b8;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  letter-spacing: 0.01em;
}
.flame-main {
  display: flex;
  align-items: center;
  gap: 12px;
}
.flame-icon {
  font-size: 44px;
  line-height: 1;
  filter: drop-shadow(0 4px 8px rgba(0, 0, 0, 0.15));
}
.flame-icon.dim {
  opacity: 0.6;
}
.flame-num {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
}
.flame-num strong {
  font-size: 40px;
  font-weight: 800;
  letter-spacing: -0.02em;
  margin-right: 2px;
}
.flame-label {
  margin: 0;
  font-size: 12px;
  opacity: 0.9;
}
.freeze {
  position: absolute;
  top: 14px;
  right: 14px;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 4px 8px 4px 6px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.16);
}
.freeze-card {
  font-size: 14px;
  opacity: 0.35;
  filter: grayscale(1);
}
.freeze-card.on {
  opacity: 1;
  filter: none;
}
.freeze em {
  font-style: normal;
  font-size: 11px;
  margin-left: 4px;
  opacity: 0.95;
  font-weight: 600;
}
.flame-tip {
  margin: 12px 0 4px;
  padding: 8px 10px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.16);
  font-size: 13px;
  font-weight: 600;
}
.flame-sub {
  margin: 0;
  font-size: 11px;
  opacity: 0.85;
}
.card {
  margin: 0 16px 14px;
  padding: 16px;
  border-radius: var(--hx-card-radius, 16px);
  background: #fff;
  box-shadow: var(--hx-card-shadow);
}
.ledger-fold {
  padding: 0;
  overflow: hidden;
}
.ledger-toggle {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}
.ledger-toggle-main {
  flex: 1;
  min-width: 0;
}
.ledger-toggle-main strong {
  display: block;
  font-size: 16px;
  color: var(--hx-text);
}
.ledger-toggle-main span {
  display: block;
  margin-top: 4px;
  font-size: 13px;
  color: var(--hx-muted);
}
.chev {
  font-style: normal;
  font-size: 22px;
  line-height: 1;
  color: var(--hx-muted);
  transform: rotate(90deg);
  transition: transform 0.15s ease;
}
.chev.open {
  transform: rotate(-90deg);
}
.ledger-body {
  padding: 0 16px 16px;
  border-top: 1px solid #eef3f1;
  animation: ledger-in 0.18s ease;
}
@keyframes ledger-in {
  from {
    opacity: 0;
    transform: translateY(-4px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
.level-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.lv {
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--hx-teal-600);
  color: #fff;
  font-size: 12px;
  font-weight: 800;
}
.level-head strong {
  font-size: 16px;
  color: var(--hx-text);
}
.level-head .next {
  margin-left: auto;
  font-size: 12px;
  color: var(--hx-muted);
}
.bar {
  height: 8px;
  margin: 12px 0 8px;
  border-radius: 999px;
  background: #f1f5f9; /* slate-100，统一底座，去掉蓝底割裂 */
  overflow: hidden;
}
.bar i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #34d399 0%, #059669 100%); /* emerald-400 → 600 */
}
.level-foot {
  margin: 0;
  font-size: 12px;
  color: var(--hx-muted);
}
.beans {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  text-align: center;
  padding: 14px 8px;
}
.bean + .bean {
  border-left: 1px solid var(--hx-n-100);
}
.bean span {
  display: block;
  font-size: 12px;
  color: var(--hx-muted);
}
.bean strong {
  display: block;
  margin-top: 4px;
  font-size: 22px;
  font-weight: 800;
  color: #10b981;
  font-variant-numeric: tabular-nums;
}
.challenge-card .sec-head {
  margin-bottom: 14px;
}
.ch-reward {
  padding: 3px 8px;
  border-radius: 999px;
  background: #fff4e8;
  color: #c26a2d !important;
  font-weight: 700;
}
.ch-body {
  display: flex;
  align-items: center;
  gap: 12px;
}
.ch-ico {
  flex: none;
  width: 48px;
  height: 48px;
  border-radius: 14px;
  background: #e8f6f1;
  display: grid;
  place-items: center;
}
.ch-ico svg {
  width: 34px;
  height: 34px;
  display: block;
}
.ch-copy {
  flex: 1;
  min-width: 0;
}
.ch-copy strong {
  display: block;
  font-size: 15px;
  font-weight: 800;
  color: var(--hx-text);
  line-height: 1.3;
}
.ch-copy p {
  margin: 4px 0 8px;
  font-size: 12px;
  color: var(--hx-muted);
  line-height: 1.4;
}
.ch-bar {
  height: 6px;
  border-radius: 999px;
  background: #e8f4f4;
  overflow: hidden;
}
.ch-bar i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #28ad7f 0%, #239b72 100%);
}
.ch-cta {
  flex: none;
  border: 0;
  padding: 7px 10px;
  border-radius: 999px;
  background: #e8f6f1;
  color: #239b72;
  font-size: 12px;
  font-weight: 700;
  font-family: inherit;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.ch-done {
  flex: none;
  padding: 6px 10px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #64748b;
  font-size: 12px;
  font-weight: 700;
}
.peer-muted,
.peer-main {
  margin: 0;
  font-size: 12px;
  color: var(--hx-muted);
  line-height: 1.5;
}
.peer-main strong {
  color: #239b72;
  font-size: 22px;
  font-weight: 900;
}
.peer-main em {
  display: block;
  margin-top: 4px;
  font-style: normal;
  font-size: 11px;
}
.peer-toggle {
  border: 0;
  background: transparent;
  color: var(--hx-teal, var(--hx-teal-600));
  font-size: 12px;
  font-weight: 700;
}
.sec-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 12px;
}
.sec-head h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: var(--hx-text);
}
.sec-head h2 span {
  background: linear-gradient(transparent 60%, #a7f3d0 60%);
}
.sec-head em {
  font-style: normal;
  font-size: 12px;
  color: var(--hx-muted);
}
.badge-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px 10px;
}
.badge {
  border: 0;
  background: transparent;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 0;
  font-family: inherit;
  cursor: pointer;
}
.badge-icon {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  font-size: 26px;
  background: radial-gradient(circle at 32% 28%, #e8f6f1 0%, #d8f0e4 42%, #f5e6c8 100%);
  box-shadow: 0 4px 12px rgba(35, 155, 114, 0.18);
}
.badge.outcome .badge-icon {
  background: radial-gradient(circle at 32% 28%, #ecfdf5 0%, #d1fae5 48%, #f5e6c8 100%);
  box-shadow: 0 4px 12px rgba(35, 155, 114, 0.2);
}
.badge.off .badge-icon {
  background: #f1f5f9;
  box-shadow: none;
  filter: none;
  opacity: 1;
  color: #94a3b8;
  -webkit-text-fill-color: #94a3b8;
}
.badge-name {
  font-size: 12px;
  color: var(--hx-text);
  line-height: 1.25;
  text-align: center;
}
.badge.off .badge-name {
  color: #94a3b8;
}
.ledger-day + .ledger-day {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed #edf1f4;
}
.ledger-date {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 700;
  color: var(--hx-text);
  margin-bottom: 4px;
}
.ledger-date strong {
  color: #239b72;
}
.ledger-day ul {
  list-style: none;
  margin: 0;
  padding: 0;
}
.ledger-day li {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 0;
  font-size: 12px;
  color: #4b5a67;
}
.ico {
  width: 18px;
  text-align: center;
}
.li-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ttl {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--hx-text);
  font-weight: 600;
}
.li-time {
  font-style: normal;
  font-size: 11px;
  color: var(--hx-muted);
}
.pts {
  font-weight: 800;
  color: #239b72;
  font-variant-numeric: tabular-nums;
  font-size: 14px;
}
.neg {
  color: var(--hx-n-500) !important;
}
.rules {
  margin: 12px 0 0;
  padding: 10px 12px;
  border-radius: 12px;
  background: #f7fafa;
  font-size: 11px;
  line-height: 1.6;
  color: var(--hx-muted);
}
.badge-pop {
  width: 260px;
}
.pop {
  padding: 22px 18px 18px;
  text-align: center;
}
.pop-icon {
  font-size: 48px;
}
.pop-icon.off {
  filter: grayscale(1);
  opacity: 0.45;
}
.pop h3 {
  margin: 8px 0 4px;
  font-size: 17px;
}
.pop p {
  margin: 0;
  font-size: 12px;
  color: var(--hx-muted);
}
.pop .cond {
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: 10px;
  background: #e8f6f1;
  color: #1b8762;
  font-size: 13px;
  line-height: 1.45;
}
@media (max-width: 375px) {
  .nav-title-row {
    gap: 6px;
  }
  .patient-pill {
    max-width: 5.5em;
    padding: 2px 6px;
    font-size: 10px;
  }
  .flame-card {
    margin: 8px 12px 12px;
    padding: 16px 14px 12px;
  }
  .science-card,
  .card {
    margin-left: 12px;
    margin-right: 12px;
  }
  .ch-body {
    gap: 10px;
  }
  .ch-cta {
    padding: 6px 8px;
    font-size: 11px;
  }
  .badge-grid {
    gap: 12px 8px;
  }
  .badge-icon {
    width: 52px;
    height: 52px;
  }
}
</style>
