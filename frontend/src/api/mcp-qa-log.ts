import type { PageResponse } from "~/api/types.ts";
import { get, patch } from "./http";

/** How a recorded question ended: answered, partly answered, sent back for a clarification, or failed. */
export type McpQaOutcome = "answered" | "partial" | "clarification" | "failed";

/** Lifecycle state of a QA log entry in the semantic governance triage queue. */
export type McpQaTriageStatus = "NONE" | "OPEN" | "RESOLVED" | "IGNORED" | "WITHDRAWN";

export type McpQaResolutionMode = "LIVE_METADATA" | "PUBLISHED_SNAPSHOT";

export type McpQaSourceType = "MCP_CLIENT" | "CHAT_FEEDBACK";

export interface McpQaResolutionChange {
  object_type: string;
  object_id: string;
  before_ref?: string | null;
  after_ref?: string | null;
  changed_at?: string | null;
  index_sync_status?: string | null;
  fixed_snapshot_id?: string | null;
  fixed_version?: number | null;
}

export interface McpQaResolutionEvidence {
  changes: McpQaResolutionChange[];
  verification?: {
    verified_by?: string | null;
    verified_at?: string | null;
    verified_snapshot_id?: string | null;
    verified_version?: number | null;
    check_entry?: string | null;
  } | null;
}

export interface McpQaLogVO {
  id: string;
  service_id: string;
  snapshot_version?: number | null;
  client_ip?: string | null;
  client_app?: string | null;
  client_version?: string | null;
  user_agent?: string | null;
  question: string;
  answer_summary: string;
  outcome?: McpQaOutcome | string | null;
  /** Terms, enum codes, metrics or join paths the service's semantic base lacked. */
  knowledge_gaps?: string | null;
  triage_status?: McpQaTriageStatus | string | null;
  resolution_mode?: McpQaResolutionMode | string | null;
  resolved_in_version?: number | null;
  verified_in_version?: number | null;
  triage_reason?: string | null;
  triaged_by?: string | null;
  triaged_at?: string | null;
  source_type?: McpQaSourceType | string | null;
  source_category?: string | null;
  resolution_evidence?: string | null;
  created_at: string;
  updated_at?: string | null;
}

export interface McpQaLogQuery {
  page: number;
  size: number;
  keyword?: string;
  client_app?: string;
  outcome?: McpQaOutcome;
  has_gaps?: boolean;
  triage_status?: McpQaTriageStatus;
  from?: string;
  to?: string;
}

export interface McpQaTriageChangeRef {
  object_type: string;
  object_id: string;
  after_ref: string;
}

export interface McpQaTriageItemRequest {
  log_id: string;
  expected_status: McpQaTriageStatus;
  expected_updated_at: string;
  target_status: "OPEN" | "RESOLVED" | "IGNORED";
  reason?: string;
  changes?: McpQaTriageChangeRef[];
  verified_snapshot_id?: string;
  check_entry?: string;
}

export interface McpQaTriageFailedItem {
  log_id: string;
  code: string;
  message: string;
}

export interface McpQaTriageResponse {
  updated: McpQaLogVO[];
  failed: McpQaTriageFailedItem[];
}

export function listMcpQaLogs(
  serviceId: string,
  query: McpQaLogQuery,
  signal?: AbortSignal,
): Promise<PageResponse<McpQaLogVO>> {
  return get<PageResponse<McpQaLogVO>>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/qa-logs`,
    {
      page: query.page,
      size: query.size,
      keyword: query.keyword || undefined,
      client_app: query.client_app || undefined,
      outcome: query.outcome || undefined,
      has_gaps: query.has_gaps ?? undefined,
      triage_status: query.triage_status || undefined,
      from: query.from,
      to: query.to,
    },
    signal,
  );
}

export function triageMcpQaLogs(
  serviceId: string,
  items: McpQaTriageItemRequest[],
  signal?: AbortSignal,
): Promise<McpQaTriageResponse> {
  return patch<McpQaTriageResponse, { items: McpQaTriageItemRequest[] }>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/qa-logs/triage`,
    { items },
    signal,
  );
}

/** Parses the JSON resolution_evidence string safely for display in the QA detail view. */
export function parseResolutionEvidence(raw?: string | null): McpQaResolutionEvidence | null {
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
    const obj = parsed as Record<string, unknown>;
    const changes = Array.isArray(obj.changes) ? (obj.changes as McpQaResolutionChange[]) : [];
    const verification =
      obj.verification && typeof obj.verification === "object"
        ? (obj.verification as McpQaResolutionEvidence["verification"])
        : null;
    return { changes, verification };
  } catch {
    return null;
  }
}
