// Client formats: https://developers.openai.com/codex/mcp
// https://code.claude.com/docs/en/mcp#environment-variable-expansion-in-mcpjson
import type { McpServiceVO } from "~/api/mcp-service";

export const tokenEnv = "DATAGROUP_MCP_API_KEY";
export const clients = [
  {
    key: "codex",
    label: "Codex",
    file: "~/.codex/config.toml",
    docs: "https://developers.openai.com/codex/mcp",
  },
  {
    key: "claude",
    label: "Claude Code",
    file: ".mcp.json",
    docs: "https://code.claude.com/docs/en/mcp",
  },
] as const;

type Service = Pick<McpServiceVO, "code" | "status" | "endpoint_path">;
type Client = (typeof clients)[number]["key"];
type Connection =
  | { state: "draft" | "disabled" | "unavailable" | "needsOrigin" | "invalidOrigin" }
  | { state: "ready"; url: string; code: string; remoteHttp?: true };

function trustedTransport(raw: string): URL | undefined {
  // An export must identify an explicit transport without credentials or ambiguous URL rewriting.
  if (typeof raw !== "string") return;
  const match = /^https?:\/\/([^/]+)(\/.*)?$/i.exec(raw);
  if (!match || /[\\\s?#]/.test(raw)) return;
  if (
    Array.from(raw).some(
      (character) => character.charCodeAt(0) < 32 || character.charCodeAt(0) === 127,
    )
  )
    return;
  const [, authority, pathname = "/"] = match;
  if (!authority || /[@%]/.test(authority) || authority.endsWith(":")) return;
  if (raw.includes("${") || /%(?![a-f\d]{2})/i.test(pathname)) return;

  try {
    const url = new URL(raw);
    if (url.username || url.password || url.port === "0" || url.pathname !== pathname) return;
    if (url.protocol === "http:" && authority.toLowerCase().replace(/:\d+$/, "") !== url.hostname)
      return;
    return url;
  } catch {
    // A partial URL while typing is not an exportable connection.
  }
}

export function resolveConnection(service: Service | null, externalOrigin = ""): Connection {
  if (service?.status === "DRAFT") return { state: "draft" };
  if (service?.status === "DISABLED") return { state: "disabled" };
  if (
    service?.status !== "PUBLISHED" ||
    typeof service.code !== "string" ||
    !/^[a-z0-9]([a-z0-9_-]{0,62}[a-z0-9])?$/.test(service.code)
  ) {
    return { state: "unavailable" };
  }
  const path = service.endpoint_path;
  let url = path && trustedTransport(path);
  if (url && !url.pathname.endsWith(`/${service.code}/mcp`)) return { state: "unavailable" };
  if (!url && path === `/${service.code}/mcp`) {
    if (!externalOrigin.trim()) return { state: "needsOrigin" };
    const base = trustedTransport(externalOrigin.trim());
    if (!base || base.pathname !== "/") return { state: "invalidOrigin" };
    url = new URL(path, base);
  }
  if (!url) return { state: "unavailable" };
  const ready = { state: "ready" as const, url: url.href, code: service.code };
  return url.protocol === "http:" && !["localhost", "127.0.0.1", "[::1]"].includes(url.hostname)
    ? { ...ready, remoteHttp: true }
    : ready;
}

export function publishedEndpointReference(service: Service | null): string | undefined {
  if (!service) return;
  const connection = resolveConnection(service);
  if (connection.state === "ready") return connection.url;
  if (connection.state === "needsOrigin") return service.endpoint_path;
}

export function clientConfig(connection: Connection, client: Client): string {
  if (connection.state !== "ready") return "";
  if (client === "codex") {
    return [
      `[mcp_servers.${connection.code}]`,
      `url = ${JSON.stringify(connection.url)}`,
      `bearer_token_env_var = "${tokenEnv}"`,
    ].join("\n");
  }
  return JSON.stringify(
    {
      mcpServers: {
        [connection.code]: {
          type: "http",
          url: connection.url,
          headers: { Authorization: "Bearer ${" + tokenEnv + "}" },
        },
      },
    },
    null,
    2,
  );
}
