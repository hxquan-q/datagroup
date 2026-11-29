import { del, get, post, put } from "./http";

export interface AssistantProposal {
  kind: string;
  target_id: string;
  target_name: string;
  field: string;
  current_value: string;
  proposed_value: string;
  reason: string;
}

export interface ChatOutcome {
  session_id: string | null;
  reply: string | null;
  proposals: AssistantProposal[];
  llm_configured: boolean;
}

export interface SessionVO {
  id: string;
  title: string;
  updated_at: string | null;
}

export interface MessageVO {
  role: "user" | "assistant";
  content: string;
  proposals?: AssistantProposal[] | null;
}

export function assistantChat(sessionId: string | null, message: string) {
  return post<ChatOutcome>("/v1/assistant/chat", { session_id: sessionId, message }, undefined, 300000);
}

export function listAssistantSessions() {
  return get<SessionVO[]>("/v1/assistant/sessions");
}

export function getSessionMessages(sessionId: string) {
  return get<MessageVO[]>(`/v1/assistant/sessions/${sessionId}/messages`);
}

export function deleteAssistantSession(sessionId: string) {
  return del(`/v1/assistant/sessions/${sessionId}`);
}

export function applyAssistantProposal(proposal: AssistantProposal) {
  return post<{ result: string }>("/v1/assistant/proposals/apply", proposal);
}

// ---- admin configuration ----

export interface ProviderVO {
  id: string;
  name: string;
  base_url: string;
  api_key_masked: string;
  enabled: boolean;
  description: string | null;
}

export interface ModelVO {
  id: string;
  provider_id: string;
  model_name: string;
  is_default: boolean;
  enabled: boolean;
}

export interface AssistantSettingsVO {
  system_prompt: string | null;
  max_rounds: number | null;
  timeout_seconds: number | null;
  effective_source: string;
  effective_model: string;
  configured: boolean;
}

export function listProviders() {
  return get<ProviderVO[]>("/v1/assistant/admin/providers");
}

export function createProvider(data: { name: string; base_url: string; api_key: string; description?: string }) {
  return post<{ id: string }>("/v1/assistant/admin/providers", data);
}

export function updateProvider(id: string, data: Partial<{ name: string; base_url: string; api_key: string; enabled: boolean; description: string }>) {
  return put<{ id: string }>(`/v1/assistant/admin/providers/${id}`, data);
}

export function deleteProvider(id: string) {
  return del(`/v1/assistant/admin/providers/${id}`);
}

export function testProvider(id: string) {
  return post<{ ok: boolean; models: string[] }>(`/v1/assistant/admin/providers/${id}/test`);
}

export function listModels() {
  return get<ModelVO[]>("/v1/assistant/admin/models");
}

export function createModel(providerId: string, modelName: string) {
  return post<{ id: string }>("/v1/assistant/admin/models", { provider_id: providerId, model_name: modelName });
}

export function setDefaultModel(id: string) {
  return post<{ id: string }>(`/v1/assistant/admin/models/${id}/default`);
}

export function deleteModel(id: string) {
  return del(`/v1/assistant/admin/models/${id}`);
}

export function getAssistantSettings() {
  return get<AssistantSettingsVO>("/v1/assistant/admin/settings");
}

export function updateAssistantSettings(data: { system_prompt: string | null; max_rounds: number | null; timeout_seconds: number | null }) {
  return put("/v1/assistant/admin/settings", data);
}

export function assistantAccess() {
  return get<{ admin: boolean }>("/v1/assistant/admin/access");
}

export interface StreamCallbacks {
  onStatus?: (status: string) => void;
  onDelta: (token: string) => void;
  onDone: (outcome: ChatOutcome) => void;
  onError: (message: string) => void;
}

/** Streams one assistant turn over SSE using fetch (POST bodies need no EventSource). */
export async function streamAssistantChat(sessionId: string | null, message: string, callbacks: StreamCallbacks) {
  const token = localStorage.getItem("access_token");
  const base = (import.meta.env.VITE_API_BASE_URL as string | undefined) ?? "";
  const resp = await fetch(`${base}/v1/assistant/chat/stream`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: JSON.stringify({ session_id: sessionId, message }),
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
      if (name === "status") callbacks.onStatus?.(data);
      else if (name === "delta") callbacks.onDelta(data);
      else if (name === "done") callbacks.onDone(JSON.parse(data));
      else if (name === "error") callbacks.onError(data);
    }
  }
}
