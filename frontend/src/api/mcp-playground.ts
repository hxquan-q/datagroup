import { ApiError, del, get, post } from "./http";
import { streamEvents } from "./sse";

export interface PlaygroundHistoryMessage {
  role: "user" | "assistant";
  content: string;
}

export interface PlaygroundToolCallTrace {
  name: string;
  arguments: Record<string, unknown>;
  success: boolean;
  result_preview: string;
}

export interface PlaygroundChatResponse {
  reply: string;
  tool_calls: PlaygroundToolCallTrace[];
}

export interface PlaygroundStreamCallbacks {
  onDelta?: (text: string) => void;
  onReasoning?: (text: string) => void;
  onTrace: (trace: {
    name: string;
    arguments?: Record<string, unknown>;
    success: boolean;
    preview: string;
  }) => void;
  onDone: (resp: PlaygroundChatResponse) => void;
}

const playgroundUrl = (serviceId: string) =>
  `/v1/mcp-services/${encodeURIComponent(serviceId)}/playground`;
const sessionsUrl = (serviceId: string) => `${playgroundUrl(serviceId)}/sessions`;
// The server closes a playground stream after 300 seconds.
const STREAM_TIMEOUT = 315_000;

/**
 * Streaming playground chat: tool traces arrive live as the model executes them. An `error`
 * event from the server rejects with an `ApiError` carrying the server message.
 */
export async function streamPlaygroundChat(
  serviceId: string,
  message: string,
  history: PlaygroundHistoryMessage[],
  callbacks: PlaygroundStreamCallbacks,
  signal?: AbortSignal,
  modelId?: string,
  reasoningEffort?: string,
): Promise<void> {
  const events = streamEvents(
    `${playgroundUrl(serviceId)}/chat/stream`,
    {
      message,
      history,
      model_id: modelId || undefined,
      reasoning_effort: reasoningEffort || undefined,
    },
    { signal, timeoutMs: STREAM_TIMEOUT },
  );
  for await (const { name, data } of events) {
    if (!data) continue;
    if (name === "delta") {
      const piece = JSON.parse(data).text;
      if (piece) callbacks.onDelta?.(piece);
    } else if (name === "reasoning") {
      const piece = JSON.parse(data).text;
      if (piece) callbacks.onReasoning?.(piece);
    } else if (name === "trace") callbacks.onTrace(JSON.parse(data));
    else if (name === "done") callbacks.onDone(JSON.parse(data));
    else if (name === "error") throw new ApiError("unknown", 0, data, { serverMessage: data });
  }
}

export interface PlaygroundSessionVO {
  id: string;
  title: string;
  transcript?: string;
  updated_at?: string;
}

export function listPlaygroundSessions(serviceId: string): Promise<PlaygroundSessionVO[]> {
  return get<PlaygroundSessionVO[]>(sessionsUrl(serviceId));
}

export function getPlaygroundSession(
  serviceId: string,
  sessionId: string,
  signal?: AbortSignal,
): Promise<PlaygroundSessionVO> {
  return get<PlaygroundSessionVO>(
    `${sessionsUrl(serviceId)}/${encodeURIComponent(sessionId)}`,
    undefined,
    signal,
  );
}

export function savePlaygroundSession(
  serviceId: string,
  title: string,
  transcript: string,
  sessionId?: string,
): Promise<{ id: string }> {
  return post<{ id: string }>(sessionsUrl(serviceId), {
    title,
    transcript,
    session_id: sessionId,
  });
}

export function deletePlaygroundSession(serviceId: string, sessionId: string): Promise<void> {
  return del<void>(`${sessionsUrl(serviceId)}/${encodeURIComponent(sessionId)}`);
}
