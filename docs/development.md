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
    docker run -d --name dati-es-dev -p 127.0.0.1:9200:9200 \
      -e "discovery.type=single-node" \
      -e "xpack.security.enabled=false" \
      -e "ES_JAVA_OPTS=-Xms512m -Xmx512m" \
      elasticsearch:9.5.5
    ```
  - Chinese word-level segmentation: use the pre-bundled image with the IK plugin (matches the `docker-compose.yml` default) and inject the analyzer configuration when starting the backend:
    ```bash
    docker run -d --name dati-es-dev -p 127.0.0.1:9200:9200 \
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

### Development Profile Defaults
The packaged default profile is `prod`. `backend/app/pom.xml` sets `spring-boot.run.profiles=dev` for `mvn -pl app spring-boot:run`, so the CLI command below starts in the `dev` profile without extra arguments. Running `com.dati.DatIApplication` from an IDE requires `SPRING_PROFILES_ACTIVE=dev`. To run `spring-boot:run` in another profile, pass `-Dspring-boot.run.profiles=prod`; this Maven property overrides `SPRING_PROFILES_ACTIVE` for the plugin.

The `dev` profile provides:
- **PostgreSQL metadata database**: Defaults to `jdbc:postgresql://127.0.0.1:5432/dati` and username `dati`; there is no default password. Flyway migrates the schema at startup; Hibernate validates it. Automated tests use in-memory H2.
- **API Documentation (Swagger)**: Available at `http://localhost:8085/swagger-ui.html`.
- **Security & Admin**: `application-dev.yaml` generates a random `JWT_SECRET` per process when the variable is unset, so dev login tokens do not survive restarts; set `JWT_SECRET` to keep them across restarts. Other profiles such as `prod` require `JWT_SECRET` at startup. Every profile rejects the example secrets that were previously published in this repository. `ADMIN_USERS` (default `admin`) names the first administrator to create on an empty database, or the existing accounts to promote once when accounts exist without an administrator; once an administrator exists, the role stored in the database is authoritative.
- **Credential encryption key**: Stored data source passwords and MCP service keys are encrypted with a key derived from `DATI_ENCRYPTION_KEY`, or from the file named by `DATI_ENCRYPTION_KEY_FILE` when that variable is unset (the file is created on first use). `mvn -pl app spring-boot:run` sets `DATI_ENCRYPTION_KEY_FILE` to `${project.basedir}/db/.encryption-key`, that is `backend/app/db/.encryption-key`. IDE runs must set one of the two variables, in addition to `SPRING_PROFILES_ACTIVE=dev`. Before Flyway runs, the application decrypts existing encrypted credentials and refuses to start when the key does not match.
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
   - If you change the PostgreSQL port, database, or username, also set the matching `SPRING_DATASOURCE_URL` and `SPRING_DATASOURCE_USERNAME` in the backend process environment.

3. **Elasticsearch Wire Logging (Optional)**
   - To inspect raw Elasticsearch DSL queries and HTTP wire traffic, uncomment:
     ```yaml
     logging:
       level:
         org.apache.http.wire: DEBUG
     ```

### Starting the Backend
From the repository root, set `POSTGRES_PASSWORD` in `.env` and run `docker compose up -d --wait postgres`. Compose validates every required variable in `.env` even when only starting `postgres`, so fill in `JWT_SECRET`, `DATI_ENCRYPTION_KEY`, `ADMIN_PASSWORD`, and `SPRING_ELASTICSEARCH_PASSWORD` first, or follow the README step for preparing `.env`. Set the same password as `SPRING_DATASOURCE_PASSWORD` in the Maven or IDE process environment; Maven does not read the Compose `.env` file. Set `ADMIN_PASSWORD` in the backend process environment if you need to bootstrap an administrator for API or UI access.

- **Via IDE (Recommended)**: Run the `com.dati.DatIApplication` main class with `SPRING_PROFILES_ACTIVE=dev` and `DATI_ENCRYPTION_KEY_FILE` pointing at `backend/app/db/.encryption-key`, or set `DATI_ENCRYPTION_KEY` instead.
- **Via CLI**:
  ```bash
  mvn -DskipTests install
  cd backend
  mvn -pl app spring-boot:run
  ```
Check `http://localhost:8085/actuator/health`. Elasticsearch health is included only in Elasticsearch mode.

#### Upgrading an Existing Local Development Database
The encryption key no longer falls back to `JWT_SECRET` or to an implicit relative path:
- If you previously started the backend with `mvn -pl app spring-boot:run` without `JWT_SECRET`, the generated key file is at `backend/app/backend/app/db/.encryption-key` (relative to the `backend/app` working directory used by the plugin). Copy it to `backend/app/db/.encryption-key` before starting the upgraded backend.
- If you previously exported `JWT_SECRET` (for example by sourcing `.env`), set `DATI_ENCRYPTION_KEY` to that same value so existing encrypted credentials stay readable. `JWT_SECRET` can be changed afterwards.
- An exported empty `JWT_SECRET` still counts as a value; unset it to use the dev profile's random default. The e2e helper script unsets an empty value loaded from `.env`.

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

Run from the repository root with Java 21, Maven, Python 3, Node.js 24 and the pinned pnpm version. Layout tests also need the matching Playwright Chromium build. See [browser checks](architecture/frontend-layout-rollout.md#自动检查).

```bash
python3 scripts/set-version.py --check
mvn -B package
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend api:types --check
pnpm --dir frontend lint
pnpm --dir frontend format:check
pnpm --dir frontend test
pnpm --dir frontend build
pnpm --dir frontend test:layout
```

MySQL integration tests use a disposable database. CI and release builds run `bash scripts/prepare-test-mysql.sh` once per fresh MySQL service. The test user creates the sample tables and the container provisions a separate read-only account for in-app SQL. For manual verification use the service and environment from `.github/workflows/ci.yml`, point `GITHUB_ENV` to a private temporary file and pass the resulting JDBC URL and reader password to Maven as environment variables. Discard the container after testing. Use only isolated test data.

Run the focused test below after modifying an endpoint. It enables SpringDoc for an isolated H2 application with MockMvc, exports the live schema and checks the documented JSON and the byte-identical skill snapshot. Review the changes before running the sync command.

```bash
mvn -B -pl backend/app -am -Dtest=OpenApiContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```

After review, refresh the reference, dati-ops and frontend types from the same export. Repeat the contract test and frontend checks.

```bash
bash scripts/fetch-openapi.sh backend/app/target/openapi.json
git diff -- docs/api/openapi.json skills/dati-ops/openapi.json frontend/src/api/openapi.types.ts
```

Without a file, the script reads the development service at `/v3/api-docs` on port 8085 or uses `XIAOAI_API_DOCS_URL`. Keep API docs disabled in production. Review handwritten types and request adapters in `frontend/src/api` separately.

---

## Key Development Notes

1. **Initial Administrator Setup**
   - In Docker Compose / production (`prod` profile), set `ADMIN_PASSWORD` in `.env` so the first startup bootstraps the `admin` account automatically.
   - In local `dev` profile, set `ADMIN_PASSWORD` (and optionally `ADMIN_USERS`) to bootstrap the first administrator on an empty database. Accounts cannot be created from the sign-in page; an administrator creates them in the console or imports them from Excel.
2. **JSON Naming Convention**
   - The dev environment uses `SNAKE_CASE` JSON naming globally. Write `camelCase` in Java code and DTO fields; serialization automatically converts them to `snake_case`.
