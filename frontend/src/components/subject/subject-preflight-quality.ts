import type { LocationQuery } from "vue-router";
import type { PublishCheck } from "~/api/validation-case";

export const QUALITY_REASONS = ["notPassing", "outdated", "accessRequired"] as const;
export type QualityReason = (typeof QUALITY_REASONS)[number];

export interface PreflightQualityGroup {
  reason: QualityReason;
  blockers: number;
  warnings: number;
}

/** The legacy server repeats stale blockers as warnings. Work from codes, never message text. */
export function preflightQualityGroups(check: PublishCheck): PreflightQualityGroup[] {
  const count = (list: PublishCheck["blockers"], code: string) =>
    list.filter((issue) => issue.code === code).length;
  const genericBlockers = count(check.blockers, "VALIDATION_FAILED");
  const explicitStale = count(check.blockers, "VALIDATION_STALE");
  const staleWarnings = count(check.warnings, "VALIDATION_STALE");
  const staleRepeats = Math.min(genericBlockers + explicitStale, staleWarnings);
  const staleGeneric = Math.max(0, staleRepeats - explicitStale);
  return [
    {
      reason: "notPassing",
      blockers: genericBlockers - staleGeneric,
      warnings: count(check.warnings, "VALIDATION_FAILED"),
    },
    {
      reason: "outdated",
      blockers: explicitStale + staleGeneric,
      warnings: staleWarnings - staleRepeats,
    },
    {
      reason: "accessRequired",
      blockers: count(check.blockers, "VALIDATION_ACCESS_REQUIRED"),
      warnings: count(check.warnings, "VALIDATION_ACCESS_REQUIRED"),
    },
  ].filter((item): item is PreflightQualityGroup => Boolean(item.blockers || item.warnings));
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
  return { path: `/subjects/${encodeURIComponent(subjectId)}/impact`, query: context };
}
