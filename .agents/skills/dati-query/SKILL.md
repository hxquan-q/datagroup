---
name: dati-query
description: Use when querying business data, metrics, trends, details, or exporting reports through a XIAOAI (datagroup) MCP data service. Routes data questions to MCP semantic tools before SQL, enforces metric inspection, half-open date windows, guardrail and error-recovery discipline, audience-aware reporting, and version-aware knowledge accumulation back to the platform.
---

# Dati Query（仓库接入层）

本文件是仓库内的**接入入口**，技能的完整内容位于交付目录 `skills/dati-query/`（单一事实来源）。

## REQUIRED: 使用前必读

开始任何通过 XIAOAI MCP 服务进行的问数、指标分析或明细导出任务前，必须完整读取 `skills/dati-query/SKILL.md`，并按任务需要读取其 `references/` 下的对应参考文档。**禁止仅依据本文件内容执行任务。**

外层技能目录结构：

```text
skills/dati-query/
├── SKILL.md                         # 核心路由、四步调用、时间与预算纪律、受众分流与知识闭环总则
└── references/
    ├── reporting-guide.md           # 管理层去技术化规范、缺组织轻量探查与反问话术、多组织拆分与导出规范
    ├── error-recovery.md            # 16 类 ToolError 错误码自愈与止损矩阵、截断与批查询陷阱
    └── knowledge-loop.md            # 版本感知本地问数笔记模板、report_query_session 自动回流、语义缺口回流单与 dati-ops 衔接规范
```
