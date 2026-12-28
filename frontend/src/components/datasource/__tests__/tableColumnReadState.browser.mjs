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

async function fixture(
  t,
  mobile,
  initialStatus = 200,
  fields = [{ id: "inventory-ref", name: fieldName, column_type: "text", primary_key: true }],
) {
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
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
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
        data: fields,
        total: fields.length,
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
    filter: panel.getByRole("searchbox", { name: en.column.searchPlaceholder }),
    field: panel.getByRole("button", { name: fieldName, exact: true }),
    denied: panel.getByText(en.common.noPermission, { exact: true }),
    setStatus(nextStatus) {
      status = nextStatus;
    },
    async refresh(nextStatus) {
      status = nextStatus;
      const response = page.waitForResponse(
        (resp) => new URL(resp.url()).pathname === columns && resp.status() === status,
      );
      if (mobile) {
        await page.getByRole("button", { name: en.common.actions, exact: true }).tap();
        await page.getByRole("menuitem", { name: en.common.refresh, exact: true }).tap();
      } else {
        await page.getByRole("button", { name: en.common.refresh, exact: true }).first().click();
      }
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
  const { page, panel, filter, field, denied, refresh } = await fixture(t, false, 503);
  await panel.getByText(en.common.loadFailed, { exact: true }).waitFor();
  assert.equal(await denied.count(), 0);
  assert.equal(await panel.getByText(en.column.emptyList, { exact: true }).count(), 0);
  // The failed query also shows an error toast over the refresh button. Wait for the toast to
  // dismiss before clicking so the pointer does not hold it open while retrying the click.
  const errorToast = page.locator('[data-sonner-toast][data-type="error"]').first();
  await errorToast.waitFor({ state: "visible", timeout: 2000 }).catch(() => {});
  await page.waitForFunction(
    () => !document.querySelector('[data-sonner-toast][data-type="error"]'),
    null,
    { timeout: 15000 },
  );
  await filter.fill("inventory");
  await refresh(200);
  await field.waitFor();
  assert.equal(await filter.inputValue(), "inventory");
});

for (const mobile of [true, false]) {
  test(`${mobile ? "390px" : "1440px"} keeps a long qualified table heading and the field actions usable`, async (t) => {
    const { page, panel, filter, field } = await fixture(t, mobile);
    await field.waitFor();
    const title = panel.getByTitle(qualifiedName, { exact: true });
    const dimensions = await title.evaluate((element) => {
      const styles = getComputedStyle(element);
      return {
        width: element.clientWidth,
        contentWidth: element.scrollWidth,
        height: element.clientHeight,
        lineHeight: Number.parseFloat(styles.lineHeight),
        whiteSpace: styles.whiteSpace,
      };
    });
    assert.equal((await title.textContent()).trim(), qualifiedName);
    if (mobile) {
      assert.ok(
        dimensions.contentWidth <= dimensions.width + 1,
        `The table name is cut off on touch: ${JSON.stringify(dimensions)}`,
      );
      assert.ok(
        dimensions.height > dimensions.lineHeight * 1.5,
        "The long qualified name should break across lines",
      );
    } else {
      assert.equal(dimensions.whiteSpace, "nowrap", "Desktop keeps its compact heading rhythm");
    }
    const edit = panel.getByRole("button", { name: en.common.edit, exact: true });
    if (mobile) await edit.tap();
    else await edit.press("Enter");
    const metadata = page.getByRole("dialog", { name: en.common.edit, exact: true });
    const cancel = metadata.getByRole("button", { name: en.common.cancel, exact: true });
    if (mobile) await cancel.tap();
    else await page.keyboard.press("Escape");
    await metadata.waitFor({ state: "hidden" });
    await filter.fill("not-an-inventory-field");
    await panel.getByText(en.tableInfo.noMatch, { exact: true }).waitFor();
    await filter.clear();
    await field.waitFor();
  });
}

for (const mobile of [true, false]) {
  test(`${mobile ? "390px" : "1440px"} can distinguish two similarly named field links`, async (t) => {
    const prefix = "inventory_monthly_reconciliation_component_measurement_";
    const names = [`${prefix}quantity`, `${prefix}quality`];
    const fields = names.map((name, i) => ({
      id: `inventory-measurement-${i + 1}`,
      name,
      column_type: "text",
    }));
    const { page, panel } = await fixture(t, mobile, 200, fields);
    for (const name of names) {
      const link = panel.getByRole("button", { name, exact: true });
      await link.waitFor();
      const label = await link
        .locator("span")
        .last()
        .evaluate((element) => {
          const styles = getComputedStyle(element);
          return {
            width: element.clientWidth,
            contentWidth: element.scrollWidth,
            height: element.clientHeight,
            whiteSpace: styles.whiteSpace,
            lineHeight: Number.parseFloat(styles.lineHeight),
          };
        });
      if (mobile) {
        assert.ok(
          label.contentWidth <= label.width + 1,
          `The distinguishing field suffix is cut off: ${JSON.stringify(label)}`,
        );
        assert.ok(label.height > label.lineHeight * 1.5);
      } else {
        assert.equal(label.whiteSpace, "nowrap");
      }
    }
    const selected = panel.getByRole("button", { name: names.at(-1), exact: true });
    if (mobile) await selected.tap();
    else await selected.press("Enter");
    const detail = page.getByRole("dialog", { name: en.column.editTitle, exact: true });
    await detail.getByText(names.at(-1), { exact: true }).waitFor();
    assert.equal(await detail.getByText(names[0], { exact: true }).count(), 0);
  });
}

for (const mobile of [true, false]) {
  test(`${mobile ? "390px" : "1440px"} keeps long field types readable at the appropriate density`, async (t) => {
    const type =
      "ARRAY<STRUCT<warehouse_zone:STRING,stock_batch:STRUCT<analysis_status:STRING,available_units:DECIMAL(20,6)>,quality_codes:ARRAY<STRING>>>";
    const { panel, field } = await fixture(t, mobile, 200, [
      { id: "inventory-ref", name: fieldName, column_type: type },
    ]);
    await field.waitFor();
    const cell = panel.getByTitle(type, { exact: true });
    const dimensions = await cell.evaluate((element) => {
      const styles = getComputedStyle(element);
      return {
        width: element.clientWidth,
        contentWidth: element.scrollWidth,
        height: element.clientHeight,
        lineHeight: Number.parseFloat(styles.lineHeight),
        whiteSpace: styles.whiteSpace,
      };
    });
    assert.equal((await cell.textContent()).trim(), type);
    if (mobile) {
      assert.ok(
        dimensions.contentWidth <= dimensions.width + 1,
        `The field type is cut off without mouse hover: ${JSON.stringify(dimensions)}`,
      );
      assert.ok(dimensions.height > dimensions.lineHeight * 1.5);
    } else {
      assert.equal(dimensions.whiteSpace, "nowrap");
    }
  });
}

for (const mobile of [true, false]) {
  test(`${mobile ? "390px touch" : "1440px keyboard"} identifies still-visible fields as stale after a failed refresh and supports a local retry`, async (t) => {
    const { page, panel, filter, field, denied, refresh, setStatus } = await fixture(t, mobile);
    await field.waitFor();
    await filter.fill("inventory");
    await refresh(503);
    await panel
      .getByRole("status")
      .getByText(/Failed to load/)
      .waitFor({
        state: "attached",
      });

    assert.equal(
      await field.isVisible(),
      true,
      "Keep the last successful rows on a transient failure",
    );
    assert.equal(await filter.inputValue(), "inventory");
    assert.equal(await denied.count(), 0);
    assert.equal(await panel.getByText(en.column.emptyList, { exact: true }).count(), 0);

    const warning = panel.getByText("Could not refresh fields", { exact: true });
    await warning.waitFor();
    const retry = panel.getByRole("button", { name: "Retry loading fields", exact: true });
    const retries = [];
    page.on("request", (request) => {
      const { pathname } = new URL(request.url());
      if (pathname.startsWith(source)) retries.push([request.method(), pathname]);
    });
    const reloaded = page.waitForResponse(
      (resp) => new URL(resp.url()).pathname === columns && resp.status() === 200,
    );
    setStatus(200);
    if (mobile) await retry.tap();
    else await retry.press("Enter");
    await reloaded;
    await warning.waitFor({ state: "hidden" });
    assert.equal(await filter.inputValue(), "inventory");
    assert.equal(await field.isVisible(), true);
    assert.deepEqual(retries, [["GET", columns]]);
    if (!mobile) {
      const input = await filter.elementHandle();
      await page.waitForFunction((search) => document.activeElement === search, input);
    }
  });
}
