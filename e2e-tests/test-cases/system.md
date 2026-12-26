# 系统配置 - 端到端测试

## TC-SYS-001 获取系统配置
**级别：** P1
**前置：** 已准备可登录的普通用户 `qa_user`（test-data.yaml `users.qa_user`，完成首次改密）或管理员。

1. 不携带凭据请求 `GET /v1/system/config`，确认状态码为 401、错误码为 `AUTH009`，响应头包含 `WWW-Authenticate: Bearer`。
2. 使用该普通用户登录，携带 Bearer token 再次请求同一接口，确认状态码为 200（`/v1/system/config` 对普通用户开放），响应体包含 `chinook.e2e.system.expected_config_keys` 列出的字段。
3. 检查 `column_value_sample_limit` 和 `column_value_length_limit` 都是正整数。
4. 核对 `supported_database_types` 中的类型、显示名称、默认端口和 JDBC 地址模板。MySQL 和 MariaDB 的默认端口为 3306，PostgreSQL 为 5432，ClickHouse 为 8123，Doris 为 9030。每个类型只出现一次，模板端口与该类型的默认端口一致。
