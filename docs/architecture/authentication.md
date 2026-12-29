# 认证架构（Authentication Architecture）

本文档概述 XIAOAI 认证框架的设计理念、核心组件、登录与改密规则及扩展机制。授权规则见 [permission.md](permission.md)。

## 设计理念

- **可插拔认证**：通过 `AuthenticationProvider` 接口支持多种认证方式并存，默认提供本地账号密码登录和用户 API Key 认证。
- **Provider 自治**：每个 Provider 封装自己的凭证提取与验证；通用层（`AuthInterceptor`、`AuthenticationService`）不感知具体实现细节。
- **轻量无状态**：不引入 Spring Security，网页登录使用 JWT；用户状态、角色和凭证版本在每次请求时从数据库读取。
- **身份与授权分离**：`auth` 模块解决"你是谁"（账号、登录、角色、状态、组成员关系），"你能做什么"由 `permission` 模块负责（见 [permission.md](permission.md)）。
- **没有自行创建账号的入口**：账号由管理员在「人员与权限」中逐个新建、通过 Excel 批量导入，或由首次启动引导创建；所有登录身份都在 `users` 表中，没有匿名或临时身份。

## 核心组件

| 组件 | 职责 | 位置 |
|------|------|------|
| `AuthInterceptor` | 维护认证入口：依次尝试 Provider、写入 `RequestContext`、执行 `@OpenToUsers` 放行与须改密门禁；未认证、无效凭证、须改密、越权分别返回对应错误码 | `config/Interceptor/` |
| `AuthenticationProvider` | 认证提供者接口（匹配请求 + 验证 + 登录） | `auth/authentication/` |
| `LocalAuthenticationProvider` | 默认实现：从 `Authorization: Bearer <JWT>` 验证登录令牌；按 `type=local` 处理账号密码登录；每次请求按用户编号查库，校验启用状态与凭证版本 | `ext/auth-local/.../authentication/` |
| `JwtTokenHelper` | JWT 签发与校验：只携带用户编号与凭证版本（`ver`）；拒绝缺少 `sub`/`ver`、`exp` 或签发时间在未来的令牌 | `ext/auth-local/.../domain/service/` |
| `LoginAttemptService` | 失败登录计数、账号锁定与登录日志；每次记录在独立事务中先提交 | `ext/auth-local/.../domain/service/` |
| `AdminBootstrap` | 管理员引导：库里没有管理员时创建首个管理员或提升配置名单中的既有账号 | `ext/auth-local/.../domain/service/` |
| `AuthenticationService` | 登录门面：按 type 路由到对应 Provider | `auth/domain/service/` |
| `UserAccountService` | 账号管理与本人改密（列表、新建、修改、停用启用、重置密码、改密） | `ext/auth-local/.../domain/service/` |
| `UserService` | 用户查询：批量取用户、统计账号数、按登录名/姓名搜索启用账号 | `auth/domain/service/` |
| `UserGroupService` | 组成员解析：`groupIdsOf(userId)` 返回 `{ALL_USERS}` 加真实用户组，每次查库 | `auth/domain/service/` |
| `ApiKeyAuthenticationProvider` | 认证用户 API Key（`Authorization: Bearer sk_...`）；`@Order(HIGHEST_PRECEDENCE)` 保证在 JWT Provider 之前被询问（JWT Provider 会认领任意 Bearer 头） | `ext/auth-apikey/.../authentication/` |
| `ApiKeyService` | API Key 领域服务：生成/掩码/列表/删除/过期校验；监听凭证撤销事件删除密钥 | `ext/auth-apikey/.../domain/service/` |
| `ApiKeyRepository` / `ApiKeyPO` | API Key 持久化（`key_hash` 唯一索引） | `auth-apikey/.../repository/` |
| `UserPO` | 用户持久化对象（表 `users`，含角色、状态、凭证版本、须改密标记、失败计数与锁定时间） | `auth/repository/po/` |
| `ClientAddressResolver` | 解析客户端地址与连接对端地址（受信代理由 `DATI_TRUSTED_PROXIES` 决定） | `base/` |

## 登录流程

```
POST /v1/auth/login  {type: "local", name, password}
    │
    ▼
AuthController ──→ AuthenticationService.login()
                         │
                         ▼
              查找 supports("local") 的 LocalAuthenticationProvider
                         │
                         ▼
   登录名规范化（trim + 小写）→ 查 users
                         │
                         ├─ 账号不存在 → dummy 哈希比对 → 记 UNKNOWN_USER → 401 AUTH001
                         ├─ 已锁定 → 记 LOCKED → 401 AUTH001
                         ├─ 密码错误 → 记 BAD_PASSWORD（原子加失败计数，到阈值锁定）→ 401 AUTH001
                         ├─ 账号已停用 → 记 DISABLED → 401 AUTH001
                         └─ 成功 → 记 SUCCESS（清零失败计数与锁定）→ 签发 JWT（sub=userId, ver=credentialVersion）
```

- 登录名和密码错误、账号不存在、已锁定、已停用对外都返回 401 `AUTH001`，响应内容相同；账号不存在时也执行一次 BCrypt 比对以抹平响应时间差。
- 每次登录尝试写一条登录日志（`login_log`），结果取 `SUCCESS`、`BAD_PASSWORD`、`UNKNOWN_USER`、`LOCKED`、`DISABLED`；同时记录客户端地址、连接对端地址与 User-Agent。`GET /v1/login-logs` 按时间倒序分页查询，支持 `keyword`、`result`、`from`、`to`；日志保留天数 `dati.auth.login-log.retention-days` 默认 190 天，每日清理。
- 账号可以被停用但不能删除，停用通过 `PUT /v1/users/{id}/status`。不能停用自己、不能修改自己的角色，也不能让系统没有启用的管理员，违反时返回 409 `AUTH012`。

### 锁定规则

- 连续输错密码 5 次锁定 15 分钟（`dati.auth.login-lock.max-failed-attempts` 默认 5，`duration-minutes` 默认 15）。第 5 次失败时清零本次计数并写入 `locked_until`；成功登录清零失败计数与锁定。
- 锁定期间即使密码正确也不能登录，返回内容与密码错误相同（401 `AUTH001`），登录日志结果记为 `LOCKED`，不延长锁定时间。
- 锁定只影响新的登录和本人改密：已登录的网页会话、有效的 `sk_` 密钥在锁定期间不受影响，继续按原身份使用。
- 锁定期间不能修改本人密码；本人改密时当前密码连续输错同样计入登录失败次数，达到阈值锁定账号。
- 管理员重置密码会清除锁定与失败计数，账号可以立即用新密码登录（并须改密）。

### 请求拦截流程

```
请求 /v1/...
    │
    ▼
AuthInterceptor.preHandle()
    │
    ├─ AuthenticationService.authenticate(request)
    │     ├─ 无凭证 → 401 AUTH009（WWW-Authenticate: Bearer）
    │     ├─ 凭证无效 / JWT 过期 / 用户已停用 / 凭证版本不匹配 / API Key 失效 → 401 AUTH002
    │     └─ 认证成功 → User（role 来自数据库）
    │
    ├─ 须改密的账号，且接口未标注 @OpenToUsers(whilePasswordChangeRequired = true)
    │        → 403 AUTH010
    │
    ├─ 非管理员，且接口未标注 @OpenToUsers
    │        → 403 PM001
    │
    ├─ 写入 RequestContext（用户、客户端调用信息）
    └─ 进入 Controller（afterCompletion / afterConcurrentHandlingStarted 清理上下文）
```

- `AuthInterceptor` 只注册在 `/v1/**`；`WebMvcConfig` 排除 `/v1/auth/login` 和 `/v1/public/**`（目前没有 `/v1/public` 路由）。发布的 MCP 端点 `/{code}/mcp` 不经过它，由服务密钥认证，见下文「MCP 服务密钥」。
- 顺序先判认证，再判须改密，最后判管理员与 `@OpenToUsers`；任何一步拒绝都不会把用户留在线程上。
- **认证失败响应**：`GlobalExceptionHandler` 统一序列化为 `{"code","message","timestamp"}` 并强制 `application/json`，即使客户端只接受 `text/event-stream` 也能拿到可解析的错误体。

| 场景 | HTTP | `code` | 响应头 |
|------|------|--------|--------|
| 未携带 `Authorization`（匿名访问受保护端点） | 401 | `AUTH009` | `WWW-Authenticate: Bearer` |
| 凭证非法 / 过期 / 用户已停用 / 凭证版本不符 / API Key 失效 | 401 | `AUTH002` | `WWW-Authenticate: Bearer` |
| 须先修改密码 | 403 | `AUTH010` | — |
| 普通用户访问未开放给普通用户的接口 | 403 | `PM001` | — |

### 登录名与密码规则

- **登录名（`users.name`）大小写不敏感**：新建、导入与登录都统一 `trim()` + `toLowerCase(Locale.ROOT)`，展示大小写交给 `display_name`。登录名最长 64 个字符，创建后不能修改；`POST /v1/users` 遇到已存在的登录名返回 400 `CM001`。
- **密码至少 8 个字符、按 UTF-8 不超过 72 个字节**（BCrypt 只取前 72 字节）。新建、导入、重置密码、本人改密共用同一条规则（`PasswordPolicy`），不符合返回 400 `CM001`。登录接口不做长度校验，避免既有弱口令账号无法登录。`display_name` 最长 64 个字符，`org` / `dept` 最长 1024 个字符。
- **新建与导入的账号首次登录须改密**：新建账号、批量导入的账号和重置密码后的账号置 `must_change_password=true`。登录本身可以成功拿到令牌，但除 `GET /v1/auth/me` 和 `PUT /v1/auth/password` 外，所有接口返回 403 `AUTH010`。改密成功后标记清零并返回新的令牌。部署引导创建的首个管理员默认不要求首次改密。
- **本人改密 `PUT /v1/auth/password`**：body 为 `current_password`、`new_password`，普通用户与管理员都可调用，带 `sk_` 密钥的身份也可以调用并拿到新的网页令牌。当前密码不正确返回 400 `AUTH011`（不是 401，避免前端当成掉线），并按登录失败规则计数、写 `BAD_PASSWORD` 登录日志；锁定期间返回 400 `AUTH011` 并记 `LOCKED` 登录日志，不改密码。修改成功使凭证版本加一，旧网页令牌立即失效，清空失败计数与锁定，写入 `CHANGE_PASSWORD` 审计，返回 `{token}`；不删除本人的 `sk_` 密钥。
- **管理员重置密码 `PUT /v1/users/{id}/password`**：body 为 `password`。重置使凭证版本加一（旧网页令牌失效）、解除锁定、清零失败计数、标记首次登录须改密，并在同一事务内删除该用户的全部 `sk_` 密钥；审计记录不包含密码与密钥。
- **停用的效果**：停用期间网页令牌和 `sk_` 密钥的每次请求都被拒绝（401 `AUTH002`），不能登录。停用不删除账号，也不主动清理令牌或密钥；重新启用后，尚未过期的令牌和密钥恢复可用。要让它们永久失效，使用管理员重置密码。
- 并发修改保护：改密更新语句只在凭证版本未变且账号未锁定时生效；更新命中 0 行时按行锁读取用户，已锁定则按锁定路径返回 `AUTH011` 并记 `LOCKED` 登录日志，否则返回 401 `AUTH002`。

### 管理员引导（ADMIN_USERS）

`ADMIN_USERS`（配置项 `auth.admin-users`，默认 `admin`，逗号分隔）和 `ADMIN_PASSWORD`（配置项 `auth.admin-password`，默认空）只在数据库里**没有管理员**时起作用。应用启动时由 `AdminBootstrap` 判断：

1. 库里已有任一 `role=ADMIN` 的账号：不做任何事；之后再修改 `ADMIN_USERS` 重启也不会改变任何人的角色。
2. 库里没有任何账号：取 `ADMIN_USERS` 的第一个登录名和 `ADMIN_PASSWORD` 创建首个管理员；`ADMIN_USERS` 为空或未设置 `ADMIN_PASSWORD` 时不创建。
3. 库里已有账号但没有管理员（旧库升级后首次启动）：把 `ADMIN_USERS` 中存在于库里的账号提升为管理员；一个都对不上或名单为空时应用启动失败并写明原因。

角色存在 `users.role`（`ADMIN` / `USER`），每次请求从数据库读取。修改角色通过 `PUT /v1/users/{id}`（管理员不能修改自己的角色），变更在下一次请求生效。

### API Key 认证

用户 API Key 用于程序化调用 `/v1/**` 接口（发布的 MCP 端点不接受用户 API Key），`sk_` 前缀用于与 JWT 区分。`LocalAuthenticationProvider.canAuthenticate` 会认领任意 `Bearer ` 头，`ApiKeyAuthenticationProvider` 通过 `@Order(Ordered.HIGHEST_PRECEDENCE)` 保证 `sk_` 请求先由它处理。

```
请求携带 Authorization: Bearer sk_...
    │
    ▼
ApiKeyAuthenticationProvider.canAuthenticate(request)
    │
    ├─ Header 以 "Bearer sk_" 开头 → 返回 true（认领请求）
    └─ 否则 → 返回 false（交给 JWT Provider）
            │
            ▼
ApiKeyAuthenticationProvider.authenticate(request)
    │
    ├─ SHA-256 哈希明文 Key → 查 api_key.key_hash；没查到或已过期 → 401 AUTH002
    ├─ 加载 Key 绑定的用户；用户不存在或已停用 → 401 AUTH002
    ├─ 更新 last_used_at，写入 RequestContext（apiKeyId 非空）
    └─ 进入 Controller（后续同样经过 @OpenToUsers 与须改密门禁）
```

**规则**：

- 每个登录的账号都可以为自己创建 API Key（普通用户可用 `@OpenToUsers` 放行）：`POST /v1/auth/api-keys`（`name`、`expires_in_days` 为 7/30/90/180/365 或 null）、`GET /v1/auth/api-keys`、`DELETE /v1/auth/api-keys/{id}`；只能查看和删除自己的密钥，操作他人密钥返回 403 `AUTH005`，非法过期天数返回 400 `AUTH006`。
- 明文 Key 仅在创建时返回一次，库中只存 SHA-256 哈希与掩码（如 `sk_ab12***cd34`）。未授权（无对应 `users` 记录）的创建请求返回 403 `AUTH008`。
- 管理员重置密码会删除该用户的全部 `sk_` 密钥；本人改密不删密钥。停用账号的密钥在停用期间返回 401，重新启用后未过期的密钥恢复可用。
- API Key 无登录流程（`login()` 不支持），也不参与 `AuthenticationService` 的 type 路由。

### MCP 服务密钥

外部 Agent 调用发布的 MCP 端点 `POST /{code}/mcp` 时，唯一接受的凭证是该服务自己的访问密钥：`Authorization: Bearer mcp_...`。用户 JWT 和用户 API Key（`sk_`）在这里一律返回 401，且不会进入工具执行。

- 密钥格式为 `mcp_` 加 32 字节随机数的 base64url（无填充），创建服务时自动生成；管理员可在 `/v1/mcp-services/{id}/access` 查看，或通过 `POST .../access/key/rotate` 重置，旧密钥立即失效。
- 库中 `mcp_service.access_key` 用 `EncryptionUtils`（AES-GCM，`enc:v1:` 前缀）加密保存；比对时解密后用 `MessageDigest.isEqual` 做常量时间比较。
- 认证在 `McpEndpointService` 中完成：按 code 查服务，密钥缺失、不是 `Bearer ` 格式或不匹配都返回 401（带 `WWW-Authenticate: Bearer`，响应体为 JSON-RPC 错误）；code 不存在同样返回 401。之后才判断 DRAFT（404）、DISABLED（503）、IP 白名单（403）和 Origin、`MCP-Protocol-Version`。
- 请求上下文中不设置用户，工具按服务的数据范围执行。分发期间 `RequestContext` 带「服务密钥调用」标记（`markServiceKeyCall()`，分发结束在 `finally` 中清除；缓存后台刷新会把整个请求上下文带到刷新线程）。凡是依赖调用人身份的数据限制或模板，在带标记时一律报工具错误 `USER_IDENTITY_REQUIRED`：设置了权限维度的指标、行策略条件引用 `_attr.*` 或 `_user.*` 的表、模板引用 `{{_user.*}}` 的自定义 SQL 工具、SQL 模板指标和提示词。不依赖身份的行策略照常生效。
- **协议层的权限不足**：工具执行或分发中抛出 `PERMISSION_DENIED`（`PM001`，例如既非服务密钥又没有用户身份）时，`tools/call` 返回工具错误 `PERMISSION_DENIED`（`isError=true`，文本 `No permission to access this resource`，结果 `_meta` 带 `datagroup/errorCode=PERMISSION_DENIED`）；其它方法返回 JSON-RPC 错误 `-32600`，`data` 为 `{"datagroup/errorCode":"PERMISSION_DENIED"}`，消息为固定文案，不回显异常原文。提示词模板引用 `{{_user.*}}` 等工具错误也沿用 `-32600` 加 `data.datagroup/errorCode` 的约定。客户端判定权限错误时以 `data.datagroup/errorCode` 为准，不要依赖 `-32600` 的语义。
- **审计主体**：`McpAuditTrail` 按 `RequestContext.isServiceKeyCall()` 区分身份。带服务密钥标记的调用记 `principal_type=SERVICE_KEY`、`principal_id=服务 ID`；没有用户也没有该标记的调用记 `UNAUTHENTICATED`、`principal_id=null`；网页令牌调用记 `USER_JWT`、`principal_id=用户 ID`；`sk_` 密钥调用记 `API_KEY`、`principal_id=密钥 ID`。调用日志的 `caller_id`、`caller_name` 在服务密钥调用时为空。

## 扩展机制

新增一种认证方式（如 OAuth2）只需三步：

1. 实现 `AuthenticationProvider` 接口
2. 注入 Spring 容器（`@Component`）
3. 客户端请求时携带对应凭证（如 `Authorization: Bearer <oauth2-token>`）

`AuthInterceptor` 和 `AuthenticationService` 无需改动。多个 Provider 都识别同一种 Header 时，按 Spring 注入顺序（可用 `@Order` 控制）第一个匹配且认领的 Provider 处理；认证失败直接 401，不会落到下一个 Provider。建议通过额外特征区分（如 `X-Auth-Type: oauth2` 或 token 前缀）。

## 配置项

```yaml
auth:
  admin-users: ${ADMIN_USERS:admin}   # 仅在库内没有管理员时用于创建或提升，之后以库中角色为准
  admin-password: ${ADMIN_PASSWORD:}  # 空库首次启动创建首个管理员时的初始密码
  jwt:
    secret: ${JWT_SECRET}             # JWT 签名密钥（≥256 位）；dev profile 未设置时为每进程随机值，其余 profile 缺失即启动失败；历史示例值被拒绝
    expiration-seconds: 604800        # 网页令牌有效期，默认 7 天

dati:
  auth:
    login-lock:
      max-failed-attempts: 5          # 连续失败多少次锁定
      duration-minutes: 15            # 锁定分钟数
    login-log:
      retention-days: 190             # 登录日志保留天数
  network:
    trusted-proxies: ${DATI_TRUSTED_PROXIES:}  # 受信代理地址或网段，逗号分隔；为空时不采信 X-Forwarded-For
```

## API 端点

除 `POST /v1/auth/login` 外都需要认证；标「管理员」的接口要求 `role=ADMIN`（普通用户返回 403 `PM001`）。完整清单见 `docs/api/openapi.json`。

| 方法 | 路径 | 描述 | 认证要求 |
|------|------|------|----------|
| POST | `/v1/auth/login` | 账号密码登录（body：`type=local`、`name`、`password`） | 公开 |
| GET | `/v1/auth/me` | 当前登录用户：`id`、`name`、`display_name`、`role`、`password_change_required` | 已登录（含须改密账号） |
| PUT | `/v1/auth/password` | 本人改密，返回新令牌 | 已登录（含须改密账号） |
| GET/POST | `/v1/auth/api-keys` | 列出自己的 API Key（仅掩码）/ 创建 | 已登录 |
| DELETE | `/v1/auth/api-keys/{id}` | 删除自己的 API Key | 已登录 |
| GET | `/v1/users` | 账号分页列表，筛选 `keyword`、`role`、`status`、`group_id`、`org`、`dept`，以及 `unassigned_org`、`unassigned_dept`（为 `true` 时分别筛选未填写对应属性的账号，可与 `org` / `dept` 组合） | 管理员 |
| GET | `/v1/users/department-tree` | 返回全部账号按 `(org, dept)` 去重分桶的计数列表 `[{ org, dept, user_count }]`（未填写为 `null`，每个账号只属于一个桶，合计等于账号总数） | 管理员 |
| POST / PUT | `/v1/users`、`/v1/users/{id}` | 新建账号；修改姓名、角色、组织、部门、用户组（请求体没有登录名） | 管理员 |
| PUT | `/v1/users/{id}/status`、`/v1/users/{id}/password` | 停用/启用；重置密码 | 管理员 |
| GET | `/v1/users/search?keyword=` | 按登录名或姓名搜索**启用**账号（最小字段） | 管理员 |
| GET | `/v1/users/import/template`、POST `/v1/users/import/preview`、POST `/v1/users/import` | 下载导入模板、预检、批量导入（multipart 字段 `file`） | 管理员 |
| GET/POST | `/v1/user-groups` | 用户组列表与新建 | 管理员 |
| PUT/DELETE | `/v1/user-groups/{id}` | 改名/改说明；删除组同时删除成员与授权 | 管理员 |
| GET/POST/DELETE | `/v1/user-groups/{id}/members[/{userId}]` | 成员列表、批量添加、移除 | 管理员 |
| POST/DELETE | `/v1/acls/{type}/{resourceId}[/{principalType}/{principalId}]` | 主题授权 / 撤销（只接受 `SUBJECT`） | 管理员 |
| POST | `/v1/acls/batch` | 同一事务批量新增与收回某主体的主题授权（请求体与返回字段见 [permission.md](permission.md#接口)） | 管理员 |
| GET | `/v1/acls/{type}/{resourceId}`、`/v1/acls?principal_type=&principal_id=` | 主题的授权列表 / 某个主体的授权列表 | 管理员 |
| GET | `/v1/users/{userId}/subjects` | 该用户可问的主题及来源 | 管理员 |
| GET | `/v1/login-logs` | 登录日志分页查询 | 管理员 |
| GET | `/v1/admin-audit-logs` | 管理操作审计分页查询 | 管理员 |

## 错误码

| 错误码 | HTTP | 说明 |
|--------|------|------|
| `AUTH001` | 401 | 认证失败（登录名或密码错误、账号不存在、已锁定、已停用） |
| `AUTH002` | 401 | 登录凭证无效或过期（JWT 签名/声明不符、凭证版本已变化、用户已停用、API Key 失效） |
| `AUTH004` | 400 | 不支持的认证类型 |
| `AUTH005` | 403 | 不能操作其他用户的 API Key |
| `AUTH006` | 400 | `expires_in_days` 必须是 7/30/90/180/365 |
| `AUTH008` | 403 | 不能为不存在的账号创建 API Key |
| `AUTH009` | 401 | 未携带认证凭证（匿名访问受保护端点） |
| `AUTH010` | 403 | 须先修改密码才能使用该功能 |
| `AUTH011` | 400 | 本人改密时当前密码不正确（或账号处于锁定） |
| `AUTH012` | 409 | 不能停用自己、修改自己的角色，或让系统没有启用的管理员 |
| `AUTH013` | 409 | 导入文件有错误行，整批未创建账号 |

## 前端架构

- 登录页 `frontend/src/pages/login.vue` 调用 `POST /v1/auth/login` 并把令牌存入本地存储；`frontend/src/api/http.ts` 的拦截器自动携带 `Authorization: Bearer <token>`，收到 401 时清除登录状态并跳转登录页（登录接口自身的 401 作为业务错误提示，不跳转）。
- `frontend/src/stores/auth.ts` 调用 `GET /v1/auth/me` 获取当前用户；`frontend/src/plugins/route-guard.ts` 判断路由权限：未登录去登录页；已登录访问登录页转首页（须改密账号转到改密页）；已登录但用户信息尚未返回时等待接口结果；须改密的账号跳转到改密页（该页保持登录页的最小外壳，不套后台布局）；不须改密的已登录用户访问改密页转到「我的账号」（`/settings/account`）；普通用户访问管理页回到首页。
- 登录后若 `password_change_required=true`，只能调用 `GET /v1/auth/me` 与 `PUT /v1/auth/password`；改密成功后保存接口返回的新令牌并进入工作台。改密页提交进行中禁用「退出登录」按钮；提交返回前会话已结束的不保存新令牌。
- `frontend/src/api/http.ts` 的响应拦截器遇到任意接口返回的 403 `AUTH010` 时把错误标记为已处理（不再弹调用方的失败提示）并整页跳转到 `/change-password`，由路由守卫按 `/v1/auth/me` 的结果显示改密页；同一浏览器另一个标签页登录了须改密账号时靠这条规则把当前页带回改密页。
- 角色只来自 `/v1/auth/me` 的 `role`，前端不再发送逐资源权限探测请求。已登录的页面在账号被停用或重置密码后，下一次请求收到 401 并退回登录页。
- 账号、密码、人员管理与 API 密钥的使用规则见用户指南 [账号与密码](../user-guide/account.md)。人员与权限、主题的「成员与权限」、我的账号与改密页等页面的操作步骤见其中的[人员与权限：人员](../user-guide/account.md#人员与权限人员)、[人员与权限：用户组](../user-guide/account.md#人员与权限用户组)、[人员与权限：登录日志与变更记录](../user-guide/account.md#人员与权限登录日志与变更记录)、[给业务主题授权：成员与权限](../user-guide/account.md#给业务主题授权成员与权限)和[我的账号与修改密码](../user-guide/account.md#我的账号与修改密码)各节，普通用户可见页面见[普通用户看到什么](../user-guide/account.md#普通用户看到什么)。

## 参考

- 授权架构：[permission.md](permission.md)
- 行级权限：[row-permission.md](row-permission.md)
- 部署与升级：[upgrade-rollback-runbook.md](../releases/upgrade-rollback-runbook.md)
- 后端代码位置：`backend/core/src/main/java/com/dati/auth/`、`backend/ext/auth-local/src/main/java/com/dati/auth/`、`backend/ext/auth-apikey/src/main/java/com/dati/auth/`
