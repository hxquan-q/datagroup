// Browser fixture for the service editor's real settings route. No mutations or outside requests.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";

const origin = new URL(process.env.MCP_SCOPE_READ_ORIGIN || "http://127.0.0.1:5278");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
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
    checkReadOnly() {
      assert.deepEqual(writes, [], "only synthetic GETs; the test must not change scope");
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
    f.checkReadOnly();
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
  f.checkReadOnly();
});
