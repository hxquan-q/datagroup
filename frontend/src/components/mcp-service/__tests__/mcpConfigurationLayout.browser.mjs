// Exercise the public console routes against local fixture responses only.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.MCP_CONFIGURATION_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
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

async function fixture(
  t,
  { width, editable = false, status = "PUBLISHED", uncertain = false, cards = false },
) {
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
    if (url.pathname === api && method === "PUT" && editable) {
      const body = request.postDataJSON();
      writes.push([method, url.pathname, body]);
      record = { ...record, ...body };
      return json({ id: record.id });
    }
    if (
      editable &&
      method === "POST" &&
      [api + "/enable", api + "/disable"].includes(url.pathname)
    ) {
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
      case "/v1/assistant/admin/access":
        return json({ admin: false });
      case "/v1/acls/MCP_SERVICE/quality":
        return route.fulfill({
          status: uncertain ? 503 : editable ? 200 : 403,
          contentType: "application/json",
        });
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
    const f = await fixture(t, { width, editable: width !== 390 });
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
      const settings = f.page.getByRole("region", { name: labels.tab.basic });
      if (width === 390) {
        await settings.getByText(labels.configuration.view).waitFor();
        assert.equal(await settings.getByRole("textbox").count(), 0);
        assert.equal(await settings.getByRole("button", { name: f.ui.common.save }).count(), 0);
      } else {
        await settings.getByRole("textbox", { name: f.ui.common.name, exact: true }).waitFor();
        assert.equal(
          await settings.getByRole("button", { name: f.ui.common.save, exact: true }).isDisabled(),
          true,
        );
      }
      const actions = f.page.getByRole("region", { name: labels.configuration.availability });
      await actions.waitFor();
      assert.equal(
        await actions.getByRole("button", { name: labels.disable, exact: true }).count(),
        width === 390 ? 0 : 1,
      );
      await f.noOverflow();
    }
    await f.capture(width === 390 ? "read-only" : "basic");
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
    assert.deepEqual(f.unknown, []);
  });
}

if (!beforeFix) {
  test("editable settings validate and save from the keyboard without replacing the route", async (t) => {
    const f = await fixture(t, { width: 1440, editable: true });
    const labels = f.ui.mcpService;
    await f.open(servicePath + "/basic" + query);
    const settings = f.page.getByRole("region", { name: labels.tab.basic });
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

  test("unknown edit access presents facts and keeps service identifiers copyable", async (t) => {
    const f = await fixture(t, { width: 1024, uncertain: true });
    const labels = f.ui.mcpService;
    await f.open(servicePath + "/basic" + query);
    await f.page.getByText(labels.configuration.unconfirmed).waitFor();
    assert.equal(await f.page.getByRole("textbox").count(), 0);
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
    const f = await fixture(t, { width: 390, editable: true, status: "DISABLED" });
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
