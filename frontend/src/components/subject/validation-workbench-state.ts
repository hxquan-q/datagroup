import type { ValidationCaseVO } from "~/api/validation-case";

export const CHECK_STATUSES = [
  "ALL",
  "ISSUES",
  "PASS",
  "STALE",
  "PENDING",
  "RESTRICTED",
  "DISABLED",
] as const;
export type CheckFilter = (typeof CHECK_STATUSES)[number];
export type CheckState = Exclude<CheckFilter, "ALL" | "ISSUES"> | "FAIL" | "ERROR";

export function checkState(
  item: Pick<ValidationCaseVO, "enabled" | "last_evidence" | "last_status" | "stale">,
): CheckState {
  if (item.last_evidence?.result_redacted === true) return "RESTRICTED";
  if (item.enabled === false) return "DISABLED";
  switch (item.last_status) {
    case "PASS":
      return item.stale ? "STALE" : "PASS";
    case "FAIL":
    case "ERROR":
      return item.last_status;
    default:
      return "PENDING";
  }
}

export function checkFilter(value: unknown): CheckFilter {
  return CHECK_STATUSES.find((status) => status === value) ?? "ALL";
}

export function matchesCheck(state: CheckState, filter: CheckFilter) {
  return (
    filter === "ALL" ||
    (filter === "ISSUES"
      ? state === "FAIL" || state === "ERROR" || state === "STALE"
      : state === filter)
  );
}

export function visibleCheckMessage(item: ValidationCaseVO): string | null {
  return checkState(item) === "RESTRICTED" ? null : item.last_message || null;
}

export function runnableCheck(item: ValidationCaseVO): boolean {
  return item.enabled === true && checkState(item) !== "RESTRICTED";
}
