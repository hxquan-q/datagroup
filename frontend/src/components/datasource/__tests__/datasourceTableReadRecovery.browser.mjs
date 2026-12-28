// Drive the real table dictionary with an interrupted source detail read on loopback.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.TABLE_RECOVERY_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/distribution";
const preferred = { id: "warehouse-invoice", name: "invoice", schema: "warehouse" };
const other = { id: "archive-invoice", name: "invoice", schema: "archive" };
const failedDetail = "The source settings were temporarily unavailable.";
const detailHeading = "Could not load data source details";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.TABLE_RECOVERY_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, mobile, requestedTable) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    isMobile: mobile,
    hasTouch: mobile,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(5000);
  const reads = { detail: 0, tables: 0, columns: [] };
  const writes = [];
  let detailReady = false;
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "dictionary-read-recovery-fixture");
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
    if (pathname === "/v1/auth/me") return json({ id: "reader", name: "Reader", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === source) {
      reads.detail++;
      if (!detailReady) return route.fulfill({ status: 503, json: { message: failedDetail } });
      return json({ id: "distribution", name: "Distribution", default_schema: preferred.schema });
    }
    if (pathname === `${source}/tables`) {
      reads.tables++;
      return json({
        data: [other, preferred].map((table) => ({ ...table, datasource_id: "distribution" })),
        total: 2,
        total_pages: 1,
      });
    }
    for (const table of [other, preferred]) {
      if (pathname === `${source}/tables/${table.id}/columns`) {
        reads.columns.push(table.id);
        return json({
          data: [{ id: `${table.id}-code`, name: `${table.schema}_code`, column_type: "text" }],
          total: 1,
          total_pages: 1,
        });
      }
    }
    return route.fulfill({ status: 404, json: {} });
  });

  const target = new URL("/datasources/distribution/tables", origin);
  if (requestedTable) target.searchParams.set("table", requestedTable);
  const rejected = page.waitForResponse(
    (resp) => new URL(resp.url()).pathname === source && resp.status() === 503,
  );
  await page.goto(target.href);
  await rejected;
  const directory = page.getByRole("navigation", { name: en.tableInfo.treeLabel, exact: true });
  await directory.getByRole("searchbox").waitFor();
  return { page, directory, reads, writes, restore: () => (detailReady = true) };
}

function columnPanel(page, table) {
  return page.getByRole("region", { name: `${table.schema}.${table.name}`, exact: true });
}

for (const mobile of [true, false]) {
  test(`${mobile ? "390px touch" : "1440px keyboard"} does not pick the wrong schema before a successful source retry`, async (t) => {
    const { page, directory, reads, writes, restore } = await fixture(t, mobile);
    const filter = directory.getByRole("searchbox");
    await filter.fill("invoice");
    const guessedTable = columnPanel(page, other);
    const error = page.getByRole("heading", { name: detailHeading, exact: true });
    await Promise.any([guessedTable.waitFor(), error.waitFor()]);
    assert.equal(
      await guessedTable.isVisible(),
      false,
      "The first alphabetic schema is not the configured default",
    );
    assert.equal(new URL(page.url()).searchParams.has("table"), false);
    assert.deepEqual(reads, { detail: 1, tables: 1, columns: [] });
    assert.equal(
      await page.getByText(en.tableInfo.emptyList, { exact: true }).count(),
      0,
      "Loaded tables must not appear empty when only their source settings fail",
    );

    const retry = page.getByRole("button", { name: "Retry data source details", exact: true });
    restore();
    if (mobile) await retry.tap();
    else await retry.press("Enter");
    await columnPanel(page, preferred)
      .getByRole("button", { name: "warehouse_code", exact: true })
      .waitFor();
    await page.waitForURL((url) => url.searchParams.get("table") === preferred.id);
    assert.equal(await filter.inputValue(), "invoice");
    assert.equal(await error.count(), 0);
    assert.deepEqual(reads, { detail: 2, tables: 1, columns: [preferred.id] });
    assert.deepEqual(writes, []);
    if (!mobile) {
      const workbench = await columnPanel(page, preferred).elementHandle();
      await page.waitForFunction((panel) => document.activeElement === panel, workbench);
    }
  });
}

test("an explicit table link still opens the chosen schema when source details fail", async (t) => {
  const { page, reads, writes } = await fixture(t, false, other.id);
  await columnPanel(page, other)
    .getByRole("button", { name: "archive_code", exact: true })
    .waitFor();
  assert.equal(new URL(page.url()).searchParams.get("table"), other.id);
  assert.deepEqual(reads, { detail: 1, tables: 1, columns: [other.id] });
  assert.deepEqual(writes, []);
});
