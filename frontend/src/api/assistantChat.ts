import { post } from "./http";

export interface ChatMessage {
  role: "user" | "assistant";
  content: string;
}

export interface AssistantProposal {
  kind: string;
  target_id: string;
  target_name: string;
  field: string;
  current_value: string;
  proposed_value: string;
  reason: string;
}

export interface ChatReply {
  reply: string | null;
  proposals: AssistantProposal[];
  llm_configured: boolean;
}

export function assistantChat(messages: ChatMessage[]) {
  return post<ChatReply>("/v1/assistant/chat", { messages }, undefined, 130000);
}

export function applyAssistantProposal(proposal: AssistantProposal) {
  return post<{ result: string }>("/v1/assistant/proposals/apply", proposal);
}
