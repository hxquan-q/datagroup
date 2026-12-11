import type { LocationQuery } from "vue-router";

export const MCP_OVERVIEW_ANCHORS = {
  connection: "mcp-service-client-setup",
  check: "mcp-release-preflight",
  history: "mcp-service-release-history",
} as const;

export type McpOverviewDestination = keyof typeof MCP_OVERVIEW_ANCHORS;
export type McpOverviewRead = "loading" | "failed" | "ready";

/** Offers navigation only, based on confirmed service metadata, not on a release verdict. */
export function mcpOverviewGuide(input: {
  read: McpOverviewRead;
  status?: string | null;
  activeVersion?: number | null;
  hasEndpoint: boolean;
}): {
  note: "loading" | "unconfirmed" | "draft" | "published" | "publishedUnconfirmed" | "disabled";
  destinations: McpOverviewDestination[];
} {
  if (input.read === "loading") return { note: "loading", destinations: [] };
  if (input.read !== "ready") return { note: "unconfirmed", destinations: [] };
  const versionKnown =
    typeof input.activeVersion === "number" &&
    Number.isSafeInteger(input.activeVersion) &&
    input.activeVersion > 0;
  switch (input.status) {
    case "DRAFT":
      return { note: "draft", destinations: ["check"] };
    case "PUBLISHED":
      return versionKnown && input.hasEndpoint
        ? { note: "published", destinations: ["connection", "check", "history"] }
        : {
            note: "publishedUnconfirmed",
            destinations: versionKnown ? ["check", "history"] : ["check"],
          };
    case "DISABLED":
      return { note: "disabled", destinations: versionKnown ? ["history", "check"] : ["check"] };
    default:
      return { note: "unconfirmed", destinations: [] };
  }
}

export function mcpOverviewLocation(
  serviceId: string,
  destination: McpOverviewDestination,
  query: LocationQuery,
) {
  const base = `/mcp-services/${encodeURIComponent(serviceId)}`;
  return {
    path: base + (destination === "connection" ? "/connect" : "/version"),
    query,
    hash: "#" + MCP_OVERVIEW_ANCHORS[destination],
  };
}

/** Focus only an explicitly requested, known panel on the current service page. */
export function focusMcpOverviewDestination(
  hash: string,
  allowed: readonly McpOverviewDestination[],
) {
  const destination = allowed.find((key) => hash === "#" + MCP_OVERVIEW_ANCHORS[key]);
  if (!destination) return;
  const panel = document.getElementById(MCP_OVERVIEW_ANCHORS[destination]);
  const heading = panel?.querySelector<HTMLElement>("h2, h3");
  if (!heading) return;
  heading.tabIndex = -1;
  heading.focus({ preventScroll: true });
  heading.scrollIntoView({ block: "start" });
}
