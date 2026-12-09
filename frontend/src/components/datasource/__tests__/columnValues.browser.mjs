// Exercise the actual datasource workbench against a synthetic, loopback-only API.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.COLUMN_VALUES_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const root = "/v1/data-sources/plant";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.COLUMN_VALUES_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(
  t,
  {
    slow,
    failed = false,
    denyInitial = false,
    holdExtract = false,
    rejectExtract = false,
    seedBack = false,
  } = {},
) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const requested = Promise.withResolvers();
  const release = Promise.withResolvers();
  const delivered = Promise.withResolvers();
  const extractStarted = Promise.withResolvers();
  const releaseExtract = Promise.withResolvers();
  const extractions = [];
  const extractedTables = new Set();
  t.after(async () => {
    release.resolve();
    releaseExtract.resolve();
    await context.close();
  });
  const calls = [];
  const writes = [];
  const tableRows = ["alpha", "beta"].map((name) => ({
    id: name,
    name,
    schema: "sample",
    datasource_id: "plant",
  }));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "column-values-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const { pathname } = url;
    const json = (data) => route.fulfill({ json: data });
    if (pathname === "/v1/auth/me") return json({ id: "operator", name: "Operator" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === root) return json({ id: "plant", name: "Plant", default_schema: "sample" });
    if (pathname === `${root}/tables`) return json({ data: tableRows, total: tableRows.length });
    const match =
      /^\/v1\/data-sources\/plant\/tables\/(alpha|beta)\/columns(?:\/([^/]+)\/values(\/extract)?)?$/.exec(
        pathname,
      );
    if (!match) return route.fulfill({ status: 404, json: {} });
    const [, table, column, extract] = match;
    if (!column) {
      return json({
        data: [
          {
            id: `${table}-status-id`,
            name: `${table}_status`,
            column_type: "text",
            extract_value_enabled: true,
          },
        ],
        total: 1,
      });
    }
    if (extract && req.method() === "POST") {
      extractions.push({ table, column, overwrite: url.searchParams.get("overwrite") });
      if (column !== `${table}-status-id`) return route.fulfill({ status: 404, json: {} });
      if (holdExtract && table === "alpha") {
        extractStarted.resolve();
        await releaseExtract.promise;
      }
      if (rejectExtract)
        return route.fulfill({ status: 400, json: { message: "Alpha value extraction refused" } });
      extractedTables.add(table);
      return json({ id: column });
    }
    if (req.method() === "PUT") {
      writes.push({ table, body: req.postDataJSON() });
      return json({ id: column });
    }
    const query = {
      table,
      keyword: url.searchParams.get("keyword") ?? "",
      page: Number(url.searchParams.get("page")),
      size: Number(url.searchParams.get("size")),
    };
    calls.push(query);
    const data = {
      data: [
        {
          id: table,
          value: `${table}-${query.keyword || (extractedTables.has(table) ? "extracted" : "all")}-${query.page}`,
          synonyms: [],
        },
      ],
      total: 21,
      page: query.page,
      size: query.size,
    };
    if (slow?.(query)) {
      requested.resolve();
      await release.promise;
      try {
        if (failed)
          await route.fulfill({ status: 403, json: { message: "Old value lookup refused" } });
        else await json(data);
      } finally {
        delivered.resolve();
      }
      return;
    }
    if (query.keyword === "denied" || (denyInitial && !query.keyword))
      return route.fulfill({ status: 403, json: { message: "Current value lookup refused" } });
    return json(data);
  });
  await page.goto(
    new URL(`/datasources/plant/tables?table=${seedBack ? "beta" : "alpha"}&section=values`, origin)
      .href,
  );
  const manage = page.getByRole("button", { name: en.column.manageValues, exact: true });
  const dialog = (table) =>
    page.getByRole("dialog", {
      name: en.column.manageValuesTitle.replace("{columnName}", `${table}_status`),
    });
  const search = (table) => dialog(table).getByPlaceholder(en.column.valueSearchPlaceholder);
  async function open(table = "alpha") {
    const row = page.getByRole("row").filter({ hasText: `${table}_status` });
    await row.getByRole("button", { name: en.column.manageValues, exact: true }).click();
  }
  async function dismiss(table = "alpha") {
    await dialog(table).getByRole("button", { name: en.common.cancel, exact: true }).click();
    await dialog(table).waitFor({ state: "hidden" });
  }
  async function switchToBeta() {
    await page.getByTitle("beta", { exact: true }).click();
    await page.getByRole("heading", { name: "sample.beta", exact: true }).waitFor();
    if (!(await manage.isVisible()))
      await page.getByText(en.column.valueMatching, { exact: true }).first().click();
    await manage.waitFor();
  }
  async function finishSlow() {
    release.resolve();
    await delivered.promise;
    // Allow the local response and Vue's render queue, including the Element Plus transition.
    await page.evaluate(
      () => new Promise((resolve) => setTimeout(() => requestAnimationFrame(resolve), 400)),
    );
  }
  const modeDialog = page.getByRole("dialog", { name: en.column.extractConfirmTitle, exact: true });
  const overwriteWarning = page
    .getByRole("dialog")
    .filter({ hasText: en.column.extractOverwriteConfirm });
  async function chooseExtraction(table, overwrite) {
    await dialog(table).getByRole("button", { name: en.column.extractButton, exact: true }).click();
    await modeDialog
      .getByRole("button", {
        name: overwrite ? en.column.extractOverwrite : en.column.extractAppend,
        exact: true,
      })
      .click();
    await modeDialog.waitFor({ state: "hidden" });
    if (overwrite) await overwriteWarning.waitFor();
  }
  async function finishExtraction() {
    const response = page.waitForResponse(
      (r) =>
        r.request().method() === "POST" &&
        new URL(r.url()).pathname.endsWith("/alpha-status-id/values/extract"),
    );
    releaseExtract.resolve();
    await response;
    await page.evaluate(
      () => new Promise((resolve) => setTimeout(() => requestAnimationFrame(resolve), 400)),
    );
  }
  if (seedBack) {
    await manage.waitFor();
    // Seed a same-document history entry, then select Alpha in the actual directory.
    await page.evaluate(() => history.pushState(null, "", location.href));
    await page.getByTitle("alpha", { exact: true }).click();
    await page.getByRole("heading", { name: "sample.alpha", exact: true }).waitFor();
  }
  await manage.waitFor();
  return {
    calls,
    chooseExtraction,
    extractions,
    extractStarted,
    finishExtraction,
    overwriteWarning,
    dialog,
    dismiss,
    finishSlow,
    open,
    page,
    requested,
    search,
    switchToBeta,
    writes,
  };
}

test("a dismissed value dialog stays closed after its slow search returns", async (t) => {
  const { calls, dialog, dismiss, finishSlow, open, requested, search } = await fixture(t, {
    slow: ({ keyword }) => keyword === "old",
  });
  await open();
  await dialog("alpha").getByText("alpha-all-1", { exact: true }).waitFor();
  await search("alpha").fill("old");
  await requested.promise;
  await dismiss();
  await finishSlow();
  assert.equal(await dialog("alpha").isVisible(), false);
  assert.deepEqual(calls, [
    { table: "alpha", keyword: "", page: 1, size: 10 },
    { table: "alpha", keyword: "old", page: 1, size: 10 },
  ]);
});

test("the initial lookup cannot open the value dialog in a different table", async (t) => {
  const { dialog, finishSlow, open, requested, switchToBeta } = await fixture(t, {
    slow: ({ table }) => table === "alpha",
  });
  await open();
  await requested.promise;
  await switchToBeta();
  await finishSlow();
  assert.equal(await dialog("alpha").isVisible(), false);
  await open("beta");
  await dialog("beta").getByText("beta-all-1", { exact: true }).waitFor();
});

test("a superseded lookup failure does not appear in another table's value editor", async (t) => {
  const { dialog, dismiss, finishSlow, open, page, requested, search, switchToBeta } =
    await fixture(t, {
      slow: ({ keyword }) => keyword === "old",
      failed: true,
    });
  await open();
  await dialog("alpha").getByText("alpha-all-1", { exact: true }).waitFor();
  await search("alpha").fill("old");
  await requested.promise;
  await dismiss();
  await switchToBeta();
  await open("beta");
  await dialog("beta").getByText("beta-all-1", { exact: true }).waitFor();
  await finishSlow();
  assert.equal(await page.getByText("Old value lookup refused", { exact: true }).count(), 0);
  assert.equal(await dialog("beta").isVisible(), true);
});

test("active errors are visible and normal searching, paging and draft saves target the original column", async (t) => {
  const { calls, dialog, open, page, search, writes } = await fixture(t);
  await open();
  const values = dialog("alpha");
  await values.getByText("alpha-all-1", { exact: true }).waitFor();
  await search("alpha").fill("denied");
  await page.getByText("Current value lookup refused", { exact: true }).waitFor();

  await values.getByRole("button", { name: en.column.manualAdd, exact: true }).click();
  const draft = values.getByPlaceholder(en.column.enterValue);
  await draft.fill("local-value");
  await draft.press("Enter");
  await search("alpha").fill("good");
  await values.getByText("alpha-good-1", { exact: true }).waitFor();
  await values.locator(".data-table-pagination").getByText("2", { exact: true }).click();
  await values.getByText("alpha-good-2", { exact: true }).waitFor();
  await values.getByText("local-value", { exact: true }).waitFor();
  await values.getByRole("button", { name: en.common.save, exact: true }).click();
  await values.waitFor({ state: "hidden" });

  assert.deepEqual(calls, [
    { table: "alpha", keyword: "", page: 1, size: 10 },
    { table: "alpha", keyword: "denied", page: 1, size: 10 },
    { table: "alpha", keyword: "good", page: 1, size: 10 },
    { table: "alpha", keyword: "good", page: 2, size: 10 },
  ]);
  assert.deepEqual(writes, [
    {
      table: "alpha",
      body: { values: [{ id: "", value: "local-value", synonyms: [] }], deleted_ids: [] },
    },
  ]);
});

test("an initial permission error is reported without opening an editable dialog", async (t) => {
  const { dialog, open, page, writes } = await fixture(t, { denyInitial: true });
  await open();
  await page.getByText("Current value lookup refused", { exact: true }).waitFor();
  assert.equal(await dialog("alpha").isVisible(), false);
  assert.deepEqual(writes, []);
});

test("Escape cancels an in-flight lookup at the start of the closing transition", async (t) => {
  const { dialog, finishSlow, open, page, requested, search } = await fixture(t, {
    slow: ({ keyword }) => keyword === "old",
    failed: true,
  });
  await open();
  await dialog("alpha").getByText("alpha-all-1", { exact: true }).waitFor();
  await search("alpha").fill("old");
  await requested.promise;
  await page.keyboard.press("Escape");
  await finishSlow();
  assert.equal(await dialog("alpha").isVisible(), false);
  assert.equal(await page.getByText("Old value lookup refused", { exact: true }).count(), 0);
});

test("confirming an obsolete overwrite after Back never sends a request for another table", async (t) => {
  const { chooseExtraction, dialog, extractions, open, overwriteWarning, page } = await fixture(t, {
    seedBack: true,
  });
  await open();
  await dialog("alpha").getByText("alpha-all-1", { exact: true }).waitFor();
  await chooseExtraction("alpha", true);
  await page.goBack();
  await page.getByRole("heading", { name: "sample.beta", exact: true }).waitFor();
  if (await overwriteWarning.isVisible()) {
    await overwriteWarning.getByRole("button", { name: /^(OK|Confirm)$/ }).click();
    await overwriteWarning.waitFor({ state: "hidden" });
  }
  assert.deepEqual(extractions, []);
});

test("an Alpha append may finish after close without changing Beta's later page", async (t) => {
  const {
    calls,
    chooseExtraction,
    dialog,
    dismiss,
    extractions,
    extractStarted,
    finishExtraction,
    open,
    page,
    switchToBeta,
  } = await fixture(t, { holdExtract: true });
  await open();
  await dialog("alpha").getByText("alpha-all-1", { exact: true }).waitFor();
  await chooseExtraction("alpha", false);
  await extractStarted.promise;
  await page.keyboard.press("Escape");
  await dialog("alpha").waitFor({ state: "hidden" });
  await switchToBeta();
  await open("beta");
  const beta = dialog("beta");
  await beta.getByText("beta-all-1", { exact: true }).waitFor();
  await beta.locator(".data-table-pagination").getByText("2", { exact: true }).click();
  await beta.getByText("beta-all-2", { exact: true }).waitFor();
  const betaReads = calls.filter(({ table }) => table === "beta").length;
  await finishExtraction();
  assert.deepEqual(
    {
      currentPageRetained: await beta.getByText("beta-all-2", { exact: true }).isVisible(),
      betaReads: calls.filter(({ table }) => table === "beta").length,
      toastCount: await page.getByText(en.column.extractSuccess, { exact: true }).count(),
    },
    { currentPageRetained: true, betaReads, toastCount: 0 },
  );
  await dismiss("beta");
  await page.getByTitle("alpha", { exact: true }).click();
  await open("alpha");
  await dialog("alpha").getByText("alpha-extracted-1", { exact: true }).waitFor();
  assert.deepEqual(extractions, [
    { table: "alpha", column: "alpha-status-id", overwrite: "false" },
  ]);
});

test("a late Alpha extraction failure does not intrude into Beta", async (t) => {
  const { chooseExtraction, dialog, extractStarted, finishExtraction, open, page, switchToBeta } =
    await fixture(t, { holdExtract: true, rejectExtract: true });
  await open();
  await dialog("alpha").getByText("alpha-all-1", { exact: true }).waitFor();
  await chooseExtraction("alpha", false);
  await extractStarted.promise;
  await page.keyboard.press("Escape");
  await dialog("alpha").waitFor({ state: "hidden" });
  await switchToBeta();
  await open("beta");
  await dialog("beta").getByText("beta-all-1", { exact: true }).waitFor();
  await finishExtraction();
  assert.equal(await page.getByText("Alpha value extraction refused", { exact: true }).count(), 0);
});

test("an explicitly confirmed current overwrite still queries the original field", async (t) => {
  const { chooseExtraction, dialog, extractions, open, overwriteWarning, page } = await fixture(t);
  await open();
  await dialog("alpha").getByText("alpha-all-1", { exact: true }).waitFor();
  await chooseExtraction("alpha", true);
  await overwriteWarning.getByRole("button", { name: /^(OK|Confirm)$/ }).click();
  await page.getByText(en.column.extractSuccess, { exact: true }).waitFor();
  await dialog("alpha").getByText("alpha-extracted-1", { exact: true }).waitFor();
  assert.deepEqual(extractions, [{ table: "alpha", column: "alpha-status-id", overwrite: "true" }]);
});
