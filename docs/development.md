# Local Development Guide

[English](development.md) | [简体中文](development_zh.md)

This guide walks you through setting up and running XIAOAI locally for development and debugging.

---

## Prerequisites & Dependencies

### Base Environment
- **Java 21**
- **Maven 3.9+**
- **Node.js 24+** & **pnpm 12+**

### Semantic Search Engine
- **Embedded (default)**: `xiaoai.search.engine=embedded` uses a process-local index rebuilt from the metadata database on startup. Start the app or run tests without an Elasticsearch server.
- **Elasticsearch (optional)**: Set `XIAOAI_SEARCH_ENGINE=elasticsearch` (or `xiaoai.search.engine=elasticsearch`) before starting the app. This mode uses Elasticsearch 9.5.5 with the Elasticsearch 9.x Java client. The bundled Compose stack selects this mode explicitly.
- **Analyzers (configurable, IK optional)**: The semantic index analyzers are configured via `XIAOAI_ELASTICSEARCH_INDEX_ANALYZER` / `XIAOAI_ELASTICSEARCH_SEARCH_ANALYZER`, defaulting to `standard` (built into Elasticsearch, works on any instance). For Chinese word-level segmentation use `ik_max_word` / `ik_smart` (requires the IK plugin).
  - Analyzers only apply when the `semantic_search` index is **first created**. To change the analyzer configuration on an existing index, schedule a rebuild. Before deleting the index, prepare a data recovery plan because deletion removes the current semantic data, and the next sync is not guaranteed to restore all of it.
- **Quick Local Setup**:
  - Default (no Chinese segmentation needed, vanilla image):
    ```bash
    docker run -d --name dati-es-dev -p 9200:9200 \
      -e "discovery.type=single-node" \
      -e "xpack.security.enabled=false" \
      -e "ES_JAVA_OPTS=-Xms512m -Xmx512m" \
      elasticsearch:9.5.5
    ```
  - Chinese word-level segmentation: use the pre-bundled image with the IK plugin (matches the `docker-compose.yml` default) and inject the analyzer configuration when starting the backend:
    ```bash
    docker run -d --name dati-es-dev -p 9200:9200 \
      -e "discovery.type=single-node" \
      -e "xpack.security.enabled=false" \
      -e "ES_JAVA_OPTS=-Xms512m -Xmx512m" \
      davyinsa/elasticsearch-ik:9.5.5
    
    XIAOAI_SEARCH_ENGINE=elasticsearch XIAOAI_ELASTICSEARCH_INDEX_ANALYZER=ik_max_word \
      XIAOAI_ELASTICSEARCH_SEARCH_ANALYZER=ik_smart \
      mvn -pl app spring-boot:run
    ```

---

## Backend Startup & Configuration

### Out-of-the-Box Dev Profile Defaults
The development environment activates `spring.profiles.active=dev` by default:
- **PostgreSQL metadata database**: Defaults to `jdbc:postgresql://127.0.0.1:5432/dati`, username `dati`, and the local-only password in `.env.example`. Flyway migrates the schema at startup; Hibernate validates it. Automated tests use in-memory H2.
- **API Documentation (Swagger)**: Available at `http://localhost:8085/swagger-ui.html`.
- **Security & Admin**: `application-dev.yaml` ships a local-only `JWT_SECRET` default (so dev tokens survive restarts; unset `JWT_SECRET` in any other profile makes startup fail). Default admin identifier is `admin` (`ADMIN_USERS=admin`).
- **MCP Endpoint**: `dati.mcp.endpoint-base-url` automatically resolves to `http://localhost:8085`.

### Key Configurations to Review (`application-dev.yaml`)
Before starting the backend, verify `backend/app/src/main/resources/application-dev.yaml`:

1. **Elasticsearch Connection & Credentials (only in Elasticsearch mode)**
   ```yaml
   spring:
     elasticsearch:
       uris: ${SPRING_ELASTICSEARCH_URIS:http://localhost:9200}
       username: ${SPRING_ELASTICSEARCH_USERNAME:elastic}
       password: ${SPRING_ELASTICSEARCH_PASSWORD:}
   ```
   - **Default Behavior**: Password is empty by default, pairing with the no-auth Docker command above. **No configuration changes needed to start.**

2. **Overriding the Metadata Connection (Optional)**
   - If you change the PostgreSQL port, database, or credentials in `.env`, export the matching `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` before starting Maven or the IDE. Maven does not read the Compose `.env` file.

3. **Elasticsearch Wire Logging (Optional)**
   - To inspect raw Elasticsearch DSL queries and HTTP wire traffic, uncomment:
     ```yaml
     logging:
       level:
         org.apache.http.wire: DEBUG
     ```

### Starting the Backend
From the repository root, prepare `.env` as shown in the README. For local development, keep the template's PostgreSQL settings, then run `docker compose up -d --wait postgres`. Set `ADMIN_PASSWORD` in the backend process environment if you need to bootstrap an administrator for API or UI access.

- **Via IDE (Recommended)**: Run the `com.dati.DatIApplication` main class.
- **Via CLI**:
  ```bash
  mvn -DskipTests install
  cd backend
  mvn -pl app spring-boot:run
  ```
Check `http://localhost:8085/actuator/health`. Elasticsearch health is included only in Elasticsearch mode.

---

## Frontend & Help Center Startup

The frontend is built with Vue 3 + TypeScript + Vite and embeds a VitePress-powered user help center:

```bash
cd frontend
pnpm install

# Start the management console (port 5173)
pnpm dev

# (Optional) Start the Help Center documentation server (port 5174)
pnpm docs:dev
```

- Management console runs at `http://localhost:5173`.
- **API Proxy**: Automatically forwards `/v1` and `/api` requests to the local backend at `http://localhost:8085`.
- **Help Center Integration**: The "Help Docs" link in the top navigation points to `/docs` (reverse-proxied to port `5174`). Keep `pnpm docs:dev` running in the background to edit or preview documentation with hot reloading.
- **Production Build**: Use `pnpm build:all` (compiles VitePress docs into `public/docs` first, then builds the frontend SPA).

---

## Quality Checks & Contract Sync

Before opening a PR, run the standard backend and frontend verification gates:

```bash
# Backend unit & slice tests (new backend features follow TDD)
cd backend
mvn test

# Frontend type check, lint, format check, unit tests, and production build
cd frontend
pnpm typecheck && pnpm lint && pnpm format:check && pnpm test && pnpm build

# Regenerate docs/api/openapi.json after API changes (requires backend on port 8085)
./scripts/fetch-openapi.sh
```

---

## Key Development Notes

1. **Initial Administrator Setup**
   - In Docker Compose / production (`prod` profile), set `ADMIN_PASSWORD` in `.env` so the first startup bootstraps the `admin` account automatically.
   - In local `dev` profile without `ADMIN_PASSWORD`, register with username `admin` (matching `ADMIN_USERS=admin`) on first visit to receive super administrator privileges.
2. **JSON Naming Convention**
   - The dev environment uses `SNAKE_CASE` JSON naming globally. Write `camelCase` in Java code and DTO fields; serialization automatically converts them to `snake_case`.
