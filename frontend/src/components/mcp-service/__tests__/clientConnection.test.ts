import { describe, expect, it } from "vitest";
import {
  clients,
  clientSetup,
  publishedEndpointReference,
  resolveConnection,
  serviceKeyEnv,
} from "../clientConnection";

const service = { status: "PUBLISHED", code: "sales_sc-1", endpoint_path: "/sales_sc-1/mcp" };
const absolute = "https://bridge.example.net/team/sales_sc-1/mcp";
const published = resolveConnection({ ...service, endpoint_path: absolute });
const env = "DATAGROUP_MCP_KEY_SALES_SC_1";
const key = "mcp_Lm3aR8vXk2nYpQ4tW9eHc0Jf6uDs1bVg";

describe("service key variable", () => {
  it.each([
    ["sales_sc-1", "DATAGROUP_MCP_KEY_SALES_SC_1"],
    ["qa", "DATAGROUP_MCP_KEY_QA"],
    ["a-b-c", "DATAGROUP_MCP_KEY_A_B_C"],
  ])("names one variable per service code: %s", (code, name) => {
    expect(serviceKeyEnv(code)).toBe(name);
  });
});

describe("external MCP onboarding", () => {
  it("lists the WorkBuddy clients first with their config file paths", () => {
    expect(clients.slice(0, 2).map(({ key, file }) => ({ key, file }))).toEqual([
      { key: "workbuddy", file: "~/.workbuddy/mcp.json" },
      { key: "workbuddy-intl", file: "~/.workbuddy-ai/mcp.json" },
    ]);
  });

  it.each(["workbuddy", "workbuddy-intl"] as const)(
    "writes a streamableHttp config with the service key in the header for %s",
    (client) => {
      expect(JSON.parse(clientSetup(published, client).config!)).toEqual({
        mcpServers: {
          "sales_sc-1": {
            type: "streamableHttp",
            url: absolute,
            headers: { Authorization: "Bearer <SERVICE_KEY>" },
          },
        },
      });
      expect(JSON.parse(clientSetup(published, client, key).config!)).toEqual({
        mcpServers: {
          "sales_sc-1": {
            type: "streamableHttp",
            url: absolute,
            headers: { Authorization: `Bearer ${key}` },
          },
        },
      });
    },
  );

  it("preserves a reverse-proxy prefix and exports a Codex env reference, not a key", () => {
    expect(clientSetup(published, "codex").config).toBe(
      [
        "[mcp_servers.sales_sc-1]",
        'url = "https://bridge.example.net/team/sales_sc-1/mcp"',
        `bearer_token_env_var = "${env}"`,
      ].join("\n"),
    );
  });

  it("puts the key in a Codex static header only when asked", () => {
    expect(clientSetup(published, "codex", key).config).toContain(
      `http_headers = { Authorization = "Bearer ${key}" }`,
    );
  });

  it("exports a Claude Code project config with HTTP transport and deferred header expansion", () => {
    expect(JSON.parse(clientSetup(published, "claude").config!)).toEqual({
      mcpServers: {
        "sales_sc-1": {
          type: "http",
          url: absolute,
          headers: { Authorization: "Bearer ${" + env + "}" },
        },
      },
    });
  });

  it("adds the Claude Code server with a header the shell fills from the variable", () => {
    expect(clientSetup(published, "claude").command).toBe(
      `claude mcp add --transport http sales_sc-1 '${absolute}' --header "Authorization: Bearer $${env}"`,
    );
    expect(clientSetup(published, "claude", key).command).toContain(
      `--header 'Authorization: Bearer ${key}'`,
    );
  });

  it("builds a Cursor deeplink whose config matches the mcp.json entry", () => {
    const setup = clientSetup(published, "cursor");
    const link = new URL(setup.installLink!);
    expect(link.protocol).toBe("cursor:");
    expect(link.host + link.pathname).toBe("anysphere.cursor-deeplink/mcp/install");
    expect(link.searchParams.get("name")).toBe("sales_sc-1");
    const server = JSON.parse(atob(link.searchParams.get("config")!));
    expect(server).toEqual({
      url: absolute,
      headers: { Authorization: "Bearer ${env:" + env + "}" },
    });
    expect(JSON.parse(setup.config!)).toEqual({ mcpServers: { "sales_sc-1": server } });
  });

  it("builds a VS Code install link and a workspace .mcp.json entry", () => {
    const setup = clientSetup(published, "vscode", key);
    expect(setup.installLink!.startsWith("vscode:mcp/install?")).toBe(true);
    const payload = JSON.parse(decodeURIComponent(setup.installLink!.split("?")[1]));
    expect(payload).toEqual({
      name: "sales_sc-1",
      type: "http",
      url: absolute,
      headers: { Authorization: `Bearer ${key}` },
    });
    expect(JSON.parse(clientSetup(published, "vscode").config!)).toEqual({
      mcpServers: {
        "sales_sc-1": {
          type: "http",
          url: absolute,
          headers: { Authorization: "Bearer ${" + env + "}" },
          tools: ["*"],
        },
      },
    });
  });

  it("lists tools over HTTP with the protocol version and the key from the variable", () => {
    const command = clientSetup(published, "http").command!;
    expect(command).toContain(`curl -sS '${absolute}'`);
    expect(command).toContain("-H 'MCP-Protocol-Version: 2025-11-25'");
    expect(command).toContain(`-H "Authorization: Bearer $${env}"`);
    expect(command).toContain(`-d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'`);
    expect(command).not.toContain(key);
  });

  it.each(["cursor", "vscode", "claude", "codex", "http"] as const)(
    "references the service variable in every %s snippet by default",
    (client) => {
      const setup = clientSetup(published, client);
      for (const text of [setup.installLink, setup.command, setup.config]) {
        if (text) expect(decodeURIComponent(text)).not.toContain("Bearer mcp_");
      }
      expect(JSON.stringify(setup)).toContain(env);
    },
  );

  it.each(["DRAFT", "DISABLED", "UNKNOWN"])("withholds all snippets in %s", (status) => {
    const connection = resolveConnection({ ...service, status, endpoint_path: absolute });
    expect(connection.state).not.toBe("ready");
    for (const client of clients) expect(clientSetup(connection, client.key, key)).toEqual({});
  });

  it("never assumes an admin console origin for a relative path", () => {
    expect(resolveConnection(service)).toEqual({ state: "needsOrigin" });
    expect(resolveConnection(service, "https://bridge.example.net/")).toEqual({
      state: "ready",
      url: "https://bridge.example.net/sales_sc-1/mcp",
      code: service.code,
    });
  });

  it.each(["http://localhost:8080", "http://127.0.0.1:8080", "http://[::1]:8080"])(
    "allows an explicitly selected local origin: %s",
    (url) => {
      expect(resolveConnection(service, url).state).toBe("ready");
    },
  );

  it.each([
    "not-a-url",
    "ftp://remote.example.net",
    "https://example.net?token=x",
    "https://user:pass@example.net",
    "https://example.net/#token",
    "https://example.net/some/path",
  ])("rejects an unsafe or incomplete external origin: %s", (url) => {
    expect(resolveConnection(service, url)).toEqual({ state: "invalidOrigin" });
  });

  it.each([
    "",
    "//redirect.example.net",
    "/other/mcp",
    absolute + "?key=secret",
    "https://user:pass@bridge.example.net/sales_sc-1/mcp",
    "http://${HOST}/sales_sc-1/mcp",
  ])("does not turn an invalid endpoint into a credential-bearing snippet: %s", (endpoint_path) => {
    const connection = resolveConnection(
      { ...service, endpoint_path },
      "https://bridge.example.net",
    );
    expect(connection.state).toBe("unavailable");
    expect(clientSetup(connection, "claude", key)).toEqual({});
  });
  it.each(["bad.name", "sales-", "sales_", "-bad"])(
    "does not interpolate the invalid server identifier %s",
    (code) => {
      expect(resolveConnection({ ...service, endpoint_path: absolute, code }).state).toBe(
        "unavailable",
      );
    },
  );
});

describe("safe connection endpoint reference", () => {
  it("uses the same reviewed reference for details and exports, preserving encoded path data", () => {
    const encoded = "https://bridge.example.net:8443/team%20zone/sales_sc-1/mcp";
    const live = { ...service, endpoint_path: encoded };
    expect(publishedEndpointReference(live)).toBe(encoded);
    expect(resolveConnection(live)).toEqual({ state: "ready", code: service.code, url: encoded });
    expect(publishedEndpointReference(service)).toBe("/sales_sc-1/mcp");
    expect(publishedEndpointReference({ ...service, status: "DRAFT" })).toBeUndefined();
    expect(publishedEndpointReference({ ...service, status: "DISABLED" })).toBeUndefined();
  });

  it.each([
    "https:///bridge.example.net/sales_sc-1/mcp",
    "https://@bridge.example.net/sales_sc-1/mcp",
    "https://bridge.example.net:/sales_sc-1/mcp",
    "https://bridge.example.net:0/sales_sc-1/mcp",
    "https://bridge.example.net/zone/./sales_sc-1/mcp",
    "https://bridge.example.net/zone/%2e/sales_sc-1/mcp",
    "https://bridge.example.net/zone%/sales_sc-1/mcp",
    "http://127.1/sales_sc-1/mcp",
  ])("withholds a malformed or rewritten transport reference: %s", (endpoint_path) => {
    const live = { ...service, endpoint_path };
    expect(resolveConnection(live).state).toBe("unavailable");
    expect(publishedEndpointReference(live)).toBeUndefined();
  });
});
