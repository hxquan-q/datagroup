// Test the accessibility tree and keyboard of the actual field list on loopback data.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.FIELD_LIST_ANNOUNCEMENT_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const fields = `${source}/tables/inventory/columns`;
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.FIELD_LIST_ANNOUNCEMENT_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, mobile) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    hasTouch: mobile,
    isMobile: mobile,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(5000);
  let status = 200;
  const reads = [];
  const { promise: firstRead, resolve: started } = Promise.withResolvers();
  const { promise: firstResult, resolve: release } = Promise.withResolvers();
  t.after(release);
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "field-status-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const { pathname } = new URL(route.request().url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === source)
      return json({ id: "plant", name: "Plant", default_schema: "warehouse" });
    if (pathname === `${source}/tables`) {
      return json({
        data: [{ id: "inventory", name: "inventory", schema: "warehouse", datasource_id: "plant" }],
        total: 1,
        total_pages: 1,
      });
    }
    if (pathname === fields) {
      const responseStatus = status;
      reads.push(responseStatus);
      if (reads.length === 1) {
        started();
        await firstResult;
      }
      if (responseStatus !== 200) return route.fulfill({ status: responseStatus, json: {} });
      return json({
        data: [{ id: "sku", name: "stock_code", column_type: "text" }],
        total: 1,
        total_pages: 1,
      });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?table=inventory", origin).href);
  const panel = page.getByRole("region", { name: "warehouse.inventory" });
  return {
    page,
    panel,
    release,
    firstRead,
    reads,
    async refresh(nextStatus) {
      status = nextStatus;
      const response = page.waitForResponse(
        (reply) => new URL(reply.url()).pathname === fields && reply.status() === nextStatus,
      );
      if (mobile) {
        await page.getByRole("button", { name: en.common.actions, exact: true }).tap();
        await page.getByRole("menuitem", { name: en.common.refresh, exact: true }).tap();
      } else {
        await page
          .getByRole("button", { name: en.common.refresh, exact: true })
          .first()
          .press("Enter");
      }
      await response;
    },
  };
}

for (const mobile of [true, false]) {
  test(`${mobile ? "390px" : "1440px"} exposes distinct waiting, empty, denied and recovered field states without moving focus`, async (t) => {
    const { page, panel, release, firstRead, reads, refresh } = await fixture(t, mobile);
    await firstRead;
    const status = panel.getByRole("status");
    await status.waitFor();
    const live = await status.elementHandle();
    const region = panel.locator(".data-table-shell");
    const label = (copy) => `${en.tableInfo.columnTotal}: ${copy}`;
    async function expectStatus(copy) {
      await page.waitForFunction(({ element, value }) => element.textContent.trim() === value, {
        element: live,
        value: label(copy),
      });
      assert.ok((await panel.ariaSnapshot()).includes(label(copy)));
      assert.equal(await status.evaluate((node, original) => node === original, live), true);
    }

    await expectStatus(en.common.loading);
    assert.equal(await region.getAttribute("aria-busy"), "true");

    release();
    await expectStatus(en.common.total.replace("{total}", "1"));
    assert.equal(await region.getAttribute("aria-busy"), "false");

    const search = panel.getByRole("searchbox", { name: en.column.searchPlaceholder, exact: true });
    if (mobile) await search.tap();
    else await search.focus();
    await page.keyboard.insertText("no matching column");
    await expectStatus(en.tableInfo.noMatch);
    await panel.getByText(en.tableInfo.noMatch, { exact: true }).waitFor();
    assert.equal(await search.evaluate((node) => document.activeElement === node), true);

    await refresh(403);
    await expectStatus(en.common.noPermission);
    assert.equal(await panel.getByText(en.tableInfo.noMatch, { exact: true }).count(), 0);

    await refresh(503);
    await expectStatus(en.common.loadFailed);

    await refresh(200);
    await expectStatus(en.tableInfo.noMatch);
    await search.press("ControlOrMeta+A");
    await search.press("Backspace");
    await expectStatus(en.common.total.replace("{total}", "1"));
    assert.equal(await search.evaluate((node) => document.activeElement === node), true);
    assert.deepEqual(reads, [200, 403, 503, 200]);
  });
}
