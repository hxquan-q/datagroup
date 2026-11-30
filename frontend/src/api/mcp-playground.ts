import { http } from "./http";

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

export async function sendPlaygroundChat(
  serviceId: string,
  message: string,
  history: PlaygroundHistoryMessage[],
): Promise<PlaygroundChatResponse> {
  // Multi-round tool calling can take minutes; the default 15s timeout is too short.
  return http.post(
    `/v1/mcp-services/${serviceId}/playground/chat`,
    {
      message,
      history,
    },
    { timeout: 180000 },
  ) as unknown as Promise<PlaygroundChatResponse>;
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
  onError: (message: string) => void;
}

/** Streaming playground chat: tool traces arrive live as the model executes them. */
export async function streamPlaygroundChat(
  serviceId: string,
  message: string,
  history: PlaygroundHistoryMessage[],
  callbacks: PlaygroundStreamCallbacks,
  signal?: AbortSignal,
  modelId?: string,
  reasoningEffort?: string,
): Promise<void> {
  const token = localStorage.getItem("access_token");
  const base = (import.meta.env.VITE_API_BASE_URL as string | undefined) ?? "";
  const resp = await fetch(`${base}/v1/mcp-services/${serviceId}/playground/chat/stream`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: JSON.stringify({
      message,
      history,
      model_id: modelId || undefined,
      reasoning_effort: reasoningEffort || undefined,
    }),
    signal,
  });
  if (resp.status === 401) {
    window.setTimeout(() => {
      window.location.href = "/login";
    }, 1200);
    throw new Error("unauthorized");
  }
  if (!resp.ok || !resp.body) {
    throw new Error(`stream failed: ${resp.status}`);
  }
  const reader = resp.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    const events = buffer.split("\n\n");
    buffer = events.pop() ?? "";
    for (const raw of events) {
      let name = "";
      const dataLines: string[] = [];
      for (const line of raw.split("\n")) {
        if (line.startsWith("event:")) name = line.slice(6).trim();
        else if (line.startsWith("data:")) dataLines.push(line.slice(5).replace(/^ /, ""));
      }
      const data = dataLines.join("\n");
      if (!data) continue;
      if (name === "delta") {
        const piece = JSON.parse(data).text;
        if (piece) callbacks.onDelta?.(piece);
      } else if (name === "reasoning") {
        const piece = JSON.parse(data).text;
        if (piece) callbacks.onReasoning?.(piece);
      } else if (name === "trace") callbacks.onTrace(JSON.parse(data));
      else if (name === "done") callbacks.onDone(JSON.parse(data));
      else if (name === "error") callbacks.onError(data);
    }
  }
}

export interface PlaygroundSessionVO {
  id: string;
  title: string;
  transcript?: string;
  updated_at?: string;
}

export async function listPlaygroundSessions(serviceId: string): Promise<PlaygroundSessionVO[]> {
  return http.get(`/v1/mcp-services/${serviceId}/playground/sessions`) as unknown as Promise<
    PlaygroundSessionVO[]
  >;
}

export async function getPlaygroundSession(
  serviceId: string,
  sessionId: string,
): Promise<PlaygroundSessionVO> {
  return http.get(
    `/v1/mcp-services/${serviceId}/playground/sessions/${sessionId}`,
  ) as unknown as Promise<PlaygroundSessionVO>;
}

export async function savePlaygroundSession(
  serviceId: string,
  title: string,
  transcript: string,
  sessionId?: string,
): Promise<{ id: string }> {
  return http.post(`/v1/mcp-services/${serviceId}/playground/sessions`, {
    title,
    transcript,
    session_id: sessionId,
  }) as unknown as Promise<{ id: string }>;
}

export async function deletePlaygroundSession(serviceId: string, sessionId: string): Promise<void> {
  return http.delete(
    `/v1/mcp-services/${serviceId}/playground/sessions/${sessionId}`,
  ) as unknown as Promise<void>;
}
