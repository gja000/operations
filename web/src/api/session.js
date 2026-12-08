/**
 * 分端会话存储。
 *
 * 约定（AGENTS.md §0.10 前端约束）：
 *  - 三端会话互相独立：OM 运维管理端 / ES 员工自助端 / CE 采集执行端；
 *  - 令牌只放 sessionStorage，关闭标签页即失效，禁止长期明文存 localStorage；
 *  - 不在前端做权限判定的最终结论，权限码由后端下发，按钮可见性仅是体验优化。
 */

export const PORTALS = ['om', 'es', 'ce']

const TOKEN_PREFIX = 'zmonit_token_'
const USER_PREFIX = 'zmonit_user_'

/** 当前所处的端，由 URL 首段决定；非法路径默认按 OM 处理 */
export function currentPortal() {
  const segment = window.location.pathname.split('/').filter(Boolean)[0]
  return PORTALS.includes(segment) ? segment : 'om'
}

export function getToken(portal = currentPortal()) {
  return sessionStorage.getItem(TOKEN_PREFIX + portal) || ''
}

export function getUser(portal = currentPortal()) {
  const raw = sessionStorage.getItem(USER_PREFIX + portal)
  if (!raw) return null
  try {
    return JSON.parse(raw)
  } catch {
    return null
  }
}

export function saveSession(portal, token, user) {
  sessionStorage.setItem(TOKEN_PREFIX + portal, token)
  sessionStorage.setItem(USER_PREFIX + portal, JSON.stringify(user || {}))
}

export function clearSession(portal = currentPortal()) {
  sessionStorage.removeItem(TOKEN_PREFIX + portal)
  sessionStorage.removeItem(USER_PREFIX + portal)
}

/** 各端登录页路径 */
export function loginPath(portal) {
  return `/${portal}/login`
}

/** 权限码判定：仅用于控制入口可见性，后端仍会二次校验（G-20） */
export function hasPermission(user, code) {
  if (!user) return false
  if (user.superAdmin) return true
  return Array.isArray(user.permissions) && user.permissions.includes(code)
}
