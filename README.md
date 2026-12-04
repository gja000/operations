# operations

基于 [go-zero](https://github.com/zeromicro/go-zero) 的 API 模板项目，可直接作为新服务骨架使用。

## 目录结构

```
.
├── etc/
│   ├── operations-api.yaml            # 本地配置（不入库，需从模板复制）
│   └── operations-api.yaml.template   # 配置模板（入库）
├── internal/
│   ├── config/                        # 配置结构体
│   ├── handler/                       # HTTP 处理器与路由（routes.go 由 goctl 生成）
│   ├── logic/                         # 业务逻辑
│   ├── svc/                           # 服务上下文（DB、Redis 等依赖挂载点）
│   └── types/                         # 请求/响应结构体（goctl 生成）
├── operations.api                     # API 定义文件
├── operations.go                      # 入口 main（goctl 生成）
├── web/                               # 前端（Vue 3 + Vite，ZMONIT 运维平台页面）
├── docs/agents/                       # 角色化协作规范（门禁 / 测试 / 验收）
├── skills/                            # 项目技能（dev-guard 业务专项、acceptance-check 验收检查）
├── AGENTS.md                          # Agent 总入口：项目基线、铁律 IR、假设 ASM、技术栈 DEC
├── go.mod
└── go.sum
```

## Agent 协作约定

本项目按 AGENTS.md 标准组织：根目录 `AGENTS.md` 为唯一入口（项目事实基线、铁律 IR-01~12、假设登记、技术栈基线、开发 Agent 七要素），按环节细化的长文放在 `docs/agents/`，可被工具自动加载的技能放在 `skills/`。

| 文件 | 环节 |
| --- | --- |
| `AGENTS.md` | 总入口，任何编码动作前必读 |
| `docs/agents/AGENTS-git.md` | 提交与合并门禁（G-01~G-20、STK-01~11） |
| `docs/agents/AGENTS-test.md` | 测试（TC-CORE-01~30、TC-STK-01~28、CL-01~09） |
| `docs/agents/AGENTS-acceptance.md` | 验收（五阶段、CHK-STK-01~13、证据清单） |
| `skills/zmonit-dev-guard/SKILL.md` | 业务专项技能：开发期约束检查，命中关键词自动加载 |
| `skills/zmonit-acceptance-check/SKILL.md` | 验收检查技能：验收判定，命中关键词自动加载 |

技能启用方式（复制或软链到 `.codebuddy/skills/`、`.claude/skills/` 等）见 [skills/README.md](skills/README.md)。

## 前置依赖

- Go 1.25+（go-zero v1.11.0 最低要求）
- goctl（可选，仅修改 `.api` 后重新生成代码时需要）

```bash
go install github.com/zeromicro/go-zero/tools/goctl@latest
```

## 快速开始

```bash
# 1. 准备本地配置（真实 yaml 已被 .gitignore 忽略，不会入库）
cp etc/operations-api.yaml.template etc/operations-api.yaml

# 2. 拉取依赖
go mod tidy

# 3. 启动服务（在仓库根目录执行）
go run .
```

启动成功后监听 `0.0.0.0:8888`，可通过 `-f` 指定其他配置文件：

```bash
go run . -f etc/operations-api.yaml
```

## 接口说明

| 方法 | 路径 | 说明 | 成功响应示例 |
|---|---|---|---|
| GET | `/health` | 健康检查 | `{"status":"ok"}` |
| GET | `/hello` | 示例接口 | `{"msg":"hello go-zero"}` |
| GET | `/from/:name` | 路径参数示例，`name` 仅允许 `you` 或 `me` | `{"message":"hello you"}` |

```bash
curl http://127.0.0.1:8888/health
curl http://127.0.0.1:8888/hello
curl http://127.0.0.1:8888/from/you
# 非法参数返回 400：curl http://127.0.0.1:8888/from/abc
```

## 新增接口

1. 编辑 `operations.api`，例如：

   ```go
   @handler PingHandler
   get /ping returns (PingResp)
   ```

2. 重新生成代码（会补齐 handler/logic/routes，已有业务代码不会被覆盖）：

   ```bash
   goctl api go -api operations.api -dir . --style gozero
   ```

3. 在 `internal/logic/` 中补充实现，再执行 `go run .`。

## 前端

`web/` 为 ZMONIT 一体化运维平台的 Vue 3 页面工程（全局总览、监控、告警、工单、巡检、CMDB、自动化、报表、审计、资源、员工自助、采集执行端）。

```bash
cd web
npm install
npm run dev    # http://127.0.0.1:5173
```

详见 [web/README.md](web/README.md)。当前前端使用本地 mock 数据，`/api` 已代理到本服务 `8888` 端口。

## 配置与安全

- 敏感信息（数据库密码、AK/SK、token）只允许写在 `etc/operations-api.yaml`、`etc/*.local.yaml`、`etc/*.secret.yaml`，这些文件都已被 `.gitignore` 忽略。
- 仓库中只保留 `etc/operations-api.yaml.template`，请不要把真实配置反向提交进去。
