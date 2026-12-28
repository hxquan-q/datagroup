// Run against a loopback frontend preview with node --test.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.SYNC_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const root = "/v1/data-sources/plant";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.SYNC_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, { ok = true, overwrite = true } = {}) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const release = Promise.withResolvers();
  const requested = Promise.withResolvers();
  const refreshed = Promise.withResolvers();
  t.after(() => release.resolve());
  const calls = [];
  const reads = [];
  let aCompleted = false;
  const rows = ["alpha", "beta"].map((name) => ({
    id: name,
    name,
    schema: "sample",
    datasource_id: "plant",
  }));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "sync-browser-fixture");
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
    if (pathname === `${root}/tables`) {
      if (aCompleted) refreshed.resolve();
      return json({ data: rows, total: rows.length });
    }
    const match = /^\/v1\/data-sources\/plant\/tables\/(alpha|beta)\/columns(\/sync)?$/.exec(
      pathname,
    );
    if (match) {
      const [, table, sync] = match;
      if (!sync && req.method() === "GET") {
        reads.push(table);
        const name = table === "alpha" && aCompleted && ok ? "alpha_after" : `${table}_field`;
        return json({ data: [{ id: name, name, column_type: "text" }], total: 1 });
      }
      if (sync && req.method() === "POST") {
        calls.push({ table, overwrite: url.searchParams.get("overwrite_existing") });
        if (table === "alpha") {
          requested.resolve();
          await release.promise;
          aCompleted = true;
          if (!ok)
            return route.fulfill({ status: 400, json: { message: "Old column sync failed" } });
        }
        return json({ id: table });
      }
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?table=alpha", origin).href);
  const heading = (table) => page.getByRole("heading", { name: `sample.${table}`, exact: true });
  const dialog = page.getByRole("dialog", { name: en.tableInfo.syncColumns });
  const confirm = dialog.getByRole("button", { name: en.common.confirmSync, exact: true });
  async function openSync() {
    await page.getByRole("button", { name: en.tableInfo.syncColumns, exact: true }).click();
    await dialog.waitFor();
  }
  await heading("alpha").waitFor();
  await page.getByText("alpha_field", { exact: true }).first().waitFor();
  await openSync();
  if (!overwrite)
    await dialog.getByText(en.tableInfo.syncColumnsOverwrite, { exact: true }).click();
  await confirm.click();
  await requested.promise;

  async function switchToBeta() {
    await dialog.getByRole("button", { name: en.common.cancel, exact: true }).click();
    await dialog.waitFor({ state: "hidden" });
    await page.getByTitle("beta", { exact: true }).click();
    await heading("beta").waitFor();
    await page.getByText("beta_field", { exact: true }).first().waitFor();
    await openSync();
  }
  return { calls, confirm, dialog, page, reads, refreshed, release, switchToBeta };
}

test("a completed alpha sync does not close or refetch the unrelated beta editor", async (t) => {
  const { calls, confirm, dialog, page, reads, refreshed, release, switchToBeta } =
    await fixture(t);
  await switchToBeta();
  const betaReads = reads.filter((table) => table === "beta").length;
  release.resolve();
  await refreshed.promise;
  await confirm.evaluate(
    (button) =>
      new Promise((resolve) => {
        const poll = () =>
          button.disabled ? requestAnimationFrame(poll) : requestAnimationFrame(resolve);
        poll();
      }),
  );
  assert.equal(await page.getByText(en.tableInfo.syncSuccess, { exact: true }).count(), 0);
  assert.equal(await dialog.isVisible(), true);
  assert.equal(await dialog.getByText("sample.beta", { exact: true }).isVisible(), true);
  assert.equal(
    await page
      .getByRole("heading", { name: "sample.beta", exact: true, includeHidden: true })
      .isVisible(),
    true,
  );
  assert.equal(reads.filter((table) => table === "beta").length, betaReads);

  await dialog.getByRole("button", { name: en.common.cancel, exact: true }).click();
  await dialog.waitFor({ state: "hidden" });
  await page.getByTitle("alpha", { exact: true }).click();
  await page.getByText("alpha_after", { exact: true }).first().waitFor();
  assert.deepEqual(calls, [{ table: "alpha", overwrite: "true" }]);
});

test("a failed alpha sync cannot surface as a beta error", async (t) => {
  const { calls, confirm, dialog, page, release, switchToBeta } = await fixture(t, { ok: false });
  await switchToBeta();
  const replied = page.waitForResponse(
    (response) => new URL(response.url()).pathname === `${root}/tables/alpha/columns/sync`,
  );
  release.resolve();
  await replied;
  await confirm.evaluate(
    (button) =>
      new Promise((resolve) => {
        const poll = () =>
          button.disabled ? requestAnimationFrame(poll) : requestAnimationFrame(resolve);
        poll();
      }),
  );
  assert.equal(await page.getByText("Old column sync failed", { exact: true }).count(), 0);
  assert.equal(await dialog.isVisible(), true);
  await confirm.click();
  await dialog.waitFor({ state: "hidden" });
  assert.deepEqual(
    calls.map(({ table }) => table),
    ["alpha", "beta"],
  );
});

test("confirming sync for the visible table refreshes its actual columns and keeps the requested options", async (t) => {
  const { calls, dialog, page, release } = await fixture(t, { overwrite: false });
  release.resolve();
  await dialog.waitFor({ state: "hidden" });
  await page.getByText("alpha_after", { exact: true }).first().waitFor();
  assert.deepEqual(calls, [{ table: "alpha", overwrite: "false" }]);
});
