// Exercise persisted service changes and published handoff, using only synthetic loopback data.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.MCP_LIFECYCLE_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));

const directory = "/mcp-services";
const servicesApi = "/v1/mcp-services";
const source = { id: "qa-source", name: "QA warehouse", type: "POSTGRESQL" };
const draftId = "fixture-created-service";
const active = {
  id: "published-fixture",
  name: "Quality release",
  code: "quality-release",
  description: "Read-only inspection totals.",
  status: "PUBLISHED",
  endpoint_path: "https://edge.example.test/quality-release/mcp",
  tool_count: 2,
  active_version_number: 7,
  active_version_id: "quality-v7",
  updated_at: "2026-12-09T01:00:00.000Z",
  created_by: "fixture-owner",
};
const endpointCopy = en.mcpService.accessConfig.copyEndpoint;
const initialFailure = "This synthetic save could not complete.";

let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_LIFECYCLE_CHROMIUM });
});
after(() => browser?.close());

function pageOf(data) {
  return { data, total: data.length, total_pages: 1 };
}

async function fixture(t, { mobile = false, manager = true, failFirstSave = false } = {}) {
  const context = await browser.newContext({
    viewport: { width: mobile ? 390 : 1440, height: mobile ? 844 : 900 },
    isMobile: mobile,
    hasTouch: mobile,
    deviceScaleFactor: 1,
    permissions: ["clipboard-read", "clipboard-write"],
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(6000);
  const services = new Map([[active.id, { ...active, editable: manager }]]);
  const effects = { writes: [], external: [], pageErrors: [] };
  let rejectNextSave = failFirstSave;
  page.on("pageerror", (error) => effects.pageErrors.push(error.message));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "mcp-lifecycle-local-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/*", (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (!["http:", "https:"].includes(url.protocol)) return route.continue();
    if (url.origin !== origin.origin) {
      effects.external.push(url.origin);
      return route.abort();
    }
    const path = url.pathname;
    if (!path.startsWith("/v1/")) return route.continue();
    const json = (body, status = 200) => route.fulfill({ status, json: body });
    const method = request.method();
    const suffix = path.startsWith(servicesApi + "/")
      ? path.slice(servicesApi.length + 1).split("/")
      : [];
    const [id, section] = suffix;
    if (path.startsWith("/v1/acls/MCP_SERVICE/") && method === "HEAD") {
      return route.fulfill({
        status: manager ? 200 : 403,
        headers: { "Content-Type": "application/json" },
      });
    }
    if (method !== "GET") {
      const payload = request.postDataJSON();
      effects.writes.push({ method, path, payload });
      if (!manager) return json({ message: "Read-only fixture" }, 403);
      if (method === "POST" && path === servicesApi) {
        services.set(draftId, {
          id: draftId,
          ...payload,
          editable: true,
          status: "DRAFT",
          endpoint_path: "",
          tool_count: 0,
        });
        return json({ id: draftId });
      }
      if (method === "PUT" && id && !section && services.has(id)) {
        if (rejectNextSave) {
          rejectNextSave = false;
          return json({ message: initialFailure }, 503);
        }
        services.set(id, { ...services.get(id), ...payload });
        return json({ id });
      }
      return json({ message: "Unexpected write in the local fixture" }, 405);
    }
    if (path === "/v1/auth/me")
      return json({ id: "fixture-reader", name: "QA operator", role: "ADMIN" });
    if (path === "/v1/system/config") return json({});
    if (path === "/v1/assistant/access") return json({ admin: false });
    if (path === "/v1/auth/api-keys") return json([]);
    if (path === "/v1/data-sources") return json(pageOf([source]));
    if (path === "/v1/subjects") return json(pageOf([]));
    if (path === servicesApi) {
      const keyword = (url.searchParams.get("keyword") || "").toLowerCase();
      return json(
        pageOf([...services.values()].filter((row) => row.name.toLowerCase().includes(keyword))),
      );
    }
    if (id && services.has(id)) {
      const service = services.get(id);
      if (!section) return json(service);
      if (section === "data-scope")
        return json({ items: service.data_scopes || [], resolved_data_sources: [] });
      if (section === "diff") return json({ has_changes: false, changes: [] });
      if (section === "prompts") return json([]);
      if (section === "snapshots") return json([]);
      if (section === "stats") return json({ live: [], history: [] });
    }
    return json({ message: "Not part of the lifecycle fixture" }, 404);
  });
  return {
    page,
    effects,
    open: (path = directory) => page.goto(new URL(path, origin).href),
  };
}

function box(owner, label) {
  return owner
    .getByRole("textbox", { name: label, exact: true })
    .or(owner.getByRole("textbox", { name: "*" + label, exact: true }))
    .or(owner.getByRole("textbox", { name: "* " + label, exact: true }));
}

function currentPath(page) {
  return new URL(page.url()).pathname.replace(/\/$/, "");
}

async function press(owner, label) {
  await owner.getByRole("button", { name: label, exact: true }).press("Enter");
}

test("a manager can create a draft service with a selected scope by the normal directory flow", async (t) => {
  const { page, effects, open } = await fixture(t);
  await open(directory + "?q=Quality");
  await page.getByRole("link", { name: active.name, exact: true }).waitFor();
  await press(page, en.mcpService.createButton);
  const form = page.getByRole("dialog", { name: en.mcpService.createTitle, exact: true });
  await form.waitFor();
  await box(form, en.mcpService.serviceCode).fill("workshop-metrics");
  await box(form, en.common.name).fill("Workshop metrics");
  await box(form, en.common.description).fill("Counts accepted batches.");
  await press(form, en.common.create);
  await page.getByText(en.mcpService.create.dataScopeRequired, { exact: true }).waitFor();
  assert.deepEqual(effects.writes, []);

  await press(form, en.mcpService.create.addDataScope);
  const scopePicker = page.getByRole("dialog", {
    name: en.mcpService.dataScope.addDialogTitle,
    exact: true,
  });
  await scopePicker.getByText(source.name, { exact: true }).click();
  await press(scopePicker, en.mcpService.dataScope.confirmAdd.replace("{count}", "1"));
  await scopePicker.waitFor({ state: "hidden" });
  await press(form, en.common.create);
  await page.waitForURL((url) => url.pathname.replace(/\/$/, "") === directory + "/" + draftId);
  await page.getByRole("heading", { name: "Workshop metrics", exact: true }).waitFor();
  assert.equal(new URL(page.url()).searchParams.get("q"), "Quality");
  assert.equal(await page.getByRole("button", { name: endpointCopy, exact: true }).count(), 0);
  assert.deepEqual(effects, {
    pageErrors: [],
    external: [],
    writes: [
      {
        method: "POST",
        path: servicesApi,
        payload: {
          code: "workshop-metrics",
          name: "Workshop metrics",
          description: "Counts accepted batches.",
          data_scopes: [
            { scope_type: "DATA_SOURCE", reference_id: source.id, reference_name: source.name },
          ],
        },
      },
    ],
  });
});

test("a keyboard basic edit keeps the draft after a failed save, then persists the retry on the same service", async (t) => {
  const { page, effects, open } = await fixture(t, { failFirstSave: true });
  const basic = directory + "/" + active.id + "/basic";
  await open(basic + "?q=Quality");
  await page.getByRole("heading", { name: active.name, exact: true }).waitFor();
  const name = box(page, en.common.name);
  const description = box(page, en.common.description);
  const save = page.getByRole("button", { name: en.common.save, exact: true });
  await name.waitFor();
  await save.and(page.locator(":disabled")).waitFor();
  await name.fill("  Quality release revised  ");
  await description.fill("");
  await save.press("Enter");
  await page.getByText(initialFailure, { exact: true }).waitFor();
  assert.equal(await name.inputValue(), "  Quality release revised  ");
  assert.equal(await description.inputValue(), "");
  assert.equal(await page.getByText(en.common.saveSuccess, { exact: true }).count(), 0);

  await save.press("Enter");
  await page.getByText(en.common.saveSuccess, { exact: true }).waitFor();
  await page.getByRole("heading", { name: "Quality release revised", exact: true }).waitFor();
  assert.equal(currentPath(page), basic);
  assert.equal(new URL(page.url()).searchParams.get("q"), "Quality");
  assert.equal(await save.isDisabled(), true, "A verified save must return to a clean form");
  await page.reload();
  await page.getByRole("heading", { name: "Quality release revised", exact: true }).waitFor();
  assert.equal(await name.inputValue(), "Quality release revised");
  assert.equal(await description.inputValue(), "");
  assert.deepEqual(effects, {
    pageErrors: [],
    external: [],
    writes: [1, 2].map(() => ({
      method: "PUT",
      path: servicesApi + "/" + active.id,
      payload: { name: "Quality release revised", description: "" },
    })),
  });
});

test("a read-only mobile basic deep link never offers editable fields or a save action", async (t) => {
  const { page, effects, open } = await fixture(t, { mobile: true, manager: false });
  const target = directory + "/" + active.id + "/basic";
  const checked = page.waitForResponse(
    (response) =>
      response.request().method() === "HEAD" &&
      new URL(response.url()).pathname === "/v1/acls/MCP_SERVICE/" + active.id &&
      response.status() === 403,
  );
  await open(target + "?q=Quality&page=2&size=10");
  await checked;
  await page.getByRole("heading", { name: active.name, exact: true }).waitFor();
  await page
    .getByRole("heading", { name: en.mcpService.nameAndDescription, exact: true })
    .or(page.getByRole("heading", { name: en.mcpService.tab.basic, exact: true }))
    .waitFor();
  await page.getByText(active.description, { exact: true }).first().waitFor();
  const name = box(page, en.common.name);
  const description = box(page, en.common.description);
  for (const field of [name, description]) {
    if (await field.count()) assert.equal(await field.isEditable(), false);
  }
  assert.equal(await page.getByRole("button", { name: en.common.save, exact: true }).count(), 0);
  assert.equal(currentPath(page), target);
  assert.deepEqual(Object.fromEntries(new URL(page.url()).searchParams), {
    q: "Quality",
    page: "2",
    size: "10",
  });
  assert.deepEqual(effects, { pageErrors: [], external: [], writes: [] });
});

test("a stored published connection deep link copies the exact endpoint without calling it", async (t) => {
  const { page, effects, open } = await fixture(t, { manager: false });
  const target = directory + "/" + active.id + "/connect";
  await open(target + "?q=Quality&page=2&size=10#mcp-service-client-setup");
  const copy = page.getByRole("button", { name: endpointCopy, exact: true });
  await copy.press("Enter");
  await copy.and(page.locator("[data-copied]")).waitFor();
  assert.equal(await page.evaluate(() => navigator.clipboard.readText()), active.endpoint_path);
  assert.equal(currentPath(page), target);
  const url = new URL(page.url());
  assert.equal(url.hash, "#mcp-service-client-setup");
  assert.deepEqual(Object.fromEntries(url.searchParams), { q: "Quality", page: "2", size: "10" });
  assert.deepEqual(effects, { pageErrors: [], external: [], writes: [] });
});
