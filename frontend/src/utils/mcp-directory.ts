import type { LocationQuery, LocationQueryRaw, RouteLocationRaw } from "vue-router";
import { readCatalogPagination, singleQueryValue } from "~/utils/catalog-query";

export const MCP_STATUSES = ["DRAFT", "PUBLISHED", "DISABLED"] as const;

function isMcpStatus(value: string): value is (typeof MCP_STATUSES)[number] {
  return MCP_STATUSES.some((status) => status === value);
}

export function readMcpDirectoryQuery(query: LocationQuery) {
  const status = singleQueryValue(query.status);
  return {
    ...readCatalogPagination(query),
    q: singleQueryValue(query.q).trim(),
    status: isMcpStatus(status) ? status : "",
    manage: singleQueryValue(query.manage) === "1",
  } as const;
}

export type McpDirectoryQuery = ReturnType<typeof readMcpDirectoryQuery>;

export function mcpDirectoryQuery(filters: McpDirectoryQuery): LocationQueryRaw {
  return {
    q: filters.q || undefined,
    page: filters.page === 1 ? undefined : String(filters.page),
    size: filters.size === 10 ? undefined : String(filters.size),
    status: filters.status || undefined,
    manage: filters.manage ? "1" : undefined,
  };
}

export function mcpDirectoryLocation(
  query: LocationQuery,
  path = "/mcp-services",
): RouteLocationRaw {
  return { path, query: mcpDirectoryQuery(readMcpDirectoryQuery(query)) };
}
