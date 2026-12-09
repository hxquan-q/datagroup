import { describe, expect, it } from "vitest";
import {
  clients,
  clientConfig,
  publishedEndpointReference,
  resolveConnection,
} from "../clientConnection";

const service = { status: "PUBLISHED", code: "sales_sc-1", endpoint_path: "/sales_sc-1/mcp" };
const absolute = "https://bridge.example.net/team/sales_sc-1/mcp";
const published = resolveConnection({ ...service, endpoint_path: absolute });

describe("external MCP onboarding", () => {
  it("preserves a reverse-proxy prefix and exports a Codex env reference, not a key", () => {
    expect(clientConfig(published, "codex")).toBe(
      [
        "[mcp_servers.sales_sc-1]",
        'url = "https://bridge.example.net/team/sales_sc-1/mcp"',
        'bearer_token_env_var = "DATAGROUP_MCP_API_KEY"',
      ].join("\n"),
    );
  });

  it("exports a Claude Code project config with HTTP transport and deferred header expansion", () => {
    expect(JSON.parse(clientConfig(published, "claude"))).toEqual({
      mcpServers: {
        "sales_sc-1": {
          type: "http",
          url: absolute,
          headers: { Authorization: "Bearer ${DATAGROUP_MCP_API_KEY}" },
        },
      },
    });
  });

  it.each(["DRAFT", "DISABLED", "UNKNOWN"])("withholds all snippets in %s", (status) => {
    const connection = resolveConnection({ ...service, status, endpoint_path: absolute });
    expect(connection.state).not.toBe("ready");
    for (const client of clients) expect(clientConfig(connection, client.key)).toBe("");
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
    "http://remote.example.net",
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
    "http://bridge.example.net/sales_sc-1/mcp",
  ])("does not turn an invalid endpoint into a credential-bearing snippet: %s", (endpoint_path) => {
    const connection = resolveConnection(
      { ...service, endpoint_path },
      "https://bridge.example.net",
    );
    expect(connection.state).toBe("unavailable");
    expect(clientConfig(connection, "claude")).toBe("");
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
