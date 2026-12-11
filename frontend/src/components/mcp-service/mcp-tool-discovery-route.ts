import type { LocationQuery } from "vue-router";

export const MCP_TOOL_DISCOVERY_ANCHOR = "#mcp-tool-discovery";
const connectionFrom = "tool-guide";
const contextKeys = ["kind", "tool_q", "q", "page", "size", "status", "manage"] as const;
const servicePath = (id: string) => `/mcp-services/${encodeURIComponent(id)}`;

function toolContext(query: LocationQuery): Record<string, string> {
  const context: Record<string, string> = {};
  for (const key of contextKeys) {
    const value = query[key];
    if (typeof value === "string" && value) context[key] = value;
  }
  return context;
}

/** The connection handoff carries the existing tool/directory filters, never an endpoint or credential. */
export function toolGuideConnectionLocation(serviceId: string, query: LocationQuery) {
  return {
    path: servicePath(serviceId) + "/connect",
    query: { ...toolContext(query), connection_from: connectionFrom },
  };
}

export function connectionReturnToToolGuide(serviceId: string, query: LocationQuery) {
  if (query.connection_from !== connectionFrom) return;
  return {
    path: servicePath(serviceId) + "/tools",
    query: { ...toolContext(query), tool_guide: "1" },
    hash: MCP_TOOL_DISCOVERY_ANCHOR,
  };
}
