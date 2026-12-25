# 语义管理模块架构（Semantic Management）

## 业务概述

语义管理模块为 XIAOAI 提供**数据语义元数据**能力，帮助用户将数据库中的表、字段赋予业务含义：

- **Subject（主题）**：归属于某个数据源的业务主题，如"客户分析"、"销售报表"
- **Term（术语）**：主题下的业务词汇，如"客户"、"营收"
- **TermRelation（术语关联）**：将术语绑定到具体的表（TABLE 级）/ 字段（FIELD 级）

```
Subject (1) ─────< SubjectTable (M:N) >───── (1) TableInfo
   │
   └────< Term (M:1)
            │
            └────< TermRelation (M:1)
                        ├── TABLE
                        ├── FIELD
```

同时维护 Elasticsearch 索引（`SemanticSearchDocument`）实现跨语义实体的全文搜索。

## 后端架构

### 目录结构

```
backend/src/main/java/com/dati/semantic/
├── domain/
│   ├── SemanticEntityType.java          # 枚举：SUBJECT/TABLE/FIELD/FIELD_VALUE/TERM（ES 文档类型）
│   ├── TermRelationType.java            # 枚举：TABLE/FIELD（术语关联目标类型）
│   ├── model/
│   │   ├── Subject.java                 # 主题领域模型
│   │   ├── Term.java                    # 术语领域模型
│   │   └── TermRelation.java            # 术语关联领域模型
│   └── service/
│       ├── SubjectService.java          # Subject 业务逻辑
│       ├── TermService.java             # Term 业务逻辑
│       └── SemanticIndexService.java    # ES 索引封装
│
├── repository/
│   ├── po/                              # 持久化对象（JPA 实体）
│   │   ├── SubjectPO.java
│   │   ├── TermPO.java
│   │   ├── TermRelationPO.java
│   │   ├── SubjectTablePO.java          # 主题-表关联
│   │   └── SemanticSearchDocument.java  # ES 文档
│   ├── dao/                             # 数据访问
│   │   ├── SubjectDAO.java
│   │   ├── TermDAO.java
│   │   ├── TermRelationDAO.java
│   │   ├── SubjectTableDAO.java
│   │   └── SemanticSearchDAO.java
│   └── mapper/                          # PO ↔ Model 转换
│       ├── SubjectMapper.java
│       ├── TermMapper.java
│       └── TermRelationMapper.java
│
└── server/
    ├── controller/
    │   ├── SubjectController.java        # /v1/subjects
    │   └── TermController.java           # /v1/terms
    ├── request/                          # 请求 DTO
    │   ├── CreateSubjectRequest.java
    │   ├── UpdateSubjectRequest.java
    │   ├── AddTableToSubjectRequest.java
    │   ├── CreateTermRequest.java
    │   ├── UpdateTermRequest.java
    │   └── LinkTermRelationRequest.java
    ├── vo/                               # 响应 VO
    │   ├── SubjectVO.java
    │   ├── TermVO.java
    │   ├── SubjectTableVO.java
    │   └── SubjectAvailableTableVO.java
    └── assembler/
        ├── SubjectAssembler.java         # Model → VO
        └── TermAssembler.java
```

### API 列表

**Subject API**（`/v1/subjects`）：

| Method | Path | 说明 |
|--------|------|------|
| GET | `/v1/subjects?keyword=&page=&size=` | 分页查询主题（按 ID 前缀 / 名称 / 别名搜索） |
| GET | `/v1/subjects/{id}` | 获取主题详情（含数据源名称） |
| POST | `/v1/subjects` | 创建主题 |
| PUT | `/v1/subjects/{id}` | 更新主题 |
| DELETE | `/v1/subjects/{id}` | 删除主题 |
| GET | `/v1/subjects/{id}/tables?keyword=&page=&size=` | 分页查询已关联的表（按表名 / 表别名搜索，DB 层分页） |
| GET | `/v1/subjects/{id}/available-tables?schema=` | 获取可关联的表 |
| POST | `/v1/subjects/{id}/tables` | 关联表到主题 |
| DELETE | `/v1/subjects/{id}/tables/{tableId}` | 取消关联 |

**Term API**（`/v1/terms`）：

| Method | Path | 说明 |
|--------|------|------|
| GET | `/v1/subjects/{subjectId}/terms?keyword=&page=&size=` | 分页查询主题下的术语（按名称 / 别名搜索，DB 层分页） |
| GET | `/v1/terms/{id}` | 获取术语详情（含关联） |
| POST | `/v1/subjects/{subjectId}/terms` | 创建术语 |
| PUT | `/v1/terms/{id}` | 更新术语 |
| DELETE | `/v1/terms/{id}` | 删除术语 |
| POST | `/v1/terms/{id}/relations` | 关联术语到表/字段 |
| DELETE | `/v1/terms/{id}/relations/{relationId}` | 取消关联（按关系 ID，TABLE/FIELD 通用） |

## 前端架构

### 页面结构

```
frontend/src/pages/subjects/
├── index.vue         # 主题列表页（搜索、创建、分页）
├── [id].vue          # 主题详情页外壳（标题、横向页签）
└── [id]/            # 各分区子路由（index.vue 为默认概览）
```

### 核心组件

| 组件 | 位置 | 职责 |
|------|------|------|
| `SubjectCard` | `components/` | 主题卡片展示 |
| `SubjectDialog` | `components/` | 创建/编辑主题弹窗 |
| `SubjectTableList` | `components/` | 主题关联的表管理（含 schema 选择） |
| `TermManager` | `components/` | 术语的增删改及关联管理 |

### 前端 API 封装（`frontend/src/api/subject.ts`）

```typescript
// Subject
listSubjects(page, size, keyword?, signal?): PageResponse<SubjectVO>
getSubject(id, signal?): SubjectVO
createSubject(body, signal?): IdResponse
updateSubject(id, body, signal?): IdResponse
deleteSubject(id, signal?): IdResponse
getSubjectTables(subjectId, page?, size?, keyword?, signal?): PageResponse<TableInfoVO>
getAvailableTables(subjectId, schema, signal?): SubjectAvailableTableVO[]
addTableToSubject(subjectId, body, signal?): IdResponse
removeTableFromSubject(subjectId, tableId, signal?): IdResponse

// Term
getTermsBySubject(subjectId, page?, size?, keyword?, signal?): PageResponse<TermVO>
getTermDetail(id, signal?): TermVO & { relations: TermRelationVO[] }
createTerm(subjectId, body, signal?): IdResponse
updateTerm(id, body, signal?): IdResponse
deleteTerm(id, signal?): IdResponse
linkTermRelation(termId, body, signal?): IdResponse
unlinkTermRelation(termId, tableId, fieldName, signal?): IdResponse
```

## 技术要点

1. **ES 索引同步**：Subject/Term 创建/更新/删除时同步写 Elasticsearch，支持全文检索
2. **级联删除**：删除 Subject 会清理 ES 索引；删除 Term 会清理关联的 TermRelation
3. **表归属校验**：关联表到主题时校验表必须属于同一数据源
4. **数据库级分页**：`getSubjectTables` 和 `getTermsBySubject` 通过 JPQL 子查询在 DB 层完成分页/排序/关键词过滤，避免内存分页
5. **关键词搜索**：主题（ID 前缀 / 名称 / 别名）、主题表（表名 / 表别名）、术语（名称 / 别名）均在 DB 层过滤；keyword 空/非空走不同 DAO 方法，避免 `IS NULL OR` 影响查询计划。关键字使用 `LOCATE` 做大小写不敏感的字面匹配，`%` / `_` 不作为 SQL 通配符（避免搜索特殊字符返回全量）；别名（JSON 列）通过 `CAST(aliases AS String)` 参与匹配
6. **数据源名称富集**：`SubjectVO.datasourceName` 由 `SubjectAssembler` 批量解析——`toVO()` 和 `toVOList()` 内部通过 `DataSourceService.getDataSourceNameMap()` 一次查询完成所有 ID→名称映射
7. **DTO 命名**：后端使用 `camelCase`，前端 API 层转换为 `snake_case`（后端统一按 dev profile 的 snake_case 处理）
8. **分层权限管控**：主题（`SUBJECT`）作为根资源受 ACL 控制。创建主题需校验关联数据源的 `VIEW` 权限；主题及其子资源（`SubjectTable`、`Term`、`TermRelation`）的读写操作均级联校验所属 `SUBJECT` 的 `VIEW` 或 `EDIT` 权限
9. **关联目标校验**：FIELD 级术语关联在写入前校验 `(tableId, fieldName)` 存在于平台列元数据，不存在返回 400 `SM004`；TABLE 级关联只校验表属于主题，不做列校验，因此不会误伤 TABLE/FIELD 共存
10. **主题表响应**：主题表列表复用 `TableAssembler.toPageResponse`，统一填充 `created_user_name` / `updated_user_name`；给主题添加不存在的表返回 404 `DS007`（`Table not found: {tableId}`），不再误报数据源不存在
11. **关系删除按 ID**：TermRelation 本身有 `id`，统一使用 `DELETE /v1/terms/{id}/relations/{relationId}` 精确删除单条关系（同时校验 relation 属于该 term）；旧的 `{tableId}/{fieldName}` 复合键路由与 `_` 哨兵已移除（beta 阶段不保留兼容）。POST 关联时 TABLE 级不得传 `field_name`（400 `SM004`），FIELD 级必须传且校验列存在
12. **索引时间戳**：`SemanticIndexService.save/saveBatch` 在 `createdTime` 为空时先读取既有文档并保留创建时间，仅刷新 `updatedTime`；列结构同步重建 FIELD 文档前先读取旧文档的 `createdTime`，避免把创建时间重置为同步/更新时刻

## 语义包

语义包把一个数据源的全部语义资产导出成一个 JSON 文件，再导入到另一个环境的新数据源或已有数据源。代码在 `semantic/domain/model/SemanticPackage*.java` 和 `semantic/domain/service/SemanticPackage*.java`。

| Method | Path | 说明 |
|--------|------|------|
| GET | `/v1/data-sources/{id}/semantic-package` | 下载语义包，需要数据源的 `EDIT` 权限；文件名 `<数据源名>-semantic-<yyyyMMdd>.json` |
| POST | `/v1/semantic-packages/preview` | 预览导入，`{package, target}`，只读，返回 `token` 和逐类计数 |
| POST | `/v1/semantic-packages/apply` | 按预览的 `token` 导入，`{package, target, token}`，单个事务 |

**内容**：`format` 固定为 `xiaoai.semantic-package`，`version` 为 1，高于 1 的版本返回 `SM041`，其他 `format` 返回 `SM040`。包里有数据源名称、说明和类型、表及列和列值、主题（关联表、术语及关联、表关系、概念、概念关系、指标、验证用例），以及所有范围都落在该数据源或其主题内的 MCP 服务（范围、预置工具、自定义工具、提示词）。所有引用都写成名称而不是 id：表用 `schema` + 表名，列再加列名，概念、指标用代码，主题用名称。启用了行级规则的表不导出字段取值，Excel 工作簿导出同样不包含这些取值。不导出：数据库地址和用户名、密码、服务密钥、IP 白名单、用户、ACL、行级策略、用户属性、数据授权、审计、会话、快照和版本历史、从数据库同步的外键。导入到新数据源时，连接地址、用户名和密码由管理员在导入步骤填写，不从语义包读取。

**匹配**：导入按自然键匹配目标中的对象，结果分为新建、更新、不变、跳过，从不删除目标中的对象。更新已有对象时，语义包里为空、而对应服务对空值保留原值的字段（表的最大查询天数、表关系的基数、指标的超时和行数上限、验证用例的问题和断言类型、自定义工具的说明、提示词内容等）保留目标的值，这些差异不算更新。列的取值抽取只会被打开、不会被关闭，因为关闭会删除该列已维护的取值。

| 类别 | 自然键 |
|------|--------|
| 表 / 列 / 列值 | `schema` + 表名 / 列名 / 值 |
| 主题 | 目标数据源内的主题名称 |
| 术语 / 关联 | 主题内的术语名称 / 表 + 列 |
| 表关系 | 事实列 + 维度列 |
| 概念 / 概念关系 | 主题内的代码 / 起点代码 + 终点代码 + 名称 |
| 指标 / 验证用例 | 主题内的代码 / 主题内的名称 |
| MCP 服务 | 服务代码；自定义工具和提示词按名称 |

**跳过原因**（`skipped[].reason_code`）：目标库没有这张表或这一列（`TABLE_MISSING_IN_TARGET`、`COLUMN_MISSING_IN_TARGET`），依赖的对象被跳过（`DEPENDS_ON_SKIPPED`），包里或目标中有多个对象匹配同一个键（`AMBIGUOUS_MATCH`），服务代码已被当前用户无权编辑、或范围超出目标数据源的服务占用（`MCP_CODE_TAKEN`），没有修改目标已有对象的权限（`NOT_PERMITTED`）。表或主题被跳过时，它下面的列、列值、术语、指标等子对象随之跳过，不单独计数也不单独列出；其他对象因引用了被跳过的对象而跳过时逐条列出（`DEPENDS_ON_SKIPPED`）。

**MCP 服务**：目标中没有该代码时新建草稿服务，生成新的服务密钥、白名单为空，自定义工具的 `data_source_id` 改为目标数据源；已有该代码且导入者有编辑权限、全部范围都在目标内时，补齐缺少的范围，按名称更新工具和提示词，保留目标的密钥、白名单和调用超时；已有范围的访问方式和可访问 schema 也不改。调用超时对线上调用立即生效，所以只在新建服务时写入；调用超时或已有范围与语义包不同时，预览给出警告 `MCP_CALL_TIMEOUT_KEPT`、`MCP_SCOPE_KEPT`。导入从不发布服务，改动都进草稿（警告 `MCP_SERVICES_STAY_DRAFT`）。

**预览与导入**：预览连接目标数据库（新数据源用未保存的连接）核对表和列，不写任何数据。核对时每个 schema 只查一次列清单（MySQL、MariaDB、Doris 查 `information_schema.COLUMNS`，其他数据库用一次 JDBC 元数据查询），再在内存里按语义包的表筛选，耗时与表的数量基本无关；连上目标后 120 秒内没读完表结构返回 504 `DS023`，与连接超时 `DS013` 区分。导入时重新生成计划，`token` 与预览不一致返回 409 `SM042`；`token` 由语义包、目标（不含密码）和计划算出。所有写入在一个元数据事务里完成，失败时整体回滚：新建的数据源随事务消失，它的连接池在回滚后关闭（已保存的数据源使用相同连接时保留）；表、字段、主题的检索文档在写入时立即落到索引，回滚后删除新建对象的文档、按回滚后的数据重写更新对象的文档，术语、指标和列值的文档只在提交后写入。

