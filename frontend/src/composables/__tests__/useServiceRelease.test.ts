import { describe, expect, it } from "vitest";
import type { McpServiceDiffVO } from "~/api/mcp-service";
import { buildDraftChanges, buildReleaseChecks, subjectIssuePath } from "../useServiceRelease";

const unchanged: McpServiceDiffVO = {
  has_changes: false,
  modified_components: [],
  basic_info_changed: false,
  data_scope_changed: false,
  tools_changed: false,
  prompts_changed: false,
  added_tools: [],
  modified_tools: [],
  deleted_tools: [],
  added_prompts: [],
  modified_prompts: [],
  deleted_prompts: [],
};

describe("buildDraftChanges", () => {
  it("lists named edits per object and other components as one row", () => {
    const rows = buildDraftChanges({
      ...unchanged,
      has_changes: true,
      modified_components: ["TOOLS", "TABLE_RELATIONS"],
      basic_info_changed: true,
      tools_changed: true,
      added_tools: ["query_sales"],
      deleted_tools: ["old_tool"],
    });
    expect(rows.map(({ component, name, kind, tab }) => ({ component, name, kind, tab }))).toEqual([
      { component: "TOOLS", name: "query_sales", kind: "added", tab: "tools" },
      { component: "TOOLS", name: "old_tool", kind: "deleted", tab: "tools" },
      { component: "TABLE_RELATIONS", name: undefined, kind: "modified", tab: undefined },
      { component: "BASIC_INFO", name: undefined, kind: "modified", tab: "basic" },
    ]);
  });

  it("drops the initial-release marker and returns nothing without changes", () => {
    expect(
      buildDraftChanges({
        ...unchanged,
        has_changes: true,
        modified_components: ["INITIAL_RELEASE"],
      }),
    ).toEqual([]);
    expect(buildDraftChanges(unchanged)).toEqual([]);
    expect(buildDraftChanges(null)).toEqual([]);
  });
});

describe("buildReleaseChecks", () => {
  it("keeps release blockers actionable with server details and an exact metric link", () => {
    const rows = buildReleaseChecks({
      scopeEmpty: false,
      writeTools: 0,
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
    expect(subjectIssuePath(line!.subjectId!, line!.code, line!.resourceId)).toBe(
      "/subjects/plant%2Fquality/metrics/first%20pass",
    );
    expect(subjectIssuePath("plant", "METRIC_TABLE_AMBIGUOUS")).toBe("/subjects/plant/metrics");
  });

  it("links each metric-scoped ontology or permission issue to its metric", () => {
    const rows = buildReleaseChecks({
      scopeEmpty: false,
      writeTools: 0,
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
    expect(subjectIssuePath("s1", "ONTOLOGY_DIMENSION_UNMAPPED", "m2")).toBe(
      "/subjects/s1/metrics/m2",
    );
    expect(subjectIssuePath("s1", "ONTOLOGY_METRIC_FACT_MISMATCH")).toBe("/subjects/s1/concepts");
    expect(subjectIssuePath("s1", "METRIC_PERMISSION_BINDING_INVALID")).toBe(
      "/subjects/s1/metrics",
    );
  });

  it("counts failing and stale validations apart and keeps warnings from blocking", () => {
    const rows = buildReleaseChecks({
      scopeEmpty: false,
      writeTools: 1,
      subjects: [
        {
          subjectId: "s1",
          check: {
            blockers: [
              { code: "VALIDATION_FAILED", message: "a: failed" },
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
      lines: [{ code: "DANGLING_RELATION", count: 2, blocking: true, subjectId: "s1" }],
    });
    expect(byKey.validation).toMatchObject({
      blockers: 2,
      lines: [
        { code: "VALIDATION_FAILED", count: 1, blocking: true },
        { code: "VALIDATION_STALE", count: 1, blocking: true },
      ],
    });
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
    expect(byKey.tools).toMatchObject({ blockers: 0, warnings: 1 });
  });

  it("blocks an empty scope and reports unknown codes under other", () => {
    const rows = buildReleaseChecks({
      scopeEmpty: true,
      writeTools: 0,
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
