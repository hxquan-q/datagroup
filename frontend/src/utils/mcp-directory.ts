import type { LocationQuery, LocationQueryRaw, RouteLocationRaw } from "vue-router";
import {
  readSimpleCatalogQuery,
  simpleCatalogQuery,
  singleQueryValue,
} from "~/utils/catalog-query";

export const MCP_STATUSES = ["DRAFT", "PUBLISHED", "DISABLED"] as const;

function isMcpStatus(value: string): value is (typeof MCP_STATUSES)[number] {
  return MCP_STATUSES.some((status) => status === value);
}

export function readMcpDirectoryOptions(query: LocationQuery) {
  const status = singleQueryValue(query.status);
  return {
    status: isMcpStatus(status) ? status : "",
    manage: singleQueryValue(query.manage) === "1",
  } as const;
}

export function readMcpDirectoryQuery(query: LocationQuery) {
  return { ...readSimpleCatalogQuery(query), ...readMcpDirectoryOptions(query) };
}

export type McpDirectoryQuery = ReturnType<typeof readMcpDirectoryQuery>;

export function mcpDirectoryQuery(filters: McpDirectoryQuery): LocationQueryRaw {
  return {
    ...simpleCatalogQuery(filters),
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

export const mcpPersonalPath = (id: string) => `/mcp-services/${encodeURIComponent(id)}/personal`;
