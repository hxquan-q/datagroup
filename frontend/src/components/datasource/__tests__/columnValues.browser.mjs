// Exercise the actual datasource workbench against a synthetic, loopback-only API.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.COLUMN_VALUES_TEST_ORIGIN);
const root = "/v1/data-sources/plant";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.COLUMN_VALUES_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(
  t,
  {
    readValues,
    slow,
    failed = false,
    denyInitial = false,
    holdExtract = false,
    rejectExtract = false,
    seedBack = false,
    holdSave = false,
    failAlphaSaveOnce = false,
    alphaSynonyms = [],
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
  const saveStarted = Promise.withResolvers();
  const releaseSave = Promise.withResolvers();
  const savedValues = new Map();
  const saveTargets = [];
  const extractions = [];
  const extractedTables = new Set();
  t.after(async () => {
    release.resolve();
    releaseExtract.resolve();
    releaseSave.resolve();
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
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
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
      const body = req.postDataJSON();
      writes.push({ table, body });
      saveTargets.push({ table, column });
      const firstAlpha =
        table === "alpha" && writes.filter((entry) => entry.table === "alpha").length === 1;
      if (firstAlpha && holdSave) {
        saveStarted.resolve();
        await releaseSave.promise;
      }
      if (firstAlpha && failAlphaSaveOnce)
        return route.fulfill({
          status: 409,
          json: { message: "Alpha value changes were refused" },
        });
      savedValues.set(
        table,
        body.values.map((row, index) => ({ ...row, id: row.id || `saved-${index}` })),
      );
      return json({ id: column });
    }
    const query = {
      table,
      keyword: url.searchParams.get("keyword") ?? "",
      page: Number(url.searchParams.get("page")),
      size: Number(url.searchParams.get("size")),
    };
    calls.push(query);
    const custom = readValues?.(query, calls);
    if (custom) return route.fulfill({ status: custom.status ?? 200, json: custom.body });
    const data = {
      data: [
        ...(savedValues.get(table) ?? []),
        {
          id: table,
          value: `${table}-${query.keyword || (extractedTables.has(table) ? "extracted" : "all")}-${query.page}`,
          synonyms: table === "alpha" ? alphaSynonyms : [],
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
    .getByRole("alertdialog")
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
  const settle = () =>
    page.evaluate(
      () => new Promise((resolve) => setTimeout(() => requestAnimationFrame(resolve), 400)),
    );
  async function finishSave() {
    const response = page.waitForResponse(
      (r) =>
        r.request().method() === "PUT" &&
        new URL(r.url()).pathname.endsWith("/alpha-status-id/values"),
    );
    releaseSave.resolve();
    await response;
    await settle();
  }
  async function stage(table, value) {
    const editor = dialog(table);
    await editor.getByRole("button", { name: en.column.manualAdd, exact: true }).click();
    const draft = editor.getByPlaceholder(en.column.enterValue);
    await draft.fill(value);
    await draft.press("Enter");
    await editor.getByText(value, { exact: true }).waitFor();
  }
  const saveButton = (table) =>
    dialog(table).getByRole("button", { name: en.common.save, exact: true });
  async function startAlphaSave() {
    await open("alpha");
    await dialog("alpha").getByText("alpha-all-1", { exact: true }).waitFor();
    await stage("alpha", "Alpha-ready");
    await saveButton("alpha").click();
    await saveStarted.promise;
  }
  async function closeAlphaDuringSave() {
    await page.keyboard.press("Escape");
    await dialog("alpha").waitFor({ state: "hidden" });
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
    finishSave,
    overwriteWarning,
    startAlphaSave,
    closeAlphaDuringSave,
    saveButton,
    saveTargets,
    stage,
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

test("a successful empty filter is distinct from an unavailable lookup and retry preserves the keyword", async (t) => {
  const error = "The value lookup service is temporarily unavailable";
  const { calls, dialog, open, page, search } = await fixture(t, {
    readValues: (query, reads) => {
      if (query.keyword === "no-match") {
        return { body: { data: [], page: query.page, size: query.size, total: 0 } };
      }
      if (
        query.keyword === "flaky" &&
        reads.filter((read) => read.keyword === "flaky").length === 1
      ) {
        return { status: 503, body: { message: error } };
      }
    },
  });
  await open("alpha");
  const alpha = dialog("alpha");
  await alpha.getByText("alpha-all-1", { exact: true }).waitFor();
  const noMatches = alpha.getByText(en.column.noValueSearchResult, { exact: true });
  const alert = alpha.getByRole("alert");
  await search("alpha").fill("no-match");
  await noMatches.waitFor();
  assert.equal(await alert.count(), 0);
  await search("alpha").fill("flaky");
  await page.getByText(error, { exact: true }).waitFor();
  assert.deepEqual(
    {
      filter: await search("alpha").inputValue(),
      noMatches: await noMatches.isVisible(),
      retry: await alert.getByRole("button", { name: "Retry", exact: true }).isVisible(),
    },
    { filter: "flaky", noMatches: false, retry: true },
  );
  await alert.getByRole("button", { name: "Retry", exact: true }).press("Enter");
  await alpha.getByText("alpha-flaky-1", { exact: true }).waitFor();
  assert.equal(await alert.count(), 0);
  assert.deepEqual(
    calls.map(({ keyword, page }) => [keyword, page]),
    [
      ["", 1],
      ["no-match", 1],
      ["flaky", 1],
      ["flaky", 1],
    ],
  );
});

test("retrying an unavailable later page reloads its original page without showing stale results", async (t) => {
  const error = "Page lookup did not respond";
  const { calls, dialog, open, page } = await fixture(t, {
    readValues: (query, reads) => {
      if (query.page === 2 && reads.filter((read) => read.page === 2).length === 1)
        return { status: 503, body: { message: error } };
    },
  });
  await open("alpha");
  const alpha = dialog("alpha");
  await alpha.getByText("alpha-all-1", { exact: true }).waitFor();
  await alpha.locator(".data-table-pagination").getByText("2", { exact: true }).click();
  await page.getByText(error, { exact: true }).waitFor();
  const alert = alpha.getByRole("alert");
  assert.deepEqual(
    {
      staleRow: await alpha.getByText("alpha-all-1", { exact: true }).isVisible(),
      pager: await alpha.locator(".data-table-pagination").isVisible(),
      retry: await alert.getByRole("button", { name: "Retry", exact: true }).isVisible(),
    },
    { staleRow: false, pager: false, retry: true },
  );
  await alert.getByRole("button", { name: "Retry", exact: true }).click();
  await alpha.getByText("alpha-all-2", { exact: true }).waitFor();
  assert.equal(await alert.count(), 0);
  assert.deepEqual(
    calls.map(({ page, size }) => [page, size]),
    [
      [1, 10],
      [2, 10],
      [2, 10],
    ],
  );
});

test("cancelling a draft queries the newest deferred keyword exactly once", async (t) => {
  const { calls, dialog, open, page, search } = await fixture(t);
  await open("alpha");
  const alpha = dialog("alpha");
  await alpha.getByText("alpha-all-1", { exact: true }).waitFor();
  await alpha.getByRole("button", { name: en.column.manualAdd, exact: true }).click();
  await alpha.getByPlaceholder(en.column.enterValue).fill("Draft to cancel");
  await search("alpha").fill("old-filter");
  await search("alpha").fill("latest-filter");
  await page.evaluate(() => new Promise((resolve) => setTimeout(resolve, 400)));
  assert.deepEqual(
    calls.map(({ keyword }) => keyword),
    [""],
  );

  const draft = alpha.getByRole("row").filter({ has: page.getByPlaceholder(en.column.enterValue) });
  await draft.getByRole("button", { name: en.common.cancel, exact: true }).click();
  await page.evaluate(() => new Promise((resolve) => setTimeout(resolve, 650)));
  assert.deepEqual(
    calls.map(({ keyword, page }) => [keyword, page]),
    [
      ["", 1],
      ["latest-filter", 1],
    ],
  );
  await alpha.getByText("alpha-latest-filter-1", { exact: true }).waitFor();
  assert.equal(await search("alpha").inputValue(), "latest-filter");
});

test("confirming a draft applies its deferred filter without losing the staged value", async (t) => {
  const { calls, dialog, open, page, search } = await fixture(t);
  await open("alpha");
  const alpha = dialog("alpha");
  await alpha.getByText("alpha-all-1", { exact: true }).waitFor();
  await alpha.getByRole("button", { name: en.column.manualAdd, exact: true }).click();
  const draft = alpha.getByPlaceholder(en.column.enterValue);
  await draft.fill("Keep my draft");
  await search("alpha").fill("deferred-filter");
  await draft.press("Enter");
  await page.evaluate(() => new Promise((resolve) => setTimeout(resolve, 650)));
  assert.deepEqual(
    calls.map(({ keyword }) => keyword),
    ["", "deferred-filter"],
  );
  await alpha.getByText("alpha-deferred-filter-1", { exact: true }).waitFor();
  await alpha.getByText("Keep my draft", { exact: true }).waitFor();
});

test("discarding an editor with a deferred filter never searches another table", async (t) => {
  const { calls, dialog, open, page, search, switchToBeta } = await fixture(t);
  await open("alpha");
  const alpha = dialog("alpha");
  await alpha.getByText("alpha-all-1", { exact: true }).waitFor();
  await alpha.getByRole("button", { name: en.column.manualAdd, exact: true }).click();
  await alpha.getByPlaceholder(en.column.enterValue).fill("Unsaved draft");
  await search("alpha").fill("old-table-filter");
  await alpha
    .locator('[data-slot="dialog-footer"]')
    .getByRole("button", { name: en.common.cancel, exact: true })
    .click();
  const warning = page.getByRole("alertdialog", { name: en.common.unsavedChanges });
  const editorShell = page.locator(".values-dialog");
  await Promise.race([editorShell.waitFor({ state: "hidden" }), warning.waitFor()]);
  if (await warning.isVisible())
    await warning.getByRole("button", { name: en.common.discard, exact: true }).click();
  await editorShell.waitFor({ state: "hidden" });
  await switchToBeta();
  await open("beta");
  await dialog("beta").getByText("beta-all-1", { exact: true }).waitFor();
  await page.evaluate(() => new Promise((resolve) => setTimeout(resolve, 400)));
  assert.deepEqual(
    calls.map(({ table, keyword }) => [table, keyword]),
    [
      ["alpha", ""],
      ["beta", ""],
    ],
  );
  assert.equal(await search("beta").inputValue(), "");
});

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
  await page
    .getByRole("heading", { name: "sample.beta", exact: true, includeHidden: true })
    .waitFor();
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

test("Alpha's pending save never locks or closes Beta's new editor", async (t) => {
  const {
    closeAlphaDuringSave,
    dialog,
    finishSave,
    open,
    page,
    saveButton,
    saveTargets,
    stage,
    startAlphaSave,
    switchToBeta,
    writes,
  } = await fixture(t, { holdSave: true });
  await startAlphaSave();
  await closeAlphaDuringSave();
  await switchToBeta();
  await open("beta");
  const beta = dialog("beta");
  await beta.getByText("beta-all-1", { exact: true }).waitFor();
  const betaCanSave = await saveButton("beta").isEnabled();
  if (betaCanSave) await stage("beta", "Beta-ready");
  await finishSave();
  assert.deepEqual(
    {
      betaCanSave,
      betaRemainsOpen: await beta.isVisible(),
      alphaFeedback: await page.getByText(en.common.saveSuccess, { exact: true }).count(),
    },
    { betaCanSave: true, betaRemainsOpen: true, alphaFeedback: 0 },
  );
  await beta.getByText("Beta-ready", { exact: true }).waitFor();
  await saveButton("beta").click();
  await beta.waitFor({ state: "hidden" });
  assert.deepEqual(saveTargets, [
    { table: "alpha", column: "alpha-status-id" },
    { table: "beta", column: "beta-status-id" },
  ]);
  assert.deepEqual(
    writes.map(({ body }) => body.values[0].value),
    ["Alpha-ready", "Beta-ready"],
  );
});

test("an Alpha save error is not reported in Beta and does not block Beta's current save", async (t) => {
  const {
    closeAlphaDuringSave,
    dialog,
    finishSave,
    open,
    page,
    saveButton,
    stage,
    startAlphaSave,
    switchToBeta,
    writes,
  } = await fixture(t, { holdSave: true, failAlphaSaveOnce: true });
  await startAlphaSave();
  await closeAlphaDuringSave();
  await switchToBeta();
  await open("beta");
  await dialog("beta").getByText("beta-all-1", { exact: true }).waitFor();
  await finishSave();
  assert.equal(
    await page.getByText("Alpha value changes were refused", { exact: true }).count(),
    0,
  );
  await stage("beta", "Beta-retry");
  await saveButton("beta").click();
  await dialog("beta").waitFor({ state: "hidden" });
  assert.deepEqual(
    writes.map(({ table }) => table),
    ["alpha", "beta"],
  );
});

test("reopening the same field waits out its write but does not inherit the previous save completion", async (t) => {
  const {
    closeAlphaDuringSave,
    dialog,
    dismiss,
    finishSave,
    open,
    page,
    saveButton,
    startAlphaSave,
    writes,
  } = await fixture(t, { holdSave: true });
  await startAlphaSave();
  await closeAlphaDuringSave();
  await open("alpha");
  const alpha = dialog("alpha");
  await alpha.getByText("alpha-all-1", { exact: true }).waitFor();
  assert.equal(await saveButton("alpha").isEnabled(), false);
  await finishSave();
  assert.equal(await alpha.isVisible(), true);
  assert.equal(await saveButton("alpha").isEnabled(), true);
  assert.equal(await page.getByText(en.common.saveSuccess, { exact: true }).count(), 0);
  assert.equal(writes.length, 1);
  await dismiss("alpha");
  await open("alpha");
  await alpha.getByText("Alpha-ready", { exact: true }).waitFor();
});

test("a current refusal retains the payload for a successful keyboard retry on the same column", async (t) => {
  const { dialog, finishSave, page, saveButton, saveTargets, startAlphaSave, writes } =
    await fixture(t, { holdSave: true, failAlphaSaveOnce: true });
  await startAlphaSave();
  await finishSave();
  await page.getByText("Alpha value changes were refused", { exact: true }).waitFor();
  await dialog("alpha").getByText("Alpha-ready", { exact: true }).waitFor();
  assert.equal(await saveButton("alpha").isEnabled(), true);
  await saveButton("alpha").press("Enter");
  await dialog("alpha").waitFor({ state: "hidden" });
  assert.deepEqual(saveTargets, [
    { table: "alpha", column: "alpha-status-id" },
    { table: "alpha", column: "alpha-status-id" },
  ]);
  assert.deepEqual(writes[0].body, writes[1].body);
});

test("an active save exposes an editing pause and never accepts an unsent inline change", async (t) => {
  const { dialog, finishSave, page, startAlphaSave, writes } = await fixture(t, {
    holdSave: true,
    alphaSynonyms: ["Base alias"],
  });
  await startAlphaSave();
  const alpha = dialog("alpha");
  const row = alpha.getByRole("row").filter({
    has: page.getByText("alpha-all-1", { exact: true }),
  });
  const addSynonym = row.getByRole("button", { name: /Add/ });
  const enabled = await addSynonym.isEnabled();
  const duringSave = {
    synonymCanChange: enabled,
    tagCanBeRemoved: await row
      .getByRole("button", { name: en.common.delete + " Base alias", exact: true })
      .count(),
    valueCanBeDeleted: await row
      .getByRole("button", { name: en.common.delete, exact: true })
      .isEnabled(),
    editingPauseAnnounced: await alpha
      .getByRole("status")
      .filter({ hasText: "Saving values. Editing is paused." })
      .isVisible(),
  };
  if (enabled) {
    await addSynonym.click();
    const input = row.getByPlaceholder(en.column.synonymPlaceholder);
    await input.fill("Unsent synonym");
    await input.press("Enter");
    await row.getByText("Unsent synonym", { exact: true }).waitFor();
  }
  await finishSave();
  await alpha.waitFor({ state: "hidden" });
  assert.deepEqual(duringSave, {
    synonymCanChange: false,
    tagCanBeRemoved: 0,
    valueCanBeDeleted: false,
    editingPauseAnnounced: true,
  });
  assert.deepEqual(writes[0].body.values, [{ id: "", value: "Alpha-ready", synonyms: [] }]);
});

test("a failed save unlocks same-field editing, and the retry includes the later synonym", async (t) => {
  const { dialog, finishSave, page, saveButton, startAlphaSave, writes } = await fixture(t, {
    holdSave: true,
    failAlphaSaveOnce: true,
    alphaSynonyms: ["Base alias"],
  });
  await startAlphaSave();
  await finishSave();
  const alpha = dialog("alpha");
  await page.getByText("Alpha value changes were refused", { exact: true }).waitFor();
  assert.equal(
    await alpha
      .getByRole("status")
      .filter({ hasText: "Saving values. Editing is paused." })
      .count(),
    0,
  );
  const row = alpha.getByRole("row").filter({
    has: page.getByText("alpha-all-1", { exact: true }),
  });
  assert.equal(
    await row.getByRole("button", { name: en.common.delete + " Base alias", exact: true }).count(),
    1,
  );
  await row.getByRole("button", { name: /Add/ }).click();
  const input = row.getByPlaceholder(en.column.synonymPlaceholder);
  await input.fill("Retry synonym");
  await input.press("Enter");
  await row.getByText("Retry synonym", { exact: true }).waitFor();
  await saveButton("alpha").press("Enter");
  await alpha.waitFor({ state: "hidden" });
  assert.deepEqual(writes[1].body, {
    values: [
      { id: "alpha", value: "alpha-all-1", synonyms: ["Base alias", "Retry synonym"] },
      { id: "", value: "Alpha-ready", synonyms: [] },
    ],
    deleted_ids: [],
  });
});
