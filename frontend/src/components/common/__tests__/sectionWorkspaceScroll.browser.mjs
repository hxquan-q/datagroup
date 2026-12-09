// Use a production preview and loopback API fixtures; no real requests or mutations.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.SECTION_SCROLL_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const baseline = Boolean(process.env.SECTION_SCROLL_BEFORE);
const shots = process.env.SECTION_SCROLL_SHOTS;
const source = "/mcp-services/quality";
const release = source + "/version";
const history = "#mcp-service-release-history";
const query = "?q=quality&page=2&size=10";
const subjectRoute = "/subjects/quality/terms";
const settingsRoute = "/settings/api-keys?size=20";
const timestamp = "2026-12-08T08:00:00Z";
const service = {
  id: "quality",
  name: "Manufacturing quality and traceability reporting",
  code: "fixture_quality",
  endpoint_path: "/fixture_quality/mcp",
  description: "Browse publication records for the synthetic inspection service.",
  active_version_number: 32,
  tool_count: 8,
  created_by: "tester",
  status: "PUBLISHED",
};
const snapshots = Array.from({ length: 32 }, (_, i) => ({
  id: "release-" + (32 - i),
  service_id: service.id,
  version_number: 32 - i,
  release_note: "Synthetic quality release " + (32 - i),
  created_at: timestamp,
}));
const subject = {
  id: "quality",
  name: "Synthetic inspection data subject",
  datasource_id: "factory",
  datasource_name: "Manufacturing warehouse",
};
const terms = Array.from({ length: 16 }, (_, i) => ({
  id: "term-" + (i + 1),
  name: "Inspection term " + (i + 1),
  subject_id: subject.id,
  aliases: [],
  description: "A synthetic quality term for factory reporting.",
  relations: [],
  updated_at: timestamp,
}));
const apiKeys = Array.from({ length: 24 }, (_, i) => ({
  id: "key-" + (i + 1),
  name: "Fixture access " + (i + 1),
  key_mask: "synthetic display only",
  created_at: timestamp,
  expires_at: null,
  last_used_at: null,
}));
const paged = (data = []) => ({ data, total: data.length, total_pages: 1 });
let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.SECTION_SCROLL_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, { width, height, locale = "en" }) {
  const context = await browser.newContext({
    viewport: { width, height },
    colorScheme: locale === "zh" ? "dark" : "light",
    reducedMotion: "reduce",
    hasTouch: width === 390,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(9500);
  await page.addInitScript((locale) => {
    localStorage.setItem("access_token", "workspace-browser-fixture");
    localStorage.setItem("locale", locale);
  }, locale);
  const writes = [];
  const contacts = [];
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  page.on("console", (message) => {
    if (message.type() === "error" && !message.text().includes("Failed to load resource"))
      errors.push(message.text());
  });
  await context.route("**/*", (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) {
      contacts.push(url.pathname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const method = request.method();
    if (!["GET", "HEAD"].includes(method)) {
      writes.push([method, url.pathname]);
      return route.abort();
    }
    const json = (data) => route.fulfill({ json: data });
    if (method === "HEAD" && url.pathname.startsWith("/v1/acls/")) {
      return route.fulfill({ status: 403, contentType: "application/json" });
    }
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester" });
      case "/v1/system/config":
        return json({});
      case "/v1/assistant/admin/access":
      case "/v1/system/network-access/access":
        return json({ admin: true });
      case "/v1/auth/api-keys":
        return json(apiKeys);
      case "/v1" + source:
        return json(service);
      case "/v1" + source + "/diff":
        return json({ has_changes: false, modified_components: [] });
      case "/v1" + source + "/prompts":
        return json([]);
      case "/v1" + source + "/data-scope":
        return json({ items: [], resolved_data_sources: [] });
      case "/v1" + source + "/snapshots":
        return json(snapshots);
      case "/v1/subjects/quality":
        return json(subject);
      case "/v1/subjects/quality/terms":
        return json(paged(Number(url.searchParams.get("size")) === 1 ? terms.slice(0, 1) : terms));
      case "/v1/subjects/quality/validation-cases":
      case "/v1/subjects/quality/tables":
      case "/v1/subjects/quality/metrics":
      case "/v1/subjects/quality/concepts":
      case "/v1/mcp-services":
        return json(paged());
      default:
        return route.fulfill({ status: 404, json: {} });
    }
  });
  const open = (location) => page.goto(new URL(location, origin).href);
  const capture = (name) =>
    shots
      ? page.screenshot({
          path: path.join(
            shots,
            `section-workspace-${baseline ? "before" : "after"}-${width}-${name}.png`,
          ),
          animations: "disabled",
        })
      : Promise.resolve();
  const check = () => {
    assert.deepEqual(writes, []);
    assert.deepEqual(contacts, []);
    assert.deepEqual(errors, []);
  };
  return {
    page,
    open,
    capture,
    check,
    labels: locale === "zh" ? zh : en,
    main: page.locator("#main-content"),
    content: page.locator("[data-section-scroll]"),
  };
}

const scrollOf = (node) => node.evaluate((el) => el.scrollTop);
const waitScrolled = (page, node, by = 80) =>
  node
    .elementHandle()
    .then((el) => page.waitForFunction(({ el, by }) => el.scrollTop > by, { el, by }));
const docScroll = (page) => page.evaluate(() => document.scrollingElement.scrollTop);

async function wheel(page, rect, dy) {
  const y = Math.min(rect.y + rect.height / 2, page.viewportSize().height - 24);
  await page.mouse.move(rect.x + rect.width * 0.7, y);
  await page.mouse.wheel(0, dy);
}

for (const width of [1440, 1024]) {
  test(`MCP release contents can scroll independently of the workspace rail at ${width}px`, async (t) => {
    const f = await fixture(t, { width, height: width === 1440 ? 820 : 620 });
    await f.open(release + query);
    await f.page.getByText("Synthetic quality release 32", { exact: true }).waitFor();
    const nav = f.page.getByRole("navigation", { name: f.labels.mcpService.sectionsLabel });
    const right = baseline ? f.main : f.content;
    const original = await nav.boundingBox();
    await f.capture("mcp-top");
    await wheel(f.page, await right.boundingBox(), 475);
    await waitScrolled(f.page, right, 300);
    const moved = await nav.boundingBox();
    t.diagnostic(
      `navigation y: ${original.y}→${moved.y}; main scroll: ${await scrollOf(f.main)}; content scroll: ${await scrollOf(right)}`,
    );
    if (baseline) assert.ok(original.y - moved.y > 250);
    else {
      assert.ok(Math.abs(original.y - moved.y) <= 1);
      assert.equal(await scrollOf(f.main), 0);
      assert.equal(await docScroll(f.page), 0);
    }
    await f.capture("mcp-scrolled");
    f.check();
  });
}

if (!baseline) {
  test("short desktop menu has its own scroll range and cannot move the right content", async (t) => {
    const f = await fixture(t, { width: 1024, height: 540 });
    await f.open(release);
    await f.page.getByText("Synthetic quality release 32", { exact: true }).waitFor();
    const nav = f.page.getByRole("navigation", { name: f.labels.mcpService.sectionsLabel });
    await nav.evaluate((el) => {
      el.scrollTop = 0;
    });
    await wheel(f.page, await nav.boundingBox(), 290);
    await waitScrolled(f.page, nav, 30);
    const lastLink = nav.getByRole("link", { name: f.labels.mcpService.tab.audit, exact: true });
    await lastLink.focus();
    assert.equal(await lastLink.evaluate((el) => document.activeElement === el), true);
    await lastLink.scrollIntoViewIfNeeded();
    assert.equal(await scrollOf(f.content), 0);
    assert.equal(await scrollOf(f.main), 0);
    f.check();
  });

  test("a keyboard history link focuses its anchor and Back keeps the proper workspace", async (t) => {
    const f = await fixture(t, { width: 1440, height: 720 });
    await f.open(source + query);
    const locator = f.page.getByRole("link", {
      name: f.labels.mcpService.overviewGuide.history,
      exact: true,
    });
    await locator.press("Enter");
    await f.page.waitForURL((url) => url.pathname === release && url.hash === history);
    const heading = f.page.locator(history).getByRole("heading");
    await f.page.waitForFunction(
      (el) => document.activeElement === el,
      await heading.elementHandle(),
    );
    await f.page.getByText("Synthetic quality release 32", { exact: true }).waitFor();
    const box = await heading.boundingBox();
    const pane = await f.content.boundingBox();
    assert.ok(box.y >= pane.y - 1 && box.y + box.height <= pane.y + pane.height);
    assert.equal(await scrollOf(f.main), 0);
    await f.content.focus();
    const original = await scrollOf(f.content);
    await f.page.keyboard.press("PageDown");
    await waitScrolled(f.page, f.content, original + 40);
    await f.page.goBack();
    await locator.waitFor();
    assert.ok(f.page.url().endsWith(query));
    assert.equal(await scrollOf(f.content), 0);
    f.check();
  });

  for (const width of [1440, 390]) {
    test(`Back restores keyboard focus to the explicit connection anchor at ${width}px`, async (t) => {
      const f = await fixture(t, { width, height: 820 });
      const connectionHash = "#mcp-service-client-setup";
      const initial = source + query + connectionHash;
      await f.open(initial);
      const connection = f.page.locator(connectionHash).getByRole("heading");
      await f.page.waitForFunction(
        (el) => document.activeElement === el,
        await connection.elementHandle(),
      );
      await f.page
        .getByRole("link", { name: f.labels.mcpService.overviewGuide.history, exact: true })
        .press("Enter");
      await f.page.waitForURL((url) => url.pathname === release && url.hash === history);
      const heading = f.page.locator(history).getByRole("heading");
      await f.page.waitForFunction(
        (el) => document.activeElement === el,
        await heading.elementHandle(),
      );
      await f.page.goBack();
      await f.page.waitForURL(new URL(initial, origin).href);
      await f.page.waitForFunction(
        (el) => document.activeElement === el,
        await connection.elementHandle(),
      );
      assert.equal(await docScroll(f.page), 0);
      f.check();
    });
  }

  test("the subject and settings both use the bounded shared scroll region", async (t) => {
    const f = await fixture(t, { width: 1024, height: 620 });
    for (const [route, control, label] of [
      [subjectRoute, "Inspection term 1", f.labels.subjectWorkspace.sectionsLabel],
      [settingsRoute, "Fixture access 1", f.labels.settings.nav.title],
    ]) {
      await f.open(route);
      await f.page.getByText(control, { exact: true }).first().waitFor();
      const nav = f.page.getByRole("navigation", { name: label, exact: true });
      const before = await nav.boundingBox();
      await wheel(f.page, await f.content.boundingBox(), 450);
      await waitScrolled(f.page, f.content, 100);
      const after = await nav.boundingBox();
      assert.ok(Math.abs(before.y - after.y) <= 1);
      assert.equal(await scrollOf(f.main), 0);
      assert.equal(await docScroll(f.page), 0);
    }
    f.check();
  });

  test("390px remains one primary scroll area with functional section menu and Escape", async (t) => {
    const f = await fixture(t, { width: 390, height: 820, locale: "zh" });
    await f.open(release + query);
    await f.page.getByText("Synthetic quality release 32", { exact: true }).waitFor();
    assert.equal(await f.content.count(), 0);
    const nav = f.page.getByRole("navigation", { name: f.labels.mcpService.sectionsLabel });
    const menuTrigger = nav.getByRole("button");
    await menuTrigger.tap();
    await f.page
      .getByRole("menuitem", { name: f.labels.mcpService.tab.basic, exact: true })
      .waitFor();
    await f.page.keyboard.press("Escape");
    await f.page.getByRole("menu").waitFor({ state: "hidden" });
    assert.equal(await menuTrigger.evaluate((el) => document.activeElement === el), true);
    await wheel(f.page, await f.main.boundingBox(), 475);
    await waitScrolled(f.page, f.main);
    assert.equal(await docScroll(f.page), 0);
    await f.capture("mobile");
    f.check();
  });
}
