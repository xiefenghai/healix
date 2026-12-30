<script setup lang="ts">
/**
 * 机构成员管理：概览统计 + 角色筛选 + 成员列表。
 * 新开医护复用原创建接口；租户管理员可编辑账号资料。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, getCurrentOrgId, getStaffId, hasRole } from '../../shared/http'
import { debounce } from '../../shared/debounce'
import {
  ENABLE_STATUS_OPTIONS,
  EnableStatus,
  formatEnableStatus,
  formatRole,
  ORG_CLINICAL_ROLE_OPTIONS,
  StaffRole,
} from '../../shared/enums'
import { getStaffAvatarSrc, getStaffDefaultAvatar } from '../../shared/staff-avatar'

interface OrgStaffItem {
  staffId: string
  accountId: string
  username: string
  displayName: string
  mobile?: string | null
  title?: string | null
  gender?: string | null
  avatarUrl?: string | null
  status: string
  roles: string[]
  createdAt: string
}

type RoleTab = 'all' | 'manager' | 'doctor' | 'admin'

const ROLE_TABS: { key: RoleTab; label: string; role?: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'manager', label: '健管师', role: StaffRole.CARE_MANAGER },
  { key: 'doctor', label: '医生', role: StaffRole.DOCTOR },
  { key: 'admin', label: '管理员', role: StaffRole.TENANT_ADMIN },
]

const router = useRouter()
const loading = ref(false)
const allStaff = ref<OrgStaffItem[]>([])
const keywordInput = ref('')
const keyword = ref('')
const roleTab = ref<RoleTab>('all')
const page = ref(1)
const pageSize = ref(8)

const createVisible = ref(false)
const creating = ref(false)
const createForm = ref({
  username: '',
  password: '',
  displayName: '',
  mobile: '',
  title: '',
  gender: '' as string,
  roleCode: StaffRole.CARE_MANAGER as string,
})

const canEditStaff = computed(() => hasRole(StaffRole.TENANT_ADMIN))
const editVisible = ref(false)
const editSaving = ref(false)
const editTarget = ref<OrgStaffItem | null>(null)
const editForm = ref({
  displayName: '',
  mobile: '',
  title: '',
  gender: '' as string,
  status: EnableStatus.ACTIVE as string,
  password: '',
})

const managerCount = computed(
  () => allStaff.value.filter((row) => row.roles?.includes(StaffRole.CARE_MANAGER)).length,
)
const doctorCount = computed(
  () => allStaff.value.filter((row) => row.roles?.includes(StaffRole.DOCTOR)).length,
)
const adminCount = computed(
  () => allStaff.value.filter((row) => row.roles?.includes(StaffRole.TENANT_ADMIN)).length,
)

const tabCounts = computed<Record<RoleTab, number>>(() => ({
  all: allStaff.value.length,
  manager: managerCount.value,
  doctor: doctorCount.value,
  admin: adminCount.value,
}))

const filteredStaff = computed(() => {
  const tab = ROLE_TABS.find((item) => item.key === roleTab.value)
  const q = keyword.value.trim().toLowerCase()
  return allStaff.value.filter((row) => {
    if (tab?.role && !row.roles?.includes(tab.role)) return false
    if (!q) return true
    const name = (row.displayName || '').toLowerCase()
    const username = (row.username || '').toLowerCase()
    const mobile = (row.mobile || '').toLowerCase()
    return name.includes(q) || username.includes(q) || mobile.includes(q)
  })
})

const pageCount = computed(() => Math.max(1, Math.ceil(filteredStaff.value.length / pageSize.value)))
const pagedStaff = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return filteredStaff.value.slice(start, start + pageSize.value)
})
const teamHasNoStaff = computed(() => !loading.value && allStaff.value.length === 0)
const filterEmpty = computed(
  () => !loading.value && allStaff.value.length > 0 && filteredStaff.value.length === 0,
)

const applyKeyword = debounce(() => {
  keyword.value = keywordInput.value
  page.value = 1
}, 280)

watch(keywordInput, () => applyKeyword())
watch(roleTab, () => {
  page.value = 1
})
watch(pageCount, (count) => {
  if (page.value > count) page.value = count
})

function formatTime(iso: string) {
  if (!iso) return '-'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso.replace('T', ' ').slice(0, 16)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function contactLine(row: OrgStaffItem) {
  const parts = [row.mobile, row.title].map((item) => (item || '').trim()).filter(Boolean)
  return parts.length ? parts.join(' · ') : '-'
}

function roleTone(role: string) {
  if (role === StaffRole.TENANT_ADMIN) return 'amber'
  if (role === StaffRole.DOCTOR) return 'sky'
  return 'indigo'
}

function isProtected(row: OrgStaffItem) {
  const selfId = getStaffId()
  if (selfId && row.staffId === selfId) return true
  return !!row.roles?.includes(StaffRole.TENANT_ADMIN)
}

function syncPageSize() {
  const next = window.innerHeight <= 860 ? 6 : window.innerWidth > 1600 ? 10 : 8
  if (next === pageSize.value) return
  pageSize.value = next
  page.value = 1
}

async function ensureOrg() {
  if (!getCurrentOrgId()) {
    await router.replace('/workspace/orgs')
    return false
  }
  return true
}

async function load() {
  if (!(await ensureOrg())) return
  loading.value = true
  try {
    const res = await api<{ data: OrgStaffItem[] }>('/api/b/v1/org-staff')
    allStaff.value = res.data ?? []
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  createForm.value = {
    username: '',
    password: '',
    displayName: '',
    mobile: '',
    title: '',
    gender: '',
    roleCode: StaffRole.CARE_MANAGER,
  }
  createVisible.value = true
}

async function submitCreate() {
  if (!createForm.value.username.trim() || !createForm.value.password.trim()) {
    ElMessage.warning('请填写用户名和密码')
    return
  }
  if (!createForm.value.displayName.trim()) {
    ElMessage.warning('请填写姓名')
    return
  }
  if (createForm.value.password.length < 8) {
    ElMessage.warning('密码至少 8 位')
    return
  }
  if (!createForm.value.roleCode) {
    ElMessage.warning('请选择角色')
    return
  }
  creating.value = true
  try {
    await api('/api/b/v1/org-staff', {
      method: 'POST',
      body: JSON.stringify({
        username: createForm.value.username.trim(),
        password: createForm.value.password,
        displayName: createForm.value.displayName.trim(),
        mobile: createForm.value.mobile || undefined,
        title: createForm.value.title || undefined,
        gender: createForm.value.gender || undefined,
        roleCode: createForm.value.roleCode,
      }),
    })
    ElMessage.success('医护账号已创建')
    createVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '创建失败')
  } finally {
    creating.value = false
  }
}

function openEdit(row: OrgStaffItem) {
  editTarget.value = row
  editForm.value = {
    displayName: row.displayName ?? '',
    mobile: row.mobile ?? '',
    title: row.title ?? '',
    gender: row.gender === 'MALE' || row.gender === 'FEMALE' ? row.gender : '',
    status: row.status || EnableStatus.ACTIVE,
    password: '',
  }
  editVisible.value = true
}

async function submitEdit() {
  if (!editTarget.value) return
  if (!editForm.value.displayName.trim()) {
    ElMessage.warning('请填写姓名')
    return
  }
  if (editForm.value.password && editForm.value.password.length < 8) {
    ElMessage.warning('新密码至少 8 位')
    return
  }
  editSaving.value = true
  try {
    await api(`/api/b/v1/staff/${editTarget.value.staffId}`, {
      method: 'PUT',
      body: JSON.stringify({
        displayName: editForm.value.displayName.trim(),
        mobile: editForm.value.mobile || undefined,
        title: editForm.value.title || undefined,
        gender: editForm.value.gender,
        status: editForm.value.status,
        password: editForm.value.password || undefined,
      }),
    })
    ElMessage.success('账号已更新')
    editVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '更新失败')
  } finally {
    editSaving.value = false
  }
}

async function unbind(row: OrgStaffItem) {
  try {
    await ElMessageBox.confirm(
      `确认将「${row.displayName}」从当前机构解绑？账号本身不会停用。`,
      '解绑医护',
      { type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await api(`/api/b/v1/org-staff/${row.staffId}`, { method: 'DELETE' })
    ElMessage.success('已解绑')
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '解绑失败')
  }
}

function clearFilters() {
  keywordInput.value = ''
  keyword.value = ''
  roleTab.value = 'all'
  page.value = 1
}

onMounted(() => {
  syncPageSize()
  window.addEventListener('resize', syncPageSize)
  void load()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncPageSize)
  applyKeyword.cancel()
})
</script>

<template>
  <div class="staff-hub">
    <section class="hero">
      <div class="hero-copy">
        <h1>成员管理</h1>
        <p>管理当前机构下的健管师、医生与管理员账号</p>
      </div>
      <div class="hero-stats">
        <div class="stat-card">
          <img src="/images/care-teams/group-icon-general.png" alt="" />
          <div>
            <span>全部成员</span>
            <b>{{ allStaff.length }} <small>人</small></b>
          </div>
        </div>
        <div class="stat-card">
          <img src="/images/care-teams/staff-avatar-manager-female.png" alt="" />
          <div>
            <span>健管师</span>
            <b>{{ managerCount }} <small>人</small></b>
          </div>
        </div>
        <div class="stat-card">
          <img src="/images/care-teams/staff-avatar-doctor-male.png" alt="" />
          <div>
            <span>医生</span>
            <b>{{ doctorCount }} <small>人</small></b>
          </div>
        </div>
      </div>
      <button type="button" class="create-btn" @click="openCreate">+ 新开医护</button>
    </section>

    <section class="main-card" v-loading="loading">
      <div class="toolbar">
        <div class="tab-list" role="tablist" aria-label="成员角色">
          <button
            v-for="tab in ROLE_TABS"
            :key="tab.key"
            type="button"
            role="tab"
            :aria-selected="roleTab === tab.key"
            :class="{ on: roleTab === tab.key }"
            @click="roleTab = tab.key"
          >
            {{ tab.label }} <em>{{ tabCounts[tab.key] }}</em>
          </button>
        </div>
        <label class="search">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <circle cx="11" cy="11" r="6.5" />
            <path d="M16 16l4 4" />
          </svg>
          <input
            v-model="keywordInput"
            type="search"
            placeholder="搜索姓名、账号或手机号…"
            aria-label="搜索姓名、账号或手机号"
          />
        </label>
      </div>

      <div v-if="teamHasNoStaff" class="empty-state">
        <img src="/images/care-teams/group-icon-general.png" alt="" />
        <h3>当前机构还没有成员</h3>
        <p>新开医护后，健管师和医生账号会出现在这里，并可加入健管组。</p>
        <button type="button" class="create-btn" @click="openCreate">+ 新开医护</button>
      </div>

      <div v-else-if="filterEmpty" class="empty-state filter">
        <h3>没有符合条件的成员</h3>
        <p>试试更换角色筛选，或清空搜索关键词后再看完整列表。</p>
        <button type="button" class="ghost-btn" @click="clearFilters">清除筛选</button>
      </div>
      <div v-if="filterEmpty" class="pager">
        <span>共 0 位成员</span>
      </div>

      <template v-else>
        <div class="table-wrap">
          <table>
            <colgroup>
              <col class="col-who" />
              <col class="col-role" />
              <col class="col-contact" />
              <col class="col-status" />
              <col class="col-time" />
              <col class="col-ops" />
            </colgroup>
            <thead>
              <tr>
                <th>成员信息</th>
                <th>角色</th>
                <th>联系方式 / 职务</th>
                <th>状态</th>
                <th>加入时间</th>
                <th class="ops-col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in pagedStaff" :key="row.staffId">
                <td>
                  <div class="who">
                    <img
                      class="staff-avatar"
                      :src="row.avatarUrl ? getStaffAvatarSrc(row.roles, row.gender, row.avatarUrl) : getStaffDefaultAvatar(row.roles, row.gender)"
                      alt=""
                    />
                    <span>
                      <b>{{ row.displayName }}</b>
                      <small>{{ row.username }}</small>
                    </span>
                  </div>
                </td>
                <td>
                  <span
                    v-for="role in row.roles"
                    :key="role"
                    class="role-pill"
                    :class="roleTone(role)"
                  >
                    {{ formatRole(role) }}
                  </span>
                  <span v-if="!row.roles?.length" class="muted">-</span>
                </td>
                <td>{{ contactLine(row) }}</td>
                <td>
                  <span class="status-pill" :class="{ off: row.status !== 'ACTIVE' }">
                    <i />
                    {{ formatEnableStatus(row.status) }}
                  </span>
                </td>
                <td class="time-cell">{{ formatTime(row.createdAt) }}</td>
                <td class="ops-col">
                  <span v-if="isProtected(row)" class="protect-label">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                      <rect x="5" y="11" width="14" height="9" rx="2" />
                      <path d="M8 11V8a4 4 0 0 1 8 0v3" />
                    </svg>
                    主管理员
                  </span>
                  <div v-else class="ops">
                    <button v-if="canEditStaff" type="button" class="link-btn" @click="openEdit(row)">编辑</button>
                    <button type="button" class="link-btn danger" @click="unbind(row)">解绑</button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="pager">
          <span>共 {{ filteredStaff.length }} 位成员</span>
          <div v-if="pageCount > 1" class="pages">
            <button type="button" :disabled="page <= 1" @click="page -= 1">‹</button>
            <button
              v-for="n in pageCount"
              :key="n"
              type="button"
              :class="{ on: n === page }"
              @click="page = n"
            >
              {{ n }}
            </button>
            <button type="button" :disabled="page >= pageCount" @click="page += 1">›</button>
          </div>
        </div>
      </template>
    </section>

    <el-dialog
      v-model="createVisible"
      width="520px"
      align-center
      class="staff-form-dialog"
      modal-class="staff-form-dialog-overlay"
      :show-close="true"
    >
      <template #header>
        <div class="dialog-head">
          <h2>新开医护账号</h2>
          <p>为当前机构创建健管师或医生登录账号</p>
        </div>
      </template>
      <el-form label-position="top" class="staff-form">
        <el-form-item label="用户名" required>
          <el-input v-model="createForm.username" />
        </el-form-item>
        <el-form-item label="密码" required>
          <el-input v-model="createForm.password" type="password" show-password placeholder="至少 8 位" />
        </el-form-item>
        <el-form-item label="姓名" required>
          <el-input v-model="createForm.displayName" />
        </el-form-item>
        <el-form-item label="手机">
          <el-input v-model="createForm.mobile" />
        </el-form-item>
        <el-form-item label="职务">
          <el-input v-model="createForm.title" />
        </el-form-item>
        <el-form-item label="性别">
          <div class="gender-pills" role="radiogroup" aria-label="性别">
            <button
              type="button"
              role="radio"
              :aria-checked="createForm.gender === 'MALE'"
              :class="{ on: createForm.gender === 'MALE' }"
              @click="createForm.gender = createForm.gender === 'MALE' ? '' : 'MALE'"
            >
              男
            </button>
            <button
              type="button"
              role="radio"
              :aria-checked="createForm.gender === 'FEMALE'"
              :class="{ on: createForm.gender === 'FEMALE' }"
              @click="createForm.gender = createForm.gender === 'FEMALE' ? '' : 'FEMALE'"
            >
              女
            </button>
          </div>
        </el-form-item>
        <el-form-item label="角色" required>
          <el-select v-model="createForm.roleCode" style="width: 100%">
            <el-option
              v-for="opt in ORG_CLINICAL_ROLE_OPTIONS"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="editVisible"
      width="520px"
      align-center
      class="staff-form-dialog"
      modal-class="staff-form-dialog-overlay"
    >
      <template #header>
        <div class="dialog-head">
          <h2>编辑成员</h2>
          <p v-if="editTarget">账号 {{ editTarget.username }}，用户名不可修改</p>
        </div>
      </template>
      <el-form label-position="top" class="staff-form">
        <el-form-item label="姓名" required>
          <el-input v-model="editForm.displayName" />
        </el-form-item>
        <el-form-item label="手机">
          <el-input v-model="editForm.mobile" />
        </el-form-item>
        <el-form-item label="职务">
          <el-input v-model="editForm.title" />
        </el-form-item>
        <el-form-item label="性别">
          <div class="gender-pills" role="radiogroup" aria-label="性别">
            <button
              type="button"
              role="radio"
              :aria-checked="editForm.gender === 'MALE'"
              :class="{ on: editForm.gender === 'MALE' }"
              @click="editForm.gender = editForm.gender === 'MALE' ? '' : 'MALE'"
            >
              男
            </button>
            <button
              type="button"
              role="radio"
              :aria-checked="editForm.gender === 'FEMALE'"
              :class="{ on: editForm.gender === 'FEMALE' }"
              @click="editForm.gender = editForm.gender === 'FEMALE' ? '' : 'FEMALE'"
            >
              女
            </button>
          </div>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="editForm.status" style="width: 100%">
            <el-option
              v-for="opt in ENABLE_STATUS_OPTIONS"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="重置密码">
          <el-input
            v-model="editForm.password"
            type="password"
            show-password
            placeholder="留空则不修改"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSaving" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.staff-hub {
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
  min-height: 108px;
  height: 112px;
  padding: 0 18px 0 22px;
  border-radius: 20px;
  background: linear-gradient(105deg, #e8f3ff 0%, #f4f9ff 48%, #ffffff 100%);
  box-shadow: 0 10px 28px rgba(37, 99, 235, 0.06);
}

.hero-copy {
  min-width: 220px;
  flex: 1 1 auto;
}

.hero h1 {
  margin: 0;
  font-size: 24px;
  line-height: 1.2;
  font-weight: 700;
  letter-spacing: -0.03em;
  color: #0f172a;
}

.hero p {
  margin: 6px 0 0;
  color: #64748b;
  font-size: 13.5px;
  line-height: 1.4;
}

.hero-stats {
  display: flex;
  align-items: stretch;
  gap: 10px;
  flex: none;
}

.stat-card {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 128px;
  padding: 10px 14px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.88);
  box-shadow: 0 8px 18px rgba(37, 99, 235, 0.07);
}

.stat-card img {
  width: 36px;
  height: 36px;
  object-fit: contain;
  flex: none;
}

.stat-card span {
  display: block;
  color: #64748b;
  font-size: 12.5px;
  line-height: 1.2;
}

.stat-card b {
  display: flex;
  align-items: baseline;
  gap: 4px;
  margin-top: 3px;
  font-size: 20px;
  line-height: 1.05;
  font-weight: 700;
  color: #0f172a;
}

.stat-card small {
  font-size: 12.5px;
  font-weight: 650;
  color: #475569;
}

.create-btn,
.ghost-btn,
.tab-list button,
.pages button,
.link-btn {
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

.main-card {
  display: flex;
  flex-direction: column;
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 10px 28px rgba(15, 23, 42, 0.04);
  overflow: hidden;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  border-bottom: 1px solid #eef2f7;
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
  padding: 8px 14px;
  color: #475569;
  font-size: 14px;
  font-weight: 500;
}

.tab-list button:hover {
  background: #eef2f7;
}

.tab-list button.on,
.tab-list button.on:hover {
  background: linear-gradient(135deg, #2563eb 0%, #3b82f6 100%);
  color: #fff;
  font-weight: 700;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.22);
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

.tab-list button.on em {
  background: rgba(255, 255, 255, 0.22);
  color: #fff;
}

.search {
  display: flex;
  align-items: center;
  gap: 6px;
  width: min(280px, 36%);
  min-width: 220px;
  height: 36px;
  padding: 0 12px;
  border-radius: 10px;
  background: #fff;
  box-shadow: inset 0 0 0 1px #d7e3f2;
  color: #64748b;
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

.table-wrap {
  overflow: auto;
}

table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
}

.col-who { width: 24%; }
.col-role { width: 14%; }
.col-contact { width: 22%; }
.col-status { width: 12%; }
.col-time { width: 16%; }
.col-ops { width: 12%; }

th,
td {
  height: 62px;
  padding: 0 16px;
  text-align: left;
  font-size: 14px;
  color: #334155;
  border-bottom: 1px solid #eef3f8;
  vertical-align: middle;
}

th {
  height: 44px;
  color: #475569;
  font-size: 13.5px;
  font-weight: 650;
  background: #f8fbff;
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

.staff-avatar {
  width: 38px;
  height: 38px;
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

.role-pill,
.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border-radius: 999px;
  padding: 3px 10px;
  font-size: 12px;
  font-weight: 650;
}

.role-pill + .role-pill {
  margin-left: 6px;
}

.role-pill.indigo {
  background: #eef2ff;
  color: #4f46e5;
}

.role-pill.sky {
  background: #e0f2fe;
  color: #0284c7;
}

.role-pill.amber {
  background: #fef3c7;
  color: #b45309;
}

.status-pill {
  background: #e8f8ef;
  color: #0f7a52;
}

.status-pill i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #22c55e;
}

.status-pill.off {
  background: #f1f5f9;
  color: #64748b;
}

.status-pill.off i {
  background: #94a3b8;
}

.time-cell {
  font-variant-numeric: tabular-nums;
  color: #475569;
}

.ops-col {
  text-align: right;
}

.ops {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
}

.link-btn {
  border: 0;
  background: transparent;
  padding: 0;
  color: #2563eb;
  font-size: 13.5px;
  font-weight: 650;
}

.link-btn.danger {
  color: #ef4444;
}

.link-btn:hover {
  text-decoration: underline;
}

.protect-label {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  color: #94a3b8;
  font-size: 13px;
}

.protect-label svg {
  width: 13px;
  height: 13px;
}

.muted {
  color: #64748b;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 16px 14px;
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
  background: #2563eb;
  color: #fff;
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
  margin: 14px 0 0;
  color: #1e293b;
  font-size: 16px;
  font-weight: 700;
}

.empty-state.filter h3 {
  margin-top: 0;
}

.empty-state p {
  margin: 8px 0 0;
  max-width: 420px;
  color: #64748b;
  font-size: 13.5px;
  line-height: 1.6;
}

.empty-state .create-btn {
  margin-top: 18px;
}

.ghost-btn {
  margin-top: 16px;
  height: 32px;
  padding: 0 14px;
  border: 0;
  border-radius: 8px;
  background: #f1f5f9;
  color: #334155;
  font-size: 13px;
  font-weight: 600;
}

.ghost-btn:hover {
  background: #e8eef5;
}

.gender-pills {
  display: inline-flex;
  gap: 8px;
}

.gender-pills button {
  min-width: 64px;
  height: 36px;
  padding: 0 16px;
  border: 0;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font: inherit;
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
}

.gender-pills button.on {
  background: linear-gradient(135deg, #2563eb 0%, #3b82f6 100%);
  color: #fff;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.22);
}

.gender-pills button:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.dialog-head h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  color: #111827;
}

.dialog-head p {
  margin: 4px 0 0;
  color: #64748b;
  font-size: 13px;
}

.create-btn:focus-visible,
.ghost-btn:focus-visible,
.tab-list button:focus-visible,
.pages button:focus-visible,
.link-btn:focus-visible,
.search:focus-within {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

::selection {
  background: #dbeafe;
  color: #1e3a8a;
}

@media (max-width: 1440px) {
  .hero {
    height: 108px;
    padding-right: 14px;
  }
  .stat-card {
    min-width: 118px;
    padding: 8px 12px;
  }
  .tab-list button {
    padding: 8px 12px;
  }
}

@media (max-height: 860px) {
  .staff-hub {
    gap: 8px;
    padding: 10px 24px 10px;
  }
  .hero {
    height: 108px;
    min-height: 108px;
  }
  th,
  td {
    height: 60px;
  }
}
</style>

<style>
.el-overlay.staff-form-dialog-overlay {
  background-color: rgba(15, 23, 42, 0.35) !important;
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
}

.el-overlay.staff-form-dialog-overlay .el-overlay-dialog {
  display: flex !important;
  align-items: center;
  justify-content: center;
}

.staff-form-dialog.el-dialog {
  display: flex;
  flex-direction: column;
  width: min(520px, calc(100vw - 32px)) !important;
  max-height: min(85vh, calc(100vh - 32px));
  margin: auto !important;
  border-radius: 22px !important;
  overflow: hidden;
  padding: 0 !important;
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.16);
}

.staff-form-dialog .el-dialog__header {
  margin-right: 0;
  padding: 22px 24px 16px !important;
  background: linear-gradient(180deg, #e8f2ff 0%, #ffffff 100%);
}

.staff-form-dialog .el-dialog__headerbtn {
  top: 18px;
  right: 16px;
}

.staff-form-dialog .el-dialog__body {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  padding: 8px 24px 6px !important;
}

.staff-form-dialog .el-dialog__footer {
  border-top: 1px solid #eef2f7;
  background: #f8fafc;
  padding: 14px 24px 18px !important;
}

.staff-form-dialog .staff-form .el-form-item {
  margin-bottom: 16px;
}

.staff-form-dialog .staff-form .el-form-item__label {
  margin-bottom: 6px !important;
  padding: 0 !important;
  font-size: 13px;
  font-weight: 650;
  color: #334155;
}

.staff-form-dialog .staff-form .el-input__wrapper,
.staff-form-dialog .staff-form .el-select__wrapper {
  min-height: 42px;
  border-radius: 12px;
  background-color: #fff !important;
  box-shadow: 0 0 0 1px #e2e8f0 inset !important;
}

.staff-form-dialog .staff-form .el-input__wrapper.is-focus,
.staff-form-dialog .staff-form .el-select__wrapper.is-focused {
  box-shadow: 0 0 0 1px #93c5fd inset, 0 0 0 3px rgba(59, 130, 246, 0.12) !important;
}
</style>
