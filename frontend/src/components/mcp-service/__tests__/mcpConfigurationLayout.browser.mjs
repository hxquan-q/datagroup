// Exercise the public console routes against local fixture responses only.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.MCP_CONFIGURATION_ORIGIN);
const shots = process.env.MCP_CONFIGURATION_SHOTS;
const beforeFix = Boolean(process.env.MCP_CONFIGURATION_BEFORE);
const servicePath = "/mcp-services/quality";
const api = "/v1" + servicePath;
const service = {
  id: "quality",
  code: "synthetic_quality_inspection",
  name: "Manufacturing quality and traceability reporting",
  description: "Quality measurements and inspection trends for warehouse teams.",
  status: "PUBLISHED",
  active_version_number: 7,
  endpoint_path: "/synthetic_quality_inspection/mcp",
  tool_count: 4,
  updated_at: "2026-12-08T09:00:00Z",
};
const variants = [
  service,
  {
    ...service,
    id: "draft",
    code: "synthetic_draft",
    name: "Station reporting draft",
    status: "DRAFT",
    active_version_number: null,
  },
  {
    ...service,
    id: "off",
    code: "synthetic_disabled",
    name: "Archived inspection service",
    status: "DISABLED",
  },
];
const query = "?q=quality&page=1&size=10";
let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.MCP_CONFIGURATION_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, { width, status = "PUBLISHED", cards = false }) {
  const mobile = width === 390;
  const context = await browser.newContext({
    viewport: { width, height: mobile ? 820 : 900 },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
    hasTouch: mobile,
    permissions: ["clipboard-read", "clipboard-write"],
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(8500);
  const ui = mobile ? zh : en;
  const writes = [];
  const errors = [];
  const unknown = [];
  let record = { ...service, status };
  await page.addInitScript(
    ({ language, cards }) => {
      localStorage.setItem("access_token", "browser-fixture");
      localStorage.setItem("locale", language);
      if (cards) localStorage.setItem("xiaoai.mcpServices.view", "cards");
    },
    { language: mobile ? "zh" : "en", cards },
  );
  page.on("pageerror", (error) => errors.push(error.message));
  page.on("console", (message) => {
    if (message.type() === "error" && !message.text().includes("Failed to load resource"))
      errors.push(message.text());
  });
  await page.route("**/*", (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) {
      unknown.push(url.pathname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const method = request.method();
    const json = (data) => route.fulfill({ json: data });
    if (url.pathname === api && method === "PUT") {
      const body = request.postDataJSON();
      writes.push([method, url.pathname, body]);
      record = { ...record, ...body };
      return json({ id: record.id });
    }
    if (method === "POST" && [api + "/enable", api + "/disable"].includes(url.pathname)) {
      writes.push([method, url.pathname]);
      record = { ...record, status: url.pathname.endsWith("/enable") ? "PUBLISHED" : "DISABLED" };
      return json({ id: record.id });
    }
    if (!["GET", "HEAD"].includes(method)) {
      writes.push([method, url.pathname]);
      return route.abort();
    }
    if (url.pathname.endsWith("/stats")) {
      return json({
        total_calls: 32,
        today_calls: 5,
        success_rate: 99,
        avg_duration_ms: 140,
        daily_trend: [],
        tool_distribution: [],
      });
    }
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester", role: "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/mcp-services":
        return json({ data: [record, ...variants.slice(1)], total: 3, total_pages: 1 });
      case api:
        return json(record);
      case api + "/diff":
        return json({ has_changes: false, changes: [], active_version_number: 7 });
      case api + "/prompts":
        return json([]);
      case api + "/data-scope":
        return json({ items: [], resolved_data_sources: [] });
      case api + "/tools":
        return json({ prebuilt: [], custom: [] });
      case api + "/invocation-logs":
        return json({ data: [], total: 0, total_pages: 0 });
      case api + "/access":
        return json({ access_key: "fixture-key", ip_allowlist: [], call_timeout_seconds: null });
      default:
        return route.fulfill({ status: 404, json: {} });
    }
  });
  const capture = async (step) => {
    if (shots)
      await page.screenshot({
        path: path.join(shots, `mcp-config-${beforeFix ? "before" : "after"}-${width}-${step}.png`),
        animations: "disabled",
      });
  };
  const open = (location) => page.goto(new URL(location, origin).href);
  const basic = async () => {
    const nav = page.getByRole("navigation", { name: ui.mcpService.sectionsLabel });
    if (mobile) {
      await nav.getByRole("button").tap();
      await page
        .getByRole("dialog")
        .getByRole("link", { name: ui.mcpService.tab.basic, exact: true })
        .tap();
    } else {
      await nav.getByRole("link", { name: ui.mcpService.tab.basic, exact: true }).press("Enter");
    }
    await page.waitForURL((url) => url.pathname === servicePath + "/basic");
  };
  const noOverflow = async () =>
    assert.equal(
      await page
        .locator("#main-content")
        .evaluate((node) => node.scrollWidth <= node.clientWidth + 1),
      true,
    );
  return { page, ui, writes, errors, unknown, capture, open, basic, noOverflow };
}

for (const width of [1440, 1024, 390]) {
  test(`real service directory, overview and basic workspace at ${width}px`, async (t) => {
    const f = await fixture(t, { width });
    const labels = f.ui.mcpService;
    await f.open("/mcp-services" + query);
    const serviceLink = f.page.getByRole("link", { name: service.name, exact: true }).first();
    await serviceLink.waitFor();
    assert.equal(await f.page.getByRole("heading", { level: 1, name: labels.title }).count(), 1);
    await f.capture("directory");
    await serviceLink.press("Enter");
    await f.page.getByRole("heading", { level: 1, name: service.name }).waitFor();
    const runtime = f.page.getByRole("region", { name: labels.runtime.title });
    await runtime.waitFor();
    if (!beforeFix) {
      const primary = runtime.getByRole("link", { name: labels.tab.connect, exact: true });
      assert.ok(
        await primary.evaluate((link) => {
          const luminance = (css) => {
            const components = Array.from(css.matchAll(/\d+(?:\.\d+)?/g), ([n]) => Number(n) / 255);
            return components
              .slice(0, 3)
              .reduce(
                (total, channel, index) =>
                  total +
                  (channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4) *
                    [0.2126, 0.7152, 0.0722][index],
                0,
              );
          };
          const style = getComputedStyle(link);
          const fg = luminance(style.color);
          const bg = luminance(style.backgroundColor);
          return (Math.max(fg, bg) + 0.05) / (Math.min(fg, bg) + 0.05) >= 4.5;
        }),
        "The primary link should contrast with its filled background",
      );
    }
    await f.capture("overview");
    await f.noOverflow();
    await f.basic();
    if (beforeFix) {
      await f.page.locator("#mcp-service-name").waitFor();
      assert.equal(
        await f.page.getByRole("button", { name: f.ui.common.save, exact: true }).count(),
        1,
      );
    } else {
      await f.page.getByRole("heading", { name: labels.configuration.identity }).waitFor();
      const settings = f.page.locator("form");
      await settings.getByRole("textbox", { name: f.ui.common.name, exact: true }).waitFor();
      assert.equal(
        await settings.getByRole("button", { name: f.ui.common.save, exact: true }).isDisabled(),
        true,
      );
      const actions = f.page.getByRole("region", { name: labels.configuration.availability });
      await actions.waitFor();
      assert.equal(
        await actions.getByRole("button", { name: labels.disable, exact: true }).count(),
        1,
      );
      await f.noOverflow();
    }
    await f.capture("basic");
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
    assert.deepEqual(f.unknown, []);
  });
}

if (!beforeFix) {
  test("editable settings validate and save from the keyboard without replacing the route", async (t) => {
    const f = await fixture(t, { width: 1440 });
    await f.open(servicePath + "/basic" + query);
    const settings = f.page.locator("form");
    const name = settings.getByRole("textbox", { name: f.ui.common.name, exact: true });
    const description = settings.getByRole("textbox", {
      name: f.ui.common.description,
      exact: true,
    });
    const widths = await name.evaluate((el) => ({
      fields: el.closest(".identity-fields").getBoundingClientRect().width,
      form: el.closest("form").getBoundingClientRect().width,
    }));
    assert.ok(Math.abs(widths.fields - widths.form) <= 1, JSON.stringify(widths));
    await name.fill("  ");
    await name.press("Enter");
    await settings
      .getByText(f.ui.common.required.replace("{name}", f.ui.common.name), { exact: true })
      .waitFor();
    await f.page.waitForFunction(
      (input) => input === document.activeElement,
      await name.elementHandle(),
    );
    assert.deepEqual(f.writes, []);

    const savedName = "Manufacturing quality reporting";
    await name.fill(savedName);
    await description.fill("");
    await name.press("Enter");
    await f.page.getByRole("heading", { level: 1, name: savedName }).waitFor();
    await f.page.waitForURL(new URL(servicePath + "/basic" + query, origin).href);
    assert.deepEqual(f.writes, [["PUT", api, { name: savedName, description: "" }]]);
    assert.deepEqual(f.errors, []);
  });

  test("service identifiers stay copyable from the basic workspace", async (t) => {
    const f = await fixture(t, { width: 1024 });
    const labels = f.ui.mcpService;
    await f.open(servicePath + "/basic" + query);
    const code = f.page.getByRole("button", {
      name: f.ui.common.copyNamed.replace("{name}", labels.serviceCode),
      exact: true,
    });
    await code.press("Enter");
    await f.page.waitForFunction(
      async (expected) => (await navigator.clipboard.readText()) === expected,
      service.code,
    );
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
  });

  test("mobile creation dialog keeps shared fields and the separate scope group within the viewport", async (t) => {
    const f = await fixture(t, { width: 390 });
    const labels = f.ui.mcpService;
    await f.open("/mcp-services" + query);
    const create = f.page.getByRole("button", { name: labels.createButton, exact: true });
    await create.press("Enter");
    const dialog = f.page.getByRole("dialog", { name: labels.createTitle });
    await dialog.getByRole("textbox", { name: labels.serviceCode, exact: true }).waitFor();
    await dialog.getByRole("textbox", { name: f.ui.common.name, exact: true }).waitFor();
    await dialog
      .getByRole("region", { name: labels.create.dataScopeSection, exact: true })
      .waitFor();
    const bounds = await dialog.boundingBox();
    assert.ok(bounds.x >= 0 && bounds.x + bounds.width <= 391, JSON.stringify(bounds));
    await f.capture("create");
    await f.page.keyboard.press("Escape");
    await dialog.waitFor({ state: "hidden" });
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
  });

  test("published endpoint settings remain separate from service availability on short screens", async (t) => {
    const f = await fixture(t, { width: 390, status: "DISABLED" });
    const labels = f.ui.mcpService;
    await f.open(servicePath + "/connect" + query);
    assert.equal(await f.page.getByRole("button", { name: labels.enable, exact: true }).count(), 0);
    const manage = f.page.getByRole("link", { name: labels.configuration.manageAvailability });
    await manage.press("Enter");
    await f.page.waitForURL(
      new URL(servicePath + "/basic" + query + "#service-availability", origin).href,
    );
    const availability = f.page.getByRole("region", { name: labels.configuration.availability });
    await availability.waitFor();
    await f.page.waitForFunction(
      (node) => node === document.activeElement,
      await availability.elementHandle(),
    );
    await availability.getByRole("button", { name: labels.enable, exact: true }).tap();
    await availability.getByRole("button", { name: labels.disable, exact: true }).waitFor();
    assert.deepEqual(f.writes, [["POST", api + "/enable"]]);
    await f.capture("availability");
    assert.deepEqual(f.errors, []);
    assert.deepEqual(f.unknown, []);
  });
}

for (const width of [1366, 1848]) {
  test(`configuration forms align labels, long controls and actions at ${width}px`, async (t) => {
    const { page, open, ui, errors } = await fixture(t, { width });
    async function bounds(name) {
      const text = page.getByRole("textbox", { name, exact: true });
      await text.waitFor();
      await page.evaluate(() => document.fonts.ready);
      return text.evaluate((control) => {
        const form = control.closest("form");
        const label = control.labels[0].getBoundingClientRect();
        const field = control.getBoundingClientRect();
        const actions = form.querySelector(".form-action-bar").getBoundingClientRect();
        return [label.left, field.right, actions.left, actions.right];
      });
    }
    await open(servicePath + "/basic");
    const basic = await bounds(ui.common.description);
    const nav = page.getByRole("navigation", { name: ui.mcpService.sectionsLabel });
    await nav
      .getByRole("link", { name: ui.mcpService.tab.accessControl, exact: true })
      .press("Enter");
    const access = await bounds(ui.mcpService.accessControl.ipAllowlist);
    assert.deepEqual(access, basic);
    assert.ok(basic[3] - basic[2] >= width - 310, JSON.stringify(basic));
    assert.deepEqual(errors, []);
  });
}

test("refresh failure keeps the current service and retries on its original tab", async (t) => {
  const { page, open, ui } = await fixture(t, { width: 1366 });
  await open(servicePath + "/basic" + query);
  const labels = ui.mcpService;
  const name = page.getByRole("textbox", { name: ui.common.name, exact: true });
  await name.fill("New name");
  await page.route("**" + api, (route) =>
    route.request().method() === "GET"
      ? route.fulfill({ status: 503, json: {} })
      : route.fallback(),
  );
  await name.press("Enter");
  await page.getByRole("alert").filter({ hasText: labels.configuration.refreshFailed }).waitFor();
  assert.equal(await name.inputValue(), "New name");
  assert.equal(await name.isDisabled(), true);
  await page.unroute("**" + api);
  await page.getByRole("button", { name: labels.accessConfig.retryDetails }).press("Enter");
  await page.getByRole("heading", { name: "New name", level: 1 }).waitFor();
  assert.equal(await name.isEnabled(), true);
  assert.equal(new URL(page.url()).pathname, servicePath + "/basic");
});

test("a phone shows the complete client version once in the QA details", async (t) => {
  const { page, open, ui, errors } = await fixture(t, { width: 390 });
  const version = "release-" + "20261230".repeat(10);
  const row = {
    id: "qa-version",
    service_id: "quality",
    question: "Version check",
    client_app: "Fixture connector",
    client_version: version,
    outcome: "answered",
    triage_status: "OPEN",
    created_at: "2026-12-01T10:00:00Z",
  };
  await page.route("**/v1/mcp-services/*/qa-logs?**", (route) =>
    route.fulfill({ json: { data: [row], total: 1, total_pages: 1 } }),
  );
  await open(servicePath + "/qa-logs");
  await page
    .getByRole("button", { name: new RegExp(ui.common.detail + ".*Version check") })
    .click();
  const dialog = page.getByRole("dialog");
  const value = dialog.getByText(version, { exact: true });
  await value.waitFor();
  assert.ok(await value.evaluate((node) => node.scrollWidth <= node.clientWidth + 1));
  assert.equal((await dialog.innerText()).split(version).length, 2);
  assert.deepEqual(errors, []);
});

test("QA filters survive navigation and reload per account and service without restoring selections", async (t) => {
  const { page, open, ui, basic, errors } = await fixture(t, { width: 1366 });
  const labels = ui.mcpService.qaLogs;
  const path = servicePath + "/qa-logs" + query;
  const secret = "fixture-sensitive-text";
  const reads = [];
  const row = {
    id: "example",
    service_id: "quality",
    question: "Synthetic question",
    answer_summary: "Synthetic answer",
    triage_status: "OPEN",
    created_at: "2026-12-01T10:00:00Z",
  };
  await page.route("**/v1/mcp-services/*/qa-logs?**", (route) => {
    const filters = Object.fromEntries(new URL(route.request().url()).searchParams);
    reads.push(filters);
    const data = filters.keyword ? [] : [row];
    return route.fulfill({ json: { data, total: data.length, total_pages: data.length } });
  });
  await open(path);
  const keyword = page.getByPlaceholder(labels.keywordPlaceholder);
  const triage = page.getByRole("tab", { name: labels.triageStatuses.OPEN, exact: true });
  const selection = page.locator('[data-select-log="example"] [role="checkbox"]').first();
  await triage.press("Enter");
  await selection.click();
  await page.getByRole("button", { name: labels.batchIgnore, exact: true }).waitFor();
  await page.reload();
  await selection.waitFor();
  assert.equal(await selection.getAttribute("aria-checked"), "false");
  assert.equal(await triage.getAttribute("aria-selected"), "true");
  await page.getByRole("combobox", { name: ui.common.rowsPerPage }).press("Enter");
  await page
    .getByRole("option", { name: ui.common.pageSizeOption.replace("{size}", "20") })
    .click();
  await keyword.fill(secret);
  await keyword.press("Enter");
  const empty = page.getByText(labels.empty, { exact: true });
  await empty.waitFor();
  await page.reload();
  await empty.waitFor();
  assert.equal(reads.at(-1).keyword, secret);
  assert.equal(reads.at(-1).triage_status, "OPEN");
  assert.equal(reads.at(-1).size, "20");
  assert.equal(new URL(page.url()).search, query);
  assert.equal(await page.evaluate((q) => JSON.stringify(localStorage).includes(q), secret), false);
  await basic();
  await page.goBack();
  await empty.waitFor();
  assert.equal(await keyword.inputValue(), secret);
  await page.route("**/v1/mcp-services/other", (route) =>
    route.fulfill({ json: { ...service, id: "other" } }),
  );
  await open("/mcp-services/other/qa-logs");
  await selection.waitFor();
  assert.equal(await keyword.inputValue(), "");
  await page.route("**/v1/auth/me", (route) =>
    route.fulfill({ json: { id: "another", name: "Second tester", role: "ADMIN" } }),
  );
  await open(path);
  await selection.waitFor();
  assert.equal(await keyword.inputValue(), "");
  await page.unroute("**/v1/auth/me");
  await page.reload();
  await empty.waitFor();
  await page.getByRole("button", { name: labels.clearFilters }).press("Enter");
  await selection.waitFor();
  await page.reload();
  await selection.waitFor();
  assert.equal(await keyword.inputValue(), "");
  assert.equal(reads.at(-1).triage_status, undefined);
  assert.equal(
    await page.evaluate((q) => JSON.stringify(sessionStorage).includes(q), secret),
    false,
  );
  assert.deepEqual(errors, []);
});
