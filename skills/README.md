# skills — 项目技能（Agent Skills）

本目录是**技能源码目录**，随仓库一起做版本管理，不依赖某个具体工具。每个子目录 = 一个技能，目录名必须与 `SKILL.md` frontmatter 里的 `name` 完全一致（小写 + 连字符）。

## 技能清单

| 目录 | 类型 | 作用 | 触发时机 |
|---|---|---|---|
| `zmonit-dev-guard/` | 业务专项 skill | 开发期约束检查：IR-01~12 铁律、P0-P4 分级与渠道、收敛后成单、工单状态机、敏感操作审批、审计留存、双栈边界与跨栈禁直连 | 新建/修改 `.go` `.java` `.proto` `.vue` `.sql` 与配置，或涉及 FR-CE/OM/ES、告警、工单、SLA、审批、审计、CMDB、报表、gRPC/Nacos/APISIX/MySQL/Redis/Elasticsearch/RocketMQ 时自动加载 |
| `zmonit-acceptance-check/` | 验收检查 skill | 验收判定：需求实现覆盖度、异常路径、测试证据有效性、部署结果、CHK-STK-01~13、九环节闭环演示 | 判定某功能/模块能否验收、上线前核对、审查验收材料与证据链时自动加载 |

两者的判据来源、编号体系与 `AGENTS.md`（IR-01~12、ASM-001~011、DEC-001）及 `docs/agents/AGENTS-acceptance.md`（CHK-STK-01~13）保持一致，改动时须同步。

## 放置与启用

`skills/` 本身不是任何工具的直接加载目录，需要把技能挂到对应工具的约定位置：

| 工具 | 放置位置 | 生效范围 | 说明 |
|---|---|---|---|
| CodeBuddy | `<项目根>/.codebuddy/skills/<技能名>/SKILL.md` | 本项目 | 启动时扫描该目录，按 `name` + `description` 语义匹配后自动注入 |
| Claude Code | `<项目根>/.claude/skills/<技能名>/SKILL.md` | 本项目 | 同上 |
| 全局安装 | `~/.codebuddy/skills/` 或 `~/.claude/skills/` | 所有项目 | 跨项目复用，注意技能版本一致性 |
| Cursor | `.cursor/rules/<技能名>.mdc` | 本项目 | 内容取 SKILL.md 正文，frontmatter 加 `alwaysApply: false` 与 `globs` |

保持单一真源的做法（推荐软链接，避免复制后失同步）：

```bash
# macOS / Linux
mkdir -p .codebuddy/skills
ln -s ../../skills/zmonit-dev-guard .codebuddy/skills/zmonit-dev-guard
ln -s ../../skills/zmonit-acceptance-check .codebuddy/skills/zmonit-acceptance-check
```

```powershell
# Windows
New-Item -ItemType Directory -Force .codebuddy\skills | Out-Null
cmd /c mklink /D .codebuddy\skills\zmonit-dev-guard ..\..\skills\zmonit-dev-guard
cmd /c mklink /D .codebuddy\skills\zmonit-acceptance-check ..\..\skills\zmonit-acceptance-check
```

> 若不想用软链接，也可直接复制目录；但修改 `skills/` 后需重新复制。

## 编写约定

1. 一个技能一个目录，只放一个 `SKILL.md`（确需脚本/模板时放同目录并在正文引用相对路径）。
2. frontmatter 必备 `name`、`description`，可选 `version`、`applies_to`（globs）。
3. `description` 用"当……时自动加载"句式，覆盖触发关键词，否则不会被自动选中。
4. 正文保持精简：只写约束、检查项、输出模板；长背景引用 `AGENTS.md` 与 `docs/agents/` 而不复述。
5. 与文档交叉引用时写仓库根相对路径（如 `docs/agents/AGENTS-git.md`），不要写本机绝对路径。

## 与其他文档的关系

```
AGENTS.md                         # 总入口：项目事实基线、铁律 IR、假设 ASM、技术栈 DEC、阶段门禁
├── docs/agents/AGENTS-git.md         # 提交与合并门禁（G-01~G-20、STK-01~11）
├── docs/agents/AGENTS-test.md        # 测试（TC-CORE-01~30、TC-STK-01~28、CL-01~09）
├── docs/agents/AGENTS-acceptance.md  # 验收（五阶段、CHK-STK-01~13、证据清单）
└── skills/
    ├── zmonit-dev-guard/SKILL.md         # 开发期自动加载，对应 IR 与分模块实现要点
    └── zmonit-acceptance-check/SKILL.md  # 验收期自动加载，对应 CHK-STK 与验收证据
```
