import { describe, expect, it } from "vitest";
import {
  checkFilter,
  checkState,
  matchesCheck,
  runnableCheck,
  visibleCheckMessage,
} from "../validation-workbench-state";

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
    expect(visibleCheckMessage(restricted)).toBeNull();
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
  it("treats a pass recorded against older definitions as needing a rerun", () => {
    const stale = { ...caseRow, last_status: "PASS", stale: true };
    expect(checkState(stale)).toBe("STALE");
    expect(matchesCheck(checkState(stale), "ISSUES")).toBe(true);
    expect(matchesCheck(checkState(stale), "PASS")).toBe(false);
    expect(checkFilter("STALE")).toBe("STALE");
    expect(checkState({ ...caseRow, last_status: "FAIL", stale: true })).toBe("FAIL");
  });
});
