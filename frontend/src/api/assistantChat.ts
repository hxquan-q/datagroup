import { ApiError, del, get, http, post, put } from "./http";
import type { components } from "./openapi.types";
import { streamEvents } from "./sse";
import { parseExactJson } from "~/utils/decimal";

export type AssistantBehaviorScope = "chat" | "platform";
export type AssistantContext = {
  subject_id?: string;
  mcp_service_id?: string;
  datasource_id?: string;
  table_id?: string;
  metric_id?: string;
};
export type AssistantConversation = {
  id: string;
  title: string | null;
  updated_at: string;
  mode: AssistantBehaviorScope;
  match?: Required<components["schemas"]["QuestionMatch"]>;
};
export type AssistantSource = {
  kind: "subject" | "metric" | "term";
  id: string;
  label: string;
  subject_id: string;
};
export type AssistantCell = string | number | boolean | null;
export type AssistantMetricEvidence = {
  name?: string | null;
  code: string;
  revision?: number;
  service_version?: number;
  time_zone?: string;
  time_grain?: components["schemas"]["MetricEvidence"]["time_grain"];
  dimensions: string[];
  filters: Record<string, AssistantCell | AssistantCell[]>;
};
export type AssistantSqlEvidence = {
  sql: string;
  data_source_name: string;
  tables: string[];
  /** ISO-8601 UTC. */
  executed_at: string;
  row_limit: number;
  service_version: number;
  /** Whether the joins match published table relations; `verified` says nothing about the answer. */
  join_check: "not_needed" | "verified" | "unverified";
};
export type AssistantResult = {
  columns: string[];
  rows: AssistantCell[][];
  truncated: boolean;
  /** True when the caller's data permissions narrowed the rows the query could read. */
  row_filtered: boolean;
} & (
  | { kind: "metric"; evidence?: AssistantMetricEvidence | null; sql_evidence: null }
  | { kind: "sql"; evidence: null; sql_evidence: AssistantSqlEvidence }
);
/** `subject_id` is null for SQL over tables outside every subject, which only administrators can run. */
export type AssistantQueryReference = {
  id: string;
  service_id: string;
  subject_id: string | null;
} & (
  | { kind: "metric"; arguments: { metric: string } }
  | { kind: "sql"; arguments: Record<string, never> }
);
/** A re-run saved query: its results, or `denied` when the caller's data permissions refused it. */
export type AssistantRerun = { results: AssistantResult[]; denied: boolean };
export type AssistantSecret = "api_key" | "database_password";
export type AssistantProposal = {
  id: string;
  status: "PENDING" | "APPLIED" | "REJECTED" | "SUPERSEDED";
  /** Id of the object a create proposal made; the model reads it on its next turn. */
  result_id: string | null;
  /** Which credential the card must collect before applying, if any. */
  secret: AssistantSecret | null;
  /** Why the last apply failed, as "ERROR_CODE: message"; cleared on success or rejection. */
  last_error: string | null;
  /** Non-fatal warning when DB changes committed but post-commit semantic index sync failed. */
  index_sync_warning?: string | null;
  change: {
    kind: string;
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
export type AssistantGapCategory = "WRONG_ANSWER" | "MISSING_KNOWLEDGE" | "QUERY_FAILED" | "OTHER";
export const assistantGapCategories: readonly AssistantGapCategory[] = [
  "WRONG_ANSWER",
  "MISSING_KNOWLEDGE",
  "QUERY_FAILED",
  "OTHER",
];
export type AssistantGapReport = {
  category: AssistantGapCategory;
  description?: string;
};
export type AssistantFeedbackRequest = {
  feedback: AssistantFeedback;
  report_gap?: true;
  category?: AssistantGapCategory;
  description?: string;
};
export type AssistantGapReportRequest = {
  category: AssistantGapCategory;
  description?: string;
};
type AssistantToolStatus = "succeeded" | "failed";
type AssistantTool = {
  id: string;
  name: string;
  arguments?: string | null;
  status: AssistantToolStatus;
  output?: string | null;
  duration_ms: number;
  /** Backend error name of a failed call; absent on turns saved before it was recorded. */
  error_code?: string | null;
};
export type AssistantTrace = {
  reasoning: string | null;
  tools: AssistantTool[];
  /** Why the answer was cut short; null for a complete answer. */
  completion?: "timeout" | "rounds_exhausted" | null;
};
export type AssistantToolEvent =
  | (Pick<AssistantTool, "id" | "name" | "arguments"> & {
      phase: "start";
      status?: never;
      output?: never;
      duration_ms?: never;
      error_code?: never;
    })
  | (AssistantTool & { phase: "end" });

export type AssistantTurn = {
  id: string;
  message: string;
  reply: string | null;
  reply_id?: string | null;
  feedback?: AssistantFeedback;
  gap_reportable?: boolean;
  trace?: AssistantTrace;
  status: "RUNNING" | "SUCCEEDED" | "FAILED";
  proposals: AssistantProposal[];
  artifacts: {
    sources: AssistantSource[];
    results: AssistantResult[];
    queries: AssistantQueryReference[];
  };
};
type TurnRequest = {
  conversation_id: string;
  turn_id?: string;
  model_id?: string;
  reasoning_effort?: AssistantReasoningEffort;
} & ({ message: string; context?: AssistantContext } | { retry: true });
type TurnResult = { turn: AssistantTurn; llm_configured: boolean };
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
export const listAssistantConversations = (
  mode: AssistantBehaviorScope,
  keyword?: string,
  signal?: AbortSignal,
) => get<AssistantConversation[]>(conversations, { mode, keyword }, signal);
export const createAssistantConversation = (mode: AssistantBehaviorScope, signal?: AbortSignal) =>
  post<AssistantConversation>(conversations, { mode }, signal);
export const readAssistantConversation = (id: string, signal?: AbortSignal) =>
  http.get<
    unknown,
    {
      conversation: AssistantConversation;
      turns: AssistantTurn[];
      scope?: Required<components["schemas"]["ChatScope"]>;
    }
  >(conversationUrl(id), { signal, transformResponse: parseResponse });
function gapReportFields(report: AssistantGapReport): AssistantGapReportRequest {
  const description = report.description?.trim();
  return { category: report.category, ...(description ? { description } : {}) };
}
export function buildAssistantFeedbackRequest(
  feedback: AssistantFeedback,
  report?: AssistantGapReport,
): AssistantFeedbackRequest {
  if (feedback !== "DOWN" || !report) return { feedback };
  return { feedback, report_gap: true, ...gapReportFields(report) };
}
export function buildAssistantGapReportRequest(
  report: AssistantGapReport,
): AssistantGapReportRequest {
  return gapReportFields(report);
}
export function canReportFeedbackGap(turn: AssistantTurn) {
  return (
    turn.status === "SUCCEEDED" &&
    Boolean(turn.reply_id) &&
    Boolean(turn.reply) &&
    turn.gap_reportable === true
  );
}
export function canReportFailureGap(turn: AssistantTurn) {
  return turn.status === "FAILED" && !turn.reply_id && turn.gap_reportable === true;
}
export function resolveFeedbackAction(
  turn: AssistantTurn,
  rating: NonNullable<AssistantFeedback>,
): "submit" | "report-gap" {
  const next = turn.feedback === rating ? null : rating;
  return rating === "DOWN" && next === "DOWN" && canReportFeedbackGap(turn)
    ? "report-gap"
    : "submit";
}
export const setAssistantFeedback = (
  replyId: string,
  feedback: AssistantFeedback,
  signal?: AbortSignal,
  report?: AssistantGapReport,
) =>
  put<void>(
    `${root}/messages/${encodeURIComponent(replyId)}/feedback`,
    buildAssistantFeedbackRequest(feedback, report),
    signal,
  );
export const reportAssistantGap = (
  turnId: string,
  report: AssistantGapReport,
  signal?: AbortSignal,
) =>
  post<void>(
    `${root}/turns/${encodeURIComponent(turnId)}/report-gap`,
    buildAssistantGapReportRequest(report),
    signal,
  );
export const renameAssistantConversation = (id: string, title: string) =>
  http.patch<unknown, AssistantConversation>(conversationUrl(id), { title });
export const deleteAssistantConversation = (id: string) => del<void>(conversationUrl(id));
export const cancelAssistantTurn = (id: string, attemptId?: string) =>
  del<void>(
    `${conversationUrl(id)}/active-turn`,
    attemptId === undefined ? undefined : { attempt_id: attemptId },
  );
/** Reads a JSON body with exact numbers; other bodies, such as a proxy's error page, stay text. */
function parseResponse(data: unknown) {
  if (typeof data !== "string" || !data) return data;
  try {
    return parseExactJson<unknown>(data);
  } catch {
    return data;
  }
}
export const rerunAssistantQuery = (conversationId: string, turnId: string, queryId: string) =>
  http.post<unknown, AssistantResult[]>(
    `${conversationUrl(conversationId)}/turns/${encodeURIComponent(turnId)}/queries/${encodeURIComponent(queryId)}`,
    undefined,
    { timeout: CLIENT_TIMEOUT, transformResponse: parseResponse },
  );
export const decideAssistantProposal = (
  id: string,
  decision: "apply" | "reject",
  secret?: string,
) =>
  post<AssistantProposal>(
    `${root}/proposals/${encodeURIComponent(id)}/${decision}`,
    decision === "apply" && secret ? { secret } : undefined,
  );

export async function streamAssistantTurn(
  request: TurnRequest,
  controller: AbortController,
  onDelta: (text: string) => void,
  onTool?: (tool: string) => void,
  handlers?: StreamHandlers,
) {
  const timer = setTimeout(() => controller.abort(), CLIENT_TIMEOUT);
  try {
    const events = streamEvents(`${root}/chat`, request, {
      signal: controller.signal,
      timeoutMs: CLIENT_TIMEOUT,
    });
    for await (const event of events) {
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
      if (event.name === "done") return parseExactJson<TurnResult>(event.data);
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
    throw new ApiError("network", 0, "Assistant stream ended without a result");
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
    timeout_seconds: number | null;
    commands_enabled?: boolean;
    mcp_enabled?: boolean;
  },
  scope?: AssistantBehaviorScope,
) {
  const query = scope ? `?scope=${encodeURIComponent(scope)}` : "";
  return put(`/v1/assistant/admin/settings${query}`, data);
}
