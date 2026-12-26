# 部署手册（Docker Compose）

[English](deployment.md) | [简体中文](deployment_zh.md)

本文档说明 XIAOAI 单机容器化部署方案及运维注意事项。

---

## 架构组成

Docker Compose 由三个容器服务组成，默认硬件预算适配 2C4G 规格（容器内存上限合计约 3GB）：

1. **`dati-app`（业务应用容器）**
   - **前后端一体化镜像**：基于官方多阶段 `Dockerfile` 构建并发布至 GHCR（`ghcr.io/hxquan-q/datagroup`），将前端（Vue 3 控制台）与帮助中心（VitePress）编译后的静态资源直接打入后端 Spring Boot Fat JAR，单容器运行并监听 `8085` 端口。
   - **数据持久化**：默认使用 PostgreSQL 服务存储元数据。
   - **资源预算**：内存上限默认 1.5GB（JVM 堆内存自适应约 75%）。

2. **`elasticsearch`（语义检索容器）**
   - **版本与插件**：使用 `davyinsa/elasticsearch-ik:9.5.5` 镜像（预置 IK 中文分词器），与后端 ES 9 Java Client 协议对齐，监听 `9200` 端口；宿主机端口仅绑定 `127.0.0.1`。
   - **数据持久化**：语义索引数据持久化于 `es_data9` 卷。
   - **从 ES 8 镜像升级**：使用新的 ES 9 数据卷。应用可从关系库恢复主题、表、字段、术语、人工列值及其同义词，步骤见下文。
   - **资源预算**：内存上限默认 1GB，JVM 堆内存固定 `-Xms512m -Xmx512m`。

3. **`postgres`（元数据库）**：使用 PostgreSQL 17，数据持久化于 `postgres_data` 卷。宿主机端口仅绑定本地回环地址，供开发使用。应用等待 PostgreSQL 健康后再启动。

---

### 选择检索引擎

独立运行应用时，`xiaoai.search.engine` 默认为 `embedded`（环境变量 `XIAOAI_SEARCH_ENGINE=embedded`），无需 Elasticsearch 服务或凭据。进程内索引在启动时从元数据库重建，适用于单实例部署。仓库提供的 Compose 部署显式选用 `elasticsearch`，保留持久化检索索引。

## Windows Server 一键部署包

面向具备公网 IP 的 Windows Server（2016 / 2019 / 2022 / 2025，64 位桌面体验版）提供可视化一键部署包，内置 Java 21、PostgreSQL 17、NSSM 与 standalone 应用包，使用内置检索引擎 `embedded`：

1. 解压部署包，双击 `deploy.cmd` 并在权限提示中允许管理员运行。
2. 在窗口中确认公网 IP / 域名与访问端口（默认 80），点击“一键部署”。程序会自动生成 JWT 密钥与数据库密码，完成 PostgreSQL 初始化、Windows 服务注册、防火墙规则和健康检查。
3. 完成后在窗口查看访问地址、管理员账号与密码；安装目录中的 `manage.cmd` 提供服务启停、重启、打开日志与卸载入口；`start.cmd` 可在后台静默启动服务并把结果写入 `logs\start.log`。

部署包构建方式与内部结构见 [deploy/windows/README.md](../deploy/windows/README.md)。再次运行部署包会识别已有部署，保留数据库与登录凭据，用于更新版本或修改公网地址与端口；更新前自动备份数据库，并保留旧程序和加密密钥文件。

## 快速部署

进入项目根目录：
```bash
cd datagroup
```

### 1. 配置环境变量
```bash
cp .env.example .env
```
编辑 `.env` 补充必填密钥：
- `JWT_SECRET`：Token 签名密钥（不少于 32 字符的随机字符串）。历史版本公开过的示例值会被拒绝。
- `DATI_ENCRYPTION_KEY`：加密已保存的数据源密码和 MCP 服务密钥的根密钥（随机字符串）。从还没有该变量的版本升级时，把现有 `JWT_SECRET` 的原值填到这里，已有密文才能继续解密。
- `ADMIN_PASSWORD`：首次启动空库时创建管理员的初始密码。
- `SPRING_ELASTICSEARCH_PASSWORD`：Elasticsearch 访问密码。
- `POSTGRES_PASSWORD`：使用内置 PostgreSQL 时必填。未设置密码时，PostgreSQL 容器拒绝初始化空数据目录。不启动该服务时可留空。

### 2. 启动服务
```bash
docker compose up -d --build
```

### 3. 验证与首次登录
- **健康检查**：访问 `http://<host>:8085/actuator/health`，响应 `{"status":"UP"}` 即表示应用与 ES 均已就绪。
- **管理员登录**：首次启动空库时，应用使用 `ADMIN_USERS` 的首个用户名和 `ADMIN_PASSWORD` 创建管理员；库里已有账号但没有管理员时（升级后首次启动），会把 `ADMIN_USERS` 中存在的账号提升为管理员一次。库内已有管理员后以库中的角色为准，`ADMIN_USERS` 不再起作用，账号在「人员与权限」里维护。浏览器访问 `http://<host>:8085`，使用该账户登录。

---

## 核心配置与注意点

1. **ES 密码生效机制（首次建卷固化）**
   - ES 密码仅在首次初始化 `es_data9` 数据卷时生效。
   - 若后续在 `.env` 中修改了 `SPRING_ELASTICSEARCH_PASSWORD`，需销毁并重建 ES 数据卷：
     ```bash
     docker compose down
     docker volume rm datagroup_es_data9
     docker compose up -d --build
     ```
     然后执行下文的语义索引重建。

2. **外接数据库配置**
   - 若连接外部数据库，在 `.env` 中设置三个 `SPRING_DATASOURCE_*` 变量，例如：
     ```env
     SPRING_DATASOURCE_URL=jdbc:mysql://<host>:3306/xiaoai?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai
     SPRING_DATASOURCE_USERNAME=root
     SPRING_DATASOURCE_PASSWORD=your_password
     ```
     启动时 Flyway 执行元数据库迁移，Hibernate 验证表结构。若使用云数据库，须将宿主机出口 IP 加入数据库白名单。不启动内置 PostgreSQL 时，可使用下文「可选嵌入式 H2」中的启动命令。

3. **公网访问控制**
   - 系统仅开放登录，登录页不能自行创建账号，也没有匿名入口；账号由管理员新建或通过 Excel 导入。若部署于公网，请更换初始管理员密码。

4. **MCP 公网入口（nginx HTTPS）**

   在 `.env` 设置 `MCP_ENDPOINT_BASE_URL=https://mcp.example.com`。如果 MCP 客户端会发送 `Origin`，在 `MCP_ALLOWED_ORIGINS` 中填入实际可信来源（完整 origin，逗号分隔）。管理员在「设置 → 网络访问」保存的对外基础地址优先；预期访问范围不更改监听、端口或防火墙。

   下例假定 nginx 与 Docker 宿主机在同一台机器。用 `.env` 的 `XIAOAI_PORT=127.0.0.1:8085`（或防火墙）只让本机访问应用端口，不直接暴露到公网；Elasticsearch 的宿主机端口默认只监听 `127.0.0.1`。配置 DNS 和有效证书后，仅代理 MCP 路由：

   ```nginx
   server {
       listen 443 ssl;
       server_name mcp.example.com;
       ssl_certificate /etc/letsencrypt/live/mcp.example.com/fullchain.pem;
       ssl_certificate_key /etc/letsencrypt/live/mcp.example.com/privkey.pem;

       location ~ "^/[a-z0-9_-]{1,64}/mcp$" {
           proxy_pass http://127.0.0.1:8085;
           proxy_http_version 1.1;
           proxy_set_header Host $host;
           proxy_set_header X-Forwarded-Proto $scheme;
           proxy_set_header X-Forwarded-For $remote_addr;
       }

       location / { return 404; }
   }
   ```

   MCP 端点只接受服务密钥（`Authorization: Bearer mcp_...`，在服务详情页查看或重置），用户 JWT 和个人 API Key 会被拒绝（401）。服务可以配置来源 IP 白名单，白名单比对解析后的客户端地址。应用只在连接来自 `DATI_TRUSTED_PROXIES` 登记的代理时采信 `X-Forwarded-For`（逗号分隔 IP 或 CIDR，默认空）：从右往左取第一个不在名单内的地址作为客户端地址，同时保留连接对端地址；未登记代理时一律使用连接对端地址，伪造的转发头不起作用。经反向代理访问时，在 `.env` 设置 `DATI_TRUSTED_PROXIES=<代理地址或网段>`（应用在 Docker 中经宿主机端口映射转发时，通常要填应用看到的 Docker 网桥网关地址，可在调用日志的 `peer_ip` 核对）。代理必须像上例一样用 `$remote_addr` 覆盖 `X-Forwarded-For`，并且 `8085` 不能被其他客户端直接访问，否则请求方可以直连并自行填写该头。不要设置 `SERVER_FORWARD_HEADERS_STRATEGY`（必须为 `none`），设为其他值时应用拒绝启动。

   服务端自检只探测管理员已保存的对外地址，支持回环和局域网地址，但会拦截链路本地地址、云元数据地址及其他受限地址。自检不发送凭据、不跟随跳转；收到 `401` 只表示 HTTP 路径可达。正式验收应从部署目标网络使用服务密钥调用 MCP。

5. **数据源连接参数**
   - 测试连接、新建和修改数据源仅管理员可操作。JDBC URL 必须使用受支持的数据库前缀，并且只包含该数据库类型的放行参数。参数名不区分大小写、按原文（不做 URL 解码）比对；主机段写属性（`(host=...)`、`address=(...)`）、多主机和分号选项会被拒绝，返回 `400 DS024`（“JDBC URL 包含不允许的连接参数：<名称>”），消息不返回参数值。
   - MySQL / Doris：`useSSL`、`requireSSL`、`verifyServerCertificate`、`sslMode`、`tlsVersions`、`allowPublicKeyRetrieval`、`serverTimezone`、`connectionTimeZone`、`forceConnectionTimeZoneToSession`、`preserveInstants`、`useUnicode`、`characterEncoding`、`connectionCollation`、`zeroDateTimeBehavior`、`tinyInt1isBit`、`yearIsDateType`、`connectTimeout`、`socketTimeout`、`tcpKeepAlive`、`useCompression`、`useInformationSchema`、`nullCatalogMeansCurrent`、`cachePrepStmts`、`prepStmtCacheSize`、`prepStmtCacheSqlLimit`、`useServerPrepStmts`、`rewriteBatchedStatements`、`openTelemetry`；`socketFactory` 只接受 `com.dati.db.MySqlLoginSocketFactory`。
   - MariaDB：`sslMode`、`useSsl`、`connectTimeout`、`socketTimeout`、`tcpKeepAlive`、`timezone`、`connectionTimeZone`、`forceConnectionTimeZoneToSession`、`preserveInstants`、`useCompression`、`tinyInt1isBit`、`yearIsDateType`、`cachePrepStmts`、`prepStmtCacheSize`、`useServerPrepStmts`、`connectionCollation`、`allowPublicKeyRetrieval`。MariaDB 连接始终关闭 LOCAL INFILE。
   - PostgreSQL：`ssl`、`sslmode`、`currentSchema`、`connectTimeout`、`socketTimeout`、`loginTimeout`、`tcpKeepAlive`、`ApplicationName`、`stringtype`、`prepareThreshold`、`preparedStatementCacheQueries`、`binaryTransfer`、`reWriteBatchedInserts`。
   - ClickHouse：`ssl`、`ssl_mode`、`compress`、`connection_timeout`、`socket_timeout`、`max_execution_time`、`use_server_time_zone`、`use_time_zone`。

---

## 可选嵌入式 H2

如需轻量单实例部署，在已配置的 `.env` 中加入以下变量：

```dotenv
SPRING_DATASOURCE_URL=jdbc:h2:file:/app/db/dati;QUERY_TIMEOUT=30;MODE=MySQL
SPRING_DATASOURCE_USERNAME=sa
SPRING_DATASOURCE_PASSWORD=
```

单独启动 Elasticsearch，然后跳过 Compose 依赖启动应用：

```bash
docker compose up -d --wait elasticsearch
docker compose up -d --no-deps --build dati-app
```

H2 数据持久化于 `dati_data` 卷。切换连接不会在数据库之间复制元数据。

## 元数据库备份与升级

1. 记录当前应用镜像版本。在维护窗口停止 `dati-app` 并禁用其他写入方。PostgreSQL 或 MySQL 应使用数据库快照或原生备份工具。可选的 H2 部署应备份 `dati_data` 卷中的整个 `/app/db`，包括 `dati.mv.db`。
2. 通过现有密钥备份流程保留 `DATI_ENCRYPTION_KEY`（还没有该变量的旧版本即其使用的 `JWT_SECRET` 原值）。值来自 `DATI_ENCRYPTION_KEY_FILE` 指向的文件时，也要备份该文件。恢复后应用需要同一密钥解密已保存的数据源凭据；`JWT_SECRET` 只用于登录令牌签名，`DATI_ENCRYPTION_KEY` 配置好后即可更换。
3. 先恢复到隔离卷或独立数据库，用目标版本启动并检查健康状态、管理员登录、已保存数据源及已发布服务。全新部署请使用空元数据库，Flyway 从 V1 开始执行迁移。更新前保留已验证的备份；回滚时搭配使用原镜像与更新前备份。

MCP 审计日志默认保留 30 天，可用正整数 `MCP_AUDIT_RETENTION_DAYS` 调整。日志可能包含 SQL 文本，仅管理员及对应服务的所有者可读。

CI 在 PR 中使用空 PostgreSQL 库检查 Flyway 和 API，并使用同一应用构建生成和恢复 H2 备份。请另外使用实际部署的数据库和备份方式演练。

## 语义索引恢复

确认应用、元数据库和 Elasticsearch 已就绪后，在维护窗口暂停语义配置变更与元数据同步。使用管理员 Bearer Token 调用 `POST /v1/semantic-index/rebuild`。应用按当前分词器和映射替换索引，并按原 ID 写入文档。重建过程中搜索结果可能不完整，失败后可重跑。

核对响应中的五类文档计数，并抽查语义搜索是否能查到已维护的列值和同义词。接口失败时查看 `dati-app` 日志中的 `Semantic index rebuild failed` 及 Elasticsearch 错误，修复后重跑。同步日志中的 `Scheduled metadata sync started`、`Scheduled metadata sync finished` 和 `Metadata sync incomplete` 分别用于确认任务开始、结束和存在未完成的数据源。结束日志记录本轮处理数、未完成数和耗时。

## 常用运维命令

| 操作 | 命令 | 说明 |
|------|------|------|
| 更新升级 | `git pull && docker compose up -d --build` | 先按上文备份和演练，再更新并重启 |
| 查看应用日志 | `docker compose logs -f dati-app` | 查看业务与接口调用日志 |
| 查看 ES 日志 | `docker compose logs -f elasticsearch` | 查看 ES 运行与索引日志 |
| 重启服务 | `docker compose restart` | 容器重启，数据保持不变 |
| 彻底重置 | `docker compose down -v` | 销毁容器与数据卷（清空全部数据，慎用） |

---

## 常见排障

| 现象 | 处理方式 |
|------|----------|
| 启动报 `must be set in .env` | 检查 `.env` 文件是否存在，且 `JWT_SECRET`、`DATI_ENCRYPTION_KEY`、`SPRING_ELASTICSEARCH_PASSWORD` 均已填入有效值。 |
| 启动报 `Cannot decrypt ...` 或 `the configured encryption key (DATI_ENCRYPTION_KEY or the value in DATI_ENCRYPTION_KEY_FILE) does not match the stored credentials` | 把 `DATI_ENCRYPTION_KEY` 设为加密现有数据时使用的密钥；从没有该变量的旧版本升级时，就是原来的 `JWT_SECRET` 值。 |
| 应用日志报 ES 401 | 检查是否曾改动过 ES 密码；若在已有卷上改过密码，需按前文说明重建 `datagroup_es_data9` 卷。 |
| `/actuator/health` 报 DOWN | 执行 `docker compose logs dati-app` 查看具体是 `db` 还是 `elasticsearch` 组件连接异常。 |
| 容器发生 OOM 异常退出 | 默认容器内存上限合计约 3GB，请为宿主机预留余量。 |
