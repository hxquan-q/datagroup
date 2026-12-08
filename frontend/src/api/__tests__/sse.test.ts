import { afterEach, expect, it, vi } from "vitest";
import { ApiError, http } from "../http";
import { readEvents, streamEvents, type StreamEvent } from "../sse";

const encoder = new TextEncoder();

/** Emits `text` one byte per chunk, then closes or, when `error` is given, fails the next read. */
function byteStream(text: string, error?: unknown): ReadableStream<Uint8Array> {
  const bytes = encoder.encode(text);
  let index = 0;
  return new ReadableStream({
    pull(controller) {
      if (index < bytes.length) controller.enqueue(bytes.slice(index, ++index));
      else if (error) controller.error(error);
      else controller.close();
    },
  });
}

async function collect(events: AsyncIterable<StreamEvent>): Promise<StreamEvent[]> {
  const out: StreamEvent[] = [];
  for await (const event of events) out.push(event);
  return out;
}

afterEach(() => {
  vi.restoreAllMocks();
});

it("reads events across UTF-8 and CRLF boundaries and skips heartbeat comments", async () => {
  const events = await collect(
    readEvents(
      byteStream(
        ': keepalive\r\n\r\nevent: delta\r\ndata: {"text":"良率"}\r\n\r\nevent: done\ndata: {}\n\n',
      ),
    ),
  );
  expect(events).toEqual([
    { name: "delta", data: '{"text":"良率"}' },
    { name: "done", data: "{}" },
  ]);
});

it("joins multi-line data fields with a newline", async () => {
  const events = await collect(readEvents(byteStream("event: error\ndata: one\ndata: two\n\n")));
  expect(events).toEqual([{ name: "error", data: "one\ntwo" }]);
});

it("streams through the shared axios instance with a whole-stream timeout", async () => {
  const post = vi.spyOn(http, "post").mockResolvedValue(byteStream("event: done\ndata: {}\n\n"));
  const signal = new AbortController().signal;

  const events = await collect(streamEvents("/v1/stream", { q: 1 }, { signal, timeoutMs: 1234 }));

  expect(events).toEqual([{ name: "done", data: "{}" }]);
  expect(post).toHaveBeenCalledWith(
    "/v1/stream",
    { q: 1 },
    expect.objectContaining({
      adapter: "fetch",
      responseType: "stream",
      signal,
      timeout: 1234,
      headers: { Accept: "text/event-stream" },
    }),
  );
});

it("rethrows an abort during the body read as a cancelled ApiError", async () => {
  vi.spyOn(http, "post").mockResolvedValue(
    byteStream("event: delta\ndata: {}\n\n", new DOMException("aborted", "AbortError")),
  );
  const seen: StreamEvent[] = [];

  const read = (async () => {
    for await (const event of streamEvents("/v1/stream", {}, { timeoutMs: 1000 })) {
      seen.push(event);
    }
  })();

  await expect(read).rejects.toSatisfy(
    (error: unknown) => error instanceof ApiError && error.kind === "canceled",
  );
  expect(seen).toEqual([{ name: "delta", data: "{}" }]);
});
