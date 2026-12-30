<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, getCurrentOrgId, getCurrentOrgName, orgSessionTick } from '../../shared/http'
import { debounce } from '../../shared/debounce'
import { formatGender } from '../../shared/enums'
import { checkinStatus } from '../../shared/rewards'
import { getPatientAvatarSrc } from '../../shared/patient-avatar'
import ChangeCareTeamDialog from './ChangeCareTeamDialog.vue'
import CreateArchiveDrawer from './CreateArchiveDrawer.vue'
import PatientsFilterSelect from './PatientsFilterSelect.vue'

interface OrgPatientListItem {
  peopleId: string
  displayName: string
  gender?: string
  birthday?: string | number[]
  avatarUrl?: string | null
  identityMask?: string
  identityType?: string
  careTeamId?: string | null
  careTeamName?: string | null
  joinedAt?: string
  /** C 端就诊人是否已关联 */
  clientLinked?: boolean | null
  clientCardCount?: number | null
  diseaseLabels?: string[]
  assessmentTags?: Array<{
    engineCode?: string
    text: string
    tone?: string
    title?: string
  }>
  primaryCareManagerStaffId?: string | null
  primaryCareManagerName?: string | null
  archiveCompletenessPercent?: number | null
  watched?: boolean | null
  streakDays?: number | null
  todayActions?: number | null
  inactiveDays?: number | null
}

interface CareTeamListItem {
  id: string
  name: string
}

type ListTab = 'all' | 'highRisk' | 'unassigned' | 'watched'

interface HealthTag {
  key: string
  text: string
  title?: string
  tone: 'rose' | 'amber' | 'sky' | 'indigo' | 'mint'
}

const PAGE_SIZE_OPTIONS = [8, 10, 15, 20] as const

const router = useRouter()
const orgName = computed(() => {
  void orgSessionTick.value
  return (getCurrentOrgName() || '').trim()
})
const loading = ref(false)
const list = ref<OrgPatientListItem[]>([])
const listTotal = ref(0)
const page = ref(1)
const pageSize = ref(10)
const stats = ref({
  total: 0,
  unassigned: 0,
  watched: 0,
  monthNew: 0,
  todayNew: 0,
  clientLinked: 0,
  totalMomPct: null as number | null,
  lastMonthNew: 0,
})
const adherenceOverview = ref<{
  followUpCount: number
  planRate: number | null
}>({ followUpCount: 0, planRate: null })
const teams = ref<CareTeamListItem[]>([])
const keywordInput = ref('')
const keyword = ref('')
const careTeamId = ref<string | ''>('')
const listTab = ref<ListTab>('all')
const diseaseCode = ref('')
const DISEASE_FILTER_OPTIONS = [
  { value: 'diabetes', label: '糖尿病' },
  { value: 'hypertension', label: '高血压' },
  { value: 'obesity', label: '肥胖症' },
  { value: 'hyperlipidemia', label: '高脂血症' },
  { value: 'cad', label: '冠心病' },
  { value: 'stroke', label: '脑卒中' },
  { value: 'copd', label: '慢阻肺' },
  { value: 'ckd', label: '慢性肾病' },
  { value: 'gout', label: '痛风' },
  { value: 'osteoporosis', label: '骨质疏松' },
] as const

const archiveVisible = ref(false)

const teamDialogPeopleId = ref<string | null>(null)
const teamDialogPeopleName = ref<string | null>(null)
const teamDialogCurrentTeamId = ref<string | null>(null)

const moreOpenId = ref<string | null>(null)

const totalCount = computed(() => stats.value.total)
const unassignedCount = computed(() => stats.value.unassigned)
const watchedCount = computed(() => stats.value.watched)
const highRiskCount = computed(() => adherenceOverview.value.followUpCount)
const filterTotal = computed(() => listTotal.value)
const pageCount = computed(() => Math.max(1, Math.ceil(filterTotal.value / pageSize.value)))
const teamHasNoPatients = computed(() => !loading.value && totalCount.value === 0)
const filterEmpty = computed(() => !loading.value && totalCount.value > 0 && list.value.length === 0)
const unassignedOnly = computed(() => listTab.value === 'unassigned')
const hasActiveFilters = computed(
  () =>
    keywordInput.value !== '' ||
    keyword.value !== '' ||
    careTeamId.value !== '' ||
    diseaseCode.value !== '' ||
    listTab.value !== 'all',
)
const careTeamFilterOptions = computed(() => [
  { value: '', label: '健管组：全部' },
  ...teams.value.map((team) => ({ value: team.id, label: team.name })),
])
const diseaseFilterOptions = computed(() => [
  { value: '', label: '病种：全部' },
  ...DISEASE_FILTER_OPTIONS.map((opt) => ({ value: opt.value, label: opt.label })),
])

const applyKeyword = debounce(() => {
  if (keyword.value === keywordInput.value) return
  keyword.value = keywordInput.value
  page.value = 1
  void load()
}, 280)

watch(keywordInput, () => applyKeyword())
watch([listTab, careTeamId, diseaseCode], () => {
  if (listTab.value === 'unassigned' && careTeamId.value !== '') {
    // 清空后会再次触发本监听，届时统一加载
    careTeamId.value = ''
    return
  }
  page.value = 1
  void load()
})
watch(pageCount, (count) => {
  if (page.value > count) {
    page.value = count
    void load()
  }
})

function ageFromBirthday(birthday?: string | number[]) {
  if (birthday == null || birthday === '') return '-'
  let b: Date
  if (Array.isArray(birthday) && birthday.length >= 3) {
    b = new Date(Number(birthday[0]), Number(birthday[1]) - 1, Number(birthday[2]))
  } else {
    b = new Date(birthday as string)
  }
  if (Number.isNaN(b.getTime())) return '-'
  const now = new Date()
  let age = now.getFullYear() - b.getFullYear()
  const md = now.getMonth() - b.getMonth()
  if (md < 0 || (md === 0 && now.getDate() < b.getDate())) age -= 1
  return String(age)
}

function patientAvatarSrc(row: OrgPatientListItem) {
  const ageText = ageFromBirthday(row.birthday)
  const age = Number(ageText)
  return getPatientAvatarSrc(row.gender, Number.isFinite(age) ? age : null, row.avatarUrl)
}

function patientMeta(row: OrgPatientListItem) {
  const age = ageFromBirthday(row.birthday)
  const gender = formatGender(row.gender)
  const parts = [
    age !== '-' ? `${age}岁` : null,
    gender !== '-' ? gender : null,
    patientStatusHint(row) || null,
  ].filter(Boolean)
  return parts.join(' · ') || '-'
}

function patientStatusHint(row: OrgPatientListItem) {
  const st = checkinStatus(row)
  if (!st) {
    if (row.streakDays === 0) return '打卡中断'
    return ''
  }
  if (st.tone === 'ok') return ''
  return st.text
}

function archiveFillClass(percent?: number | null) {
  const p = percent ?? 0
  if (p <= 0) return 'zero'
  if (p > 70) return 'high'
  if (p >= 30) return 'mid'
  return 'low'
}

function archivePctText(percent?: number | null) {
  return `${percent ?? 0}%`
}

function archiveFillStyle(percent?: number | null) {
  const p = Math.max(0, Math.min(100, percent ?? 0))
  if (p <= 0) return { width: '0%' }
  return { width: `${p}%`, minWidth: p < 16 ? '8px' : undefined }
}

function tagTone(text: string, tone?: string): HealthTag['tone'] {
  if (/高风险|高危/.test(text) || tone === 'danger') return 'rose'
  if (text.includes('高血压') || tone === 'warning') return 'amber'
  if (text.includes('糖尿病')) return 'sky'
  if (text.includes('超重') || text.includes('肥胖')) return 'indigo'
  if (text.includes('体重正常') || tone === 'success') return 'mint'
  return 'sky'
}

function isHighRiskTag(tag: HealthTag) {
  return tag.tone === 'rose' || /高风险|高危/.test(tag.text)
}

function isPrimaryDiseaseTag(text: string, fromDisease: boolean) {
  if (fromDisease) return true
  return /糖尿病|高血压|高脂血症|冠心病|脑卒中|慢阻肺|慢性肾病|痛风|骨质疏松|肥胖症/.test(text)
}

function healthTagRank(tag: HealthTag, fromDisease: boolean) {
  if (isHighRiskTag(tag)) return 0
  if (isPrimaryDiseaseTag(tag.text, fromDisease)) return 1
  return 2
}

function healthTags(row: OrgPatientListItem): HealthTag[] {
  const tags: Array<HealthTag & { rank: number; order: number }> = []
  const seen = new Set<string>()
  for (const label of row.diseaseLabels ?? []) {
    const text = (label || '').trim()
    if (!text || seen.has(text)) continue
    seen.add(text)
    const tag: HealthTag = { key: `d-${text}`, text, tone: tagTone(text) }
    tags.push({ ...tag, rank: healthTagRank(tag, true), order: tags.length })
  }
  for (const item of row.assessmentTags ?? []) {
    const text = (item.text || '').trim()
    if (!text || seen.has(text)) continue
    seen.add(text)
    const tag: HealthTag = {
      key: `a-${item.engineCode || text}`,
      text,
      title: item.title || text,
      tone: tagTone(text, item.tone),
    }
    tags.push({ ...tag, rank: healthTagRank(tag, false), order: tags.length })
  }
  return tags
    .sort((a, b) => a.rank - b.rank || a.order - b.order)
    .map((item) => ({
      key: item.key,
      text: item.text,
      title: item.title,
      tone: item.tone,
    }))
}

function visibleHealthTags(row: OrgPatientListItem) {
  return healthTags(row).slice(0, 3)
}

function hiddenHealthTagCount(row: OrgPatientListItem) {
  return Math.max(0, healthTags(row).length - 3)
}

function setListTab(tab: ListTab) {
  listTab.value = tab
}

// 先键盘输入再用鼠标点击时，浏览器仍可能判定为 :focus-visible，这里单独屏蔽
const tabPointerFocus = ref(false)

function onTabFocusOut(event: FocusEvent) {
  const list = event.currentTarget as HTMLElement
  if (event.relatedTarget instanceof Node && list.contains(event.relatedTarget)) return
  tabPointerFocus.value = false
}

function clearFilters() {
  const watchedChanged = listTab.value !== 'all' || careTeamId.value !== '' || diseaseCode.value !== ''
  applyKeyword.cancel()
  keywordInput.value = ''
  keyword.value = ''
  careTeamId.value = ''
  diseaseCode.value = ''
  listTab.value = 'all'
  page.value = 1
  // Tab 或下拉有变化时由监听触发加载，避免重复请求
  if (!watchedChanged) void load()
}

async function ensureOrg() {
  if (!getCurrentOrgId()) {
    await router.replace('/workspace/orgs')
    return false
  }
  return true
}

async function loadTeams() {
  const res = await api<{ data: CareTeamListItem[] }>('/api/b/v1/care-teams')
  teams.value = res.data ?? []
}

async function loadBaseline() {
  const [statsRes, adherenceRes] = await Promise.all([
    api<{
      data: {
        total: number
        unassigned: number
        watched: number
        monthNew: number
        todayNew: number
        clientLinked?: number
        totalMomPct?: number | null
        lastMonthNew?: number
      }
    }>('/api/b/v1/org-patients/stats'),
    api<{
      data: {
        followUpCount?: number
        planRate?: number | null
      }
    }>('/api/b/v1/adherence/overview').catch(() => null),
  ])
  const d = statsRes.data
  stats.value = {
    total: d?.total ?? 0,
    unassigned: d?.unassigned ?? 0,
    watched: d?.watched ?? 0,
    monthNew: d?.monthNew ?? 0,
    todayNew: d?.todayNew ?? 0,
    clientLinked: d?.clientLinked ?? 0,
    totalMomPct: d?.totalMomPct ?? null,
    lastMonthNew: d?.lastMonthNew ?? 0,
  }
  adherenceOverview.value = {
    followUpCount: adherenceRes?.data?.followUpCount ?? 0,
    planRate: adherenceRes?.data?.planRate ?? null,
  }
}

async function load() {
  if (!(await ensureOrg())) return
  loading.value = true
  try {
    const q = new URLSearchParams()
    q.set('page', String(page.value))
    q.set('size', String(pageSize.value))
    if (keyword.value.trim()) q.set('keyword', keyword.value.trim())
    if (listTab.value === 'unassigned') q.set('unassigned', 'true')
    else if (careTeamId.value !== '') q.set('careTeamId', String(careTeamId.value))
    if (listTab.value === 'watched') q.set('watched', 'true')
    if (listTab.value === 'highRisk') q.set('highRisk', 'true')
    if (diseaseCode.value) q.set('diseaseCode', diseaseCode.value)
    const res = await api<{ data: { total: number; items: OrgPatientListItem[] } }>(
      `/api/b/v1/org-patients?${q}`,
    )
    listTotal.value = res.data?.total ?? 0
    list.value = res.data?.items ?? []
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
  } finally {
    loading.value = false
  }
}

function openArchive() {
  archiveVisible.value = true
}

async function onArchiveCreated(result: { peopleId: string; displayName: string }) {
  await Promise.all([load(), loadBaseline()])
  if (result.peopleId) {
    teamDialogPeopleId.value = result.peopleId
    teamDialogPeopleName.value = result.displayName
    teamDialogCurrentTeamId.value = null
  }
}

function openCareTeamDialog(row: OrgPatientListItem) {
  moreOpenId.value = null
  teamDialogPeopleId.value = row.peopleId
  teamDialogPeopleName.value = row.displayName
  teamDialogCurrentTeamId.value = row.careTeamId || null
}

function closeCareTeamDialog() {
  teamDialogPeopleId.value = null
  teamDialogPeopleName.value = null
  teamDialogCurrentTeamId.value = null
}

async function onCareTeamChanged() {
  await Promise.all([load(), loadBaseline()])
}

function goDetail(row: OrgPatientListItem) {
  void router.push({
    path: `/workspace/patients/${row.peopleId}/persona`,
    query: { name: row.displayName },
  })
}

function goCareTeam(teamId: string) {
  void router.push({ path: '/workspace/care-teams', query: { teamId } })
}

function toggleMore(peopleId: string) {
  moreOpenId.value = moreOpenId.value === peopleId ? null : peopleId
}

const removingPeopleId = ref<string | null>(null)

async function removeOrgPatient(row: OrgPatientListItem) {
  moreOpenId.value = null
  try {
    await ElMessageBox.confirm(
      `确认将「${row.displayName}」从本机构移除？仅解除机构关系，患者档案保留；本机构列表将不再显示。`,
      '移除患者',
      { type: 'warning', confirmButtonText: '移除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  removingPeopleId.value = row.peopleId
  try {
    await api(`/api/b/v1/org-patients/${encodeURIComponent(row.peopleId)}`, { method: 'DELETE' })
    ElMessage.success('已从本机构移除')
    await Promise.all([load(), loadBaseline()])
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '移除失败')
  } finally {
    removingPeopleId.value = null
  }
}

function goPage(next: number) {
  const safe = Math.min(pageCount.value, Math.max(1, next))
  if (safe === page.value) return
  page.value = safe
  void load()
}

function onPageSizeChange() {
  page.value = 1
  void load()
}

function onDocClick() {
  moreOpenId.value = null
}

onMounted(async () => {
  document.addEventListener('click', onDocClick)
  if (!(await ensureOrg())) return
  try {
    await Promise.all([loadTeams(), load(), loadBaseline()])
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
  }
})

onBeforeUnmount(() => {
  applyKeyword.cancel()
  document.removeEventListener('click', onDocClick)
})
</script>

<template>
  <div class="patients-hub">
    <section class="hero">
      <div class="hero-copy">
        <span class="hero-mark" aria-hidden="true">
          <img src="/images/care-teams/kpi-icon-patients.png" alt="" />
        </span>
        <div class="hero-text">
          <div class="hero-title">
            <h1>患者管理</h1>
            <span v-if="orgName" class="hero-org" :title="orgName">{{ orgName }}</span>
          </div>
          <p>AI 辅助风险分层与建档，让每位患者的管理节奏一目了然</p>
        </div>
      </div>
      <div class="hero-stats">
        <div class="stat-card">
          <img src="/images/care-teams/kpi-icon-patients.png" alt="" />
          <div>
            <span>在管患者</span>
            <b>{{ totalCount }} <small>人</small></b>
          </div>
        </div>
        <button type="button" class="stat-card" @click="setListTab('highRisk')">
          <img src="/images/care-teams/group-icon-hypertension.png" alt="" />
          <div>
            <span>高风险</span>
            <b class="risk">{{ highRiskCount }} <small>人</small></b>
          </div>
        </button>
        <button type="button" class="stat-card" @click="setListTab('unassigned')">
          <img src="/images/care-teams/kpi-icon-tasks.png" alt="" />
          <div>
            <span>待入组</span>
            <b>{{ unassignedCount }} <small>人</small></b>
          </div>
        </button>
        <button type="button" class="stat-card" @click="setListTab('watched')">
          <img src="/images/care-teams/kpi-icon-adherence.png" alt="" />
          <div>
            <span>重点关注</span>
            <b>{{ watchedCount }} <small>人</small></b>
          </div>
        </button>
      </div>
      <div class="hero-actions">
        <button type="button" class="create-btn" @click="openArchive">+ 新建患者档案</button>
      </div>
    </section>

    <section class="main-card" v-loading="loading">
      <div class="toolbar">
        <div
          class="tab-list"
          :class="{ 'pointer-focus': tabPointerFocus }"
          role="tablist"
          aria-label="患者筛选"
          @pointerdown="tabPointerFocus = true"
          @keydown="tabPointerFocus = false"
          @focusout="onTabFocusOut"
        >
          <button
            type="button"
            role="tab"
            :aria-selected="listTab === 'all'"
            :class="{ on: listTab === 'all' }"
            @click="setListTab('all')"
          >
            全部患者 <em>{{ totalCount }}</em>
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="listTab === 'highRisk'"
            :class="{ on: listTab === 'highRisk' }"
            @click="setListTab('highRisk')"
          >
            高风险 <em class="risk">{{ highRiskCount }}</em>
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="listTab === 'unassigned'"
            :class="{ on: listTab === 'unassigned' }"
            @click="setListTab('unassigned')"
          >
            未入组 <em>{{ unassignedCount }}</em>
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="listTab === 'watched'"
            :class="{ on: listTab === 'watched' }"
            @click="setListTab('watched')"
          >
            重点关注 <em>{{ watchedCount }}</em>
          </button>
        </div>
        <div class="toolbar-tools">
          <label class="search">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
              <circle cx="11" cy="11" r="6.5" />
              <path d="M16 16l4 4" />
            </svg>
            <input
              v-model="keywordInput"
              type="search"
              placeholder="搜索姓名、拼音或手机号…"
              aria-label="搜索姓名、拼音或手机号"
            />
          </label>
          <PatientsFilterSelect
            v-model="careTeamId"
            :options="careTeamFilterOptions"
            placeholder="健管组：全部"
            ariaLabel="健管组筛选"
            :disabled="unassignedOnly"
          />
          <PatientsFilterSelect
            v-model="diseaseCode"
            :options="diseaseFilterOptions"
            placeholder="病种：全部"
            ariaLabel="病种筛选"
          />
          <button v-if="hasActiveFilters" type="button" class="reset-btn" @click="clearFilters">重置</button>
        </div>
      </div>

      <div v-if="teamHasNoPatients" class="empty-state">
        <img src="/images/care-teams/kpi-icon-patients.png" alt="" />
        <h3>当前机构还没有患者</h3>
        <p>新建患者档案后，就可以分配健管组并开始随访管理。</p>
        <button type="button" class="create-btn" @click="openArchive">+ 新建患者档案</button>
      </div>

      <div v-else-if="filterEmpty" class="empty-state filter">
        <h3>没有符合条件的患者</h3>
        <p>试试更换筛选条件，或清空搜索后再看完整列表。</p>
        <button type="button" class="ghost-btn" @click="clearFilters">清除筛选</button>
      </div>

      <div v-else class="table-wrap">
        <table>
          <colgroup>
            <col class="col-who" />
            <col class="col-team" />
            <col class="col-tags" />
            <col class="col-archive" />
            <col class="col-ops" />
          </colgroup>
          <thead>
            <tr>
              <th class="who-col">患者信息</th>
              <th>所属健管组</th>
              <th>健康标签</th>
              <th>档案完整度</th>
              <th class="ops-col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in list" :key="row.peopleId">
              <td class="who-col">
                <div class="who">
                  <img class="patient-avatar" :src="patientAvatarSrc(row)" alt="" />
                  <span>
                    <b>{{ row.displayName || '-' }}</b>
                    <small>{{ patientMeta(row) }}</small>
                  </span>
                </div>
              </td>
              <td class="team-col">
                <div class="team-cell">
                  <template v-if="row.careTeamId && row.careTeamName">
                    <button
                      type="button"
                      class="team-link"
                      :aria-label="`查看健管组 ${row.careTeamName}`"
                      @click.stop="goCareTeam(row.careTeamId)"
                    >
                      <i class="team-dot" aria-hidden="true" />
                      <span>{{ row.careTeamName }}</span>
                    </button>
                    <small>主责：{{ row.primaryCareManagerName || '-' }}</small>
                  </template>
                  <span v-else class="team-ungrouped">未分组</span>
                </div>
              </td>
              <td class="tags-col">
                <div v-if="healthTags(row).length" class="tag-wrap">
                  <span
                    v-for="tag in visibleHealthTags(row)"
                    :key="tag.key"
                    class="health-tag"
                    :class="tag.tone"
                    :title="tag.title || tag.text"
                  >{{ tag.text }}</span>
                  <span
                    v-if="hiddenHealthTagCount(row) > 0"
                    class="tag-more"
                    tabindex="0"
                    @click.stop
                  >
                    <span class="health-tag more">+{{ hiddenHealthTagCount(row) }}</span>
                    <span class="tag-more-panel" role="tooltip">
                      <span
                        v-for="tag in healthTags(row)"
                        :key="`tip-${tag.key}`"
                        class="health-tag"
                        :class="tag.tone"
                      >{{ tag.text }}</span>
                    </span>
                  </span>
                </div>
                <span v-else class="dash">-</span>
              </td>
              <td class="archive-col">
                <div class="archive-cell">
                  <div class="progress" :class="`tone-${archiveFillClass(row.archiveCompletenessPercent)}`">
                    <div class="bar">
                      <div
                        class="fill"
                        :class="archiveFillClass(row.archiveCompletenessPercent)"
                        :style="archiveFillStyle(row.archiveCompletenessPercent)"
                      />
                    </div>
                    <span>{{ archivePctText(row.archiveCompletenessPercent) }}</span>
                  </div>
                  <span v-if="row.clientLinked" class="client-pill on">
                    <i />
                    已绑定 C 端
                  </span>
                </div>
              </td>
              <td class="ops-col" @click.stop>
                <div class="ops">
                  <button type="button" class="detail-btn" @click="goDetail(row)">详情</button>
                  <button
                    type="button"
                    class="text-btn"
                    :class="{ join: !row.careTeamId }"
                    @click="openCareTeamDialog(row)"
                  >
                    {{ row.careTeamId ? '变更组' : '加入组' }}
                  </button>
                  <div class="more-wrap">
                    <button
                      type="button"
                      class="more-btn"
                      :aria-expanded="moreOpenId === row.peopleId"
                      aria-label="更多操作"
                      @click.stop="toggleMore(row.peopleId)"
                    >
                      …
                    </button>
                    <div v-if="moreOpenId === row.peopleId" class="more-menu" @click.stop>
                      <button
                        type="button"
                        class="danger"
                        :disabled="removingPeopleId === row.peopleId"
                        @click="removeOrgPatient(row)"
                      >
                        <svg class="remove-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true">
                          <circle cx="12" cy="12" r="8.5" />
                          <path d="M8.5 12h7" />
                        </svg>
                        从本机构移除
                      </button>
                    </div>
                  </div>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="pager">
        <label class="page-size">
          <select v-model.number="pageSize" aria-label="每页条数" @change="onPageSizeChange">
            <option v-for="n in PAGE_SIZE_OPTIONS" :key="n" :value="n">{{ n }}条/页</option>
          </select>
        </label>
        <div v-if="pageCount > 1" class="pages">
          <button type="button" :disabled="page <= 1" @click="goPage(page - 1)">‹</button>
          <button
            v-for="n in pageCount"
            :key="n"
            type="button"
            :class="{ on: n === page }"
            @click="goPage(n)"
          >
            {{ n }}
          </button>
          <button type="button" :disabled="page >= pageCount" @click="goPage(page + 1)">›</button>
        </div>
        <span>共 {{ filterTotal }} 位</span>
      </div>
    </section>

    <CreateArchiveDrawer v-model="archiveVisible" @created="onArchiveCreated" />

    <ChangeCareTeamDialog
      :people-id="teamDialogPeopleId"
      :people-name="teamDialogPeopleName"
      :current-care-team-id="teamDialogCurrentTeamId"
      @closed="closeCareTeamDialog"
      @changed="onCareTeamChanged"
      @create="
        () => {
          closeCareTeamDialog()
          void router.push('/workspace/care-teams?create=1')
        }
      "
    />
  </div>
</template>

<style scoped>
.patients-hub {
  min-height: 100%;
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 24px 16px;
  box-sizing: border-box;
  overflow: auto;
  background: #f4f7fb;
  color: #1e293b;
}

.hero {
  display: flex;
  align-items: center;
  gap: 16px;
  min-height: 116px;
  height: 116px;
  padding: 0 18px 0 22px;
  flex: none;
  box-sizing: border-box;
  border: 1px solid #e3edf9;
  border-radius: 20px;
  background: linear-gradient(110deg, #ebf4ff 0%, #f7fbff 50%, #f1fbf8 100%);
  box-shadow: 0 10px 28px rgba(37, 99, 235, 0.06);
}

.hero-copy {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
  flex: 1 1 auto;
}

.hero-mark {
  display: grid;
  place-items: center;
  flex: none;
  box-sizing: border-box;
  width: 48px;
  height: 48px;
  border: 1px solid #e2ecfb;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 6px 16px rgba(37, 99, 235, 0.08);
}

.hero-mark img {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  object-fit: cover;
}

.hero-text {
  flex: 1 1 auto;
  min-width: 0;
}

.hero-title {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.hero h1 {
  flex: none;
  margin: 0;
  font-size: 22px;
  line-height: 1.25;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: #0f172a;
  white-space: nowrap;
}

.hero-org {
  min-width: 0;
  max-width: 220px;
  padding: 3px 10px;
  border-radius: 999px;
  background: #e8f1ff;
  color: #2563eb;
  font-size: 12px;
  font-weight: 500;
  line-height: 16px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.hero p {
  margin: 6px 0 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.4;
  white-space: nowrap;
}

.hero-stats {
  display: flex;
  align-items: stretch;
  gap: 8px;
  flex: none;
}

.stat-card {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 132px;
  height: 66px;
  padding: 10px 16px;
  border: 0;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.05);
  text-align: left;
  font: inherit;
  color: inherit;
  box-sizing: border-box;
}

button.stat-card {
  cursor: pointer;
}

button.stat-card:hover {
  background: #fff;
}

.stat-card img {
  width: 38px;
  height: 38px;
  object-fit: contain;
  flex: none;
}

.stat-card span {
  display: block;
  color: #475569;
  font-size: 12px;
  line-height: 1.2;
}

.stat-card b {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 3px;
  font-size: 22px;
  line-height: 1.05;
  font-weight: 700;
  color: #0f172a;
}

.stat-card b.risk,
.stat-card b.risk small {
  color: #dc2626;
}

.stat-card small {
  font-size: 12px;
  font-weight: 650;
  color: #475569;
}

.hero-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.create-btn,
.ghost-btn,
.tab-list button,
.pages button,
.detail-btn,
.text-btn,
.team-link,
.reset-btn,
.more-btn {
  font-family: inherit;
  cursor: pointer;
}

.create-btn {
  flex: none;
  height: 40px;
  padding: 0 16px;
  border: 0;
  border-radius: 12px;
  background: linear-gradient(135deg, #2563eb 0%, #3b82f6 100%);
  color: #fff;
  font-size: 14px;
  font-weight: 650;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.22);
}

.create-btn:hover {
  filter: brightness(1.04);
}

.ghost-btn {
  height: 36px;
  padding: 0 14px;
  border: 0;
  border-radius: 10px;
  background: #f1f5f9;
  color: #1e293b;
  font-size: 13.5px;
  font-weight: 650;
}

.main-card {
  display: flex;
  flex-direction: column;
  border-radius: 20px;
  background: #fff;
  border: 1px solid rgba(226, 232, 240, 0.8);
  box-shadow: 0 8px 28px rgba(15, 23, 42, 0.04);
  overflow: visible;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 20px;
  border-bottom: 1px solid #eef2f7;
}

.tab-list {
  display: flex;
  gap: 5px;
  padding: 4px;
  border: 1px solid #d9e4f2;
  background: #edf2f9;
  border-radius: 12px;
  box-shadow: inset 0 1px 2px rgba(15, 23, 42, 0.04);
}

.tab-list button {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  border: none;
  background: transparent;
  border-radius: 10px;
  padding: 0 16px;
  color: #334155;
  font-size: 14px;
  font-weight: 500;
  transition: background-color 0.15s ease;
}

/* 仅在两个相邻未选中项之间显示分隔线 */
.tab-list button:not(.on) + button:not(.on)::before {
  content: '';
  position: absolute;
  left: -3px;
  top: 50%;
  width: 1px;
  height: 14px;
  margin-top: -7px;
  background: #cbd5e1;
  pointer-events: none;
}

.tab-list button:hover {
  background: rgba(255, 255, 255, 0.85);
}

.tab-list button.on,
.tab-list button.on:hover {
  background: linear-gradient(135deg, #2563eb, #3b82f6);
  color: #fff;
  font-weight: 600;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.26);
}

.tab-list em {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  border-radius: 999px;
  background: #e2e8f0;
  color: #475569;
  font-style: normal;
  font-size: 12px;
  font-weight: 650;
  line-height: 1;
}

.tab-list em.risk {
  background: #ffe4e6;
  color: #e11d48;
}

.tab-list button.on em {
  background: rgba(255, 255, 255, 0.22);
  color: #fff;
}

.toolbar-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.search {
  display: flex;
  align-items: center;
  gap: 6px;
  width: min(260px, 28vw);
  min-width: 200px;
  height: 38px;
  padding: 0 12px;
  border: 1px solid #d9e4f2;
  border-radius: 12px;
  background: #f8fafc;
  color: #64748b;
  transition: border-color 0.15s ease, background-color 0.15s ease, box-shadow 0.15s ease;
}

.search:focus-within {
  border-color: #3b82f6;
  background: #fff;
  box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.16);
}

.search svg {
  width: 15px;
  height: 15px;
  flex: none;
}

.search input {
  width: 100%;
  border: 0;
  outline: none;
  background: transparent;
  color: #1e293b;
  font: inherit;
  font-size: 13px;
}

.search input::placeholder {
  color: #64748b;
}

.reset-btn {
  flex: none;
  height: 38px;
  padding: 0 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #64748b;
  font-size: 13px;
  white-space: nowrap;
  transition: color 0.15s ease;
}

.reset-btn:hover {
  color: #2563eb;
}

.page-size select {
  height: 32px;
  border: 0;
  border-radius: 10px;
  background: #fff;
  box-shadow: inset 0 0 0 1px #e2e8f0;
  color: #1e293b;
  padding: 0 10px;
  font: inherit;
  font-size: 13px;
}

.table-wrap {
  overflow: auto;
  padding: 8px 0 0;
}

table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
}

thead,
tbody {
  display: block;
}

thead tr,
tbody tr {
  display: grid;
  grid-template-columns: minmax(0, 26%) minmax(0, 18%) minmax(0, 22%) minmax(0, 18%) minmax(172px, 16%);
  align-items: center;
}

th,
td {
  height: 68px;
  padding: 0 12px;
  text-align: left;
  font-size: 14px;
  color: #334155;
  border-bottom: 1px solid #eef3f8;
  vertical-align: middle;
  box-sizing: border-box;
}

td {
  display: flex;
  align-items: center;
}

th {
  height: 42px;
  color: #475569;
  font-size: 13px;
  font-weight: 650;
  background: transparent;
  border-bottom: 0;
}

thead tr {
  height: 42px;
  background: #f8fafc;
  border-radius: 12px;
}

.who-col {
  padding-left: 20px;
}

tbody td {
  transition: background-color 0.15s ease;
}

tbody tr:hover td {
  background: #edf4ff;
}

.who {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.who span {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  min-width: 0;
}

.patient-avatar {
  width: 40px;
  height: 40px;
  border-radius: 50%;
  object-fit: cover;
  flex: none;
}

.who b {
  display: block;
  font-size: 15px;
  font-weight: 650;
  line-height: 1.2;
  color: #1e293b;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.who small {
  display: block;
  color: #64748b;
  font-size: 12.5px;
  line-height: 1.2;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.team-col,
.tags-col,
.archive-col {
  display: flex;
  align-items: center;
  vertical-align: middle;
}

.team-cell {
  display: flex;
  flex-direction: column;
  justify-content: center;
  align-items: flex-start;
  min-width: 0;
  width: 100%;
}

.team-link {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  max-width: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  color: #1e293b;
  font-size: 14px;
  font-weight: 500;
  line-height: 1.2;
  text-align: left;
}

.team-link span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.team-link:hover {
  color: #2563eb;
}

.team-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #3b82f6;
  flex: none;
}

.team-cell small {
  display: block;
  margin-top: 3px;
  padding-left: 14px;
  color: #64748b;
  font-size: 12px;
  line-height: 1.2;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.team-ungrouped {
  display: inline-flex;
  align-items: center;
  width: fit-content;
  padding: 3px 10px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #f8fafc;
  color: #94a3b8;
  font-size: 12.5px;
  line-height: 1.2;
}

.tag-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  max-height: 48px;
}

.tag-more {
  position: relative;
  display: inline-flex;
  outline: none;
}

.tag-more-panel {
  display: none;
  position: absolute;
  left: 0;
  bottom: calc(100% + 8px);
  z-index: 8;
  flex-wrap: wrap;
  gap: 6px;
  width: max-content;
  max-width: 240px;
  padding: 8px 10px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #fff;
  box-shadow: 0 8px 20px rgba(15, 23, 42, 0.08);
}

.tag-more:hover .tag-more-panel,
.tag-more:focus-visible .tag-more-panel {
  display: flex;
}

.health-tag {
  display: inline-flex;
  align-items: center;
  padding: 3px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 650;
  line-height: 1.2;
}

.health-tag.rose { background: #fee2e2; color: #dc2626; }
.health-tag.amber { background: #fef3c7; color: #b45309; }
.health-tag.sky { background: #e0f2fe; color: #0284c7; }
.health-tag.indigo { background: #eef2ff; color: #4f46e5; }
.health-tag.mint { background: #e8f8ef; color: #0f7a52; }
.health-tag.more {
  background: #f1f5f9;
  color: #475569;
  cursor: default;
}

.dash {
  display: inline-flex;
  align-items: center;
  color: #94a3b8;
  line-height: 1;
}

.archive-cell {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.progress {
  display: flex;
  align-items: center;
  justify-content: flex-start;
}

.progress .bar {
  width: 104px;
  flex: none;
  height: 6px;
  border-radius: 999px;
  background: #e8eef6;
  overflow: hidden;
}

.progress .fill {
  height: 100%;
  border-radius: inherit;
  background: #93c5fd;
}

.progress .fill.high { background: #34d399; }
.progress .fill.mid { background: #60a5fa; }
.progress .fill.low { background: #fbbf24; }
.progress .fill.zero { background: transparent; }

.progress span {
  margin-left: 10px;
  color: #475569;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

.client-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  width: fit-content;
  padding: 2px 8px;
  border-radius: 999px;
  background: #ecfdf5;
  color: #059669;
  font-size: 12px;
  font-weight: 650;
}

.client-pill i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #059669;
}

.ops-col {
  min-width: 172px;
  padding-right: 20px;
  text-align: right;
  justify-content: flex-end;
}

.ops {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
}

.detail-btn {
  height: 30px;
  padding: 0 14px;
  border: 1px solid #dbeafe;
  border-radius: 999px;
  background: #fff;
  color: #2563eb;
  font-size: 13px;
  font-weight: 650;
}

.detail-btn:hover {
  background: #f8fbff;
}

.text-btn {
  border: 0;
  background: transparent;
  padding: 0;
  color: #475569;
  font-size: 13px;
  font-weight: 650;
}

.text-btn:hover,
.text-btn.join {
  color: #2563eb;
}

.more-wrap {
  position: relative;
}

.more-btn {
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-size: 16px;
  line-height: 1;
}

.more-menu {
  position: absolute;
  right: 0;
  top: calc(100% + 6px);
  z-index: 5;
  min-width: 148px;
  padding: 6px;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 10px 24px rgba(15, 23, 42, 0.08);
}

.more-menu button {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 34px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #dc2626;
  font-family: inherit;
  font-size: 13px;
  font-weight: 500;
  text-align: left;
  padding: 0 12px;
  cursor: pointer;
}

.more-menu button .remove-icon {
  width: 14px;
  height: 14px;
  flex: none;
}

.more-menu button:hover {
  background: #fef2f2;
}

.more-menu button:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  min-height: 56px;
  padding: 12px 20px 14px;
  color: #64748b;
  font-size: 13px;
}

.pages {
  display: flex;
  align-items: center;
  gap: 4px;
}

.pages button {
  min-width: 28px;
  height: 28px;
  border: 0;
  border-radius: 8px;
  background: #f1f5f9;
  color: #1e293b;
}

.pages button.on {
  background: #eff6ff;
  color: #2563eb;
  box-shadow: inset 0 0 0 1px #bfdbfe;
}

.pages button:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 56px 24px;
  text-align: center;
}

.empty-state img {
  width: 56px;
  height: 56px;
  object-fit: contain;
}

.empty-state h3 {
  margin: 12px 0 0;
  font-size: 16px;
  color: #0f172a;
}

.empty-state p {
  margin: 8px 0 16px;
  color: #475569;
  font-size: 13.5px;
}

.tab-list button:focus-visible,
.create-btn:focus-visible,
.detail-btn:focus-visible,
.text-btn:focus-visible,
.team-link:focus-visible,
.tag-more:focus-visible,
.more-btn:focus-visible,
.more-menu button:focus-visible,
.reset-btn:focus-visible,
.page-size select:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.tab-list button:focus:not(:focus-visible),
.tab-list.pointer-focus button:focus {
  outline: none;
}

@media (max-width: 1440px) {
  .search {
    min-width: 180px;
  }
}

/* 副标题保持单行，窄一些的桌面宽度下收紧 KPI 卡片 */
@media (max-width: 1440px) {
  .hero {
    gap: 12px;
  }
  .stat-card {
    gap: 8px;
    min-width: 120px;
    padding: 10px 12px;
  }
}

@media (max-width: 1375px) {
  .hero {
    gap: 10px;
    padding: 0 14px 0 18px;
  }
  .hero-copy {
    gap: 12px;
  }
  .hero-stats {
    gap: 6px;
  }
  .stat-card {
    min-width: 114px;
    padding: 10px;
  }
  .stat-card img {
    width: 34px;
    height: 34px;
  }
}

@media (max-width: 1335px) {
  .hero {
    height: auto;
    min-height: 116px;
    padding: 14px 14px 14px 18px;
    flex-wrap: wrap;
  }
  .hero-copy {
    min-width: 200px;
  }
  .hero p {
    white-space: normal;
  }
}

@media (max-height: 860px) {
  .patients-hub {
    gap: 8px;
    padding: 10px 24px 10px;
  }
  .hero {
    min-height: 116px;
  }
}
</style>
