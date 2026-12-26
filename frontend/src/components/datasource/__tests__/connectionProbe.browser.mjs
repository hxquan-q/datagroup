// Start a local production preview, then node --test this file.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.PROBE_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const dbUrl = (name) => `jdbc:mysql://127.0.0.1:3306/${name}`;
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.PROBE_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, respond) {
  const context = await browser.newContext({ viewport: { width: 1366, height: 850 } });
  t.after(() => context.close());
  const page = await context.newPage();
  const probes = [];
  const otherWrites = [];
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "probe-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const { pathname } = new URL(req.url());
    const json = (data) => route.fulfill({ json: data });
    if (pathname === "/v1/auth/me") return json({ id: "editor", name: "Editor", role: "ADMIN" });
    if (pathname === "/v1/system/config")
      return json({ supported_database_types: [{ type: "MYSQL", label: "MySQL" }] });
    if (pathname === "/v1/data-sources/test-connection" && req.method() === "POST") {
      const input = req.postDataJSON();
      probes.push(input);
      return respond(route, probes.length);
    }
    if (req.method() !== "GET") otherWrites.push(pathname);
    if (pathname === "/v1/data-sources") return json({ data: [], total: 0 });
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources", origin).href);
  const dialog = page.getByRole("dialog", { name: en.datasource.createTitle });
  const url = dialog.locator("textarea").first();
  const username = dialog.getByPlaceholder(en.common.username, { exact: true });
  const action = dialog.getByRole("button", { name: en.common.testConnection, exact: true });
  async function open() {
    await page
      .locator(".list-page > .detail-shell .detail-shell-actions")
      .getByRole("button", { name: en.datasource.createButton, exact: true })
      .click();
    await dialog.waitFor();
  }
  await open();
  await url.fill(dbUrl("old"));
  await username.fill("fixture-user");
  return { action, dialog, open, otherWrites, page, probes, url, username };
}

test("a successful old probe cannot verify an edited connection", async (t) => {
  const pending = Promise.withResolvers();
  const received = Promise.withResolvers();
  const delivered = Promise.withResolvers();
  t.after(() => pending.resolve());
  const { action, dialog, otherWrites, page, probes, url, username } = await fixture(
    t,
    async (route, index) => {
      if (index > 1) return route.fulfill({ json: true });
      received.resolve();
      await pending.promise;
      try {
        await route.fulfill({ json: true });
      } catch {
        /* The outdated request may already be cancelled. */
      } finally {
        delivered.resolve();
      }
    },
  );
  await action.click();
  await received.promise;
  await url.fill(dbUrl("new"));
  pending.resolve();
  await delivered.promise;
  await action.evaluate(
    (button) =>
      new Promise((resolve) => {
        const poll = () => (button.disabled ? requestAnimationFrame(poll) : resolve());
        poll();
      }),
  );
  assert.equal(await page.getByText(en.datasource.testSuccess, { exact: true }).count(), 0);

  await action.click();
  await dialog.getByText(en.datasource.testSuccess, { exact: true }).waitFor();
  assert.deepEqual(
    probes.map((probe) => probe.jdbc_url),
    [dbUrl("old"), dbUrl("new")],
  );
  await dialog.getByPlaceholder(en.common.placeholder.name).fill("Display name only");
  assert.equal(
    await dialog.getByText(en.datasource.testSuccess, { exact: true }).isVisible(),
    true,
  );
  await username.fill("another-user");
  assert.equal(await dialog.getByText(en.datasource.testSuccess, { exact: true }).count(), 0);
  assert.deepEqual(otherWrites, []);
});

test("closing and reopening drops an older failure; a current failure stays local", async (t) => {
  const pending = Promise.withResolvers();
  const received = Promise.withResolvers();
  const delivered = Promise.withResolvers();
  t.after(() => pending.resolve());
  const { action, dialog, open, otherWrites, url, username } = await fixture(
    t,
    async (route, index) => {
      if (index > 1) return route.fulfill({ json: false });
      received.resolve();
      await pending.promise;
      try {
        await route.fulfill({ status: 400, json: { message: "Original probe failed" } });
      } catch {
        /* The outdated request may already be cancelled. */
      } finally {
        delivered.resolve();
      }
    },
  );
  await action.click();
  await received.promise;
  await dialog.getByRole("button", { name: en.common.cancel, exact: true }).click();
  await dialog.waitFor({ state: "hidden" });
  await open();
  await url.fill(dbUrl("new"));
  await username.fill("fixture-user");
  pending.resolve();
  await delivered.promise;
  await action.evaluate(
    (button) =>
      new Promise((resolve) => {
        const poll = () => (button.disabled ? requestAnimationFrame(poll) : resolve());
        poll();
      }),
  );
  assert.equal(await dialog.getByRole("alert").count(), 0);
  await action.click();
  await dialog.getByRole("alert").filter({ hasText: en.datasource.testFailed }).waitFor();
  assert.deepEqual(otherWrites, []);
});
