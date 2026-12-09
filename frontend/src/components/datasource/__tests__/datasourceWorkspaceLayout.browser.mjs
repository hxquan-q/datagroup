// Run against a loopback Vite preview with node --test.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.DS_WORKSPACE_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const beforeFix = Boolean(process.env.DS_WORKSPACE_BEFORE);
const shots = process.env.DS_WORKSPACE_SHOTS;
const datasource = {
  id: "factory-warehouse-metadata-production-replica",
  name: "Manufacturing and quality operations warehouse",
  type: "POSTGRESQL",
  default_schema: "manufacturing_quality_traceability",
};
const table = {
  id: "measurements",
  name: "warehouse_inspections",
  datasource_id: datasource.id,
  schema: datasource.default_schema,
  description: "Inspection measurements used for quality reporting.",
};
const root = `/v1/data-sources/${datasource.id}`;
const paged = (data = []) => ({ data, total: data.length, total_pages: 1 });
const query = "?q=warehouse&page=2&size=10";
let browser;

before(async () => {
  browser = await chromium.launch({ executablePath: process.env.DS_WORKSPACE_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function workbench(t, width, { empty = false, locale = width === 390 ? "zh" : "en" } = {}) {
  const context = await browser.newContext({
    viewport: { width, height: width === 390 ? 650 : 800 },
    colorScheme: width === 390 ? "dark" : "light",
    reducedMotion: "reduce",
    hasTouch: width === 390,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  await page.addInitScript((locale) => {
    localStorage.setItem("access_token", "synthetic");
    localStorage.setItem("locale", locale);
  }, locale);
  const writes = [];
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  page.on("console", (message) => {
    if (message.type() === "error" && !message.text().includes("Failed to load resource")) {
      errors.push(message.text());
    }
  });
  await page.route("**/*", (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    if (!["GET", "HEAD"].includes(request.method())) {
      writes.push([request.method(), url.pathname]);
      return route.abort();
    }
    const json = (data) => route.fulfill({ json: data });
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester" });
      case "/v1/system/config":
        return json({});
      case "/v1/data-sources":
        return json(paged([datasource]));
      case root:
        return json(datasource);
      case `${root}/tables`:
        return json(paged(empty ? [] : [table]));
      case `${root}/tables/${table.id}/columns`:
        return json(paged([{ id: "station", name: "station_id", column_type: "text" }]));
      case `${root}/schemas`:
        return json([datasource.default_schema]);
      case `${root}/metadata-sync-logs`:
        return json(paged());
      default:
        return route.fulfill({ status: 404, json: {} });
    }
  });
  const open = () =>
    page.goto(new URL(`/datasources/${datasource.id}/tables${query}`, origin).href);
  const capture = async (name) => {
    if (shots) {
      await page.screenshot({
        path: path.join(
          shots,
          `datasource-workspace-${beforeFix ? "before" : "after"}-${width}-${name}.png`,
        ),
        animations: "disabled",
      });
    }
  };
  return { page, writes, errors, open, capture, i18n: locale === "zh" ? zh : en };
}

for (const width of [1440, 1024, 390]) {
  for (const empty of [false, true]) {
    test(`source ${empty ? "empty" : "table"} layout at ${width}px`, async (t) => {
      const { page, open, capture, i18n, writes, errors } = await workbench(t, width, { empty });
      await open();
      const heading = page.getByRole("heading", { name: datasource.name });
      await heading.waitFor();
      if (empty) await page.getByText(i18n.tableInfo.emptyList, { exact: true }).waitFor();
      else await page.getByRole("button", { name: "station_id", exact: true }).first().waitFor();
      await page.locator(".workbench .ep-loading-mask").first().waitFor({ state: "hidden" });
      const add = page.getByRole("button", { name: i18n.tableInfo.addTable, exact: true });
      const panel = page.locator(".workbench");
      const main = page.locator("#main-content");
      await capture(empty ? "empty" : "ready");
      if (beforeFix && empty) {
        assert.equal(await add.count(), 2);
        assert.ok((await panel.boundingBox()).height > 300);
      }
      if (!beforeFix) {
        assert.equal(await add.count(), 1);
        assert.equal(await main.evaluate((el) => el.scrollWidth <= el.clientWidth + 1), true);
        if (empty) {
          await panel.getByRole("heading", { name: i18n.tableInfo.emptyList }).waitFor();
          await panel.getByText(i18n.tableInfo.emptyListHint).waitFor();
          const box = await panel.boundingBox();
          assert.ok(box.height <= 285, JSON.stringify(box));
          assert.ok(box.y + box.height < page.viewportSize().height, JSON.stringify(box));
          if (width === 390) {
            assert.ok((await add.boundingBox()).height >= 44);
            await add.tap();
          } else {
            await add.focus();
            await page.keyboard.press("Enter");
          }
          const dialog = page.getByRole("dialog", { name: i18n.tableInfo.addTable });
          await dialog.waitFor();
          await page.keyboard.press("Escape");
          await dialog.waitFor({ state: "hidden" });
          assert.equal(await add.evaluate((el) => document.activeElement === el), true);
        }
      }
      assert.deepEqual(writes, []);
      assert.deepEqual(errors, []);
    });
  }
}
