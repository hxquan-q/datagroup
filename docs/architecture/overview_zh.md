# 架构总览（Architecture Overview）

[English](overview.md) | [简体中文](overview_zh.md)

本目录收录 XIAOAI 各模块的架构文档，与代码保持同步维护。建议按以下顺序阅读。

## 高层架构

![XIAOAI 架构示意图](../images/xiaoai-visual-positioning.svg)

- **前端**（`frontend/`）：Vue 3.5 + Vite 8.4 + TypeScript 5.9，组件库 Element Plus 2.14，样式 Tailwind CSS 4.3，状态与请求 Pinia 4.1 + TanStack Vue Query 5，AI 与可视化集成 Vercel AI SDK 7、ECharts 6、Vue Flow、CodeMirror 6，单元测试使用 Vitest 4。
- **后端**（`backend/`）：基于 Spring Boot 4.2.0（Java 21）的模块化单体，包含 `dati-core`、`dati-app`、`ext/auth-local`、`ext/auth-apikey` 四个模块，按 DDD 分层（`domain` / `repository` / `server`），对外提供 REST API 与标准 MCP Streamable HTTP（MCP Java SDK 2.2.0），使用 Spring Data JPA 与 Caffeine 缓存。
- **数据库**：默认使用 H2 文件库保存平台元数据，并由 Compose 卷持久化；可通过 `SPRING_DATASOURCE_*` 切换外部 MySQL / PostgreSQL。业务数据源支持 PostgreSQL、MySQL、MariaDB、ClickHouse、Doris 与 H2。
- **搜索引擎**：Elasticsearch 9.5.5 在默认单节点 Compose 部署中承载语义索引（`SemanticSearchDocument`），业务源库保持独立。

## 模块与文档索引

| 模块 | 文档 | 职责 |
|---|---|---|
| 认证（`auth`） | [authentication.md](authentication.md) | 可插拔认证（JWT / API Key）、登录与请求拦截 |
| 授权（`permission`） | [permission.md](permission.md) | 管理操作仅管理员、主题可问数授权（用户 / 用户组 / 全员）、列表静默过滤 |
| 数据源（`datasource`） | [datasource.md](datasource.md) | 数据源连接、元数据探查、表/列管理、列值抽取与检索 |
| 语义管理（`semantic`） | [semantic.md](semantic.md) | 主题（Subject）、术语（Term）、指标、表关系、dbt 导入、发布校验与 ES 语义检索 |
| AI 助手（`semantic.assistant`） | [assistant.md](assistant.md) | 体验对话与平台助手双模式架构、供应商→多模型目录、受控写操作提案机制 |
| MCP 服务（`mcp`） | [mcp-service-management.md](mcp-service-management.md) | MCP 服务生命周期、数据范围、工具/Prompt、不可变快照发布、JSON-RPC Endpoint、用量统计与调用日志 |
| 模板引擎（`common.template`） | [template-engine.md](template-engine.md) | 零依赖模板引擎，TEXT / 参数化 SQL 双渲染模式 |
| 编辑器（前端） | [editor.md](editor.md) | CodeMirror 6 模板/SQL 编辑器架构与设计决策 |

## 关键约定

- 异常统一走 `DatiException` + `ErrorCode` 枚举（前缀：`CM` 通用、`DS` 数据源、`SM` 语义、`MS` MCP、`AUTH` 认证、`PM` 权限）；错误消息按请求 `Accept-Language` 本地化，缺省回退英文。
- JSON 命名策略（dev）：`SNAKE_CASE`，前端 API 层适配。
- MCP Endpoint：`POST /{code}/mcp`（Streamable HTTP JSON-RPC，2025-11-25 协议），只接受该服务自己的访问密钥（`Authorization: Bearer mcp_...`），用户 JWT 和用户 API Key 不能调用，详见 [mcp-service-management.md](mcp-service-management.md) 2.2 节。
- 快照治理边界：体验对话（`/chat`）与外部 MCP 客户端统一基于已发布的不可变语义快照运行，不直接消费草稿或执行不受控原始 SQL。

## 本地开发

环境准备、启动命令、质量门禁与数据库重置见 [本地开发指南](../development_zh.md)。
