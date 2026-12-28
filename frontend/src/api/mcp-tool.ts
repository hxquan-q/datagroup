import type { IdResponse } from "./types.ts";
import { get, post, put, del } from "./http";

export interface SqlPolicy {
  allow_select: boolean;
  allow_insert: boolean;
  allow_update: boolean;
  allow_delete: boolean;
  /** Allows schema changes such as CREATE, ALTER, DROP, and TRUNCATE. */
  allow_ddl: boolean;
  /** Allows multiple statements separated by semicolons. */
  allow_multi: boolean;
  /** Allows metadata statements such as SHOW, DESCRIBE, and EXPLAIN. */
  allow_metadata: boolean;
  /** Allows transaction control statements. */
  allow_transaction: boolean;
  /** Allows SET statements. */
  allow_set: boolean;
}

export interface ToolParameter {
  name: string;
  type: "String" | "Number" | "Boolean" | "DateTime" | "Array";
  required: boolean;
  default_value?: string;
  /** Semantic description stored with the tool parameter. */
  description?: string;
}

export interface ParamSqlConfig {
  data_source_id: string;
  sql_template: string;
  parameters: ToolParameter[];
  timeout: number;
  max_rows: number;
  /** MCP annotation declaring that the tool does not change state. */
  read_only?: boolean | null;
  /** MCP annotation declaring that repeating a call with the same arguments has no additional effect. */
  idempotent?: boolean | null;
  /** MCP annotation declaring that the tool may perform destructive changes. */
  destructive?: boolean | null;
}

export interface ToolConfig extends Partial<ParamSqlConfig> {
  sql_policy?: SqlPolicy;
  [key: string]: unknown;
}

export interface McpToolVO {
  id: string;
  tool_type:
    | "SEARCH_METADATA"
    | "GET_TABLE_INFO"
    | "LIST_TABLES"
    | "SEARCH_SEMANTICS"
    | "QUERY_METRIC"
    | "INSPECT_METRIC"
    | "GET_SAMPLE_DATA"
    | "SEARCH_OBJECTS"
    | "EXECUTE_QUERY_BATCH"
    | "EXECUTE_SQL"
    | "UPDATE_TABLE_INFO"
    | "UPDATE_COLUMN_INFO"
    | "UPSERT_TERM"
    | "PARAMETERIZED_SQL"
    | "REPORT_QUERY_SESSION";
  name: string;
  title?: string;
  description: string;
  enabled: boolean;
  config: ToolConfig | null;
}

export interface ToolsResponse {
  prebuilt: McpToolVO[];
  custom: McpToolVO[];
}

export interface PrebuiltToolPayload {
  enabled: boolean;
  config?: string;
}

export interface CustomToolPayload {
  tool_type: string;
  /** Identifier of 1–128 characters: letters, digits, underscores, hyphens, and dots. */
  name: string;
  title?: string;
  description?: string;
  enabled?: boolean;
  /** Serialized ParamSqlConfig. */
  config?: string;
}

export interface QueryMetricToolArguments {
  metric: string;
  /** Named filters. Trend windows use inclusive start_time and exclusive end_time; ISO dates and offset-free timestamps use the metric time zone. */
  arguments: Record<string, unknown>;
  dimensions: string[];
  time_grain?: string;
  order_by?: { field: string; direction: string };
  limit?: number;
}

export function listTools(serviceId: string, signal?: AbortSignal): Promise<ToolsResponse> {
  return get<ToolsResponse>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/tools`,
    undefined,
    signal,
  );
}

export function updateTool(
  serviceId: string,
  toolId: string,
  body: PrebuiltToolPayload | CustomToolPayload,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, typeof body>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/tools/${encodeURIComponent(toolId)}`,
    body,
    signal,
  );
}

export function createCustomTool(
  serviceId: string,
  body: CustomToolPayload,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, CustomToolPayload>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/tools`,
    body,
    signal,
  );
}

export function deleteCustomTool(
  serviceId: string,
  toolId: string,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return del<IdResponse>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/tools/${encodeURIComponent(toolId)}`,
    undefined,
    signal,
  );
}

export interface DetectAnnotationsRequest {
  template: string;
  parameters?: Array<{
    name: string;
    type: string;
  }>;
}

export interface DetectAnnotationsResponse {
  read_only?: boolean | null;
  idempotent?: boolean | null;
  destructive?: boolean | null;
  detected_operation?: string;
}

export function detectToolAnnotations(
  serviceId: string,
  body: DetectAnnotationsRequest,
  signal?: AbortSignal,
): Promise<DetectAnnotationsResponse> {
  return post<DetectAnnotationsResponse, DetectAnnotationsRequest>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/tools/detect-annotations`,
    body,
    signal,
  );
}
