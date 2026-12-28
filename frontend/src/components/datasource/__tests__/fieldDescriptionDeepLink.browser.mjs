// Open a reader URL from one local browsing context in another authorised synthetic session.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.FIELD_DESCRIPTION_LINK_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const tableId = "west-inventory";
const tableName = "warehouse_west.inventory";
const columns = `${source}/tables/${tableId}/columns`;
const fieldId = "warehouse-west-archive";
const fieldName = "archive_stock";
const description = "唯一助记：归档库存代码。\n\n第二段仍属于西区库存表。";

let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.FIELD_DESCRIPTION_LINK_CHROMIUM });
});
after(() => browser?.close());

async function authorizedSession(t, mobile, key) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    isMobile: mobile,
    hasTouch: mobile,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(5000);
  const requests = [];
  const writes = [];
  await page.addInitScript((token) => {
    localStorage.setItem("access_token", token);
    localStorage.setItem("locale", "en");
  }, key);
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
    if (pathname.startsWith("/v1/data-sources/")) requests.push(pathname);
    if (pathname === source)
      return json({ id: "plant", name: "Plant catalog", default_schema: "warehouse_east" });
    if (pathname === `${source}/tables`)
      return json({
        data: [
          {
            id: "east-inventory",
            name: "inventory",
            schema: "warehouse_east",
            datasource_id: "plant",
          },
          { id: tableId, name: "inventory", schema: "warehouse_west", datasource_id: "plant" },
        ],
        total: 2,
        total_pages: 1,
      });
    if (pathname === columns)
      return json({
        data: [
          ...Array.from({ length: 20 }, (_, index) => ({
            id: `stock-${index + 1}`,
            name: `stock_${index + 1}`,
            column_type: "text",
            description: "Stock entry",
          })),
          { id: fieldId, name: fieldName, column_type: "text", description },
        ],
        total: 21,
        total_pages: 1,
      });
    return route.fulfill({ status: 404, json: {} });
  });
  return { page, requests, writes };
}

const dialogTitle = en.column.viewDescription;
const closeName = en.common.close;
const openName = en.column.viewDescriptionFor.replace("{name}", fieldName);
const originalUrl = new URL(`/datasources/plant/tables?table=${tableId}&section=governance`, origin)
  .href;

for (const mobile of [true, false]) {
  test(`${mobile ? "390px touch" : "1440px keyboard"} opens a copied reader link on its original table and field in a fresh session`, async (t) => {
    const sender = await authorizedSession(t, mobile, "description-local-sender");
    await sender.page.goto(originalUrl);
    const sourcePanel = sender.page.getByRole("region", { name: tableName, exact: true });
    const query = sourcePanel.getByRole("searchbox", {
      name: en.column.searchPlaceholder,
      exact: true,
    });
    await query.fill("唯一助记");
    const open = sourcePanel.getByRole("button", { name: openName, exact: true });
    if (mobile) await open.tap();
    else await open.press("Enter");
    await sender.page.getByRole("dialog", { name: dialogTitle, exact: true }).waitFor();
    const copiedUrl = new URL(sender.page.url());
    assert.equal(copiedUrl.pathname.replace(/\/$/, ""), "/datasources/plant/tables");
    assert.equal(copiedUrl.searchParams.get("table"), tableId);
    assert.equal(copiedUrl.searchParams.get("fieldDescription"), fieldId);
    assert.equal(copiedUrl.searchParams.get("section"), "governance");

    const receiver = await authorizedSession(t, mobile, "description-local-receiver");
    await receiver.page.goto(copiedUrl.href);
    const dialog = receiver.page.getByRole("dialog", { name: dialogTitle, exact: true });
    await dialog.getByText(`${tableName} / ${fieldName}`, { exact: true }).waitFor();
    assert.equal(
      await dialog.getByRole("region", { name: en.column.description, exact: true }).textContent(),
      description,
    );
    const close = dialog
      .locator('[data-slot="dialog-footer"]')
      .getByRole("button", { name: closeName, exact: true });
    if (mobile) await close.tap();
    else await close.press("Enter");
    await dialog.waitFor({ state: "hidden" });

    const targetPanel = receiver.page.getByRole("region", { name: tableName, exact: true });
    await targetPanel.getByRole("button", { name: fieldName, exact: true }).waitFor();
    assert.equal(
      await targetPanel.getByRole("button", { name: "stock_1", exact: true }).count(),
      0,
    );
    assert.equal(
      await targetPanel
        .getByRole("searchbox", { name: en.column.searchPlaceholder, exact: true })
        .inputValue(),
      "",
    );
    assert.equal(new URL(receiver.page.url()).searchParams.get("table"), tableId);
    assert.equal(new URL(receiver.page.url()).searchParams.has("fieldDescription"), false);
    for (const { requests, writes } of [sender, receiver]) {
      assert.deepEqual([...requests].sort(), [source, `${source}/tables`, columns].sort());
      assert.deepEqual(writes, []);
    }
  });
}
