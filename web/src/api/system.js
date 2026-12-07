import request from './request'

/**
 * 权限与授权管理接口（FR-OM-27/28）。
 *
 * 所有变更都会写审计 GRANT_CHANGE：授权变更必须可追溯（IR-05）。
 * 服务端另有自锁防护（不能移除自己的授权管理权、系统管理员权限不可清空）。
 */
const BASE = '/system'

export function fetchUsers(params) {
  return request.get(`${BASE}/users`, { params, portal: 'om' })
}

export function updateUserRoles(userId, roleIds) {
  return request.post(`${BASE}/users/${userId}/roles`, { roleIds }, { portal: 'om' })
}

export function fetchRoles() {
  return request.get(`${BASE}/roles`, { portal: 'om' })
}

export function fetchRoleDetail(roleId) {
  return request.get(`${BASE}/roles/${roleId}`, { portal: 'om' })
}

export function updateRolePermissions(roleId, permissionIds) {
  return request.post(`${BASE}/roles/${roleId}/permissions`, { permissionIds }, { portal: 'om' })
}

/** scopes: [{ scopeType: 'ORG'|'BIZ'|'IDC', scopeId: number }] */
export function updateRoleScopes(roleId, scopes) {
  return request.post(`${BASE}/roles/${roleId}/scopes`, { scopes }, { portal: 'om' })
}

export function fetchPermissions() {
  return request.get(`${BASE}/permissions`, { portal: 'om' })
}
