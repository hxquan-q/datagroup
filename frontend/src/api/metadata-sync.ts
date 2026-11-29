import type { PageResponse } from "~/api/types.ts";
import { get, post } from "./http";

export interface MetadataSyncChange {
  table_name: string;
  change_type: string;
  detail: string;
}

export interface MetadataSyncLogVO {
  id: string;
  datasource_id: string;
  status: "UNCHANGED" | "CHANGED" | "PARTIAL" | "FAILED";
  change_count: number;
  changes: MetadataSyncChange[];
  error_message?: string;
  duration_ms: number;
  created_at: string;
}

export function listMetadataSyncLogs(
  datasourceId: string,
  page: number,
  size: number,
  signal?: AbortSignal,
): Promise<PageResponse<MetadataSyncLogVO>> {
  return get<PageResponse<MetadataSyncLogVO>>(
    `/v1/data-sources/${encodeURIComponent(datasourceId)}/metadata-sync-logs`,
    { page, size },
    signal,
  );
}

export function triggerMetadataSync(
  datasourceId: string,
  signal?: AbortSignal,
): Promise<MetadataSyncLogVO> {
  return post<MetadataSyncLogVO, Record<string, never>>(
    `/v1/data-sources/${encodeURIComponent(datasourceId)}/metadata-sync`,
    {},
    signal,
  );
}
