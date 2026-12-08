import { afterEach, expect, it, vi } from "vitest";
import { ApiError, http } from "../http";
import { deletePlaygroundSession, streamPlaygroundChat } from "../mcp-playground";

function sse(text: string): ReadableStream<Uint8Array> {
  return new ReadableStream({
    start(controller) {
      controller.enqueue(new TextEncoder().encode(text));
      controller.close();
    },
  });
}

afterEach(() => {
  vi.restoreAllMocks();
});

it("dispatches CRLF-delimited playground events through the shared stream client", async () => {
  const post = vi
    .spyOn(http, "post")
    .mockResolvedValue(
      sse(
        'event: trace\r\ndata: {"name":"query","success":true,"preview":"1 row"}\r\n\r\n' +
          'event: delta\r\ndata: {"text":"Done"}\r\n\r\n' +
          'event: done\r\ndata: {"reply":"Done","tool_calls":[]}\r\n\r\n',
      ),
    );
  const onTrace = vi.fn();
  const onDelta = vi.fn();
  const onDone = vi.fn();

  await streamPlaygroundChat("svc/1", "hi", [], { onTrace, onDelta, onDone }, undefined, "m1");

  expect(onTrace).toHaveBeenCalledWith({ name: "query", success: true, preview: "1 row" });
  expect(onDelta).toHaveBeenCalledWith("Done");
  expect(onDone).toHaveBeenCalledWith({ reply: "Done", tool_calls: [] });
  const [url, body, config] = post.mock.calls[0]!;
  expect(url).toBe("/v1/mcp-services/svc%2F1/playground/chat/stream");
  expect(body).toEqual(expect.objectContaining({ message: "hi", model_id: "m1" }));
  expect(config?.timeout).toBeGreaterThan(300_000);
});

it("rejects with the server message when the stream reports an error", async () => {
  vi.spyOn(http, "post").mockResolvedValue(sse("event: error\ndata: model unavailable\n\n"));

  await expect(
    streamPlaygroundChat("svc", "hi", [], { onTrace: vi.fn(), onDone: vi.fn() }),
  ).rejects.toSatisfy(
    (error: unknown) => error instanceof ApiError && error.message === "model unavailable",
  );
});

it("encodes session ids in session URLs", async () => {
  const del = vi.spyOn(http, "delete").mockResolvedValue(undefined);

  await deletePlaygroundSession("svc", "s/1");

  expect(del).toHaveBeenCalledWith(
    "/v1/mcp-services/svc/playground/sessions/s%2F1",
    expect.anything(),
  );
});
