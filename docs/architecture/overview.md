# Architecture Overview

[English](overview.md) | [简体中文](overview_zh.md)

This directory contains architecture documentation for XIAOAI modules, maintained continuously alongside the codebase. We recommend reading in the order listed below.

## High-Level Architecture

![XIAOAI Architecture Diagram](../images/xiaoai-visual-positioning.svg)

- **Frontend** (`frontend/`): Vue 3 + Vite + TypeScript, Element Plus component library, TailwindCSS 4 styling, Vitest for unit testing.
- **Backend** (`backend/`): Spring Boot 4.2.0 (Java 21), organized by DDD layers (`domain` / `repository` / `server`), exposing REST APIs, with JPA for metadata database access.
- **Database**: H2 file database for platform metadata by default, persisted by the Compose volume. External MySQL/PostgreSQL can be configured via `SPRING_DATASOURCE_*`.
- **Search Engine**: Elasticsearch 9.5.5 powers the semantic index (`SemanticSearchDocument`) in the bundled single-node Compose setup and is separate from business source databases.

## Module & Document Index

| Module | Document | Responsibilities |
|---|---|---|
| Authentication (auth) | [authentication.md](authentication.md) | Pluggable authentication (JWT / API Key), login, and request interception |
| Authorization (permission) | [permission.md](permission.md) | 3-tier permission evaluation (Admin → Owner → ACL), silent list filtering |
| Data Source (datasource) | [datasource.md](datasource.md) | Database connectivity, metadata probing, table/column management, column sample extraction & search |
| Semantic Management (semantic) | [semantic.md](semantic.md) | Business subjects, terms & relationships, Elasticsearch semantic search |
| MCP Services (mcp) | [mcp-service-management.md](mcp-service-management.md) | MCP service lifecycle, data scoping, built-in/parameterized tools, publishing & versioning, JSON-RPC endpoint, usage stats & invocation logging |
| Template Engine (common.template) | [template-engine.md](template-engine.md) | Zero-dependency template engine with TEXT and parameterized SQL rendering modes |
| Editor (frontend) | [editor.md](editor.md) | CodeMirror 6 template & SQL editor architecture and design decisions |

## Key Conventions

- Exceptions follow `DatiException` + `ErrorCode` enum (prefixes: `CM` Common, `DS` DataSource, `SM` Semantic, `MS` MCP, `AUTH` Auth, `PM` Permission). Messages are resolved from the request `Accept-Language` with English fallback.
- JSON naming strategy (dev profile): `SNAKE_CASE`, adapted via frontend API layer.
- MCP Endpoint: `POST /{code}/mcp` (Streamable HTTP JSON-RPC, 2025-11-25 spec). See section 2.2 of [mcp-service-management.md](mcp-service-management.md) for details.

## Local Development

For environment setup, startup commands, and database reset, see the [Local Development Guide](../development.md).
