// Drive the actual field detail and return path with local, synthetic source metadata.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.FIELD_DETAIL_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const sourceRoot = "/v1/data-sources";
const sources = [
  { id: "plant", name: "Plant inventory", type: "POSTGRESQL", default_schema: "warehouse" },
  { id: "lab", name: "Lab inventory", type: "POSTGRESQL", default_schema: "warehouse" },
];
const fieldName = "item_reference";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.FIELD_DETAIL_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, mobile) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    isMobile: mobile,
    hasTouch: mobile,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(5000);
  const columnReads = [];
  const writes = [];
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "field-detail-local-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", (route) => {
    const request = route.request();
    const { pathname } = new URL(request.url());
    const json = (body) => route.fulfill({ json: body });
    if (request.method() === "HEAD" && pathname.startsWith("/v1/acls/DATA_SOURCE/"))
      return route.fulfill({ status: 403 });
    if (request.method() !== "GET") {
      writes.push(pathname);
      return route.fulfill({ status: 405, json: {} });
    }
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === sourceRoot) return json({ data: sources, total: 2, total_pages: 1 });
    for (const source of sources) {
      const base = `${sourceRoot}/${source.id}`;
      if (pathname === base) return json(source);
      if (pathname === `${base}/tables`)
        return json({
          data: [
            {
              id: `${source.id}-items`,
              name: "items",
              schema: "warehouse",
              datasource_id: source.id,
            },
          ],
          total: 1,
          total_pages: 1,
        });
      if (pathname === `${base}/tables/${source.id}-items/columns`) {
        columnReads.push(source.id);
        return json({
          data: [
            {
              id: `${source.id}-ref`,
              name: fieldName,
              column_type: "text",
              description: "Reference shown to readers.",
            },
            { id: `${source.id}-state`, name: "item_state", column_type: "text" },
          ],
          total: 2,
          total_pages: 1,
        });
      }
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(
    new URL("/datasources/plant/tables?table=plant-items&section=governance", origin).href,
  );
  const panel = page.getByRole("region", { name: "warehouse.items", exact: true });
  const field = panel.getByRole("button", { name: fieldName, exact: true });
  await field.waitFor();
  return {
    page,
    panel,
    field,
    dialog: page.getByRole("dialog", { name: en.column.editTitle, exact: true }),
    filter: panel.getByRole("searchbox", { name: en.column.searchPlaceholder, exact: true }),
    columnReads,
    writes,
  };
}

async function openField(field, dialog, mobile) {
  if (mobile) await field.tap();
  else await field.press("Enter");
  await dialog.getByText(fieldName, { exact: true }).waitFor();
  assert.equal(
    await dialog.getByPlaceholder(en.column.enterDescription).inputValue(),
    "Reference shown to readers.",
  );
}

test("keyboard return keeps the current field selection, table, tab, and filter without a write", async (t) => {
  const { page, panel, field, dialog, filter, columnReads, writes } = await fixture(t, false);
  await filter.fill("reference");
  assert.equal(await panel.getByRole("button", { name: "item_state", exact: true }).count(), 0);
  await openField(field, dialog, false);
  await page.keyboard.press("Escape");
  await dialog.waitFor({ state: "hidden" });
  await page.waitForFunction(
    (name) => document.activeElement?.textContent?.trim() === name,
    fieldName,
  );
  assert.equal(await filter.inputValue(), "reference");
  const query = new URL(page.url()).searchParams;
  assert.equal(query.get("table"), "plant-items");
  assert.equal(query.get("section"), "governance");
  assert.deepEqual(columnReads, ["plant"]);
  assert.deepEqual(writes, []);
});

for (const mobile of [true, false]) {
  test(`${mobile ? "390px touch" : "1440px keyboard"} identifies the source of an identical table and field inside its detail`, async (t) => {
    const { page, dialog, field, filter, columnReads, writes } = await fixture(t, mobile);
    await filter.fill("reference");
    await openField(field, dialog, mobile);
    await dialog.getByText("warehouse.items", { exact: true }).waitFor();
    await dialog.getByText("Plant inventory", { exact: true }).waitFor();
    const cancel = dialog.getByRole("button", { name: en.common.cancel, exact: true });
    if (mobile) await cancel.tap();
    else await page.keyboard.press("Escape");
    await dialog.waitFor({ state: "hidden" });
    assert.equal(await filter.inputValue(), "reference");

    const sourcesLink = page
      .getByRole("link", { name: en.layout.side.dataSources, exact: true })
      .first();
    if (mobile) await sourcesLink.tap();
    else await sourcesLink.click();
    const lab = page.getByRole("link", { name: "Lab inventory", exact: true });
    assert.equal(
      new URL(await lab.getAttribute("href"), origin).pathname,
      "/datasources/lab/tables",
    );
    if (mobile) await lab.tap();
    else await lab.press("Enter");
    await openField(field, dialog, mobile);
    await dialog.getByText("warehouse.items", { exact: true }).waitFor();
    await dialog.getByText("Lab inventory", { exact: true }).waitFor();
    assert.equal(await dialog.getByText("Plant inventory", { exact: true }).count(), 0);
    assert.deepEqual(columnReads, ["plant", "lab"]);
    assert.deepEqual(writes, []);
  });
}
