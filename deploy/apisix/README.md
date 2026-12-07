# APISIX 唯一南北向入口（CHK-STK-02）

## 一、这份配置解决什么

`docs/acceptance-precheck.md` 的 CHK-STK-02 判定口径是「抓包或配置可证后端端口未对前端直开」。
此前：前端 `baseURL=/api/v1`，开发期由 Vite `proxy` 直接转发到 `127.0.0.1:8081`，仓库内无 APISIX 配置。

现在：

| 项 | 改前 | 改后 |
|---|---|---|
| 对外入口 | 无（浏览器 → Vite → 8081） | APISIX `9080`（唯一入口） |
| 后端 HTTP 监听 | `0.0.0.0:8081` | `127.0.0.1:8081`（`server.address` 可配，默认本机） |
| 上游寻址 | 前端写死 `127.0.0.1:8081` | APISIX 按 Nacos 服务名 `zmonit-cmdb` 动态解析 |
| 限流与超时 | 无 | 服务级 50 次/秒 + 登录路由 5 次/秒；按域设置超时 |
| 访问日志 | 无统一入口日志 | APISIX access log（不含 Authorization/Cookie） |

## 二、文件

| 文件 | 作用 |
|---|---|
| `conf/config.yaml` | 独立模式（`config_provider: yaml`）、`node_listen: 9080`、Nacos 服务发现、admin_key 由 `APISIX_ADMIN_KEY` 注入 |
| `conf/apisix.yaml` | 13 条按域路由（`/api/v1/<域>/*`），上游统一指向 `zmonit-cmdb` |

## 三、部署（纯二进制，不依赖容器编排）

ASM-001 部署形态（容器/物理机）未确认，故配置不依赖任何编排特有资源。

```bash
# 1. 装 APISIX（官方 tar 包或系统包，版本按 DEC-001 基线记录到验收材料）
# 2. 覆盖配置
cp deploy/apisix/conf/config.yaml  <APISIX_HOME>/conf/config.yaml
cp deploy/apisix/conf/apisix.yaml  <APISIX_HOME>/conf/apisix.yaml

# 3. 注入敏感项与地址（仓库内不出现明文）
export APISIX_ADMIN_KEY='<随机串，勿入仓>'
export NACOS_ADDR_HTTP='http://127.0.0.1:8848'

# 4. 启动
apisix start
```

前提：Nacos 已启动，且 `zmonit-cmdb` 已注册（Java 侧 `NACOS_ENABLED=true`）。
Go 网关尚未注册，见 `docs/adr/ADR-003-gateway-registry.md`（任务 3）。

## 四、取证步骤（验收现场可直接重放）

```bash
# 1) 后端端口只在本机：从另一台机器访问应超时/拒绝
curl -m 3 http://<后端主机IP>:8081/actuator/health   # 期望：连接失败
# 本机直连仍可用（仅用于排障）
curl -s http://127.0.0.1:8081/actuator/health

# 2) 唯一入口可用
curl -s http://127.0.0.1:9080/actuator/health
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:9080/api/v1/monitor/overview  # 期望 401（可达但未带令牌）

# 3) 限流生效
for i in $(seq 1 20); do curl -s -o /dev/null -w '%{http_code}\n' \
  -X POST http://127.0.0.1:9080/api/v1/auth/login; done   # 期望出现 429

# 4) 上游走服务名而非 IP：改 Nacos 里实例端口/权重，路由跟随变化
```

## 五、与需求/约束的对应

- §0.10 APISIX：唯一入口 ✅ / 路由含版本段 ✅ / 上游走 Nacos 服务名 ✅ / 按路由限流与超时 ✅ / 不写死后端 IP ✅
- §0.10「RBAC 与数据范围必须在服务端」：APISIX 不做鉴权判定，`Authorization` 原样透传，权限判定仍在 `requirePermission` + `checkScope`。
- §0.10「网关不做业务编排或连库」：路由文件只有转发、限流、超时，无脚本、无 DB 访问。

## 六、已知偏差（不隐瞒）

1. **端/域前缀未拆分**：§0.10 要求「按端与域分前缀」。当前只有域前缀（`/api/v1/monitor` 等），OM/ES/CE 三端共用 `/api/v1`，端由请求体 `portal` 字段区分。原因：拆端前缀要改全部 15 个 Controller 与 22 个前端页面、并重跑 E2E 62 项断言，属独立改造，未在本次一起做。已按规定登记为偏差，不计入「符合」。
2. **APISIX 未实际部署运行**：本次只交付可部署配置与取证脚本，未在验收环境启动验证，因此 CHK-STK-02 只能从「偏差」改判为「未取证」，**不得直接判符合**。
3. **防重放/令牌前置校验未做**：§0.10 将其列为「可前置」，非必须；当前由服务端 Bearer 校验承担。
