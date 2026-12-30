<script setup lang="ts">
import { computed, nextTick, onMounted, ref, useId } from 'vue'
import { StaffRole } from '../../../shared/enums'
import { api, getStaffDisplayName, getStaffId } from '../../../shared/http'
import { buildTeamName, teamNamePresets, type WbTeam } from './workbench-data'

interface OrgStaffItem {
  staffId: string
  displayName: string
  roles: string[]
}

const props = withDefaults(defineProps<{ presetName?: string; autofocus?: boolean }>(), {
  presetName: '',
  autofocus: false,
})
const emit = defineEmits<{ created: [team: WbTeam, own: boolean] }>()

const uid = useId()
const formId = `wb-team-${uid}`
const selfId = getStaffId() || ''

const name = ref(props.presetName)
const managerId = ref(selfId)
const doctorId = ref('')
const staff = ref<OrgStaffItem[]>(
  selfId ? [{ staffId: selfId, displayName: getStaffDisplayName() || '我', roles: [StaffRole.CARE_MANAGER] }] : [],
)
const existing = ref<string[]>([])
const loading = ref(true)
const creating = ref(false)
const error = ref('')
const errorField = ref<'name' | 'manager' | ''>('')
const inputRef = ref<HTMLInputElement | null>(null)

const managers = computed(() =>
  staff.value.filter((s) => s.roles?.includes(StaffRole.CARE_MANAGER) || s.roles?.includes(StaffRole.TENANT_ADMIN)),
)
const doctors = computed(() => staff.value.filter((s) => s.roles?.includes(StaffRole.DOCTOR)))
const taken = (n: string) => existing.value.includes(n.trim().toLowerCase())

const owner = computed(() => managers.value.find((s) => s.staffId === managerId.value)?.displayName?.trim() || '')
/** 当前由常用组名自动生成的方向；用户手动改名后清空 */
const autoKind = ref('')
const suggest = (kind: string) => buildTeamName(owner.value, kind, taken)

function applyKind(kind: string) {
  autoKind.value = kind
  name.value = suggest(kind)
}

onMounted(async () => {
  if (props.autofocus) void nextTick(focus)
  const [staffRes, teamRes] = await Promise.allSettled([
    api<{ data: OrgStaffItem[] }>('/api/b/v1/org-staff'),
    api<{ data: { name?: string }[] }>('/api/b/v1/care-teams'),
  ])
  if (teamRes.status === 'fulfilled') {
    existing.value = (teamRes.value.data ?? []).map((t) => (t.name || '').trim().toLowerCase())
  }
  if (staffRes.status === 'fulfilled') {
    staff.value = staffRes.value.data ?? []
    if (!managers.value.some((s) => s.staffId === managerId.value)) managerId.value = ''
  }
  const preset = name.value.trim()
  const presetKind = teamNamePresets.find((k) => preset === `${k}管理组`)
  if (!preset) applyKind(teamNamePresets[0]!)
  else if (presetKind) applyKind(presetKind)
  loading.value = false
})

function clearError() {
  error.value = ''
  errorField.value = ''
}

function fail(message: string, field: 'name' | 'manager' | '' = '') {
  error.value = message
  errorField.value = field
  if (field === 'name') focus()
}

function pick(kind: string) {
  applyKind(kind)
  clearError()
  focus()
}

function onNameInput() {
  autoKind.value = ''
  clearError()
}

function onManagerChange() {
  if (autoKind.value) applyKind(autoKind.value)
  clearError()
}

function focus() {
  void nextTick(() => inputRef.value?.focus({ preventScroll: true }))
}

async function submit() {
  if (creating.value || loading.value) return
  const value = name.value.trim()
  if (!value) return fail('请输入健管组名称', 'name')
  if (taken(value)) return fail('机构内已有同名健管组，请换一个名称', 'name')
  if (!managerId.value) return fail('请选择主责健管师', 'manager')
  creating.value = true
  clearError()
  try {
    const res = await api<{ data: WbTeam }>('/api/b/v1/care-teams', {
      method: 'POST',
      body: JSON.stringify({
        name: value,
        primaryCareManagerStaffId: managerId.value,
        primaryDoctorStaffId: doctorId.value || undefined,
      }),
    })
    emit('created', { id: res.data.id, name: res.data.name }, managerId.value === selfId)
  } catch (e) {
    const message = e instanceof Error ? e.message : '创建失败，请稍后重试'
    const duplicate = /重名|同名|已存在/.test(message)
    if (duplicate) existing.value = [...existing.value, value.toLowerCase()]
    if (duplicate && autoKind.value) {
      applyKind(autoKind.value)
      fail(`该名称刚被占用，已为你换成「${name.value}」，请再次确认`, 'name')
    } else {
      fail(message, duplicate ? 'name' : '')
    }
  } finally {
    creating.value = false
  }
}

defineExpose({ formId, creating, loading, focus })
</script>

<template>
  <form :id="formId" class="tf" novalidate @submit.prevent="submit">
    <div class="tf-field">
      <label :for="`${formId}-name`"><i aria-hidden="true">*</i>名称</label>
      <input
        :id="`${formId}-name`"
        ref="inputRef"
        v-model="name"
        maxlength="40"
        :placeholder="`例如：${suggest(teamNamePresets[0]!)}`"
        required
        :disabled="creating"
        :aria-invalid="errorField === 'name'"
        :aria-describedby="error ? `${formId}-error` : undefined"
        @input="onNameInput"
      />
      <div class="tf-presets" role="group" aria-label="常用组名">
        <button
          v-for="p in teamNamePresets"
          :key="p"
          type="button"
          :class="{ 'is-on': autoKind === p }"
          :aria-pressed="autoKind === p"
          :disabled="creating || loading"
          :title="suggest(p)"
          @click="pick(p)"
        >
          {{ p }}管理组
        </button>
      </div>
    </div>

    <div class="tf-field">
      <label :for="`${formId}-manager`"><i aria-hidden="true">*</i>主责健管师</label>
      <select
        :id="`${formId}-manager`"
        v-model="managerId"
        required
        :class="{ 'is-empty': !managerId }"
        :disabled="creating"
        :aria-invalid="errorField === 'manager'"
        @change="onManagerChange"
      >
        <option value="" disabled>{{ loading ? '加载中…' : '请选择' }}</option>
        <option v-for="s in managers" :key="s.staffId" :value="s.staffId">{{ s.displayName }}</option>
      </select>
    </div>

    <div class="tf-field">
      <label :for="`${formId}-doctor`">主责医生<small>（选填）</small></label>
      <select
        :id="`${formId}-doctor`"
        v-model="doctorId"
        :class="{ 'is-empty': !doctorId }"
        :disabled="creating || !doctors.length"
      >
        <option value="">{{ !loading && !doctors.length ? '机构内暂无医生' : '暂不指定，后续可在服务团队中绑定' }}</option>
        <option v-for="s in doctors" :key="s.staffId" :value="s.staffId">{{ s.displayName }}</option>
      </select>
    </div>

    <p v-if="error" :id="`${formId}-error`" class="tf-error" role="alert">{{ error }}</p>
    <slot :creating="creating" :loading="loading" />
  </form>
</template>

<style scoped>
.tf {
  display: grid;
  gap: 18px;
}

.tf-field {
  display: grid;
  gap: 8px;
}

label {
  font-size: 13px;
  font-weight: 600;
  color: #1f2937;
}

label i {
  margin-right: 4px;
  font-style: normal;
  color: #ef4444;
}

label small {
  font-size: 12px;
  font-weight: 400;
  color: var(--wb-mute);
}

input,
select {
  width: 100%;
  height: 40px;
  box-sizing: border-box;
  padding: 0 12px;
  border: 1px solid #d5dbe5;
  border-radius: 8px;
  outline: 0;
  background-color: #fff;
  color: var(--wb-ink);
  font: inherit;
  font-size: 14px;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

input::placeholder {
  color: var(--wb-mute);
}

input:hover:not(:disabled),
select:hover:not(:disabled) {
  border-color: #a9b6c9;
}

input:focus,
select:focus {
  border-color: var(--wb-blue);
  box-shadow: 0 0 0 3px rgba(22, 119, 255, 0.12);
}

[aria-invalid='true'] {
  border-color: #ef4444;
}

select {
  appearance: none;
  padding-right: 34px;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='16' height='16' viewBox='0 0 24 24' fill='none' stroke='%236b7280' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='m6 9 6 6 6-6'/%3E%3C/svg%3E");
  background-repeat: no-repeat;
  background-position: right 12px center;
  cursor: pointer;
}

select.is-empty {
  color: var(--wb-mute);
}

select option {
  color: var(--wb-ink);
}

input:disabled,
select:disabled {
  background-color: #f8fafc;
  cursor: not-allowed;
}

.tf-presets {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 2px;
}

.tf-presets button {
  height: 28px;
  padding: 0 10px;
  border: 1px solid var(--wb-line);
  border-radius: 6px;
  background: #fff;
  color: var(--wb-sub);
  font-size: 12px;
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease, color 0.15s ease;
}

.tf-presets button:hover:not(:disabled) {
  border-color: var(--wb-blue-line);
  color: var(--wb-blue-ink);
}

.tf-presets button.is-on {
  border-color: var(--wb-blue-line);
  background: var(--wb-blue-soft);
  color: var(--wb-blue-ink);
  font-weight: 600;
}

.tf-presets button:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.tf-error {
  margin: -6px 0 0;
  font-size: 12px;
  color: #dc2626;
}
</style>
