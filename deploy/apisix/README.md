# APISIX 唯一南北向入口（CHK-STK-02）

## 一、这份配置解决什么

`docs/acceptance-precheck.md` 的 CHK-STK-02 判定口径是「抓包或配置可证后端端口未对前端直开」。

| 项 | 改前 | 改后 |
|---|---|---|
| 对外入口 | 无（浏览器 → Vite → 8081） | APISIX `9080`（唯一入口） |
| 后端 HTTP 监听 | `0.0.0.0:8081` | `127.0.0.1:8081`（`server.address` 可配，默认本机） |
| 上游寻址 | 前端写死 `127.0.0.1:8081` | APISIX 按 Nacos 服务名 `zmonit-cmdb` 动态解析 |
| 限流与超时 | 无 | 服务级 50 次/秒 + 登录路由 5 次/秒（burst 5）；按域设置超时 |
| 访问日志 | 无统一入口日志 | APISIX access log，只带 `$http_x_trace_id`，不记 Authorization/Cookie |

## 二、文件

| 文件 | 作用 |
|---|---|
| `conf/config.yaml` | 独立模式（`role: data_plane` + `role_data_plane.config_provider: yaml`，无 Admin API）、`node_listen: 9080`、Nacos 服务发现、访问日志格式 |
| `conf/apisix.yaml` | 13 条按域路由 + 1 条探活路由，每条同时覆盖 `/api/v1/<域>` 与 `/api/v1/<域>/*`，上游统一指向 `zmonit-cmdb` |

## 三、部署（纯二进制，不依赖容器编排）

ASM-001 部署形态（容器/物理机）未确认，故配置不依赖任何编排特有资源。

```bash
# 1. 装 APISIX（官方 tar 包或系统包，版本按 DEC-001 基线记录到验收材料）
# 2. 覆盖配置
cp deploy/apisix/conf/config.yaml  <APISIX_HOME>/conf/config.yaml
cp deploy/apisix/conf/apisix.yaml  <APISIX_HOME>/conf/apisix.yaml

# 3. 按环境改 discovery.nacos.host（容器内访问 Nacos 时改成容器名/可达地址）
# 4. 启动
apisix start
```

前提：Nacos 已启动，且 `zmonit-cmdb` 已注册（Java 侧 `NACOS_ENABLED=true`）。

## 四、取证步骤（验收现场可直接重放）

```bash
# 1) 后端只在本机：从另一台机器访问应超时/拒绝；本机 netstat 只见 127.0.0.1
ssh <另一台机器> curl -m 3 http://<后端主机IP>:8081/actuator/health   # 期望：连接失败
netstat -ano | findstr :8081                                          # 期望：TCP 127.0.0.1:8081 LISTENING

# 2) 唯一入口可用
curl -s http://127.0.0.1:9080/actuator/health
curl -s -H 'X-User-Id: 1' 'http://127.0.0.1:9080/api/v1/tickets'      # 期望 200，与直连一致
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:9080/api/v1/monitor/overview  # 期望 401（可达但未带令牌）

# 3) 限流生效（并发压登录路由，5/s + burst 5）
seq 1 60 | xargs -P 60 -I{} curl -s -o /dev/null -w '%{http_code}\n' -X POST \
  -H 'Content-Type: application/json' -d '{}' http://127.0.0.1:9080/api/v1/auth/login | sort | uniq -c
# 期望：多数 429，少量 400（400 为后端参数校验）
```

## 五、实测结论（2026-12-07）

| 检查 | 结果 |
|---|---|
| 路由加载 | 13 条域路由 + 探活路由全部通过 APISIX 校验 |
| 经网关可达 | `/actuator/health`、`/api/v1/tickets`、`/api/v1/reports/ticket-summary`、`/api/v1/es/fault-types`、`/api/v1/audit/index/status` 均返回与直连一致 |
| 限流 | 并发 60 次登录：`429 × 54`、`400 × 6`，限流按配置生效 |
| 端口收敛 | `netstat` 仅 `127.0.0.1:8081 LISTENING`；访问 `192.168.100.198:8081` 连接失败 |
| Nacos 发现 | 后端注册 `192.168.100.198:8081`；后端改绑 `127.0.0.1` 后网关返回 `502/504`，证明上游按注册地址解析而非写死 IP |

## 六、已知偏差（不隐瞒）

1. **同机跨容器形态下无法同时满足「只绑本机」与「网关回连」**：APISIX 跑在容器里，需要经宿主 LAN 地址回连后端；后端绑 `127.0.0.1` 时回连不通（实测 502）。取证时用临时 `SERVER_ADDR=0.0.0.0` 打通，结论已在 `docs/acceptance-precheck.md` 标注。部署到「APISIX 与后端同网络位置」（同机二进制或同宿主网络）即消失，属 ASM-001/ASM-012 范畴。
2. **端前缀未拆分**：当前是域前缀（`/api/v1/monitor` 等），OM/ES/CE 三端共用 `/api/v1`，端由请求体 `portal` 字段区分。拆端前缀要改全部 Controller 与 22 个前端页面并重跑 E2E，属独立改造。
3. **`discovery.nacos.host` 不支持 `$ENV://`**：该字段会被 URL 正则校验，`$ENV://NACOS_ADDR_HTTP` 实测报 `failed to match pattern`，因此改为环境默认值 + 部署说明替换；`APISIX_ADMIN_KEY` 亦随之取消（data_plane 模式无 Admin API）。
4. **防重放/令牌前置校验未做**：§0.10 将其列为「可前置」，当前由服务端 Bearer 校验承担。

## 七、与需求/约束的对应

- §0.10 APISIX：唯一入口 ✅ / 路由含版本段 ✅ / 上游走 Nacos 服务名 ✅ / 按路由限流与超时 ✅ / 不写死后端 IP ✅ / 无 Admin 控制台手改 ✅
- §0.10「RBAC 与数据范围必须在服务端」：APISIX 不做鉴权判定，`Authorization` 原样透传，权限判定仍在 `requirePermission` + `checkScope`。
- §0.10「网关不做业务编排或连库」：路由文件只有转发、限流、超时，无脚本、无 DB 访问。
