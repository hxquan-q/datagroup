import { describe, expect, it } from "vitest";
import {
  activeQualityReason,
  preflightQualityGroups,
  qualityChecksFromImpact,
  returnToReleaseImpact,
} from "../subject-preflight-quality";

const issue = (code: string) => ({ code, message: "The same content is never a locator" });

describe("subject release preflight quality", () => {
  it("does not double-count the stale warning that accompanies a legacy blocker", () => {
    const groups = preflightQualityGroups({
      blockers: [
        issue("VALIDATION_FAILED"),
        issue("VALIDATION_FAILED"),
        issue("VALIDATION_ACCESS_REQUIRED"),
        issue("DANGLING_RELATION"),
      ],
      warnings: [issue("VALIDATION_STALE")],
    });
    expect(groups).toEqual([
      { reason: "notPassing", blockers: 1, warnings: 0 },
      { reason: "outdated", blockers: 1, warnings: 0 },
      { reason: "accessRequired", blockers: 1, warnings: 0 },
    ]);
    expect(activeQualityReason({ impact_reason: "outdated" }, groups)).toBe("outdated");
    expect(activeQualityReason({ impact_reason: "none" }, groups)).toBeUndefined();
  });

  it("keeps a standalone warning non-blocking and reports an empty queue faithfully", () => {
    expect(preflightQualityGroups({ blockers: [], warnings: [issue("VALIDATION_STALE")] })).toEqual(
      [{ reason: "outdated", blockers: 0, warnings: 1 }],
    );
    expect(preflightQualityGroups({ blockers: [], warnings: [] })).toEqual([]);
  });

  it("starts from the scoped unfiltered list, not a previous unrelated case, and restores preflight", () => {
    const from = {
      q: "topic-directory",
      impact_reason: "outdated",
      case_value: "unrelated",
      case_selected: "old",
      case_status: "PASS",
    };
    const link = qualityChecksFromImpact("s/a", "outdated", from);
    expect(link).toEqual({
      path: "/subjects/s%2Fa/validation",
      query: {
        ...from,
        case_selected: undefined,
        case_status: undefined,
        case_page: undefined,
        case_q: undefined,
        case_size: undefined,
        quality_from: "impact",
      },
    });
    const back = returnToReleaseImpact("s/a", {
      q: "topic-directory",
      quality_from: "impact",
      impact_reason: "outdated",
      case_selected: "found",
      case_status: "ISSUES",
    });
    expect(back).toEqual({
      path: "/subjects/s%2Fa/impact",
      query: { q: "topic-directory", impact_reason: "outdated" },
    });
    expect(returnToReleaseImpact("s", { quality_from: "https://example.invalid" })).toBeUndefined();
  });
});
