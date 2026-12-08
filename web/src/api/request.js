/**
 * 统一请求封装。
 *
 * 约束：
 *  - 全局唯一 axios 实例，组件内禁止直接写 axios/fetch（AGENTS.md §0.10）；
 *  - 自动注入 Bearer 令牌，按端隔离会话；
 *  - 401 清会话并回对应端登录页，不做静默重试；
 *  - 后端错误码为内部分层码（ASM-002 未定稿，前端只做展示映射，不硬编码业务语义）。
 */
import axios from 'axios'
import { ElMessage } from 'element-plus'
import { clearSession, currentPortal, getToken, loginPath } from './session'

const request = axios.create({
  baseURL: '/api/v1',
  timeout: 15000,
})

request.interceptors.request.use((config) => {
  const portal = config.portal || currentPortal()
  const token = getToken(portal)
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

request.interceptors.response.use(
  (response) => {
    const body = response.data
    // 后端统一响应体 { code, message, data }，code=0 为成功
    if (body && typeof body.code === 'number') {
      if (body.code === 0) return body.data
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message || '请求失败'))
    }
    return body
  },
  (error) => {
    const portal = error.config?.portal || currentPortal()
    const status = error.response?.status
    const body = error.response?.data
    const message = body?.message || error.message || '网络异常'

    if (status === 401) {
      clearSession(portal)
      ElMessage.warning(message)
      const target = loginPath(portal)
      if (window.location.pathname !== target) {
        window.location.replace(target)
      }
    } else if (status === 403) {
      ElMessage.error(message || '无权限执行该操作')
    } else {
      ElMessage.error(message)
    }
    return Promise.reject(error)
  }
)

export default request
