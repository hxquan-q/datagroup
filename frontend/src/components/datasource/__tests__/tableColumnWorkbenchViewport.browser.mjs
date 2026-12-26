// Drive the table workbench through touch and desktop pointer input with a loopback fixture.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.COLUMN_WORKBENCH_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const columns = `${source}/tables/orders/columns`;
const rows = Array.from({ length: 21 }, (_, i) => ({
  id: `column-${i + 1}`,
  name: `field_${i + 1}`,
  column_type: "text",
  extract_value_enabled: true,
}));
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.COLUMN_WORKBENCH_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, mobile, listedRows = rows, locale = "en") {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    isMobile: mobile,
    hasTouch: mobile,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(5000);
  const lookedUp = [];
  await page.addInitScript((locale) => {
    localStorage.setItem("access_token", "column-workbench-browser-fixture");
    localStorage.setItem("locale", locale);
  }, locale);
  await page.route("**/v1/**", (route) => {
    const { pathname } = new URL(route.request().url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === source) return json({ id: "plant", name: "Plant" });
    if (pathname === `${source}/tables`)
      return json({
        data: [{ id: "orders", name: "orders", datasource_id: "plant", schema: "sample" }],
        total: 1,
        total_pages: 1,
      });
    if (pathname === columns) return json({ data: listedRows, total: listedRows.length });
    if (pathname.startsWith(`${columns}/`) && pathname.endsWith("/values")) {
      lookedUp.push(pathname);
      return json({ data: [{ id: "ready", value: "Ready", synonyms: [] }], total: 1 });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?table=orders&section=values", origin).href);
  return { page, panel: page.getByRole("region", { name: "sample.orders" }), lookedUp };
}

async function openValues(page, panel, index, mobile, copy = en) {
  const row = panel
    .getByRole("row")
    .filter({ has: page.getByText(`field_${index}`, { exact: true }) });
  const manage = row.getByRole("button", { name: copy.column.manageValues, exact: true });
  if (mobile) await manage.tap();
  else await manage.click();
  const dialog = page.getByRole("dialog", {
    name: copy.column.manageValuesTitle.replace("{columnName}", `field_${index}`),
  });
  await dialog.getByText("Ready", { exact: true }).waitFor();
  if (mobile) {
    const viewport = page.viewportSize();
    const box = await dialog.boundingBox();
    assert.ok(box && box.x >= -1 && box.x + box.width <= viewport.width + 1);
  }
  return dialog;
}

test("1440px desktop caps a long column list and only scrolls the table body", async (t) => {
  const { panel } = await fixture(t, false);
  await panel.getByText("field_20", { exact: true }).waitFor();
  const body = panel.locator(".data-table-body");
  const footer = panel.locator(".data-table-footer");
  const start = await footer.boundingBox();
  const workbench = await panel.boundingBox();
  assert.ok(start && workbench);
  assert.ok(Math.abs(start.y + start.height - (workbench.y + workbench.height)) <= 2);
  assert.ok(await body.evaluate((el) => el.scrollHeight > el.clientHeight));
  await body.evaluate((el) => {
    el.scrollTop = el.scrollHeight;
  });
  assert.ok(await body.evaluate((el) => el.scrollTop > 0));
  assert.equal((await footer.boundingBox()).y, start.y);
});

test("1440px desktop stretches a short column list to the workbench bottom", async (t) => {
  const { panel } = await fixture(t, false, rows.slice(0, 2));
  await panel.getByText("field_2", { exact: true }).waitFor();
  const footer = await panel.locator(".data-table-footer").boundingBox();
  const lastRow = await panel.locator(".ep-table__body tbody tr").last().boundingBox();
  const workbench = await panel.boundingBox();
  assert.ok(footer && lastRow && workbench);
  assert.ok(footer.y >= lastRow.y + lastRow.height - 1, "pagination starts below the last row");
  assert.ok(footer.y - (lastRow.y + lastRow.height) > 40, "short table body fills the panel");
  assert.ok(
    Math.abs(footer.y + footer.height - (workbench.y + workbench.height)) <= 2,
    "pagination docks at the workbench bottom",
  );
});

test("390px touch can open the only column's values, with the footer below the row", async (t) => {
  const { page, panel, lookedUp } = await fixture(t, true, rows.slice(0, 1));
  await openValues(page, panel, 1, true);
  assert.deepEqual(lookedUp, [`${columns}/column-1/values`]);
});

for (const mobile of [true, false]) {
  test(`${mobile ? "390px touch" : "1440px desktop"} can page columns and open the actual next-page row`, async (t) => {
    const { page, panel, lookedUp } = await fixture(t, mobile);
    await panel.getByText("field_20", { exact: true }).waitFor();
    const next = panel.locator(".data-table-pagination .btn-next");
    if (mobile) await next.tap();
    else await next.click();
    await openValues(page, panel, 21, mobile);
    assert.equal(await panel.getByText("field_20", { exact: true }).count(), 0);
    assert.deepEqual(lookedUp, [`${columns}/column-21/values`]);
  });
}

for (const { mobile, locale, copy } of [
  { mobile: true, locale: "en", copy: en },
  { mobile: true, locale: "zh", copy: zh },
  { mobile: false, locale: "en", copy: en },
]) {
  test(`${mobile ? "390px touch" : "1440px desktop"} ${locale} has a usable value search next to both actions`, async (t) => {
    const { page, panel } = await fixture(t, mobile, rows.slice(0, 1), locale);
    const dialog = await openValues(page, panel, 1, mobile, copy);
    const visibleInput = dialog.getByPlaceholder(copy.column.valueSearchPlaceholder);
    const bounds = await visibleInput.boundingBox();
    assert.ok(
      bounds &&
        bounds.width >= 95 &&
        bounds.x >= 0 &&
        bounds.x + bounds.width <= page.viewportSize().width,
      `Search has no usable input width: ${JSON.stringify(bounds)}`,
    );
    if (mobile) await visibleInput.tap();
    else await visibleInput.click();
    const request = page.waitForRequest((req) => {
      const url = new URL(req.url());
      return (
        url.pathname === `${columns}/column-1/values` && url.searchParams.get("keyword") === "ready"
      );
    });
    await page.keyboard.insertText("ready");
    await request;
    for (const name of [copy.column.extractButton, copy.column.manualAdd]) {
      const button = dialog.getByRole("button", { name, exact: true });
      assert.ok(await button.isVisible());
      const box = await button.boundingBox();
      assert.ok(box && box.x >= 0 && box.x + box.width <= page.viewportSize().width);
    }
  });
}

for (const section of ["structure", "governance", "values"]) {
  test(`1366px desktop keeps ${section} field rows aligned with the compact tree`, async (t) => {
    const { page, panel } = await fixture(t, false);
    await page.setViewportSize({ width: 1366, height: 768 });
    await page.goto(
      new URL(`/datasources/plant/tables?table=orders&section=${section}`, origin).href,
    );
    await panel.getByText("field_1", { exact: true }).waitFor();
    const tree = await page.locator(".tree-row.is-table").first().boundingBox();
    const header = await panel.locator(".ep-table__header tr").first().boundingBox();
    const field = await panel.locator(".ep-table__body tr").first().boundingBox();
    assert.equal(tree?.height, 28);
    assert.equal(header?.height, 32);
    assert.equal(field?.height, 28);
  });
}
