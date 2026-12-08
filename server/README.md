# server — 后端服务

按 AGENTS.md §0.9（DEC-001）双栈分工：

| 栈 | 承载 | 目录 |
|---|---|---|
| Spring Cloud（Java） | CMDB、权限审计、工单、巡检、自动化、报表、自助端聚合、监控观测 | `server/zmonit-cmdb`（P1 已落地） |
| go-zero（Go） | 采集 Agent、采集网关、告警收敛 | 待 P2 落地 |

> 禁止 Go 越界承载工单/CMDB/权限审计（STK-12），跨栈只允许 gRPC 与 RocketMQ。

## 环境要求

| 项 | 版本 | 说明 |
|---|---|---|
| JDK | 17 | 已安装：`C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot` |
| Maven | 3.9+ | 已安装：`C:\Users\19386\tools\apache-maven-3.9.16` |
| MySQL | 8.0+ | 库 `operations`，脚本见 `db/` |
| Nacos | 3.x | 注册与配置中心，**已接入**；端口约定见下 |

### Nacos 3.x 端口约定（易错）

Nacos 3.x 把控制台从主服务端口拆出，三个端口职责不同，配错则注册失败：

| 端口 | 用途 | 配置项 |
|---|---|---|
| `8848` | 主服务端口：注册发现 API、配置中心 | `NACOS_ADDR` **只能填这个** |
| `9848` | gRPC 端口（= 8848 + 1000），客户端注册实际走此通道 | 不单独配置，须保证客户端可达 |
| `8080` | 独立控制台端口，浏览器访问；路径为 `/`，不是 `/nacos/` | 不用于 `NACOS_ADDR` |

另：3.x 已下线 v1/v2 OpenAPI（`/nacos/v1/ns/service/list` 返回 `501 no such api`），
控制台 API 统一为 `/v3/console/*` 且受鉴权保护（未带令牌返回 403）。

当前服务器实例：控制台 `http://101.96.204.245:8080/`，`NACOS_ADDR=101.96.204.245:8848`。

## zmonit-cmdb（P1）

### 构建与运行

```powershell
cd server\zmonit-cmdb

# 构建（跳过测试）
mvn -B -DskipTests package

# 运行：敏感项一律用环境变量注入，仓库内无明文口令
$env:MYSQL_PASSWORD='<你的本地数据库口令>'
$env:NACOS_ENABLED='true'              # 接入 Nacos 后置为 true
$env:NACOS_ADDR='101.96.204.245:8848'  # 注意：8848 主端口，不是控制台 8080
java -jar target\zmonit-cmdb-1.0.0-SNAPSHOT.jar
```

服务默认监听 `8081`。

### 环境变量

| 变量 | 默认 | 说明 |
|---|---|---|
| `SERVER_PORT` | 8081 | 服务端口 |
| `MYSQL_HOST` / `MYSQL_PORT` / `MYSQL_DB` | 127.0.0.1 / 3306 / operations | 数据库连接 |
| `MYSQL_USER` / `MYSQL_PASSWORD` | root / 空 | **必须用环境变量注入，禁止写入配置文件** |
| `NACOS_ENABLED` | false | 是否注册到 Nacos（本地联调置 `true`） |
| `NACOS_ADDR` | 127.0.0.1:8848 | Nacos **主服务**地址 `<host>:8848`，禁止填控制台 8080 |
| `NACOS_NAMESPACE` | public | 命名空间 |

### 接口（`/api/v1/cmdb`）

| 方法 | 路径 | 说明 | 权限码 |
|---|---|---|---|
| GET | `/health` | 探活 | — |
| GET | `/me` | 当前用户权限与数据范围 | — |
| GET | `/meta` | 组织/机房/业务线字典 | `cmdb:view` |
| GET | `/assets` | 台账分页查询（`ciType`/`status`/`deptId`/`idcId`/`bizId`/`keyword`/`pageNo`/`pageSize`） | `cmdb:view` |
| GET | `/assets/{ciNo}` | 台账详情 | `cmdb:view` |
| GET | `/assets/{ciNo}/relations?direction=forward\|reverse` | 依赖正/反向查询 | `cmdb:view` |
| POST | `/assets` | 新建资产 | `cmdb:write` |
| PUT | `/assets/{ciNo}` | 更新资产（乐观锁 + 锁定字段保护） | `cmdb:write` |
| DELETE | `/assets/{ciNo}` | 删除资产（含关系与扩展属性） | `cmdb:write` |

统一响应体：`{"code":0,"message":"ok","data":...}`；错误按分层错误码返回（40001 参数 / 40002 约束 / 40101 未登录 / 40301 越权 / 40401 不存在 / 40901 冲突），不返回异常栈。

### 鉴权与数据范围（P1 现状）

- 登录：P1 由网关注入 `X-User-Id` 模拟用户（缺省 1=admin）。**P8 接入 JWT/SSO 后替换**，生产必须关闭。
- 授权：服务端同时校验
  1. 功能权限码（`sys_user_role` → `sys_role_permission` → `sys_permission`）；
  2. 数据可见范围（`sys_role_data_scope`，ORG 按 `org_department.path` 展开子树 / BIZ / IDC）。
- 未授予任何数据范围时返回 403 且列表 `total=0`（不做默认放行，IR-10）。

### 已实现的铁律约束

| 铁律 | 实现位置 |
|---|---|
| IR-09 幂等与乐观锁 | `ci_no` 唯一键；更新 `WHERE id=? AND version=?` |
| IR-10 权限 + 数据范围 | `AuthService` / `AssetRepository#buildParams` / `AssetService#checkScope` |
| FR-OM-20 变更追溯 | 每次变更写 `cmdb_ci_change` + `cmdb_ci_version` |
| FR-CE-03 人工字段保护 | `locked_fields`（支持 `owner_user_id` 与 `ownerUserId` 两种写法） |
| §0.10 时间 UTC | 连接参数 `connectionTimeZone=UTC` + Hikari `SET time_zone='+00:00'`；读取用 `LocalDateTime` 不二次换算 |

### 已知未完成项

1. **Nacos 已接入**（2026-12-04 验证通过，`NACOS_ENABLED=true` 时注册成功，日志 `nacos registry, DEFAULT_GROUP zmonit-cmdb <ip>:8081 register finished`）。遗留：注册上报的 IP 为本机内网地址，跨机（如服务器侧 Go 采集网关）调用需先确认网络可达；控制台登录账号密码尚未交接。
2. 鉴权为头部模拟，无令牌签发与网关校验（P8）。
3. 无自动化测试（下一步 JUnit 5 + MockMvc 覆盖 8 组用例）。
4. 未接入网关 APISIX，后端端口目前直接暴露（本地开发态，上线前必须收敛到网关）。

## 工单中心（P5，FR-OM-11~14）

实现在 `zmonit-cmdb` 进程内（工单表属主为 Java）；告警表属主在 Go 采集网关，Java 侧经 gRPC
`ListPendingAlerts` / `MarkAlertTicketed` 完成「通知 → 成单」回写，禁止直连 `alert` 表。

### 接口（`/api/v1/tickets`）

| 方法 | 路径 | 说明 | 权限码 |
|---|---|---|---|
| GET | `` | 分页查询（`status`/`priority`/`assigneeId`/`keyword`/`pageNo`/`pageSize`） | `ticket:view` |
| GET | `/stats` | 各状态数量与响应超期数（按数据范围过滤） | `ticket:view` |
| GET | `/{ticketNo}` | 详情，附当前可选动作与超期标记 | `ticket:view` |
| GET | `/{ticketNo}/operations` | 流转时间线（含操作人/时间/备注） | `ticket:view` |
| POST | `` | 手工建单（与告警转单同池排队，IR-06） | `ticket:dispatch` |
| POST | `/{ticketNo}/actions` | 流转：`DISPATCH`/`TRANSFER`/`ACCEPT`/`RESOLVE`/`HANG`/`RESUME`/`CLOSE`/`REOPEN`/`CANCEL` | 见下 |

动作权限：`DISPATCH`/`TRANSFER`/`CANCEL` 需 `ticket:dispatch`；`CLOSE` 需 `ticket:close`；
其余动作要求处理人本人、`ticket:dispatch` 或超管。**每次流转都必须带 `remark`**，缺失直接 400（IR-03）。

### 状态机（`io.zmonit.cmdb.ticket.TicketTransitions`）

主链 `待派单 → 已派单 → 处理中 → 待验收 → 已关闭`；旁支 `挂起/恢复`、`转派`、`重新打开`、`取消`。
转移表是唯一真源，非法流转返回 409 并给出当前状态的可选动作；`CLOSED` 之后仅允许 `REOPEN`。

### SLA（FR-OM-12）

- 响应时限权威来源：表 `ticket_sla_policy`（P0 5 / P1 15 / P2 30 / P3 120 / P4 1440 分钟，取自 §7.1，可调）；
  表缺配置时回落 `zmonit.ticket.sla-response-minutes` 并打 WARN，禁止静默无 SLA。
- 解决时限：需求 §7.1 未定义，`resolve_minutes` 默认 `NULL` 表示未启用，配置后才写 `sla_resolve_due_at`。
- 挂起/恢复口径一致：挂起只暂停**解决时限**（能挂起时响应 SLA 必然已达成），恢复时按挂起时长顺延。

### 派单四要素（FR-OM-13）

`资产归属 + 技能组 + 值班表 + 处理人负载`，缺一即降级人工池：状态停在 `待派单`，
`dispatch_mode=MANUAL` 且 `dispatch_reason` 写明缺哪一项，**不随机分配兜底**。
技能组与值班表见 `ticket_handler_group` / `ticket_handler_duty`（由管理端维护，DDL 不预置业务数据）。

### 已实现铁律

| 铁律 | 实现位置 |
|---|---|
| IR-03 状态机与留痕 | `TicketTransitions`（转移表）+ `TicketWorkflowService#act`（主表乐观锁与 `ticket_operation` 同事务） |
| IR-09 幂等 | 告警转单 `uk_source` 唯一键；流转 `WHERE id=? AND version=?` |
| IR-10 权限 + 数据范围 | `TicketWorkflowService#requirePermission` + `TicketWorkflowRepository#appendScope` |
| IR-06 统一入口 | 手工建单、告警转单共用 `ticket` 表与同一排队池 |

### 前端页面

`web/src/views/om/WorkOrders.vue`（路由 `/om/tickets`，入口权限 `ticket:view`）：

- 顶部 8 张统计卡（总数/待派单/已派单/处理中/待验收/挂起/已关闭/响应超期），口径同 `/stats`；
- 列表支持关键字、状态、级别、「只看我处理的」筛选，响应 SLA 列直接标红超期单；
- 详情抽屉展示归属/派单方式/降级原因/SLA 到期，**可选动作完全取自后端 `actions`**，
  前端仅按权限码 `ticket:dispatch` / `ticket:close` 过滤按钮，不推断状态机；
- 流转表单强制填写备注（IR-03），派单/转派可选处理人（候选人按在办单数升序，`GET /tickets/assignees`）；
- 时间线逐条展示「动作 / 状态流转 / 操作人 / 备注」，可作为留痕的人工可读视图。

### 已知未完成

1. 验收确认与满意度评价（FR-OM-14 后半、FR-ES-09）未实现，`CLOSE` 目前只做闭环收口。
2. 技能组/值班表的维护接口未提供，暂按库表直配。
3. SLA 超期只做标记与统计，未触发升级通知（升级策略属告警侧 P0-P4 链路）。
4. 工单页面尚未做浏览器端视觉回归（编译与接口契约已验证）。

## 监控中心（P3，FR-OM-01~05）

指标表属主在 Go 采集网关（`metric_sample` / `monitor_view` / `monitor_dashboard`），
Java 侧只经 gRPC `MonitorQuery` 只读，不直连（§0.9）。

### 数据链路

```
探针上报 metric → 网关 Gateway.Report → 解析落 metric_sample（分钟聚合，IR-09 幂等）
Java 监控中心 → MonitorQueryClient → gRPC → 网关 MonitorQuery → 查询聚合
拓扑视图 → 本服务 cmdb_ci / cmdb_ci_relation（节点与依赖）+ 网关最新指标（着色）
```

### 接口（`/api/v1/monitor`，权限 `monitor:view`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/overview` | 大盘 + 视图口径 + 概览统计（首屏一次拿全） |
| GET | `/views` | 视图口径（单位、阈值、聚合方式） |
| GET | `/dashboards` | 大盘配置 |
| GET | `/series` | 曲线，支持 `probeId` / `sourceIp` 下钻、`stepSec` 二次分桶 |
| GET | `/latest` | 各主机最新指标（资产与拓扑着色） |
| GET | `/topology` | 拓扑视图（节点上限 800，超出显式标记截断） |

### 实现要点

| 约束 | 落点 |
|---|---|
| IR-10 双条件 | 功能权限 `monitor:view` + 数据范围换算成 IP 白名单下推网关 SQL；受限且白名单为空返回 `1=0` |
| §8.1 ≤2 秒 | 概览一次请求取全；曲线分桶上限 2000 点，超出回报 `truncated` 而非静默裁剪 |
| 指标保留期（ASM-010） | 只落分钟级聚合；清理任务 `MetricCleanupEnabled` 默认关闭，未确认前不删数据 |
| 阈值不写死 | 阈值与方向（`higher_is_worse`）全部来自 `monitor_view`，代码只做比较 |

### 已知未完成

1. 指标保留期与聚合粒度待 ASM-010 确认，清理任务保持关闭。
2. 拓扑只渲染 CMDB 依赖关系，不含探针侧发现的链路（FR-CE-03 只回写资产节点）。

## 巡检中心（P6，FR-OM-15~17）

### 接口（`/api/v1/inspect`）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET/POST/PUT | `/templates`、`/templates/{id}` | `inspect:view` / `inspect:manage` | 模板与检查项清单 |
| GET/POST | `/plans` | `inspect:view` / `inspect:manage` | 计划（模板 + 周期 + 范围） |
| POST | `/plans/{id}/run` | `inspect:manage` | 立即执行，返回批次号 |
| POST | `/plans/{id}/toggle` | `inspect:manage` | 启停 |
| GET | `/runs`、`/runs/{runNo}` | `inspect:view` | 批次与详情（任务/报告/异常） |
| POST | `/runs/{runNo}/sync` | `inspect:view` | 回收报告（幂等，可重复） |
| GET | `/issues` | `inspect:view` | 异常项 |
| POST | `/issues/{id}/handle` | `inspect:handle` | 处置：`TICKET` 整改 / `ALERT` 转告警 |

### 实现要点

| 约束 | 落点 |
|---|---|
| 下发复用采集通道（FR-CE-04） | 经 Go 网关 `TaskDispatch.CreateTask`，`task_type=INSPECT`，不另建通道 |
| IR-06 统一入口 | 异常只有两个出口：整改走 `TicketIntakeService`（与告警转单同池），转告警走 `AlertQueryClient.ingest`（仍受收敛） |
| 报告可回溯 | 原文留在网关 `ce_collect_report`，本服务只存解析视图；解析失败判 FAIL 并写明原因，不静默当成功 |
| 阈值方向 | 模板 `direction=HIGH/LOW` 决定比较方向，禁止假定「越大越差」 |

## 自动化运维（P6，FR-OM-21~23）

### 接口（`/api/v1/automation`）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET/POST/PUT | `/scripts`、`/scripts/{id}` | `automation:view` / `automation:execute` | 脚本库（参数模板 + 风险级别） |
| POST | `/apply` | `automation:execute` | 申请执行；高危返回待审批单号且不执行 |
| GET | `/approvals` | `automation:view` | 审批单列表 |
| POST | `/approvals/{no}/decide` | `automation:approve` | 通过（立即执行）/ 驳回 |
| GET | `/executions` | `automation:view` | 执行记录（含审批单号） |
| POST | `/executions/sync` | `automation:view` | 回读网关任务终态 |

### IR-04 落地形态

1. 脚本带 `risk_level`，**哪些级别必须审批由 `zmonit.automation.approval-required-risks` 配置决定**（默认 `HIGH`）；
2. 高危先申请 → 审批通过 → 才下发；未通过时服务层直接拒绝；
3. 审批人不能是申请人（职责分离）；审批通过后仍校验执行人权限；
4. 低危免审批也生成 `AUTO-` 前缀的免审批单号，执行记录不出现空审批号；
5. 网关侧对 `SCRIPT` 任务校验 `params.approval_no` 非空，探针侧再兜一层。

## 拓扑发现回写（FR-CE-03）

接口 `/api/v1/discovery`（权限 `cmdb:view`）：`GET /batches`、`GET /batches/{batchNo}`、
`POST /apply`（从网关拉取最新报告回写）、`POST /apply-raw`（原文重放）。

比对结论分六类：`CREATED`（新增 AUTO 资产）/ `UPDATED`（逐字段回写）/ `UNCHANGED` /
`SUSPECT_OFFLINE`（只记录疑点，**不改资产状态**）/ `SKIPPED_LOCKED`（人工锁定字段跳过）/
`PARSE_ERROR`（保留原文片段）。

## 权限管理（FR-OM-27/28）

接口 `/api/v1/system`（权限 `system:manage`）：用户列表、角色列表与详情、权限字典、
设置用户角色、设置角色权限、设置角色数据范围。全部变更写审计 `GRANT_CHANGE`。

自锁防护三条：系统管理员权限不可清空；不能移除自己所属角色上的 `system:manage`；
授权变更必须留痕。

## 提交规范

提交信息按 `docs/agents/AGENTS-git.md` §三 九段模板（FR / 需求依据 / 变更内容 / 影响面 / 假设 / 测试 / 技术栈 / 回滚），示例见 `git log`。
