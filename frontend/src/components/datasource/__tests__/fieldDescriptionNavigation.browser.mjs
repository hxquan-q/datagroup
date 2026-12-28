// Read already loaded field descriptions in the actual browser without a database or network dependency.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.FIELD_DESCRIPTION_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const columns = `${source}/tables/inventory/columns`;
const field = "stock_code";
const table = "warehouse.inventory";
const first = "开头：这个库存编码用于识别已入库货品。";
const last = "尾段：此说明的末尾必须完整可见，复制时保留换行。";
const description = [
  first,
  "",
  ...Array.from(
    { length: 15 },
    (_, index) =>
      `第 ${index + 1} 段：登记货品时标明批次与货位，以便班次交接。这是正常字典备注，不会修改记录。`,
  ),
  "",
  last,
].join("\n");

const labels = {
  en: {
    reader: "Read field description",
    open: `Read description for ${field}`,
  },
  zh: { reader: "查看字段说明", open: `查看 ${field} 的说明` },
};
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.FIELD_DESCRIPTION_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, mobile, locale = mobile ? "zh" : "en", options = {}) {
  const additional = {
    id: "extra",
    name: "备件_㐀_emoji_👩🏾‍🔧",
    column_type: "text",
    description: "首段 Δ 👨‍👩‍👧‍👦\n\n分行，é 和 é 保留。\n尾段你好。",
  };
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    isMobile: mobile,
    hasTouch: mobile,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(5000);
  const reads = [];
  const writes = [];
  await page.addInitScript((selected) => {
    localStorage.setItem("access_token", "field-description-browser-fixture");
    localStorage.setItem("locale", selected);
  }, locale);
  await page.route("**/v1/**", (route) => {
    const request = route.request();
    const { pathname } = new URL(request.url());
    const json = (body) => route.fulfill({ json: body });
    if (request.method() === "HEAD" && pathname === "/v1/acls/DATA_SOURCE/plant")
      return route.fulfill({ status: 403 });
    if (request.method() !== "GET") {
      writes.push(pathname);
      return route.fulfill({ status: 405, json: {} });
    }
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === "/v1/data-sources")
      return json({
        data: [
          { id: "plant", name: "Plant catalog", type: "POSTGRESQL", default_schema: "warehouse" },
        ],
        total: 1,
        total_pages: 1,
      });
    if (pathname === source)
      return json({ id: "plant", name: "Plant catalog", default_schema: "warehouse" });
    if (pathname === `${source}/tables`) {
      const data = ["inventory", "shipments"].map((name) => ({
        id: name,
        name,
        schema: "warehouse",
        datasource_id: "plant",
      }));
      return json({ data, total: data.length, total_pages: 1 });
    }
    if (pathname === `${source}/tables/shipments/columns`)
      return json({ data: [additional], total: 1, total_pages: 1 });
    if (pathname === columns) {
      reads.push(pathname);
      return json({
        data: [
          { id: "sku", name: field, column_type: "text", description },
          additional,
          { id: "pending", name: "pending_note", column_type: "text", description: " \n \t " },
        ],
        total: 3,
        total_pages: 1,
      });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  const section = mobile ? "governance" : "structure";
  if (options.startFromList) {
    await page.goto(new URL("/datasources", origin).href);
    await page.getByRole("link", { name: "Plant catalog", exact: true }).tap();
  } else {
    const url = new URL(`/datasources/plant/tables?table=inventory&section=${section}`, origin);
    if (options.directDescription)
      url.searchParams.set("fieldDescription", options.directDescription);
    await page.goto(url.href);
  }
  const panel = page.getByRole("region", { name: table, exact: true });
  if (!options.directDescription)
    await panel.getByRole("button", { name: field, exact: true }).waitFor();
  return {
    page,
    panel,
    additional,
    copy: locale === "zh" ? zh : en,
    labels: labels[locale],
    reads,
    writes,
  };
}

test("Unicode selection follows the actual row after Escape and tapping Close", async (t) => {
  const { page, panel, copy, labels, reads, additional } = await fixture(t, true);
  const search = panel.getByRole("searchbox", { name: copy.column.searchPlaceholder });
  const firstOpener = panel.getByRole("button", { name: labels.open, exact: true });
  await search.fill("stock");
  await firstOpener.tap();
  const dialog = page.getByRole("dialog", { name: labels.reader, exact: true });
  const text = dialog.getByRole("region", { name: copy.column.description });
  assert.equal(await text.textContent(), description);
  await page.keyboard.press("Escape");
  await dialog.waitFor({ state: "hidden" });
  assert.equal(await search.inputValue(), "stock");
  await search.fill("👩🏾‍🔧");
  const other = panel.getByRole("button", {
    name: copy.column.viewDescriptionFor.replace("{name}", additional.name),
    exact: true,
  });
  await other.tap();
  assert.equal(await text.textContent(), additional.description);
  await dialog
    .locator('[data-slot="dialog-footer"]')
    .getByRole("button", { name: copy.common.close, exact: true })
    .tap();
  await dialog.waitFor({ state: "hidden" });
  assert.equal(await search.inputValue(), "👩🏾‍🔧");
  assert.deepEqual(reads, [columns]);
});

test("mobile browser Back closes the current reader before leaving the filtered workbench", async (t) => {
  const { page, panel, copy, labels, reads, writes } = await fixture(t, true, "zh", {
    startFromList: true,
  });
  const search = panel.getByRole("searchbox", { name: copy.column.searchPlaceholder });
  await search.fill("stock");
  await panel.getByRole("button", { name: labels.open, exact: true }).tap();
  await page.getByRole("dialog", { name: labels.reader, exact: true }).waitFor();
  const reader = page.getByRole("dialog", { name: labels.reader, exact: true });
  await page.goBack();
  await reader.waitFor({ state: "hidden" });
  assert.equal(new URL(page.url()).pathname.replace(/\/$/, ""), "/datasources/plant/tables");
  assert.equal(await search.inputValue(), "stock");
  await page.goForward();
  await reader.waitFor();
  assert.equal(
    await reader.getByRole("region", { name: copy.column.description }).textContent(),
    description,
  );
  await page.keyboard.press("Escape");
  await reader.waitFor({ state: "hidden" });
  assert.equal(await search.inputValue(), "stock");
  assert.deepEqual(reads, [columns]);
  assert.deepEqual(writes, []);
  await page.goBack();
  assert.equal(new URL(page.url()).pathname, "/datasources");
});

test("closing a pasted description link clears only its own query without leaving the table", async (t) => {
  const { page, copy, labels, reads, writes } = await fixture(t, false, "en", {
    directDescription: "sku",
  });
  const dialog = page.getByRole("dialog", { name: labels.reader, exact: true });
  assert.equal(
    await dialog.getByRole("region", { name: copy.column.description }).textContent(),
    description,
  );
  await dialog
    .locator('[data-slot="dialog-footer"]')
    .getByRole("button", { name: copy.common.close, exact: true })
    .press("Enter");
  await dialog.waitFor({ state: "hidden" });
  const url = new URL(page.url());
  assert.equal(url.pathname.replace(/\/$/, ""), "/datasources/plant/tables");
  assert.equal(url.searchParams.get("table"), "inventory");
  assert.equal(url.searchParams.has("fieldDescription"), false);
  assert.deepEqual(reads, [columns]);
  assert.deepEqual(writes, []);
});

for (const switchTable of [false, true]) {
  test(`a replayed field link reveals its table after ${switchTable ? "selecting another table" : "filtering"}`, async (t) => {
    const { page, panel, copy, labels, reads, writes } = await fixture(t, false);
    const reader = page.getByRole("dialog", { name: labels.reader, exact: true });
    await panel.getByRole("button", { name: labels.open, exact: true }).click();
    await reader.waitFor();
    await page.goBack();
    await reader.waitFor({ state: "hidden" });
    const search = page.getByPlaceholder(copy.tableInfo.treeSearchPlaceholder);
    await search.fill(switchTable ? "shipments" : "unrelated");
    if (switchTable) {
      await page.getByRole("button", { name: copy.tableInfo.openMatch, exact: true }).click();
      await page.getByRole("region", { name: "warehouse.shipments", exact: true }).waitFor();
    } else await page.getByText(copy.tableInfo.outsideFilter, { exact: true }).waitFor();
    await page.goForward();
    await reader.waitFor();
    assert.equal(new URL(page.url()).searchParams.get("table"), "inventory");
    assert.equal(await search.inputValue(), "");
    assert.equal(
      await reader.getByRole("region", { name: copy.column.description }).textContent(),
      description,
    );
    await page.keyboard.press("Escape");
    await reader.waitFor({ state: "hidden" });
    if (switchTable) {
      await page.getByRole("region", { name: "warehouse.shipments", exact: true }).waitFor();
      assert.equal(new URL(page.url()).searchParams.get("table"), "shipments");
      await page.locator('[role="tree"]:focus').waitFor();
    } else await panel.waitFor();
    assert.deepEqual(reads, [columns]);
    assert.deepEqual(writes, []);
  });
}

for (const mobile of [true, false]) {
  test(`${mobile ? "390px touch" : "1440px keyboard"} can replay a reader URL after narrowing the field filter`, async (t) => {
    const { page, panel, copy, labels, reads, writes } = await fixture(t, mobile);
    const filter = panel.getByRole("searchbox", { name: copy.column.searchPlaceholder });
    const opener = panel.getByRole("button", { name: labels.open, exact: true });
    const reader = page.getByRole("dialog", { name: labels.reader, exact: true });
    await filter.fill("stock");
    if (mobile) await opener.tap();
    else await opener.press("Enter");
    await reader.waitFor();

    await page.goBack();
    await reader.waitFor({ state: "hidden" });
    await filter.fill("pending");
    await panel.getByRole("button", { name: "pending_note", exact: true }).waitFor();
    await opener.waitFor({ state: "hidden" });

    await page.goForward();
    const linked = new URL(page.url());
    assert.equal(linked.searchParams.get("fieldDescription"), "sku");
    assert.equal(linked.searchParams.get("table"), "inventory");
    await reader.waitFor();
    assert.equal(
      await reader.getByRole("region", { name: copy.column.description }).textContent(),
      description,
    );
    if (mobile) {
      await reader
        .locator('[data-slot="dialog-footer"]')
        .getByRole("button", { name: copy.common.close, exact: true })
        .tap();
    } else {
      await page.keyboard.press("Escape");
    }
    await reader.waitFor({ state: "hidden" });
    assert.equal(new URL(page.url()).searchParams.has("fieldDescription"), false);
    assert.equal(await filter.inputValue(), "pending");
    await panel.getByRole("button", { name: "pending_note", exact: true }).waitFor();
    assert.equal(await opener.count(), 0);
    const input = await filter.elementHandle();
    await page.waitForFunction((fieldSearch) => document.activeElement === fieldSearch, input);
    assert.deepEqual(reads, [columns]);
    assert.deepEqual(writes, []);
  });
}
