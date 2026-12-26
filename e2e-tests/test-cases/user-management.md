# 人员管理 - 端到端测试

> 覆盖发布二的账号管理、用户组、批量导入、登录日志与管理操作审计。规则见 [认证](../../docs/architecture/authentication.md) 与 [权限模型](../../docs/architecture/permission.md)。
> 全部接口仅管理员可调用；普通用户调用返回 403 `PM001`（用用户 JWT 或 API Key 身份都一样），未带凭证返回 401 `AUTH009`。

**测试用户约定：**
- `admin`：test-data.yaml `users.qa_admin`（`role=ADMIN`）。
- 临时账号：登录名形如 `qa-um-<name>-<ts>`，初始密码统一用 `InitPass123`，首次改密后密码用 `QaTest123456`。管理员创建后首次登录必须改密（`must_change_password=true`）；下文「临时用户已激活」= 已创建并完成首次改密。
- 没有删除账号的接口；用例结束把临时账号停用即可（清理），导入用例结束同样停用导入出的账号。

**通用断言（每个账号相关用例都应核对）：**
- `GET /v1/users` 返回分页结构：`data`、`total`、`page`、`size`、`total_pages`。
- `data[]` 字段：`id`、`name`、`display_name`、`role`、`status`、`locked_until`、`last_login_at`、`org`、`dept`、`groups`（元素含 `id`、`name`）。
- 响应与审计日志中不得出现任何明文密码、`$2a$`/`$2b$` 哈希或 JWT 明文。

---

## TC-UM-001 人员列表、筛选与搜索
**级别：** P0
**前置：** 管理员已登录；已创建临时用户 A、B、C：A（`USER`，`org=org-a-<ts>`、`dept=dept-a-<ts>`、加入用户组 筛选组）、B（`ADMIN`，`org=org-b-<ts>`、`dept=dept-b-<ts>`）、C（`USER`，无属性，随后停用）
**数据：** 临时账号自身

1. 管理员调 `GET /v1/users?keyword=qa-um-list-<ts>&page=1&size=10` → 200，`total=3`，`data` 包含 A、B、C；每条字段完整，A 的 `groups` 含 筛选组（`id`、`name` 非空），`locked_until` 为 null，A 的 `last_login_at` 非空（A 已登录过）
2. `role=ADMIN` 筛选 → 仅返回 B；`role=USER` → 返回 A、C
3. `status=DISABLED` → 仅返回 C；`status=ACTIVE` → 返回 A、B
4. `group_id={筛选组 id}` → 仅返回 A；`group_id=ALL_USERS`（试试小写 `all_users`）→ 返回 A、B、C（全员组包含全部账号）
5. `org={A 的 org}` → 仅返回 A；`dept={B 的 dept}` → 仅返回 B
6. 分页：`page=1&size=2` → `total=3`、`total_pages=2`、`data.length=2`；`page=2&size=2` → `data.length=1`
7. `GET /v1/users/search?keyword=qa-um-list-<ts>` → 200 返回数组，仅包含 **ACTIVE** 的 A、B（C 已停用，不返回）；每条仅 `id`、`name`、`display_name`
8. `GET /v1/users/search?keyword=%25` 与 `keyword=_` → 通配符按字面匹配，不返回不含该字面字符的账号（不得返回全量）
9. 停用 A、B（清理）

---

## TC-UM-002 新建账号、登录名规范化与校验
**级别：** P0
**前置：** 管理员已登录

1. 创建普通账号：`POST /v1/users`，body `{"name":"  QA-UM-NEW-<ts>  ","display_name":"新建用户","password":"InitPass123","role":"USER","org":"org-new-<ts>","dept":"dept-new-<ts>"}` → 200，响应含 `id`（UUID）
2. `GET /v1/users?keyword=qa-um-new-<ts>` → `total=1`；`name` 已规范化为 `qa-um-new-<ts>`（小写、去首尾空格），`display_name="新建用户"`、`role=USER`、`status=ACTIVE`、`org`/`dept` 与请求一致、`locked_until=null`、`last_login_at=null`
3. 新账号用初始密码登录 → 200 返回 `token`；`GET /v1/auth/me` → `name` 为规范化登录名、`role=USER`、`password_change_required=true`
4. 未改密时调 `GET /v1/subjects` → 403 `AUTH010`；调 `PUT /v1/auth/password`（当前密码 `InitPass123`，新密码 `QaTest123456`）→ 200 返回新 `token`；新 token 调 `GET /v1/auth/me` → `password_change_required=false`
5. 用初始密码再登录 → 401 `AUTH001`；用 `QaTest123456` 登录 → 200
6. 重复登录名（大小写不同、带空格）：`POST /v1/users`，body `{"name":" QA-UM-NEW-<ts> ","password":"InitPass123"}` → 400 `CM001`，`message` 含 `user name already exists` 与规范化名称；列表中该登录名仍只有 1 条
7. 弱密码被拒：`password=Short1`（少于 8 个字符）→ 400 `CM001`；`password` 为 73 个 ASCII 字符（超过 72 字节）→ 400 `CM001`；`message` 含 `password must be at least 8 characters and at most 72 UTF-8 bytes`
8. 登录名非法：`name` 为 65 个字符 → 400 `CM001`；`name` 为空或空白 → 400 `CM001`；均不得创建账号
9. 未知用户组：`group_ids` 含随机 UUID → 400 `CM001`，`message` 含 `unknown user group`；账号未创建；`group_ids` 含空白字符串 → 400 `CM001`
10. 省略 `role` 与 `display_name` 创建 → 200；新账号 `role=USER`、`display_name` 为登录名
11. 停用新建账号（清理）

---

## TC-UM-003 修改账号：登录名只读、显示名立即生效
**级别：** P0
**前置：** 管理员已登录；已创建临时用户 D（`qa-um-edit-<ts>`，完成首次改密，保留其登录 token 与一个 API Key）；已创建用户组 编辑组

1. 管理员调 `PUT /v1/users/{D_ID}`，body `{"name":"hacked-<ts>","display_name":"改名后的用户","role":"USER","org":"org-edit-<ts>","dept":"dept-edit-<ts>","group_ids":["{编辑组 id}"]}` → 200，响应 `id=D_ID`
2. `GET /v1/users?keyword=qa-um-edit-<ts>` → `name` 仍为 `qa-um-edit-<ts>`（`name` 字段被忽略，登录名不可改），`display_name="改名后的用户"`，`org`/`dept` 已更新，`groups` 含 编辑组；`GET /v1/users?keyword=hacked-<ts>` → `total=0`
3. D 的旧登录 token 与 API Key 调 `GET /v1/auth/me` → 均 200，`name` 不变，`display_name` 为新值（改名对已登录身份立即生效）
4. D 仍可用原登录名登录 → 200；用 `hacked-<ts>` 登录 → 401 `AUTH001`
5. 管理员把 D 的 `group_ids` 改成 `[]` → 200；列表 D 的 `groups` 为空数组
6. 管理员查审计：`GET /v1/admin-audit-logs?action=UPDATE&target_type=USER&target_id={D_ID}` → 至少一条，`target_key=qa-um-edit-<ts>`、`operator_id` 为管理员 id、`operator_name` 为管理员登录名、`old_value`/`new_value` 含变更前后内容且不含密码/哈希；`target_type=ATTRIBUTE_VALUE&target_id={D_ID}` 有 `org`/`dept` 的变更记录
7. 停用 D（清理）

---

## TC-UM-004 管理员保护：不能停用自己、改自己角色、去掉最后一个管理员
**级别：** P0
**前置：** 管理员 `admin` 已登录；已创建临时管理员 E（`qa-um-admin-<ts>`，`role=ADMIN`，完成首次改密，保留其 token）

1. `admin` 停用自己：`PUT /v1/users/{admin_id}/status`，body `{"status":"DISABLED"}` → 409 `AUTH012`；`admin` 仍可调 `GET /v1/users` → 200
2. `admin` 改自己的角色：`PUT /v1/users/{admin_id}`，body `{"role":"USER"}` → 409 `AUTH012`；`GET /v1/auth/me` → `role=ADMIN`
3. `admin` 改自己的非角色字段：`PUT /v1/users/{admin_id}`，body `{"display_name":"管理员显示名"}` → 200；`role` 仍为 `ADMIN`
4. E（第二个管理员）尝试把 `admin` 改成 `USER` → 200（还有其他启用管理员，删除目标不是自己）；`admin` 的 token 下一次调 `GET /v1/users` → 403 `PM001`，`GET /v1/auth/me` → `role=USER`
5. E 尝试把 `admin` 改回 `ADMIN` → 200；`admin` 的 `GET /v1/auth/me` → `role=ADMIN`，`GET /v1/users` → 200
6. E 尝试停用自己 → 409 `AUTH012`；`admin` 停用 E → 200；E 的 token 调 `GET /v1/auth/me` → 401 `AUTH002`，E 登录 → 401 `AUTH001`（登录日志 `DISABLED`）
7. 仅剩 `admin` 为启用管理员时：`admin` 停用自己 → 409 `AUTH012`；`admin` 改自己角色 → 409 `AUTH012`
8. 重新启用 E（`status=ACTIVE`）→ 200（清理）

---

## TC-UM-005 停用与启用对登录、令牌和 API 密钥的影响
**级别：** P0
**前置：** 管理员已登录；已创建临时用户 F（`qa-um-status-<ts>`，完成首次改密；登录得到 token F_JWT，创建 API Key 得明文 F_KEY）

1. 管理员停用 F：`PUT /v1/users/{F_ID}/status`，body `{"status":"DISABLED"}` → 200；列表中 F `status=DISABLED`
2. F 的登录 token 调 `GET /v1/auth/me` → 401 `AUTH002`；F 的 API Key 调 `GET /v1/auth/me` → 401 `AUTH002`；F 的 API Key 调 `GET /v1/auth/api-keys` → 401
3. F 用正确密码登录 → 401 `AUTH001`（不返回 token）；登录日志有 F 的 `DISABLED` 记录（管理员在 `GET /v1/login-logs?keyword=qa-um-status-<ts>&result=DISABLED` 查看）
4. 管理员重新启用 F（`status=ACTIVE`）→ 200；F 的原登录 token 调 `GET /v1/auth/me` → 200；F 的原 API Key 调 `GET /v1/auth/me` → 200；F 用原密码登录 → 200
5. 管理员停用 F 后重复提交停用 → 200（幂等），不改变状态；重新启用 F 后删除 F 的 API Key（清理）
6. 停用 F（清理）

---

## TC-UM-006 重置密码：旧凭证失效、解除锁定、首次改密、删除 API 密钥
**级别：** P0
**前置：** 管理员已登录；已创建临时用户 G（`qa-um-reset-<ts>`，完成首次改密；登录得到 token G_JWT，创建 API Key 得明文 G_KEY）；另准备一名无关用户 H（`qa-um-other-<ts>`，完成首次改密并持有一个 API Key），用于确认重置不影响他人

1. 让 G 进入锁定：用错误密码登录 G 5 次（每次 401 `AUTH001`）；第 6 次用正确密码登录 G → 401 `AUTH001`；管理员查 `GET /v1/users?keyword=qa-um-reset-<ts>` → G `status=ACTIVE`、`locked_until` 非空且在将来
2. 管理员调 `PUT /v1/users/{G_ID}/password`，body `{"password":"ResetPass123"}` → 200，响应 `id=G_ID`
3. 管理员查列表：G 的 `locked_until=null`；`GET /v1/users?keyword=qa-um-reset-<ts>` 的 `status` 仍为 `ACTIVE`
4. G 的旧登录 token 调 `GET /v1/auth/me` → 401 `AUTH002`；G 的旧 API Key 调 `GET /v1/auth/me` → 401 `AUTH002`；G 的旧 API Key 调 `GET /v1/auth/api-keys` → 401
5. H 的 API Key 调 `GET /v1/auth/me` → 200（重置只影响目标账号）
6. 用旧密码登录 G → 401 `AUTH001`；用 `ResetPass123` 登录 G → 200 得新 token，`GET /v1/auth/me` → `password_change_required=true`；用该 token 调 `GET /v1/subjects` → 403 `AUTH010`
7. G 登录后 `GET /v1/auth/api-keys` → 403 `AUTH010`；G 调 `PUT /v1/auth/password`（`ResetPass123` → `QaTest123456`）→ 200 新 token；新 token 调 `GET /v1/auth/api-keys` → 空数组（重置删除了全部 API 密钥）；新 token 调 `GET /v1/subjects` → 200
8. 管理员查审计：`GET /v1/admin-audit-logs?action=RESET_PASSWORD&target_type=USER&target_id={G_ID}` → 一条，`target_key=qa-um-reset-<ts>`、`operator_id` 为管理员 id、`new_value` 含 `must_change_password` 与 `api_keys_revoked`，且 `old_value`/`new_value` 都不含 `ResetPass123`、`QaTest123456`、`$2a$`、`$2b$` 或任何 JWT
9. 停用 G、H（清理）

---

## TC-UM-007 用户组增删改查、成员与内置全员组
**级别：** P0
**前置：** 管理员已登录；已创建临时用户 I1、I2（完成首次改密）

1. `GET /v1/user-groups` → 200，第一条为内置全员组：`id=ALL_USERS`、`name=ALL_USERS`、`built_in=true`、`member_count` 为全部账号数（≥2）
2. 创建用户组：`POST /v1/user-groups`，body `{"name":"质量部-<ts>","description":"质量检查"}` → 200 返回 `id`；列表中该组 `built_in=false`、`member_count=0`
3. 重名（大小写/空格不同）：再次创建 `{"name":" 质量部-<ts> "}` → 400 `CM001`，`message` 含 `user group name already exists`
4. 保留名：创建 `{"name":"all_users"}` 或 `{"name":"ALL_USERS"}` → 400 `CM001`，`message` 含 `reserved user group name`；`{"name":""}` / `{"name":"   "}` → 400
5. 加成员：`POST /v1/user-groups/{组 id}/members`，body `{"user_ids":["<I1_ID>","<I2_ID>"]}` → 200；`GET /v1/user-groups/{组 id}/members` → 2 条（`id`、`name`、`display_name`）；组列表 `member_count=2`
6. 重复加同一成员 → 200 幂等，成员仍为 2 条；`user_ids` 为空数组 → 400 `CM001`；含空白字符串 → 400 `CM001`；含不存在的用户 id → 400 `CM001`（不新增任何成员，原成员不变）
7. 移出成员：`DELETE /v1/user-groups/{组 id}/members/{I1_ID}` → 200；成员列表仅 I2，`member_count=1`；再移出不在组内的 I1 → 404，不得 500
8. 改名：`PUT /v1/user-groups/{组 id}`，body `{"name":"质量部改名-<ts>","description":"新描述"}` → 200；列表组名与描述更新；改名与已有组重名 → 400
9. 内置全员组保护：`PUT /v1/user-groups/ALL_USERS` → 400 `CM001`（`built-in group cannot be modified`）；`DELETE /v1/user-groups/ALL_USERS` → 400；`POST /v1/user-groups/ALL_USERS/members` → 400（`built-in group cannot change members`）；`DELETE /v1/user-groups/ALL_USERS/members/{I1_ID}` → 400；列表仍只有一条 `ALL_USERS`
10. `GET /v1/user-groups?keyword=质量部` → 200，第一条始终是内置全员组 `ALL_USERS`，其余只返回名称含该关键词的组（改名后的 质量部改名-<ts> 应包含）；`keyword=%` / `_` → 通配符按字面匹配，不返回不含该字面字符的组（`ALL_USERS` 仍在第一条）
11. 删除用户组：`DELETE /v1/user-groups/{组 id}` → 200；列表不再包含；`GET /v1/user-groups/{组 id}/members` → 404；`GET /v1/users?keyword=qa-um-group` 中 I1、I2 的 `groups` 不再含该组
12. 停用 I1、I2（清理）

---

## TC-UM-008 Excel 批量导入：模板、预检、错误行与整批回滚
**级别：** P0
**前置：** 管理员已登录；已创建用户组 `导入组-<ts>`；已存在临时用户 X（`qa-um-import-existing-<ts>`，完成首次改密）

> 模板第 1 行表头为 `姓名（必填）`、`登录名（必填）`、`初始密码（必填）`、`部门`、`组织`、`角色`、`用户组`（选填），数据从第 2 行开始。导入只新建账号、不修改已有账号；任何一行有错整批不导入。`登录名` 与 `初始密码` 两列为文本格式。

1. 管理员 `GET /v1/users/import/template` → 200，`Content-Type` 为 xlsx，`Content-Disposition` 含 `user-import-template.xlsx`；下载后打开第一个工作表名 `人员导入`，表头为上述 7 列（登录名/初始密码列单元格格式为文本 `@`）；第二个工作表 `填写说明` 含「导入的账号首次登录须改密」「内置的“全员”不能填写（全员不需要添加成员）」「每个文件最多 500 行数据」
2. 用模板填 2 行合法数据（姓名/登录名 `qa-um-import-a-<ts>`、`qa-um-import-b-<ts>` / 初始密码 `ImportPass123` / 部门 `生产部` / 组织 `一厂` / 角色留空与 `USER` / 用户组 `导入组-<ts>` 与留空），调 `POST /v1/users/import/preview`（multipart `file`，`Accept-Language: zh-CN`）→ 200：
   - `total=2`、`valid=2`、`invalid=0`、`initial_status=ACTIVE`、`password_change_required=true`、`notice` 含「导入的账号首次登录须改密」
   - `rows` 每项含 `row_number`（2、3）、`name`、`display_name`、`role`（留空行归一为 `USER`）、`org`、`dept`、`groups`、`errors`（空数组）
   - 响应体不包含任何初始密码明文；此时用该登录名查用户列表 `total=0`（预检不落库）
3. 正式导入同一文件 `POST /v1/users/import` → 200：`created=2`、`initial_status=ACTIVE`、`password_change_required=true`、`message` 非空；列表中两个账号存在且 `status=ACTIVE`、`role=USER`；账号 `qa-um-import-a-<ts>` 属于 `导入组-<ts>`
4. 导入账号用 `ImportPass123` 登录 → 200，`GET /v1/auth/me` → `password_change_required=true`；用该 token 调 `GET /v1/subjects` → 403 `AUTH010`
5. **已存在登录名**：构造两行文件——第 2 行登录名用 `qa-um-import-existing-<ts>`，第 3 行用新登录名 `qa-um-import-c-<ts>`（其余合法）。`POST /preview`（`zh-CN`）→ 200，`total=2`、`valid=1`、`invalid=1`，`rows[0].errors[0]` 为 `row_number=2`、`column=登录名`、`type=NAME_EXISTS`、`message` 非空；`rows[1].errors=[]`
6. 对该文件 `POST /v1/users/import`（`zh-CN`）→ **409 `AUTH013`**，`message`=`导入文件有错误行：共 1 行，未创建任何账号`，`errors` 与预览一致；响应体不含任何密码；查 `qa-um-import-c-<ts>` 不存在（整批不写）；既有 X 的 `display_name`/属性未被修改
7. **文件内重复**：两行使用相同登录名 → `preview` 两行都报 `type=NAME_DUPLICATED`（`column=登录名`）；导入返回 409 `AUTH013`
8. **其他行内错误**（各构造一行，其余列合法）：
   - 登录名写成数字单元格 → `type=NOT_TEXT`，`column=登录名`
   - 初始密码写成数字单元格 → `type=NOT_TEXT`，`column=初始密码`
   - 角色填 `BOSS` → `type=ROLE_UNKNOWN`，`column=角色`
   - 用户组填不存在的组名 → `type=GROUP_NOT_FOUND`，`column=用户组`（导入不会自动建组；不存在的组名在导入后仍不存在）
   - 初始密码 `Short1` → `type=PASSWORD_INVALID`，`column=初始密码`
   - 姓名为空 → `type=REQUIRED`，`column=姓名`
   - 字段超长（如姓名 65 个字符）→ `type=TOO_LONG`
9. **行数上限**：501 行数据（表头后 501 条）调 `preview`（`zh-CN`）→ 400 `CM001`，`message` 含「500 行」；`POST /v1/users/import` 同一文件 → 400 `CM001`，未创建账号；500 行合法文件 `preview` → 200，`total=500`、`valid=500`
10. 非 xlsx / 空文件 / 缺表头（如删掉 `登录名` 列）上传 `preview` → 400 `CM001`，`message` 说明文件不可读或缺少必填列
11. **仅管理员**：普通用户（token 或 API Key）调 `GET /v1/users/import/template`、`POST /v1/users/import/preview`、`POST /v1/users/import` → 均 403 `PM001`
12. 清理：停用导入出的账号（`qa-um-import-a/b-<ts>` 等）

---

## TC-UM-009 登录日志与管理操作审计日志
**级别：** P1
**前置：** 管理员已登录；已创建临时用户 K（`qa-um-log-<ts>`，完成首次改密）；记录当前时间戳（UTC）

1. 用 K 的登录名 + 错误密码登录 1 次 → 401 `AUTH001`；用不存在的登录名 `qa-um-ghost-<ts>` 登录 → 401 `AUTH001`；用 K 的正确密码登录 → 200
2. 管理员 `GET /v1/login-logs?keyword=qa-um-log-<ts>&page=1&size=20` → 200 分页结构；至少含 K 的 `BAD_PASSWORD` 与 `SUCCESS` 两条，按 `created_at` 倒序；字段：`id`、`login_name`、`user_id`（`SUCCESS`/`BAD_PASSWORD` 为 K 的 id）、`result`、`client_ip`、`peer_ip`、`user_agent`、`created_at`；`UNKNOWN_USER` 记录的 `user_id` 为 null（用 `keyword=qa-um-ghost-<ts>` 查）
3. `result=BAD_PASSWORD` 筛选 → 仅返回 `BAD_PASSWORD`；`from`/`to` 传 ISO 时间（如起始时间到当前时间）→ 返回该窗口内的记录；`from` 晚于或等于 `to` → 400 `CM001`
4. 管理员对 K 做一次改名（`PUT /v1/users/{K_ID}`，`display_name` 改为新值）与一次停用再启用（`status`），然后 `GET /v1/admin-audit-logs?target_type=USER&target_id={K_ID}&page=1&size=50` → 至少含 `CREATE`、`UPDATE`、`DISABLE`、`ENABLE` 记录；字段：`id`、`created_at`、`target_type`、`target_id`、`target_key=qa-um-log-<ts>`、`action`、`old_value`、`new_value`、`operator_id`、`operator_name`、`client_ip`、`peer_ip`；`old_value`/`new_value` 不含密码、哈希
5. `action=UPDATE&target_type=USER&target_id={K_ID}` 精确筛选 → 只返回 UPDATE 记录；`operator` 传管理员登录名 → 能查到；`keyword` 传 `%` → 按字面匹配
6. 普通用户（token 或 API Key）调 `GET /v1/login-logs`、`GET /v1/admin-audit-logs` → 403 `PM001`；未带凭证 → 401 `AUTH009`
7. 停用 K（清理）

---

## TC-UM-010 人员管理接口仅管理员可调用
**级别：** P0
**前置：** 管理员已登录；已创建临时用户 L（`qa-um-deny-<ts>`，完成首次改密，保留其登录 token 并创建一个 API Key）；另有一个普通用户 M 作为操作目标

1. 对 L 的登录 token 与 L 的 API Key 分别调用下列接口，均预期 **403 `PM001`**：
   - `GET /v1/users`、`GET /v1/users/search?keyword=x`、`POST /v1/users`、`PUT /v1/users/{M_ID}`、`PUT /v1/users/{M_ID}/status`、`PUT /v1/users/{M_ID}/password`
   - `GET /v1/user-groups`、`POST /v1/user-groups`、`PUT /v1/user-groups/ALL_USERS`、`DELETE /v1/user-groups/ALL_USERS`、`POST /v1/user-groups/ALL_USERS/members`、`DELETE /v1/user-groups/ALL_USERS/members/{M_ID}`
   - `GET /v1/login-logs`、`GET /v1/admin-audit-logs`
   - `GET /v1/users/import/template`、`POST /v1/users/import/preview`、`POST /v1/users/import`
2. 未带凭证调 `GET /v1/users` → 401 `AUTH009`；带无效 token → 401 `AUTH002`
3. 校验未产生副作用：管理员查 M 仍为 `ACTIVE`、角色与显示名未变；不存在由被拒请求创建的账号或用户组
4. L 自己仍可调用开放接口：`GET /v1/auth/me` → 200、`GET /v1/subjects` → 200、`GET /v1/auth/api-keys` → 200
5. 停用 L（清理）
