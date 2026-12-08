# db — 数据库脚本与规约

ZMONIT 业务主存为 MySQL（AGENTS.md §0.9 DEC-001），库名 `operations`，字符集 `utf8mb4`，排序规则 `utf8mb4_0900_ai_ci`。

## 本地连接

| 项 | 值 |
|---|---|
| Host | 127.0.0.1 |
| Port | 3306 |
| Database | `operations` |
| User / Password | `root` / `root`（仅本地开发环境） |

> 账号口令只用于本地开发，禁止写入代码、配置模板或提交记录（AGENTS.md §0.10 / git 门禁 G-17）。

## 目录与版本规则

```
db/
├── ddl/
│   ├── V1.0__cmdb_core.sql      # P1：组织权限 + CMDB 数据底座（已执行）
│   └── V1.x__<域>.sql           # 后续阶段按 P2-P8 增量追加
└── README.md
```

- 文件名 `V<主>.<次>__<域>.sql`，与 AGENTS.md §0.7 的阶段（P1-P9）对应。
- 脚本必须**幂等**：建表用 `CREATE TABLE IF NOT EXISTS`，种子数据用 `INSERT IGNORE`，可在空库重复执行。
- 只新增脚本，不修改已执行的脚本；结构变更走新的 `V1.x`，避免环境间结构漂移。
- 每个脚本头部写明依据：需求文档章节 + FR 编号 + 对应阶段门禁。

## 执行方式

```bash
# Windows（当前开发机）
mysql -h 127.0.0.1 -P 3306 -uroot --default-character-set=utf8mb4 operations -e "source db/ddl/V1.0__cmdb_core.sql"

# macOS / Linux
mysql -h 127.0.0.1 -P 3306 -uroot --default-character-set=utf8mb4 operations < db/ddl/V1.0__cmdb_core.sql
```

## 硬性约束（来自 AGENTS.md §0.10）

1. **时间存 UTC**：MySQL 服务端默认时区是系统时区，**服务端连接必须在会话级执行 `SET time_zone = '+00:00'`**（JDBC 用 `connectionTimeZone=UTC`，go-zero 用 DSN 参数 + 连接初始化 SQL），应用层只写 UTC，展示层按用户时区换算。DDL 与种子脚本已在会话内设置 UTC。
2. **主键不可变不复用**，业务唯一键（如 `cmdb_ci.ci_no`）单独建唯一索引，作为探针回写与消息消费的幂等依据。
3. **禁用 `SELECT *`**，高频过滤字段（`ci_type`、`status`、`dept_id`、`biz_id`、`idc_id`、`ip`）已建索引。
4. **审计与业务日志分离**：审计表（P8 建）只 `INSERT`，不提供 `UPDATE`/`DELETE` 入口，留存 ≥6 个月且可配置。
5. **禁止跨库事务**；每张表只有一个属主服务（属主为唯一写入方），跨栈只能 gRPC 或 RocketMQ。

## 已落地表（V1.0）

| 分类 | 表 | 说明 |
|---|---|---|
| 组织权限 | `org_department` | 组织架构（path 支持子树过滤） |
| | `sys_user` / `sys_role` / `sys_permission` | 用户、角色、权限点 |
| | `sys_user_role` / `sys_role_permission` | 授权关系 |
| | `sys_role_data_scope` | 角色数据可见范围（ORG/BIZ/IDC），IR-10 双条件校验基础 |
| CMDB | `cmdb_idc` / `cmdb_biz` | 机房与业务线（数据范围与派单归属） |
| | `cmdb_ci` | 资产台账，含 `source` 与 `locked_fields` 支持探针回写不覆盖人工字段 |
| | `cmdb_ci_attr` | 扩展属性，带 `value_source` 区分人工/自动 |
| | `cmdb_ci_relation` | 依赖关系，支持正向（我依赖谁）与反向（谁依赖我）查询 |
| | `cmdb_ci_change` / `cmdb_ci_version` | 变更记录与版本审计（FR-OM-20） |

## P1 门禁自测（可复现）

```sql
-- 台账可增删改查：见 V1.0 脚本执行后的 crud 验证步骤
-- 依赖正反查
SELECT f.ci_no, r.relation_type, t.ci_no FROM cmdb_ci_relation r
JOIN cmdb_ci f ON f.id = r.from_ci_id JOIN cmdb_ci t ON t.id = r.to_ci_id
WHERE f.ci_no = 'APP-trade';

SELECT t.ci_no AS depended_on, f.ci_no AS dependent FROM cmdb_ci_relation r
JOIN cmdb_ci f ON f.id = r.from_ci_id JOIN cmdb_ci t ON t.id = r.to_ci_id
WHERE t.ci_no = 'NET-core-07';

-- 组织 + 机房筛选（授权范围）
SELECT ci_no, name FROM cmdb_ci WHERE dept_id = 2 AND idc_id = 1;
```
