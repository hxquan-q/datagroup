import { describe, expect, it } from "vitest";
import type { ValidationCaseVO } from "~/api/validation-case";
import {
  activeQualityReason,
  preflightQualityGroups,
  qualityChecksFromImpact,
  qualityCaseFromImpact,
  verifiedCasesForGroup,
  returnToReleaseImpact,
} from "../subject-preflight-quality";

const issue = (code: string) => ({ code, message: "The same content is never a locator" });

describe("subject release preflight quality", () => {
  it("groups each validation blocker by its reason and ignores other gate issues", () => {
    const groups = preflightQualityGroups({
      blockers: [
        issue("VALIDATION_FAILED"),
        issue("VALIDATION_NOT_RUN"),
        issue("VALIDATION_STALE"),
        issue("VALIDATION_ACCESS_REQUIRED"),
        issue("DANGLING_RELATION"),
      ],
      warnings: [],
    });
    expect(groups).toEqual([
      { reason: "notPassing", blockers: 1, warnings: 0, caseIds: [] },
      { reason: "notRun", blockers: 1, warnings: 0, caseIds: [] },
      { reason: "outdated", blockers: 1, warnings: 0, caseIds: [] },
      { reason: "accessRequired", blockers: 1, warnings: 0, caseIds: [] },
    ]);
    expect(activeQualityReason({ impact_reason: "outdated" }, groups)).toBe("outdated");
    expect(activeQualityReason({ impact_reason: "none" }, groups)).toBeUndefined();
  });

  it("keeps a standalone warning non-blocking and reports an empty queue faithfully", () => {
    expect(preflightQualityGroups({ blockers: [], warnings: [issue("VALIDATION_STALE")] })).toEqual(
      [{ reason: "outdated", blockers: 0, warnings: 1, caseIds: [] }],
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
      hash: "#release-quality",
      query: { q: "topic-directory", impact_reason: "outdated" },
    });
    expect(returnToReleaseImpact("s", { quality_from: "https://example.invalid" })).toBeUndefined();
  });
});

it("links cases by identifier, never by message, and keeps blockers apart from warnings", () => {
  const typed = (code: string, resource_id: string) => ({ ...issue(code), resource_id });
  const groups = preflightQualityGroups({
    blockers: [
      typed("VALIDATION_FAILED", "failing"),
      typed("VALIDATION_NOT_RUN", "never-run"),
      typed("VALIDATION_STALE", "outdated"),
      issue("VALIDATION_STALE"),
    ],
    warnings: [typed("VALIDATION_STALE", "standalone")],
  });
  expect(groups).toEqual([
    { reason: "notPassing", blockers: 1, warnings: 0, caseIds: ["failing"] },
    { reason: "notRun", blockers: 1, warnings: 0, caseIds: ["never-run"] },
    { reason: "outdated", blockers: 2, warnings: 1, caseIds: ["outdated", "standalone"] },
  ]);
});

it("creates evidence targets only for matching nonredacted cases confirmed by the current subject read", () => {
  const check: ValidationCaseVO = {
    id: "actual",
    subject_id: "s",
    metric_id: "m",
    name: "Repeated label",
    question: "Check",
    enabled: true,
  };
  const targets = verifiedCasesForGroup(
    { caseIds: ["actual", "missing", "unrelated", "hidden", "retired"] },
    "s",
    [
      check,
      { ...check, id: "unrelated", subject_id: "other" },
      { ...check, id: "hidden", last_evidence: { result_redacted: true } },
      { ...check, id: "retired", enabled: false },
    ],
  );
  expect(targets).toEqual([{ id: "actual", name: "Repeated label" }]);
  expect(qualityCaseFromImpact("s", "outdated", {}, targets[0]!).query).toMatchObject({
    case_selected: "actual",
    impact_reason: "outdated",
    quality_from: "impact",
  });
});
