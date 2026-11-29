import { expect, it, vi } from "vitest";
import { readAssistantEvents, rerunAssistantQuery, streamAssistantTurn } from "../assistantChat";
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
  expect(events).toEqual([{ name: "delta", data: '{"text":"良率"}' }, { name: "done", data: "{}" }]);
});

it("gives query reruns the same client timeout as streamed turns", async () => {
  const request = vi.spyOn(http, "post")
    .mockResolvedValueOnce(new ReadableStream({
      start(controller) {
        controller.enqueue(new TextEncoder().encode("event: done\ndata: {}\n\n"));
        controller.close();
      },
    }))
    .mockResolvedValueOnce([]);
  try {
    await streamAssistantTurn({ conversation_id: "c", message: "query" }, new AbortController(), () => {});
    await rerunAssistantQuery("c", "t", "q");
    const chatTimeout = request.mock.calls[0]?.[2]?.timeout ?? 0;
    expect(chatTimeout).toBeGreaterThan(90_000);
    expect(request.mock.calls[1]).toEqual([
      "/v1/assistant/conversations/c/turns/t/queries/q", undefined,
      expect.objectContaining({ timeout: chatTimeout }),
    ]);
  } finally {
    request.mockRestore();
  }
});
