# 认证 - 端到端测试

> 发布二的账号体系：平台不提供自行创建账号或匿名访问的入口，账号只来自管理员创建、批量导入或启动引导创建的初始管理员。角色与状态以数据库 `users.role` / `users.status` 为准，每次请求重新判断；连续 5 次登录失败锁定 15 分钟；管理员创建或重置的账号、以及被导入的账号首次登录必须改密。规则细节见 [认证架构](../../docs/architecture/authentication.md)。

**测试用户约定：**
- `admin`：test-data.yaml `users.qa_admin`（`qa-e2e-admin`，启动时由 `ADMIN_USERS=qa-e2e-admin`、`ADMIN_PASSWORD=admin123` 在空库创建为管理员）。
- `qa_user`：test-data.yaml `users.qa_user`（普通用户）。若尚未存在，由管理员按 TC-UM-002 创建（初始密码取 `users.qa_user.initial_password`），首次登录按 TC-AUTH-004 改密为 `users.qa_user.password` 后保留其可用 token。
- 临时账号：用例中由 `admin` 创建（登录名 `qa-auth-<name>-<ts>`，初始密码 `InitPass123`，`role=USER`），不再逐个说明；用例结束停用。
- 不要对同一账号连续尝试猜测密码：5 次失败会锁定 15 分钟，锁定期内正确密码也返回 401 `AUTH001`。

---

## TC-AUTH-001 管理员登录与登录名规范化
**级别：** P0
**前置：** 无（使用 test-data.yaml `users.qa_admin`）

1. 调 `POST /v1/auth/login`，body `{"type":"local","name":"  QA-E2E-ADMIN  ","password":"admin123"}` → 200，响应仅含 `token`（非空 JWT）
2. 用该 token 调 `GET /v1/auth/me` → 200：`name=qa-e2e-admin`（登录名不区分大小写、去掉首尾空格），`role=ADMIN`，`password_change_required=false`，`display_name` 非空，`id` 为 UUID
3. 用不支持的 `type`（如 `"type":"ldap"`）登录 → 400 `AUTH004`（`Unsupported authentication type: ldap`），不返回 token
4. 缺少 `name`/`password`/`type` 任一项 → 400，不返回 token；`name` 超过 64 个字符 → 400，不返回 token
5. 登录成功的凭证可用：带 `Authorization: Bearer <token>` 调 `GET /v1/users?page=1&size=10` → 200

---

## TC-AUTH-002 错误密码登录
**级别：** P1
**前置：** 普通用户 `qa_user` 存在

1. 用 `qa_user` 的登录名 + 错误密码 `WrongPass123` 调 `POST /v1/auth/login` → 401 `AUTH001`，响应无 `token`；默认 `message` 为英文 `Authentication failed: invalid credentials`
2. 同请求带 `Accept-Language: zh-CN` → 401 `AUTH001`，`message` 为「用户名或密码错误」
3. 不存在的登录名登录 → 401 `AUTH001`（与密码错误不可区分）
4. 管理员查 `GET /v1/login-logs?keyword=<qa_user 登录名>&result=BAD_PASSWORD` → 能看到步骤 1/2 的记录，`user_id` 为 qa_user 的 id；查 `result=UNKNOWN_USER` 能找到不存在登录名的记录且 `user_id` 为 null
5. 此时用 qa_user 的正确密码登录仍应成功（失败 1~2 次未达锁定阈值）→ 200

---

## TC-AUTH-003 获取当前用户信息
**级别：** P1
**前置：** 已登录（`admin`）

1. 调 `GET /v1/auth/me` → 200，响应字段恰为 `id`、`name`、`display_name`、`role`、`password_change_required`；不含 `api_key_id`、密码哈希等内部字段
2. `name` 与登录用户一致，`role=ADMIN`，`password_change_required=false`
3. 用 `qa_user` 的 token 调 `GET /v1/auth/me` → `role=USER`，`password_change_required=false`

---

## TC-AUTH-004 首次登录必须改密
**级别：** P0
**前置：** 管理员已登录，新建临时用户 T（初始密码 `InitPass123`，`role=USER`）

1. T 用 `InitPass123` 登录 → 200 得 `token`（记为 T1）
2. T1 调 `GET /v1/auth/me` → 200，`role=USER`、`password_change_required=true`
3. T1 调未对「待改密」开放的任何接口：`GET /v1/subjects` → **403 `AUTH010`**（`Change your password before using this feature`）；`GET /v1/auth/api-keys` → 403 `AUTH010`；`POST /v1/auth/api-keys` → 403 `AUTH010`
4. T1 调 `PUT /v1/auth/password`，body `{"current_password":"WrongPass1","new_password":"NewPass123"}` → **400 `AUTH011`**；T1 调 `GET /v1/auth/me` 仍 200（确认不是 401）
5. T1 调 `PUT /v1/auth/password`，body `{"current_password":"InitPass123","new_password":"Short1"}` → 400 `CM001`（`password must be at least 8 characters and at most 72 UTF-8 bytes`）；换 73 字节新密码 → 400 `CM001`；两次都不增加失败计数、不改密码
6. T1 用当前密码 `InitPass123`、新密码 `NewPass123` 调 `PUT /v1/auth/password` → 200，响应 `{"token":"<T2>"}`，`T2` 与 `T1` 不同
7. `T1` 调 `GET /v1/auth/me` → **401 `AUTH002`**（旧网页令牌失效）；`T2` 调 `GET /v1/auth/me` → 200，`password_change_required=false`
8. 用旧密码 `InitPass123` 登录 → 401 `AUTH001`；用 `NewPass123` 登录 → 200，`GET /v1/auth/me` → `password_change_required=false`
9. 管理员查审计：`GET /v1/admin-audit-logs?action=CHANGE_PASSWORD&target_type=USER&target_id={T_ID}` → 一条，`operator_id` 为 T 的 id、`operator_name` 为 T 的登录名、`new_value` 含 `must_change_password=false`，`old_value`/`new_value` 不含旧密码、新密码、`$2a$`/`$2b$` 或 T2 令牌
10. T2 调 `GET /v1/subjects` → 200（解禁）
11. 停用 T（清理）

---

## TC-AUTH-005 登录锁定：连续 5 次失败锁 15 分钟
**级别：** P0
**前置：** 管理员已登录，新建临时用户 U（`qa-auth-lock-<ts>`），U 已完成首次改密为 `QaTest123456`

1. 记录当前时间；用 U 的登录名依次提交 5 个不同的错误密码（`WrongPass1` ~ `WrongPass5`）：每次均 401 `AUTH001`，无 token
2. 紧接着用**正确密码** `QaTest123456` 登录 U → 仍为 **401 `AUTH001`**（锁定期内正确密码也被拒）
3. 管理员查 `GET /v1/users?keyword=qa-auth-lock-<ts>` → U `status=ACTIVE`，`locked_until` 非空且在步骤 1 时间之后约 15 分钟；查 `GET /v1/login-logs?keyword=qa-auth-lock-<ts>` → 有 5 条 `BAD_PASSWORD` 与步骤 2 的 `LOCKED` 记录（按时间倒序）
4. 管理员解除锁定并重置密码：`PUT /v1/users/{U_ID}/password`，body `{"password":"ResetPass123"}` → 200；再查列表 `locked_until=null`
5. 用旧密码 `QaTest123456` 登录 → 401 `AUTH001`；用 `ResetPass123` 登录 → 200，`GET /v1/auth/me` → `password_change_required=true`
6. U 用新 token 改密回 `QaTest123456` → 200（恢复可复用状态）；说明：锁定 15 分钟后自动过期不由本用例等待验证，管理端解除锁定与登录流程已验证
7. 停用 U（清理）

---

## TC-AUTH-006 本人改密时当前密码错误计入锁定
**级别：** P1
**前置：** 管理员已登录，新建临时用户 V（`qa-auth-pwlock-<ts>`），V 已完成首次改密为 `QaTest123456` 并获得 token V_JWT

1. V 用 V_JWT 连续 5 次调 `PUT /v1/auth/password`，每次 body 为 `{"current_password":"WrongCur<N>","new_password":"NewPass123"}` → 每次 **400 `AUTH011`**（`Current password is incorrect`）；前 4 次后 V 仍能正常登录（不验证以免触发额外失败）
2. 第 5 次后：V 用正确当前密码调 `PUT /v1/auth/password`（`current_password=QaTest123456`，`new_password=NewPass123`）→ 仍 **400 `AUTH011`**（已锁定，先判锁定再看当前密码）；V 用 `QaTest123456` 登录 → 401 `AUTH001`
3. V_JWT 调 `GET /v1/auth/me` → 200（已登录令牌不受登录锁定影响，仍可查看自己信息）
4. 管理员查 `GET /v1/login-logs?keyword=qa-auth-pwlock-<ts>` → 5 条 `BAD_PASSWORD` + 2 条 `LOCKED`（步骤 2 的改密与登录各 1 条），`user_id` 为 V 的 id；V 密码未被修改
5. 管理员重置 V 密码为 `ResetPass123` → 200；V 用 `ResetPass123` 登录 → 200 且 `password_change_required=true`；管理员重置后旧密码仍无效
6. 停用 V（清理）

---

## TC-AUTH-007 停用后登录与凭证被拒
**级别：** P0
**前置：** 管理员已登录，新建临时用户 W 并完成首次改密（保留 W 的登录 token W_JWT 与一个 API Key W_KEY）

1. 管理员 `PUT /v1/users/{W_ID}/status`，body `{"status":"DISABLED"}` → 200
2. W_JWT 调 `GET /v1/auth/me` → **401 `AUTH002`**；W_KEY 调 `GET /v1/auth/me` → **401 `AUTH002`**；W_KEY 调 `GET /v1/auth/api-keys` → 401
3. W 用正确密码登录 → **401 `AUTH001`**；`GET /v1/login-logs?keyword=<W 登录名>&result=DISABLED` → 有记录
4. 管理员重新启用 W → 200；W_JWT 调 `GET /v1/auth/me` → 200；W_KEY 调 `GET /v1/auth/me` → 200；W 用原密码登录 → 200
5. 停用 W（清理）

---

## TC-AUTH-008 角色以数据库为准，每次请求重新判断
**级别：** P1
**前置：** 管理员已登录，新建临时用户 R 并完成首次改密（保留 R 的登录 token R_JWT）

1. R_JWT 调 `GET /v1/users?page=1&size=10` → 403 `PM001`；调 `GET /v1/auth/me` → `role=USER`
2. 管理员 `PUT /v1/users/{R_ID}`，body `{"role":"ADMIN"}` → 200；不重新登录，R_JWT 调 `GET /v1/users?page=1&size=10` → 200；调 `GET /v1/auth/me` → `role=ADMIN`
3. 管理员再把 R 改回 `USER` → 200；同一个 R_JWT 调 `GET /v1/users` → 403 `PM001`；调 `GET /v1/subjects` → 200（普通用户开放接口）
4. 停用 R（清理）

---

## TC-AUTH-009 改密接口的参数校验与未认证响应
**级别：** P2
**前置：** 无

1. 不带 Authorization 调 `PUT /v1/auth/password`，body `{"current_password":"OldPass123","new_password":"NewPass123"}` → **401 `AUTH009`**
2. 使用已登录普通用户 token，body 为 `{}` → 400 `CM001`（缺少必填字段，message 指明字段）
3. 使用已登录普通用户 token，`new_password` 为空字符串 → 400 `CM001`；`current_password` 为空字符串 → 400 `CM001`
4. 上述错误请求均不得改变用户的 `credential_version`（已有 token 仍可调 `GET /v1/auth/me` → 200）

---

## TC-AUTH-010 未认证 / 无效 token 的统一错误响应
**级别：** P1
**前置：** 无

1. GET /v1/auth/me 不带 Authorization
2. 预期 401，响应头含 `WWW-Authenticate: Bearer`，响应体为 JSON：`{"code":"AUTH009","message":"Authentication token is required","timestamp":...}`
3. 带 `Authorization: Bearer not.a.jwt` 请求 /v1/auth/me
4. 预期 401，响应体 `{"code":"AUTH002","message":"Token invalid or expired",...}`
5. 带 `Accept: text/event-stream` 且无凭证请求 POST /{code}/mcp
6. 预期 401 + `WWW-Authenticate: Bearer`，`Content-Type: application/json`，响应体为 JSON-RPC error（`error.message`=`Missing or invalid service access key`；MCP 端点由服务密钥认证，不返回 `AUTH009` 结构），不得返回空 body 或 406
7. 带已登录 token 但访问不存在的路径（如 `/v1/no-such-endpoint`）→ 响应不得为 500
