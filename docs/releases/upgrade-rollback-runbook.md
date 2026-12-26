# 升级与回滚手册（单实例，无 Docker）

适用范围：首期支持 **Java 21 + PostgreSQL 17 + 内嵌搜索（embedded）** 的单实例部署。Linux 与 Windows 使用同一份 JAR，目标主机不要求安装 Docker；仅需 JDK 21 或更高版本。

## 产物与溯源

- 发布产物为 `-Pstandalone` 构建的可执行 JAR（内含前端静态资源与用户指南），文件名 `dati-app-<version>.jar`。
- 每个 Release 附带 `dati-app-<version>.jar.manifest.json`，记录 `version`、`tag`、完整 `commit`、构建时间与 SHA-256。
- 发布由 tag `v<version>` 触发 `.github/workflows/release.yml`：先构建产物，再用 `scripts/smoke-prod-restore.sh` 对**同一份 JAR** 做生产模式启动与备份恢复冒烟，全部通过后才发布。

## 部署（首次）

1. 安装 Java 21（Linux: `sudo apt install openjdk-21-jre-headless`；Windows: Eclipse Temurin MSI）。
2. 准备 PostgreSQL 17 数据库与账号，记录 JDBC URL：`jdbc:postgresql://<host>:5432/<db>`。
3. 选择一个应用目录，Linux 建议 `/opt/xiaoai`，Windows 建议 `C:\xiaoai`。
4. 复制 `dati-app-<version>.jar` 与 manifest 到该目录，校验 SHA-256 与 manifest 一致。
5. 配置环境变量（两平台相同）：

   | 变量 | 说明 |
   | --- | --- |
   | `SPRING_PROFILES_ACTIVE=prod` | 生产配置 |
   | `SPRING_DATASOURCE_URL` / `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` | 元数据库连接 |
   | `JWT_SECRET` | 登录令牌密钥。旧版本优先读取 `DATI_ENCRYPTION_KEY`，未设置该变量（旧 Compose 未透传）时才用它派生加密密钥；回滚到未设置 `DATI_ENCRYPTION_KEY` 的旧版本前，`JWT_SECRET` 必须与升级前一致。升级稳定后可更换。用过公开示例值的旧部署例外：新版本拒绝该值，升级时就要更换，做法见 `compatibility.md`「启动配置与密钥」最后一条 |
   | `DATI_ENCRYPTION_KEY` | 已保存凭据的加密根密钥；**升级/回滚期间必须保持不变**。从尚未设置该变量的旧版本升级时，填入升级前的 `JWT_SECRET` 原值；用过公开示例 `JWT_SECRET` 的旧部署按 `compatibility.md`「启动配置与密钥」最后一条换新 |
   | `DATI_ENCRYPTION_KEY_FILE` | 可选；未设置 `DATI_ENCRYPTION_KEY` 时从该文件读取根密钥，不存在会在首次使用时生成；升级时保留该文件 |
   | `ADMIN_USERS` / `ADMIN_PASSWORD` | 首次启动的管理员引导（库内已有管理员后不再生效） |
   | `SERVER_PORT` | 默认 8085 |
   | `XIAOAI_SEARCH_ENGINE=embedded` | 内嵌搜索，无需外部 Elasticsearch |

6. 启动：Linux `java -jar dati-app-<version>.jar > app.log 2>&1 &`（生产建议 systemd unit，见下）；Windows 用 `javaw -jar` 或注册为 Windows 服务。
7. 验证：`curl http://127.0.0.1:8085/actuator/health` 返回 `{"status":"UP"}`，浏览器打开 `http://<host>:<port>` 可登录。

日志位置：应用将日志写入 stdout，按上面的方式重定向到应用目录 `app.log`；Flyway 迁移记录可查元数据库 `flyway_schema_history` 表。

## 升级

前提：升级前先读 `compatibility.md` 中对应版本的"元数据库迁移"。`v0.12.x → v0.13.0` 为首个受支持的跨版本路径，迁移只做加法；`v0.13.0 → v0.14.0` 的 V9 删除了 `assistant_settings.max_rounds` 列，升级后旧版 JAR 无法直接连接该库，回滚只能按下节从升级前备份恢复。更早版本（无 Flyway 历史的 `v0.12.0` 及以前）不在直接升级范围，需另行立项迁移。

`v0.14.0 → v0.15.0` 的 V18 只加可空列并加宽两个 `tool_name` 列，升级前的准备见 `compatibility.md` 的「升级前必须做的事」。迁移后数据库停在新版本，退回旧程序时只换回程序、不回退数据库：8087 的部署检查不通过时由部署脚本换回旧程序；Windows 部署包更新失败后按 `deploy/windows/README.md` 手工还原。按只加不减的规则，旧程序可以直接在新库上启动。退回旧程序期间，`DATI_ENCRYPTION_KEY`（及密钥文件）和 `JWT_SECRET` 都保持原值不变：旧程序优先用 `DATI_ENCRYPTION_KEY` 解密已存凭据，未设置时才回退到 `JWT_SECRET`。

从尚未设置 `DATI_ENCRYPTION_KEY`（旧 Compose 未透传该变量）的版本升级时，先把升级前生效的 `JWT_SECRET` 原值写入 `DATI_ENCRYPTION_KEY`，再按上面的环境变量表启动候选版本；不要同时更换 `JWT_SECRET`。用过公开示例 `JWT_SECRET` 的旧部署不适用：两把密钥都要在升级时更换并清空旧密文，见 `compatibility.md`「启动配置与密钥」最后一条。

### 升级前检查：空库名或带首尾空白的表

数据范围按库名与表名完全一致匹配后，`table_info.table_schema` 为空或带首尾空白的表，带库名的引用、`get_table_schema` 和 `search_objects` 不再匹配它；`table_schema` 为 NULL 的冻结表在重新发布前仍会被未带库名的引用匹配并落到默认库，空字符串或纯空白的不会（处理办法见下面第 3 步）。升级前在元数据库执行：

```sql
select t.id, t.data_source_id, t.name, d.default_schema
from table_info t
left join data_source d on d.id = t.data_source_id
where (t.table_schema is null or trim(t.table_schema) = '' or t.table_schema <> trim(t.table_schema))
  and t.deleted = false;
```

查询结果为空时可直接按下面步骤升级。有结果时先补齐库名再升级（本版本不做自动回填）：

1. 用 `d.default_schema` 补齐 `table_info.table_schema`；库名带首尾空白的记录先去掉首尾空白，去掉后为空（纯空白）的同样用 `d.default_schema` 补齐。同一数据源下若已有同库同名的有效记录（`deleted = false`），先核对并合并或删除重复行：重复记录会使范围匹配只取到其中一条。
2. 指标的 `metric.fact_schema` 为空或带首尾空白且 `fact_table_name` 对应这些表时，去掉首尾空白后为空则补上同一库名，其余去掉首尾空白；`metric.dimension_mappings` JSON 数组中表名（`tableName`）对应这些表且 `schema` 为空、缺失或带首尾空白的项，同样去掉首尾空白后为空则补上库名，其余去掉首尾空白。
3. 补完后在对应主题重跑校验用例，并重新发布受影响的服务，使快照中的表范围、指标和维度映射带上库名。旧快照里 `table_schema` 为 NULL 的冻结表在重新发布前仍会被未带库名的 SQL 引用（如 `SELECT * FROM orders`）匹配并落到数据源默认库，空字符串或纯空白的不会；带库名的引用、`get_table_schema` 和 `search_objects` 已不再匹配空库名记录。因此必须先补齐库名并重新发布受影响的服务，再继续使用这些服务。

检查完成后执行以下步骤：

1. **停写并停应用**：先停止所有对该实例的写入流量（管理端登录、MCP 服务调用方），然后**停止应用**。平台内置定时任务（元数据同步，默认每晚 02:00，`dati.metadata.sync-cron` 可调）会在应用运行期间写库，"只断外部流量"不足以保证停写；应用停止后再备份，备份才是无写入的最终状态。
2. **备份元数据库**：`pg_dump -Fc -f dati-pre-upgrade-<timestamp>.dump <db>`，同时记录当前 JAR 的版本、tag 与 commit（manifest）。此备份是回滚点。
3. **替换 JAR**：将新 `dati-app-<version>.jar` 放入应用目录，保留旧 JAR 为 `dati-app-<old>.jar`。
4. **启动候选版本**：使用与升级前完全相同的环境变量（尤其 `DATI_ENCRYPTION_KEY` 与升级前的 `JWT_SECRET`）启动。启动时 Flyway 自动应用新迁移。用过公开示例 `JWT_SECRET` 的旧部署按 `compatibility.md`「启动配置与密钥」最后一条，先更换两把密钥并清空旧密文再启动。
5. **验收（全部通过才算升级成功）**：
   - `flyway_schema_history` 中新版本迁移 `success=true`，启动日志无 Flyway 报错；
   - 管理员可登录；
   - 升级前创建的数据源使用保存的加密凭据连接测试通过；
   - 升级前发布的 MCP 服务可正常 `tools/list` 与 `tools/call` 查询；
   - `curl /actuator/health` 为 UP。
6. 观察一段时间后恢复写入。**停写/恢复写入的验收条件**：恢复写入前完成第 5 步全部检查；若任一失败，立即按下节回滚。

## 回滚

回滚会把**数据**恢复到升级前备份时点（第 2 步），升级期间产生的写入会丢失，因此回滚前应再次确认无关键新数据，或接受该损失。

1. 停止候选版本应用（停写）。
2. 用备份恢复元数据库：`pg_restore -c -d <db> dati-pre-upgrade-<timestamp>.dump`（或新建库恢复后切换连接）。
3. 恢复升级前的 JAR 与原配置（含原 `JWT_SECRET`）。升级时新增的 `DATI_ENCRYPTION_KEY` 可以保留：旧版本会优先使用它；旧 Compose 未透传时，旧版本回退到 `JWT_SECRET`，因此升级前没有设置 `DATI_ENCRYPTION_KEY` 的部署仍需把 `JWT_SECRET` 恢复为原值，然后启动旧版本。
4. 重新执行第 5 步的登录、数据源连通、MCP 查询三项验证。

## 首次上线前演练

按 `docs/releases/<version>-record.md` 的模板，在与目标环境一致的机器上完成一次升级+回滚演练并留存记录（Flyway 结果、登录、数据源连通、MCP 查询、回滚后三项验证），确认无误后再对生产执行。
