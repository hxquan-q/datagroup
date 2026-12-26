// Drive the real value editor and keyboard against a loopback API fixture.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.VALUE_DRAFT_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const source = "/v1/data-sources/plant";
const columns = `${source}/tables/orders/columns`;
const values = `${columns}/order-status/values`;
const refusal = "Value changes were not saved";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.VALUE_DRAFT_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, { failFirstWrite = false } = {}) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const writes = [];
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "column-draft-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const request = route.request();
    const { pathname } = new URL(request.url());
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
    if (pathname === values && request.method() === "PUT") {
      writes.push(request.postDataJSON());
      if (failFirstWrite && writes.length === 1)
        return route.fulfill({ status: 409, json: { message: refusal } });
      return json({ id: "order-status" });
    }
    if (pathname === values)
      return json({
        data: [{ id: "existing", value: "Existing", synonyms: [] }],
        total: 1,
        page: 1,
        size: 10,
      });
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?table=orders&section=values", origin).href);
  const manage = page.getByRole("button", { name: en.column.manageValues, exact: true });
  const dialog = page.getByRole("dialog", {
    name: en.column.manageValuesTitle.replace("{columnName}", "order_status"),
  });
  async function openEditor() {
    await manage.click();
    await dialog.getByText("Existing", { exact: true }).waitFor();
  }
  await openEditor();
  const discardWarning = page.getByRole("alertdialog", { name: en.common.unsavedChanges });
  const editorShell = page.locator(".values-dialog");
  const add = dialog.getByRole("button", { name: en.column.manualAdd, exact: true });
  const draft = dialog.getByPlaceholder(en.column.enterValue);
  const save = dialog.getByRole("button", { name: en.common.save, exact: true });
  async function stage(value) {
    await add.press("Enter");
    await draft.fill(value);
    await draft.press("Enter");
  }
  return {
    add,
    dialog,
    discardWarning,
    draft,
    editorShell,
    openEditor,
    page,
    save,
    stage,
    writes,
  };
}

test("Escape cancels only the invalid draft and returns focus without discarding previous values", async (t) => {
  const { add, dialog, discardWarning, draft, editorShell, openEditor, page, stage, writes } =
    await fixture(t);
  await stage("Ready");
  await dialog.getByText("Ready", { exact: true }).waitFor();
  await stage("  ready  ");
  await page.getByText(en.column.valueDuplicate, { exact: true }).waitFor();
  assert.equal(await draft.inputValue(), "  ready  ");
  await draft.press("Escape");
  await page.evaluate(
    () => new Promise((resolve) => setTimeout(() => requestAnimationFrame(resolve), 380)),
  );
  assert.equal(await dialog.isVisible(), true);
  assert.equal(await draft.isVisible(), false);
  assert.equal(await dialog.getByText("Ready", { exact: true }).isVisible(), true);
  assert.equal(await add.evaluate((button) => document.activeElement === button), true);
  assert.deepEqual(writes, []);

  await page.keyboard.press("Escape");
  await discardWarning.waitFor();
  assert.equal(await editorShell.isVisible(), true);
  await discardWarning.getByRole("button", { name: en.common.discard, exact: true }).click();
  await editorShell.waitFor({ state: "hidden" });
  assert.deepEqual(writes, []);
  await openEditor();
  assert.equal(await dialog.getByText("Ready", { exact: true }).count(), 0);
});

test("a real save refusal retains validated values for a keyboard retry", async (t) => {
  const { dialog, page, save, stage, writes } = await fixture(t, { failFirstWrite: true });
  await stage("  Ready  ");
  await dialog.getByText("Ready", { exact: true }).waitFor();
  await save.press("Enter");
  await page.getByText(refusal, { exact: true }).waitFor();
  assert.equal(await dialog.getByText("Ready", { exact: true }).isVisible(), true);
  assert.equal(await save.isEnabled(), true);
  await save.press("Enter");
  await dialog.waitFor({ state: "hidden" });
  const expected = { values: [{ id: "", value: "Ready", synonyms: [] }], deleted_ids: [] };
  assert.deepEqual(writes, [expected, expected]);
});

test("cancelling the discard warning preserves a failed save and its retry payload", async (t) => {
  const { dialog, discardWarning, editorShell, page, save, stage, writes } = await fixture(t, {
    failFirstWrite: true,
  });
  await stage("Ready");
  await save.press("Enter");
  await page.getByText(refusal, { exact: true }).waitFor();
  await dialog.getByRole("button", { name: en.common.cancel, exact: true }).click();
  await discardWarning.waitFor();
  assert.equal(await editorShell.isVisible(), true);
  await page.keyboard.press("Escape");
  await discardWarning.waitFor({ state: "hidden" });
  await dialog.getByText("Ready", { exact: true }).waitFor();
  assert.equal(writes.length, 1);
  await save.press("Enter");
  await dialog.waitFor({ state: "hidden" });
  assert.deepEqual(writes[0], writes[1]);
});

test("Escape closes a clean value editor without asking to discard anything", async (t) => {
  const { dialog, discardWarning, openEditor, page, writes } = await fixture(t);
  await page.keyboard.press("Escape");
  await dialog.waitFor({ state: "hidden" });
  assert.equal(await discardWarning.isVisible(), false);
  assert.deepEqual(writes, []);
  await openEditor();
  assert.equal(await dialog.isVisible(), true);
});
