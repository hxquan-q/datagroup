---
name: e2e-tester
description: Use when you need to run E2E HTTP integration tests against the XIAOAI backend, verify bug fixes, or validate API behavior using test cases defined in e2e-tests/test-cases/
---

# E2E Tester

## 核心原则

**站在用户使用角度审视一切。** 用例只是操作指引，不代表完整验收标准。执行每个步骤时主动审视返回内容的合理性：

- 检查所有返回字段是否完整、合理、自洽
- 时间戳是否合理？ID 格式是否规范？关联数据是否一致？
- **发现任何不合理之处，即使用例没写，也要在报告中标出**（WARN 级别）

## 执行模式

### 模式 A：当前进程（单模块快速验证）

Agent 逐步执行用例，负责服务的完整生命周期：启动 → 执行 → 关闭。服务启停一律用 `scripts/service.sh`（配置从 test-env.yaml `server.*` 读取），不要自行拼启动命令。

### 模式 B：子进程（批量 / CI）

调度器通过封装脚本并行运行多个模块（子进程调度、stdin 重定向等细节已由脚本封装，直接调用即可）：

```bash
# 全部模块
scripts/run-tests.sh

# 指定模块
scripts/run-tests.sh datasource subject term
```

## 文件结构

```
e2e-tests/
  test-env.yaml              # 环境配置（base_url、启动命令）
  test-data.yaml             # 公共测试数据（用户、连接信息）
  test-cases/<module>.md     # 测试用例
  BUGS.yaml / BUGS-FIXED.yaml
```

## Execution Flow

### 1. 加载配置

始终加载 `e2e-tests/test-env.yaml` 和 `docs/api/openapi.json`。

### 2. 认证与账号准备

用例前置包含「已登录」时，指**管理员**登录态：
- 用 test-data.yaml 的 `users.qa_admin`（`qa-e2e-admin` / `admin123`）调 `POST /v1/auth/login` 获取 token；`/v1/auth/me` 应为 `role=ADMIN`。
- 管理员来自数据库 `users.role=ADMIN`。空库首次启动时 `scripts/service.sh` 按 `test-env.yaml` 的 `start_command` 导出 `ADMIN_USERS=qa-e2e-admin`、`ADMIN_PASSWORD=admin123` 创建该账号；库中已有管理员时启动引导不再创建或提升，若 qa_admin 登录返回 401，说明环境里已有其他管理员，按环境问题报告（清空 `./db/dati*` 后重启可重建），不要反复试密码（5 次失败会锁定 15 分钟）。
- 普通用户 `users.qa_user`（`qa-e2e-tester`）没有自助创建入口：由管理员调 `POST /v1/users` 创建（`name`、`display_name`、`password=users.qa_user.initial_password`、`role=USER`）；已存在时由管理员调 `PUT /v1/users/{id}/password` 重置为 `initial_password`。新用户用初始密码登录后必须调 `PUT /v1/auth/password`（当前密码 → `users.qa_user.password`）换新 token，才能调用普通用户接口；未改密前除 `GET /v1/auth/me`、`PUT /v1/auth/password` 外一律 403 `AUTH010`。`scripts/api-key-verify.sh` 已封装该流程。
- 用例里的临时普通用户同样由管理员创建（登录名按 `conventions.username_pattern`），再按上述流程完成首次改密；用例结束停用。
- 角色以数据库为准，每次请求重新读取：管理员被降级后已持有的 token 下一次请求即 403 `PM001`。

### 3. 执行步骤

对每个步骤：理解意图 → 匹配 API（openapi.json）→ 构造 curl 请求 → 语义断言。

构造请求规则：
- 字段名以 openapi.json schema 为准
- body 使用 snake_case
- 分离响应体与状态码：`curl -w "\n__HTTP__%{http_code}"`

### 4. 生成报告

```markdown
## E2E Test Report

PASS  TC-DS-001  创建、查询、删除数据源
  ✓ 创建成功 → 200
  ⚠ password 字段在列表响应中明文暴露

FAIL  TC-DS-008  删除不存在的数据源
  ✗ 预期返回 404，实际返回 200

---
Total: 2 executed, 1 passed, 1 failed
Warnings: 1
```

### 5. Bug 跟踪

**禁止手改 BUGS.yaml / BUGS-FIXED.yaml。** 所有 Bug 生命周期操作必须通过 `scripts/bug-tracker.sh` 执行，确保 ID 格式和字段结构一致。

**Bug 修复后必须 E2E 验证通过才能标记 FIXED

测试完成后交叉比对 `BUGS.yaml`：

```
发现的问题 → 查 BUGS.yaml
  ├─ 匹配到已有   → 更新 found_at
  ├─ 匹配到 FIXED  → REGRESSION！移回 BUGS.yaml
  └─ 未匹配       → 用 bug-tracker.sh add 新增
```

之前 open 的问题本次未复现 → 用 `bug-tracker.sh fix` 移入 FIXED。
之前 fixed 的问题本次复现 → 用 `bug-tracker.sh regress` 移回 BUGS.yaml。

## 脚本工具

| 脚本 | 用途 |
|------|------|
| `scripts/service.sh` | 服务生命周期 |
| `scripts/run-tests.sh` | 一键测试调度器 |
| `scripts/bug-tracker.sh` | Bug 生命周期管理 |
| `scripts/helpers.sh` | 公共辅助函数（source 使用） |
| `scripts/mcp-verify.sh` | MCP endpoint 验收（Inspector CLI + Conformance 2025-11-25），配套 `scripts/mcp-conformance-proxy.js`（凭据注入代理，Conformance CLI 不支持自定义 header）；目标服务配置从 test-env.yaml `mcp:` 读取，凭据用该服务的访问密钥（`GET /v1/mcp-services/{id}/access` 的 `access_key`） |
| `scripts/api-key-verify.sh` | API Key 全生命周期 e2e（TC-AK-001~009，含管理接口固定 key 构造；TC-AK-006 确认用户 API Key 调 MCP endpoint 返回 401）。前置：用 ADMIN_USERS 指定的管理员登录，并准备/首次改密 `qa_user` 与用户 B |

所有脚本支持 `--help` 查看详细用法。Agent 直接调用：

```bash
scripts/run-tests.sh                        # 全模块
scripts/run-tests.sh datasource             # 单模块
scripts/bug-tracker.sh fix BUG-20260724-001

# MCP endpoint 验收（需已发布服务，用例见 e2e-tests/test-cases/mcp-endpoint.md）
# 服务代码等配置默认从 test-env.yaml 读取，可环境变量覆盖
# 凭据用该服务的访问密钥（GET /v1/mcp-services/{id}/access 的 access_key）；用户 JWT / API Key 会被 401
MCP_TOKEN=<mcp_...> MCP_DS_ID=<dsId> scripts/mcp-verify.sh
```

## 常见陷阱

### 字段命名
| 错误 | 正确 |
|------|------|
| 登录传 `username` | required 字段是 `name`、`password`、`type` |
| DataSource 用 `host`+`port` | 用 **`jdbc_url`**（完整 JDBC URL） |
| `type` 用小写 | 大写枚举：`POSTGRESQL`、`MYSQL`、`H2` |
| 忘传 `type: "local"` | Login 的 `type` 是 required |

### 认证
- `/v1/**` 都需要 token，只有 `POST /v1/auth/login` 免认证；平台没有自行创建账号或匿名登录的接口，账号只来自管理员创建、批量导入或启动引导创建的管理员
- 普通用户只可调用 35 个 `@OpenToUsers` 接口（含 `GET /v1/auth/me`、`PUT /v1/auth/password` 与 API Key 接口；清单见 `e2e-tests/test-cases/permission.md` 的 TC-PM-008），其余返回 403 `PM001`；待改密账号返回 403 `AUTH010`
- 登录失败 5 次锁定 15 分钟，锁定期内正确密码也是 401 `AUTH001`，不要连续试错密码
- 管理员不能停用自己、改自己角色或去掉最后一个启用管理员（409 `AUTH012`）
- `test-connection` **也需要认证**（仅管理员）

### 服务
- 服务启停一律用 `scripts/service.sh`（test-env.yaml `server.*` 是唯一配置源），不要硬编码端口/路径/启动命令

### H2 JSON fixtures
- `scripts/service.sh` 启动的后端显式使用 H2，不使用开发环境默认的 PostgreSQL。夹具连接 `jdbc:h2:file:<WORK_DIR>/db/dati;QUERY_TIMEOUT=30;MODE=MySQL`，用户名为 `sa`，密码为空。
- 直接向 H2 文件库的 `json` 列写入对象（例如用 `assistant_message.artifacts` 夹具在无可用 LLM 时走真实「重新运行查询」流程）必须使用 H2 JSON 字面量；普通 SQL 字符串会保存为 JSON 字符串标量，导致 Hibernate 无法反序列化对象：

```sql
UPDATE assistant_message
SET artifacts = JSON '{"sources":[],"queries":[],"trace":{"reasoning":null,"tools":[]}}'
WHERE id = '...';
```

- `AssistantArtifacts.Persisted` 的持久化 JSON 使用 Java camelCase 字段名（如 `serviceId`、`subjectId`），即使 API 响应用 snake_case；嵌套 `arguments` map 保留受控查询协议里的 `time_grain`、`order_by` 等键。
- 使用 `org.h2.tools.Shell` 打开开发 H2 文件前必须先停止后端，否则文件被进程锁定。

### ES
- 写入后查询 ES 前必须先 `es_refresh`，否则异步索引延迟会导致误报查不到数据
- 用法：测试会话开头 `source scripts/helpers.sh`，之后在任何 ES 查询前调用 `es_refresh`
