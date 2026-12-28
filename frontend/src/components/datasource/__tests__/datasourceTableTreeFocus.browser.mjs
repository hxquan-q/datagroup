// Verify keyboard and touch workbench navigation against ordinary synthetic tables.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.TABLE_TREE_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const source = "/v1/data-sources/plant";
const tables = [
  { id: "west", name: "invoice", schema: "finance_west", description: "West branch details" },
  { id: "east", name: "invoice", schema: "finance_east", description: "East branch details" },
];
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.TABLE_TREE_CHROMIUM });
});
after(() => browser?.close());

async function workbench(t, { mobile = false, active = "east", seededTables = tables } = {}) {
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
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "table-tree-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", (route) => {
    const { pathname } = new URL(route.request().url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === source)
      return json({ id: "plant", name: "Plant", default_schema: "finance_west" });
    if (pathname === `${source}/tables`) {
      return json({
        data: seededTables.map((table) => ({ ...table, datasource_id: "plant" })),
        total: seededTables.length,
        total_pages: 1,
      });
    }
    for (const { id } of seededTables) {
      if (pathname === `${source}/tables/${id}/columns`) {
        columnReads.push(id);
        return json({
          data: [{ id: `${id}-ref`, name: `${id}_reference`, column_type: "text" }],
          total: 1,
          total_pages: 1,
        });
      }
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL(`/datasources/plant/tables?table=${active}`, origin).href);
  await page.getByRole("button", { name: `${active}_reference`, exact: true }).waitFor();
  return { page, columnReads };
}

async function enterFilteredTree(page, keyword) {
  const search = page
    .getByRole("navigation", { name: en.tableInfo.treeLabel })
    .getByRole("searchbox");
  await search.fill(keyword);
  const tree = page.getByRole("tree", { name: en.tableInfo.treeLabel });
  await tree.waitFor();
  await search.press("Tab");
  assert.equal(await tree.evaluate((node) => node === document.activeElement), true);
  return tree;
}

async function activeRow(tree) {
  return tree.evaluate((node) => {
    const id = node.getAttribute("aria-activedescendant");
    const row = id && document.getElementById(id);
    return row
      ? {
          title: row.querySelector("[title]")?.title ?? row.textContent.trim(),
          selected: row.getAttribute("aria-selected"),
        }
      : null;
  });
}

test("keyboard retains the selected schema table when it is still in the filtered directory", async (t) => {
  const { page, columnReads } = await workbench(t);
  const tree = await enterFilteredTree(page, "invoice");
  assert.deepEqual(await activeRow(tree), {
    title: "invoice · East branch details",
    selected: "true",
  });
  await tree.press("Enter");
  assert.equal(new URL(page.url()).searchParams.get("table"), "east");
  assert.deepEqual(columnReads, ["east"]);
  await tree.press("Home");
  await tree.press("ArrowDown");
  await tree.press("Enter");
  await page.getByRole("region", { name: "finance_west.invoice", exact: true }).waitFor();
  await page.getByRole("button", { name: "west_reference", exact: true }).waitFor();
  assert.deepEqual(columnReads, ["east", "west"]);
});

test("keyboard starts at the first matching schema when the selected table is filtered out", async (t) => {
  const { page, columnReads } = await workbench(t);
  const tree = await enterFilteredTree(page, "west branch");
  const row = await activeRow(tree);
  assert.ok(row && row.title.includes("finance_west") && row.selected === null);
  await tree.press("ArrowDown");
  await tree.press("Enter");
  await page.getByRole("button", { name: "west_reference", exact: true }).waitFor();
  assert.equal(new URL(page.url()).searchParams.get("table"), "west");
  assert.deepEqual(columnReads, ["east", "west"]);
});

test("clearing a 601-table filter restores the virtualized selection and the mounted field panel", async (t) => {
  const seededTables = Array.from({ length: 601 }, (_, index) => ({
    id: String(index),
    schema: "plant",
    name: `asset_${String(index).padStart(3, "0")}`,
    description: index < 2 ? "报修" : "",
  }));
  const { page, columnReads } = await workbench(t, { active: "599", seededTables });
  const originalUrl = page.url();
  const panel = page.getByRole("region", { name: "plant.asset_599" });
  const fieldFilter = panel.getByPlaceholder(en.column.searchPlaceholder);
  await fieldFilter.fill("599");
  const originalPanel = await panel.elementHandle();
  const directory = page.getByRole("navigation", { name: en.tableInfo.treeLabel });
  const search = directory.getByRole("searchbox");
  const clear = page.getByRole("button", { name: en.common.clearSearch, exact: true });
  const openMatch = page.getByRole("button", { name: en.tableInfo.openMatch, exact: true });
  await search.fill("   ");
  assert.equal(await panel.isVisible(), true);
  assert.equal(await clear.isVisible(), false);

  for (const keyword of ["报修", "missing-table"]) {
    await search.fill(keyword);
    await page.getByRole("heading", { name: en.tableInfo.outsideFilter }).waitFor();
    assert.equal(await panel.isVisible(), false);
    for (const name of [en.common.edit, en.tableInfo.syncColumns, en.common.remove]) {
      assert.equal(await page.getByRole("button", { name, exact: true }).isVisible(), false);
    }
    assert.equal(await openMatch.isVisible(), false);
    assert.equal(page.url(), originalUrl);
    assert.deepEqual(columnReads, ["599"]);
    if (keyword === "报修") {
      await search.press("Tab");
      await directory.getByRole("tree").press("Tab");
    } else {
      await search.press("Tab");
    }
    assert.equal(await clear.evaluate((node) => node === document.activeElement), true);
    await page.keyboard.press("Enter");
    await panel.waitFor();
    assert.equal(await panel.evaluate((node, original) => node === original, originalPanel), true);
    assert.equal(await fieldFilter.inputValue(), "599");
    assert.equal(await search.inputValue(), "");
    const tree = directory.getByRole("tree");
    const selected = tree.getByRole("treeitem", { selected: true });
    await selected.waitFor();
    assert.equal(await tree.evaluate((node) => node === document.activeElement), true);
    assert.deepEqual(await activeRow(tree), { title: "asset_599", selected: "true" });
    assert.equal(
      await selected.evaluate((node) => {
        const viewport = node.closest('[role="tree"]').getBoundingClientRect();
        const row = node.getBoundingClientRect();
        return row.top >= viewport.top && row.bottom <= viewport.bottom;
      }),
      true,
    );
    assert.equal(page.url(), originalUrl);
    assert.deepEqual(columnReads, ["599"]);
  }
});

test("the explicit keyboard action opens only the unique match", async (t) => {
  const { page, columnReads } = await workbench(t);
  const tree = await enterFilteredTree(page, "West branch");
  await tree.press("Tab");
  const openMatch = page.getByRole("button", { name: en.tableInfo.openMatch, exact: true });
  assert.equal(await openMatch.evaluate((node) => node === document.activeElement), true);
  assert.deepEqual(columnReads, ["east"]);
  await page.keyboard.press("Enter");
  await page.getByRole("button", { name: "west_reference", exact: true }).waitFor();
  assert.equal(await tree.evaluate((node) => node === document.activeElement), true);
  assert.equal((await activeRow(tree)).selected, "true");
  assert.equal(new URL(page.url()).searchParams.get("table"), "west");
  assert.deepEqual(columnReads, ["east", "west"]);
});

test("390px table selection resets the previous field filter and keeps actions tied to the new table", async (t) => {
  const { page, columnReads } = await workbench(t, { mobile: true, active: "west" });
  const filter = page.getByPlaceholder(en.column.searchPlaceholder);
  await filter.fill("not-a-field");
  await page.getByText(en.tableInfo.noMatch, { exact: true }).waitFor();
  const tablePicker = page.getByRole("combobox", { name: en.tableInfo.selectTable, exact: true });
  await tablePicker.focus();
  await tablePicker.selectOption("east");
  const panel = page.getByRole("region", { name: "finance_east.invoice" });
  await panel.getByRole("button", { name: "east_reference", exact: true }).waitFor();
  assert.equal(await filter.inputValue(), "");
  assert.equal(await tablePicker.evaluate((node) => node === document.activeElement), true);
  assert.deepEqual(columnReads, ["west", "east"]);
  await panel.getByRole("button", { name: en.common.edit, exact: true }).tap();
  const edit = page.getByRole("dialog", { name: en.common.edit, exact: true });
  assert.equal(await edit.getByRole("textbox").last().inputValue(), "East branch details");
});

test("the displayed schema-qualified name selects the unique result among two identical table names", async (t) => {
  const { page, columnReads } = await workbench(t, { active: "west" });
  const current = page.getByRole("region", { name: "finance_west.invoice" });
  const qualified = await current.getByTitle("finance_west.invoice", { exact: true }).textContent();
  const tree = await enterFilteredTree(page, `  ${qualified.trim().toUpperCase()}  `);
  const leaves = tree.locator('[role="treeitem"][aria-level="2"]');
  assert.equal(await leaves.count(), 1);
  assert.deepEqual(await activeRow(tree), {
    title: "invoice · West branch details",
    selected: "true",
  });
  assert.deepEqual(columnReads, ["west"]);

  await enterFilteredTree(page, "FiNaNcE_EaSt.InVoIcE");
  assert.equal(await leaves.count(), 1);
  assert.ok((await activeRow(tree)).title.startsWith("finance_east"));
  await tree.press("ArrowDown");
  await tree.press("Enter");
  await page.getByRole("button", { name: "east_reference", exact: true }).waitFor();
  assert.equal(new URL(page.url()).searchParams.get("table"), "east");
  assert.deepEqual(columnReads, ["west", "east"]);
});

test("schema punctuation and table spaces are matched as they are already displayed", async (t) => {
  const displayed = "Warehouse.V2-east.Invoice #1";
  const { page, columnReads } = await workbench(t, {
    seededTables: [{ id: "east", schema: "Warehouse.V2-east", name: "Invoice #1" }],
  });
  const headingName = page
    .getByRole("region", { name: displayed })
    .getByTitle(displayed, { exact: true });
  assert.equal((await headingName.textContent()).trim(), displayed);
  const tree = await enterFilteredTree(page, displayed);
  assert.deepEqual(await activeRow(tree), { title: "Invoice #1", selected: "true" });
  assert.deepEqual(columnReads, ["east"]);
});
