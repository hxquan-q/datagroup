import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import zh from "../../../locales/zh.ts";
import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin();
const service = {
  id: "warehouse",
  name: "仓储问数",
  code: "warehouse_ops",
  status: "PUBLISHED",
  endpoint_path: "/legacy-service/mcp",
  access_key: "fixture-service-key",
};
const endpoint = "https://mcp.example.test/warehouse_ops/personal/mcp";
const topics = [
  {
    id: "topic-one",
    name: "库存",
    data_source_name: "生产备份库",
    grant_sources: ["ALL_USERS", "GROUP"],
  },
  { id: "topic-two", name: "库存", data_source_name: "仓储库", grant_sources: ["USER"] },
];
const connection = {
  id: "codex-desktop",
  client_name: "Codex Desktop",
  created_at: "2026-12-29T04:22:00Z",
};
const directoryPath = "/mcp-services";
const personalPath = directoryPath + "/warehouse/personal";
const listApi = "/v1/mcp-services";
const personalApi = "/v1" + personalPath;
const connectionApi = personalApi + "/connections/codex-desktop";
const labels = zh.mcpService;
const personal = labels.personal;
const codexConfig = [
  "[mcp_servers.warehouse_ops]",
  'url = "https://mcp.example.test/warehouse_ops/personal/mcp"',
  "",
  "[mcp_servers.warehouse_ops.oauth]",
  'client_id = "xiaoai-codex-warehouse_ops"',
  "callback_port = 43127",
  'callback_url = "http://127.0.0.1:43127/callback"',
].join("\n");
const cursorServer = {
  url: endpoint,
  auth: { CLIENT_ID: "xiaoai-cursor-warehouse_ops" },
};

let browser;
before(async () => {
  browser = await chromium.launch();
});
after(() => browser?.close());

async function fixture(t, { endpointUrl = endpoint } = {}) {
  const context = await browser.newContext({
    viewport: { width: 1366, height: 768 },
    permissions: ["clipboard-read", "clipboard-write"],
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const state = { granted: true, connections: [] };
  const catalogRequests = [];
  const revoked = [];
  const forbidden = [];
  const consoleErrors = [];
  page.on("pageerror", (error) => consoleErrors.push(error.message));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "fixture-employee");
    localStorage.setItem("locale", "zh");
  });
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return route.abort();
    const path = url.pathname;
    const method = request.method();
    const json = (data, status = 200) => route.fulfill({ status, json: data });
    const pageOf = (data) => ({ data, total: data.length, page: 1, size: 10 });
    if (path === "/v1/auth/me") return json({ id: "employee", name: "Employee", role: "USER" });
    if (path === "/v1/system/config") return json({});
    if (path === listApi && method === "GET") {
      const status = url.searchParams.get("status");
      const keyword = url.searchParams.get("keyword");
      catalogRequests.push({ status, keyword });
      const matched = !keyword || [service.name, service.code].includes(keyword);
      return json(
        pageOf(
          state.granted && matched
            ? [
                service,
                { ...service, id: "draft", name: "草稿服务", status: "DRAFT" },
                { ...service, id: "disabled", name: "停用服务", status: "DISABLED" },
              ]
            : [],
        ),
      );
    }
    if (path === personalApi && method === "GET") {
      if (!state.granted) return json({}, 403);
      return json({
        id: service.id,
        name: service.name,
        code: service.code,
        status: service.status,
        topics,
        endpoint_url: endpointUrl,
        connections: state.connections,
      });
    }
    if (path === connectionApi && method === "DELETE") {
      revoked.push(path);
      state.connections = state.connections.filter((item) => item.id !== connection.id);
      return route.fulfill({ status: 204 });
    }
    if (
      path.startsWith(listApi) ||
      path.startsWith("/v1/acls/") ||
      path.startsWith("/v1/data-sources") ||
      path === service.endpoint_path
    ) {
      forbidden.push(`${method} ${path}`);
      return json({}, 403);
    }
    if (path.startsWith("/v1/")) return json(pageOf([]));
    return route.continue();
  });
  return {
    page,
    state,
    catalogRequests,
    revoked,
    forbidden,
    consoleErrors,
    go: (path) => page.goto(new URL(path, origin).href),
  };
}

async function copy(page, label) {
  const button = page.getByRole("button", { name: label, exact: true });
  await button.click();
  await button.and(page.locator('[data-copied="true"]')).waitFor();
  return page.evaluate(() => navigator.clipboard.readText());
}

test("employees find published services, copy OAuth setup and revoke clients", async (t) => {
  const { page, state, catalogRequests, revoked, forbidden, consoleErrors, go } = await fixture(t);
  await go(directoryPath + "?status=DRAFT&manage=1");
  const nav = page.locator(".app-sidebar").getByRole("link", { name: labels.title, exact: true });
  await nav.and(page.locator('[aria-current="page"]')).waitFor();
  assert.equal(await nav.getAttribute("aria-current"), "page");
  const serviceLink = page.getByRole("link", { name: service.name, exact: true });
  await serviceLink.waitFor();
  assert.equal(await page.getByText("草稿服务", { exact: true }).count(), 0);
  assert.equal(await page.getByText("停用服务", { exact: true }).count(), 0);
  assert.equal(await page.getByText(service.endpoint_path, { exact: true }).count(), 0);
  assert.equal(await page.getByRole("button", { name: labels.createButton }).count(), 0);
  const search = page.getByPlaceholder(personal.search);
  await search.fill(service.code);
  await search.press("Enter");
  await page.waitForURL(/q=warehouse_ops/);
  await serviceLink.click();
  const sections = page.getByRole("navigation", { name: personal.sections });
  const topicsTab = sections.getByRole("link", { name: personal.topics });
  await topicsTab.waitFor();
  assert.equal(await topicsTab.getAttribute("aria-current"), "page");
  assert.equal(await sections.getByRole("link").count(), 2);
  const backup = page.getByRole("row").filter({ hasText: "生产备份库" });
  await backup.getByText("库存", { exact: true }).waitFor();
  await backup.getByText(personal.grantSources.ALL_USERS, { exact: true }).waitFor();
  await backup.getByText(personal.grantSources.GROUP, { exact: true }).waitFor();
  await page
    .getByRole("row")
    .filter({ hasText: "仓储库" })
    .getByText(personal.grantSources.USER, { exact: true })
    .waitFor();

  await sections.getByRole("link", { name: labels.tab.connect }).click();
  await page.getByText(personal.noConnections, { exact: true }).waitFor();
  assert.equal(await copy(page, personal.copyEndpoint), endpoint);
  assert.equal(await copy(page, labels.accessConfig.copyConfig), codexConfig);
  assert.equal(await copy(page, labels.accessConfig.copyCommand), "codex mcp login warehouse_ops");

  await page.getByRole("tab", { name: "Cursor", exact: true }).click();
  const cursorConfig = await copy(page, labels.accessConfig.copyConfig);
  assert.deepEqual(JSON.parse(cursorConfig), { mcpServers: { warehouse_ops: cursorServer } });
  const install = new URL(
    await page.getByRole("link", { name: personal.openCursor, exact: true }).getAttribute("href"),
  );
  assert.equal(
    install.protocol + "//" + install.host + install.pathname,
    "cursor://anysphere.cursor-deeplink/mcp/install",
  );
  assert.equal(install.searchParams.get("name"), service.code);
  assert.deepEqual(
    JSON.parse(Buffer.from(install.searchParams.get("config"), "base64").toString()),
    cursorServer,
  );
  await page.getByText(personal.cursorAuthorize, { exact: true }).waitFor();
  assert.equal(await page.getByText(service.access_key, { exact: true }).count(), 0);

  state.connections = [connection];
  await page.getByRole("button", { name: personal.refreshConnections }).click();
  const revoke = page.getByRole("button", {
    name: personal.revokeTitle.replace("{client}", connection.client_name),
  });
  await revoke.click();
  const confirm = page.getByRole("alertdialog");
  await confirm.getByRole("button", { name: zh.common.cancel }).click();
  assert.deepEqual(revoked, []);
  await revoke.click();
  await confirm.getByRole("button", { name: personal.revoke, exact: true }).click();
  await page.getByText(personal.noConnections, { exact: true }).waitFor();
  assert.deepEqual(revoked, [connectionApi]);
  assert.ok(catalogRequests.some((request) => request.keyword === service.code));
  assert.ok(catalogRequests.every((request) => request.status === "PUBLISHED"));
  assert.deepEqual(forbidden, []);
  assert.deepEqual(consoleErrors, []);
});

test("unavailable HTTPS, lost grants and management routes block employee access", async (t) => {
  const { page, state, forbidden, consoleErrors, go } = await fixture(t, { endpointUrl: null });
  await go(directoryPath);
  await page.getByRole("link", { name: labels.tab.connect, exact: true }).click();
  await page.waitForURL(/\/warehouse\/personal\?tab=connect$/);
  await page.getByText(personal.httpsUnavailable, { exact: true }).waitFor();
  assert.equal(await page.getByRole("tab", { name: "Codex" }).count(), 0);
  assert.equal(await page.getByRole("button", { name: personal.copyEndpoint }).count(), 0);
  assert.equal(await page.getByRole("button", { name: labels.accessConfig.copyConfig }).count(), 0);
  assert.equal(await page.getByRole("link", { name: personal.openCursor }).count(), 0);

  state.granted = false;
  await page.getByRole("button", { name: personal.refreshConnections }).click();
  await page.getByText(personal.unavailable, { exact: true }).waitFor();
  assert.equal(await page.getByRole("navigation", { name: personal.sections }).count(), 0);
  await page.getByRole("link", { name: labels.accessConfig.backToServices }).click();
  await page.getByText(personal.emptyDirectory, { exact: true }).waitFor();
  await page.getByText(personal.emptyDirectoryHint, { exact: true }).waitFor();
  assert.equal(await page.getByRole("link", { name: service.name, exact: true }).count(), 0);

  const managementRoutes = [
    "/mcp-services/warehouse/connect",
    "/mcp-services/warehouse/tools/tool-one",
  ];
  for (const path of managementRoutes) {
    await go(path);
    await page.waitForURL(new URL("/", origin).href);
  }
  assert.deepEqual(forbidden, []);
  assert.deepEqual(consoleErrors, []);
});
