const AVATAR_BASE = '/images/care-teams'

function isFemaleGender(gender?: string | null) {
  const raw = (gender || '').trim()
  if (!raw) return false
  const upper = raw.toUpperCase()
  return raw === '女' || upper === 'F' || upper === 'FEMALE'
}

function ageBand(age?: number | null): 'young' | 'middle' | 'senior' {
  if (age == null || !Number.isFinite(age)) return 'middle'
  if (age < 35) return 'young'
  if (age >= 60) return 'senior'
  return 'middle'
}

/** 按性别与年龄段返回患者默认头像路径。年龄未知时使用中年档。 */
export function getPatientDefaultAvatar(gender?: string | null, age?: number | null) {
  const sex = isFemaleGender(gender) ? 'female' : 'male'
  return `${AVATAR_BASE}/patient-avatar-${sex}-${ageBand(age)}.png`
}

/** 有真实头像时优先使用，否则回落到默认头像。 */
export function getPatientAvatarSrc(
  gender?: string | null,
  age?: number | null,
  avatarUrl?: string | null,
) {
  const custom = (avatarUrl || '').trim()
  return custom || getPatientDefaultAvatar(gender, age)
}

export function patientAgeFromBirthday(birthday?: string | null) {
  if (!birthday) return null
  const d = new Date(birthday)
  if (Number.isNaN(d.getTime())) return null
  const now = new Date()
  let age = now.getFullYear() - d.getFullYear()
  const monthDelta = now.getMonth() - d.getMonth()
  if (monthDelta < 0 || (monthDelta === 0 && now.getDate() < d.getDate())) age -= 1
  return age >= 0 ? age : null
}
