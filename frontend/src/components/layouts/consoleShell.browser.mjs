// Run: node --test src/components/layouts/consoleShell.browser.mjs (loopback Vite preview)
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../locales/en.ts";
import zh from "../../locales/zh.ts";

import { browserOrigin } from "../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.CONSOLE_URL);
const beforeChange = Boolean(process.env.CONSOLE_BEFORE);
const shots = process.env.CONSOLE_SHOTS;
const result = (data) => ({ data, total: data.length, total_pages: 1 });
const source = {
  id: "factory",
  name: "Factory warehouse",
  type: "MYSQL",
  status: "ACTIVE",
  host: "warehouse.local",
  port: 3306,
};
const subject = {
  id: "quality",
  name: "Factory quality and production steering",
  data_source_id: source.id,
};
const metric = {
  id: "fpy",
  name: "First pass yield before final inspection",
  code: "first_pass_yield",
  subject_id: subject.id,
};
const service = {
  id: "mcp",
  code: "quality",
  name: "Manufacturing analytics",
  status: "PUBLISHED",
  active_version_number: 4,
  endpoint_path: "/quality/mcp",
  tool_count: 4,
};
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.CONSOLE_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(
  t,
  viewport,
  {
    dark = false,
    lang = "en",
    username = "Manufacturing Team · Quality Engineering",
    authenticated = true,
    role = "ADMIN",
    subjects = [subject],
  } = {},
) {
  const context = await browser.newContext({
    viewport,
    colorScheme: dark ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(
    ({ language, loggedIn }) => {
      if (loggedIn) localStorage.setItem("access_token", "synthetic");
      localStorage.setItem("locale", language);
    },
    { language: lang, loggedIn: authenticated },
  );
  await page.route("**/v1/**", async (route) => {
    const url = new URL(route.request().url());
    const json = (data) => route.fulfill({ json: data });
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "fixture", name: username, display_name: username, role });
      case "/v1/system/config":
        return json({});
      case "/v1/dashboard/overview":
        return json({
          data_sources: { total: 1 },
          subjects: { total: 1 },
          mcp_services: { total: 1 },
        });
      case "/v1/mcp-services/mcp/snapshots":
        return json([
          {
            id: "snapshot",
            service_id: "mcp",
            version_number: 4,
            created_at: "2025-09-01T12:00:00Z",
          },
        ]);
      case "/v1/mcp-services/mcp/stats":
        return json({ today_calls: 24, daily_trend: [{ failed_calls: 1 }], avg_latency_ms: 200 });
      case "/v1/data-sources":
        return json(result([source]));
      case "/v1/data-sources/factory":
        return json(source);
      case "/v1/subjects":
        return json(result(subjects));
      case "/v1/subjects/quality":
        return json(subject);
      case "/v1/subjects/quality/publish-check":
        return json({ blockers: [], warnings: [] });
      case "/v1/subjects/quality/metrics":
        return json(result([metric]));
      case "/v1/metrics/fpy":
        return json(metric);
      case "/v1/mcp-services":
        return json(result([service]));
      case "/v1/mcp-services/mcp":
        return json(service);
      case "/v1/mcp-services/mcp/diff":
        return json({ has_changes: false, changes: [], active_version_number: 4 });
      case "/v1/mcp-services/mcp/data-scope":
        return json({ items: [] });
      case "/v1/mcp-services/mcp/publish-check":
        return json({ blockers: [], warnings: [] });
      case "/v1/mcp-services/mcp/prompts":
        return json([]);
      case "/v1/mcp-services/mcp/versions":
        return json(result([]));
      case "/v1/assistant/capabilities":
        return json({ models: [], commands_enabled: false, mcp_enabled: true });
      case "/v1/assistant/sessions":
        return json([{ id: "x", title: "Fixture chat", updated_at: "2025-09-01T12:00:00Z" }]);
      default:
        return json(result([]));
    }
  });
  const go = async (url) => {
    await page.goto(new URL(url, origin).href, { waitUntil: "domcontentloaded" });
    await page.locator("main").waitFor();
  };
  return { page, context, go, errors, i18n: lang === "zh" ? zh : en };
}

test("regular users see only shared sidebar entries and an askable subject directory", async (t) => {
  const { page, go, errors, i18n } = await fixture(
    t,
    { width: 1440, height: 900 },
    { lang: "zh", role: "USER", subjects: [], username: "黄鑫泉" },
  );
  await go("/");
  await page.getByRole("heading", { level: 1, name: i18n.workbench.title }).waitFor();
  if (beforeChange) return;

  const sidebar = page.locator(".app-sidebar");
  const nav = sidebar.getByRole("navigation", { name: i18n.layout.side.workspace });
  const links = sidebar.locator(".sidebar-links a.sidebar-link");
  const hrefs = await links.evaluateAll((nodes) =>
    nodes.map((node) => new URL(node.getAttribute("href"), window.location.origin).pathname),
  );
  assert.deepEqual(hrefs.sort(), ["/", "/chat", "/mcp-services", "/subjects"]);
  assert.deepEqual(
    (await links.allTextContents()).map((text) => text.trim()),
    [
      i18n.layout.side.askData,
      i18n.layout.side.overview,
      i18n.layout.side.askableSubjects,
      i18n.layout.side.mcpServices,
    ],
  );
  assert.equal(
    await sidebar.locator(".sidebar-footer a.sidebar-link[href='/settings']").count(),
    1,
  );
  assert.equal(await nav.getByRole("link", { name: i18n.layout.side.dataSources }).count(), 0);
  assert.equal(await nav.getByRole("link", { name: i18n.layout.side.mcpServices }).count(), 1);
  assert.equal(await nav.getByRole("link", { name: i18n.layout.side.people }).count(), 0);
  assert.equal(await nav.getByRole("link", { name: i18n.layout.side.askableSubjects }).count(), 1);
  assert.equal(
    await nav.getByRole("link", { name: i18n.layout.side.subjects, exact: true }).count(),
    0,
  );
  assert.equal(await sidebar.locator(".is-disabled, [aria-disabled='true']").count(), 0);
  assert.equal(await sidebar.locator(".sidebar-caption").count(), 0);
  const sidebarText = await sidebar.innerText();
  for (const label of [
    i18n.layout.side.groups.start,
    i18n.layout.side.groups.data,
    i18n.layout.side.groups.delivery,
    i18n.layout.side.groups.manage,
  ]) {
    assert.ok(!sidebarText.includes(label), `sidebar should not show caption ${label}`);
  }

  await go("/subjects");
  await page.getByRole("heading", { level: 1, name: i18n.subject.regularTitle }).waitFor();
  await page.getByText(i18n.subject.regularNoSubject, { exact: true }).first().waitFor();
  await page.getByText(i18n.subject.directory.regularEmptyHint, { exact: true }).waitFor();
  await page
    .locator("#workspace-title")
    .getByText(i18n.subject.regularTitle, { exact: true })
    .waitFor();
  assert.equal(
    (await page.locator("#workspace-title").innerText()).trim(),
    i18n.subject.regularTitle,
  );
  assert.equal(await page.getByRole("heading", { level: 1, name: i18n.subject.title }).count(), 0);
  assert.equal(await page.getByRole("button", { name: i18n.subject.createButton }).count(), 0);
  assert.equal(await page.getByPlaceholder(i18n.subject.regularSearchPlaceholder).count(), 1);
  assert.equal(await page.locator('main a[href="/datasources"]').count(), 0);
  const mainText = await page.locator("main").innerText();
  assert.ok(!mainText.includes(i18n.layout.side.groups.data));
  assert.ok(!mainText.includes(i18n.subject.directory.emptyHint));

  for (const adminPath of ["/people", "/datasources"]) {
    await go(adminPath);
    await page.waitForURL((url) => url.pathname === "/");
    await page.getByRole("heading", { level: 1, name: i18n.workbench.title }).waitFor();
  }
  await go("/mcp-services");
  assert.equal(new URL(page.url()).pathname, "/mcp-services");
  assert.deepEqual(errors, []);
});

async function capture(page, name) {
  if (!shots) return;
  await page.screenshot({
    path: path.join(shots, `console-${beforeChange ? "before" : "after"}-${name}.png`),
    animations: "disabled",
  });
}

async function fits(page) {
  assert.equal(await page.locator("body").evaluate((el) => el.scrollWidth <= el.clientWidth), true);
  assert.equal(await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth), true);
}

test("1440 shell preserves route state and fixed app navigation", async (t) => {
  const { page, go, errors, i18n } = await fixture(t, { width: 1440, height: 900 });
  await go("/");
  await page.getByRole("heading", { name: i18n.workbench.title, level: 1 }).waitFor();
  await page.getByRole("link", { name: service.name, exact: true }).first().waitFor();

  await capture(page, "workbench-1440");
  if (beforeChange) return;
  assert.equal(await page.locator("[data-app-shell] > .app-body > main#main-content").count(), 1);
  assert.equal(await page.locator("header header").count(), 0);
  await page.getByRole("link", { name: i18n.workbench.facts.published }).click();
  await page.waitForURL(/\/mcp-services\?status=PUBLISHED$/);
  await page.getByRole("heading", { name: i18n.mcpService.title, level: 1 }).waitFor();
  await page.goBack();
  await page.getByRole("heading", { name: i18n.workbench.title, level: 1 }).waitFor();
  const nav = page.getByRole("navigation", { name: i18n.layout.side.workspace });
  assert.equal(await page.locator(".app-sidebar button").count(), 0);
  assert.equal(Math.round((await page.locator(".app-sidebar").boundingBox()).width), 216);
  await page.reload({ waitUntil: "domcontentloaded" });
  await page.getByRole("heading", { name: i18n.workbench.title, level: 1 }).waitFor();
  const datasourceLink = nav.getByRole("link", { name: i18n.layout.side.dataSources });
  await datasourceLink.click();
  await page.waitForURL(/\/datasources$/);
  assert.equal(await datasourceLink.getAttribute("aria-current"), "page");
  await fits(page);
  await go("/subjects/quality/metrics");
  await nav
    .getByRole("link", { name: i18n.layout.side.subjects })
    .and(page.locator('[aria-current="location"]'))
    .waitFor();
  await page.getByRole("heading", { name: metric.name, exact: true }).waitFor();
  await capture(page, "metric-1440");
  await go("/subjects/quality/metrics/fpy");
  await page.getByRole("heading", { name: metric.name, level: 1 }).waitFor();
  const trail = page.getByRole("navigation", { name: i18n.common.breadcrumbs });
  const more = trail.getByRole("button", { name: i18n.layout.header.moreBreadcrumbs });
  await trail.getByRole("link", { name: subject.name }).waitFor();
  assert.equal(await more.count(), 0);
  await page.setViewportSize({ width: 800, height: 900 });
  await more.click();
  await page.getByRole("menuitem", { name: subject.name }).waitFor();
  await page.keyboard.press("Escape");
  await page.setViewportSize({ width: 1440, height: 900 });
  await trail.getByRole("link", { name: subject.name }).waitFor();
  await fits(page);
  assert.deepEqual(errors, []);
});

test("breadcrumbs stay inside their bar after widening past the 390px compact layout", async (t) => {
  const { page, go, errors, i18n } = await fixture(t, { width: 375, height: 812 });
  await go("/subjects/quality/metrics/fpy");
  await page.getByRole("heading", { name: metric.name, level: 1 }).waitFor();
  const trail = page
    .getByRole("navigation", { name: i18n.common.breadcrumbs })
    .filter({ visible: true });
  await trail.getByRole("button", { name: i18n.layout.header.moreBreadcrumbs }).waitFor();
  for (const width of [480, 560, 640, 720]) {
    await page.setViewportSize({ width, height: 812 });
    const overflow = await trail.evaluate(async (nav) => {
      for (let frame = 0; frame < 3; frame++) await new Promise(requestAnimationFrame);
      const last = nav.querySelector('[data-slot="breadcrumb-list"]').lastElementChild;
      return last.getBoundingClientRect().right - nav.getBoundingClientRect().right;
    });
    assert.ok(overflow <= 1, `breadcrumb trail overflows its bar by ${overflow}px at ${width}px`);
  }
  assert.deepEqual(errors, []);
});

test("1024 sidebar leaves content room and header menus work by keyboard", async (t) => {
  const { page, go, i18n, errors } = await fixture(t, { width: 1024, height: 768 });
  await go("/mcp-services/mcp");
  await page.getByRole("heading", { name: service.name, level: 1 }).waitFor();
  await page.locator(".ep-loading-mask:visible").first().waitFor({ state: "hidden" });
  await capture(page, "mcp-1024");
  if (beforeChange) return;
  assert.equal(await page.locator(".brand-name").isVisible(), true);
  assert.equal(Math.round((await page.locator(".app-sidebar").boundingBox()).width), 216);
  const menu = page.getByRole("button", { name: i18n.layout.header.accountMenu });
  await menu.focus();
  await page.keyboard.press("Enter");
  await page.getByRole("menuitem", { name: i18n.apiKeys.title }).waitFor();
  await page.keyboard.press("Escape");
  // The dropdown's exit animation delays returning focus to the menu button.
  const menuButton = await menu.elementHandle();
  assert.ok(menuButton);
  try {
    await page.waitForFunction((el) => document.activeElement === el, menuButton);
  } finally {
    await menuButton.dispose();
  }
  await fits(page);
  assert.deepEqual(errors, []);
});

test("390 dark mobile uses one modal navigation with focus restoration and no overflow", async (t) => {
  const { page, go, errors, i18n } = await fixture(
    t,
    { width: 390, height: 844 },
    { lang: "zh", dark: true },
  );
  await go("/datasources");
  await page.getByRole("heading", { level: 1, name: i18n.datasource.title }).waitFor();
  await page.getByText(source.name, { exact: true }).first().waitFor();
  await capture(page, "datasource-390");
  if (beforeChange) return;
  const trigger = page.getByRole("button", { name: i18n.layout.side.openNavigation });
  await trigger.focus();
  await page.keyboard.press("Enter");
  const sheet = page.getByRole("dialog", { name: i18n.layout.side.workspace });
  await sheet.waitFor();
  const settings = await sheet.getByRole("link", { name: i18n.layout.side.settings }).boundingBox();
  assert.ok(settings && settings.y + settings.height <= 844);
  assert.equal(
    await page
      .locator(".app-header")
      .evaluate((el) => Math.round(el.getBoundingClientRect().height)),
    56,
  );
  await capture(page, "navigation-390");
  await page.keyboard.press("Escape");
  await sheet.waitFor({ state: "hidden" });
  assert.equal(await trigger.evaluate((el) => el === document.activeElement), true);
  await trigger.click();
  await sheet.getByRole("link", { name: i18n.layout.side.mcpServices }).click();
  await page.waitForURL(/\/mcp-services$/);
  await sheet.waitFor({ state: "hidden" });
  assert.equal(await page.locator("html").evaluate((el) => el.classList.contains("dark")), true);
  await fits(page);
  await go("/chat?session=x");
  await trigger.click();
  const ask = sheet.getByRole("link", { name: i18n.layout.side.askData });
  await page.waitForFunction(
    ({ label, href }) =>
      [...document.querySelectorAll('[role="dialog"] a')].some(
        (link) => link.getAttribute("aria-label") === label && link.getAttribute("href") === href,
      ),
    { label: i18n.layout.side.askData, href: "/chat?session=x" },
  );
  assert.equal(await ask.getAttribute("href"), "/chat?session=x");
  await ask.click();
  await sheet.waitFor({ state: "hidden" });
  assert.equal(new URL(page.url()).searchParams.get("session"), "x");
  await fits(page);
  assert.deepEqual(errors, []);
});

test("opening mobile navigation before the initial route resolves keeps the drawer open", async (t) => {
  const { page, go, errors, i18n } = await fixture(
    t,
    { width: 390, height: 844 },
    { lang: "zh", dark: true },
  );
  let releaseAccount;
  const account = new Promise((resolve) => {
    releaseAccount = resolve;
  });
  await page.route("**/v1/auth/me", async (route) => {
    await account;
    return route.fulfill({
      json: { id: "fixture", name: "Fixture account", role: "ADMIN" },
    });
  });
  await go("/datasources");
  const trigger = page.getByRole("button", { name: i18n.layout.side.openNavigation });
  await trigger.click();
  const sheet = page.getByRole("dialog", { name: i18n.layout.side.workspace });
  await sheet.waitFor();
  releaseAccount();
  await page.locator("main h1", { hasText: i18n.datasource.title }).waitFor();
  assert.equal(await sheet.isVisible(), true);
  await page.keyboard.press("Escape");
  await sheet.waitFor({ state: "hidden" });
  assert.equal(await trigger.evaluate((el) => el === document.activeElement), true);
  assert.deepEqual(errors, []);
});

test("navigations after the home route renders close the mobile navigation drawer", async (t) => {
  const { page, go, errors, i18n } = await fixture(
    t,
    { width: 390, height: 844 },
    { lang: "zh", dark: true },
  );
  await go("/");
  await page.getByRole("heading", { level: 1, name: i18n.workbench.title }).waitFor();
  const trigger = page.getByRole("button", { name: i18n.layout.side.openNavigation });
  const sheet = page.getByRole("dialog", { name: i18n.layout.side.workspace });
  await trigger.click();
  await sheet.waitFor();
  await page.evaluate(() => {
    history.pushState({}, "", "/mcp-services?status=PUBLISHED");
    window.dispatchEvent(new PopStateEvent("popstate"));
  });
  await page.waitForURL(/\/mcp-services\?status=PUBLISHED$/);
  await sheet.waitFor({ state: "hidden" });
  await page.getByRole("heading", { level: 1, name: i18n.mcpService.title }).waitFor();
  await trigger.click();
  await sheet.waitFor();
  await sheet.getByRole("link", { name: i18n.layout.side.subjects }).click();
  await page.waitForURL(/\/subjects$/);
  await sheet.waitFor({ state: "hidden" });
  assert.deepEqual(errors, []);
});

test("retrying a cancelled initial navigation closes the mobile navigation drawer", async (t) => {
  const { page, go, errors, i18n } = await fixture(
    t,
    { width: 390, height: 844 },
    { lang: "zh", dark: true },
  );
  let releaseAccount;
  const account = new Promise((resolve) => {
    releaseAccount = resolve;
  });
  let calls = 0;
  await page.route("**/v1/auth/me", async (route) => {
    calls++;
    if (calls === 1) await account;
    return calls === 1
      ? route.fulfill({ status: 503, json: { message: "Account unavailable" } })
      : route.fulfill({ json: { id: "fixture", name: "Fixture account", role: "ADMIN" } });
  });
  await go("/datasources");
  releaseAccount();
  const retry = page.getByRole("button", { name: i18n.error.retryLoadAccount, exact: true });
  await retry.waitFor();
  const trigger = page.getByRole("button", { name: i18n.layout.side.openNavigation });
  await trigger.click();
  const sheet = page.getByRole("dialog", { name: i18n.layout.side.workspace });
  await sheet.waitFor();
  await retry.click();
  await page.locator("main h1", { hasText: i18n.datasource.title }).waitFor();
  await sheet.waitFor({ state: "hidden" });
  assert.equal(calls, 2);
  assert.deepEqual(errors, []);
});

test("retrying a cancelled home load closes the mobile navigation drawer", async (t) => {
  const { page, go, errors, i18n } = await fixture(
    t,
    { width: 390, height: 844 },
    { lang: "zh", dark: true },
  );
  let releaseAccount;
  const account = new Promise((resolve) => {
    releaseAccount = resolve;
  });
  let calls = 0;
  await page.route("**/v1/auth/me", async (route) => {
    calls++;
    if (calls === 1) await account;
    return calls === 1
      ? route.fulfill({ status: 503, json: { message: "Account unavailable" } })
      : route.fulfill({ json: { id: "fixture", name: "Fixture account", role: "ADMIN" } });
  });
  await go("/");
  releaseAccount();
  const retry = page.getByRole("button", { name: i18n.error.retryLoadAccount, exact: true });
  await retry.waitFor();
  const trigger = page.getByRole("button", { name: i18n.layout.side.openNavigation });
  await trigger.click();
  const sheet = page.getByRole("dialog", { name: i18n.layout.side.workspace });
  await sheet.waitFor();
  await retry.click();
  await page.getByRole("heading", { level: 1, name: i18n.workbench.title }).waitFor();
  await sheet.waitFor({ state: "hidden" });
  assert.equal(calls, 2);
  assert.deepEqual(errors, []);
});

test("a background navigation that keeps the path does not close the mobile navigation drawer", async (t) => {
  const { page, go, errors, i18n } = await fixture(
    t,
    { width: 390, height: 844 },
    { lang: "zh", dark: true },
  );
  let releaseTables;
  const tablesGate = new Promise((resolve) => {
    releaseTables = resolve;
  });
  const table = { id: "orders", name: "orders", schema: "public", datasource_id: source.id };
  await page.route(/\/v1\/data-sources\/factory\/tables(\?.*)?$/, async (route) => {
    await tablesGate;
    return route.fulfill({ json: result([table]) });
  });
  await go("/datasources/factory/tables");
  await page.getByRole("heading", { level: 1, name: source.name }).waitFor();
  const trigger = page.getByRole("button", { name: i18n.layout.side.openNavigation });
  await trigger.click();
  const sheet = page.getByRole("dialog", { name: i18n.layout.side.workspace });
  await sheet.waitFor();
  releaseTables();
  await page.waitForURL((url) => url.searchParams.get("table") === table.id);
  await page.waitForTimeout(250);
  assert.equal(await sheet.isVisible(), true);
  await sheet.getByRole("link", { name: i18n.layout.side.subjects }).click();
  await page.waitForURL(/\/subjects$/);
  await sheet.waitFor({ state: "hidden" });
  assert.equal(new URL(page.url()).pathname, "/subjects");
  assert.deepEqual(errors, []);
});

test("a navigation after the first route component fails to load closes the mobile navigation drawer", async (t) => {
  const { page, errors, i18n } = await fixture(
    t,
    { width: 700, height: 900 },
    { lang: "zh", dark: false },
  );
  await page.route(/\/assets\/datasources-[^/]+\.js$/, (route) =>
    route.fulfill({ status: 404, body: "" }),
  );
  await page.goto(new URL("/datasources", origin).href, { waitUntil: "domcontentloaded" });
  await page.locator("main").waitFor();
  const trigger = page.getByRole("button", { name: i18n.layout.side.openNavigation });
  await trigger.click();
  const sheet = page.getByRole("dialog", { name: i18n.layout.side.workspace });
  await sheet.waitFor();
  await page.evaluate(() => {
    history.pushState({}, "", "/subjects");
    window.dispatchEvent(new PopStateEvent("popstate"));
  });
  await page.locator("main h1", { hasText: i18n.subject.title }).waitFor();
  await sheet.waitFor({ state: "hidden" });
  assert.equal(new URL(page.url()).pathname, "/subjects");
  assert.deepEqual(errors, []);
});

test("anonymous direct routes lead to the separate authentication shell", async (t) => {
  const { page, errors, i18n } = await fixture(
    t,
    { width: 390, height: 844 },
    { authenticated: false },
  );
  await page.goto(new URL("/mcp-services/mcp/version", origin).href);
  await page.waitForURL(new URL("/login", origin).href);
  await page.getByRole("heading", { name: i18n.auth.loginTitle }).waitFor();
  assert.equal(await page.locator("[data-app-shell], .app-sidebar, #main-content").count(), 0);
  assert.deepEqual(errors, []);
});

for (const mobile of [false, true]) {
  const viewport = mobile ? { width: 390, height: 640 } : { width: 1366, height: 768 };
  const options = { dark: mobile, lang: mobile ? "zh" : "en" };

  test(`sign-in keeps missing fields and server errors actionable at ${viewport.width}px`, async (t) => {
    const { page, i18n } = await fixture(t, viewport, { ...options, authenticated: false });
    let attempts = 0;
    await page.route("**/v1/auth/login", (route) => {
      attempts++;
      if (attempts === 1)
        return route.fulfill({ status: 401, json: { message: "Fixture sign-in rejected" } });
      return route.fulfill({ json: { token: "synthetic" } });
    });
    await page.goto(new URL("/login", origin).href);
    const submit = page.getByRole("button", { name: i18n.auth.login, exact: true });
    const account = page.getByLabel(i18n.common.username, { exact: true });
    const secret = page.locator('input[autocomplete="current-password"]');
    await submit.waitFor();
    await capture(page, "login-" + viewport.width);
    if (beforeChange) return;
    assert.ok(
      (await submit.boundingBox()).y + (await submit.boundingBox()).height <= viewport.height,
    );
    await submit.click();
    await page.waitForFunction(
      (el) => document.activeElement === el,
      await account.elementHandle(),
    );
    assert.equal(await account.getAttribute("aria-invalid"), "true");
    assert.equal(
      await account.evaluate(
        (el) => document.getElementById(el.getAttribute("aria-describedby"))?.textContent,
      ),
      i18n.common.required.replace("{name}", i18n.common.username),
    );
    assert.equal(attempts, 0);
    await account.fill("fixture-user");
    await account.press("Enter");
    await page.waitForFunction((el) => document.activeElement === el, await secret.elementHandle());
    await secret.fill("fixture-input");
    await secret.press("Enter");
    await page.getByRole("alert").filter({ hasText: "Fixture sign-in rejected" }).waitFor();
    assert.equal(attempts, 1);
    assert.equal(await account.inputValue(), "fixture-user");
    assert.equal(await secret.inputValue(), "fixture-input");
    const reveal = page.getByRole("button", { name: i18n.auth.showPassword });
    await reveal.click();
    assert.equal(await secret.getAttribute("type"), "text");
    await reveal.click();
    assert.equal(await secret.getAttribute("type"), "password");
    await secret.fill("updated-input");
    await secret.press("Enter");
    await page.getByRole("heading", { name: i18n.workbench.title, level: 1 }).waitFor();
    assert.equal(attempts, 2);
  });

  test(`workbench attention can be collapsed by keyboard at ${viewport.width}px`, async (t) => {
    const { page, go, i18n } = await fixture(t, viewport, options);
    let rows = Array.from({ length: 8 }, (_, i) => ({
      ...service,
      id: "draft-" + i,
      name: "Fixture service " + i,
      created_by: i ? "fixture" : "other",
      status: "DRAFT",
      active_version_number: null,
    }));
    await page.route("**/v1/mcp-services?**", (route) =>
      route.fulfill({
        json: result(
          new URL(route.request().url()).searchParams.get("status") === "PUBLISHED" ? [] : rows,
        ),
      }),
    );
    await go("/");
    const list = page.locator(".attention-list");
    const toggle = page.locator(".attention-more");
    await toggle.waitFor();
    await capture(page, "attention-" + viewport.width);
    if (beforeChange) return;
    assert.equal(await list.getByRole("link").count(), 6);
    await toggle.focus();
    await toggle.press("Enter");
    assert.equal(await list.getByRole("link").count(), 8);
    assert.equal(await toggle.count(), 1);
    assert.equal(await toggle.getAttribute("aria-expanded"), "true");
    assert.equal(await toggle.getAttribute("aria-controls"), await list.getAttribute("id"));
    assert.equal(await toggle.evaluate((el) => document.activeElement === el), true);
    await capture(page, "expanded-" + viewport.width);
    await toggle.press("Space");
    assert.equal(await list.getByRole("link").count(), 6);
    await toggle.press("Enter");
    await page.getByRole("tab", { name: new RegExp(i18n.workbench.attention.mine) }).focus();
    assert.equal(await list.getByRole("link").count(), 6);
    assert.equal(await toggle.getAttribute("aria-expanded"), "false");
    rows = rows.slice(1, 7);
    await page.getByRole("button", { name: i18n.common.refresh }).click();
    await toggle.waitFor({ state: "hidden" });
    assert.equal(await list.getByRole("link").count(), 6);
  });

  test(`API key creation validates the submitted name at ${viewport.width}px`, async (t) => {
    const { page, go, i18n } = await fixture(t, viewport, options);
    const requests = [];
    let release;
    const gate = new Promise((resolve) => {
      release = resolve;
    });
    await page.route("**/v1/auth/api-keys", async (route) => {
      if (route.request().method() === "GET") return route.fulfill({ json: [] });
      requests.push(route.request().postDataJSON());
      await gate;
      return route.fulfill({ json: { id: "demo", key: "fixture-display-only" } });
    });
    await go("/settings/api-keys");
    await page
      .locator(".data-table-toolbar")
      .getByRole("button", { name: i18n.apiKeys.create })
      .click();
    const dialog = page.getByRole("dialog", { name: i18n.apiKeys.create });
    const name = dialog.getByRole("textbox", { name: i18n.apiKeys.name });
    const submit = dialog.getByRole("button", { name: i18n.common.confirm });
    await name.waitFor();
    if (beforeChange) {
      await capture(page, "api-key-" + viewport.width);
      return;
    }
    await name.fill("   ");
    await submit.click();
    try {
      await dialog
        .getByText(i18n.common.required.replace("{name}", i18n.apiKeys.name))
        .waitFor({ timeout: 2500 });
      assert.deepEqual(requests, []);
      await capture(page, "api-key-" + viewport.width);
      const bounds = await dialog.boundingBox();
      assert.ok(bounds.x >= 0 && bounds.x + bounds.width <= viewport.width);
      await name.fill("  Team Alpha  ");
      await name.press("Enter");
      await name.press("Enter");
    } finally {
      release();
    }
    const created = page.getByRole("dialog", { name: i18n.apiKeys.createdTitle });
    await created.waitFor();
    assert.equal(requests.length, 1);
    assert.equal(requests[0].name, "Team Alpha");
    assert.equal(
      await created.getByRole("textbox", { name: i18n.apiKeys.key }).inputValue(),
      "fixture-display-only",
    );
  });
}

test("workbench attention groups mixed kinds with counts", async (t) => {
  const { page, go, i18n, errors } = await fixture(t, { width: 1366, height: 768 });
  const subjects = [
    { id: "alpha", name: "Alpha subject", data_source_id: "factory", created_by: "fixture" },
    { id: "beta", name: "Beta subject", data_source_id: "factory", created_by: "fixture" },
  ];
  const draft = {
    id: "draft",
    code: "draft",
    name: "Draft service",
    status: "DRAFT",
    active_version_number: null,
    endpoint_path: "/draft/mcp",
    tool_count: 0,
    created_by: "fixture",
  };
  await page.route(/\/v1\/subjects(\?.*)?$/, (route) => route.fulfill({ json: result(subjects) }));
  await page.route(/\/v1\/subjects\/[^/]+\/publish-check(\?.*)?$/, (route) => {
    const id = new URL(route.request().url()).pathname.split("/")[3];
    const count = id === "alpha" ? 2 : 1;
    const blockers = Array.from({ length: count }, () => ({
      code: "VALIDATION_STALE",
      message: "Validation is stale",
    }));
    return route.fulfill({ json: { blockers, warnings: [] } });
  });
  await page.route(/\/v1\/mcp-services(\?.*)?$/, (route) => {
    const url = new URL(route.request().url());
    return route.fulfill({
      json: result(url.searchParams.get("status") === "PUBLISHED" ? [] : [draft]),
    });
  });
  await go("/");
  const headers = page.locator(".attention-group-header");
  await headers.first().waitFor();
  assert.deepEqual(
    await headers.evaluateAll((nodes) => nodes.map((node) => node.textContent.trim())),
    [
      i18n.workbench.attention.groups.validationStale.replace("{count}", "2"),
      i18n.workbench.attention.groups.serviceUnpublished.replace("{count}", "1"),
    ],
  );
  const list = page.locator(".attention-list");
  assert.equal(await list.getByRole("link").count(), 3);
  assert.doesNotMatch(await list.innerText(), /[·•]/);
  const links = list.getByRole("link");
  assert.match(await links.nth(0).innerText(), /2/);
  assert.match(await links.nth(1).innerText(), /1/);
  assert.equal(
    (await links.nth(2).innerText()).replace(/\s+/g, " ").trim(),
    `Draft service ${i18n.workbench.attention.kinds.serviceUnpublished.action}`,
  );
  assert.deepEqual(
    await list
      .locator(".attention-name")
      .evaluateAll((nodes) => nodes.map((node) => node.textContent.trim())),
    ["Alpha subject", "Beta subject", "Draft service"],
  );
  assert.deepEqual(errors, []);
});

test("a confirmed revocation stays removed when refreshing the key list fails", async (t) => {
  const { page, go, i18n } = await fixture(t, { width: 1366, height: 768 });
  const names = [...Array.from({ length: 10 }, (_, i) => `Archive ${i + 1}`), "Production"];
  const rows = names.map((name) => ({
    id: name.toLowerCase(),
    name,
    key_mask: "••••1234",
    created_at: "2026-12-01T00:00:00Z",
    expires_at: null,
    last_used_at: null,
  }));
  let reads = 0;
  let deletes = 0;
  await page.route("**/v1/auth/api-keys", (route) => {
    reads++;
    if (reads === 2) return route.fulfill({ status: 503, json: { message: "Refresh failed" } });
    return route.fulfill({ json: reads === 1 ? rows : rows.slice(0, -1) });
  });
  await page.route("**/v1/auth/api-keys/production", (route) => {
    assert.equal(route.request().method(), "DELETE");
    deletes++;
    return deletes === 1
      ? route.fulfill({ status: 500, json: { message: "Revocation failed" } })
      : route.fulfill({ status: 204 });
  });
  await go("/settings/api-keys?page=2");
  const row = page.getByRole("row").filter({ hasText: "Production" });
  const remove = row.getByRole("button", { name: i18n.common.delete, exact: true });
  const confirm = page.getByRole("alertdialog").getByRole("button", { name: i18n.common.delete });
  await remove.click();
  await confirm.click();
  await page.getByText("Revocation failed", { exact: true }).first().waitFor();
  assert.equal(await row.isVisible(), true);
  assert.equal(reads, 1);
  const historyLength = await page.evaluate(() => history.length);
  await remove.click();
  await confirm.click();
  const refresh = page.getByRole("button", { name: i18n.common.refresh, exact: true });
  await refresh.waitFor();
  assert.equal(await row.count(), 0);
  await page.getByText("Archive 1", { exact: true }).waitFor({ timeout: 3000 });
  assert.equal(new URL(page.url()).searchParams.has("page"), false);
  assert.equal(await page.evaluate(() => history.length), historyLength);
  await refresh.click();
  await refresh.waitFor({ state: "hidden" });
  assert.equal(await row.count(), 0);
  assert.equal(deletes, 2);
  assert.equal(reads, 3);
});
