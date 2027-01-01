import { describe, expect, it, vi } from "vitest";

vi.mock("~/api/subject", () => ({ getSubjectTables: vi.fn(), getTermsBySubject: vi.fn() }));
vi.mock("~/api/metric", () => ({ listMetrics: vi.fn() }));
vi.mock("~/api/ontology", () => ({ listConcepts: vi.fn() }));

import type { McpServiceDiffVO, McpServiceVO } from "~/api/mcp-service";
import { listMetrics } from "~/api/metric";
import { listConcepts } from "~/api/ontology";
import { getSubjectTables, getTermsBySubject } from "~/api/subject";
import {
  countDraftChanges,
  loadSubjectOverview,
  metricReleaseState,
  summarizeValidations,
} from "../useSubjectWorkbench";

const pageOf = (total: number) => ({ data: [], total, page: 1, size: 1, total_pages: total });

const unchanged: McpServiceDiffVO = {
  has_changes: false,
  active_version_number: null,
  changes: [],
};

describe("subject workbench summary", () => {
  it("counts each listed object-level change once", () => {
    expect(
      countDraftChanges({
        ...unchanged,
        has_changes: true,
        changes: [
          { object_type: "DATA_SCOPE", object_name: "主题 Sales", action: "ADDED" },
          { object_type: "TOOL", object_name: "search", action: "ADDED" },
          { object_type: "TOOL", object_name: "legacy", action: "DELETED" },
          { object_type: "METRIC", object_name: "Revenue", action: "MODIFIED" },
          { object_type: "METRIC", object_name: "Orders", action: "ADDED" },
          { object_type: "PROMPT", object_name: "analyze", action: "MODIFIED" },
          { object_type: "CONCEPT", object_name: "设备", action: "MODIFIED" },
        ],
      }),
    ).toBe(7);
  });

  it("distinguishes a clean snapshot from an initial or otherwise unitemized draft", () => {
    expect(countDraftChanges(unchanged)).toBe(0);
    expect(countDraftChanges({ ...unchanged, has_changes: true })).toBe(1);
  });

  it("calculates the pass rate among enabled cases with results and shows unrun cases separately", () => {
    expect(
      summarizeValidations([
        { enabled: true, last_status: "PASS" },
        { enabled: true, last_status: "PASS", stale: true },
        { last_status: "FAIL" },
        { last_status: "ERROR", stale: true },
        { enabled: false, last_status: "PASS" },
        { enabled: true },
        { enabled: true, last_status: "PASS", last_evidence: { result_redacted: true } },
      ]),
    ).toEqual({ enabled: 6, passed: 1, stale: 1, checked: 4, pending: 1, rate: 25 });
    expect(summarizeValidations([{ enabled: true }])).toEqual({
      enabled: 1,
      passed: 0,
      stale: 0,
      checked: 0,
      pending: 1,
      rate: null,
    });
  });

  it("reads every asset count, including concepts, from the list totals", async () => {
    vi.mocked(getSubjectTables).mockResolvedValue(pageOf(4));
    vi.mocked(listMetrics).mockResolvedValue(pageOf(7));
    vi.mocked(getTermsBySubject).mockResolvedValue(pageOf(2));
    vi.mocked(listConcepts).mockResolvedValue(pageOf(5));

    await expect(loadSubjectOverview("s1", false)).resolves.toEqual({
      counts: { tables: 4, metrics: 7, terms: 2, concepts: 5 },
      metrics: [],
      terms: [],
    });
    expect(listMetrics).toHaveBeenCalledWith("s1", 1, 1, undefined, undefined);
    expect(listConcepts).toHaveBeenCalledWith("s1", 1, 1, undefined);
  });

  it("requests only the first three member examples and counts the entire catalog", async () => {
    vi.mocked(getSubjectTables).mockResolvedValue(pageOf(2));
    vi.mocked(listConcepts).mockResolvedValue(pageOf(0));
    vi.mocked(listMetrics).mockResolvedValue(pageOf(20));
    vi.mocked(getTermsBySubject).mockResolvedValue(pageOf(9));
    const result = await loadSubjectOverview("quality", true);
    expect(result.counts).toEqual({ tables: 2, metrics: 20, terms: 9, concepts: 0 });
    expect(listMetrics).toHaveBeenCalledWith("quality", 1, 3, undefined, undefined);
    expect(getTermsBySubject).toHaveBeenCalledWith("quality", 1, 3, undefined, undefined);
  });

  it("tells whether the live version of a referencing service has a metric", () => {
    const service = { id: "s1", active_version_number: 3 } as McpServiceVO;
    const diff: McpServiceDiffVO = {
      ...unchanged,
      has_changes: true,
      changes: [
        { object_type: "TOOL", object_name: "search", action: "MODIFIED" },
        { object_type: "METRIC", object_name: "FPY", action: "ADDED", after: { code: "fpy" } },
        {
          object_type: "METRIC",
          object_name: "WO",
          action: "MODIFIED",
          before: { code: "wo" },
          after: { code: "wo", name: "WO v2" },
        },
      ],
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
