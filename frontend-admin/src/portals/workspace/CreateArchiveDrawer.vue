<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  ElMessage,
  ElMessageBox,
  type DialogProps,
  type FormInstance,
  type FormRules,
  type InputInstance,
} from 'element-plus'
import { api } from '../../shared/http'
import { markBirthdayEstimated } from '../../shared/birthday-estimated'

export interface CreateArchivePreset {
  name?: string | null
  gender?: string | null
  birthday?: string | null
  mobile?: string | null
  /** 选填身高 cm */
  heightCm?: number | string | null
}

export interface CreateArchiveResult {
  peopleId: string
  displayName: string
  /** 建档后是否已分配健管组（含仅 1 组时自动入组） */
  careTeamAssigned: boolean
  /** 已入组时的健管组 id，便于左栏展开 */
  careTeamId?: string | null
  /** 生日是否由年龄推算（YYYY-01-01） */
  birthdayEstimated?: boolean
}

interface DuplicateCandidate {
  peopleId: string
  displayName: string
  gender?: string
  birthday?: string
  mobileMasked?: string | null
  mobileOwner?: string | null
  hasIdentity: boolean
  inCurrentOrg: boolean
  confirmRequired?: boolean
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
  /** Agent 已抽到的字段，打开时预填 */
  preset?: CreateArchivePreset | null
  /** 从某健管组「+」进入：建档成功后自动入该组，跳过分配步 */
  defaultCareTeamId?: string | null
  defaultCareTeamName?: string | null
  /**
   * 父页面已经拿到的健管组（驾驶舱左栏「我的患者」）。
   * 有值时直接渲染，避免再等一次接口时下拉只剩「暂不分组」。
   */
  careTeams?: Array<{ id?: string | null; name?: string | null }> | null
  /**
   * 局部挂载点：CSS 选择器或 HTMLElement（如驾驶舱中间栏）。
   * 有值且已解析到节点时，遮罩/弹窗仅覆盖该容器；否则挂 body。
   */
  mountSelector?: string | HTMLElement | null
}>()

/**
 * Teleport 目标须在挂载前存在；同树内的 #cockpit-workbench 首帧可能尚未入库。
 * 先挂 body，nextTick / 打开时再解析到真实容器，避免 Vue warn。
 */
const dialogAppendTo = ref<string | HTMLElement>('body')

function syncDialogAppendTo() {
  const raw = props.mountSelector
  if (!raw) {
    dialogAppendTo.value = 'body'
    return
  }
  if (typeof raw !== 'string') {
    dialogAppendTo.value = raw
    return
  }
  const sel = raw.trim()
  if (!sel || sel === 'body') {
    dialogAppendTo.value = 'body'
    return
  }
  const el = typeof document !== 'undefined' ? document.querySelector(sel) : null
  dialogAppendTo.value = el instanceof HTMLElement ? el : 'body'
}

const scopedToWorkbench = computed(
  () => !!props.mountSelector && dialogAppendTo.value !== 'body',
)
const dialogModalClass = computed(() =>
  [
    'create-archive-dialog-overlay',
    scopedToWorkbench.value ? 'create-archive-dialog-overlay--scoped' : '',
  ]
    .filter(Boolean)
    .join(' '),
)

const emit = defineEmits<{
  'update:modelValue': [boolean]
  /** form | assign，供父级改输入框提示 */
  phase: [phase: 'form' | 'assign']
  /** 建档已落库、进入分配步（尚未关弹窗） */
  archived: [payload: { peopleId: string; displayName: string }]
  /** 分配步确认或暂不分配后关闭 */
  created: [result: CreateArchiveResult]
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})

onMounted(() => {
  void nextTick(syncDialogAppendTo)
})

watch(
  () => props.mountSelector,
  () => {
    void nextTick(syncDialogAppendTo)
  },
)

watch(visible, (open) => {
  if (open) syncDialogAppendTo()
})

function emptyForm() {
  return {
    name: '',
    gender: '',
    birthday: '' as string,
    mobile: '',
    /** 选填；有值则建档后写入 HEIGHT 指标，便于 BMI/热量估算 */
    heightCm: '' as string,
    identityType: 'ID_CARD',
    identityValue: '',
  }
}

const formRef = ref<FormInstance>()
const nameInputRef = ref<InputInstance>()
const birthdayPickerRef = ref<unknown>(null)
const form = ref(emptyForm())
/** 失焦校验专用：空值也要显示范围提示（而非仅「请选择日期」） */
const birthdayBlurInvalid = ref(false)
/** date=日历；age=仅输入年龄并推算 YYYY-01-01 */
const birthdayInputMode = ref<'date' | 'age'>('date')
const ageInput = ref('')
const ageError = ref('')
/** 当前 birthday 是否由年龄推算（提交后仍回显「估算」） */
const birthdayEstimated = ref(false)

const estimatedBirthdayPreview = computed(() => {
  const age = parseAgeInput(ageInput.value)
  if (age == null) return ''
  return ageToBirthday(age)
})
const showIdentity = ref(false)
const submitting = ref(false)
const duplicates = ref<DuplicateCandidate[]>([])
const duplicateVisible = ref(false)
/** 提交成功后放行关闭，避免未保存确认挡住成功收起 */
const allowCloseOnce = ref(false)

/** form=填写建档；assign=建档成功后分配健管组 */
const step = ref<'form' | 'assign'>('form')
const createdPeopleId = ref('')
const createdDisplayName = ref('')
const assignFormRef = ref<FormInstance>()
const assignForm = ref({ teamId: null as string | null })
const teams = ref<CareTeamListItem[]>([])
const filteredTeams = ref<CareTeamListItem[]>([])
const loadingTeams = ref(false)
const assigning = ref(false)
const searchQuery = ref('')
const allowEnterSelect = ref(false)

const assignRules: FormRules = {
  teamId: [{ required: true, message: '请选择健管组', trigger: 'change' }],
}

const dialogTitle = computed(() =>
  step.value === 'assign' ? '分配健管组' : '患者建档',
)

/** 建档表单里「暂不分组」的选项值，不对应真实健管组 */
const POOL_TEAM_VALUE = '__POOL__'
/** 建档表单自己的组列表，不跟分配步的 teams 混用（分配步会清空 teams） */
const archiveTeams = ref<CareTeamListItem[]>([])
const archiveTeamId = ref(POOL_TEAM_VALUE)
const archiveTeamTouched = ref(false)
const loadingArchiveTeams = ref(false)
const archiveTeamOptions = computed<CareTeamListItem[]>(() => [
  ...archiveTeams.value,
  { id: POOL_TEAM_VALUE, name: '暂不分组' },
])
let archiveTeamLoadSeq = 0
let applyingArchiveTeamDefault = false

function normalizeArchiveTeams(
  list: Array<{ id?: string | null; name?: string | null; careTeamId?: string | null; careTeamName?: string | null }> | null | undefined,
) {
  const seen = new Set<string>()
  const out: CareTeamListItem[] = []
  for (const item of list || []) {
    const id = String(item?.id || item?.careTeamId || '').trim()
    const name = String(item?.name || item?.careTeamName || '').trim()
    if (!id || id === POOL_TEAM_VALUE || seen.has(id)) continue
    seen.add(id)
    out.push({ id, name: name || '未命名组' })
  }
  return out
}

function pickDefaultArchiveTeam(list: CareTeamListItem[]) {
  const preset = (props.defaultCareTeamId || '').trim()
  if (preset && list.some((t) => t.id === preset)) return preset
  if (list[0]?.id) return list[0].id
  return POOL_TEAM_VALUE
}

function applyArchiveTeamDefault() {
  if (archiveTeamTouched.value) return
  applyingArchiveTeamDefault = true
  archiveTeamId.value = pickDefaultArchiveTeam(archiveTeams.value)
  void nextTick(() => {
    applyingArchiveTeamDefault = false
  })
}

function seedArchiveTeamsFromProps() {
  const fromProps = normalizeArchiveTeams(props.careTeams)
  if (!fromProps.length) return
  archiveTeams.value = fromProps
  applyArchiveTeamDefault()
}

function onArchiveTeamUserChange() {
  if (applyingArchiveTeamDefault) return
  archiveTeamTouched.value = true
}

async function loadArchiveTeams() {
  const seq = ++archiveTeamLoadSeq
  loadingArchiveTeams.value = true
  try {
    const res = await api<{ data?: CareTeamListItem[] } | CareTeamListItem[]>(
      '/api/b/v1/care-teams?assignableOnly=true',
    )
    if (seq !== archiveTeamLoadSeq) return
    const raw = Array.isArray(res) ? res : res?.data
    const list = normalizeArchiveTeams(raw)
    if (list.length) {
      archiveTeams.value = list
      applyArchiveTeamDefault()
    } else if (!archiveTeams.value.length) {
      archiveTeamId.value = POOL_TEAM_VALUE
    }
  } catch (e) {
    if (seq !== archiveTeamLoadSeq) return
    if (!archiveTeams.value.length) {
      archiveTeamId.value = POOL_TEAM_VALUE
      ElMessage.error(e instanceof Error ? e.message : '加载健管组失败')
    }
  } finally {
    if (seq === archiveTeamLoadSeq) loadingArchiveTeams.value = false
  }
}

function setGender(value: 'MALE' | 'FEMALE') {
  if (archiveParsed.value || submitting.value) return
  form.value.gender = value
}

async function joinCareTeam(peopleId: string, careTeamId: string): Promise<boolean> {
  try {
    await api(`/api/b/v1/patients/${peopleId}/care-team`, {
      method: 'PUT',
      body: JSON.stringify({ careTeamId }),
    })
    return true
  } catch {
    return false
  }
}

const archiveParsed = computed(() => {
  if (form.value.identityType !== 'ID_CARD') return null
  return parseIdCard(form.value.identityValue)
})

watch(archiveParsed, (v) => {
  if (!v) return
  form.value.gender = v.gender
  form.value.birthday = v.birthday
  birthdayInputMode.value = 'date'
  birthdayEstimated.value = false
  ageInput.value = ''
  ageError.value = ''
  formRef.value?.clearValidate(['gender', 'birthday'])
})

function parseAgeInput(raw: string): number | null {
  const text = (raw || '').trim()
  if (!text || !/^\d+$/.test(text)) return null
  const n = Number(text)
  if (!Number.isInteger(n) || n < 0 || n > 120) return null
  return n
}

function ageToBirthday(age: number): string {
  const year = new Date().getFullYear() - age
  return `${year}-01-01`
}

function switchBirthdayMode() {
  if (archiveParsed.value) return
  if (birthdayInputMode.value === 'date') {
    birthdayInputMode.value = 'age'
    birthdayBlurInvalid.value = false
    ageError.value = ''
    if (form.value.birthday && isValidBirthday(form.value.birthday)) {
      const y = Number(String(form.value.birthday).slice(0, 4))
      const age = new Date().getFullYear() - y
      if (age >= 0 && age <= 120) ageInput.value = String(age)
    }
    void formRef.value?.clearValidate('birthday')
    return
  }
  birthdayInputMode.value = 'date'
  ageError.value = ''
  // 切回日期时保留已推算的 birthday，但允许用户改精确日
}

watch(birthdayInputMode, (mode) => {
  if (mode === 'date') bindBirthdayNativeInput()
  else unbindBirthdayNativeInput()
})

onUnmounted(() => unbindBirthdayNativeInput())

function onAgeInput(v: string | number) {
  ageInput.value = String(v ?? '')
    .replace(/\D/g, '')
    .slice(0, 3)
  ageError.value = ''
}

function onAgeBlur() {
  const raw = ageInput.value.trim()
  if (!raw) {
    ageError.value = ''
    form.value.birthday = ''
    birthdayEstimated.value = false
    void formRef.value?.validateField('birthday')
    return
  }
  if (!/^\d+$/.test(raw)) {
    ageError.value = '请输入 0～120 的整数年龄'
    form.value.birthday = ''
    birthdayEstimated.value = false
    return
  }
  const n = Number(raw)
  if (n < 0 || n > 120) {
    ageError.value = '请输入 0～120 的整数年龄'
    form.value.birthday = ''
    birthdayEstimated.value = false
    return
  }
  ageError.value = ''
  form.value.birthday = ageToBirthday(n)
  birthdayEstimated.value = true
  void formRef.value?.clearValidate('birthday')
}

function parseIdCard(raw: string) {
  const id = (raw || '').trim().toUpperCase()
  if (!/^\d{17}[\dX]$/.test(id)) return null
  const y = id.slice(6, 10)
  const m = id.slice(10, 12)
  const d = id.slice(12, 14)
  const birth = new Date(Number(y), Number(m) - 1, Number(d))
  if (
    birth.getFullYear() !== Number(y) ||
    birth.getMonth() !== Number(m) - 1 ||
    birth.getDate() !== Number(d)
  ) {
    return null
  }
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  birth.setHours(0, 0, 0, 0)
  if (birth.getTime() > today.getTime()) return null
  const birthday = `${y}-${m}-${d}`
  const genderCode = Number(id.charAt(16))
  const gender = Number.isNaN(genderCode) ? 'UNKNOWN' : genderCode % 2 === 1 ? 'MALE' : 'FEMALE'
  return { birthday, gender }
}

const BIRTHDAY_RANGE_HINT = '请输入正确的日期范围（1900年-至今）'

function disabledBirthdayDate(d: Date) {
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  const year = d.getFullYear()
  if (year < 1900 || year > today.getFullYear()) return true
  const x = new Date(year, d.getMonth(), d.getDate())
  return x.getTime() > today.getTime()
}

/** 19900101 / 1990-01-01 / 1990/01/01 → YYYY-MM-DD；无法识别返回 null */
function formatCompactBirthday(raw: string): string | null {
  const text = (raw || '').trim()
  if (!text) return null
  const digits = text.replace(/\D/g, '')
  if (digits.length === 8) {
    return `${digits.slice(0, 4)}-${digits.slice(4, 6)}-${digits.slice(6, 8)}`
  }
  const normalized = text.replace(/[/.]/g, '-')
  if (/^\d{4}-\d{1,2}-\d{1,2}$/.test(normalized)) {
    const [y, m, d] = normalized.split('-')
    return `${y}-${m.padStart(2, '0')}-${d.padStart(2, '0')}`
  }
  return null
}

function isValidBirthday(value: unknown): boolean {
  if (value == null || value === '') return false
  const raw = formatCompactBirthday(String(value)) || String(value).trim()
  if (!/^\d{4}-\d{2}-\d{2}$/.test(raw)) return false
  const d = new Date(`${raw}T00:00:00`)
  if (Number.isNaN(d.getTime())) return false
  const [y, m, day] = raw.split('-').map(Number)
  if (d.getFullYear() !== y || d.getMonth() + 1 !== m || d.getDate() !== day) return false
  if (y < 1900) return false
  return !disabledBirthdayDate(d)
}

function readBirthdayInputEl(): HTMLInputElement | null {
  // 优先用已绑定的原生 input，避免 EP 组件 $el 形态不一致
  if (birthdayNativeInputEl?.isConnected) return birthdayNativeInputEl
  const inst = birthdayPickerRef.value as
    | { $el?: unknown; input?: HTMLInputElement | { $el?: unknown } }
    | null
    | undefined
  if (!inst) return null
  // Element Plus DatePicker 可能暴露 input 组件/节点
  const exposed = inst.input
  if (exposed instanceof HTMLInputElement) return exposed
  if (exposed && typeof exposed === 'object' && exposed.$el instanceof HTMLInputElement) {
    return exposed.$el
  }
  const root = inst.$el
  if (!(root instanceof Element)) return null
  return (
    (root.querySelector('input.el-input__inner') as HTMLInputElement | null) ||
    (root.querySelector('input') as HTMLInputElement | null)
  )
}

let birthdayNativeInputEl: HTMLInputElement | null = null

/** 连续输入 8 位数字时即时格式化为 YYYY-MM-DD */
function onBirthdayNativeInput(e: Event) {
  const input = e.target as HTMLInputElement
  const raw = input.value || ''
  const digits = raw.replace(/\D/g, '')
  if (digits.length !== 8) return
  const formatted = `${digits.slice(0, 4)}-${digits.slice(4, 6)}-${digits.slice(6, 8)}`
  input.value = formatted
  birthdayBlurInvalid.value = false
  birthdayEstimated.value = false
  if (isValidBirthday(formatted)) {
    form.value.birthday = formatted
    void formRef.value?.clearValidate('birthday')
  } else {
    // 先展示格式化结果，失焦时再严格校验清空
    form.value.birthday = formatted
  }
}

function unbindBirthdayNativeInput() {
  if (!birthdayNativeInputEl) return
  birthdayNativeInputEl.removeEventListener('input', onBirthdayNativeInput)
  birthdayNativeInputEl = null
}

function bindBirthdayNativeInput() {
  unbindBirthdayNativeInput()
  const attach = (tries = 0) => {
    const input = readBirthdayInputEl()
    if (!input) {
      if (tries < 8) void nextTick(() => attach(tries + 1))
      return
    }
    birthdayNativeInputEl = input
    input.addEventListener('input', onBirthdayNativeInput)
  }
  void nextTick(() => attach())
}

function clearBirthdayWithError() {
  birthdayBlurInvalid.value = true
  form.value.birthday = ''
  const input = readBirthdayInputEl()
  if (input) input.value = ''
  void nextTick(() => {
    void formRef.value?.validateField('birthday')
  })
}

/** 面板点选或解析成功后的值校验 */
function onBirthdayPicked(value: string | null) {
  birthdayBlurInvalid.value = false
  if (!value) return
  const formatted = formatCompactBirthday(value) || value
  if (isValidBirthday(formatted)) {
    form.value.birthday = formatted
    birthdayEstimated.value = false
    void formRef.value?.clearValidate('birthday')
    return
  }
  clearBirthdayWithError()
}

/** 失焦：智能格式化 + 严格范围校验；非法则清空并红框提示 */
function onBirthdayBlur() {
  const input = readBirthdayInputEl()
  const raw = (input?.value || form.value.birthday || '').trim()
  if (!raw) {
    birthdayBlurInvalid.value = false
    void formRef.value?.validateField('birthday')
    return
  }
  const formatted = formatCompactBirthday(raw)
  if (!formatted || !isValidBirthday(formatted)) {
    clearBirthdayWithError()
    return
  }
  birthdayBlurInvalid.value = false
  form.value.birthday = formatted
  birthdayEstimated.value = false
  if (input && input.value !== formatted) input.value = formatted
  void formRef.value?.clearValidate('birthday')
}

/** 与后端 PeopleNames 一致：中文/英文人名，拒绝纯数字等脏输入 */
function isValidPeopleName(raw: string): boolean {
  const name = String(raw || '').trim()
  if (name.length < 2 || name.length > 64) return false
  if (!/^[\u4e00-\u9fffA-Za-z·•\-\s]+$/.test(name)) return false
  if (!/[\u4e00-\u9fffA-Za-z]/.test(name)) return false
  return name.replace(/[·•\-\s]/g, '').length >= 2
}

const rules: FormRules = {
  name: [
    { required: true, whitespace: true, message: '请输入姓名', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        const v = String(value || '').trim()
        if (!v) {
          callback()
          return
        }
        if (v.length < 2) {
          callback(new Error('姓名至少2个字'))
          return
        }
        if (!isValidPeopleName(v)) {
          callback(new Error('姓名格式不正确'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  gender: [{ required: true, message: '请选择性别', trigger: 'change' }],
  birthday: [
    {
      validator: (_rule, value, callback) => {
        if (birthdayBlurInvalid.value) {
          callback(new Error(BIRTHDAY_RANGE_HINT))
          return
        }
        if (!value) {
          callback(new Error('请选择日期'))
          return
        }
        if (!isValidBirthday(value)) {
          callback(new Error(BIRTHDAY_RANGE_HINT))
          return
        }
        callback()
      },
      trigger: ['change', 'blur'],
    },
  ],
  mobile: [
    { required: true, whitespace: true, message: '请输入手机号', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        const v = String(value || '').trim()
        if (!v) {
          callback()
          return
        }
        if (!/^1[3-9]\d{9}$/.test(v)) {
          callback(new Error('请输入正确的手机号'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  identityValue: [
    {
      validator: (_rule, value, callback) => {
        const v = String(value || '').trim()
        if (!v) {
          callback()
          return
        }
        if (form.value.identityType === 'ID_CARD' && !parseIdCard(v)) {
          callback(new Error('身份证号格式不正确'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
}

function resetAssignState() {
  step.value = 'form'
  createdPeopleId.value = ''
  createdDisplayName.value = ''
  assignForm.value = { teamId: null }
  teams.value = []
  filteredTeams.value = []
  searchQuery.value = ''
  allowEnterSelect.value = false
  assigning.value = false
}

/** 流程词/脏缓存不得进姓名框；未明确抽到姓名时保持空白 */
function sanitizePresetName(raw?: string | null): string {
  const name = String(raw || '').trim()
  if (!name) return ''
  if (
    /^(患者|客户|建档|新建|录入|登记|姓名|本人|手机|电话|出生|日期|待补充|未填写|分组|未分组|待分组|健管组|分配|批量|确认|创建|表单)$/.test(
      name,
    ) ||
    name.includes('分组') ||
    name.includes('健管')
  ) {
    return ''
  }
  return name
}

function applyPreset() {
  const next = emptyForm()
  const p = props.preset
  if (p) {
    const name = sanitizePresetName(p.name)
    if (name) next.name = name
    if (p.gender === 'MALE' || p.gender === 'FEMALE' || p.gender === 'UNKNOWN') {
      next.gender = p.gender
    }
    if (p.birthday?.trim()) next.birthday = p.birthday.trim().slice(0, 10)
    if (p.mobile?.trim()) next.mobile = p.mobile.trim()
    const h =
      typeof p.heightCm === 'number'
        ? p.heightCm
        : typeof p.heightCm === 'string'
          ? Number(String(p.heightCm).trim())
          : NaN
    if (Number.isFinite(h) && h >= 100 && h <= 230) next.heightCm = String(Math.round(h))
  }
  form.value = next
  showIdentity.value = false
  birthdayBlurInvalid.value = false
  birthdayInputMode.value = 'date'
  ageInput.value = ''
  ageError.value = ''
  birthdayEstimated.value = false
  duplicates.value = []
  duplicateVisible.value = false
  archiveTeamTouched.value = false
  seedArchiveTeamsFromProps()
  if (!archiveTeams.value.length) archiveTeamId.value = POOL_TEAM_VALUE
  resetAssignState()
  nextTick(() => formRef.value?.clearValidate())
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      applyPreset()
      emit('phase', 'form')
      void loadArchiveTeams()
      if (birthdayInputMode.value === 'date') bindBirthdayNativeInput()
    } else {
      unbindBirthdayNativeInput()
    }
  },
)

watch(
  () => props.careTeams,
  () => {
    if (!props.modelValue) return
    seedArchiveTeamsFromProps()
  },
  { deep: true },
)

watch(step, (s) => {
  if (props.modelValue) emit('phase', s)
})

/** 一输入/一选择就清红框，不必等下次提交 */
watch(
  () => form.value.name,
  () => formRef.value?.clearValidate('name'),
)
watch(
  () => form.value.gender,
  () => formRef.value?.clearValidate('gender'),
)
watch(
  () => form.value.birthday,
  () => formRef.value?.clearValidate('birthday'),
)
watch(
  () => form.value.mobile,
  () => formRef.value?.clearValidate('mobile'),
)
watch(
  () => form.value.identityValue,
  () => formRef.value?.clearValidate('identityValue'),
)

const formDirty = computed(() => {
  const f = form.value
  return !!(
    f.name.trim() ||
    f.gender ||
    f.birthday ||
    ageInput.value.trim() ||
    f.mobile.trim() ||
    f.identityValue.trim() ||
    showIdentity.value
  )
})

/** 结束建档流程：通知父级刷新左栏，再关闭弹窗 */
function emitCreatedAndClose(careTeamAssigned: boolean, careTeamId?: string | null) {
  const peopleId = createdPeopleId.value
  const displayName = createdDisplayName.value
  const teamId =
    (careTeamId || '').trim() ||
    (careTeamAssigned ? (assignForm.value.teamId || props.defaultCareTeamId || '').trim() : '') ||
    null
  createdPeopleId.value = ''
  allowCloseOnce.value = true
  if (peopleId) {
    if (birthdayEstimated.value) markBirthdayEstimated(peopleId)
    emit('created', {
      peopleId,
      displayName,
      careTeamAssigned,
      careTeamId: teamId,
      birthdayEstimated: birthdayEstimated.value,
    })
  }
  visible.value = false
}

const beforeClose: DialogProps['beforeClose'] = (done) => {
  if (allowCloseOnce.value) {
    allowCloseOnce.value = false
    done()
    return
  }
  // 建档已成功、停在分配步：关闭视为「暂不分配」，患者进入「未分组」
  if (step.value === 'assign' && createdPeopleId.value) {
    if (assigning.value) return
    const peopleId = createdPeopleId.value
    const displayName = createdDisplayName.value
    createdPeopleId.value = ''
    ElMessage.info('已跳过分组。该患者将进入「未分组患者」池，您可随时在左侧列表处理。')
    if (peopleId) {
      emit('created', { peopleId, displayName, careTeamAssigned: false })
    }
    done()
    return
  }
  if (submitting.value || !formDirty.value) {
    done()
    return
  }
  ElMessageBox.confirm('档案信息尚未保存，确认要关闭吗？', '提示', {
    type: 'warning',
    confirmButtonText: '确认关闭',
    cancelButtonText: '继续填写',
  })
    .then(() => done())
    .catch(() => {
      /* 留在弹窗 */
    })
}

function requestClose() {
  beforeClose?.(() => {
    visible.value = false
  })
}

async function focusFirstInvalid() {
  await nextTick()
  const f = form.value
  if (!f.name.trim()) {
    nameInputRef.value?.focus()
    return
  }
  // 性别/日期为选择器，滚动到表单顶部附近即可
  const err = document.querySelector(
    '.create-archive-dialog .el-form-item.is-error',
  ) as HTMLElement | null
  err?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

async function submit() {
  if (submitting.value) return
  if (birthdayInputMode.value === 'age') {
    onAgeBlur()
    if (ageError.value) {
      void focusFirstInvalid()
      return
    }
  } else {
    onBirthdayBlur()
    if (birthdayBlurInvalid.value) {
      void focusFirstInvalid()
      return
    }
  }
  if (showIdentity.value && form.value.identityValue.trim()) {
    try {
      await formRef.value?.validateField('identityValue')
    } catch {
      void focusFirstInvalid()
      return
    }
  }
  try {
    await formRef.value?.validate()
  } catch {
    void focusFirstInvalid()
    return
  }

  submitting.value = true
  try {
    const f = form.value
    try {
      const q = new URLSearchParams({
        name: f.name.trim(),
        gender: f.gender,
        birthday: f.birthday,
        mobile: f.mobile.trim(),
      })
      const res = await api<{ data: DuplicateCandidate[] }>(
        `/api/b/v1/patients/archives/duplicates?${q}`,
      )
      duplicates.value = res.data ?? []
    } catch {
      duplicates.value = []
    }
    const needConfirm = duplicates.value.filter((d) => d.confirmRequired)
    if (needConfirm.length) {
      duplicateVisible.value = true
      return
    }
    const auto = duplicates.value.find((d) => !d.confirmRequired)
    if (auto?.inCurrentOrg) {
      ElMessage.warning('该患者已在本机构')
      return
    }
    await createArchive(auto?.peopleId ?? null, { keepSubmitting: true })
  } finally {
    submitting.value = false
  }
}

async function loadTeamsForAssign() {
  loadingTeams.value = true
  try {
    const res = await api<{ data: CareTeamListItem[] }>(
      '/api/b/v1/care-teams?assignableOnly=true',
    )
    teams.value = res.data || []
    filteredTeams.value = teams.value.slice()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载健管组失败')
    teams.value = []
    filteredTeams.value = []
  } finally {
    loadingTeams.value = false
  }
}

function matchesTeamQuery(t: CareTeamListItem, query: string) {
  const q = query.trim().toLowerCase()
  if (!q) return true
  const hay = [t.name, t.primaryCareManagerName, t.primaryDoctorName]
    .filter(Boolean)
    .join(' ')
    .toLowerCase()
  return hay.includes(q)
}

function filterTeamMethod(query: string) {
  searchQuery.value = query
  allowEnterSelect.value = !!query.trim()
  filteredTeams.value = teams.value.filter((t) => matchesTeamQuery(t, query))
}

function clearAssignDefaultHover() {
  if (assignForm.value.teamId) return
  const popper = document.querySelector('.care-team-select-popper')
  popper?.querySelectorAll('.el-select-dropdown__item.is-hovering').forEach((el) => {
    el.classList.remove('is-hovering')
  })
}

function onAssignSelectVisible(open: boolean) {
  if (!open) return
  searchQuery.value = ''
  allowEnterSelect.value = false
  filteredTeams.value = teams.value.slice()
  nextTick(() => {
    clearAssignDefaultHover()
    requestAnimationFrame(() => clearAssignDefaultHover())
  })
}

function onAssignSelectKeydown(e: KeyboardEvent) {
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    allowEnterSelect.value = true
    return
  }
  if (e.key === 'Enter' && !assignForm.value.teamId && !allowEnterSelect.value) {
    e.preventDefault()
    e.stopPropagation()
  }
}

async function enterAssignStep(peopleId: string, displayName: string) {
  createdPeopleId.value = peopleId
  createdDisplayName.value = displayName
  assignForm.value = { teamId: null }
  step.value = 'assign'
  // 立刻通知父级：第二步打勾 + AI 同步播报（不必等分配结束）
  emit('archived', { peopleId, displayName })
  await loadTeamsForAssign()
  // 仅 1 个组时默认选中，省掉点开下拉再选
  if (teams.value.length === 1 && teams.value[0]?.id) {
    assignForm.value.teamId = teams.value[0].id
  }
  nextTick(() => assignFormRef.value?.clearValidate())
}

async function submitAssign() {
  if (assigning.value || !createdPeopleId.value) return
  try {
    await assignFormRef.value?.validate()
  } catch {
    return
  }
  if (!assignForm.value.teamId) return
  assigning.value = true
  try {
    await api(`/api/b/v1/patients/${createdPeopleId.value}/care-team`, {
      method: 'PUT',
      body: JSON.stringify({ careTeamId: assignForm.value.teamId }),
    })
    ElMessage.success('已分配健管组')
    emitCreatedAndClose(true, assignForm.value.teamId)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '分配失败')
  } finally {
    assigning.value = false
  }
}

function skipAssign() {
  if (assigning.value) return
  ElMessage.info('已跳过分组。该患者将进入「未分组患者」池，您可随时在左侧列表处理。')
  emitCreatedAndClose(false)
}

/** 供驾驶舱 AI 芯片调用 */
function submitAssignFromParent() {
  void submitAssign()
}

function skipAssignFromParent() {
  skipAssign()
}

defineExpose({
  submitAssignFromParent,
  skipAssignFromParent,
  get phase() {
    return step.value
  },
})

async function createArchive(
  attachPeopleId: string | null,
  opts?: { keepSubmitting?: boolean },
) {
  if (!opts?.keepSubmitting) {
    if (submitting.value) return
    submitting.value = true
  }
  const f = form.value
  const idValue = f.identityValue.trim()
  try {
    const res = await api<{ data?: { peopleId?: string; displayName?: string } }>(
      '/api/b/v1/patients/archives',
      {
        method: 'POST',
        body: JSON.stringify({
          name: f.name.trim(),
          attachPeopleId: attachPeopleId || undefined,
          gender: f.gender,
          birthday: f.birthday,
          mobile: f.mobile.trim(),
          mobileOwner: 'SELF',
          noMobile: false,
          identityType: idValue ? f.identityType : undefined,
          identityValue: idValue ? idValue.toUpperCase() : undefined,
        }),
      },
    )
    const peopleId = res.data?.peopleId || ''
    const displayName = res.data?.displayName || f.name.trim()
    ElMessage.success(attachPeopleId ? '已关联已有档案' : '建档成功')
    duplicateVisible.value = false
    if (!peopleId) {
      allowCloseOnce.value = true
      visible.value = false
      return
    }
    await saveOptionalHeight(peopleId, f.heightCm)
    if (birthdayEstimated.value) markBirthdayEstimated(peopleId)
    createdPeopleId.value = peopleId
    createdDisplayName.value = displayName
    const chosenTeamId =
      archiveTeamId.value && archiveTeamId.value !== POOL_TEAM_VALUE
        ? archiveTeamId.value.trim()
        : ''
    if (chosenTeamId) {
      const ok = await joinCareTeam(peopleId, chosenTeamId)
      if (ok) {
        const teamName =
          archiveTeams.value.find((t) => t.id === chosenTeamId)?.name?.trim() ||
          (chosenTeamId === (props.defaultCareTeamId || '').trim()
            ? (props.defaultCareTeamName || '').trim()
            : '')
        ElMessage.success(teamName ? `已加入「${teamName}」` : '已分配健管组')
        emitCreatedAndClose(true, chosenTeamId)
        return
      }
      ElMessage.warning('建档成功，但自动入组失败，请手动分配')
      await enterAssignStep(peopleId, displayName)
      return
    }
    emitCreatedAndClose(false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '建档失败')
  } finally {
    if (!opts?.keepSubmitting) submitting.value = false
  }
}

function duplicateLabel(d: DuplicateCandidate) {
  const parts = [
    d.gender === 'MALE' ? '男' : d.gender === 'FEMALE' ? '女' : '',
    d.birthday ? String(d.birthday).slice(0, 10) : '',
  ]
  if (d.mobileMasked) parts.push(d.mobileMasked)
  if (d.hasIdentity) parts.push('已登记证件')
  return parts.filter(Boolean).join(' · ')
}

/** 建档可选身高：写入体征，不阻断建档主流程 */
async function saveOptionalHeight(peopleId: string, raw: string) {
  const text = String(raw || '').trim()
  if (!text) return
  const value = Number(text)
  if (!Number.isFinite(value) || value < 100 || value > 230) {
    ElMessage.warning('身高未写入：请填写 100–230 cm 的有效数值')
    return
  }
  try {
    const now = new Date()
    const pad = (n: number) => String(n).padStart(2, '0')
    const recordedAt = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}T${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`
    await api(`/api/b/v1/patients/${peopleId}/metrics`, {
      method: 'POST',
      body: JSON.stringify({
        metricType: 'HEIGHT',
        value,
        unit: 'cm',
        recordedAt,
        note: '建档时录入',
      }),
    })
  } catch (e) {
    ElMessage.warning(e instanceof Error ? e.message : '身高写入失败，可稍后在指标页补录')
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    width="520px"
    align-center
    destroy-on-close
    :append-to="dialogAppendTo"
    :append-to-body="false"
    :lock-scroll="!scopedToWorkbench"
    class="create-archive-dialog healix-form-dialog"
    :modal-class="dialogModalClass"
    :close-on-click-modal="true"
    :before-close="beforeClose"
    :show-close="false"
  >
    <template #header="{ titleId }">
      <div class="dialog-head">
        <img class="dialog-mark" src="/images/care-teams/kpi-icon-patients.png" alt="" />
        <div class="dialog-head-copy">
          <h2 :id="titleId" class="dialog-title">{{ dialogTitle }}</h2>
          <p v-if="step === 'form'" class="dialog-sub">填写基础信息以建立患者健康档案</p>
        </div>
        <button type="button" class="dialog-close" aria-label="关闭此对话框" @click="requestClose">
          <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true">
            <path d="M4 4l8 8M12 4l-8 8" />
          </svg>
        </button>
      </div>
    </template>
    <div class="dialog-body">
      <template v-if="step === 'form'">
        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          require-asterisk-position="left"
          class="form"
          @submit.prevent
        >
          <el-form-item label="姓名" prop="name" required>
            <el-input
              ref="nameInputRef"
              v-model="form.name"
              maxlength="64"
              placeholder="请输入姓名"
            />
          </el-form-item>
          <div
            class="pair-row"
            :class="{
              'has-note':
                (birthdayInputMode === 'age' && (!!ageError || !!estimatedBirthdayPreview)) ||
                (birthdayInputMode === 'date' && birthdayEstimated && !!form.birthday),
            }"
          >
            <el-form-item label="性别" prop="gender" required class="field-gender">
              <div class="gender-seg" role="radiogroup" aria-label="性别">
                <button
                  type="button"
                  class="gender-seg-btn"
                  :class="{ on: form.gender === 'MALE' }"
                  :disabled="!!archiveParsed || submitting"
                  :aria-pressed="form.gender === 'MALE'"
                  @click="setGender('MALE')"
                >
                  男
                </button>
                <button
                  type="button"
                  class="gender-seg-btn"
                  :class="{ on: form.gender === 'FEMALE' }"
                  :disabled="!!archiveParsed || submitting"
                  :aria-pressed="form.gender === 'FEMALE'"
                  @click="setGender('FEMALE')"
                >
                  女
                </button>
              </div>
            </el-form-item>
            <el-form-item prop="birthday" required class="field-birthday">
              <template #label>
                <div class="birthday-label-row">
                  <span class="birthday-label-text">出生日期</span>
                  <button
                    type="button"
                    class="birthday-mode-mini"
                    :disabled="(birthdayInputMode === 'date' && !!archiveParsed) || submitting"
                    @click.prevent="switchBirthdayMode"
                  >
                    {{ birthdayInputMode === 'date' ? '切换填年龄' : '切换填日期' }}
                  </button>
                </div>
              </template>
              <div class="birthday-control">
                <el-date-picker
                  v-if="birthdayInputMode === 'date'"
                  ref="birthdayPickerRef"
                  v-model="form.birthday"
                  type="date"
                  value-format="YYYY-MM-DD"
                  placeholder="如 19900101"
                  :editable="true"
                  :disabled="!!archiveParsed"
                  :disabled-date="disabledBirthdayDate"
                  teleported
                  placement="top-start"
                  :fallback-placements="['top', 'top-end']"
                  popper-class="create-archive-date-popper"
                  :popper-options="{
                    modifiers: [
                      {
                        name: 'flip',
                        options: {
                          padding: 8,
                          fallbackPlacements: ['top', 'top-end'],
                        },
                      },
                      {
                        name: 'preventOverflow',
                        options: {
                          padding: 8,
                          boundary: 'clippingParents',
                          altAxis: true,
                        },
                      },
                    ],
                  }"
                  style="width: 100%"
                  @change="onBirthdayPicked"
                  @blur="onBirthdayBlur"
                  @vue:mounted="bindBirthdayNativeInput"
                />
                <el-input
                  v-else
                  :model-value="ageInput"
                  inputmode="numeric"
                  maxlength="3"
                  placeholder="请输入年龄"
                  :disabled="submitting"
                  class="age-input-row"
                  :class="{ 'age-input-error': !!ageError }"
                  @update:model-value="onAgeInput"
                  @blur="onAgeBlur"
                >
                  <template #suffix>
                    <span class="age-suffix">岁</span>
                  </template>
                </el-input>
              </div>
              <p v-if="birthdayInputMode === 'age' && ageError" class="age-error">{{ ageError }}</p>
              <p
                v-else-if="birthdayInputMode === 'age' && estimatedBirthdayPreview"
                class="age-preview"
              >
                估算生日约为：{{ estimatedBirthdayPreview }}
                <el-tag size="small" effect="plain" class="birthday-est-tag">估算</el-tag>
              </p>
              <p
                v-else-if="birthdayInputMode === 'date' && birthdayEstimated && form.birthday"
                class="age-preview"
              >
                <el-tag size="small" effect="plain" class="birthday-est-tag">估算</el-tag>
                <span class="birthday-est-hint">由年龄推算，建议后续核对</span>
              </p>
            </el-form-item>
          </div>
          <el-form-item label="联系电话（患者本人）" prop="mobile" required class="field-mobile">
            <el-input v-model="form.mobile" maxlength="11" placeholder="请输入手机号" />
          </el-form-item>
          <div class="pair-row">
            <el-form-item label="身高（选填）" prop="heightCm" class="field-height">
              <el-input
                v-model="form.heightCm"
                inputmode="decimal"
                maxlength="5"
                placeholder="如 170"
                :disabled="submitting"
              >
                <template #suffix>
                  <span class="unit-suffix">cm</span>
                </template>
              </el-input>
            </el-form-item>
            <el-form-item label="所属健管组" class="field-care-team">
              <el-select
                v-model="archiveTeamId"
                teleported
                fit-input-width
                :show-arrow="false"
                :offset="6"
                popper-class="create-archive-team-popper"
                style="width: 100%"
                :disabled="submitting"
                :loading="loadingArchiveTeams && !archiveTeams.length"
                placeholder="请选择健管组"
                @change="onArchiveTeamUserChange"
              >
                <el-option
                  v-for="t in archiveTeamOptions"
                  :key="t.id"
                  :label="t.name"
                  :value="t.id"
                >
                  <span class="team-opt">
                    <span class="team-opt-name">{{ t.name }}</span>
                    <span v-if="t.id === POOL_TEAM_VALUE" class="team-opt-hint">放入公共池</span>
                    <svg
                      v-if="t.id === archiveTeamId"
                      class="team-opt-check"
                      viewBox="0 0 16 16"
                      fill="none"
                      aria-hidden="true"
                    >
                      <path d="M3.5 8.2l3 3 6-6.4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                  </span>
                </el-option>
              </el-select>
            </el-form-item>
          </div>
        </el-form>
      </template>

      <template v-else>
        <div class="assign-banner" role="status">
          <p class="hint assign-ok">
            <strong>建档成功！</strong>
            为了让【{{ createdDisplayName || '患者' }}】进入后续的首诊流程，请为其分配健管组。
          </p>
          <p class="hint assign-sub">也可以选择「暂不分配，稍后处理」。</p>
        </div>
        <el-form
          ref="assignFormRef"
          :model="assignForm"
          :rules="assignRules"
          label-position="top"
          class="form"
          require-asterisk-position="right"
          v-loading="loadingTeams"
          @submit.prevent
        >
          <el-form-item label="健管组" prop="teamId">
            <el-select
              v-model="assignForm.teamId"
              filterable
              clearable
              teleported
              fit-input-width
              :default-first-option="false"
              :disabled="!teams.length"
              :placeholder="
                teams.length === 1
                  ? teams[0]?.name || '搜索组名或主责姓名'
                  : '搜索组名或主责姓名'
              "
              style="width: 100%"
              popper-class="care-team-select-popper"
              :filter-method="filterTeamMethod"
              :popper-options="{
                modifiers: [{ name: 'offset', options: { offset: [0, 6] } }],
              }"
              @visible-change="onAssignSelectVisible"
              @keydown="onAssignSelectKeydown"
            >
              <el-option
                v-for="t in filteredTeams"
                :key="t.id"
                :label="t.name"
                :value="t.id"
              >
                <div class="opt" @mouseenter="allowEnterSelect = true">
                  <span class="opt-name">{{ t.name }}</span>
                  <span class="opt-meta">
                    主责 {{ (t.primaryCareManagerName || '').trim() || '未指定' }}
                    <template v-if="(t.primaryDoctorName || '').trim()">
                      · 医生 {{ t.primaryDoctorName }}
                    </template>
                    · {{ t.memberCount ?? 0 }} 位患者
                  </span>
                </div>
              </el-option>
            </el-select>
          </el-form-item>
        </el-form>
        <div v-if="!loadingTeams && !teams.length" class="assign-empty">
          暂无健管组。可先暂不分配，之后在左侧「未分组患者」里补分；或先去创建健管组。
        </div>
      </template>
    </div>

    <template #footer>
      <div class="footer" v-if="step === 'form'">
        <el-button :disabled="submitting" @click="requestClose">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">
          {{ submitting ? '建档中...' : '确认建档' }}
        </el-button>
      </div>
      <div class="footer" v-else>
        <el-button :disabled="assigning" @click="skipAssign">暂不分配，稍后处理</el-button>
        <el-button
          type="primary"
          :loading="assigning"
          :disabled="!teams.length"
          @click="submitAssign"
        >
          {{ assigning ? '分配中...' : '确认分配' }}
        </el-button>
      </div>
    </template>
  </el-dialog>

  <el-dialog v-model="duplicateVisible" title="可能是同一人" width="520px" append-to-body>
    <p class="dup-tip">
      这个手机号已有档案，但姓名不一致。同号同名会自动关联；同号异名请确认是否同一人后再关联，或换姓名新建。
    </p>
    <div v-for="d in duplicates" :key="d.peopleId" class="dup-item">
      <div class="dup-main">
        <strong>{{ d.displayName }}</strong>
        <span class="dup-meta">{{ duplicateLabel(d) }}</span>
      </div>
      <el-button
        v-if="!d.inCurrentOrg"
        size="small"
        type="primary"
        :loading="submitting"
        @click="createArchive(d.peopleId)"
      >
        关联此人
      </el-button>
      <span v-else class="dup-in-org">已在本机构</span>
    </div>
    <template #footer>
      <el-button @click="duplicateVisible = false">返回修改</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.hint {
  margin: 0 0 18px;
  font-size: 13px;
  line-height: 1.5;
  font-weight: 400;
  color: var(--ink-400, var(--gray-400));
}
.dialog-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.dialog-mark {
  flex: none;
  width: 40px;
  height: 40px;
  border-radius: 12px;
  object-fit: cover;
}
.dialog-head-copy {
  flex: 1;
  min-width: 0;
}
.dialog-title {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  line-height: 1.35;
  color: #0f172a;
}
.dialog-sub {
  margin: 3px 0 0;
  font-size: 13px;
  line-height: 1.45;
  color: #64748b;
}
.dialog-close {
  flex: none;
  align-self: flex-start;
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  margin: -4px -8px 0 0;
  padding: 0;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: #64748b;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}
.dialog-close svg {
  width: 16px;
  height: 16px;
}
.dialog-close:hover {
  background: #e3edfb;
  color: #1e293b;
}
.dialog-close:focus-visible,
.gender-seg-btn:focus-visible,
.birthday-mode-mini:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}
.team-opt {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 100%;
}
.team-opt-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.team-opt-hint {
  flex: none;
  font-size: 12px;
  font-weight: 400;
  color: #64748b;
}
.team-opt-check {
  flex: none;
  width: 14px;
  height: 14px;
  color: #2563eb;
}
.unit-suffix {
  font-size: 12px;
  color: #64748b;
  user-select: none;
  pointer-events: none;
}
.assign-banner {
  margin: 0 0 18px;
}
.hint.assign-ok {
  margin: 0;
  color: var(--ink-700);
  font-weight: 500;
}
.hint.assign-ok strong {
  font-weight: 700;
  color: var(--ink-900, var(--ink-950));
}
.hint.assign-sub {
  margin: 6px 0 0;
  font-size: 12px;
  font-weight: 400;
  color: var(--ink-500, var(--gray-500));
}
.assign-empty {
  margin-top: 4px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--ink-500, var(--gray-500));
}
.opt {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 2px 0;
  line-height: 1.35;
}
.opt-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-800, var(--gray-800));
}
.opt-meta {
  font-size: 12px;
  color: var(--ink-400, var(--gray-400));
}
.dialog-body {
  min-height: 0;
}
.pair-row {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}
.pair-row .el-form-item {
  margin-bottom: 0;
  flex: 1 1 0;
  width: 0;
  min-width: 0;
  position: relative;
}
.birthday-label-row {
  display: flex;
  align-items: center;
  width: 100%;
  gap: 8px;
  min-width: 0;
}
.birthday-label-text {
  flex: 1;
  min-width: 0;
}
.birthday-mode-mini {
  flex-shrink: 0;
  appearance: none;
  border: none;
  background: transparent;
  padding: 0;
  margin: 0;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.2;
  color: var(--el-color-primary, var(--brand-500));
  cursor: pointer;
  white-space: nowrap;
}
.birthday-mode-mini:hover:not(:disabled) {
  text-decoration: underline;
}
.birthday-mode-mini:disabled {
  color: var(--auto-c0c4cc);
  cursor: not-allowed;
  text-decoration: none;
}
.birthday-control {
  width: 100%;
  height: 42px;
}
.birthday-control :deep(.el-date-editor),
.birthday-control :deep(.el-input) {
  width: 100%;
  height: 42px;
}
.gender-seg {
  display: flex;
  align-items: stretch;
  gap: 8px;
  width: 100%;
  height: 42px;
}
.gender-seg-btn {
  flex: 1 1 0;
  box-sizing: border-box;
  height: 42px;
  margin: 0;
  padding: 0 12px;
  border: 1px solid #dbe4f0;
  border-radius: 12px;
  background: #f8fafc;
  color: #475569;
  font-family: inherit;
  font-size: 14px;
  font-weight: 500;
  line-height: 1;
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease, color 0.15s ease;
}
.gender-seg-btn.on {
  background: #eff6ff;
  border: 1.5px solid #3b82f6;
  color: #2563eb;
  font-weight: 600;
}
/* 1 倍屏会把 1.5px 边框取整为 1px，用内阴影补足 */
@media (max-resolution: 1.5dppx) {
  .gender-seg-btn.on {
    box-shadow: inset 0 0 0 0.5px #3b82f6;
  }
}
.gender-seg-btn:hover:not(:disabled):not(.on) {
  border-color: #bfdbfe;
  color: #1e293b;
}
.gender-seg-btn:disabled {
  cursor: not-allowed;
  opacity: 0.72;
}
.age-suffix {
  color: #64748b;
  font-size: 13px;
  line-height: 1;
  padding-right: 2px;
  user-select: none;
  pointer-events: none;
}
.create-archive-dialog .field-birthday .el-form-item__content {
  position: relative;
}
.field-birthday .age-error,
.field-birthday .age-preview {
  position: absolute;
  left: 0;
  right: 0;
  top: calc(100% + 2px);
  margin: 0;
  font-size: 12px;
  line-height: 1.35;
  color: #64748b;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  pointer-events: none;
  display: flex;
  align-items: center;
  gap: 6px;
}
.field-birthday .age-error {
  color: var(--el-color-danger);
}
.birthday-est-hint {
  font-size: 12px;
  color: #64748b;
  line-height: 1.4;
}
.birthday-est-tag {
  --el-tag-bg-color: var(--amber-100);
  --el-tag-border-color: var(--amber-200);
  --el-tag-text-color: var(--amber-600);
  height: 20px;
  padding: 0 6px;
  font-size: 11px;
  font-weight: 600;
}
.footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 12px;
  width: 100%;
}
.footer :deep(.el-button) {
  height: 40px;
  margin: 0;
  padding: 0 20px;
  border-radius: 12px !important;
  font-size: 14px;
  font-weight: 600;
}
.footer :deep(.el-button:not(.el-button--primary)) {
  border: 1px solid #dbe4f0;
  background: #fff;
  color: #475569;
}
.footer :deep(.el-button:not(.el-button--primary):hover:not(.is-disabled)) {
  background: #f8fafc;
  border-color: #bfdbfe;
  color: #2563eb;
}
.footer :deep(.el-button--primary) {
  min-width: 112px;
  border: 0;
  background: linear-gradient(135deg, #2563eb, #3b82f6);
  color: #fff;
  box-shadow: 0 6px 14px rgb(37 99 235 / 0.22);
  transition: filter 0.15s ease, box-shadow 0.15s ease;
}
.footer :deep(.el-button--primary:hover:not(.is-disabled)) {
  background: linear-gradient(135deg, #2563eb, #3b82f6);
  filter: brightness(1.06);
  box-shadow: 0 8px 18px rgb(37 99 235 / 0.28);
}
.footer :deep(.el-button--primary.is-disabled),
.footer :deep(.el-button--primary.is-loading) {
  background: linear-gradient(135deg, #2563eb, #3b82f6);
  color: #fff;
  opacity: 0.6;
  box-shadow: none;
}
.dup-tip {
  margin: 0 0 12px;
  font-size: 13px;
  color: var(--ink-600, var(--ink-650));
  line-height: 1.5;
}
.dup-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 0;
  border-bottom: 0 solid var(--line-100);
}
.dup-item:last-child {
  border-bottom: none;
}
.dup-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.dup-meta {
  font-size: 12px;
  color: var(--ink-500, var(--gray-500));
}
.dup-in-org {
  font-size: 12px;
  color: var(--ink-400, var(--gray-400));
  white-space: nowrap;
}
</style>

<style>
/* 遮罩：与创建健管组弹窗同一套通透暗色微毛玻璃 */
.el-overlay.create-archive-dialog-overlay {
  background-color: rgb(15 23 42 / 0.35) !important;
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
  transition: opacity 0.3s ease;
}
/* 遮罩层：视口内水平+垂直居中（默认挂 body） */
.el-overlay.create-archive-dialog-overlay .el-overlay-dialog {
  display: flex !important;
  align-items: center;
  justify-content: center;
  overflow: auto;
}
/* 驾驶舱局部挂载：遮罩仅盖中间工作区，不挡左右栏 */
.el-overlay.create-archive-dialog-overlay--scoped {
  position: absolute !important;
  inset: 0;
  border-radius: inherit;
}
.el-overlay.create-archive-dialog-overlay--scoped .el-overlay-dialog {
  position: absolute;
  inset: 0;
  display: flex !important;
  align-items: center;
  justify-content: center;
  overflow: auto;
}
/* 弹窗本体：内容撑开 + 高度防溢出，底部按钮吸底 */
.create-archive-dialog.el-dialog {
  display: flex;
  flex-direction: column;
  width: min(520px, calc(100% - 32px));
  max-width: 520px;
  max-height: calc(100% - 32px);
  margin: auto !important;
  padding: 0;
  border-radius: 20px !important;
  border: 0;
  overflow: hidden;
  position: relative;
  box-shadow: 0 24px 60px rgb(15 23 42 / 0.16);
}
.create-archive-dialog .el-dialog__header {
  flex-shrink: 0;
  margin-right: 0;
  padding: 22px 28px 18px !important;
  border-bottom: 1px solid #e6effa;
  background: linear-gradient(135deg, #eef6ff 0%, #f8fbff 100%);
}
.create-archive-dialog .el-dialog__body {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  padding: 22px 28px 26px !important;
}
.create-archive-dialog .el-dialog__footer {
  flex: none;
  flex-shrink: 0;
  border-top: 1px solid #edf2f7;
  background: #fafcff;
  padding: 16px 28px !important;
}
.create-archive-dialog .form .el-form-item {
  margin-bottom: 18px;
}
.create-archive-dialog .form .pair-row {
  margin-bottom: 18px;
}
.create-archive-dialog .form > .pair-row:last-child,
.create-archive-dialog .form > .el-form-item:last-child {
  margin-bottom: 0;
}
/* 年龄估算 / 报错为绝对定位，出现时才给下一行让位 */
.create-archive-dialog .form .pair-row.has-note,
.create-archive-dialog .form .pair-row:has(.is-error) {
  padding-bottom: 20px;
}
.create-archive-dialog .form .pair-row > .el-form-item {
  margin-bottom: 0;
}
.create-archive-dialog .form .pair-row > .el-form-item .el-form-item__error {
  position: absolute;
  left: 0;
  top: calc(100% + 2px);
  padding-top: 0;
  margin: 0;
  line-height: 1.35;
  z-index: 2;
}
.create-archive-dialog .form .field-birthday .el-date-editor {
  min-height: 42px;
  height: 42px;
}
.create-archive-dialog .form .el-form-item__label {
  margin-bottom: 8px !important;
  padding: 0 !important;
  font-size: 13px;
  font-weight: 600 !important;
  color: #334155 !important;
  line-height: 1.4;
  height: auto !important;
  display: inline-flex !important;
  align-items: center;
}
.create-archive-dialog .form .field-birthday > .el-form-item__label {
  width: 100% !important;
  max-width: 100%;
  box-sizing: border-box;
  display: flex !important;
}
.create-archive-dialog .form .field-birthday > .el-form-item__label .birthday-label-row {
  flex: 1;
  min-width: 0;
}
.create-archive-dialog .form .el-form-item.is-required:not(.is-no-asterisk).asterisk-left > .el-form-item__label::before,
.create-archive-dialog .form .el-form-item.is-required:not(.is-no-asterisk) > .el-form-item__label::before {
  margin-right: 4px;
}
/* 红字占位，避免压住下一字段标签（姓名报错 vs 性别） */
.create-archive-dialog .form .el-form-item__error {
  position: static;
  display: block;
  padding-top: 6px;
  margin-bottom: 2px;
  font-size: 12px;
  line-height: 1.4;
}
.create-archive-dialog .form > .el-form-item.is-error {
  margin-bottom: 18px;
}
.create-archive-dialog .form .pair-row > .el-form-item.is-error {
  margin-bottom: 0;
}
.create-archive-dialog .form .pair-row > .el-form-item.is-error .el-form-item__content {
  margin-bottom: 0;
}
.create-archive-dialog .form .el-input__inner,
.create-archive-dialog .form .el-select__selected-item,
.create-archive-dialog .form .el-select__placeholder,
.create-archive-dialog .form .el-date-editor .el-input__inner {
  font-size: 14px;
  font-weight: 400;
  color: var(--ink-800, var(--gray-800));
}
.create-archive-dialog .form .el-input__wrapper,
.create-archive-dialog .form .el-select__wrapper {
  box-sizing: border-box;
  min-height: 42px;
  height: 42px;
  padding: 0 14px;
  border: 1px solid #dbe4f0;
  border-radius: 12px !important;
  background-color: #f8fafc !important;
  box-shadow: none !important;
  transition: border-color 0.15s ease, background-color 0.15s ease, box-shadow 0.15s ease;
}
.create-archive-dialog .form .el-input__wrapper:hover,
.create-archive-dialog .form .el-select__wrapper.is-hovering:not(.is-disabled):not(.is-focused) {
  border-color: #bfdbfe;
}
.create-archive-dialog .form .el-input__wrapper.is-focus,
.create-archive-dialog .form .el-select__wrapper.is-focused {
  border-color: #3b82f6;
  background-color: #fff !important;
  box-shadow: 0 0 0 3px rgb(59 130 246 / 0.14) !important;
}
.create-archive-dialog .form .el-form-item.is-error .el-input__wrapper,
.create-archive-dialog .form .el-form-item.is-error .el-select__wrapper,
.create-archive-dialog .form .age-input-error .el-input__wrapper {
  border-color: var(--el-color-danger);
}
.create-archive-dialog .form .el-form-item.is-error .el-input__wrapper.is-focus,
.create-archive-dialog .form .el-form-item.is-error .el-select__wrapper.is-focused,
.create-archive-dialog .form .age-input-error .el-input__wrapper.is-focus {
  box-shadow: 0 0 0 3px rgb(239 68 68 / 0.12) !important;
}
.create-archive-dialog .form .field-gender.is-error .gender-seg-btn:not(.on) {
  border-color: var(--el-color-danger);
}
.create-archive-dialog .form .el-input.is-disabled .el-input__wrapper,
.create-archive-dialog .form .el-select__wrapper.is-disabled {
  border-color: #e2e8f0;
  background-color: #f1f5f9 !important;
}
.create-archive-dialog .form .el-input__inner::placeholder,
.create-archive-dialog .form .el-select__placeholder.is-transparent {
  color: #64748b;
}
.create-archive-dialog .form .el-select__caret {
  color: #7c8ba1;
}
/* 出生日期：仅日期模式下日历图标靠右；年龄模式使用正常 suffix */
.create-archive-dialog .field-birthday .el-date-editor.el-input {
  width: 100%;
}
.create-archive-dialog .field-birthday .el-date-editor .el-input__wrapper {
  position: relative;
  padding-left: 14px;
  padding-right: 38px;
}
/* 有值时才为清空按钮让位 */
.create-archive-dialog .field-birthday .el-date-editor .el-input__wrapper:has(.el-input__inner:not(:placeholder-shown)) {
  padding-right: 58px;
}
.create-archive-dialog .field-birthday .el-date-editor .el-input__prefix {
  position: absolute;
  right: 12px;
  color: #7c8ba1;
  left: auto;
  top: 50%;
  transform: translateY(-50%);
  order: unset;
}
.create-archive-dialog .field-birthday .el-date-editor .el-input__prefix-inner {
  display: inline-flex;
  align-items: center;
}
.create-archive-dialog .field-birthday .el-date-editor .el-input__prefix-inner > :last-child {
  margin-right: 0;
}
.create-archive-dialog .field-birthday .el-date-editor .el-input__suffix {
  position: absolute;
  right: 36px;
  top: 50%;
  transform: translateY(-50%);
  margin-right: 0;
}
.create-archive-dialog .field-birthday .el-date-editor .el-input__suffix .el-input__clear,
.create-archive-dialog .field-birthday .el-date-editor .el-input__suffix .clear-icon {
  margin-right: 0;
}
.create-archive-dialog .field-birthday .el-date-editor .el-input__inner {
  padding-left: 0 !important;
  text-align: left;
  cursor: text;
}
.create-archive-dialog .field-birthday .age-input-row {
  width: 100%;
}
.create-archive-dialog .field-birthday .age-input-row .el-input__inner {
  cursor: text;
}
/* 日历面板：挂到 body，优先向上弹出，层级高于弹窗 */
.create-archive-date-popper,
.create-archive-date-popper.el-popper,
.el-picker__popper.create-archive-date-popper,
.create-archive-team-popper.el-popper,
.create-archive-team-popper {
  z-index: 5200 !important;
}
/* 所属健管组下拉菜单 */
.create-archive-team-popper.el-popper {
  border: 1px solid #e2e8f0 !important;
  border-radius: 14px !important;
  background: #fff !important;
  box-shadow: 0 12px 32px rgb(15 23 42 / 0.1) !important;
  overflow: hidden;
}
.create-archive-team-popper .el-select-dropdown__list {
  padding: 6px;
}
.create-archive-team-popper .el-select-dropdown__item {
  height: 36px;
  padding: 0 10px;
  border-radius: 8px;
  color: #1e293b;
  font-size: 13.5px;
  line-height: 36px;
}
.create-archive-team-popper .el-select-dropdown__item.is-hovering,
.create-archive-team-popper .el-select-dropdown__item:hover {
  background: #f5f8fc;
}
.create-archive-team-popper .el-select-dropdown__item.is-selected {
  background: #eff6ff;
  color: #2563eb;
  font-weight: 600;
}
</style>
