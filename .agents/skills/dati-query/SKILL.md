---
name: dati-query
description: Use when querying business data, metrics, trends, details, or exporting reports through a XIAOAI (datagroup) MCP data service. Routes data questions to MCP semantic tools before SQL, enforces metric inspection, half-open date windows, guardrail discipline, and business-friendly executive reporting without database jargon.
---

# Dati Query（仓库接入层）

本文件是仓库内的**接入入口**，技能的完整内容位于交付目录 `skills/dati-query/`（单一事实来源）。

## REQUIRED: 使用前必读

开始任何通过 XIAOAI MCP 服务进行的问数、指标分析或明细导出任务前，必须完整读取 `skills/dati-query/SKILL.md`。**禁止仅依据本文件内容执行任务。**

外层技能目录结构：

```text
skills/dati-query/
└── SKILL.md                    # 服务路由、四步调用顺序、时间与护栏纪律、交叉核验与交付衔接
```
