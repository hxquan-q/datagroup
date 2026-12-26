# 权限系统 - 端到端测试

> 覆盖发布二权限模型：管理员 / 普通用户两种角色、普通用户只能访问管理员授权的主题（可问数）、创建者不因创建获得权限、用户组与全员授权即时生效、管理员专属接口返回 403 PM001。
> 规则细节见 [权限模型](../../docs/architecture/permission.md) 与 [认证](../../docs/architecture/authentication.md)。

**测试用户约定：**
- `admin`：test-data.yaml `users.qa_admin`（`role=ADMIN`，启动引导创建）。
- `A`、`B`、`C`：用例创建的普通用户（`role=USER`，登录名带随机后缀，如 `qa-pm-a-<ts>`）。由 `admin` 调 `POST /v1/users` 创建（初始密码 `InitPass123`），新用户用初始密码登录后调 `PUT /v1/auth/password` 改为 `QaTest123456` 并使用返回的新 token；下文「A 已登录」均指完成首次改密后的 A。
- 管理员创建的账号 `must_change_password=true`：未改密前只能访问 `GET /v1/auth/me` 与 `PUT /v1/auth/password`，其余接口一律 403 `AUTH010`。
- 普通用户不创建数据源、主题或 MCP 服务（这些接口仅管理员可调用）；所有测试资源由 `admin` 创建，再通过 `POST /v1/acls/SUBJECT/{subjectId}` 授权给用户或用户组。

**数据源约定：** 创建数据源会真实建连探测 schema，一律使用 test-data.yaml 的 `datasources.postgres_local`（Chinook，`public` schema 下 `artist`/`album`/`genre` 等表）。

**主体标识约定：** 授权 `principal_id` 对 `USER` 是用户 UUID（`POST /v1/users` 响应 `id`），对 `GROUP` 是用户组 id，`ALL_USERS` 是内置全员组。授权接口只接受资源类型 `SUBJECT` 与主体类型 `USER`/`GROUP`。

**执行结构：**
- 主线 TC-PM-001 → TC-PM-002 → TC-PM-003 → TC-PM-005 → TC-PM-006 → TC-PM-007 共享 TC-PM-001 创建的数据源、主题、术语与用户 A/B/C，**按序执行**。
- TC-PM-004、TC-PM-008 ~ TC-PM-017 自包含，各自创建独立资源与用户，可单跑。
- 清理：删除临时数据源会级联删除其主题与授权；单独删除主题/用户组时授权同步清除。没有删除账号的接口，普通用户停用后保留。

---

## TC-PM-001 准备：管理员创建普通用户、数据源与主题（主线）
**级别：** P0
**前置：** 管理员已登录（`users.qa_admin`）；普通用户 A/B/C 尚未创建

1. 管理员依次创建普通用户 A、B、C：登录名 `qa-pm-a-<ts>`、`qa-pm-b-<ts>`、`qa-pm-c-<ts>`，`role=USER`，初始密码 `InitPass123`；各返回 200 与 `id`（记为 A_UID、B_UID、C_UID）
2. 三个用户分别用初始密码登录：返回 200 与 `token`；用该 token 调 `GET /v1/auth/me` → `role=USER`、`password_change_required=true`
3. 三个用户分别调 `PUT /v1/auth/password`，body `{"current_password":"InitPass123","new_password":"QaTest123456"}` → 200 并返回新 `token`；用新 token 调 `GET /v1/auth/me` → `password_change_required=false`；旧 token 调 `GET /v1/auth/me` → 401 `AUTH002`
4. 管理员创建数据源 ds-1（`postgres_local`，名称 `e2e-pm-ds-<ts>`）→ 200，记下 `id`
5. 管理员向 ds-1 批量添加表 `artist`、`album`、`genre`（schema `public`）→ 200；同步 `genre` 表的列 → 200，记下 `genre` 表 id、`name` 列 id 与 `album` 表 id（`album` 留在数据源中、不加入主题）
6. 管理员把 `genre` 表的 `name` 列更新为 `extract_value_enabled=true`（`PUT /v1/data-sources/{ds-1}/tables/{genreTableId}/columns/{nameColumnId}`，body `{"extract_value_enabled":true}`），再调列值抽取 → 200；查该列值列表总数应为 25
7. 管理员创建主题 subject-1（名称 `e2e-pm-subject-<ts>`，`datasource_id=ds-1`），向主题添加表 `artist`、`genre` → 200（`album` 不在主题中）
8. 管理员在 subject-1 下创建术语 term-1（名称自定）→ 200，记下 `termId`；再创建指标 metric-1（`code` 自定，`fact_schema=public`、`fact_table_name=genre`、`measure_expression=COUNT(*)`）→ 200，记下 `metricId`
9. 管理员查询 subject-1 详情、表列表、术语列表、指标列表，确认上述对象已就绪；此时尚未对 A/B/C 做任何授权

---

## TC-PM-002 未授权普通用户看不到也打不开主题
**级别：** P0
**前置：** TC-PM-001 完成；普通用户 B 已登录，且未获得任何授权

1. B 调 `GET /v1/subjects?page=1&size=100` → 200，`data` 中**不包含** subject-1（`id` 不匹配）
2. B 调 `GET /v1/subjects/{subject-1}` → 403，`code=PM001`
3. B 依次访问 subject-1 子资源，均预期 403 `PM001`：
   - `/v1/subjects/{subject-1}/tables`
   - `/v1/subjects/{subject-1}/metrics`
   - `/v1/subjects/{subject-1}/metrics` 下的 `metric-1` 详情 `/v1/metrics/{metricId}` 与 `/v1/metrics/{metricId}/join-plan`
   - `/v1/subjects/{subject-1}/terms` 与 `/v1/terms/{termId}`
   - `/v1/subjects/{subject-1}/relations`、`/concepts`、`/concept-relations`
   - `/v1/subjects/{subject-1}/tables/{tableId}/relation-columns`
4. B 访问 subject-1 中表 `genre` 的子资源，均预期 403 `PM001`：
   - `GET /v1/data-sources/{ds-1}/tables/{genreTableId}`
   - `GET /v1/data-sources/{ds-1}/tables/{genreTableId}/columns`
   - `GET /v1/data-sources/{ds-1}/tables/{genreTableId}/columns/{nameColumnId}/values`
5. 管理员访问同一批数据源子资源（表详情、列、列值）→ 均 200，确认资源本身正常

---

## TC-PM-003 授权后可读主题、表、术语、指标与取值
**级别：** P0
**前置：** TC-PM-002 完成；管理员已登录

1. 管理员授权 A 对 subject-1 可问数：`POST /v1/acls/SUBJECT/{subject-1}`，body `{"principal_type":"USER","principal_id":"<A_UID>"}` → 200，`id` 非空
2. A 调 `GET /v1/subjects?page=1&size=100` → `data` 包含 subject-1
3. A 访问 subject-1 与子资源，均预期 200：
   - `GET /v1/subjects/{subject-1}`（`id`、`name` 与管理员看到的一致）
   - `/v1/subjects/{subject-1}/tables`（包含 `artist`、`genre`，不包含 `album`）
   - `/v1/subjects/{subject-1}/metrics` 与 `GET /v1/metrics/{metricId}`、`GET /v1/metrics/{metricId}/join-plan`
   - `/v1/subjects/{subject-1}/terms` 与 `GET /v1/terms/{termId}`（`id=termId`）
   - `/v1/subjects/{subject-1}/relations`、`/concepts`、`/concept-relations`（返回 200，可为空数组）
   - `GET /v1/subjects/{subject-1}/tables/{genreTableId}/relation-columns`
4. A 读取主题内表数据：`GET /v1/data-sources/{ds-1}/tables/{genreTableId}` → 200；`/columns` → 200；`/columns/{nameColumnId}/values` → 200 且 `total=25`，`data` 非空（含 `Rock` 等值）
5. A 读取主题外表：`GET /v1/data-sources/{ds-1}/tables/{albumTableId}` → 403 `PM001`；`GET /v1/data-sources/{ds-1}/tables/{albumTableId}/columns` → 403 `PM001`（`album` 在数据源中但不在主题中；管理员访问同一表 → 200）
6. A 试图修改资源：`PUT /v1/subjects/{subject-1}` 改 name → 403 `PM001`；`DELETE /v1/subjects/{subject-1}` → 403 `PM001`；`POST /v1/acls/SUBJECT/{subject-1}` 授权给 B → 403 `PM001`
7. 授权重复提交幂等：管理员再次提交相同授权 → 200；`GET /v1/acls/SUBJECT/{subject-1}` 中 A 的授权仍只有 1 条，`permission=VIEW`，`principal_name`/`login_name` 为 A 的显示名与登录名，`created_by` 与 `created_by_name` 非空

---

## TC-PM-004 创建者身份不带来权限（自包含）
**级别：** P1
**前置：** 管理员已登录；新建普通用户 D（`qa-pm-d-<ts>`，按 TC-PM-001 步骤 1~3 完成首次改密）

1. 管理员创建数据源 ds-creator 与主题 subject-creator（名称带随机后缀），把一张表加入主题
2. 直接修改元数据库，把 `subject` 行的 `created_by` 改成 D 的 UUID（模拟升级前由 D 创建的主题）：
   `UPDATE subject SET created_by='<D_UID>' WHERE id='<subject-creator>'`
3. D 调 `GET /v1/subjects?page=1&size=100` → 不含 subject-creator；`GET /v1/subjects/{subject-creator}` → 403 `PM001`；`PUT /v1/subjects/{subject-creator}` → 403 `PM001`
4. 管理员授权 D 对 subject-creator 可问数 → D 再调 `GET /v1/subjects/{subject-creator}` → 200
5. 管理员删除数据源 ds-creator（清理），主题与授权随之删除

---

## TC-PM-005 撤销授权即时生效
**级别：** P0
**前置：** TC-PM-003 完成（A 对 subject-1 有授权）

1. 管理员撤销 A 的授权：`DELETE /v1/acls/SUBJECT/{subject-1}/USER/{A_UID}` → 200，响应 `id` 为 subject-1 的资源 id
2. A 下一次请求即生效：`GET /v1/subjects?page=1&size=100` 不含 subject-1；`GET /v1/subjects/{subject-1}` → 403 `PM001`；`GET /v1/data-sources/{ds-1}/tables/{genreTableId}/columns/{nameColumnId}/values` → 403 `PM001`
3. 重复撤销同一主体：`DELETE /v1/acls/SUBJECT/{subject-1}/USER/{A_UID}` → 200（幂等），不产生 500
4. 管理员再次授权 A（可问数）→ 200，A `GET /v1/subjects/{subject-1}` 恢复 200（为后续主线用例保留授权）

---

## TC-PM-006 用户组授权与成员变更即时生效
**级别：** P0
**前置：** TC-PM-005 完成（B 仍未授权）；管理员已登录

1. 管理员创建用户组 G：`POST /v1/user-groups`，body `{"name":"pm-group-<ts>","description":"权限测试组"}` → 200，`id` 记为 G_ID
2. 管理员授权 G 对 subject-1 可问数：`POST /v1/acls/SUBJECT/{subject-1}`，body `{"principal_type":"GROUP","principal_id":"<G_ID>"}` → 200
3. 未入组：B `GET /v1/subjects/{subject-1}` → 403 `PM001`
4. 管理员把 B 加入 G：`POST /v1/user-groups/{G_ID}/members`，body `{"user_ids":["<B_UID>"]}` → 200
5. 无需重新登录，B 下一次请求：`GET /v1/subjects?page=1&size=100` 包含 subject-1；`GET /v1/subjects/{subject-1}` → 200；`GET /v1/data-sources/{ds-1}/tables/{genreTableId}/columns/{nameColumnId}/values` → 200
6. 管理员查组成员：`GET /v1/user-groups/{G_ID}/members` → 包含 B（`id`、`name`、`display_name`）
7. 管理员把 B 移出 G：`DELETE /v1/user-groups/{G_ID}/members/{B_UID}` → 200；B 下一次请求 `GET /v1/subjects/{subject-1}` → 403 `PM001`，主题列表不含 subject-1
8. 管理员删除用户组 G：`DELETE /v1/user-groups/{G_ID}` → 200；查 `GET /v1/acls/SUBJECT/{subject-1}` 不再含 `GROUP`/`G_ID` 行；B 仍不可见

---

## TC-PM-007 全员公开（GROUP/ALL_USERS）的授予与收回
**级别：** P1
**前置：** admin 已登录；新建普通用户 E、F（`qa-pm-e-<ts>`、`qa-pm-f-<ts>`，按 TC-PM-001 步骤 1~3 完成首次改密）；管理员创建数据源 ds-pub 与主题 subject-pub

1. 公开前：E、F 的 `GET /v1/subjects?page=1&size=100` 均不含 subject-pub；`GET /v1/subjects/{subject-pub}` → 403 `PM001`
2. 管理员授权全员：`POST /v1/acls/SUBJECT/{subject-pub}`，body `{"principal_type":"GROUP","principal_id":"ALL_USERS"}` → 200
3. E、F 的 `GET /v1/subjects?page=1&size=100` 均包含 subject-pub；`GET /v1/subjects/{subject-pub}` → 200（只读）
4. E 调 `PUT /v1/subjects/{subject-pub}` → 403 `PM001`；`POST /v1/acls/SUBJECT/{subject-pub}` → 403 `PM001`
5. `GET /v1/acls/SUBJECT/{subject-pub}` → 包含 `principal_type=GROUP`、`principal_id=ALL_USERS`、`permission=VIEW` 的一行；`principal_name` 为 `ALL_USERS`
6. 管理员撤销：`DELETE /v1/acls/SUBJECT/{subject-pub}/GROUP/ALL_USERS` → 200；E、F 的 `GET /v1/subjects/{subject-pub}` → 403 `PM001`，列表不含 subject-pub
7. 管理员删除主题 subject-pub 与数据源 ds-pub（清理）

---

## TC-PM-008 普通用户可调用接口与管理员专属接口
**级别：** P0
**前置：** TC-PM-006 完成（A 对 subject-1 有授权）；普通用户 A、C 已登录；管理员已登录

1. A 调下列接口均预期 200（`@OpenToUsers` 开放给普通用户）：
   - `GET /v1/auth/me`、`GET /v1/auth/api-keys`
   - `GET /v1/subjects`、`GET /v1/subjects/{subject-1}`、`/tables`、`/metrics`、`/terms`、`/relations`、`/concepts`、`/concept-relations`
   - `GET /v1/mcp-services`（按授权过滤的列表，可能为空）
   - `GET /v1/system/config`、`GET /v1/assistant/capabilities`、`GET /v1/assistant/sessions?mode=chat`
2. 未授权的 C 调 `GET /v1/subjects/{subject-1}` → 403 `PM001`（开放接口仍需主题授权）
3. A 调下列管理员专属接口均预期 **403 `PM001`**（`{svcAny}` 可用任意 UUID：管理员门禁在查找资源前拒绝）：
   - 数据源：`GET /v1/data-sources`、`GET /v1/data-sources/{ds-1}`、`POST /v1/data-sources`、`PUT /v1/data-sources/{ds-1}`、`GET /v1/data-sources/{ds-1}/tables`、`POST /v1/data-sources/{ds-1}/tables/batch`、`DELETE /v1/data-sources/{ds-1}/tables/{genreTableId}`、`GET /v1/data-sources/{ds-1}/row-policies`
   - 主题管理：`POST /v1/subjects`、`PUT /v1/subjects/{subject-1}`、`GET /v1/subjects/{subject-1}/available-tables`、`GET /v1/subjects/{subject-1}/published-services`、`POST /v1/subjects/{subject-1}/metrics`、`POST /v1/subjects/{subject-1}/terms`
   - MCP 服务：`GET /v1/mcp-services/{svcAny}`、`GET /v1/mcp-services/{svcAny}/tools`、`GET /v1/mcp-services/{svcAny}/diff`、`GET /v1/mcp-services/{svcAny}/snapshots`、`GET /v1/mcp-services/{svcAny}/access`、`GET /v1/mcp-services/{svcAny}/publish-check`、`POST /v1/mcp-services/{svcAny}/publish`、`POST /v1/mcp-services/{svcAny}/tools/{toolType}/test`
   - 授权：`GET /v1/acls/SUBJECT/{subject-1}`、`GET /v1/acls`、`POST /v1/acls/SUBJECT/{subject-1}`
   - 人员与日志：`GET /v1/users`、`GET /v1/users/search`、`POST /v1/users`、`GET /v1/user-groups`、`GET /v1/users/{A_UID}/subjects`、`GET /v1/login-logs`、`GET /v1/admin-audit-logs`、`GET /v1/users/import/template`
4. 未带 token 调 `GET /v1/subjects` → 401 `AUTH009`；带 `Authorization: Bearer not.a.jwt` → 401 `AUTH002`

---

## TC-PM-009 普通用户的服务列表与已发布服务随授权变化（自包含）
**级别：** P0
**前置：** 管理员登录；新建普通用户 G1（`qa-pm-g-<ts>`，完成首次改密）；管理员创建数据源 ds-svc、主题 subject-svc（含表 `genre`）

1. 管理员创建 MCP 服务 svc-1（`code` 唯一，`data_scopes` 绑定 subject-svc）并发布（`POST /v1/mcp-services/{svc-1}/publish`）→ 200，`status=PUBLISHED`
2. 管理员再创建一个未发布的服务 svc-draft（绑定 subject-svc）→ `status=DRAFT`
3. 未授权时 G1 调 `GET /v1/mcp-services?page=1&size=100` → 200 分页结构，`data` 不含 svc-1 与 svc-draft
4. 管理员授权 G1 对 subject-svc 可问数 → G1 再调 `GET /v1/mcp-services?page=1&size=100` → 200，`data` 包含 svc-1，**不含** svc-draft（未发布不进入普通用户列表）
5. G1 调 `GET /v1/mcp-services/{svc-1}` → 403 `PM001`（服务详情仅管理员）；`GET /v1/mcp-services/{svc-1}/tools` → 403 `PM001`
6. 管理员调 `GET /v1/subjects/{subject-svc}/published-services` → 返回 svc-1，不含 svc-draft；G1 调同一接口 → 403 `PM001`
7. 管理员停用 svc-1（`POST /v1/mcp-services/{svc-1}/disable`）→ G1 的 `GET /v1/mcp-services?page=1&size=100` 的 `data` 不再含 svc-1；管理员 `GET /v1/subjects/{subject-svc}/published-services` 返回空数组
8. 管理员重新启用 svc-1（`/enable`）→ G1 列表的 `data` 恢复包含 svc-1；`published-services` 恢复返回 svc-1
9. 管理员撤销 G1 对 subject-svc 的授权 → G1 列表的 `data` 不再含 svc-1
10. 管理员删除服务与数据源（清理）

---

## TC-PM-010 行级规则启用时普通用户列值为空（自包含）
**级别：** P1
**前置：** 管理员登录；新建普通用户 H（`qa-pm-h-<ts>`，完成首次改密）；管理员创建数据源 ds-rp（添加 `genre` 表并同步列）与主题 subject-rp（含 `genre` 表）

1. 管理员同步 `genre` 列，设置 `genre.name` 的 `extract_value_enabled=true` 并抽取列值（`total=25`）
2. 管理员授权 H 对 subject-rp 可问数
3. 未启用行级规则时：H 调 `GET /v1/data-sources/{ds-rp}/tables/{genreTableId}/columns/{nameColumnId}/values` → 200，`total=25`，`data` 非空
4. 管理员创建并启用该表的行级规则：`PUT /v1/data-sources/{ds-rp}/row-policies`，body `{"schema":"public","table":"genre","predicate":"genreid > 0","enabled":true,"description":"e2e row policy"}` → 200，返回 `id` 与 `warnings`
5. 启用后：H 调同一列值接口 → 200，`data` 为空数组且 `total=0`；H 仍可读主题详情与表详情（行级规则只影响列值）
6. 管理员调同一列值接口 → 200，`total=25`（管理员不受行级规则限制）
7. 管理员停用该规则：`PATCH /v1/data-sources/{ds-rp}/row-policies/{policyId}`，body `{"enabled":false}` → 200；H 再调列值接口 → 200，`total=25`
8. 管理员删除数据源 ds-rp（清理，主题与规则随之删除）

---

## TC-PM-011 授权接口的枚举契约与约束（自包含）
**级别：** P1
**前置：** 管理员登录；新建普通用户 I（`qa-pm-i-<ts>`，完成首次改密）；管理员创建数据源 ds-enum 与主题 subject-enum

1. 非 `SUBJECT` 资源类型授权：`POST /v1/acls/DATA_SOURCE/{ds-enum}`，body `{"principal_type":"USER","principal_id":"<I_UID>"}` → 400 `CM001`，提示只支持 `SUBJECT`
2. 小写主体类型：`POST /v1/acls/SUBJECT/{subject-enum}`，body `{"principal_type":"user","principal_id":"<I_UID>"}` → 400（Jackson 枚举解析失败，不得落库）
3. 路径小写主体类型：`DELETE /v1/acls/SUBJECT/{subject-enum}/user/{I_UID}` → 400
4. 非法主体类型：`DELETE /v1/acls/SUBJECT/{subject-enum}/TEAM/{I_UID}` → 400
5. 未知主体：`principal_type=USER` + 随机 UUID → 400 `CM001`（`principal_id`）；`principal_type=GROUP` + 不存在的组 id → 400 `CM001`
6. 合法授权：`{"principal_type":"USER","principal_id":"<I_UID>"}` → 200（`id` 非空）；body 中额外带 `"permission":"EDIT"` 被忽略，`GET /v1/acls/SUBJECT/{subject-enum}` 中该行 `permission=VIEW`
7. 重复授权同一主体 → 200；`GET /v1/acls/SUBJECT/{subject-enum}` 仍只有 1 条 I 的记录
8. 不存在的主题：`POST /v1/acls/SUBJECT/not-a-real-id` → 404 `SM001`（`Subject not found`），不得 500；`GET /v1/acls/SUBJECT/not-a-real-id` → 404 `SM001`
9. 撤销不存在的授权：`DELETE /v1/acls/SUBJECT/{subject-enum}/USER/{randomUUid}` → 200（幂等，不报错）
10. 查询主体维度授权：`GET /v1/acls?principal_type=USER&principal_id={I_UID}` → 200，包含 subject-enum 一条（`resource_id`、`resource_name`、`permission=VIEW`、`created_by`、`created_by_name`）；I 的授权在 `GET /v1/users/{I_UID}/subjects` 中返回 `subject_id`、`subject_name`、`sources`（`principal_type=USER`、`principal_id=I_UID`、`principal_name` 非空）
11. 管理员删除主题与数据源（清理）

---

## TC-PM-012 MCP Endpoint 与服务密钥权限（自包含）
**级别：** P0
**前置：** 管理员登录；新建普通用户 J（`qa-pm-j-<ts>`，完成首次改密）；管理员创建数据源 ds-ep 与主题 subject-ep（含 `genre` 表）

1. 管理员创建并发布 MCP 服务 svc-ep（`code` 唯一如 `svc_ep_<ts>`，`data_scopes` 绑定 subject-ep）→ 200
2. J 用自己的用户 JWT 向 `POST /{code}/mcp` 发送 initialize → **401**；J 创建一个 API Key（`sk_`）后用它调同一端点 → **401**
3. J 调 `GET /v1/mcp-services/{svc-ep}/access` → 403 `PM001`；`POST /v1/mcp-services/{svc-ep}/access/key/rotate` → 403 `PM001`
4. 管理员授权 J 对 subject-ep 可问数 → J 仍调 `GET /v1/mcp-services/{svc-ep}/access` → 403 `PM001`；用自己的 JWT 调端点仍为 401（端点只认服务访问密钥，不看调用者的主题授权）
5. 管理员调 `GET /v1/mcp-services/{svc-ep}/access` → 200，取 `access_key`（`mcp_` 开头）；用该密钥向 `POST /{code}/mcp` 发送 initialize → 200，`result.protocolVersion=2025-11-25`
6. 管理员重置密钥：`POST /v1/mcp-services/{svc-ep}/access/key/rotate` → 200 返回新 `access_key`；旧密钥调用端点 → 401，新密钥 → 200
7. 管理员删除服务与数据源（清理）

---

## TC-PM-013 MCP 服务子资源写操作仅管理员（自包含）
**级别：** P0
**前置：** 管理员登录；新建普通用户 L（`qa-pm-l-<ts>`，完成首次改密）；管理员创建数据源 ds-sub 与主题 subject-sub，并创建 MCP 服务 svc-sub（绑定 subject-sub）

1. 管理员给 svc-sub 创建一个自定义工具 tool-1 与一个 Prompt prompt-1（管理员操作均 200）
2. 管理员授权 L 对 subject-sub 可问数；L `GET /v1/subjects/{subject-sub}` → 200
3. L 尝试写服务：`POST /v1/mcp-services` → 403 `PM001`；`PUT /v1/mcp-services/{svc-sub}` → 403 `PM001`；`POST /v1/mcp-services/{svc-sub}/tools` → 403 `PM001`；`PUT /v1/mcp-services/{svc-sub}/tools/{tool-1}` → 403 `PM001`；`POST /v1/mcp-services/{svc-sub}/prompts` → 403 `PM001`；`PUT /v1/mcp-services/{svc-sub}/data-scope` → 403 `PM001`
4. L 尝试调试与发布：`POST /v1/mcp-services/{svc-sub}/tools/{tool-1}/test` → 403 `PM001`；`POST /v1/mcp-services/{svc-sub}/publish` → 403 `PM001`；`POST /v1/mcp-services/{svc-sub}/disable` → 403 `PM001`；`DELETE /v1/mcp-services/{svc-sub}` → 403 `PM001`
5. 校验未写入：管理员查 svc-sub 详情 → `status=DRAFT`，`active_version_number=null`；工具列表只有 tool-1，Prompt 列表只有 prompt-1
6. 管理员删除服务与数据源（清理）

---

## TC-PM-014 MCP 服务差异、版本记录与发布检查仅管理员（自包含）
**级别：** P0
**前置：** 管理员登录；新建普通用户 K（`qa-pm-k-<ts>`，完成首次改密）；管理员创建数据源 ds-diff 与主题 subject-diff（含 `genre` 表）

> 发布二起 `diff`、`snapshots`、`publish-check` 及全部服务管理接口只对管理员开放；普通用户即使对服务引用的主题有可问数授权，也不能读取服务的草稿差异、版本记录或发布检查。

1. 管理员创建 MCP 服务 svc-diff（`code` 唯一，`data_scopes` 绑定 subject-diff），不发布
2. 管理员授权 K 对 subject-diff 可问数
3. K 依次调用下列接口，均预期 **403 `PM001`**：
   - `GET /v1/mcp-services/{svc-diff}`
   - `GET /v1/mcp-services/{svc-diff}/tools`、`/prompts`
   - `GET /v1/mcp-services/{svc-diff}/diff`
   - `GET /v1/mcp-services/{svc-diff}/snapshots`
   - `GET /v1/mcp-services/{svc-diff}/publish-check`
   - `GET /v1/mcp-services/{svc-diff}/access`
   - `GET /v1/mcp-services/{svc-diff}/data-scope`
4. 管理员调 `GET /v1/mcp-services/{svc-diff}/diff` → 200，响应含：
   - `has_changes=true`，`active_version_number=null`
   - `changes` 数组：每项含 `object_type`、`object_name`、`action`、`modified_by`、`modified_by_name`、`modified_at`、`before`、`after`；草稿相对空版本均为 `ADDED`（至少包含 `BASIC_INFO` 与 `DATA_SCOPE`）
   - 旧字段 `modified_components`、`basic_info_changed`、`added_tools`、`modified_tools`、`deleted_tools`、`added_prompts` 等**不存在**
5. 管理员调 `GET /v1/mcp-services/{svc-diff}/publish-check` → 200，含 `draft_version`（非空）、`blockers`（空数组或含具体问题）、`warnings`
6. 管理员首次发布：`POST /v1/mcp-services/{svc-diff}/publish`，body `{"release_note":"Initial v1"}` → 200；`GET /v1/mcp-services/{svc-diff}/snapshots` → 200，含 1 条：`version_number=1`、`release_note="Initial v1"`、`change_summary.first_release=true`、`change_summary.items` 非 null、`publisher_name` 为管理员显示名
7. 管理员修改服务 name（草稿变更）后 `GET /diff` → `has_changes=true`，`changes` 包含 `object_type=BASIC_INFO`、`action=MODIFIED`，`before`/`after` 非空，`modified_by`/`modified_by_name`/`modified_at` 非空
8. 管理员再次发布（`release_note="Release v2"`）→ `GET /diff` 的 `has_changes=false`、`changes=[]`；`snapshots` 含 2 条，最新 `version_number=2`、`change_summary.first_release=false`、`items` 中 `BASIC_INFO`/`MODIFIED` 计数 ≥1
9. K 再次调用 `GET /v1/mcp-services/{svc-diff}/diff` 与 `/snapshots` → 仍为 403 `PM001`；K 调 `POST /v1/mcp-services/{svc-diff}/publish`、`POST /v1/mcp-services/{svc-diff}/rollback`（body `{"target_version_number":1}`）→ 403 `PM001`，服务版本保持 2
10. 管理员删除服务与数据源（清理）

---

## TC-PM-015 跨数据源列值抽取防越权（自包含）
**级别：** P1
**前置：** 管理员登录

1. 管理员创建数据源 ds-A（添加表 `artist`，同步列，取得 `artist` 表 id 与 `name` 列 id）
2. 管理员创建另一个数据源 ds-B（添加表 `genre`，同步列，取得 `genre` 表 id 与 `name` 列 id）
3. 管理员跨源调用 `POST /v1/data-sources/{ds-A}/tables/{genreTableId}/columns/{genreNameColumnId}/values/extract` → **404 `DS007`**（`Table not found`，不读取 ds-B 的数据也不产生索引）；`GET /v1/data-sources/{ds-A}/tables/{genreTableId}/columns` → 404（`DS007`/`DS008`，该表不在 ds-A）；查 ds-B 该列的列值仍只有原抽取结果，未被覆盖或清空
4. 路径中表 id 用随机 UUID、列 id 用 `genreNameColumnId`：`POST /v1/data-sources/{ds-A}/tables/{randomUUID}/columns/{genreNameColumnId}/values/extract` → **404 `DS008`**（列与表不匹配），不得 500
5. 普通用户调同一抽取接口 → 403 `PM001`（抽取仅管理员）
6. 管理员删除 ds-A 与 ds-B（清理）

---

## TC-PM-016 按主体查询授权与用户主题来源（自包含）
**级别：** P1
**前置：** 管理员登录；新建普通用户 M（`qa-pm-m-<ts>`，完成首次改密）；管理员创建数据源 ds-src 与主题 subject-src，创建用户组 G2 并授权 subject-src 给 G2

1. 管理员直接授权 M 对 subject-src 可问数（`principal_type=USER`）
2. `GET /v1/acls?principal_type=USER&principal_id={M_UID}` → 200，包含 subject-src 的授权（`permission=VIEW`、`resource_name` 非空）
3. 管理员把 M 加入 G2 → `GET /v1/users/{M_UID}/subjects` → 200，返回 subject-src 一条，`sources` 同时含 `USER`（`principal_id=M_UID`）与 `GROUP`（`principal_id=G2_ID`、`principal_name=G2 名称`），`USER` 来源排在 `GROUP` 之前
4. 管理员另外授权 `GROUP/ALL_USERS` → `sources` 再增加 `GROUP/ALL_USERS`（排在最后，`principal_name=ALL_USERS`）；`GET /v1/users/{M_UID}/subjects` 仍只有一条 subject-src
5. 不存在的用户 id：`GET /v1/users/{randomUUID}/subjects` → 404；不带 `principal_type`/`principal_id` 调 `GET /v1/acls` → 400
6. 普通用户 M 调 `GET /v1/users/{M_UID}/subjects` 与 `GET /v1/acls` → 403 `PM001`
7. 管理员删除用户组、主题与数据源（清理）

---

## TC-PM-017 资源删除后 ACL 级联清理（自包含）
**级别：** P2
**前置：** 管理员登录；新建普通用户 N（`qa-pm-n-<ts>`，完成首次改密）；管理员创建数据源 ds-acl 与主题 subject-acl

> 资源或用户组删除后必须清理对应的 `resource_acl` 行，不能留给后续审计或造成旧授权复活。

1. 管理员授权 N 对 subject-acl 可问数 → 200；授权 `GROUP/ALL_USERS` → 200
2. `GET /v1/acls/SUBJECT/{subject-acl}` → 2 条记录
3. 管理员删除主题 subject-acl（`DELETE /v1/subjects/{subject-acl}`）→ 200
4. 直接查元数据库：`SELECT COUNT(*) FROM resource_acl WHERE resource_type='SUBJECT' AND resource_id='{subject-acl}'` → **0**
5. `GET /v1/acls/SUBJECT/{subject-acl}` → 404（主题不存在）
6. 管理员创建主题 subject-acl2 与用户组 G3，授权 G3 → 200；删除用户组 G3 → `SELECT COUNT(*) FROM resource_acl WHERE resource_type='SUBJECT' AND resource_id='{subject-acl2}' AND principal_type='GROUP' AND principal_id='{G3_ID}'` → **0**
7. 管理员删除 subject-acl2 与数据源 ds-acl（清理）
