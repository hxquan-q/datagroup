# API Key - 端到端测试

> API Key（`sk_` 开头）绑定 `users` 中存在的一个账号，只能访问 `/v1/**` 管理接口，不能访问 MCP 端点 `/{code}/mcp`（端点只认服务访问密钥 `mcp_`）。普通用户与管理员都可以为自己创建 API Key；待改密账号（`password_change_required=true`）不能访问 API Key 接口（403 `AUTH010`）；账号被停用后其 API Key 立即失效（401 `AUTH002`），重新启用后恢复；管理员重置密码会删除该账号全部 API Key，本人改密保留自己的 API Key。

**测试用户约定：**
- `qa_user`（test-data.yaml `users.qa_user`，普通用户）：已由管理员创建并完成首次改密（初始密码 `initial_password` → 最终密码 `password`），本模块的 key 都建在它名下。脚本 `scripts/api-key-verify.sh` 会自动准备该用户。
- 用户 B（临时普通用户）：由管理员在用例内创建（`qa-ak-b-<ts>`）并完成首次改密后使用。

---

## TC-AK-001 创建永久 API Key
**级别：** P0
**前置：** 已登录（qa_user，完成首次改密）

1. 用 qa_user 登录获取 JWT（见 test-data.yaml `users.qa_user`）
2. 创建 API Key：`POST /v1/auth/api-keys`，body `{"name": "e2e-permanent-{timestamp}", "expires_in_days": null}`
3. 预期返回 201，响应包含：
   - `key`：明文，以 `sk_` 开头，长度约 46 字符
   - `key_mask`：格式 `sk_<4位>***<4位>`
   - `expires_at`：null（永久）
   - `id` / `name` 与请求一致
4. 用 `key` 调 `GET /v1/auth/me` → 200，`name=qa-e2e-tester`，`role=USER`
5. 用 `key` 调普通用户开放接口 `GET /v1/auth/api-keys` → 200（列出 qa_user 自己的 key）
6. 用 `key` 调管理员专属接口 `GET /v1/users` → 403 `PM001`（API Key 身份与网页身份权限一致）

---

## TC-AK-002 创建带过期时间的 API Key
**级别：** P1
**前置：** 已登录
**数据：** test-data.yaml `users.qa_user`

1. 创建 API Key：`POST /v1/auth/api-keys`，body `{"name": "e2e-expiry-{timestamp}", "expires_in_days": 30}`
2. 预期 201，`expires_at` 约为当前时间 + 30 天（非 null）
3. 依次用 `expires_in_days` 为 7、90、180、365 创建（名称带后缀）→ 均 201 且 `expires_at` 非 null

---

## TC-AK-003 非法过期天数被拒绝
**级别：** P1
**前置：** 已登录

1. 创建 API Key：`expires_in_days: 5`（不在 7/30/90/180/365 白名单）
2. 预期 400，错误码 `AUTH006`，`message` 为 `expiresInDays must be one of 7/30/90/180/365`
3. `expires_in_days: 0` 与 `-1` → 同样 400 `AUTH006`
4. `name` 为空字符串或缺失 → 400 `CM001`，不创建 key

---

## TC-AK-004 列表展示掩码且不含明文
**级别：** P0
**前置：** TC-AK-001/002 已创建
**数据：** test-data.yaml `users.qa_user`

1. `GET /v1/auth/api-keys`
2. 预期 200，列表包含刚创建的 key，且：
   - 每条有 `key_mask`（`sk_xxxx***xxxx` 格式）但**无 `key` 字段**
   - 字段完整：`id` / `name` / `key_mask` / `created_at` / `expires_at` / `last_used_at`
   - 只包含当前用户自己的 key（不含其他用户的）

---

## TC-AK-005 用 API Key 调用 REST API
**级别：** P0
**前置：** 有一个有效 API Key
**数据：** test-data.yaml `users.qa_user`

1. 用 API Key 作为 `Authorization: Bearer <sk_...>` 调用 `GET /v1/auth/me`
2. 预期 200，返回的用户 name 与创建 key 的用户一致（`qa-e2e-tester`）

---

## TC-AK-006 用户 API Key 不能调用 MCP Endpoint
**级别：** P1
**前置：** 存在已发布 MCP 服务（`test-data.yaml` 无预置，需环境提供）；无已发布服务时跳过

1. 用 API Key 作为 `Authorization: Bearer <sk_...>` 调用 `POST /{code}/mcp`（JSON-RPC initialize）
2. 预期 **401** + `WWW-Authenticate: Bearer`：MCP 端点只接受该服务的访问密钥（见 TC-END-007）
3. 同一 API Key 调用 `GET /v1/auth/me` 仍为 200（用户 API Key 只用于 `/v1/**`）

---

## TC-AK-007 删除后立即失效
**级别：** P0
**前置：** 有一个有效 API Key（属于当前登录用户）

1. 用该 key 调用 `GET /v1/auth/me` → 200（基线确认）
2. `DELETE /v1/auth/api-keys/{id}` → 204
3. 再次用该 key 调用 `GET /v1/auth/me` → 401
4. 重复 DELETE 同一 id → 204（幂等）
5. 删除不存在的 id → 204（幂等，不返回 500）

---

## TC-AK-008 越权删除被拒绝
**级别：** P1
**前置：** 用户 A（qa_user）与临时用户 B（`qa-ak-b-<ts>`，由管理员创建并完成首次改密）各有一个 API Key

1. 用户 B 登录，用 B 的 JWT 删除用户 A 的 key id
2. 预期 403，错误码 `AUTH005`（`Cannot operate on API key of another user`）
3. 用户 A 的 key 仍可用（`GET /v1/auth/me` → 200）
4. B 的 key 列表（`GET /v1/auth/api-keys`）仍不含 A 的 key

---

## TC-AK-009 构造固定 API Key（供管理接口脚本复用）
**级别：** P2（工具链）
**前置：** 已登录（qa_user 完成首次改密）

1. 创建永久 API Key：`POST /v1/auth/api-keys`，body `{"name": "e2e-mcp-verify", "expires_in_days": null}`
2. 若已存在同名 key（幂等约定），跳过创建
3. 将明文保存到本地文件（如 `/tmp/dati_apikey.txt`），供脚本调用 `/v1/**` 管理接口时复用
4. API Key 不过期（expires_at=null），替代 JWT 作为长期有效的管理接口凭证。MCP 验收（`mcp-verify.sh`）的 `MCP_TOKEN` 用服务密钥：管理员从 `GET /v1/mcp-services/{id}/access` 的 `access_key` 取得

---

## TC-AK-010 停用账号后 API Key 失效、启用后恢复
**级别：** P0
**前置：** 管理员已登录；新建临时普通用户 K（`qa-ak-status-<ts>`，完成首次改密，登录得到 JWT，并创建 API Key 得明文 K_KEY）

1. K_KEY 调 `GET /v1/auth/me` → 200，`name=qa-ak-status-<ts>`
2. 管理员 `PUT /v1/users/{K_ID}/status`，body `{"status":"DISABLED"}` → 200
3. K_KEY 调 `GET /v1/auth/me` → **401 `AUTH002`**；`GET /v1/auth/api-keys` → 401；K 的 JWT 调 `GET /v1/auth/me` → 401 `AUTH002`
4. 管理员重新启用 K（`{"status":"ACTIVE"}`）→ 200
5. K_KEY 调 `GET /v1/auth/me` → 200（key 未被删除，恢复可用）；K 的 JWT 调 `GET /v1/auth/me` → 200
6. 管理员重置 K 密码（`PUT /v1/users/{K_ID}/password`，`{"password":"ResetPass123"}`）→ 200
7. K_KEY 调 `GET /v1/auth/me` → **401 `AUTH002`**（重置密码删除全部 API Key）；K 重新登录后 `GET /v1/auth/api-keys` → 403 `AUTH010`；K 调 `PUT /v1/auth/password`（`ResetPass123` → `QaTest123456`）→ 200 新 token；新 token 调 `GET /v1/auth/api-keys` → 空数组（见 TC-UM-006）
8. 停用 K（清理）

---

## TC-AK-011 首次改密前不能操作 API Key，本人改密保留自己的 Key
**级别：** P1
**前置：** 管理员已登录；新建临时普通用户 P（初始密码 `InitPass123`）

1. P 用 `InitPass123` 登录 → 200 得 token P1；`GET /v1/auth/me` → `password_change_required=true`
2. P1 调 `GET /v1/auth/api-keys` → **403 `AUTH010`**；`POST /v1/auth/api-keys`（`{"name":"blocked","expires_in_days":null}`）→ 403 `AUTH010`，不创建 key
3. P1 调 `PUT /v1/auth/password`（`InitPass123` → `PwFirst123`）→ 200 得 token P2；P2 创建 key（`{"name":"self-key","expires_in_days":null}`）→ 201 得明文 P_KEY
4. P2 再次改密（`PwFirst123` → `PwSecond123`）→ 200 得 token P3；P1、P2 调 `GET /v1/auth/me` → 401 `AUTH002`
5. P_KEY 调 `GET /v1/auth/me` → 200（本人改密不删除自己的 API Key）；P3 调 `GET /v1/auth/api-keys` → 包含 `self-key`
6. 用 `PwFirst123` 登录 P → 401 `AUTH001`；用 `PwSecond123` 登录 → 200
7. 停用 P（清理）
