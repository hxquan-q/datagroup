# AI 助手架构（Assistant）

本文档说明 XIAOAI 的双模式 AI 助手架构：模型目录共享、行为配置隔离、受控只读探查与写操作提案确认机制。

---

## 1. 设计目标与职责划分

XIAOAI 将平台内的 AI 能力明确划分为两个独立场景，共用同一套模型提供商目录，但在行为提示词、工具集、请求超时与 MCP 访问开关上完全隔离：

| 维度 | 体验对话（`mode = "chat"`） | 平台助手（`mode = "platform"`） |
|---|---|---|
| 前端入口 | 侧边栏一级路由 `/chat` | 顶栏按钮或 `Ctrl+K` 打开的右侧面板（`AssistantDock.vue`） |
| 核心定位 | 面向业务用户的受治理数据问答、指标分析与趋势解释 | 面向平台配置与语义运维的交互式助手 |
| 模型配置 | 共用管理员维护的「供应商 → 多模型」目录 | 共用管理员维护的「供应商 → 多模型」目录 |
| 默认行为 | 开启受治理 MCP 查询 | 关闭外部 MCP 查询，加载平台配置系统提示词 |
| 数据边界 | 严格基于已发布的不可变语义快照与受控能力 | 经平台领域服务与权限体系执行只读探查与提案草拟 |
| 写操作机制 | 无：不提供任何写工具，模型越权调用也会被拒绝 | 通过 `propose_platform_action` 发起平台级受控写操作提案 |
| 会话 | 只列出 `mode = chat` 的会话 | 只列出 `mode = platform` 的会话 |

会话的模式在创建时写入 `assistant_session.mode`（`POST /v1/assistant/sessions` 的 `mode` 必填），之后的对话、重跑查询和历史列表都按会话自身的模式执行，请求里不再携带模式。

---

## 2. 模型目录与行为配置

### 2.1 供应商 → 多模型统一管理

管理员在 **设置 → 助手 → 模型提供商**（`/settings/assistant/providers`）统一管理 OpenAI 兼容接口的提供商及其下挂模型：

- **提供商（`AssistantProviderPO`）**：保存名称、OpenAI 兼容 `base_url`、加密存储的 `api_key`（接口返回与工具输出均不暴露明文，仅返回 `has_api_key`）、启用状态与描述。
- **模型（`AssistantModelPO`）**：归属到具体提供商，支持连通测试与 `/models` 自动发现、手动添加、启用/停用、设为系统默认模型，以及配置支持的思考强度（`reasoning_effort`）档位与默认值。

### 2.2 分场景行为配置

管理员在 **设置 → 助手 → 助手行为**（`/settings/assistant/behavior`）通过右上角切换器分别维护 **体验对话** 与 **平台助手** 两套独立配置（`AssistantConfigService`）：

- 系统提示词（`system_prompt`）
- 单次调用超时时间（`timeout_seconds`）
- 快捷命令与受治理 MCP 查询开关

---

## 3. 平台助手工具集与安全边界

平台助手工具封装在 `PlatformAssistantTools` 中，这些工具**仅在 `platform` 模式下注入工具 Schema 并允许执行**；`AssistantChatService` 只执行本轮提供给模型的工具，`chat` 模式下即使模型调用也会被拒绝。

### 3.1 只读探查工具

| 工具名 | 能力说明 | 安全与权限边界 |
|---|---|---|
| `list_datasources` | 列出当前用户有权限访问的数据源 | 复用数据源列表静默权限过滤 |
| `list_tables` | 按数据源、业务主题或关键词检索表（支持表名、说明与别名） | 校验数据源/主题访问权限 |
| `list_remote_tables` | 实时连接数据源，列出一个 schema（缺省为默认 schema）的表，返回 `{datasource_id,schema,schemas,tables:[{name,comment,imported}],truncated}`，可按表名或注释过滤，最多 50 张 | 校验数据源查看权限；连接失败返回 `DS_SQL_ERROR` |
| `inspect_table_schema` | 查看表的字段类型、说明、别名、主键、唯一键及外键（含 `constraint_name` 与 `key_seq` 保留复合外键分组） | 校验表所属数据源权限 |
| `list_table_relations` | 列出主题下的表关联关系并解析表名 | 校验主题访问权限 |
| `list_ontology` | 读取主题草稿中的概念、概念关系与指标概念标签 | 校验主题访问权限 |
| `list_model_providers` | 列出已配置的模型提供商及其下属模型 | 仅管理员可调用；仅返回 `has_api_key`，永不返回密钥明文 |
| `list_mcp_services` | 按关键词（匹配名称）列出 MCP 服务，最多 50 个，返回 `{services:[{id,code,name,status,active_version_number,editable,enabled_tools}],truncated}`；`enabled_tools` 只计已启用的工具，不同于列表接口里恒为预置工具总数加自定义工具数的 `tool_count` | 复用服务列表的可见性过滤 |
| `inspect_mcp_service` | 查看一个服务：`{id,code,name,description,status,endpoint_path,active_version_number,scopes:[{scope_type,reference_id,access_mode,allowed_schemas,name}],tools:[{type,name,enabled,write}],custom_tools,changes:{has_changes,modified_components},publish_check:{blockers:[{code,message}],warnings:[{code,message}]}}`；`modified_components` 由 `GET /{id}/diff` 的逐条对象变更按组件归并；`tools` 只列预置工具，自定义工具只给数量 | 需要服务查看权限，以及范围内每个主题、数据源的查看权限（与发布相同） |
| `describe_platform_action` | 返回一种提案的 `target_id` 和 payload 说明 `{kind,usage}` | 未知类型返回 `SM_ASSISTANT_INVALID_DRAFT` |

`publish_check` 来自 `McpServicePublishService.previewPublish`，和 `publish()` 走同一组检查、同样的顺序：范围为空（`SCOPE_EMPTY`），然后是范围内每个主题的 `SubjectPublishGate.inspectDraft`，都通过时再检查冻结后的候选快照（行权限绑定、验证证据）。`blockers` 是发布会在第一道不通过的检查处报出的问题；`warnings` 是各主题的警告，加上开启写工具时的 `WRITE_TOOLS_ENABLED`，它们不拦截发布。

### 3.2 受控写操作提案（`propose_platform_action`）

所有平台写操作均遵循 **先探查 → 生成提案 → 界面展示 diff/参数 → 用户显式确认 → 领域服务重检权限并落库** 的两阶段机制，助手在用户确认前不得声称已保存。

每一类提案由一个 `AssistantProposalHandler` 实现，`AssistantProposalRegistry` 按 `kind` 汇总，工具 Schema 的 `kind` 枚举由它生成；新增一类提案只需新增一个处理器。`propose_platform_action` 的说明只有一句话，各类提案的 `target_id` 和 payload 由 `describe_platform_action` 按需返回，这样平台模式的工具 Schema 不随提案类型增多而变长。确认时：

- 登记表先取目标的当前版本和值（`current()`），与起草时记录的 `object_version`、`current_value` 不一致就返回 409 `SM_ASSISTANT_CONFLICT`，不写入；新建类提案没有目标，不做这一步。
- 新建类提案返回新对象的 ID，存入 `assistant_proposal.result_id`，接口以 `result_id` 返回；下一轮对话把本会话最近 30 条提案的结果以 JSON 附在系统提示末尾（`{"kind","target","status":"applied|rejected|pending|failed","created_id","error"}`），模型据此在后续步骤使用新对象的 ID。结果不以助手消息的形式出现，避免模型在回复中模仿这种格式。
- 确认因业务错误失败时（如连接探测失败、版本冲突），这次确认的事务整体回滚，提案仍是待确认；随后另开一个事务把 `<错误码>: <消息>`（最长 512 字符）写入 `assistant_proposal.last_error`，接口以 `last_error` 返回，原错误照常返回给调用方。提案记录里这类提案的 `status` 是 `failed` 并带 `error`，模型据此说明原因并重新起草，或请用户改正卡片上的输入后重试。之后无论确认成功还是拒绝，都会清空 `last_error`。错误消息不含确认卡片上填写的密钥。
- 需要密钥的提案（`provider_create` 的 API Key、`datasource_create` 的数据库密码）在提案上标出 `secret`，由确认卡片收取，随 `POST /v1/assistant/proposals/{id}/apply` 的请求体 `{secret}` 传入，只用于本次应用，不进入对话、草稿或日志；对话里给出的 `api_key`、`password`，以及带凭据的 JDBC URL，起草时会被拒绝。

| 提案类型（`kind`） | 对应操作 | 关键约束 |
|---|---|---|
| `metric` / `term` | 修改指标或术语的单个字段（`payload={field,value}`） | 走 `MetricService` / `TermService`；与当前值相同则不写入 |
| `metric_create` / `metric_delete` | 新建或删除指标 | 新建的 payload 就是指标新建接口的请求体（snake_case），起草时按同一套规则校验（`CreateMetricRequest` 的字段约束加 `MetricService.validateNewMetric`），校验不过不生成卡片；删除按 `revision@updated_at` 检查版本 |
| `subject_create` / `subject_update` | 新增或修改业务主题 | 新增必填 `datasource_id`，可带 `table_ids` 一并加表（表须属于该数据源），写入创建者；更新保留原有别名不被清空 |
| `subject_tables_add` / `subject_tables_remove` | 主题加表或移表 | 表须属于主题的数据源；已在主题里的表不能再加，不在主题里的表不能移；移表卡片的 `current_value` 是随之删除的对象计数 |
| `subject_delete` | 删除主题 | `current_value` 是随主题删除的对象计数；起草后计数变化（如新增了指标）确认时返回 409 |
| `term_create` / `term_delete` | 新增或删除业务术语 | 走 `TermService` 权限与校验 |
| `relation_create` / `relation_update` / `relation_delete` | 新增、修改或删除表关联关系 | 走 `TableRelationService` 校验；修改每次一个字段（`fact_column`、`dimension_column`、`cardinality`、`description`），起草时校验基数取值 |
| `table_update` / `column_update` | 更新表或字段的说明与别名 | 走 `TableService` / `ColumnService`；表的说明和别名在接口里一起写入，提案只改一个字段，另一个保留原值 |
| `concept_*` / `concept_relation_*` | 新增、修改或删除本体概念与概念关系 | 走 `OntologyService` |
| `provider_create` / `provider_model_create` | 新增模型提供商或下属模型 | 仅管理员可操作；API Key 由确认卡片收取并加密存储 |
| `datasource_create` | 连接一个数据库 | payload 是数据源新建接口的请求体去掉密码，起草时按 `CreateDataSourceRequest` 的字段约束和 `JdbcUrl.parse` 校验，不连库；确认时走 `DataSourceService.addDataSource`，先测连接，失败不保存；密码由确认卡片收取 |
| `tables_import` | 把一个 schema 的表导入平台 | 需要数据源编辑权限；起草时实时列出该 schema 的表，不存在的表名报错，已导入的表跳过；确认时走 `TableService.batchAddTables`，按数据源 `updated_at` 检查版本 |
| `metadata_sync` | 重新同步已导入表的列和外键 | 需要数据源编辑权限；走 `MetadataSyncService.syncDataSourceManually`，同步日志为 `FAILED` 时确认失败 |
| `mcp_service_create` | 在主题或数据源上新建 MCP 服务 | payload 是服务新建接口的请求体 `{code,name,description,data_scopes}`，起草时按 `McpServiceCreateRequest` 的字段约束和 `McpServiceService.validateNewService`（与新建共用：编码格式、编码唯一、范围非空、每个引用的查看权限、范围归一化）校验，错误码与接口相同；确认时走 `createMcpService` |
| `mcp_scope_update` | 整体替换服务的数据范围 | 需要服务编辑权限；校验同新建；版本是当前范围归一化后的指纹，起草后范围被改过则确认返回 409；确认时走 `saveDataScope`，改的是草稿 |
| `mcp_tool_toggle` | 开关一个预置工具 | 需要服务编辑权限；只能开关预置工具；三个写工具（`UPDATE_TABLE_INFO`、`UPDATE_COLUMN_INFO`、`UPSERT_TERM`）只能关不能开，开启要到服务的工具页手动操作；确认时走 `McpToolService.updatePrebuiltTool` |
| `mcp_publish` | 发布服务草稿 | 需要服务编辑权限；起草时跑 `inspect_mcp_service` 同一套检查，有 blocker 返回 `MS_SERVICE_VALIDATION_FAILED` 和各条消息，草稿与当前版本相同返回「nothing to publish」；版本是候选快照内容的指纹，起草后草稿被改过确认返回 409；确认时走 `publish()` |
| `mcp_service_disable` / `mcp_service_enable` | 停用已发布的服务 / 启用已停用的服务 | 需要服务编辑权限；状态不对返回 `MS_SERVICE_STATUS_INVALID`；确认时重读状态，变了返回 409 |

确认卡片按以下约定通用渲染：

- 新建类提案的 `field` 为 `create`，`proposed_value` 是 JSON 对象；卡片隐藏以 `_id`、`_ids` 结尾的键，所以需要展示的 ID 都配一个可读的兄弟字段（如 `tables` 是 `schema.table` 形式的表名，`metric_create` 带 `concept_id` 时附 `concept` 概念名称）。
- 删除类提案的 `field` 为 `delete`，`proposed_value` 为 `DELETE`；`subject_delete` 的 `current_value` 是随之删除的对象计数（JSON 对象，只列非零项）。
- `subject_tables_add` 的 `field` 为 `add_tables`、`current_value` 为空，`subject_tables_remove` 的 `field` 为 `remove_tables`、`current_value` 是计数；两者的 `proposed_value` 都是 `{"tables":[…],"table_ids":[…]}`。
- 计数的键：`tables`（主题与表的关联）、`terms`、`term_relations`、`metrics`、`validation_cases`、`table_relations`、`concepts`、`concept_relations`。概念和概念关系由外键级联删除，也计入。
- 数据源类提案：`datasource_create` 的 `proposed_value` 是 `{name,description,type,jdbc_url,username}`；`tables_import` 的 `field` 为 `import_tables`、`current_value` 为空，`proposed_value` 是 `{"schema":…,"tables":[表名…]}`，只含尚未导入的表；`metadata_sync` 的 `field` 为 `sync`、`current_value` 为空，`proposed_value` 是数据源名称。
- MCP 服务类提案：范围的可读形式是 `主题 <名称>` 或 `数据源 <名称>`，`SCHEMA_SCOPE` 再加 ` · schema a, b`；`scope_refs` 是确认时写入的归一化范围项 `[{scope_type,reference_id,access_mode,allowed_schemas}]`，卡片不显示。
  - `mcp_service_create`：`proposed_value` 是 `{code,name,description,scopes:[…],scope_refs:[…]}`。
  - `mcp_scope_update`：`field` 为 `scopes`，`current_value` 是 `{"scopes":[…]}`，`proposed_value` 是 `{"scopes":[…],"scope_refs":[…]}`。
  - `mcp_tool_toggle`：`field` 为 `tool_state`，`target_name` 是 `<服务名> / <对外工具名>`，`current_value`、`proposed_value` 是 `enabled` 或 `disabled`。
  - `mcp_publish`：`field` 为 `publish`，`current_value` 是 `{"active_version":n|null,"changes":[改动部分]}`，`proposed_value` 是 `{"release_note":…,"changes":[…],"warnings":[警告消息]}`；改动部分由 `GET /{id}/diff` 的逐条对象变更按组件归并；首次发布以 `active_version` 为 `null` 表示。
  - `mcp_service_disable` / `mcp_service_enable`：`field` 为 `status`，`current_value` 是当前状态，`proposed_value` 是 `DISABLED` 或 `PUBLISHED`。

从接入数据库到组建主题的顺序是：`datasource_create` → `list_remote_tables` 选表 → `tables_import` → `list_tables` 取得导入后的表 ID → `subject_create`（带 `table_ids`）→ `table_update` / `column_update` 补说明 → `relation_create` → `metric_create`，后一步使用系统提示末尾提案结果里的 `created_id`。

把数据交付成 MCP 服务的顺序是：`list_mcp_services` 查重 → `mcp_service_create`（范围取自 `list_subjects` / `list_datasources`）→ 需要时 `mcp_tool_toggle` 开关只读工具 → `inspect_mcp_service` 看 blocker 和改动 → `mcp_publish`。发布后助手告诉用户 `endpoint_path`，调用方用该服务的访问密钥鉴权，密钥在服务详情页查看或重置；助手不读取也不创建密钥。

确认在 `AssistantProposalService.decide` 开启的事务里执行，这个事务锁住提案行；记录失败原因的事务要等它回滚、释放行锁后才开始，所以不会和它互相等待。`datasource_create` 的连接探测在确认事务内进行，最长 10 秒（`JdbcConnections.PROBE_TIMEOUT`），期间提案行保持锁定，重复点击确认只会新建一个数据源。`metadata_sync` 调用的 `syncDataSourceManually` 不加入调用方事务，每张表和同步日志各自提交，与接口和定时同步一致。`mcp_publish` 调用的 `publish()` 加入确认事务：它声明的 `READ_COMMITTED` 在加入已有事务时不生效，确认事务按数据库默认隔离级别运行（PostgreSQL、H2 为读已提交，MySQL 为可重复读）。可重复读下发布照样安全：起草后有人发布或回滚过，`current()` 读到的当前版本已经不同，确认返回 409；确认事务首次读到服务行之后才发生的发布或回滚，由 `publish()` 的加锁读发现 `active_version_id` 变了并返回 `MS_SERVICE_VERSION_CONFLICT`，所以之后从事务快照读到的最大版本号不会过期；服务行锁持有到确认提交，确认在发布之后只更新提案行；快照缓存在 `@TransactionalEventListener` 里失效，等确认提交后才执行。

未纳入提案的操作（如编辑或删除数据源、已有模型提供商/模型，删除或回滚 MCP 服务，自定义 SQL 工具、提示词、API Key、访问授权，开启写工具）由系统提示词引导用户前往对应页面手动完成。

---

## 4. 体验对话的只读 SQL

体验对话选中已发布的 MCP 服务后，优先使用已发布指标。没有合适指标时可以执行临时只读 SQL，结果会标明不是经过认证的指标口径。

从可问主题进入时，`GET /v1/mcp-services?subject_id=…` 先检查主题查看权限，再按当前发布快照过滤和分页。提问上下文同时带有 `subject_id` 和 `mcp_service_id` 时，指标、概念、元数据和 SQL 工具只使用该主题与当前可见范围的交集。共享表的访问规则仍基于完整快照校验。未选服务时只能查看该主题的语义信息。

会话详情的 `scope` 取自最后一轮提问，用于恢复主题和服务。历史查询重跑按对应轮次的原始提问和当前权限重新限定范围。查询结果的归属主题仅用于溯源，不能代替用户当时的选择。

指标结果中的 `evidence.time_grain` 取自执行器实际采用的分组。按周查询日指标时，该字段为 `week`。趋势查询的筛选区间为左闭右开，保留调用方提交的原始时间边界。普通指标的同名参数按原文展示。

- **启用条件**：行为配置允许 MCP 查询，且发布快照启用了 `execute_sql`（新建服务默认不启用）。满足后提供 `search_tables`、`get_table_schema`、`execute_sql` 三个工具，前两个不需要单独启用。三者都经 `PublishedToolDispatcher` 执行并写入同一审计记录，主题权限、行策略、时间窗、EXPLAIN 限制和截止时间照常生效。
- **单轮限制**：每次只能提交一条语句；用到的表必须先在本轮由 `get_table_schema` 返回；指标与 SQL 的成功查询合计最多 3 次，SQL 失败最多 3 次。
- **重复计算检查**（`JoinDuplicateCheck`）：按已确认的表关系检查 `SUM`、`AVG`、`COUNT(列)`。能证明数值被关联重复时，在访问数据库前返回 `JOIN_REPEATS_VALUES`；无法证明时照常执行，`join_check` 记为 `unverified`。外部 MCP 的 `execute_sql` 和 `execute_query_batch` 使用同一检查。
- **权限维度**（`InAppSqlGuard`）：非管理员不能用 SQL 读取带权限维度的指标所用的事实表及其权限路径上的表，按完整快照判断，拒绝信息不含对象名称。权限路径无法解析时，拒绝该数据源上的全部 SQL。
- **敏感列**（`InAppColumnPolicy`、`SqlColumnUse`）：查询、过滤、表达式、CTE 或通配符涉及敏感列时拒绝，列无法由元数据确认时也拒绝；两个元数据工具给敏感列加 `sensitive` 标记，不返回样例值。
  - 电话、邮箱、证件号、银行卡、密钥一律禁止，优先于下面的名称规则，例如 `product_contact_phone`。
  - 名称列拆词后每个词都要认识，且至少有一个业务对象词（产品、物料、组织、公司、工厂、车间、设备、地区等）才允许，例如 `product_name`、`org_name`、`产品名称`。含人员词或不认识的词就禁止，例如 `customer_name`、`product_manager_name`、`联系人`。
  - `name`、`display_name`、`名称` 等看不出归属的列由所在表决定：`product.name` 允许，`customers.name` 禁止。未限定的列只要有一个可能的来源表禁止，就禁止。
  - 别名、CTE 和子查询按来源列判断，改名不能绕过。

权限维度和敏感列两项只约束应用内 SQL，不改变外部 MCP 和 `get_sample_data` 的行为。

结果用 `kind` 区分 `metric` 和 `sql`，SQL 结果的 `sql_evidence` 保存提交的原始语句、数据源、表、执行时间、行数上限、服务版本和 `join_check`。重跑按当前权限重新执行全部检查，只免去读取表结构这一步。历史回答记录所用表涉及的全部可见主题，服务或任一主题的权限被收回后，回答会隐藏。

---

## 5. 流式对话与协议适配

- **后端流式客户端**：`OpenAiAssistantChatLlmClient` 基于 SSE 解析增量文本、思考内容与 `tool_calls` 分片；对后续分片返回空 `id`/`name` 的兼容接口保留首个分片的元数据，避免工具调用丢失。
- **失败原因**：轨迹中的每个工具和 `tool` 结束事件带 `error_code`，成功时为 `null`，失败时是 `ToolError` 或 `ErrorCode` 的枚举名。达到单轮查询次数或 SQL 失败次数上限时为 `QUERY_LIMIT_REACHED`，其他没有枚举名的失败为 `TOOL_FAILED`；不含错误消息、表名或模型输出。
- **整轮超时**：`AssistantTurnStream` 在截止时间停止一轮时，先发送一个 `failed` 事件（状态 504，错误码 `SM062`）再关闭连接。用户取消或连接断开不发送该事件，每轮最多一个 `done` 或 `failed`。
- **前端工作台与悬浮窗**：基于 Vercel AI SDK 与 `vue-stream-markdown` 实现流式渲染（Markdown、代码高亮、KaTeX 公式、Mermaid 图表、HTML/SVG 独立预览、查询结果表格与 ECharts 图表），支持中止生成、会话持久化与提案卡片一键确认。
