// Open `?table=&column=` links against a loopback preview with a synthetic, read-only source.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.COLUMN_LINK_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const tableId = "west-inventory";
const tableName = "warehouse_west.inventory";
const target = "stock_33";

let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.COLUMN_LINK_CHROMIUM });
});
after(() => browser?.close());

async function open(t, mobile, query) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1366, height: 768 },
    isMobile: mobile,
    hasTouch: mobile,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(5000);
  const writes = [];
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "column-link-local-fixture");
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
    if (pathname === `${source}/tables/${tableId}/columns`) {
      const data = Array.from({ length: 45 }, (_, index) => ({
        id: `stock-${index + 1}`,
        name: `stock_${index + 1}`,
        column_type: "text",
        description: "Stock entry",
      }));
      return json({ data, total: data.length, total_pages: 1 });
    }
    if (pathname === `${source}/tables/east-inventory/columns`)
      return json({ data: [{ id: "bin", name: "bin", column_type: "text" }], total: 1 });
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL(`/datasources/plant/tables?${query}`, origin).href);
  const panel = page.getByRole("region", { name: tableName, exact: true });
  return { page, panel, writes, errors };
}

/** Whether the element is fully inside the window and every scrolling ancestor. */
function fullyVisible(element) {
  const rect = element.getBoundingClientRect();
  const inside = (box) => rect.top >= box.top - 1 && rect.bottom <= box.bottom + 1;
  if (!inside({ top: 0, bottom: window.innerHeight })) return false;
  for (let node = element.parentElement; node; node = node.parentElement) {
    const { overflowY } = getComputedStyle(node);
    if (/auto|scroll|hidden/.test(overflowY) && !inside(node.getBoundingClientRect())) return false;
  }
  return true;
}

for (const mobile of [false, true]) {
  test(`${mobile ? "390px touch" : "1366px keyboard"} column link opens the field's page, highlights it and focuses its name`, async (t) => {
    const { page, panel, writes, errors } = await open(
      t,
      mobile,
      `table=${tableId}&column=${target}`,
    );
    const name = panel.getByRole("button", { name: target, exact: true });
    await name.waitFor();
    assert.equal(await panel.getByRole("button", { name: "stock_1", exact: true }).count(), 0);
    const row = panel.locator("tr.column-link-target");
    assert.equal(await row.count(), 1);
    assert.equal(await row.getByRole("button", { name: target, exact: true }).count(), 1);
    await page.waitForFunction(
      (label) => document.activeElement?.textContent?.trim() === label,
      target,
    );
    assert.equal(await row.evaluate(fullyVisible), true);
    const other = panel.locator("tr", {
      has: page.getByRole("button", { name: "stock_34", exact: true }),
    });
    const background = (locator) =>
      locator
        .locator("td")
        .first()
        .evaluate((cell) => getComputedStyle(cell).backgroundColor);
    assert.notEqual(await background(row), await background(other));
    assert.equal(await panel.getByText(/Field .* not found/).count(), 0);
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

test("a column link reveals its field through a search that hides it", async (t) => {
  const { page, panel } = await open(t, false, `table=${tableId}`);
  const search = panel.getByRole("searchbox", { name: en.column.searchPlaceholder, exact: true });
  await panel.getByRole("button", { name: "stock_1", exact: true }).waitFor();
  await search.fill("stock_2");
  // An in-app link to the page that is already open keeps the panel and its search.
  await page.evaluate(
    (column) =>
      document.querySelector("#app").__vue_app__.config.globalProperties.$router.push({
        query: { ...Object.fromEntries(new URLSearchParams(location.search)), column },
      }),
    target,
  );
  await panel
    .locator("tr.column-link-target")
    .getByRole("button", { name: target, exact: true })
    .waitFor();
  assert.equal(await search.inputValue(), "");
  assert.equal(await search.evaluate((input) => document.activeElement === input), true);
});

test("opening a field description from a column link drops the link and survives a reload", async (t) => {
  const { page, panel, errors } = await open(t, false, `table=${tableId}&column=${target}`);
  await panel.locator("tr.column-link-target").waitFor();
  await panel
    .getByRole("searchbox", { name: en.column.searchPlaceholder, exact: true })
    .fill("stock_1");
  await panel
    .getByRole("button", {
      name: en.column.viewDescriptionFor.replace("{name}", "stock_1"),
      exact: true,
    })
    .press("Enter");
  const reader = page.getByRole("dialog", { name: en.column.viewDescription, exact: true });
  await reader.getByText(`${tableName} / stock_1`, { exact: true }).waitFor();
  const address = new URL(page.url());
  assert.equal(address.searchParams.has("column"), false);
  assert.equal(address.searchParams.get("fieldDescription"), "stock-1");
  await page.reload();
  await reader.getByText(`${tableName} / stock_1`, { exact: true }).waitFor();
  assert.deepEqual(errors, []);
});

test("a missing column shows a notice that clears the link and keeps the table", async (t) => {
  const { page, panel, writes, errors } = await open(
    t,
    false,
    `table=${tableId}&column=ghost&section=governance`,
  );
  const notice = panel
    .getByRole("alert")
    .filter({ hasText: en.datasource.columnLink.unavailable.replace("{name}", "ghost") });
  await notice.waitFor();
  assert.equal(await panel.locator("tr.column-link-target").count(), 0);
  await notice
    .getByRole("button", { name: en.datasource.columnLink.clear, exact: true })
    .press("Enter");
  await notice.waitFor({ state: "hidden" });
  assert.equal(await panel.evaluate((region) => document.activeElement === region), true);
  const address = new URL(page.url());
  assert.equal(address.searchParams.has("column"), false);
  assert.equal(address.searchParams.get("table"), tableId);
  assert.equal(address.searchParams.get("section"), "governance");
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

test("choosing another table drops the column link", async (t) => {
  const { page, panel } = await open(t, false, `table=${tableId}&column=${target}`);
  await panel.locator("tr.column-link-target").waitFor();
  await page
    .getByRole("tree", { name: en.tableInfo.treeLabel })
    .locator('[role="treeitem"][aria-level="2"][aria-selected="false"]')
    .click();
  await page.waitForURL((url) => url.searchParams.get("table") === "east-inventory");
  assert.equal(new URL(page.url()).searchParams.has("column"), false);
  const east = page.getByRole("region", { name: "warehouse_east.inventory", exact: true });
  await east.getByRole("button", { name: "bin", exact: true }).waitFor();
  assert.equal(await east.getByRole("alert").count(), 0);
});
