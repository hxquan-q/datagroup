import { describe, expect, it } from "vitest";
import type { McpServiceDiffVO, McpServiceVO } from "~/api/mcp-service";
import {
  countDraftChanges,
  metricReleaseState,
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
    ).toEqual({ enabled: 4, passed: 1, checked: 3, pending: 1, rate: 33 });
    expect(summarizeValidations([{ enabled: true }])).toEqual({
      enabled: 1,
      passed: 0,
      checked: 0,
      pending: 1,
      rate: null,
    });
  });

  it("tells whether the live version of a referencing service has a metric", () => {
    const service = { id: "s1", active_version_number: 3 } as McpServiceVO;
    const diff = {
      ...unchanged,
      has_changes: true,
      added_metrics: ["fpy"],
      modified_metrics: ["wo"],
    };
    expect(metricReleaseState("fpy", { service, diff })).toEqual({ kind: "added" });
    expect(metricReleaseState("wo", { service, diff })).toEqual({ kind: "modified" });
    expect(metricReleaseState("oee", { service, diff })).toEqual({ kind: "live", version: 3 });
    expect(
      metricReleaseState("oee", {
        service: { ...service, active_version_number: undefined },
        diff: unchanged,
      }),
    ).toEqual({ kind: "unpublished" });
  });
});
