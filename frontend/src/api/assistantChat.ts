import { ApiError, del, get, http, post, put } from "./http";

export type AssistantContext = {
  subject_id?: string;
  mcp_service_id?: string;
  datasource_id?: string;
  table_id?: string;
  metric_id?: string;
};
export type AssistantConversation = { id: string; title: string | null; updated_at: string };
export type AssistantSource = {
  kind: "subject" | "metric" | "term";
  id: string;
  label: string;
  subject_id: string;
};
export type AssistantCell = string | number | boolean | null;
export type AssistantResult = { columns: string[]; rows: AssistantCell[][]; truncated: boolean };
export type AssistantQueryReference = { id: string; arguments: { metric: string } };
export type AssistantProposal = {
  id: string;
  status: "PENDING" | "APPLIED" | "REJECTED" | "SUPERSEDED";
  change: {
    kind:
      | "metric"
      | "term"
      | `concept_${"create" | "update" | "delete"}`
      | `concept_relation_${"create" | "update" | "delete"}`;
    target_id?: string;
    target_name: string;
    field: string;
    current_value?: string | null;
    proposed_value: string;
    reason: string;
  };
};
export type AssistantReasoningEffort = "low" | "medium" | "high";
export type AssistantCapabilities = {
  models: {
    id: string;
    name: string;
    provider_name: string;
    is_default: boolean;
    reasoning_efforts: AssistantReasoningEffort[];
    default_reasoning_effort: AssistantReasoningEffort | null;
  }[];
  commands_enabled: boolean;
  mcp_enabled: boolean;
};

export type AssistantFeedback = "UP" | "DOWN" | null;
type AssistantToolStatus = "succeeded" | "failed";
type AssistantTool = {
  id: string;
  name: string;
  arguments?: string | null;
  status: AssistantToolStatus;
  output?: string | null;
  duration_ms: number;
};
export type AssistantTrace = { reasoning: string | null; tools: AssistantTool[] };
export type AssistantToolEvent =
  | (Pick<AssistantTool, "id" | "name" | "arguments"> & {
      phase: "start";
      status?: never;
      output?: never;
      duration_ms?: never;
    })
  | (AssistantTool & { phase: "end" });

export type AssistantTurn = {
  id: string;
  message: string;
  reply: string | null;
  reply_id?: string | null;
  feedback?: AssistantFeedback;
  trace?: AssistantTrace;
  status: "RUNNING" | "SUCCEEDED" | "FAILED";
  proposals: AssistantProposal[];
  artifacts: {
    sources: AssistantSource[];
    results: AssistantResult[];
    queries: AssistantQueryReference[];
  };
};
export type AssistantBehaviorScope = "chat" | "platform";

type TurnRequest = {
  conversation_id: string;
  turn_id?: string;
  model_id?: string;
  reasoning_effort?: AssistantReasoningEffort;
  mode?: AssistantBehaviorScope;
} & ({ message: string; context?: AssistantContext } | { retry: true });
type TurnResult = { turn: AssistantTurn; llm_configured: boolean };
type StreamEvent = { name: string; data: string };
type StreamHandlers = {
  onReady?: (attemptId: string) => void;
  onReasoning?: (text: string) => void;
  onToolEvent?: (event: AssistantToolEvent) => void;
};

const root = "/v1/assistant";
const conversations = `${root}/sessions`;
const conversationUrl = (id: string) => `${conversations}/${encodeURIComponent(id)}`;
const CLIENT_TIMEOUT = 615_000;

export const listAssistantCapabilities = (signal?: AbortSignal, scope?: AssistantBehaviorScope) =>
  get<AssistantCapabilities>(`${root}/capabilities`, scope ? { scope } : undefined, signal);
export const listAssistantConversations = (keyword?: string, signal?: AbortSignal) =>
  get<AssistantConversation[]>(conversations, { keyword }, signal);
export const createAssistantConversation = (signal?: AbortSignal) =>
  post<AssistantConversation>(conversations, undefined, signal);
export const readAssistantConversation = (id: string, signal?: AbortSignal) =>
  get<{ conversation: AssistantConversation; turns: AssistantTurn[] }>(
    conversationUrl(id),
    undefined,
    signal,
  );
export const setAssistantFeedback = (
  replyId: string,
  feedback: AssistantFeedback,
  signal?: AbortSignal,
) => put<void>(`${root}/messages/${encodeURIComponent(replyId)}/feedback`, { feedback }, signal);
export const renameAssistantConversation = (id: string, title: string) =>
  http.patch<unknown, AssistantConversation>(conversationUrl(id), { title });
export const deleteAssistantConversation = (id: string) => del<void>(conversationUrl(id));
export const cancelAssistantTurn = (id: string, attemptId?: string) =>
  del<void>(
    `${conversationUrl(id)}/active-turn`,
    attemptId === undefined ? undefined : { attempt_id: attemptId },
  );
export const rerunAssistantQuery = (
  conversationId: string,
  turnId: string,
  queryId: string,
  scope?: AssistantBehaviorScope,
) =>
  post<AssistantResult[]>(
    `${conversationUrl(conversationId)}/turns/${encodeURIComponent(turnId)}/queries/${encodeURIComponent(queryId)}${
      scope ? `?scope=${encodeURIComponent(scope)}` : ""
    }`,
    undefined,
    undefined,
    CLIENT_TIMEOUT,
  );
export const decideAssistantProposal = (id: string, decision: "apply" | "reject") =>
  post<AssistantProposal>(`${root}/proposals/${encodeURIComponent(id)}/${decision}`);

export async function* readAssistantEvents(
  body: ReadableStream<Uint8Array>,
): AsyncGenerator<StreamEvent> {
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

export async function streamAssistantTurn(
  request: TurnRequest,
  controller: AbortController,
  onDelta: (text: string) => void,
  onTool?: (tool: string) => void,
  handlers?: StreamHandlers,
) {
  const timer = setTimeout(() => controller.abort(), CLIENT_TIMEOUT);
  try {
    const body = await http.post<unknown, ReadableStream<Uint8Array>>(`${root}/chat`, request, {
      adapter: "fetch",
      responseType: "stream",
      signal: controller.signal,
      timeout: CLIENT_TIMEOUT,
      headers: { Accept: "text/event-stream" },
    });
    for await (const event of readAssistantEvents(body)) {
      if (event.name === "ready" && handlers?.onReady) {
        const { attempt_id } = JSON.parse(event.data) as { attempt_id?: string };
        if (attempt_id) handlers.onReady(attempt_id);
      }
      if (event.name === "delta") onDelta((JSON.parse(event.data) as { text: string }).text);
      if (event.name === "status") onTool?.((JSON.parse(event.data) as { tool: string }).tool);
      if (event.name === "reasoning") {
        handlers?.onReasoning?.((JSON.parse(event.data) as { text: string }).text);
      }
      if (event.name === "tool") {
        const tool = JSON.parse(event.data) as AssistantToolEvent;
        if (tool.phase === "start") onTool?.(tool.name);
        handlers?.onToolEvent?.(tool);
      }
      if (event.name === "done") return JSON.parse(event.data) as TurnResult;
      if (event.name === "failed") {
        const { message, status, code } = JSON.parse(event.data) as {
          message: string;
          status?: number;
          code?: string;
        };
        throw new ApiError(status ? "http" : "unknown", status ?? 0, message, {
          code,
          serverMessage: message,
        });
      }
    }
    throw new Error("Assistant stream ended without a result");
  } finally {
    clearTimeout(timer);
  }
}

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
  chat_capable: boolean;
  reasoning_efforts: AssistantReasoningEffort[];
  default_reasoning_effort: AssistantReasoningEffort | null;
}

export interface AssistantSettingsVO {
  system_prompt: string | null;
  max_rounds: number | null;
  timeout_seconds: number | null;
  effective_source: string;
  effective_model: string;
  configured: boolean;
  commands_enabled: boolean;
  mcp_enabled: boolean;
}

export function listProviders() {
  return get<ProviderVO[]>("/v1/assistant/admin/providers");
}

export function createProvider(data: {
  name: string;
  base_url: string;
  api_key: string;
  description?: string;
}) {
  return post<{ id: string }>("/v1/assistant/admin/providers", data);
}

export function updateProvider(
  id: string,
  data: Partial<{
    name: string;
    base_url: string;
    api_key: string;
    enabled: boolean;
    description: string;
  }>,
) {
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

export function updateAssistantModel(
  id: string,
  patch: Partial<Pick<ModelVO, "enabled" | "reasoning_efforts" | "default_reasoning_effort">>,
) {
  return http.patch<unknown, ModelVO>(`${root}/admin/models/${encodeURIComponent(id)}`, patch);
}

export function createModel(providerId: string, modelName: string) {
  return post<{ id: string }>("/v1/assistant/admin/models", {
    provider_id: providerId,
    model_name: modelName,
  });
}

export function setDefaultModel(id: string) {
  return post<{ id: string }>(`/v1/assistant/admin/models/${id}/default`);
}

export function deleteModel(id: string) {
  return del(`/v1/assistant/admin/models/${id}`);
}

export function getAssistantSettings(scope?: AssistantBehaviorScope) {
  return get<AssistantSettingsVO>("/v1/assistant/admin/settings", scope ? { scope } : undefined);
}

export function updateAssistantSettings(
  data: {
    system_prompt: string | null;
    max_rounds: number | null;
    timeout_seconds: number | null;
    commands_enabled?: boolean;
    mcp_enabled?: boolean;
  },
  scope?: AssistantBehaviorScope,
) {
  const query = scope ? `?scope=${encodeURIComponent(scope)}` : "";
  return put(`/v1/assistant/admin/settings${query}`, data);
}

export function assistantAccess() {
  return get<{ admin: boolean }>("/v1/assistant/admin/access");
}
