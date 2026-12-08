import { describe, expect, it } from "vitest";
import { editMetricFromCheck, returnToCheck } from "../validation-recheck-route";

describe("quality metric editor navigation", () => {
  it("returns to the same selected check with all filters intact and consumes the editor marker", () => {
    const input = {
      q: "topics",
      case_q: "reject",
      case_status: "ISSUES",
      case_page: "2",
      case_size: "10",
    };
    const edit = editMetricFromCheck("a/b", "reject-metric", "case-1", input);
    expect(edit.path).toBe("/subjects/a%2Fb/metrics/reject-metric");
    expect(returnToCheck("a/b", "reject-metric", edit.query)).toEqual({
      path: "/subjects/a%2Fb/validation",
      query: { ...input, case_selected: "case-1" },
    });
  });

  it("rejects unrelated, absent or ambiguous marker and selection values", () => {
    expect(returnToCheck("s", "m", { case_selected: "case" })).toBeUndefined();
    expect(
      returnToCheck("s", "m2", { quality_metric: "m", case_selected: "case" }),
    ).toBeUndefined();
    expect(
      returnToCheck("s", "m", { quality_metric: "m", case_selected: ["case", "other"] }),
    ).toBeUndefined();
    expect(
      returnToCheck("s", "new", { quality_metric: "new", case_selected: "case" }),
    ).toBeUndefined();
    expect(returnToCheck("s", "m", { quality_metric: "m", case_selected: " " })).toBeUndefined();
  });
});
