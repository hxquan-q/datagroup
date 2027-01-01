import type { components } from "~/api/openapi.types";
import type { BaseResourceVO, IdResponse, PageResponse, UserBrief } from "~/api/types.ts";
import { del, get, post, put } from "./http";

export interface McpServiceVO extends BaseResourceVO {
  code: string;
  status: string;
  endpoint_path: string;
  tool_count: number;
  active_version_number?: number;
  active_version_id?: string | null;
}

export type McpPersonalGrantSource = "USER" | "GROUP" | "ALL_USERS" | "ADMIN";

export interface McpPersonalConnection {
  id: string;
  client_name: string;
  created_at: string;
}

export interface McpPersonalService {
  id: string;
  name: string;
  code: string;
  status: string;
  topics: {
    id: string;
    name: string;
    data_source_name: string;
    grant_sources: McpPersonalGrantSource[];
  }[];
  endpoint_url: string | null;
  connections: McpPersonalConnection[];
}

export type McpChangeObjectType =
  | "BASIC_INFO"
  | "DATA_SCOPE"
  | "TOOL"
  | "PROMPT"
  | "METRIC"
  | "TABLE_RELATION"
  | "CONCEPT"
  | "CONCEPT_RELATION";

export type McpChangeAction = "ADDED" | "MODIFIED" | "DELETED";

/** One object that differs between the published version and the draft. */
export interface McpServiceChangeVO {
  object_type: McpChangeObjectType;
  object_name?: string | null;
  action: McpChangeAction;
  modified_by?: string | null;
  modified_by_name?: string | null;
  modified_at?: string | null;
  before?: Record<string, unknown> | null;
  after?: Record<string, unknown> | null;
}

export interface McpServiceDiffVO {
  has_changes: boolean;
  active_version_number?: number | null;
  changes: McpServiceChangeVO[];
}

export interface McpServiceReleaseSummaryItem {
  object_type: McpChangeObjectType;
  action: McpChangeAction;
  count: number;
}

export interface McpServiceReleaseSummary {
  first_release: boolean;
  items: McpServiceReleaseSummaryItem[];
}

export interface McpServiceSnapshotVO extends BaseResourceVO {
  service_id: string;
  version_number: number;
  release_note?: string;
  change_summary?: McpServiceReleaseSummary | null;
  publisher_name?: string | null;
}

/** One issue reported by the service release check; `resource_id` names the service for service-level issues. */
export interface McpServicePublishIssue {
  code: string;
  resource_id?: string | null;
  message: string;
}

export interface McpServicePublishCheckVO {
  blockers: McpServicePublishIssue[];
  warnings: McpServicePublishIssue[];
  draft_version?: string;
}

export interface McpServicePayload {
  /** Immutable endpoint identifier: lowercase letters, digits, hyphens, and underscores. */
  code?: string;
  name: string;
  description?: string;
  data_scopes?: DataScopeItem[];
}

export function createMcpService(
  body: McpServicePayload,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, McpServicePayload>("/v1/mcp-services", body, signal);
}

export function updateMcpService(
  id: string,
  body: McpServicePayload,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, McpServicePayload>(
    `/v1/mcp-services/${encodeURIComponent(id)}`,
    body,
    signal,
  );
}

export function getMcpService(id: string, signal?: AbortSignal): Promise<McpServiceVO> {
  return get<McpServiceVO>(`/v1/mcp-services/${encodeURIComponent(id)}`, undefined, signal);
}

export function getMcpPersonalService(
  id: string,
  signal?: AbortSignal,
): Promise<McpPersonalService> {
  return get<McpPersonalService>(
    `/v1/mcp-services/${encodeURIComponent(id)}/personal`,
    undefined,
    signal,
  );
}

export function revokeMcpPersonalConnection(id: string, connectionId: string): Promise<void> {
  return del<void>(
    `/v1/mcp-services/${encodeURIComponent(id)}/personal/connections/${encodeURIComponent(connectionId)}`,
  );
}

export function listMcpServices(
  page: number,
  size: number,
  keyword?: string,
  status?: string,
  signal?: AbortSignal,
  subjectId?: string,
): Promise<PageResponse<McpServiceVO>> {
  return get<PageResponse<McpServiceVO>>(
    "/v1/mcp-services",
    { page, size, keyword, status, subject_id: subjectId },
    signal,
  );
}

export type DataScopeAccessMode = "IMPORTED_TABLES" | "SCHEMA_SCOPE";

export interface DataScopeItem {
  id?: string;
  scope_type: "DATA_SOURCE" | "SUBJECT";
  reference_id: string;
  reference_name?: string;
  /** Subject scopes always use IMPORTED_TABLES. */
  access_mode?: DataScopeAccessMode;
  allowed_schemas?: string[];
  table_names?: string[];
  tables?: Array<{
    name?: string;
    table_name?: string;
    schema?: string;
  }>;
}

export interface DataSourceRef {
  id: string;
  name: string;
}

export interface DataScopeResponse {
  items: DataScopeItem[];
  resolved_data_sources: DataSourceRef[];
}

export function getDataScope(id: string, signal?: AbortSignal): Promise<DataScopeResponse> {
  return get<DataScopeResponse>(
    `/v1/mcp-services/${encodeURIComponent(id)}/data-scope`,
    undefined,
    signal,
  );
}

export function saveDataScope(
  id: string,
  body: { items: DataScopeItem[] },
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, { items: DataScopeItem[] }>(
    `/v1/mcp-services/${encodeURIComponent(id)}/data-scope`,
    body,
    signal,
  );
}

export function deleteMcpService(id: string, signal?: AbortSignal): Promise<IdResponse> {
  return del<IdResponse>(`/v1/mcp-services/${encodeURIComponent(id)}`, undefined, signal);
}

export function publishMcpService(
  id: string,
  body?: { release_note?: string },
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, { release_note?: string }>(
    `/v1/mcp-services/${encodeURIComponent(id)}/publish`,
    body || {},
    signal,
  );
}

export function disableMcpService(id: string, signal?: AbortSignal): Promise<IdResponse> {
  return post<IdResponse, void>(
    `/v1/mcp-services/${encodeURIComponent(id)}/disable`,
    undefined,
    signal,
  );
}

export function enableMcpService(id: string, signal?: AbortSignal): Promise<IdResponse> {
  return post<IdResponse, void>(
    `/v1/mcp-services/${encodeURIComponent(id)}/enable`,
    undefined,
    signal,
  );
}

/** Preview of publishing the saved draft, including the service-level checks. Administrators only. */
export function getMcpServicePublishCheck(
  id: string,
  signal?: AbortSignal,
): Promise<McpServicePublishCheckVO> {
  return get<McpServicePublishCheckVO>(
    `/v1/mcp-services/${encodeURIComponent(id)}/publish-check`,
    undefined,
    signal,
  );
}

export function getMcpServiceDiff(id: string, signal?: AbortSignal): Promise<McpServiceDiffVO> {
  return get<McpServiceDiffVO>(
    `/v1/mcp-services/${encodeURIComponent(id)}/diff`,
    undefined,
    signal,
  );
}

export function getMcpServiceSnapshots(
  id: string,
  signal?: AbortSignal,
): Promise<McpServiceSnapshotVO[]> {
  return get<McpServiceSnapshotVO[]>(
    `/v1/mcp-services/${encodeURIComponent(id)}/snapshots`,
    undefined,
    signal,
  );
}

export type McpRollbackRequest = components["schemas"]["RollbackRequest"];

export function rollbackMcpService(
  id: string,
  body: McpRollbackRequest,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, McpRollbackRequest>(
    `/v1/mcp-services/${encodeURIComponent(id)}/rollback`,
    body,
    signal,
  );
}

/** External access settings of one service; reading and changing them requires EDIT permission. */
export interface McpServiceAccessVO {
  /** Plaintext bearer key accepted only by this service's `/{code}/mcp` endpoint. */
  access_key: string;
  access_key_rotated_at: string;
  access_key_rotated_by: UserBrief | null;
  /** IPv4/IPv6 addresses or CIDR ranges; empty means every source address is accepted. */
  ip_allowlist: string[];
  /** Upper bound for one MCP call in seconds; null means the service sets no cap. */
  call_timeout_seconds: number | null;
  last_invoked_at: string | null;
  last_invoked_ip: string | null;
}

export interface McpServiceAccessPolicy {
  ip_allowlist: string[];
  call_timeout_seconds: number | null;
}

export function getMcpServiceAccess(id: string, signal?: AbortSignal): Promise<McpServiceAccessVO> {
  return get<McpServiceAccessVO>(
    `/v1/mcp-services/${encodeURIComponent(id)}/access`,
    undefined,
    signal,
  );
}

/** Issues a new key; the previous key stops working immediately. */
export function rotateMcpServiceKey(id: string, signal?: AbortSignal): Promise<McpServiceAccessVO> {
  return post<McpServiceAccessVO, void>(
    `/v1/mcp-services/${encodeURIComponent(id)}/access/key/rotate`,
    undefined,
    signal,
  );
}

export function updateMcpServiceAccessPolicy(
  id: string,
  body: McpServiceAccessPolicy,
  signal?: AbortSignal,
): Promise<McpServiceAccessVO> {
  return put<McpServiceAccessVO, McpServiceAccessPolicy>(
    `/v1/mcp-services/${encodeURIComponent(id)}/access/policy`,
    body,
    signal,
  );
}

export interface McpReplayResultVO {
  log_id: string;
  tool_name: string;
  original_success?: boolean;
  original_row_count?: number;
  original_duration_ms?: number;
  replay_success?: boolean;
  replay_row_count?: number;
  replay_duration_ms?: number;
  replay_error?: string;
  replay_executed_sql?: string;
  row_count_match?: boolean;
  sql_changed?: boolean;
}

export function replayInvocationLog(serviceId: string, logId: string, signal?: AbortSignal) {
  return post<McpReplayResultVO, void>(
    `/v1/mcp-services/${serviceId}/invocation-logs/${logId}/replay`,
    undefined,
    signal,
  );
}
