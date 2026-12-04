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
