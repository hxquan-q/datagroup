// Use real switches and confirmations against a synthetic API on loopback.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.VALUE_MATCH_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const root = "/v1/data-sources/plant";
const failure = "Alpha metadata update refused";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.VALUE_MATCH_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, { hold = false, reject = false, alphaEnabled = true } = {}) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const started = Promise.withResolvers();
  const release = Promise.withResolvers();
  t.after(async () => {
    release.resolve();
    await context.close();
  });
  const writes = [];
  const enabled = { alpha: alphaEnabled, beta: true };
  const rows = ["alpha", "beta"].map((table) => ({
    id: table,
    name: table,
    schema: "sample",
    datasource_id: "plant",
  }));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "value-match-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const { pathname } = new URL(req.url());
    const json = (body) => route.fulfill({ json: body });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === root) return json({ id: "plant", name: "Plant", default_schema: "sample" });
    if (pathname === `${root}/tables`) {
      return json({ data: rows, total: rows.length, total_pages: 1 });
    }
    const match = /^\/v1\/data-sources\/plant\/tables\/(alpha|beta)\/columns(?:\/(.+))?$/.exec(
      pathname,
    );
    if (!match) return route.fulfill({ status: 404, json: {} });
    const [, table, column] = match;
    if (req.method() === "PUT" && column) {
      const body = req.postDataJSON();
      writes.push({ table, column, body });
      if (hold && table === "alpha") {
        started.resolve();
        await release.promise;
      }
      if (reject && table === "alpha")
        return route.fulfill({ status: 400, json: { message: failure } });
      if (column !== `${table}-status-id`) return route.fulfill({ status: 404, json: {} });
      enabled[table] = body.extract_value_enabled;
      return json({ id: column });
    }
    return json({
      data: [
        {
          id: `${table}-status-id`,
          name: `${table}_status`,
          column_type: "text",
          description: `${table} status field`,
          aliases: [`${table}_state`],
          extract_value_enabled: enabled[table],
        },
      ],
      total: 1,
      total_pages: 1,
    });
  });
  const toggle = (table) =>
    page.getByRole("switch", { name: `${en.column.valueMatching} ${table}_status`, exact: true });
  const confirmation = page.getByRole("alertdialog").filter({
    hasText: en.column.disableValueMatchingConfirm,
  });
  await page.goto(new URL("/datasources/plant/tables?table=beta&section=values", origin).href);
  await toggle("beta").waitFor({ state: "attached" });

  // Seed an earlier same-document table view, then select Alpha using the actual table tree.
  // The test returns to Beta using the browser's Back operation, not by calling Vue internals.
  await page.evaluate(() => history.pushState(null, "", location.href));
  await page
    .getByRole("treeitem")
    .filter({ has: page.getByText("alpha", { exact: true }) })
    .click();
  await toggle("alpha").waitFor({ state: "attached" });
  async function disableAlpha() {
    await toggle("alpha").click();
    await confirmation.waitFor();
  }
  async function confirm() {
    await confirmation.getByRole("button", { name: en.common.confirm, exact: true }).click();
    await confirmation.waitFor({ state: "hidden" });
  }
  async function backToBeta() {
    await page.goBack();
    await page
      .getByRole("switch", {
        name: `${en.column.valueMatching} beta_status`,
        exact: true,
        includeHidden: true,
      })
      .waitFor({ state: "attached" });
    assert.equal(new URL(page.url()).searchParams.get("table"), "beta");
  }
  async function finishAlpha() {
    const response = page.waitForResponse(
      (r) =>
        r.request().method() === "PUT" && new URL(r.url()).pathname.includes("/alpha/columns/"),
    );
    release.resolve();
    await response;
    await settle();
  }
  async function settle() {
    await page.evaluate(
      () => new Promise((resolve) => setTimeout(() => requestAnimationFrame(resolve), 380)),
    );
  }
  return {
    backToBeta,
    confirm,
    confirmation,
    disableAlpha,
    finishAlpha,
    page,
    settle,
    started,
    toggle,
    writes,
  };
}

test("a disable confirmation opened on Alpha cannot write either table once the operator goes back to Beta", async (t) => {
  const { backToBeta, confirm, confirmation, disableAlpha, settle, toggle, writes } =
    await fixture(t);
  await disableAlpha();
  await backToBeta();
  if (await confirmation.isVisible()) await confirm();
  await settle();
  assert.deepEqual(writes, []);
  assert.equal(await toggle("beta").getAttribute("aria-checked"), "true");
});

test("an already submitted Alpha change finishes but its feedback stays out of the Beta view", async (t) => {
  const { backToBeta, confirm, disableAlpha, finishAlpha, page, started, toggle, writes } =
    await fixture(t, { hold: true });
  await disableAlpha();
  await confirm();
  await started.promise;
  await backToBeta();
  await finishAlpha();
  assert.equal(await page.getByText(en.column.valueMatchingDisabled, { exact: true }).count(), 0);
  assert.equal(await toggle("beta").getAttribute("aria-checked"), "true");
  await page
    .getByRole("treeitem")
    .filter({ has: page.getByText("alpha", { exact: true }) })
    .click();
  await toggle("alpha").and(page.locator('[aria-checked="false"]')).waitFor({ state: "attached" });
  assert.deepEqual(
    writes.map(({ table, column }) => [table, column]),
    [["alpha", "alpha-status-id"]],
  );
});

test("cancel sends nothing and a current confirmation changes only its original field", async (t) => {
  const { confirm, confirmation, disableAlpha, page, toggle, writes } = await fixture(t);
  await disableAlpha();
  await confirmation.getByRole("button", { name: en.common.cancel, exact: true }).click();
  await confirmation.waitFor({ state: "hidden" });
  assert.deepEqual(writes, []);
  assert.equal(await toggle("alpha").getAttribute("aria-checked"), "true");
  await disableAlpha();
  await confirm();
  await page.getByText(en.column.valueMatchingDisabled, { exact: true }).waitFor();
  assert.equal(await toggle("alpha").getAttribute("aria-checked"), "false");
  assert.deepEqual(writes, [
    {
      table: "alpha",
      column: "alpha-status-id",
      body: {
        description: "alpha status field",
        column_type: "text",
        aliases: ["alpha_state"],
        extract_value_enabled: false,
      },
    },
  ]);
});

test("a current write failure keeps matching enabled and reports the original failure", async (t) => {
  const { confirm, disableAlpha, page, toggle, writes } = await fixture(t, { reject: true });
  await disableAlpha();
  await confirm();
  await page.getByText(failure, { exact: true }).waitFor();
  assert.equal(await toggle("alpha").getAttribute("aria-checked"), "true");
  assert.equal(writes.length, 1);
});

test("enabling matching in the current field still needs no destructive confirmation", async (t) => {
  const { confirmation, page, toggle, writes } = await fixture(t, { alphaEnabled: false });
  await toggle("alpha").click();
  await page.getByText(en.column.valueMatchingEnabled, { exact: true }).waitFor();
  assert.equal(await confirmation.isVisible(), false);
  assert.equal(await toggle("alpha").getAttribute("aria-checked"), "true");
  assert.deepEqual(
    writes.map(({ table, column, body }) => [table, column, body.extract_value_enabled]),
    [["alpha", "alpha-status-id", true]],
  );
});

test("one Enter only opens the warning; disabling requires activation of the focused Confirm button", async (t) => {
  const { confirmation, page, settle, toggle, writes } = await fixture(t);
  await toggle("alpha").focus();
  await page.keyboard.press("Enter");
  await settle();
  assert.deepEqual(
    { writes: writes.length, warningOpen: await confirmation.isVisible() },
    {
      writes: 0,
      warningOpen: true,
    },
  );

  const submit = confirmation.getByRole("button", { name: en.common.confirm, exact: true });
  const hasFocus = () => submit.evaluate((element) => document.activeElement === element);
  assert.equal(await hasFocus(), false);
  for (let tabs = 0; tabs < 5 && !(await hasFocus()); tabs++) await page.keyboard.press("Tab");
  assert.equal(await hasFocus(), true);
  await page.keyboard.press("Enter");
  await confirmation.waitFor({ state: "hidden" });
  await page.getByText(en.column.valueMatchingDisabled, { exact: true }).waitFor();
  assert.deepEqual(
    writes.map(({ table, column, body }) => [table, column, body.extract_value_enabled]),
    [["alpha", "alpha-status-id", false]],
  );
});

test("Escape after opening the warning from the keyboard does not change values", async (t) => {
  const { confirmation, page, settle, toggle, writes } = await fixture(t);
  await toggle("alpha").focus();
  await page.keyboard.press("Enter");
  await settle();
  assert.equal(await confirmation.isVisible(), true);
  await page.keyboard.press("Escape");
  await confirmation.waitFor({ state: "hidden" });
  assert.deepEqual(writes, []);
  assert.equal(await toggle("alpha").getAttribute("aria-checked"), "true");
});
