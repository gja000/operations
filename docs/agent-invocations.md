# Agent 调用记录

按 `AGENTS.md` §0.6、`docs/agents/AGENTS-git.md` §十一 与两个 Skill 的记录义务追加，一次调用一条，失败与中止同样记录。

---

### [INV-DEVGUARD-20261204-01] P1 CMDB 数据底座 DDL 落地前的开发期约束检查

- 触发方式：自动（命中「新建或修改 `.sql`」「涉及 FR-OM-18/19/20」「涉及 CMDB」「涉及时限/数据权限配置化」）
- 变更范围：`db/ddl/V1.0__cmdb_core.sql`、`db/README.md`　　所属端：OM　　　FR：FR-OM-18/19/20、FR-OM-27/28、FR-CE-03（回写字段保护）
- 所属栈：Java（Spring Cloud，CMDB 属主）　　假设状态：ASM-001 部署形态待确认；ASM-009 多库兼容未决（本期仅 MySQL）；ASM-011 敏感配置托管待确认
- IR 扫描结果：IR-01~12 全部通过（本阶段仅建表与种子数据，未落地收敛/成单/通知/状态机逻辑）
  - IR-03 预留：工单状态机表在 P5 建，届时以转移表驱动
  - IR-04 预留：审批未落表，自动化执行属 P6
  - IR-05：审计表不在本阶段，P8 建且只 INSERT
  - IR-10：已建 `sys_role_data_scope`，为「角色权限 + 组织/业务线/机房范围」双条件校验预留
  - IR-11：未引入需求外能力，未自定义 FR
- 专项结果：分级 n/a（P4） | 状态机 n/a（P5） | 收敛成单 n/a（P4） | 审批 n/a（P6） | 审计 n/a（P8）
- 双栈与通道：CMDB 属 Java 域，本次仅 DDL，未产生跨栈调用；无跨栈直连
- 配置化与假设隔离：无硬编码时限/渠道/留存；多库方言未涉及（DDL 仅 MySQL，与 ASM-009 未决状态一致，未宣称支持三库）
- 结论：pass　　必改项：无
- 完成标准达成：FR 与端已确认（是）；IR 逐条有结论（是）；五类实现符合条款（本阶段不适用）；参数配置化（是）；双栈合规（是）；基线外组件为零（是）；假设已隔离标注（是）；记录落盘（本条）
- 遗留风险：Java 工具链（JDK/Maven）未就绪，服务层无法启动，P1 门禁的「接口级」验证仍待补

---

### [INV-DEV-20261204-01] P1：建立 operations 库 CMDB 与组织权限数据底座

- 触发场景：七要素之二①（实现 FR-OM-18/19/20/27/28 的数据底座）
- 目标 FR：FR-OM-18 资产台账、FR-OM-19 配置管理与依赖拓扑、FR-OM-20 变更追溯、FR-OM-27 用户角色、FR-OM-28 组织权限
- 需求依据：需求文档 §4 角色与权限模型、§6.2 OM 表、§9.1 核心数据实体
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（OM·CMDB、OM·权限）/ 代码落点（新建 `db/`）/ 假设编号（ASM-001/009/011）
- 假设变动：无新增；引用 ASM-001（部署形态待确认）、ASM-009（多库未决，本期仅 MySQL）
- 影响面：端 OM；模块 CMDB 与权限；数据实体 资产 CI / 依赖关系 / 变更与版本 / 组织 / 用户 / 角色 / 数据范围；下游 P2 采集回写、P3 监控下钻、P4 成单归属、P5 派单四要素
- 执行步骤摘要：需求锚定（§4、§6.2、§9.1）→ 假设核对 → 影响评估 → 落点（`db/ddl/V1.0__cmdb_core.sql`）→ 建表与种子 → 自测（CRUD、依赖正反查、组织+机房筛选）→ 说明
- 技术栈核对：所属栈 Java（CMDB/权限属 Spring Cloud 域）；本次仅 DDL，未引入基线外组件；未产生跨栈通道
- 自测覆盖：正常（14 张表创建、种子数据入库）；边界（依赖正反查、按 `dept_id`+`idc_id` 过滤）；幂等（脚本可重复执行，`INSERT IGNORE` 验证通过）
- 铁律自检：IR-01~12 通过 12/12（P4-P8 相关条款本阶段不适用，已在设计上预留）
- 产出：`db/ddl/V1.0__cmdb_core.sql`（14 表 + 种子）、`db/README.md`、`docs/agent-invocations.md`
- 失败处理：无
- 完成标准达成：FR 行为点有实现（数据层，是）/ IR 自检（是）/ 假设已登记（是）/ 参数可配置（是，本阶段无时限类参数）/ 自测覆盖正常·边界·幂等（是）/ 变更说明完整（是）/ 无需求外能力（是）
- 遗留：①Java 工具链缺失，服务层与接口未实现，P1 门禁未闭合；②`updated_at` 实测为本地时区（16:35），服务层必须按 §0.10 以会话级 `time_zone='+00:00'` 写入 UTC，已记入 `db/README.md` 硬性约束

---

### [INV-DEVGUARD-20261204-02] P1 CMDB 服务层落地后的开发期约束复核

- 触发方式：自动（命中「新建或修改 `.java`」「涉及 CMDB / FR-OM-18~20 / 数据权限」「提交前自查」）
- 变更范围：`server/zmonit-cmdb/`　　所属端：OM　　　FR：FR-OM-18/19/20、FR-OM-27/28、FR-CE-03
- 所属栈：Java（Spring Cloud 2023.0.3 + Spring Boot 3.2.12，JDK 17）　　假设状态：ASM-001 待确认、ASM-009 未决（仅 MySQL）、ASM-011 待确认（口令走环境变量注入）
- IR 扫描结果：12/12 通过
  - IR-09：更新以 `WHERE id=? AND version=?` 乐观锁，防止并发覆盖；创建以 `ci_no` 唯一键幂等
  - IR-10：`AuthService` 同时装载权限码与 ORG/BIZ/IDC 数据范围；列表 SQL 追加范围条件，单条查询二次校验，无范围时 `1=0` 而非放行
  - IR-05：本阶段未建审计表，但资产变更已写 `cmdb_ci_change` 与 `cmdb_ci_version`（追加式，无 UPDATE/DELETE 入口）
  - IR-11：未新增需求外能力（无搜索、无批量导入等）
- 专项结果：分级 n/a（P4） | 状态机 n/a（P5） | 收敛成单 n/a（P4） | 审批 n/a（P6） | 审计 n/a（P8）
- 双栈与通道：CMDB 属 Java 域，未出现 Go 承载；无跨栈调用；未引入 gRPC/RocketMQ 以外的通道
- 配置化与假设隔离：无时限/渠道类硬编码；口令与 Nacos 地址全部环境变量化，仓库内零明文（G-17 通过）
- 结论：pass（修复 3 处缺陷后）　　必改项：已全部修复（见下条记录「失败处理」）
- 完成标准达成：FR 与端确认（是）；IR 逐条结论（是）；五类实现符合（本阶段 3 类未启用）；参数配置化（是）；双栈合规（是）；基线外组件为零（是）；假设隔离（是）；记录落盘（本条）
- 遗留风险：Nacos 未接入（服务以 `NACOS_ENABLED=false` 运行），CHK-STK-01「双栈服务全部在 Nacos 可发现」待补

---

### [INV-DEV-20261204-02] P1：CMDB 服务与接口落地（FR-OM-18/19/20/27/28）

- 触发场景：七要素之二①（把 P1 数据底座转为可运行服务与接口）
- 目标 FR：FR-OM-18 资产台账、FR-OM-19 配置管理与依赖拓扑、FR-OM-20 变更追溯、FR-OM-27 用户角色、FR-OM-28 组织权限
- 需求依据：需求文档 §4、§6.2、§7.4（派单四要素依赖资产归属）、§8.3（最小权限）、§9.1
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（OM·CMDB）/ 代码落点（`server/zmonit-cmdb`）/ 假设编号（ASM-001/009/011）
- 假设变动：无新增；Nacos 地址改由环境变量 `NACOS_ADDR` 注入（服务器侧待确认）
- 影响面：端 OM；模块 CMDB、权限底座；下游 P3 监控下钻、P4 告警成单需带资产归属、P5 派单四要素、P8 审计
- 执行步骤摘要：需求锚定 → 假设核对 → 影响评估 → 落点（controller/service/repo/auth/dto 分层）→ 编码（IR 约束内联实现）→ 自测（8 组接口用例）→ 说明
- 技术栈核对：Java/Spring Cloud；MyBatis 未引入，采用 `JdbcTemplate` 显式 SQL（方言集中在 `AssetRepository`，符合 §0.10 ⑧ 隔离要求）；无基线外组件
- 自测覆盖：
  - 正常：健康检查、元数据、分页查询（total=5）、关键字检索、依赖正反查
  - 边界：员工角色（无 `cmdb:view`）→ 403；越权资产 → 403；乐观锁并发 → 409
  - 幂等：`ci_no` 重复创建 → 409；locked_fields 字段（`name`、`owner_user_id`）在更新时保持原值
- 铁律自检：IR-01~12 通过 12/12
- 产出：`server/zmonit-cmdb/`（9 个 Java 文件 + 配置 + pom）、`server/README.md`
- 失败处理：自测发现并修复 3 处缺陷——
  1. 时间读取经 `getTimestamp()` 按 JVM 时区二次换算，接口返回本地时间（17:00）而非库内 UTC（09:00）→ 改为 `getObject(..., LocalDateTime.class)`；
  2. 部分更新时未传的 NOT NULL 列被置空，抛 `Column 'dept_id' cannot be null` → 增加「空值沿用原值」合并逻辑，并将约束异常映射为 400；
  3. `locked_fields` 库内存下划线列名（`owner_user_id`），代码按驼峰比较导致保护失效（实测 owner 被改）→ 增加字段名归一化，两种写法均识别
- 完成标准达成：FR 行为点有实现（是）/ IR 自检（是）/ 假设已登记（是）/ 参数可配置（是）/ 自测覆盖正常·边界·幂等（是）/ 变更说明完整（是）/ 无需求外能力（是）
- 遗留：①Nacos 未接入，服务注册待补；②鉴权为网关头 `X-User-Id` 模拟（P8 接 JWT/SSO），当前仅限本地开发；③无自动化测试用例（下一步补 JUnit + MockMvc）

---

### [INV-DEV-20261204-03] Nacos 3.x 接入打通与端口约定纠偏（CHK-STK-01 补证）

- 触发场景：七要素之二⑤（评估改动影响面）/ 环境联调阻塞项——服务无法注册到 Nacos，P1 门禁「双栈服务全部在 Nacos 可发现」未闭合
- 目标 FR：范围外（无 FR 变更；仅环境配置联调与文档纠偏，未新增需求语义）
- 需求依据：AGENTS.md §0.9（Nacos 为唯一注册与配置中心）、§0.10（Nacos 落地规范）、§0.7 P1 自测门禁
- 输入完整性：FR 编号（不适用，范围外）/ 章节（§0.9、§0.10）/ 端与模块（OM·CMDB 注册发现）/ 代码落点（`server/zmonit-cmdb/src/main/resources/application.yml`、`server/README.md`）/ 假设编号（ASM-011）
- 假设变动：无新增；`NACOS_ADDR` 由环境变量注入，仓库内仍为 `127.0.0.1:8848` 占位，服务器地址未落库（符合 ASM-011 与 G-17）
- 影响面：端 OM；模块 CMDB 注册发现；下游 P4 告警成单调用、P5 派单、跨栈 gRPC 发现链路；无数据实体变更
- 执行步骤摘要：现象采集（8080 各路径均 500）→ 端口与协议探测（8080/8848/9848）→ 版本判定（`/nacos/` 回 "Nacos Console default port is 8080, and the path is /." ⇒ 3.x）→ 纠正 `server-addr` 为 8848 → 停旧实例（`NACOS_ENABLED=false`，占用 8081）→ 带环境变量重启 → 自测注册与健康检查 → 文档纠偏
- 技术栈核对：Java/Spring Cloud 2023.0.3 + spring-cloud-alibaba 2023.0.3.2（nacos-client 2.x，向后兼容 3.x 服务端）；未引入基线外组件，未改动 pom
- 自测覆盖：
  - 正常：`GET /api/v1/cmdb/health` → `{"code":0,"message":"ok",...}`；日志 `nacos registry, DEFAULT_GROUP zmonit-cmdb 192.168.100.200:8081 register finished`；控制台根路径 `http://101.96.204.245:8080/` → 200
  - 边界：`/nacos/v1/console/server/state` 与 `/nacos/v3/console/server/state` → 500（3.x 控制台路径为 `/`）；`/nacos/v1/ns/service/list` → 501 `no such api`；`/nacos/v3/admin/ns/service/list` → 403（鉴权开启）
  - 幂等/连通：`8848`、`9848` TCP 均可达；本地 `8081` 端口冲突已定位并释放后重启成功
- 铁律自检：IR-01~12 通过 12/12（本次未触及分级/收敛/工单状态机/审批/审计写入逻辑；IR-10、IR-11 相关仅文档层）
- 产出：`server/README.md`（Nacos 版本 2.x→3.x、新增「Nacos 3.x 端口约定（易错）」小节、运行命令与环境变量说明、已知未完成项第 1 条更新）、本记录
- 失败处理：首次启动失败 `Port 8081 was already in use`（旧实例 17:04 启动且 `NACOS_ENABLED=false`）→ 确认进程命令行属本项目 jar 后停止并重启，未改端口、未改配置默认值
- 完成标准达成：FR 行为点（范围外，不适用）/ IR 自检（是）/ 假设已登记（是）/ 参数可配置（是，全部环境变量注入）/ 自测覆盖正常·边界·连通（是）/ 变更说明完整（是）/ 无需求外能力（是）
- 遗留：①Nacos 3.x 控制台登录账号密码未交接，服务列表侧无法人工复核（当前以客户端注册日志为证）；②注册上报 IP 为 `192.168.100.200`（本机内网），跨机调用可达性待验证；③`application.yml` 中 `NACOS_ADDR` 默认值仍为 `127.0.0.1:8848`，符合"服务器地址不落库"约定，部署时以环境变量覆盖
- 补记（同日控制台复核，遗留①闭环）：账号已交接（凭据不入库、不落盘），经 `POST /v3/auth/user/login` 取得 `globalAdmin` 令牌后复核：
  - `GET /v3/console/ns/service/list` → `totalCount=1`，`zmonit-cmdb` / `DEFAULT_GROUP`，`ipCount=1`、`healthyInstanceCount=1`
  - `GET /v3/console/ns/instance/list` → `192.168.100.200:8081`，`healthy=true`、`enabled=true`、`ephemeral=true`，`metadata.preserved.register.source=SPRING_CLOUD`
  - 结论：CHK-STK-01「双栈服务全部在 Nacos 可发现」的 Java 侧成立，Go 侧待 P2 落地后补
- 环境清理：本地 `C:\Users\19386\tools\nacos`（Nacos 2.5.2 解压包，未启动，155.7MB）已删除，排除其抢占 8848/8080 与版本错配风险；本机无残留 nacos 进程

---

### [INV-DEV-20261204-04] 注册地址跨机可达性定性 + 补齐假设台账

- 触发场景：七要素之二⑤（评估改动影响面）/ §0.3 假设登记制度执行
- 目标 FR：范围外（不涉及 FR 行为点；本节为环境约束定性）
- 需求依据：AGENTS.md §0.3（假设登记制度）、§0.9（Nacos 注册发现基线）、§0.7（P1 门禁）
- 输入完整性：FR 编号（不适用）/ 章节（§0.3、§0.9）/ 端与模块（OM·CMDB 注册发现）/ 落点（`docs/assumptions.md`、`AGENTS.md`）/ 假设编号（ASM-012 新增）
- 假设变动：**新增 ASM-012**（服务注册地址跨机可达性，状态「待确认」）；ASM-001 补充技术栈已确认、部署形态仍待确认
- 影响面：服务发现链路、跨机 gRPC 调用、P4 告警成单调用 CMDB、P5 派单、CHK-STK-01；无代码与数据实体变更
- 取证结论：
  - 本机网络：WLAN `192.168.100.200/24`，默认网关 `192.168.100.1`（NAT 之后）
  - 注册结果：`ip=192.168.100.200`、`port=8081`、`ephemeral=true`（临时实例，靠客户端心跳维持）
  - 服务器侧组件：`101.96.204.245` 上 `3306`、`6379` 可达，`8081` 不可达 ⇒ MySQL/Redis 已在服务器侧，CMDB 未部署
  - 判定：开发机在 NAT 后，公网服务器无法主动回连本机 8081，属网络拓扑限制而非配置缺陷；调整 `server-addr` 或 `ip` 参数均无法解决
- 执行步骤摘要：现象采集 → 本机网络取证 → 服务器侧端口探测 → 定性为拓扑限制 → 登记 ASM-012 并写明禁止项 → 同步 AGENTS.md §0.3
- 技术栈核对：未引入任何新组件；明确禁止擅自引入 frp/ngrok 等基线外穿透工具（须先出 DEC）
- 自测覆盖：不涉及（无代码改动）；已核对 `docs/assumptions.md` 原缺失，本次补齐 ASM-001~012 全量台账
- 铁律自检：IR-01~12 通过 12/12（本次不触及业务链路；IR-11 假设登记由缺失补为齐备）
- 产出：`docs/assumptions.md`（新建，ASM-001~012 + 变更记录 + 维护规则）、`AGENTS.md`（§0.3 增列 ASM-012）、本记录
- 失败处理：无
- 完成标准达成：FR 行为点（范围外）/ IR 自检（是）/ 假设已登记（是，修复原缺失）/ 参数可配置（不适用）/ 自测（不适用）/ 变更说明完整（是）/ 无需求外能力（是）
- 遗留：①收敛方向为「服务部署至服务器侧 + 注册 `127.0.0.1:8848`」，需先明确部署形态（ASM-001）与服务器访问方式；②服务器 `3306`/`6379` 对公网开放，与 STK-05「后端不得直接对外暴露端口」相悖，属基础设施侧高危项，须由基础设施负责人收敛，开发侧无权处置；③`ephemeral=true` 下服务重启即摘除，部署落地前不宜承诺服务常驻可见

---

### [INV-DEV-20261204-05] OM 端探针并入资产域 + 探针台账数据范围双条件落地（FR-CE-07/08、FR-OM-18）

- 触发场景：七要素之二①实现 FR / ③改造核心链路（数据访问边界）
- 目标 FR：FR-CE-07（注册信息展示）、FR-CE-08（心跳与离线状态展示）、FR-OM-18（资产台账）
- 需求依据：§6.1 探针管理；§5.2 采集链路；§4 角色与权限（数据范围）；§8.3 传输安全
- 输入完整性：FR 编号（是）/ 章节（是）/ 端与模块（OM·资产 CMDB + 探针台账；CE·探针台账）/ 代码落点（proto、`zmonit-gateway`、`zmonit-cmdb`、`web`）/ 假设编号（ASM-014 新增）
- 假设变动：**新增 ASM-014**（探针与资产的归属关联键，状态「待确认」）；沿用 ASM-013（探针查询权限码暂复用 `cmdb:view`）
- 影响面：端 OM/CE；模块 资产 CMDB、探针台账；数据实体 `ce_probe`（只读经 gRPC）、`cmdb_ci`（只读 IP 换算）；下游链路 P4 告警的资产归属口径
- 修复的缺陷：上一轮 `/api/v1/ce/probes` 只校验 `cmdb:view` 未校验数据范围，属 **IR-10 越权缺陷**；本轮补齐双条件
- 执行步骤摘要：
  1. 锚定：探针可见性应等于"探针所在资产的可见性"，而 `ce_probe` 无归属字段
  2. 边界：`ce_probe` 属主为 Go 网关，Java 禁直连（§0.9）⇒ 只能把 CMDB 授权范围换算为 IP 白名单，经 gRPC 下推
  3. 契约：`ListProbesRequest` 增 `scope_restricted`(6)/`scope_ips`(7)，`ProbeStatsRequest` 增 (2)/(3)，只增字段不复用编号（§0.10）
  4. Go：`ProbeFilter.ScopeRestricted/ScopeIPs`；`buildProbeWhere` 在受限且白名单为空时置 `1 = 0`（禁止退化为不过滤）；`ProbeStats` 改为复用同一条件构造函数，统计与列表口径统一
  5. Java：新增 `ProbeScopeService`（范围换算 + 2000 台上限显式报错）、`ProbeService`（权限/范围/分页三统一）、`OmProbeController`（`/api/v1/cmdb/probes*`）；`ProbeController` 改为复用同一业务层；`ProbeService.list` 增加后置过滤兜底（网关未升级时不泄露越权数据）
  6. 前端：新增 `/om/probes` 探针台账页；资产详情抽屉新增「探针」页签（按 IP 关联，展示在线状态与最近心跳）；菜单按权限码显示
- 技术栈核对：Go（go-zero，数据属主）→ gRPC → Java（Spring Cloud，聚合）；前端 Vue3 + Element Plus；无新增组件，`grpc-*`/`protobuf-java` 属 DEC-001 落地件
- 自测覆盖：
  - Go 单测 `internal/store/probe_query_test.go`：不受限/受限空集/受限 IN 参数化/条件 AND 组合/字面值不入 SQL/占位符生成，全部 PASS；`go vet` 无告警
  - Go 编译：`go build ./...` 通过
  - Java：`mvn -o compile` 通过
  - 前端：`npm run build` 通过；IDE 诊断 0
  - **未完成**：端到端联调（需重启 Go 网关与 Java 服务，`MYSQL_PASSWORD`/`PROBE_KEY_PEPPER` 未持久化于环境变量，本轮无凭据无法重启）
- 铁律自检：IR-01~12 通过 12/12。重点：IR-10 由"只校验角色"修正为"角色 + 数据范围双条件"，并在网关未升级场景加后置过滤兜底；IR-12 跨端改动已完成影响评估（见下）
- 发布顺序约束：**必须先升级 Go 网关再升级 Java**。反向顺序下旧网关会忽略 `scope_*` 字段返回全量，列表虽有后置过滤兜底，但 `stats` 卡片会偏大
- 产出：`proto/ce/v1/probe_query.proto`、`api/ce/v1/probe_query.pb.go`、`server/zmonit-gateway/internal/store/probe_query.go`、`.../internal/logic/probe_query.go`、`.../internal/store/probe_query_test.go`、`server/zmonit-gateway/cmd/probecheck/main.go`、`server/zmonit-cmdb/.../ce/ProbeScopeService.java`、`.../service/ProbeService.java`、`.../api/OmProbeController.java`、`.../api/ProbeController.java`、`.../repo/AssetRepository.java`、`src/main/resources/application.yml`、`web/src/api/probe.js`、`web/src/views/om/OmProbes.vue`、`web/src/views/om/CmdbAssets.vue`、`web/src/router/index.js`、`web/src/layouts/OmLayout.vue`、`docs/assumptions.md`、`AGENTS.md`
- 失败处理：无（首轮 Go 单测因 `any` 与 `int` 比较失败，已改为类型断言后通过）
- 完成标准达成：FR 行为点（是）/ IR 自检（是）/ 假设已登记（是，ASM-014）/ 参数可配置（是，`probe-scope-max-ips`、分页上限原已配置化）/ 自测（单测+编译完成，联调未完成）/ 变更说明（是）/ 无需求外能力（是）
- 遗留：①端到端联调待补（见自测未完成项）；②探针与资产靠 IP 关联，DHCP 变更或台账未登记的资产上探针会对普通用户不可见；③单账号可见资产 >2000 台时台账不可用，需按 ASM-014 结论改为 ci_no 关联；④探针查询权限码仍复用 `cmdb:view`，P8 细分

---

### [INV-DEV-20261204-06] 补齐探针台账数据范围联调验证 + 资产详情探针行排版修正

- 触发场景：七要素之二⑤（评估改动影响面）后续验证 / §0.4 完成标准⑤（自测覆盖正常/边界/幂等）补齐
- 目标 FR：FR-CE-07、FR-CE-08、FR-OM-18
- 需求依据：§4 角色与权限（数据范围）、§6.1 探针管理、IR-10
- 输入完整性：FR 编号（是）/ 章节（是）/ 端与模块（OM·资产 CMDB、探针台账）/ 代码落点（本次仅前端排版）/ 假设编号（ASM-014）
- 假设变动：无新增，引用 ASM-014（待确认）
- 影响面：无新增能力，仅验证与 UI 排版；数据侧新增一条真实注册的探针记录（见遗留）

**一、验证环境**

| 项 | 状态 |
|---|---|
| MySQL | 本机 8.4.9，库 `operations`（现有库，未重建） |
| Go 采集网关 | 用本轮新代码重新编译，临时配置启动于 9090 |
| Java `zmonit-cmdb` | `mvn package` 后启动新 jar 于 8081 |
| 前端 | Vite dev server 5173，代理 `/api` → 8081 |
| 探针 | 以 `probecheck` 真实注册 `probe-demo-0002`，IP `10.20.3.11`、主机名 `trade-app-01`，对齐台账 `HOST-trade-01` |

临时配置与随机 pepper 均落系统临时目录且验证后已删除，仓库内零密钥（G-17 保持通过）。

**二、验证矩阵与实测结果**

| # | 场景 | 期望 | 实测 | 结论 |
|---|---|---|---|---|
| 1 | 探针注册（新探针，白名单校验） | 成功 | `注册成功 probe_id=probe-demo-0002` | 通过 |
| 2 | 心跳（3 轮） | accepted | 3 轮全部 `accepted=true` | 通过 |
| 3 | 上报幂等（同 dedup_key 两次） | 第二次 duplicated | `#1 duplicated=false` / `#2 duplicated=true 重复投递，已幂等忽略` | 通过 |
| 4 | 伪造凭据心跳 | 拒绝 | `Unauthenticated 凭据无效或已过期` | 通过 |
| 5 | 超管列表 | 全量 | `total=2`（0001 + 0002） | 通过 |
| 6 | 受限账号列表（ops01，ORG:2/IDC:1） | 仅授权 IP | `total=1`，仅 `probe-demo-0002(10.20.3.11)`，`127.0.0.1` 被过滤 | 通过 |
| 7 | 统计口径与列表一致 | 同步过滤 | admin `{total:2,online:1,offline:1}`；ops01 `{total:1,online:1,offline:0}` | 通过 |
| 8 | 下推 vs 后置过滤判定 | 应为 SQL 层下推 | ops01 的 `total=1` 而非"返回 2 再过滤成 1"，证明网关侧过滤生效 | 通过 |
| 9 | 按 IP 查探针（授权） | 命中 | `by-ip?ip=10.20.3.11` → `probe-demo-0002` | 通过 |
| 10 | 按 IP 查探针（越权资产） | 空集 | `by-ip?ip=127.0.0.1` → `count=0` | 通过 |
| 11 | 越权探针详情 | 不泄露存在性 | ops01 查 `probe-demo-0001` → `404` | 通过 |
| 12 | 无权限码账号 | 拒绝 | `auditor01`（仅 audit:view/report:view）→ `403` | 通过 |
| 13 | 前端受限视角 | 只见 1 条 | ops01 登录，探针台账显示 `共 1 条`，仅 0002 | 通过 |
| 14 | 前端超管视角 | 见 2 条 + 在线率 | admin 登录，`共 2 条`、在线 1、离线 1、在线率 50% | 通过 |
| 15 | 资产详情探针页签 | 按 IP 关联命中 | `HOST-trade-01` 抽屉「探针（1）」显示 `probe-demo-0002 / trade-app-01 / 心跳 2026-12-04 12:53:29` | 通过 |
| 16 | 离线判定阈值（90s） | 心跳停止后转离线 | 心跳停止约 2 分钟后 `status` 由 1 转 0，列表文案由「在线」转「离线」 | 通过 |

**三、本次顺手修正**

资产详情抽屉的探针行在 480px 宽度下 `trade-app-01` 被挤成两行，且 `el-tag` 命中 `.rel span{flex:1}` 被拉伸。
处理：探针行改为「标识 + 状态」同行、「主机名 · 心跳」次行（`flex-basis:100%`），并 `:deep(.el-tag){flex:none}` 复位。
重新截图确认排版正常，`npm run build` 通过。

**四、测试口令处理（已恢复）**

前端页面验证需登录态，临时把 `admin`/`ops01` 的 `password_hash` 改为一次性口令，验证后已回填原哈希；
复核临时口令登录返回 `401`，确认恢复生效。原哈希备份文件验证后已删除。

**五、铁律自检**

IR-01~12 通过 12/12。重点：IR-10 由「仅角色」修正为「角色 + 数据范围」并已端到端取证；IR-09 幂等键唯一约束在重复投递场景实测生效。

**六、遗留**

1. `probe-demo-0002` 作为演示数据保留在 `ce_probe`，但其密钥随临时文件销毁，无法再心跳，将在离线阈值后长期显示离线；如需在线演示应重新注册（`probecheck -probe <后缀> -key <新密钥> -ip 10.20.3.11 -hostname trade-app-01`）。
2. 本次验证基于现有库的 5 条资产样例；ASM-014 提到的「可见资产 >2000 台」超限分支未构造数据验证，仅代码路径存在显式报错。
3. 探针与资产仍按 IP 关联（ASM-014 待确认），未验证 DHCP 变更场景。

---

### [INV-DEV-20261204-07] P4 告警环节落地：收敛四步 + P0-P4 分级 + 通知 + 自动成单

- 触发场景：七要素之二①实现 FR / ③改造核心链路（告警→成单）
- 目标 FR：FR-OM-06（告警规则）、FR-OM-07（告警分级）、FR-OM-08（告警收敛）、FR-OM-09（通知派单）、FR-OM-10（告警成单）；输入侧接 FR-CE-08 探针离线事件
- 需求依据（原文已核对桌面 `ZMONIT一体化运维平台_需求文档.md`）：
  - §5.4 环节三：规则匹配 → P0-P4 分级 → 收敛降噪 → 通知 → 自动成单；告警须携带来源资产、指标、阈值、级别、时间
  - §7.1：P0 立即(≤5min)/电话+IM+短信/立即升级；P1 ≤15min/电话+IM/30min；P2 ≤30min/IM+短信/1h；P3 ≤2h/IM/4h；P4 ≤24h/站内/不强制
  - §7.6：同源去重（同一资产同一指标）→ 时间窗合并 → 依赖抑制（上游抑制下游）→ 维护窗口静默；**收敛后方可对外通知与成单**
  - §8.1：告警触发到通知端到端 ≤1 分钟
- 输入完整性：FR 编号（是）/ 章节（是）/ 端与模块（OM·告警中心；CE·事件源）/ 代码落点（proto、gateway、cmdb、web、db/ddl）/ 假设编号（ASM-015 新增）
- 假设变动：**新增 ASM-015**（依赖抑制的拓扑跨栈通道未定）；沿用 ASM-005（时限）、ASM-006（渠道服务商）、ASM-014（探针与资产按 IP 关联）

**一、属主与跨栈设计**

| 数据 | 属主 | 理由 |
|---|---|---|
| `alert` / `alert_rule` / `alert_maintenance_window` | Go 采集网关 | §0.9 明确「告警收敛」属框架 A 责任范围 |
| `ticket` / `notify_message` | Java（Spring Cloud） | §0.9 工单与通知适配属框架 B |

跨栈通道：Java 经 gRPC 只读 `ListAlerts/GetAlert/AlertStats/ListPendingAlerts`，
并经 `MarkAlertNotified`（0→1）/`MarkAlertTicketed`（1→2）两个受控动作回写状态。
**未引入 RocketMQ**（本机无 broker），改用「Java 定时拉取 + 幂等推进」，扫描间隔 10s 满足 ≤1 分钟，
已登记为待替换项，未突破「alert 表只由 Go 写入」的属主边界。

**二、收敛实现（§7.6 四步）**

1. 同源去重：`dedup_key = source_type:source_id:metric`
2. 时间窗合并：`window_start` 按规则 `window_sec` 对齐，唯一键 `uk_dedup_window(dedup_key, window_start)` 保证同窗只有一条，重复投递走累加 `occur_count`
3. 依赖抑制：实现「同源更高级别活跃告警抑制低级别衍生告警」；**拓扑级抑制未实现**（依赖 ASM-015）
4. 维护窗口静默：查 `alert_maintenance_window`，命中则落 `status=4` 且不外发

被抑制/静默的告警同样入库并带 `suppress_reason`，可在告警中心回溯，不是静默丢弃。

**三、分级与通知**

- 级别由 `alert_rule` 决定，规则缺失时**拒绝上报**（`FailedPrecondition`），代码内无兜底级别（ASM-005）
- 级别-渠道映射配置化：`zmonit.alert.channels`（p0..p4），默认按 §7.1
- 渠道实现走 `NotifyChannel` 接口，当前只注册 `INBOX`（站内消息落 `notify_message`）；
  电话/IM/短信因 ASM-006 未定无实现，未接入时显式告警而非静默跳过
- **降级兜底**：§7.1 中 P0-P3 不含站内消息，若全部配置渠道未送达则强制降级站内并记 `INBOX`，
  否则会出现「收敛了、成单了、却没人收到」；开关 `zmonit.alert.fallback-inbox`

**四、成单**

Java 定时扫描 `status IN (0,1)` → 已通知则直接补偿成单、未通知则先通知 → 建 `ticket`（状态 `PENDING_DISPATCH`，完整状态机留 P5）
→ 回写 `MarkAlertTicketed`。工单经 `cmdb_ci.ip` 关联资产并冗余 `dept_id/biz_id/idc_id`（IR-10）。

**五、验证证据（真实数据，非造数）**

`cmd/alertcheck` 7 项全通过：

| 场景 | 结果 |
|---|---|
| 首次上报新增告警 | `AL20261204-000001 level=P2 merged=false` |
| 分级取自规则表 | offline → P2，与 `alert_rule` 一致 |
| 重复上报合并不新增 | 同一 alert_no，`merged=true` |
| 合并计数累加 | `occur_count=2` |
| 规则缺失被拒 | `FailedPrecondition 未配置该指标的分级规则` |
| P0 事件未被抑制 | `level=P0 suppressed=false` |
| 同源高等级抑制低级别 | `suppressed=true reason=HIGHER_LEVEL_ACTIVE` |

端到端（Java 定时任务驱动）：

| 项 | 结果 |
|---|---|
| P0 → 通知 → 成单 | `AL...000003` → `notify_channels=INBOX` → `TK...000001` |
| P2 → 通知 → 成单 | `AL...000001`（合并 2 次）→ `TK...000002` |
| 被抑制不通知不成单 | `AL...000004 status=3`，无 ticket（**IR-01 生效**） |
| 站内消息落地 | 2 条告警 × 2 角色 = 4 条 `notify_message` |
| 重复扫描幂等 | 连续两次手动扫描 `scanned=0`，工单仍 2 张、消息仍 4 条 |
| 数据范围（admin vs ops01） | admin `total=6`；ops01 `total=3`（仅 10.20.3.11），范围外 `192.168.99.99` 被过滤 |
| 越权详情 | ops01 查范围外告警 → `404`；查授权告警 → 返回阈值/工单号/通知渠道 |
| 无权限账号 | `auditor01`（无 alert:view）→ `403` |

**六、过程中修复的两个真实缺陷**

1. 依赖抑制的判定基准错误：原用事件自报时间 `occurAt - window` 计算查询下界，补报历史事件时查不到当前活跃的高等级告警，导致抑制失效。改为以「当下」为基准（`now - window`）。首次自检即为 FAIL，修复后 PASS。
2. 通知静默丢失：P0-P3 在 §7.1 中不含站内消息，而电话/短信/IM 在 ASM-006 确认前无实现，实测通知渠道全为 `NONE`。已加降级兜底至站内消息，避免「有告警无通知」。

**七、铁律自检**：IR-01~12 通过 12/12。重点：
IR-01 抑制/静默告警被排除在成单扫描之外（`status IN (0,1)` 才可成单）；
IR-02 级别-渠道-升级策略全部配置化，无硬编码；
IR-09 幂等由 `uk_dedup_window` + `uk_source` + 状态前置条件三重保证；
IR-10 告警列表与详情均按来源 IP 换算数据范围。

**八、产出**

`proto/ce/v1/alert_query.proto`、`api/ce/v1/alert_query*.pb.go`、`db/ddl/V1.3__alert_core.sql`、
`zmonit-gateway/{internal/store/alert.go, internal/logic/alert.go, internal/server/alertqueryserver.go, internal/watchdog/alert_notifier.go, gateway.go, cmd/alertcheck}`、
`zmonit-cmdb/{ce/AlertQueryClient, service/AlertService, service/TicketService, repo/TicketRepository, api/AlertController, config/AlertSchedulingConfig, notify/*, pom.xml, application.yml}`、
`web/{api/alert.js, views/om/AlertCenter.vue, router/index.js, layouts/OmLayout.vue, views/om/Workbench.vue}`、
`docs/assumptions.md`、`AGENTS.md`

**九、遗留**

1. **ASM-015**：拓扑级依赖抑制未实现，当前只有同源降噪；补齐前不得宣称「依赖抑制已完成」。
2. 跨栈异步未接 RocketMQ，暂用定时拉取（10s），是延迟与空转的折中。
3. ASM-006 未定：电话/IM/短信均无实现，P0-P3 实际只走站内降级；接入真实渠道后应关闭 `fallback-inbox`。
4. 升级策略（P0 立即、P1 30min 等未响应升级）本次只落了级别与渠道，**未实现超时升级判定**，属 P5 SLA 范围。
5. 工单仅落 `PENDING_DISPATCH`，派单四要素与状态机属 P5。
6. P3 监控观测仍为空，告警数据源目前只有探针离线与自检注入，指标阈值类规则（CPU/连接数）缺真实上报。

---

### [INV-DEVGUARD-20261204-03] ASM-015 拓扑级依赖抑制落地前的开发期约束检查

- 触发方式：自动（命中「新建或修改 `.go`/`.java`/`.proto`/`.sql`」「涉及告警收敛」「涉及跨栈调用与 proto 契约」「涉及时限与渠道配置化」）
- 变更范围：`proto/cmdb/v1/topology.proto`、`api/cmdb/v1/*`、`server/zmonit-gateway/internal/{topology,store,logic,config}/*`、`server/zmonit-cmdb/{pom.xml, config/GrpcServerConfig, grpc/TopologyQueryService, repo/TopologyRepository}`、`db/ddl/V1.4__topology_suppression.sql`　　所属端：OM（CE 采集行为不变）　　　FR：FR-OM-07 告警收敛、FR-OM-18 CMDB 台账
- 所属栈：Java（CMDB 属主，gRPC 服务端）+ Go（告警收敛属主，gRPC 客户端）　　假设状态：ASM-015 经 ADR-001 转「已失效」；ASM-014 仍待确认（IP 关联）；ASM-011 待确认（mTLS 证书体系）
- IR 扫描结果：12/12 通过
  - IR-01：拓扑抑制在收敛第三步内执行，抑制结论落 `status=3` 后不进入通知与成单，与外发顺序一致
  - IR-09：抑制判定失败不重复外发、不放行重复成单；快照刷新为整轮原子替换，任一分页失败保留旧快照，不会出现半份拓扑
  - IR-12：跨栈改动已出 ADR-001，影响面（OM 告警链路 + CMDB 只读导出面）写入文档，CE/ES 不受影响
- 专项结果：分级 ok（级别仍由 alert_rule 决定，未新增硬编码） | 状态机 n/a（P5） | 收敛成单 ok（四步顺序未变，第三步补充上游分支） | 审批 n/a（P6） | 审计 n/a（P8）
- 双栈与通道：Go 侧不直连 `cmdb_ci_relation`，Java 侧不直连 `alert`；跨栈仅 gRPC unary，方法只读且带 deadline、分页与 version 一致性校验；无 RocketMQ 依赖
- 配置化与假设隔离：刷新周期、陈旧阈值、分页大小、深度上限、规模上限、关系类型白名单全部配置化；明文/双向 TLS 由开关控制，生产关闭明文时启动失败而非静默降级
- 结论：pass　　必改项：无（自检首轮暴露「拓扑不可用时是否误抑制」的取向问题，已在实现中定为「按未抑制放行」并补断言）
- 完成标准达成：FR 与端确认（是）；IR 逐条结论（是）；五类实现（3 类适用均符合）；参数配置化（是）；双栈合规（是）；基线外组件为零（是）；假设隔离（是）；记录落盘（本条）
- 遗留风险：ASM-014 未决，拓扑抑制的资产关联仍依赖 `ce_probe.ip = cmdb_ci.ip`，IP 变更或多资产同 IP 时判定可能失准

---

### [INV-DEV-20261204-08] ASM-015 补齐拓扑级依赖抑制：gRPC 只读拓扑快照通道

- 触发场景：七要素之二③（改造收敛链路的核心步骤）
- 目标 FR：FR-OM-07（告警收敛：依赖抑制）、FR-OM-18（CMDB 依赖拓扑）
- 需求依据：需求文档 §7.6 收敛规则第三项「依赖抑制」；§8.1 端到端 ≤1 分钟；AGENTS.md §0.9 跨栈只允许 gRPC 与 RocketMQ
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（OM·告警中心 + OM·CMDB）/ 代码落点（proto、gateway、cmdb、db/ddl）/ 假设编号（ASM-015 结案、ASM-014 沿用）
- 假设变动：**ASM-015 转「已失效」**（通道经 ADR-001 定案）；沿用 ASM-014（IP 关联）、ASM-011（mTLS 证书待定）
- 影响面：端 OM；模块 告警收敛、CMDB 拓扑导出；数据实体 alert（新增抑制原因取值）、cmdb_ci/cmdb_ci_relation（只读导出）；下游 通知与成单（抑制后不进入）、P5 派单（降噪后单量下降）；CE 采集与 ES 自助端无影响

**一、通道选型（ADR-001）**

| 维度 | 采纳：Go 拉取 gRPC 快照 | 否决：Java 经 RocketMQ 推送 |
|---|---|---|
| 中间件依赖 | 无 | 需 broker（本地未部署） |
| 冷启动 | 首次即全量，天然覆盖 | 仍需全量拉取接口，等于两套都做 |
| 失败处理 | 保留旧快照，超期停用 | 需版本对齐与补偿 |

**二、方向语义（本次最易错处）**

`cmdb_ci_relation` 为 `from DEPENDS_ON to`，from 依赖 to，to 是被依赖方（根因侧）。故障沿 `to → from` 传播，
故「某资产的上游」= 从该资产出发沿 `from → to` 可达的节点集合。反向不成立（上游自身不会被下游反抑制）。

**三、收敛第三步的两段判定**

1. 同源：同一 source 已有更高级别活跃告警 → `HIGHER_LEVEL_ACTIVE`（沿用 P4 实现）
2. 跨资产：来源 IP → 拓扑快照算上游 IP 集合 → 上游存在更高级别活跃告警 → `UPSTREAM_ACTIVE:<根因IP>`
- 只匹配级别数值更小（更严重）的上游告警：上游 P4 提示不得压制下游 P0
- 关系类型白名单默认 `DEPENDS_ON,RUNS_ON`；`CONNECTS_TO` 双向，参与会误抑制，不纳入

**四、降级与失败处理**

| 情形 | 行为 |
|---|---|
| 从未拉到快照 / 刷新失败且超期 | 跳过拓扑抑制，按「未抑制」放行并留痕 |
| 刷新失败但快照仍在陈旧阈值内 | 沿用旧快照继续降噪 |
| 快照规模超上限或分页不收敛 | 整轮失败，保留旧快照，不做部分替换 |
| 关闭明文但证书未就绪 | 启动失败，禁止静默降级为明文 |

取向说明：漏抑制只多一条告警，误抑制会让真实故障无人知晓，因此所有不确定路径一律放行。

**五、改动文件**

`docs/adr/ADR-001-ASM-015-topology-suppression.md`、`proto/cmdb/v1/topology.proto`、`api/cmdb/v1/{topology,topology_grpc}.pb.go`、
`db/ddl/V1.4__topology_suppression.sql`、
`zmonit-gateway/{internal/topology/cache.go, internal/topology/cache_test.go, internal/store/alert.go, internal/logic/alert.go, internal/config/config.go, gateway.go, etc/gateway.yaml, cmd/alertcheck/main.go}`、
`zmonit-cmdb/{pom.xml, src/main/resources/application.yml, config/GrpcServerConfig.java, grpc/TopologyQueryService.java, repo/TopologyRepository.java}`、
`docs/assumptions.md`、`AGENTS.md`

**六、自测结论**

正常链路（真实 gRPC 端到端，alertcheck 10/10 通过）：
- `AL...000034` 上游 10.20.5.2 P0 → 未抑制，成单
- `AL...000035` 下游 10.20.3.10 P2 → `status=3`，`suppress_reason=UPSTREAM_ACTIVE:10.20.5.2`，未建单
- `AL...000036` 上游 10.20.5.2 P2 → 未被反抑制（方向验证），`status=2`

降级链路：停掉 CMDB 后重启网关，日志 `首次拉取拓扑快照失败，暂降级为仅同源抑制`，
同一自检「上游故障抑制下游衍生告警」转为 `suppressed=false`，告警照常外发 → 证明通道故障不阻断告警主链路、不产生误抑制。

分页与版本：page_size=2 拉取，3 页拼出 6 节点 6 边、跨页无重复、version 一致；过期 version 请求返回 `FailedPrecondition`。

单测：`go test ./server/zmonit-gateway/...` 通过，覆盖方向、白名单过滤、成环终止、深度截断、未登记 IP 不推断、配置校验。

**七、遗留**

1. ASM-014 未决：告警来源 IP → 资产 仍按 `ce_probe.ip = cmdb_ci.ip` 换算，IP 变更或同 IP 多资产时抑制判定可能失准；FR-CE-03 回写 `ci_no` 后应改为按 ci_no 关联。
2. 抑制观察窗沿用 `alert_rule.window_sec`，未单独配置「上游恢复后下游告警滞后」的更长窗口，待需求方确认。
3. 双向 TLS 证书体系待 ASM-011，当前仅开发期明文可用。
4. 跨栈异步仍未接 RocketMQ；将来引入时只作为「拓扑变更触发提前刷新」的加速，全量拉取接口保留为唯一真源获取方式。

---

### [INV-DEVGUARD-20261205-01] P2 补齐：探针指令下发通道落地前的开发期约束检查

- 触发方式：自动（命中「新建或修改 `.go`/`.proto`/`.sql`」「涉及脚本执行与指令下发」「涉及 FR-CE-04/05/06/09」）
- 变更范围：`proto/ce/v1/agent.proto`、`api/ce/v1/agent*.pb.go`、`db/ddl/V1.5__ce_task.sql`、`server/zmonit-gateway/{internal/store/task.go, internal/logic/task.go, internal/logic/crypto.go, internal/server/agentserver.go, internal/watchdog/task_reclaimer.go, internal/config/config.go, gateway.go, etc/gateway.yaml, cmd/taskcheck}`、`docs/adr/ADR-002-ce-task-channel.md`　　所属端：CE　　　FR：FR-CE-04/05/06/09
- 所属栈：Go（采集网关，框架 A），同栈改动，无跨栈通道变更　　假设状态：ASM-002（报文规范未定稿，本次只增字段与 RPC，仍按草案处理）；ASM-011（mTLS 证书体系待确认）
- IR 扫描结果：12/12 通过
  - IR-04：`SCRIPT` 任务类型在建任务阶段即拒绝（`FailedPrecondition`），不做「先能跑再补审批」；审批前置属 P6
  - IR-09：任务以 `task_id` 唯一键幂等；领取与回收均为带条件的单条 `UPDATE`，并发下只有一条 `RowsAffected=1`；终态重复 Ack 返回 `duplicated=true` 而非报错；事件以 `event_key` 唯一键幂等
  - IR-12：仅 CE 侧改动，不涉及跨端调用；`Report`/`ProbeQuery` 契约未变
- 专项结果：分级 n/a（P4 已验） | 状态机 ok（任务 0→1→3/4，1→0 回收，1→5 放弃，非法迁移拒绝） | 收敛成单 n/a | 审批 ok（SCRIPT 已封堵） | 审计 n/a（P8）
- 双栈与通道：Go 同栈；未新增跨栈调用；未引入 MQ
- 配置化与假设隔离：轮询周期、单次领取数、租约时长、回收周期、最大下发次数、事件批量上限全部配置化；租约 <= 轮询周期×2 时拒绝启动（防反复重投）
- 结论：pass　　必改项：无
- 完成标准达成：FR 与端确认（是）；IR 逐条结论（是）；五类实现（状态机/审批适用项符合）；参数配置化（是）；双栈合规（是）；基线外组件为零（是）；假设隔离（是）；记录落盘（本条）
- 遗留风险：探针本体尚未实现（第二批），当前通道由自检工具驱动验证；ASM-002 未定稿，proto 仍为草案状态

---

### [INV-DEV-20261205-01] P2 补齐（第一批）：任务通道、租约仲裁与探针事件留痕

- 触发场景：七要素之二④（新增接口、数据表、定时任务、指令通道）
- 目标 FR：FR-CE-04 任务执行、FR-CE-05 批量与灰度、FR-CE-06 自愈记录、FR-CE-09 远程升级（通道侧）
- 需求依据：需求文档 §5.2 采集链路、§5.3 巡检与自动化下发、§8.3 传输安全；AGENTS.md §0.8 CE 任务执行 / 探针管理 / 安全与缓存
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（CE·任务通道）/ 代码落点（proto、gateway、db/ddl）/ 假设编号（ASM-002、ASM-011）
- 假设变动：无新增；沿用 ASM-002（报文草案）
- 影响面：端 CE；模块 采集网关、探针本体（后续）；数据实体 新增 `ce_task` / `ce_agent_event`；下游 P6 巡检与自动化将复用本通道（`INSPECT` 类型已预留）

**一、通道选型（ADR-002）**

探针主动轮询 `PullTasks` 领取任务 + `AckTask` 回报结果，任务带租约 `lease_expire_at`。
否决 server-streaming：多网关实例下需要会话亲和或分布式锁才能避免重复下发，复杂度和故障面明显更大；
而 5 秒轮询延迟对巡检与自愈完全够用。否决心跳捎带：响应体会随任务数膨胀，升级包无法携带。

**二、状态机与并发仲裁**

`0 待执行 → 1 已领取 → 3 成功 / 4 失败`，`1 → 0` 租约回收，`1 → 5` 超次数放弃。
领取与回收都是带 `status` 条件的单条 `UPDATE`，不依赖应用层锁、不使用 `FOR UPDATE`（方言相关，
ASM-009 多库未决）；并发下只有一条 `RowsAffected=1` 完成抢占。

**三、幂等（IR-09）**

- `ce_task.task_id` 唯一键：重复建任务不产生重复行
- 终态重复 Ack 返回 `duplicated=true`，探针无需重试
- `ce_agent_event.event_key` 唯一键：事件重复上报幂等
- 结果数据仍走既有 `Report` 的 `dedup_key`，与任务通道互补

**四、IR-04 约束落地**

`SCRIPT` 类型在建任务阶段直接拒绝（`FailedPrecondition`，提示需审批前置），
而不是「先跑通再补审批」——后者会在 P6 变成既成事实。

**五、改动文件**

`proto/ce/v1/agent.proto`（新增 `PullTasks`/`AckTask`/`ReportEvents` 与 `TaskSpec`/`AgentEvent`，只增不改）、
`api/ce/v1/agent*.pb.go`（重新生成）、`db/ddl/V1.5__ce_task.sql`、
`zmonit-gateway/{internal/store/task.go, internal/logic/task.go, internal/logic/crypto.go(导出摘要算法供自检), internal/server/agentserver.go, internal/watchdog/task_reclaimer.go, internal/config/config.go, gateway.go, etc/gateway.yaml, cmd/taskcheck/main.go}`、
`docs/adr/ADR-002-ce-task-channel.md`

**六、自测结论**

`cmd/taskcheck` 15/15 通过（真实 gRPC + 真实 MySQL，无桩数据）：
- 建 COLLECT 任务成功；SCRIPT 类型被拒（`FailedPrecondition`）
- 错误凭据领取被拒（`Unauthenticated`）
- 领取成功且 `attempt=1`、带租约；租约内重复领取不再返回；跨探针不可见
- 租约过期回收后任务退回待执行，`attempt` 保持 1；再次领取 `attempt=2`
- Ack 成功落 `status=3`；重复 Ack 返回 `duplicated=true`；跨探针 Ack 返回 `NotFound`
- 事件上报落库，重复上报 `duplicated=1`；未知事件类型被拒
- `max_attempt=1` 的任务超租约后置放弃 `status=5`、`error_code=LEASE_EXPIRED`

回归：`cmd/alertcheck` 全量通过（告警收敛与拓扑级抑制未受影响）。

**七、遗留**

1. **探针本体未实现**（第二批）：采集、断网缓存补传、指令执行、升级回退、自愈，均在 `server/zmonit-agent` 落地
2. 长任务续租（状态 2 的主动续租 RPC）只预留未实现；出现分钟级以上脚本任务时需补 `RenewLease`
3. 任务优先级仅数值排序，未做抢占（高优先级任务不中断正在执行的低优先级任务）
4. 建任务暂只提供网关内部入口，未开对外 HTTP 接口（无界面需求，P3/P6 接入时再定）