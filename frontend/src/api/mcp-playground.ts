import { post } from "./http";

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
  return post<PlaygroundChatResponse>(`/v1/mcp-services/${serviceId}/playground/chat`, {
    message,
    history,
  });
}
