// Use the datasource workbench on loopback with synthetic read/write responses.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.COLUMN_METADATA_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const root = "/v1/data-sources/plant";
const writePath = (table) => `${root}/tables/${table}/columns/status`;
const refusal = "Column metadata was refused";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.COLUMN_METADATA_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, { rejectAlpha = false } = {}) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const requested = Promise.withResolvers();
  const release = Promise.withResolvers();
  t.after(async () => {
    release.resolve();
    await context.close();
  });
  const reads = [];
  const writes = [];
  let delayAlpha = true;
  const descriptions = { alpha: "Original alpha summary", beta: "Original beta summary" };
  const rows = ["alpha", "beta"].map((name) => ({
    id: name,
    name,
    schema: "sample",
    datasource_id: "plant",
  }));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "column-metadata-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const pathname = new URL(req.url()).pathname;
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === root) return json({ id: "plant", name: "Plant", default_schema: "sample" });
    if (pathname === `${root}/tables`)
      return json({ data: rows, total: rows.length, total_pages: 1 });
    const match = /^\/v1\/data-sources\/plant\/tables\/(alpha|beta)\/columns(\/status)?$/.exec(
      pathname,
    );
    if (!match) return route.fulfill({ status: 404, json: {} });
    const [, table, column] = match;
    if (req.method() === "PUT" && column) {
      const body = req.postDataJSON();
      writes.push({ table, pathname, body });
      if (table === "alpha" && delayAlpha) {
        delayAlpha = false;
        requested.resolve();
        await release.promise;
        if (rejectAlpha) return route.fulfill({ status: 400, json: { message: refusal } });
      }
      descriptions[table] = body.description;
      return json({ id: "status" });
    }
    reads.push(table);
    return json({
      data: [
        {
          id: "status",
          name: `${table}_status`,
          description: descriptions[table],
          column_type: "text",
          aliases: ["state"],
          extract_value_enabled: true,
        },
      ],
      total: 1,
      total_pages: 1,
    });
  });
  await page.goto(new URL("/datasources/plant/tables?table=alpha", origin).href);
  const dialog = page.getByRole("dialog", { name: en.column.editTitle });
  const description = dialog.getByPlaceholder(en.column.enterDescription);
  const save = dialog.getByRole("button", { name: en.common.save, exact: true });
  const column = (table) => page.getByRole("button", { name: `${table}_status`, exact: true });
  async function open(table) {
    await column(table).click();
    await dialog.waitFor();
  }
  async function select(table) {
    await page.getByTitle(table, { exact: true }).click();
    await page.getByRole("heading", { name: `sample.${table}`, exact: true }).waitFor();
    await column(table).waitFor();
  }
  async function dismiss() {
    await dialog.getByRole("button", { name: en.common.cancel, exact: true }).click();
    await dialog.waitFor({ state: "hidden" });
  }
  async function startAlpha() {
    await open("alpha");
    await description.fill("Saved alpha summary");
    await save.click();
    await requested.promise;
  }
  async function finishAlpha() {
    const response = page.waitForResponse(
      (r) => r.request().method() === "PUT" && new URL(r.url()).pathname === writePath("alpha"),
    );
    release.resolve();
    await response;
    // Let Vue and the Element Plus transition commit any changes from the response.
    await page.evaluate(
      () => new Promise((resolve) => setTimeout(() => requestAnimationFrame(resolve), 380)),
    );
  }
  async function openBetaWhileAlphaSaves() {
    await dismiss();
    await select("beta");
    await open("beta");
    await description.fill("Unsaved beta draft");
  }
  return {
    description,
    dialog,
    dismiss,
    finishAlpha,
    open,
    openBetaWhileAlphaSaves,
    page,
    reads,
    save,
    select,
    startAlpha,
    writes,
  };
}

test("a completed save refreshes its original table and leaves a newer table's draft untouched", async (t) => {
  const {
    description,
    dialog,
    dismiss,
    finishAlpha,
    openBetaWhileAlphaSaves,
    page,
    reads,
    select,
    startAlpha,
    writes,
  } = await fixture(t);
  await startAlpha();
  await openBetaWhileAlphaSaves();
  const betaReads = reads.filter((table) => table === "beta").length;
  await finishAlpha();
  assert.equal(await dialog.isVisible(), true);
  assert.equal(await description.inputValue(), "Unsaved beta draft");
  assert.equal(await page.getByText(en.common.saveSuccess, { exact: true }).count(), 0);
  assert.equal(reads.filter((table) => table === "beta").length, betaReads);

  await dismiss();
  await select("alpha");
  await page.getByText("Saved alpha summary", { exact: true }).waitFor();
  assert.deepEqual(writes, [
    {
      table: "alpha",
      pathname: writePath("alpha"),
      body: {
        description: "Saved alpha summary",
        column_type: "text",
        aliases: ["state"],
        extract_value_enabled: true,
      },
    },
  ]);
});

test("an old save rejection cannot appear in the new field editor", async (t) => {
  const { description, dialog, finishAlpha, openBetaWhileAlphaSaves, page, startAlpha } =
    await fixture(t, { rejectAlpha: true });
  await startAlpha();
  await openBetaWhileAlphaSaves();
  await finishAlpha();
  assert.equal(await page.getByText(refusal, { exact: true }).count(), 0);
  assert.equal(await dialog.isVisible(), true);
  assert.equal(await description.inputValue(), "Unsaved beta draft");
});

test("the same column ID on a different table can save while the first table's write is pending", async (t) => {
  const { dialog, finishAlpha, openBetaWhileAlphaSaves, page, save, startAlpha, writes } =
    await fixture(t);
  await startAlpha();
  await openBetaWhileAlphaSaves();
  assert.equal(await save.isEnabled(), true);
  await save.click();
  await dialog.waitFor({ state: "hidden" });
  await page.getByText("Unsaved beta draft", { exact: true }).waitFor();
  await finishAlpha();
  assert.deepEqual(
    writes.map(({ pathname }) => pathname),
    [writePath("alpha"), writePath("beta")],
  );
});

test("a current save failure keeps the draft and retry persists it", async (t) => {
  const { description, dialog, finishAlpha, page, save, startAlpha, writes } = await fixture(t, {
    rejectAlpha: true,
  });
  await startAlpha();
  await finishAlpha();
  await page.getByText(refusal, { exact: true }).waitFor();
  assert.equal(await dialog.isVisible(), true);
  assert.equal(await description.inputValue(), "Saved alpha summary");
  await save.click();
  await dialog.waitFor({ state: "hidden" });
  await page.getByText("Saved alpha summary", { exact: true }).waitFor();
  assert.deepEqual(
    writes.map(({ pathname }) => pathname),
    [writePath("alpha"), writePath("alpha")],
  );
});

test("reopening the same field gives its draft a new save lifecycle", async (t) => {
  const { description, dialog, dismiss, finishAlpha, open, page, save, startAlpha, writes } =
    await fixture(t);
  await startAlpha();
  await dismiss();
  await open("alpha");
  await description.fill("Reopened alpha draft");
  assert.equal(await save.isEnabled(), false);
  await finishAlpha();
  assert.equal(await dialog.isVisible(), true);
  assert.equal(await description.inputValue(), "Reopened alpha draft");
  assert.equal(await page.getByText(en.common.saveSuccess, { exact: true }).count(), 0);
  assert.equal(await save.isEnabled(), true);
  assert.equal(writes.length, 1);
});
