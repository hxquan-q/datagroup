import type { PageResponse } from "~/api/types.ts";
import { get } from "./http";

/** How a recorded question ended: answered, partly answered, sent back for a clarification, or failed. */
export type McpQaOutcome = "answered" | "partial" | "clarification" | "failed";

export interface McpQaLogVO {
  id: string;
  service_id: string;
  snapshot_version?: number | null;
  client_ip?: string | null;
  client_app?: string | null;
  user_agent?: string | null;
  question: string;
  answer_summary: string;
  outcome?: McpQaOutcome | string | null;
  /** Terms, enum codes, metrics or join paths the service's semantic base lacked. */
  knowledge_gaps?: string | null;
  created_at: string;
}

export interface McpQaLogQuery {
  page: number;
  size: number;
  keyword?: string;
  client_app?: string;
  outcome?: McpQaOutcome;
  has_gaps?: boolean;
  from?: string;
  to?: string;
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
      from: query.from,
      to: query.to,
    },
    signal,
  );
}
