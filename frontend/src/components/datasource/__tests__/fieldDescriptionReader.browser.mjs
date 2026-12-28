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
    empty: "No description provided",
  },
  zh: { reader: "查看字段说明", open: `查看 ${field} 的说明`, empty: "未填写说明" },
};
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.FIELD_DESCRIPTION_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, mobile, locale = mobile ? "zh" : "en", clipboardMode = "modern") {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    isMobile: mobile,
    hasTouch: mobile,
    deviceScaleFactor: 1,
  });
  t.after(() => context.close());
  await context.grantPermissions(["clipboard-read", "clipboard-write"], { origin: origin.origin });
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
      return json({ id: "plant", name: "Plant catalog", default_schema: "warehouse" });
    if (pathname === `${source}/tables`)
      return json({
        data: [{ id: "inventory", name: "inventory", schema: "warehouse", datasource_id: "plant" }],
        total: 1,
        total_pages: 1,
      });
    if (pathname === columns) {
      reads.push(pathname);
      return json({
        data: [
          { id: "sku", name: field, column_type: "text", description },
          { id: "pending", name: "pending_note", column_type: "text", description: " \n \t " },
        ],
        total: 2,
        total_pages: 1,
      });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  if (clipboardMode !== "modern") {
    await page.addInitScript((mode) => {
      Object.defineProperty(navigator.clipboard, "writeText", {
        value: async () => {
          throw new DOMException("Async clipboard rejected by browser", "NotAllowedError");
        },
      });
      if (mode === "denied") {
        const original = document.execCommand.bind(document);
        document.execCommand = (command, ...args) =>
          command.toLowerCase() === "copy" ? false : original(command, ...args);
      }
    }, clipboardMode);
  }
  const section = mobile ? "governance" : "structure";
  await page.goto(
    new URL(`/datasources/plant/tables?table=inventory&section=${section}`, origin).href,
  );
  const panel = page.getByRole("region", { name: table, exact: true });
  const fieldButton = panel.getByRole("button", { name: field, exact: true });
  await fieldButton.waitFor();
  return {
    page,
    panel,
    fieldButton,
    section,
    copy: locale === "zh" ? zh : en,
    labels: labels[locale],
    reads,
    writes,
  };
}

async function readingGeometry(block, fromTail = false) {
  return block.evaluate((node, tail) => {
    const text = node.firstChild;
    const caret = document.createRange();
    const at = tail ? text.length - 1 : 0;
    caret.setStart(text, at);
    caret.setEnd(text, at + 1);
    const character = caret.getBoundingClientRect();
    const viewport = node.getBoundingClientRect();
    return {
      scrollTop: node.scrollTop,
      rendered: character.top >= viewport.top - 1 && character.bottom <= viewport.bottom + 1,
      contentWidth: node.scrollWidth,
      width: node.clientWidth,
    };
  }, fromTail);
}

for (const mobile of [true, false]) {
  test(`${mobile ? "390px touch Chinese" : "1440px keyboard English"} can read and copy a multiline description without opening the editor`, async (t) => {
    const { page, panel, copy, labels, section, reads, writes } = await fixture(t, mobile);
    const filter = panel.getByRole("searchbox", {
      name: copy.column.searchPlaceholder,
      exact: true,
    });
    await filter.fill("stock");
    const open = panel.getByRole("button", { name: labels.open, exact: true });
    if (mobile) await open.tap();
    else await open.press("Enter");
    const dialog = page.getByRole("dialog", { name: labels.reader, exact: true });
    await dialog.getByText(`${table} / ${field}`, { exact: true }).waitFor();
    assert.equal(await dialog.locator("textarea, input").count(), 0);
    const block = dialog.getByRole("region", { name: copy.column.description, exact: true });
    assert.equal(await block.textContent(), description);
    const start = await readingGeometry(block);
    assert.equal(start.rendered, true);
    assert.ok(start.contentWidth <= start.width + 1);
    await block.press("End");
    await page.waitForFunction(
      (element) => element.scrollTop + element.clientHeight >= element.scrollHeight - 1,
      await block.elementHandle(),
    );
    const end = await readingGeometry(block, true);
    assert.ok(end.scrollTop > 0);
    assert.equal(end.rendered, true);
    const copyButton = dialog.getByRole("button", {
      name: copy.common.copyNamed.replace("{name}", copy.column.description),
      exact: true,
    });
    if (mobile) await copyButton.tap();
    else await copyButton.press("Enter");
    await page.waitForFunction(
      async (text) => (await navigator.clipboard.readText()) === text,
      description,
    );
    if (mobile)
      await dialog
        .locator('[data-slot="dialog-footer"]')
        .getByRole("button", { name: copy.common.close, exact: true })
        .tap();
    else await page.keyboard.press("Escape");
    await dialog.waitFor({ state: "hidden" });
    const trigger = await open.elementHandle();
    await page.waitForFunction((button) => document.activeElement === button, trigger);
    assert.equal(await filter.inputValue(), "stock");
    const url = new URL(page.url());
    assert.equal(url.searchParams.get("table"), "inventory");
    assert.equal(url.searchParams.get("section"), section);
    assert.deepEqual(reads, [columns]);
    assert.deepEqual(writes, []);
  });
}

test("a blank description has an explicit empty state, while the existing editor still opens independently", async (t) => {
  const { page, panel, copy, labels, fieldButton, reads, writes } = await fixture(t, false);
  const blank = panel
    .getByRole("row")
    .filter({ has: page.getByRole("button", { name: "pending_note", exact: true }) });
  await blank.getByText(labels.empty, { exact: true }).waitFor();
  assert.equal(await blank.getByRole("button", { name: /read description/i }).count(), 0);
  await fieldButton.press("Enter");
  const editor = page.getByRole("dialog", { name: copy.column.editTitle, exact: true });
  assert.equal(
    await editor.getByPlaceholder(copy.column.enterDescription).inputValue(),
    description,
  );
  await page.keyboard.press("Escape");
  await editor.waitFor({ state: "hidden" });
  assert.deepEqual(reads, [columns]);
  assert.deepEqual(writes, []);
});

test("when async clipboard is rejected, the native fallback copies exact text from inside the touch reader", async (t) => {
  const { page, panel, copy, labels, reads, writes } = await fixture(t, true, "zh", "fallback");
  await panel.getByRole("button", { name: labels.open, exact: true }).tap();
  const dialog = page.getByRole("dialog", { name: labels.reader, exact: true });
  const button = dialog.getByRole("button", {
    name: copy.common.copyNamed.replace("{name}", copy.column.description),
    exact: true,
  });
  await button.tap();
  await page.waitForFunction(
    async (text) => (await navigator.clipboard.readText()) === text,
    description,
  );
  assert.equal(await button.getAttribute("data-copied"), "true");
  assert.equal(await button.evaluate((element) => document.activeElement === element), true);
  assert.deepEqual(reads, [columns]);
  assert.deepEqual(writes, []);
});

test("when both clipboard methods refuse, the reader remains open and reports the failure", async (t) => {
  const { page, panel, copy, labels, reads, writes } = await fixture(t, false, "en", "denied");
  await panel.getByRole("button", { name: labels.open, exact: true }).press("Enter");
  const dialog = page.getByRole("dialog", { name: labels.reader, exact: true });
  const button = dialog.getByRole("button", {
    name: copy.common.copyNamed.replace("{name}", copy.column.description),
    exact: true,
  });
  await button.press("Enter");
  await page.getByText(copy.common.copyFailed, { exact: true }).waitFor();
  assert.equal(await button.getAttribute("data-copied"), null);
  assert.equal(await button.evaluate((element) => document.activeElement === element), true);
  assert.equal(await dialog.isVisible(), true);
  assert.deepEqual(reads, [columns]);
  assert.deepEqual(writes, []);
});
