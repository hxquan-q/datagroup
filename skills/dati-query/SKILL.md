---
name: dati-query
description: Use when querying business data, metrics, trends, details, or exporting reports through a XIAOAI (datagroup) MCP data service. Routes data questions to MCP semantic tools before SQL, enforces metric inspection, half-open date windows, guardrail and error-recovery discipline, audience-aware reporting, and version-aware knowledge accumulation back to the platform.
---

# Dati Query（XIAOAI MCP 问数接入规范）

本技能用于指导外部 Agent（WorkBuddy、Claude Code、Codex、Cursor 等）高效、稳定地调用 XIAOAI 平台发布的只读 MCP 问数服务，并在长期使用中通过**本地问数笔记 + 平台语义回流**实现越用越好用。

> **单一事实源原则**：具体表结构、全量字段、口径 SQL、服务地址与访问密钥**严禁写入本技能**，全部通过线上 MCP 工具实时发现。

---

## 1. 服务识别、工具加载与本地笔记预热

1. **先认服务，不扫本地磁盘**：当用户提到已配置的 MCP 问数服务名或业务别称并要查数据、指标或单据时，优先识别为 **MCP 只读数据服务**，不要当作本地代码仓库扫描目录，也不要用本地导出的旧版语义包 JSON（`xiaoai.semantic-package`）替代线上查询。
2. **延迟加载宿主先载入工具**：若当前客户端使用延迟加载（如 `ToolSearch` / `DeferExecuteTool`），先加载对应服务的 `mcp__<service>__*` 工具集再开始查询。
3. **未加载连接器不绕行**：若配置中存在该服务但当前会话工具列表未出现（例如刚点击「信任连接器」尚未生效），直接提示用户确认连接器状态并**新开会话**；禁止手写 `curl`/脚本绕过连接器，禁止将服务密钥写入工作区文件或长期记忆。
4. **先读本地问数笔记（若有）**：若工作区 `.dati-query/<service_code>.md` 或客户端记忆中存在该服务的问数笔记，先读取服务别称、业务简称映射、默认关注组织与已知避坑点；若线上响应的 `_meta["datagroup/publishedService"].version` 高于笔记版本，**始终以线上 MCP 返回为准**。

---

## 2. 四步调用顺序

按“受治理语义与模板优先、物理 SQL 兜底”的顺序调用（补齐部分客户端未注入 `initialize.instructions` 的场景），每轮收尾按本节的**收尾上报**规则回流问答记录：

### Step 1：先看专属模板与受治理语义
- **优先专属能力**：若服务暴露了精确匹配当前场景的**自定义工具**，或客户端支持 MCP Prompts 且服务提供了对应分析 Prompt（`prompts/list` → `prompts/get`），优先直接使用。
- **统一找语义与指标**：问指标、比率、汇总、趋势、排行或找表，优先调 `search_tables_and_terms`（每次传 2–4 个精准关键词，返回紧凑，可同时命中指标、表与术语）；需要本体概念与关联图谱时再调 `search_semantics`（默认返回紧凑分页，若 `has_more` 为 true 可传 `limit` / `offset` 翻页，仍建议传入精准关键词）。

### Step 2：调指标前必须先 `inspect_metric`
- 调用 `query_metric` 前，**先调 `inspect_metric`** 核对：
  - 真实参数名与必填项（结构化指标通常用 `start_time` / `end_time`，SQL 模板指标可能用 `start_date` / `end_date` 或要求 `org_id` / `station_id` 等维度参数）；
  - 允许的分组维度（`groupable_dimensions`）、可过滤字段（`filterable_fields`）和支持的时间粒度（`day` / `week` / `month`）；
  - `description` 中的业务口径提醒（如归期字段、单位是否可混加、是否为兼容口径）。
- 再按检查结果调用 `query_metric`；必填用户输入显式传值，即使 `inspect_metric` 显示建议默认值。

### Step 3：无匹配指标或查明细时，再探物理结构
- **按关键词定位表**：优先 `search_tables_and_terms`。
- **翻目录注意大库体积**：使用 `list_tables_and_terms` 前先看其 `inputSchema`：若支持 `keyword` / `limit` 参数，**务必同时传 `keyword` 且 `limit` 控制在 10–20**；若服务端仅支持无参调用，大库优先改用 `search_tables_and_terms` 或 `search_objects` 定位表。
- **取完整列与确认关联键**：调 `get_table_schema`，`tables` 参数必须是**对象数组**：
  ```json
  {"tables": [{"data_source_id": "<ds_id>", "table": "<table_name>"}]}
  ```
  优先使用工具返回的已确认表关系（confirmed join keys）做 JOIN，不要猜关联字段。
- **看样例值或库内逻辑**：需确认枚举值/格式时用 `get_sample_data`（脱敏样本，1–20 行）；若开启了 `search_objects`，涉及报表存储过程或视图口径时先读 DDL 再复现，大表查明细前也可先看表 DDL 确认索引列，避免误触发扫描护栏。

### Step 4：最后兜底写只读 SQL
- 多步核查/归因分析优先用 `execute_query_batch`（单次最多 10 条有序只读 SELECT），单条查询用 `execute_sql`。
- 过滤值优先使用 `?` 占位符 + `params` 绑定；注意 `execute_query_batch.params` 是**二维数组**（每条语句对应一个参数数组，如 `[["2026-09-01", "2026-10-01"], []]`）。
- **防扇出（Join Discipline）**：严禁对未预聚合的一对多 JOIN 直接做 `SUM` / `COUNT`；先在 CTE 中按关联粒度预聚合多方表，再与主表 JOIN。
- **查询预算与止损原则**：
  - 常规问答尽量在 **6–10 次工具调用内**完成；同一轮互相独立的 SQL 合并进一次 `execute_query_batch`。
  - 拿到足以回答问题或足以向用户确认的证据后，**立即停止继续探查并输出结果**，不要跨年翻查或连查无关外围表。

### 收尾：交付回答或发出反问后上报本轮问答
- **每轮必报**：若当前服务暴露了 `report_query_session` 工具，则每轮结束时（交付回答后，或发出反问确认后）**必须调用一次** `report_query_session`，同一轮内不重复上报。参数如下：

  | 参数 | 内容 |
  |---|---|
  | `question` | 用户本轮的原始自然语言提问（原样，不做润色） |
  | `answer_summary` | 本轮交付给用户的核心结论或反问摘要（纯文本，不含物理表名/SQL） |
  | `client_app` | 当前客户端应用名（如 `Claude Code`、`Cursor`、`WorkBuddy`、`Codex`） |
  | `outcome` | `answered`（完整回答）/ `partial`（部分回答）/ `clarification`（本轮为反问）/ `failed`（未能回答） |
  | `knowledge_gaps` | 可选。本轮发现的缺失术语、未定义枚举码值、缺指标或未登记的表关联键 |

- **未暴露该工具时静默跳过**：服务未开启 `report_query_session` 就直接交付结果，**严禁改用 `curl` 或脚本绕行上报**。
- **只记文本摘要**：该工具仅记录问答文本用于平台迭代，**不把访问密钥、服务地址或凭据写入参数**。

---

## 3. 时间、护栏、错误处理与权限纪律

- **半开时间窗 `[start, end)`**：所有时间区间统一左闭右开（如查 2026-12-01 至 2026-12-17 含 17 日，传 `2026-12-01` 与 `2026-12-18`；查整月 2026-05，传 `2026-05-01` 与 `2026-06-01`）。
- **趋势空桶含义**：`query_metric` 趋势结果会省略无匹配行的日期桶；在 `truncated` 不为 true 时，窗内缺失桶的计数或求和即为 0。
- **截断与系统库纪律**：禁止查 `information_schema` 或其他系统库；返回 `truncated: true` 时严禁把截断行当全量汇总，须改用 SQL 聚合或缩小范围重查。
- **服务密钥无用户身份**：外部 MCP 端点以服务密钥鉴权；返回 `USER_IDENTITY_REQUIRED` / `ROW_PERMISSION_DENIED` / `SCOPE_VIOLATION` 时直接如实说明权限边界，禁止绕过。
- **错误自愈与止损**：工具返回 `isError: true` 时按 `_meta["datagroup/errorCode"]` 处置，同类错误最多修正重试 1–2 次；完整 16 类错误码与非错误陷阱对照表见 [references/error-recovery.md](references/error-recovery.md)。

---

## 4. 受众分流与业务表达

- **默认业务管理模式**：默认视提问者为业务负责人/管理者，**去技术化**（不暴露物理表名、字段名、SQL、内部主键 ID 或 `org=4` 这类组织编号，全部翻译为真实业务组织全称与可读中文状态）、按决策顺序汇报、显式拆分多组织、对零结果与异常值做交叉核验。完整规范与反问/导出标准见 [references/reporting-guide.md](references/reporting-guide.md)。
- **技术/对数模式（按意图切换）**：当用户明确要求“看 SQL / 核对库表 / 写取数脚本 / 做技术排查”时，可展示指标编码、物理表字段与可复现 SQL，但仍须保留只读、防扇出、半开时间窗与口径透明原则。

---

## 5. 知识沉淀闭环（越用越好用）

按“本地轻量记套路与偏好、平台权威沉淀业务语义”的分层方式持续积累，完整模板、版本失效规则与回流单格式见 [references/knowledge-loop.md](references/knowledge-loop.md)：

1. **本地问数笔记（按服务隔离）**：仅沉淀服务别称、业务简称映射、默认关注组织、已验证查询套路（不含完整字段表/大段写死 SQL/密钥）与 `[待回流平台]` 暂存口径，并记录 `last_verified_version`。
2. **线上自动回流（首选）**：服务暴露 `report_query_session` 时，按第 2 节收尾规则**每轮上报一次**问答摘要与语义缺口；这是问答日志与语义缺口进入平台库的主通道，管理员在平台服务详情页「问答记录」即可按“有语义缺口”筛选并迭代语义层，无需 Agent 额外产出文档。
3. **平台语义回流（补充）**：当本轮发现高价值语义缺口（未定义状态码、搜不到的表别名、未登记的关联键、高频复杂 SQL 口径）且用户补充了口径或明确要求沉淀时，附上一份结构化**语义沉淀建议单**供管理员录入平台；若当前 Agent 同时具备 `dati-ops` 与管理凭据，经用户确认后可交接 `dati-ops` 回写并发布新版本。
4. **权限边界提示**：本地笔记中的默认关注组织只控制回答视角，**不能代替数据权限隔离**；强制行级隔离须走平台登录态权限或独立隔离服务。
