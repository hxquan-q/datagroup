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

async function fixture(t, width, { mobile = false, admin = false } = {}) {
  const session = await browser.newContext({
    viewport: { width, height: mobile ? 667 : 900 },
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
      case "/v1/mcp-services/reporting/diff":
        return json({ has_changes: false, modified_components: [], active_version_number: 2 });
      case "/v1/mcp-services/reporting/data-scope":
        return json({ items: [], resolved_data_sources: [] });
      case "/v1/mcp-services/reporting/prompts":
      case "/v1/auth/api-keys":
        return json([]);
      case "/v1/system/network-access/access":
      case "/v1/assistant/admin/access":
        return json({ admin });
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
  const menu = page.getByRole("menu");
  await menu.waitFor();
  assert.equal(await menu.getByRole("menuitem").count(), 10);
  const active = menu.getByRole("menuitem", { name: labels.tabs.overview });
  assert.equal(await active.getAttribute("aria-current"), "page");
  await page.waitForFunction(() => {
    const placed = document.querySelector('[role="menu"][data-state="open"]');
    const bounds = placed?.getBoundingClientRect();
    return bounds && bounds.width > 0 && bounds.x >= 0 && bounds.y >= 0;
  });
  const bounds = await menu.boundingBox();
  assert.ok(bounds.y >= 0 && bounds.y + bounds.height <= 668, JSON.stringify(bounds));
  assert.ok(bounds.x >= 0 && bounds.x + bounds.width <= 391, JSON.stringify(bounds));
  assert.ok(Math.abs(bounds.width - triggerBounds.width) <= 1, JSON.stringify(bounds));
  const release = menu.getByRole("menuitem", { name: labels.tabs.impact });
  assert.equal(await release.getAttribute("href"), "/subjects/quality/impact" + contextQuery);
  await capture(page, "subject-menu-390");
  await page.keyboard.press("End");
  await page.keyboard.press("ArrowUp");
  assert.equal(await release.evaluate((el) => el === document.activeElement), true);
  await page.keyboard.press("Enter");
  await at("/subjects/quality/impact" + contextQuery);
  await page.getByRole("heading", { name: labels.impact.checkTitle }).waitFor();
  const newTrigger = nav.getByRole("button", {
    name: `${labels.sectionsLabel} ${labels.tabs.impact}`,
  });
  await newTrigger.waitFor();
  await newTrigger.tap();
  await page.getByRole("menu").getByRole("menuitem", { name: labels.tabs.impact }).waitFor();
  await page.keyboard.press("Escape");
  await menu.waitFor({ state: "hidden" });
  await page.waitForFunction(
    (el) => el === document.activeElement,
    await newTrigger.elementHandle(),
  );
  await page.goBack();
  await trigger.waitFor();
  await trigger.tap();
  await menu.getByRole("menuitem", { name: labels.tabs.impact }).tap();
  await at("/subjects/quality/impact" + contextQuery);
  await newTrigger.waitFor();
  await noOverflow(page);
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});

if (!beforeFix) {
  for (const width of [1440, 1024]) {
    test(`desktop keeps grouped native subject route links at ${width}px`, async (t) => {
      const { page, i18n, goto, at, errors, writes } = await fixture(t, width);
      const labels = i18n.subjectWorkspace;
      await goto("/subjects/quality" + contextQuery);
      await page.getByRole("heading", { name: subject.name }).waitFor();
      const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
      assert.equal(await nav.getByRole("button").count(), 0);
      assert.equal(await nav.getByRole("link").count(), 10);
      assert.equal(
        await nav.getByRole("link", { name: labels.tabs.overview }).getAttribute("aria-current"),
        "page",
      );
      const release = nav.getByRole("link", { name: labels.tabs.impact });
      await release.focus();
      await page.keyboard.press("Enter");
      await at("/subjects/quality/impact" + contextQuery);
      assert.equal(await release.getAttribute("aria-current"), "page");
      await noOverflow(page);
      await capture(page, `subject-impact-${width}`);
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
      const menu = page.getByRole("menu");
      await menu.getByRole("menuitem", { name: i18n.settings.nav.apiKeys }).waitFor();
      const adminSection = menu.getByRole("menuitem", { name: i18n.settings.nav.networkAccess });
      if (admin) await adminSection.waitFor();
      else assert.equal(await adminSection.count(), 0);
      assert.equal(await menu.getByRole("menuitem").count(), admin ? 4 : 1);
      assert.deepEqual(errors, []);
      assert.deepEqual(writes, []);
    });
  }

  test("read-only MCP service mobile menu preserves its overview and existing sections", async (t) => {
    const { page, i18n, goto, errors, writes } = await fixture(t, 390, { mobile: true });
    const labels = i18n.mcpService;
    await goto("/mcp-services/reporting");
    await page.getByRole("heading", { name: service.name }).waitFor();
    const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
    await nav.getByRole("button", { name: `${labels.sectionsLabel} ${labels.tab.overview}` }).tap();
    const menu = page.getByRole("menu");
    await menu.getByRole("menuitem", { name: labels.tab.version }).waitFor();
    assert.equal(await menu.getByRole("menuitem", { name: labels.tab.audit }).count(), 0);
    assert.equal(
      await menu.getByRole("menuitem", { name: labels.tab.overview }).getAttribute("aria-current"),
      "page",
    );
    await capture(page, "mcp-menu-390");
    assert.deepEqual(errors, []);
    assert.deepEqual(writes, []);
  });
}
