import { describe, expect, it } from "vitest";
import type { McpServiceDiffVO } from "~/api/mcp-service";
import {
  countDraftChanges,
  filterWorkbenchNodes,
  summarizeValidationRun,
  summarizeValidations,
} from "../useSubjectWorkbench";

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

describe("subject workbench summary", () => {
  it("refreshes the pass rate directly from batch regression counts", () => {
    expect(
      summarizeValidationRun({
        total: 4,
        pass: 2,
        fail: 1,
        error: 1,
        total_duration_ms: 10,
        failures: [],
      }),
    ).toEqual({ passed: 2, checked: 4, pending: 0, rate: 50 });
  });

  it("counts each detailed edit once and falls back to component-level changes", () => {
    expect(
      countDraftChanges({
        ...unchanged,
        has_changes: true,
        data_scope_changed: true,
        tools_changed: true,
        metrics_changed: true,
        prompts_changed: true,
        modified_components: ["TOOLS", "METRICS", "PROMPTS", "DATA_SCOPE", "TABLE_RELATIONS"],
        added_tools: ["search"],
        deleted_tools: ["legacy"],
        modified_metrics: ["Revenue"],
        added_metrics: ["Orders"],
      }),
    ).toBe(7);
  });

  it("distinguishes a clean snapshot from an initial or otherwise unitemized draft", () => {
    expect(countDraftChanges(unchanged)).toBe(0);
    expect(countDraftChanges({ ...unchanged, has_changes: true })).toBe(1);
    expect(
      countDraftChanges({
        ...unchanged,
        has_changes: true,
        modified_components: ["INITIAL_RELEASE"],
      }),
    ).toBe(1);
  });

  it("calculates the pass rate among enabled cases with results and shows unrun cases separately", () => {
    expect(
      summarizeValidations([
        { enabled: true, last_status: "PASS" },
        { last_status: "FAIL" },
        { last_status: "ERROR" },
        { enabled: false, last_status: "PASS" },
        { enabled: true },
      ]),
    ).toEqual({ passed: 1, checked: 3, pending: 1, rate: 33 });
    expect(summarizeValidations([{ enabled: true }])).toEqual({
      passed: 0,
      checked: 0,
      pending: 1,
      rate: null,
    });
  });

  it("filters translated node labels without changing the count or route key", () => {
    const nodes = [
      { key: "tables", label: "Tables", count: 0 },
      { key: "metrics", label: "指标", count: 5 },
    ];
    expect(filterWorkbenchNodes(nodes, "  TABLE ")).toEqual([nodes[0]]);
    expect(filterWorkbenchNodes(nodes, "指标")).toEqual([nodes[1]]);
    expect(filterWorkbenchNodes(nodes, "")).toEqual(nodes);
    expect(filterWorkbenchNodes(nodes, "group")).toEqual([]);
  });
});
