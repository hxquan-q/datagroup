# MCP 工具错误自愈与止损矩阵

XIAOAI MCP 工具执行失败时返回 `isError: true`，并在响应 `_meta["datagroup/errorCode"]` 中携带标准错误码。按以下规则处置，**同类错误最多修正重试 1–2 次，严禁死循环撞库**。

| 错误码 (`datagroup/errorCode`) | 根因 | 标准处置 | 是否允许重试 |
|---|---|---|---|
| `SCAN_LIMIT_EXCEEDED` | 触发大表时间窗护栏或 EXPLAIN 预估扫描行数超限 | 先看错误提示要求的时间列/索引列，必要时用 `search_objects` 查表 DDL 确认索引，补齐时间窗或高选择性索引条件后再查；**禁止改写等价 SQL 硬撞全表** | 调整条件后最多 2 次 |
| `PARAM_MISSING` / `PARAM_INVALID` | 工具参数缺漏、类型不符或维度名非法 | 指标调用先重读 `inspect_metric` 返回的 `parameters` / `groupable_dimensions` / `filterable_fields`；其他工具核对 `inputSchema`（常见坑：`get_table_schema.tables` 必须是对象数组，`execute_query_batch.params` 必须是二维数组） | 修正参数后最多 1 次 |
| `ENTITY_NOT_FOUND` | 指标/表/列/术语不存在于当前发布快照 | 改用 `search_tables_and_terms` 重新按 2–4 个关键词定位，不要凭记忆或本地旧笔记猜名 | 重新定位后最多 1 次 |
| `DATA_SOURCE_NOT_FOUND` | 传入的 `data_source_id` 不存在或不在服务范围内 | 从 `initialize.instructions` 或 `search_tables_and_terms` 返回值中读取真实 `data_source_id` | 修正 ID 后 1 次 |
| `SQL_EXECUTION_ERROR` | 语法错误、列名不存在、方言不兼容或查询超时 | 调 `get_table_schema` 核对真实列名与类型，按数据源方言（常见为 MySQL）修正；若因超时失败，缩小时间窗或拆小聚合粒度 | 修正后最多 2 次 |
| `SCOPE_VIOLATION` | 访问了服务数据范围之外的表/数据源 | 明确向用户说明该数据不在当前问数服务的授权范围内，列出当前可查的替代维度或建议联系管理员扩容 | 否（直接止损） |
| `SQL_POLICY_VIOLATION` | 触发只读/多语句/系统库 SQL 策略拦截 | 改为单条只读 `SELECT` 且不查 `information_schema` / 系统库；若是写操作请求则直接拒绝并说明本服务仅支持只读查询 | 改写合法查询 1 次 |
| `USER_IDENTITY_REQUIRED` | 该指标/自定义工具/行权限表要求个人登录态，服务密钥无用户身份 | 直接如实说明需要平台登录态权限（建议在平台内置问数查询，或由管理员配置独立隔离服务），**严禁尝试绕过** | 否（直接止损） |
| `ROW_PERMISSION_DENIED` / `ROW_POLICY_ENFORCEMENT_FAILED` / `ROW_POLICY_WRITE_UNSUPPORTED` | 行级权限未授权或行策略无法应用 | 直接向用户说明数据权限受限，联系管理员检查行权限配置 | 否（直接止损） |
| `DATA_SOURCE_UNAVAILABLE` | 底层业务数据库不可达或连接异常 | 立即停止后续探查，向用户汇报数据源当前不可用并建议联系数据源负责人排查 | 否（直接止损） |
| `TIME_ZONE_UNAVAILABLE` | MySQL 缺少时区表导致指标时区无法解析 | 立即停止并明确提示需要 DBA 加载 MySQL 时区表或调整指标时区配置 | 否（直接止损） |
| `TOOL_NOT_FOUND` / `TOOL_DISABLED` | 工具未在当前已发布版本启用 | 检查 `tools/list` 当前实际暴露的工具，改走可用链路（如无 `query_metric` 时走 `get_table_schema` + `execute_sql`） | 换可用工具 |

---

## 常见非错误陷阱（`isError: false` 但必须警惕）

1. **`truncated: true`（结果截断）**：
   - 表示查询命中了行数或字节上限，**绝对不能把返回行当全量做求和、计数或排名**。
   - 处置：改用 SQL `GROUP BY` / `COUNT` / `SUM` 在库内聚合，或按时间/组织分片重查，并在回答中明确告知用户是否已全量统计。
2. **批查询部分失败（`execute_query_batch`）**：
   - 批查询单步失败不会中止整批，需逐条检查每个 `steps[i].success`；仅对失败且必需的步骤修正重跑，不要整批盲目重发。
3. **连接器/协议握手异常（HTTP 400/401/403/503）**：
   - 401：服务密钥缺失、过期或被轮换，提示用户更新连接器配置；
   - 403：来源 IP 不在白名单或 Origin 受限，提示管理员检查服务访问策略；
   - 503：服务已停用，提示管理员在平台重新启用；
   - 任何连接器故障均**禁止手写 `curl`/脚本绕过连接器**。
