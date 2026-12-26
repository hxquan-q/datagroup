import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.MCP_RELEASE_NAV_ORIGIN || "http://127.0.0.1:5254");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const beforeChanges = process.env.MCP_RELEASE_NAV_BEFORE === "1";
const directory = "/mcp-services";
const overviewId = "traceability-fixture";
const overviewPath = directory + "/" + overviewId;
const prefix = "Manufacturing traceability and inspection for the ";
const serviceName = prefix + "North line";

let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_RELEASE_NAV_CHROMIUM });
});
after(() => browser?.close());

function parameters(url) {
  return Object.fromEntries(new URL(url).searchParams);
}

function expectedQuery(status) {
  return { q: "traceability", status, page: "2", size: "20" };
}

async function fixture(t, mobile) {
  const context = await browser.newContext({
    viewport: { width: mobile ? 390 : 1440, height: mobile ? 640 : 900 },
    colorScheme: mobile ? "dark" : "light",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const lang = mobile ? zh : en;
  const log = { catalog: [], prohibited: [], errors: [] };
  const model = {
    id: overviewId,
    code: "fixture_traceability_and_inspection_north",
    name: serviceName,
    status: "PUBLISHED",
    active_version_number: 4,
    endpoint_path: "/fixture_traceability_and_inspection_north/mcp",
    tool_count: 2,
  };
  page.on("pageerror", (e) => log.errors.push(e.message));
  await context.addInitScript(
    (locale) => {
      localStorage.setItem("locale", locale);
      localStorage.setItem("access_token", "synthetic-ui-fixture");
    },
    mobile ? "zh" : "en",
  );
  await context.route("**/*", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    if (
      url.origin !== origin.origin ||
      url.pathname.endsWith("/mcp") ||
      url.pathname.includes("api-keys") ||
      !["GET", "HEAD"].includes(req.method())
    ) {
      log.prohibited.push(req.method() + " " + url.pathname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const api = "/v1" + overviewPath;
    const routes = {
      "/v1/auth/me": { id: "viewer", name: "Fixture viewer", admin: false, role: "ADMIN" },
      "/v1/assistant/capabilities": { mcp_enabled: false, models: [] },
      "/v1/system/config": {},
      [api]: model,
      [api + "/prompts"]: [],
      [api + "/playground/sessions"]: [],
      [api + "/snapshots"]: [],
      [api + "/diff"]: {
        has_changes: true,
        changes: [
          { object_type: "BASIC_INFO", object_name: "Fixture service", action: "MODIFIED" },
        ],
      },
      [api + "/data-scope"]: { items: [], resolved_data_sources: [] },
      [api + "/publish-check"]: {
        blockers: [{ code: "SCOPE_EMPTY", resource_id: overviewId, message: "No data scope" }],
        warnings: [
          { code: "WRITE_TOOLS_ENABLED", resource_id: overviewId, message: "Write tools enabled" },
        ],
      },
      [api + "/tools"]: { prebuilt: [{ enabled: true, tool_type: "UPSERT_TERM" }], custom: [] },
      [api + "/stats"]: {
        total_calls: 0,
        today_calls: 0,
        success_rate: 100,
        avg_duration_ms: 0,
        daily_trend: [],
        tool_distribution: [],
      },
      [api + "/access"]: {
        access_key: "fixture-key",
        ip_allowlist: [],
        call_timeout_seconds: null,
      },
    };
    const json = (data) => route.fulfill({ json: data });
    const relative = url.pathname.slice("/v1".length);
    if (relative === directory) {
      const q = url.searchParams.get("keyword");
      const state = url.searchParams.get("status");
      const edit = url.searchParams.get("editable");
      const page = Number(url.searchParams.get("page")) || 1;
      const size = Number(url.searchParams.get("size")) || 10;
      log.catalog.push({ q, state, edit, page, size });
      const padding = Array.from({ length: 20 }, (_, i) => ({
        ...model,
        id: "qa-padding-" + i,
        name: i === 0 && !q ? serviceName : prefix + (i + 1),
      }));
      const south = { ...model, id: "traceability-south", name: prefix + "South line" };
      const services = [...padding, model, south].filter(
        (row) =>
          (!q || row.name.toLowerCase().includes(q.toLowerCase())) &&
          (!state || row.status === state),
      );
      return json({
        data: services.slice((page - 1) * size, page * size),
        total: services.length,
        page,
        size,
      });
    }
    return json(routes[url.pathname] ?? {});
  });
  return { page, lang, log };
}

function assertReadOnly(log) {
  assert.deepEqual(log.prohibited, []);
  assert.deepEqual(log.errors, []);
}

for (const mobile of [false, true]) {
  test("release links preserve catalog context at " + (mobile ? "390px" : "1440px"), async (t) => {
    const { page, lang, log } = await fixture(t, mobile);
    const mcp = lang.mcpService;
    const query = expectedQuery("PUBLISHED");
    await page.goto(new URL(directory + "?" + new URLSearchParams(query), origin).href);
    const result = page.getByText(serviceName, { exact: true });
    await result.click();
    await page.waitForURL((url) => url.pathname === overviewPath);
    assert.deepEqual(parameters(page.url()), query);

    const sections = page.getByRole("navigation", { name: mcp.sectionsLabel });
    if (mobile && !beforeChanges) {
      await sections.getByRole("button").press("Enter");
      await page
        .getByRole("dialog")
        .getByRole("link", { name: mcp.tab.version, exact: true })
        .press("Enter");
    } else {
      await sections.getByRole("link", { name: mcp.tab.version, exact: true }).press("Enter");
    }
    await page.waitForURL((url) => url.pathname === overviewPath + "/version");
    assert.deepEqual(parameters(page.url()), query);
    for (const [label, suffix] of [
      ["Fixture service", "/basic"],
      [mcp.release.fix, "/scope"],
      [mcp.release.fix, "/tools"],
      [mcp.release.clientConfig, "/connect"],
    ]) {
      const link = page
        .getByRole("link", { name: label, exact: true })
        .and(
          page.locator(`a[href="${overviewPath + suffix}"], a[href^="${overviewPath + suffix}?"]`),
        );
      await link.waitFor();
      const href = new URL(await link.getAttribute("href"), origin);
      assert.equal(href.pathname, overviewPath + suffix);
      assert.deepEqual(parameters(href.href), beforeChanges ? {} : query);
    }

    await page.getByRole("link", { name: mcp.release.clientConfig, exact: true }).press("Enter");
    await page.waitForURL((url) => url.pathname === overviewPath + "/connect");
    assert.deepEqual(parameters(page.url()), beforeChanges ? {} : query);
    await page
      .getByRole("navigation", { name: lang.common.breadcrumbs })
      .getByRole("link", { name: mcp.title, exact: true })
      .press("Enter");
    await page.waitForURL((url) => url.pathname === directory);
    await result.waitFor();
    assert.deepEqual(parameters(page.url()), beforeChanges ? {} : query);
    assert.deepEqual(log.catalog.at(-1), {
      q: beforeChanges ? null : "traceability",
      state: beforeChanges ? null : "PUBLISHED",
      edit: null,
      page: beforeChanges ? 1 : 2,
      size: beforeChanges ? 10 : 20,
    });
    assertReadOnly(log);
  });
}
