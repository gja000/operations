import { createRouter, createWebHashHistory } from 'vue-router'
import { getToken, getUser, hasPermission, loginPath } from '@/api/session'

/**
 * 路由按端隔离。
 *
 * 三端各自独立的登录页与布局，互不共用：
 *  - OM 运维管理端  /om/login   → /om/*
 *  - ES 员工自助端  /es/login   → /es/*
 *  - CE 采集执行端  /ce/login   → /ce/*
 *
 * 权限：路由 meta.permission 只控制入口可达性，后端仍会二次校验（G-20）。
 */
const routes = [
  { path: '/', redirect: '/portal' },
  {
    path: '/portal',
    name: 'portal',
    component: () => import('@/views/PortalSelect.vue'),
    meta: { title: '选择登录端' },
  },

  // ---------- OM 运维管理端 ----------
  {
    path: '/om/login',
    name: 'om-login',
    component: () => import('@/views/auth/OmLogin.vue'),
    meta: { portal: 'om', public: true, title: '运维管理端登录' },
  },
  {
    path: '/om',
    component: () => import('@/layouts/OmLayout.vue'),
    meta: { portal: 'om', requiresAuth: true },
    children: [
      { path: '', redirect: '/om/workbench' },
      {
        path: 'workbench',
        name: 'om-workbench',
        component: () => import('@/views/om/Workbench.vue'),
        meta: { title: '工作台' },
      },
      {
        path: 'cmdb',
        name: 'om-cmdb',
        component: () => import('@/views/om/CmdbAssets.vue'),
        meta: { title: '资产 CMDB', permission: 'cmdb:view' },
      },
      {
        // 探针是资产上的采集 Agent，归资产域；权限码与资产一致，细分待 P8
        path: 'probes',
        name: 'om-probes',
        component: () => import('@/views/om/OmProbes.vue'),
        meta: { title: '探针台账', permission: 'cmdb:view' },
      },
      {
        path: 'alerts',
        name: 'om-alerts',
        component: () => import('@/views/om/AlertCenter.vue'),
        meta: { title: '告警中心', permission: 'alert:view' },
      },
    ],
  },

  // ---------- ES 员工自助端 ----------
  {
    path: '/es/login',
    name: 'es-login',
    component: () => import('@/views/auth/EsLogin.vue'),
    meta: { portal: 'es', public: true, title: '员工自助端登录' },
  },
  {
    path: '/es',
    component: () => import('@/layouts/EsLayout.vue'),
    meta: { portal: 'es', requiresAuth: true },
    children: [
      { path: '', redirect: '/es/home' },
      {
        path: 'home',
        name: 'es-home',
        component: () => import('@/views/es/EsHome.vue'),
        meta: { title: '我的首页' },
      },
    ],
  },

  // ---------- CE 采集执行端 ----------
  {
    path: '/ce/login',
    name: 'ce-login',
    component: () => import('@/views/auth/CeLogin.vue'),
    meta: { portal: 'ce', public: true, title: '采集执行端登录' },
  },
  {
    path: '/ce',
    component: () => import('@/layouts/CeLayout.vue'),
    meta: { portal: 'ce', requiresAuth: true },
    children: [
      { path: '', redirect: '/ce/probes' },
      {
        path: 'probes',
        name: 'ce-probes',
        component: () => import('@/views/ce/ProbeList.vue'),
        meta: { title: '探针台账' },
      },
      {
        path: 'home',
        name: 'ce-home',
        component: () => import('@/views/ce/CeHome.vue'),
        meta: { title: '采集概览' },
      },
    ],
  },

  { path: '/:pathMatch(.*)*', redirect: '/portal' },
]

const router = createRouter({
  history: createWebHashHistory(),
  routes,
})

const HOME = { om: '/om/workbench', es: '/es/home', ce: '/ce/home' }

router.beforeEach((to) => {
  const portal = to.meta.portal
  if (!portal) return true

  const token = getToken(portal)

  // 已登录仍访问登录页 → 回到该端首页
  if (to.meta.public) {
    return token ? HOME[portal] : true
  }

  if (!token) return loginPath(portal)

  // 入口级权限：无权限时不放行到目标页，回工作台（后端仍会拒绝越权请求）
  const permission = to.meta.permission
  if (permission && !hasPermission(getUser(portal), permission)) {
    return HOME[portal]
  }

  return true
})

router.afterEach((to) => {
  document.title = to.meta.title ? `${to.meta.title} · ZMONIT` : 'ZMONIT 一体化运维平台'
})

export default router
