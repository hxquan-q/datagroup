import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.MCP_SCOPE_READ_ORIGIN, 5278);
const serviceId = "scope-recovery-fixture";
const serviceRoute = "/mcp-services/" + serviceId;
const api = "/v1" + serviceRoute;
const service = {
  id: serviceId,
  name: "Manufacturing quality reporting",
  code: "scope_recovery_fixture",
  status: "DRAFT",
  tool_count: 0,
};
const knownScope = {
  id: "line-inspection-existing",
  scope_type: "SUBJECT",
  reference_id: "line-inspection",
  reference_name: "Existing line inspection subject",
};
const source = {
  id: "inventory-scope",
  scope_type: "DATA_SOURCE",
  reference_id: "inventory",
  reference_name: "Inventory reporting",
  access_mode: "SCHEMA_SCOPE",
  allowed_schemas: ["warehouse", "Parts_QA"],
};
const shipping = {
  scope_type: "SUBJECT",
  reference_id: "shipping",
  reference_name: "Shipping orders",
};
const successfulScope = (items) => ({ json: { items, resolved_data_sources: [] } });
let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.MCP_SCOPE_READ_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
});
after(() => browser?.close());

async function setup(t, width, responses) {
  const context = await browser.newContext({
    viewport: { width, height: 800 },
    reducedMotion: "reduce",
    hasTouch: width === 390,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(6500);
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "local-scope-reader-fixture");
    localStorage.setItem("locale", "en");
  });
  const reads = [];
  const writes = [];
  const outside = [];
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) {
      outside.push(url.pathname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const method = request.method();
    if (!["GET", "HEAD"].includes(method)) {
      writes.push([method, url.pathname]);
      return route.abort();
    }
    switch (url.pathname) {
      case "/v1/auth/me":
        return route.fulfill({
          json: { id: "fixture-editor", name: "Fixture editor", role: "ADMIN" },
        });
      case "/v1/system/config":
        return route.fulfill({ json: {} });
      case "/v1/acls/MCP_SERVICE/" + serviceId:
        return route.fulfill({ status: 200, contentType: "application/json" });
      case api:
        return route.fulfill({ json: service });
      case api + "/diff":
        return route.fulfill({ json: { has_changes: false, changes: [] } });
      case api + "/prompts":
        return route.fulfill({ json: [] });
      case api + "/data-scope": {
        const reply = responses[reads.push(url.pathname) - 1];
        if (typeof reply === "function") return route.fulfill(await reply());
        if (reply) return route.fulfill(reply);
        return route.fulfill({ status: 503, json: {} });
      }
      default:
        return route.fulfill({ status: 404, json: {} });
    }
  });
  const add = page.getByRole("button", { name: "Add Data Scope", exact: true });
  const empty = page.getByText("No data scope configured", { exact: true });
  const error = page.getByText("Could not load data scope", { exact: true });
  const retry = page.getByRole("button", { name: "Retry loading data scope" });
  return {
    page,
    add,
    empty,
    error,
    retry,
    reads,
    go: () => page.goto(new URL(serviceRoute + "/scope", origin).href),
    checkRequests() {
      assert.deepEqual(writes, [], "unexpected mutation");
      assert.deepEqual(outside, []);
      assert.deepEqual(errors, []);
    },
  };
}

for (const width of [1440, 390]) {
  test(`503 is not confirmed empty; keyboard retry restores the stored scope at ${width}px`, async (t) => {
    const response = Promise.withResolvers();
    t.after(() => response.resolve({ status: 503, json: {} }));
    const f = await setup(t, width, [() => response.promise, successfulScope([knownScope])]);
    const load = f.page.waitForRequest((request) => request.url().endsWith(api + "/data-scope"));
    const failure = f.page.waitForResponse(
      (result) => result.url().endsWith(api + "/data-scope") && result.status() === 503,
    );
    await f.go();
    await load;
    await f.add.waitFor();
    const pending = {
      empty: await f.empty.isVisible(),
      canEdit: await f.add.isEnabled(),
    };
    response.resolve({ status: 503, json: {} });
    await failure;
    await f.page.locator(".ep-loading-mask").first().waitFor({ state: "hidden" });
    assert.equal(await f.empty.isVisible(), false, "a 503 is not an empty result");
    assert.equal(await f.add.isEnabled(), false, "a failed read is not a writable baseline");
    assert.deepEqual(pending, { empty: false, canEdit: false });
    await f.error.waitFor();
    assert.equal(f.reads.length, 1);
    await f.retry.press("Enter");
    const recovered = f.page.getByRole("link", { name: knownScope.reference_name, exact: true });
    await recovered.waitFor();
    assert.equal(await f.error.isVisible(), false);
    assert.equal(await f.empty.isVisible(), false);
    assert.equal(await f.add.isEnabled(), true);
    assert.equal(f.reads.length, 2);
    f.checkRequests();
  });
}

test("only a confirmed empty response offers initial scope configuration", async (t) => {
  const f = await setup(t, 1024, [successfulScope([])]);
  await f.go();
  await f.empty.waitFor();
  assert.equal(await f.add.isEnabled(), true);
  assert.equal(await f.error.isVisible(), false);
  assert.equal(await f.retry.isVisible(), false);
  assert.equal(f.reads.length, 1);
  f.checkRequests();
});

test("scope search distinguishes no matches from no configuration and clears by keyboard", async (t) => {
  const f = await setup(t, 390, [successfulScope([knownScope, source, shipping])]);
  const { page } = f;
  await f.go();
  await page.getByRole("link", { name: shipping.reference_name }).waitFor();
  const search = page.getByRole("searchbox", { name: "Search by name or schema" });
  await search.fill("not configured");
  await page.getByText("No matching results", { exact: true }).waitFor();
  assert.equal(await f.empty.isVisible(), false);
  assert.equal(await page.getByRole("heading", { name: "Subject", exact: true }).count(), 0);
  await page.getByRole("button", { name: "Clear search" }).press("Enter");
  assert.equal(await search.inputValue(), "");
  assert.ok(await search.evaluate((element) => document.activeElement === element));
  await page.getByRole("heading", { name: "Subject", exact: true }).waitFor();
  await page.getByRole("heading", { name: "Data Source", exact: true }).waitFor();
  assert.equal(await page.getByText("Subject", { exact: true }).count(), 1);
  for (const item of [knownScope, source, shipping]) {
    assert.ok(await page.getByRole("link", { name: item.reference_name }).isVisible());
  }
  assert.equal(f.reads.length, 1);
  f.checkRequests();
});

test("filtered edits and removals preserve hidden entries in the full replacement", async (t) => {
  const writes = [];
  const stored = () => successfulScope(writes.at(-1).items);
  const f = await setup(t, 1366, [successfulScope([knownScope, source, shipping]), stored, stored]);
  const { page } = f;
  await page.setViewportSize({ width: 1366, height: 768 });
  await page.route(origin.origin + api + "/data-scope", (route) => {
    if (route.request().method() !== "PUT") return route.fallback();
    writes.push(route.request().postDataJSON());
    return route.fulfill({ json: { id: serviceId } });
  });
  await page.route(origin.origin + "/v1/data-sources/inventory/schemas", (route) =>
    route.fulfill({ json: source.allowed_schemas }),
  );
  await page.route(origin.origin + "/v1/data-sources?*", (route) =>
    route.fulfill({
      json: { data: [{ id: "inventory", name: source.reference_name }], total: 1 },
    }),
  );
  await f.go();
  const search = page.getByRole("searchbox", { name: "Search by name or schema" });
  await search.fill("  parts_qa  ");
  const edit = page.getByRole("button", { name: /Authorize by Schema/ });
  await edit.waitFor();
  assert.equal(await page.getByRole("link", { name: knownScope.reference_name }).count(), 0);
  await edit.press("Enter");
  const dialog = page.getByRole("dialog");
  await dialog.getByText("Data source imported tables", { exact: true }).click();
  await dialog.getByRole("button", { name: "Confirm", exact: true }).click();
  await page.getByText("No matching results", { exact: true }).waitFor();
  await page.locator('input[type="search"]:focus').waitFor();
  const edited = { ...source, access_mode: "IMPORTED_TABLES", allowed_schemas: [] };
  assert.deepEqual(writes, [{ items: [knownScope, edited, shipping] }]);

  await search.fill("SHIPping");
  await page.getByRole("link", { name: shipping.reference_name }).waitFor();
  await f.add.click();
  const existing = dialog.getByRole("checkbox", { name: source.reference_name });
  await existing.waitFor();
  assert.ok(await existing.isDisabled());
  await page.keyboard.press("Escape");
  const remove = page.getByRole("button", { name: /Delete/ });
  await remove.click();
  const confirm = page.getByRole("alertdialog");
  await confirm.getByRole("button", { name: "Cancel" }).click();
  assert.equal(writes.length, 1);
  await remove.press("Enter");
  await confirm.getByRole("button", { name: "Confirm" }).click();
  await page.getByText("No matching results", { exact: true }).waitFor();
  await page.locator('input[type="search"]:focus').waitFor();
  assert.deepEqual(writes, [
    { items: [knownScope, edited, shipping] },
    { items: [knownScope, edited] },
  ]);
  await page.getByRole("button", { name: "Clear search" }).click();
  await page.getByRole("link", { name: knownScope.reference_name }).waitFor();
  await page.getByRole("button", { name: /Data source imported tables/ }).waitFor();
  assert.equal(await page.getByRole("link", { name: shipping.reference_name }).count(), 0);
  f.checkRequests();
});

test("filtered additions preserve the full scope and deleting one match restores search focus", async (t) => {
  const writes = [];
  const stored = () => successfulScope(writes.at(-1).items);
  const f = await setup(t, 1366, [successfulScope([knownScope, source, shipping]), stored, stored]);
  const { page } = f;
  const extra = { id: "other", name: "Shipping returns" };
  let failedPayload;
  await page.route(origin.origin + api + "/data-scope", (route) => {
    if (route.request().method() !== "PUT") return route.fallback();
    if (!failedPayload) {
      failedPayload = route.request().postDataJSON();
      return route.fulfill({ status: 503, json: {} });
    }
    writes.push(route.request().postDataJSON());
    return route.fulfill({ json: { id: serviceId } });
  });
  await page.route(origin.origin + "/v1/data-sources?*", (route) =>
    route.fulfill({ json: { data: [extra], total: 1 } }),
  );
  await f.go();
  const search = page.getByRole("searchbox", { name: "Search by name or schema" });
  await search.fill("shipping");
  await page.getByRole("link", { name: shipping.reference_name }).waitFor();
  await f.add.press("Enter");
  const picker = page.getByRole("dialog");
  await picker.getByRole("checkbox", { name: extra.name }).click();
  const addSelection = picker.getByRole("button", { name: "Confirm (1)", exact: true });
  const failed = page.waitForResponse(
    (res) => res.request().method() === "PUT" && res.status() === 503,
  );
  await addSelection.press("Enter");
  await failed;
  assert.equal(await picker.getByRole("checkbox", { name: extra.name }).isChecked(), true);
  await addSelection.click();
  await page.getByRole("link", { name: extra.name }).waitFor();
  const added = {
    scope_type: "DATA_SOURCE",
    reference_id: extra.id,
    reference_name: extra.name,
    access_mode: "IMPORTED_TABLES",
    allowed_schemas: [],
  };
  assert.deepEqual(writes, [{ items: [knownScope, source, shipping, added] }]);
  assert.deepEqual(failedPayload, writes[0]);
  await page.getByRole("button", { name: /Delete.*Shipping orders/ }).press("Enter");
  await page.getByRole("alertdialog").getByRole("button", { name: "Confirm" }).press("Enter");
  await page.getByRole("link", { name: shipping.reference_name }).waitFor({ state: "detached" });
  await page.getByRole("link", { name: extra.name }).waitFor();
  assert.deepEqual(writes[1], { items: [knownScope, source, added] });
  await page.locator('input[type="search"]:focus').waitFor();
  assert.equal(await search.inputValue(), "shipping");
  f.checkRequests();
});
