import type { LocationQuery } from "vue-router";
import type { PublishCheck, PublishIssue, ValidationCaseVO } from "~/api/validation-case";
import { checkState } from "./validation-workbench-state";

export const PREFLIGHT_QUALITY_ANCHOR = "#release-quality";

export const QUALITY_REASONS = ["notPassing", "outdated", "accessRequired"] as const;
export type QualityReason = (typeof QUALITY_REASONS)[number];

export interface PreflightQualityGroup {
  reason: QualityReason;
  blockers: number;
  warnings: number;
  caseIds: string[];
}

function caseId(issue: PublishIssue) {
  const value = issue.resource_id;
  return typeof value === "string" && value.trim() ? value : undefined;
}

/** A stale blocker has a matching warning. For old payloads only, pair anonymous counts. */
export function preflightQualityGroups(check: PublishCheck): PreflightQualityGroup[] {
  const failed = check.blockers.filter((issue) => issue.code === "VALIDATION_FAILED");
  const explicitStale = check.blockers.filter((issue) => issue.code === "VALIDATION_STALE");
  const staleWarnings = check.warnings.filter((issue) => issue.code === "VALIDATION_STALE");
  const staleWarningRefs = new Set(staleWarnings.map(caseId).filter((id) => id !== undefined));
  const matchesStaleWarning = (issue: PublishIssue) => {
    const id = caseId(issue);
    return id !== undefined && staleWarningRefs.has(id);
  };
  const identifiedStaleFailures = failed.filter(matchesStaleWarning);
  const anonymous = (issues: PublishIssue[]) => issues.filter((issue) => !caseId(issue)).length;
  const repeatedExplicit = new Set([...explicitStale, ...identifiedStaleFailures].map(caseId));
  const anonymousExplicit = Math.min(anonymous(explicitStale), anonymous(staleWarnings));
  const anonymousFailed = Math.min(anonymous(failed), anonymous(staleWarnings) - anonymousExplicit);
  const unpairedWarning = (issue: PublishIssue) => {
    const id = caseId(issue);
    return id === undefined || !repeatedExplicit.has(id);
  };
  const uniqueRefs = (issues: PublishIssue[]) => [
    ...new Set(issues.map(caseId).filter((id) => id !== undefined)),
  ];
  const failedWarnings = check.warnings.filter((issue) => issue.code === "VALIDATION_FAILED");
  const groups: PreflightQualityGroup[] = [
    {
      reason: "notPassing",
      blockers: failed.length - identifiedStaleFailures.length - anonymousFailed,
      warnings: failedWarnings.length,
      caseIds: uniqueRefs([
        ...failed.filter((issue) => !matchesStaleWarning(issue)),
        ...failedWarnings,
      ]),
    },
    {
      reason: "outdated",
      blockers: explicitStale.length + identifiedStaleFailures.length + anonymousFailed,
      warnings: staleWarnings.filter(unpairedWarning).length - anonymousExplicit - anonymousFailed,
      caseIds: uniqueRefs([...explicitStale, ...staleWarnings]),
    },
    {
      reason: "accessRequired",
      blockers: check.blockers.filter((issue) => issue.code === "VALIDATION_ACCESS_REQUIRED")
        .length,
      warnings: check.warnings.filter((issue) => issue.code === "VALIDATION_ACCESS_REQUIRED")
        .length,
      caseIds: [],
    },
  ];
  return groups.filter((item) => Boolean(item.blockers || item.warnings));
}

/** IDs and labels come only from the current subject list and a readable, active check. */
export function verifiedCasesForGroup(
  group: Pick<PreflightQualityGroup, "caseIds">,
  subjectId: string,
  visibleCases: readonly ValidationCaseVO[],
) {
  const byId = new Map(
    visibleCases
      .filter(
        (item) =>
          item.subject_id === subjectId &&
          checkState(item) !== "RESTRICTED" &&
          item.enabled !== false,
      )
      .map((item) => [item.id, item]),
  );
  return group.caseIds.flatMap((id) => {
    const item = byId.get(id);
    return item ? [{ id, name: item.name }] : [];
  });
}

export function activeQualityReason(
  query: LocationQuery,
  groups: readonly PreflightQualityGroup[],
) {
  const value = query.impact_reason;
  if (value === "none") return undefined;
  return groups.find((group) => group.reason === value)?.reason ?? groups[0]?.reason;
}

export function qualityChecksFromImpact(
  subjectId: string,
  reason: QualityReason | undefined,
  query: LocationQuery,
) {
  return {
    path: `/subjects/${encodeURIComponent(subjectId)}/validation`,
    query: {
      ...query,
      // A preflight without a verified case ID cannot justify selecting or filtering a case.
      case_q: undefined,
      case_status: undefined,
      case_page: undefined,
      case_size: undefined,
      case_selected: undefined,
      quality_from: "impact",
      impact_reason: reason ?? "none",
    },
  };
}

export function qualityCaseFromImpact(
  subjectId: string,
  reason: QualityReason,
  query: LocationQuery,
  item: ReturnType<typeof verifiedCasesForGroup>[number],
) {
  const list = qualityChecksFromImpact(subjectId, reason, query);
  return { ...list, query: { ...list.query, case_selected: item.id } };
}

export function returnToReleaseImpact(subjectId: string, query: LocationQuery) {
  if (query.quality_from !== "impact") return;
  const context = { ...query };
  for (const key of [
    "quality_from",
    "case_q",
    "case_status",
    "case_page",
    "case_size",
    "case_selected",
  ])
    delete context[key];
  return {
    path: `/subjects/${encodeURIComponent(subjectId)}/impact`,
    query: context,
    hash: PREFLIGHT_QUALITY_ANCHOR,
  };
}
