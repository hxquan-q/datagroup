import type { QueryFunctionContext } from "@tanstack/vue-query";
import type { mcpUsageKeys } from "./query-keys";
import { normalizeError } from "./error";
import type { PageResponse } from "~/api/types.ts";
import { get } from "./http";

export interface DailyStatItem {
  date: string;
  total_calls: number;
  success_calls: number;
  failed_calls: number;
  success_rate: number;
  avg_duration_ms: number;
}

export interface ToolStatItem {
  tool_name: string;
  call_count: number;
  percentage: number;
  success_rate: number;
}

export interface McpUsageStatsVO {
  total_calls: number;
  today_calls: number;
  success_rate: number;
  avg_duration_ms: number;
  daily_trend: DailyStatItem[];
  tool_distribution: ToolStatItem[];
}

export interface McpInvocationLogVO {
  id: string;
  service_id: string;
  method: string;
  tool_name?: string;
  caller_id?: string;
  caller_name?: string;
  client_ip?: string;
  /** Client application name reported by the caller, e.g. an assistant integration. */
  client_app?: string;
  /** Version the client application reported during the initialize handshake. */
  client_version?: string;
  success: boolean;
  duration_ms: number;
  error_message?: string;
  request_params?: string;
  executed_sql?: string;
  metric_code?: string;
  row_count?: number;
  stat_date: string;
  created_at: string;
}

export function getMcpUsageStats(
  serviceId: string,
  days: number = 15,
  signal?: AbortSignal,
): Promise<McpUsageStatsVO> {
  return get<McpUsageStatsVO>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/stats`,
    { days },
    signal,
  );
}

export function listMcpInvocationLogs(
  serviceId: string,
  page: number = 1,
  size: number = 10,
  toolName?: string,
  success?: boolean,
  signal?: AbortSignal,
): Promise<PageResponse<McpInvocationLogVO>> {
  return get<PageResponse<McpInvocationLogVO>>(
    `/v1/mcp-services/${encodeURIComponent(serviceId)}/invocation-logs`,
    {
      page,
      size,
      tool_name: toolName || undefined,
      success: success === undefined ? undefined : success,
    },
    signal,
  );
}

export async function queryMcpUsageStats({
  client,
  queryKey,
  signal,
}: QueryFunctionContext<ReturnType<typeof mcpUsageKeys.stats>>) {
  const [, , serviceId, days] = queryKey;
  try {
    return await getMcpUsageStats(serviceId, days, signal);
  } catch (error) {
    const { kind, status } = normalizeError(error);
    const temporary =
      kind === "network" || kind === "timeout" || status === 408 || status === 429 || status >= 500;
    if (!signal.aborted && !temporary) {
      client.setQueryData<McpUsageStatsVO | null>(queryKey, null, { updatedAt: 0 });
    }
    throw error;
  }
}
