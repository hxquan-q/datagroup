# XIAOAI — Enterprise Data Q&A & MCP Semantic Governance Platform

[English](README.md) | [简体中文](README_zh.md)

**XIAOAI** is an enterprise intelligent data Q&A and [Model Context Protocol (MCP)](https://modelcontextprotocol.io/) semantic governance platform. It turns business databases into governed, semantically enriched, permission-isolated MCP services backed by immutable published snapshots—so both internal AI chat and external MCP hosts (Claude, Cursor, etc.) query and analyze data safely instead of issuing uncontrolled raw SQL.

This repository is an independent downstream derivative of the open-source [DatI](https://github.com/yimindev/dati) project. Upstream copyright and license attribution are documented in [NOTICE](NOTICE) and [LICENSE](LICENSE).

---

## Core Capabilities

- **Governed Semantic Layer**: Organize tables by business subject, manage business terms, field aliases, column value extraction, table join relations, structured metric definitions, dbt semantic model imports, and publish-time validation assertions.
- **Immutable Snapshot MCP Publishing**: Expose standardized MCP Streamable HTTP (`POST /{code}/mcp`) endpoints backed by versioned published snapshots, with built-in semantic tools, parameterized custom tools, prompts, and 15-day invocation analytics.
- **Dual AI Architecture (Shared Models, Isolated Behavior)**:
  - **Experience Chat (`/chat`)**: Streaming Q&A workbench for governed MCP metric queries, trend charts, formula/Mermaid rendering, and session history.
  - **Floating Platform Assistant**: Draggable floating assistant for platform configuration—inspecting data sources, table schemas, foreign keys, and relations, importing data dictionaries, and drafting governed CRUD proposals for subjects, terms, relations, columns, and model providers/models (every write requires explicit UI confirmation).
  - **Provider → Multi-Model Management**: Unified OpenAI-compatible provider catalog with connection testing, model discovery, default model selection, reasoning effort levels, and separate behavior settings for Experience Chat vs. Platform Assistant.
- **Multi-Database Connectivity**: Connects to PostgreSQL, MySQL, MariaDB, ClickHouse, Doris, and H2 with centralized encrypted credential storage and SQL AST safety checks (JSqlParser).
- **Enterprise Access Control**: Pluggable JWT and API Key authentication, role-based access (administrator and regular user), subject-level askable grants for users, user groups and all users, silent list filtering, data scope isolation, and network access self-check settings.

---

## Architecture & Tech Stack

XIAOAI uses a **separated SPA frontend** + **modular-monolith DDD backend** (`domain` / `repository` / `server`):

| Layer | Technology & Version | Role |
|---|---|---|
| **Backend Core** | Java 21, Spring Boot 4.2.0, Spring Data JPA / JDBC | Modular monolith (`dati-core`, `dati-app`, `ext/auth-local`, `ext/auth-apikey`) |
| **MCP & Security** | MCP Java SDK 2.2.0, JSqlParser 5.1, JJWT 0.12.6, Caffeine 3.1.8 | Streamable HTTP MCP server, SQL AST guard, JWT auth, caching |
| **Search & Storage** | Elasticsearch 9.5.5, PostgreSQL 17 (default metadata DB), H2 (optional lightweight metadata DB) | Semantic search indexing and platform metadata |
| **API & Import** | SpringDoc OpenAPI 3.1.1, Apache POI, Victools JSON Schema 4.38 | OpenAPI contract generation, Excel/dictionary import, tool schema generation |
| **Frontend Core** | Vue 3.5, TypeScript 5.9, Vite 8.4, pnpm 12 (Node >= 24) | Responsive admin console & chat workbench |
| **UI & State** | Element Plus 2.14, Tailwind CSS 4.3, Reka UI 2.12, Lucide Vue, Pinia 4.1, TanStack Vue Query 5 | Design system, state management, cached API layer, Vue Router 5.5, Vue I18n 11 |
| **AI & Visualization** | Vercel AI SDK 7, `vue-stream-markdown` (Shiki / KaTeX / Mermaid), ECharts 6, Vue Flow + ELKjs, CodeMirror 6 | Streaming Markdown/charts, ER relation graphs, SQL/template editor |

---

## Repository Structure

```text
datagroup/
├── backend/
│   ├── core/               # Domain models, services, JPA/ES repositories, REST & MCP controllers
│   ├── app/                # Spring Boot executable application (default port 8085)
│   └── ext/
│       ├── auth-local/     # Local account + JWT authentication extension
│       └── auth-apikey/    # API key authentication extension
├── frontend/               # Vue 3 + Vite + TypeScript console (dev port 5173)
├── docs/
│   ├── architecture/       # Module & AI subsystem architecture docs
│   ├── user-guide/         # Bilingual VitePress user documentation
│   └── api/openapi.json    # Generated OpenAPI specification
├── e2e-tests/              # HTTP integration & API behavior test cases
├── examples/               # Sample end-to-end scenarios (AdventureWorks DW, Family Finance)
├── skills/                 # Agent skill definitions (dati-ops)
├── scripts/                # OpenAPI fetch & version bump scripts
├── docker-compose.yml      # Single-node stack (XIAOAI + PostgreSQL + Elasticsearch)
└── AGENTS.md               # Engineering, TDD, and design-system guidelines
```

---

## Quick Start (Docker Compose)

```bash
git clone https://github.com/hxquan-q/datagroup.git
cd datagroup
cp .env.example .env
# Set POSTGRES_PASSWORD, JWT_SECRET, DATI_ENCRYPTION_KEY, ADMIN_PASSWORD, and SPRING_ELASTICSEARCH_PASSWORD in .env
docker compose up -d --build
```

Open `http://localhost:8085` and sign in with `admin` and the `ADMIN_PASSWORD` configured in `.env` (on a fresh database, bootstrap creates this administrator account automatically). For production tuning, external databases, and TLS/network setup, see the [Deployment Guide](docs/deployment.md).

---

## Local Development & Quality Checks

Prerequisites: **Java 21**, **Maven 3.9+**, **Node.js 24+**, and **pnpm 12+**. Semantic search defaults to `embedded` and needs no Elasticsearch server. Set `XIAOAI_SEARCH_ENGINE=elasticsearch` to use Elasticsearch 9.5.5. See the [Local Development Guide](docs/development.md).

```bash
# Backend: prepare .env as above and keep the default PostgreSQL host port, DB, and user
docker compose up -d --wait postgres
mvn -DskipTests install                   # From repo root, before the first app run
mvn -f backend/pom.xml test
# At the prompt, enter the same password you set as POSTGRES_PASSWORD in .env
read -rsp 'PostgreSQL password: ' SPRING_DATASOURCE_PASSWORD; echo
export SPRING_DATASOURCE_PASSWORD
mvn -f backend/pom.xml -pl app spring-boot:run
```

Start the frontend from the repository root in a second terminal. See the [development guide](docs/development.md#quality-checks--contract-sync) for verification and contract updates, and the [architecture overview](docs/architecture/overview.md) for module responsibilities.

```bash
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend dev
```

---

## Documentation

| Document | Description |
|---|---|
| [Local Development Guide](docs/development.md) | Environment setup, dev profile defaults, startup commands, and quality checks |
| [Server Deployment Guide](docs/deployment.md) | Production architecture, Docker Compose configuration, and operations |
| [Windows Server One-Click Package](deploy/windows/README.md) | Visual deployment package build and guide with bundled Java 21 and PostgreSQL 17 |
| [Architecture Overview](docs/architecture/overview.md) | System layers, module index, and backend/frontend conventions |
| [AI Assistant Architecture](docs/architecture/assistant.md) | Dual-mode AI design, Provider → Multi-Model catalog, and governed proposals |
| [User Guide](docs/user-guide/en/index.md) | Bilingual VitePress documentation (quickstart, assistant, templates, FAQ) |
| [API Specification](docs/api/openapi.json) | OpenAPI 3 contract consumed by frontend typegen and E2E test suites |
| [Extension Guide](docs/extension-guide.md) | Building custom authentication and platform extensions |
| [Engineering Guidelines](AGENTS.md) | TDD workflow, DDD package structure, i18n, and design-system rules |

### Examples & Agent Skills

- [Enterprise BI & Retail Analytics (AdventureWorks DW)](examples/adventureworks-dw/README.md)
- [Family Finance Assistant](examples/family-finance/README.md)
- [dati-ops](skills/dati-ops/SKILL.md): Operate XIAOAI via HTTP APIs
- [e2e-tester](.agents/skills/e2e-tester/SKILL.md): E2E HTTP integration tests and API validation

---

## Copyright & License

XIAOAI is an independent downstream derivative of DatI.

- Upstream project: [yimindev/dati](https://github.com/yimindev/dati)
- Upstream copyright: `Copyright 2026 DatI Contributors`
- Downstream modifications: `Copyright 2026 XIAOAI Contributors`
- License: [Apache License 2.0](LICENSE)

See [NOTICE](NOTICE) for full attribution details. Use of the XIAOAI name or logo does not imply endorsement by or affiliation with the upstream DatI project or its contributors.
