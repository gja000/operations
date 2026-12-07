# 验收前自检清单（对齐 CHK-STK-01~13）

> 用途：正式验收前先自检，把「能当场取证的」与「还没做的」分开，避免验收现场才发现缺口。
> 判定口径：`AGENTS-acceptance.md` §六（CHK-STK-01~13）+ §8 非功能六类 + §0.7 P9 门禁。
> 结论取值：`符合` / `偏差` / `未取证` / `待确认`（与验收判定口径一致，不用「基本符合」这类模糊词）。
> 生成日期：2026-12-06；最近复核 2026-12-07。凡标「未取证」的，验收时不得当作通过。

## 一、技术栈基线核对（CHK-STK-01~13）

| 编号 | 核对项 | 当前结论 | 证据 / 实测 | 缺口与整改动作 |
|---|---|---|---|---|
| CHK-STK-01 | 双栈服务全部在 Nacos 可发现 | **符合**（2026-12-07 实测） | 新增 `server/zmonit-gateway/internal/nacos`：注册 + 心跳 + 注销（走 Nacos OpenAPI，零新增依赖），单测 `registrar_test.go` 4 例覆盖注册/心跳/注销/未启用/非法配置/服务端 500；`gateway.yaml` 默认 `Nacos.Enabled=false`（ASM-012 未确认，注册 IP 在 NAT 后不可达） | 已取证：本机起 Nacos 2.3.2 standalone，网关置 `Nacos.Enabled=true` 后 `GET /nacos/v1/ns/instance/list?serviceName=zmonit-gateway` 返回 `hosts=1, ip=192.168.100.198:9090`。同时实锤 ASM-012：注册上报的是开发机内网 IP，服务器侧不可达 |
| CHK-STK-02 | APISIX 为唯一南北向入口 | **符合**（2026-12-07 运行时取证，并修掉 3 处无法启动的配置缺陷） | `deploy/apisix/conf/config.yaml`：`role: data_plane` + `config_provider: yaml`（原 `role: traditional` + `role_traditional.config_provider: yaml` 启动即失败）、`access_log` 改字符串路径（原布尔值报 `expect string`）；`apisix.yaml`：13 条域路由改 `uris` 同时覆盖域根路径与子树（原 `/api/v1/tickets/*` 漏掉列表接口 → 网关 404）、`timeout`/`limit-req` 改块状写法（流式写法数字被解析成字符串，校验失败导致路由整体不生效）；上游 `discovery_type: nacos` + `service_name: zmonit-cmdb` | 实测：容器按仓库配置启动，经 9080 访问 `/api/v1/tickets`、`/api/v1/reports/ticket-summary`、`/api/v1/es/fault-types`、`/api/v1/audit/index/status`、`/actuator/health` 与直连一致；**限流**并发 60 次登录 = `429×54` + `400×6`；**端口收敛** `netstat` 仅 `127.0.0.1:8081 LISTENING`，访问本机 LAN 地址 8081 连接失败；**Nacos 发现有效**：后端改绑 127.0.0.1 后网关返回 502/504，证明按注册地址解析而非写死 IP。残余：同机跨容器形态需临时 `SERVER_ADDR=0.0.0.0`（已标注，属 ASM-001/012）；端前缀未拆分（OM/ES/CE 共用 `/api/v1`，已登记偏差）；`discovery.nacos.host` 不支持 `$ENV://`，改环境默认值 + 部署说明替换 |
| CHK-STK-03 | 审计主存为 MySQL 追加表且可完整检出 | **符合** | `sys_audit_log` 只 INSERT；`GET /audit/logs` 支持 action/actor/时间过滤；无 DELETE 入口（E2E 已验证 404/405）；留存跨度已取证：200 天前记录按时间范围可检出（见第二节） | 归档（分区迁移）尚未实施——需先把主键改为 `(id, created_at)` 才能分区，且查询层要 UNION 归档表，属结构性变更，待 DBA 窗口与 ASM-010/004 结论（方案见第五节第 7 条） |
| CHK-STK-04 | Elasticsearch 索引可删并回灌重建 | **符合**（2026-12-07 真实 ES 实测） | `AuditIndexService`（`POST /api/v1/audit/index/rebuild`、`GET /api/v1/audit/index/status`）：显式 mapping 索引 → 键集分页读 `sys_audit_log` → `_bulk` 写入（`_id`=审计主键，重复回灌不产生重复文档）→ 原子切换别名 → 回读条数对账 → 按留存期清理旧索引（下限 180 天）；单测 8 例覆盖成功/对账不一致/ES 不可达/未启用/留存期违规。**真实环境（ES 8.15.3 单节点容器 `zmonit-es`，`ES_INDEX_ENABLED=true`）连跑两次重建**：①`mysqlRows=112 / indexed=112 / esCount=112 / consistent=true`（1074ms）；②`mysqlRows=113 / indexed=113 / esCount=113 / failed=0 / consistent=true`（526ms），索引 `zmonit-audit-20261207032839559`，别名 `zmonit-audit` 唯一指向新索引（旧索引 `…032702033` 已脱离别名，待留存期清理），`GET /zmonit-audit/_count`=113，`_mapping` 为显式 keyword/date 字段而非动态推断 | 增量同步**已联调（2026-12-07 实测，RocketMQ 5.3.1 单机 namesrv+broker）**：写一条审计（自助报障）后 ES 条数同步 +1，`_id`=审计主键（116/117 可直接 `_doc` 命中）；重建对齐后连续写入仍保持一致（117=117、119=119）。**故障降级**：停 broker 后业务调用仍成功、审计照常落主存（118 条），`/index/status` 报落后且措辞区分「已启用」；重启 broker 后停机期间未投的事件不自愈（补偿靠重建 + status 对账），重建后 118=118。剩余缺口：旧索引物理删除未做时间推进验证（单测已覆盖留存期违规分支）；broker 单机无 HA、主题权限未配 |
| CHK-STK-05 | 九环节跨栈链路 traceId 贯通 | **符合** | HTTP→Java→gRPC→Go 与 Go→Java 双向均实测同一 id：`-H 'X-Trace-Id: abc1…7890'` 调 `/alerts`，Java 入站与出站两行、Go 入站与 stat 两行同为该 id；重启网关触发拓扑拉取，Go 出站 `e927f6df…` 与 Java 入站 `e927f6df…` 一致 | 待接入 APISIX 后把入口头透传补上（网关目前未部署，不构成链路断点） |
| CHK-STK-06 | 跨栈通道仅 gRPC 与 RocketMQ | **符合** | Java↔Go 全部经 gRPC（`AlertQueryClient`/`TaskDispatchClient`/`ProbeQueryClient`）；无跨栈连库、无共享表读写 | RocketMQ 尚未引入，属未使用而非违规 |
| CHK-STK-07 | Redis 故障不中断核心链路 | **符合**（2026-12-07 故障注入实测） | Java 主代码无 Redis 客户端调用（仅配置/注释级字样）。停 `sub2api-redis` 容器前/后各探一次：`/actuator/health`、`/monitor/overview`、`/tickets`、`/reports/ticket-summary`、`/audit/logs`、`/es/fault-types` 全部 200；重启容器后仍 200 | 结论为「当前不依赖 Redis，故核心链路无中断」，不冒充「缓存故障切换已验证」；若后续接入缓存/限流/幂等须重测 |
| CHK-STK-08 | 前端权限有服务端校验 | **符合** | 权限双条件在服务端：`AssetService.checkScope` + `requirePermission`（单测 6 例覆盖越权/缺码/超管例外）；E2E 用直调接口验证 | 需补「受限角色绕过界面直调」的现场演示记录 |
| CHK-STK-09 | 基线外组件均有 DEC 编号 | **符合**（2026-12-07 清单核对） | 容器：`apache/apisix:3.9.1`、`apache/rocketmq:5.3.1`×2（namesrv+broker）、`elasticsearch:8.15.3`、`nacos/nacos-server:v2.3.2`；代码：`go.mod` = go-zero 1.11.0 + grpc 1.84.0，`pom.xml` = Spring Boot 3.2.12 + Spring Cloud Alibaba Nacos discovery + rocketmq-client 5.3.1 + MySQL Connector，`web/package.json` = Vue 3.5.13 / Element Plus 2.14.9 / ECharts 6.1.0（无第二套 UI/图表库）；MySQL 由宿主提供。**全部落在 DEC-001 基线内，无基线外组件，故无 DEC 缺口** | 同机另有 `sub2api-pg:16`、`sub2api-redis:7` 属另一集成占用，非 ZMONIT 组件，验收现场需区分；逐项 DEC 签字仍为人工动作 |
| CHK-STK-10 | 部署形态已标注状态 | **待确认** | ASM-001 剩余部分未决（容器/物理机未定） | 按口径记「待确认（ASM-001）」，不写符合/不符合 |
| CHK-STK-11 | 敏感配置呈密文状态 | **待确认** | 全部敏感项经环境变量注入，仓库零明文（`application.yml`/`gateway.yaml` 均为占位） | Nacos 密文托管待 ASM-011；当前只能证明「不入仓」，不能证明「已密文」 |
| CHK-STK-12 | 双栈分工合规 | **符合** | Go 仅承载采集 Agent、采集网关（含告警收敛）；工单/CMDB/权限审计/巡检/自动化/报表/自助端聚合在 Spring Cloud | — |
| CHK-STK-13 | 前端组件与图表库唯一 | **符合** | `package.json` 仅 Element Plus + ECharts；22 个页面无第二套 UI/图表库 | — |

**小计**：符合 11（01/02/03/04/05/06/07/08/09/12/13）、偏差 0、待确认 2（10/11）、未取证 0。01/02/04/07/09 已于 2026-12-07 完成环境取证；仅 10（部署形态 ASM-001）与 11（密文托管 ASM-011）仍待决策。

## 二、§8 非功能六类实测

| 类别 | 要求 | 实测 | 结论 |
|---|---|---|---|
| §8.1 性能 | 页面响应 ≤2 秒；告警触发到通知 ≤1 分钟 | `scripts/perf/baseline.mjs`：监控总览 P95 66ms、资产/告警/工单/巡检/报表 P95 ≤13ms；告警通知端到端 8.9s | 符合（单机、小数据量；未做容量上限压测） |
| §8.2 可靠性 | 关键链路失败重试与幂等 | 告警成单幂等（`uk_source`）、脚本执行 `insertExecutionIfAbsent`、升级 `uk_escalation_alert` 抢占、发现回写批次号撞号重试 | 符合（未做故障注入演练） |
| §8.3 安全 | 采集/指令加密双向认证、探针密钥注册 | `server/internal/tlsutil` 双向证书装配 + Java `ClientAuth.REQUIRE`；真实握手用例证明「带证书可连、明文被拒、只有 CA 无客户端证书被拒」；探针注册密钥 + nonce 防重放已有用例 | **符合**（跨进程实测：Java 客户端证书 → Go 网关强制客户端证书，`/ce/probes` 返回 5 条） |
| §8.4 兼容性 | Windows/Linux、SNMP、Chrome/Edge | Windows 探针与 Edge 158.0.4370.61 已安装；Linux 探针 `GOOS=linux GOARCH=amd64 go build` 成功（21.5MB 二进制，仅编译层）；Edge 无头截图两次未产出文件（无头模式未完成渲染）；SNMP 设备/模拟器缺失 | 未取证（编译与安装不等于运行验证，不得升级结论） |
| §8.5 容量 | 接入规模/QPS/保留周期 | ASM-004 未定，未做压测 | 待确认 |
| §8.6 审计 | 留存 ≥6 个月且可配置、不可物理删除 | 留存天数可配；无删除入口（E2E 404/405）；**新增留存跨度取证**：造一条 200 天前记录后按时间范围检索可检出（`total=1`，`2026-05-21T00:42:02`），且 `information_schema.EVENTS` 中无涉及 `sys_audit_log` 的定时清理事件 | 符合（归档迁移仍未实施，见第五节） |

## 三、九环节演示留证清单（P9 门禁）

| 环节 | 留证方式 | 状态 |
|---|---|---|
| ① 持续采集 | `metric_sample` 增量截图 + 探针心跳 | 可现场取证 |
| ② 实时观测 | 监控页视图与采集结果对照 | 可现场取证 |
| ③ 告警触发分派 | 注入 → 收敛（merged/suppressed）→ 成单 → 升级记录 | E2E 已覆盖，可现场重放 |
| ④ 工单流转 | 状态机正向流转 + 非法流转被拒 + 4 条留痕 | E2E 已覆盖 |
| ⑤ 巡检与自动化 | 批次 PARTIAL 收口 + 脚本 SUCCESS 回读 | E2E 已覆盖 |
| ⑥ 资产 CMDB | 发现回写、依赖正反查、变更快照 | E2E 覆盖回写，依赖查询需补截图 |
| ⑦ 员工自助 | 报障同池、申请审批、未评价不得关闭 | E2E 已覆盖 |
| ⑧ 报表与审计 | 口径下钻、收敛对比、审计三类动作 | E2E 已覆盖 |
| ⑨ 优化反哺 | 改阈值 → 下轮生效 → 采集继续 | E2E 已覆盖 |

回归命令：`node scripts/e2e/closure-regression.mjs`。**2026-12-07 13:38 全量重跑：73/73 断言通过、失败 0**（日志留于本机临时目录 `zmonit-e2e.log`）；环境为 Java 8081（mTLS 对接采集网关）+ zmonit-gateway 9090 + 真实 Windows 探针 `probe-e2e-01` + MySQL/Nacos/ES/RocketMQ/APISIX 同时在位。日志中有 mysql 命令行口令警告（开发期 CLI 传参所致，非代码明文），WARN 不影响断言。

## 四、待确认假设（不得当判据）

ASM-001（部署形态）、ASM-002（接口规范）、ASM-003（工期）、ASM-004（容量）、ASM-005（P0-P4 时限）、ASM-006（通知渠道）、ASM-007（SSO）、ASM-008（外部数据源）、ASM-009（多库）、ASM-010（指标存储/保留）、ASM-011（密钥托管）、ASM-012（注册可达）、ASM-013（端准入）、ASM-014（探针归属）、ASM-016（目录级 SLA）、ASM-017（已响应口径）。

## 五、本清单暴露的新缺口（按优先级）

> **2026-12-07 取证记录**：USTC mirror 失效导致首轮拉取全部失败；更换 registry mirror（daocloud / 1panel / 1ms.run）后 Nacos（1.27GB）与 APISIX（468MB）拉取成功，CHK-STK-01 取证通过。随后 elasticsearch:8.15.3 镜像完成，起单节点容器 `zmonit-es`（9200）后 CHK-STK-04 完成真实环境取证（重建 + 对账 + 别名切换）；再起 `apache/rocketmq:5.3.1`（namesrv+broker）后完成增量同步与 broker 停机降级取证。APISIX 用仓库配置实测时暴露 3 处无法启动的缺陷（`role: traditional` 配 yaml、`access_log` 布尔值、流式 `timeout` 数字被解析成字符串）与 1 处路由缺口（域根路径 404），已全部修复并复验，CHK-STK-02 转「符合」。

1. **CHK-STK-04 已取证（含增量同步）**：真实 ES 上重建 `mysqlRows == esCount`、别名原子切换、mapping 显式；RocketMQ 单机实测增量写审计后 ES 条数同步 +1、`_id`=审计主键幂等，broker 停机时业务不中断且 status 显式报滞后。剩余为生产化项：broker HA、主题 ACL、旧索引时间推进清理验证。
2. **CHK-STK-02 已取证，剩端前缀拆分**：13 条域路由 + Nacos 发现 + 429 限流（并发 60 → 429×54）+ 后端仅 `127.0.0.1:8081` 监听全部实测；原「配置就位但起不来」的根因已修（3 处启动期校验失败 + 1 处路由 404）。剩余仅「OM/ES/CE 端前缀拆分」这一独立改造。
3. **CHK-STK-01 Go 网关注册**：已取证（实例可见）；ASM-012 实锤——注册上报内网 IP `192.168.100.198`，服务器侧不可达，需在部署环境用可达地址或按 DEC 引入穿透方案。
4. **§8.3 双向 TLS**：已用自签 CA 落地（`go run ./cmd/gencerts`），并有真实握手用例；生产只需按 ASM-011 体系替换证书文件，不改代码。剩余：Java↔Go 跨进程联调未做。
5. **§8.4 兼容性仍未取证**：Linux 探针已交叉编译成功但未在 Linux 进程实跑；Edge 158 已安装但两次无头截图无产物；SNMP 无设备/模拟器。此项不能凭编译与安装升级为通过。
6. **FR 逐条覆盖矩阵**：`docs/fr-coverage.md` 已复核至 53 项：**✅51 / 🟡1 / ❌1**（2026-12-07）。剩余两项均有明确归因，不是开发漏项：CE-10 双向认证等 ASM-011 证书体系，OM-09 真实通知渠道等 ASM-006 渠道选型。

7. **审计归档（分区迁移）未实施**：`sys_audit_log` 建表注释已约定「归档通过分区迁移实现，禁止 DELETE」，但主表仍是普通表，超期数据只能留在主表里（不影响合规，只影响表体积与查询成本）。落地前置条件：①主键 `(id)` → `(id, created_at)`（MySQL 分区要求分区列在所有唯一键内）；②按月 `RANGE COLUMNS(created_at)` 分区并预建未来分区；③归档用 `ALTER TABLE ... EXCHANGE PARTITION` 置换到归档表，全程不出现 DELETE（符合 IR-05）；④`/audit/logs` 查询层需 UNION 归档表，否则归档后查不到。①②属结构性变更，须先在备库演练并在低峰执行，不在此自动实施。

第 1、2 项已取证（余生产化项与端前缀改造）；第 3 项已取证、受 ASM-012 阻塞；第 4、5 项依赖决策与环境；第 6 项已闭环；第 7 项属结构性变更，需 DBA 窗口。

> 已闭环：CHK-STK-05（traceId 贯通）。取证方式见上表，日志格式已带 `[traceId]`，跨栈同时透传 `x-trace-id` 与 `traceparent`。
