import { describe, expect, it } from "vitest";
import type { McpServiceDiffVO, McpServiceReleaseSummary } from "~/api/mcp-service";
import en from "../../locales/en";
import {
  buildDraftChanges,
  buildReleaseChecks,
  releaseSummaryText,
  subjectIssueLink,
} from "../useServiceRelease";

const unchanged: McpServiceDiffVO = {
  has_changes: false,
  active_version_number: null,
  changes: [],
};

describe("buildDraftChanges", () => {
  it("lists each object-level change with its actor, time, comparison and edit tab", () => {
    const rows = buildDraftChanges({
      ...unchanged,
      has_changes: true,
      changes: [
        {
          object_type: "TOOL",
          object_name: "query_sales",
          action: "ADDED",
          modified_by: "u1",
          modified_by_name: "Alice",
          modified_at: "2026-12-26T02:00:00Z",
          before: null,
          after: { tool_type: "EXECUTE_SQL", enabled: true },
        },
        {
          object_type: "TOOL",
          object_name: "old_tool",
          action: "DELETED",
          modified_by: null,
          modified_by_name: null,
          modified_at: null,
          before: { tool_type: "UPSERT_TERM", enabled: true },
          after: null,
        },
        {
          object_type: "TABLE_RELATION",
          object_name: "orders.customer_id → customers.id",
          action: "MODIFIED",
          modified_by_name: "Bob",
          modified_at: "2026-12-25T08:30:00Z",
          before: { cardinality: "N_1" },
          after: { cardinality: "1_N" },
        },
        {
          object_type: "BASIC_INFO",
          object_name: "Service",
          action: "MODIFIED",
          modified_by: "legacy-user",
        },
      ],
    });
    expect(
      rows.map(
        ({ objectType, component, name, kind, actorName, modifiedAt, before, after, tab }) => ({
          objectType,
          component,
          name,
          kind,
          actorName,
          modifiedAt,
          before,
          after,
          tab,
        }),
      ),
    ).toEqual([
      {
        objectType: "TOOL",
        component: "TOOLS",
        name: "query_sales",
        kind: "added",
        actorName: "Alice",
        modifiedAt: "2026-12-26T02:00:00Z",
        before: null,
        after: { tool_type: "EXECUTE_SQL", enabled: true },
        tab: "tools",
      },
      {
        objectType: "TOOL",
        component: "TOOLS",
        name: "old_tool",
        kind: "deleted",
        actorName: null,
        modifiedAt: null,
        before: { tool_type: "UPSERT_TERM", enabled: true },
        after: null,
        tab: "tools",
      },
      {
        objectType: "TABLE_RELATION",
        component: "TABLE_RELATIONS",
        name: "orders.customer_id → customers.id",
        kind: "modified",
        actorName: "Bob",
        modifiedAt: "2026-12-25T08:30:00Z",
        before: { cardinality: "N_1" },
        after: { cardinality: "1_N" },
        tab: undefined,
      },
      {
        objectType: "BASIC_INFO",
        component: "BASIC_INFO",
        name: "Service",
        kind: "modified",
        actorName: "legacy-user",
        modifiedAt: null,
        before: null,
        after: null,
        tab: "basic",
      },
    ]);
  });

  it("returns nothing without changes and lists a first release's objects as added", () => {
    expect(buildDraftChanges(unchanged)).toEqual([]);
    expect(buildDraftChanges(null)).toEqual([]);
    const rows = buildDraftChanges({
      ...unchanged,
      has_changes: true,
      changes: [{ object_type: "DATA_SCOPE", object_name: "主题 Sales", action: "ADDED" }],
    });
    expect(
      rows.map(({ objectType, component, name, kind, actorName, tab }) => ({
        objectType,
        component,
        name,
        kind,
        actorName,
        tab,
      })),
    ).toEqual([
      {
        objectType: "DATA_SCOPE",
        component: "DATA_SCOPE",
        name: "主题 Sales",
        kind: "added",
        actorName: null,
        tab: "scope",
      },
    ]);
  });
});

describe("releaseSummaryText", () => {
  const translate = (key: string, named: Record<string, unknown> = {}) => {
    const value = key
      .split(".")
      .reduce<unknown>(
        (node, part) =>
          node && typeof node === "object" ? (node as Record<string, unknown>)[part] : undefined,
        en,
      );
    if (typeof value !== "string") return key;
    return value.replace(/\{(\w+)\}/g, (_, name: string) => String(named[name] ?? ""));
  };

  it("names each object type, action and count in the console language", () => {
    const summary: McpServiceReleaseSummary = {
      first_release: false,
      items: [
        { object_type: "METRIC", action: "ADDED", count: 5 },
        { object_type: "TOOL", action: "MODIFIED", count: 2 },
        { object_type: "PROMPT", action: "DELETED", count: 1 },
      ],
    };
    expect(releaseSummaryText(summary, translate)).toBe(
      "Added 5 metrics, Modified 2 tools, Deleted 1 prompt",
    );
  });

  it("describes a first release and old snapshots without a summary", () => {
    expect(releaseSummaryText({ first_release: true, items: [] }, translate)).toBe(
      "Initial release",
    );
    expect(releaseSummaryText({ first_release: false, items: [] }, translate)).toBe(
      "No object changes",
    );
    expect(releaseSummaryText(null, translate)).toBe("");
    expect(releaseSummaryText(undefined, translate)).toBe("");
  });
});

describe("buildReleaseChecks", () => {
  it("keeps release blockers actionable with server details and an exact metric link", () => {
    const rows = buildReleaseChecks({
      subjects: [
        {
          subjectId: "plant/quality",
          check: {
            blockers: [
              {
                code: "METRIC_COLUMN_MISSING",
                message: "Missing line_code in sales.lines",
                resource_id: "first pass",
              },
              {
                code: "METRIC_COLUMN_MISSING",
                message: "Missing line_code in sales.lines",
                resource_id: "total",
              },
              {
                code: "FIRST_PASS_DEFINITION_INVALID",
                message: "Invalid first-pass order",
                resource_id: "first pass",
              },
            ],
            warnings: [],
          },
        },
      ],
    });
    const row = rows.find(({ key }) => key === "metrics");
    expect(row?.blockers).toBe(3);
    expect(rows.some(({ key }) => key === "other")).toBe(false);
    expect(row?.lines.map(({ message }) => message)).toEqual([
      "Missing line_code in sales.lines",
      "Missing line_code in sales.lines",
      "Invalid first-pass order",
    ]);
    const line = row?.lines[0];
    expect(subjectIssueLink(line!.subjectId!, line!.code, line!.resourceId)).toEqual({
      path: "/subjects/plant%2Fquality/metrics/first%20pass",
    });
    expect(subjectIssueLink("plant", "METRIC_TABLE_AMBIGUOUS")).toEqual({
      path: "/subjects/plant/metrics",
    });
  });

  it("links each metric-scoped ontology or permission issue to its metric", () => {
    const rows = buildReleaseChecks({
      subjects: [
        {
          subjectId: "s1",
          check: {
            blockers: [
              {
                code: "METRIC_PERMISSION_BINDING_INVALID",
                message: "营收：权限维度无法绑定",
                resource_id: "m1",
              },
            ],
            warnings: [
              {
                code: "ONTOLOGY_METRIC_FACT_MISMATCH",
                message: "营收：事实表未映射",
                resource_id: "m1",
              },
              {
                code: "ONTOLOGY_DIMENSION_UNMAPPED",
                message: "营收：渠道未映射",
                resource_id: "m1",
              },
              {
                code: "ONTOLOGY_DIMENSION_UNMAPPED",
                message: "成本：产线未映射",
                resource_id: "m2",
              },
            ],
          },
        },
      ],
    });
    const lines = (key: string) =>
      rows
        .find((row) => row.key === key)!
        .lines.map((line) => [line.code, line.message, line.resourceId]);
    expect(lines("metrics")).toEqual([
      ["METRIC_PERMISSION_BINDING_INVALID", "营收：权限维度无法绑定", "m1"],
    ]);
    expect(lines("ontology")).toEqual([
      ["ONTOLOGY_METRIC_FACT_MISMATCH", "营收：事实表未映射", "m1"],
      ["ONTOLOGY_DIMENSION_UNMAPPED", "营收：渠道未映射", "m1"],
      ["ONTOLOGY_DIMENSION_UNMAPPED", "成本：产线未映射", "m2"],
    ]);
    expect(subjectIssueLink("s1", "ONTOLOGY_DIMENSION_UNMAPPED", "m2")).toEqual({
      path: "/subjects/s1/metrics/m2",
    });
    expect(subjectIssueLink("s1", "ONTOLOGY_METRIC_FACT_MISMATCH")).toEqual({
      path: "/subjects/s1/concepts",
    });
    expect(subjectIssueLink("s1", "METRIC_PERMISSION_BINDING_INVALID")).toEqual({
      path: "/subjects/s1/metrics",
    });
  });

  it("lists each concept and concept relation issue with its message and links to that object", () => {
    const rows = buildReleaseChecks({
      subjects: [
        {
          subjectId: "s1",
          check: {
            blockers: [
              {
                code: "ONTOLOGY_MAPPING_INVALID",
                message: "概念“设备”映射无效",
                resource_id: "c1",
              },
              {
                code: "ONTOLOGY_MAPPING_INVALID",
                message: "概念“工单”映射无效",
                resource_id: "c2",
              },
              { code: "ONTOLOGY_RELATION_INVALID", message: "关系“维修”无效", resource_id: "r1" },
              {
                code: "ONTOLOGY_CARDINALITY_CONFLICT",
                message: "关系“归属”基数应为 N:1",
                resource_id: "r2",
              },
            ],
            warnings: [
              {
                code: "ONTOLOGY_CARDINALITY_UNKNOWN",
                message: "关系“维修”基数无法推断",
                resource_id: "r3",
              },
              { code: "ONTOLOGY_MAPPING_INVALID", message: "概念映射无效" },
            ],
          },
        },
      ],
    });
    const ontology = rows.find((row) => row.key === "ontology")!;
    expect(ontology).toMatchObject({ blockers: 4, warnings: 2 });
    expect(
      ontology.lines.map((line) => [line.code, line.message, line.resourceId, line.count]),
    ).toEqual([
      ["ONTOLOGY_MAPPING_INVALID", "概念“设备”映射无效", "c1", 1],
      ["ONTOLOGY_MAPPING_INVALID", "概念“工单”映射无效", "c2", 1],
      ["ONTOLOGY_RELATION_INVALID", "关系“维修”无效", "r1", 1],
      ["ONTOLOGY_CARDINALITY_CONFLICT", "关系“归属”基数应为 N:1", "r2", 1],
      ["ONTOLOGY_CARDINALITY_UNKNOWN", "关系“维修”基数无法推断", "r3", 1],
      ["ONTOLOGY_MAPPING_INVALID", "概念映射无效", undefined, 1],
    ]);
    const links = ontology.lines.map((line) =>
      subjectIssueLink(line.subjectId!, line.code, line.resourceId),
    );
    expect(links).toEqual([
      { path: "/subjects/s1/concepts", query: { concept: "c1" } },
      { path: "/subjects/s1/concepts", query: { concept: "c2" } },
      { path: "/subjects/s1/concepts", query: { concept_relation: "r1" } },
      { path: "/subjects/s1/concepts", query: { concept_relation: "r2" } },
      { path: "/subjects/s1/concepts", query: { concept_relation: "r3" } },
      { path: "/subjects/s1/concepts" },
    ]);
    const current = { q: "plant", concept: "c9", concept_relation: "r9" };
    const merged = (link: { query?: object }) =>
      Object.fromEntries(
        Object.entries({ ...current, ...link.query }).filter(([, value]) => value !== undefined),
      );
    expect(merged(links[0]!)).toStrictEqual({ q: "plant", concept: "c1" });
    expect(merged(links[2]!)).toStrictEqual({ q: "plant", concept_relation: "r1" });
  });

  it("lists each table relation and validation case issue with its message and links to that object", () => {
    const rows = buildReleaseChecks({
      subjects: [
        {
          subjectId: "s1",
          check: {
            blockers: [
              {
                code: "DANGLING_RELATION",
                message: "表关系 orders.line_id → lines.id 引用了主题外的表或字段",
                resource_id: "join a",
              },
              {
                code: "DANGLING_RELATION",
                message: "表关系 orders.plant_id → plants.id 引用了主题外的表或字段",
                resource_id: "join-b",
              },
              {
                code: "VALIDATION_FAILED",
                message: "校验样例“良率”最近一次运行未通过",
                resource_id: "case-1",
              },
              {
                code: "VALIDATION_NOT_RUN",
                message: "校验样例“产量”尚未运行",
                resource_id: "case-2",
              },
              {
                code: "VALIDATION_STALE",
                message: "校验样例“返修”上次运行后指标已修改，需要重跑",
                resource_id: "case-3",
              },
              { code: "VALIDATION_ACCESS_REQUIRED", message: "A validation requires access" },
            ],
            warnings: [],
          },
        },
      ],
    });
    const lines = rows
      .filter((row) => row.key === "scope" || row.key === "validation")
      .flatMap((row) => row.lines);
    expect(lines.map((line) => [line.code, line.message, line.resourceId, line.count])).toEqual([
      ["DANGLING_RELATION", "表关系 orders.line_id → lines.id 引用了主题外的表或字段", "join a", 1],
      [
        "DANGLING_RELATION",
        "表关系 orders.plant_id → plants.id 引用了主题外的表或字段",
        "join-b",
        1,
      ],
      ["VALIDATION_FAILED", "校验样例“良率”最近一次运行未通过", "case-1", 1],
      ["VALIDATION_NOT_RUN", "校验样例“产量”尚未运行", "case-2", 1],
      ["VALIDATION_STALE", "校验样例“返修”上次运行后指标已修改，需要重跑", "case-3", 1],
      ["VALIDATION_ACCESS_REQUIRED", undefined, undefined, 1],
    ]);
    expect(
      lines.map((line) => subjectIssueLink(line.subjectId!, line.code, line.resourceId)),
    ).toEqual([
      { path: "/subjects/s1/relations", query: { table_relation: "join a" } },
      { path: "/subjects/s1/relations", query: { table_relation: "join-b" } },
      { path: "/subjects/s1/validation", query: { case_selected: "case-1" } },
      { path: "/subjects/s1/validation", query: { case_selected: "case-2" } },
      { path: "/subjects/s1/validation", query: { case_selected: "case-3" } },
      { path: "/subjects/s1/validation" },
    ]);
    expect(subjectIssueLink("s1", "DANGLING_RELATION")).toEqual({ path: "/subjects/s1/relations" });
  });

  it("counts failing, never-run and stale validations apart and keeps warnings from blocking", () => {
    const rows = buildReleaseChecks({
      serviceIssues: [
        { code: "WRITE_TOOLS_ENABLED", count: 1, blocking: false },
        { code: "PERMISSION_DIMENSION_SQL_BYPASS", count: 1, blocking: false },
      ],
      subjects: [
        {
          subjectId: "s1",
          check: {
            blockers: [
              { code: "VALIDATION_FAILED", message: "a: failed" },
              { code: "VALIDATION_NOT_RUN", message: "c: not run" },
              { code: "VALIDATION_STALE", message: "b: stale" },
              { code: "DANGLING_RELATION", message: "r1" },
            ],
            warnings: [
              { code: "TIME_WINDOW_MISSING", message: "t1" },
              { code: "ONTOLOGY_NEW_RULE", message: "server text" },
            ],
          },
        },
        {
          subjectId: "s2",
          check: { blockers: [{ code: "DANGLING_RELATION", message: "r2" }], warnings: [] },
        },
      ],
    });
    const byKey = Object.fromEntries(rows.map((row) => [row.key, row]));

    expect(rows.map((row) => row.key)).toEqual([
      "scope",
      "metrics",
      "ontology",
      "validation",
      "tools",
    ]);
    expect(byKey.scope).toMatchObject({
      blockers: 2,
      warnings: 0,
      lines: [
        { code: "DANGLING_RELATION", count: 1, blocking: true, message: "r1", subjectId: "s1" },
        { code: "DANGLING_RELATION", count: 1, blocking: true, message: "r2", subjectId: "s2" },
      ],
    });
    expect(byKey.validation).toMatchObject({
      blockers: 3,
      lines: [
        { code: "VALIDATION_FAILED", count: 1, blocking: true },
        { code: "VALIDATION_NOT_RUN", count: 1, blocking: true },
        { code: "VALIDATION_STALE", count: 1, blocking: true },
      ],
    });
    expect(subjectIssueLink("s1", "VALIDATION_NOT_RUN").path).toBe("/subjects/s1/validation");
    expect(byKey.metrics).toMatchObject({ blockers: 0, warnings: 1 });
    expect(byKey.ontology.lines).toEqual([
      {
        code: "ONTOLOGY_NEW_RULE",
        count: 1,
        blocking: false,
        message: "server text",
        subjectId: "s1",
      },
    ]);
    expect(byKey.tools).toMatchObject({ blockers: 0, warnings: 2 });
    expect(byKey.tools.lines.map((line) => line.code)).toEqual([
      "WRITE_TOOLS_ENABLED",
      "PERMISSION_DIMENSION_SQL_BYPASS",
    ]);
  });

  it("blocks an empty scope and reports unknown codes under other", () => {
    const rows = buildReleaseChecks({
      serviceIssues: [{ code: "SCOPE_EMPTY", count: 1, blocking: true }],
      subjects: [
        {
          subjectId: "s1",
          check: { blockers: [{ code: "NEW_GATE", message: "server text" }], warnings: [] },
        },
      ],
    });
    expect(rows.find((row) => row.key === "scope")?.blockers).toBe(1);
    expect(rows.find((row) => row.key === "tools")).toMatchObject({ blockers: 0, warnings: 0 });
    expect(rows.find((row) => row.key === "other")?.lines).toEqual([
      { code: "NEW_GATE", count: 1, blocking: true, message: "server text", subjectId: "s1" },
    ]);
  });
});
