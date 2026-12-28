// Drive the table directory's real text field and native mobile picker with loopback data.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.TABLE_DIRECTORY_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const labSource = "/v1/data-sources/lab";
const tables = [
  { id: "west", name: "invoice", schema: "finance_west", description: "West branch" },
  { id: "east", name: "invoice", schema: "finance_east", description: "East branch" },
];
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.TABLE_DIRECTORY_CHROMIUM });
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
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "table-directory-filter-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", (route) => {
    const { pathname } = new URL(route.request().url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === "/v1/data-sources")
      return json({
        data: [
          { id: "plant", name: "Plant", type: "POSTGRESQL" },
          { id: "lab", name: "Laboratory", type: "POSTGRESQL" },
        ],
        total: 2,
        total_pages: 1,
      });
    if (pathname === labSource)
      return json({ id: "lab", name: "Laboratory", default_schema: "devices" });
    if (pathname === `${labSource}/tables`)
      return json({
        data: [{ id: "lab-cal", name: "calibration", schema: "devices", datasource_id: "lab" }],
        total: 1,
        total_pages: 1,
      });
    if (pathname === `${labSource}/tables/lab-cal/columns`) {
      columnReads.push("lab-cal");
      return json({
        data: [{ id: "lab-ref", name: "lab_reference", column_type: "text" }],
        total: 1,
        total_pages: 1,
      });
    }

    if (pathname === source)
      return json({ id: "plant", name: "Plant", default_schema: "finance_east" });
    if (pathname === `${source}/tables`)
      return json({
        data: tables.map((table) => ({ ...table, datasource_id: "plant" })),
        total: 2,
        total_pages: 1,
      });
    for (const { id } of tables) {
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
  await page.goto(new URL("/datasources/plant/tables?table=east", origin).href);
  await page.getByRole("button", { name: "east_reference", exact: true }).waitFor();
  const directory = page.getByRole("navigation", { name: en.tableInfo.treeLabel });
  return { page, directory, search: directory.getByRole("searchbox"), columnReads };
}

async function typeFilter(page, search, keyword) {
  await search.press("ControlOrMeta+A");
  if (keyword) await page.keyboard.insertText(keyword);
  else await search.press("Backspace");
}

test("390px can narrow a grouped native table directory without changing the active table until selection", async (t) => {
  const { page, directory, search, columnReads } = await fixture(t, true);
  const picker = directory.getByRole("combobox", { name: en.tableInfo.selectTable, exact: true });
  await search.tap();
  await typeFilter(page, search, "WEST branch");
  await directory
    .getByText(en.tableInfo.treeMatches.replace("{count}", "1"), { exact: true })
    .waitFor();
  assert.deepEqual(
    await picker.locator("optgroup").evaluateAll((groups) => groups.map((group) => group.label)),
    ["finance_west"],
  );
  assert.equal(await picker.inputValue(), "");
  assert.equal(new URL(page.url()).searchParams.get("table"), "east");
  assert.deepEqual(columnReads, ["east"]);

  await picker.selectOption("west");
  await page.getByRole("button", { name: "west_reference", exact: true }).waitFor();
  assert.equal(await picker.inputValue(), "west");
  assert.equal(await search.inputValue(), "WEST branch");
  assert.deepEqual(columnReads, ["east", "west"]);

  await search.tap();
  await typeFilter(page, search, "no matching table");
  await directory.getByText(en.tableInfo.noMatch, { exact: true }).waitFor();
  assert.equal(await picker.isDisabled(), true);
  assert.equal(new URL(page.url()).searchParams.get("table"), "west");

  await typeFilter(page, search, "");
  await directory
    .getByText(en.tableInfo.treeSummary.replace("{tables}", "2").replace("{schemas}", "2"), {
      exact: true,
    })
    .waitFor();
  assert.equal(await picker.isEnabled(), true);
  assert.equal(await picker.inputValue(), "west");
  assert.equal(await picker.locator("optgroup").count(), 2);
  assert.deepEqual(columnReads, ["east", "west"]);
});

test("1440px keyboard can clear a directory filter and re-enter the already selected table", async (t) => {
  const { page, directory, search, columnReads } = await fixture(t, false);
  await search.click();
  await typeFilter(page, search, "West branch");
  const tree = directory.getByRole("tree");
  await tree.getByText("West branch", { exact: true }).waitFor();
  assert.equal(await tree.getByText("East branch", { exact: true }).count(), 0);
  await typeFilter(page, search, "");
  await tree.getByText("East branch", { exact: true }).waitFor();
  await search.press("Tab");
  assert.equal(await tree.evaluate((node) => node === document.activeElement), true);
  const selected = await tree.evaluate((node) =>
    document
      .getElementById(node.getAttribute("aria-activedescendant"))
      ?.getAttribute("aria-selected"),
  );
  assert.equal(selected, "true");
  await tree.press("Enter");
  assert.equal(new URL(page.url()).searchParams.get("table"), "east");
  assert.deepEqual(columnReads, ["east"]);
});

for (const mobile of [true, false]) {
  test(`${mobile ? "390px" : "1440px"} opens another source with a fresh directory filter`, async (t) => {
    const { page, directory, search, columnReads } = await fixture(t, mobile);
    await search.fill("West branch");
    assert.equal(await search.inputValue(), "West branch");

    const back = page.getByRole("link", { name: en.layout.side.dataSources, exact: true }).first();
    if (mobile) await back.tap();
    else await back.click();
    const nextSource = page.getByRole("link", { name: "Laboratory", exact: true });
    assert.equal(
      new URL(await nextSource.getAttribute("href"), origin).pathname,
      "/datasources/lab/tables",
    );
    if (mobile) await nextSource.tap();
    else await nextSource.press("Enter");

    await page.getByRole("button", { name: "lab_reference", exact: true }).waitFor();
    assert.equal(new URL(page.url()).pathname, "/datasources/lab/tables");
    assert.equal(await search.inputValue(), "");
    assert.deepEqual(columnReads, ["east", "lab-cal"]);
    if (mobile) {
      const picker = directory.getByRole("combobox", {
        name: en.tableInfo.selectTable,
        exact: true,
      });
      assert.equal(await picker.inputValue(), "lab-cal");
    } else {
      await directory.getByRole("tree").getByText("calibration", { exact: true }).waitFor();
    }
  });
}
