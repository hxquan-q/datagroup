// Run with node --test against a loopback Vite preview.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.SECTION_NAV_ORIGIN);
const shots = process.env.SECTION_NAV_SHOTS;
const contextQuery = "?q=engineering&page=2&size=10";
const subject = {
  id: "quality",
  name: "Quality engineering and manufacturing inspection",
  datasource_id: "warehouse",
  datasource_name: "Manufacturing warehouse",
};
const service = {
  id: "reporting",
  code: "reporting",
  name: "Manufacturing quality reporting service",
  description: "Published quality metrics.",
  status: "PUBLISHED",
  endpoint_path: "/reporting/mcp",
  active_version_number: 2,
  tool_count: 0,
};
const emptyPage = { data: [], total: 0, total_pages: 0 };
let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.SECTION_NAV_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(
  t,
  width,
  { mobile = false, admin = true, height = mobile ? 667 : 900 } = {},
) {
  const session = await browser.newContext({
    viewport: { width, height },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
    hasTouch: mobile,
  });
  t.after(() => session.close());
  const page = await session.newPage();
  const i18n = mobile ? zh : en;
  const errors = [];
  const writes = [];
  await page.addInitScript(
    (locale) => {
      localStorage.setItem("access_token", "synthetic");
      localStorage.setItem("locale", locale);
    },
    mobile ? "zh" : "en",
  );
  page.on("pageerror", (error) => errors.push(error.message));
  page.on("console", (message) => {
    if (message.type() === "error" && !message.text().includes("Failed to load resource")) {
      errors.push(message.text());
    }
  });
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    if (!["GET", "HEAD"].includes(request.method())) {
      writes.push([request.method(), url.pathname]);
      return route.abort();
    }
    const json = (data) => route.fulfill({ json: data });
    if (url.pathname === "/v1/auth/me")
      return json({ id: "tester", name: "Tester", role: admin ? "ADMIN" : "USER" });
    if (url.pathname.startsWith("/v1/acls/") && request.method() === "HEAD") {
      return route.fulfill({ status: 403, contentType: "application/json" });
    }
    switch (url.pathname) {
      case "/v1/subjects/quality":
        return json(subject);
      case "/v1/subjects/quality/publish-check":
        return json({ blockers: [], warnings: [] });
      case "/v1/subjects/quality/published-services":
        return json([service]);
      case "/v1/mcp-services/reporting":
        return json(service);
      case "/v1/mcp-services/reporting/stats":
        return json({
          total_calls: 0,
          today_calls: 0,
          success_rate: 100,
          avg_duration_ms: 0,
          daily_trend: [],
          tool_distribution: [],
        });
      case "/v1/mcp-services/reporting/diff":
        return json({ has_changes: false, changes: [], active_version_number: 2 });
      case "/v1/mcp-services/reporting/data-scope":
        return json({ items: [], resolved_data_sources: [] });
      case "/v1/mcp-services/reporting/publish-check":
        return json({ blockers: [], warnings: [] });
      case "/v1/mcp-services/reporting/access":
        return json({ access_key: "fixture-key", ip_allowlist: [], call_timeout_seconds: null });
      case "/v1/mcp-services/reporting/tools":
        return json({ prebuilt: [], custom: [] });
      case "/v1/user-groups":
      case "/v1/mcp-services/reporting/prompts":
      case "/v1/mcp-services/reporting/playground/sessions":
      case "/v1/auth/api-keys":
        return json([]);
      case "/v1/assistant/capabilities":
        return json({ mcp_enabled: false, models: [] });
      case "/v1/system/config":
        return json({});
      default:
        return json(emptyPage);
    }
  });
  return {
    page,
    errors,
    writes,
    i18n,
    goto: (route) => page.goto(new URL(route, origin).href),
    at: (route) => page.waitForURL(new URL(route, origin).href),
  };
}

async function capture(page, key) {
  if (shots) {
    await page.screenshot({
      path: path.join(shots, `section-nav-after-${key}.png`),
      animations: "disabled",
    });
  }
}

async function noOverflow(page) {
  assert.equal(
    await page.locator("#main-content").evaluate((el) => el.scrollWidth <= el.clientWidth + 1),
    true,
  );
}

/** Every link sits on one line inside the strip and the strip keeps the same height across sections. */
async function assertSingleRow(page, nav) {
  const box = await nav.boundingBox();
  const boxes = await nav.getByRole("link").evaluateAll((links) =>
    links.map((link) => {
      const rect = link.getBoundingClientRect();
      return { top: rect.top, bottom: rect.bottom, height: rect.height };
    }),
  );
  for (const link of boxes) {
    assert.ok(link.height >= 44, JSON.stringify(link));
    assert.ok(
      link.top >= box.y - 1 && link.bottom <= box.y + box.height + 1,
      JSON.stringify({ link, box }),
    );
  }
  return box;
}

async function assertSameHeight(box, reference, label) {
  assert.ok(Math.abs(box.y - reference.y) <= 1, `${label} y: ${box.y} vs ${reference.y}`);
  assert.ok(
    Math.abs(box.height - reference.height) <= 1,
    `${label} height: ${box.height} vs ${reference.height}`,
  );
}

function subjectLabels(i18n) {
  const labels = i18n.subjectWorkspace;
  return [
    labels.tabs.overview,
    labels.assets.tables,
    labels.assets.metrics,
    labels.assets.terms,
    labels.assets.concepts,
    labels.assets.dictionary,
    labels.tabs.relations,
    labels.tabs.validation,
    labels.tabs.impact,
    labels.tabs.members,
    labels.tabs.settings,
  ];
}

function mcpLabels(i18n) {
  const tab = i18n.mcpService.tab;
  return [
    tab.overview,
    tab.connect,
    tab.accessControl,
    tab.basic,
    tab.dataScope,
    tab.tools,
    tab.prompts,
    tab.playground,
    tab.version,
    tab.usageStats,
    tab.qaLogs,
  ];
}

test("mobile exposes every subject section with a touch target and keyboard route navigation", async (t) => {
  const { page, i18n, goto, at, errors, writes } = await fixture(t, 390, { mobile: true });
  const labels = i18n.subjectWorkspace;
  await goto("/subjects/quality" + contextQuery);
  const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
  await page.getByRole("heading", { name: subject.name }).waitFor();
  await nav.waitFor();
  const trigger = nav.getByRole("button", {
    name: `${labels.sectionsLabel} ${labels.tabs.overview}`,
  });
  await trigger.waitFor();
  const triggerBounds = await trigger.boundingBox();
  assert.ok(triggerBounds.height >= 44);
  await capture(page, "subject-overview-390");
  await noOverflow(page);
  await trigger.focus();
  await page.keyboard.press("Enter");
  const menu = page.locator("[data-section-navigation-sheet]");
  await menu.waitFor();
  const expected = subjectLabels(i18n);
  assert.equal(await menu.getByRole("link").count(), expected.length);
  assert.deepEqual(
    await menu
      .getByRole("link")
      .evaluateAll((links) => links.map((link) => link.textContent.trim())),
    expected,
  );
  const active = menu.getByRole("link", { name: labels.tabs.overview, exact: true });
  assert.equal(await active.getAttribute("aria-current"), "page");
  const bounds = await menu.boundingBox();
  assert.ok(Math.abs(bounds.y) <= 1 && Math.abs(bounds.height - 667) <= 1, JSON.stringify(bounds));
  assert.ok(Math.abs(bounds.x) <= 1 && Math.abs(bounds.width - 390) <= 1, JSON.stringify(bounds));
  const release = menu.getByRole("link", { name: labels.tabs.impact, exact: true });
  assert.equal(await release.getAttribute("href"), "/subjects/quality/impact" + contextQuery);
  await capture(page, "subject-menu-390");
  await release.focus();
  assert.equal(await release.evaluate((el) => el === document.activeElement), true);
  await page.keyboard.press("Enter");
  await at("/subjects/quality/impact" + contextQuery);
  await page.getByRole("heading", { name: labels.impact.checkTitle }).waitFor();
  const newTrigger = nav.getByRole("button", {
    name: `${labels.sectionsLabel} ${labels.tabs.impact}`,
  });
  await newTrigger.waitFor();
  await newTrigger.tap();
  await menu.getByRole("link", { name: labels.tabs.impact, exact: true }).waitFor();
  await page.keyboard.press("Escape");
  await menu.waitFor({ state: "hidden" });
  await page.waitForFunction(
    (el) => el === document.activeElement,
    await newTrigger.elementHandle(),
  );
  await page.goBack();
  await trigger.waitFor();
  await trigger.tap();
  await menu.getByRole("link", { name: labels.tabs.impact, exact: true }).tap();
  await at("/subjects/quality/impact" + contextQuery);
  await newTrigger.waitFor();
  await noOverflow(page);
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});

for (const [route, selector] of [
  ["/people/groups", ".people-list-panel"],
  ["/people/login-logs", ".people-log-shell"],
  ["/mcp-services/reporting/playground", ".conversation-pane"],
  ["/mcp-services/reporting/qa-logs", ".data-table-shell"],
  ["/subjects/quality/terms", ".data-table-shell"],
  ["/settings/api-keys", ".data-table-shell"],
  ["/mcp-services/reporting/scope", ".work-surface"],
  ["/subjects/quality/members", ".workspace-columns-grid"],
  ["/settings/account", ".work-surface"],
]) {
  test(`wide pages use the available tab and content area on ${route}`, async (t) => {
    const { page, goto, writes } = await fixture(t, 1920, { height: 1080 });
    await goto(route);
    const panel = page.locator(".section-workspace-content").locator(selector).first();
    await panel.waitFor({ timeout: 6000 });
    await page.evaluate(() => document.fonts.ready);
    const main = await page.locator(".app-main").boundingBox();
    const nav = await page.locator("[data-section-navigation-tabs]").boundingBox();
    const body = await panel.boundingBox();
    assert.ok(nav.width >= main.width - 48, `nav ${nav.width}, main ${main.width}`);
    const content = await page.locator(".section-workspace-content").boundingBox();
    assert.equal(await page.locator("[data-workspace-shell]").count(), 1);
    assert.equal(await page.locator(".section-workspace-content .table-page").count(), 0);
    assert.ok(nav.height >= 44);
    assert.equal(content.x, nav.x);
    assert.equal(content.width, nav.width);
    assert.ok(Math.abs(nav.x - body.x) <= 1);
    if (selector === ".data-table-shell") assert.equal(body.width, content.width);
    assert.ok(body.y + body.height >= main.y + main.height - 20, JSON.stringify(body));
    await noOverflow(page);
    assert.deepEqual(writes, []);
  });
}

for (const width of [1440, 1024]) {
  test(`desktop renders subject sections as one flat tab row at ${width}px`, async (t) => {
    const { page, i18n, goto, errors, writes } = await fixture(t, width);
    const labels = i18n.subjectWorkspace;
    await goto("/subjects/quality" + contextQuery);
    await page.getByRole("heading", { name: subject.name }).waitFor();
    const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
    assert.equal(await nav.getByRole("button").count(), 0);
    const expected = subjectLabels(i18n);
    const links = nav.getByRole("link");
    assert.equal(await links.count(), expected.length);
    assert.deepEqual(
      await links.evaluateAll((nodes) => nodes.map((node) => node.textContent.trim())),
      expected,
    );
    const link = (name) => nav.getByRole("link", { name, exact: true });
    assert.equal(await link(labels.tabs.overview).getAttribute("aria-current"), "page");
    const overviewBox = await assertSingleRow(page, nav);

    await link(labels.tabs.impact).focus();
    await page.keyboard.press("Enter");
    await page.waitForURL(
      (url) => url.pathname === "/subjects/quality/impact" && url.search === contextQuery,
    );
    assert.equal(await link(labels.tabs.impact).getAttribute("aria-current"), "page");
    assert.equal(await link(labels.tabs.overview).getAttribute("aria-current"), null);
    await capture(page, `subject-impact-${width}`);
    await assertSameHeight(await nav.boundingBox(), overviewBox, `impact ${width}px`);

    await link(labels.tabs.settings).click();
    await page.waitForURL(
      (url) => url.pathname === "/subjects/quality/settings" && url.search === contextQuery,
    );
    assert.equal(await link(labels.tabs.impact).getAttribute("aria-current"), null);
    assert.equal(await link(labels.tabs.settings).getAttribute("aria-current"), "page");
    // A link to the active section keeps the current page and its query.
    await link(labels.tabs.settings).focus();
    await page.keyboard.press("Enter");
    await page.waitForURL(
      (url) => url.pathname === "/subjects/quality/settings" && url.search === contextQuery,
    );
    await assertSameHeight(await nav.boundingBox(), overviewBox, `settings ${width}px`);
    if (width >= 1366) {
      assert.equal(await nav.evaluate((el) => el.scrollWidth <= el.clientWidth + 1), true);
    }
    await noOverflow(page);
    assert.deepEqual(errors, []);
    assert.deepEqual(writes, []);
  });
}

test("non-administrators see only the five shared subject sections", async (t) => {
  const { page, i18n, goto, errors, writes } = await fixture(t, 1366, { admin: false });
  const labels = i18n.subjectWorkspace;
  await goto("/subjects/quality");
  await page.getByRole("heading", { name: subject.name }).waitFor();
  const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
  const expected = [
    labels.tabs.overview,
    labels.assets.tables,
    labels.assets.metrics,
    labels.assets.terms,
    labels.assets.concepts,
  ];
  assert.deepEqual(
    await nav
      .getByRole("link")
      .evaluateAll((nodes) => nodes.map((node) => node.textContent.trim())),
    expected,
  );
  assert.equal(await nav.evaluate((el) => el.scrollWidth <= el.clientWidth + 1), true);
  await noOverflow(page);
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});

for (const admin of [false, true]) {
  test(`mobile settings menu lists the sections for the account role (admin=${admin})`, async (t) => {
    const { page, i18n, goto, errors, writes } = await fixture(t, 390, { mobile: true, admin });
    await goto("/settings/api-keys");
    const nav = page.getByRole("navigation", { name: i18n.settings.nav.title });
    const trigger = nav.getByRole("button", {
      name: `${i18n.settings.nav.title} ${i18n.settings.nav.apiKeys}`,
    });
    await trigger.tap();
    const menu = page.locator("[data-section-navigation-sheet]");
    await menu.getByRole("link", { name: i18n.settings.nav.apiKeys }).waitFor();
    const adminSection = menu.getByRole("link", { name: i18n.settings.nav.networkAccess });
    if (admin) await adminSection.waitFor();
    else assert.equal(await adminSection.count(), 0);
    const expected = admin
      ? [
          i18n.settings.nav.account,
          i18n.settings.nav.apiKeys,
          i18n.settings.nav.models,
          i18n.settings.nav.behavior,
          i18n.settings.nav.networkAccess,
        ]
      : [i18n.settings.nav.account, i18n.settings.nav.apiKeys];
    assert.deepEqual(
      await menu
        .getByRole("link")
        .evaluateAll((nodes) => nodes.map((node) => node.textContent.trim())),
      expected,
    );
    assert.deepEqual(errors, []);
    assert.deepEqual(writes, []);
  });
}

test("settings and detail pages align their tabs in short desktop windows", async (t) => {
  const { page, goto } = await fixture(t, 1024, { height: 620 });
  const nav = page.locator("[data-section-navigation-tabs]");
  await goto("/settings/account");
  await nav.waitFor();
  const settings = await nav.boundingBox();
  await goto("/people/groups");
  await nav.waitFor();
  await assertSameHeight(await nav.boundingBox(), settings, "people and settings");
});

test("the selected service tab stays in view when the desktop narrows", async (t) => {
  const { page, goto } = await fixture(t, 1920);
  await goto("/mcp-services/reporting/qa-logs");
  const active = page.locator('[data-section-navigation-tabs] [aria-current="page"]');
  await active.waitFor();
  await page.evaluate(() => document.fonts.ready);
  await page.setViewportSize({ width: 1184, height: 768 });
  const strip = page.locator("[data-section-navigation-tabs]");
  assert.ok(await strip.evaluate((el) => el.scrollWidth <= el.clientWidth + 1));
  await page.setViewportSize({ width: 896, height: 580 });
  await page.waitForFunction(
    () => {
      const nav = document.querySelector("[data-section-navigation-tabs]");
      const link = nav.querySelector('[aria-current="page"]').getBoundingClientRect();
      return link.right <= nav.getBoundingClientRect().right + 1;
    },
    null,
    { timeout: 2000 },
  );
});

test("MCP service tabs are one flat row of sibling sections", async (t) => {
  const { page, i18n, goto, errors, writes } = await fixture(t, 1366, {
    height: 768,
  });
  const tab = i18n.mcpService.tab;
  const labels = i18n.mcpService;
  const servicePath = "/mcp-services/reporting";
  await goto(servicePath + contextQuery);
  await page.getByRole("heading", { name: service.name }).waitFor();
  const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
  const links = nav.getByRole("link");
  const expected = mcpLabels(i18n);
  assert.equal(await links.count(), expected.length);
  assert.deepEqual(
    await links.evaluateAll((nodes) => nodes.map((node) => node.textContent.trim())),
    expected,
  );
  assert.equal(await nav.getByRole("button").count(), 0);
  assert.equal(await nav.locator("ul").count(), 1);
  const link = (name) => nav.getByRole("link", { name, exact: true });
  assert.equal(await link(tab.overview).getAttribute("aria-current"), "page");
  assert.equal(new URL(page.url()).search, contextQuery);
  const overviewBox = await assertSingleRow(page, nav);
  assert.equal(await nav.evaluate((el) => el.scrollWidth <= el.clientWidth + 1), true);

  // Hovering a tab opens no flyout; every section is a direct link.
  await link(tab.tools).hover();
  assert.equal(await page.getByRole("menu").count(), 0);
  assert.equal(await page.getByRole("tooltip").count(), 0);

  await link(tab.basic).focus();
  await page.keyboard.press("Enter");
  await page.waitForURL(
    (url) => url.pathname === servicePath + "/basic" && url.search === contextQuery,
  );
  assert.equal(await link(tab.basic).getAttribute("aria-current"), "page");
  assert.equal(await link(tab.overview).getAttribute("aria-current"), null);
  await assertSameHeight(await nav.boundingBox(), overviewBox, "basic");

  await link(tab.accessControl).click();
  await page.waitForURL(
    (url) => url.pathname === servicePath + "/access" && url.search === contextQuery,
  );
  assert.equal(await link(tab.accessControl).getAttribute("aria-current"), "page");
  await assertSameHeight(await nav.boundingBox(), overviewBox, "access");

  // Narrow desktop lanes keep one row of constant height while the strip scrolls inside itself.
  await page.setViewportSize({ width: 900, height: 768 });
  await link(tab.version).click();
  await page.waitForURL(
    (url) => url.pathname === servicePath + "/version" && url.search === contextQuery,
  );
  assert.equal(await link(tab.version).getAttribute("aria-current"), "page");
  const narrowBox = await nav.boundingBox();
  assert.ok(
    Math.abs(narrowBox.height - overviewBox.height) <= 1,
    JSON.stringify({ overviewBox, narrowBox }),
  );
  await noOverflow(page);
  assert.equal(new URL(page.url()).search, contextQuery);
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});

test("MCP service mobile menu exposes all eleven sections and no call audit link", async (t) => {
  const { page, i18n, goto, errors, writes } = await fixture(t, 390, { mobile: true });
  const labels = i18n.mcpService;
  await goto("/mcp-services/reporting");
  await page.getByRole("heading", { name: service.name }).waitFor();
  const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
  await nav.getByRole("button", { name: `${labels.sectionsLabel} ${labels.tab.overview}` }).tap();
  const menu = page.locator("[data-section-navigation-sheet]");
  await menu.getByRole("link", { name: labels.tab.version, exact: true }).waitFor();
  assert.equal(await menu.getByRole("link", { name: labels.tab.audit, exact: true }).count(), 0);
  assert.deepEqual(
    await menu
      .getByRole("link")
      .evaluateAll((links) => links.map((link) => link.textContent.trim())),
    mcpLabels(i18n),
  );
  assert.equal(
    await menu
      .getByRole("link", { name: labels.tab.overview, exact: true })
      .getAttribute("aria-current"),
    "page",
  );
  await capture(page, "mcp-menu-390");
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});
