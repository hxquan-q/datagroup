import { expect, it } from "vitest";
import { readAssistantEvents } from "../assistantChat";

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
