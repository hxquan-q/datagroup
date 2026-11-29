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
  return http.post(`/v1/mcp-services/${serviceId}/playground/chat`, {
    message,
    history,
  }, { timeout: 180000 }) as unknown as Promise<PlaygroundChatResponse>;
}
