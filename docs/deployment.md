# Server Deployment Guide (Docker Compose)

[English](deployment.md) | [简体中文](deployment_zh.md)

This document describes the single-node containerized deployment and operational maintenance of XIAOAI.

---

## Architecture Overview

XIAOAI runs as three container services via Docker Compose, configured by default for a 2-core 4GB RAM host (combined memory limits ~3GB):

1. **`dati-app` (Application Container)**
   - **All-in-One Image**: Prebuilt lightweight image published to GHCR (`ghcr.io/hxquan-q/datagroup`), built from the official multi-stage `Dockerfile`. Packages the frontend (Vue 3 console) and Help Center (VitePress) static assets directly into the backend Spring Boot Fat JAR. Runs as a single container listening on port `8085`.
   - **Data Persistence**: Uses the PostgreSQL service by default.
   - **Resource Budget**: Memory limit capped at 1.5GB (JVM heap auto-allocates ~75%).

2. **`elasticsearch` (Semantic Search Container)**
   - **Image & Plugin**: Uses `davyinsa/elasticsearch-ik:9.5.5` (pre-installed IK Chinese analyzer), protocol-aligned with the application's ES 9 Java Client, listening on port `9200`. Its host port is bound to loopback only (`127.0.0.1`). The compose file accordingly injects `XIAOAI_ELASTICSEARCH_INDEX_ANALYZER=ik_max_word` / `XIAOAI_ELASTICSEARCH_SEARCH_ANALYZER=ik_smart`; if you switch to a vanilla Elasticsearch image (no IK plugin), set both to `standard`. Analyzers apply when the index is first created.
   - **Data Persistence**: Semantic search indices persisted in the `es_data9` volume.
   - **Upgrading from the ES 8 image**: Use a fresh ES 9 volume. Follow the recovery instructions below to rebuild subjects, tables, fields, terms, and curated column values and synonyms from the relational database.
   - **Resource Budget**: Memory limit capped at 1GB, JVM heap pinned to `-Xms512m -Xmx512m`.

3. **`postgres` (Metadata Database)**: Uses PostgreSQL 17 and persists data in `postgres_data`. Its host port is bound to loopback for local development. The app waits for PostgreSQL to be healthy before starting.

---

### Search Engine Selection

A standalone app defaults to `xiaoai.search.engine=embedded` (`XIAOAI_SEARCH_ENGINE=embedded`). It needs no Elasticsearch service or credentials, and rebuilds its process-local index from the metadata database on startup. It is intended for single-instance deployments. The bundled Compose stack explicitly opts into `elasticsearch` to retain its persistent search index.

## Windows Server One-Click Package

For a single Windows Server host (2016 / 2019 / 2022 / 2025, 64-bit desktop experience) with a public IP, the deployment package provides a visual one-click installer that bundles Java 21, PostgreSQL 17, NSSM and the standalone application JAR and uses the built-in search engine `embedded`:

1. Extract the package, double-click `deploy.cmd` and allow it to run as administrator.
2. Confirm the public IP / domain and access port (default 80) in the window and click "Deploy". The installer generates a JWT secret and database password, initializes PostgreSQL, registers the Windows services, adds the firewall rule and runs the health check.
3. When finished, the window shows the access URL, administrator account and password. `manage.cmd` in the install directory starts, stops and restarts the services, opens logs and uninstalls; `start.cmd` starts the services silently in the background and writes the result to `logs\start.log`.

Package layout and build instructions are in [deploy/windows/README.md](../deploy/windows/README.md). Running the package again detects the existing deployment and keeps the database and sign-in credentials for version updates or public address/port changes. Before an update it automatically backs up the database and keeps the previous program and the encryption key file.

## Quick Start

Enter the project root directory:
```bash
cd datagroup
```

### 1. Configure Environment Variables
Copy the template file:
```bash
cp .env.example .env
```
Edit `.env` and fill in the required secrets:
- `JWT_SECRET`: Secret key for signing tokens (random string, minimum 32 characters). Example values published in earlier versions are rejected.
- `DATI_ENCRYPTION_KEY`: Root key for encrypting stored data source passwords and MCP service keys (random string). When upgrading a deployment that does not have this variable yet, copy the current `JWT_SECRET` value here so existing credentials remain readable.
- `ADMIN_PASSWORD`: Initial password for the administrator created on an empty database.
- `SPRING_ELASTICSEARCH_PASSWORD`: Password for Elasticsearch authentication.
- `POSTGRES_PASSWORD`: Required for bundled PostgreSQL. The PostgreSQL container refuses to initialize an empty data directory without a password. Leave blank when starting the app without this service.

### 2. Start Services
```bash
docker compose up -d --build
```

### 3. Verification & Initial Setup
- **Health Check**: Visit `http://<host>:8085/actuator/health`. A response of `{"status":"UP"}` indicates both application and search engine are healthy.
- **Admin Sign-in**: Open `http://<host>:8085` in your browser. On a fresh database the bootstrap automatically creates the first administrator: username `admin` (the first entry of `ADMIN_USERS` in `.env`), password from `ADMIN_PASSWORD`. `ADMIN_USERS` also promotes existing accounts once when the database has accounts but no administrator; after an administrator exists, roles are managed under People & Permissions and the setting has no effect. Sign in with those credentials; accounts are created by an administrator or imported from Excel.

---

## Configuration & Caveats

1. **Elasticsearch Password Initialization (Volume Persistence)**
   - The ES password is set only during the initial creation of the `es_data9` volume.
   - If you modify `SPRING_ELASTICSEARCH_PASSWORD` in `.env` later, you must recreate the ES volume:
     ```bash
     docker compose down
     docker volume rm datagroup_es_data9
     docker compose up -d --build
     ```
     Then rebuild the semantic search index as described below.

2. **External Database Configuration**
   - To connect to an external database, set the three `SPRING_DATASOURCE_*` variables in `.env`, for example:
     ```env
     SPRING_DATASOURCE_URL=jdbc:mysql://<host>:3306/xiaoai?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai
     SPRING_DATASOURCE_USERNAME=root
     SPRING_DATASOURCE_PASSWORD=your_password
     ```
     Flyway migrates the metadata schema on startup; Hibernate validates it. When using cloud RDS, whitelist the host outbound IP. To skip the bundled PostgreSQL service, use the startup commands under **Optional embedded H2** below.

3. **Public Access Control**
   - Only sign-in is possible: accounts cannot be created from the sign-in page and anonymous access is not available. Accounts are created by an administrator or imported from Excel. The initial administrator uses `ADMIN_PASSWORD`; change it if the deployment is reachable beyond your trusted network.

4. **Reverse Proxy and MCP Endpoints**
   - The MCP source-address allowlist matches the resolved client address. The application honors `X-Forwarded-For` only when the direct connection peer is listed in `DATI_TRUSTED_PROXIES` (comma-separated IPs or CIDRs, empty by default), then takes the first address from the right that is not a listed proxy; connections from anywhere else use the peer address and ignore forwarded headers.
   - When a reverse proxy forwards to the application, set `DATI_TRUSTED_PROXIES` to the proxy address or CIDR as seen by the application (with Docker host port mapping this is usually the Docker bridge gateway, visible as `peer_ip` in the invocation log), bind the application port to localhost (for example `XIAOAI_PORT=127.0.0.1:8085`), and have the proxy overwrite `X-Forwarded-For` with `$remote_addr`. Do not set `SERVER_FORWARD_HEADERS_STRATEGY`: the application refuses to start with any value other than `none`.

5. **Data Source Connection Parameters**
   - Testing, creating and editing a data source requires a global administrator. The JDBC URL must use a supported database prefix and only the parameters on the allow list for that type. Parameter names are matched case-insensitively without URL decoding; attributes written in the host section (`(host=...)`, `address=(...)`), multiple hosts and semicolon options are rejected with `400 DS024` ("The JDBC URL contains a disallowed connection parameter: <name>"), and the message never echoes a parameter value.
   - MySQL / Doris: `useSSL`, `requireSSL`, `verifyServerCertificate`, `sslMode`, `tlsVersions`, `allowPublicKeyRetrieval`, `serverTimezone`, `connectionTimeZone`, `forceConnectionTimeZoneToSession`, `preserveInstants`, `useUnicode`, `characterEncoding`, `connectionCollation`, `zeroDateTimeBehavior`, `tinyInt1isBit`, `yearIsDateType`, `connectTimeout`, `socketTimeout`, `tcpKeepAlive`, `useCompression`, `useInformationSchema`, `nullCatalogMeansCurrent`, `cachePrepStmts`, `prepStmtCacheSize`, `prepStmtCacheSqlLimit`, `useServerPrepStmts`, `rewriteBatchedStatements`, `openTelemetry`; `socketFactory` is accepted only with the value `com.dati.db.MySqlLoginSocketFactory`.
   - MariaDB: `sslMode`, `useSsl`, `connectTimeout`, `socketTimeout`, `tcpKeepAlive`, `timezone`, `connectionTimeZone`, `forceConnectionTimeZoneToSession`, `preserveInstants`, `useCompression`, `tinyInt1isBit`, `yearIsDateType`, `cachePrepStmts`, `prepStmtCacheSize`, `useServerPrepStmts`, `connectionCollation`, `allowPublicKeyRetrieval`. LOCAL INFILE is always disabled on MariaDB connections.
   - PostgreSQL: `ssl`, `sslmode`, `currentSchema`, `connectTimeout`, `socketTimeout`, `loginTimeout`, `tcpKeepAlive`, `ApplicationName`, `stringtype`, `prepareThreshold`, `preparedStatementCacheQueries`, `binaryTransfer`, `reWriteBatchedInserts`.
   - ClickHouse: `ssl`, `ssl_mode`, `compress`, `connection_timeout`, `socket_timeout`, `max_execution_time`, `use_server_time_zone`, `use_time_zone`.

---

## Optional Embedded H2

For a lightweight single-instance deployment, add these overrides to the configured `.env`:

```dotenv
SPRING_DATASOURCE_URL=jdbc:h2:file:/app/db/dati;QUERY_TIMEOUT=30;MODE=MySQL
SPRING_DATASOURCE_USERNAME=sa
SPRING_DATASOURCE_PASSWORD=
```

Start Elasticsearch explicitly, then start the app without its Compose dependencies:

```bash
docker compose up -d --wait elasticsearch
docker compose up -d --no-deps --build dati-app
```

H2 data is persisted in the `dati_data` volume. Changing the connection does not copy metadata between databases.

## Metadata Database Backup and Upgrade

1. Record the current application image version. Stop `dati-app` and pause any other writers during a maintenance window. For PostgreSQL or MySQL, take a database snapshot or use the engine's native backup tool. For optional H2, back up all of `/app/db` from the `dati_data` volume, including `dati.mv.db`.
2. Preserve `DATI_ENCRYPTION_KEY` (for releases before it existed, that is the `JWT_SECRET` value they used) using your existing secret backup process. Back up the file named by `DATI_ENCRYPTION_KEY_FILE` if your deployment uses one. The restored instance needs the same key to read stored data source credentials; `JWT_SECRET` only signs login tokens and can be rotated once `DATI_ENCRYPTION_KEY` is set.
3. Restore into an isolated volume or database. Start the target image and check application health, admin login, a saved data source, and a published service. For new installations, start with an empty metadata database; Flyway applies migrations starting at V1. Keep a verified backup before updating the live database and use it with the original image to roll back.

MCP audit entries expire after 30 days by default. Set `MCP_AUDIT_RETENTION_DAYS` to a positive number to change retention. Only administrators and service owners may read a service's audit entries, which can contain SQL text.

On pull requests, CI starts the application against an empty PostgreSQL database and checks Flyway and the API. It also creates and restores an H2 backup using the same application build. Rehearse separately with the database engine and backup method used by your deployment.

## Semantic Search Recovery

After the application, metadata database, and Elasticsearch are ready, pause semantic metadata edits and synchronization during a maintenance window. Call `POST /v1/semantic-index/rebuild` with an administrator Bearer token. The application replaces the index using the current analyzers and mapping, then writes documents with their original IDs. Search results may be incomplete during the rebuild. If it fails, the operation can be retried.

Check the five document counts in the response and confirm that semantic search finds a curated column value and synonym. If the request fails, check the application log for `Semantic index rebuild failed` and the Elasticsearch error, then retry after resolving it. The application logs `Scheduled metadata sync started`, `Scheduled metadata sync finished`, and `Metadata sync incomplete`. The completion log reports the number of attempted and incomplete data sources and the run duration.

## Common Operations

| Operation | Command | Description |
|-----------|---------|-------------|
| Upgrade | `git pull && docker compose up -d --build` | Back up and rehearse the upgrade before updating and restarting |
| View App Logs | `docker compose logs -f dati-app` | Tail application and API access logs |
| View ES Logs | `docker compose logs -f elasticsearch` | Tail Elasticsearch runtime and indexing logs |
| Restart Services | `docker compose restart` | Restart containers without modifying data |
| Complete Reset | `docker compose down -v` | Destroy all containers and volumes (purges all data, use with caution) |

---

## Troubleshooting

| Symptom | Resolution |
|---------|------------|
| `must be set in .env` error on startup | Ensure `.env` exists and that required variables (`JWT_SECRET`, `DATI_ENCRYPTION_KEY`, `SPRING_ELASTICSEARCH_PASSWORD`) are populated. |
| Startup reports `Cannot decrypt ...` or `the configured encryption key (DATI_ENCRYPTION_KEY or the value in DATI_ENCRYPTION_KEY_FILE) does not match the stored credentials` | Set `DATI_ENCRYPTION_KEY` to the key that encrypted the existing data; for an upgrade from a release without the variable, that is the previous `JWT_SECRET` value. |
| App log reports `ES 401 Unauthorized` | Check if ES password was modified after volume creation. Recreate `datagroup_es_data9` volume as described above. |
| `/actuator/health` reports `DOWN` | Run `docker compose logs dati-app` to check whether the `db` or `elasticsearch` component failed. |
| Container exits due to OOM | The default stack has about 3GB in combined memory limits; leave headroom for the host. |
