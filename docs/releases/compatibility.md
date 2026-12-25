# 客户端兼容说明

## v0.14.0 → 下一版（未发布）

### 启动配置与密钥（破坏性变更）

- 打包配置的默认 profile 从 `dev` 改为 `prod`：不带环境变量直接 `java -jar` 或缺少必填配置时启动失败，不再使用仓库内置的登录密钥。`backend/app/pom.xml` 为 `mvn -pl app spring-boot:run` 固定了 `dev` profile，本地启动命令不变；IDE 运行需设置 `SPRING_PROFILES_ACTIVE=dev`。
- `dev` profile 未设置 `JWT_SECRET` 时为每个进程生成随机值，重启后旧登录失效。历史公开过的示例密钥（旧 dev 默认值、旧 `.env.example` 示例值、`seed_demo.py` 示例值）在所有 profile 下都被拒绝。
- 已保存凭据的加密密钥独立为 `DATI_ENCRYPTION_KEY`，不再回退到 `JWT_SECRET`，也不再使用隐含的相对密钥文件路径。升级前必须在 `.env` 写入 `DATI_ENCRYPTION_KEY`，值为当前 `JWT_SECRET` 原文，否则 Compose 直接报错或启动因无法解密已有凭据而失败。升级稳定后可更换 `JWT_SECRET`；新部署的两个变量应各用独立的随机值。
- Compose 透传 `DATI_ENCRYPTION_KEY`、`MCP_QA_LOG_RETENTION_DAYS`（默认 90）与 `MCP_STATS_RETENTION_DAYS`（默认 15）；Elasticsearch 宿主机端口改为只绑定 `127.0.0.1`。
- Flyway 迁移前会先解密 `data_source.encrypted_password`、`mcp_service.access_key`、`assistant_provider.api_key` 中带 `enc:v1:` 的值，任一失败就拒绝启动并报告表名与行编号；空库同样要求配置加密密钥。
- 曾使用公开示例 `JWT_SECRET` 的环境升级后，即使更换了 `JWT_SECRET`，若把旧的公开值填入 `DATI_ENCRYPTION_KEY`，已有凭据仍由公开值派生；建议升级后重新录入数据源密码和服务密钥。

### MCP 端点鉴权（破坏性变更）

- `POST /{code}/mcp` 只接受该服务自己的服务密钥（`Authorization: Bearer mcp_…`）。用户登录令牌和用户 API Key（`sk_…`）在这个端点一律返回 401；它们调用 `/v1/**` 不受影响。
- 每个服务一把密钥，新建服务时自动生成；升级时迁移 V15 给已有服务各补一把。服务编辑者在服务详情「接入 → 服务密钥」查看、复制或重新生成，重新生成后旧密钥立即失效。
- 升级后所有 MCP 客户端都要换成服务密钥。客户端配置里的环境变量按服务命名：`DATAGROUP_MCP_KEY_<服务代码大写，- 换成 _>`；`datagroup-verify.py` 默认读这个变量，也可用 `--token-env` 指定。
- 未知服务代码和密钥错误都返回 401，不再区分 404，没有密钥无法探测服务代码是否存在。
- 服务密钥不代表任何用户。凡是按调用人身份决定的数据限制或模板，用服务密钥调用时一律返回工具错误 `USER_IDENTITY_REQUIRED`（类别 `PERMISSION_DENIED`），既不放开限制，也不按空值执行：
  - 设置了权限维度的指标：`query_metric` 报错，消息写明指标代码和权限维度。
  - 表上启用的行级策略条件引用了 `_attr.*` 或 `_user.*`：查询该表时报错，消息写明表名。条件只用常量、`_now`、`_date` 的策略照常生效。
  - 自定义 SQL 工具、SQL 模板指标或提示词的模板引用了 `{{_user.*}}`：执行前报错，消息写明工具、指标或提示词的名称；提示词以 JSON-RPC 错误返回。`{{_now}}`、`{{_date}}` 不受影响。
- 需要按人区分数据时，改由登录后的入口（问数、调试台、工具测试）调用，或把「谁」做成工具的必填参数，见 `examples/family-finance`、`examples/couple-journal`。
- 审计日志中 MCP 端点调用的 `principal_type` 为 `SERVICE_KEY`，`principal_id` 为服务 id。

### 来源地址与反向代理（破坏性变更）

- `server.forward-headers-strategy` 固定为 `none`：通过环境变量设置 `SERVER_FORWARD_HEADERS_STRATEGY`（值为 `native` 或 `framework`）时应用拒绝启动并提示改用新配置。
- 新增 `DATI_TRUSTED_PROXIES`（逗号分隔 IP 或 CIDR，默认空）。只有直连地址在名单内时，应用才从右往左读取 `X-Forwarded-For`（多个同名请求头先合并）中第一个不在名单内的地址作为客户端地址；转发头里的地址非法时回退到直连地址，`DATI_TRUSTED_PROXIES` 配置本身非法时应用启动失败并指出出错的条目。`X-Forwarded-For` 由客户端填写，未登记代理时伪造它不影响日志、审计和 IP 白名单。
- MCP 来源 IP 白名单改为比对解析后的客户端地址。经反向代理部署且配置了白名单的环境，必须把代理地址（或网段）填入 `DATI_TRUSTED_PROXIES`，否则白名单看到的是代理地址并拒绝全部请求；同时应把应用端口限制为本机可连（例如 `XIAOAI_PORT=127.0.0.1:8085`），并让代理用 `$remote_addr` 覆盖 `X-Forwarded-For`。
- 调用日志、问答日志和 MCP 审计日志新增连接对端地址 `peer_ip`；`mcp_audit_log` 同时保存解析后的客户端地址 `client_ip`。`GET /v1/mcp-services/{id}/audit-logs` 的响应新增可选字段 `client_ip`、`peer_ip`（`McpAuditEvent`）。问答日志到期脱敏时同时清空 `peer_ip`。

### REST API（/v1）

- 新增 `GET /v1/mcp-services/{id}/access`、`POST /v1/mcp-services/{id}/access/key/rotate`、`PUT /v1/mcp-services/{id}/access/policy`，均要求服务的编辑权限。`McpServiceVO` 不含密钥。
- 新增语义包：`GET /v1/data-sources/{id}/semantic-package` 下载数据源的语义资产（需要数据源的编辑权限），`POST /v1/semantic-packages/preview` 预览导入，`POST /v1/semantic-packages/apply` 按预览的 `token` 导入到新数据源或已有数据源（已有数据源需要编辑权限）。语义包格式为 `xiaoai.semantic-package` 版本 1，不含数据库地址和用户名、密码、服务密钥和 IP 白名单，启用了行级规则的表不导出字段取值；导入到新数据源时连接信息由管理员填写，见 `docs/architecture/semantic.md`「语义包」。新增错误码 `SM039`（语义包内容不完整）、`SM040`（不是语义包）、`SM041`（版本过新）、`SM042`（预览后目标已变化，409）、`DS023`（已连上目标但读取表结构超时，504）。纯新增，已有接口和 operationId 不变。

### 元数据库迁移

- V14：`mcp_service` 加 `access_key`（加密存储）、`access_key_rotated_at`、`access_key_rotated_by`、`ip_allowlist`、`call_timeout_seconds` 五列。
- V15（Java 迁移）：为已有服务生成并加密写入密钥。
- V18：`mcp_invocation_log`、`mcp_qa_log` 加 `peer_ip`、`client_version`；`mcp_audit_log` 加 `client_ip`、`peer_ip`；`mcp_invocation_log.tool_name` 与 `mcp_usage_daily_stat.tool_name` 由 `varchar(64)` 加宽到 `varchar(128)`。

## v0.13.0 → v0.14.0

对比基线：上一发布版 `v0.13.0`（commit `f4961606`）与候选版 `0.14.0`。证据：`v0.13.0` 的 `docs/api/openapi.json` 与候选构建实际输出的 `/v3/api-docs` 逐项对比（候选快照与构建输出除版本号外一致）；MCP 工具定义对比 `McpToolType`。

### REST API（/v1）

- 操作数 159 → 171，路径数 110 → 116，新增 12 个操作，无路径或 HTTP 方法删除，无 schema 删除，已有字段没有变成必填。
- 新增能力：行级权限（`/v1/data-sources/{dataSourceId}/row-policies`，含预览）、用户属性（`/v1/user-attribute-defs`、`/v1/users/{userId}/attributes`）、用户列表（`GET /v1/users`）。
- 新增的可选响应字段：`McpAuditEvent.arguments`/`error_message`、`McpServiceVO.active_version_id`、`QueryResult.evidence`、`QueryReference.subject_id`、`MetricInfo.description`、`AssistantTrace.completion`；`RollbackRequest` 新增可选 `target_snapshot_id`。
- 枚举扩展：`tool_type` 新增 `SEARCH_OBJECTS`，网络接口 `kind` 新增 `LINK_LOCAL`、`PUBLIC`。按固定枚举解析这两个字段的客户端需要接受新值。
- **删除字段**：`AssistantSettingsRequest`/`AssistantSettingsVO` 去掉 `max_rounds`（对应迁移 V9 删除 `assistant_settings.max_rounds` 列）。请求里继续带这个字段会被忽略，读取它的客户端会拿不到值。

### MCP 工具面

- 新增预置工具 `search_objects`：检索 MySQL 数据源中一个 schema 的表、视图、存储过程、函数、触发器、事件，可返回完整建表或过程定义。可检索的 schema 限于整库范围覆盖的库和范围内各表所在的库；表和视图只返回范围内的表，触发器只返回属于范围内表的触发器；范围内 schema 的存储过程、函数和事件及完整定义可见（正文引用范围外的表时不解析、不隐藏）。默认关闭，需要在服务里逐个开启，所以已发布服务的 `tools/list` 不会因升级而变化。
- `execute_query_batch` 新增可选参数 `params`，`params[i]` 是第 i 条语句的绑定值；不传时行为与 0.14.0 之前相同。
- 其余工具名称和参数不变；`search_semantics`、`query_metric`、`inspect_metric` 的工具说明补充了结果字段的解释，`inspect_metric` 增加 `readOnlyHint` 注解。
- 配置了行级权限策略的数据源，MCP 查询结果会按策略过滤；未配置时结果不变。

### 元数据库迁移

- V7：`mcp_audit_log` 加 `arguments`、`error_message` 两列。
- V8：新增行级权限和用户属性相关的 5 张表。
- V9：删除 `assistant_settings.max_rounds` 列。这是本版唯一的非加法迁移，升级后旧版 JAR 无法直接连接已迁移的库，回滚必须按手册从升级前备份恢复。
- V10（仅 PostgreSQL）：放宽 `tool_type` 的 CHECK 约束以接受 `SEARCH_OBJECTS`。

## v0.12.0 → v0.13.0

对比基线：上一发布版 `v0.12.0`（commit `18d5431f`）与候选版 `0.13.0`（本 PR 构建）。证据：两版 `docs/api/openapi.json` 全量路径/方法/schema 对比；MCP 运行时 `tools/list`/`tools/call` 实测以 `48c135f0` 为旧版基线（issue #116 指定的起点，晚于 v0.12.0 tag，已含 #103 的治理工具内部化，见 `0.13.0-record.md`）。

### REST API（/v1）

- 路径数 83 → 107，**纯新增**：无路径删除、无 HTTP 方法变更、无 schema 删除。
- 新增能力：本体（concepts / concept-relations）、发布预检（publish-check）、MCP playground、审计日志（audit-logs）、数据授权（data-grants）、网络访问设置（network-access）、指标 join-plan、GitOps/dbt 导入导出等。
- 结论：v0.12.0 客户端的全部既有调用在 0.13.0 保持不变；新字段均为可选。

### MCP 工具面

- `update_table_metadata`、`update_column_metadata`、`upsert_business_term` 已转为**内部治理工具**：不再出现在 `tools/list`，`tools/call` 直接调用返回 `Unknown tool`（`McpToolType.isGovernanceOnly()`，由 #103 引入）。
- v0.12.0 的 `tools/list` 曾公开这 3 个工具；从包含 #103 的版本起对外隐藏。**依赖这 3 个工具的外部客户端需改用平台管理端或管理 API 完成元数据治理。**
- 其余 prebuilt 工具（`search_tables_and_terms`/`get_table_schema`/`list_tables_and_terms`/`execute_sql` 及语义指标工具 `search_semantics`/`query_metric`/`inspect_metric`）名称、参数与返回结构不变；同一已发布快照在 `48c135f0` 与 0.13.0 上的 `tools/list` 逐字一致。v0.12.0 tag（`18d5431f`）的代码没有 `isGovernanceOnly`，其 `tools/list` 会比 `48c135f0` 多出上条 3 个治理工具；从 v0.12.0 直接升级的客户端同样按上条处理（v0.12.0 tag 与候选版之间未做逐版本 MCP 实测，以本说明与 `0.13.0-record.md` 的实测基线为准）。
- `tools/call` 响应为纯增量：0.13.0 的 `SEMANTIC_CATALOG` 新增可选 `ontology` 字段（概念图，Ontology PR 2），旧客户端忽略未知字段即可，无需改造。

### 验收用例同步

- `e2e-tests/test-cases/mcp-endpoint.md` 已更新：TC-END-002/012 断言治理 3 工具不出现在公开列表，TC-END-013 改为断言 `tools/call` 按未知工具拒绝。
