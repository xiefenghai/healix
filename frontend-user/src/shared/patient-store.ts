/**
 * C 端当前就诊人轻量 Store（无 Pinia）。
 * 所有健康记录读写均绑定 JWT 内 peopleId；切换就诊人后须 refresh。
 */
import { computed, reactive } from 'vue'
import { api } from '../api/http'
import { currentPatientIdFromToken } from './patient-context'

export type CurrentPatient = {
  peopleId: string | null
  name: string
  /** 是否已入组（机构健管）；与 isEnrolled 同义 */
  inCare: boolean
  /** 产品语义别名：已入组 */
  isEnrolled: boolean
  gender: string
  /** ISO 日期 YYYY-MM-DD；未填则为空 */
  birthday: string
  /** 未填生日时为 null */
  age: number | null
  /** 自定义头像 URL；无则为空（首页用英雄图兜底） */
  avatarUrl: string
}

const state = reactive({
  peopleId: null as string | null,
  name: '家庭成员',
  inCare: false,
  gender: '',
  birthday: '',
  avatarUrl: '',
  loaded: false,
  loading: false,
})

let seq = 0

function formatBirthday(raw: unknown): string {
  if (raw == null || raw === '') return ''
  if (Array.isArray(raw)) {
    const [y, m, d] = raw
    if (y == null || m == null || d == null) return ''
    return `${y}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}`
  }
  const s = String(raw).trim()
  if (/^\d{4}-\d{2}-\d{2}/.test(s)) return s.slice(0, 10)
  return ''
}

/** 由生日换算周岁；无效返回 null */
export function ageFromBirthday(birthday?: string | null): number | null {
  const raw = formatBirthday(birthday)
  if (!raw) return null
  const [y, m, d] = raw.split('-').map(Number)
  if (!y || !m || !d) return null
  const today = new Date()
  let age = today.getFullYear() - y
  if (today.getMonth() + 1 < m || (today.getMonth() + 1 === m && today.getDate() < d)) age--
  return age >= 0 && age < 130 ? age : null
}

export function isFemaleGender(gender?: string | null): boolean {
  const g = String(gender || '')
    .trim()
    .toUpperCase()
  return g === 'FEMALE' || g === '女' || g === 'F'
}

export function isMaleGender(gender?: string | null): boolean {
  const g = String(gender || '')
    .trim()
    .toUpperCase()
  return g === 'MALE' || g === '男' || g === 'M'
}

async function refresh() {
  const my = ++seq
  state.loading = true
  state.peopleId = currentPatientIdFromToken()
  try {
    const [profile, membership] = await Promise.all([
      api<{
        data: {
          displayName?: string
          gender?: string
          birthday?: string | number[] | null
          avatarUrl?: string | null
          avatar?: string | null
          photoUrl?: string | null
        }
      }>('/api/c/v1/profile'),
      api<{ data: { inCare?: boolean } }>('/api/c/v1/membership/status').catch(() => null),
    ])
    if (my !== seq) return
    const p = profile?.data
    state.name = p?.displayName?.trim() || '家庭成员'
    state.gender = p?.gender || ''
    state.birthday = formatBirthday(p?.birthday)
    state.avatarUrl = String(p?.avatarUrl || p?.avatar || p?.photoUrl || '').trim()
    state.inCare = !!membership?.data?.inCare
    state.peopleId = currentPatientIdFromToken()
    state.loaded = true
  } catch (e) {
    if (my === seq) {
      state.loaded = false
    }
    throw e
  } finally {
    if (my === seq) state.loading = false
  }
}

export const patientStore = {
  state,
  currentPatient: computed<CurrentPatient>(() => ({
    peopleId: state.peopleId,
    name: state.name,
    inCare: state.inCare,
    isEnrolled: state.inCare,
    gender: state.gender,
    birthday: state.birthday,
    age: ageFromBirthday(state.birthday),
    avatarUrl: state.avatarUrl,
  })),
  refresh,
}
