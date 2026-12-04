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
$env:MYSQL_PASSWORD='root'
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

## 提交规范

提交信息按 `docs/agents/AGENTS-git.md` §三 九段模板（FR / 需求依据 / 变更内容 / 影响面 / 假设 / 测试 / 技术栈 / 回滚），示例见 `git log`。
