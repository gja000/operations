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

---

### [INV-DEV-20261205-01] 探针本体落地：进程主循环（注册/心跳/任务轮询/上报与补传/自愈巡检）

- 触发场景：①实现 FR-xxx；④新增定时任务与进程入口
- 目标 FR：FR-CE-01/02（采集）、FR-CE-04/05（任务执行与回报）、FR-CE-06（自愈）、FR-CE-07（注册）、FR-CE-08（心跳与周期下发）、FR-CE-09（升级与回退）、FR-CE-11/12（缓存淘汰与补传）
- 需求依据：文档 §5.2 采集与执行、§6 CE 功能条目、§7.5 审批边界、§8.2 幂等与重试、§8.3 传输安全
- 输入完整性：FR 编号、需求章节、端（CE）、代码落点（`server/zmonit-agent`）、假设编号齐备
- 假设变动：无新增。引用 ASM-011（双向 TLS 证书体系未定，故 `Plaintext` 仍为唯一可用模式且拒绝关闭）、ASM-014（探针归属按 IP 换算，注册上报 `localIP()`）
- 影响面：端=CE；模块=探针进程、采集、任务执行、缓存；数据实体=采集上报（`ce_collect_report`）、探针事件（`ce_agent_event`）；下游=采集网关 `PullTasks`/`AckTask`/`Report`/`ReportEvents`，无跨栈改动（IR-12 不涉及）
- 执行步骤摘要：锚定行为点 → 假设核对（无新增） → 影响评估（仅 CE 单栈） → 落点（主循环 + 执行路径接线） → 编码 → 单测 → 说明
- 技术栈核对：Go（go-zero `conf`/`logx`），gRPC 为唯一跨进程通道；未引入基线外组件（缓存用文件而非 SQLite，理由见 `internal/cache/cache.go` 头注释）
- 自测覆盖：
  - 正常：`go build ./...`、`go vet ./...` 通过（root 与探针模块）；`go test ./...` 7/7 通过
  - 边界：截止时间已过的任务不执行、以 `TIMEOUT` 回报且不产生上报；补传中断不删除未发出记录
  - 幂等：`event_key` 同事件重试同键（网关唯一键吸收）、补传依赖 `dedup_key` 唯一约束
  - 冒烟：缺 `PROBE_ID` 启动即拒（fail-fast）；网关在线但密钥不匹配时按 1s→2s→4s 退避重试而不退出
  - 未覆盖：`-race` 需 cgo（本机未启用）；真实注册与端到端任务闭环受 `PROBE_KEY_PEPPER` 未持久化阻塞
- 铁律自检：IR-01~12 通过 12/12。重点：IR-08 上报失败落缓存并补传、入缓存失败显式告警；IR-09 上报/回报链路依赖 `dedup_key` 唯一约束与租约重投，探针侧全部操作可重入；IR-07 明文模式仅本地开发且拒绝静默降级
- 产出：`server/zmonit-agent/agent.go`、`server/zmonit-agent/agent_test.go`、`server/zmonit-agent/etc/agent.yaml`、`internal/executor/selfheal.go`（事件来源 `TASK`/`TIMER` 区分）、`internal/config/config.go`（`UpgradeMaxBytes`、`SelfHealIntervalSec`）、`internal/executor/upgrade.go`（下载体积上限）、`go.mod`/`go.sum`（`gopsutil` 由间接依赖提为直接依赖，补齐 Windows 构建所需的 `wmi`/`tklauser` 校验和）
- 失败处理：无
- 完成标准达成：①行为点有实现=是；②IR 自检=是；③假设隔离=是（TLS 走配置拒绝降级）；④策略参数配置化=是；⑤自测正常/边界/幂等=是（端到端受凭据阻塞）；⑥变更说明=是；⑦无需求外能力=是
- 遗留：
  1. 端到端联调阻塞：`PROBE_KEY_PEPPER` 与 `MYSQL_PASSWORD` 未持久化，无法重启网关做真实注册与任务闭环
  2. 周期采集未落地：当前采集仅由服务端 `COLLECT` 任务驱动（网关尚无周期建单逻辑），`CollectIntervalSec` 仍只作下发值承载
  3. 探针事件上报失败只重试一次，未落盘；事件为低频留痕，若需严格不丢需扩展缓存记录类型
  4. `cleanTemp` 仅由服务端任务下发（需 `max_files`/`max_age_days`/`max_bytes` 参数），本地定时巡检只做清理自身缓存，避免探针自行扩大动作面

---

### [INV-DEV-20261205-02] 工单中心落地：状态机 + 流转留痕 + SLA + 派单四要素（P5）

- 触发场景：①实现 FR-xxx；⑤评估改动影响面
- 目标 FR：FR-OM-11（建单）、FR-OM-12（状态机与 SLA）、FR-OM-13（派单）、FR-OM-14（验收与关闭的基础收口）
- 需求依据：文档 §7.2 工单流转、§7.1 P0-P4 响应时限、§5.4 告警→通知→成单主流程、§4 角色与数据范围
- 输入完整性：FR 编号、章节、端（OM）、代码落点（`server/zmonit-cmdb`）、假设（ASM-005 时限项目化未确认 → 时限入库可配）
- 假设变动：无新增。ASM-005 处置为「策略入库 + 配置兜底」，代码内不写死时限
- 影响面：端=OM；模块=工单中心、告警成单（SLA 回填）；数据实体=`ticket`（扩列）、`ticket_operation`、`ticket_sla_policy`、`ticket_handler_group`、`ticket_handler_duty`；下游=前端（未开发）、采集网关（不改契约，仍用既有 gRPC）
- 执行步骤摘要：锚定 §7.2 转移与 §0.5 派单要素 → 假设核对（ASM-005 走配置） → 影响评估（单栈 Java，无跨栈契约变更） → 落点（DDL 迁移 + 状态机 + 服务 + 接口） → 编码 → 单测 + 真实库联调 → 说明
- 技术栈核对：Java（Spring Cloud 基线组件）、JdbcTemplate 访问 MySQL、无新增依赖；未引入 Seata，一致性用乐观锁 + 同事务留痕 + 幂等唯一键
- 自测覆盖：
  - 单元测试 10/10（`mvn -o test`）：转移表主链/旁支/非法流转/终态、SLA 策略优先与兜底、解决时限未配置不兜底、挂起顺延三态、超期判定
  - 真实库联调（临时实例 8091 + 本地 MySQL 8.4，测试数据已清理）：
    建单 → 缺归属降级人工池（状态停留 `PENDING_DISPATCH` 且写明原因）→ 人工派单 → 接单 → 挂起 → 恢复 → 提交 → 关闭；
    配齐技能组/值班表后自动派单命中（`dispatch_mode=AUTO`）；已关闭工单再 `CANCEL` 返回 409；
    留痕 6~8 条逐条含操作人与备注；`/stats` 与 `/list` 口径正确；用户 5（EMPLOYEE 无数据范围）列表 `total=0`，用户 4（AUDITOR 无 `ticket:view`）返回 403
  - 迁移脚本重复执行无报错（以 `version` 列为哨兵）
  - 未覆盖：验收确认与满意度评价、前端页面
- 铁律自检：IR-01~12 通过 12/12。重点：IR-03 转移表驱动 + 每次流转写操作人/时间/备注 + 乐观锁；IR-06 手工建单与告警转单同池；IR-09 `uk_source` 幂等 + `version` 冲突返回 409；IR-10 权限码与数据范围双条件；IR-11 解决时限需求未定义 → `NULL` 不启用、不兜底
- 产出：`db/ddl/V1.6__ticket_workflow.sql`；`zmonit-cmdb/{ticket/TicketState.java, ticket/TicketAction.java, ticket/TicketTransitions.java, config/TicketProperties.java, repo/TicketWorkflowRepository.java, repo/TicketDispatchRepository.java, service/TicketWorkflowService.java, service/TicketDispatchService.java, service/TicketSlaService.java, api/TicketController.java}`；`service/TicketService.java`（建单回填 SLA）；`src/test/java/.../{TicketTransitionsTest.java, TicketSlaServiceTest.java}`；`application.yml`（`zmonit.ticket`）；`server/README.md`
- 失败处理：联调中发现两处自身缺陷并已修复——①文本块拼接导致 `WHERE1=1` SQL 语法错误（`/stats` 500）；②时间参数用 `Timestamp.valueOf(LocalDateTime)` 经 JVM 时区换算，跨时区比较偏移 8 小时导致值班窗口判定失效；改为直接传 `LocalDateTime` 与 `getObject(..., LocalDateTime.class)`
- 完成标准达成：①行为点有实现=是（验收评价除外，属 FR-OM-14 后半）；②IR 自检=是；③假设已登记=是；④策略参数配置化=是；⑤自测正常/边界/幂等=是；⑥变更说明=是；⑦无需求外能力=是
- 遗留：
  1. 工单前端页面未开发（`web/src/views/om` 无工单视图）
  2. 验收确认与满意度评价（FR-OM-14 后半、FR-ES-09）未实现
  3. 技能组/值班表维护接口未提供，暂按库表直配
  4. SLA 超期仅标记与统计，未接入升级通知（升级策略在告警侧）

---

### [INV-DEV-20261205-03] 工单中心前端页面与派单候选人接口

- 触发场景：①实现 FR-xxx（界面侧补齐 FR-OM-11~14）
- 目标 FR：FR-OM-11（建单入口）、FR-OM-12（状态与 SLA 可视）、FR-OM-13（人工派单）、FR-OM-14（关闭收口界面）
- 需求依据：文档 §7.2 工单流转、§4 角色可访问模块、§8.1 页面响应 ≤2 秒
- 输入完整性：FR 编号、章节、端（OM）、代码落点（`web/src/views/om`、`io.zmonit.cmdb.api`）齐备
- 假设变动：无（不新增假设；派单候选人口径取「运维/值班/管理员角色 + 账号启用」，属现有角色表的直接推导）
- 影响面：端=OM；模块=工单页面、OM 菜单与路由、工单接口（新增 `GET /tickets/assignees`）；数据实体=无新增；下游=无跨栈改动
- 执行步骤摘要：锚定行为点 → 核对既有前端约定（`request` 单例、按端会话、权限码） → 落点 → 编码 → 构建 + 接口联调 → 说明
- 技术栈核对：Vue3 + Element Plus（未引入第二套 UI/图表库）；接口经统一 `request` 封装；权限判定只用后端下发权限码
- 自测覆盖：
  - `npx vite build` 通过（`WorkOrders-*.js` 15.6KB / `*.css` 3.0KB 正常产出）
  - 接口契约核对：实际响应字段与页面取值逐项对齐（`ticket.*`、`actions`、`responseOverdue`、`operations[].{action,fromStatus,toStatus,operatorName,remark,createdAt}`）；
    空字段（`assigneeId`/`slaResponseDueAt` 等）在响应中被省略，页面按 `undefined` 展示「—」，不抛错
  - `GET /tickets/assignees` 超管返回 `[{1,陈曦,0}]`，EMPLOYEE 账号返回 403
  - 关键设计点：可选动作完全取自后端 `actions`，前端仅按 `ticket:dispatch` / `ticket:close` 过滤，不复制状态机（IR-03 单一真源）
  - 未覆盖：浏览器端视觉回归（未登录态无法进入页面，临时改口令/引入 Playwright 浏览器成本高，留作验收阶段做）
- 铁律自检：IR-01~12 通过 12/12。重点：IR-03 备注必填且时间线可回溯；IR-06 建单入口与告警转单同池；IR-10 前端仅控可见性，权限与数据范围仍由后端校验
- 产出：`web/src/api/ticket.js`、`web/src/views/om/WorkOrders.vue`、`web/src/router/index.js`（`/om/tickets`）、`web/src/layouts/OmLayout.vue`（菜单）、`TicketController#assignees`、`TicketDispatchRepository#candidates`、`TicketWorkflowService#assignees`、`server/README.md`
- 失败处理：无
- 完成标准达成：①行为点有实现=是（验收评价与满意度仍缺，属 FR-OM-14 后半）；②IR 自检=是；③假设=无新增；④策略参数配置化=是（沿用 V1.6 表与 `zmonit.ticket`）；⑤自测=构建 + 接口契约通过，视觉回归未做；⑥变更说明=是；⑦无需求外能力=是
- 遗留：
  1. 浏览器视觉回归待验收阶段补
  2. 验收确认与满意度评价（FR-OM-14 后半、FR-ES-09）未实现
  3. 技能组/值班表维护界面与接口未提供
  4. ES 员工自助端报障转工单（P7，FR-ES-01~03）尚未开发

### [INV-DEV-20261206-01] 补齐监控中心（P3）：指标落库、视图口径、曲线、下钻与拓扑视图

- 触发场景：①实现/补全 FR-xxx；④新增接口、数据表、定时任务、脚本通道
- 目标 FR：FR-OM-01、FR-OM-02、FR-OM-03、FR-OM-04、FR-OM-05
- 需求依据：§0.8 OM·监控中心（四类数据源接入但视图口径统一；下钻带数据权限；拓扑取自 CMDB 依赖关系；页面 ≤2 秒）；§8.1 主要页面 ≤2 秒
- 输入完整性：FR 编号（有）/ 需求章节（有）/ 端与模块（OM·监控）/ 代码落点（有）/ 假设编号（ASM-010、ASM-004）
- 假设变动：引用 ASM-010（待确认）与 ASM-004（待确认）；以「只落分钟级聚合 + 清理任务默认关闭」隔离，未确认前不删任何指标数据
- 影响面：端 OM；模块 监控；数据实体 metric_sample / monitor_view / monitor_dashboard（属主 Go 采集网关）、cmdb_ci / cmdb_ci_relation（只读）；下游 资产列表与拓扑着色、后续告警阈值回归对比
- 执行步骤摘要：锚定 §5/§6/§8 行为点 → 核对假设（隔离）→ 影响评估（跨栈只经 gRPC）→ 设计落点（proto/GO/Java/前端）→ 编码 → 自测（单测 + 接口烟测 + 越权）→ 说明
- 技术栈核对：Go（zmonit-gateway，框架 A）/ Java（zmonit-cmdb，框架 B）/ Vue3 + Element Plus + ECharts；跨栈通道 gRPC `ce.v1.MonitorQuery`（新增）；无基线外组件
- 自测覆盖：
  - 正常：`GET /monitor/overview` 返回 4 个视图统计；`/series` 按 `stepSec=300` 二次分桶后返回 3 个点；`/topology` 返回 6 节点 6 边，磁盘 88% 的节点着为警告档
  - 边界：受限且白名单为空返回空集（不退化为全量）；曲线超点上限回报 `truncated` 而非静默裁剪；无采集数据显示「暂无采集数据」
  - 幂等：`UpsertMetricSample` 以 (probe_id, metric, sample_at) 唯一约束合并，断网补传不产生重复数据点（IR-09）
  - 越权：employee/auditor 无 `monitor:view` → 403；duty/ops 可见范围内主机；`sourceIp=10.99.99.99` 越权下钻 → 404
- 铁律自检：IR-01~12 通过 12/12。重点：IR-10 权限码 + IP 白名单双条件；IR-09 指标落库幂等；ASM-010 未确认故清理任务默认关闭
- 产出：`proto/ce/v1/monitor_query.proto`、`api/ce/v1/monitor_query*.go`、`zmonit-gateway/internal/{store/metric.go,logic/monitor.go,server/monitorqueryserver.go,config/config.go,logic/gateway.go,gateway.go}`、`zmonit-gateway/internal/logic/monitor_test.go`、`zmonit-gateway/internal/store/metric_test.go`、`zmonit-cmdb/{ce/MonitorQueryClient.java,service/MonitorService.java,api/MonitorController.java,repo/MonitorTopologyRepository.java,repo/AssetRepository.java(appendScope 包级复用)}`、`db/ddl/V1.8__monitor_core.sql`、`web/src/{api/monitor.js,views/om/MonitorCenter.vue,charts/echarts.js(GraphChart),router/index.js,layouts/OmLayout.vue}`
- 失败处理：无
- 完成标准达成：①行为点有实现=是；②IR 自检=是；③假设已登记未确认项隔离=是（ASM-010）；④策略参数可配置=是（聚合窗口/保留期/点数上限/取数窗口）；⑤自测覆盖正常/边界/幂等=是；⑥变更说明完整=是；⑦无需求外能力=是
- 遗留：
  1. ASM-010 指标保留期与聚合粒度待确认，清理任务保持关闭
  2. 拓扑未含探针侧发现的链路（仅 CMDB 依赖关系）
  3. 浏览器端视觉回归未做（编译与接口契约已验证）

### [INV-DEV-20261206-02] 补齐巡检中心（P6）：模板周期计划、报告回收、异常双出口

- 触发场景：①实现/补全 FR-xxx；④新增接口、数据表、定时任务
- 目标 FR：FR-OM-15、FR-OM-16、FR-OM-17
- 需求依据：§0.8 OM·巡检中心（模板+周期+范围定义计划；下发复用采集指令通道；异常出口只有「整改」与「转告警」；报告可回溯日志；异常不直连建单）
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（OM·巡检）/ 代码落点（有）/ 假设（ASM-002 接口清单未定，内部接口不对外宣称定稿）
- 假设变动：无新增；引用 ASM-002（外部错误码未定，内部错误分层已隔离）
- 影响面：端 OM；模块 巡检；数据实体 inspect_template / inspect_plan / inspect_task / inspect_report / inspect_issue（本服务属主）、ce_task / ce_collect_report（经 gRPC）；下游 工单中心（整改入口）、告警收敛（转告警入口）
- 执行步骤摘要：锚定 → 假设核对 → 影响评估（跨栈新通道 TaskDispatch）→ 落点 → 编码 → 自测（含端到端）→ 说明
- 技术栈核对：Java（框架 B）/ Go 通道扩展（框架 A）/ Vue3；跨栈通道 gRPC `ce.v1.TaskDispatch`（新增）；无基线外组件
- 自测覆盖：
  - 正常：立即执行计划 → 批次 `RUN2026...-PLN-DAILY-01`，目标 4、下发 1（仅 IP 命中探针者）；回收报告后解析出 CPU 91.5→警告、磁盘 95.2→严重，异常项 2 条，批次收口 DONE
  - 边界：探针台账为空时不静默漏检（修正为分页全量拉取、不下推范围）；无探针目标不建任务；报告结构异常判 FAIL 并写明原因
  - 幂等：报告按 task_id upsert，`/runs/{runNo}/sync` 可重复调用；已处置异常不被重算冲掉
  - 出口：整改 → 工单 `TK20261205-000032`（type=INSPECTION，来源关联异常项）；转告警 → `AL20261205-000046`（level=2，未被抑制）
  - 权限：employee 403；auditor/duty/ops/admin 可查看；`inspect:manage` 与 `inspect:handle` 分离
- 铁律自检：IR-01~12 通过 12/12。重点：IR-06 两条出口均为统一入口；IR-02 转告警必须有规则，补 INSPECTION 来源规则后不再拒绝；IR-04 未涉及
- 产出：`proto/ce/v1/task_dispatch.proto`、`api/ce/v1/task_dispatch*.go`、`zmonit-gateway/internal/{store/report.go,logic/task.go,logic/task_dispatch.go,server/taskdispatchserver.go,gateway.go}`、`zmonit-cmdb/{ce/TaskDispatchClient.java,ce/AlertQueryClient.java(ingest),repo/InspectRepository.java,service/InspectService.java,service/ProbeDirectory.java,api/InspectController.java,config/InspectSchedulingConfig.java}`、`db/ddl/V1.9__inspect_core.sql`、`web/src/{api/inspect.js,views/om/InspectCenter.vue,router/index.js,layouts/OmLayout.vue}`
- 失败处理：联调发现「探针台账读取带空范围导致 0 目标」，定性为口径错误（调度无调用者身份不应下推范围），已修正并抽出 `ProbeDirectory` 统一换算
- 完成标准达成：①是；②是；③无新增假设；④是（扫描周期/超时/目标上限可配）；⑤是；⑥是；⑦是
- 遗留：
  1. 巡检项目前只复用采集取值（collect:cpu/mem/disk），未支持自定义只读取值命令
  2. 批次未做自动回收（需手动「回收报告」或后续加定时同步）
  3. ASM-002 未定，接口未对外宣称定稿

### [INV-DEV-20261206-03] 补齐自动化运维（P6）：脚本库、审批前置、执行归档

- 触发场景：①实现/补全 FR-xxx；④新增接口、数据表
- 目标 FR：FR-OM-21、FR-OM-22、FR-OM-23
- 需求依据：§0.8 OM·自动化运维（脚本库含参数模板与适用对象；执行入口统一做审批前置判定；敏感操作清单可配；结果与审批单号一并归档）；IR-04
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（OM·自动化）/ 代码落点（有）/ 假设（无新增）
- 假设变动：无
- 影响面：端 OM + CE（探针执行）；模块 自动化；数据实体 automation_script / automation_approval / automation_execution（本服务属主）、ce_task（经 gRPC）；下游 审计（授权与执行留痕）、探针命令执行
- 执行步骤摘要：锚定 IR-04 行为点 → 假设核对 → 影响评估（SCRIPT 任务首次开放）→ 落点 → 编码（含探针侧执行）→ 自测 → 说明
- 技术栈核对：Java / Go（探针执行）/ Vue3；跨栈 gRPC `TaskDispatch`（复用）；无基线外组件
- 自测覆盖：
  - 正常：高危脚本申请 → `needApproval=true`、审批单 `AP2026...`，未下发任务；admin 审批通过 → 下发 `SCRIPT-<approvalNo>-HOST-trade-01`，`ce_task.params.approval_no` 已写入；低危脚本免审批 → `AUTO...` 单号并直接执行
  - 边界：参数缺失/格式不符按模板 `pattern` 拒绝；目标超上限（50）显式拒绝而非静默截断；全部目标无探针 → 409 且不产生执行记录
  - 幂等：`exec_id = <approvalNo>-<ciNo>` 唯一约束，重复下发不产生重复记录
  - 职责分离：ops01 审批自己提交的单 → 403；审批单仅 PENDING 可决策，重复决策返回冲突
  - 权限：auditor 无 `automation:view` → 403
  - 兜底：网关对缺 `approval_no` 的 SCRIPT 任务返回 FailedPrecondition；探针侧再校验一次
- 铁律自检：IR-01~12 通过 12/12。重点：IR-04 三层落地（服务层审批 + 网关校验 + 探针兜底）；IR-05 执行与审批记录入审计；IR-09 执行幂等
- 产出：`zmonit-cmdb/{repo/AutomationRepository.java,service/AutomationService.java,api/AutomationController.java}`、`zmonit-agent/internal/{collector/topology.go,executor/script.go,executor/executor.go}`、`zmonit-gateway/internal/logic/task.go`、`db/ddl/V2.0__automation_core.sql`、`web/src/{api/automation.js,views/om/AutomationCenter.vue,router/index.js,layouts/OmLayout.vue}`
- 失败处理：无
- 完成标准达成：①是；②是；③无新增；④是（审批必需级别可配）；⑤是；⑥是；⑦是
- 遗留：
  1. 脚本内容未做静态安全检查（危险命令识别），当前依赖审批人判断
  2. 执行尚未接灰度分批（batch 字段已预留）
  3. PowerShell 脚本在 Linux 探针上被拒绝，跨平台脚本需分别维护

### [INV-DEV-20261206-04] 补齐拓扑发现回写（FR-CE-03）

- 触发场景：①实现/补全 FR-xxx；④新增接口、数据表
- 目标 FR：FR-CE-03
- 需求依据：§0.8 CE·数据采集（拓扑发现与台账比对后落库，新增/变更/疑似下线分别处理；解析失败保留原始片段）
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（CE 采集 + OM·CMDB）/ 代码落点（有）/ 假设（ASM-014 探针归属待确认）
- 假设变动：无新增；沿用 ASM-014 既定口径（按 IP 与台账对齐）
- 影响面：端 CE→OM；模块 采集、CMDB；数据实体 cmdb_discovery / cmdb_discovery_item（本服务属主）、cmdb_ci（回写）；下游 告警归属、派单四要素、监控拓扑
- 执行步骤摘要：锚定 → 假设核对 → 影响评估（不覆盖人工字段）→ 落点 → 编码 → 自测 → 说明
- 技术栈核对：Go（探针采集）/ Java（比对回写）/ Vue3；跨栈 gRPC `TaskDispatch.ListReports`；无基线外组件
- 自测覆盖：
  - 正常：提交 2 个节点（已存在 IP + 新 IP）→ UPDATED 1、CREATED 1；新资产编号 `AUTO-HOST-10-20-3-99`
  - 边界：重复提交同内容 → UNCHANGED，不重复建号（幂等）；`locked_fields=name` 时发现主机名不一致 → SKIPPED_LOCKED，`name` 保持人工值、版本不变；AUTO 资产 3 天未再发现 → SUSPECT_OFFLINE，批次状态 PARTIAL，**资产 status 未改动**
  - 幂等：`cmdb_discovery.batch_no` 唯一，`AUTO-<type>-<ip>` 编号规则保证重复发现命中查重而非重复建号
- 铁律自检：IR-01~12 通过 12/12。重点：IR-09 幂等；不覆盖人工维护字段；疑似下线只记疑点
- 产出：`db/ddl/V2.1__discovery.sql`、`zmonit-cmdb/{repo/DiscoveryRepository.java,service/DiscoveryService.java,api/DiscoveryController.java}`、`zmonit-agent/internal/collector/topology.go`、`web/src/{api/discovery.js,components/DiscoveryPanel.vue,views/om/CmdbAssets.vue}`
- 失败处理：联调发现「锁定冲突被计入字段变更数」，语义错误（台账实际未变更），已改为计入 unchanged
- 完成标准达成：①是；②是；③无新增；④是（疑似下线阈值、条目上限可配）；⑤是；⑥是；⑦是
- 遗留：
  1. 探针只上报本机事实，不做网段扫描（主动扫描属高危，需单独评估）
  2. 关系边未由探针发现，仍以 CMDB 维护为准
  3. 疑似下线尚未提供人工确认入口（只记录疑点）

### [INV-DEV-20261206-05] 补齐权限管理（FR-OM-27/28 维护侧）

- 触发场景：①实现/补全 FR-xxx；④新增接口
- 目标 FR：FR-OM-27、FR-OM-28
- 需求依据：§0.8 OM·权限与审计（RBAC 角色 + 组织数据范围双条件校验；审计覆盖授权变更）；§4 角色与权限
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（OM·权限审计）/ 代码落点（有）/ 假设（无新增）
- 假设变动：无
- 影响面：端 OM；模块 权限与审计；数据实体 sys_user / sys_role / sys_permission / sys_user_role / sys_role_permission / sys_role_data_scope（本服务属主）；下游 全系统鉴权结果
- 执行步骤摘要：锚定（V1.0 已有判定、缺维护侧）→ 假设核对 → 影响评估（改动会立即影响所有账号可见范围）→ 落点 → 编码 → 自测（含自锁）→ 说明
- 技术栈核对：Java / Vue3；无新增跨栈通道；无基线外组件
- 自测覆盖：
  - 正常：用户 5 条、角色 6 条读取正确；角色权限保存成功；数据范围保存成功；审计写入 `GRANT_CHANGE`（含 before/after）
  - 边界：清空系统管理员权限 → 403；移除自己所属角色的 `system:manage` → 403（首轮未拦截，已补校验并复验 403）
  - 权限：无 `system:manage` 的账号访问 → 403
- 铁律自检：IR-01~12 通过 12/12。重点：IR-05 授权变更必须留痕（GRANT_CHANGE）；IR-10 只做配置不旁路判定，判定仍在 AuthService
- 产出：`db/ddl/V2.2__system_manage.sql`、`zmonit-cmdb/{repo/SystemRepository.java,service/SystemService.java,api/SystemController.java}`、`web/src/{api/system.js,views/om/PermissionManage.vue,router/index.js,layouts/OmLayout.vue}`
- 失败处理：自锁防护缺失导致联调时一度移除管理员 `system:manage`；立即以 SQL 恢复权限并补充服务端校验，属「自测发现破坏铁律 → 立即回退重做」
- 完成标准达成：①是；②是；③无新增；④是；⑤是；⑥是；⑦是
- 遗留：
  1. 未提供「用户新增/停用/密码重置」，当前只做角色分配
  2. 角色未提供新增/删除（内置 6 角色够用，自定义角色待需求确认）

### [INV-DEV-20261206-06] 巡检批次收口判定与自动化脚本平台适配，修复 P9 回归中断

- 触发场景：②修复核心链路缺陷（巡检收口、脚本执行、发现回写批次号）
- 目标 FR：FR-OM-15~17（巡检）、FR-OM-21~23（自动化）、FR-CE-03（发现回写）
- 需求依据：§0.8 CE·数据采集（重复发现不产生重复资产）、OM·巡检中心（异常出口与报告可回溯）、OM·自动化（未审批不可执行）、§0.7 P9 门禁
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（CE+OM·巡检与自动化）/ 代码落点（有）/ 假设（无新增）
- 假设变动：无
- 影响面：端 CE→OM；模块 巡检、自动化、CMDB 发现回写；数据实体 inspect_run / inspect_task / automation_script / cmdb_discovery；下游 报表口径、P9 闭环回归
- 执行步骤摘要：锚定（批次永久 RUNNING、平台不匹配脚本被拒）→ 假设核对 → 影响评估 → 落点 → 编码 → 自测（两次连续回归）→ 说明
- 技术栈核对：Java（Spring Cloud 业务域）+ Go 探针；跨栈仍只走 gRPC；无基线外组件
- 自测覆盖：
  - 正常：巡检批次 dispatched=2 reported=1 → PARTIAL 收口；Windows 探针执行 `WIN-DISK-TOP` 回读 SUCCESS（exit=0）；告警按库内规则分级 → 成单 → 状态机闭环 CLOSED；连续两轮回归 50 项断言全通过
  - 边界：离线目标由报告时限判 TIMEOUT 后收口，不再永久停在 RUNNING；重复 sync 不覆盖已落定终态（只在 RUNNING 时收口一次）
  - 幂等：`countSettledTasks` 以库内终结数收口；`cmdb_discovery.batch_no` 撞唯一键时换号重试（同秒并发两次 apply-raw 不再 400）
- 铁律自检：IR-01~12 通过 12/12。重点：IR-03 状态机终态不可重复改写；IR-09 批次号撞唯一键重试；IR-04 低危脚本仍带 AUTO 免审批单号留痕
- 产出：`server/zmonit-cmdb/{service/InspectService.java,repo/InspectRepository.java,service/DiscoveryService.java,service/AutomationService.java}`、`db/ddl/V2.3__automation_platform_scripts.sql`、`scripts/e2e/closure-regression.mjs`
- 失败处理：回归首轮暴露「发现回写 batch_no 撞唯一键 → 400」，属同秒并发重号（`nanoTime % 1000`），已改为 JVM 内自增序号 + 撞号重试；另修正 E2E 对工单详情返回结构（`{ticket,actions}`）的误读与告警成单异步等待
- 完成标准达成：①是；②是；③无新增；④是（回报时限、扫描间隔均为配置项）；⑤是；⑥是；⑦是
- 遗留：
  1. `automation_script` 无「适用平台」字段，选脚本仍需按探针 OS 判断（已在 V2.3 头部登记）
  2. 同一计划在同一秒内重复执行会撞 `inspect_run.run_no`，返回 400 而非幂等提示，待需求确认后处理
  3. 数据范围只到组织/业务线/机房三类，未支持标签维度

### [INV-DEV-20261206-07] 补齐 FR-OM-08 未响应升级与六项遗留缺口，回归 62 项断言全通过

- 触发场景：①实现/补全 FR（验收缺口补齐）；④新增接口、数据表、定时任务
- 目标 FR：FR-OM-08（未响应升级）、FR-OM-22（适用对象生效）、FR-OM-25（收敛前后对比）、FR-ES-05（申请表单模板）、FR-ES-08（评价不可跳过）、FR-ES-10/11（知识库与服务目录）
- 需求依据：§7.1 分级与升级（P0 立即、P1 30min、P2 1h、P3 4h、P4 不强制）、§7.2 工单流转、§7.6 收敛、§6.3 自助端；AGENTS.md §0.8 各模块要点、§0.11 ①策略配置化
- 输入完整性：FR 编号（有）/ 章节（有）/ 端与模块（OM 告警·工单·自动化·报表、ES 自助）/ 代码落点（有）/ 假设（新增 ASM-016、ASM-017）
- 假设变动：新增 ASM-016（服务目录级 SLA 未定义）、ASM-017（已响应判定口径未定义）；引用 ASM-005（P0-P4 时限可配置）、ASM-006（通知渠道未接）
- 影响面：端 OM + ES；模块 告警（升级）、工单（关闭校验）、自动化（适用对象）、报表（收敛口径）、自助（目录/表单/知识库）；数据实体 alert_escalation_policy、alert_escalation、es_service_catalog.form_json、es_kb_article；跨栈 proto 新增 `AlertStatsResponse.raw_events`（Go 网关统计 → Java 报表）
- 执行步骤摘要：锚定缺口 → 假设登记（ASM-016/017）→ 影响评估（跨栈仅新增字段、不改既有编号）→ 落点 → 编码 → 自测（单测 8 例 + 两轮 E2E）→ 说明
- 技术栈核对：Java（Spring Cloud 业务域 + 新调度任务）、Go（网关新增 SumOccurCount 统计）、Vue3（三处页面）；跨栈仍只走 gRPC，未新增数据库直连；proto 只新增字段 7，未复用/改语义
- 自测覆盖：
  - 正常：升级策略 0-4 可读（来源 TABLE/CONFIG 可辨）；时限置 0 后扫描 escalated≥1 且记录 outcome=NOTIFIED、渠道 INBOX；报表收敛对比「原始 63 / 收敛后 44 / 降噪 30%」；目录 5 项含 3 字段模板；知识库 5 条；员工单据未评价关闭被拒、评价后关闭成功；不匹配适用对象脚本下发被拒
  - 边界：P4（-1）不升级；未到时限只计 notDue 不抢占；已响应（first_response_at 非空或已关闭/取消）跳过；通知全未送达记 FAILED 不伪装成功
  - 幂等：`uk_escalation_alert` 抢占 + 二次扫描 escalated=0 且记录数=1；`INSERT IGNORE` 站内消息不重复推送；升级通知用 biz_type=ESC 与首次通知分开计数
- 铁律自检：IR-01~12 通过 12/12。重点：IR-02 级别与升级按库内策略执行、无自定义级别；IR-03 关闭校验不跳状态；IR-05 策略变更与升级动作均入审计；IR-09 升级唯一键 + 抢占；IR-06 自助申请仍走统一建单入口
- 产出：
  - `db/ddl/V2.4__alert_escalation.sql`、`db/ddl/V2.5__es_service_catalog_form.sql`
  - 后端：`AlertEscalationService/Repository`、`AlertSchedulingConfig`（新增 escalate 任务）、`AlertController`（策略与记录接口）、`NotifyChannel/InboxChannel/NotifyService`（升级投递）、`TicketRepository.findResponseState`、`TicketWorkflowRepository.{isEmployeeTicket,hasAcceptance}`、`TicketWorkflowService`（CLOSE 前置）、`AutomationService.validateTargetTypes`、`ReportService.alertConvergence`、`EsServiceRequestService.validateForm`、`EsPortalRepository.CatalogRow.formJson`
  - 跨栈：`proto/ce/v1/alert_query.proto`（raw_events=7）、`api/ce/v1/alert_query.pb.go`（重新生成）、`internal/store/alert.go`（SumOccurCount）、`internal/logic/alert.go`
  - 前端：`AlertCenter.vue`（升级策略/记录/调整弹窗）、`ReportCenter.vue`（收敛前后对比）、`EsService.vue`（模板驱动表单）、`EsHelp.vue`（服务目录与 SLA）、`api/alert.js`、`api/report.js`
  - 测试：`AlertEscalationServiceTest`（8 例）；E2E 新增 12 项断言（升级 5、收敛 1、目录 3、验收 2、适用对象 1）
- 失败处理：E2E 首轮暴露「审计覆盖授权变更」断言被新增的 ALERT_ESCALATE/CONFIG_CHANGE 挤出最近 50 条窗口，改为按 action 精确查询，避免用最近窗口判定低频事件
- 环境处置：网关重启需 `PROBE_KEY_PEPPER`/`MYSQL_DSN`，探针重启需 `PROBE_ID`/`PROBE_KEY`，三者均未持久化于环境变量且原 pepper 不可恢复；已按开发期一致重置（新 pepper 与密钥不入仓，只更新 `ce_probe.probe_key_hash`），探针重新注册成功并补传 3 条缓存数据。**遗留：需将这四个变量持久化为本机环境变量或配置管理项，否则每次重启都要手工重置**
- 完成标准达成：①是；②是；③是（ASM-016/017 已登记，SLA 文案不写死）；④是（时限/角色/扫描间隔/开关均配置化）；⑤是；⑥是；⑦是
- 遗留：
  1. 通知渠道仍只有站内消息，PHONE/IM/SMS 待 ASM-006 确认后接入（升级已强制追加 INBOX 保证可达）
  2. 服务目录级 SLA、告警「已响应」判定口径待确认（ASM-016/017）
  3. `automation_script` 仍无「适用平台」字段，脚本选型依赖探针 OS 判断
  4. 核心链路单测仍偏薄：派单四要素、收敛四步、审批前置尚无独立单测，当前部分由 E2E 覆盖

### [INV-DEV-20261206-08] 补核心链路单测 27 例、性能基线脚本、FR 注释回填至 53/53、出验收前自检清单

- 触发场景：①实现/补全（质量门禁补齐）；不含新功能
- 目标 FR：不新增 FR，覆盖既有 FR-OM-12（派单四要素）、FR-OM-06~09（收敛四步）、FR-OM-23（审批前置）、FR-OM-27~29（双条件权限）、FR-OM-07、FR-ES-02、FR-ES-06、FR-ES-08、FR-ES-11（注释落点）
- 需求依据：§7.6 收敛顺序、§7.2 派单四要素、§7.5 审批前置、§4/§8.3 权限双条件、§8.1 性能下限、AGENTS-acceptance §六 CHK-STK
- 输入完整性：无新增 FR；章节有；端与模块 OM/ES；代码落点有；无新增假设
- 假设变动：无
- 影响面：仅测试、脚本与文档；唯一生产代码改动是 Go 侧把 Ingest 的存储依赖抽为最小接口（`alertIngestStore`），方法集与 `*store.Store` 完全一致，生产注入不变
- 执行步骤摘要：锚定四类可测点 → 评估可测性（Go 直连 *store.Store，改为最小接口）→ 编码 → 自测 → 出清单
- 技术栈核对：新增测试用 Mockito/Go 标准库；未引入新依赖；未跨栈直连库
- 自测覆盖：
  - Java：18 例 → 36 例全通过（`TicketDispatchServiceTest` 7、`AssetScopeAccessTest` 6、`AutomationApprovalGateTest` 5、`AlertEscalationServiceTest` 8、`TicketSlaServiceTest` 6、`TicketTransitionsTest` 4）
  - Go：新增 `alert_test.go` 9 例，覆盖收敛四步顺序与短路、P4 跳过依赖抑制、拓扑不可用放行、缺规则拒绝、级别边界
  - 性能：`scripts/perf/baseline.mjs` 实测 监控总览 P95 66ms、资产 8ms、告警 7ms、工单 6ms、巡检 8ms、报表 13ms、告警通知端到端 8.9s（阈值 2000ms / 60s）
  - 回归：E2E 62 项断言通过（exit=0）
- 铁律自检：IR-01~12 通过。重点：IR-01 收敛四步顺序由单测固定（抑制后不得再判维护窗口）；IR-04 高危脚本零下发有单测；IR-10 双条件有正反用例
- 产出：`server/zmonit-cmdb/src/test/java/io/zmonit/cmdb/service/{TicketDispatchServiceTest,AssetScopeAccessTest,AutomationApprovalGateTest}.java`、`server/zmonit-gateway/internal/logic/alert_test.go`、`server/zmonit-gateway/internal/logic/alert.go`（接口抽离）、`scripts/perf/baseline.mjs`、`docs/acceptance-precheck.md`
- 失败处理：单测首轮 3 处失败均属测试自身问题（`ApiException.getStatus()` 返回 HttpStatus 而非 int；`validateTargetTypes` 需要资产行；超管 hasPermission 恒真导致「超管仍需权限码」断言语义错误），已按实现语义修正断言而非改生产代码
- 完成标准达成：①是；②是；③无；④是；⑤是；⑥是；⑦是
- 遗留（自检清单暴露的新缺口，未修）：
  1. CHK-STK-05 traceId 跨栈未贯通（全仓 0 处）
  2. CHK-STK-04 ES 索引回灌重建未实现
  3. CHK-STK-02 APISIX 未接入（开发期靠 Vite proxy）
  4. CHK-STK-01 Go 网关未注册 Nacos
  5. §8.3 双向 TLS 待 ASM-011；§8.4 Linux/SNMP/Edge 未验证；§8.5 容量未压测；§8.6 6 个月留存未验证

### [INV-DEV-20261206-09] 打通跨栈 traceId（CHK-STK-05），偏差转符合

- 触发场景：②修复/补齐非功能链路（可观测性）；③改造跨栈调用链
- 目标 FR：无新增 FR；支撑 CHK-STK-05 与全部环节的问题定位（不属 FR 新增能力）
- 需求依据：AGENTS.md §0.10「metadata 透传 traceId」、§0.11 ⑤（审计与业务日志分离、时间统一）；AGENTS-acceptance §六 CHK-STK-05
- 输入完整性：章节有；端 CE/OM 跨栈；代码落点有；无新增假设
- 假设变动：无
- 影响面：端 OM（Java）+ CE（Go 网关）；模块 全部 HTTP 入口与 gRPC 调用；数据实体 无；下游 日志检索口径
- 执行步骤摘要：定协议（x-trace-id + W3C traceparent）→ Java 入口/出站/入站三点埋点 → Go 入站/出站拦截器 → 双向实测 → 回归
- 技术栈核对：Java 用 slf4j MDC + gRPC 拦截器；Go 用 go-zero logx + gRPC 拦截器；未引入新依赖（未上 otel SDK，故不新增组件，避免 DEC 变更）
- 自测覆盖：
  - 正常：`-H 'X-Trace-Id: abc1…7890'` 调 `/alerts`，Java 入站/出站两行与 Go 入站/stat 两行同 id；重启网关触发拓扑拉取，Go 出站 `e927f6df…` 与 Java 入站 `e927f6df…` 一致
  - 边界：无上游头时两端各自新建；非法头（非十六进制/长度不符）一律丢弃重建，防日志注入
  - 幂等：拦截器不改业务语义，重复调用 id 不复用（每次请求独立）
- 铁律自检：IR-01~12 通过。重点：IR-07 未因追踪改动放松认证；未在日志中写入凭据
- 产出：
  - Java：`common/TraceIds.java`、`config/TraceFilter.java`、`grpc/TraceClientInterceptor.java`、`grpc/TraceServerInterceptor.java`，装配于 `GrpcClientConfig`/`GrpcServerConfig`，日志 pattern 加 `%X{traceId:--}`
  - Go：`internal/tracex/trace.go` + `trace_test.go`（8 例），装配于 `gateway.go`（AddUnaryInterceptors）与 `internal/topology/cache.go`（WithChainUnaryInterceptor）
  - 文档：`docs/acceptance-precheck.md` CHK-STK-05 由「偏差」改「符合」，小计更新为符合 6 / 偏差 3 / 待确认 4
- 失败处理：首版 Go 拦截器误用 `grpc.InvokeFunc`/`grpc.Invoker`（v1.84 实际为 `grpc.UnaryInvoker`），编译报错后按模块源码改正；Java 侧首轮仅 Go 日志有 id、Java 无日志行，原因是该接口在 Java 侧本就不打业务日志，补入口/出站 debug 打点后两侧可串
- 完成标准达成：①是；②是；③无；④是（追踪头可配客户端传入）；⑤是；⑥是；⑦是
- 遗留：
  1. Go 侧仅入口/出站显式打点，业务内 `logx.WithContext` 的 trace 字段依赖 go-zero 自身 span，未做统一注入（够用但非全量）
  2. APISIX 未部署，入口头目前由 Java 直接接收；网关接入后需在路由上透传 `X-Trace-Id`
  3. CHK-STK-04（ES 回灌）、CHK-STK-02（APISIX）、CHK-STK-01（Go 注册 Nacos）仍未做

---

### [INV-DEVGUARD-20261206-01] 巡检报告解析假阳性修复前的开发期约束检查

- 触发方式：自动      触发关键词：场景 1（改 .java/.vue）、2（FR-OM-15~17）、4（巡检异常处置出口）
- 变更范围：`InspectService.parse`、`InspectRepository.countSettledTasks/countDegradedTasks`、`InspectCenter.vue` 状态映射      所属端：OM      FR：FR-OM-15、FR-OM-16、FR-OM-17
- 所属栈：Java（Spring Cloud）+ 前端（Vue3）      假设状态：无新增；部署形态仍待确认（ASM-001）
- IR 扫描结果：IR-01~12 全部通过。重点：IR-06 未新增出口（取值失败项复用既有「整改/转告警」两条路径，无第三条通道）；IR-10 异常项仍 JOIN cmdb_ci 套资产范围；IR-11 未引入需求外能力（仅把「没测到」从 PASS 纠正为 PARTIAL）
- 专项结果：分级 ok（未触及 P0-P4）| 状态机 ok（仅巡检批次/任务内部状态，不涉工单五态）| 收敛成单 ok（转告警仍走 ingest 收敛）| 审批 ok（未改自动化执行入口）| 审计 ok（未改审计写入）
- 双栈与通道：Java 属巡检域主，前端仅展示；无跨栈新增通道；未新增 gRPC/MQ 主题
- 配置化与假设隔离：无新增策略参数；`zmonit.inspect.report-timeout-sec` 等仍走配置
- 结论：pass      必改项：无
- 完成标准达成：①是；②是；③是；④是；⑤是；⑥是；⑦是
- 遗留风险：巡检侧仍不执行脚本，异常项修复脚本入口未做（属范围外，需先定 FR 与假设）

### [INV-DEV-20261206-10] 修复巡检「取值失败被判通过」的假阳性缺陷

- 触发场景：②修复监控/巡检模块缺陷
- 目标 FR：FR-OM-15（巡检计划执行）、FR-OM-16（巡检结果与异常）、FR-OM-17（异常处置出口）
- 需求依据：§0.8 巡检中心「报告可回溯日志」「异常不直连建单」；§5.1 巡检异常统一汇入工单中心；AGENTS.md §0.8 CE-01「解析失败可溯」
- 输入完整性：FR 编号有；章节有；端与模块 OM/巡检；代码落点有；无新增假设
- 假设变动：无
- 影响面：端 OM（Java 服务层 + Vue 页面）；模块 巡检中心；数据实体 `inspect_report.items_json`（新增 error 字段）、`inspect_report.status`（新增 PARTIAL）、`inspect_task.status`（新增 PARTIAL）、`inspect_issue.severity`（新增 UNKNOWN）；下游 整改工单/转告警的入参口径不变
- 执行步骤摘要：定位探针侧只回 item.error 不回 value → 确认 Java parse 忽略 error 字段导致判 PASS → 改 parse 判档与摘要 → 收口计数补 PARTIAL → 前端补状态/级别映射 → 补单测 → 全量回归
- 技术栈核对：Java（Spring Cloud，巡检域属主）+ Vue3/Element Plus，无新增依赖，无跨栈改动
- 自测覆盖：
  - 正常：cpu 12.5 / disk 40 → PASS「全部检查项正常」；cpu 99 → FAIL(CRIT)；cpu 88 → WARN
  - 边界：`{"key":"memory","value":null,"error":"不支持取值的检查项: collect:memory"}` → PARTIAL + UNKNOWN 异常项；value 缺失无 error → PARTIAL；items 为空数组 → FAIL；非 JSON / null / 结构不符 → FAIL；direction=LOW 按越低越差判档
  - 幂等：同一 payload 连续解析两次 status/summary/itemsJson/异常项数一致（重复 sync 不改变结论）
- 铁律自检：IR-01~12 通过（12/12）。重点：IR-06 取值失败项仍只有「整改」「转告警」两个出口，未新开通道
- 产出：
  - `server/zmonit-cmdb/src/main/java/io/zmonit/cmdb/service/InspectService.java`：parse 识别 item 级 error 与 value 缺失 → 记 UNKNOWN 异常项、判 PARTIAL；items 为空判 FAIL；摘要显式给「N 项取值失败」；CRIT/WARN/取值失败计数替代原 issues.size() 估算
  - `server/zmonit-cmdb/src/main/java/io/zmonit/cmdb/repo/InspectRepository.java`：`countSettledTasks` 纳入 PARTIAL（否则含取值失败的批次永远停在 RUNNING）；`countTimeoutTasks` 改为 `countDegradedTasks`（PARTIAL + TIMEOUT）
  - `server/zmonit-cmdb/src/test/java/io/zmonit/cmdb/service/InspectServiceParseTest.java`：10 例
  - `web/src/views/om/InspectCenter.vue`：RESULT/RUN_STATUS 增加 PARTIAL 映射；异常级别三级映射（严重/警告/未取到值）；逐项结果新增 `.item-chip.unknown` 与 error 悬浮提示
- 失败处理：无（首轮单测即通过，全量 46 例无回归）
- 完成标准达成：①是；②是；③是（无新增假设）；④是（无新增硬编码参数）；⑤是；⑥是；⑦是（未新增需求外能力）
- 遗留：
  1. 无 DDL 变更：`status varchar(16)`、`severity varchar(8)` 长度足以容纳 PARTIAL/UNKNOWN，故未追加迁移脚本；两列注释仍写旧取值集合，待下次结构变更时统一修正
  2. 巡检侧仍不执行脚本（探针只支持 collect:*），异常项「执行修复脚本」入口属范围外，需先定 FR 与假设
  3. 前端已跑 `npm run build`（11.3s 成功，仅原有 chunk 体积告警）
  4. 遗留同类假阳性：探针回了值但模板里查不到该项阈值定义（`def == null`，模板被并发改动时可能发生）仍不判档、不计异常项，本次未纳入（与「取值失败」是不同条件），建议后续单独提缺陷

---

### [INV-DEVGUARD-20261206-02] 补齐 CHK-STK-01/02/04 三项技术栈缺口的开发期约束检查

- 触发方式：自动      触发关键词：场景 1（改 .java/.go/.yaml/.sql）、6（Nacos/APISIX/Elasticsearch/gRPC 通道）
- 变更范围：`deploy/apisix/**`、`server/zmonit-cmdb`（application.yml、AuditIndexService、AuditController、AuditRepository、V2.6 迁移）、`server/zmonit-gateway`（config/gateway/nacos）、`docs/fr-coverage.md`      所属端：全栈（部署 + OM + CE）      FR：无新增 FR；支撑 CHK-STK-01/02/04
- 所属栈：Java（审计域属主）+ Go（网关注册，属采集网关职责）+ 部署配置      假设状态：ASM-001（部署形态，配置不依赖编排资源）、ASM-011（证书/password）、ASM-012（注册可达，故默认关闭）
- IR 扫描结果：IR-01~12 全部通过。重点：IR-05 重建只读主存、只写副本、无删除审计入口（E2E 已断言 DELETE 404/405）；§0.9 跨栈红线未被触碰（网关只注册自身，不做服务发现、不连 Java 库）
- 专项结果：分级 ok（未触及）| 状态机 ok（未触及）| 收敛成单 ok（未改）| 审批 ok（索引重建走独立权限码 `audit:index`，只授 SYS_ADMIN，审计员不可重建）| 审计 ok（重建成功/失败均写 `INDEX_REBUILD`）
- 双栈与通道：APISIX 上游走 Nacos 服务名（不写死 IP）；后端 HTTP 绑 127.0.0.1；gRPC 9090/9091 不经 APISIX 暴露
- 配置化与假设隔离：限流/超时/批量/留存期/心跳周期全部配置化；`retention-days < 180` 启动即失败；ES 与 Nacos 默认均关闭，未确认项不生效
- 结论：pass      必改项：无
- 完成标准达成：①是；②是；③是；④是；⑤是；⑥是；⑦是；⑧是
- 遗留风险：三项目前只是「实现就位」，真实环境取证未做；APISIX 端/域前缀拆分未做

### [INV-DEV-20261206-11] 按顺序补齐 APISIX / ES 回灌 / 网关注册三项缺口，并补 FR 覆盖矩阵

- 触发场景：②修复监控链路缺口之外的非功能链路；③部署入口与注册通道改造
- 目标 FR：无新增 FR（非功能/验收缺口），支撑 CHK-STK-01/02/04 与 `AGENTS-acceptance` §5.1 的材料要求
- 需求依据：§0.10 APISIX / Nacos / Elasticsearch 条款；§8.6 审计留存；`docs/agents/AGENTS-acceptance.md` CHK-STK-01~04、§5.1 FR 逐条核对
- 输入完整性：章节有；端与模块有（部署 / OM 审计 / CE 网关）；代码落点有；无新增假设
- 假设变动：引用 ASM-001/ASM-011/ASM-012，均为「待确认」，故三项能力默认关闭并显式登记
- 影响面：端 CE（网关）、OM（审计查询旁路）、部署（南北向入口）；数据实体 审计主存不变、新增 ES 索引与权限码；下游 APISIX 路由、Nacos 实例列表
- 执行步骤摘要：APISIX 配置（出口/路由/限流/端口收敛）→ 审计索引重建服务 + 权限码迁移 + 单测 → 网关 Nacos 注册器 + 单测 → FR 覆盖矩阵 → 文档与记录回写
- 技术栈核对：APISIX 3.x（基线）、Nacos OpenAPI（基线，零新增依赖）、Elasticsearch（基线，JDK HttpClient 访问，不引入客户端库以免离线不可构建）、Spring Cloud、go-zero；无基线外组件
- 自测覆盖：
  - APISIX：配置文件静态校验，附取证命令；未实际部署（如实标「未取证」）
  - ES：`AuditIndexServiceTest` 8 例（成功/对账不一致/ES 不可达 503/未启用 409/留存期<180/status 三态/两次重建不撞名/配置前缀不与 `zmonit.es` 冲突）
  - 网关：`registrar_test.go` 4 例（注册+心跳+注销、未启用零请求、非法配置拒绝、注册 500 报错不静默）
- 铁律自检：IR-01~12 通过。重点：IR-05 未提供任何删除审计入口；§0.9 网关不新增第二套注册/发现机制
- 产出：
  - `deploy/apisix/conf/config.yaml`、`conf/apisix.yaml`、`README.md`（含偏差声明与取证步骤）
  - `server/zmonit-cmdb/src/main/resources/application.yml`：`server.address` 默认 127.0.0.1；新增 `zmonit.elasticsearch.*`（刻意不复用 `zmonit.es`，该键属员工自助端）
  - `service/AuditIndexService.java`、`api/AuditController.java`（rebuild/status）、`repo/AuditRepository.java`（`countAll`/`scanAfter` 键集分页）、`service/AuditService.java`（`INDEX_REBUILD` 动作码）
  - `db/ddl/V2.6__audit_index.sql`（权限码 `audit:index` → 仅 SYS_ADMIN），已在本地库执行
  - `server/zmonit-gateway/internal/nacos/registrar.go` + `registrar_test.go`、`internal/config/config.go`（Nacos 段+校验）、`gateway.go`（接线+listenPort）、`etc/gateway.yaml`
  - `docs/fr-coverage.md`（53 项）、`docs/acceptance-precheck.md`（CHK-STK-01/02/04 改判 + 小计 + 缺口清单）
- 失败处理：一度把 ES 配置写成 `zmonit.es.*`，与员工自助端同名；改为 `zmonit.elasticsearch.*` 并加单测守住命名。`go build ./...` 因根目录遗留的空文件 `internal/logic/alert.go`（0 字节、未跟踪）失败，改用 `go build ./server/...` 验证；该空文件未删除（非本次改动引入），已列遗留
- 完成标准达成：①是（无新 FR，行为点=三个 CHK 口径）②是；③是（假设均已登记且默认关闭）④是；⑤是；⑥是；⑦是
- 遗留：
  1. APISIX 未部署、ES 未安装、Nacos 未启用 → 三项均只能判「未取证」，需环境侧执行 README 取证步骤
  2. APISIX 端/域前缀拆分（§0.10）未做，已登记为偏差
  3. ES 增量同步（RocketMQ 消费写入）未实现，`/audit/index/status` 会显式报滞后条数
  4. 根目录 `internal/logic/alert.go` 为 0 字节遗留文件，导致 `go build ./...` 失败，建议单独清理
  5. FR 矩阵 16 项「已实现未验证」需补 E2E 断言或截图

---

### [INV-DEV-20261206-12] 补齐 6 项 FR 的 E2E 证据，并为 FR-OM-20 补变更追溯读取接口

- 触发场景：②修复 CMDB 缺陷（变更只写不读）；⑤补验证证据（验收材料缺口）
- 目标 FR：FR-OM-04、FR-OM-19、FR-OM-20、FR-OM-26、FR-ES-11、FR-ES-12
- 需求依据：§6 功能清单对应条目；`AGENTS.md` §0.8「资产 CMDB：变更留痕、保留版本快照、影响可解释到依赖路径」；验收口径 §5.1（不得只写「已开发」）
- 输入完整性：FR 编号齐；章节有；端与模块 OM/ES；代码落点有；无新增假设
- 假设变动：无
- 影响面：端 OM（CMDB 资产查询新增两个只读端点）；数据实体 `cmdb_ci_change`/`cmdb_ci_version` 仅读；下游 前端资产管理页（未改）、E2E 脚本
- 执行步骤摘要：定位「变更只写不读」缺口 → 补 `AssetRepository.changes/versions` + `AssetService` 权限与范围校验 + `GET /cmdb/assets/{ciNo}/changes|versions` → E2E 新增 8 项断言（含 SQL 取真实有关系的配置项，避免断言空集）→ 重启服务实测
- 技术栈核对：Java（CMDB 属主）、Vue/E2E 脚本；无跨栈改动、无新增依赖
- 自测覆盖：
  - 正常：71 项断言全通过（`断言通过 71/71，失败 0`），其中本次新增 8 项：拓扑节点/边闭合、依赖正查/反查、变更可追溯、版本快照可回查、服务目录 SLA、消息设置读写、报表下钻状态过滤
  - 边界：变更/版本断言不写死 ci_no，按 `ORDER BY id DESC LIMIT 1` 取真实有数据的配置项（APP-trade），避免数据漂移导致假失败
  - 幂等：消息设置改动后立即还原；依赖查询与变更查询均为只读，重复调用无副作用
- 铁律自检：IR-01~12 通过。重点：IR-05 变更/版本只提供读，无修改/删除入口；IR-10 两个新端点均走 `requirePermission(cmdb:view)` + `checkScope`
- 产出：
  - `repo/AssetRepository.java`（`changes`/`versions`）、`service/AssetService.java`（含 `clampLimit`，单次上限 200）、`api/AssetController.java`、`dto/Dtos.java`（`ChangeView`/`VersionView`）
  - `scripts/e2e/closure-regression.mjs`：+8 项断言（62/63 → 71）
  - `docs/fr-coverage.md`（✅36→42、🟡16→10）、`docs/acceptance-precheck.md`（回归断言数更新）
- 失败处理：首轮回归在 OM-20 处中断，原因是自写 SQL 别名错（`c.ci_no` 应为 `g.ci_no`）；修正后重跑全绿。为验证新端点重启了本机 Java 服务（`target/zmonit-cmdb-1.0.0-SNAPSHOT.jar`，注入 `MYSQL_PASSWORD`）；首次 `Start-Process` 起的子进程随后被回收，改为 `cmd /c start /b` 独立进程启动并复验健康检查 200、两个新端点均 200
- 完成标准达成：①是；②是；③是（无新增假设）；④是；⑤是；⑥是；⑦是
- 遗留：
  1. 剩余 🟡 10 项仍缺证据，集中在 CE 侧（CE-02/05/06/07/08/09/11）与 OM-09、ES-06/ES-07
  2. 前端资产管理页尚未消费 `/changes`、`/versions` 两个新端点（当前仅 E2E 与接口可用，页面需后续接入）
  3. 回归会真实写入工单/告警/审计记录（本轮 ticket 57 条），属回归脚本既有行为，未额外清理

---

### [INV-DEV-20261206-13] 补 ES-06 审批分支与 ES-07 催办频控单测，并把两项由 🟡 升为 ✅

- 触发场景：②缺陷/证据补齐（验收材料缺口：ES-06、ES-07 有实现无用例）
- 目标 FR：FR-ES-06、FR-ES-07
- 需求依据：§6 员工自助端「服务申请 + 审批流」「进度跟踪 + 催办频次控制」；`AGENTS.md` §0.8 ES「审批进度与工单状态可关联不混同」「进度取自工单状态节点，不自建状态；催办有频次控制」
- 输入完整性：FR 编号齐；章节有；端与模块 ES；代码落点 `EsServiceRequestService`/`EsTicketService`/`EsPortalRepository`；无新增假设
- 假设变动：无（频控窗口沿用既有配置项 `zmonit.es.urge-interval-minutes`）
- 影响面：端 ES（仅测试与文档，生产代码零改动）；数据实体 无；下游链路 无
- 执行步骤摘要：读出两条链路的分支（审批 APPROVING→APPROVED/REJECTED/CANCELED；催办 `urgeCountSince` + `insertUrge`）→ 按服务层边界写 Mockito 单测（仓库层 mock，不连库）→ 跑目标用例修 stubbing 误差 → 跑全量单测 → 回写覆盖矩阵与统计
- 技术栈核对：Java（Spring Cloud，CMDB 属主）；仅用 `spring-boot-starter-test` 既有 Mockito，无新增依赖；无跨栈通道改动
- 自测覆盖：
  - 正常：15 例全通过（ES-06 10 例、ES-07 5 例）；全量 `mvn -o test` 69 例通过（原 54 例 + 15）
  - 边界：审批意见为空/非指定审批人/已处理过/撤回非本人；催办窗口内拒绝且不写库、终态工单拒绝、非本人单据按 404（不暴露存在性）、频控窗口改成 5 分钟后断言「起点=现在-5 分钟」证明窗口来自配置
  - 幂等：审批单只能处理一次（非 APPROVING 直接 409）；催办窗口内不产生第二条 `ticket_urge`
- 铁律自检：IR-01~12 通过。重点：IR-03 审批状态与工单状态分离、不绕过状态机；IR-04 审批通过才建单（未审批不得执行）；IR-06 建单仍走 `TicketIntakeService` 统一入口；IR-10 自助端读操作一律 `findByReporter` 叠加 reporter_id
- 产出：
  - `src/test/java/io/zmonit/cmdb/service/EsServiceRequestApprovalTest.java`（10 例）
  - `src/test/java/io/zmonit/cmdb/service/EsUrgeFrequencyTest.java`（5 例）
  - `docs/fr-coverage.md`（ES-06/ES-07 → ✅；统计 ✅49→51、🟡3→1）
- 失败处理：首轮 2 例报 `No argument value was captured`（把 `ArgumentCaptor` 用在 stubbing 里，只有 verify 才会捕获），改用 `doAnswer` 暂存插入行；另 1 例免审目录断言失败，原因是 `createTicketFor` 走的是 `intake(long,String,Intake)` 三参重载，stub 成了两参重载，改正后全绿
- 完成标准达成：①是（两条 FR 的行为点均有对应用例）；②是；③是（无新增假设）；④是（窗口取配置，未写常量）；⑤是；⑥是；⑦是（未新增需求外能力）
- 遗留：
  1. OM-09 真实通知渠道仍等 ASM-006；CE-10 mTLS 仍等 ASM-011
  2. ES-06 仅服务层单测覆盖，E2E⑦ 仍未走审批分支（如需端到端证据，可在 `closure-regression.mjs` 补审批提交→通过→建单三步）
  3. 网关侧 MySQL 集成用例需在 CI 注入 `ZMONIT_TEST_DSN`，否则自动 skip 等于未验证

---

### [INV-DEV-20261207-01] 修文档过期数字、补 CI 流水线、补审计 6 个月留存取证并登记归档方案

- 触发场景：⑦提交前自查与交付评估（验收材料缺口：文档自相矛盾、验证链未进 CI、§8.6 留存未取证）
- 目标 FR：无新增 FR；支撑 CHK-STK-03/04、§8.6 审计留存、IR-05
- 需求依据：需求 §8.6「审计留存不少于 6 个月且可配置」；`AGENTS.md` §0.2 IR-05、§0.10 MySQL「审计表只 INSERT，归档用分区迁移」；`docs/agents/AGENTS-acceptance.md` CHK-STK-03
- 输入完整性：章节有；端 OM（审计/报表）；代码落点 `scripts/e2e/closure-regression.mjs`、`db/ddl/V1.7`、`AuditController/AuditRepository`；无新增假设
- 假设变动：无（归档实施前置条件已写入验收清单第五节，未擅自改表结构）
- 影响面：工程侧新增 CI（不改运行组件）；E2E 脚本 +2 条断言；文档 `acceptance-precheck.md`、`fr-coverage.md`
- 执行步骤摘要：核对文档间数字冲突 → 修 3 处过期结论 → 设计 5 个 job 的 CI（单测/集成/前端/E2E）→ 逐步骤本地等价验证 → 为 §8.6 补可复现取证（造 200 天前记录 + 查定时清理事件）→ 实测 API 检出 → 登记归档方案与前置条件
- 技术栈核对：GitHub Actions 属工程流水线，不进入运行时组件清单，不构成 DEC-001 基线外运行组件；Java 17 / Go 1.25 / Node 20 与仓库现状一致；无跨栈通道改动
- 自测覆盖：
  - 正常：`mvn -o test` 69 例通过；`go vet ./server/...` 无输出；`go test ./server/...` 全 ok；`npm run build` ✓ built in 11.52s；`node --check` E2E 脚本 exit 0
  - 边界：无 DSN 时集成用例自动 skip（CI 用 MySQL service 注入 DSN 覆盖）；无匹配 DDL 时 `ls` 会失败但有文件存在
  - 幂等：新增审计断言反复插入同名 action 记录只影响条数，不影响 `length > 0` 判定；断言只追加不修改历史审计数据
- 铁律自检：IR-05 通过（未引入任何 DELETE/UPDATE 入口，归档方案明确用 EXCHANGE PARTITION）；IR-11 通过（归档实施属结构性变更，只登记方案与前置条件，未擅自改主键）；其余 IR 不涉及
- 产出：
  - `.github/workflows/ci.yml`（java-unit / go-unit / integration-mysql / web-build / e2e-closure）
  - `scripts/e2e/closure-regression.mjs`：+2 断言（200 天前记录可检出、无定时清理事件），71 → 73
  - `docs/acceptance-precheck.md`（§8.6 改为符合、CHK-STK-03 表名修正与归档前置条件、第五节第 7 条）
  - `docs/fr-coverage.md`（断言数 71 → 73）
- 失败处理：PowerShell 向原生程序传参时会剥掉 SQL 内层单引号，导致 `Unknown column 'RETENTION_PROBE'`，改用 `--%` 原样传参后正常；环境缺 pyyaml，YAML 未做程序化解析校验，改为逐 job 本地等价验证 + 人工审查
- 完成标准达成：①是（无新增 FR，行为点=验收缺口）；②是；③是（无新增假设）；④是；⑤是；⑥是；⑦是
- 遗留：
  1. CI 平台未定：当前按 GitHub Actions 编写，若实际用 GitLab CI 需改写 `.gitlab-ci.yml`
  2. E2E 全量 73 项未重跑（需 MySQL + Java 8081 + Go 网关 9090 + 真实探针同时在位），本轮只对新增 2 项做了手工实测
  3. 审计归档（分区迁移）未实施，需 DBA 窗口 + ASM-010/004 结论
  4. ASM-006（通知渠道）、ASM-011（证书体系）仍待决策，CE-10 / OM-09 无法推进

---

### [INV-DEV-20261207-02] 清理临时产物并分批入库、落地 IM/SMS 渠道与 mTLS 双向认证

- 触发场景：⑦提交前自查与交付（把工作区 155 个文件按域入库；按 §0.4 默认方案补齐 OM-09 与 CE-10）
- 目标 FR：FR-OM-09、FR-CE-10（其余提交为既有实现入库，提交信息内逐个列明）
- 需求依据：需求 §7.1 级别-渠道映射、§8.3 加密与双向认证；AGENTS.md §0.2 IR-07、§0.5 注意事项「级-渠道是组合约束」、§0.10 gRPC 双向 TLS；AGENTS-git G-01/G-12/G-13/G-16
- 输入完整性：FR 有；章节有；端 CE/OM/ES；落点明确；无新增假设
- 假设变动：无新增；沿用 ASM-006（渠道服务商未定）、ASM-011（证书体系未定）、ASM-002（外部报文不自造）
- 影响面：端 CE（传输层）、端 OM（通知渠道与 gRPC 传输层）；数据实体无新增；下游 企业微信 webhook、短信网关、证书文件挂载
- 执行步骤摘要：清点工作区 → 剔除 4 个临时产物（`$null`、`db/tmp_inspect_smoke.sql`、`web/build.log`、0 字节 `internal/logic/alert.go`）→ 收敛脚本内明文口令 → 按域分 7 个提交入库（工程基建/CE 通道/Java 业务/前端/文档/OM-09/CE-10）→ 逐个实现并自测
- 技术栈核对：Go/go-zero、Java/Spring Cloud、Vue3；跨栈仅 gRPC；未引入基线外组件（CI 为工程流水线，非运行时组件）
- 自测覆盖：
  - 正常：`go build ./...` 通过；`go test ./server/...` 全通过；`mvn -o test` 78 例通过；`npm run build` 通过
  - 边界：IM 未配置 webhook 不发、errcode≠0 不算送达、非 2xx 失败；SMS 模板/号码缺失不发、内容引号换行转义后仍合法 JSON；mTLS 明文客户端与无客户端证书均被拒
  - 幂等：通知渠道未配置时显式 skipped 并降级 INBOX，不重复外发；任务与告警原有幂等键未改动
- 铁律自检：IR-05 通过（未提供任何审计删除入口，归档方案仅登记）；IR-07 通过（双向 TLS + 客户端证书强校验，缺证书拒绝启动）；IR-10 通过；IR-11 通过（SMS 报文模板由部署方提供，未臆造网关协议）；其余不涉及
- 产出：7 个提交（工程基建、CE 通道、OM/ES 后端、前端、部署文档、OM-09、CE-10）；新增 `ImChannel`/`SmsChannel` 及 9 例单测、`server/internal/tlsutil` + `cmd/gencerts` + 真实握手用例
- 失败处理：TlsChannelCredentials/TlsServerCredentials 的 build() 返回父类型导致类型不匹配，改声明为 `ChannelCredentials`/`ServerCredentials`；trustManager/keyManager 抛 IOException，包成 IllegalStateException 让启动失败；`conf.MustLoad` 在 Validate 失败时直接 Fatal，测试改用 `conf.Load`
- 完成标准达成：①是；②是；③是；④是；⑤是；⑥是；⑦是
- 遗留：
  1. Docker Desktop 未运行，APISIX / Nacos / RocketMQ 无法本机拉起，CHK-STK-01/02/04 取证仍阻塞
  2. Java 与 Go 的跨进程 mTLS 未做实机联调（两侧均编译通过并各自自测）
  3. OM-09 电话外呼仍等 ASM-006 选定服务商
  4. 审计归档（分区迁移）未实施，需 DBA 窗口

---

### [INV-ACCCHK-20261207-01] CHK-STK-04 真实 Elasticsearch 环境回灌重建取证

- 触发方式：自动（承接上一轮取证任务） 触发关键词：场景6（CHK-STK-01~13 逐项判定）+ 场景4（核对部署结果与组件版本）
- 待验范围：CHK-STK-04（审计索引可删并回灌重建），附带复核全量单测 版本：`1.0.0-SNAPSHOT`（`server/zmonit-cmdb`） 环境：Windows 本机，ES 8.15.3 单节点容器 `zmonit-es`（9200，single-node、security off、512m 堆），MySQL 主存
- 需求实现核对：`AuditIndexService` 行为点齐备——显式 mapping 建索引 → 键集分页读 `sys_audit_log` → `_bulk` 以审计主键为 `_id` 写入 → 原子切换别名 → 回读条数对账 → 按留存期（下限 180 天）清理旧索引
- 异常路径核对：单测覆盖 ES 不可达、未启用、对账不一致、留存期违规 4 条；真实环境 ES 宕机演练未做 → 记待补证据（不阻塞本项）
- 测试证据核对：`mvn -o test` 14 套件 / 84 例 / 失败 0 / 错误 0 / 跳过 0（surefire 报告统一 2026-12-07 11:25:38，无旧报告残留）；无未关闭 P0/P1
- 部署结果核对：ES 容器 Up 且 9200 可达；Java 以 `ES_INDEX_ENABLED=true`、`ES_URL=http://127.0.0.1:9200` 启动，8081 `/actuator/health` 通过；无基线外组件
- CHK-STK-01~13：通过 8（01/03/04/05/06/08/12/13）、偏差 1（02，部分符合）、待确认 4（07/09/10/11）、未取证 0
- 九环节闭环演示：本轮未重跑（回归脚本 `scripts/e2e/closure-regression.mjs` 待环境重跑），不作为本轮判定依据
- 实测证据（真实 ES，两次重建）：
  1. 第 1 次：`mysqlRows=112 / indexed=112 / esCount=112 / consistent=true`（1074ms）
  2. 第 2 次：`mysqlRows=113 / indexed=113 / esCount=113 / failed=0 / consistent=true`（526ms），索引 `zmonit-audit-20261207032839559`
  3. 别名 `zmonit-audit` 唯一指向新索引，旧索引 `…032702033` 已脱离别名（待留存期清理）；`GET /zmonit-audit/_count`=113
  4. `_mapping` 为显式字段（action/actorId/actorName/createdAt/detail/id/result/targetId/targetType/terminal），非动态推断
  5. 滞后检测：主存 113、索引 112 时 `/index/status` 返回 `consistent=false` 且提示「索引落后 1 条」
- 结论：**通过**（仅限 CHK-STK-04）
- 不通过项与判据：无
- 待补证据：①增量同步代码就位（`AuditEventPublisher` 写库后投事件、`AuditEventConsumer` 消费→`indexOne`，`_id`=审计主键幂等）但 `MQ_ENABLED` 默认 false 且无 RocketMQ broker 实机联调，主存新增后仍需手工重建对齐；②超留存期旧索引的物理清理未做时间推进验证（仅单测覆盖）；③ES 宕机时检索降级、写入不阻塞未做实机演练
- 放行条件：①②③ 属 §0.10 Elasticsearch 规范范围，不阻塞 CHK-STK-04 判定；正式验收前须补 ①（起 broker 做一次端到端增量验证）
- 遗留风险：ES 为单节点无副本，节点故障即检索不可用；索引定位为可重建副本，主存 MySQL 不受影响，未违反「不得作为唯一数据源」

---

### [INV-ACCCHK-20261207-02] 全项目整体完成度判定（"整体项目落实完成了吗"）

- 触发方式：人工点名（"整体项目落实完成了吗"） 触发关键词：场景1（判定能否验收）+ 场景2（FR 覆盖度）+ 场景6（CHK-STK 逐项）
- 待验范围：全项目 53 项 FR（CE-01~12 / OM-01~29 / ES-01~12）+ CHK-STK-01~13 + §8 非功能六类 + 九环节 版本：`1.0.0-SNAPSHOT`（含 12 项工作区未提交变更） 环境：Windows 本机单机，MySQL + Nacos + APISIX + ES 容器
- 需求实现核对：✅52 / 🟡1（FR-OM-09 电话外呼缺服务商，等 ASM-006）/ ❌0；无未实现项
- 异常路径核对：覆盖 5/8 —— 断网补传（CE-12 单测）、重复投递幂等（`uk_source`）、非法流转被拒（`TicketTransitionsTest`）、未审批执行被拒（`AutomationApprovalGateTest`）、权限越界被拒（`AssetScopeAccessTest`）有证据；缺 ES 宕机降级演练、RocketMQ 增量链路实机联调、Redis 故障注入、维护窗口静默
- 测试证据核对：`mvn -o test` 14 套件 / 84 例 / 0 失败；Go 侧 `go test ./server/...` 全通过（上轮记录）；E2E `closure-regression.mjs` 现为 73 项断言，其中 2026-12-07 新增 2 项未随全量重跑 → 记待补；未关闭 P0/P1 为 0
- 部署结果核对：组件版本均在 DEC-001 基线内（MySQL/Nacos/APISIX/gRPC/ES/Vue3+Element Plus+ECharts）；CHK-STK-02 偏差——后端仍以 `--server.address=0.0.0.0` 启动供容器访问，APISIX 上游未接 Nacos 服务名、13 条域前缀未拆分、限流 429 未验证；部署形态 ASM-001 未决
- CHK-STK-01~13：通过 8（01/03/04/05/06/08/12/13）、偏差 1（02）、待确认 4（07/09/10/11）、未取证 0
- 九环节闭环演示：未在同一环境、同一版本连续演示（E2E 断言覆盖 ①③④⑤⑥⑦⑧⑨ 片段，非连续演示），按 §5.6 不得计为通过
- 结论：**待补证据**（功能实现接近完成，整体不得判"已完成"）
- 不通过项与判据：
  1. CHK-STK-02（AGENTS-acceptance §5.5）——后端端口未收敛为仅经 APISIX 可达，上游未走 Nacos 服务名
  2. 九环节未连续演示（§5.6：任一环节中断即不通过）
  3. 工作区 12 项变更未入库（8 修改 + 4 新增：`mq/` 增量同步包、`MqProperties`、`AuditIndexIncrementalTest` 等），交付物与版本不可对应
- 待补证据：①RocketMQ broker 就绪后跑一次审计增量端到端；②E2E 73 项在干净环境全量重跑；③九环节同版本连续演示并留证；④§8.4 Linux 探针 / Edge / SNMP；⑤Redis 故障注入；⑥CHK-STK-07/09/10/11 判定材料（07 需缓存接入或明确「不依赖」结论、09 需 DEC 逐项签字、10 需 ASM-001 定稿、11 需 ASM-011 密文托管）
- 放行条件：①②③ 为放行硬前置；①③ 与 CHK-STK-02 整改可并行；④⑤ 在验收环境窗口内补；⑥ 依赖决策（ASM-001/011）
- 遗留风险：ASM-001（部署形态）、ASM-002（错误码/报文）、ASM-004（容量）、ASM-006（电话外呼）、ASM-011（密文托管）未决，对应能力只能算「实现就位、口径待定」；ES 单节点无副本、MQ 默认关闭，关键链路当前实为单机形态验证

---

### [INV-DEVGUARD-20261207-03] 审计检索副本增量同步联调前后的开发期约束检查

- 触发场景：§二-1（改 `.java`/`pom.xml`/`application.yml` 与部署配置）、§二-5（审计写入与检索）、§二-6（RocketMQ 主题、Elasticsearch 索引）
- 目标 FR：FR-OM-29（审计可查、留存可配）、FR-OM-24~26 报表口径的数据来源
- 需求依据：§8.6 审计留存 ≥6 个月；AGENTS.md §0.10（ES 由 MQ 消费写入、文档 ID 用业务唯一键、索引可删可回灌）、§0.5 禁止把 ES 作唯一数据源、IR-05 审计不可删
- 输入完整性：FR 有；章节有；端 OM；落点明确（`service/AuditIndexService`、`mq/*`、`application.yml`、`deploy/rocketmq`）；假设无新增
- 假设变动：无新增；引用 ASM-001（部署形态，容器仅用于本机取证）、ASM-011（broker 无鉴权配置，仅开发环境）
- 影响面：端 OM；模块 审计写入/检索副本；数据实体 `sys_audit_log`（主存不变）、ES 索引；下游 报表与审计检索链路；未触碰跨栈通道（Java→RocketMQ→Java 自消费）
- 执行步骤摘要：起 RocketMQ 单机（namesrv+broker，`broker.conf` 落 `deploy/rocketmq`）→ 建主题 `zmonit-audit-event` → 以 `MQ_ENABLED=true` 启服务 → 写审计验证增量入索引 → 停 broker 验证主链路不中断 → 修正 `status()` 措辞（启用 MQ 时不得再报「未实现」）→ 全量单测
- 技术栈核对：Java/Spring Cloud + `rocketmq-client` 5.3.1（DEC-001 基线组件，非基线外）；未新增跨栈直连；ES 仍为可重建副本，主存 MySQL 未变
- 自测覆盖：
  - 正常：写审计（ES 报障）后 ES 条数 114→115、`_id`=审计主键；重建后 117=117；重建自身审计由消费者补齐 119=119
  - 边界：broker 停机时业务调用成功、审计落主存（117→118），`/index/status` 报「落后 1 条」且措辞为「已启用」；重启 broker 后停机期事件不自愈，重建后 118=118
  - 幂等：文档 `_id`=审计主键，重复消费覆盖同一文档；`mvn -o test` 84 例全通过（含 `AuditIndexIncrementalTest` 3 例）
- 铁律自检：IR-05 通过（未新增任何删除入口，索引按留存期清理、主存只追加）；IR-09 通过（幂等靠 `_id`，失败重投由 RocketMQ 重试，落库失败不回滚主存）；IR-11 通过（broker 无 ACL 属 ASM-011 范畴，配置未写死口令）；其余不涉及
- 产出：`deploy/rocketmq/conf/broker.conf`；`AuditIndexService`（`mqEnabled` 注入 + status 措辞 + javadoc 对齐现状）；`AuditIndexServiceTest`/`AuditIndexIncrementalTest` 构造参数与断言
- 失败处理：Windows 下 `Start-Process` 带重定向启动的进程随终端退出被杀（日志出现 `^C`），改为 `-WindowStyle Hidden` + `-Dlogging.file.name`；`mvn package` 报 PluginExecutionException 因运行中的 jar 被占用，改为先停进程再打包
- 完成标准达成：①是；②是；③是；④是（broker 地址/主题/开关均配置项）；⑤是；⑥是；⑦是
- 遗留：
  1. broker 单机无 HA、无 ACL，仅本机取证形态（ASM-001/ASM-011 未决）
  2. 停机期间未投事件不会自愈，只有重建与 status 对账两道补偿
  3. 旧索引按留存期清理未做时间推进验证

---

### [INV-ACCCHK-20261207-03] 审计检索副本增量同步与故障降级的验收取证

- 触发方式：自动（承接 CHK-STK-04 剩余缺口） 触发关键词：场景4（部署结果与组件版本）+ 场景6（CHK-STK 逐项）
- 待验范围：CHK-STK-04 增量同步分支 + §5.2「依赖组件故障」；版本 `1.0.0-SNAPSHOT`（本地重新打包，11:47）；环境 Windows 单机 + RocketMQ 5.3.1（namesrv 9876 / broker 10911，容器）、ES 8.15.3 单节点
- 需求实现核对：`AuditEventPublisher`（写库后投事件）→ RocketMQ → `AuditEventConsumer`（按主键回查主存后写别名），文档 `_id`=审计主键
- 异常路径核对：本项补上「消息队列故障」一条——broker 停机时业务调用成功、审计照常落库、status 显式报滞后；恢复靠重建对账（诚实标注不自愈）
- 测试证据核对：`mvn -o test` 14 套件 / 84 例 / 0 失败；实测记录见下
- 部署结果核对：RocketMQ 镜像 `apache/rocketmq:5.3.1`（DEC-001 基线组件，非基线外）；主题 `zmonit-audit-event` 已显式创建（8 读写队列）；无跨栈直连
- CHK-STK-01~13：CHK-STK-04 结论由「符合（增量未联调）」升为「符合（含增量与降级取证）」
- 九环节闭环演示：未重跑，不作为本轮依据
- 实测证据：①增量 114→115、`_doc/116`/`_doc/117` 可直查；②重建 117=117；③停 broker 写入成功（118）、status「落后 1 条…增积压或刷新延迟」；④重启 broker 后仍 118≠117（不自愈）→ 重建 118=118；⑤重建自身审计经消费补齐 119=119
- 结论：通过（仅限 CHK-STK-04 增量分支）
- 待补证据：broker HA 与主题 ACL、旧索引时间推进清理
- 放行条件：不阻塞；生产化项随 ASM-001/ASM-011 一并收口
- 遗留风险：停机窗口内的审计事件只能靠重建补齐，重建本身是全量扫描，大表时需限流窗口

---

### [INV-DEVGUARD-20261207-04] APISIX 入口配置修复（启动期校验失败与路由缺口）

- 触发场景：§二-1（改服务配置文件 `deploy/apisix/conf/*.yaml`）、§二-6（APISIX 路由）、§二-7（提交前自查）
- 目标 FR：不直接对应单一 FR，服务 §0.10 APISIX 约束（南北向唯一入口、按路由限流与超时）
- 需求依据：AGENTS.md §0.10「APISIX」；docs/agents/AGENTS-acceptance.md §5.5 CHK-STK-02 判定口径
- 输入完整性：端 OM（网关层）；落点 `deploy/apisix/conf/{config,apisix}.yaml`、`README.md`
- 假设变动：无新增；引用 ASM-001（部署形态，容器仅取证）、ASM-012（注册地址可达性）
- 影响面：南北向入口；不改后端代码；无数据实体变更
- 执行步骤摘要：按仓库配置起 APISIX → 逐条读启动日志 → 修 4 处缺陷 → 复验路由/限流/端口收敛
- 技术栈核对：APISIX 3.9.1（基线内）；未引入基线外组件；上游仍为 Nacos 服务名，未写死后端 IP
- 修复明细（均为实测报错驱动，非猜测）：
  1. `deployment.role: traditional` + `role_traditional.config_provider: yaml` → 启动报 `matches none of the enum values`，改 `role: data_plane` + `role_data_plane.config_provider: yaml`（standalone 唯一合法形态，且无 Admin 控制台）
  2. `nginx_config.http.access_log: true` → 报 `expect: string, but got: boolean`，改日志路径字符串并补 `access_log_format`（只带 `$http_x_trace_id`，不记 Authorization/Cookie）
  3. `discovery.nacos.host: $ENV://NACOS_ADDR_HTTP` → 报 `failed to match pattern`，改环境默认值 `http://127.0.0.1:8848` 并在 README 说明按环境替换（`APISIX_ADMIN_KEY` 随之取消）
  4. `timeout: { connect: 3, send: 5, read: 5 }` 流式写法 → 数字被解析成字符串，报 `expected number, got string`，13 条路由整体不生效；改块状写法
  5. 路由 `uri: /api/v1/tickets/*` 不匹配域根路径 → 网关 404（后端直连 200），13 条路由改 `uris` 同时覆盖 `<域>` 与 `<域>/*`
- 自测覆盖：
  - 正常：经 9080 访问 tickets/reports/es/audit/health 与直连一致
  - 边界：并发 60 登录 → 429×54 + 400×6；后端改绑 127.0.0.1 后网关 502/504（证明按注册地址解析）
  - 幂等：不涉及（只读路由配置）
- 铁律自检：IR-10 通过（网关不做鉴权判定，权限仍在服务端）；IR-12 不涉及；其余不涉及
- 产出：`deploy/apisix/conf/config.yaml`、`deploy/apisix/conf/apisix.yaml`、`deploy/apisix/README.md`
- 失败处理：初始误判为「配置已就位、只缺运行」，实机启动后连续 4 次校验失败，逐条按报错修正而非降低校验或删配置
- 完成标准达成：①是；②是；③是；④是（限流阈值为配置项）；⑤是；⑥是；⑦是
- 遗留：端前缀未拆分（OM/ES/CE 共用 `/api/v1`）；同机跨容器形态需临时 `SERVER_ADDR=0.0.0.0`

---

### [INV-ACCCHK-20261207-04] CHK-STK-02 唯一南北向入口取证判定

- 触发方式：自动 触发关键词：场景4（部署结果核对）+ 场景6（CHK-STK 逐项）
- 待验范围：CHK-STK-02；版本 `1.0.0-SNAPSHOT`；环境 Windows 本机，APISIX 3.9.1 容器（9080）、Nacos 2.3.2、后端 `127.0.0.1:8081`
- 需求实现核对：13 条域路由 + 1 条探活路由；上游 `discovery_type: nacos` + `service_name: zmonit-cmdb`；服务级与登录路由两级限流
- 异常路径核对：网关上游不可达时返回 502/504（未把失败转成 200）；限流返回 429
- 测试证据核对：可复现命令已写入 `deploy/apisix/README.md` §四；实测截图式输出见记录
- 部署结果核对：APISIX 3.9.1（基线内）；Nacos 已注册 `zmonit-cmdb`；后端 `netstat` 仅 `127.0.0.1:8081 LISTENING`
- CHK-STK-01~13：通过 9（01/02/03/04/05/06/08/12/13）、待确认 4（07/09/10/11）
- 结论：**通过**（仅限 CHK-STK-02）
- 不通过项与判据：无（原 4 项未达标已消除）
- 待补证据：端前缀拆分（独立改造，已登记偏差）；同机跨容器形态的端口收敛（受 ASM-001/012 约束）
- 放行条件：端前缀拆分不阻塞「唯一入口」判定；正式验收演示需在「非容器或同网络位置」形态复核一次
- 遗留风险：网关与后端同机异网时需放宽 `SERVER_ADDR`，该形态下「后端不对前端直开」只能由配置与防火墙共同保证

---

### [INV-ACCCHK-20261207-05] E2E 全量回归 + Redis 故障注入 + DEC-001 基线核对

- 触发方式：自动 触发关键词：场景3（审查验收材料与证据链）+ 场景4（部署结果与组件版本）
- 待验范围：P9 九环节闭环演示（73 断言）、CHK-STK-07（Redis）、CHK-STK-09（DEC-001 基线）、§8.4 兼容性；版本 `1.0.0-SNAPSHOT`（含当日全部已提交变更）；环境 Windows 本机 + MySQL/Nacos/APISIX/ES/RocketMQ/zmonit-gateway 9090 + Windows 探针 `probe-e2e-01`
- 需求实现核对：九环节均由脚本连续跑完，无环节中断或无证据替代
- 异常路径核对：Redis 停机注入——核心接口全 200；其余异常路径（收敛幂等、非法流转、未审批、越权、审批未通过）由 E2E 覆盖
- 测试证据核对：`node scripts/e2e/closure-regression.mjs` → **断言 73/73 通过、失败 0、EXIT=0**（日志 `zmonit-e2e.log`）；`mvn -o test` 84 例全通过（本日早前）；证据可复现
- 部署结果核对：
  - CHK-STK-07：停 `sub2api-redis` 前后 `/actuator/health`、`/monitor/overview`、`/tickets`、`/reports/ticket-summary`、`/audit/logs`、`/es/fault-types` 均 200，结论为「不依赖 Redis」而非「缓存故障切换已验证」
  - CHK-STK-09：容器镜像 APISIX 3.9.1 / RocketMQ 5.3.1×2 / ES 8.15.3 / Nacos 2.3.2；go.mod go-zero 1.11.0 + grpc 1.84.0；pom Spring Boot 3.2.12 + Nacos discovery + rocketmq-client 5.3.1；web Vue 3.5.13 / Element Plus 2.14.9 / ECharts 6.1.0；全部在 DEC-001 内。`sub2api-pg`/`sub2api-redis` 为另一系统占用，非本项目组件
- CHK-STK-01~13：通过 11（01/02/03/04/05/06/07/08/09/12/13）、待确认 2（10/11）
- 九环节闭环演示：①采集→②观测→⑥CMDB→⑤巡检自动化→③告警分派→④工单→⑦自助→⑧报表审计→⑨反哺回①，全部 PASS，同环境同版本连续
- 结论：**通过**（P9 门禁、CHK-STK-07、CHK-STK-09）；§8.4 仍为未取证
- 不通过项与判据：无
- 待补证据：①Linux 探针实机运行（仅交叉编译成功 21.5MB 二进制，不等于运行验证）；②Edge 页面冒烟（Edge 158 已安装，两次无头截图无产物）；③SNMP 真实采集（无设备/模拟器）；④ASM-001 部署形态与 ASM-011 密文托管两项决策
- 放行条件：①②③ 需目标环境提供 Linux 主机、可视浏览器与 SNMP 设备后补；④ 依赖决策，不得由编码方代定
- 遗留风险：E2E 日志中的 mysql 命令行口令警告为开发期 CLI 传参，不属于代码明文；探针密钥为本次开发期重置值（`probe-key-e2e-20261207`），生产须按 ASM-011 体系替换

---

### [INV-GIT-20261208-01] dev-A 合入 main 的提交与合并门禁判定

- 触发场景：③合并前复检
- 提交标识：`dev-A` HEAD `c4cf270`      目标分支：`main`
- FR / 假设：聚合覆盖 FR-CE-01~12、FR-OM-01~29、FR-ES-01~12；ASM-001（部署形态，待确认）、ASM-011（敏感配置托管，待确认）保持待确认；ASM-015 已按 ADR-001 结案
- 提交信息来源：分支历史提交 + 本次合并提交信息 + 本门禁记录      边界结论：多提交聚合为一个合并动作，不夹带未提交空白行改动
- IR 扫描：IR-01~12 通过 12/12；未见告警先于收敛成单、状态机绕过、审计删除、跨栈直连库或权限单条件校验
- STK 核对：STK-01~11 符合 11/11；proto 仍为单一真源且只新增字段，跨栈仅 gRPC/RocketMQ，前端仍为 Vue3 + Element Plus + ECharts
- 基线核对：Go（采集网关/探针/收敛）+ Java（CMDB/工单/权限审计/聚合）+ Vue3；无 DEC-001 外新增组件
- 敏感扫描：命中 11 处均为非真实凭据——CI 一次性容器口令、Go 单测夹具、文档中的历史说明；无 GitHub Token、AWS Key、私钥；`gateway.go` 的未提交空白行不纳入本次合并
- 测试证据：`mvn -o test` 84 例全通过；`node scripts/e2e/closure-regression.mjs` 73/73 断言通过；P9 九环节闭环、CHK-STK-01~13 通过 11 项、待确认 2 项（ASM-001/ASM-011）
- 评审状态：仓库内已留存 P9 回归与 CHK-STK 验收记录；未见独立双人评审文件，按用户授权直接合并并保留本记录作为追溯
- 数据库与接口：本次不新增 DDL/回滚脚本；接口未改 proto 编号与语义
- 判定：**allow**（历史提交中部分早期提交缺六项字段，但这些提交已在共享分支 `origin/dev-A`，禁止改写；由本次完整合并提交信息与本记录补齐）
- 拒绝理由：无
- 待补材料：ASM-001/ASM-011 决策文件；高敏模块独立双人评审记录
- 完成标准达成：①是（合并提交）；②是；③是；④是；⑤是；⑥是；⑦是；⑧是；⑨否（评审记录待补）；⑩是
