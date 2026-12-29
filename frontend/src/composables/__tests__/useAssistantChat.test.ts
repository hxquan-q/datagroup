import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { effectScope, type EffectScope } from "vue";
import {
  cancelAssistantTurn,
  createAssistantConversation,
  readAssistantConversation,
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
