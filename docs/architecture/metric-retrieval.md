# 项目二　混合语义检索

[返回总计划](semantic-workbench-iteration.md#问数能力建设计划) · [评测题集](qa-evaluation.md) · [多跳方案](metric-join-paths.md)

## 摘要

**目标**是让“FPY”“直通率”“产品第一次检测就合格的比例”更稳定地指向首检口径，同时使“最终合格率”保持独立。每个候选应能说明匹配了什么，评测能复现其排名。

**架构与技术**以 [SemanticMetricSearch](../../backend/core/src/main/java/com/dati/mcp/domain/service/SemanticMetricSearch.java) 作为指标检索的唯一排序入口。第一阶段直接使用已授权的快照指标、业务概念和指标标签，在 Java 层融合。Elasticsearch 和内置检索继续负责元数据。向量检索作为后续可选分支。

**契约边界**沿用 `search_metrics`、`search_semantics`、`search_tables_and_terms` 的现有参数和数据范围。查询仍由 [PublishedMetricResolver](../../backend/core/src/main/java/com/dati/mcp/domain/service/PublishedMetricResolver.java) 解析唯一指标，再交给 `inspect_metric` 和 `query_metric`。排名只影响候选顺序，不推断执行权限、不改指标定义。

**验证**依赖 E3 的固定题集和 F1、F2 的范围规则。先补足关键词、歧义、越权及截断的失败测试，再替换现有排序。核心判据是原本答对的精确题不退步，换种说法的题有可复查的改善。

## 1　问题定位和取舍

| 现状 | 产生的影响 | 首期改进 |
| --- | --- | --- |
| 当前指标匹配采用字段包含关键词，精确命中后主要按编码排序 | 完整问句比别名长时可能失配；多个描述命中时编码顺序无法代表相关性 | 同时检测问句包含业务短语、业务字段包含关键词，按字段和覆盖程度排序 |
| [SearchSemanticsExecutor](../../backend/core/src/main/java/com/dati/mcp/domain/service/SearchSemanticsExecutor.java) 分别返回指标和本体 | 概念同义词命中后，关联指标未必上榜 | 通过 `OntologyGraph.MetricTag` 把真实概念命中转换成同一批指标候选 |
| [SearchMetadataExecutor](../../backend/core/src/main/java/com/dati/mcp/domain/service/SearchMetadataExecutor.java) 搜索字段、值和术语，另取 10 条指标 | 表、字段、术语的分值与指标没有统一含义 | 保留分区展示，只有映射到已发布指标的证据才可参与指标排序 |
| 内部问数从 [AssistantGovernedQuery](../../backend/core/src/main/java/com/dati/semantic/domain/service/AssistantGovernedQuery.java) 搜索，当前加载可读指标 | 在单个入口优化容易导致对话与外部工具排序不同 | 相同可见集合和输入使用同一排序函数，各自保留权限检查和返回上限 |

首期选择快照内融合，先解决确定性的词语和关系匹配。直接用实时 ES 指标文档替代快照会使发布隔离难以验证；仅靠提示词改写会把检索质量和模型差异混在一起。若 E3 表明主要失败来自错误口径、缺指标或错误时间窗，先修正相应定义或调用行为，不能靠排名弥补。

## 2　从问题到候选

```mermaid
flowchart LR
    Q[问题或关键词] --> V[权限与发布范围]
    V --> T[名称、别名、描述]
    V --> C[概念及指标标签]
    T --> F[按指标 ID 合并]
    C --> F
    F --> R[精确优先与排名融合]
    R --> O[候选和命中理由]
```

### 2.1　范围先行

1. 从调用方取得已过滤的 `MetricDraft` 和 `OntologyGraph`。平行输入限定在同一服务版本和可见主题。指定主题时先缩小集合，再生成候选。草稿测试用可读草稿对象，不能污染已发布缓存。
2. 指标身份用 `subjectId + metricId`。概念标签还须匹配同主题的 `conceptId`。不根据同名概念、相似表名或名称相等跨主题扩展。
3. 本体使用权限裁剪后的完整候选集。`OntologyGraph.TOOL_LIMIT` 仅控制展示条数。不能先截取 50 个节点再排序，也不能把为展示而补充的 `CONTEXT` 节点当作命中。
4. 没有关键词时保持现有目录行为和顺序。非空但无命中时返回空候选，建议补充主题或业务词。精确代码、唯一名称及原有别名语义必须保持。

### 2.2　候选分支

| 分支 | 首期评分信号 | 防止误命中 |
| --- | --- | --- |
| 文本 T | 规范化编码、名称、别名、描述。先比较完整匹配，再比较问句中的完整业务短语、命中字段优先级和覆盖的不同关键词数。编码、名称、别名优先于描述 | 大小写统一、去首尾空白、重复关键词去重。字母数字编码按完整标识匹配，避免 `L1` 命中 `L10`。避免孤立的“率”“数”触发大批弱匹配 |
| 概念 C | 复用 [OntologyGraph](../../backend/core/src/main/java/com/dati/semantic/domain/model/OntologyGraph.java) 的名称、编码、同义词。先精确、后部分，再通过真实标签关联指标 | 仅保留有实际匹配的节点。相同指标由多个同义词命中时，该分支只保留最好名次 |
| 术语与字段值 | `search_tables_and_terms` 继续返回授权范围内的字段值和术语，帮助理解过滤条件，例如 L1 是产线值 | 当前术语关联指向表或字段，不能推断唯一指标。首期不把这些对象混入指标榜。保留行策略对样本值的隐藏 |
| 向量 V | 当受控实验确认纯词法漏检时，按当前版本的指标描述、名称和别名生成候选 | 独立试验，不向模型提交业务行、真实样本值、密钥或未授权元数据 |

建议在测试夹具中给“首检”概念配置“第一次检测”“首次送检”等同义词，并将 `fpy` 标到该概念。定义变化与算法变化分两次评测，基线与新算法比较时使用同一份标签。未配置这些信息时，应保留真实漏检记录。用业务同义词维护数据，避免在 Java 中写死某个厂区或指标名字。

### 2.3　排序与解释

采用 [WodenBase 的倒数排名融合思路](https://github.com/yzsind/wodenbase/blob/67a99bdc801b2cc3da4d2a1a3ddecbeda045dabc/docs/hybrid-search.md#L188-L245)。每个分支先去重、稳定排序，再取前 50 个不同指标。下列值为第一轮对照的初始参数。

```text
score(m) = Σ weight(b) / (60 + rank(b, m))
weight(T) = 1
weight(C) = 1
```

分支内名次从 1 开始，缺席分支贡献 0。唯一完整编码或精确名称、别名命中组成优先组，编码优先于名称和别名。精确组与其余组分开排序，组内依次比较融合分降序、最好名次升序、参与排名的分支中最强的命中等级（完整、短语、部分、片段、定义），再比较编码、主题 ID、指标 ID。例如关键词“商品”与某概念同义词完全一致，同时只是另一指标名称“商品订单量”的一部分，两者在各自分支都排第一时，前者靠前。精确组从全部可见指标识别，不受分支窗口影响。相同名称或别名对应多个指标时保留不同身份，沿用现有歧义处理，不允许排序器静默指定第一个执行。只有在候选可唯一判定后才执行。

举例，某指标在文本分支排第二、概念分支排第一，贡献为 `1/62 + 1/61`。另一指标只有描述命中并在文本分支第一，贡献为 `1/61`。没有精确命中的前提下，前者排在前面。分数是本次查询内的排序依据，不能作为回答置信度。

为避免在多个工具重复实现，在 `SemanticMetricSearch` 内保留一份有序候选结构，包含指标、命中来源、可见命中字段、分支名次和贡献。测试报告保留完整排名明细；[SemanticCatalog.SemanticMetric](../../backend/core/src/main/java/com/dati/mcp/server/pojo/SemanticCatalog.java) 可增补可选的 `match_reasons`，如 `ALIAS_EXACT`、`NAME_PHRASE`、`CONCEPT_SYNONYM`。同步 `frontend/src/api/mcp-tool-test.ts` 中的 `SemanticMetric`。内部 `AssistantChatService.searchMetrics` 传递相同的简要原因。不得回传隐藏字段值、其他主题名称或未授权候选数量。空目录浏览无需理由。中文、英文界面使用现有翻译机制。

## 3　实施清单

| 任务 | 修改范围与顺序 | 完成条件 |
| --- | --- | --- |
| R1　收拢入口，1–2 人日 | 先以 `SearchSemanticsExecutorTest`、`SearchMetadataExecutorTest`、`AssistantGovernedQueryTest` 固定相同可见集合。`PublishedToolDispatcher` 和 `McpToolTestService` 给两个搜索工具传递裁剪后的本体，内部问数复用同一版本内容。`SemanticMetricSearch` 统一接收指标、概念、关键词和现有上限 | 完整目录和精确命中保持。相同关键词下，10 条入口与 20 条入口的前 10 条一致。未选服务的管理目录搜索不受影响 |
| R2　融合与解释，2–3 人日 | 在 `OntologyGraph.java` 复用匹配等级并区分上下文。`SemanticMetricSearch.java` 替换非精确候选按编码排序的旧分支，补齐短语、去重、排序和命中原因。更新 `SemanticCatalog.java`、`AssistantChatService.java` 及对应序列化测试 | 完整问句中的别名可命中；重复词不加分；跨主题同名指标保留独立身份；无标签时由文本分支给出实际结果；同一输入反复排序一致 |
| R3　对照与切换，2 人日 | 用 E3 的同一目录，比较现有排序、改进文本、文本加概念三组。复核 `ToolResultCache`、`McpProtocolHandler`、`ToolResultConverter` 与已发布 SDK 调用。旧算法仅用于测试对照 | 交付逐题名次变化、来源、无命中列表、权限与版本回归、冷暖耗时。达到门槛后替换默认排序，移除临时实验分支 |

**有意改变的一条现有断言。** [SearchSemanticsExecutorTest](../../backend/core/src/test/java/com/dati/mcp/domain/service/SearchSemanticsExecutorTest.java#L149) 的 `review` 用例目前要求仅描述匹配的 `a_summary` 排在名称匹配的 `z_review` 之前。R2 先把该非精确匹配断言改为 `z_review`、`a_summary` 并确认现有实现失败，再实现名称优先。保留 `REVIEW TOTAL` 精确命中和空关键词按编码浏览的原断言。增加同类同分候选，验证稳定的编码顺序。

在相同可见指标集合上比较入口。服务密钥和登录用户的权限不同，不能直接要求两者返回一致的全量目录。现有 `ToolResultCache.Scope` 已区分服务、版本、调用方和权限。首期不另建结果缓存。若试用期间同一进程可切换策略，则策略变化必须使受影响的元数据缓存失效，禁止使用旧结果评估新排序。

## 4　验收矩阵

| 检查 | 建议门槛或预期 |
| --- | --- |
| 精确命中与目录 | 8 道唯一精确题全部第一。空关键词顺序、复制示例、工具禁用行为保持。超过 20 个相似项时精确项仍在前列 |
| 召回与排序 | 24 道正例中，若每题一个相关指标，至少 23 题前五命中。多标注时按题均 Recall@5 ≥ 23/24。MRR@5 不低于 F1、F2 完成后的基线，原有精确题不退步 |
| 变化归因 | 中文问法及概念组分别报告提升与退步，至少有一条原漏检或低排名问题得到改善。若效果相同，采用更简单的文本方案，保留实验记录 |
| 可见性与版本 | 隐藏主题、草稿同名指标、已撤权对象进入候选或理由的次数为 0。未配置标签、空本体、超过 50 个节点和缓存冷热均验证 |
| 性能 | 固定 100、1,000、10,000 条合成指标，分别测直接排序和 MCP 请求。各组预热 20 次，固定顺序测 100 次，报告中位数、P95、候选数与缓存状态。同规模 P95 增量超过 50 ms 时先定位再切换，此为拟定预算 |

先在开发容器仓库根目录跑已有入口，再跑项目一新增的题集。检查相应测试实跑数量。

```bash
mvn -pl backend/core -am -Dtest=SearchSemanticsExecutorTest,SearchMetadataExecutorTest,AssistantGovernedQueryTest,AssistantChatServiceTest,PublishedMetricResolverTest,ToolResultConverterTest,ToolResultCacheTest -Dsurefire.failIfNoSpecifiedTests=false test
mvn -pl backend/app -am -Dtest=McpMetricInputRecoveryTest,PublishedMcpAgentWorkflowTest,PublishedQaEvaluationTest,AssistantQaEvaluationTest -Dsurefire.failIfNoSpecifiedTests=false test
```

## 5　可选的向量实验与回退

启动条件为 R3 后仍有经业务复核的同义表达漏检，且缺失原因无法通过现有定义或概念标签解决。优先用现有 ES 做隔离实验，先确认当前部署的向量能力、可用模型、许可、数据使用范围和资源预算。仅在已获准的环境生成向量。

- 用合成指标文本建独立试验索引，按服务、发布版本、主题、指标 ID、修订、模型版本和维度隔离。索引生成后检查覆盖率，不能混用新旧模型。查询仅在可见集合内取候选，融合前复查身份及版本。
- 在相同题集和耗时预算下比较 T+C 与 T+C+V。新增获益若仅来自开发题或额外标签，不足以切换。报告模型调用耗时、索引体积、构建时间及单次成本。模型不可用时单独标记该分支未运行，不得把纯文本结果汇报成向量实验结果。
- 若效果不足，移除试验索引和任务，保留原语义索引。若首期融合本身发生退步，恢复上一版排序实现并清理受影响的元数据缓存，复跑精确、歧义、权限与发布用例。正式接入向量分支需另行明确构建、更新、撤权与故障处理责任。
