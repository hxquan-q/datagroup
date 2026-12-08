import { http, normalizeError } from "./http";

export type StreamEvent = { name: string; data: string };

/**
 * Parses a `text/event-stream` body into named events. LF and CRLF line endings are both
 * accepted, multi-line `data:` fields are joined with "\n", and comment lines and events
 * without data (keep-alives) are skipped. The reader is cancelled when the consumer stops early.
 */
export async function* readEvents(body: ReadableStream<Uint8Array>): AsyncGenerator<StreamEvent> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let pending = "";
  let name = "";
  let data: string[] = [];
  try {
    while (true) {
      const read = await reader.read();
      if (read.done) break;
      pending += decoder.decode(read.value, { stream: true });
      let end: number;
      while ((end = pending.indexOf("\n")) !== -1) {
        const line = pending.slice(0, end).replace(/\r$/, "");
        pending = pending.slice(end + 1);
        if (!line) {
          if (data.length) yield { name, data: data.join("\n") };
          name = "";
          data = [];
        } else if (line.startsWith("event:")) {
          name = line.slice(6).trim();
        } else if (line.startsWith("data:")) {
          data.push(line.slice(5).replace(/^ /, ""));
        }
      }
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

/**
 * POSTs `body` to a server-sent-events endpoint and yields its events.
 *
 * The request goes through the shared axios instance, so it carries the access token and
 * Accept-Language header and gets the same 401 handling and `ApiError` normalization as any
 * other API call. `timeoutMs` bounds the whole stream, not only the response headers. Errors
 * raised while the body is being read, including aborts through `signal`, are rethrown as
 * `ApiError`; an abort has kind `"canceled"`.
 */
export async function* streamEvents(
  url: string,
  body: unknown,
  options: { signal?: AbortSignal; timeoutMs: number },
): AsyncGenerator<StreamEvent> {
  const stream = await http.post<unknown, ReadableStream<Uint8Array>>(url, body, {
    adapter: "fetch",
    responseType: "stream",
    signal: options.signal,
    timeout: options.timeoutMs,
    headers: { Accept: "text/event-stream" },
  });
  try {
    yield* readEvents(stream);
  } catch (error) {
    throw normalizeError(error);
  }
}
