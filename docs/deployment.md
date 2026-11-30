# Server Deployment Guide (Docker Compose)

[English](deployment.md) | [简体中文](deployment_zh.md)

This document describes the single-node containerized deployment and operational maintenance of XIAOAI.

---

## Architecture Overview

XIAOAI runs as two container services via Docker Compose, configured by default for a 2-core 4GB RAM host (peak usage ~2.5GB):

1. **`dati-app` (Application Container)**
   - **All-in-One Image**: Prebuilt lightweight image published to GHCR (`ghcr.io/hxquan-q/datagroup`), built from the official multi-stage `Dockerfile`. Packages the frontend (Vue 3 console) and Help Center (VitePress) static assets directly into the backend Spring Boot Fat JAR. Runs as a single container listening on port `8085`.
   - **Data Persistence**: Uses an embedded H2 database by default, persisted in the `dati_data` volume (can be pointed to external MySQL / PostgreSQL in `.env`).
   - **Resource Budget**: Memory limit capped at 1.5GB (JVM heap auto-allocates ~75%).

2. **`elasticsearch` (Semantic Search Container)**
   - **Image & Plugin**: Uses `davyinsa/elasticsearch-ik:9.5.5` (pre-installed IK Chinese analyzer), protocol-aligned with the application's ES 9 Java Client, listening on port `9200`. The compose file accordingly injects `XIAOAI_ELASTICSEARCH_INDEX_ANALYZER=ik_max_word` / `XIAOAI_ELASTICSEARCH_SEARCH_ANALYZER=ik_smart`; if you switch to a vanilla Elasticsearch image (no IK plugin), set both to `standard`. Analyzers apply when the index is first created.
   - **Data Persistence**: Semantic search indices persisted in the `es_data9` volume.
   - **Upgrading from the ES 8 image**: Use a fresh ES 9 volume. Follow the recovery instructions below to rebuild subjects, tables, fields, terms, and curated column values and synonyms from the relational database.
   - **Resource Budget**: Memory limit capped at 1GB, JVM heap pinned to `-Xms512m -Xmx512m`.

---

### Search Engine Selection

A standalone app defaults to `xiaoai.search.engine=embedded` (`XIAOAI_SEARCH_ENGINE=embedded`). It needs no Elasticsearch service or credentials, and rebuilds its process-local index from the metadata database on startup. It is intended for single-instance deployments. The bundled two-service Compose stack explicitly opts into `elasticsearch` to retain its persistent search index.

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
- `JWT_SECRET`: Secret key for signing tokens (random string, minimum 32 characters).
- `ADMIN_PASSWORD`: Initial password for the administrator created on an empty database.
- `SPRING_ELASTICSEARCH_PASSWORD`: Password for Elasticsearch authentication.

### 2. Start Services
```bash
docker compose up -d --build
```

### 3. Verification & Initial Setup
- **Health Check**: Visit `http://<host>:8085/actuator/health`. A response of `{"status":"UP"}` indicates both application and search engine are healthy.
- **Admin Sign-in**: Open `http://<host>:8085` in your browser. On a fresh database the bootstrap automatically creates the first administrator: username `admin` (the first entry of `ADMIN_USERS` in `.env`), password from `ADMIN_PASSWORD`. Sign in with those credentials; no self-registration exists.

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
   - Uses embedded H2 by default (persisted in `dati_data` volume).
   - To connect external MySQL / RDS, configure `.env`:
     ```env
     SPRING_DATASOURCE_URL=jdbc:mysql://<host>:3306/xiaoai?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai
     SPRING_DATASOURCE_USERNAME=root
     SPRING_DATASOURCE_PASSWORD=your_password
     ```
     Flyway migrates the metadata schema on startup; Hibernate validates it. When using cloud RDS, whitelist the host outbound IP.

3. **Public Access Control**
   - Only sign-in is possible: no self-registration or guest access exists. The initial administrator uses `ADMIN_PASSWORD`; change it if the deployment is reachable beyond your trusted network.

---

## Metadata Database Backup and Upgrade

1. Record the current application image version. Stop `dati-app` and pause any other writers during a maintenance window. For the default H2 deployment, back up all of `/app/db` from the `dati_data` volume, including `dati.mv.db`. For external MySQL or PostgreSQL, take a database snapshot or use the engine's native backup tool.
2. Preserve `DATI_ENCRYPTION_KEY` or its fallback, `JWT_SECRET`, using your existing secret backup process. Back up the local key file if your deployment uses one. The restored instance needs the same key to read stored data source credentials.
3. Restore into an isolated volume or database. Start the target image and check application health, admin login, a saved data source, and a published service. Flyway runs V1 and V2 on an empty metadata database. On an existing database without Flyway history it baselines at V1 and applies V2 without recreating existing tables. The existing schema must already match the V1 release; do not use Hibernate `update` to repair mismatches. Keep a verified backup before updating the live database and use it with the original image to roll back.

MCP audit entries expire after 30 days by default. Set `MCP_AUDIT_RETENTION_DAYS` to a positive number to change retention. Only administrators and service owners may read a service's audit entries, which can contain SQL text.

On pull requests, CI creates an H2 backup with the base revision and restores, updates, and validates it with the proposed revision. Rehearse separately with the database engine and backup method used by your deployment.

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
| `must be set in .env` error on startup | Ensure `.env` exists and that required variables (`JWT_SECRET`, `SPRING_ELASTICSEARCH_PASSWORD`) are populated. |
| App log reports `ES 401 Unauthorized` | Check if ES password was modified after volume creation. Recreate `datagroup_es_data9` volume as described above. |
| `/actuator/health` reports `DOWN` | Run `docker compose logs dati-app` to check whether the `db` or `elasticsearch` component failed. |
| Container exits due to OOM | Ensure host has at least 2.5GB available memory. Configure 1–2GB swap on smaller instances. |
