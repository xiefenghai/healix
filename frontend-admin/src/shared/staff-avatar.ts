const AVATAR_BASE = '/images/care-teams'

type StaffRoleInput = string | readonly string[] | null | undefined

function isFemaleGender(gender?: string | null) {
  const raw = (gender || '').trim()
  if (!raw) return false
  const upper = raw.toUpperCase()
  return raw === '女' || upper === 'F' || upper === 'FEMALE'
}

function isMaleGender(gender?: string | null) {
  const raw = (gender || '').trim()
  if (!raw) return false
  const upper = raw.toUpperCase()
  return raw === '男' || upper === 'M' || upper === 'MALE'
}

function roleTokens(role?: StaffRoleInput) {
  if (Array.isArray(role)) return role.map((item) => String(item || '').trim()).filter(Boolean)
  const raw = String(role || '').trim()
  return raw ? [raw] : []
}

function isDoctorRole(role?: StaffRoleInput) {
  return roleTokens(role).some((token) => {
    const upper = token.toUpperCase()
    return token === '医生' || token === '主责医生' || upper === 'DOCTOR' || upper.includes('DOCTOR')
  })
}

/** 按角色与性别返回医护默认头像。无性别时健管师用女头像，医生用男头像。 */
export function getStaffDefaultAvatar(role?: StaffRoleInput, gender?: string | null) {
  const doctor = isDoctorRole(role)
  if (isFemaleGender(gender)) {
    return `${AVATAR_BASE}/staff-avatar-${doctor ? 'doctor' : 'manager'}-female.png`
  }
  if (isMaleGender(gender)) {
    return `${AVATAR_BASE}/staff-avatar-${doctor ? 'doctor' : 'manager'}-male.png`
  }
  return doctor
    ? `${AVATAR_BASE}/staff-avatar-doctor-male.png`
    : `${AVATAR_BASE}/staff-avatar-manager-female.png`
}

/** 有真实头像时优先使用，否则回落到默认头像。 */
export function getStaffAvatarSrc(
  role?: StaffRoleInput,
  gender?: string | null,
  avatarUrl?: string | null,
) {
  const custom = (avatarUrl || '').trim()
  return custom || getStaffDefaultAvatar(role, gender)
}
