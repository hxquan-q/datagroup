// Exercise state shrink after an ordinary synthetic metadata edit, through the real browser.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.FIELD_PAGER_FOCUS_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const table = `${source}/tables/items`;
const columns = `${table}/columns`;
const target = "field-21";
const marker = "Reviewed for the dictionary";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.FIELD_PAGER_FOCUS_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, nextDescription, { holdRefresh = false } = {}) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(5500);
  const writes = [];
  const reads = [];
  const { promise: refreshGate, resolve: releaseRefresh } = Promise.withResolvers();
  t.after(releaseRefresh);
  let result = Array.from({ length: 21 }, (_, i) => ({
    id: `field-${i + 1}`,
    name: `item_${String(i + 1).padStart(2, "0")}`,
    column_type: "text",
    description: marker,
  }));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "field-pager-focus-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const request = route.request();
    const { pathname } = new URL(request.url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === source)
      return json({ id: "plant", name: "Inventory", default_schema: "warehouse" });
    if (pathname === `${source}/tables`)
      return json({
        data: [{ id: "items", name: "items", schema: "warehouse", datasource_id: "plant" }],
        total: 1,
        total_pages: 1,
      });
    if (pathname === columns && request.method() === "GET") {
      reads.push(pathname);
      if (holdRefresh && reads.length > 1) await refreshGate;
      return json({ data: result, total: result.length, total_pages: 1 });
    }
    if (pathname === `${columns}/${target}` && request.method() === "PUT") {
      const data = request.postDataJSON();
      writes.push({ pathname, data });
      result = result.map((row) =>
        row.id === target ? { ...row, description: data.description } : row,
      );
      return json({ id: target });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?table=items", origin).href);
  const panel = page.getByRole("region", { name: "warehouse.items", exact: true });
  const search = panel.getByRole("searchbox", { name: en.column.searchPlaceholder, exact: true });
  const first = panel.getByRole("button", { name: "item_01", exact: true });
  const field = panel.getByRole("button", { name: "item_21", exact: true });
  await first.waitFor();
  await search.fill("Reviewed");
  await panel.getByRole("button", { name: "Go to next page", exact: true }).press("Enter");
  await field.waitFor();
  assert.equal(await first.count(), 0);
  await field.press("Enter");
  const dialog = page.getByRole("dialog", { name: en.column.editTitle, exact: true });
  await dialog.getByPlaceholder(en.column.enterDescription).fill(nextDescription);
  await dialog.getByRole("button", { name: en.common.save, exact: true }).press("Enter");
  await dialog.waitFor({ state: "hidden" });
  await page.getByText(en.common.saveSuccess, { exact: true }).waitFor();
  return { page, panel, search, first, field, reads, writes, releaseRefresh };
}

test("editing the final row out of a filter returns to a usable keyboard target without clearing the filter", async (t) => {
  const { page, search, first, field, reads, writes } = await fixture(
    t,
    "Sample moved to a different review queue",
  );
  await first.waitFor();
  assert.equal(await field.count(), 0);
  assert.equal(await search.inputValue(), "Reviewed");
  const input = await search.elementHandle();
  await page.waitForFunction((element) => document.activeElement === element, input, {
    timeout: 1500,
  });
  await search.press("Tab");
  assert.equal(await page.evaluate(() => document.activeElement === document.body), false);
  assert.equal(new URL(page.url()).searchParams.get("table"), "items");
  assert.deepEqual(reads, [columns, columns]);
  assert.equal(writes.length, 1);
  assert.equal(writes[0].pathname, `${columns}/${target}`);
});

test("a saved row that still matches preserves its page and returns focus to the opener", async (t) => {
  const { page, search, first, field, reads, writes } = await fixture(t, "Reviewed and confirmed");
  await field.waitFor();
  assert.equal(await first.count(), 0);
  assert.equal(await search.inputValue(), "Reviewed");
  const button = await field.elementHandle();
  await page.waitForFunction((element) => document.activeElement === element, button, {
    timeout: 1500,
  });
  assert.deepEqual(reads, [columns, columns]);
  assert.equal(writes.length, 1);
});

test("a slow refresh does not steal focus after the reader chooses another workbench control", async (t) => {
  const { page, panel, first, reads, writes, releaseRefresh } = await fixture(
    t,
    "Sample moved to a different review queue",
    { holdRefresh: true },
  );
  const sync = panel.getByRole("button", { name: en.tableInfo.syncColumns, exact: true });
  await sync.focus();
  assert.equal(await sync.evaluate((button) => document.activeElement === button), true);
  releaseRefresh();
  await first.waitFor();
  assert.equal(await sync.evaluate((button) => document.activeElement === button), true);
  assert.equal(new URL(page.url()).searchParams.get("table"), "items");
  assert.deepEqual(reads, [columns, columns]);
  assert.equal(writes.length, 1);
});
