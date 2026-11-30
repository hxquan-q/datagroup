import { expect, it, vi } from "vitest";
import {
  cancelAssistantTurn,
  createAssistantConversation,
  listAssistantCapabilities,
  listAssistantConversations,
  readAssistantEvents,
  rerunAssistantQuery,
  setAssistantFeedback,
  streamAssistantTurn,
  updateAssistantModel,
  updateAssistantSettings,
} from "../assistantChat";
import { http } from "../http";

it("reads assistant events across UTF-8 and CRLF boundaries and skips heartbeat comments", async () => {
  const bytes = new TextEncoder().encode(
    ': keepalive\r\n\r\nevent: delta\r\ndata: {"text":"良率"}\r\n\r\nevent: done\ndata: {}\n\n',
  );
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const byte of bytes) controller.enqueue(Uint8Array.of(byte));
      controller.close();
    },
  });
  const events = [];
  for await (const event of readAssistantEvents(stream)) events.push(event);
  expect(events).toEqual([
    { name: "delta", data: '{"text":"良率"}' },
    { name: "done", data: "{}" },
  ]);
});

it("can cancel conversation creation without changing the existing call", async () => {
  const request = vi.spyOn(http, "post").mockResolvedValue({ id: "created" });
  try {
    const signal = new AbortController().signal;
    await createAssistantConversation(signal);
    await createAssistantConversation();
    expect(request).toHaveBeenNthCalledWith(
      1,
      "/v1/assistant/sessions",
      undefined,
      expect.objectContaining({ signal }),
    );
    expect(request).toHaveBeenNthCalledWith(
      2,
      "/v1/assistant/sessions",
      undefined,
      expect.objectContaining({ signal: undefined }),
    );
  } finally {
    request.mockRestore();
  }
});

it("gives query reruns the same client timeout as streamed turns", async () => {
  const request = vi
    .spyOn(http, "post")
    .mockResolvedValueOnce(
      new ReadableStream({
        start(controller) {
          controller.enqueue(new TextEncoder().encode("event: done\ndata: {}\n\n"));
          controller.close();
        },
      }),
    )
    .mockResolvedValueOnce([]);
  try {
    await streamAssistantTurn(
      { conversation_id: "c", message: "query" },
      new AbortController(),
      () => {},
    );
    await rerunAssistantQuery("c", "t", "q");
    const chatTimeout = request.mock.calls[0]?.[2]?.timeout ?? 0;
    expect(chatTimeout).toBeGreaterThan(600_000);
    expect(request.mock.calls[1]).toEqual([
      "/v1/assistant/sessions/c/turns/t/queries/q",
      undefined,
      expect.objectContaining({ timeout: chatTimeout }),
    ]);
  } finally {
    request.mockRestore();
  }
});

it("dispatches tool progress and reply tokens on one assistant stream", async () => {
  const request = vi.spyOn(http, "post").mockResolvedValueOnce(
    new ReadableStream({
      start(controller) {
        controller.enqueue(
          new TextEncoder().encode(
            'event: status\ndata: {"tool":"search_metrics"}\n\nevent: delta\ndata: {"text":"Found"}\n\nevent: done\ndata: {}\n\n',
          ),
        );
        controller.close();
      },
    }),
  );
  const progress: string[] = [];
  try {
    await streamAssistantTurn(
      { conversation_id: "c", message: "search" },
      new AbortController(),
      (text) => progress.push(text),
      (tool) => progress.push(tool),
    );
    expect(progress).toEqual(["search_metrics", "Found"]);
  } finally {
    request.mockRestore();
  }
});

it("dispatches reasoning and tool phases while keeping the legacy start callback", async () => {
  const start = { id: "c1", name: "search_metrics", phase: "start", arguments: "{}" };
  const end = { ...start, phase: "end", status: "succeeded", output: "{}", duration_ms: 42 };
  const events = [
    ["ready", {}],
    ["ready", { attempt_id: "attempt/1" }],
    ["reasoning", { text: "Checking" }],
    ["tool", start],
    ["tool", end],
    ["delta", { text: "Found" }],
    ["done", { llm_configured: true }],
  ];
  const request = vi.spyOn(http, "post").mockResolvedValueOnce(
    new ReadableStream({
      start(controller) {
        const sse = events.map(
          ([name, data]) => "event: " + name + "\ndata: " + JSON.stringify(data) + "\n\n",
        );
        controller.enqueue(new TextEncoder().encode(sse.join("")));
        controller.close();
      },
    }),
  );
  try {
    const onDelta = vi.fn();
    const onTool = vi.fn();
    const onReady = vi.fn();
    const onReasoning = vi.fn();
    const onToolEvent = vi.fn();
    await streamAssistantTurn(
      { conversation_id: "c", turn_id: "t", retry: true },
      new AbortController(),
      onDelta,
      onTool,
      { onReady, onReasoning, onToolEvent },
    );
    expect(onReady.mock.calls).toEqual([["attempt/1"]]);
    expect(onReasoning.mock.calls).toEqual([["Checking"]]);
    expect(onTool.mock.calls).toEqual([["search_metrics"]]);
    expect(onToolEvent.mock.calls).toEqual([[start], [end]]);
    expect(onDelta.mock.calls).toEqual([["Found"]]);
  } finally {
    request.mockRestore();
  }
});

it("sends the session keyword and explicit null feedback", async () => {
  const get = vi.spyOn(http, "get").mockResolvedValue([]);
  const put = vi.spyOn(http, "put").mockResolvedValue(undefined);
  try {
    const signal = new AbortController().signal;
    await listAssistantConversations("Yield", signal);
    await setAssistantFeedback("reply/1", null, signal);
    expect(get).toHaveBeenCalledWith(
      "/v1/assistant/sessions",
      expect.objectContaining({ params: { keyword: "Yield" }, signal }),
    );
    expect(put).toHaveBeenCalledWith(
      "/v1/assistant/messages/reply%2F1/feedback",
      { feedback: null },
      expect.objectContaining({ signal }),
    );
  } finally {
    get.mockRestore();
    put.mockRestore();
  }
});

it("targets one stream attempt when stopping and preserves the old cancel call", async () => {
  const request = vi.spyOn(http, "delete").mockResolvedValue(undefined);
  try {
    await cancelAssistantTurn("session/1", "attempt/1");
    await cancelAssistantTurn("session/1");
    expect(request).toHaveBeenNthCalledWith(
      1,
      "/v1/assistant/sessions/session%2F1/active-turn",
      expect.objectContaining({ params: { attempt_id: "attempt/1" } }),
    );
    expect(request).toHaveBeenNthCalledWith(
      2,
      "/v1/assistant/sessions/session%2F1/active-turn",
      expect.objectContaining({ params: undefined }),
    );
  } finally {
    request.mockRestore();
  }
});

it("passes model selection, capability cancellation and explicit default clearing to the wire", async () => {
  const get = vi
    .spyOn(http, "get")
    .mockResolvedValue({ models: [], commands_enabled: true, mcp_enabled: true });
  const patch = vi.spyOn(http, "patch").mockResolvedValue({ chat_capable: true });
  const put = vi.spyOn(http, "put").mockResolvedValue(undefined);
  const post = vi.spyOn(http, "post").mockResolvedValueOnce(
    new ReadableStream({
      start(controller) {
        controller.enqueue(new TextEncoder().encode("event: done\ndata: {}\n\n"));
        controller.close();
      },
    }),
  );
  try {
    const abort = new AbortController();
    await listAssistantCapabilities(abort.signal);
    const model = await updateAssistantModel("model/1", {
      enabled: false,
      reasoning_efforts: [],
      default_reasoning_effort: null,
    });
    expect(model.chat_capable).toBe(true);
    await updateAssistantSettings({
      system_prompt: null,
      max_rounds: null,
      timeout_seconds: null,
      mcp_enabled: false,
    });
    const turn = {
      conversation_id: "c",
      retry: true,
      model_id: "model/1",
      reasoning_effort: "high",
    } as const;
    await streamAssistantTurn(turn, abort, () => {});
    expect(get).toHaveBeenCalledWith(
      "/v1/assistant/capabilities",
      expect.objectContaining({ signal: abort.signal }),
    );
    expect(patch).toHaveBeenCalledWith("/v1/assistant/admin/models/model%2F1", {
      enabled: false,
      reasoning_efforts: [],
      default_reasoning_effort: null,
    });
    expect(put).toHaveBeenCalledWith(
      "/v1/assistant/admin/settings",
      expect.objectContaining({ mcp_enabled: false }),
      expect.anything(),
    );
    expect(post).toHaveBeenCalledWith("/v1/assistant/chat", turn, expect.anything());
  } finally {
    get.mockRestore();
    patch.mockRestore();
    put.mockRestore();
    post.mockRestore();
  }
});
