// Exercise the real values dialog and keyboard pagination against a loopback API.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.VALUE_FILTER_PAGER_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const source = "/v1/data-sources/plant";
const columns = `${source}/tables/orders/columns`;
const values = `${columns}/order-status/values`;
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.VALUE_FILTER_PAGER_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const requests = [];
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "value-pager-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const { pathname, searchParams } = new URL(req.url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === source) return json({ id: "plant", name: "Plant", default_schema: "sample" });
    if (pathname === `${source}/tables`)
      return json({
        data: [{ id: "orders", name: "orders", datasource_id: "plant", schema: "sample" }],
        total: 1,
        total_pages: 1,
      });
    if (pathname === columns)
      return json({
        data: [
          {
            id: "order-status",
            name: "order_status",
            column_type: "text",
            extract_value_enabled: true,
          },
        ],
        total: 1,
        total_pages: 1,
      });
    if (pathname === values) {
      const keyword = searchParams.get("keyword") ?? "";
      const page = Number(searchParams.get("page"));
      const size = Number(searchParams.get("size"));
      requests.push({ keyword, page, size });
      return json({
        data:
          keyword === "narrow" && page > 1
            ? []
            : [
                {
                  id: `value-${page}`,
                  value: keyword === "narrow" ? "Only match" : `Page ${page} row`,
                  synonyms: [],
                },
              ],
        total: keyword === "narrow" ? 1 : 21,
        page,
        size,
      });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?table=orders&section=values", origin).href);
  await page.getByRole("button", { name: en.column.manageValues, exact: true }).click();
  const dialog = page.getByRole("dialog", {
    name: en.column.manageValuesTitle.replace("{columnName}", "order_status"),
  });
  await dialog.getByText("Page 1 row", { exact: true }).waitFor();
  const search = dialog.getByPlaceholder(en.column.valueSearchPlaceholder);
  const next = dialog.getByRole("button", { name: "Go to next page", exact: true });
  return { dialog, next, page, requests, search };
}

test("a keyboard pager action during a new filter cannot request an empty later page", async (t) => {
  const { dialog, next, page, requests, search } = await fixture(t);
  // The first read for the new filter must belong to its first page, even before debounce.
  const requested = page.waitForRequest(
    (request) => new URL(request.url()).searchParams.get("keyword") === "narrow",
  );
  await search.fill("narrow");
  await next.press("Enter");
  const first = new URL((await requested).url());
  assert.equal(first.searchParams.get("page"), "1");
  await dialog.getByText("Only match", { exact: true }).waitFor();
  assert.equal(await dialog.getByText(en.column.noValueSearchResult, { exact: true }).count(), 0);
  assert.deepEqual(requests, [
    { keyword: "", page: 1, size: 10 },
    { keyword: "narrow", page: 1, size: 10 },
  ]);
});

test("ordinary keyboard paging and a later filter still operate on the expected pages", async (t) => {
  const { dialog, next, requests, search } = await fixture(t);
  await next.press("Enter");
  await dialog.getByText("Page 2 row", { exact: true }).waitFor();
  await search.fill("narrow");
  await dialog.getByText("Only match", { exact: true }).waitFor();
  assert.deepEqual(
    requests.map(({ keyword, page }) => [keyword, page]),
    [
      ["", 1],
      ["", 2],
      ["narrow", 1],
    ],
  );
});
