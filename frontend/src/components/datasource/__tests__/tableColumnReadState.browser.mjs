// Verify table-field feedback on ordinary synthetic reads, without accessing any external service.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.COLUMN_READ_STATE_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const source = "/v1/data-sources/plant";
const columns = `${source}/tables/inventory/columns`;
const longTable =
  "inventory_monthly_reconciliation_and_component_movement_audit_at_the_distributor";
const qualifiedName = `warehouse.${longTable}`;
const note = "A detailed schema view used by the distribution operations team";
const fieldName = "inventory_reference";
const accessMessage = "Field read is unavailable under the current policy.";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.COLUMN_READ_STATE_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, mobile, initialStatus = 200) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    isMobile: mobile,
    hasTouch: mobile,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(4500);
  let status = initialStatus;
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "column-read-state-local-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", (route) => {
    const { pathname } = new URL(route.request().url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me") return json({ id: "operator", name: "Operator" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === source)
      return json({
        id: "plant",
        name: "Warehouse inventory reconciliation and audits",
        default_schema: "warehouse",
      });
    if (pathname === `${source}/tables`)
      return json({
        data: [
          {
            id: "inventory",
            name: longTable,
            schema: "warehouse",
            datasource_id: "plant",
            description: note,
          },
        ],
        total: 1,
        total_pages: 1,
      });
    if (pathname === columns) {
      if (status !== 200) return route.fulfill({ status, json: { message: accessMessage } });
      return json({
        data: [{ id: "inventory-ref", name: fieldName, column_type: "text", primary_key: true }],
        total: 1,
        total_pages: 1,
      });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?table=inventory", origin).href);
  const panel = page.getByRole("region", { name: qualifiedName, exact: true });
  return {
    page,
    panel,
    filter: panel.getByRole("textbox", { name: en.column.searchPlaceholder }),
    field: panel.getByRole("button", { name: fieldName, exact: true }),
    denied: panel.getByText(en.common.noPermission, { exact: true }),
    async refresh(nextStatus) {
      status = nextStatus;
      const response = page.waitForResponse(
        (resp) => new URL(resp.url()).pathname === columns && resp.status() === status,
      );
      await page.getByRole("button", { name: en.common.refresh, exact: true }).first().click();
      await response;
    },
  };
}

for (const mobile of [true, false]) {
  const viewport = mobile ? "390px" : "1440px";
  test(`${viewport} separates an explicit field denial from an empty filter and supports recovery`, async (t) => {
    const { page, panel, filter, field, denied, refresh } = await fixture(t, mobile);
    await field.waitFor();
    const title = panel.getByTitle(qualifiedName, { exact: true });
    const box = await title.boundingBox();
    assert.ok(box && box.width > 0 && box.x >= 0 && box.x + box.width <= page.viewportSize().width);
    for (const action of [en.tableInfo.syncColumns, en.common.edit, en.common.remove]) {
      const button = panel.getByRole("button", { name: action, exact: true });
      assert.ok(await button.isVisible());
      const target = await button.boundingBox();
      assert.ok(target && target.x >= 0 && target.x + target.width <= page.viewportSize().width);
    }
    const noMatch = panel.getByText(en.tableInfo.noMatch, { exact: true });
    await filter.fill("not-an-inventory-field");
    await noMatch.waitFor();
    assert.equal(await denied.count(), 0);
    await filter.clear();
    await field.waitFor();

    await refresh(403);
    await page.getByText(accessMessage, { exact: true }).waitFor();
    assert.equal(await field.count(), 0, "A denied read must not keep rendering the old row");
    await denied.waitFor();
    assert.equal(await panel.getByText(fieldName, { exact: true }).count(), 0);
    assert.equal(await noMatch.count(), 0);

    await refresh(200);
    await field.waitFor();
    assert.equal(await denied.count(), 0);
  });
}

test("an initially failed field read is not presented as no fields", async (t) => {
  const { panel, filter, field, denied, refresh } = await fixture(t, false, 503);
  await panel.getByText(en.common.loadFailed, { exact: true }).waitFor();
  assert.equal(await denied.count(), 0);
  assert.equal(await panel.getByText(en.column.emptyList, { exact: true }).count(), 0);
  await filter.fill("inventory");
  await refresh(200);
  await field.waitFor();
  assert.equal(await filter.inputValue(), "inventory");
});
