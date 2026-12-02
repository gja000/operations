export const topTabs = [
  { label: '全局总览', path: '/overview', icon: 'grid' },
  { label: '资源管理', path: '/resources', icon: 'server' },
  { label: '员工自助', path: '/employee', icon: 'user' },
  { label: '采集执行端', path: '/agents', icon: 'send' },
]

export const sideNav = [
  {
    group: '工作台',
    items: [
      { label: '全局概览', path: '/overview', icon: 'grid' },
      { label: '监控中心', path: '/monitor', icon: 'monitor' },
      { label: '告警中心', path: '/alerts', icon: 'bell', badge: 18, tone: 'danger' },
      { label: '工单中心', path: '/tickets', icon: 'ticket', badge: 7, tone: 'warn' },
      { label: '巡检中心', path: '/inspection', icon: 'clipboard' },
      { label: '资产 CMDB', path: '/cmdb', icon: 'database' },
      { label: '自动化运维', path: '/automation', icon: 'zap' },
      { label: '报表分析', path: '/reports', icon: 'chart' },
      { label: '权限与审计', path: '/audit', icon: 'shield' },
    ],
  },
  {
    group: '服务运营',
    items: [
      { label: '资源管理', path: '/resources', icon: 'server' },
      { label: '员工自助', path: '/employee', icon: 'user' },
      { label: '采集执行端', path: '/agents', icon: 'send' },
    ],
  },
]

export const flatNav = sideNav.flatMap((group) => group.items)
