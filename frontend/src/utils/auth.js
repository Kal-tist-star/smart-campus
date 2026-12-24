// 登录态管理:token 存 localStorage,角色/用户名解析自 JWT 载荷(仅展示用)
const TOKEN_KEY = 'sc_token'

export function getToken() {
  return localStorage.getItem(TOKEN_KEY)
}

export function setToken(token) {
  localStorage.setItem(TOKEN_KEY, token)
  const info = parseJwt(token)
  if (info) {
    // 后端 JWT 把用户名放在 sub，兼容旧的 username 字段
    localStorage.setItem('sc_username', info.sub || info.username || '')
    localStorage.setItem('sc_role', info.role || '')
  }
}

export function clearAuth() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem('sc_username')
  localStorage.removeItem('sc_role')
}

export function getUsername() {
  return localStorage.getItem('sc_username') || ''
}

export function getRole() {
  return localStorage.getItem('sc_role') || ''
}

function parseJwt(token) {
  try {
    const part = token.split('.')[1]
    return JSON.parse(decodeURIComponent(escape(atob(part.replace(/-/g, '+').replace(/_/g, '/')))))
  } catch {
    return null
  }
}

export const ROLE = {
  ADMIN: 'ADMIN',
  TEACHER: 'TEACHER',
  STUDENT: 'STUDENT'
}

export function profileRoleLabel(profile) {
  if (profile?.role === ROLE.TEACHER && profile.extra?.title === '辅导员') return '辅导员'
  return profile?.roleLabel || ''
}
