import request from './request'

/**
 * 登录。三端共用同一后端接口，以 portal 区分端。
 * @param {{username:string,password:string,portal:'om'|'es'|'ce'}} payload
 */
export function login({ username, password, portal }) {
  return request.post(
    '/auth/login',
    { username, password, portal: portal.toUpperCase() },
    { portal }
  )
}

/** 当前登录用户（含权限码与数据范围），用于渲染菜单与按钮可见性 */
export function fetchMe(portal) {
  return request.get('/auth/me', { portal })
}

/** 登出：服务端撤销令牌，前端同时清本地会话 */
export function logout(portal) {
  return request.post('/auth/logout', null, { portal })
}
