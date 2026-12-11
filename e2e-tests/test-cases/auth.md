# 认证 - 端到端测试

> 平台不开放自助注册与游客访问：账号由部署方预置（如 admin），e2e 直接使用 test-data.yaml 中的预置账号登录。

## TC-AUTH-002 错误密码登录
**级别：** P1
**前置：** 预置用户存在

1. 用 test-data.yaml 中 qa_user 的 name + 一个错误密码登录
2. 预期返回 400 或 401，不应返回 token

---

## TC-AUTH-003 获取当前用户信息
**级别：** P1
**前置：** 已登录

1. 获取当前登录用户的信息（GET /v1/auth/me）
2. 预期返回用户对象，其 name 字段与登录用户一致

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

---

## TC-AUTH-011 注册与游客入口已关闭
**级别：** P1
**前置：** 无

1. POST /v1/auth/register 带任意合法 body
2. 预期 401（AUTH009：该路径不在免认证白名单中，未带 token 一律拦截）
3. POST /v1/auth/guest 同理预期 401
