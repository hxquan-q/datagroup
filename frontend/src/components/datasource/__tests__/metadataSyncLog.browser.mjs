// Run against a loopback frontend preview with node --test.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.SYNC_LOG_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const root = "/v1/data-sources/plant";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.SYNC_LOG_TEST_CHROMIUM });
});
after(() => browser?.close());

function response(label) {
  return {
    total: 22,
    data: [
      {
        id: label,
        datasource_id: "plant",
        status: "CHANGED",
        change_count: 1,
        changes: [{ table_name: label, change_type: "COLUMN_ADDED", detail: "New column" }],
        duration_ms: 4,
        created_at: "2026-12-08T12:00:00Z",
      },
    ],
  };
}

async function fixture(t, { failure = false } = {}) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const release = Promise.withResolvers();
  const started = Promise.withResolvers();
  const delivered = Promise.withResolvers();
  t.after(() => release.resolve());
  const pages = [];
  const writes = [];
  let firstReads = 0;
  let secondReads = 0;
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "sync-log-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const { pathname } = url;
    const json = (data) => route.fulfill({ json: data });
    if (req.method() === "HEAD" && pathname.startsWith("/v1/acls/DATA_SOURCE/"))
      return route.fulfill({ status: 403 });
    if (req.method() !== "GET") writes.push(pathname);
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === root) return json({ id: "plant", name: "Plant", default_schema: "sample" });
    if (pathname === `${root}/tables`) return json({ data: [], total: 0 });
    if (pathname === `${root}/metadata-sync-logs`) {
      const n = Number(url.searchParams.get("page"));
      pages.push(n);
      if (n === 1)
        return json(response(++firstReads === 1 ? "initial-page-one" : "fresh-page-one"));
      if (n === 2 && ++secondReads === 1) {
        started.resolve();
        await release.promise;
        try {
          if (failure)
            await route.fulfill({ status: 400, json: { message: "Page two logs unavailable" } });
          else await json(response("stale-page-two"));
        } catch {
          /* The old read may be cancelled by the frontend. */
        } finally {
          delivered.resolve();
        }
        return;
      }
      return json(response("retried-page-two"));
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/plant/tables?syncLog=1", origin).href);
  const dialog = page.getByRole("dialog", { name: en.metadataSync.title });
  const text = (label) => dialog.getByText(label, { exact: true }).first();
  await text("initial-page-one").waitFor();
  const next = dialog.locator(".ep-pagination .btn-next");
  await next.click();
  await started.promise;
  async function reopen() {
    await dialog.getByRole("button", { name: en.common.close, exact: true }).click();
    await dialog.waitFor({ state: "hidden" });
    await page.getByRole("button", { name: en.metadataSync.title, exact: true }).click();
    await text("fresh-page-one").waitFor();
  }
  async function finish() {
    release.resolve();
    await delivered.promise;
    await dialog.evaluate(
      (node) =>
        new Promise((resolve) => {
          const settled = () =>
            node.querySelector(".ep-loading-mask:not([style*='display: none'])")
              ? requestAnimationFrame(settled)
              : requestAnimationFrame(resolve);
          settled();
        }),
    );
  }
  return { dialog, finish, page, pages, reopen, text, writes };
}

test("a late page-two result cannot replace fresh page-one sync logs after reopening", async (t) => {
  const { dialog, finish, pages, reopen, text, writes } = await fixture(t);
  await reopen();
  await finish();
  assert.equal(await text("fresh-page-one").isVisible(), true);
  assert.equal(await text("stale-page-two").count(), 0);
  assert.equal((await dialog.locator(".ep-pager .is-active").textContent())?.trim(), "1");
  assert.deepEqual(pages, [1, 2, 1]);
  assert.deepEqual(writes, []);
});

test("a failed request from the old drawer does not alter the reopened drawer", async (t) => {
  const { finish, page, pages, reopen, text, writes } = await fixture(t, { failure: true });
  await reopen();
  await finish();
  assert.equal(await text("fresh-page-one").isVisible(), true);
  assert.equal(await page.getByText("Page two logs unavailable", { exact: true }).count(), 0);
  assert.deepEqual(pages, [1, 2, 1]);
  assert.deepEqual(writes, []);
});

test("a current page error is visible and retry reloads the same page", async (t) => {
  const { dialog, finish, pages, text, writes } = await fixture(t, { failure: true });
  await finish();
  await dialog.getByRole("alert").filter({ hasText: "Page two logs unavailable" }).waitFor();
  await dialog.getByRole("button", { name: en.common.refresh, exact: true }).click();
  await text("retried-page-two").waitFor();
  assert.equal((await dialog.locator(".ep-pager .is-active").textContent())?.trim(), "2");
  assert.deepEqual(pages, [1, 2, 2]);
  assert.deepEqual(writes, []);
});
