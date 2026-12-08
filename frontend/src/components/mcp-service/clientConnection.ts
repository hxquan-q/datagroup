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
  | { state: "ready"; url: string; code: string };

function trustedTransport(raw: string): URL | undefined {
  // MCP service endpoints have no query parameters or userinfo. Never export a credential in a URL.
  if (!/^https?:\/\//i.test(raw) || /[\\\s?#]/.test(raw)) return;
  try {
    const url = new URL(raw);
    if (url.username || url.password) return;
    const loopback = ["127.0.0.1", "localhost", "[::1]"].includes(url.hostname);
    if (url.protocol === "https:" || (url.protocol === "http:" && loopback)) return url;
  } catch {
    // A partial URL while typing is not an exportable connection.
  }
}

export function resolveConnection(service: Service | null, externalOrigin = ""): Connection {
  if (service?.status === "DRAFT") return { state: "draft" };
  if (service?.status === "DISABLED") return { state: "disabled" };
  if (
    service?.status !== "PUBLISHED" ||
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
  return url ? { state: "ready", url: url.href, code: service.code } : { state: "unavailable" };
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
