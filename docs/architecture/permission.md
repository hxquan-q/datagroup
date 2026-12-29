# 授权架构（Permission Architecture）

本文档概述 XIAOAI 授权（Authorization）体系的设计理念、核心模型、判定链路与接口约定。与 [authentication.md](authentication.md)（身份认证，解决"你是谁"）互补，本文解决"你能做什么"。

## 设计理念

- **两种角色，按主题授权**：账号只有管理员（`ADMIN`）和普通用户（`USER`）。管理员可以配置平台和查看全部内容；普通用户只能看到并问数被授予「可问数」的业务主题。
- **角色以数据库为准**：角色存在 `users.role`，每次请求由认证层重新查库组装 `User`，不缓存；降级或停用在下一次请求生效。`ADMIN_USERS` 只在库里没有管理员时用于创建或提升管理员，之后修改配置不影响角色。
- **「可问数」就是 `SUBJECT` 的 `VIEW` 授权**：沿用现有 ACL 表与枚举，不新增权限值。`EDIT` 仍覆盖 `VIEW`（`Permission.covers`），其他环境里遗留的 `EDIT` 行自动等同可问数。
- **创建者不带来权限**：资源创建者（`created_by`）不再拥有任何隐式权限，列表和详情不再按创建者放行。
- **管理操作默认只对管理员开放**：`AuthInterceptor` 默认拒绝普通用户访问未标注 `@OpenToUsers` 的接口，新增接口漏标时默认关闭。普通用户可调用的接口清单见「普通用户可调用的接口」。
- **资源管理与本人操作分开校验**：数据源、主题、MCP 服务等资源的管理写操作仅限管理员。普通用户可以修改本人密码、管理本人 API 密钥和问数会话、提交反馈。接口开放后仍按当前用户校验数据归属，涉及主题或服务时还要检查资源权限。
- **列表按可见范围过滤**：普通用户的主题和 MCP 服务列表省略无权记录。访问无权主题的详情或仅限管理员的接口返回 403 `PM001`。
- **用户组与「全员」**：授权主体可以是用户、用户组或内置的「全员」组（`ALL_USERS`）。组成员关系每次查询读取数据库，加入组、移出组、撤销授权均在下一次请求生效。

## 核心模型

| 模型 | 取值 | 说明 |
|------|------|------|
| `UserRole` | `ADMIN` / `USER` | 账号角色，存 `users.role`，默认 `USER` |
| `UserStatus` | `ACTIVE` / `DISABLED` | 账号状态；停用的账号在网页令牌与 `sk_` 密钥的每次请求都被拒绝，已有会话和密钥不主动清理，重新启用后未过期的凭证恢复可用 |
| `ResourceType` | `DATA_SOURCE` / `SUBJECT` / `MCP_SERVICE` | 资源类型；第一期只对 `SUBJECT` 授权 |
| `PrincipalType` | `USER` / `GROUP` | 授权主体；`GROUP` 的 `principal_id` 为用户组 UUID 或内置组 `ALL_USERS` |
| `Permission` | `VIEW` / `EDIT` | 级别制：`covers(required)` 按 ordinal 判断，`EDIT` 覆盖 `VIEW`；授权接口固定写入 `VIEW` |
| `ResourceAcl` | — | ACL 领域模型（继承 `BaseResource`） |
| `UserGroupService.ALL_USERS` | `"ALL_USERS"` | 内置全员组 id，不是 `user_group` 中的行，每个已认证用户隐式属于它 |

**ACL 表（`resource_acl`）**：四元组唯一约束 `(resource_type, resource_id, principal_type, principal_id)`，同一主体对同一主题只有一条授权记录；重复授权幂等覆盖，权限固定为 `VIEW`，同时刷新授权人和授权时间。

**用户属性**：组织（`org`，一级组织）和部门（`dept`，二级部门）保存为预置的用户属性，账号接口的 `org` / `dept` 字段与后端用户属性接口（`/v1/user-attribute-defs`、`/v1/users/{userId}/attributes`）读写同一份数据；这两个属性定义不能删除，仍作为 `_attr` 行级策略的属性来源。「人员与权限」页没有单独的用户属性定义入口，但左侧「组织与部门」树按 `org` / `dept` 分级筛选账号，账号新建与编辑表单也可选择已有值或输入新名称。

## 核心组件

| 组件 | 职责 | 位置 |
|------|------|------|
| `AuthInterceptor` | 认证、**默认仅管理员**的访问控制、须改密门禁与 `RequestContext` 写入；按 `@OpenToUsers` 放行普通用户接口 | `config/Interceptor/` |
| `PermissionService` | 判定门面：管理员短路；主题可问数；MCP 服务按线上快照判断；`requireAdmin`、`requireDataSource`、`requireSubject`、`requireMcpService`、`requireTable` | `permission/domain/service/` |
| `PermissionChecker` | 单项授权判定 SPI。主题、表和 MCP 服务的单项检查通过 `can` 判断用户对具体主题的 `VIEW` 权限 | `permission/domain/service/` |
| `DataGrantService` | 管理指标权限维度的数据授权，新增或删除授权后清除指标结果缓存 | `permission/domain/service/` |
| `AclPermissionChecker` | 默认实现：用户个体行 → 用户所在组行（`ALL_USERS` 加真实用户组），`anyMatch(covers)` | `permission/domain/service/` |
| `AclService` | 主题授权管理：grant / revoke / 批量授权与收回（`batchGrants`）/ list / 按主体查询 / 按用户列可问主题；只接受 `SUBJECT`，均要求管理员 | `permission/domain/service/` |
| `UserGroupService` | 组成员解析（身份侧）：`groupIdsOf(userId)` 返回 `{ALL_USERS}` 加该用户所在组，每次查库 | `auth/domain/service/` |
| `UserGroupAdminService` | 用户组与成员的增删改查；内置「全员」组不能改名、删除或增减成员 | `auth/domain/service/` |
| `UserAccountService` | 账号列表、新建、修改、停用启用、重置密码与本人改密 | `ext/auth-local/.../domain/service/` |
| `ResourceAclDAO` | ACL 持久化 | `permission/repository/dao/` |
| `AclController` | REST：`/v1/acls` | `permission/server/controller/` |
| `UserGroupController` | REST：`/v1/user-groups` | `auth/server/controller/` |

## 权限判定链路

### 单条规则（PermissionService.can）

```
can(principal, type, resourceId, permission)
    │
    ├─ 1. principal 是管理员 → true
    │
    ├─ 2. principal 为空 → false
    │
    └─ 3. 按资源类型：
          SUBJECT     → permission == VIEW 且 checker.can(userId, SUBJECT, subjectId, VIEW)
          MCP_SERVICE → permission == VIEW 且线上快照里至少有一个用户可问的主题
          DATA_SOURCE → false（数据源只有管理员能访问）
```

- `requireDataSource`：管理员通过，其余 403 `PM001`。数据源的查看、测试连接、新建、修改、删除、表/列管理、列值抽取与保存、语义包导出全部要求管理员。
- `requireSubject(id/po, permission)`：管理员通过；普通用户只能以 `VIEW` 访问可问主题，即使传入 `EDIT` 也只在管理员身份下通过。
- `requireMcpService(id/po, permission)`：管理员通过；普通用户只有 `VIEW` 且线上快照里至少有一个可问主题时通过。**服务是否停用不参与权限判断**：停用服务仍然可读历史回答；服务状态只过滤服务列表（普通用户的开放列表只包含已发布服务）。
- `requireTable(tableId)`：管理员通过；普通用户的表属于任一可问主题时通过。用于表详情、字段列表和字段取值。

### ACL 判定（AclPermissionChecker）

```
can(userId, SUBJECT, subjectId, VIEW)
    │
    ├─ ① 查用户个体行（USER + userId）
    │    命中且 covers(VIEW) → true（短路）
    │
    └─ ② 解析组成员：groupIdsOf(userId) = {ALL_USERS, ...用户所在组}
         查组行（GROUP + principalId IN groupIds）
         anyMatch(covers(VIEW)) → true / false
```

单项判定通过 `userId` 指定用户，`AclPermissionChecker` 在内部解析用户和组两种授权主体。组授权和成员关系不缓存，授权变化或成员变化在下一次请求生效。主题与 MCP 服务的列表查询直接读取本地 ACL，见「列表过滤」。

### 普通用户可调用的接口

`AuthInterceptor` 对 `/v1/**` 先认证，再检查 `@OpenToUsers`：接口没有该注解时，非管理员返回 403 `PM001`；有该注解时普通用户可调用。未登录返回 401 `AUTH009`，携带无效凭证返回 401 `AUTH002`，须改密的账号只能访问 `GET /v1/auth/me` 与 `PUT /v1/auth/password`，其余返回 403 `AUTH010`。登录接口 `POST /v1/auth/login` 公开，不经过认证。

普通用户可调用的接口共 37 个（含 `PUT /v1/auth/password`）：

```text
登录后可读取（5）
GET /v1/auth/me                          GET /v1/system/config
GET /v1/assistant/capabilities           GET /v1/subjects（只返回可问主题）
GET /v1/mcp-services（只返回含可问主题的已发布服务）
GET /v1/mcp-services/{id}/personal（返回当前用户可查询的主题、个人接入地址和连接）
DELETE /v1/mcp-services/{id}/personal/connections/{connectionId}（撤销本人连接）

本人操作（14）
PUT /v1/auth/password
GET|POST /v1/auth/api-keys               DELETE /v1/auth/api-keys/{id}
GET|POST /v1/assistant/sessions          GET|PATCH|DELETE /v1/assistant/sessions/{id}
PUT /v1/assistant/messages/{id}/feedback POST /v1/assistant/turns/{turnId}/report-gap
POST /v1/assistant/chat                  DELETE /v1/assistant/sessions/{id}/active-turn
POST /v1/assistant/sessions/{id}/turns/{turnId}/queries/{queryId}

对所属主题有「可问数」（16）
GET /v1/subjects/{id}                    GET /v1/subjects/{id}/tables
GET /v1/subjects/{subjectId}/metrics     GET /v1/metrics/{id}
GET /v1/metrics/{id}/join-plan           GET /v1/subjects/{subjectId}/relations
GET /v1/subjects/{subjectId}/concepts    GET /v1/subjects/{subjectId}/concepts/{id}
GET /v1/subjects/{subjectId}/concept-relations
GET /v1/subjects/{subjectId}/concept-relations/{id}
GET /v1/subjects/{subjectId}/terms       GET /v1/terms/{id}
GET /v1/subjects/{subjectId}/tables/{tableId}/relation-columns
GET /v1/data-sources/{datasourceId}/tables/{tableId}
GET /v1/data-sources/{datasourceId}/tables/{tableId}/columns
GET /v1/data-sources/{datasourceId}/tables/{tableId}/columns/{columnId}/values
```

`EndpointAccessContractTest` 从运行时路由枚举全部 `/v1` 接口，断言开放清单与 `@OpenToUsers` 标注完全一致，其余接口用普通用户的网页令牌和 `sk_` 密钥请求均返回 403。`@OpenToUsers` 由 `HandlerMethod.getMethodAnnotation` 读取，注解直接标在控制器方法上。

## 列表过滤

普通用户的主题和 MCP 服务列表都通过 `SubjectDAO` 查询本地 `resource_acl`，匹配用户本人、所在用户组或 `ALL_USERS` 的主题授权。两条路径都不逐项调用 `PermissionChecker`。

| 列表 | 管理员 | 普通用户 |
|------|--------|----------|
| 业务主题 `GET /v1/subjects` | 全部主题，可按关键字过滤 | 无关键字时调用 `findAllAccessible`，有关键字时调用 `findByKeywordAndAccessible`。数据库完成授权过滤与分页 |
| MCP 服务 `GET /v1/mcp-services` | 全部服务，可按 keyword/status 过滤 | `McpServiceService.listMcpServices` 用 `findAllAccessible` 不分页取全部可问主题 ID，再读取 `PUBLISHED` 服务。在内存中保留线上快照主题与可问主题有交集的服务，按关键字过滤后分页 |
| 数据源 `GET /v1/data-sources` | 全部数据源 | 403 `PM001`（接口只对管理员开放） |

- 服务列表的可见性只看线上快照（`active_version_id` 对应的快照），不看草稿；草稿里加了主题但没有发布的服务，普通用户看不到。
- 服务详情 `GET /v1/mcp-services/{id}` 只对管理员开放；普通用户即使能问该服务内的主题，也不能读取服务配置。
- 服务停用后会从普通用户的服务列表中消失；恢复启用后重新出现。停用服务的历史会话仍可查看。

## 主题授权与用户组

### 接口

| 方法 | 路径 | 权限 | 说明 |
|------|------|------|------|
| POST | `/v1/acls/{type}/{resourceId}` | 管理员 | 授权主题。`type` 只接受 `SUBJECT`；body 为 `principal_type`（`USER`/`GROUP`）与 `principal_id`；权限固定写为 `VIEW`。返回 ACL 记录 id；重复授权覆盖同一条记录并刷新授权人/时间 |
| DELETE | `/v1/acls/{type}/{resourceId}/{principalType}/{principalId}` | 管理员 | 撤销授权；不存在时幂等返回；返回资源 id |
| GET | `/v1/acls/{type}/{resourceId}` | 管理员 | 某主题的授权列表：`principal_type`、`principal_id`、`principal_name`、`login_name`、`member_count`、`permission`、`created_by`、`created_by_name`、`created_at`。资源不存在返回 404 |
| GET | `/v1/acls?principal_type=&principal_id=` | 管理员 | 某个用户、用户组或 `ALL_USERS` 被授予的主题列表 |
| POST | `/v1/acls/batch` | 管理员 | 批量调整授权主体的主题授权；请求体 `{ resource_type: "SUBJECT", principal_type, principal_id, grant_subject_ids, revoke_subject_ids }`，同一事务原子提交，先校验主体与全部主题存在再写入（任一无效整批回滚），已存在的授权与已撤销的项自动跳过，返回 `{ granted, revoked }` 实际变更条数；`grant_subject_ids` 与 `revoke_subject_ids` 有交集、列表超过 500 项或含空白项时返回 400 `CM001`，主体不存在返回 400 `CM001`，主题不存在返回 404 `SM001` |
| GET | `/v1/users/{userId}/subjects` | 管理员 | 该用户可问的主题及每个主题的来源（`sources[].principal_type` 只有 `USER` 与 `GROUP`；全员为 `GROUP` 加 `principal_id=ALL_USERS`） |
| GET | `/v1/subjects/{id}/published-services` | 管理员 | 线上快照包含该主题的**已发布**服务；停用和未发布服务不返回，主题不存在返回 404 |
| GET/POST | `/v1/user-groups` | 管理员 | 列表（内置「全员」排在最前，`built_in=true`，`member_count` 为全部账号数）与新建 |
| PUT/DELETE | `/v1/user-groups/{id}` | 管理员 | 改名/改说明；删除组时同一事务删除成员关系和该组的全部授权 |
| GET/POST | `/v1/user-groups/{id}/members` | 管理员 | 成员列表；批量添加（已存在的成员跳过） |
| DELETE | `/v1/user-groups/{id}/members/{userId}` | 管理员 | 移除成员；成员关系不存在返回 404 |

### 规则

- 授权只接受 `SUBJECT`。给 `DATA_SOURCE` 或 `MCP_SERVICE` 授权返回 400 `CM001`（`INVALID_PARAMETER`）；旧的 `DATA_SOURCE`、`MCP_SERVICE` 授权行保留在表里，不参与任何判断。
- `USER` 主体必须对应真实账号；`GROUP` 主体必须是 `ALL_USERS` 或存在的用户组，否则 400 `CM001`。
- 给用户组授权后，组内成员下一次请求即可问该主题；移出组后下一次请求即失去权限。给 `ALL_USERS` 授权即全员公开；在「全员」组里既可点「授权主题」批量新增或收回并在「保存授权」时一次提交，也可在可问主题列表逐行点「收回」。
- `POST /v1/acls/batch` 在单个事务内提交：任一主体或主题 ID 校验失败时整批回滚，不写入部分结果；只有实际新增或实际收回的授权逐条写入管理操作审计，因已存在或已撤销而跳过的项不产生审计记录，没有实际变更时返回 `{ granted: 0, revoked: 0 }`。
- 内置「全员」组不能改名、删除或增减成员，修改它的成员或组信息返回 400 `CM001`；新建用户组不能命名为 `ALL_USERS`（不区分大小写）。
- 创建者和旧的 `EDIT` 授权不再享有管理权；旧 `EDIT` 行按 `covers(VIEW)` 视为可问数。
- 授予主题后不需要另外授服务权限；主题没有放进任何已发布服务时，员工仍然问不了，`GET /v1/subjects/{id}/published-services` 返回空列表。
- 授权、撤销、用户组与成员变更写入管理操作审计（`admin_audit_log`），内容为授权主体与权限值，不记录密码或密钥。

## 指标数据授权

`GET /v1/data-grants`、`POST /v1/data-grants` 和 `DELETE /v1/data-grants/{id}` 仅对管理员开放。主题 ACL 决定用户能问哪些主题，指标数据授权限定用户在指定数据源的权限维度上能看到哪些值。

- 列表支持按 `user_id` 和 `grant_key` 过滤。两者都提供时按组合查询，否则读取全部记录后按已提供的条件过滤。
- `DataGrantService` 按用户、数据源、授权键与授权值识别重复授权。匹配时返回已有 ID，跳过写入和缓存清理。相同授权键下可以保存多个值。
- 新增记录保存成功或按 ID 删除返回后，调用 `ToolResultCache.evictMetricResults()` 清除指标结果缓存。事务边界由原有仓储方法负责。

## 分层与级联权限

普通用户读取主题下的指标、术语、概念和表关系时按所属主题判定。资源管理写操作要求管理员，本人操作另行校验归属。

| 根资源 / 能力 | 管理员 | 普通用户（对该主题有可问数） |
|---|---|---|
| 数据源全部操作（列表、详情、测试连接、新建、修改、删除、schema/表浏览、加表删表、列同步与元数据、列值抽取与保存、语义包导出/导入、行级策略） | ✓ | ✗（403 `PM001`） |
| 主题 CRUD、表关系增删改、指标编辑、术语 CRUD、概念 CRUD、字典/工作簿/gitops 导入导出、发布影响、质量校验、主题设置、成员与权限 | ✓ | ✗（403 `PM001`） |
| 主题详情、主题表清单、指标及其 join-plan、表关系、概念与概念关系、术语、关联字段 | ✓ | ✓ |
| 表详情、字段列表、字段取值（表属于任一可问主题） | ✓ | ✓；表上启用了行级规则时，字段取值返回空页 |
| 网页问数（体验对话）选用 MCP 服务、提问、查看历史会话 | ✓ | ✓；只能使用线上快照含可问主题的服务，问数范围按可问主题过滤 |
| 平台助手模式、受控写操作提案 | ✓ | ✗（403 `PM001`）；降级后的管理员也不能再读取旧的平台会话 |
| MCP 服务全部管理操作（详情、数据范围、工具、提示词、发布、回滚、版本记录、差异、发布检查、访问密钥、调用统计、调用日志与回放、调用审计、问答记录） | ✓ | ✗（403 `PM001`） |
| 人员与权限（账号、用户组、登录日志、变更记录）；用户属性接口（`/v1/user-attribute-defs`、`/v1/users/{userId}/attributes`）不在该页面 | ✓ | ✗（403 `PM001`） |

### 数据源内部通道

管理端接口走 `DataSourceService.getDataSource`，要求管理员。MCP 运行时执行引擎（`ExecuteSqlExecutor`、`ParameterizedSqlExecutor` 等）走 `DataSourceService.getDataSourceInternal`，由网关先在服务层按主题权限过滤范围（见下节），执行期严格由 `DataScope` 限制可访问的表与数据源。

### MCP 运行入口按人过滤

`PublishedToolDispatcher.visibleScopes` 和 `McpToolTestService` 共用同一套过滤规则：

- 带服务密钥标记的调用和站内管理员按服务数据范围执行。个人 MCP 按服务已发布的主题范围执行，并检查当前用户授权。
- 普通用户：只保留可问主题，整库范围全部去掉；指标的权限维度按调用人判断。
- 既不是服务密钥又没有用户身份：拒绝（`PERMISSION_DENIED`）。

协议层 `McpProtocolHandler` 的结果缓存键包含调用人 id 与姓名、是否不受限、行级授权和排序后的可问主题；授权变化后不会命中旧结果。为无身份调用准备的 `USER_IDENTITY_REQUIRED` 规则保持不变：设置了权限维度的指标、行策略引用 `_attr.*`/`_user.*`、模板引用 `{{_user.*}}` 的工具、指标或提示词在带服务密钥标记的调用中一律报错。

### 跨资源一致性校验

所有同时接收子资源 ID 与父资源 ID 的接口，必须在查出子资源后校验其父级归属（例如 `tablePO.getDataSourceId().equals(datasourceId)`），防止利用跨数据源参数组合越权读取或污染索引。`ColumnValueService.getValues` 先按路径校验数据源、表、列的归属（列不属于该表或不存在返回 404 `DS008`，表不属于该数据源或不存在返回 404 `DS007`），再按 `requireTable` 校验表属于可问主题（否则 403 `PM001`）。

## 前端

- 前端以 `GET /v1/auth/me` 返回的 `role` 作为角色唯一来源，不再调用逐资源权限探测接口；删除 `GET /v1/assistant/admin/access` 与 `GET /v1/system/network-access/access`。
- 路由守卫在已登录但用户信息尚未返回时等待 `/v1/auth/me` 再判断角色；普通用户直接访问带 `meta.admin` 的管理页地址时守卫跳回首页 `/`（员工工作台）。普通用户的侧栏保持固定，不渲染任何分组标题（「工作区」「数据资产」「服务交付」「管理」均不出现）、不渲染灰置项，也不渲染数据源、人员与权限等 `admin` 入口：主导航为「问数」（`/chat`）、「工作台」（`/`）、「可问主题」（`/subjects`）和「MCP 服务」（`/mcp-services`，普通用户在此查看含可问主题的已发布服务并管理个人 MCP 接入），底部为「设置」（只有「我的账号」和「API 密钥」两个页签）。
- 普通用户访问 `/subjects` 时页面标题与顶栏面包屑显示「可问主题」，只列出已获授权的主题；尚未开通主题时显示「暂无可问主题」和「管理员为你开通主题权限后，可在这里查看并进入主题。」，搜索无结果显示「没有符合搜索条件的结果」并可清除搜索；不渲染「创建主题」按钮与新建/编辑弹窗。主题详情面包屑上级为「可问主题」，页头主操作为「开始问数」（链接到 `/chat`），仅保留概览、表、指标、术语、概念五个只读页签。管理员的 `/subjects` 与主题详情仍显示「主题管理」「业务主题」与授权管理操作。
- 用户组详情的「授权主题」弹窗内为复选列表（不用下拉框），可直接勾选或取消勾选主题，支持按主题名称或数据源名称搜索、「全部 / 未授权 / 已授权」筛选（按当前已保存的授权状态筛选，未保存的勾选保留在列表中）、「全选当前结果 / 取消当前结果勾选」；同名主题同时显示所属数据源名称以便区分。弹窗底部显示已选数量和变更摘要（新增、收回条数，单次任一侧变更超过 500 个主题时提示并禁止保存），点「保存授权」调用 `POST /v1/acls/batch` 一次提交，在授权基线刷新完成前不可重开弹窗；普通用户组与内置「全员」组共用这一交互，行内「收回」仍保留。
- 普通用户打开主题页时只请求可问主题的只读内容，不发送写操作或管理接口请求；管理员的「成员与权限」页列出已获授权的用户、用户组和全员（含授权人与授权时间），支持搜索、从用户和用户组中多选添加、移除，并提供按用户查询能否问数及来源的面板；主题未包含在任何已发布服务中时，页面提示员工暂时无法通过服务问数。
- 页面操作步骤见用户指南；接口规则以本文和 [authentication.md](authentication.md) 为准。

## 错误码

| 错误码 | HTTP | 说明 |
|------|------|------|
| `PM001` | 403 | 资源权限检查未通过，或普通用户访问仅限管理员的接口。开放的主题和 MCP 服务列表会过滤无权记录 |
| `AUTH010` | 403 | 须先修改密码才能使用该功能（只允许 `GET /v1/auth/me`、`PUT /v1/auth/password`） |
| `AUTH011` | 400 | 本人改密时当前密码不正确 |
| `AUTH012` | 409 | 不能停用自己、修改自己的角色，或不能让系统没有启用的管理员 |
| `AUTH013` | 409 | 导入文件有错误行，整批未创建 |
| `CM001` | 400 | 参数不合法（非法枚举、授权主体不存在、内置全员组被修改、用户组重名、登录名已存在等） |

## 扩展机制

- **外部权限中心**：替换 `PermissionChecker` 只改变单项授权判定。接入时还须同步本地 ACL 与组成员关系，或调整主题和 MCP 服务的列表查询。用同一账号核对主题列表、关键字检索、主题详情、表访问和已发布服务的可见范围。
- **新增普通用户接口**：在控制器方法上标 `@OpenToUsers`，并把该路由加入 `EndpointAccessContractTest.EXPECTED_OPEN`；契约测试会核对注解与清单一致。未标注的接口默认只对管理员开放。
- **新增资源类型授权**：目前只对主题授权；扩展时在 `AclService` 放开 `requireSubjectType`，并在 `PermissionService.can` 增加对应分支。

## 测试覆盖

- **单元 / 集成**：`PermissionServiceTest`、`AclServiceTest`、`AclPermissionCheckerTest`、`ResourceAclRepositoryTest`、`UserGroupServiceTest`、`DataGrantControllerTest`（数据授权与指标缓存）、`*AccessibleTest`、`McpServiceServiceTest`（列表过滤）、`EndpointAccessContractTest`（全部接口开放清单）、`PermissionRulesHttpTest`、`UserAccountIntegrationTest`、`UserImportIntegrationTest`、`PasswordChangeIntegrationTest`。
- **E2E**：`e2e-tests/test-cases/permission.md`、`user-management.md`、`auth.md`、`api-key.md`。

## 参考

- 认证架构：[authentication.md](authentication.md)
- 行级权限：[row-permission.md](row-permission.md)
- 后端代码位置：`backend/core/src/main/java/com/dati/permission/`、`backend/core/src/main/java/com/dati/auth/`、`backend/ext/auth-local/src/main/java/com/dati/auth/`
- E2E 用例：`e2e-tests/test-cases/permission.md`、`e2e-tests/test-cases/user-management.md`
