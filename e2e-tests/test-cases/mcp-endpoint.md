# MCP Endpoint - 端到端测试

对外 JSON-RPC 接口 `POST /{code}/mcp`（2025-11-25 协议、Streamable HTTP、无状态）。设计细节见 [MCP Endpoint 架构](../../docs/architecture/mcp-service-management.md)。

> **前置约定**：所有用例需要**已发布**的 MCP 服务（`status`=PUBLISHED，含 enabled 工具 + prompt）。
> 数据准备流程：按 `mcp-service.md` 的 TC-MCP-008 创建服务并发布（携带 `data_scopes` 绑定种子数据源），
> 按 TC-MCP-003/004 配置 Prompt 和自定义工具。本模块用例按 `code` 查找服务复用。
>
> **治理工具内部化（#103 起）**：UPDATE_TABLE_INFO / UPDATE_COLUMN_INFO / UPSERT_TERM 为内部治理工具，
> 不经 MCP 对外暴露：`tools/list` 不返回，`tools/call` 按未知工具拒绝（JSON-RPC error `Unknown tool: <name>`）。
> 元数据治理走平台管理端 API，不存在"发布前 PUT 启用"步骤；外部客户端勿依赖这三个工具。
>
> **请求头约定**：`Accept` 不校验（服务始终返回 JSON，任意 Accept 均可）；非 initialize 请求必须带 `MCP-Protocol-Version: 2025-11-25`；
> 认证 `Authorization: Bearer <服务密钥>`（`mcp_` 开头，有服务 EDIT 权限的用户通过 `GET /v1/mcp-services/{id}/access` 的 `access_key` 取得；
> 下文"已登录"指管理端操作用的登录态，调用端点一律用服务密钥）。用户 JWT 和用户 API Key（`sk_`）在端点上返回 401。JSON-RPC body 为 camelCase（`method`/`params`/`id`）。

---

## TC-END-001 连接与初始化
**级别：** P0
**前置：** 已登录，已发布服务（code=自定）

1. 向 `POST /{code}/mcp` 发送 initialize 请求（params 含 `protocolVersion`/`capabilities`/`clientInfo`，id 自定）
2. 验证响应：
   - 状态码 200，`Content-Type` 为 `application/json`（**非** text/event-stream，无 SSE 流）
   - `result.protocolVersion` == `2025-11-25`
   - `result.serverInfo.name` == 服务 name；`result.serverInfo.version` == `v{active_version_number}`
   - 响应**不含** `Mcp-Session-Id` 头
3. 服务有 enabled 工具 → `result.capabilities.tools` 存在；有 enabled prompt → `result.capabilities.prompts` 存在

---

## TC-END-002 工具发现 tools/list
**级别：** P0
**前置：** 已登录，已发布服务（配置了 prebuilt + 自定义工具）

1. 发送 `tools/list`（无 params）
2. 验证响应：
   - 状态码 200，`result.tools` 为数组
   - 返回**全部 enabled 工具**：prebuilt 查询类（`search_tables_and_terms`/`get_table_schema`/`list_tables_and_terms`/`execute_sql` 等）+ 自定义工具（name=业务 name）；治理工具 `update_table_metadata`/`update_column_metadata`/`upsert_business_term` 为内部工具，**不得**出现在列表中
   - **确定性排序**：prebuilt 固定顺序 SEARCH_METADATA → GET_TABLE_INFO → LIST_TABLES → EXECUTE_SQL 等，custom 按 name 字母序
   - 每个工具含 `name`/`description`/`inputSchema`；**所有 prebuilt 另含 `title`**（`Search Tables and Terms`/`Get Table Schema`/`List Tables and Terms`/`Execute SQL` 等）；custom 含 `title`
   - **annotations**：`search_tables_and_terms`/`get_table_schema`/`list_tables_and_terms` 含 `readOnlyHint`=true；`execute_sql` **无** annotations（可执行写 SQL，不声明只读）
   - `inputSchema` 为对象，PARAMETERIZED_SQL 工具的 schema `properties`/`required` 与其 `parameters` 一致
   - **GET_TABLE_INFO schema 形态（decision 12 回归锚点）**：`properties.tables.items.properties` 含 `data_source_id`，`items.required`=["data_source_id", "table"]（`data_source_id` 在每行内，非顶层）
3. **空服务语义**：服务无 enabled 工具 → `result.tools` 为**空数组**（不报错）

---

## TC-END-003 工具调用 tools/call
**级别：** P0
**前置：** 已登录，已发布服务（含 EXECUTE_SQL + 一个 PARAMETERIZED_SQL 自定义工具，数据范围绑定种子数据源）

1. **调用预置工具**：`tools/call`，params `{name: "execute_sql", arguments: {data_source_id: <种子数据源 id>, sql: "SELECT 1"}}`
   - 验证：状态码 200；`result.isError` == false；`result.content[0].type` == "text"；`result.structuredContent` 非空
   - 截断契约：`results[0].returned_rows` == `rows` 长度，`results[0].truncated` 为布尔（未超服务配置的 `max_rows` 时为 false，不出现 `notice`）；超出时 `truncated`=true、`rows` 长度等于上限、`notice` 说明需用 LIMIT/OFFSET 或聚合取准确结果
2. **调用自定义参数化工具**：`tools/call`，name=自定义工具名，arguments 传其必填参数
   - 验证：`result.isError` == false；`result.structuredContent.executed_sql` 含参数绑定占位符；结果行数/内容与参数匹配
3. **未知工具**：name 填不存在的名字 → JSON-RPC error `-32602`
4. **禁用工具**：管理端把某工具 `enabled`=false 并发布后，调用该工具名 → `-32602`（与未知一致）
5. **scope 违规**：execute_sql 的 sql 引用数据范围外的表 → `result.isError` == true（**不是** JSON-RPC error，供 LLM 自纠错）
6. **SQL 策略违规**：sql 含被 SqlPolicy 禁止的操作 → `result.isError` == true

---

## TC-END-004 Prompt 获取 prompts/list + prompts/get
**级别：** P1
**前置：** 已登录，已发布服务（含 enabled prompt，content 含 `{{变量}}` 模板）

1. **列表**：发送 `prompts/list` → `result.prompts` 数组，每项含 `name`/`description`/`arguments`（参数映射 `{name, description, required}`）；无 enabled prompt → 空数组
2. **获取**：`prompts/get`，params `{name: <prompt名>, arguments: {变量: 值}}`
   - 验证：`result.messages[0].role` == "user"；`content.text` == 模板渲染结果（变量已替换）
3. **参数缺失**：缺必填参数 → JSON-RPC error `-32602`
4. **未知/禁用 prompt**：name 不存在或 enabled=false → JSON-RPC error `-32602`

---

## TC-END-005 ping
**级别：** P2
**前置：** 已登录，已发布服务

1. 发送 `ping` → 200，`result` 存在（空对象）

---

## TC-END-006 状态语义与传输校验
**级别：** P0
**前置：** 已登录；各服务的访问密钥（以下请求均带对应服务的密钥）

| 场景 | 操作 | 预期 |
|---|---|---|
| 未知 code | POST `/ghost/mcp`（带任意服务的密钥） | **401**（与错误密钥一致，不泄露服务是否存在） |
| DRAFT 服务 | POST `/<draft-code>/mcp` | **404** |
| DISABLED 服务 | POST `/<disabled-code>/mcp` | **503** + body 含 `error`（JSON-RPC error 结构） |
| PUBLISHED 服务 | POST `/<published-code>/mcp` | **200** |
| 非 POST 方法 | GET `/<published-code>/mcp` | **405** |
| 非 initialize 缺 `MCP-Protocol-Version` | 不带该头 | **400** |
| `Accept` 任意值（含缺省） | `text/event-stream` / `text/plain` / `application/xml` / `*/*` / 无 Accept | **200**，且 `Content-Type` **恒为** `application/json`（body 是 JSON，不做 SSE 分帧） |
| Origin 非 localhost 且不在白名单 | `Origin: http://evil.example.com` | **403** |
| Origin localhost | `Origin: http://localhost:8085` | **200** |
| Origin 在白名单 | `Origin: https://trusted.example.com`（配置 `dati.mcp.allowed-origins`） | **200** |

---

## TC-END-007 认证（服务密钥）
**级别：** P0
**前置：** 两个已发布服务 A、B 及各自的访问密钥；一个用户 JWT 和一个用户 API Key

1. **无凭证**：POST `/<A>/mcp` 不带 Authorization → **401** + `WWW-Authenticate: Bearer` 头，body 为 JSON-RPC error（`error.message`=`Missing or invalid service access key`）
2. **错误密钥**：`Authorization: Bearer garbage` → **401** + `WWW-Authenticate: Bearer`
3. **其他服务的密钥**：用 B 的密钥调用 A → **401**
4. **用户凭证不可用**：用户 JWT、用户 API Key（`sk_`）调用 A → **401**（两者仍可调用 `/v1/**`）
5. **正确密钥**：A 的密钥调用 A → **200**
6. **未知 code**：`/ghost/mcp` 带 A 的密钥 → **401**，与错误密钥无法区分
7. 密钥重置、IP 白名单与调用超时见 TC-END-017

---

## TC-END-008 版本隔离（草稿变更线上不可见）
**级别：** P0
**前置：** 已登录，已发布服务（记下 tools/list 基线）

1. 管理端修改草稿：新增一个自定义工具（不发布）
2. 再次 `tools/list` → **与基线一致**（新工具不可见，版本隔离）
3. 管理端发布 → `tools/list` → 新工具出现（排序正确）
4. **无 enabled 工具的服务**：发布后 `tools/list` 返回空数组（空服务语义）

---

## TC-END-009 停用/启用可见性
**级别：** P1
**前置：** 已登录，已发布服务

1. 管理端 `POST /{id}/disable` → endpoint 请求返回 **503** + JSON-RPC error
2. 管理端 `POST /{id}/enable`（无需重新发布）→ endpoint 请求恢复 **200**，tools/list 内容不变
3. **停用期间发布变更**：disable 后修改草稿并 publish → status 仍为 DISABLED，endpoint 仍 503；enable 后看到的是停用期间发布的新版本（`serverInfo.version` 已递增）

---

## TC-END-010 回滚版本恢复
**级别：** P1
**前置：** 已登录，已发布服务 v2（v1 与 v2 的工具配置不同）

1. 记录 v2 的 `tools/list` 内容
2. 管理端 `POST /{id}/rollback`（`{"target_version_number": 1}`）→ 成功，`active_version_number` 递增
3. `tools/list` → **内容恢复为 v1 的工具集**（差异工具消失/恢复）
4. `serverInfo.version` == 回滚后的新版本号

---

## TC-END-011 Conformance 协议合规验收
**级别：** P1
**前置：** 已登录，已发布服务（含同名测试实体：`test_simple_text` 工具、`test_simple_prompt`、`test_prompt_with_arguments` prompt——用于满足 Conformance fixture 场景）

1. 运行验收脚本（自动完成 Inspector CLI + Conformance 全流程，脚本位于 e2e-tester skill）：
   ```bash
   MCP_CODE=<code> MCP_TOKEN=<服务密钥> MCP_DS_ID=<种子数据源id> \
     .agents/skills/e2e-tester/scripts/mcp-verify.sh
   ```
2. 脚本输出检查：
   - Inspector CLI：`tools/list` 返回工具列表；`tools/call`（execute_sql + 自定义工具）`isError` == false；`prompts/get` 渲染正确
   - Conformance 汇总：**9 passed / 21 expected failures**（基线内），输出 **"Baseline check passed: all failures are expected"**
3. **0 unexpected failures** —— 若出现 unexpected，视为协议回归，需排查后再提交

> 基线文件：`e2e-tests/conformance/baseline.yml`（预期失败清单，含分类注释）。
> 结果文件（`results/server-*/checks.json`）为可再生产物，不入库（.gitignore）。

---

## TC-END-012 工具发现：治理工具缺席与 inputSchema 契约
**级别：** P0
**前置：** 已登录，已发布服务（数据范围绑定种子数据源）

1. 发送 `tools/list`（无 params）
2. 验证响应：
   - 状态码 200；`result.tools` 中**不含**治理工具 `update_table_metadata`/`update_column_metadata`/`upsert_business_term`（内部工具，见前置约定）
   - 其余工具集合与排序契约同 TC-END-002（prebuilt 在前、custom 按 name 字母序）；每个 prebuilt 含 `title`
   - 每个工具的 `inputSchema` 为对象；PARAMETERIZED_SQL 自定义工具的 schema `properties`/`required` 与其 `parameters` 一致

---

## TC-END-013 工具调用：治理工具按未知工具拒绝
**级别：** P0
**前置：** 已登录，已发布服务（数据范围绑定种子数据源）

> 治理工具（UPDATE_TABLE_INFO / UPDATE_COLUMN_INFO / UPSERT_TERM）自 #103 起为内部工具，
> MCP `tools/call` 不再执行它们：一律按未知工具拒绝（JSON-RPC error）。元数据治理经平台管理端
> REST API 完成，本用例只锁定 MCP 对外契约。

1. 对每个治理工具名发送 `tools/call`：params `{name: "<tool>", arguments: {}}`，`<tool>` 依次为 `update_table_metadata`、`update_column_metadata`、`upsert_business_term`
   - 三次调用状态码均为 200；响应均为 JSON-RPC error：`error.code` == -32602（INVALID_PARAMS），`error.message` 含 `Unknown tool: <tool>`；无 `result` 字段
2. **无副作用**：调用在协议层被拒绝，未触达任何执行逻辑，无需清理

---

## TC-END-014 参数化 SQL 系统参数协议链路端到端验证 (Schema 隔离 + 运行时注入)
**级别：** P0
**前置：** 已登录，已发布服务（含绑定种子数据源的 PARAMETERIZED_SQL 自定义工具，sql_template 包含业务参数与系统参数 `_now`；另建一个读取 `_user.name` 的工具验证服务密钥调用会被拒绝）
**数据：** `chinook.e2e.seeded_datasource_name`

1. **准备服务与工具**：
   - 创建 MCP 服务（绑定种子数据源）
   - 创建自定义工具（`tool_type`=PARAMETERIZED_SQL，`name`="query_genre_by_user"）：
     - `sql_template`: `SELECT genreid, name FROM genre WHERE genreid = {{genre_id}} AND {{_now}} IS NOT NULL`
     - `parameters`: `[{"name": "genre_id", "type": "Number", "required": true}]`
   - 再创建自定义工具 `query_genre_as_user`：`sql_template` 为 `SELECT genreid, name FROM genre WHERE genreid = {{genre_id}} {{#if _user.name}}AND {{_user.name}} = {{_user.name}}{{/if}}`，参数同上
     - （注：模板变量无需且禁止手动加单引号包裹，否则创建阶段将返回 400 MS020 校验拦截）
   - 发布服务（`POST /publish`）
2. **协议 Schema 隔离验证 (`tools/list`)**：
   - 向 `POST /{code}/mcp` 发送 `tools/list`
   - 检查该工具 `query_genre_by_user` 的 `inputSchema`：
     - `properties` **仅包含业务参数 `genre_id`**，**绝对不包含** `_now`、`_user.name` 等系统变量
     - `required` 仅包含 `["genre_id"]`
3. **协议调用运行时注入验证 (`tools/call`)**：
   - 发送 `tools/call`，params `{name: "query_genre_by_user", arguments: {"genre_id": 1}}`（仅传业务参数）
   - 验证 HTTP 200，`result.isError` == false
   - `result.structuredContent.type` == `SQL_EXECUTION`
   - `result.structuredContent.results[0].rows` 包含 genreid=1 的记录（`_now` 由服务端注入）
4. **服务密钥调用拒绝依赖调用者身份的模板**：
   - 发送 `tools/call`，params `{name: "query_genre_as_user", arguments: {"genre_id": 1}}`
   - 验证 HTTP 200，`result.isError` == true，错误码 `USER_IDENTITY_REQUIRED`，信息指出工具 `query_genre_as_user` 的模板读取 `_user.name`（服务密钥不代表任何用户，不会把 `_user.*` 当作 NULL 执行）
   - 再发送 `{name: "query_genre_as_user", arguments: {"genre_id": 1, "_user.name": "attacker"}}`，结果相同（客户端传入的系统变量不会被采用）
5. 删除服务（清理）

---

## TC-END-015 Schema scope：未导入表访问、建表与自动纳管
**级别：** P0
**前置：** 已登录；PostgreSQL 可用；本机可执行 psql（连接信息见 `datasources.postgres_local`）
**数据：** `chinook.e2e.schema_scope`

> 本用例覆盖 `SCHEMA_SCOPE` 叠加语义、物理元数据回退、DDL 权限，以及 `CREATE TABLE` 后自动纳管。
> 所有对象使用独立 Schema，避免污染 Chinook 种子数据。

1. **准备隔离 Schema**：用 psql 执行 `schema_scope.setup_sql`，创建 `e2e_schema_scope`、`imported_table`、`unimported_table` 及种子行。
2. **创建专用数据源**：使用 `datasources.postgres_local` 创建数据源，name 唯一（如 `e2e-schema-scope-{timestamp}`），记录 datasourceId。
3. **仅导入一张表**：`POST /v1/data-sources/{datasourceId}/tables/batch`，body `[{"name":"<imported_table>","schema":"<schema>"}]`。
   - GET `/tables/added-names` 返回的列表中存在 `name` = `imported_table` 的条目，且不存在 `name` = `unimported_table` 的条目。
4. **创建 MCP 服务并配置 SCHEMA_SCOPE**：
   - 创建服务，`data_scopes` 先绑定该数据源（默认 `IMPORTED_TABLES`）；
   - PUT `/v1/mcp-services/{id}/data-scope`，body：
     `{"items":[{"scope_type":"DATA_SOURCE","reference_id":"<datasourceId>","access_mode":"SCHEMA_SCOPE","allowed_schemas":["<schema>"]}]}`
   - GET `/data-scope` 回读：`access_mode`=`SCHEMA_SCOPE`，`allowed_schemas` 包含 `<schema>`，`reference_name` 非空。
5. **启用 EXECUTE_SQL 并发布**：
   - PUT `/v1/mcp-services/{id}/tools/EXECUTE_SQL`，`enabled`=true，config 的 `sql_policy` 至少 `allow_select`/`allow_insert`/`allow_ddl`/`allow_multi`=true；
   - POST `/v1/mcp-services/{id}/publish`。
6. **list_tables_and_terms（叠加 + 物理表合并）**：MCP `tools/call`，name=`list_tables_and_terms`，无参数。
   - `result.isError`=false；
   - `result.structuredContent.data_sources` 中该数据源的 `tables` 同时包含 `imported_table` 与 `unimported_table`；
   - 两项的 `schema` 均为 `<schema>`。
7. **get_table_schema（未导入表，物理回退）**：MCP `tools/call`，name=`get_table_schema`，arguments：
   `{"tables":[{"data_source_id":"<datasourceId>","schema":"<schema>","table":"<unimported_table>"}]}`
   - `result.isError`=false；
   - `result.structuredContent.tables[0].columns` 的列名集合等于 `unimported_table_columns`。
8. **execute_sql 建表（DDL）**：MCP `tools/call`，name=`execute_sql`，arguments：
   `{"data_source_id":"<datasourceId>","sql":"CREATE TABLE <schema>.<created_table> (id INT, name TEXT)"}`
   - `result.isError`=false。
9. **execute_sql 写入 + 查询**：
   - INSERT `INSERT INTO <schema>.<created_table> VALUES (1, 'a')` → `isError`=false；
   - SELECT `SELECT * FROM <schema>.<created_table>` → `isError`=false，`structuredContent.results[0].rows` 长度为 1，列包含 `id`/`name`。
10. **自动纳管验证**：
    - GET `/v1/data-sources/{datasourceId}/tables/added-names` 返回的列表中存在 `name` = `<created_table>` 的条目；
    - 再次 MCP `get_table_schema` 查 `<created_table>`，`columns` 列名集合等于 `created_table_columns`。
11. **边界验证（非授权 Schema）**：MCP `execute_sql` 执行 `SELECT * FROM public.genre`
    - `result.isError`=true，错误信息含 `SCOPE_ERROR` / `not in scope`（`public` 未在 `allowed_schemas` 且未导入）。
12. **清理**：删除 MCP 服务；删除专用数据源（级联清理 `table_info`/`column_info`/ES）；用 psql 执行 `schema_scope.cleanup_sql`。

---

## TC-END-016 参数化 SQL 必填参数与默认值运行时校验
**级别：** P1
**前置：** 已登录，种子数据源已就绪
**数据：** `chinook.e2e.seeded_datasource_name`

> **回归锚点**：`tools/list` 的 `inputSchema.required` / `default` 必须与 `tools/call` 运行时行为一致。缺必填参数或参数名拼错返回 `isError=true`（PARAM_ERROR），供 LLM 自纠错；未传非必填参数时按 `default_value` 回填。

1. **准备服务与工具**：
   - 创建 MCP 服务（携带 `data_scopes` 绑定种子数据源）
   - 创建自定义工具 `req_genre`（`tool_type`=PARAMETERIZED_SQL，`config` 为 JSON 字符串）：
     - `sql_template`: `SELECT * FROM genre WHERE name = {{genre_name}}`
     - `parameters`: `[{"name":"genre_name","type":"String","required":true}]`
   - 创建自定义工具 `default_genre`（`tool_type`=PARAMETERIZED_SQL）：
     - `sql_template`: `SELECT * FROM genre WHERE name = {{genre_name}}`
     - `parameters`: `[{"name":"genre_name","type":"String","required":false,"default_value":"Rock"}]`
   - 发布服务（`POST /v1/mcp-services/{id}/publish`）
2. **tools/list 契约**：`req_genre` 的 `inputSchema.required` 含 `genre_name`；`default_genre` 的 `inputSchema.properties.genre_name.default` == `Rock`
3. **缺必填参数**：`tools/call` params `{name:"req_genre", arguments:{}}` → HTTP 200，`result.isError`==true，`result.content[0].text` 含 `genre_name`（PARAM_MISSING，非 JSON-RPC error）
4. **参数名拼错**：`tools/call` params `{name:"req_genre", arguments:{"genre":"Rock"}}` → `result.isError`==true，`result.content[0].text` 含 `genre_name`
5. **默认值生效**：`tools/call` params `{name:"default_genre", arguments:{}}` → `result.isError`==false；`structuredContent.executed_sql` == `SELECT * FROM genre WHERE name = ?`；`structuredContent.bindings` == `["Rock"]`；rows 含 `Rock`
6. **显式参数覆盖默认值**：`tools/call` params `{name:"default_genre", arguments:{"genre_name":"Jazz"}}` → `structuredContent.bindings` == `["Jazz"]`；rows 含 `Jazz`
7. 删除服务（清理）

---

## TC-END-017 密钥重置、IP 白名单与调用超时
**级别：** P0
**前置：** 已发布服务 A；服务编辑者登录态（管理端）；一个只有 VIEW 授权的用户

1. **查看**：编辑者 `GET /v1/mcp-services/{id}/access` → 200，含 `access_key`（`mcp_` + 43 位 base64url）、`access_key_rotated_at`、`access_key_rotated_by`（`id`/`name`/`display_name`）、`ip_allowlist`（数组）、`call_timeout_seconds`、`last_invoked_at`、`last_invoked_ip`；`GET /v1/mcp-services/{id}` **不含** `access_key`
2. **需要 EDIT**：只有 VIEW 授权的用户调用上述 GET、`POST .../access/key/rotate`、`PUT .../access/policy` → 均 **403** `PM001`
3. **重置**：`POST /v1/mcp-services/{id}/access/key/rotate` → 返回新 `access_key`；旧密钥调用端点立即 **401**，新密钥 **200**
4. **IP 白名单**：`PUT /v1/mcp-services/{id}/access/policy`，body `{"ip_allowlist":[" 10.0.0.0/8 ","","192.168.1.7"],"call_timeout_seconds":30}` → 返回 `ip_allowlist`=`["10.0.0.0/8","192.168.1.7"]`
   - 从不在白名单的地址调用端点 → **403** + JSON-RPC error `Client address is not allowed`
   - 伪造 `X-Forwarded-For: 10.0.0.1` 不能绕过（白名单比对连接对端地址；反向代理部署需设置 `SERVER_FORWARD_HEADERS_STRATEGY=native`，见 `docs/deployment_zh.md`）
   - 从白名单内地址调用 → **200**
5. **校验**：条目 `10.0.0.0/33` 或主机名 → **400** `MS028`；`call_timeout_seconds` 为 0 或 601 → **400** `MS029`；缺 `ip_allowlist` → **400**
6. **清空**：`{"ip_allowlist":[],"call_timeout_seconds":null}` → 任意地址恢复 **200**
7. **超时**：`call_timeout_seconds`=1，执行一条耗时超过 1 秒的查询 → `result.isError`=true，错误含 `deadline` 或查询超时信息
