<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type InputInstance } from 'element-plus'
import { api, getStaffDisplayName, getStaffId } from '../../shared/http'
import { StaffRole } from '../../shared/enums'

const CN_ORDINALS = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十'] as const

interface OrgStaffItem {
  staffId: string
  displayName: string
  roles: string[]
}

const NAME_PRESETS = ['高血压管理组', '减重管理组', '糖尿病管理组'] as const

const props = defineProps<{
  modelValue: boolean
  /** Agent 预填的健管组名称 */
  presetName?: string | null
  /** 首次引导时可显示「创建并认领患者」 */
  submitLabel?: string
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  created: [team: { id: string; name: string }]
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})

const formRef = ref<FormInstance>()
const nameInputRef = ref<InputInstance>()
const staffList = ref<OrgStaffItem[]>([])
/** 机构内已有组名（小写对比），用于前端防重名 */
const existingTeamNames = ref<string[]>([])
const loadingStaff = ref(false)
const creating = ref(false)
const form = ref({
  name: '',
  primaryCareManagerStaffId: null as string | null,
  primaryDoctorStaffId: null as string | null,
})

function isDuplicateTeamName(name: string) {
  const n = name.trim().toLowerCase()
  if (!n) return false
  return existingTeamNames.value.some((x) => x === n)
}

const rules = {
  name: [
    {
      required: true,
      whitespace: true,
      message: '请输入健管组名称',
      trigger: 'blur',
    },
    {
      validator: (_: unknown, value: string, callback: (e?: Error) => void) => {
        if (isDuplicateTeamName(value || '')) {
          callback(new Error('机构内已存在同名健管组，请换一个名称'))
          return
        }
        callback()
      },
      trigger: 'submit',
    },
  ],
  primaryCareManagerStaffId: [
    {
      required: true,
      message: '请选择主责健管师',
      trigger: 'change',
    },
  ],
}

const careManagers = computed(() =>
  staffList.value.filter(
    (s) => s.roles?.includes(StaffRole.CARE_MANAGER) || s.roles?.includes(StaffRole.TENANT_ADMIN),
  ),
)
const doctors = computed(() => staffList.value.filter((s) => s.roles?.includes(StaffRole.DOCTOR)))

/** 后端重名等名称错误，仅在提交冲突时展示 */
const nameServerError = ref('')
const activePreset = ref('')
const submitText = computed(() => props.submitLabel?.trim() || '创建健管组')

const namePlaceholder = computed(() => {
  const userName = resolveSelfDisplayName() || '孙悦'
  return `例如：${userName}的健管一组`
})

function isDuplicateNameError(message: string) {
  return /重名|同名|名称已存在|已存在.*健管组|健管组名称已存在/.test(message)
}

function resolveSelfDisplayName() {
  const fromSession = getStaffDisplayName()?.trim()
  if (fromSession) return fromSession
  const selfId = getStaffId()
  if (!selfId) return ''
  return careManagers.value.find((s) => s.staffId === selfId)?.displayName?.trim() || ''
}

/** 按「${姓名}的健管X组」生成机构内不重名的默认名称 */
function buildPersonalizedDefaultName(userName: string) {
  const base = `${userName}的健管`
  for (const n of CN_ORDINALS) {
    const candidate = `${base}${n}组`
    if (!isDuplicateTeamName(candidate)) return candidate
  }
  for (let i = 11; i <= 99; i++) {
    const candidate = `${base}${i}组`
    if (!isDuplicateTeamName(candidate)) return candidate
  }
  return `${userName}的健管组`
}

function fillPreset(kind: string) {
  const owner = resolveSelfDisplayName()
  let next = owner ? `${owner}的${kind}` : kind
  if (isDuplicateTeamName(next)) {
    const stem = next.endsWith('组') ? next.slice(0, -1) : next
    for (const n of CN_ORDINALS.slice(1)) {
      const candidate = `${stem}${n}组`
      if (!isDuplicateTeamName(candidate)) {
        next = candidate
        break
      }
    }
  }
  activePreset.value = kind
  nameServerError.value = ''
  form.value.name = next
  formRef.value?.clearValidate('name')
}

function resetForm() {
  const selfId = getStaffId()
  const selfIsCm = !!selfId && careManagers.value.some((s) => s.staffId === selfId)
  const preset = (props.presetName || '').trim()
  let nextName = preset
  if (!nextName) {
    const userName = resolveSelfDisplayName()
    if (userName) nextName = buildPersonalizedDefaultName(userName)
  }
  activePreset.value = ''
  nameServerError.value = ''
  form.value = {
    name: nextName,
    primaryCareManagerStaffId: selfIsCm ? selfId : null,
    primaryDoctorStaffId: null,
  }
  nextTick(() => formRef.value?.clearValidate())
}

async function loadStaff() {
  loadingStaff.value = true
  try {
    const res = await api<{ data: OrgStaffItem[] }>('/api/b/v1/org-staff')
    staffList.value = res.data ?? []
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载员工失败')
    staffList.value = []
  } finally {
    loadingStaff.value = false
  }
}

async function loadExistingTeamNames() {
  try {
    const res = await api<{ data: { name?: string }[] }>('/api/b/v1/care-teams')
    existingTeamNames.value = (res.data ?? [])
      .map((t) => (t.name || '').trim().toLowerCase())
      .filter(Boolean)
  } catch {
    existingTeamNames.value = []
  }
}

watch(
  () => props.modelValue,
  async (open) => {
    if (!open) return
    await Promise.all([loadStaff(), loadExistingTeamNames()])
    resetForm()
  },
)

watch(
  () => form.value.name,
  () => {
    if (nameServerError.value) nameServerError.value = ''
    if (activePreset.value) {
      const owner = resolveSelfDisplayName()
      const expected = owner ? `${owner}的${activePreset.value}` : activePreset.value
      if (!form.value.name.startsWith(expected.slice(0, -1))) activePreset.value = ''
    }
    if (form.value.name.trim() && !isDuplicateTeamName(form.value.name)) {
      formRef.value?.clearValidate('name')
    }
  },
)

async function focusNameInput() {
  await nextTick()
  nameInputRef.value?.focus()
}

async function submit() {
  if (creating.value) return
  try {
    await formRef.value?.validate()
  } catch {
    if (!form.value.name.trim()) void focusNameInput()
    return
  }
  creating.value = true
  nameServerError.value = ''
  try {
    const res = await api<{ data: { id: string; name: string } }>('/api/b/v1/care-teams', {
      method: 'POST',
      body: JSON.stringify({
        name: form.value.name.trim(),
        primaryCareManagerStaffId: form.value.primaryCareManagerStaffId,
        primaryDoctorStaffId: form.value.primaryDoctorStaffId || undefined,
      }),
    })
    ElMessage.success('健管组已创建')
    emit('created', { id: res.data.id, name: res.data.name })
    visible.value = false
  } catch (e) {
    const message = e instanceof Error ? e.message : '创建失败'
    if (isDuplicateNameError(message)) {
      nameServerError.value = message || '机构内已存在同名健管组，请换一个名称'
      existingTeamNames.value = [
        ...existingTeamNames.value,
        form.value.name.trim().toLowerCase(),
      ].filter(Boolean)
      void focusNameInput()
    }
    ElMessage.error(message)
  } finally {
    creating.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    width="560px"
    align-center
    destroy-on-close
    append-to-body
    class="create-care-team-dialog healix-form-dialog"
    modal-class="create-care-team-dialog-overlay"
    :close-on-click-modal="!creating"
    :close-on-press-escape="!creating"
    :show-close="!creating"
  >
    <template #header>
      <div class="create-head">
        <span class="create-mark" aria-hidden="true">
          <img src="/images/today-tasks-robot.png" alt="" />
        </span>
        <div>
          <h2>创建健管组</h2>
          <p>建立服务分组后，可随时添加协作健管师、医生并认领患者</p>
        </div>
      </div>
    </template>
    <div class="dialog-body">
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        v-loading="loadingStaff"
        label-position="top"
        require-asterisk-position="left"
        class="form"
        @submit.prevent
      >
        <el-form-item
          label="健管组名称"
          prop="name"
          required
          :class="{ 'is-name-error': !!nameServerError }"
        >
          <el-input
            ref="nameInputRef"
            v-model="form.name"
            clearable
            maxlength="40"
            :disabled="creating"
            :placeholder="namePlaceholder"
            :class="{ 'is-server-error': !!nameServerError }"
            @keyup.enter="submit"
          />
          <div class="name-presets" role="group" aria-label="常用组名">
            <button
              v-for="preset in NAME_PRESETS"
              :key="preset"
              type="button"
              :class="{ on: activePreset === preset }"
              :disabled="creating"
              @click="fillPreset(preset)"
            >
              {{ preset }}
            </button>
          </div>
          <p v-if="nameServerError" class="field-hint is-error">{{ nameServerError }}</p>
        </el-form-item>
        <el-form-item label="主责健管师" prop="primaryCareManagerStaffId" required>
          <el-select
            v-model="form.primaryCareManagerStaffId"
            filterable
            placeholder="选择主责健管师"
            style="width: 100%"
          >
            <el-option
              v-for="s in careManagers"
              :key="s.staffId"
              :label="s.displayName"
              :value="s.staffId"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="主责医生（可选）">
          <el-select
            v-model="form.primaryDoctorStaffId"
            clearable
            filterable
            placeholder="暂不指定，后续可在服务团队中绑定"
            style="width: 100%"
          >
            <el-option
              v-for="s in doctors"
              :key="s.staffId"
              :label="s.displayName"
              :value="s.staffId"
            />
          </el-select>
        </el-form-item>
      </el-form>
    </div>
    <template #footer>
      <div class="footer">
        <button type="button" class="btn-cancel" :disabled="creating" @click="visible = false">取消</button>
        <button type="button" class="btn-submit" :disabled="creating" @click="submit">
          {{ creating ? '创建中…' : submitText }}
        </button>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.dialog-body { min-height: 0; }
.form { padding-right: 2px; }
.create-head {
  display: flex;
  align-items: center;
  gap: 12px;
  padding-right: 28px;
}
.create-mark {
  width: 44px;
  height: 44px;
  border-radius: 14px;
  display: grid;
  place-items: center;
  background: #e8f2ff;
  overflow: hidden;
  flex: none;
}
.create-mark img {
  width: 40px;
  height: 44px;
  object-fit: contain;
  object-position: center bottom;
}
.create-head h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  color: #111827;
  line-height: 1.3;
}
.create-head p {
  margin: 4px 0 0;
  font-size: 13px;
  line-height: 1.45;
  color: #475569;
}
.name-presets {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}
.name-presets button {
  height: 30px;
  padding: 0 12px;
  border: 0;
  border-radius: 999px;
  background: #e8f2ff;
  color: #1d4ed8;
  font-size: 13px;
  font-weight: 650;
  cursor: pointer;
}
.name-presets button.on {
  background: #dbeafe;
  box-shadow: inset 0 0 0 1px #93c5fd;
}
.name-presets button:disabled { opacity: 0.55; cursor: not-allowed; }
.field-hint {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.4;
}
.field-hint.is-error { color: #dc2626; }
.footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  width: 100%;
}
.btn-cancel,
.btn-submit {
  height: 40px;
  padding: 0 18px;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
}
.btn-cancel {
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #334155;
}
.btn-submit {
  min-width: 120px;
  border: 0;
  background: linear-gradient(180deg, #3b82f6, #2563eb);
  color: #fff;
  box-shadow: 0 8px 16px rgba(37, 99, 235, 0.18);
}
.btn-cancel:disabled,
.btn-submit:disabled { opacity: 0.6; cursor: not-allowed; }
</style>

<style>
/* 与患者建档弹窗同一套壳：居中白卡片 + 560 宽 + 32 内边距 */
.el-overlay.create-care-team-dialog-overlay {
  background-color: rgba(15, 23, 42, 0.35) !important;
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
  transition: opacity 0.3s ease;
}
.el-overlay.create-care-team-dialog-overlay .el-overlay-dialog {
  display: flex !important;
  align-items: center;
  justify-content: center;
  overflow: auto;
}
.create-care-team-dialog.el-dialog,
.healix-form-dialog.el-dialog.create-care-team-dialog {
  display: flex;
  flex-direction: column;
  width: min(560px, calc(100vw - 32px)) !important;
  max-height: 85vh;
  height: auto !important;
  margin: auto !important;
  border-radius: 22px !important;
  overflow: hidden;
  padding: 0 !important;
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.16);
}
.create-care-team-dialog .el-dialog__header {
  flex-shrink: 0;
  margin-right: 0;
  padding: 22px 24px 18px !important;
  background: linear-gradient(180deg, #e8f2ff 0%, #ffffff 100%);
}
.create-care-team-dialog .el-dialog__headerbtn {
  top: 18px;
  right: 16px;
  width: 28px;
  height: 28px;
}
.create-care-team-dialog .el-dialog__body {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  padding: 8px 24px 6px !important;
}
.create-care-team-dialog .el-dialog__footer {
  flex: none;
  flex-shrink: 0;
  border-top: 1px solid #eef2f7;
  background: #f8fafc;
  padding: 14px 24px 18px !important;
}
.create-care-team-dialog .form .el-form-item {
  margin-bottom: 18px;
}
.create-care-team-dialog .form .el-form-item__label {
  margin-bottom: 6px !important;
  padding: 0 !important;
  font-size: 13px;
  font-weight: 650;
  color: #334155;
  line-height: 1.4;
  height: auto !important;
}
.create-care-team-dialog .form .el-input__inner,
.create-care-team-dialog .form .el-select__selected-item,
.create-care-team-dialog .form .el-select__placeholder {
  font-size: 14px;
  font-weight: 400;
  color: var(--ink-800, var(--gray-800));
}
.create-care-team-dialog .form .el-input__wrapper,
.create-care-team-dialog .form .el-select__wrapper {
  min-height: 42px;
  border-radius: 12px;
  background-color: #fff !important;
  box-shadow: 0 0 0 1px #e2e8f0 inset !important;
}
.create-care-team-dialog .form .el-input__wrapper.is-focus,
.create-care-team-dialog .form .el-select__wrapper.is-focused {
  box-shadow: 0 0 0 1px #93c5fd inset, 0 0 0 3px rgba(59, 130, 246, 0.12) !important;
}
.create-care-team-dialog .form .el-input.is-server-error .el-input__wrapper,
.create-care-team-dialog .form .el-input.is-server-error .el-input__wrapper.is-focus {
  box-shadow: 0 0 0 1px #f87171 inset !important;
}
/* 有字时显示极小清空按钮，与字数统计并排不抢视觉 */
.create-care-team-dialog .form .el-input__clear {
  font-size: 12px;
  width: 14px;
  height: 14px;
  margin-right: 2px;
  color: var(--ink-400, var(--gray-400));
}
.create-care-team-dialog .form .el-input__clear:hover {
  color: var(--ink-600, var(--ink-650));
}
</style>
