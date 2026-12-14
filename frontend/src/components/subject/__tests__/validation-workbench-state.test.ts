import { describe, expect, it } from "vitest";
import { createI18n } from "vue-i18n";
import en from "~/locales/en";
import zh from "~/locales/zh";
import {
  checkFilter,
  checkMessageText,
  checkState,
  matchesCheck,
  runnableCheck,
  visibleCheckMessage,
} from "../validation-workbench-state";

const { t } = createI18n({ legacy: false, locale: "zh", messages: { zh } }).global;

const caseRow = {
  id: "case",
  name: "Check",
  question: "Count orders",
  subject_id: "topic",
  metric_id: "metric",
  enabled: true,
};

describe("quality check classification", () => {
  it("does not infer an outcome or render a result message if the server marks it restricted", () => {
    const restricted = {
      ...caseRow,
      last_status: "FAIL",
      last_message: "Restricted result",
      last_evidence: { result_redacted: true },
    };
    expect(checkState(restricted)).toBe("RESTRICTED");
    expect(visibleCheckMessage(restricted, t)).toBeNull();
    expect(matchesCheck(checkState(restricted), "ISSUES")).toBe(false);
    expect(runnableCheck(restricted)).toBe(false);
  });
  it("keeps disabled past failures separate from currently actionable checks", () => {
    const disabled = { ...caseRow, enabled: false, last_status: "FAIL" };
    expect(checkState(disabled)).toBe("DISABLED");
    expect(matchesCheck(checkState(disabled), "ISSUES")).toBe(false);
    expect(runnableCheck(disabled)).toBe(false);
    expect(checkState(caseRow)).toBe("PENDING");
    expect(checkFilter(["ISSUES", "PASS"])).toBe("ALL");
  });
  it("counts an enabled check that never ran as needing work, as the publish gate blocks it", () => {
    expect(matchesCheck(checkState(caseRow), "ISSUES")).toBe(true);
    expect(matchesCheck(checkState(caseRow), "PENDING")).toBe(true);
  });
  it("treats a pass recorded against older definitions as needing a rerun", () => {
    const stale = { ...caseRow, last_status: "PASS", stale: true };
    expect(checkState(stale)).toBe("STALE");
    expect(matchesCheck(checkState(stale), "ISSUES")).toBe(true);
    expect(matchesCheck(checkState(stale), "PASS")).toBe(false);
    expect(checkFilter("STALE")).toBe("STALE");
    expect(checkState({ ...caseRow, last_status: "FAIL", stale: true })).toBe("FAIL");
  });
  it("keeps free-form server text such as a database error verbatim", () => {
    const error = "Table 'mes.orders' doesn't exist";
    expect(checkMessageText(error, t)).toBe(error);
    expect(checkMessageText(`baseline metric: ${error}`, t)).toBe(`基准指标：${error}`);
  });
});

/** Exact strings ValidationCaseService records as a check's last message, with their locale text. */
const SERVER_MESSAGES: [string, string, Record<string, unknown>?][] = [
  ["execution succeeded", "executionSucceeded"],
  ["execution returned rows", "returnedRows"],
  [
    "non-empty assertion could not be verified: result was truncated before a complete row was returned",
    "nonEmptyTruncated",
  ],
  ["expected non-empty result but query returned zero rows", "noRows"],
  ["row count assertion cannot be trusted because the result was truncated", "rowCountTruncated"],
  ["row count matched", "rowCountMatched"],
  ["expected row count 3 but got 5", "rowCountMismatch", { expected: "3", actual: "5" }],
  ["metric value matched within tolerance", "metricMatched"],
  ["metric value is outside the configured tolerance", "metricOutsideTolerance"],
  ["result was truncated", "resultTruncated"],
  ["result is empty", "resultEmpty"],
  ["result has multiple rows or result sets; expected exactly one row", "multipleRows"],
  ["metric value is null", "metricNull"],
  ["expected a numeric metric_value column or a single numeric column", "notNumeric"],
  ["data source is unavailable", "datasourceUnavailable"],
  ["SQL execution failed", "sqlFailed"],
  [
    "Request parameter error: unsupported assertion type: CUSTOM",
    "unsupportedAssertion",
    { type: "CUSTOM" },
  ],
];

describe.each(["zh", "en"])("server check messages in %s", (locale) => {
  const i18n = createI18n({ legacy: false, locale, messages: { zh, en } }).global;
  const translate = (key: string, named: Record<string, unknown> = {}) =>
    i18n.t(`validation.messages.${key}`, named);

  it.each(SERVER_MESSAGES)("translates %j", (message, key, named) => {
    const text = checkMessageText(message, i18n.t);
    expect(text).toBe(translate(key, named));
    expect(text).not.toBe(`validation.messages.${key}`);
    expect(text).not.toBe(message);
  });

  it.each([
    ["metric: SQL execution failed", "metricSide", "sqlFailed"],
    ["baseline metric: result is empty", "baselineSide", "resultEmpty"],
  ])("translates the reconciliation side and its message in %j", (message, side, inner) => {
    const text = checkMessageText(message, i18n.t);
    expect(text).toBe(translate(side, { message: translate(inner) }));
    expect(text).not.toContain("validation.messages");
    expect(text).not.toContain(message);
  });

  it("renders a visible check message through the same translation", () => {
    const item = { ...caseRow, last_status: "PASS", last_message: "row count matched" };
    expect(visibleCheckMessage(item, i18n.t)).toBe(translate("rowCountMatched"));
  });
});
