// Real touch UI with a short viewport and a normal multilingual field description.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.FIELD_DESCRIPTION_SHORT_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const source = "/v1/data-sources/plant";
const columns = `${source}/tables/inventory/columns`;
const table = "多仓库存版本批次及产线领用记录".repeat(4);
const field = "零件版本与来料检验抽样批次说明".repeat(3);
const suffix = "最后一行：可以滚动后阅读全文。";
const description = `${"一段库存说明保留在字典中。\n".repeat(30)}${suffix}`;
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.FIELD_DESCRIPTION_SHORT_CHROMIUM });
});
after(() => browser?.close());

test("a short touch viewport keeps footer controls reachable without clipping the long text", async (t) => {
  const context = await browser.newContext({
    viewport: { width: 390, height: 390 },
    isMobile: true,
    hasTouch: true,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  await context.grantPermissions(["clipboard-read", "clipboard-write"], { origin: origin.origin });
  const page = await context.newPage();
  const reads = [];
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "short-description-fixture");
    localStorage.setItem("locale", "zh");
  });
  await page.route("**/v1/**", (route) => {
    const { pathname } = new URL(route.request().url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === source) return json({ id: "plant", name: "Plant" });
    if (pathname === `${source}/tables`) {
      return json({
        data: [{ id: "inventory", name: table, schema: "warehouse", datasource_id: "plant" }],
        total: 1,
        total_pages: 1,
      });
    }
    if (pathname === columns) {
      reads.push(pathname);
      return json({
        data: [{ id: "sku", name: field, column_type: "text", description }],
        total: 1,
        total_pages: 1,
      });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?table=inventory", origin).href);
  const opener = page.getByRole("button", {
    name: zh.column.viewDescriptionFor.replace("{name}", field),
    exact: true,
  });
  await opener.tap();
  const dialog = page.getByRole("dialog", { name: zh.column.viewDescription, exact: true });
  const footer = dialog.locator('[data-slot="dialog-footer"]');
  await dialog.evaluate(async (element) => {
    await Promise.all(
      element.getAnimations().map((animation) => animation.finished.catch(() => undefined)),
    );
  });
  const box = await footer.boundingBox();
  assert.ok(
    box && box.y >= 0 && box.y + box.height <= 390,
    `Reader controls are clipped: ${JSON.stringify(box)}`,
  );
  const body = dialog.getByRole("region", { name: zh.column.description });
  await body.press("End");
  await page.waitForFunction(
    (node) => node.scrollTop + node.clientHeight >= node.scrollHeight - 1,
    await body.elementHandle(),
  );
  assert.ok((await body.textContent()).endsWith(suffix));

  await footer
    .getByRole("button", {
      name: zh.common.copyNamed.replace("{name}", zh.column.description),
      exact: true,
    })
    .tap();
  await page.waitForFunction(
    async (text) => (await navigator.clipboard.readText()) === text,
    description,
  );
  await footer.getByRole("button", { name: zh.common.close, exact: true }).tap();
  await dialog.waitFor({ state: "hidden" });
  assert.deepEqual(reads, [columns]);
});
