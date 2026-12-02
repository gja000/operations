import { createRouter, createWebHashHistory } from 'vue-router'

const routes = [
  { path: '/', redirect: '/overview' },
  {
    path: '/overview',
    name: 'overview',
    component: () => import('@/views/OverviewView.vue'),
    meta: { title: '全局运维态势', group: '工作台' },
  },
  {
    path: '/monitor',
    name: 'monitor',
    component: () => import('@/views/MonitorView.vue'),
    meta: { title: '监控中心', group: '工作台' },
  },
  {
    path: '/alerts',
    name: 'alerts',
    component: () => import('@/views/AlertsView.vue'),
    meta: { title: '告警中心', group: '工作台' },
  },
  {
    path: '/tickets',
    name: 'tickets',
    component: () => import('@/views/TicketsView.vue'),
    meta: { title: '工单中心', group: '工作台' },
  },
  {
    path: '/inspection',
    name: 'inspection',
    component: () => import('@/views/InspectionView.vue'),
    meta: { title: '巡检中心', group: '工作台' },
  },
  {
    path: '/cmdb',
    name: 'cmdb',
    component: () => import('@/views/CmdbView.vue'),
    meta: { title: '资产 CMDB', group: '工作台' },
  },
  {
    path: '/automation',
    name: 'automation',
    component: () => import('@/views/AutomationView.vue'),
    meta: { title: '自动化运维', group: '工作台' },
  },
  {
    path: '/reports',
    name: 'reports',
    component: () => import('@/views/ReportsView.vue'),
    meta: { title: '报表分析', group: '工作台' },
  },
  {
    path: '/audit',
    name: 'audit',
    component: () => import('@/views/AuditView.vue'),
    meta: { title: '权限与审计', group: '工作台' },
  },
  {
    path: '/resources',
    name: 'resources',
    component: () => import('@/views/ResourcesView.vue'),
    meta: { title: '资源管理', group: '服务运营' },
  },
  {
    path: '/employee',
    name: 'employee',
    component: () => import('@/views/EmployeeView.vue'),
    meta: { title: '员工自助工作台', group: '服务运营' },
  },
  {
    path: '/agents',
    name: 'agents',
    component: () => import('@/views/AgentsView.vue'),
    meta: { title: '采集执行端工作台', group: '服务运营' },
  },
  { path: '/:pathMatch(.*)*', redirect: '/overview' },
]

const router = createRouter({
  history: createWebHashHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 }),
})

router.afterEach((to) => {
  document.title = `${to.meta.title || 'ZMONIT'} · ZMONIT 一体化运维平台`
})

export default router
