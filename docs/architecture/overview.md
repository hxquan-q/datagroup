# Architecture Overview

[English](overview.md) | [简体中文](overview_zh.md)

This directory contains architecture documentation for XIAOAI modules, maintained continuously alongside the codebase. We recommend reading in the order listed below.

## High-Level Architecture

![XIAOAI Architecture Diagram](../images/xiaoai-visual-positioning.svg)

- **Frontend** (`frontend/`): Vue 3.5 + Vite 8.4 + TypeScript 5.9, shadcn-vue / Reka UI, Element Plus 2.14, Tailwind CSS 4.3, Pinia 4.1, TanStack Vue Query 5, Vercel AI SDK 7, ECharts 6, Vue Flow, CodeMirror 6, and Vitest 4.
- **Backend** (`backend/`): Modular monolith on Spring Boot 4.2.0 (Java 21) comprising `dati-core`, `dati-app`, `ext/auth-local`, and `ext/auth-apikey`. Organized by DDD layers (`domain` / `repository` / `server`), exposing REST APIs and MCP Streamable HTTP (`MCP Java SDK 2.2.0`), with Spring Data JPA and Caffeine caching.
- **Database**: The default Compose stack stores platform metadata in PostgreSQL 17. H2 supports isolated tests and lightweight deployments. Business data sources support PostgreSQL, MySQL, MariaDB, ClickHouse, Doris, and H2.
- **Search Engine**: Elasticsearch 9.5.5 powers the semantic index (`SemanticSearchDocument`) in the bundled single-node Compose setup and is separate from business source databases.

See [change ownership and verification](overview_zh.md#变更范围与验收) for the cross-module workflow.

## Module & Document Index

| Module | Document | Responsibilities |
|---|---|---|
| Authentication (`auth`) | [authentication.md](authentication.md) | Pluggable authentication (JWT / API Key), login, and request interception |
| Authorization (`permission`) | [permission.md](permission.md) | Administrator-only management, subject askable grants (users, groups, all users), silent list filtering |
| Data Source (`datasource`) | [datasource.md](datasource.md) | Database connectivity, metadata probing, table/column management, column sample extraction & search |
| Semantic Management (`semantic`) | [semantic.md](semantic.md) | Business subjects, terms, metrics, relations, dbt import, validation, and Elasticsearch semantic search |
| AI Assistant (`semantic.assistant`) | [assistant.md](assistant.md) | Dual-mode Experience Chat & Platform Assistant, Provider → Multi-Model catalog, and governed write proposals |
| MCP Services (`mcp`) | [mcp-service-management.md](mcp-service-management.md) | MCP service lifecycle, data scoping, built-in/parameterized tools, immutable snapshot publishing, JSON-RPC endpoint, usage stats & invocation logging |
| Template Engine (`common.template`) | [template-engine.md](template-engine.md) | Zero-dependency template engine with TEXT and parameterized SQL rendering modes |
| Editor (`frontend`) | [editor.md](editor.md) | CodeMirror 6 template & SQL editor architecture and design decisions |

## Key Conventions

- Exceptions follow `DatiException` + `ErrorCode` enum (prefixes: `CM` Common, `DS` DataSource, `SM` Semantic, `MS` MCP, `AUTH` Auth, `PM` Permission). Messages are resolved from the request `Accept-Language` with English fallback.
- JSON naming strategy (dev profile): `SNAKE_CASE`, adapted via frontend API layer.
- MCP Endpoint: `POST /{code}/mcp` (Streamable HTTP JSON-RPC, 2025-11-25 spec), authenticated only by the service's own access key (`Authorization: Bearer mcp_...`); user JWTs and user API keys are rejected there. See section 2.2 of [mcp-service-management.md](mcp-service-management.md) for details.
- Published Snapshot Governance: both Experience Chat (`/chat`) and external MCP clients execute against published immutable snapshots rather than draft definitions or uncontrolled raw SQL.

## Local Development

For environment setup, startup commands, quality checks, and database reset, see the [Local Development Guide](../development.md).
