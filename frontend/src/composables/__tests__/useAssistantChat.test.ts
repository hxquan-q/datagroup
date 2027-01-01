import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { effectScope, type EffectScope } from "vue";
import {
  cancelAssistantTurn,
  createAssistantConversation,
  readAssistantConversation,
  rerunAssistantQuery,
  streamAssistantTurn,
  type AssistantTurn,
} from "~/api/assistantChat";
import { ApiError } from "~/api/http";
import { useAssistantChat } from "../useAssistantChat";

vi.mock("vue-i18n", async (original) => ({
  ...(await original<typeof import("vue-i18n")>()),
  useI18n: () => ({ t: (key: string) => key }),
}));
vi.mock("~/api/assistantChat", async (original) => ({
  ...(await original<typeof import("~/api/assistantChat")>()),
  createAssistantConversation: vi.fn(),
  readAssistantConversation: vi.fn(),
  rerunAssistantQuery: vi.fn(),
  streamAssistantTurn: vi.fn(),
  cancelAssistantTurn: vi.fn(),
}));

const create = vi.mocked(createAssistantConversation);
const read = vi.mocked(readAssistantConversation);
const stream = vi.mocked(streamAssistantTurn);
const conversation = { id: "c", title: null, updated_at: "", mode: "chat" as const };
const turn = (id: string, patch: Partial<AssistantTurn> = {}): AssistantTurn => ({
  id,
  message: id,
  reply: null,
  reply_id: null,
  status: "FAILED",
  proposals: [],
  artifacts: { sources: [], results: [], queries: [] },
  ...patch,
});
const saved = (...turns: AssistantTurn[]) => read.mockResolvedValueOnce({ conversation, turns });
const failsWith = (status: number, code?: string) =>
  stream.mockRejectedValueOnce(new ApiError("http", status, "internal detail", { code }));

let scope: EffectScope;
let chat: ReturnType<typeof useAssistantChat>;
function open() {
  scope?.stop();
  scope = effectScope();
  chat = scope.run(() =>
    useAssistantChat({ mode: "chat", context: () => undefined, historyChanged: () => {} }),
  )!;
}
beforeEach(() => {
  vi.spyOn(console, "warn").mockImplementation(() => {});
  create.mockResolvedValue(conversation);
  vi.mocked(cancelAssistantTurn).mockResolvedValue(undefined);
  open();
});
afterEach(() => {
  scope.stop();
  vi.resetAllMocks();
});

it("keeps each failure cause on its own turn through later questions and a reopened conversation", async () => {
  failsWith(504);
  saved(turn("a1"));
  await chat.send(false, "a1");
  expect(chat.failures.value).toEqual({ a1: "failure.timeout" });
  expect(chat.notice.value).toBe("");

  failsWith(502, "SM011");
  saved(turn("a1"), turn("a2"));
  await chat.send(false, "a2");
  expect(chat.failures.value).toEqual({ a1: "failure.timeout", a2: "failure.model" });

  open();
  saved(turn("a1"), turn("a2"), turn("a3"));
  await chat.resume("c");
  expect(chat.failures.value).toEqual({ a1: "failure.timeout", a2: "failure.model" });
});

const result = {
  kind: "metric" as const,
  columns: ["total"],
  rows: [[50]],
  truncated: false,
  row_filtered: false,
  sql_evidence: null,
};
const queries = [
  {
    id: "q",
    kind: "metric" as const,
    service_id: "svc",
    subject_id: "s",
    arguments: { metric: "units" },
  },
];
const measured = turn("count", {
  status: "SUCCEEDED",
  reply: "50 units",
  reply_id: "count-reply",
  artifacts: { sources: [], results: [result], queries },
});
const restricted = {
  ...measured,
  reply: "Access changed",
  artifacts: { sources: [], results: [], queries },
};

it("accepts the refreshed history when the same query reference no longer includes rows", async () => {
  saved(measured);
  await chat.resume("c");
  vi.mocked(rerunAssistantQuery).mockResolvedValueOnce([result]);
  await chat.rerun("count", "q");
  failsWith(403, "PM001");
  saved(restricted);
  await chat.send(false, "more");
  expect(chat.turns.value).toEqual([restricted]);
  expect(chat.rerunResults.value).toEqual({});
  expect(chat.input.value).toBe("more");
});

it("clears the old rerun and applies the latest visibility after a subject grant changes", async () => {
  saved(measured);
  await chat.resume("c");
  vi.mocked(rerunAssistantQuery).mockResolvedValueOnce([result]);
  await chat.rerun("count", "q");
  expect(chat.rerunResults.value.q?.results).toEqual([result]);
  vi.mocked(rerunAssistantQuery).mockRejectedValueOnce(
    new ApiError("http", 403, "Denied", { code: "PM001" }),
  );
  saved(restricted);
  await chat.rerun("count", "q");
  expect(chat.rerunResults.value.q).toEqual({ results: [], denied: true });
  expect(chat.turns.value).toEqual([restricted]);
});

it("drops the cause once a retry succeeds", async () => {
  failsWith(403, "MS030");
  saved(turn("b1"));
  await chat.send(false, "b1");
  expect(chat.failures.value).toEqual({ b1: "failure.permission" });

  stream.mockResolvedValueOnce({
    llm_configured: true,
    turn: turn("b1", { status: "SUCCEEDED", reply: "ok", reply_id: "r" }),
  });
  await chat.send(true, "b1", "b1");
  expect(chat.failures.value).toEqual({});
});

it("hides the prior answer on a permission refusal even if the history refresh fails", async () => {
  saved(measured);
  await chat.resume("c");
  vi.mocked(rerunAssistantQuery).mockResolvedValueOnce([result]);
  await chat.rerun("count", "q");
  failsWith(403, "PM001");
  read.mockRejectedValueOnce(new ApiError("http", 503, "Unavailable"));
  await chat.send(false, "more");
  expect(chat.turns.value[0]?.reply).toBeNull();
  expect(chat.turns.value[0]?.artifacts.results).toEqual([]);
  expect(chat.rerunResults.value).toEqual({});
  expect(chat.input.value).toBe("more");
});

it("refreshes denied answers while keeping a newer question that finishes first", async () => {
  saved(measured);
  await chat.resume("c");
  vi.mocked(rerunAssistantQuery).mockRejectedValueOnce(
    new ApiError("http", 403, "Denied", { code: "PM001" }),
  );
  let release!: () => void;
  read.mockReturnValueOnce(
    new Promise((resolve) => {
      release = () => resolve({ conversation, turns: [restricted] });
    }),
  );
  const retry = chat.rerun("count", "q");
  await vi.waitFor(() => expect(read).toHaveBeenCalledTimes(2));
  expect(chat.turns.value[0]?.reply).toBeNull();
  const latest = turn("new", { reply_id: "latest", reply: "New answer", status: "SUCCEEDED" });
  stream.mockResolvedValueOnce({ turn: latest, llm_configured: true });
  await chat.send(false, "new");
  release();
  await retry;
  expect(chat.turns.value).toEqual([restricted, latest]);
});

it("reports a failed regeneration on the turn whose earlier answer was kept", async () => {
  const answered = turn("k1", { status: "SUCCEEDED", reply: "old", reply_id: "r1" });
  saved(answered);
  await chat.resume("c");
  failsWith(504);
  saved(answered);
  await chat.send(true, "k1", "k1");
  expect(chat.failures.value).toEqual({ k1: "failure.timeout" });

  chat.turns.value = [turn("k1", { status: "SUCCEEDED", reply: "new", reply_id: "r2" })];
  expect(chat.failures.value).toEqual({});
});

it("tells an unpublished service apart from a conversation that is busy elsewhere", async () => {
  failsWith(409, "MS025");
  saved(turn("s1"));
  await chat.send(false, "s1");
  expect(chat.failures.value).toEqual({ s1: "failure.service" });

  failsWith(409, "SM014");
  saved(turn("s1"));
  await chat.send(false, "s2");
  expect(chat.notice.value).toBe("busyElsewhere");
  expect(chat.failures.value).toEqual({ s1: "failure.service" });
  expect(chat.input.value).toBe("s2");
});

it("shows the cause in the transcript when no saved turn can carry it", async () => {
  stream.mockRejectedValueOnce(new ApiError("network", 0, "Network Error"));
  read.mockRejectedValueOnce(new ApiError("network", 0, "Network Error"));
  await chat.send(false, "n1");
  expect(chat.notice.value).toBe("failure.network");
  expect(chat.input.value).toBe("n1");
});

it("replaces an earlier cause when the reader stops the retry", async () => {
  failsWith(502, "SM011");
  saved(turn("p1"));
  await chat.send(false, "p1");
  stream.mockImplementationOnce(async (_request, _controller, _delta, _tool, handlers) => {
    handlers?.onReady?.("attempt");
    chat.stop();
    throw new ApiError("canceled", 0, "canceled");
  });
  saved(turn("p1"));
  await chat.send(true, "p1", "p1");
  expect(chat.failures.value).toEqual({ p1: "stopped" });
});

it("attaches the missing model setting to the unanswered turn", async () => {
  stream.mockResolvedValueOnce({ llm_configured: false, turn: turn("m1") });
  await chat.send(false, "m1");
  expect(chat.failures.value).toEqual({ m1: "notConfigured" });
  expect(chat.notice.value).toBe("");
});

it("keeps the server's cause when the reload still reads the turn as running", async () => {
  failsWith(504);
  saved(turn("r1", { status: "RUNNING" }));
  await chat.send(false, "r1");
  expect(chat.failures.value).toEqual({ r1: "failure.timeout" });
  expect(chat.turns.value[0]?.status).toBe("FAILED");
});

it("does not report a failure when the connection dropped but the answer was saved", async () => {
  stream.mockRejectedValueOnce(new ApiError("network", 0, "Network Error"));
  saved(turn("w1", { status: "SUCCEEDED", reply: "ok", reply_id: "r" }));
  await chat.send(false, "w1");
  expect(chat.failures.value).toEqual({});
  expect(chat.notice.value).toBe("");
});

it("says that a disconnected turn is still running instead of calling it failed", async () => {
  stream.mockRejectedValueOnce(new ApiError("network", 0, "Network Error"));
  saved(turn("o1", { status: "RUNNING" }));
  await chat.send(false, "o1");
  expect(chat.failures.value).toEqual({});
  expect(chat.notice.value).toBe("busyElsewhere");
});
