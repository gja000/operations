# ZMONIT Web

ZMONIT 一体化运维平台前端（Vue 3 + Vite + Vue Router，无 UI 组件库依赖，图表为手写 SVG）。

## 运行

```bash
cd web
npm install
npm run dev      # http://127.0.0.1:5173
npm run build    # 产物输出到 web/dist
npm run preview  # 本地预览构建产物
```

需要 Node.js 18+。

## 页面结构

| 路由 | 页面 | 说明 |
| --- | --- | --- |
| `/overview` | 全局运维态势 | 原型主页面：KPI、全链路运维闭环、告警趋势与服务健康、实时告警 |
| `/monitor` | 监控中心 | 监控对象分组、关键指标、主机列表 |
| `/alerts` | 告警中心 | 级别/状态筛选、告警表格、批量确认 |
| `/tickets` | 工单中心 | 待受理/处理中/待确认/已完成 看板 |
| `/inspection` | 巡检中心 | 巡检计划与执行记录、一键生成总结 |
| `/cmdb` | 资产 CMDB | 资产分组、资产清单、依赖关系视图 |
| `/automation` | 自动化运维 | 剧本卡片、执行记录、执行量趋势 |
| `/reports` | 报表分析 | 报表卡片、运营指标趋势、核心指标 |
| `/audit` | 权限与审计 | 角色权限、审计日志 |
| `/resources` | 资源管理 | 资源清单（类型筛选 + 关键字检索） |
| `/employee` | 员工自助工作台 | 原型页面：我的待办、常用服务、我的工单进度 |
| `/agents` | 采集执行端工作台 | 原型页面：在线统计、探针运行状态、实时任务队列 |

## 交互说明

- 侧边栏 / 顶部标签 / 品牌 Logo / 底部采集执行端卡片均可跳转，覆盖原型未截到的所有模块。
- 顶部搜索框或 `Ctrl + K` 打开命令面板，支持页面跳转与快捷动作。
- 右上角铃铛（通知）、帮助、用户菜单均有下拉面板。
- 任意 KPI 卡、流程节点、告警行、工单卡、探针行、资产行、剧本卡点击后打开右侧详情抽屉，抽屉内可「创建跟进任务」。
- 全链路闭环支持点击节点切换详情，或用「下一节点」逐步推进。
- 页面切换、卡片入场、流程连接线、环形进度均有轻量动效。

## 数据与后端

目前全部数据来自 `src/data/mock.js`（纯前端演示）。接入 go-zero 后端时：

1. `vite.config.js` 已配置 `/api` 代理到 `http://127.0.0.1:8888`；
2. 将 `src/data/mock.js` 的导出替换为接口请求即可，字段结构保持一致。

## 目录

```
web/
├── index.html
├── vite.config.js
└── src/
    ├── main.js
    ├── App.vue                # 外壳：侧边栏 + 顶栏 + 路由视图 + 全局抽屉/命令面板/Toast
    ├── router/index.js
    ├── styles/main.css        # 设计系统（颜色/字号/卡片/表格/流程/图表/动效）
    ├── components/            # Icon、StatCard、PanelCard、FlowStep、TrendChart、RingProgress、抽屉等
    ├── composables/           # useToast、useDetail
    ├── data/                  # nav.js 导航、mock.js 演示数据
    └── views/                 # 12 个页面
```
