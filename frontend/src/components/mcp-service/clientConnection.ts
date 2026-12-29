// Client formats:
// WorkBuddy https://www.workbuddy.cn/docs/workbuddy/From-Beginner-to-Expert-Guide/Function-Description/MCP-Guide
//   and https://www.codebuddy.ai/docs/zh/workbuddy/From-Beginner-to-Expert-Guide/Function-Description/MCP-Guide
// Cursor https://cursor.com/docs/context/mcp and https://cursor.com/docs/context/mcp/install-links
// VS Code https://code.visualstudio.com/docs/agents/reference/mcp-configuration
//   and https://code.visualstudio.com/api/extension-guides/ai/mcp#create-an-mcp-installation-or-lookup-url
// Claude Code https://code.claude.com/docs/en/mcp
// Codex https://developers.openai.com/codex/mcp
// Dify https://docs.dify.ai/en/self-host/use-dify/workspace/tools
// HTTP https://modelcontextprotocol.io/specification/2025-11-25/basic/transports
import type { McpServiceVO } from "~/api/mcp-service";

export const MCP_PROTOCOL_VERSION = "2025-11-25";
export const clients = [
  {
    key: "workbuddy",
    file: "~/.workbuddy/mcp.json",
    docs: "https://www.workbuddy.cn/docs/workbuddy/From-Beginner-to-Expert-Guide/Function-Description/MCP-Guide",
  },
  {
    key: "workbuddy-intl",
    file: "~/.workbuddy-ai/mcp.json",
    docs: "https://www.codebuddy.ai/docs/zh/workbuddy/From-Beginner-to-Expert-Guide/Function-Description/MCP-Guide",
  },
  {
    key: "cursor",
    file: "~/.cursor/mcp.json",
    docs: "https://cursor.com/docs/context/mcp",
  },
  {
    key: "vscode",
    file: ".mcp.json",
    docs: "https://code.visualstudio.com/docs/agents/reference/mcp-configuration",
  },
  {
    key: "claude",
    file: ".mcp.json",
    docs: "https://code.claude.com/docs/en/mcp",
  },
  {
    key: "codex",
    file: "~/.codex/config.toml",
    docs: "https://developers.openai.com/codex/mcp",
  },
  {
    key: "dify",
    file: undefined,
    docs: "https://docs.dify.ai/en/self-host/use-dify/workspace/tools",
  },
  {
    key: "http",
    file: undefined,
    docs: "https://modelcontextprotocol.io/specification/2025-11-25/basic/transports",
  },
] as const;

type Service = Pick<McpServiceVO, "code" | "status" | "endpoint_path">;
const serviceCodePattern = /^[a-z0-9]([a-z0-9_-]{0,62}[a-z0-9])?$/;
export type Client = (typeof clients)[number]["key"];
export type ReadyConnection = { state: "ready"; url: string; code: string; remoteHttp?: true };
export type Connection =
  | { state: "draft" | "disabled" | "unavailable" | "needsOrigin" | "invalidOrigin" }
  | ReadyConnection;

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
    !serviceCodePattern.test(service.code)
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

/** Environment variable that holds one service's key on the client machine. */
export function serviceKeyEnv(code: string): string {
  return "DATAGROUP_MCP_KEY_" + code.toUpperCase().replace(/-/g, "_");
}

/** What a client needs to reach one service; absent parts do not apply to that client. */
export interface ClientSetup {
  /** Deep link that opens the client's own install prompt. */
  installLink?: string;
  /** Terminal command that registers or calls the service. */
  command?: string;
  /** Contents to merge into the client's config file. */
  config?: string;
}

type EnvReference = (env: string) => string;
/** Claude Code `.mcp.json` and the VS Code Copilot runtime expand `${NAME}`. */
const runtimeEnv: EnvReference = (env) => "${" + env + "}";
/** Cursor and the VS Code editor-managed config expand `${env:NAME}`. */
const editorEnv: EnvReference = (env) => "${env:" + env + "}";

/** POSIX single quoting: the shell passes the value through without expansion. */
const shellQuote = (value: string) => "'" + value.replace(/'/g, "'\\''") + "'";
/** A double-quoted header whose key the shell reads from the environment variable. */
const shellEnvHeader = (env: string) => `"Authorization: Bearer $${env}"`;
/** WorkBuddy does not document environment-variable expansion, so an omitted key stays visible. */
const workbuddyKeyPlaceholder = "Bearer <SERVICE_KEY>";
const json = (value: unknown) => JSON.stringify(value, null, 2);

function cursorInstallLink(
  code: string,
  server: { url: string; auth?: { CLIENT_ID: string }; headers?: Record<string, string> },
) {
  const config = encodeURIComponent(btoa(JSON.stringify(server)));
  return `cursor://anysphere.cursor-deeplink/mcp/install?name=${code}&config=${config}`;
}

export function personalClientSetup(code: string, endpoint: string | null) {
  const transport = endpoint && trustedTransport(endpoint);
  if (!transport || transport.protocol !== "https:" || !serviceCodePattern.test(code)) return;

  const url = transport.href;
  const server = { url, auth: { CLIENT_ID: `xiaoai-cursor-${code}` } };
  return {
    url,
    codex: {
      config: [
        `[mcp_servers.${code}]`,
        `url = ${JSON.stringify(url)}`,
        "",
        `[mcp_servers.${code}.oauth]`,
        `client_id = "xiaoai-codex-${code}"`,
        "callback_port = 43127",
        'callback_url = "http://127.0.0.1:43127/callback"',
      ].join("\n"),
      loginCommand: `codex mcp login ${code}`,
    },
    cursor: {
      config: json({ mcpServers: { [code]: server } }),
      installLink: cursorInstallLink(code, server),
    },
  };
}

/**
 * Builds the client setup for a ready connection. Without `key` every credential is a reference
 * to the service's environment variable, except WorkBuddy, which receives a placeholder.
 * With `key` the plaintext key is written in place.
 */
export function clientSetup(connection: Connection, client: Client, key?: string): ClientSetup {
  if (connection.state !== "ready") return {};
  const { code, url } = connection;
  const env = serviceKeyEnv(code);
  const bearer = (reference: EnvReference) => "Bearer " + (key ?? reference(env));
  switch (client) {
    case "workbuddy":
    case "workbuddy-intl":
      return {
        config: json({
          mcpServers: {
            [code]: {
              type: "streamableHttp",
              url,
              headers: { Authorization: key ? "Bearer " + key : workbuddyKeyPlaceholder },
            },
          },
        }),
      };
    case "cursor": {
      const server = { url, headers: { Authorization: bearer(editorEnv) } };
      return {
        installLink: cursorInstallLink(code, server),
        config: json({ mcpServers: { [code]: server } }),
      };
    }
    case "vscode": {
      // The install link writes the editor-managed profile config; the workspace file is read
      // by the Copilot runtime. Each expands its own variable syntax.
      const link = { name: code, type: "http", url, headers: { Authorization: bearer(editorEnv) } };
      const server = { type: "http", url, headers: { Authorization: bearer(runtimeEnv) } };
      return {
        installLink: `vscode:mcp/install?${encodeURIComponent(JSON.stringify(link))}`,
        config: json({ mcpServers: { [code]: { ...server, tools: ["*"] } } }),
      };
    }
    case "claude": {
      // The shell expands the variable when the command runs, so Claude Code stores the key
      // in the user's own `~/.claude.json`; `.mcp.json` keeps a reference Claude Code expands.
      const header = key ? shellQuote(`Authorization: Bearer ${key}`) : shellEnvHeader(env);
      return {
        command: `claude mcp add --transport http ${code} ${shellQuote(url)} --header ${header}`,
        config: json({
          mcpServers: {
            [code]: { type: "http", url, headers: { Authorization: bearer(runtimeEnv) } },
          },
        }),
      };
    }
    case "codex":
      return {
        config: [
          `[mcp_servers.${code}]`,
          `url = ${JSON.stringify(url)}`,
          key
            ? `http_headers = { Authorization = ${JSON.stringify("Bearer " + key)} }`
            : `bearer_token_env_var = "${env}"`,
        ].join("\n"),
      };
    case "http":
      return {
        command: [
          `curl -sS ${shellQuote(url)}`,
          `-H 'Content-Type: application/json'`,
          `-H 'Accept: application/json, text/event-stream'`,
          `-H 'MCP-Protocol-Version: ${MCP_PROTOCOL_VERSION}'`,
          `-H ${key ? shellQuote(`Authorization: Bearer ${key}`) : shellEnvHeader(env)}`,
          `-d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'`,
        ].join(" \\\n  "),
      };
    case "dify":
      return {};
  }
}
