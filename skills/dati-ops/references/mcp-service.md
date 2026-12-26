# MCP 服务模块操作要点

> 接口定义以 `docs/api/openapi.json` 为准,本文件只补充 openapi 之外的业务知识。

## 状态机

```text
DRAFT ──publish──▶ PUBLISHED ──disable──▶ DISABLED
                     ▲                       │
                     └───────enable──────────┘
```

- **发布 ≠ 上线**:`DISABLED` 状态下 publish,状态保持 DISABLED(只出新快照版本)
- 每次 publish 生成一个**快照版本**(version_number 递增),返回 `IdResponse` 即快照 id

## 创建与发布流程

```text
1. POST /v1/mcp-services                    创建即带数据范围(必填!)
2. PUT  /v1/mcp-services/{id}/data-scope    后续可修改数据范围
3. POST /v1/mcp-services/{id}/publish       发布;body 可选 {release_note}
```

- 创建 body 的 `data_scopes` **必填**(minItems: 1),格式 `[{scope_type, reference_id}]`,`scope_type` 为 `DATA_SOURCE` / `SUBJECT`;`reference_id` 对应数据源/主题 id
- **数据范围为空时发布失败**:`MS_SERVICE_DATA_SCOPE_EMPTY`
- `GET data-scope` 可查当前范围;`PUT data-scope` body 为 `{items: [...]}` 全量替换

## 版本管理

- `GET /v1/mcp-services/{id}/diff`:**发布前**调用,对比草稿与当前线上版本,仅管理员可调用。返回 `{has_changes, active_version_number, changes}`;从未发布过的服务 `active_version_number` 为空,草稿全部对象列为 `ADDED`。
  - `changes` 每项包含 `object_type`(BASIC_INFO / DATA_SCOPE / TOOL / PROMPT / METRIC / TABLE_RELATION / CONCEPT / CONCEPT_RELATION)、`object_name`、`action`(ADDED / MODIFIED / DELETED)、`modified_by`、`modified_by_name`、`modified_at`、`before`、`after`;新增行 `before` 为空,删除行 `after` 为空。修改人取对象当前记录,对象已删除或历史数据没有操作人时为空。
  - `before`/`after` 是对象的完整业务字段,编号已替换为名称;数据范围整体增删各一行,已有范围内增删表逐表一行,访问模式或允许 schema 变化时只报整体修改、不展开表行。
- `GET /v1/mcp-services/{id}/publish-check`:服务级发布检查,仅管理员可调用。返回 `{blockers, warnings, draft_version}`;`warnings` 除各主题警告外,还含启用写工具时的 `WRITE_TOOLS_ENABLED`,以及服务内有权限维度指标且启用了 SQL 工具(预置 `execute_sql`/`execute_query_batch` 或自定义工具)时的 `PERMISSION_DIMENSION_SQL_BYPASS`。
- `GET .../snapshots` → 快照列表（`id`、`version_number`、`release_note`、`change_summary`、`publisher_name`）。`change_summary` 为 `{first_release, items:[{object_type, action, count}]}`,汇总本次发布或回滚相对原线上版本的对象变化;首次发布为 `{first_release: true, items: []}`。`publisher_name` 为发布人的显示名。
- `POST .../rollback` → body `{target_version_number, target_snapshot_id?, release_note?}`。历史有同号版本时仅凭版本号会返回 `409 / MS027`，此时在同一服务的快照列表中选定一条，将其 `id` 传入 `target_snapshot_id`。
- 回滚内部会做发布;回滚后如需上线,注意当前状态(参考状态机)

## 访问密钥与调用限制

- 每个服务创建时自动生成访问密钥(`mcp_` 开头)。`/{code}/mcp` 只接受 `Authorization: Bearer <访问密钥>`,用户 JWT 和用户 API Key 一律 401
- 以下接口都要求服务的 EDIT 权限,返回同一结构(`access_key`、`access_key_rotated_at`、`access_key_rotated_by`、`ip_allowlist`、`call_timeout_seconds`、`last_invoked_at`、`last_invoked_ip`):
  - `GET /v1/mcp-services/{id}/access`:查看密钥与调用限制
  - `POST /v1/mcp-services/{id}/access/key/rotate`:重置密钥,旧密钥立即失效
  - `PUT /v1/mcp-services/{id}/access/policy`:body `{ip_allowlist: [...], call_timeout_seconds}` 全量替换;白名单条目为 IPv4/IPv6 地址或 CIDR,空数组表示不限制;超时 1~600 秒,`null` 表示不限制。非法条目 `MS028`,超时越界 `MS029`
- 密钥调用不带用户身份:数据只受服务数据范围限制,不按个人授权过滤;行级策略里的 `_attr.*`、`_user.*` 按 NULL 计算

## 工具(Tools)

- 8 种工具类型(7 预置 + 1 自定义 PARAMETERIZED_SQL),用途、config 结构、使用策略见 [tools.md](tools.md)
- `POST .../tools/detect-annotations` → 从模板 SQL 检测操作属性,body `{template, parameters?}`,返回 `read_only` / `idempotent` / `destructive` / `detected_operation`(发布前建议检测)
- `POST .../tools/{toolId}/test` → 测试工具执行,返回 `ToolTestResponse`;测试是发布前的必要验证手段

## Prompt

- `GET / POST .../prompts` → 列表/创建(`McpPromptRequest`);`PUT / DELETE .../prompts/{promptId}`
- prompt 内容使用与 SQL 模板**同一套模板语法**,参数见 `PromptParameter`(name/description/required),语法参考 [templates.md](templates.md)

## 模板预览

- `POST /v1/template/preview` → 渲染模板(用于工具 prompt 等场景的预览)
- `POST /v1/template/extract` → 从模板文本提取变量列表
