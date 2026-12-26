// Use a loopback preview; every data response is synthetic.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.DS_TOOLS_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const shots = process.env.DS_TOOLS_SHOTS;
const beforeFix = Boolean(process.env.DS_TOOLS_BEFORE);
const datasource = {
  id: "factory-warehouse-metadata-production-replica",
  name: "Manufacturing and quality operations warehouse",
  type: "POSTGRESQL",
  default_schema: "manufacturing_quality_traceability",
};
const table = {
  id: "inspections",
  name: "warehouse_inspection_station_observations",
  datasource_id: datasource.id,
  schema: datasource.default_schema,
  description: "Station-level inspection observations.",
};
const source = `/v1/data-sources/${datasource.id}`;
const query = "?table=inspections&q=warehouse&page=2&size=10";
const route = `/datasources/${datasource.id}/tables`;
const pageResult = (data) => ({ data, total: data.length, total_pages: 1 });
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.DS_TOOLS_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, width, lang) {
  const context = await browser.newContext({
    viewport: { width, height: width === 390 ? 650 : 800 },
    colorScheme: width === 390 && lang === "zh" ? "dark" : "light",
    reducedMotion: "reduce",
    hasTouch: width === 390,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(7500);
  await page.addInitScript((locale) => {
    localStorage.setItem("access_token", "synthetic");
    localStorage.setItem("locale", locale);
  }, lang);
  const errors = [];
  const writes = [];
  const reads = [];
  page.on("pageerror", (error) => errors.push(error.message));
  page.on("console", (message) => {
    if (message.type() === "error" && !message.text().includes("Failed to load resource")) {
      errors.push(message.text());
    }
  });
  await page.route("**/*", (intercept) => {
    const request = intercept.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return intercept.abort();
    if (!url.pathname.startsWith("/v1/")) return intercept.continue();
    if (!["GET", "HEAD"].includes(request.method())) {
      writes.push([request.method(), url.pathname]);
      return intercept.abort();
    }
    const reply = (json) => intercept.fulfill({ json });
    switch (url.pathname) {
      case "/v1/auth/me":
        return reply({ id: "tester", name: "Tester", role: "ADMIN" });
      case "/v1/system/config":
        return reply({});
      case source:
        reads.push("source");
        return reply(datasource);
      case `${source}/tables`:
        reads.push("tables");
        return reply(pageResult([table]));
      case `${source}/metadata-sync-logs`:
        reads.push("history");
        return reply(pageResult([]));
      case `${source}/tables/${table.id}/columns`:
        return reply(pageResult([{ id: "station", name: "station_id", column_type: "text" }]));
      default:
        return intercept.fulfill({ status: 404, json: {} });
    }
  });
  await page.goto(new URL(route + query, origin).href);
  await page.getByRole("heading", { name: datasource.name }).waitFor();
  await page.getByRole("button", { name: "station_id", exact: true }).first().waitFor();
  await page.locator(".workbench .ep-loading-mask").first().waitFor({ state: "hidden" });
  const capture = async (key) => {
    if (shots)
      await page.screenshot({
        path: path.join(
          shots,
          `datasource-controls-${beforeFix ? "before" : "after"}-${width}-${lang}-${key}.png`,
        ),
        animations: "disabled",
      });
  };
  return { page, reads, writes, errors, capture, t: lang === "en" ? en : zh };
}

for (const [width, lang] of [
  [1440, "en"],
  [1024, "en"],
  [390, "en"],
  [390, "zh"],
]) {
  test(`source controls remain reachable at ${width}px in ${lang}`, async (t) => {
    const f = await fixture(t, width, lang);
    const toolbar = f.page.locator(".detail-shell-actions");
    const add = toolbar.getByRole("button", { name: f.t.tableInfo.addTable, exact: true });
    const refresh = { name: f.t.common.refresh, exact: true };
    const history = { name: f.t.metadataSync.title, exact: true };
    const group = toolbar.getByRole("button", { name: f.t.common.actions, exact: true });
    const beforeRefresh = f.reads.filter((read) => read === "tables").length;
    await f.capture("toolbar");

    if (beforeFix) {
      const box = await toolbar.boundingBox();
      if (lang === "en") assert.ok(box.height > 44, JSON.stringify(box));
      assert.equal(await group.count(), 0);
      return;
    }
    assert.equal(f.reads.includes("history"), false);
    const actionBoxes = await toolbar
      .getByRole("button")
      .evaluateAll((buttons) => buttons.map((button) => button.getBoundingClientRect().toJSON()));
    assert.equal(actionBoxes.length, width === 1440 ? 4 : 2);
    assert.ok(
      Math.max(...actionBoxes.map((box) => box.y)) - Math.min(...actionBoxes.map((box) => box.y)) <=
        2,
    );
    assert.ok(actionBoxes.every((box) => box.x >= 0 && box.right <= width + 1));
    assert.equal(
      await f.page
        .locator("#main-content")
        .evaluate((main) => main.scrollWidth <= main.clientWidth + 1),
      true,
    );

    let returnTarget;
    if (width === 1440) {
      returnTarget = toolbar.getByRole("button", history);
      await returnTarget.focus();
      await f.page.keyboard.press("Enter");
    } else {
      returnTarget = group;
      if (width === 390) {
        assert.ok((await group.boundingBox()).height >= 44);
        assert.ok((await add.boundingBox()).height >= 44);
      }
      await group.focus();
      await f.page.keyboard.press("Enter");
      const menu = f.page.getByRole("menu");
      await menu.getByRole("menuitem", history).waitFor();
      assert.equal(await menu.getByRole("menuitem").count(), 4);
      await f.capture("menu");
      await f.page.keyboard.press("ArrowDown");
      await f.page.keyboard.press("Enter");
    }

    const dialog = f.page.getByRole("dialog", history);
    await dialog.getByText(f.t.metadataSync.empty, { exact: true }).waitFor();
    assert.equal(new URL(f.page.url()).searchParams.get("syncLog"), "1");
    await f.page.keyboard.press("Escape");
    await dialog.waitFor({ state: "hidden" });
    await f.page.waitForURL(new URL(route + query, origin).href);
    await f.page.waitForFunction(
      (button) => document.activeElement === button,
      await returnTarget.elementHandle(),
      { timeout: 3000 },
    );

    if (width === 390) {
      await group.tap();
      const refreshed = f.page.waitForResponse(
        (response) => new URL(response.url()).pathname === `${source}/tables`,
      );
      await f.page.getByRole("menuitem", refresh).tap();
      await refreshed;
    }
    assert.equal(
      f.reads.filter((read) => read === "tables").length,
      beforeRefresh + (width === 390 ? 1 : 0),
    );
    assert.equal(f.reads.filter((read) => read === "history").length, 1);
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
  });
}
