// Run with node --test against a loopback Vite preview.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.MCP_DIRECTORY_ORIGIN);
const baseline = Boolean(process.env.MCP_DIRECTORY_BEFORE);
const shots = process.env.MCP_DIRECTORY_SHOTS;
const primary = {
  id: "production-qa",
  code: "production_qa",
  name: "Production quality analytics",
  status: "PUBLISHED",
  endpoint_path: "/production_qa/mcp",
  active_version_number: 4,
  tool_count: 8,
  created_user_name: "Quality engineering",
  updated_at: "2026-11-20T07:40:00Z",
  description: "Production inspection signals by station.",
  editable: true,
};
const readOnly = {
  ...primary,
  id: "supply",
  code: "supply_chain",
  name: "Supply chain reporting",
  status: "DISABLED",
  endpoint_path: "/supply_chain/mcp",
  editable: false,
};
const draft = {
  ...primary,
  id: "product-draft",
  code: "product_draft",
  name: "Product analytics drafts",
  status: "DRAFT",
  endpoint_path: "/product_draft/mcp",
  active_version_number: null,
  editable: true,
};
const longPrefix = "Manufacturing traceability and inspection for the";
const longNorth = {
  ...primary,
  id: "line-north",
  code: "manufacturing_traceability_and_inspection_north",
  name: longPrefix + " North line",
};
const longSouth = {
  ...longNorth,
  id: "line-south",
  code: "manufacturing_traceability_and_inspection_south",
  name: longPrefix + " South line",
  status: "DISABLED",
};
/** A disabled service shows its status without a version number. */
const disabledStatus = (labels) => labels.mcpService.status.disabled;
const rows = [
  primary,
  readOnly,
  draft,
  ...Array.from({ length: 9 }, (_, index) => ({
    ...primary,
    id: `station-${index}`,
    code: index === 1 ? "warehouse" : `station_${index}`,
    name:
      index === 0
        ? "A deliberately long manufacturing service name that must not overflow the table on mobile"
        : index === 1
          ? "warehouse"
          : `Production station ${index + 1}`,
    endpoint_path: `/long/synthetic/deployment/subpath/station_${index}/mcp`,
    status: index % 2 ? "PUBLISHED" : "DRAFT",
    editable: false,
  })),
];
const day = (daysAgo) => new Date(Date.now() - daysAgo * 86400000).toISOString().slice(0, 10);

let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_DIRECTORY_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(
  t,
  { vw = 1440, h = 900, mobile = false, fail = false, empty = false, longNames = false } = {},
) {
  const context = await browser.newContext({
    viewport: { width: vw, height: h },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
    permissions: ["clipboard-read", "clipboard-write"],
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const labels = mobile ? zh : en;
  const calls = [];
  const errors = [];
  const writes = [];
  const blockedConnection = [];
  const acls = [];
  const removed = new Set();
  let failNext = fail;
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("locale", lang);
      localStorage.setItem("access_token", "synthetic");
    },
    mobile ? "zh" : "en",
  );
  await page.route("**/*", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) {
      blockedConnection.push(url.pathname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const json = (data) => route.fulfill({ json: data });
    if (!["GET", "HEAD"].includes(req.method())) writes.push([req.method(), url.pathname]);
    if (req.method() === "DELETE" && url.pathname === "/v1/mcp-services/product-draft") {
      removed.add(draft.id);
      return json({ id: draft.id });
    }
    if (url.pathname === "/v1/mcp-services" && req.method() === "GET") {
      const q = url.searchParams.get("keyword") ?? "";
      const p = Number(url.searchParams.get("page")) || 1;
      const size = Number(url.searchParams.get("size")) || 10;
      const status = url.searchParams.get("status") ?? "";
      calls.push({ q, p, size, status });
      await new Promise((resolve) => setTimeout(resolve, q ? 550 : 110));
      if (failNext) {
        failNext = false;
        return route.fulfill({ status: 503, json: {} });
      }
      const found = empty
        ? []
        : (longNames ? [longNorth, longSouth, draft] : rows).filter(
            (row) =>
              !removed.has(row.id) &&
              (!status || row.status === status) &&
              [row.name, row.code, row.id].some((field) =>
                field.toLowerCase().includes(q.toLowerCase()),
              ),
          );
      return json({
        data: found.slice((p - 1) * size, p * size),
        page: p,
        size,
        total: found.length,
        total_pages: Math.ceil(found.length / size),
      });
    }
    if (longNames && url.pathname === "/v1/mcp-services/" + longNorth.id) {
      return json(longNorth);
    }
    if (longNames && url.pathname === "/v1/mcp-services/" + longSouth.id) {
      return json(longSouth);
    }
    if (url.pathname.startsWith("/v1/acls/")) {
      acls.push([req.method(), url.pathname]);
      return json([]);
    }
    if (url.pathname === "/v1/mcp-services/production-qa/stats") {
      return json({
        total_calls: 29,
        today_calls: 18,
        success_rate: 100,
        avg_duration_ms: 120,
        tool_distribution: [],
        daily_trend: [
          { date: day(2), total_calls: 11 },
          { date: day(1), total_calls: 18 },
        ],
      });
    }
    if (url.pathname.endsWith("/stats") && url.pathname.startsWith("/v1/mcp-services/")) {
      return route.fulfill({ status: 503, json: {} });
    }
    const fixed = {
      "/v1/auth/me": { id: "tester", name: "Tester", role: "ADMIN" },
      "/v1/system/config": {},
      "/v1/mcp-services/production-qa": primary,
      "/v1/mcp-services/production-qa/diff": { has_changes: false, changes: [] },
      "/v1/mcp-services/production-qa/prompts": [],
      "/v1/mcp-services/production-qa/access": {
        access_key: "fixture-service-key",
        ip_allowlist: [],
        call_timeout_seconds: null,
      },
    };
    return json(fixed[url.pathname] ?? {});
  });
  return {
    page,
    labels,
    errors,
    calls,
    writes,
    blockedConnection,
    acls,
    failNext: () => {
      failNext = true;
    },
    go: (query = "") => page.goto(new URL(`/mcp-services${query}`, origin).href),
    primaryLink: () => page.getByRole("link", { name: primary.name, exact: true }),
    menu: (service) =>
      page.getByRole("button", {
        name: labels.mcpService.directory.rowActions.replace("{name}", service.name),
        exact: true,
      }),
  };
}

async function capture(page, name) {
  if (!shots) return;
  await page.locator(".ep-loading-mask:visible").first().waitFor({ state: "hidden" });
  await page.screenshot({
    path: path.join(shots, `mcp-directory-${baseline ? "before" : "after"}-${name}.png`),
    animations: "disabled",
  });
}

for (const config of [{ vw: 1440 }, { vw: 1024, h: 768 }, { vw: 390, h: 844, mobile: true }]) {
  test(`live MCP directory at ${config.vw}px`, async (t) => {
    const { page, go, labels, errors, writes, primaryLink, menu } = await fixture(t, config);
    await go();
    await page.getByText(primary.name, { exact: true }).first().waitFor();
    await capture(page, String(config.vw));
    if (baseline) return;
    await primaryLink().waitFor();
    assert.equal(await primaryLink().getAttribute("href"), "/mcp-services/production-qa");
    assert.equal(
      await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
      true,
    );
    assert.equal(
      await page.locator("html").evaluate((el) => el.classList.contains("dark")),
      Boolean(config.mobile),
    );
    assert.equal(
      await page.getByRole("columnheader", { name: labels.common.createdBy }).count(),
      config.vw >= 1440 ? 1 : 0,
    );
    await page.getByText(disabledStatus(labels), { exact: true }).waitFor();
    const copyLabel = (name) => labels.mcpService.directory.copyEndpoint.replace("{name}", name);
    assert.equal(await page.getByRole("button", { name: copyLabel(readOnly.name) }).count(), 0);
    await page.getByRole("button", { name: copyLabel(primary.name), exact: true }).click();
    assert.equal(await page.evaluate(() => navigator.clipboard.readText()), primary.endpoint_path);
    if (config.mobile) {
      assert.equal(await page.getByRole("table").count(), 0);
      const copyCode = page.getByRole("button", {
        name: labels.common.copyNamed.replace("{name}", "warehouse"),
        exact: true,
      });
      await copyCode.waitFor();
      assert.equal(await copyCode.evaluate((button) => getComputedStyle(button).opacity), "1");
      await copyCode.click();
      assert.equal(await page.evaluate(() => navigator.clipboard.readText()), "warehouse");
      assert.equal(await page.getByText("warehouse", { exact: true }).count(), 1);
      assert.equal(await menu(primary).count(), 0);
      await page.getByRole("button", { name: labels.mcpService.directory.manageOnly }).click();
      const action = menu(primary);
      await action.waitFor();
      assert.ok((await action.boundingBox()).height >= 44);
      await action.focus();
      await page.keyboard.press("Enter");
      await page.getByRole("menuitem", { name: labels.common.delete, exact: true }).waitFor();
      assert.equal(await page.getByRole("menuitem", { name: labels.permission.button }).count(), 0);
      await page.keyboard.press("Escape");
      await page.waitForFunction(
        (el) => el === document.activeElement,
        await action.elementHandle(),
      );
      await capture(page, "manage-390");
    }
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

if (!baseline) {
  test("route restores filters and page; stale requests cannot replace current results", async (t) => {
    const { page, go, labels, calls, primaryLink } = await fixture(t);
    await go("?page=50&status=INVALID");
    await primaryLink().waitFor({ state: "hidden" });
    await page.waitForURL((url) => url.searchParams.get("page") === "2");
    await page.getByRole("link", { name: "Production station 9" }).waitFor();
    const pages = page.locator(".ep-pager");
    await pages.getByText("1", { exact: true }).click();
    await primaryLink().waitFor();
    await page.goBack();
    await page.getByRole("link", { name: "Production station 9" }).waitFor();
    assert.equal(calls[0].status, "");
    const status = page.getByRole("button", {
      name: labels.mcpService.directory.statusFilter.replace(
        "{status}",
        labels.mcpService.status.all,
      ),
    });
    await status.press("Enter");
    await page
      .getByRole("menuitemradio", { name: labels.mcpService.status.published })
      .press("Enter");
    await page.waitForURL(
      (url) => url.searchParams.get("status") === "PUBLISHED" && !url.searchParams.has("page"),
    );
    await primaryLink().waitFor();
    const search = page.getByRole("searchbox", { name: labels.mcpService.searchPlaceholder });
    await search.fill("no-service");
    await search.press("Enter");
    await page.getByRole("status", { name: labels.mcpService.directory.loading }).waitFor();
    assert.equal(await primaryLink().count(), 0);
    await search.fill("production_qa");
    await search.press("Enter");
    await primaryLink().waitFor();
    assert.deepEqual(calls.at(-1), {
      q: "production_qa",
      p: 1,
      size: 10,
      status: "PUBLISHED",
    });
    await primaryLink().press("Enter");
    await page.getByRole("region", { name: labels.mcpService.runtime.title }).waitFor();
    await page
      .getByRole("navigation", { name: labels.common.breadcrumbs })
      .getByRole("link", { name: labels.mcpService.title, exact: true })
      .click();
    await primaryLink().waitFor();
    assert.equal(await search.inputValue(), "production_qa");
    await search.fill("no-service");
    await search.press("Enter");
    await page.getByRole("heading", { name: labels.mcpService.emptySearchResult }).waitFor();
    await page.getByRole("button", { name: labels.mcpService.directory.clearFilters }).click();
    await primaryLink().waitFor();
    assert.equal(new URL(page.url()).search, "");
  });

  test("manage toggle reveals delete only and keeps the whole list; confirmed delete targets the selected service", async (t) => {
    const { page, go, labels, calls, writes, acls, primaryLink, menu, failNext } = await fixture(t);
    await go();
    await primaryLink().waitFor();
    const manage = page.getByRole("button", { name: labels.mcpService.directory.manageOnly });
    await manage.click();
    await page.waitForURL(/manage=1/);
    const readOnlyLink = page.getByRole("link", { name: readOnly.name });
    await readOnlyLink.waitFor();
    assert.equal(await readOnlyLink.count(), 1);
    assert.equal(calls.at(-1).q, "");
    await primaryLink().click();
    await page.getByRole("region", { name: labels.mcpService.runtime.title }).waitFor();
    await page
      .getByRole("navigation", { name: labels.common.breadcrumbs })
      .getByRole("link", { name: labels.mcpService.title, exact: true })
      .click();
    await page.waitForURL(/\/mcp-services\?manage=1/);
    assert.equal(await manage.getAttribute("aria-pressed"), "true");
    await menu(primary).click();
    await page.getByRole("menuitem", { name: labels.common.delete, exact: true }).waitFor();
    assert.equal(await page.getByRole("menuitem", { name: labels.permission.button }).count(), 0);
    await page.keyboard.press("Escape");
    assert.deepEqual(acls, []);
    failNext();
    await page.getByRole("button", { name: labels.common.refresh, exact: true }).click();
    await page.getByText(labels.mcpService.directory.stale, { exact: true }).waitFor();
    assert.equal(await menu(primary).count(), 0);
    await page.getByRole("button", { name: labels.mcpService.directory.retry }).click();
    await page
      .getByText(labels.mcpService.directory.stale, { exact: true })
      .waitFor({ state: "hidden" });
    await menu(draft).click();
    await page.getByRole("menuitem", { name: labels.common.delete }).click();
    const confirm = page.getByRole("alertdialog", {
      name: labels.mcpService.directory.deleteTitle,
    });
    await confirm.getByRole("button", { name: labels.common.cancel }).click();
    assert.deepEqual(writes, []);
    await menu(draft).click();
    await page.getByRole("menuitem", { name: labels.common.delete }).click();
    await confirm.getByRole("button", { name: labels.common.delete }).click();
    await page.getByRole("link", { name: draft.name }).waitFor({ state: "hidden" });
    assert.deepEqual(writes, [["DELETE", "/v1/mcp-services/product-draft"]]);
  });

  test("initial failure, true empty, and real card usage are distinct", async (t) => {
    const failed = await fixture(t, { fail: true });
    await failed.go();
    await failed.page.getByRole("heading", { name: en.mcpService.directory.loadFailed }).waitFor();
    await failed.page.getByRole("button", { name: en.mcpService.directory.retry }).click();
    await failed.primaryLink().waitFor();
    await failed.page.getByRole("radio", { name: en.common.viewCards }).click();
    const card = failed.page.getByRole("article").filter({ has: failed.primaryLink() });
    await card.getByText("29", { exact: true }).waitFor();
    const trend = card.getByRole("button", { name: new RegExp(primary.name) });
    await trend.press("Enter");
    const calls = failed.page.getByRole("columnheader", { name: en.mcpService.cardTrendCalls });
    await calls.waitFor();
    await failed.page.keyboard.press("Escape");
    await calls.waitFor({ state: "hidden" });
    assert.equal(await trend.evaluate((el) => el === document.activeElement), true);
    await failed.page.getByText(en.mcpService.directory.usageUnavailable).first().waitFor();
    await capture(failed.page, "cards-1440");
    const empty = await fixture(t, { empty: true });
    await empty.go();
    await empty.page.getByRole("heading", { name: en.mcpService.emptyList }).waitFor();
    assert.equal(
      await empty.page.getByText(en.mcpService.emptySearchResult, { exact: true }).count(),
      0,
    );
    assert.deepEqual(failed.writes, []);
    assert.deepEqual(failed.errors, []);
  });
}

if (!baseline) {
  for (const config of [{ vw: 1440 }, { vw: 390, h: 640, mobile: true }]) {
    test(`identifies long names with the existing filters at ${config.vw}px`, async (t) => {
      const { page, go, labels, calls, writes, blockedConnection, errors, menu, failNext } =
        await fixture(t, {
          ...config,
          longNames: true,
        });
      await go("?manage=1&size=20");
      const nameLink = (service) => page.getByRole("link", { name: service.name, exact: true });
      await nameLink(longNorth).waitFor();
      const identity = (service) =>
        nameLink(service).evaluate((el) => {
          const style = getComputedStyle(el);
          return {
            width: el.clientWidth,
            overflow: el.scrollWidth - el.clientWidth,
            wrap: style.whiteSpace,
            lineHeight: parseFloat(style.lineHeight),
            height: el.clientHeight,
            right: el.getBoundingClientRect().right,
            title: el.getAttribute("title"),
          };
        });
      const north = await identity(longNorth);
      const south = await identity(longSouth);
      await capture(
        page,
        "short-" + config.vw + (process.env.MCP_DIRECTORY_SHORT_BEFORE ? "-before" : ""),
      );
      if (process.env.MCP_DIRECTORY_SHORT_BEFORE) {
        assert.equal(north.wrap, "nowrap");
        assert.ok(north.overflow > 100);
        assert.ok(south.overflow > 100);
        console.log("Short-screen old identity:", north, south);
      } else {
        for (const metrics of [north, south]) {
          assert.equal(metrics.wrap, "normal");
          assert.ok(metrics.height >= metrics.lineHeight * 1.9);
          assert.ok(metrics.overflow <= 1);
        }
        for (const service of [longNorth, longSouth]) {
          const code = page.getByText(service.code, { exact: true });
          assert.ok(await code.evaluate((el) => el.scrollWidth <= el.clientWidth + 1));
        }
      }
      assert.ok(await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth));
      await page.getByText(labels.mcpService.status.draft, { exact: true }).waitFor();
      await page.getByText(disabledStatus(labels), { exact: true }).waitFor();
      await page.getByText(labels.mcpService.status.published, { exact: true }).waitFor();
      const search = page.getByRole("searchbox", { name: labels.mcpService.searchPlaceholder });
      await search.fill(longPrefix);
      await search.press("Enter");
      await page.waitForURL((url) => url.searchParams.get("q") === longPrefix);
      await nameLink(longNorth).waitFor();
      const statusFilter = page.getByRole("button", {
        name: labels.mcpService.directory.statusFilter.replace(
          "{status}",
          labels.mcpService.status.all,
        ),
        exact: true,
      });
      await statusFilter.press("Enter");
      await page
        .getByRole("menuitemradio", { name: labels.mcpService.status.disabled })
        .press("Enter");
      await nameLink(longSouth).waitFor();
      const selected = menu(longSouth);
      await selected.press("Enter");
      await page.getByRole("menuitem", { name: labels.common.delete, exact: true }).waitFor();
      await page.keyboard.press("Escape");
      if (!process.env.MCP_DIRECTORY_SHORT_BEFORE) {
        await selected.press("Enter");
        const items = page.getByRole("menuitem");
        assert.deepEqual(
          await items.allTextContents().then((text) => text.map((label) => label.trim())),
          [labels.common.delete],
        );
        await page.keyboard.press("Escape");
      }
      await page.waitForFunction(
        (el) => el === document.activeElement,
        await selected.elementHandle(),
      );
      failNext();
      await page.getByRole("button", { name: labels.common.refresh, exact: true }).press("Enter");
      await page.getByText(labels.mcpService.directory.stale, { exact: true }).waitFor();
      const callsBeforeRetry = calls.length;
      assert.equal(await menu(longSouth).count(), 0);
      await page.getByRole("button", { name: labels.mcpService.directory.retry }).press("Enter");
      await selected.waitFor();
      assert.equal(calls.length, callsBeforeRetry + 1);
      await nameLink(longSouth).press("Enter");
      const isDetail = (url) => url.pathname === "/mcp-services/" + longSouth.id;
      await page.waitForURL(isDetail);
      await page.goBack();
      await nameLink(longSouth).waitFor();
      const restored = new URL(page.url()).searchParams;
      assert.equal(restored.get("q"), longPrefix);
      assert.equal(restored.get("status"), "DISABLED");
      assert.equal(restored.get("size"), "20");
      assert.equal(restored.get("manage"), "1");
      assert.equal(await search.inputValue(), longPrefix);
      assert.equal(await nameLink(longNorth).count(), 0);
      if (!process.env.MCP_DIRECTORY_SHORT_BEFORE) {
        await page
          .getByRole("radio", { name: labels.common.viewCards, exact: true })
          .press("Enter");
        const card = page.getByRole("article").filter({ has: nameLink(longSouth) });
        await card.waitFor();
        await menu(longSouth).waitFor();
        const cardIdentity = await identity(longSouth);
        assert.ok(cardIdentity.height >= cardIdentity.lineHeight * 1.9);
        assert.equal(cardIdentity.wrap, "normal");
        assert.ok(cardIdentity.overflow <= 1);
        assert.ok(
          await card
            .getByText(longSouth.code, { exact: true })
            .evaluate((el) => el.scrollWidth <= el.clientWidth + 1),
        );
        await capture(page, "short-cards-" + config.vw);
      }
      assert.deepEqual(writes, []);
      assert.deepEqual(blockedConnection, []);
      assert.deepEqual(errors, []);
    });
  }
}
