import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.MCP_FILTER_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const beforeFilters = process.env.MCP_TOOL_FILTER_BEFORE === "1";
const shots = process.env.MCP_FILTER_SHOTS;
const servicePath = "/mcp-services/qa-filters";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_FILTER_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

const makeTool = (id, tool_type, name, description, enabled, title) => ({
  id,
  tool_type,
  name,
  description,
  enabled,
  title,
  config: null,
});
const inventory = makeTool(
  "LIST_TABLES",
  "LIST_TABLES",
  "list_tables_and_terms",
  "Fixture catalog",
  true,
);
const inactive = makeTool(
  "INSPECT_METRIC",
  "INSPECT_METRIC",
  "inspect_metric",
  "Fixture metrics",
  false,
);
const report = makeTool(
  "custom-1",
  "PARAMETERIZED_SQL",
  "read_fixture_inventory",
  "Fixture custom data",
  true,
  "Warehouse inventory view",
);
const paused = makeTool(
  "custom-2",
  "PARAMETERIZED_SQL",
  "read_fixture_old_notes",
  "Fixture notes",
  false,
  "Legacy warehouse notes",
);
const tools = { prebuilt: [inventory, inactive], custom: [report, paused] };

async function setup(t, mobile, query = "") {
  const context = await browser.newContext({
    viewport: { width: mobile ? 390 : 1440, height: 900 },
    colorScheme: mobile ? "dark" : "light",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const locale = mobile ? zh : en;
  const events = { catalogReads: 0, protocol: [], writes: [], external: [], errors: [] };
  page.on("pageerror", (error) => events.errors.push(error.message));
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("access_token", "browser-fixture");
      localStorage.setItem("locale", lang);
    },
    mobile ? "zh" : "en",
  );
  await context.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) {
      events.external.push(url.hostname);
      return route.abort();
    }
    if (url.pathname.endsWith("/mcp")) {
      events.protocol.push(request.method());
      return route.abort();
    }
    if (!["GET", "HEAD"].includes(request.method())) {
      events.writes.push(url.pathname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const base = "/v1" + servicePath;
    if (url.pathname === base + "/tools") {
      events.catalogReads++;
      return route.fulfill({ json: tools });
    }
    const rows = {
      "/v1/auth/me": { id: "tester", name: "Tester", role: "ADMIN" },
      "/v1/system/config": {},
      "/v1/assistant/access": { admin: false },
      [base]: {
        id: "qa-filters",
        name: "Fixture drafts",
        code: "fixture_filter",
        status: "PUBLISHED",
        active_version_number: 4,
        tool_count: 4,
        endpoint_path: "/fixture_filter/mcp",
      },
      [base + "/diff"]: {
        has_changes: true,
        changes: [{ object_type: "TOOL", object_name: "list_tasks", action: "MODIFIED" }],
      },
      [base + "/prompts"]: [],
      [base + "/data-scope"]: { items: [], resolved_data_sources: [] },
    };
    return route.fulfill({ json: rows[url.pathname] ?? {} });
  });
  await page.goto(new URL(servicePath + "/tools" + query, origin).href);
  return { page, locale, events };
}

for (const mobile of [false, true]) {
  const wide = mobile ? 390 : 1440;
  test(
    "search uses real business and technical draft names across categories at " + wide,
    async (t) => {
      const { page, locale, events } = await setup(t, mobile, "?tool_q=inspect_metric&page=3");
      const labels = locale.mcpService.tool;
      const card = (tool) =>
        page.locator(".console-card").filter({ has: page.getByText(tool.name, { exact: true }) });
      const search = page.getByPlaceholder(labels.searchPlaceholder);
      await card(inactive).waitFor();
      if (beforeFilters) {
        assert.equal(await search.count(), 0);
        assert.equal(await card(inventory).count(), 1);
      } else {
        assert.equal(await search.inputValue(), inactive.name);
        assert.equal(await card(inventory).count(), 0);
        await search.fill("  " + labels.type.LIST_TABLES + "  ");
        await card(inventory).waitFor();
        assert.equal(await card(inactive).count(), 0);
      }
      if (shots)
        await page.screenshot({
          path: path.join(
            shots,
            "mcp-draft-search-" + (beforeFilters ? "before-" : "after-") + wide + ".png",
          ),
        });
      await page.getByRole("tab", { name: labels.customTitle }).press("Enter");
      await search.fill(report.title);
      await card(report).waitFor();
      assert.equal(await card(paused).count(), 0);
      await search.fill(report.name.toUpperCase());
      await card(report).waitFor();
      if (!beforeFilters) {
        await page.getByRole("tab", { name: labels.prebuiltTitle }).press("Enter");
        await page.getByText(labels.emptySearch, { exact: true }).waitFor();
        assert.equal(await search.inputValue(), report.name.toUpperCase());
        assert.equal(new URL(page.url()).searchParams.get("page"), "3");
      }
      assert.equal(
        await page.locator("main").evaluate((node) => node.scrollWidth <= node.clientWidth),
        true,
      );
      assert.deepEqual(events, {
        catalogReads: 1,
        protocol: [],
        writes: [],
        external: [],
        errors: [],
      });
    },
  );
}

for (const mobile of [false, true]) {
  test(
    "draft status and empty filters reset together without losing focus at " +
      (mobile ? 390 : 1440),
    { skip: beforeFilters },
    async (t) => {
      const { page, locale, events } = await setup(t, mobile, "?tool_state=disabled&page=3");
      const labels = locale.mcpService.tool;
      const filters = labels.filters;
      const card = (tool) =>
        page.locator(".console-card").filter({ has: page.getByText(tool.name, { exact: true }) });
      await card(inactive).waitFor();
      assert.equal(await card(inventory).count(), 0);
      assert.equal(
        await page.getByRole("combobox", { name: filters.activation }).innerText(),
        filters.disabled,
      );
      await page.getByRole("tab", { name: labels.customTitle }).press("Enter");
      await card(paused).waitFor();
      assert.equal(await card(report).count(), 0);

      const state = page.getByRole("combobox", { name: filters.activation });
      await state.press("Enter");
      await page.getByRole("option", { name: filters.enabled }).click();
      await card(report).waitFor();
      assert.equal(await card(paused).count(), 0);
      const search = page.getByRole("searchbox", { name: filters.search });
      await search.fill("discarded-filter-fixture");
      await page.getByText(labels.emptySearch, { exact: true }).waitFor();
      const clear = page.getByRole("button", { name: filters.clear });
      if (mobile) assert.ok((await clear.boundingBox()).height >= 40);
      if (shots)
        await page.screenshot({
          path: path.join(shots, "mcp-draft-filter-empty-" + (mobile ? 390 : 1440) + ".png"),
        });
      await clear.press("Enter");
      await card(report).waitFor();
      await card(paused).waitFor();
      assert.equal(await search.inputValue(), "");
      assert.ok(await search.evaluate((element) => element === document.activeElement));
      await page.waitForURL(
        (url) => !url.searchParams.has("tool_q") && !url.searchParams.has("tool_state"),
      );
      const url = new URL(page.url());
      assert.equal(url.searchParams.get("kind"), "custom");
      assert.equal(url.searchParams.get("page"), "3");
      assert.equal(
        await page.locator("main").evaluate((node) => node.scrollWidth <= node.clientWidth),
        true,
      );
      assert.deepEqual(events, {
        catalogReads: 1,
        protocol: [],
        writes: [],
        external: [],
        errors: [],
      });
    },
  );
}
