import { expect, it, vi } from "vitest";
import {
  buildAssistantFeedbackRequest,
  buildAssistantGapReportRequest,
  canReportFailureGap,
  canReportFeedbackGap,
  reportAssistantGap,
  resolveFeedbackAction,
  setAssistantFeedback,
  type AssistantTurn,
} from "../assistantChat";
import { http } from "../http";

function turn(patch: Partial<AssistantTurn> = {}): AssistantTurn {
  return {
    id: "turn-1",
    message: "question",
    reply: "answer",
    reply_id: "reply-1",
    status: "SUCCEEDED",
    gap_reportable: true,
    proposals: [],
    artifacts: { sources: [], results: [], queries: [] },
    ...patch,
  };
}

it("sends only feedback for ordinary ratings and strips report fields", () => {
  expect(buildAssistantFeedbackRequest("UP", { category: "WRONG_ANSWER" })).toEqual({
    feedback: "UP",
  });
  expect(buildAssistantFeedbackRequest(null, { category: "OTHER" })).toEqual({
    feedback: null,
  });
  expect(buildAssistantFeedbackRequest("DOWN")).toEqual({ feedback: "DOWN" });
});

it("attaches category and trimmed optional description only for reported dislikes", async () => {
  expect(
    buildAssistantFeedbackRequest("DOWN", {
      category: "MISSING_KNOWLEDGE",
      description: "  missing metric definition  ",
    }),
  ).toEqual({
    feedback: "DOWN",
    report_gap: true,
    category: "MISSING_KNOWLEDGE",
    description: "missing metric definition",
  });
  expect(
    buildAssistantFeedbackRequest("DOWN", {
      category: "QUERY_FAILED",
      description: "   ",
    }),
  ).toEqual({
    feedback: "DOWN",
    report_gap: true,
    category: "QUERY_FAILED",
  });

  const put = vi.spyOn(http, "put").mockResolvedValue(undefined);
  try {
    const signal = new AbortController().signal;
    await setAssistantFeedback("reply/1", "DOWN", signal);
    await setAssistantFeedback("reply/1", "DOWN", signal, {
      category: "WRONG_ANSWER",
      description: "  wrong total  ",
    });
    expect(put).toHaveBeenNthCalledWith(
      1,
      "/v1/assistant/messages/reply%2F1/feedback",
      { feedback: "DOWN" },
      expect.objectContaining({ signal }),
    );
    expect(put).toHaveBeenNthCalledWith(
      2,
      "/v1/assistant/messages/reply%2F1/feedback",
      {
        feedback: "DOWN",
        report_gap: true,
        category: "WRONG_ANSWER",
        description: "wrong total",
      },
      expect.objectContaining({ signal }),
    );
  } finally {
    put.mockRestore();
  }
});

it("posts failure gap reports to the turn endpoint without service or version fields", async () => {
  expect(buildAssistantGapReportRequest({ category: "OTHER", description: "  detail  " })).toEqual({
    category: "OTHER",
    description: "detail",
  });
  expect(buildAssistantGapReportRequest({ category: "QUERY_FAILED" })).toEqual({
    category: "QUERY_FAILED",
  });

  const post = vi.spyOn(http, "post").mockResolvedValue(undefined);
  try {
    const signal = new AbortController().signal;
    await reportAssistantGap("turn/1", { category: "QUERY_FAILED" }, signal);
    await reportAssistantGap("turn/1", { category: "OTHER", description: "  timeout  " }, signal);
    expect(post).toHaveBeenNthCalledWith(
      1,
      "/v1/assistant/turns/turn%2F1/report-gap",
      { category: "QUERY_FAILED" },
      expect.objectContaining({ signal }),
    );
    expect(post).toHaveBeenNthCalledWith(
      2,
      "/v1/assistant/turns/turn%2F1/report-gap",
      { category: "OTHER", description: "timeout" },
      expect.objectContaining({ signal }),
    );
    for (const call of post.mock.calls) {
      expect(call[1]).not.toHaveProperty("report_gap");
      expect(call[1]).not.toHaveProperty("service_id");
      expect(call[1]).not.toHaveProperty("service_version");
      expect(call[1]).not.toHaveProperty("version");
    }
  } finally {
    post.mockRestore();
  }
});

it("limits gap reporting to eligible original turns and preserves rating toggles", () => {
  expect(canReportFeedbackGap(turn())).toBe(true);
  expect(canReportFeedbackGap(turn({ gap_reportable: false }))).toBe(false);
  expect(canReportFeedbackGap(turn({ gap_reportable: undefined }))).toBe(false);
  expect(canReportFeedbackGap(turn({ status: "FAILED" }))).toBe(false);
  expect(canReportFeedbackGap(turn({ reply_id: null }))).toBe(false);

  expect(resolveFeedbackAction(turn(), "DOWN")).toBe("report-gap");
  expect(resolveFeedbackAction(turn({ feedback: "UP" }), "DOWN")).toBe("report-gap");
  expect(resolveFeedbackAction(turn({ feedback: "DOWN" }), "DOWN")).toBe("submit");
  expect(resolveFeedbackAction(turn({ feedback: "DOWN" }), "UP")).toBe("submit");
  expect(resolveFeedbackAction(turn({ gap_reportable: false }), "DOWN")).toBe("submit");
  expect(resolveFeedbackAction(turn({ gap_reportable: undefined }), "DOWN")).toBe("submit");

  const failed = turn({
    status: "FAILED",
    reply: null,
    reply_id: null,
    gap_reportable: true,
  });
  expect(canReportFailureGap(failed)).toBe(true);
  expect(canReportFailureGap({ ...failed, gap_reportable: false })).toBe(false);
  expect(canReportFailureGap({ ...failed, gap_reportable: undefined })).toBe(false);
  expect(canReportFailureGap({ ...failed, reply_id: "reply-1" })).toBe(false);
  expect(canReportFailureGap({ ...failed, status: "RUNNING" })).toBe(false);
  expect(canReportFailureGap(turn())).toBe(false);
});
