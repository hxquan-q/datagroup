# 项目三　本体多跳查询

[返回总计划](semantic-workbench-iteration.md#问数能力建设计划) · [评测题集](qa-evaluation.md) · [检索方案](metric-retrieval.md)

## 摘要

**目标**是让业务人员直接问“按产品大类统计销售额”。当销售明细与产品大类需要经过产品和子类关联时，平台能解释选用了哪几张表、按哪些列连接，以及为何可以安全汇总。

**架构与技术**在现有 Java 结构化指标编译过程中引入唯一的路径规划函数。使用已确认的概念关系和表关联生成有序步骤，继续交给 `StructuredMetricSqlBuilder` 生成参数化 SQL，由现有执行管线校验和执行。参考 [WodenBase 的图检索示例](https://github.com/yzsind/wodenbase/blob/67a99bdc801b2cc3da4d2a1a3ddecbeda045dabc/examples/graph-rag/retrieve.py#L31-L55) 中从已知对象沿关系查证据的思路，聚合安全规则由本项目定义。

**范围**仅支持同一主题、同一业务数据源、已映射的结构化指标维度。保留事实表本列和已有直连判断。首期最多 3 条边，支持分组、过滤及权限维度。跨源关联、自由路径输入、自动预聚合、复合连接键、模板 SQL 改写和对象实例浏览留待单独评估。

**验证**依赖 E3 的样本和 F1、F2 的版本边界。按 [项目规则](../../AGENTS.md) 先用当前一跳实现复现三跳失败，补齐拒绝与权限用例，再开发并从预览、校验、发布、问数和外部 MCP 逐一复验。

## 1　能手算的首条业务路径

依据 [AdventureWorks 表结构](../../examples/adventureworks-dw/schema.sql#L142) 和 [销售事实表的外键](../../examples/adventureworks-dw/schema.sql#L316)。下图的每条边均沿销售明细到上级分类方向读取。

```mermaid
flowchart LR
    F[销售明细] -->|ProductKey| P[产品]
    P -->|ProductSubcategoryKey| S[产品子类]
    S -->|ProductCategoryKey| C[产品大类]
```

在隔离业务库建立最小样本。以下是计划使用的合成数据，金额不代表示例数据库的实际销售情况。

| 明细 | 产品 | 子类 | 大类 | 金额 |
| --- | --- | --- | --- | ---: |
| 1 | P1 | S1 | Bikes | 60 |
| 2 | P1 | S1 | Bikes | 40 |
| 3 | P2 | S2 | Accessories | 50 |
| 4 | P3 | 空 | 空 | 25 |

P1 等是样例中的业务简称，物理键沿用表定义的整数类型。指标 `sales_amount` 的事实表为 `factinternetsales`，度量表达式为 `SUM(f.SalesAmount)`。把 `category` 映射到 `dimproductcategory.EnglishProductCategoryName`，把相应的产品、子类和大类维度都加入 `allowed_dimensions`。配置四个概念并把三条概念关系分别绑定至已确认的表关联，指标标记到销售明细概念。

验收结果为 Bikes 100、Accessories 50、空分类 25，合计 175。空分类的底层值保持 SQL `NULL`，展示为“未分类”。只按 Bikes 过滤返回 100。若维度同时用于行权限，未分类行缺少已授权的分类值时不能出现在结果中。

## 2　把业务概念和物理连接对上

[OntologyGraph.Edge](../../backend/core/src/main/java/com/dati/semantic/domain/model/OntologyGraph.java#L16) 已保存 `tableRelationId`，而 [TableRelationDraft](../../backend/core/src/main/java/com/dati/mcp/domain/model/McpServiceSnapshot.java#L168) 尚未保存自身关系 ID。[当前规划器](../../backend/core/src/main/java/com/dati/mcp/domain/service/StructuredMetricSqlBuilder.java#L429) 以事实表和目标维表直连为前提。两者之间需要可核验的绑定。

| 事实来源 | 拟实施的改动 | 不能据此推断的内容 |
| --- | --- | --- |
| `OntologyGraph.Node / Edge / MetricTag` | 从指标标签找到事实概念，按概念关系取得起止概念、关系名称和对应表关联 ID | 概念名称相似、两表同名列都不能生成连接 |
| `McpServiceSnapshot.TableRelationDraft` | 补 `tableRelationId`，冻结关联两端连接列是否具有可验证的单列唯一性。以来源表 ID、列、方向、修订和基数为准 | 关系默认基数、主键候选、复合主键中的一个分量均不足以证明唯一 |
| `McpTableRelationSnapshotService`、`McpServiceSnapshotMapper` | 用现有列和键元数据构建快照。首期至少支持单列物理主键。其他唯一键只在可确认整个唯一约束仅含该列时采用 | 元数据不足则新多跳路径不可执行，不能因声明为多对一而放行 |
| `MetricDimension` 和 `MetricDraft` | 沿现有维度映射解析目标表和列，事实概念从本体标签读取。按数据源、schema、表名唯一定位，内部使用表 ID | 同名跨 schema、同表多个业务角色无法唯一判断时拒绝猜测 |

身份证据与执行证据分开。概念关系决定业务上能否沿边走，表关联决定连接列，物理键证据判断目标是否唯一，当前授权决定能否读取。所有检查以当前调用的可见集合为边界。

## 3　路径规划规则

建议在 `backend/core/src/main/java/com/dati/mcp/domain/service/` 提取 `MetricJoinPlanner.java`，接收指标、已确认关系、可见本体和作用域，按维度输出有序路径或明确拒绝原因。将 `StructuredMetricSqlBuilder.resolveJoin` 的判断迁入同一处，删除重复寻路。现有 SQL 生成器保留表达式、时间处理、参数和连接渲染。

1. **本表与直连优先。** 维度就在事实表时不生成连接。有已确认直连时沿用当前唯一性、方向、基数与标识符判断。直连歧义或被拒绝时不绕行，只有无直连时才尝试多跳。
2. **确定可用边。** 用 `subjectId + tableRelationId` 对齐概念边与表关联，两端概念对应的实际表必须吻合。限制同主题、同数据源、冻结范围内的表和列。物理关联方向与遍历相反时换算基数，并对照概念关系方向。反向的一对多只有在换算后为多对一且目标键唯一时才允许。
3. **有界遍历。** 从事实概念按关系 ID 稳定顺序广度优先遍历，最多三跳。每条路径单独记已访问的表，防止环路。不同路径可以经过同一张表。只按完整有向关系 ID 序列去重，不能按最终表去重。最多检查 1,000 次邻接边，超过预算时明确拒绝，不能用未完成搜索中的第一条路径。
4. **校验和歧义。** 新增多跳的每一步只允许一对一、多对一，必须有目标唯一性证据。整条路径仅一条合法候选时采用。发现第二条合法候选立即返回歧义，不能让排名、最短距离或模型偏好决定口径。若没有合法路径，区分断路、基数放大、证据不足、不可用的列与搜索超限。
5. **生成 SQL。** 从 `f` 开始，按有向路径前缀分配别名，同一个前缀只连接一次。不同路径到达同一表不能共用别名。普通维度使用 `LEFT JOIN`，分组和过滤引用最后一步别名。仅为本次实际分组、传入过滤、强制权限过滤生成连接，未使用的可选维度不增加扫描。
6. **复用现有执行。** `QueryMetricExecutor` 保留维度白名单、授权交集、时间窗、首检去重和参数校验。继续走 `ParameterizedSqlExecutor` 和 `QueryExecutionPipeline` 的参数绑定、行策略、执行计划、超时、行数和字节限制。权限维度无法解析时直接拒绝，不能省略过滤或回退为原始 SQL。

评分和路径安全彼此独立。项目二命中某个产品概念，只能推荐业务指标，不能自动批准该概念对应的连接。

## 4　预览、发布和权限使用同一条路径

| 入口 | 接入点与预期 |
| --- | --- |
| 草稿预览 | `MetricService.getMetricJoinPlan` 和 `GET /v1/metrics/{id}/join-plan` 读取可见草稿图及关联。返回每个维度的完整路径或拒绝原因 |
| 控制台工具测试 | `McpToolTestService` 为检查和执行提供同一份可读草稿关系及本体。由 `InspectMetricExecutor` 生成可分组维度、可过滤字段和示例 |
| 校验用例 | `ValidationCaseService.validationScope / executeMetric` 同时组装本体和表关系。数值及对账仍按现有单行规则，分组采用组数断言、按类过滤的单值断言和集成测试的逐行对照 |
| 发布前与发布时 | `SubjectPublishGate.inspectDraft`、`inspectFrozenPermissionBindings`、`McpServicePublishService` 在草稿和最终候选分别验证。检查权限路径的全部表、连接列、末端过滤列、来源和冻结范围。普通可选维度不可用时返回诊断，不新增全局阻断；若启用的校验失败则按原规则处理 |
| 已发布执行 | `PublishedToolDispatcher` 的 `QUERY_METRIC` 也传递当前可见本体。`InspectMetricExecutor` 和 `QueryMetricExecutor` 使用同一个规划器，禁止运行时回查草稿关系。服务密钥对依赖个人授权的指标仍须拒绝 |

当前 `PermissionBinding` 只有首尾表及目标列。改为携带实际路径中的表和连接列，逐段与当前目录和候选范围核对。中间表的行策略必须生效。出现权限错误时只说明当前不可用，受限对象的名称和连接列不可通过拒绝消息泄露。

同步更新 `ValidationCaseService.relationFingerprint` 和 `McpServicePublishService` 的关联差异计算。指纹使用稳定顺序，包含关系 ID、方向、两端表列、基数、修订、唯一性证据，以及影响选路的概念映射、概念关系绑定和指标标签。只改显示名称不应改变路径证据。草稿与冻结候选使用同一算法，证据过期后重新校验。首次采用新指纹时需列出受影响主题，安排重跑后再发布。

## 5　接口和使用体验

保持 `join_paths` 和 `join_rejections` 两个集合。拟将 `MetricInspection.JoinPath` 调整为维度名和有序 `steps`，拒绝对象的 `candidates` 使用同一结构。每步列出关系标识、业务名称、方向调整后的左右 schema、表、列和基数。直接关联也用一个步骤表达。以下是三跳检查结果的一段示意。

```json
{
  "dimension": "category",
  "steps": [
    {"table_relation_id":"r1","fact_table":"factinternetsales","fact_column":"ProductKey","dimension_table":"dimproduct","dimension_column":"ProductKey","cardinality":"MANY_TO_ONE"},
    {"table_relation_id":"r2","fact_table":"dimproduct","fact_column":"ProductSubcategoryKey","dimension_table":"dimproductsubcategory","dimension_column":"ProductSubcategoryKey","cardinality":"MANY_TO_ONE"},
    {"table_relation_id":"r3","fact_table":"dimproductsubcategory","fact_column":"ProductCategoryKey","dimension_table":"dimproductcategory","dimension_column":"ProductCategoryKey","cardinality":"MANY_TO_ONE"}
  ]
}
```

这是 beta 阶段的响应结构变化。后端、OpenAPI、前端和 MCP 示例在同一批次切换，更新直接消费方并移除旧的扁平路径解析。历史快照缺乏新证据时不能开启新的多跳执行，原有直连仍按直连规则判断。需要多跳的服务应刷新元数据、重新校验并发布。已有快照不从当前草稿补关系 ID。

沿用 [MetricJoinDiagnostics.vue](../../frontend/src/components/subject/MetricJoinDiagnostics.vue)，在指标工作台和工具测试共用相同展示。先显示业务路径，再按需展开表列和每步基数。现有直连拒绝码保留意义，新增多跳拒绝码统一进入 `MetricInspection.JoinRejectionCode`、前端类型和中英文翻译。

| 状态 | 用户看到的结果及可采取的操作 |
| --- | --- |
| 路径唯一 | 展示“销售明细 → 产品 → 产品子类 → 产品大类”，允许核对每步连接键 |
| 缺少已确认关系 | 指出缺失的映射或目标维度，引导回到概念或表关联编辑 |
| 多条可用路径 | 并列显示两条有权查看的候选，要求建模人员消除歧义后重新校验，不允许模型代选 |
| 可能重复计数、唯一性未知 | 指明受影响步骤，提示核对目标表唯一键或刷新元数据 |
| 权限不足或版本变化 | 区分不可访问与需重新发问。不能把失败展示为 0 或无数据 |

## 6　实施清单

| 任务 | 定义方、消费方与改动 | 完成条件 |
| --- | --- | --- |
| J1　冻结关系证据，1–2 人日 | 改 `McpServiceSnapshot.java`、`McpServiceSnapshotMapper.java`、`McpTableRelationSnapshotService.java` 与发布差异。同步表关联构造器、测试夹具和导入后重建的本地 ID | 快照写入、读回和回滚可重建同一关联。跨环境导入后不依赖导出库的物理 ID |
| J2　规划与诊断，2–3 人日 | 先加 `MetricJoinPlannerTest.java`，再实现规划器、`MetricInspection.java`、`InspectMetricExecutor.java`、`MetricService.java`。给每个拒绝原因补用例 | 本表、直连、两跳、三跳、歧义、反向、环路、跨源、超限、复合键和未知基数均有明确结果 |
| J3　执行与发布，3 人日 | 改 `StructuredMetricSqlBuilder.java`、`QueryMetricExecutor.java`、工具上下文构建方、`ValidationCaseService.java`、`SubjectPublishGate.java`。按路径前缀复用别名，校验全部中间表 | 预览、草稿执行与冻结查询使用相同的连接列。单跳、时间和首检口径无回归。缺失权限边时发布或执行拒绝 |
| J4　同步消费方，1–2 人日 | 更新 `frontend/src/api/metric.ts`、`api/mcp-tool-test.ts`、`MetricJoinDiagnostics.vue`、`MetricDefinitionHeader.vue`、`MetricInspectionResult.vue`、`locales/zh.ts`、`locales/en.ts`。按 `scripts/fetch-openapi.sh` 流程刷新接口和工具快照 | 在工作台和工具测试读到相同的完整路径、拒绝原因。检查浅色、深色、1366×768、窄屏和键盘导航 |

## 7　验收与回退

| 编号 | 用例 | 预期 |
| --- | --- | --- |
| J-A | 不分组、按产品、按子类、按大类 | 分别使用 0、1、2、3 条连接。每种分组方式的合计都应等于事实表总额 175，空分类不丢失 |
| J-B | 同时选子类和大类，另按大类过滤 | 公共前缀只连接一次；Bikes 仅返回 100。检查生成的 SQL 与独立手写参考查询 |
| J-C | 分别构造两条合法多跳路径、含环图、仅四跳可达的图 | 多路径拒绝；环不会死循环；超出范围时不执行无约束查询 |
| J-D | 调反关系方向、目标键不唯一、复合键仅取一列、同名跨 schema | 换算后只接收安全方向，无法唯一确定时拒绝。失败路径不得向业务库发送汇总 SQL |
| J-E | 权限维度在末端、中间表缺列或被移出范围、撤销权限 | 用户只获准 Bikes 时总额为 100。必要边缺失阻断发布或执行。外部服务密钥不冒充用户 |
| J-E2 | 使用非管理员登录用户，末端权限一直仅允许 Bikes。先确认能看到 100，再只对中间表 `dimproduct` 启用排除 P1 的行策略 | 按大类分组后应没有可见分组。不得返回 Bikes 的 100，也不能把该金额挪到空分类。移除测试策略后恢复 100。用 `RowPolicyExecutorIntegrationTest` 和实际问数入口分别验证 |
| J-F | 校验后替换概念绑定、改关系、重发、恢复历史服务 | 旧校验证据失效，重新校验后才能发布。既有快照不受草稿变更影响，缓存不能混用版本 |

**J4 界面回归。** [指标工作台用例](../../frontend/src/components/subject/__tests__/metricWorkbench.browser.mjs#L157) 与 [MCP 工具测试用例](../../frontend/src/components/mcp-service/__tests__/mcpToolsCatalog.browser.mjs#L665) 当前都返回空路径。保留空态用例，分别新增非空的三步路径和两条歧义候选响应。两端逐步断言表列顺序、关系名和基数，核对两条候选不会合并。切换指标或重试失败后不能残留上一条路径，歧义维度不能出现在可执行示例中。

在项目开发容器根目录运行。`MetricJoinPlannerTest` 为计划新增。`QueryMetricMysqlTest` 需要预配置隔离的 MySQL 测试环境，环境条件不满足而跳过时不能宣称已验证 MySQL。浏览器用例需要容器内已有可访问的回环地址预览和 Chromium。

```bash
mvn -pl backend/core -am -Dtest=MetricJoinPlannerTest,InspectMetricExecutorTest,QueryMetricExecutorTest,MetricServiceTest,McpServiceSnapshotMapperTest,McpTableRelationSnapshotServiceTest,ValidationCaseServiceTest,SubjectPublishGateTest -Dsurefire.failIfNoSpecifiedTests=false test
mvn -pl backend/core -am -Dtest=QueryMetricMysqlTest,RowPolicyExecutorIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test
mvn -pl backend/app -am -Dtest=FrozenPermissionBindingTest,FrozenPermissionCatalogTest,McpFrozenValidationPublicationTest,PublishValidationEvidenceHttpTest,McpSnapshotRecoveryHttpTest,SemanticPackageHttpTest,PublishedMcpAgentWorkflowTest -Dsurefire.failIfNoSpecifiedTests=false test
cd frontend
pnpm typecheck
pnpm test
node --test src/components/subject/__tests__/metricWorkbench.browser.mjs src/components/mcp-service/__tests__/mcpToolsCatalog.browser.mjs
```

回退前先列出依赖多跳的已发布指标，禁止直接降级后跳过权限过滤。停止试用服务上的新查询，恢复已验证可用的单跳服务内容，确认恢复产生的新版本与授权，再同步回退后端、接口定义和前端。按 J-A、J-E、J-F 重跑。没有安全单跳定义的服务保持停用并列明原因。
