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

async function workbench(
  t,
  width,
  {
    empty = false,
    locale = width === 390 ? "zh" : "en",
    height = width === 390 ? 650 : 800,
    dense = false,
  } = {},
) {
  const context = await browser.newContext({
    viewport: { width, height },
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
  const fixtureTables = dense
    ? [
        table,
        ...Array.from({ length: 30 }, (_, i) => {
          const code = String(i + 1).padStart(2, "0");
          return { ...table, id: `station-${code}`, name: `warehouse_station_${code}` };
        }),
      ]
    : [table];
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
    const tableId = url.pathname.match(/\/tables\/([^/]+)\/columns$/)?.[1];
    if (tableId && fixtureTables.some((item) => item.id === tableId)) {
      if (!dense) return json(paged([{ id: "station", name: "station_id", column_type: "text" }]));
      return json(
        paged(
          Array.from({ length: 36 }, (_, i) => {
            const index = String(i + 1).padStart(2, "0");
            return { id: `field-${index}`, name: `${tableId}_field_${index}`, column_type: "text" };
          }),
        ),
      );
    }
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
        return json(paged(empty ? [] : fixtureTables));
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
          `datasource-workspace-${beforeFix ? "before" : "after"}-${width}x${height}-${name}.png`,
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

async function scrollTarget(page, locator, delta) {
  const box = await locator.boundingBox();
  assert.ok(box?.height > 0, "a real viewport is available to scroll");
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
  await page.mouse.wheel(0, delta);
}

async function workArea(page) {
  return page.evaluate(() => {
    const measure = (selector) => {
      const node = document.querySelector(selector);
      const { top, bottom } = node.getBoundingClientRect();
      return { top, bottom, offset: node.scrollTop, range: node.scrollHeight - node.clientHeight };
    };

    return {
      title: measure(".workbench-page h1"),
      main: measure("#main-content"),
      treeHead: measure(".tree-head"),
      tree: measure(".tree-scroll"),
      panel: measure(".workbench"),
      fieldHead: measure(".panel-toolbar"),
      fieldTable: measure(".column-panel .ep-table__body-wrapper .ep-scrollbar__wrap"),
      footer: measure(".column-panel .data-table-footer"),
      pageScroll: window.scrollY,
    };
  });
}

for (const height of [476, 615]) {
  test(`one table and field do not move the source heading at 1024×${height}`, async (t) => {
    const { page, open, capture, writes, errors } = await workbench(t, 1024, { height });
    await open();
    await page.getByRole("button", { name: "station_id", exact: true }).first().waitFor();
    await page.locator(".workbench .ep-loading-mask").first().waitFor({ state: "hidden" });
    const before = await workArea(page);
    await scrollTarget(page, page.locator(".workbench-page h1"), 300);

    if (beforeFix) {
      await page.waitForFunction(() => document.querySelector("#main-content").scrollTop > 0);
    } else {
      // No route overflow exists, so wheel input cannot move the header or steal another scroll lane.
      assert.equal(before.main.range, 0);
      const after = await workArea(page);
      assert.equal(after.main.offset, 0);
      assert.equal(after.pageScroll, 0);
      assert.equal(after.title.top, before.title.top);
      assert.ok(after.panel.bottom <= height && after.panel.bottom >= height - 24);
      assert.ok(after.footer.bottom <= after.panel.bottom);
      assert.equal(await page.locator("[data-object-workbench-rail].ep-aside").count(), 1);
      const field = page.getByRole("button", { name: "station_id", exact: true }).first();
      const fieldBox = await field.boundingBox();
      assert.ok(
        fieldBox.y >= after.fieldTable.top &&
          fieldBox.y + fieldBox.height <= after.fieldTable.bottom,
        "the first field fits in the actual scrolling viewport, not a clipped DOM row",
      );
      assert.ok(
        await field.evaluate((el) => {
          const { x, y, width, height } = el.getBoundingClientRect();
          return el.contains(document.elementFromPoint(x + width / 2, y + height / 2));
        }),
      );
    }

    await capture("short-wheel");
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

test("crowded short workbench scrolls the table catalogue and field rows separately", async (t) => {
  if (beforeFix) return t.skip("only used to capture matched before snapshots");
  const { page, open, i18n, writes, errors } = await workbench(t, 1024, {
    height: 476,
    dense: true,
  });
  await open();
  await page.getByRole("button", { name: "measurements_field_01", exact: true }).first().waitFor();
  const meta = page.locator(".detail-shell-meta");
  assert.equal(await meta.isVisible(), true);
  assert.equal(
    await meta.getByText(`${i18n.common.type}: ${datasource.type}`, { exact: true }).count(),
    1,
  );
  const body = page.locator(".column-panel .ep-table__body-wrapper .ep-scrollbar__wrap");
  const tree = page.getByRole("tree");
  const before = await workArea(page);
  assert.ok(before.tree.range > 100 && before.fieldTable.range > 100);
  await scrollTarget(page, tree, 270);
  await page.waitForFunction(() => document.querySelector(".tree-scroll").scrollTop > 100);
  const leftMoved = await workArea(page);
  assert.equal(leftMoved.fieldTable.offset, 0);
  await scrollTarget(page, body, 320);
  await page.waitForFunction(
    () =>
      document.querySelector(".column-panel .ep-table__body-wrapper .ep-scrollbar__wrap")
        .scrollTop > 100,
  );
  const rightMoved = await workArea(page);
  assert.equal(rightMoved.tree.offset, leftMoved.tree.offset);
  assert.equal(rightMoved.main.offset, 0);
  assert.equal(rightMoved.pageScroll, 0);
  assert.deepEqual(rightMoved.treeHead, before.treeHead);
  assert.deepEqual(rightMoved.fieldHead, before.fieldHead);
  assert.deepEqual(rightMoved.footer, before.footer);

  // Searching the real table catalog changes the real selected table, keeps return context,
  // and the field-search result belongs to that table (it is not an old filtered table row).
  const search = page.getByRole("textbox", { name: i18n.tableInfo.treeSearchPlaceholder });
  await search.fill("warehouse_station_30");
  await tree.getByRole("treeitem", { name: "warehouse_station_30" }).waitFor();
  await tree.focus();
  await page.keyboard.press("End");
  await page.keyboard.press("Enter");
  await page.waitForURL(
    (url) =>
      url.searchParams.get("q") === "warehouse" && url.searchParams.get("table") === "station-30",
  );
  await page.getByRole("button", { name: "station-30_field_01", exact: true }).first().waitFor();
  await page.getByRole("textbox", { name: i18n.column.searchPlaceholder }).fill("field_36");
  await page.getByRole("button", { name: "station-30_field_36", exact: true }).first().waitFor();
  assert.equal(await page.getByText("measurements_field_01", { exact: true }).count(), 0);
  assert.equal((await workArea(page)).main.offset, 0);
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});
