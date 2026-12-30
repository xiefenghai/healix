<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../shared/http'
import { getPatientAvatarSrc } from '../../shared/patient-avatar'

export interface UnassignedPatientRow {
  peopleId: string
  displayName: string
  age?: number | null
  diseaseLabels?: string[]
  gender?: string | null
  avatarUrl?: string | null
  /** 已有健管组时批量分配会覆盖 */
  careTeamId?: string | null
}

interface CareTeamListItem {
  id: string
  name: string
  primaryCareManagerName?: string | null
  primaryDoctorName?: string | null
  memberCount?: number
}

const props = defineProps<{
  modelValue: boolean
  patients: UnassignedPatientRow[]
  /** 打开时默认勾选全部传入患者（患者管理批量入组） */
  selectAllOnOpen?: boolean
  /** 从某个健管组的「去认领」入口打开时，预选该组 */
  preferredTeamId?: string | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  assigned: [payload: { peopleIds: string[]; careTeamId: string; careTeamName: string }]
  createTeam: []
  closed: []
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})

const selectedIds = ref<string[]>([])
const teams = ref<CareTeamListItem[]>([])
const teamId = ref<string | null>(null)
const loadingTeams = ref(false)
const submitting = ref(false)
const keyword = ref('')
/** all | none | 具体病种标签 */
const diseaseFilter = ref<string>('all')

function patientTags(p: UnassignedPatientRow) {
  return (p.diseaseLabels || []).map((t) => (t || '').trim()).filter(Boolean)
}

const diseaseFilterChips = computed(() => {
  const counts = new Map<string, number>()
  let untagged = 0
  for (const p of props.patients) {
    const tags = [...new Set(patientTags(p))]
    if (!tags.length) {
      untagged += 1
      continue
    }
    for (const tag of tags) counts.set(tag, (counts.get(tag) || 0) + 1)
  }
  const tags = [...counts.entries()]
    .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0], 'zh'))
    .map(([label]) => label)
  return { tags, untagged }
})

const filteredPatients = computed(() => {
  let list = props.patients
  if (diseaseFilter.value === 'none') {
    list = list.filter((p) => patientTags(p).length === 0)
  } else if (diseaseFilter.value !== 'all') {
    const key = diseaseFilter.value
    list = list.filter((p) => patientTags(p).includes(key))
  }
  const q = keyword.value.trim().toLowerCase()
  if (!q) return list
  return list.filter((p) => {
    const name = (p.displayName || '').toLowerCase()
    if (name.includes(q)) return true
    return patientTags(p).some((t) => t.toLowerCase().includes(q))
  })
})

/** 病种胶囊或搜索生效时，顶部人数改为「筛选出 / 共待分配」 */
const listFilterActive = computed(
  () => diseaseFilter.value !== 'all' || keyword.value.trim().length > 0,
)

/** 全选作用在当前可见列表（有搜索时只勾可见项） */
const visibleIds = computed(() => filteredPatients.value.map((p) => p.peopleId).filter(Boolean))
const allSelected = computed(
  () =>
    visibleIds.value.length > 0 && visibleIds.value.every((id) => selectedIds.value.includes(id)),
)
/**
 * 勾选集合与搜索过滤解耦：keyword 只影响列表展示，不改 selectedIds。
 * 已勾的 3 人在过滤后仍计入批量分配。
 */
const selectedCount = computed(() => selectedIds.value.length)
const selectedTeamName = computed(
  () => teams.value.find((t) => t.id === teamId.value)?.name?.trim() || '',
)
/** 仅一个可分配组：隐藏下拉，展示只读目标，避免无效点击 */
const singleTeamOnly = computed(() => teams.value.length === 1)
const soleTeam = computed(() => (singleTeamOnly.value ? teams.value[0] || null : null))
const canSubmit = computed(
  () => selectedCount.value > 0 && !!teamId.value && teams.value.length > 0 && !submitting.value,
)
const listRows = computed(() =>
  filteredPatients.value.map((p) => {
    const tags = (p.diseaseLabels || []).map((t) => (t || '').trim()).filter(Boolean)
    const demoParts: string[] = []
    if (p.age != null) demoParts.push(`${p.age}岁`)
    if (p.gender === 'MALE') demoParts.push('男')
    else if (p.gender === 'FEMALE') demoParts.push('女')
    return {
      ...p,
      demographics: demoParts.join(' · '),
      diseaseShown: tags.slice(0, 4),
      diseaseExtra: Math.max(0, tags.length - 4),
    }
  }),
)

/**
 * 仅依据真实病种标签匹配组名；无标签则不瞎猜。
 * 文案必须点名患者 + 具体标签，避免「有 1 位与减重相关」式幻觉。
 */
const aiHint = computed(() => {
  if (!selectedCount.value || !teams.value.length) return null
  const selected = props.patients.filter((p) => selectedIds.value.includes(p.peopleId))
  const rules = [
    {
      tagKeys: ['肥胖', '超重', '减重', '体重管理'],
      teamKeys: ['减重', '肥胖', '体重'],
      topic: '减重/肥胖',
    },
    {
      tagKeys: ['糖尿', '血糖'],
      teamKeys: ['糖尿', '血糖', '代谢'],
      topic: '糖尿病',
    },
    {
      tagKeys: ['高血压', '血压', '心脑', '冠心病', '脑卒中'],
      teamKeys: ['心脑', '血压', '血管', '慢病'],
      topic: '心脑血管',
    },
  ]
  for (const rule of rules) {
    const hits: Array<{ name: string; tag: string }> = []
    for (const p of selected) {
      const tags = (p.diseaseLabels || []).map((t) => (t || '').trim()).filter(Boolean)
      if (!tags.length) continue
      const matchedTag = tags.find((tag) => rule.tagKeys.some((k) => tag.includes(k)))
      if (!matchedTag) continue
      hits.push({ name: (p.displayName || '患者').trim(), tag: matchedTag })
    }
    if (!hits.length) continue
    const team = teams.value.find((t) =>
      rule.teamKeys.some((k) => (t.name || '').includes(k)),
    )
    if (!team) continue
    const named =
      hits.length <= 2
        ? hits.map((h) => `【${h.name}】（${h.tag}）`).join('、')
        : `${hits
            .slice(0, 2)
            .map((h) => `【${h.name}】`)
            .join('、')}等 ${hits.length} 人（含「${hits[0]!.tag}」）`
    return {
      text: `患者${named}与「${rule.topic}」相关，建议分配到「${team.name}」。`,
      teamId: team.id,
      teamName: team.name,
    }
  }
  return null
})

function applyDefaultTeam() {
  const preferred = (props.preferredTeamId || '').trim()
  if (preferred && teams.value.some((t) => t.id === preferred)) {
    teamId.value = preferred
    return
  }
  if (teams.value.length === 1 && teams.value[0]?.id) {
    teamId.value = teams.value[0].id
    return
  }
  teamId.value = null
}

watch(
  () => props.modelValue,
  (open) => {
    if (!open) return
    selectedIds.value = props.selectAllOnOpen
      ? props.patients.map((p) => p.peopleId).filter(Boolean)
      : []
    teamId.value = null
    keyword.value = ''
    diseaseFilter.value = 'all'
    void loadTeams()
  },
)

watch(
  () => props.patients,
  (list) => {
    const alive = new Set(list.map((p) => p.peopleId))
    selectedIds.value = selectedIds.value.filter((id) => alive.has(id))
  },
)

async function loadTeams() {
  loadingTeams.value = true
  try {
    const res = await api<{ data: CareTeamListItem[] }>(
      '/api/b/v1/care-teams?assignableOnly=true',
    )
    teams.value = res.data || []
    applyDefaultTeam()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载健管组失败')
    teams.value = []
  } finally {
    loadingTeams.value = false
  }
}

function toggleAll(checked: boolean | string | number) {
  if (checked) {
    const set = new Set(selectedIds.value)
    for (const id of visibleIds.value) set.add(id)
    selectedIds.value = [...set]
    return
  }
  const drop = new Set(visibleIds.value)
  selectedIds.value = selectedIds.value.filter((id) => !drop.has(id))
}

function clearSelection() {
  selectedIds.value = []
}

function toggleOne(peopleId: string, checked: boolean | string | number) {
  if (checked) {
    if (!selectedIds.value.includes(peopleId)) {
      selectedIds.value = [...selectedIds.value, peopleId]
    }
    return
  }
  selectedIds.value = selectedIds.value.filter((id) => id !== peopleId)
}

function applyAiTeam() {
  if (!aiHint.value) return
  teamId.value = aiHint.value.teamId
  ElMessage.success(`已选中「${aiHint.value.teamName}」`)
}

async function submitBatch() {
  if (!canSubmit.value) {
    if (!selectedIds.value.length) ElMessage.info('请先勾选要分配的患者')
    else if (!teamId.value) ElMessage.info('请先选择要分配到的健管组')
    return
  }
  const careTeamId = teamId.value!
  const careTeamName = selectedTeamName.value || '健管组'
  const count = selectedIds.value.length
  const selectedPeople = props.patients.filter((p) => selectedIds.value.includes(p.peopleId))
  const alreadyInTeam = selectedPeople.filter((p) => !!p.careTeamId).length
  const confirmMsg =
    alreadyInTeam > 0
      ? `您选中的 ${count} 人中，有 ${alreadyInTeam} 人已分入其他健管组，继续操作将覆盖其原有分组，并分配给「${careTeamName}」。确认继续吗？`
      : `确认将选中的 ${count} 位患者，分配给「${careTeamName}」吗？`
  try {
    await ElMessageBox.confirm(confirmMsg, '确认批量分配', {
      type: 'warning',
      confirmButtonText: `确认分配 (${count})`,
      cancelButtonText: '再看看',
    })
  } catch {
    return
  }
  submitting.value = true
  const okIds: string[] = []
  const failNames: string[] = []
  try {
    for (const id of selectedIds.value) {
      const row = props.patients.find((p) => p.peopleId === id)
      try {
        await api(`/api/b/v1/patients/${id}/care-team`, {
          method: 'PUT',
          body: JSON.stringify({ careTeamId }),
        })
        okIds.push(id)
      } catch {
        failNames.push(row?.displayName || id)
      }
    }
    if (okIds.length) {
      ElMessage.success(
        failNames.length
          ? `已分配 ${okIds.length} 人到「${careTeamName}」，${failNames.length} 人失败`
          : `成功将 ${okIds.length} 位患者分配至「${careTeamName}」`,
      )
      // 先关抽屉再通知父级刷新左栏，避免「正在处理」灰条与空组文案残留
      visible.value = false
      emit('assigned', { peopleIds: okIds, careTeamId, careTeamName })
    } else {
      ElMessage.error('分配失败，请稍后重试')
    }
  } finally {
    submitting.value = false
  }
}

function goCreateTeam() {
  emit('createTeam')
  visible.value = false
}
</script>

<template>
  <el-drawer
    v-model="visible"
    title="待分组患者处理"
    size="480px"
    append-to-body
    destroy-on-close
    class="unassigned-assign-drawer"
    modal-class="unassigned-assign-overlay"
    @closed="emit('closed')"
  >
    <p class="hint">
      <template v-if="listFilterActive">
        当前筛选出 <strong>{{ filteredPatients.length }}</strong> 位患者（共
        <strong>{{ patients.length }}</strong> 位待分配），勾选后可批量入组。
      </template>
      <template v-else>
        当前共有 <strong>{{ patients.length }}</strong> 位患者等待分配。勾选后可批量入组。
      </template>
    </p>

    <div v-if="aiHint" class="ai-hint">
      <span class="ai-hint-text"> AI 建议：{{ aiHint.text }}</span>
      <el-button size="small" type="primary" plain @click="applyAiTeam">一键选中该组</el-button>
    </div>

    <el-input
      v-if="patients.length"
      v-model="keyword"
      clearable
      class="search"
      placeholder="搜索姓名或病种…"
    />

    <div v-if="patients.length" class="filter-row" role="tablist" aria-label="按疾病筛选">
      <button
        type="button"
        class="filter-chip"
        :class="{ on: diseaseFilter === 'all' }"
        @click="diseaseFilter = 'all'"
      >
        全部
      </button>
      <button
        v-for="tag in diseaseFilterChips.tags"
        :key="tag"
        type="button"
        class="filter-chip"
        :class="{ on: diseaseFilter === tag }"
        @click="diseaseFilter = tag"
      >
        {{ tag }}
      </button>
      <button
        v-if="diseaseFilterChips.untagged"
        type="button"
        class="filter-chip"
        :class="{ on: diseaseFilter === 'none' }"
        @click="diseaseFilter = 'none'"
      >
        无标签
      </button>
    </div>

    <div class="toolbar">
      <el-checkbox
        :model-value="allSelected"
        :indeterminate="visibleIds.some((id) => selectedIds.includes(id)) && !allSelected"
        :disabled="!visibleIds.length"
        @change="toggleAll"
      >
        全选 (已选
        <strong v-if="selectedCount > 0" class="picked-count">{{ selectedCount }}</strong>
        <template v-else>0</template>)
      </el-checkbox>
      <button
        v-if="selectedCount > 0"
        type="button"
        class="clear-pick"
        @click="clearSelection"
      >
        清空选择
      </button>
    </div>

    <div v-if="listRows.length" class="list">
      <label
        v-for="p in listRows"
        :key="p.peopleId"
        class="row"
        :class="{ checked: selectedIds.includes(p.peopleId) }"
      >
        <el-checkbox
          :model-value="selectedIds.includes(p.peopleId)"
          @change="(v: boolean | string | number) => toggleOne(p.peopleId, v)"
        />
        <img class="avatar" :src="getPatientAvatarSrc(p.gender, p.age, p.avatarUrl)" alt="" />
        <span class="body">
          <strong class="name">{{ p.displayName || p.peopleId }}</strong>
          <span class="meta">
            <span v-if="p.demographics" class="demo">{{ p.demographics }}</span>
            <span
              v-if="p.diseaseShown.length"
              class="tags"
              :class="{ 'with-demo': !!p.demographics }"
            >
              <span v-for="tag in p.diseaseShown" :key="tag" class="tag">{{ tag }}</span>
              <span v-if="p.diseaseExtra > 0" class="tag more">+{{ p.diseaseExtra }}</span>
            </span>
            <span
              v-if="!p.demographics && !p.diseaseShown.length"
              class="demo muted"
            >暂无更多档案信息</span>
          </span>
        </span>
      </label>
    </div>
    <el-empty
      v-else
      :description="patients.length ? '没有匹配的患者' : '暂无待分组患者'"
      :image-size="64"
    />

    <template #footer>
      <div class="footer" v-loading="loadingTeams">
        <div class="footer-main">
          <div class="footer-target">
            <span class="assign-label">选择目标组：</span>
            <!-- 仅 1 个组：只读展示，避免无效下拉点击 -->
            <div v-if="singleTeamOnly && soleTeam" class="target-readonly" :title="soleTeam.name">
              <span class="target-icon" aria-hidden="true"></span>
              <strong class="target-name">{{ soleTeam.name }}</strong>
            </div>
            <el-select
              v-else
              v-model="teamId"
              filterable
              clearable
              teleported
              class="target-select"
              placeholder="请选择健管组…"
              :disabled="!teams.length || !selectedCount"
              popper-class="unassigned-assign-select-popper"
              :popper-options="{
                modifiers: [
                  { name: 'flip', options: { fallbackPlacements: ['top', 'bottom'] } },
                  { name: 'offset', options: { offset: [0, 6] } },
                ],
              }"
            >
              <template #prefix>
                <span class="target-icon" aria-hidden="true"></span>
              </template>
              <el-option v-for="t in teams" :key="t.id" :label="t.name" :value="t.id">
                <span class="opt-name"> {{ t.name }}</span>
                <span class="opt-meta">
                  {{ (t.primaryCareManagerName || '').trim() || '未指定主责' }} ·
                  {{ t.memberCount ?? 0 }} 位患者
                </span>
              </el-option>
            </el-select>
          </div>
          <el-button
            type="primary"
            class="batch-assign-btn"
            :loading="submitting"
            :disabled="!canSubmit"
            @click="submitBatch"
          >
            {{
              submitting
                ? '分配中…'
                : selectedCount
                  ? `批量分配 (${selectedCount}人)`
                  : '批量分配'
            }}
          </el-button>
        </div>
        <div v-if="!loadingTeams && !teams.length" class="footer-empty">
          <span>暂无健管组</span>
          <el-button link type="primary" @click="goCreateTeam">去创建健管组</el-button>
        </div>
      </div>
    </template>
  </el-drawer>
</template>

<style scoped>
.hint {
  margin: 0 0 12px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--ink-500, var(--gray-500));
}
.hint strong {
  color: var(--amber-700);
  font-weight: 700;
}
.ai-hint {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  margin: 0 0 12px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--blue-50);
  border: 1px solid var(--brand-200);
}
.ai-hint-text {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--brand-900);
}
.search {
  margin: 0 0 10px;
}
.filter-row {
  display: flex;
  flex-wrap: nowrap;
  gap: 6px;
  margin: 0 0 10px;
  overflow-x: auto;
  padding-bottom: 2px;
}
.filter-chip {
  flex-shrink: 0;
  border: 1px solid color-mix(in srgb, #e2e8f0 90%, white);
  background: #fff;
  color: #475569;
  border-radius: 999px;
  padding: 4px 10px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  cursor: pointer;
}
.filter-chip.on {
  border-color: #bfdbfe;
  background: #eff6ff;
  color: #2563eb;
}
.filter-chip:hover:not(.on) {
  border-color: #cbd5e1;
  color: #1e293b;
}
.toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.picked-count {
  color: #2563eb;
  font-weight: 650;
}
.clear-pick {
  margin-left: auto;
  border: 0;
  padding: 0;
  background: transparent;
  color: #64748b;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
.clear-pick:hover {
  color: #2563eb;
}
.list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: calc(100vh - 320px);
  overflow: auto;
  padding: 2px 2px 8px 0;
}
.row {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0;
  padding: 12px 14px;
  border: 1px solid var(--ink-100, var(--gray-200));
  border-radius: 12px;
  background: var(--white);
  cursor: pointer;
  transition: background 0.12s ease, border-color 0.12s ease, box-shadow 0.12s ease;
}
.row:hover {
  border-color: var(--ink-200);
  background: var(--ink-50);
}
.row.checked {
  border-color: var(--brand-400);
  background: var(--blue-100);
  box-shadow: inset 0 0 0 1px var(--brand-a12);
}
.avatar {
  flex: 0 0 40px;
  width: 40px;
  height: 40px;
  border-radius: 50%;
  object-fit: cover;
}
.body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 2px;
}
.name {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.35;
  color: var(--ink-800, var(--gray-800));
}
.meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  line-height: 1.45;
  color: var(--ink-500, var(--gray-500));
}
.demo.muted {
  color: var(--ink-400, var(--gray-400));
}
.tags {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  min-width: 0;
}
.tags.with-demo::before {
  content: '·';
  margin-right: 2px;
  color: var(--ink-300);
}
.tag {
  display: inline-flex;
  align-items: center;
  max-width: 7.5em;
  padding: 2px 6px;
  border-radius: 999px;
  background: var(--ink-100);
  color: var(--ink-600);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.55;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.row.checked .tag {
  background: var(--brand-200);
  color: var(--brand-900);
}
.tag.more {
  background: var(--ink-200);
  color: var(--ink-500);
  max-width: none;
}
.row.checked .tag.more {
  background: var(--blue-300);
  color: var(--auto-1e3a8a);
}
.footer {
  width: 100%;
}
.footer-main {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
}
.footer-target {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
}
.assign-label {
  flex-shrink: 0;
  margin-right: 8px;
  font-size: 13px;
  font-weight: 700;
  color: var(--ink-800);
  white-space: nowrap;
  line-height: 36px;
}
.target-icon {
  flex-shrink: 0;
  font-size: 14px;
  line-height: 1;
}
.target-readonly {
  flex: 1;
  min-width: 0;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 36px;
  box-sizing: border-box;
  padding: 8px 12px;
  border-radius: 8px;
  background: var(--ink-35);
  border: 1px solid var(--gray-200);
}
.target-readonly .target-name {
  min-width: 0;
  font-size: 14px;
  font-weight: 700;
  color: var(--ink-900);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.target-select {
  flex: 1;
  min-width: 0;
}
.batch-assign-btn {
  flex-shrink: 0;
  height: 36px;
}
.footer-empty {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
  font-size: 13px;
  color: var(--ink-500, var(--gray-500));
}
.opt-name {
  font-weight: 600;
  color: var(--ink-900);
}
.opt-meta {
  float: right;
  margin-left: 12px;
  color: var(--ink-400, var(--gray-400));
  font-size: 12px;
}
.batch-assign-btn.is-disabled,
.batch-assign-btn:disabled {
  background: var(--ink-200) !important;
  border-color: var(--ink-200) !important;
  color: var(--ink-400) !important;
  opacity: 1;
}
</style>

<style>
.el-overlay.unassigned-assign-overlay {
  background-color: rgb(15 23 42 / 0.35) !important;
  backdrop-filter: blur(2px);
  -webkit-backdrop-filter: blur(2px);
  transition: opacity 0.3s ease;
}
.unassigned-assign-drawer.el-drawer {
  width: min(480px, 92vw) !important;
}
.unassigned-assign-drawer.el-drawer .el-drawer__body {
  padding-top: 8px;
}
.unassigned-assign-drawer.el-drawer .el-drawer__footer {
  border-top: 0 solid var(--ink-100, var(--gray-200));
  background: var(--white);
  padding: 12px 16px;
  /* 给下拉留出层级，避免被列表盖住 */
  position: relative;
  z-index: 2;
}
.unassigned-assign-select-popper.el-select__popper,
.unassigned-assign-select-popper {
  z-index: 4000 !important;
  box-shadow: 0 10px 28px var(--ink-a14) !important;
}
/* 目标组下拉：浅底容器感 + 选中组名加粗加深 */
.unassigned-assign-drawer .target-select .el-select__wrapper {
  background: var(--ink-35) !important;
  box-shadow: 0 0 0 1px var(--gray-300) inset !important;
  min-height: 36px;
}
.unassigned-assign-drawer .target-select .el-select__wrapper.is-focused {
  box-shadow: 0 0 0 1px var(--el-color-primary) inset !important;
}
.unassigned-assign-drawer .target-select .el-select__selected-item,
.unassigned-assign-drawer .target-select .el-select__placeholder {
  font-size: 14px;
}
.unassigned-assign-drawer .target-select .el-select__selected-item {
  font-weight: 700 !important;
  color: var(--ink-900) !important;
}
.unassigned-assign-drawer .target-select .el-select__prefix {
  color: inherit;
}
/* 下拉列表中当前选中项：浅蓝高亮，便于二次确认 */
.unassigned-assign-select-popper .el-select-dropdown__item.is-selected {
  background: var(--blue-50) !important;
  color: var(--brand-900) !important;
  font-weight: 700;
}
.unassigned-assign-select-popper .el-select-dropdown__item.is-selected .opt-name {
  color: var(--brand-900);
}
.unassigned-assign-select-popper .el-select-dropdown__item.is-hovering,
.unassigned-assign-select-popper .el-select-dropdown__item:hover {
  background: var(--ink-100);
}
.unassigned-assign-select-popper .el-select-dropdown__item.is-selected.is-hovering,
.unassigned-assign-select-popper .el-select-dropdown__item.is-selected:hover {
  background: var(--blue-100) !important;
}
</style>
