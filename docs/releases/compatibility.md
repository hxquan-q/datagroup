# 客户端兼容说明（v0.12.0 → v0.13.0）

对比基线：上一发布版 `v0.12.0`（commit `18d5431f`）与候选版 `0.13.0`（本 PR 构建）。证据：两版 `docs/api/openapi.json` 全量路径/方法/schema 对比 + 同一份 MCP 快照在两版运行实例上的 `tools/list` 实测（见 `0.13.0-record.md`）。

## REST API（/v1）

- 路径数 83 → 107，**纯新增**：无路径删除、无 HTTP 方法变更、无 schema 删除。
- 新增能力：本体（concepts / concept-relations）、发布预检（publish-check）、MCP playground、审计日志（audit-logs）、数据授权（data-grants）、网络访问设置（network-access）、指标 join-plan、GitOps/dbt 导入导出等。
- 结论：v0.12.0 客户端的全部既有调用在 0.13.0 保持不变；新字段均为可选。

## MCP 工具面

- `update_table_metadata`、`update_column_metadata`、`upsert_business_term` 已转为**内部治理工具**：不再出现在 `tools/list`，`tools/call` 直接调用返回 `Unknown tool`（`McpToolType.isGovernanceOnly()`，由 #103 引入）。
- v0.12.0 的 `tools/list` 曾公开这 3 个工具；从包含 #103 的版本起对外隐藏。**依赖这 3 个工具的外部客户端需改用平台管理端或管理 API 完成元数据治理。**
- 其余 prebuilt 工具（search/get/list/execute_sql 及语义指标工具 search_semantics/query_metric/inspect_metric）名称、参数与返回结构不变；同一已发布快照在 0.12.x 与 0.13.0 上的 `tools/list` 实测一致。
- `tools/call` 响应为纯增量：0.13.0 的 `SEMANTIC_CATALOG` 新增可选 `ontology` 字段（概念图，Ontology PR 2），旧客户端忽略未知字段即可，无需改造。

## 验收用例同步

- `e2e-tests/test-cases/mcp-endpoint.md` 已更新：TC-END-002/003 不再期待 3 个治理工具出现在公开工具列表中。
