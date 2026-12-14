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
      ? state === "FAIL" || state === "ERROR" || state === "STALE" || state === "PENDING"
      : state === filter)
  );
}

type Translate = (key: string, named?: Record<string, unknown>) => string;

/** The fixed English results the server records for a check, by their locale key. */
const CHECK_MESSAGES = new Map([
  ["execution succeeded", "executionSucceeded"],
  ["execution returned rows", "returnedRows"],
  [
    "non-empty assertion could not be verified: result was truncated before a complete row was returned",
    "nonEmptyTruncated",
  ],
  ["expected non-empty result but query returned zero rows", "noRows"],
  ["row count assertion cannot be trusted because the result was truncated", "rowCountTruncated"],
  ["row count matched", "rowCountMatched"],
  ["metric value matched within tolerance", "metricMatched"],
  ["metric value is outside the configured tolerance", "metricOutsideTolerance"],
  ["result was truncated", "resultTruncated"],
  ["result is empty", "resultEmpty"],
  ["result has multiple rows or result sets; expected exactly one row", "multipleRows"],
  ["metric value is null", "metricNull"],
  ["expected a numeric metric_value column or a single numeric column", "notNumeric"],
  ["data source is unavailable", "datasourceUnavailable"],
  ["SQL execution failed", "sqlFailed"],
]);
const ROW_COUNT_MISMATCH = /^expected row count (\d+) but got (\d+)$/;
const UNSUPPORTED_ASSERTION = /^Request parameter error: unsupported assertion type: (.+)$/s;
/** A reconciliation failure names the side that failed, then that side's own message. */
const RECONCILIATION_SIDE = /^(metric|baseline metric): (.+)$/s;

/** A server check message in the UI language; free-form text such as a database error stays verbatim. */
export function checkMessageText(message: string, t: Translate): string {
  const key = CHECK_MESSAGES.get(message);
  if (key) return t(`validation.messages.${key}`);
  const counts = ROW_COUNT_MISMATCH.exec(message);
  if (counts) {
    return t("validation.messages.rowCountMismatch", { expected: counts[1], actual: counts[2] });
  }
  const unsupported = UNSUPPORTED_ASSERTION.exec(message);
  if (unsupported) return t("validation.messages.unsupportedAssertion", { type: unsupported[1] });
  const side = RECONCILIATION_SIDE.exec(message);
  if (!side) return message;
  const sideKey = side[1] === "metric" ? "metricSide" : "baselineSide";
  return t(`validation.messages.${sideKey}`, { message: checkMessageText(side[2], t) });
}

export function visibleCheckMessage(item: ValidationCaseVO, t: Translate): string | null {
  if (checkState(item) === "RESTRICTED" || !item.last_message) return null;
  return checkMessageText(item.last_message, t);
}

export function runnableCheck(item: ValidationCaseVO): boolean {
  return item.enabled === true && checkState(item) !== "RESTRICTED";
}
