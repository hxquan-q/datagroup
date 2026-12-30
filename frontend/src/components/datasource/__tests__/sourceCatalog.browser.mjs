// Run against a loopback Vite preview with node --test.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.SOURCE_CATALOG_URL);
const beforeChange = Boolean(process.env.SOURCE_CATALOG_BEFORE);
const shots = process.env.SOURCE_CATALOG_SHOTS;
const factory = {
  id: "factory_analytics",
  name: "Manufacturing analytics warehouse",
  type: "MYSQL",
  username: "synthetic-reader",
  jdbc_url: "jdbc:mysql://warehouse.local:3306/production",
  default_schema: "production",
  description: "Source of inspection and assembly measurements by production line.",
  updated_at: "2026-11-20T07:40:00Z",
  created_user_name: "Engineering",
  table_count: 8,
};
const pool = [
  factory,
  ...Array.from({ length: 11 }, (_, i) => ({
    ...factory,
    id: `warehouse_${i + 2}`,
    name:
      i === 1
        ? "This deliberately long manufacturing source name verifies overflow"
        : `QA source ${i + 2}`,
    description: i % 2 ? undefined : "Quality measurements from the pilot line.",
    type: i % 2 ? "POSTGRESQL" : "MYSQL",
    table_count: i,
  })),
];
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.SOURCE_CATALOG_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(
  t,
  { vw = 1440, h = 900, mobile = false, blank = false, failFirst = false } = {},
) {
  const context = await browser.newContext({
    viewport: { width: vw, height: h },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(14000);
  const calls = [];
  const errors = [];
  const writes = [];
  let failNext = failFirst;
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("locale", lang);
      localStorage.setItem("access_token", "synthetic");
    },
    mobile ? "zh" : "en",
  );
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const json = (data) => route.fulfill({ json: data });
    if (req.method() === "HEAD" && url.pathname === `/v1/acls/DATA_SOURCE/${factory.id}`) {
      return route.fulfill({ status: 200, contentType: "application/json" });
    }
    if (req.method() !== "GET") writes.push(url.pathname);
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester", role: "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/data-sources": {
        const q = url.searchParams.get("keyword") ?? "";
        const p = Number(url.searchParams.get("page")) || 1;
        const size = Number(url.searchParams.get("size")) || 10;
        calls.push({ q, p, size });
        await new Promise((resolve) => setTimeout(resolve, q ? 280 : 100));
        if (failNext) {
          failNext = false;
          return route.fulfill({ status: 503, json: {} });
        }
        const rows = blank
          ? []
          : pool.filter((row) =>
              [row.name, row.id].some((value) => value.toLowerCase().includes(q.toLowerCase())),
            );
        return json({
          data: rows.slice((p - 1) * size, p * size),
          total: rows.length,
          total_pages: Math.ceil(rows.length / size),
        });
      }
      default:
        return json({ data: [], total: 0, total_pages: 1 });
    }
  });
  const go = async (search = "") => {
    await page.goto(new URL("/datasources" + search, origin).href, {
      waitUntil: "domcontentloaded",
    });
    await page.locator("main").waitFor();
  };
  return {
    page,
    calls,
    errors,
    writes,
    go,
    i18n: mobile ? zh : en,
    failRefresh: () => {
      failNext = true;
    },
  };
}

async function capture(page, name) {
  if (!shots) return;
  await page.locator(".ep-loading-mask:visible").first().waitFor({ state: "hidden" });
  await page.screenshot({
    path: path.join(shots, `source-catalog-${beforeChange ? "before" : "after"}-${name}.png`),
    animations: "disabled",
  });
}

for (const config of [{ vw: 1440 }, { vw: 1024, h: 768 }, { vw: 390, h: 844, mobile: true }]) {
  test(`live datasource catalog at ${config.vw}px`, async (t) => {
    const { page, go, i18n, calls, errors, writes } = await fixture(t, config);
    await go();
    await page.getByText(factory.name, { exact: true }).first().waitFor();
    await capture(page, `${config.vw}`);
    if (beforeChange) return;
    assert.equal(
      await page.locator("main").evaluate((main) => main.scrollWidth <= main.clientWidth),
      true,
    );
    const link = page.getByRole("link", { name: factory.name, exact: true });
    assert.equal(await link.getAttribute("href"), "/datasources/factory_analytics/tables");
    assert.equal(
      await page
        .getByText(
          i18n.common.tableRange
            .replace("{first}", "1")
            .replace("{last}", "10")
            .replace("{total}", "12"),
          { exact: true },
        )
        .count(),
      1,
    );
    async function checkMenu() {
      const action = page.getByRole("button", {
        name: i18n.datasource.catalog.rowActions.replace("{name}", factory.name),
        exact: true,
      });
      await action.focus();
      await page.keyboard.press("Enter");
      await page.getByRole("menuitem", { name: i18n.common.edit }).waitFor();
      const items = await page.getByRole("menuitem").allTextContents();
      assert.equal(items.length, 4);
      await page.keyboard.press("Escape");
      await page.waitForFunction(
        (el) => el === document.activeElement,
        await action.elementHandle(),
      );
      return items;
    }
    if (config.mobile) {
      assert.equal(await page.getByRole("table").count(), 0);
      await checkMenu();
      await page.locator(".data-table-pagination").scrollIntoViewIfNeeded();
      await capture(page, "pagination-390");
    }
    if (config.vw === 1440) {
      await page.locator(".ep-pager").getByText("2", { exact: true }).click();
      await page.waitForURL(/page=2/);
      await page.getByRole("link", { name: "QA source 12", exact: true }).waitFor();
      await page.goBack();
      await link.waitFor();
      const search = page.getByRole("searchbox", { name: i18n.datasource.searchPlaceholder });
      await search.fill("nothing");
      await search.press("Enter");
      await link.waitFor({ state: "hidden" });
      await page.getByText(i18n.common.noSearchResults, { exact: true }).waitFor();
      await capture(page, "no-results-1440");
      await page.getByRole("button", { name: i18n.common.clearSearch, exact: true }).last().click();
      await link.waitFor();
      const views = page.getByRole("radiogroup", { name: i18n.common.viewToggle });
      const cards = views.getByRole("radio", { name: i18n.common.viewCards });
      const table = views.getByRole("radio", { name: i18n.common.viewTable });
      assert.ok(await table.isChecked());
      const tableItems = await checkMenu();
      await table.focus();
      await table.press("ArrowRight");
      await page.getByRole("heading", { name: factory.name }).waitFor();
      assert.ok(await cards.isChecked());
      assert.deepEqual(await checkMenu(), tableItems);
      const trigger = page.getByRole("button", {
        name: i18n.datasource.catalog.rowActions.replace("{name}", factory.name),
      });
      assert.equal(await link.getAttribute("href"), "/datasources/factory_analytics/tables");
      await trigger.click();
      await page.getByRole("menuitem", { name: i18n.common.edit }).click();
      const dialog = page.getByRole("dialog");
      await dialog.getByRole("button", { name: i18n.common.cancel, exact: true }).click();
      await page.waitForFunction(
        (el) => el === document.activeElement,
        await trigger.elementHandle(),
      );
      await cards.press("ArrowLeft");
      await page
        .getByRole("table")
        .getByRole("link", { name: factory.name, exact: true })
        .waitFor();
      assert.ok(await table.isChecked());
      assert.ok(calls.some(({ q, p }) => q === "nothing" && p === 1));
      assert.ok(calls.some(({ q, p }) => q === "" && p === 2));
    }
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

if (!beforeChange) {
  test("import steps align with file and preview surfaces at desktop widths", async (t) => {
    const { page, i18n } = await fixture(t);
    const labels = i18n.semanticPackage;
    await page.route("**/v1/semantic-packages/preview", (route) =>
      route.fulfill({
        json: {
          token: "preview",
          target: { mode: "EXISTING", name: factory.name },
          categories: [{ key: "tables", created: 1, updated: 0, unchanged: 0, skipped: 0 }],
          skipped: [],
          warnings: [],
        },
      }),
    );
    await page.goto(new URL("/datasources/import?target=" + factory.id, origin).href);
    const steps = page.getByRole("list", { name: labels.import.stepsLabel });
    async function checkEdges(title) {
      const surface = page
        .locator(".work-surface")
        .filter({ has: page.getByRole("heading", { name: title, exact: true }) });
      await surface.waitFor();
      for (const width of [1366, 1848]) {
        await page.setViewportSize({ width, height: 768 });
        const bar = await steps.boundingBox();
        const body = await surface.boundingBox();
        assert.equal(body.x, bar.x);
        assert.equal(body.width, bar.width);
      }
    }
    await checkEdges(labels.steps.file);
    await page.locator('input[type="file"]').setInputFiles({
      name: "factory.json",
      mimeType: "application/json",
      buffer: Buffer.from(
        JSON.stringify({
          format: "xiaoai.semantic-package",
          version: 1,
          data_source: { name: factory.name, type: factory.type },
        }),
      ),
    });
    await page.getByRole("button", { name: labels.actions.next, exact: true }).click();
    await page.getByRole("button", { name: labels.actions.preview, exact: true }).click();
    await checkEdges(labels.steps.preview);
    await page.setViewportSize({ width: 390, height: 844 });
    const table = page.getByRole("table", { name: labels.table.caption });
    assert.ok(
      await table.evaluate((el) => el.parentElement.scrollWidth > el.parentElement.clientWidth),
    );
    assert.ok(await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth));
  });

  test("first error, stale refresh and real empty states remain distinct", async (t) => {
    const failing = await fixture(t, { failFirst: true });
    const labels = failing.i18n.datasource.catalog;
    await failing.go();
    await failing.page.getByText(labels.loadFailed, { exact: true }).waitFor();
    await failing.page.getByRole("button", { name: labels.retry }).click();
    await failing.page.getByRole("link", { name: factory.name, exact: true }).waitFor();
    failing.failRefresh();
    await failing.page
      .getByRole("button", { name: failing.i18n.common.refresh, exact: true })
      .click();
    await failing.page.getByText(labels.stale, { exact: true }).waitFor();
    await failing.page.getByRole("link", { name: factory.name, exact: true }).waitFor();
    await failing.page.getByRole("button", { name: labels.retry }).click();
    await failing.page.getByText(labels.stale, { exact: true }).waitFor({ state: "hidden" });

    const empty = await fixture(t, { blank: true });
    await empty.go();
    await empty.page.getByText(empty.i18n.datasource.emptyList, { exact: true }).waitFor();
    assert.equal(
      await empty.page.getByText(empty.i18n.common.noSearchResults, { exact: true }).count(),
      0,
    );
    await capture(empty.page, "empty-1440");
  });
}

test("a failed refresh of an expired out-of-range page offers retry after Back", async (t) => {
  const { page, go, i18n, writes } = await fixture(t);
  const pageNumber = (n) => page.locator(".ep-pager").getByText(String(n), { exact: true });
  const first = page.getByRole("link", { name: factory.name, exact: true });
  const last = page.getByRole("link", { name: "QA source 12", exact: true });
  await go("?page=2");
  await last.waitFor();
  await pageNumber(1).click();
  await first.waitFor();
  await pageNumber(2).click();
  await last.waitFor();

  // A different operator removed the last two records while this page was open.
  let fail = false;
  await page.route("**/v1/data-sources?**", (route) => {
    if (new URL(route.request().url()).searchParams.get("page") !== "2") return route.fallback();
    if (fail) return route.fulfill({ status: 503, json: {} });
    return route.fulfill({ json: { data: [], total: 10, total_pages: 1 } });
  });
  await page.getByRole("button", { name: i18n.common.refresh, exact: true }).click();
  await first.waitFor();
  await page.goBack();
  await page.clock.setFixedTime(new Date(Date.now() + 60_000));
  fail = true;
  await page.goBack();
  await page.waitForURL(/page=2/);
  const retry = page.getByRole("button", { name: i18n.datasource.catalog.retry, exact: true });
  await retry.waitFor({ timeout: 3500 });
  fail = false;
  await retry.click();
  await first.waitFor();
  assert.equal(new URL(page.url()).searchParams.has("page"), false);
  assert.deepEqual(writes, []);
});
