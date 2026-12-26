# 客户端兼容说明

## v0.15.0 → v0.16.0

对比基线：`v0.15.0`（发布一，`main`）与发布二候选。发布二包含账号与角色、主题权限、人员与权限、我的账号与改密页、员工工作台、MCP 发布变更清单、固定侧栏与同级页签，以及 V19 迁移。

### 账号、角色与登录（破坏性变更）

- 新增角色与账号状态：`users.role`（`ADMIN` / `USER`，默认 `USER`）与 `users.status`（`ACTIVE` / `DISABLED`，默认 `ACTIVE`）。角色以数据库为准，每次请求重新读取；`ADMIN_USERS` 只在库里没有管理员时用于创建首个管理员或升级后提升既有账号，之后修改名单不再改变任何人的角色。
- `GET /v1/auth/me` 新增 `role`、`password_change_required`。停用、降级或重置密码在下一次请求生效。
- 网页登录令牌现在携带凭证版本（`ver`）。升级前签发的旧令牌没有版本号，升级后一律返回 401 `AUTH002`；所有用户需要重新登录一次。
- **锁定规则**：连续输错密码 5 次锁定 15 分钟（`dati.auth.login-lock.max-failed-attempts` 默认 5、`duration-minutes` 默认 15）。锁定期间密码正确也不能登录，返回内容与密码错误相同（401 `AUTH001`），登录日志结果记 `LOCKED`，不延长锁定；已登录的网页会话和有效的 `sk_` 密钥不受锁定影响；锁定期间不能修改本人密码。管理员重置密码会清除锁定与失败计数。
- 每次登录尝试写一条登录日志，结果取 `SUCCESS`、`BAD_PASSWORD`、`UNKNOWN_USER`、`LOCKED`、`DISABLED`，记录客户端地址、连接对端地址与 User-Agent。`GET /v1/login-logs` 仅管理员可查，保留 190 天。
- **密码规则**：至少 8 个字符、按 UTF-8 不超过 72 个字节，用于新建、导入、重置密码与本人改密，不符合返回 400 `CM001`。`LoginRequest.name` 限长 1–64 个字符；登录名大小写不敏感、最长 64 个字符，创建后不可修改。
- **首次登录须改密**：新建的账号、Excel 导入的账号和管理员重置密码后的账号置 `must_change_password=true`。登录可以成功拿到令牌，但除 `GET /v1/auth/me` 与 `PUT /v1/auth/password` 外，所有接口返回 403 `AUTH010`；改密成功后标记清零。部署引导创建的首个管理员不要求首次改密。
- **本人改密 `PUT /v1/auth/password`**（新增，普通用户可用；带 `sk_` 密钥的身份也可以调用并拿到新的网页令牌）：body 为 `current_password`、`new_password`。当前密码不正确返回 400 `AUTH011`（不是 401），按登录失败规则计数并写登录日志，达到阈值锁定；锁定期间返回 400 `AUTH011` 并记 `LOCKED`，不改密码。改密成功使凭证版本加一，旧网页令牌立即失效，清空失败计数与锁定，返回新的 `{token}`，不删除本人的 `sk_` 密钥。
- **管理员重置密码 `PUT /v1/users/{id}/password`**：body 为 `password`。重置使旧网页令牌失效、解除锁定、清零失败计数、标记首次登录须改密，并在同一事务内删除该用户的全部 `sk_` 密钥。
- **停用的效果**：停用期间网页令牌和 `sk_` 密钥的每次请求都被拒绝（401 `AUTH002`），不能登录；停用不删除账号，也不主动清理令牌或密钥。重新启用后，尚未过期的令牌和密钥恢复可用；要让它们永久失效，使用管理员重置密码。
- 新增错误码：`AUTH010`（403，须先修改密码）、`AUTH011`（400，当前密码不正确）、`AUTH012`（409，不能停用自己、修改自己的角色或让系统没有启用的管理员）。另有 `AUTH013`（409，导入文件有错误行，整批未创建账号）。
- `GET /v1/users` 响应结构更换：从属性页的 `UserAttributeUserVO` 数组（`id`、`name`、`display_name`、`set_attribute_keys`）改为 `PageResponse<UserAccountVO>`（`data`、`total`、`page`、`size`、`total_pages`；每行含 `id`、`name`、`display_name`、`role`、`status`、`locked_until`、`last_login_at`、`org`、`dept`、`groups`）。查询参数从 `keyword`、`missing_attribute` 改为 `keyword`、`role`、`status`、`group_id`、`org`、`dept`，不再支持 `missing_attribute`。
- `GET /v1/users/search` 收紧为仅管理员，且只返回启用状态的账号（`id`、`name`、`display_name`）。
- 新增账号与人员接口（除标注外仅管理员）：`POST /v1/users`、`PUT /v1/users/{id}`（修改姓名、角色、组织、部门、用户组，请求体没有登录名）、`PUT /v1/users/{id}/status`、`GET /v1/users/import/template`、`POST /v1/users/import/preview`、`POST /v1/users/import`（后两者为 multipart 字段 `file`）、`/v1/user-groups` 及 `/{id}/members` 增删查、`GET /v1/users/{userId}/subjects`、`GET /v1/acls?principal_type=&principal_id=`、`GET /v1/subjects/{id}/published-services`、`GET /v1/login-logs`、`GET /v1/admin-audit-logs`。

### 权限模型（破坏性变更）

- 平台改为两级角色：管理员（`ADMIN`）可以配置平台并查看全部内容；普通用户（`USER`）只能看到并问数被授予「可问数」的业务主题。
- 所有 `/v1/**` 接口默认只对管理员开放；只有带 `@OpenToUsers` 的 35 个普通用户接口（含 `PUT /v1/auth/password`）例外（完整清单见 `docs/architecture/permission.md`）。普通用户访问其他接口返回 403 `PM001`。
- **「可问数」即 `resource_acl` 中 `SUBJECT` 的 `VIEW` 授权**。遗留的 `EDIT` 行仍覆盖 `VIEW`，自动等同可问数。**创建者不再带来任何权限**；`DATA_SOURCE`、`MCP_SERVICE` 的旧授权行保留在表中，不参与判断。
- 授权接口变化：
  - `POST /v1/acls/{type}/{resourceId}` 只接受 `SUBJECT`（其他资源类型返回 400 `CM001`）。请求体只有 `principal_type`（`USER` / `GROUP`）与 `principal_id`（用户 ID、用户组 ID 或 `ALL_USERS`），权限固定为 `VIEW`。返回 ACL 记录 id；重复授权幂等覆盖并刷新授权人/时间。
  - `DELETE /v1/acls/{type}/{resourceId}/{principalType}/{principalId}` 幂等，返回资源 id。
  - `GET /v1/acls/{type}/{resourceId}` 条目新增 `login_name`、`member_count`、`created_by_name`；新授权固定写入 `VIEW`，未重新授权的遗留 `EDIT` 行仍返回 `EDIT`，按可问数处理。
  - 删除「不能给自己授权」「不能给创建者授权」规则及错误码 `PM002`、`PM003`。
- 普通用户可见范围变化：`GET /v1/subjects` 只返回可问主题；`GET /v1/mcp-services` 只返回**已发布**且线上快照里至少含一个可问主题的服务；数据源列表、服务详情、工具/提示词/版本记录/差异/发布检查/访问密钥/统计/调用日志与回放/调用审计/问答记录对普通用户返回 403 `PM001`。主题内的表详情、字段列表、字段取值对可问主题内的表开放；表上启用了行级规则时，普通用户的字段取值返回空页。主题没有放进任何已发布服务时，员工仍然问不了。
- 服务运行入口按调用人过滤：普通用户在体验对话和调试台只能使用可问主题，整库范围去掉；平台助手模式仅管理员可用；服务密钥调用与管理员不受限；既不是服务密钥又没有用户身份的调用被拒绝。结果缓存键包含调用人和可问主题，授权变化后不会命中旧结果。
- 删除 `GET /v1/assistant/admin/access`、`GET /v1/system/network-access/access` 两个权限探测接口；前端角色统一读取 `/v1/auth/me` 的 `role`。
- 管理操作写入新的 `admin_audit_log`（授权、新建/修改/停用/重置密码、导出、测试连接等）；平台配置接口（数据源、主题、MCP 服务、人员与权限）的新增管理员检查使普通用户全部返回 403 `PM001`。

### MCP 服务与协议

- `GET /v1/mcp-services/{id}/diff` 返回结构变化：删除 `modified_components`、`basic_info_changed`、`data_scope_changed`、`tools_changed`、`prompts_changed`、`metrics_changed`、`added_metrics`、`modified_metrics`、`deleted_metrics`、`added_tools`、`modified_tools`、`deleted_tools`、`added_prompts`、`modified_prompts`、`deleted_prompts`；保留 `has_changes`、`active_version_number`，新增 `changes` 列表（`object_type`、`object_name`、`action`、`modified_by`、`modified_by_name`、`modified_at`、`before`、`after`）。从未发布的服务 `active_version_number` 为空，`changes` 把草稿全部对象列为新增。
- 新增 `GET /v1/mcp-services/{id}/publish-check`（仅管理员）：返回 `blockers`、`warnings`、`draft_version`；服务含权限维度指标且启用了直接写 SQL 或自定义 SQL 工具时给出 `PERMISSION_DIMENSION_SQL_BYPASS` 警告，写工具开启的 `WRITE_TOOLS_ENABLED` 警告也在此返回。
- 版本记录 `GET /v1/mcp-services/{id}/snapshots` 新增 `change_summary`（本次发布相对上一线上版本的新增/修改/删除摘要）与 `publisher_name`（发布人显示名；旧版本为空）。
- 服务密钥的查看、重置和调用方限制仍要求 `MCP_SERVICE` 的 `EDIT`，第一期只有管理员持有。
- 协议层权限不足的映射：`tools/call` 返回工具错误 `PERMISSION_DENIED`（`isError=true`，结果 `_meta` 带 `datagroup/errorCode=PERMISSION_DENIED`）；其他方法返回 JSON-RPC `-32600`，`data` 为 `{"datagroup/errorCode":"PERMISSION_DENIED"}`，消息为固定文案。提示词路径沿用 `-32600` 加 `data.datagroup/errorCode`。客户端判定权限错误时以 `data.datagroup/errorCode` 为准。`ToolError` 枚举新增 `PERMISSION_DENIED`（类别 `PERMISSION_DENIED`）。
- 审计日志主体归类：只有带服务密钥标记的调用记 `SERVICE_KEY`（`principal_id` 为服务 ID）；没有用户也没有该标记的调用记新类型 `UNAUTHENTICATED`（`principal_id` 为空）；网页令牌调用记 `USER_JWT`（用户 ID）；`sk_` 密钥调用记 `API_KEY`（密钥 ID）。MCP 端点调用始终带服务密钥标记，外部客户端行为不变。
- 外部客户端用服务密钥调用 `tools/list`、`tools/call` 的结果与 0.15.0 一致；普通用户在网页体验对话和调试台中的结果按可问主题过滤。

### 元数据库迁移

- V19：`users` 加 `role`、`status`、`credential_version`、`must_change_password`、`failed_login_count`、`locked_until`、`last_login_at`；`mcp_service_snapshot` 加 `change_summary`；新建 `user_group`、`user_group_member`、`login_log`、`admin_audit_log` 四张表；从 `row_permission_audit_log` 复制已有行到 `admin_audit_log`（旧表保留供旧程序使用）；预置 `org`（组织）、`dept`（部门）两个 `STRING` 用户属性，已存在同名 key 时跳过。PostgreSQL、MySQL、MariaDB、H2 各一份，只加表和带默认值的列，不删列、不改名、不往旧列写旧程序不认识的值。

### 页面与导航

- 侧栏固定 216px，去掉自动收起和手动收起；问数页的会话历史移到内容区左侧。窗口变窄时侧栏不再自动变窄。
- 子页面统一为一排同级页签；MCP 服务的服务密钥并入「访问控制」，调用审计并入「运行观测」；移除前端 `/key`、`/audit` 地址（直接访问为 404）。页头去掉版本号、草稿变更数和复述标题的说明文字；版本号只留在「发布与版本」和问答记录。
- MCP 服务的页签为：概览、连接客户端、访问控制、基本信息、数据范围、工具、提示词、验证调试、发布与版本、运行观测、问答记录（11 个）。业务主题管理员 11 个页签（新增「成员与权限」），普通用户 5 个（概览、表、指标、术语、概念）。设置面为「我的账号」「API 密钥」；管理员另有模型服务、助手行为、网络访问。
- 新增「人员与权限」页面（人员、用户组、登录日志、变更记录）、主题「成员与权限」页面、「我的账号」与改密页；普通用户首页为员工工作台。普通用户侧栏的数据源、MCP 服务、人员与权限三项置灰且不可点击，业务主题与设置可进入；直接打开管理页回到首页。管理员在管理页刷新后仍停在原页。
- 「人员与权限 → 人员」可以新建、编辑、停用/启用和重置密码账号，并支持 Excel 批量导入：下载模板后选择 `.xlsx` 文件（最多 500 行）自动预检，预检不写库；一行有错时整批不创建（409 `AUTH013`）。导入只新建启用状态、首次登录须改密的账号，不修改已有账号。
- 「发布与版本」页的待发布变更改为逐行变更清单（类型、对象、动作、修改人、修改时间和可展开的字段级前后对比），版本记录每行显示发布人与变更摘要，按新到旧每页 10 条。
- 须改密的账号登录后进入改密页，完成改密前访问其他页面都会被带回改密页，改密成功后进入工作台；已登录且不须改密的用户直接打开 `/change-password` 会被转到「我的账号」（`/settings/account`）。任一接口返回 403 `AUTH010` 时页面整页转到改密页，并抑制调用方的错误提示；改密提交进行中「退出登录」不可用。
- 页面操作步骤见 `docs/user-guide/account.md`。

### 升级前必须做的事

- 更新部署检查脚本 `ci.sh`：新脚本部署后用 `.env` 的 `ADMIN_PASSWORD` 以 `admin` 登录，并调用 `GET /v1/auth/me` 核对 `role=ADMIN`；它不能用来部署发布一（发布一没有该字段）。回滚后的检查只要求健康检查和登录成功，不要求角色字段。替换步骤与核对项见 `docs/releases/upgrade-rollback-runbook.md`「发布二上线前：部署检查脚本替换与核对」。
- 确认 `admin` 能登录且没有被锁定：部署检查用 `admin` 登录，连续 5 次失败会锁定 15 分钟，锁定期间正确密码也返回 401；脚本遇到登录 401 时只回滚并提示，不会重复登录。上线前按手册只读查看 `users.locked_until`（发布二部署后该列才存在）并受控核对 `.env` 的 `ADMIN_PASSWORD`，最多验证 2 次。
- 其他环境额外核对：`ADMIN_USERS` 的登录名在库中存在；非管理员创建的主题；「全员」组的旧公开授权（升级后员工可见范围会按主题授权重新计算）；已有的 `org`、`dept` 用户属性是否为文本类型。
- 所有用户升级后需要重新登录一次（旧令牌没有凭证版本）。

### 上线后核对

- 用 `admin` 登录，`GET /v1/auth/me` 的 `role` 为 `ADMIN`、`password_change_required` 为 `false`。
- 上线后管理员的账号操作（新建、Excel 导入、编辑、停用/启用、重置密码）、用户组与成员都在「人员与权限」页完成，用户组授权在「人员与权限 → 用户组」、主题授权在主题的「成员与权限」页完成。先验收管理员功能，再新建或导入员工、建用户组、授予主题可问数；通知管理员和其他已登录用户重新登录一次。
- 用普通账号抽查：`GET /v1/subjects` 只列可问主题，访问管理接口返回 403 `PM001`；被授权主题内的表、字段和字段取值可读。
- 用一个已发布服务的服务密钥调用 `tools/list` 与 `tools/call`，结果与升级前一致。
- 回滚到发布二之前的程序时，如果已经导入员工，按 `docs/releases/upgrade-rollback-runbook.md` 的「回滚」小节执行五个补救步骤。新版导出的语义包在旧版页面无法导入（旧版要求包内含数据库地址和用户名，新版已去掉）：回滚前先导出则仍可使用，或回滚后由旧版重新导出。

## v0.14.0 → v0.15.0

### 启动配置与密钥（破坏性变更）

- 打包配置的默认 profile 从 `dev` 改为 `prod`：不带环境变量直接 `java -jar` 或缺少必填配置时启动失败，不再使用仓库内置的登录密钥。`backend/app/pom.xml` 为 `mvn -pl app spring-boot:run` 固定了 `dev` profile，并把 `DATI_ENCRYPTION_KEY_FILE` 指向 `backend/app/db/.encryption-key`，本地启动命令不变；IDE 运行需设置 `SPRING_PROFILES_ACTIVE=dev` 和加密密钥来源。
- `dev` profile 未设置 `JWT_SECRET` 时为每个进程生成随机值，重启后旧登录失效。历史公开过的示例密钥（旧 dev 默认值、旧 `.env.example` 示例值、`seed_demo.py` 示例值）在所有 profile 下都被拒绝。
- 已保存凭据的加密密钥独立为 `DATI_ENCRYPTION_KEY`，不再回退到 `JWT_SECRET`，也不再使用隐含的相对密钥文件路径；未设置该变量时只读取显式的 `DATI_ENCRYPTION_KEY_FILE`（文件不存在会在首次使用时生成，升级时保留该文件）。升级前必须在 `.env` 写入 `DATI_ENCRYPTION_KEY`，值为当前 `JWT_SECRET` 原文，否则 Compose 直接报错或启动因无法解密已有凭据而失败。升级稳定后可更换 `JWT_SECRET`，新部署的两个变量应各用独立的随机值；用过公开示例密钥的旧部署例外，升级时就要更换 `JWT_SECRET`，见本节最后一条。
- Compose 透传 `DATI_ENCRYPTION_KEY`、`MCP_QA_LOG_RETENTION_DAYS`（默认 90）、`MCP_STATS_RETENTION_DAYS`（默认 15）与 `MCP_LOG_SPOOL_DIR`（默认 `db/log-spool`）；Elasticsearch 宿主机端口改为只绑定 `127.0.0.1`。
- Flyway 迁移前会先解密 `data_source.encrypted_password`、`mcp_service.access_key`、`assistant_provider.api_key` 中带 `enc:v1:` 的值，任一失败就拒绝启动并报告表名与行编号；空库同样要求配置加密密钥。
- 用过公开示例 `JWT_SECRET` 的旧部署：新版本在所有 profile 下都拒绝公开示例值，升级时必须同时把 `JWT_SECRET` 换成新的随机值（已登录的会话会失效）。把该公开值原样填入 `DATI_ENCRYPTION_KEY` 虽能解开已有密文，但凭据仍由公开值派生。应先停应用，把 `DATI_ENCRYPTION_KEY` 也换成新的随机值，并清空上述三列中的旧 `enc:v1:` 密文；启动后重新填写数据源密码、轮换 MCP 服务密钥并重填助手提供商 API Key。旧密文仍在时直接换新密钥会在启动核对处报错。

### 数据源连接参数（破坏性变更）

- 测试连接、新建和修改数据源仅管理员可调用，其他账号返回 `403 PM001`；语义包预览和导入到新数据源时的连接探测走同一检查。
- JDBC URL 只接受受支持的数据库前缀，查询参数必须在对应数据库类型的放行清单内；参数名不区分大小写，按未做 URL 解码的原文比对。主机段写属性（`(`、`)`、`=`、`,`）、多主机和分号选项一律拒绝；不在清单内或不合规的地址返回 `400 DS024`，消息只带参数名或违规字符，不带参数值。`socketFactory` 只接受取值 `com.dati.db.MySqlLoginSocketFactory`。
- 放行清单：
  - MySQL、Doris：`useSSL`、`requireSSL`、`verifyServerCertificate`、`sslMode`、`tlsVersions`、`allowPublicKeyRetrieval`、`serverTimezone`、`connectionTimeZone`、`forceConnectionTimeZoneToSession`、`preserveInstants`、`useUnicode`、`characterEncoding`、`connectionCollation`、`zeroDateTimeBehavior`、`tinyInt1isBit`、`yearIsDateType`、`connectTimeout`、`socketTimeout`、`tcpKeepAlive`、`useCompression`、`useInformationSchema`、`nullCatalogMeansCurrent`、`cachePrepStmts`、`prepStmtCacheSize`、`prepStmtCacheSqlLimit`、`useServerPrepStmts`、`rewriteBatchedStatements`、`openTelemetry`、`socketFactory`。
  - MariaDB：`sslMode`、`useSsl`、`connectTimeout`、`socketTimeout`、`tcpKeepAlive`、`timezone`、`connectionTimeZone`、`forceConnectionTimeZoneToSession`、`preserveInstants`、`useCompression`、`tinyInt1isBit`、`yearIsDateType`、`cachePrepStmts`、`prepStmtCacheSize`、`useServerPrepStmts`、`connectionCollation`、`allowPublicKeyRetrieval`。MariaDB 连接池和连接探测都显式设置 `allowLocalInfile=false`。
  - PostgreSQL：`ssl`、`sslmode`、`currentSchema`、`connectTimeout`、`socketTimeout`、`loginTimeout`、`tcpKeepAlive`、`ApplicationName`、`stringtype`、`prepareThreshold`、`preparedStatementCacheQueries`、`binaryTransfer`、`reWriteBatchedInserts`。
  - ClickHouse：`ssl`、`ssl_mode`、`compress`、`connection_timeout`、`socket_timeout`、`max_execution_time`、`use_server_time_zone`、`use_time_zone`。
- 建连接池前按同一规则复查库中已有的 URL：禁用参数返回 `DS024`，无法识别的 `jdbc:` 前缀返回 `DS005 DS_UNSUPPORTED_TYPE`（`jdbc:h2:` 用于测试，跳过检查）。升级前须确认现有数据源参数都在清单内；8087 三个数据源的参数只有 `openTelemetry` 与 `socketFactory`（取值 `com.dati.db.MySqlLoginSocketFactory`），均在清单内。

### 数据范围完全一致匹配（破坏性变更）

- 服务数据范围按库名和表名完全一致匹配：按表登记的范围里，带库名的引用只匹配范围内同库同名的冻结表（整库范围仍放行该库的任意表）；未带库名的引用按数据源默认库精确匹配，不再用空库名记录给任意库的同名表兜底。库名为空或带首尾空白的表，带库名的引用、`get_table_schema` 和 `search_objects` 不再匹配它；`table_schema` 为 NULL 的冻结表在重新发布前仍会被未带库名的引用匹配并落到默认库（空字符串或纯空白的不会），处理办法见「升级前必须做的事」。
- `get_table_schema`：先补全默认库，再按补全后的库名与表名核对范围；范围外或库名无法确定的表按未登记跳过，不返回字段。输出中的 `schema` 为补全后的实际库名（不再为 `null`）。启用行级规则的表仍隐藏样例值，判定使用同一实际库名；`tables[].schema` 长度上限为 64。
- `search_objects`：可检索的库限于整库范围条目覆盖的库与范围内各表所在的库；请求的库或默认库不在范围内返回 `SCOPE_VIOLATION`。表、视图限于范围内的表，触发器限于属于范围内表的触发器；范围内库的存储过程、函数、事件及完整定义可见，正文引用范围外的表时不解析、不隐藏；系统库不检索。
- `McpReplayService` 拒绝回放写类与治理类工具（`update_table_metadata`、`update_column_metadata`、`upsert_business_term`、`report_query_session`），返回 `INVALID_PARAMETER`（`CM001`）。

### MCP 端点鉴权（破坏性变更）

- `POST /{code}/mcp` 只接受该服务自己的服务密钥（`Authorization: Bearer mcp_…`）。用户登录令牌和用户 API Key（`sk_…`）在这个端点一律返回 401；它们调用 `/v1/**` 不受影响。
- 每个服务一把密钥，新建服务时自动生成；升级时迁移 V15 给已有服务各补一把。服务编辑者在服务详情「接入 → 服务密钥」查看、复制或重新生成，重新生成后旧密钥立即失效。
- 升级后所有 MCP 客户端都要换成服务密钥。客户端配置里的环境变量按服务命名：`DATAGROUP_MCP_KEY_<服务代码大写，- 换成 _>`；`datagroup-verify.py` 默认读这个变量，也可用 `--token-env` 指定。
- 未知服务代码和密钥错误都返回 401，不再区分 404，没有密钥无法探测服务代码是否存在。
- 服务密钥不代表任何用户。凡是按调用人身份决定的数据限制或模板，用服务密钥调用时一律返回工具错误 `USER_IDENTITY_REQUIRED`（类别 `PERMISSION_DENIED`），既不放开限制，也不按空值执行：
  - 设置了权限维度的指标：`query_metric` 报错，消息写明指标代码和权限维度。
  - 表上启用的行级策略条件引用了 `_attr.*` 或 `_user.*`：查询该表时报错，消息写明表名。条件只用常量、`_now`、`_date` 的策略照常生效。
  - 自定义 SQL 工具、SQL 模板指标或提示词的模板引用了 `{{_user.*}}`：执行前报错，消息写明工具、指标或提示词的名称；提示词以 JSON-RPC 错误返回。`{{_now}}`、`{{_date}}` 不受影响。
- 需要按人区分数据时，改由登录后的入口（问数、调试台、工具测试）调用，或把「谁」做成工具的必填参数，见 `examples/family-finance`、`examples/couple-journal`。
- 审计日志中 MCP 端点调用的 `principal_type` 为 `SERVICE_KEY`，`principal_id` 为服务 id。

### 来源地址与反向代理（破坏性变更）

- `server.forward-headers-strategy` 固定为 `none`：通过环境变量把 `SERVER_FORWARD_HEADERS_STRATEGY` 设置为 `none` 以外的任何值时，应用拒绝启动并提示改用新配置。
- 新增 `DATI_TRUSTED_PROXIES`（逗号分隔 IP 或 CIDR，默认空）。只有直连地址在名单内时，应用才从右往左读取 `X-Forwarded-For`（多个同名请求头先合并）中第一个不在名单内的地址作为客户端地址；转发头里的地址非法时回退到直连地址，`DATI_TRUSTED_PROXIES` 配置本身非法时应用启动失败并指出出错的条目。`X-Forwarded-For` 由客户端填写，未登记代理时伪造它不影响日志、审计和 IP 白名单。
- MCP 来源 IP 白名单改为比对解析后的客户端地址。经反向代理部署且配置了白名单的环境，必须把代理地址（或网段）填入 `DATI_TRUSTED_PROXIES`，否则白名单看到的是代理地址并拒绝全部请求；同时应把应用端口限制为本机可连（例如 `XIAOAI_PORT=127.0.0.1:8085`），并让代理用 `$remote_addr` 覆盖 `X-Forwarded-For`。
- 调用日志、问答日志和 MCP 审计日志新增连接对端地址 `peer_ip`；`mcp_audit_log` 同时保存解析后的客户端地址 `client_ip`。`GET /v1/mcp-services/{id}/audit-logs` 的响应新增可选字段 `client_ip`、`peer_ip`（`McpAuditEvent`）。问答日志到期脱敏时同时清空 `peer_ip`。

### 日志写入与客户端信息

- 调用日志、问答日志和审计日志的文本字段按列宽截断并去掉空字符；单条记录字段过长不再导致整批写入失败。
- 数据库不可用或内存队列已满时，调用日志和审计日志写入本地 JSON Lines 文件（`dati.mcp.log-spool-dir`，环境变量 `MCP_LOG_SPOOL_DIR`，默认 `db/log-spool`，Compose 部署位于 `dati_data` 卷的 `/app/db/log-spool`），恢复后自动补写；记录编号在入队时生成，重复补写不产生重复行。因行自身问题写入失败的记录单独写入 `<stream>.rejected.jsonl` 并记录错误；保留期清理同时删除过期的 rejected 文件。问答日志随工具调用在事务内同步写入，不走队列，也不落盘：数据库不可用时这次调用本身失败。
- 客户端名称不再按空格截断（`Claude Code` 等完整记录），客户端版本单独存入 `client_version` 列。调用日志和问答日志的响应新增可选字段 `client_version`，页面增加「版本」列。

### REST API（/v1）

- 新增 `GET /v1/mcp-services/{id}/access`、`POST /v1/mcp-services/{id}/access/key/rotate`、`PUT /v1/mcp-services/{id}/access/policy`，均要求服务的编辑权限。`McpServiceVO` 不含密钥。
- 新增语义包：`GET /v1/data-sources/{id}/semantic-package` 下载数据源的语义资产（需要数据源的编辑权限），`POST /v1/semantic-packages/preview` 预览导入，`POST /v1/semantic-packages/apply` 按预览的 `token` 导入到新数据源或已有数据源（已有数据源需要编辑权限）。语义包格式为 `xiaoai.semantic-package` 版本 1，不含数据库地址和用户名、密码、服务密钥和 IP 白名单，启用了行级规则的表不导出字段取值；导入到新数据源时连接信息由管理员填写，见 `docs/architecture/semantic.md`「语义包」。新增错误码 `SM039`（语义包内容不完整）、`SM040`（不是语义包）、`SM041`（版本过新）、`SM042`（预览后目标已变化，409）、`DS023`（已连上目标但读取表结构超时，504）。**删除字段**：`SemanticPackageDataSource` 去掉 `jdbc_url`、`username`（语义包不再携带连接信息）。
- 新增错误码 `DS024`（400，连接参数不允许），见「数据源连接参数」。
- 日志接口的可选新增字段：`McpInvocationLogVO`、`McpQaLogVO` 新增 `client_version`（`client_app` 已在 0.14.0 之后的本版加入）；`McpAuditEvent` 新增 `client_ip`、`peer_ip`。除上述字段与语义包删除的两个字段外，相对 `8a756d3f`（8087 当前版本）没有路径、HTTP 方法或 operationId 增减，已有字段的必填性不变。

### 元数据库迁移

- V14：`mcp_service` 加 `access_key`（加密存储）、`access_key_rotated_at`、`access_key_rotated_by`、`ip_allowlist`、`call_timeout_seconds` 五列。
- V15（Java 迁移）：为已有服务生成并加密写入密钥；依赖 `DATI_ENCRYPTION_KEY`（或 `DATI_ENCRYPTION_KEY_FILE`）能解密已有凭据。
- V16：新增 `mcp_qa_log` 表，`mcp_invocation_log` 加 `client_app`；PostgreSQL 更新工具类型 CHECK 约束以接受 `REPORT_QUERY_SESSION`。
- V17：`mcp_qa_log` 加分诊与来源相关列，把已有未解决问题的 `triage_status` 设为 `OPEN`；新增 `semantic_change_fact` 表与索引。
- V18：`mcp_invocation_log`、`mcp_qa_log` 加 `peer_ip`、`client_version`；`mcp_audit_log` 加 `client_ip`、`peer_ip`；`mcp_invocation_log.tool_name` 与 `mcp_usage_daily_stat.tool_name` 由 `varchar(64)` 加宽到 `varchar(128)`。只加可空列和加宽列，不删列、不改名。
- 8087 元数据库当前在 V17（V17 于 2026-12-22 应用，全部 `success=true`）；本次发布新增 V18，8087 从 V17 升到 V18。从 `v0.14.0` tag（PostgreSQL 编号至 V10）升级会依次经过 V11–V18，V14–V18 见上。

### 升级前必须做的事

- 写入加密密钥：在部署环境本地把 `DATI_ENCRYPTION_KEY` 设为当前 `JWT_SECRET` 的原值，不要同时更换 `JWT_SECRET`，也不要把值打印到日志或终端。缺少它时 Compose 直接校验失败，或应用在 Flyway 迁移前拒绝启动。升级稳定后才可更换 `JWT_SECRET`；用过公开示例 `JWT_SECRET` 的旧部署例外，升级时就要更换，见「启动配置与密钥」最后一条。Docker Compose 写入 `.env`；Windows 部署包由升级脚本保留或迁移到 `config\.encryption-key`，无需手工填写。
- 空库名检查：在元数据库执行 `upgrade-rollback-runbook.md`「升级前检查：空库名或带首尾空白的表」中的查询。有结果时先补齐 `table_info.table_schema`（以及指标的 `fact_schema`、`dimension_mappings`），重跑校验用例并重新发布受影响的服务，再升级。8087 当前查询结果为 0 行（2026-12-25 只读核对）。
- 连接参数核对：确认现有数据源 JDBC URL 的参数都在放行清单内，见「数据源连接参数」。8087 三个数据源的参数均在清单内。
- 反向代理环境：经反向代理访问且配置了 MCP 来源 IP 白名单的环境，把代理地址或网段写入 `DATI_TRUSTED_PROXIES`，确认 `SERVER_FORWARD_HEADERS_STRATEGY` 未设置或为 `none`，并把应用端口限制为本机可连、由代理用 `$remote_addr` 覆盖 `X-Forwarded-For`。8087 没有使用反向代理。
- 公开示例密钥：用过公开示例 `JWT_SECRET` 的旧部署，按「启动配置与密钥」最后一条同时更换 `JWT_SECRET` 和加密密钥，再重新填写数据源密码、轮换服务密钥；不能只把旧的公开值留在 `DATI_ENCRYPTION_KEY` 里当作完成升级。

## v0.13.0 → v0.14.0

对比基线：上一发布版 `v0.13.0`（commit `f4961606`）与候选版 `0.14.0`。证据：`v0.13.0` 的 `docs/api/openapi.json` 与候选构建实际输出的 `/v3/api-docs` 逐项对比（候选快照与构建输出除版本号外一致）；MCP 工具定义对比 `McpToolType`。

### REST API（/v1）

- 操作数 159 → 171，路径数 110 → 116，新增 12 个操作，无路径或 HTTP 方法删除，无 schema 删除，已有字段没有变成必填。
- 新增能力：行级权限（`/v1/data-sources/{dataSourceId}/row-policies`，含预览）、用户属性（`/v1/user-attribute-defs`、`/v1/users/{userId}/attributes`）、用户列表（`GET /v1/users`）。
- 新增的可选响应字段：`McpAuditEvent.arguments`/`error_message`、`McpServiceVO.active_version_id`、`QueryResult.evidence`、`QueryReference.subject_id`、`MetricInfo.description`、`AssistantTrace.completion`；`RollbackRequest` 新增可选 `target_snapshot_id`。
- 枚举扩展：`tool_type` 新增 `SEARCH_OBJECTS`，网络接口 `kind` 新增 `LINK_LOCAL`、`PUBLIC`。按固定枚举解析这两个字段的客户端需要接受新值。
- **删除字段**：`AssistantSettingsRequest`/`AssistantSettingsVO` 去掉 `max_rounds`（对应迁移 V9 删除 `assistant_settings.max_rounds` 列）。请求里继续带这个字段会被忽略，读取它的客户端会拿不到值。

### MCP 工具面

- 新增预置工具 `search_objects`：检索 MySQL 数据源中一个 schema 的表、视图、存储过程、函数、触发器、事件，可返回完整建表或过程定义。可检索的 schema 限于整库范围覆盖的库和范围内各表所在的库；表和视图只返回范围内的表，触发器只返回属于范围内表的触发器；范围内 schema 的存储过程、函数和事件及完整定义可见（正文引用范围外的表时不解析、不隐藏）。默认关闭，需要在服务里逐个开启，所以已发布服务的 `tools/list` 不会因升级而变化。
- `execute_query_batch` 新增可选参数 `params`，`params[i]` 是第 i 条语句的绑定值；不传时行为与 0.14.0 之前相同。
- 其余工具名称和参数不变；`search_semantics`、`query_metric`、`inspect_metric` 的工具说明补充了结果字段的解释，`inspect_metric` 增加 `readOnlyHint` 注解。
- 配置了行级权限策略的数据源，MCP 查询结果会按策略过滤；未配置时结果不变。

### 元数据库迁移

- V7：`mcp_audit_log` 加 `arguments`、`error_message` 两列。
- V8：新增行级权限和用户属性相关的 5 张表。
- V9：删除 `assistant_settings.max_rounds` 列。这是本版唯一的非加法迁移，升级后旧版 JAR 无法直接连接已迁移的库，回滚必须按手册从升级前备份恢复。
- V10（仅 PostgreSQL）：放宽 `tool_type` 的 CHECK 约束以接受 `SEARCH_OBJECTS`。

## v0.12.0 → v0.13.0

对比基线：上一发布版 `v0.12.0`（commit `18d5431f`）与候选版 `0.13.0`（本 PR 构建）。证据：两版 `docs/api/openapi.json` 全量路径/方法/schema 对比；MCP 运行时 `tools/list`/`tools/call` 实测以 `48c135f0` 为旧版基线（issue #116 指定的起点，晚于 v0.12.0 tag，已含 #103 的治理工具内部化，见 `0.13.0-record.md`）。

### REST API（/v1）

- 路径数 83 → 107，**纯新增**：无路径删除、无 HTTP 方法变更、无 schema 删除。
- 新增能力：本体（concepts / concept-relations）、发布预检（publish-check）、MCP playground、审计日志（audit-logs）、数据授权（data-grants）、网络访问设置（network-access）、指标 join-plan、GitOps/dbt 导入导出等。
- 结论：v0.12.0 客户端的全部既有调用在 0.13.0 保持不变；新字段均为可选。

### MCP 工具面

- `update_table_metadata`、`update_column_metadata`、`upsert_business_term` 已转为**内部治理工具**：不再出现在 `tools/list`，`tools/call` 直接调用返回 `Unknown tool`（`McpToolType.isGovernanceOnly()`，由 #103 引入）。
- v0.12.0 的 `tools/list` 曾公开这 3 个工具；从包含 #103 的版本起对外隐藏。**依赖这 3 个工具的外部客户端需改用平台管理端或管理 API 完成元数据治理。**
- 其余 prebuilt 工具（`search_tables_and_terms`/`get_table_schema`/`list_tables_and_terms`/`execute_sql` 及语义指标工具 `search_semantics`/`query_metric`/`inspect_metric`）名称、参数与返回结构不变；同一已发布快照在 `48c135f0` 与 0.13.0 上的 `tools/list` 逐字一致。v0.12.0 tag（`18d5431f`）的代码没有 `isGovernanceOnly`，其 `tools/list` 会比 `48c135f0` 多出上条 3 个治理工具；从 v0.12.0 直接升级的客户端同样按上条处理（v0.12.0 tag 与候选版之间未做逐版本 MCP 实测，以本说明与 `0.13.0-record.md` 的实测基线为准）。
- `tools/call` 响应为纯增量：0.13.0 的 `SEMANTIC_CATALOG` 新增可选 `ontology` 字段（概念图，Ontology PR 2），旧客户端忽略未知字段即可，无需改造。

### 验收用例同步

- `e2e-tests/test-cases/mcp-endpoint.md` 已更新：TC-END-002/012 断言治理 3 工具不出现在公开列表，TC-END-013 改为断言 `tools/call` 按未知工具拒绝。
