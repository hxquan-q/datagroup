// Run against a local production preview with node --test.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.DATASOURCE_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.DATASOURCE_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t) {
  const context = await browser.newContext({ viewport: { width: 1366, height: 900 } });
  t.after(() => context.close());
  const page = await context.newPage();
  const writes = [];
  const rows = Object.fromEntries(
    ["source-a", "source-b"].map((id) => [
      id,
      (id === "source-a" ? ["alpha", "beta", "gamma"] : ["other"]).map((name) => ({
        id: name,
        name,
        schema: "sales",
        datasource_id: id,
      })),
    ]),
  );
  let releaseDelete;
  let observedDelete;
  const delay = new Promise((resolve) => (releaseDelete = resolve));
  const deleting = new Promise((resolve) => (observedDelete = resolve));
  t.after(() => releaseDelete());
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const { pathname } = new URL(req.url());
    const json = (data) => route.fulfill({ json: data });
    if (pathname === "/v1/auth/me")
      return json({ id: "operator", name: "Operator", role: "ADMIN" });
    if (pathname === "/v1/system/config") return json({});
    if (pathname === "/v1/data-sources")
      return json({ data: [{ id: "source-a", name: "source-a", type: "POSTGRESQL" }], total: 1 });
    const match = /^\/v1\/data-sources\/([^/]+)(?:\/(.*))?$/.exec(pathname);
    if (!match) return route.fulfill({ status: 404, json: {} });
    const [, id, rest] = match;
    if (id && !rest) return json({ id, name: id, default_schema: "sales" });
    if (id && rest === "tables") return json({ data: rows[id], total: rows[id]?.length ?? 0 });
    if (rest?.endsWith("/columns")) return json({ data: [], total: 0 });
    if (id && rest === "tables/alpha" && req.method() === "DELETE") {
      writes.push([id, "alpha"]);
      observedDelete();
      await delay;
      rows[id] = rows[id].filter(({ id }) => id !== "alpha");
      return route.fulfill({ status: 204 });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources/source-a/tables?table=alpha", origin).href);
  const heading = (name) => page.getByRole("heading", { name: `sales.${name}`, exact: true });
  await heading("alpha").waitFor();
  await page.getByRole("button", { name: en.common.remove, exact: true }).click();
  await page.getByRole("button", { name: en.common.confirm, exact: true }).click();
  await deleting;
  return { page, heading, releaseDelete, writes };
}

test("deleting a table does not hijack the table selected while its request is pending", async (t) => {
  const { page, heading, releaseDelete, writes } = await fixture(t);
  await page.getByTitle("gamma", { exact: true }).click();
  await heading("gamma").waitFor();
  releaseDelete();
  await page.getByText(en.tableInfo.removeSuccess, { exact: true }).waitFor();
  await page.getByTitle("alpha", { exact: true }).waitFor({ state: "hidden" });
  assert.equal(new URL(page.url()).searchParams.get("table"), "gamma");
  assert.equal(await heading("gamma").isVisible(), true);
  assert.deepEqual(writes, [["source-a", "alpha"]]);
});

test("deleting the active table moves to an adjacent surviving table", async (t) => {
  const { page, heading, releaseDelete, writes } = await fixture(t);
  releaseDelete();
  await heading("beta").waitFor();
  await page.getByTitle("alpha", { exact: true }).waitFor({ state: "hidden" });
  assert.equal(new URL(page.url()).searchParams.get("table"), "beta");
  assert.deepEqual(writes, [["source-a", "alpha"]]);
});

test("a late removal does not add unrelated table selection to the destination URL", async (t) => {
  const { page, releaseDelete, writes } = await fixture(t);
  await page.getByRole("link", { name: en.layout.side.dataSources, exact: true }).first().click();
  await page.waitForURL((url) => url.pathname === "/datasources");
  releaseDelete();
  await page.getByText(en.tableInfo.removeSuccess, { exact: true }).waitFor();
  await page.getByRole("heading", { name: en.layout.side.dataSources, exact: true }).waitFor();
  assert.equal(new URL(page.url()).searchParams.get("table"), null);
  assert.deepEqual(writes, [["source-a", "alpha"]]);
});
