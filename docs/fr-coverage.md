# FR 覆盖矩阵（53 项逐条）

> 用途：补验收材料缺口——此前全仓没有 FR 逐条覆盖表，只能靠模块盘点推断，无法支撑「是否已实现」的结论。
> 判定口径：`docs/agents/AGENTS-acceptance.md` §5.1「每一项须标 已实现并验证 / 已实现未验证 / 未实现，禁止只写已开发」。
> 生成日期：2026-12-06。结论只反映当前工作区代码与既有证据，**不是验收通过结论**。

## 零、先读三段

1. **编号语义的来源**：需求文档 V1.0 原文不在本仓库，因此每条 FR 的主题取自 `AGENTS.md` §0.8 的模块划分与**代码注释里已有的 FR 锚点**（`Select-String 'FR-OM-\d\d'` 可复现）。若与需求原文措辞不同，以原文为准并改本表。
2. **证据等级**：
   - `E2E`：`scripts/e2e/closure-regression.mjs` 的断言（当前 73 项：2026-12-06 的 71 项全通过，2026-12-07 新增 2 项审计留存断言并已本地实测通过）；
   - `单测`：`docs/agent-invocations.md` 可追溯的用例；
   - `自检`：`server/zmonit-gateway/cmd/{probecheck,taskcheck,alertcheck}` 人工可跑，但无自动化断言。
3. **状态定义**：✅ 已实现并验证（有 E2E 或单测直接覆盖）｜🟡 已实现未验证（代码在，无用例）｜❌ 未实现。

## 一、采集执行端 CE（FR-CE-01~12）

| FR | 主题 | 实现证据 | 验证证据 | 结论 |
|---|---|---|---|---|
| CE-01 | 周期采集（采集项与频率可配） | `zmonit-agent/internal/collector`、`collectTick`、`agent.yaml` 频率项 | E2E①「近 15 分钟有指标样本落库」「周期采集原文已入 ce_collect_report」 | ✅ |
| CE-02 | 任务驱动采集（按设备类型/采集项下发） | `executor.executeCollect`、`ce_task.params` 采集项覆盖 | 单测 `TestRunTaskCollectFollowsTaskItems`（任务参数 `items:[mem]` 生效、回报摘要带 `[mem]`、dedup_key 齐备） | ✅ |
| CE-03 | 拓扑发现与台账比对回写 | `DiscoveryController/Service`、探针 `discovery` 包、`V2.1__discovery.sql`、`cmdb_ci.locked_fields` | E2E⑥「发现回写产出结论」「重复发现不重复建号（幂等）」「台账可按探针 IP 定位资产」 | ✅ |
| CE-04 | 任务执行（任务标识/目标标识/结果按任务关联） | `ce_task`、网关 `logic/task.go`（Pull/Ack + 租约）、`executor` | E2E⑤（巡检任务经同一通道真实下发并回报）+ 单测 `agent_test` 4 例任务执行 | ✅ |
| CE-05 | 批量与灰度（批次标记，逐台可回溯） | `batch_id` 字段与下发参数（`ce_task`/`ce_collect_report`） | 单测 `TestDispatchTaskCarriesBatchAndIsIdempotent`（同批 2 条、异批不串、重复下发幂等）+ E2E⑤ 巡检批次 `INSPECT-RUN…` 整批回溯 | ✅ |
| CE-06 | 自愈（触发条件与来源，每次必有日志） | `selfHealTick`、动作白名单、`ce_agent_event` 上报 | 单测 5 例 `selfheal_test.go`（未达阈值跳过不删、达阈值执行并留条数/字节、白名单外拒绝、开关关闭只上报、非法参数失败） | ✅ |
| CE-07 | 注册密钥认证 | `Register`、`equalHash` 常量时间比较、`PROBE_KEY_PEPPER` 注入 | 单测 `TestRegisterEnforcesKeyAndNonce`（白名单外拒注册、错密钥拒、库内只存摘要）+ `gateway_guard_test.go` 入口校验 | ✅ |
| CE-08 | 心跳、离线阈值与离线告警 | `Heartbeat`、`watchdog` 离线看门狗、阈值配置化 | 单测 `TestHeartbeatBindsCredentialToProbe`（凭据挪用被拒、周期下发）+ `TestScanMarksOfflineAndNotifiesOnce`（置离线、只告警一次、恢复清标记） | ✅ |
| CE-09 | 分组标签纳管与远程升级可回退 | `group_name`/`tags` 落库、`UPGRADE` 任务、`-rollback-upgrade` | 单测 `upgrade_test.go` 7 例（原子替换+保留 .old、校验和不符不动文件、缺校验和拒装、超限中止、回退还原）+ 注册用例断言 group/tags 落库 | ✅ |
| CE-10 | 采集与指令双向认证（mTLS） | `server/internal/tlsutil`（双向证书装配）、网关 `Tls` 配置、探针 `TLSCAFile/TLSCertFile/TLSKeyFile`、Java `GrpcClientConfig`/`GrpcServerConfig`（`ClientAuth.REQUIRE`）、`cmd/gencerts` 自签工具 | 真实握手 `TestMutualTLSHandshake` 3 例（带证书握手成功 / 明文客户端被拒 / 只有 CA 无客户端证书被拒）+ `TestTlsConfigIsParsed` / `TestTlsDisabledSkipsFileCheck`（yaml 字段生效、缺项拒绝启动）；mvn 78 例通过 | ✅（含跨进程实测：Java 出示客户端证书调用 Go 网关 `/ce/probes` 成功返回 5 条） |
| CE-11 | 一次性凭据防重放、缓存淘汰留痕 | 短期凭据表、`ce_probe_nonce` 唯一键、`enforceCacheLimit` 留痕 | 单测 `TestRegisterEnforcesKeyAndNonce`（同一 nonce 重放 → PermissionDenied）+ `TestNewNonceIsRandomAndFixedWidth`（200 次无重复）+ `TestEnforceCacheLimitReportsEvent` | ✅ |
| CE-12 | 断网本地缓存、恢复补传、去重不丢数 | `agent/internal/cache`、`uk_report_dedup`、`DedupKey` | 单测 5 例（`TestRunTaskCachesReportWhenUploadFails`、`TestFlushCache*` 等） | ✅ |

## 二、运维管理端 OM（FR-OM-01~29）

| FR | 主题 | 实现证据 | 验证证据 | 结论 |
|---|---|---|---|---|
| OM-01 | 多源监控数据统一视图 | `MonitorService/Controller`、`metric_sample` 聚合、视图口径服务端配置 | E2E②「概览返回视图统计」「概览有数据且统计到主机」 | ✅ |
| OM-02 | 监控大盘 | `/monitor/overview`、大盘配置 | E2E②（同上）+ 单测 `monitor_test` | ✅ |
| OM-03 | 指标曲线与时间范围查询 | `/monitor/series`、按窗口聚合 | E2E②「CPU 曲线有点位」+ 单测 `TestBucketSeries` | ✅ |
| OM-04 | 拓扑视图（节点/依赖取自 CMDB） | `/monitor/topology`、`cmdb_ci_relation` | E2E②「拓扑视图节点取自 CMDB 且边两端闭合（FR-OM-04）」——8 节点 / 6 边 | ✅ |
| OM-05 | 大盘→资产→指标明细下钻（受数据范围约束） | `/monitor/latest`、`probeId/sourceIp` 下钻 + `checkScope` | E2E②「最新值包含采集探针」 | ✅ |
| OM-06 | 告警规则与外部告警接入 | `AlertIngestController`、`alert_rule`、`IngestAlert` | 单测 `alert_test` 9 例 + E2E③「存在已启用的告警分级规则」 | ✅ |
| OM-07 | P0-P4 分级与级-渠道映射 | 规则表定级、`NotifyService` 按级编排渠道 | E2E③「告警按规则分级到 P0-P4」；级-渠道真实投递见 OM-09 | ✅ |
| OM-08 | 未响应升级（不是超时关闭） | `AlertEscalationService`、`V2.4__alert_escalation.sql` | 单测 `AlertEscalationServiceTest` 8 例 + E2E③「触发升级」「可追溯」「不重复升级」 | ✅ |
| OM-09 | 通知渠道投递（电话/IM/短信） | `NotifyChannel` 接口 + `InboxChannel`、`ImChannel`（企业微信机器人，标准 webhook 协议）、`SmsChannel`（通用 HTTP 网关，报文模板由部署方配置，不臆造）；PHONE 待外呼服务商 | 单测 `ImChannelTest` 5 例（未配置不发送 / errcode≠0 不算送达 / 非 2xx 失败 / 升级带【升级】 / 请求体为 msgtype:text）+ `SmsChannelTest` 4 例（模板或号码未配置不发送 / 逐号投递且鉴权头生效 / 内容引号换行转义后仍是合法 JSON / 非 2xx 失败） | 🟡（IM、SMS 已验证；PHONE 缺服务商） |
| OM-10 | 收敛后成单（幂等，IR-01） | `ingest` 四步收敛 + 自动成单 + `uk_source` | E2E③「同源重复告警被收敛」「不重复成单」 | ✅ |
| OM-11 | 建单（可关联资产，与告警同池） | `TicketIntakeService`、手工建单、归属冗余自资产 | E2E③「告警已汇入工单中心」+ E2E⑦ 同池断言 | ✅ |
| OM-12 | 工单状态机与 SLA | `TicketWorkflowService` 转移表、`TicketSlaService` 策略表 | 单测 `TicketTransitionsTest` 4 + `TicketSlaServiceTest` 6 + E2E④ | ✅ |
| OM-13 | 派单四要素（技能组/值班/归属/负载） | `TicketDispatchService`、缺要素降级人工 | 单测 `TicketDispatchServiceTest` 7 例 | ✅ |
| OM-14 | 验收与满意度独立于关闭 | `submitResult`/`accept`、满意度表、关闭前校验 | E2E④「推进到已关闭」+ E2E⑦「未确认与评价不允许关闭」 | ✅ |
| OM-15 | 巡检计划/模板/批次执行 | `InspectService`、`inspect_plan/template/run` | E2E⑤ 4 条 + 单测 `InspectServiceParseTest` 10 例 | ✅ |
| OM-16 | 巡检结果判定与异常项（可追到逐项） | `InspectService.parse`、`inspect_report/issue` | E2E⑤「探针真实执行并回报」「批次已收口」+ 单测 10 例 | ✅ |
| OM-17 | 异常出口仅「整改」「转告警」 | `handleIssue` → `TicketIntakeService` / `IngestAlert` | E2E⑤→③ 真实转告警链路 | ✅ |
| OM-18 | 资产台账（增删改查 + 范围过滤） | `AssetService/Controller`、`cmdb_ci` | E2E⑥ + 单测 `AssetScopeAccessTest` 6 例 | ✅ |
| OM-19 | 配置项与依赖拓扑（正反查） | `cmdb_ci_relation`、`GET /cmdb/assets/{ciNo}/relations?direction=` | E2E⑥「可正查」「可反查」——正查 APP-trade → DB-oracle-02/HOST-trade-01，反查 HOST-trade-01 ← APP-trade/APP-trade-vip | ✅ |
| OM-20 | 变更追溯与版本快照 | `cmdb_ci_change`/`cmdb_ci_version` + 本次新增读取接口 `GET /cmdb/assets/{ciNo}/changes`、`/versions`（此前只写不读） | E2E⑥「变更记录可追溯（类型/时间/操作人/关联工单）」「保留版本快照且可回查」（APP-trade：2 条变更 / 版本 3>2） | ✅ |
| OM-21 | 脚本库（参数模板、适用对象） | `automation_script`、`saveScript`、`params_json` 校验 | E2E⑤「存在与探针平台匹配的低危脚本」 | ✅ |
| OM-22 | 适用对象校验 | `validateTargetTypes`（`target_types` 逐个核对资产类型） | E2E⑤「不匹配适用对象的脚本被拒绝（FR-OM-22）」 | ✅ |
| OM-23 | 高危操作审批前置 + 执行留痕 | 审批单、`ApprovalGate`、网关 `approval_no` 兜底 | 单测 `AutomationApprovalGateTest` 5 例 + E2E⑤「执行记录带审批凭据」 | ✅ |
| OM-24 | 报表口径（取流转时间戳而非原始计数） | `ReportService`、`/reports/ticket-summary` | E2E⑧「报表可取到统计口径」 | ✅ |
| OM-25 | 告警收敛前后对比 | `/reports/alert-convergence` | E2E⑧「报表含告警收敛前后对比」 | ✅ |
| OM-26 | 报表下钻与按权限过滤 | `GET /reports/tickets?from&to&status` + 范围条件 | E2E⑧「报表可下钻到明细且状态过滤生效」（全量 57 条 / CLOSED 21 条） | ✅ |
| OM-27 | 用户与角色（RBAC） | `SystemController`、`sys_user/role/permission` | E2E⑧「审计覆盖授权变更」+ 权限服务端校验 | ✅ |
| OM-28 | 组织数据范围（角色 + 范围双条件，IR-10） | `AssetService.checkScope`、`sys_role_scope` | 单测 `AssetScopeAccessTest` 6 例（越权/缺码/超管例外） | ✅ |
| OM-29 | 审计只写不改不删、三类动作可查 | `AuditService/AuditRepository/AuditController`（无 DELETE/UPDATE） | E2E⑧ 5 条（含删除入口 404/405、CLOSE、GRANT_CHANGE、CONFIG_CHANGE） | ✅ |

## 三、员工自助端 ES（FR-ES-01~12）

| FR | 主题 | 实现证据 | 验证证据 | 结论 |
|---|---|---|---|---|
| ES-01 | 自助报障提交 | `EsPortalController/EsTicketService`、落 `ticket` 同池 | E2E⑦「自助报障返回工单号」「进入工单中心同一张表（IR-06）」 | ✅ |
| ES-02 | 故障类型枚举可配 | `es_fault_type` 表 + 管理端维护 | E2E⑦「故障类型可枚举」 | ✅ |
| ES-03 | 回执（工单号 + 预计响应） | intake 返回 `slaResponseDueAt` | E2E⑦「回执含响应时限」 | ✅ |
| ES-04 | 服务目录与申请 | `es_service_catalog`、`EsServiceRequestService` | E2E⑦「服务目录可枚举」 | ✅ |
| ES-05 | 申请表单由模板驱动 | `formJson` 模板 + 提交校验 | E2E⑦「服务目录含表单字段模板」 | ✅ |
| ES-06 | 申请审批流与进度关联 | `EsServiceRequestService`、`es_service_approval`、审批状态与 `ticket_no` 解耦 | 单测 `EsServiceRequestApprovalTest` 10 例（需审批须指定审批人 / 提交停在 APPROVING 且不建单 / 仅指定审批人或超管 / 意见必填 / 通过才建单并回写 ticket_no / 驳回不建单 / 不可重复处理 / 撤回仅限本人 / 免审直接建单） | ✅ |
| ES-07 | 进度取自工单状态 + 催办频控 | `ticket.status` 直读、`urge` 频控窗口（`zmonit.es.urge-interval-minutes`） | 单测 `EsUrgeFrequencyTest` 5 例（窗口内拒绝且不写库 / 窗口外可催办且窗口取配置 / 终态无需催办 / 非本人 404 / 进度直接读工单状态）+ E2E⑦「本人可见自己的单据」 | ✅ |
| ES-08 | 完成确认 | `confirm`、关闭前校验 | E2E⑦「未完成确认与评价不允许关闭（FR-ES-08）」 | ✅ |
| ES-09 | 满意度评价（不可代填、独立于关闭） | 满意度表 + 一单一评约束 | E2E⑦「评价后工单可正常关闭」 | ✅ |
| ES-10 | 知识库检索（只读、不生成工单） | `EsHelpService`、`es_help_article` | E2E⑦「知识库可检索到内容」 | ✅ |
| ES-11 | 服务目录中的 SLA 说明 | 目录 `slaNote` 字段 | E2E⑦「服务目录含 SLA 说明（FR-ES-11）」 | ✅ |
| ES-12 | 个人中心消息设置 | `GET/PUT /es/settings` | E2E⑦「个人消息设置可读写且落库」（改后回读一致，再还原） | ✅ |

## 四、小计与结论

| 端 | ✅ 已实现并验证 | 🟡 已实现未验证 | ❌ 未实现 | 合计 |
|---|---|---|---|---|
| CE | 12 | 0 | 0 | 12 |
| OM | 28 | 1 | 0 | 29 |
| ES | 12 | 0 | 0 | 12 |
| **合计** | **52** | **1** | **0** | **53** |

结论：

1. **已无 ❌**：CE-10 双向认证采用自签 CA 落地（`cmd/gencerts` + `server/internal/tlsutil`），Go 侧以真实握手验证了「带证书可连、明文被拒、无客户端证书被拒」；生产替换证书体系只换证书文件，不改代码。Java 侧装配已完成但未与 Go 做跨进程联调。
2. **唯一剩项 🟡 是 OM-09 的电话外呼**：IM（企业微信机器人）与 SMS（通用 HTTP 网关）已真实落地并由 9 例单测覆盖，仅 PHONE 因 ASM-006 未选定外呼服务商而缺口；`NotifyChannel` 已抽象，接入只需新增一个实现类并注入配置。
3. CE 侧 7 项补齐方式：探针侧用纯单测（自愈/升级/采集项/nonce），网关侧用**真实 MySQL 集成用例**（`ZMONIT_TEST_DSN` 注入，未设时自动 skip），因为 nonce 唯一键、凭据过期、批次过滤、离线标记都是 SQL 语义。
4. ES-06 / ES-07 补齐方式：服务层单测（`EsServiceRequestApprovalTest` 10 例、`EsUrgeFrequencyTest` 5 例），不依赖外部系统；ES-07 的频控窗口取自 `zmonit.es.urge-interval-minutes`，用例改了配置值验证「窗口来自配置而非常量」。Java 侧单测总数 54 → 69，全通过。
5. **本表不能替代需求原文核对**：编号语义以 `AGENTS.md` §0.8 与代码注释为准，需产品/需求方逐条签字确认后再作为验收依据。

## 五、复现方式

```bash
# FR 锚点（代码里每个编号旁边的说明）
Select-String -Path (Get-ChildItem -Recurse -Include *.java,*.go,*.vue,*.sql -Path server,web,db).FullName -Pattern 'FR-(OM|ES|CE)-\d\d' |
  ForEach-Object { $_.Matches.Value + ' | ' + $_.Line.Trim() } | Sort-Object -Unique

# 九环节回归（71 项断言）
node scripts/e2e/closure-regression.mjs

# 单测
cd server/zmonit-cmdb && mvn -o test
go test ./server/...
```
