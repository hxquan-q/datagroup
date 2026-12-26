# E2E 测试用例编写规范

本目录包含 XIAOAI 后端的端到端测试用例。测试由 AI Agent 自动执行——Agent 读取用例、理解意图、自主调用 API、生成报告。

## 总宗旨

**站在用户使用角度审视一切。**

- 用例是操作指引，不是完整验收标准
- Agent 执行时必须主动审视返回内容的完整性、合理性、自洽性
- 即使用例没写，响应中任何让用户困惑的地方都应报告
- 「用例通过」= 「用户用起来没问题」

## 目录结构

```
e2e-tests/
  README.md           # 本文件
  test-env.yaml       # 环境配置（Agent 的环境参考）
  test-data.yaml      # 公共测试数据（可复用的用户、连接信息等）
  test-cases/         # 测试用例，按模块分文件
    auth.md           # 认证（登录、首次改密、锁定、停用、角色）
    api-key.md        # API Key 管理（TC-AK-001~011）
    user-management.md # 人员管理（账号、用户组、批量导入、登录与审计日志）
    permission.md     # 权限模型（管理员/普通用户、主题授权、用户组）
    datasource.md     # 数据源管理
    mcp-service.md    # MCP 服务管理
    mcp-endpoint.md   # MCP 对外 endpoint（/{code}/mcp JSON-RPC）
    ...
  conformance/        # MCP Conformance 验收资产
    baseline.yml      # 预期失败基线（入库）
    results/          # 单次运行结果（可再生产物，gitignore）
```

> MCP 验收脚本（`mcp-verify.sh`、`mcp-conformance-proxy.js`）属通用测试能力，
> 位于 `.agents/skills/e2e-tester/scripts/`（与 `service.sh`/`run-tests.sh` 同级），用法见 skill 文档。

## 用例编写格式

每个用例是一个 `## TC-XXX 标题` 块，包含：

```markdown
## TC-DS-001 创建数据源
**级别：** P0
**前置：** 已登录

1. 创建一个 MySQL 数据源，连接信息使用 test-data.yaml 中的 datasources.mysql_local
2. 在数据源列表中搜索该数据源名称，确认能找到
3. 删除该数据源（清理）
```

### 级别

- **P0**：核心流程，每次必跑（CRUD、认证）
- **P1**：重要分支和边界（错误处理、权限、并发）
- **P2**：边缘场景，低频变更时才跑（特殊输入、极端参数）

### 前置

描述测试开始前需要满足的条件。Agent 会自动完成：
- `已登录`：以 test-data.yaml `users.qa_admin` 登录获取 token（管理员）。账号角色以数据库 `users.role` 为准；启动命令在空库首次启动时用 `ADMIN_USERS=qa-e2e-admin`、`ADMIN_PASSWORD=admin123` 创建该管理员
- `普通用户 ... 已登录` / `已登录（qa_user）`：test-data.yaml `users.qa_user` 是普通用户，由管理员通过 `POST /v1/users` 创建（初始密码 `initial_password`）；首次登录必须调 `PUT /v1/auth/password` 改密为 `password` 并使用返回的新 token，流程见 TC-AUTH-004
- `已有数据源`：Agent 会先创建一个再做后续测试
- `数据库可用`：表示需要真实的数据库连接，本地没有时会跳过

### 步骤写法

**用自然语言描述操作意图，不写 API 路径和方法。** Agent 会自己从 `../docs/api/openapi.json` 匹配。

✅ 好的写法：
- `创建一个 MySQL 数据源，使用 test-data.yaml 中的 xxx`
- `搜索名为 xxx 的数据源，确认能找到`
- `删除该数据源（清理）`

❌ 避免的写法：
- `POST /v1/data-sources` — 不需要写路径
- `payload: {name: "xxx"}` — 不需要写 body 结构
- `expect: status: 200` — 不需要写断言代码

### 数据引用

引用 test-data.yaml 中的数据用自然语言描述：
- `使用 test-data.yaml 中的 datasources.mysql_local`
- `用户使用 test-data.yaml 中的 users.qa_user`

### 预期结果

用自然语言描述预期：
- `应返回 200 且响应包含 id`
- `应返回 400 错误`
- `列表中应包含刚创建的数据源`
- `连接测试应失败`
- `token 应有效，后续可访问受保护接口`

## 运行方式

```
Agent 加载 e2e-tester skill → 选择目标模块 → Agent 自主执行并报告
```

## 已知陷阱（Agent 必读）

执行测试前必须了解以下约定，避免踩坑：

### 字段命名
- DataSource 用 `jdbc_url`（完整 JDBC URL），**不是** `host` + `port` + `database`
- DataSource 的 `type` 是 **大写枚举值**（`POSTGRESQL`、`MYSQL`、`H2` 等），不是小写
- Login 的 required 字段是 `name`、`password`、`type`，**不是** `username`
- 所有 JSON body 使用 **snake_case**（Spring 配置了 `SNAKE_CASE`）

### 认证
- 平台不提供自行创建账号或匿名访问的入口：账号来自管理员创建、批量导入，或启动引导创建的初始管理员
- 大多数 `/v1/**` 接口需要认证（`Authorization: Bearer <token>`）；免认证路径仅 `POST /v1/auth/login`
- 只有管理员可调用的接口，普通用户访问返回 403 `PM001`；普通用户可调用的仅 35 个标注 `@OpenToUsers` 的接口（含 `GET /v1/auth/me`、`PUT /v1/auth/password` 与 API Key 接口，以及主题与指标只读、列值、MCP 服务列表、平台助手会话等），清单见 `e2e-tests/test-cases/permission.md` 的 TC-PM-008
- 管理员新建/重置密码/导入的账号首次登录必须改密：未改密前除 `GET /v1/auth/me`、`PUT /v1/auth/password` 外一律 403 `AUTH010`
- 连续 5 次登录失败（或用错当前密码改密）锁定 15 分钟；锁定期内正确密码也返回 401 `AUTH001`，不要反复试密码；已登录 token 与 API Key 不受锁定影响，停用的账号全部凭证立即 401
- 管理员不能停用自己、修改自己的角色或去掉最后一个启用管理员（409 `AUTH012`）
- `test-connection` 接口**也需要认证**，且仅管理员可调用
- MCP 端点 `/{code}/mcp` 只接受该服务的访问密钥（`Authorization: Bearer mcp_...`），用户 token 和 API Key 一律 401；密钥由管理员从 `GET /v1/mcp-services/{id}/access` 的 `access_key` 取得

### 服务启动
- 启动命令必须指定 workingDirectory；多模块结构下需先 install 全部模块（core/扩展模块），再直接从 app pom 启动：
  ```bash
  export ADMIN_USERS=qa-e2e-admin ADMIN_PASSWORD=admin123
  mvn -f pom.xml -q -DskipTests install && mvn -f backend/app/pom.xml spring-boot:run -Dspring-boot.run.workingDirectory=.
  ```
  `ADMIN_USERS`/`ADMIN_PASSWORD` 只在库内没有任何管理员时生效（空库且没有账号时用第一个名字创建管理员；库内已有账号但无管理员时把同名账号提升为管理员）。库中已有管理员（或已有不是 qa-e2e-admin 的管理员）时不会再创建/提升 qa-e2e-admin，此时需清空 E2E 的 H2 库 `./db/dati*` 再启动。
  （必须在仓库根 pom 上 install，否则 `dati-parent` 不会进本地仓库，`spring-boot:run` 会报找不到父 POM）
- 以 H2 file 模式运行，数据库文件在 `./db/dati`（H2 file 模式单进程独占，启动前需确保无其他实例占用）

### 测试用 PostgreSQL
- `public` schema 下有 11 张 Chinook 示例表：album、artist、customer、employee、genre、invoice、invoiceline、mediatype、playlist、playlisttrack、track
- 连接信息见 `test-data.yaml` 中的 `datasources.postgres_local`
