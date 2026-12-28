# 升级与回滚手册（单实例，无 Docker）

适用范围：首期支持 **Java 21 + PostgreSQL 17 + 内嵌搜索（embedded）** 的单实例部署。Linux 与 Windows 使用同一份 JAR，目标主机不要求安装 Docker；仅需 JDK 21 或更高版本。

## 产物与溯源

- 发布产物为 `-Pstandalone` 构建的可执行 JAR（内含前端静态资源与用户指南），文件名 `dati-app-<version>.jar`。
- 每个 Release 附带 `dati-app-<version>.jar.manifest.json`，记录 `version`、`tag`、完整 `commit`、构建时间与 SHA-256。
- 版本以根 `pom.xml` 为准。仓库根目录用 `python3 scripts/set-version.py --check` 检查所有模块、前端、Docker 默认值、Java 版本常量和两份 API 快照。仅在确定升版时执行 `bash scripts/set-version.sh <version>`。
- `bash scripts/build-release.sh <version> dist` 和 Windows 打包共用 JAR 校验。自备 JAR 也须匹配项目版本，带启动入口、控制台和帮助文档。可用 `python3 scripts/set-version.py --check-jar <jar> <version>` 预检。
- CI 与 Release 使用相同的 PostgreSQL 新库迁移历史检查。每次增加迁移时核对 `scripts/smoke-prod-restore.sh` 与 H2 的 `DatiApplicationTests.migratesFreshMetadataFromV1`，按数据库适用范围更新预期。V10 只用于 PostgreSQL，V15 来自通用 Java 迁移。
- 发布由 tag `v<version>` 触发 `.github/workflows/release.yml`：先构建产物，再用 `scripts/smoke-prod-restore.sh` 对**同一份 JAR** 做生产模式启动与备份恢复冒烟，全部通过后才发布。Docker 镜像由同一次 Release 工作流的后续任务构建。若镜像步骤失败，先核实已发布的 JAR，再只重跑失败任务。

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
   | `ADMIN_USERS` / `ADMIN_PASSWORD` | `ADMIN_USERS` 只在库内没有管理员时用于创建首个管理员（空库）或提升既有账号（升级后首次启动）；`ADMIN_PASSWORD` 是空库创建首个管理员时的初始密码。库内已有管理员后以库中的角色为准，账号在「人员与权限」里维护 |
   | `SERVER_PORT` | 默认 8085 |
   | `XIAOAI_SEARCH_ENGINE=embedded` | 内嵌搜索，无需外部 Elasticsearch |

6. 启动：Linux `java -jar dati-app-<version>.jar > app.log 2>&1 &`（生产建议 systemd unit，见下）；Windows 用 `javaw -jar` 或注册为 Windows 服务。
7. 验证：`curl http://127.0.0.1:8085/actuator/health` 返回 `{"status":"UP"}`，浏览器打开 `http://<host>:<port>` 可登录。

日志位置：应用将日志写入 stdout，按上面的方式重定向到应用目录 `app.log`；Flyway 迁移记录可查元数据库 `flyway_schema_history` 表。

## 升级

前提：升级前先读 `compatibility.md` 中对应版本的"元数据库迁移"。`v0.12.x → v0.13.0` 为首个受支持的跨版本路径，迁移只做加法；`v0.13.0 → v0.14.0` 的 V9 删除了 `assistant_settings.max_rounds` 列，升级后旧版 JAR 无法直接连接该库，回滚只能按下节从升级前备份恢复。更早版本（无 Flyway 历史的 `v0.12.0` 及以前）不在直接升级范围，需另行立项迁移。

`v0.14.0 → v0.15.0` 的 V18 只加可空列并加宽两个 `tool_name` 列，升级前的准备见 `compatibility.md` 的「升级前必须做的事」。迁移后数据库停在新版本，退回旧程序时只换回程序、不回退数据库：8087 的部署检查不通过时由部署脚本换回旧程序；Windows 部署包更新失败后按 `deploy/windows/README.md` 手工还原。按只加不减的规则，旧程序可以直接在新库上启动。退回旧程序期间，`DATI_ENCRYPTION_KEY`（及密钥文件）和 `JWT_SECRET` 都保持原值不变：旧程序优先用 `DATI_ENCRYPTION_KEY` 解密已存凭据，未设置时才回退到 `JWT_SECRET`。

`v0.15.0 → v0.16.0` 的 V19 只加表和带默认值的列，升级前的准备见 `compatibility.md` 的「升级前必须做的事」。部署检查不通过时脚本只换回旧程序，数据库停在新版本；按只加不减的规则旧程序可以直接启动。**已经导入员工后再回滚**，旧程序不认停用状态、凭证版本、角色和用户组授权，必须按下文「回滚」一节的五个补救步骤处理。

从尚未设置 `DATI_ENCRYPTION_KEY`（旧 Compose 未透传该变量）的版本升级时，先把升级前生效的 `JWT_SECRET` 原值写入 `DATI_ENCRYPTION_KEY`，再按上面的环境变量表启动候选版本；不要同时更换 `JWT_SECRET`。用过公开示例 `JWT_SECRET` 的旧部署不适用：两把密钥都要在升级时更换并清空旧密文，见 `compatibility.md`「启动配置与密钥」最后一条。

### 发布二上线前：部署检查脚本替换与核对

发布二的部署检查脚本在部署成功后用 `admin` 登录，并调用 `GET /v1/auth/me` 核对 `role=ADMIN`；回滚后的检查只要求健康检查和登录成功，不要求角色字段（旧程序没有这个字段）。**新脚本不能用来部署发布一（0.15.0）**，发布一没有 `role` 字段，部署检查会失败并触发回滚。

部署检查用 `admin` 和 `.env` 中的 `ADMIN_PASSWORD` 登录。连续输错 5 次会把 `admin` 锁定 15 分钟，锁定期间正确密码也返回 401；脚本遇到登录 401 时把 `LOGIN_401` 置 1，同一次运行不再重复登录，只在回滚时检查健康，输出「登录此前返回 401，未复验（没有再验证），旧程序能不能登录需要人工确认」并判定本次部署失败。被锁定时不要立即重推，等待自锁定起 15 分钟自动解除后再试，或按下面的步骤先核对 `.env` 的密码。

按下面顺序核对与替换，每一步失败即停下：

1. **确认目标提交**：即将上线的是发布二或更新提交，且目标提交包含 `backend/app/src/main/resources/db/migration/postgresql/V19__add_accounts_and_groups.sql`。在即将推送的本地仓库执行 `git -C E:/dev/Data_plat/datagroup cat-file -e <new-sha>:backend/app/src/main/resources/db/migration/postgresql/V19__add_accounts_and_groups.sql`，退出码为 0。服务器部署仓库只在推送 `main` 后由 `ci.sh` fetch，推送前还没有这个提交，不能以服务器 `workspace/deploy` 的查询结果为准。
2. **确认没有部署在跑**：
   ```bash
   ssh ubuntu@183.36.30.83 'flock -n /data/disk2/AI_plat/datagroup-dev/ci/lock true; echo lock=$?; pgrep -af "[c]i\.sh" || true; cat /data/disk2/AI_plat/datagroup-dev/ci/last.json'
   ```
   要求 `lock=0`、没有 `ci.sh` 进程、`last.json` 不是运行中状态。
3. **核对旧脚本并备份**：
   ```bash
   ssh ubuntu@183.36.30.83 'sha256sum /data/disk2/AI_plat/datagroup-dev/ci/ci.sh'
   # 期望 db64c9915e45f613706af0b256b56ce14bfccb7f81e38ba3a91504ae6a7845b4；不一致先停下核对
   ssh ubuntu@183.36.30.83 'cp -p /data/disk2/AI_plat/datagroup-dev/ci/ci.sh /data/disk2/AI_plat/datagroup-dev/ci/ci.sh.before-r2'
   ```
4. **核对服务器依赖与 `curl -K -`**：
   ```bash
   ssh ubuntu@183.36.30.83 'for c in python3 curl docker flock git setsid nohup env; do command -v "$c" || echo "MISSING $c"; done; docker compose version; docker inspect -f "{{.State.Running}}" dati-app; grep -n "container_name: dati-app" /data/disk2/AI_plat/datagroup/docker-compose.yml'
   ssh ubuntu@183.36.30.83 "printf 'header = \"X-ReadOnly-Check: 1\"\n' | curl -sS --max-time 2 -K - http://127.0.0.1:1/; echo curl-K-exit=\$?"
   ```
   要求依赖都能解析到路径、`dati-app` 返回 `true`、compose 中存在 `container_name: dati-app`、`curl -K -` 探测输出 `curl-K-exit=7`（只连本机 1 端口）。
5. **确认 `admin` 未被锁定并受控核对 `.env` 密码**：
   - 只读查锁定（发布二尚未部署时 `locked_until` 列不存在，说明锁定功能尚未生效，可跳过；发布二已部署后应返回 `admin|`）：
     ```bash
     bash /e/dev/Data_plat/.local/phase1/prod-ro.sh "select name, locked_until from users where name = 'admin'" -At
     ```
     若非空且在未来，等待自锁定起 15 分钟自动解除，期间不要尝试登录。
   - 核对 `.env` 的 `ADMIN_PASSWORD` 是当前有效密码（不打印密码和令牌，只输出 HTTP 状态码；成功登录会清零失败计数）：
     ```bash
     ssh ubuntu@183.36.30.83 '
     cd /data/disk2/AI_plat/datagroup
     sed -n "s/^ADMIN_PASSWORD=//p" .env \
       | python3 -c "import json, sys; print(json.dumps({\"type\": \"local\", \"name\": \"admin\", \"password\": sys.stdin.read().strip()}))" \
       | curl -sS -o /dev/null -w "admin login check: HTTP %{http_code}\n" --max-time 10 \
           -H "Content-Type: application/json" --data-binary @- http://127.0.0.1:8087/v1/auth/login
     '
     ```
     结果为 200 表示 `.env` 密码有效；若为 401，先按上一段确认未锁，再把界面里改过的当前管理员密码写回 `.env`，随后只再验证一次。**总共最多验证 2 次，不要循环重试**。
6. **上传并原子替换脚本**：
   ```bash
   scp "E:/dev/Data_plat/.local/deploy-183/ci.sh" ubuntu@183.36.30.83:/data/disk2/AI_plat/datagroup-dev/ci/ci.sh.new
   ssh ubuntu@183.36.30.83 '
     cd /data/disk2/AI_plat/datagroup-dev/ci
     python3 -c "print(\"CR=%d\" % open(\"ci.sh.new\",\"rb\").read().count(b\"\\r\"))"
     bash -n ci.sh.new && sha256sum ci.sh.new && chmod 755 ci.sh.new && stat -c "%U:%G %a" ci.sh.new
   '
   ```
   期望 CR=0、`bash -n` 退出 0、sha256 为 `3b751da2896fce4bb9699f0d1c1a353460a697758f883193bcc31b6829d609b9`、属主与权限 `ubuntu:ubuntu 755`。全部满足后：
   ```bash
   ssh ubuntu@183.36.30.83 '
     cd /data/disk2/AI_plat/datagroup-dev/ci
     mv -f ci.sh.new ci.sh && bash -n ci.sh && sha256sum ci.sh
   '
   ```
7. **首次推送触发部署并核对**：日志中应出现两次健康检查 `UP`、`login admin: HTTP 200`、`auth me: HTTP 200`、`auth me role: ADMIN`，末尾 `CI PASS`；`ci/last.json` 为 `result: pass`、`stage: done`、`sha` 为本次提交；宿主机的 `docker inspect -f '{{.State.Running}}' dati-app` 为 `true`，`curl -sS http://127.0.0.1:8087/actuator/health` 为 `UP`。若出现 `login admin: HTTP 401`，脚本会回滚且不再重复登录：按第 5 步核对锁定与 `.env` 密码后再推。若输出「回滚到的版本无法确认」或打印五个补救步骤，按「回滚」一节处理。
8. **撤回新脚本**：先确认没有部署在跑（同第 2 步），再 `cp -p .../ci.sh.before-r2 .../ci.sh`，复核 sha256 为 `db64c991...`、属主权限 `ubuntu:ubuntu 755`、`bash -n` 通过。撤回脚本只影响后续推送的检查与回滚逻辑，不会撤销已部署的程序或数据库迁移。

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
   - 管理员可登录；v0.16.0 起 `GET /v1/auth/me` 返回 `role=ADMIN`、`password_change_required=false`；
   - 升级前签发的网页令牌没有凭证版本，升级后一律返回 401 `AUTH002`；升级后通知管理员和其他已登录用户重新登录一次；
   - 升级前创建的数据源使用保存的加密凭据连接测试通过；
   - 升级前发布的 MCP 服务可正常 `tools/list` 与 `tools/call` 查询（服务密钥调用不受影响）；
   - `curl /actuator/health` 为 UP。
6. 观察一段时间后恢复写入。**停写/恢复写入的验收条件**：恢复写入前完成第 5 步全部检查；若任一失败，立即按下节回滚。

## 回滚

回滚分为两种：**自动回滚**（部署检查不通过，脚本把程序换回部署前的镜像或 JAR，数据库保持在新版本）和**手工回滚**（用升级前备份恢复数据）。自动回滚不会撤销已执行的迁移；按只加不减的规则，旧程序可以直接在新库上启动。

### 发布二自动回滚后的补救

部署检查脚本回滚到**发布二之前的程序**（目标提交中没有 `V19__add_accounts_and_groups.sql`）且新程序已经启动（迁移可能已执行）时，脚本会在输出中打印下面五个步骤的标题，并指向本节。**已经导入员工后再退回**，旧程序不认停用状态、凭证版本、角色和用户组授权，被停用的人又能进来；全部普通用户在网页上都选不到服务（旧程序要求单独给服务授权）；创建者和旧的 `EDIT` 授权会恢复管理权。自动回滚不会替你补救，按顺序处理：

1. **停应用**：停止应用进程（Linux 停止 `java` 进程，Windows 停止服务），避免旧程序继续以新库状态接收请求。
2. **用 SQL 删除已停用用户的 `api_key` 行，并把他们的密码改成无效哈希**：旧程序没有停用概念，会按 `users` 表里的密码继续允许登录。先只读核对范围，确认后再在同一事务中执行：

   ```sql
   select id, name, status from users where status = 'DISABLED';
   select count(*) from api_key where user_id in (select id from users where status = 'DISABLED');

   begin;
   delete from api_key where user_id in (select id from users where status = 'DISABLED');
   update users set password = '!disabled-' || id where status = 'DISABLED';
   commit;
   ```

   旧程序的 BCrypt 比对遇到不符合 BCrypt 格式的哈希会判定失败，这些账号无法再用原密码登录。`status` 和 `role` 列由 V19 保留在库中，旧程序不读取。
3. **更换 `JWT_SECRET`，让所有旧登录失效**：把部署环境 `.env`（或 Windows 部署包的配置）中的 `JWT_SECRET` 改成新的随机值，只通过本地受控方式写入，不打印到终端或日志。发布一（0.15.0）起加密密钥已独立为 `DATI_ENCRYPTION_KEY`，换 `JWT_SECRET` 不影响已存的数据源密码、服务密钥和模型 API Key；如果回滚目标早于发布一、没有配置 `DATI_ENCRYPTION_KEY`，旧程序仍靠 `JWT_SECRET` 解密已存凭据，**不能更换它**，应改用本节末尾的离线备份回滚，或先确认部署配置中 `DATI_ENCRYPTION_KEY` 已生效。
4. **按库中的管理员名单改写 `ADMIN_USERS`，再启动**：旧程序用 `ADMIN_USERS` 判定管理员。先在元数据库查询 `select name from users where role = 'ADMIN' order by name;`，把查到的登录名逗号分隔写进 `.env` 的 `ADMIN_USERS`，再启动旧程序。所有人需要重新登录一次。
5. **逐个给用户补服务授权和主题授权（或先让员工等新程序修好）**：旧程序要求单独给服务授权才能问数，按旧版的授权界面或旧 `POST /v1/acls/{type}/{resourceId}`（带 `permission` 字段）逐个补齐。只是短暂退回时，可以让员工先等新程序修好，不必补授权。

脚本在回滚目标提交无法确认时（`deployed` 为 `unknown` 或提交不在部署仓库中）会输出「回滚到的版本无法确认」并提示按本节处理；新程序没有启动、镜像仍是部署前镜像时输出「新程序没有启动，数据库迁移没有执行，不需要补救步骤」，此时不需要执行上述步骤。

**新版导出的语义包在旧版页面无法导入**：旧版前端要求语义包含数据库地址和用户名（v0.15.0 的 A6 已从导出中去掉这两个字段）。回滚到更早版本后，用新版导出的语义包在旧页面会被判为内容不完整；需要回滚前先导出，或回滚后由旧版重新导出。

### 手工回滚（从备份恢复）

回滚会把**数据**恢复到升级前备份时点（第 2 步），升级期间产生的写入会丢失，因此回滚前应再次确认无关键新数据，或接受该损失。

1. 停止候选版本应用（停写）。
2. 用备份恢复元数据库：`pg_restore -c -d <db> dati-pre-upgrade-<timestamp>.dump`（或新建库恢复后切换连接）。
3. 恢复升级前的 JAR 与原配置（含原 `JWT_SECRET`）。升级时新增的 `DATI_ENCRYPTION_KEY` 可以保留：旧版本会优先使用它；旧 Compose 未透传时，旧版本回退到 `JWT_SECRET`，因此升级前没有设置 `DATI_ENCRYPTION_KEY` 的部署仍需把 `JWT_SECRET` 恢复为原值，然后启动旧版本。
4. 重新执行第 5 步的登录、数据源连通、MCP 查询三项验证。

## 首次上线前演练

按 `docs/releases/<version>-record.md` 的模板，在与目标环境一致的机器上完成一次升级+回滚演练并留存记录（Flyway 结果、登录、数据源连通、MCP 查询、回滚后三项验证），确认无误后再对生产执行。
