// Run with node --test against a loopback Vite preview.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.SECTION_NAV_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const shots = process.env.SECTION_NAV_SHOTS;
const beforeFix = Boolean(process.env.SECTION_NAV_BEFORE);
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
  { mobile = false, admin = false, height = mobile ? 667 : 900 } = {},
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
    if (url.pathname === "/v1/auth/me") return json({ id: "tester", name: "Tester" });
    if (url.pathname.startsWith("/v1/acls/") && request.method() === "HEAD") {
      return route.fulfill({ status: 403, contentType: "application/json" });
    }
    switch (url.pathname) {
      case "/v1/subjects/quality":
        return json(subject);
      case "/v1/subjects/quality/publish-check":
        return json({ blockers: [], warnings: [] });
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
        return json({ has_changes: false, modified_components: [], active_version_number: 2 });
      case "/v1/mcp-services/reporting/data-scope":
        return json({ items: [], resolved_data_sources: [] });
      case "/v1/mcp-services/reporting/prompts":
      case "/v1/mcp-services/reporting/playground/sessions":
      case "/v1/auth/api-keys":
        return json([]);
      case "/v1/system/network-access/access":
      case "/v1/assistant/admin/access":
        return json({ admin });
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
      path: path.join(shots, `section-nav-${beforeFix ? "before" : "after"}-${key}.png`),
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

test("mobile exposes every subject group with a touch target and keyboard route navigation", async (t) => {
  const { page, i18n, goto, at, errors, writes } = await fixture(t, 390, { mobile: true });
  const labels = i18n.subjectWorkspace;
  await goto("/subjects/quality" + contextQuery);
  const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
  await page.getByRole("heading", { name: subject.name }).waitFor();
  await nav.waitFor();
  if (beforeFix) {
    const left = await nav.boundingBox();
    const choose = await nav.getByRole("link", { name: labels.tabs.impact }).boundingBox();
    assert.ok(choose.x >= left.x + left.width, "the release link is fully offscreen");
    assert.equal(await nav.getByRole("button").count(), 0);
    await capture(page, "subject-overview-390");
    return;
  }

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
  assert.equal(await menu.getByRole("link").count(), 10);
  const active = menu.getByRole("link", { name: labels.tabs.overview });
  assert.equal(await active.getAttribute("aria-current"), "page");
  const bounds = await menu.boundingBox();
  assert.ok(Math.abs(bounds.y) <= 1 && Math.abs(bounds.height - 667) <= 1, JSON.stringify(bounds));
  assert.ok(Math.abs(bounds.x) <= 1 && Math.abs(bounds.width - 390) <= 1, JSON.stringify(bounds));
  const release = menu.getByRole("link", { name: labels.tabs.impact });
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
  await menu.getByRole("link", { name: labels.tabs.impact }).waitFor();
  await page.keyboard.press("Escape");
  await menu.waitFor({ state: "hidden" });
  await page.waitForFunction(
    (el) => el === document.activeElement,
    await newTrigger.elementHandle(),
  );
  await page.goBack();
  await trigger.waitFor();
  await trigger.tap();
  await menu.getByRole("link", { name: labels.tabs.impact }).tap();
  await at("/subjects/quality/impact" + contextQuery);
  await newTrigger.waitFor();
  await noOverflow(page);
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});

if (!beforeFix) {
  for (const width of [1440, 1024]) {
    test(`desktop renders native subject section links as tabs at ${width}px`, async (t) => {
      const { page, i18n, goto, at, errors, writes } = await fixture(t, width);
      const labels = i18n.subjectWorkspace;
      await goto("/subjects/quality" + contextQuery);
      await page.getByRole("heading", { name: subject.name }).waitFor();
      const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
      assert.equal(await nav.getByRole("button").count(), 0);
      assert.equal(await nav.getByRole("link").count(), 4);
      assert.equal(
        await nav
          .getByRole("link", { name: labels.tabs.overview, exact: true })
          .getAttribute("aria-current"),
        "page",
      );
      const overviewBox = await nav.boundingBox();
      const group = nav.getByRole("link", { name: labels.groups.release, exact: true });
      await group.focus();
      await page.keyboard.press("Enter");
      await at("/subjects/quality/impact" + contextQuery);
      assert.equal(await group.getAttribute("aria-current"), "true");
      const impact = nav.getByRole("link", { name: labels.tabs.impact, exact: true });
      assert.equal(await impact.getAttribute("aria-current"), "page");
      await capture(page, `subject-impact-${width}`);
      await nav.getByRole("link", { name: labels.tabs.settings, exact: true }).click();
      await at("/subjects/quality/settings" + contextQuery);
      assert.equal(await impact.getAttribute("aria-current"), null);

      // Selecting the already-active group stays on the current page instead of jumping to its first page.
      await group.focus();
      await page.keyboard.press("Enter");
      await page.waitForURL((url) => url.pathname === "/subjects/quality/settings");
      assert.equal(new URL(page.url()).search, contextQuery);
      assert.equal(
        await nav
          .getByRole("link", { name: labels.tabs.settings, exact: true })
          .getAttribute("aria-current"),
        "page",
      );
      const settingsBox = await nav.boundingBox();
      assert.ok(
        Math.abs(settingsBox.y - overviewBox.y) <= 1 &&
          Math.abs(settingsBox.height - overviewBox.height) <= 1,
      );
      await noOverflow(page);
      assert.deepEqual(errors, []);
      assert.deepEqual(writes, []);
    });
  }

  for (const admin of [false, true]) {
    test(`mobile settings menu retains only sections allowed by existing checks (admin=${admin})`, async (t) => {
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
      assert.equal(await menu.getByRole("link").count(), admin ? 4 : 1);
      assert.deepEqual(errors, []);
      assert.deepEqual(writes, []);
    });
  }

  test("grouped MCP service tabs keep group links and the active group pages on one row", async (t) => {
    const { page, i18n, goto, errors, writes } = await fixture(t, 1366, {
      admin: true,
      height: 768,
    });
    const labels = i18n.mcpService;
    const servicePath = "/mcp-services/reporting";
    await goto(servicePath + contextQuery);
    await page.getByRole("heading", { name: service.name }).waitFor();
    const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
    const links = nav.getByRole("link");
    assert.equal(await links.count(), 4);
    assert.equal(await nav.locator("ul").count(), 1);
    assert.equal(
      await nav
        .getByRole("link", { name: labels.tab.overview, exact: true })
        .getAttribute("aria-current"),
      "page",
    );
    assert.equal(new URL(page.url()).search, contextQuery);
    const overviewBox = await nav.boundingBox();

    await nav.getByRole("link", { name: labels.tab.config, exact: true }).press("Enter");
    await page.waitForURL(
      (url) => url.pathname === servicePath + "/basic" && url.search === contextQuery,
    );
    const groupPages = nav.locator("ul").nth(1);
    assert.equal(await groupPages.getAttribute("aria-label"), labels.tab.config);
    assert.equal(await groupPages.getByRole("link").count(), 4);
    for (const name of [
      labels.tab.basic,
      labels.tab.dataScope,
      labels.tab.tools,
      labels.tab.prompts,
    ]) {
      await groupPages.getByRole("link", { name: new RegExp(`^${name}`) }).waitFor();
    }
    assert.equal(
      await groupPages
        .getByRole("link", { name: new RegExp(`^${labels.tab.basic}`) })
        .getAttribute("aria-current"),
      "page",
    );
    const basicBox = await nav.boundingBox();
    assert.equal(new URL(page.url()).search, contextQuery);

    await nav.getByRole("link", { name: labels.groups.release, exact: true }).press("Enter");
    await page.waitForURL(
      (url) => url.pathname === servicePath + "/playground" && url.search === contextQuery,
    );
    const playgroundBox = await nav.boundingBox();
    assert.equal(await links.count(), 9);
    for (const link of await links.all()) {
      const box = await link.boundingBox();
      const label = await link.innerText();
      assert.ok(
        box.x >= playgroundBox.x - 1 &&
          box.x + box.width <= playgroundBox.x + playgroundBox.width + 1 &&
          box.y >= playgroundBox.y - 1 &&
          box.y + box.height <= playgroundBox.y + playgroundBox.height + 1,
        JSON.stringify({ label, box, nav: playgroundBox }),
      );
    }
    assert.equal(await nav.evaluate((el) => el.scrollWidth <= el.clientWidth + 1), true);
    for (const box of [basicBox, playgroundBox]) {
      assert.ok(Math.abs(box.y - overviewBox.y) <= 1, JSON.stringify({ overviewBox, box }));
      assert.ok(
        Math.abs(box.height - overviewBox.height) <= 1,
        JSON.stringify({ overviewBox, box }),
      );
    }
    // Narrow desktop lanes keep one row of constant height; selecting the active group keeps the current page.
    await page.setViewportSize({ width: 900, height: 768 });
    await nav.getByRole("link", { name: labels.tab.version, exact: true }).click();
    await page.waitForURL((url) => url.pathname === servicePath + "/version");
    await nav.getByRole("link", { name: labels.groups.release, exact: true }).press("Enter");
    assert.equal(new URL(page.url()).pathname, servicePath + "/version");
    assert.equal(new URL(page.url()).search, contextQuery);
    assert.equal(await nav.locator("ul").nth(1).getAttribute("aria-label"), labels.groups.release);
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

  test("read-only MCP service mobile menu preserves its overview and existing sections", async (t) => {
    const { page, i18n, goto, errors, writes } = await fixture(t, 390, { mobile: true });
    const labels = i18n.mcpService;
    await goto("/mcp-services/reporting");
    await page.getByRole("heading", { name: service.name }).waitFor();
    const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
    await nav.getByRole("button", { name: `${labels.sectionsLabel} ${labels.tab.overview}` }).tap();
    const menu = page.locator("[data-section-navigation-sheet]");
    await menu.getByRole("link", { name: labels.tab.version }).waitFor();
    assert.equal(await menu.getByRole("link", { name: labels.tab.audit }).count(), 0);
    assert.equal(
      await menu.getByRole("link", { name: labels.tab.overview }).getAttribute("aria-current"),
      "page",
    );
    await capture(page, "mcp-menu-390");
    assert.deepEqual(errors, []);
    assert.deepEqual(writes, []);
  });
}
