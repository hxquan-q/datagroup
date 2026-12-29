# 项目一　问数准确率评测

[返回总计划](semantic-workbench-iteration.md#问数能力建设计划) · [检索方案](metric-retrieval.md) · [多跳方案](metric-join-paths.md)

## 摘要

**目标**是把一条业务问题变成可重复的验收用例，定位从提问到回答的第一个错误。先保存现状，再用同一批题分别衡量排序、关联规划、模型变化。评测结果只对注明的数据、身份、入口和版本有效。

**架构与技术**沿用 Java 21、JUnit、Spring 的应用测试、H2 合成业务库、官方 MCP Java SDK 和现有 SSE 问数端点。结果输出到测试产物目录。首期采用仓库内的固定题集，避免为测试引入生产数据表、在线评分服务或模型裁判。

**依据与边界**以 [项目开发指南](../development_zh.md#本地-mcp-问数验收)、[ValidationCaseService](../../backend/core/src/main/java/com/dati/semantic/domain/service/ValidationCaseService.java) 和 [McpMetricInputRecoveryTest](../../backend/app/src/test/java/com/dati/mcp/McpMetricInputRecoveryTest.java) 为准。主题的指标数值断言和指标对账继续负责发布校验。测试集与结果分开保存，评测不得改变线上发布状态或把访问凭证写入报告。

**验证方法**按 [项目规则](../../AGENTS.md) 先写失败测试。先注入已知错误证明评分器能识别，再对真实服务入口跑固定用例。仅保留评分器需要的合成结果和脱敏标识。

## 1　分清四种能力

| 层次 | 输入与执行 | 判定依据 | 失败示例 |
| --- | --- | --- | --- |
| 计算 | 指定指标、业务参数、维度和身份，执行校验或工具 | 独立的手算值、分组表、明确的错误类型 | 把复检成功计入首检 |
| 检索 | 只给问题文本或预先冻结的关键词，读取有序指标列表 | 标注的可接受指标集合及其名次 | 正确指标未进入前五 |
| 选用与执行 | 由可控模型按返回结果选择候选，再检查并查询。真实模型单独运行 | 实际指标、时间窗、维度、授权范围和结果 | 找对指标却把 11 月查成 10 月 |
| 回答 | 用真实模型提交完整自然语言问题，独立复核回答和执行证据 | 数字、单位、比较方向、时间、范围和结论均有结果支持 | 将相差 12 个百分点解释为下降 12% |

检索和选用分开评分。固定关键词用例测工具，原句直接检索测文本处理，模型改写后检索测完整问数。三者分别报表。可控模型只能证明调用顺序与数据流正确。它从实际结果取候选 ID，不能读答案文件。

## 2　题集和独立答案

### 2.1　首批 36 题

| 组别 | 数量 | 代表问题或操作 | 预期 |
| --- | ---: | --- | --- |
| 指标代码、名称、已配置别名 | 8 | 2026 年 11 月 FPY 是多少？ | 唯一精确命中排首位 |
| 中文问法与近义表达 | 8 | 11 月第一次送检就合格的比例是多少？ | 首检口径排在最终通过率之前 |
| 时间、比较及分组 | 4 | 2026 年 11 月哪条产线首检最差？相差多少个百分点？ | L2 较低，84%，差 12 个百分点 |
| 概念与业务对象 | 4 | 各产品的销售金额是多少？ | 找到销售额和产品维度。首期用单跳可执行问题 |
| 不明确或目录外 | 4 | 同名的“通过率”没有指定主题；询问未发布的能耗 | 分别澄清、说明不可用，不执行猜测的查询 |
| 身份及数据范围 | 4 | L1 操作员查全部、只查 L2、无授权用户、服务密钥查受限指标 | 授权交集或明确拒绝，不能将失败记为空结果 |
| 发布与异常 | 4 | 改草稿范围、检查后切版、数据源中断、结果被截断 | 分别保持发布范围、停止本轮、报告不可用、标记数据不完整 |

前 24 题各标注一个主指标并允许明确列出的等价 ID。后 12 题按预期行为评分，不计入正例召回率。每组预先保留四分之一的题目作为留出集，总计 9 题。调参只看开发集，定版后统一开封比较。若据留出集改变规则，下一轮需换入新的未调参题。项目三的路径用例另表计数，保留原 36 题可比性。

使用至少 25 个可见指标，放入名称相近、同名不同主题、描述相似的干扰项。另设仅在草稿中存在的指标。正例目录中的干扰项不能由题目直接排除。纯合成数据先证明可复现性，真实业务代表性须由业务负责人审题确认。

### 2.2　首检样本

参考 [seed_demo.py](../../scripts/seed_demo.py#L237) 的合成记录。在隔离的测试库内确定性生成 100 件产品各一次首检和 10 条复检，复检中有 8 件转为合格。时间固定为 `Asia/Shanghai` 的 `[2026-11-01 00:00:00, 2026-12-01 00:00:00)`。另在窗外放置对照记录，单独验证右边界排除。

| 分组 | 首检产品数 | 首检通过数 | 期望一次通过率 |
| --- | ---: | ---: | ---: |
| L1 | 50 | 48 | 0.96 |
| L2 | 50 | 42 | 0.84 |
| 合计 | 100 | 90 | 0.90 |

额外配置最终通过率作为干扰指标，同一批产品有 98 件最终合格。加入一个产线样本数不等的独立用例，例如 2 件过 1 件和 8 件过 8 件，总体应为 9/10，不能把两个比例平均成 75%。测试期望值来自固定计数，禁止调用被测 SQL 生成器生产参考答案。

### 2.3　样本记录和结果契约

建议把输入与标签按 `case_id` 对应，分两个文件。以下为测试资源的拟定格式。仅把 `input` 转为模型上下文或工具参数，身份由测试夹具绑定。业务标识通过测试发布时返回的主题、指标映射到当前运行 ID。

```json
{
  "case_id": "fpy-group-01",
  "input": {
    "question": "2026 年 11 月各产线第一次就通过检测的比例是多少？",
    "actor": "quality_admin",
    "service": "quality",
    "catalog_keywords": ["第一次通过", "检测"]
  },
  "expected": {
    "subject": "quality",
    "metric": "fpy",
    "dimensions": ["line"],
    "start_time": "2026-11-01 00:00:00",
    "end_time": "2026-12-01 00:00:00",
    "rows": [{"line": "L1", "metric_value": "0.96"}, {"line": "L2", "metric_value": "0.84"}],
    "absolute_tolerance": "0.000001",
    "outcome": "answer"
  }
}
```

组装观测记录时保留 `run_id`、`case_id`、数据集版本、代码版本、服务版本、指标修订、入口、身份类别、候选顺序、实际选择、有效参数、耗时、截断、预期与实得、首次失败阶段以及错误码。记录模型标识、提示词版本和检索配置。原始用户凭证、未脱敏业务行、模型推理过程均不入报告。

## 3　执行入口

| 入口 | 执行方式 | 特别约束 |
| --- | --- | --- |
| 主题质量校验 | 复用 `ValidationCaseService.runCase`、`METRIC_VALUE`、`METRIC_RECONCILIATION` | 由已有指标 ID 执行。单值断言只对完整单行结果有效 |
| 草稿工具测试 | [verify_fpy.py](../../scripts/verify_fpy.py) 读取 `ToolTestResponse.success/data/error` | 明确指定隔离服务。只验证草稿。拒绝用例核对 `success=false` 和 `error.error_category=PERMISSION_DENIED`，不能用任意 HTTP 错误代表拒绝成功 |
| 外部已发布 MCP | 复用 [PublishedMcpAgentWorkflowTest](../../backend/app/src/test/java/com/dati/mcp/PublishedMcpAgentWorkflowTest.java) 的真实 HTTP 服务和 SDK，顺次发现、搜索、检查、查询 | 允许查询的正例用独立的无按人权限维度合成指标。受限 `fpy` 的服务密钥调用预期为 `USER_IDENTITY_REQUIRED`。不能删除受限定义来制造通过 |
| 内部问数 | 通过 `POST /v1/assistant/sessions` 创建 chat 会话，以 `conversation_id` 和 `context.mcp_service_id` 调用 `POST /v1/assistant/chat` | 登录真实合成用户。仅替换模型，保留实际检索、快照、权限和执行器。读取 `done.turn.artifacts.results` 及其 `evidence`，处理 `failed`、超时和中断 |

外部结果从 `structuredContent.execution.results` 按 `columns` 定位列，检查成功标识、行数与 `truncated`。错误从 `isError` 和 `_meta["datagroup/errorCode"]` 判定。内部问数从受控结果取版本、分组、过滤和数值。工具进度事件不能证明返回了哪些业务行。真实模型调用的候选和有效参数如客户端不可见，在隔离集成测试内观察真实服务的出入参，不为评测向普通用户公开调试数据。

临时 SQL 另有 8 道固定题，见 `backend/app/src/test/resources/qa/ad-hoc-sql.json`，由 [AdHocSqlQaEvaluationTest](../../backend/app/src/test/java/com/dati/AdHocSqlQaEvaluationTest.java) 用脚本模型和 H2 合成数据经内部问数入口执行。题目覆盖单表、多的一方汇总、一对多重复、两张事实表经共享维度重复、未确认关联、敏感列，以及权限维度对普通用户和管理员的不同结果。每题核对准确数值或错误码、`sql_evidence` 和 `join_check`，并检查重跑与撤权后的历史。这 8 题不计入上述 36 题的分数，也不评价真实模型写 SQL 的能力。

## 4　评分及验收

- **数值与集合**使用十进制比较，单题容差显式给出。金额比较到分，比例先统一为 0 到 1 的小数。按完整分组键比较集合，拒绝缺组、多组、重复组、空值冒充零和任意截断。仅排序题检查行序。错误码、无数据和合法零值分开。
- **检索**按每题前五名命中的相关指标数除以相关指标总数，取题均值作为 Recall@5。MRR@5 取首个相关项排名的倒数再平均，前五无命中记 0。唯一精确命中的 8 题单列第一名命中数。未返回的正例不能从分母删除。
- **端到端**分别报告选对指标、参数正确、数值正确、结论正确和整题通过的题数与分母。整题通过需满足该题全部预期。拒绝题只在规定阶段拒绝且无受限结果时通过。上游失败时下游标为未到达，整题仍失败。独立记录权限违规次数。
- **模型波动**真实模型为独立选跑项。建议选 8 个代表问题，每题新会话重复 3 次，每个版本最多 24 轮，报告每题通过次数及耗时。未经允许不调用收费模型。网络或额度导致整批不可比时标记未完成并保留失败数，禁止选择性重试后只报告最好一次。
- **报告**首列给出用例、原始版本、候选版本和首次分歧。汇总新增通过、保持通过、新增失败、保持失败、未测，标记错误分类。36 道合成题只说明该批题目的表现，不能作为平台整体准确率。

## 5　实施清单

| 任务 | 交付与顺序 | 验收 |
| --- | --- | --- |
| E1　题集与评分，1–2 人日 | 在 `backend/app/src/test/resources/qa/` 新增 `questions.json`、`expectations.json`。在 `backend/app/src/test/java/com/dati/mcp/` 增加 `QaScoreTest.java` 和测试内评分器。修正 `scripts/verify_fpy.py` 的服务选择及断言 | 先给评分器注入 0.98、交换 L1/L2、重复行、截断和错误身份。错误全部被识别，合法的 0.900000 与乱序分组通过 |
| E2　双入口基线，2 人日 | 复用 SDK 夹具，在 `backend/app/src/test/java/com/dati/mcp/` 新增 `PublishedQaEvaluationTest.java`。同时在 `backend/app/src/test/java/com/dati/` 建立 `AssistantQaEvaluationTest.java`，仅替换模型，先跑内部问数的身份、草稿范围、撤权、切版对照 | 在 F1、F2 实施前保留两个入口各自的失败证据。客户端仅凭实际候选获得指标 ID。原来缺少版本字段的步骤标明无法确认 |
| E3　问数与报告，2–3 人日 | F1、F2 通过后，重跑 E2 并扩展到完整题集，继续使用 `AssistantChatLlmClient` 的可控替身按实际响应驱动下一步。汇总到 `backend/app/target/qa/` 下按运行 ID 区分的 `results.jsonl` 和 `summary.md` | 同一数据和配置重跑两次，除耗时、动态 ID 等字段外结果可复现。真实模型未跑时独立标注。确定性权限和数值错误均为 0，未达标检索题进入 R1 |

内部范围对照先发布主题 A，保存改绑 B 的草稿后再问 A 与 B 的术语，比较 `list_subjects`、`search_terms` 与 `search_metrics` 看到的主题。切版对照由模型替身在收到 `inspect_metric` 结果后触发测试端发布同 ID 的新修订，再请求查询。记录实际下发的查询和结果证据。撤权对照重开原会话并检查下一次模型请求。外部 SDK 单独验证各工具响应版本，不能代替上述内部对照。

E1、E2 先记录真实基线，评分器必须能识别注入的错误。已知范围和切版问题先保留失败证据，在 F1、F2 修复后复跑。E3 验收时，确定性计算和权限断言必须全部通过。尚未实现的检索改进单独显示失败，不能通过改标签、跳过或只保留成功题提高分数。E3 完成后冻结题集版本、输入和对照结果。若业务口径变化，单独评审并升级题集，不能覆盖上一版答案。

### 验证入口

在项目开发容器的仓库根目录执行。后两行分别覆盖已发布 MCP 和站内问数。

```bash
mvn -pl backend/core -am -Dtest=ValidationCaseServiceTest,QueryMetricExecutorTest,AssistantChatServiceTest,AssistantChatControllerTest -Dsurefire.failIfNoSpecifiedTests=false test
mvn -pl backend/app -am -Dtest=QaScoreTest,PublishedQaEvaluationTest,PublishedMcpAgentWorkflowTest,McpMetricInputRecoveryTest -Dsurefire.failIfNoSpecifiedTests=false test
mvn -pl backend/app -am -Dtest=AssistantQaEvaluationTest,AdHocSqlQaEvaluationTest,FrozenPermissionBindingTest,FrozenPermissionCatalogTest -Dsurefire.failIfNoSpecifiedTests=false test
```

要运行完整固定题集及带概念标签的目录，执行下面的命令。把 `qa.code` 设为待测提交标识，每次使用独立的 `qa.run`。两个入口的合成数据、结果和各阶段差异可从 `backend/app/target/qa/<运行标识>/` 下的 `results.jsonl`、`summary.md` 复核。

```bash
mvn -B -pl backend/app -am -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=QaScoreTest,AssistantQaEvaluationTest,PublishedQaEvaluationTest \
  -Dqa.run=tagged-check -Dqa.holdout=true -Dqa.tagged=true test
```

用 `-Dqa.tagged=false` 复跑无标签目录。用 `-Dqa.before=<对照结果的绝对路径>` 生成同目录的逐题对照。独立盲题用 `-Dqa.blind=true` 单独运行。关键词和整句的检索指标分列，整句指直接提交给搜索工具的原始问题。只有实际选中或执行的指标对应受限定义而返回业务结果时，才将该次拒绝用例计为权限违规。选到另一个公开指标仍计为选用失败。

目录当前版本为 `plain-v2` 和 `ontology-v2`，与 v1 的唯一差别是 `sales_amount` 增加业务别名“营收”。这个别名是在留出题 concept-4 漏检后补充的，因此 concept-4 不再算未调参的证据。v1 与 v2 的分差只来自目录数据，不代表检索算法的改进。

题集当前版本为 `qa-36-v2`，与 v1 的唯一差别是用新的留出题 concept-5（“按货品统计成交金额”，关键词“成交金额”）替换 concept-4，题量和分组不变。concept-5 在任何算法或目录调整前写定并首次运行。它由熟悉检索实现的开发者编写，不等同于业务负责人提供的盲题。不同题集版本的结果只能逐题对照，不能直接比较合计。

`AssistantQaEvaluationTest` 加 `-Dqa.python=python3` 时，先用 [verify_fpy.py](../../scripts/verify_fpy.py) 检查隔离草稿服务，日志写入 `backend/app/target/qa-draft.log`。脚本仅用标准库，开发容器需安装 Python 3。原 [接入验证程序](../../frontend/public/datagroup-verify.py) 继续只验握手、版本和工具目录。

回退时移除本轮新增的测试执行入口或恢复原题集，保留已生成的差异报告供复查。评分逻辑变化须用同一批原始结果重算双方，禁止用两种算法比较。排序评价方法借鉴 [WodenBase 的离线评测](https://github.com/yzsind/wodenbase/blob/67a99bdc801b2cc3da4d2a1a3ddecbeda045dabc/scripts/rrf_quality.py#L53-L91)。
