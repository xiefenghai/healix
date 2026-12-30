<script setup lang="ts">
/**
 * 健管组工作台：当前组横幅 + 左组右人。
 * 公共池认领、组内患者、服务团队都在这一页完成。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, getCurrentOrgId, getStaffId, hasRole } from '../../shared/http'
import { formatRole, StaffRole } from '../../shared/enums'
import { formatPlanRatePct } from '../../shared/adherence-rate'
import { getPatientAvatarSrc } from '../../shared/patient-avatar'
import { getStaffAvatarSrc, getStaffDefaultAvatar } from '../../shared/staff-avatar'
import type { PageResult } from '../ops/types'
import CreateCareTeamDrawer from './CreateCareTeamDrawer.vue'

const mascotUrl = '/images/today-tasks-robot.png'
import DeleteCareTeamDialog, { type DeleteCareTeamTarget } from './DeleteCareTeamDialog.vue'

type HubTab = 'pool' | 'patients' | 'team'
type ScopeTab = 'mine' | 'all'

interface CareTeamListItem {
  id: string
  teamCode: string
  name: string
  primaryCareManagerStaffId: string
  primaryCareManagerName?: string
  primaryDoctorStaffId?: string | null
  primaryDoctorName?: string | null
  memberCount: number
  status: string
  createdAt: string
}

interface OrgStaffItem {
  staffId: string
  displayName: string
  mobile?: string | null
  title?: string | null
  gender?: string | null
  avatarUrl?: string | null
  roles: string[]
}

interface AssessmentTag {
  text?: string | null
}

interface OrgPatientListItem {
  peopleId: string
  displayName: string
  gender?: string | null
  birthday?: string | null
  avatarUrl?: string | null
  mobile?: string | null
  careTeamId?: string | null
  diseaseLabels?: string[]
  assessmentTags?: AssessmentTag[]
}

interface CareTeamMember {
  id: string
  memberType: string
  staffId?: string | null
  peopleId?: string | null
  joinedAt: string
}

interface AdherenceTeamSlice {
  careTeamId?: string | null
  planRate?: number | null
}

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

const route = useRoute()
const router = useRouter()

const loading = ref(false)
const teams = ref<CareTeamListItem[]>([])
const staffList = ref<OrgStaffItem[]>([])
const scope = ref<ScopeTab>('mine')
const teamKeyword = ref('')
const selectedTeamId = ref('')
const tab = ref<HubTab>('patients')
const tabPinned = ref(false)

const poolRows = ref<OrgPatientListItem[]>([])
const poolTotal = ref(0)
const poolPage = ref(1)
const poolKeyword = ref('')
const poolDisease = ref('')
const poolLoading = ref(false)
const selectedIds = ref<string[]>([])
const joining = ref(false)

const patientRows = ref<OrgPatientListItem[]>([])
const patientTotal = ref(0)
const patientPage = ref(1)
const patientKeyword = ref('')
const patientDisease = ref('')
const patientLoading = ref(false)

const members = ref<CareTeamMember[]>([])
const membersLoading = ref(false)
const roleFilter = ref('ALL')
const poolCount = ref(0)
const poolCountReady = ref(false)
const firstClaimGuide = ref(false)
const teamTaskCount = ref<number | null>(null)
const teamPlanRate = ref<number | null>(null)
const pageSize = ref(6)

const createOpen = ref(false)
const deleteOpen = ref(false)
const deleteTarget = ref<DeleteCareTeamTarget | null>(null)
const renameOpen = ref(false)
const renameName = ref('')
const renaming = ref(false)
const bindOpen = ref(false)
const bindDoctorId = ref<string | null>(null)
const bindSaving = ref(false)
const changeManagerOpen = ref(false)
const changeManagerId = ref<string | null>(null)
const addStaffOpen = ref(false)
const addStaffId = ref<string | null>(null)
const addingStaff = ref(false)

const selfId = computed(() => getStaffId())
const isAdmin = computed(() => hasRole(StaffRole.TENANT_ADMIN))

const staffMap = computed(() => {
  const map = new Map<string, OrgStaffItem>()
  for (const s of staffList.value) map.set(s.staffId, s)
  return map
})

const visibleTeams = computed(() => {
  const q = teamKeyword.value.trim().toLowerCase()
  return teams.value.filter((t) => {
    if (scope.value === 'mine' && !isAdmin.value) {
      if (t.primaryCareManagerStaffId !== selfId.value) return false
    } else if (scope.value === 'mine' && isAdmin.value) {
      if (t.primaryCareManagerStaffId !== selfId.value) return false
    }
    if (!q) return true
    return (t.name || '').toLowerCase().includes(q)
  })
})

const selectedTeam = computed(() => teams.value.find((t) => t.id === selectedTeamId.value) ?? null)

const staffMembers = computed(() => members.value.filter((m) => m.memberType === 'STAFF'))

const teamPatientTotal = computed(() => selectedTeam.value?.memberCount ?? patientTotal.value)

const summaryPatients = computed(() => visibleTeams.value.reduce((sum, t) => sum + (t.memberCount || 0), 0))
const myManagedPatientTotal = computed(() =>
  teams.value
    .filter((t) => t.primaryCareManagerStaffId === selfId.value)
    .reduce((sum, t) => sum + (t.memberCount || 0), 0),
)
const fromOnboarding = computed(() => String(route.query.from || '') === 'onboarding')
const showPoolGuide = computed(() => {
  if (loading.value) return false
  return fromOnboarding.value || firstClaimGuide.value || myManagedPatientTotal.value === 0
})
const doctors = computed(() => staffList.value.filter((s) => s.roles?.includes(StaffRole.DOCTOR)))
const careManagers = computed(() =>
  staffList.value.filter(
    (s) => s.roles?.includes(StaffRole.CARE_MANAGER) || s.roles?.includes(StaffRole.TENANT_ADMIN),
  ),
)

const addableStaff = computed(() => {
  const taken = new Set(staffMembers.value.map((m) => m.staffId).filter(Boolean))
  return staffList.value.filter((s) => !taken.has(s.staffId))
})

const primaryManager = computed(() => {
  const id = selectedTeam.value?.primaryCareManagerStaffId
  return id ? staffMap.value.get(id) ?? null : null
})

const primaryDoctor = computed(() => {
  const id = selectedTeam.value?.primaryDoctorStaffId
  return id ? staffMap.value.get(id) ?? null : null
})

const collaboratorRows = computed(() => {
  const team = selectedTeam.value
  if (!team) return []
  const primaryIds = new Set(
    [team.primaryCareManagerStaffId, team.primaryDoctorStaffId].map((id) => (id || '').trim()).filter(Boolean),
  )
  return staffMembers.value.filter((m) => {
    const staffId = (m.staffId || '').trim()
    return !!staffId && !primaryIds.has(staffId)
  })
})

const roleFilters = computed(() => {
  const codes = new Set<string>()
  for (const m of collaboratorRows.value) {
    for (const role of staffMap.value.get(m.staffId || '')?.roles ?? []) codes.add(role)
  }
  const order = [StaffRole.CARE_MANAGER, StaffRole.DOCTOR, StaffRole.NUTRITIONIST, StaffRole.TENANT_ADMIN]
  const extras = [...codes].filter((c) => !order.includes(c as typeof order[number]))
  return ['ALL', ...order.filter((c) => codes.has(c)), ...extras]
})

const showRoleFilters = computed(
  () => collaboratorRows.value.length >= 1 && roleFilters.value.filter((code) => code !== 'ALL').length > 1,
)

const filteredCollaborators = computed(() => {
  if (roleFilter.value === 'ALL') return collaboratorRows.value
  return collaboratorRows.value.filter((m) =>
    (staffMap.value.get(m.staffId || '')?.roles ?? []).includes(roleFilter.value),
  )
})

const poolPageCount = computed(() => Math.max(1, Math.ceil(poolTotal.value / pageSize.value)))
const patientPageCount = computed(() => Math.max(1, Math.ceil(patientTotal.value / pageSize.value)))
const patientFilterActive = computed(() => !!patientKeyword.value.trim() || !!patientDisease.value)
const teamHasNoPatients = computed(() => selectedTeam.value != null && (selectedTeam.value.memberCount ?? 0) === 0)
const showPatientTeamEmpty = computed(() => teamHasNoPatients.value)
const showPatientFilterEmpty = computed(
  () => !patientLoading.value && !teamHasNoPatients.value && patientFilterActive.value && !patientRows.value.length,
)

const allPoolChecked = computed(
  () => poolRows.value.length > 0 && poolRows.value.every((p) => selectedIds.value.includes(p.peopleId)),
)

function teamIconSrc(name: string) {
  if (/血压|心/.test(name)) return '/images/care-teams/group-icon-hypertension.png'
  if (/糖/.test(name)) return '/images/care-teams/group-icon-diabetes.png'
  if (/减重|肥胖/.test(name)) return '/images/care-teams/group-icon-weight.png'
  return '/images/care-teams/group-icon-general.png'
}

function patientAvatarSrc(row: OrgPatientListItem) {
  return getPatientAvatarSrc(row.gender, ageOf(row.birthday), row.avatarUrl)
}

function formatDate(iso?: string | null) {
  if (!iso) return '-'
  return iso.slice(0, 10)
}

function ageOf(birthday?: string | null) {
  if (!birthday) return null
  const d = new Date(birthday)
  if (Number.isNaN(d.getTime())) return null
  const now = new Date()
  let age = now.getFullYear() - d.getFullYear()
  const m = now.getMonth() - d.getMonth()
  if (m < 0 || (m === 0 && now.getDate() < d.getDate())) age -= 1
  return age >= 0 ? age : null
}

function genderLabel(gender?: string | null) {
  if (gender === 'MALE') return '男'
  if (gender === 'FEMALE') return '女'
  return ''
}

function ageGender(row: OrgPatientListItem) {
  const age = ageOf(row.birthday)
  const sex = genderLabel(row.gender)
  if (age == null && !sex) return '-'
  if (age == null) return sex
  if (!sex) return `${age}岁`
  return `${age}岁 · ${sex}`
}

function maskMobile(mobile?: string | null) {
  const raw = (mobile || '').replace(/\s+/g, '')
  if (!raw) return '未留手机号'
  if (raw.includes('*')) return raw
  if (raw.length < 7) return raw
  return `${raw.slice(0, 3)}****${raw.slice(-4)}`
}

function patientTags(row: OrgPatientListItem) {
  const tags: string[] = []
  for (const label of row.diseaseLabels ?? []) {
    const t = (label || '').trim()
    if (t && !tags.includes(t)) tags.push(t)
  }
  for (const tag of row.assessmentTags ?? []) {
    const t = (tag.text || '').trim()
    if (t && !tags.includes(t)) tags.push(t)
  }
  return tags.slice(0, 3)
}

function tagTone(label: string) {
  if (/高血压|血压/.test(label)) return 'rose'
  if (/糖尿|血糖/.test(label)) return 'amber'
  if (/肥胖|体重/.test(label)) return 'violet'
  return 'blue'
}

function staffName(staffId?: string | null) {
  if (!staffId) return '未指定'
  return staffMap.value.get(staffId)?.displayName || selectedTeam.value?.primaryCareManagerName || '未指定'
}

function staffRoleLabel(staffId?: string | null) {
  const roles = staffMap.value.get(staffId || '')?.roles ?? []
  if (roles.includes(StaffRole.CARE_MANAGER)) return formatRole(StaffRole.CARE_MANAGER)
  if (roles.includes(StaffRole.DOCTOR)) return formatRole(StaffRole.DOCTOR)
  if (roles.includes(StaffRole.NUTRITIONIST)) return formatRole(StaffRole.NUTRITIONIST)
  if (roles.includes(StaffRole.TENANT_ADMIN)) return formatRole(StaffRole.TENANT_ADMIN)
  return roles[0] ? formatRole(roles[0]) : '成员'
}

function staffAvatarSrc(staffId?: string | null, role?: string | readonly string[] | null) {
  const staff = staffMap.value.get(staffId || '')
  const staffRole = role ?? staff?.roles
  return staff?.avatarUrl
    ? getStaffAvatarSrc(staffRole, staff?.gender, staff.avatarUrl)
    : getStaffDefaultAvatar(staffRole, staff?.gender)
}

function staffPhone(staffId?: string | null) {
  const mobile = staffMap.value.get(staffId || '')?.mobile
  return mobile?.trim() ? maskMobile(mobile) : '-'
}

function hasDoctor(team: CareTeamListItem | null) {
  return !!(team?.primaryDoctorStaffId || team?.primaryDoctorName)
}

function teamLeadLine(team: CareTeamListItem) {
  const manager = team.primaryCareManagerName || '未指定'
  const doctor = team.primaryDoctorName?.trim()
  return doctor ? `${team.memberCount ?? 0} 人 · ${manager} / ${doctor}` : `${team.memberCount ?? 0} 人 · ${manager}`
}

function syncQuery() {
  const query: Record<string, string> = {}
  if (selectedTeamId.value) query.teamId = selectedTeamId.value
  if (tab.value !== 'patients') query.tab = tab.value
  if (route.query.bindDoctor === '1') query.bindDoctor = '1'
  if (route.query.from === 'onboarding') query.from = 'onboarding'
  void router.replace({ path: '/workspace/care-teams', query })
}

function readQuery() {
  const qTab = String(route.query.tab || '')
  if (qTab === 'patients' || qTab === 'team' || qTab === 'pool') {
    tab.value = qTab
    tabPinned.value = true
  } else {
    tabPinned.value = false
  }
  const qTeam = String(route.query.teamId || '')
  if (qTeam) selectedTeamId.value = qTeam
}

function applyDefaultTab() {
  if (tabPinned.value) return
  const emptyTeam = (selectedTeam.value?.memberCount ?? 0) === 0
  tab.value = emptyTeam && poolCount.value > 0 ? 'pool' : 'patients'
}

async function ensureOrg() {
  if (!getCurrentOrgId()) {
    await router.replace('/workspace/orgs')
    return false
  }
  return true
}

function syncPageSize() {
  const next = window.innerHeight <= 860 ? 5 : window.innerWidth > 1600 ? 9 : 6
  if (next === pageSize.value) return
  pageSize.value = next
  poolPage.value = 1
  patientPage.value = 1
  if (tab.value === 'pool') void loadPool()
  else if (tab.value === 'patients') void loadTeamPatients()
}

async function loadStaff() {
  const res = await api<{ data: OrgStaffItem[] }>('/api/b/v1/org-staff')
  staffList.value = res.data ?? []
}

async function loadTeams() {
  const res = await api<{ data: CareTeamListItem[] }>('/api/b/v1/care-teams')
  teams.value = res.data ?? []
  const preferred = selectedTeamId.value
  const pool = visibleTeams.value
  if (preferred && teams.value.some((t) => t.id === preferred)) {
    selectedTeamId.value = preferred
  } else if (pool.length) {
    selectedTeamId.value = pool[0].id
  } else if (teams.value.length) {
    selectedTeamId.value = teams.value[0].id
  } else {
    selectedTeamId.value = ''
  }
}

async function loadPoolCount() {
  try {
    const res = await api<{ data: PageResult<OrgPatientListItem> }>(
      '/api/b/v1/org-patients?unassigned=true&page=1&size=1',
    )
    poolCount.value = res.data?.total ?? 0
  } catch {
    poolCount.value = 0
  } finally {
    poolCountReady.value = true
  }
}

async function loadPool() {
  poolLoading.value = true
  try {
    const q = new URLSearchParams({
      unassigned: 'true',
      page: String(poolPage.value),
      size: String(pageSize.value),
    })
    if (poolKeyword.value.trim()) q.set('keyword', poolKeyword.value.trim())
    if (poolDisease.value) q.set('diseaseCode', poolDisease.value)
    const res = await api<{ data: PageResult<OrgPatientListItem> }>(`/api/b/v1/org-patients?${q}`)
    poolRows.value = res.data?.items ?? []
    poolTotal.value = res.data?.total ?? 0
    poolCount.value = poolDisease.value || poolKeyword.value.trim() ? poolCount.value : poolTotal.value
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '公共池加载失败')
  } finally {
    poolLoading.value = false
  }
}

async function loadTeamPatients() {
  if (!selectedTeamId.value) {
    patientRows.value = []
    patientTotal.value = 0
    return
  }
  patientLoading.value = true
  try {
    const q = new URLSearchParams({
      careTeamId: selectedTeamId.value,
      page: String(patientPage.value),
      size: String(pageSize.value),
    })
    if (patientKeyword.value.trim()) q.set('keyword', patientKeyword.value.trim())
    if (patientDisease.value) q.set('diseaseCode', patientDisease.value)
    const res = await api<{ data: PageResult<OrgPatientListItem> }>(`/api/b/v1/org-patients?${q}`)
    patientRows.value = res.data?.items ?? []
    patientTotal.value = res.data?.total ?? 0
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '组内患者加载失败')
  } finally {
    patientLoading.value = false
  }
}

async function loadMembers() {
  if (!selectedTeamId.value) {
    members.value = []
    return
  }
  membersLoading.value = true
  try {
    const res = await api<{ data: CareTeamMember[] }>(
      `/api/b/v1/care-teams/${selectedTeamId.value}/members`,
    )
    members.value = res.data ?? []
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '服务团队加载失败')
  } finally {
    membersLoading.value = false
  }
}

async function loadTeamStats() {
  teamTaskCount.value = null
  teamPlanRate.value = null
  if (!selectedTeamId.value) return
  const teamId = selectedTeamId.value
  try {
    const res = await api<{ data: PageResult<unknown> }>(
      `/api/b/v1/workspace/tasks?pool=ALL&status=OPEN&careTeamId=${encodeURIComponent(teamId)}&page=1&size=1`,
    )
    if (selectedTeamId.value === teamId) teamTaskCount.value = res.data?.total ?? 0
  } catch {
    if (selectedTeamId.value === teamId) teamTaskCount.value = null
  }
  try {
    const res = await api<{ data: { teams?: AdherenceTeamSlice[] } }>('/api/b/v1/adherence/overview')
    const hit = (res.data?.teams ?? []).find((t) => t.careTeamId === teamId)
    if (selectedTeamId.value === teamId) teamPlanRate.value = hit?.planRate ?? null
  } catch {
    if (selectedTeamId.value === teamId) teamPlanRate.value = null
  }
}

async function reloadSelected() {
  selectedIds.value = []
  await Promise.all([loadMembers(), loadTeamPatients(), loadTeamStats(), loadPoolCount()])
  if (tab.value === 'pool') await loadPool()
}

async function boot() {
  if (!(await ensureOrg())) return
  loading.value = true
  readQuery()
  syncPageSize()
  try {
    await Promise.all([loadStaff(), loadTeams(), loadPoolCount()])
    await reloadSelected()
    applyDefaultTab()
    syncQuery()
    if (tab.value === 'pool') await loadPool()
    if (route.query.create === '1' || route.query.create === 'true') createOpen.value = true
    if (route.query.bindDoctor === '1' && selectedTeam.value) openBindDoctor()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
  } finally {
    loading.value = false
  }
}

function selectTeam(id: string) {
  if (selectedTeamId.value === id) return
  selectedTeamId.value = id
  poolPage.value = 1
  patientPage.value = 1
  roleFilter.value = 'ALL'
  void reloadSelected().then(() => {
    applyDefaultTab()
    syncQuery()
    if (tab.value === 'pool') void loadPool()
    else if (tab.value === 'patients') void loadTeamPatients()
  })
}

function setTab(next: HubTab) {
  tabPinned.value = true
  tab.value = next
  syncQuery()
  if (next === 'pool') void loadPool()
  if (next === 'patients') void loadTeamPatients()
  if (next === 'team') void loadMembers()
}

function openBindDoctor() {
  bindDoctorId.value = selectedTeam.value?.primaryDoctorStaffId ?? null
  bindOpen.value = true
  if (tab.value !== 'team') setTab('team')
}

async function saveBindDoctor() {
  const team = selectedTeam.value
  if (!team) return
  bindSaving.value = true
  try {
    await api(`/api/b/v1/care-teams/${team.id}/primary`, {
      method: 'PUT',
      body: JSON.stringify({
        primaryCareManagerStaffId: team.primaryCareManagerStaffId,
        primaryDoctorStaffId: bindDoctorId.value || null,
      }),
    })
    ElMessage.success(bindDoctorId.value ? '主责医生已绑定' : '已取消主责医生')
    bindOpen.value = false
    await loadTeams()
    await loadMembers()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '绑定失败')
  } finally {
    bindSaving.value = false
  }
}

async function saveManager() {
  const team = selectedTeam.value
  if (!team || !changeManagerId.value) {
    ElMessage.warning('请选择主责健管师')
    return
  }
  bindSaving.value = true
  try {
    await api(`/api/b/v1/care-teams/${team.id}/primary`, {
      method: 'PUT',
      body: JSON.stringify({
        primaryCareManagerStaffId: changeManagerId.value,
        primaryDoctorStaffId: team.primaryDoctorStaffId || null,
      }),
    })
    ElMessage.success('主责健管师已更换')
    changeManagerOpen.value = false
    await loadTeams()
    await loadMembers()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '更换失败')
  } finally {
    bindSaving.value = false
  }
}

function openRename(team: CareTeamListItem) {
  selectedTeamId.value = team.id
  renameName.value = team.name
  renameOpen.value = true
}

async function saveRename() {
  const team = selectedTeam.value
  if (!team) return
  if (!renameName.value.trim()) {
    ElMessage.warning('名称不能为空')
    return
  }
  renaming.value = true
  try {
    await api(`/api/b/v1/care-teams/${team.id}`, {
      method: 'PUT',
      body: JSON.stringify({ name: renameName.value.trim() }),
    })
    ElMessage.success('名称已更新')
    renameOpen.value = false
    await loadTeams()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '更新失败')
  } finally {
    renaming.value = false
  }
}

function onTeamCommand(cmd: string, team: CareTeamListItem) {
  selectTeam(team.id)
  if (cmd === 'edit') openRename(team)
  else if (cmd === 'bind') openBindDoctor()
  else if (cmd === 'delete') {
    deleteTarget.value = { id: team.id, name: team.name }
    deleteOpen.value = true
  }
}

async function onTeamDeleted() {
  selectedTeamId.value = ''
  await loadTeams()
  await reloadSelected()
  applyDefaultTab()
  syncQuery()
  if (tab.value === 'pool') await loadPool()
}

async function onCreated(team: { id: string; name: string }) {
  selectedTeamId.value = team.id
  await loadTeams()
  await reloadSelected()
  tab.value = poolCount.value > 0 ? 'pool' : 'patients'
  tabPinned.value = true
  syncQuery()
  if (tab.value === 'pool') await loadPool()
}

function togglePool(id: string, checked: boolean) {
  if (checked) {
    if (!selectedIds.value.includes(id)) selectedIds.value = [...selectedIds.value, id]
  } else {
    selectedIds.value = selectedIds.value.filter((x) => x !== id)
  }
}

function toggleAllPool(checked: boolean) {
  selectedIds.value = checked ? poolRows.value.map((p) => p.peopleId) : []
}

async function joinPatients(ids: string[]) {
  const team = selectedTeam.value
  if (!team) {
    ElMessage.warning('请先选择健管组')
    return
  }
  if (!ids.length) return
  const hadNoManagedPatients = myManagedPatientTotal.value === 0
  joining.value = true
  let ok = 0
  const failed: string[] = []
  try {
    for (const id of ids) {
      try {
        await api(`/api/b/v1/patients/${id}/care-team`, {
          method: 'PUT',
          body: JSON.stringify({ careTeamId: team.id }),
        })
        ok += 1
      } catch {
        const row = poolRows.value.find((p) => p.peopleId === id)
        failed.push(row?.displayName || id)
      }
    }
    if (ok) ElMessage.success(`已将 ${ok} 位患者加入「${team.name}」`)
    if (ok && hadNoManagedPatients) firstClaimGuide.value = true
    if (failed.length) ElMessage.warning(`${failed.join('、')} 加入失败`)
    selectedIds.value = []
    await loadTeams()
    await Promise.all([loadPool(), loadPoolCount(), loadTeamPatients(), loadTeamStats()])
  } finally {
    joining.value = false
  }
}

async function removePatient(row: OrgPatientListItem) {
  const team = selectedTeam.value
  if (!team) return
  try {
    await ElMessageBox.confirm(`确认将「${row.displayName}」移出「${team.name}」？移出后患者回到机构公共池。`, '移出健管组', {
      type: 'warning',
      confirmButtonText: '移出',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await api(`/api/b/v1/patients/${row.peopleId}/care-team`, {
      method: 'PUT',
      body: JSON.stringify({ careTeamId: null }),
    })
    ElMessage.success('已移出健管组')
    await loadTeams()
    await Promise.all([loadTeamPatients(), loadPool(), loadPoolCount(), loadTeamStats()])
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '移出失败')
  }
}

async function addStaff() {
  if (!selectedTeamId.value || !addStaffId.value) {
    ElMessage.warning('请选择服务人员')
    return
  }
  addingStaff.value = true
  try {
    await api(`/api/b/v1/care-teams/${selectedTeamId.value}/members`, {
      method: 'POST',
      body: JSON.stringify({ memberType: 'STAFF', staffId: addStaffId.value }),
    })
    ElMessage.success('已加入服务团队')
    addStaffOpen.value = false
    addStaffId.value = null
    await Promise.all([loadMembers(), loadTeams()])
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '添加失败')
  } finally {
    addingStaff.value = false
  }
}

async function setPrimary(member: CareTeamMember) {
  const team = selectedTeam.value
  const staff = staffMap.value.get(member.staffId || '')
  if (!team || !staff) return
  const roles = staff.roles ?? []
  const asDoctor = roles.includes(StaffRole.DOCTOR) && !roles.includes(StaffRole.CARE_MANAGER)
  try {
    await api(`/api/b/v1/care-teams/${team.id}/primary`, {
      method: 'PUT',
      body: JSON.stringify({
        primaryCareManagerStaffId: asDoctor ? team.primaryCareManagerStaffId : staff.staffId,
        primaryDoctorStaffId: asDoctor ? staff.staffId : team.primaryDoctorStaffId || null,
      }),
    })
    ElMessage.success(asDoctor ? '已设为主责医生' : '已设为主责健管师')
    await loadTeams()
    await loadMembers()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '设置失败')
  }
}

function explainRole() {
  ElMessage.info('组内角色跟随成员的机构账号角色。如需调整，请到成员管理修改账号角色。')
}

async function removeStaff(member: CareTeamMember) {
  const team = selectedTeam.value
  if (!team) return
  if (member.staffId === team.primaryCareManagerStaffId) {
    ElMessage.warning('主责健管师不能直接移出，请先更换主责')
    return
  }
  try {
    await ElMessageBox.confirm(`确认将「${staffName(member.staffId)}」移出服务团队？`, '移出成员', {
      type: 'warning',
      confirmButtonText: '移出',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await api(`/api/b/v1/care-teams/${team.id}/members/${member.id}`, { method: 'DELETE' })
    ElMessage.success('已移出服务团队')
    await loadMembers()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '移出失败')
  }
}

function onExportClick() {
  ElMessage.info('导出即将开放')
}

let poolTimer: ReturnType<typeof setTimeout> | null = null
let patientTimer: ReturnType<typeof setTimeout> | null = null

watch(poolKeyword, () => {
  if (poolTimer) clearTimeout(poolTimer)
  poolTimer = setTimeout(() => {
    poolPage.value = 1
    void loadPool()
  }, 280)
})
watch(poolDisease, () => {
  poolPage.value = 1
  void loadPool()
})
watch(patientKeyword, () => {
  if (patientTimer) clearTimeout(patientTimer)
  patientTimer = setTimeout(() => {
    patientPage.value = 1
    void loadTeamPatients()
  }, 280)
})
watch(patientDisease, () => {
  patientPage.value = 1
  void loadTeamPatients()
})

function clearPatientFilters() {
  patientKeyword.value = ''
  patientDisease.value = ''
  patientPage.value = 1
}
watch(scope, () => {
  if (visibleTeams.value.length && !visibleTeams.value.some((t) => t.id === selectedTeamId.value)) {
    selectTeam(visibleTeams.value[0].id)
  }
})

onMounted(() => {
  window.addEventListener('resize', syncPageSize)
  void boot()
})
</script>

<template>
  <div class="care-hub" v-loading="loading">
    <section v-if="selectedTeam" class="hero">
      <img class="hero-mascot" :src="mascotUrl" alt="" />
      <div class="hero-copy">
        <div class="hero-title-row">
          <h1>{{ selectedTeam.name }}</h1>
          <el-tooltip content="编辑健管组" placement="top">
            <button
              type="button"
              class="hero-edit-btn"
              aria-label="编辑健管组"
              title="编辑健管组"
              @click="openRename(selectedTeam)"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M12 20h9"/>
                <path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z"/>
              </svg>
            </button>
          </el-tooltip>
        </div>
        <p class="hero-sub">从机构公共池中添加患者，组建您的专属管理团队</p>
      </div>
      <button type="button" class="export-btn" @click="onExportClick">导出</button>
      <div class="hero-kpis">
        <div class="kpi">
          <img class="kpi-ico" src="/images/care-teams/kpi-icon-patients.png" alt="" />
          <div class="kpi-copy">
            <span>组内患者</span>
            <b>{{ selectedTeam.memberCount ?? 0 }} <small>人</small></b>
          </div>
        </div>
        <div class="kpi">
          <img class="kpi-ico" src="/images/care-teams/kpi-icon-tasks.png" alt="" />
          <div class="kpi-copy">
            <span>今日任务</span>
            <b>{{ teamTaskCount == null ? '-' : teamTaskCount }} <small>项</small></b>
          </div>
        </div>
        <div class="kpi rate">
          <img class="kpi-ico" src="/images/care-teams/kpi-icon-adherence.png" alt="" />
          <div class="kpi-copy">
            <span>平均依从率</span>
            <b>
              {{ formatPlanRatePct(teamPlanRate) }}
              <svg v-if="teamPlanRate != null" class="kpi-spark" viewBox="0 0 56 28" aria-hidden="true">
                <path d="M2 20c7-1 10 3 16-5s11-8 18-4 10-8 18-6" fill="none" stroke="#60a5fa" stroke-width="2.2" stroke-linecap="round" />
              </svg>
            </b>
          </div>
        </div>
      </div>
    </section>
    <section v-else class="hero empty-hero">
      <img class="hero-mascot" :src="mascotUrl" alt="" />
      <div class="hero-copy">
        <h1>还没有健管组</h1>
        <p class="hero-sub">先创建健管组，再从机构公共池认领患者</p>
      </div>
      <button type="button" class="btn primary" @click="createOpen = true">+ 创建健管组</button>
    </section>

    <div class="workspace">
      <aside class="team-pane">
        <div class="pane-head">
          <h2>{{ scope === 'all' ? '全部健管组' : '我的健管组' }}</h2>
          <div class="scope" role="tablist" aria-label="健管组范围">
            <button type="button" :class="{ on: scope === 'mine' }" @click="scope = 'mine'">我的</button>
            <button type="button" :class="{ on: scope === 'all' }" @click="scope = 'all'">全部</button>
          </div>
        </div>
        <label v-if="teams.length > 5" class="search">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><circle cx="11" cy="11" r="6.5"/><path d="M16 16l4 4"/></svg>
          <input v-model="teamKeyword" type="search" placeholder="搜索健管组名称…" />
        </label>
        <div class="team-list">
          <div
            v-for="team in visibleTeams"
            :key="team.id"
            class="team-card"
            :class="{ on: team.id === selectedTeamId }"
            role="button"
            tabindex="0"
            @click="selectTeam(team.id)"
            @keydown.enter.prevent="selectTeam(team.id)"
          >
            <img class="team-ico" :src="teamIconSrc(team.name)" alt="" />
            <span class="team-text">
              <b>{{ team.name }}</b>
              <span>{{ teamLeadLine(team) }}</span>
            </span>
            <span class="team-side">
            <span class="team-more" @click.stop>
              <el-dropdown trigger="click" popper-class="care-team-more-menu" @command="(cmd: string) => onTeamCommand(cmd, team)">
                <button type="button" class="more-btn" aria-label="更多操作">…</button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="edit">编辑</el-dropdown-item>
                    <el-dropdown-item command="bind">绑定医生</el-dropdown-item>
                    <el-dropdown-item divided command="delete" class="team-delete-item">删除</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </span>
            </span>
          </div>
          <p v-if="!visibleTeams.length" class="empty-inline">没有符合条件的健管组</p>
          <button type="button" class="create-btn" @click="createOpen = true">+ 创建健管组</button>
        </div>
        <div class="pane-foot">
          <p>共 {{ visibleTeams.length }} 个健管组 · {{ summaryPatients }} 位组内患者</p>
        </div>
      </aside>

      <section class="main-pane">
        <div class="tabs">
          <div class="tab-list" role="tablist">
            <button type="button" role="tab" :aria-selected="tab === 'patients'" :class="{ on: tab === 'patients' }" @click="setTab('patients')">
              组内患者 <em>{{ teamPatientTotal }}</em>
            </button>
            <button type="button" role="tab" :aria-selected="tab === 'team'" :class="{ on: tab === 'team' }" @click="setTab('team')">
              服务团队 <em>{{ staffMembers.length }}</em>
            </button>
            <button type="button" role="tab" :aria-selected="tab === 'pool'" :class="{ on: tab === 'pool' }" @click="setTab('pool')">
              机构公共池 <em>{{ poolCount }}</em>
            </button>
          </div>
          <div v-if="tab !== 'team'" class="tab-tools">
            <label class="search compact">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><circle cx="11" cy="11" r="6.5"/><path d="M16 16l4 4"/></svg>
              <input
                v-if="tab === 'pool'"
                v-model="poolKeyword"
                type="search"
                placeholder="搜索患者姓名、手机号…"
              />
              <input
                v-else
                v-model="patientKeyword"
                type="search"
                placeholder="搜索患者姓名、手机号…"
              />
            </label>
            <select v-if="tab === 'pool'" v-model="poolDisease" aria-label="病种筛选">
              <option value="">全部病种</option>
              <option v-for="opt in DISEASE_FILTER_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
            </select>
            <select v-else v-model="patientDisease" aria-label="病种筛选">
              <option value="">全部病种</option>
              <option v-for="opt in DISEASE_FILTER_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
            </select>
          </div>
          <button v-else type="button" class="btn primary" @click="addStaffOpen = true">+ 添加服务人员</button>
        </div>

        <template v-if="tab === 'pool'">
          <div class="table-wrap" v-loading="poolLoading">
            <table class="patient-table pool-table">
              <colgroup>
                <col class="col-check" />
                <col />
                <col />
                <col />
                <col />
                <col />
              </colgroup>
              <thead>
                <tr>
                  <th class="col-check" @click="toggleAllPool(!allPoolChecked)">
                    <input
                      type="checkbox"
                      :checked="allPoolChecked"
                      aria-label="全选本页"
                      @click.stop
                      @change="toggleAllPool(($event.target as HTMLInputElement).checked)"
                    />
                  </th>
                  <th>患者信息</th>
                  <th>年龄 / 性别</th>
                  <th>健康标签</th>
                  <th>最近随访</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="row in poolRows"
                  :key="row.peopleId"
                  class="pool-row"
                  :class="{ 'is-checked': selectedIds.includes(row.peopleId) }"
                  @click="togglePool(row.peopleId, !selectedIds.includes(row.peopleId))"
                >
                  <td class="col-check">
                    <input
                      type="checkbox"
                      :checked="selectedIds.includes(row.peopleId)"
                      :aria-label="`选择 ${row.displayName}`"
                      @click.stop
                      @change="togglePool(row.peopleId, ($event.target as HTMLInputElement).checked)"
                    />
                  </td>
                  <td>
                    <div class="who">
                      <img class="patient-avatar" :src="patientAvatarSrc(row)" alt="" />
                      <span>
                        <b>{{ row.displayName }}</b>
                        <small>{{ maskMobile(row.mobile) }}</small>
                      </span>
                    </div>
                  </td>
                  <td>{{ ageGender(row) }}</td>
                  <td>
                    <div class="tags">
                      <span v-for="tag in patientTags(row)" :key="tag" class="tag" :class="tagTone(tag)">{{ tag }}</span>
                      <span v-if="!patientTags(row).length" class="muted">-</span>
                    </div>
                  </td>
                  <td class="muted">暂无随访</td>
                  <td>
                    <button type="button" class="join-btn" :disabled="joining || !selectedTeam" @click.stop="joinPatients([row.peopleId])">加入组</button>
                  </td>
                </tr>
                <tr v-if="!poolRows.length">
                  <td colspan="6" class="empty-cell">公共池暂无待认领患者</td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="pager pool-pager">
            <div class="pager-select">
              <span v-if="!selectedIds.length" class="pager-select-empty">已选 0 项</span>
              <template v-else>
                <button
                  type="button"
                  class="btn primary pager-join"
                  :disabled="joining || !selectedTeam"
                  @click="joinPatients(selectedIds)"
                >
                  批量加入组 ({{ selectedIds.length }})
                </button>
                <button type="button" class="pager-clear" :disabled="joining" @click="selectedIds = []">清空</button>
              </template>
            </div>
            <div class="pages">
              <button type="button" :disabled="poolPage <= 1" @click="poolPage -= 1; loadPool()">‹</button>
              <button
                v-for="n in poolPageCount"
                :key="n"
                type="button"
                :class="{ on: n === poolPage }"
                @click="poolPage = n; loadPool()"
              >{{ n }}</button>
              <button type="button" :disabled="poolPage >= poolPageCount" @click="poolPage += 1; loadPool()">›</button>
              <span>{{ pageSize }} 条/页</span>
            </div>
          </div>
          <div v-if="showPoolGuide" class="guide-bar">
            <span class="hint-copy">
              <i class="guide-ico" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="8"/><path d="M12 11v5"/><path d="M12 8h.01"/></svg>
              </i>
              加入患者后，系统将为您智能推荐随访任务和管理方案
            </span>
            <button type="button" class="btn outline guide-action" @click="router.push('/workspace/cockpit')">进入智能驾驶舱 →</button>
          </div>
        </template>

        <template v-else-if="tab === 'patients'">
          <div v-if="showPatientTeamEmpty" class="patient-empty" v-loading="patientLoading">
            <img src="/images/care-teams/kpi-icon-patients.png" alt="" />
            <h3>当前健管组还没有患者</h3>
            <p v-if="poolCount > 0">机构公共池有 {{ poolCount }} 位待认领患者，认领入组后即可开启智能随访与方案管理</p>
            <p v-else-if="poolCountReady">可前往患者管理新建档案后再分配入组</p>
            <button type="button" class="patient-empty-action" @click="setTab('pool')">去机构公共池认领患者 →</button>
          </div>
          <div v-else-if="showPatientFilterEmpty" class="patient-empty filter" v-loading="patientLoading">
            <h3>没有找到符合条件的患者</h3>
            <button type="button" class="patient-empty-clear" @click="clearPatientFilters">清空筛选</button>
          </div>
          <div v-else class="table-wrap" v-loading="patientLoading">
            <table class="patient-table">
              <thead>
                <tr>
                  <th>患者信息</th>
                  <th>年龄 / 性别</th>
                  <th>健康标签</th>
                  <th>最近随访</th>
                  <th class="ops-col">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in patientRows" :key="row.peopleId">
                  <td>
                    <div class="who">
                      <img class="patient-avatar" :src="patientAvatarSrc(row)" alt="" />
                      <span>
                        <b>{{ row.displayName }}</b>
                        <small>{{ maskMobile(row.mobile) }}</small>
                      </span>
                    </div>
                  </td>
                  <td>{{ ageGender(row) }}</td>
                  <td>
                    <div class="tags">
                      <span v-for="tag in patientTags(row)" :key="tag" class="tag" :class="tagTone(tag)">{{ tag }}</span>
                      <span v-if="!patientTags(row).length" class="muted">-</span>
                    </div>
                  </td>
                  <td class="muted">暂无随访</td>
                  <td class="ops ops-col">
                    <button type="button" class="link-btn" @click="router.push(`/workspace/patients/${row.peopleId}`)">查看档案</button>
                    <button type="button" class="link-btn danger" @click="removePatient(row)">移出组</button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div v-if="patientRows.length" class="pager patient-pager">
            <span>共 {{ patientTotal }} 位</span>
            <div v-if="patientPageCount > 1" class="pages">
              <button type="button" :disabled="patientPage <= 1" @click="patientPage -= 1; loadTeamPatients()">‹</button>
              <button
                v-for="n in patientPageCount"
                :key="n"
                type="button"
                :class="{ on: n === patientPage }"
                @click="patientPage = n; loadTeamPatients()"
              >{{ n }}</button>
              <button type="button" :disabled="patientPage >= patientPageCount" @click="patientPage += 1; loadTeamPatients()">›</button>
            </div>
          </div>
        </template>

        <template v-else>
          <div class="lead-grid">
            <article class="lead-card manager">
              <img
                class="staff-avatar lead"
                :src="staffAvatarSrc(selectedTeam?.primaryCareManagerStaffId, 'CARE_MANAGER')"
                alt=""
              />
              <div>
                <small>主责健管师</small>
                <b>{{ selectedTeam?.primaryCareManagerName || '未指定' }}</b>
                <p>{{ primaryManager?.title || staffRoleLabel(selectedTeam?.primaryCareManagerStaffId) }}</p>
              </div>
              <button type="button" class="btn outline" @click="changeManagerId = selectedTeam?.primaryCareManagerStaffId ?? null; changeManagerOpen = true">更换</button>
            </article>
            <article v-if="hasDoctor(selectedTeam)" class="lead-card doctor">
              <img
                class="staff-avatar lead"
                :src="staffAvatarSrc(selectedTeam?.primaryDoctorStaffId, 'DOCTOR')"
                alt=""
              />
              <div>
                <small>主责医生</small>
                <b>{{ selectedTeam?.primaryDoctorName || primaryDoctor?.displayName }}</b>
                <p>{{ primaryDoctor?.title || '主责医生' }}</p>
              </div>
              <button type="button" class="btn outline" @click="openBindDoctor">更换</button>
            </article>
            <article v-else class="lead-card empty-doctor">
              <span class="doctor-ico" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M11 2v2"/>
                  <path d="M5 2v2"/>
                  <path d="M5 3H4a2 2 0 0 0-2 2v4a6 6 0 0 0 12 0V5a2 2 0 0 0-2-2h-1"/>
                  <path d="M8 15a6 6 0 0 0 12 0v-3"/>
                  <circle cx="20" cy="10" r="2"/>
                </svg>
              </span>
              <div>
                <b>暂未绑定主责医生</b>
                <p>绑定后，医生可同步查看本组患者诊疗与用药协助</p>
              </div>
              <button type="button" class="btn amber" @click="openBindDoctor">+ 绑定主责医生</button>
            </article>
          </div>

          <div class="collab-head">
            <h3>协作服务人员 ({{ collaboratorRows.length }})</h3>
            <div v-if="showRoleFilters" class="role-pills">
              <button
                v-for="code in roleFilters"
                :key="code"
                type="button"
                :class="{ on: roleFilter === code }"
                @click="roleFilter = code"
              >
                {{ code === 'ALL' ? '全部' : formatRole(code) }}
              </button>
            </div>
          </div>
          <div v-if="!collaboratorRows.length" class="collab-empty">
            <img src="/images/care-teams/group-icon-general.png" alt="" />
            <p class="collab-empty-title">暂无协作服务人员</p>
            <p>可邀请其他健管师、医生或营养师共同跟进本组患者</p>
            <button type="button" class="btn outline" @click="addStaffOpen = true">+ 添加服务人员</button>
          </div>
          <div v-else class="table-wrap" v-loading="membersLoading">
            <table>
              <thead>
                <tr>
                  <th>成员信息</th>
                  <th>组内角色</th>
                  <th>联系电话</th>
                  <th>加入时间</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in filteredCollaborators" :key="row.id">
                  <td>
                    <div class="who">
                      <img class="staff-avatar row" :src="staffAvatarSrc(row.staffId)" alt="" />
                      <span>
                        <b>{{ staffName(row.staffId) }}</b>
                        <small>{{ staffMap.get(row.staffId || '')?.title || staffRoleLabel(row.staffId) }}</small>
                      </span>
                    </div>
                  </td>
                  <td><span class="tag blue">{{ staffRoleLabel(row.staffId) }}</span></td>
                  <td>{{ staffPhone(row.staffId) }}</td>
                  <td>{{ formatDate(row.joinedAt) }}</td>
                  <td class="ops">
                    <button type="button" class="link-btn" @click="setPrimary(row)">设为主责</button>
                    <button type="button" class="link-btn" @click="explainRole">调整角色</button>
                    <button type="button" class="link-btn danger" @click="removeStaff(row)">移出</button>
                  </td>
                </tr>
                <tr v-if="!filteredCollaborators.length">
                  <td colspan="5" class="empty-cell">没有符合筛选条件的协作人员</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </section>
    </div>

    <CreateCareTeamDrawer v-model="createOpen" @created="onCreated" />
    <DeleteCareTeamDialog v-model="deleteOpen" :team="deleteTarget" @deleted="onTeamDeleted" />

    <el-dialog v-model="renameOpen" title="编辑健管组" width="420px">
      <el-input v-model="renameName" maxlength="40" placeholder="健管组名称" />
      <template #footer>
        <el-button @click="renameOpen = false">取消</el-button>
        <el-button type="primary" :loading="renaming" @click="saveRename">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="bindOpen" title="绑定主责医生" width="420px">
      <el-select v-model="bindDoctorId" clearable placeholder="选择主责医生" style="width: 100%">
        <el-option v-for="d in doctors" :key="d.staffId" :label="d.displayName" :value="d.staffId" />
      </el-select>
      <template #footer>
        <el-button @click="bindOpen = false">取消</el-button>
        <el-button type="primary" :loading="bindSaving" @click="saveBindDoctor">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="changeManagerOpen" title="更换主责健管师" width="420px">
      <el-select v-model="changeManagerId" placeholder="选择主责健管师" style="width: 100%">
        <el-option v-for="d in careManagers" :key="d.staffId" :label="d.displayName" :value="d.staffId" />
      </el-select>
      <template #footer>
        <el-button @click="changeManagerOpen = false">取消</el-button>
        <el-button type="primary" :loading="bindSaving" @click="saveManager">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="addStaffOpen" title="添加服务人员" width="420px">
      <el-select v-model="addStaffId" filterable placeholder="从机构成员中选择" style="width: 100%">
        <el-option
          v-for="s in addableStaff"
          :key="s.staffId"
          :label="`${s.displayName} · ${staffRoleLabel(s.staffId)}`"
          :value="s.staffId"
        />
      </el-select>
      <p class="dialog-note">加入后，组内角色按该成员的机构账号角色展示。</p>
      <template #footer>
        <el-button @click="addStaffOpen = false">取消</el-button>
        <el-button type="primary" :loading="addingStaff" @click="addStaff">加入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.care-hub {
  height: 100%;
  min-height: 0;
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
  position: relative;
  display: grid;
  grid-template-columns: 118px minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px 14px;
  height: 130px;
  min-height: 130px;
  padding: 0 18px 0 10px;
  border-radius: 20px;
  overflow: hidden;
  background: linear-gradient(105deg, #e8f2ff 0%, #f2f7ff 52%, #eef5ff 100%);
  box-shadow: 0 10px 28px rgba(37, 99, 235, 0.06);
}

.hero-mascot {
  width: 108px;
  height: 118px;
  object-fit: contain;
  object-position: center;
  align-self: center;
  justify-self: center;
}

.hero-copy {
  min-width: 0;
  padding-bottom: 0;
}

.hero-title-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.hero-edit-btn {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: #94a3b8;
  cursor: pointer;
}
.hero-edit-btn svg {
  width: 15px;
  height: 15px;
}
.hero-edit-btn:hover {
  background: #dbeafe;
  color: #2563eb;
}

.hero h1 {
  margin: 0;
  font-size: 24px;
  line-height: 1.2;
  font-weight: 700;
  letter-spacing: -0.03em;
  color: #111827;
}

.hero-sub {
  margin: 6px 0 0;
  color: #334155;
  font-size: 14px;
}

.hero-meta {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 10px;
  color: #475569;
  font-size: 13px;
}

.meta-team,
.export-btn,
.pill,
.btn,
.link-btn,
.more-btn,
.hero-edit-btn,
.scope button,
.tab-list button,
.role-pills button,
.pages button,
.create-btn {
  font-family: inherit;
  cursor: pointer;
}

.meta-team {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 0;
  border-radius: 999px;
  padding: 3px 10px 3px 4px;
  background: rgba(255, 255, 255, 0.86);
  color: #1d4ed8;
  font-weight: 650;
}
.avatar-stack { display: inline-flex; align-items: center; }
.stack-ico {
  width: 22px;
  height: 22px;
  margin-left: -6px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  box-shadow: 0 0 0 2px #f4fbff;
}
.stack-ico:first-child { margin-left: 0; }
.stack-ico svg { width: 12px; height: 12px; }
.stack-ico.blue { background: #dbeafe; color: #1d4ed8; }
.stack-ico.teal { background: #d1fae5; color: #0f7a52; }
.meta-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.meta-item svg { width: 14px; height: 14px; color: #3d5a80; }

.pill {
  border: 0;
  border-radius: 999px;
  padding: 3px 10px;
  font-size: 12px;
  font-weight: 650;
}

.pill.ok { background: #e5f8ef; color: #0f7a52; }
.pill.mute { background: #eef2f7; color: #4d6584; }
.pill.warn { background: #fff4df; color: #b45309; }

.hero-kpis {
  display: flex;
  align-items: stretch;
  gap: 10px;
  padding: 0;
  position: relative;
}

.export-btn {
  position: absolute;
  top: 6px;
  right: 16px;
  z-index: 1;
  border: 0;
  background: transparent;
  color: #1e40af;
  font-size: 13px;
  font-weight: 650;
}

.kpi {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 176px;
  min-width: 168px;
  padding: 12px 16px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 8px 20px rgba(37, 99, 235, 0.08);
}
.kpi.rate { width: 184px; }

.kpi-copy { min-width: 0; }
.kpi-copy span {
  display: block;
  color: #475569;
  font-size: 13px;
  line-height: 1.2;
}
.kpi-copy b {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 4px;
  font-size: 26px;
  line-height: 1.05;
  font-weight: 700;
  color: #111827;
}
.kpi-copy small { font-size: 13px; font-weight: 650; color: #334155; }
.kpi-spark { width: 36px; height: 18px; flex: none; }

.kpi-ico {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  object-fit: cover;
  flex: none;
}

.empty-hero {
  align-items: center;
  grid-template-columns: 118px minmax(0, 1fr) auto;
  padding: 0 22px 0 10px;
}

.workspace {
  flex: 0 0 auto;
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  align-items: stretch;
  gap: 12px;
}

.team-pane,
.main-pane {
  display: flex;
  flex-direction: column;
  background: #fff;
  border-radius: 20px;
  box-shadow: 0 10px 28px rgba(37, 99, 235, 0.05);
  overflow: hidden;
}

.pane-head,
.collab-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 14px 14px 0;
}

.tabs {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 14px;
  border-bottom: 1px solid #eef2f7;
}

.pane-head h2,
.collab-head h3,
.main-pane h3 {
  margin: 0;
  font-size: 16px;
  color: #16365f;
}

.scope {
  display: flex;
  padding: 2px;
  border-radius: 999px;
  background: #f1f5fb;
}
.scope button {
  border: 0;
  background: transparent;
  border-radius: 999px;
  padding: 4px 10px;
  color: #4d6584;
  font-size: 12px;
}
.scope button.on { background: #fff; color: #1d4ed8; font-weight: 700; }

.search {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 10px 14px 0;
  padding: 0 10px;
  height: 34px;
  border-radius: 10px;
  background: #fff;
  box-shadow: inset 0 0 0 1px #d7e3f2;
  color: #3d5a80;
}
.search.compact { margin: 0; width: 236px; }
.search svg { width: 15px; height: 15px; flex: none; }
.search input {
  width: 100%;
  border: 0;
  outline: none;
  background: transparent;
  color: #1e3a5f;
  font: inherit;
  font-size: 13px;
}
.search input::placeholder { color: #4d6584; }

.team-list {
  flex: 1 1 auto;
  padding: 12px 10px 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.team-card {
  display: grid;
  grid-template-columns: 40px minmax(0, 1fr) auto;
  cursor: pointer;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-width: 0;
  padding: 12px 14px;
  border: 1px solid transparent;
  border-radius: 14px;
  background: #fff;
  text-align: left;
  color: inherit;
}
.team-card:hover { background: #f8fafc; }
.team-card.on,
.team-card.on:hover {
  background: linear-gradient(90deg, #eef5ff, #e6f0ff);
  border-color: transparent;
  box-shadow: 0 6px 16px rgba(37, 99, 235, 0.08);
}
.team-card.on .team-text b { color: #1d4ed8; }
.team-ico {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  object-fit: cover;
}
.team-text { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.team-text b { font-size: 15px; font-weight: 700; color: #1e293b; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.team-text span { display: block; font-size: 13px; line-height: 1.35; color: #475569; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.team-text em {
  display: inline-block;
  width: fit-content;
  margin-top: 2px;
  font-style: normal;
  font-size: 11px;
  color: #b45309;
  background: #fff4df;
  border-radius: 999px;
  padding: 0 6px;
}
.team-side { display: flex; align-items: center; }
.more-btn {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: #94a3b8;
}
.more-btn:hover { background: #f1f5f9; }
.team-card.on .more-btn { color: #64748b; }
.team-card.on .more-btn:hover { background: #e8eef6; }

.pane-foot {
  margin-top: auto;
  padding: 8px 14px 12px;
}
.pane-foot p { margin: 0; color: #64748b; font-size: 12px; }
.create-btn {
  width: 100%;
  height: 36px;
  margin-top: 4px;
  border: 1px dashed #93c5fd;
  border-radius: 12px;
  background: #fff;
  color: #1d4ed8;
  font-weight: 700;
}

.tab-list {
  display: flex;
  gap: 6px;
  padding: 4px;
  background: #f1f5f9;
  border-radius: 12px;
}
.tab-list button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: none;
  background: transparent;
  border-radius: 10px;
  padding: 8px 18px;
  color: #475569;
  font-size: 14px;
  font-weight: 500;
}
.tab-list button:hover { background: #eef2f7; }
.tab-list button.on,
.tab-list button.on:hover {
  background: linear-gradient(135deg, #2563eb 0%, #3b82f6 100%);
  border: none;
  color: #ffffff;
  font-weight: 700;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.22);
}
.tab-list em {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 20px;
  margin-left: 2px;
  padding: 0 6px;
  border-radius: 999px;
  background: #e2e8f0;
  color: #475569;
  font-style: normal;
  font-size: 12px;
  font-weight: 650;
  line-height: 1;
}
.tab-list button.on em {
  background: rgba(255, 255, 255, 0.22);
  color: #ffffff;
}
.tab-tools { display: flex; align-items: center; gap: 8px; }
.tabs > .btn { margin-bottom: 0; }
.tab-tools select {
  height: 34px;
  border: 0;
  border-radius: 10px;
  background: #fff;
  box-shadow: inset 0 0 0 1px #d7e3f2;
  color: #1e3a5f;
  padding: 0 8px;
}

.hint-bar,
.guide-bar,
.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 10px 14px 0;
  padding: 10px 12px;
  border-radius: 12px;
  background: #f1f6ff;
  color: #1e3a8a;
  font-size: 13.5px;
}
.hint-copy {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.hint-copy svg { width: 16px; height: 16px; flex: none; color: #2563eb; }
.guide-ico {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: #2563eb;
  color: #fff;
  flex: none;
}
.guide-ico svg { width: 14px; height: 14px; color: #fff; }
.guide-action { font-size: 13.5px; }
.guide-bar { margin-bottom: 14px; }
.pager {
  background: transparent;
  padding: 10px 2px 2px;
  color: #475569;
  font-size: 13px;
  min-height: 44px;
}
.pager-select {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  min-height: 32px;
}
.pager-select-empty { color: #64748b; }
.btn.pager-join,
.btn.primary.pager-join {
  height: 32px;
  padding: 0 16px;
  border-radius: 999px;
  background: linear-gradient(135deg, #2563eb 0%, #3b82f6 100%);
  color: #fff;
  font-size: 13px;
  font-weight: 600;
  box-shadow: 0 2px 8px rgba(37, 99, 235, 0.2);
  white-space: nowrap;
}
.pager-clear {
  border: 0;
  padding: 0;
  background: transparent;
  color: #64748b;
  font-size: 13px;
  cursor: pointer;
}
.pager-clear:hover { color: #1e293b; }
.pager-clear:disabled { opacity: 0.55; cursor: not-allowed; }
.pool-pager .pages button {
  min-width: 32px;
  height: 32px;
}

.table-wrap {
  margin: 4px 14px 0;
  overflow: auto;
}
table { width: 100%; border-collapse: collapse; }
.pool-table { table-layout: fixed; }
th, td {
  height: 62px;
  padding: 0 10px;
  text-align: left;
  font-size: 14px;
  color: #334155;
  border-bottom: 1px solid #eef3f8;
  vertical-align: middle;
}
.patient-table tbody td {
  transition: background-color 0.15s ease;
}
.patient-table tbody tr:hover td {
  background: #edf4ff;
}
.patient-table tbody tr.is-checked td,
.patient-table tbody tr.is-checked:hover td {
  background: #e0edff;
}
.patient-table tbody tr:hover .join-btn:not(:disabled) {
  background: #eff6ff;
  border-color: #60a5fa;
}
.patient-table tbody tr:hover .link-btn:not(.danger) {
  background: #dbeafe;
}
.patient-table tbody tr:hover .link-btn.danger {
  background: #fff1f2;
}
.patient-table tbody tr:has(.empty-cell):hover td {
  background: transparent;
}
th {
  height: 44px;
  color: #475569;
  font-size: 13.5px;
  font-weight: 650;
  background: #f8fbff;
}
/* 该表实际列宽会比声明值大约 17px，29px 对应页面上的 46px */
.col-check,
col.col-check {
  width: 29px;
  padding-left: 0;
  padding-right: 4px;
  text-align: right;
}
.pool-table tbody tr.pool-row {
  cursor: pointer;
  user-select: none;
}
.pool-table th.col-check,
.pool-table td.col-check {
  cursor: pointer;
}
.pool-table input[type='checkbox'] {
  appearance: none;
  width: 18px;
  height: 18px;
  margin: 0;
  border: 1.5px solid #94a3b8;
  border-radius: 5px;
  background: #fff;
  cursor: pointer;
  vertical-align: middle;
  display: inline-grid;
  place-content: center;
}
.pool-table input[type='checkbox']::after {
  content: '';
  width: 4px;
  height: 8px;
  border: solid #fff;
  border-width: 0 1.6px 1.6px 0;
  transform: rotate(45deg) translate(-0.5px, -1px);
  opacity: 0;
}
.pool-table input[type='checkbox']:checked {
  border-color: #2563eb;
  background: #2563eb;
}
.pool-table input[type='checkbox']:checked::after {
  opacity: 1;
}
.pool-table input[type='checkbox']:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}
.pool-table th:nth-child(2), .pool-table td:nth-child(2) { width: 28%; padding-left: 5px; }
.pool-table th:nth-child(3), .pool-table td:nth-child(3) { width: 12%; white-space: nowrap; }
.pool-table th:nth-child(4), .pool-table td:nth-child(4) { width: 28%; }
.pool-table th:nth-child(5), .pool-table td:nth-child(5) { width: 14%; white-space: nowrap; }
.pool-table th:last-child, .pool-table td:last-child { width: 120px; white-space: nowrap; }
.patient-table:not(.pool-table) th:nth-child(1), .patient-table:not(.pool-table) td:nth-child(1) { width: 28%; }
.patient-table:not(.pool-table) th:nth-child(2), .patient-table:not(.pool-table) td:nth-child(2) { width: 12%; white-space: nowrap; }
.patient-table:not(.pool-table) th:nth-child(3), .patient-table:not(.pool-table) td:nth-child(3) { width: 28%; }
.patient-table:not(.pool-table) th:nth-child(4), .patient-table:not(.pool-table) td:nth-child(4) { width: 14%; white-space: nowrap; }
.patient-table:not(.pool-table) th:last-child, .patient-table:not(.pool-table) td:last-child { width: 196px; white-space: nowrap; }
.patient-table .ops-col { text-align: right; padding-right: 16px; }
.who { display: flex; align-items: center; gap: 12px; }
.who > span {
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
.who b { display: block; font-size: 15px; font-weight: 650; line-height: 1.2; color: #1e293b; }
.who small { display: block; color: #64748b; font-size: 12.5px; line-height: 1.2; }
.staff-avatar {
  border-radius: 50%;
  object-fit: cover;
  flex: none;
}
.staff-avatar.lead { width: 44px; height: 44px; }
.staff-avatar.row { width: 36px; height: 36px; }
.tags { display: flex; flex-wrap: wrap; gap: 4px; }
.tag {
  border-radius: 999px;
  padding: 2px 8px;
  font-size: 12px;
  font-weight: 650;
}
.tag.blue { background: #e7f1ff; color: #1d4ed8; }
.tag.rose { background: #ffe8ee; color: #be123c; }
.tag.amber { background: #fff4df; color: #b45309; }
.tag.violet { background: #f1ecff; color: #6d5bd0; }
.muted, .empty-cell, .empty-inline { color: #4d6584; }
.empty-cell, .empty-inline { text-align: center; padding: 24px 8px; }

.btn {
  border: 0;
  border-radius: 999px;
  padding: 7px 14px;
  font-size: 13px;
  font-weight: 700;
}
.btn.primary { background: linear-gradient(180deg, #4d94f6, #2563eb); color: #fff; }
.btn.ghost { background: #e7eef8; color: #4d6584; }
.btn.outline { background: #fff; color: #1d4ed8; box-shadow: inset 0 0 0 1px #bfdbfe; }
.btn.amber { background: #f59e0b; color: #fff; }
.btn:disabled { opacity: 0.55; cursor: not-allowed; }
.link-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 32px;
  padding: 0 14px;
  border: 0;
  background: #eef5ff;
  color: #1d4ed8;
  border-radius: 999px;
  font-weight: 700;
  white-space: nowrap;
  line-height: 1;
  transition: background-color 0.15s ease;
}
.join-btn {
  min-width: 84px;
  height: 34px;
  padding: 0 16px;
  border: 1.5px solid #93c5fd;
  border-radius: 999px;
  background: linear-gradient(180deg, #ffffff, #f4f8ff);
  color: #2563eb;
  font-size: 13.5px;
  font-weight: 650;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}
.join-btn:hover:not(:disabled) { background: #eff6ff; }
.join-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.link-btn.danger { background: transparent; color: #be123c; padding: 0 2px 0 8px; }
.ops { white-space: nowrap; }
.ops .link-btn + .link-btn { margin-left: 6px; }
.patient-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 64px 24px;
  text-align: center;
}
.patient-empty img {
  width: 64px;
  height: 64px;
  object-fit: contain;
}
.patient-empty h3 {
  margin: 16px 0 0;
  color: #1e293b;
  font-size: 16px;
  font-weight: 700;
}
.patient-empty.filter h3 { margin-top: 0; }
.patient-empty p {
  margin: 8px 0 0;
  max-width: 520px;
  color: #64748b;
  font-size: 13.5px;
  line-height: 1.6;
}
.patient-empty-action {
  margin-top: 20px;
  height: 40px;
  padding: 0 24px;
  border: 0;
  border-radius: 10px;
  background: linear-gradient(135deg, #2563eb 0%, #3b82f6 100%);
  color: #fff;
  font-size: 14px;
  font-weight: 650;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.22);
  cursor: pointer;
}
.patient-empty-action:hover { filter: brightness(1.04); }
.patient-empty-clear {
  margin-top: 14px;
  height: 32px;
  padding: 0 14px;
  border: 0;
  border-radius: 8px;
  background: #f1f5f9;
  color: #334155;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.patient-empty-clear:hover { background: #e8eef5; }
.patient-pager {
  margin-top: auto;
  padding: 10px 14px 14px;
}

.pages { display: flex; align-items: center; gap: 4px; }
.pages button {
  min-width: 28px;
  height: 28px;
  border: 0;
  border-radius: 8px;
  background: #f1f5fb;
  color: #1e3a5f;
}
.pages button.on { background: #2563eb; color: #fff; }

.lead-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  padding: 12px 14px 0;
}
.lead-card {
  display: grid;
  grid-template-columns: 44px minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px;
  padding: 12px;
  border-radius: 16px;
  background: #f4f8ff;
}
.lead-card small { color: #4d6584; }
.lead-card b { display: block; margin-top: 2px; color: #16365f; }
.lead-card p { margin: 2px 0 0; color: #4d6584; font-size: 12px; }
.lead-card.empty-doctor {
  background: #fffaf1;
  border: 1px dashed #f0c36a;
}
.doctor-ico {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  background: #eef5ff;
  color: #3b6ea8;
}
.doctor-ico svg {
  width: 22px;
  height: 22px;
}
.collab-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  margin: 12px 14px 16px;
  padding: 36px 24px;
  border: 1px dashed #dbe4f0;
  border-radius: 16px;
  background: #f8fbff;
  text-align: center;
}
.collab-empty img {
  width: 48px;
  height: 48px;
  object-fit: contain;
}
.collab-empty-title {
  margin: 12px 0 0;
  color: #334155;
  font-size: 15px;
  font-weight: 600;
}
.collab-empty p:not(.collab-empty-title) {
  margin: 6px 0 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.6;
}
.collab-empty .btn {
  margin-top: 16px;
}
.role-pills { display: flex; gap: 6px; flex-wrap: wrap; }
.role-pills button {
  border: 0;
  border-radius: 999px;
  padding: 4px 10px;
  background: #f1f5fb;
  color: #4d6584;
  font-size: 12px;
}
.role-pills button.on { background: #e7f1ff; color: #1d4ed8; font-weight: 700; }
.dialog-note { margin: 10px 0 0; color: #4d6584; font-size: 12px; }

.meta-team:focus-visible,
.btn:focus-visible,
.link-btn:focus-visible,
.export-btn:focus-visible,
.patient-empty-action:focus-visible,
.patient-empty-clear:focus-visible,
.pager-clear:focus-visible,
.tab-list button:focus-visible,
.create-btn:focus-visible,
.more-btn:focus-visible,
.hero-edit-btn:focus-visible,
.team-card:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

@media (max-width: 1440px) {
  .hero { grid-template-columns: 104px minmax(0, 1fr) auto; gap: 8px 10px; height: 128px; min-height: 128px; }
  .hero-mascot { width: 96px; height: 108px; }
  .kpi { width: 160px; min-width: 148px; padding: 10px 12px; gap: 8px; }
  .kpi.rate { width: 176px; }
  .kpi-spark { width: 28px; height: 16px; }
  .search.compact { width: 200px; }
  .workspace { grid-template-columns: 280px minmax(0, 1fr); }
  .tab-list button { padding: 8px 18px; font-size: 14px; }
}

@media (max-height: 860px) {
  .care-hub { gap: 8px; padding: 10px 24px 10px; }
  .hero { height: 126px; min-height: 126px; }
  .kpi { padding: 10px 12px; }
  th, td { height: 60px; }
  .lead-card { padding: 8px 10px; }
}
</style>

<style>
.care-team-more-menu .team-delete-item {
  color: #ef4444;
}
.care-team-more-menu .team-delete-item:hover,
.care-team-more-menu .team-delete-item:focus {
  color: #ef4444;
  background: #fef2f2;
}
</style>
