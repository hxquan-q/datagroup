// Use only the selected synthetic table's normal field collection; no permission probing.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.FIELD_STALE_LINK_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const columns = `${source}/tables/inventory/columns`;
const title = "Description link unavailable";
const clear = "Clear description link";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.FIELD_STALE_LINK_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, mobile, status = 200) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    isMobile: mobile,
    hasTouch: mobile,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(4500);
  const reads = [];
  const writes = [];
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "old-description-local-fixture");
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
    if (pathname.startsWith("/v1/data-sources/")) reads.push(pathname);
    if (pathname === source)
      return json({ id: "plant", name: "Plant", default_schema: "warehouse" });
    if (pathname === `${source}/tables`)
      return json({
        data: [{ id: "inventory", name: "inventory", schema: "warehouse", datasource_id: "plant" }],
        total: 1,
        total_pages: 1,
      });
    if (pathname === columns) {
      if (status !== 200) return route.fulfill({ status, json: {} });
      return json({
        // The table still contains this field; its previous description was cleared.
        data: [
          { id: "legacy", name: "existing_code", column_type: "text", description: " \n " },
          { id: "lot", name: "lot_number", column_type: "text", description: "Warehouse lot." },
        ],
        total: 2,
        total_pages: 1,
      });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(
    new URL(
      "/datasources/plant/tables?table=inventory&section=governance&fieldDescription=legacy#top",
      origin,
    ).href,
  );
  const panel = page.getByRole("region", { name: "warehouse.inventory" });
  return { page, panel, reads, writes };
}

for (const mobile of [true, false]) {
  test(`${mobile ? "390px touch" : "1440px keyboard"} can clear an expired description link without losing its table or filter`, async (t) => {
    const { page, panel, reads, writes } = await fixture(t, mobile);
    const alert = panel.getByRole("alert").filter({ hasText: title });
    await alert.waitFor();
    const search = panel.getByRole("searchbox", { name: en.column.searchPlaceholder, exact: true });
    await search.fill("exist");
    assert.equal(
      await page.getByRole("dialog", { name: en.column.viewDescription, exact: true }).count(),
      0,
    );
    const dismiss = alert.getByRole("button", { name: clear, exact: true });
    if (mobile) await dismiss.tap();
    else await dismiss.press("Enter");
    await alert.waitFor({ state: "hidden" });
    assert.equal(await panel.evaluate((region) => document.activeElement === region), true);
    const address = new URL(page.url());
    assert.equal(address.searchParams.has("fieldDescription"), false);
    assert.equal(address.searchParams.get("table"), "inventory");
    assert.equal(address.searchParams.get("section"), "governance");
    assert.equal(address.hash, "#top");
    assert.equal(await search.inputValue(), "exist");
    await panel.getByRole("button", { name: "existing_code", exact: true }).waitFor();
    assert.deepEqual([...reads].sort(), [source, `${source}/tables`, columns].sort());
    assert.deepEqual(writes, []);
  });
}

test("a failed field collection read is not misreported as an expired description", async (t) => {
  const { panel, reads, writes } = await fixture(t, false, 503);
  await panel.getByText(en.common.loadFailed, { exact: true }).waitFor();
  assert.equal(await panel.getByText(title, { exact: true }).count(), 0);
  assert.deepEqual([...reads].sort(), [source, `${source}/tables`, columns].sort());
  assert.deepEqual(writes, []);
});
