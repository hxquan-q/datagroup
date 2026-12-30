// Use a production preview and loopback API fixtures; no real requests or mutations.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.SECTION_SCROLL_ORIGIN);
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
const conversations = Array.from({ length: 31 }, (_, i) => ({
  id: "fixture-conversation-" + (i + 1),
  title: "Synthetic conversation " + (i + 1),
  updated_at: timestamp,
}));
const assistantTurns = Array.from({ length: 18 }, (_, i) => ({
  id: "fixture-turn-" + (i + 1),
  message: "Synthetic question " + (i + 1),
  reply: (
    "Synthesized report: compare the inspection measurements on the assembly line. " +
    "The reported values in this test are not real. "
  ).repeat(7),
  status: "SUCCEEDED",
  proposals: [],
  artifacts: { sources: [], results: [], queries: [] },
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

async function fixture(t, { width, height, locale = "en", status = service.status }) {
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
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester", role: "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/assistant/sessions":
        return json(conversations);
      case "/v1/assistant/capabilities":
        return json({ mcp_enabled: false, models: [] });
      case "/v1/assistant/sessions/fixture-conversation-31":
        return json({ conversation: conversations.at(-1), turns: assistantTurns });
      case "/v1/auth/api-keys":
        return json(apiKeys);
      case "/v1" + source:
        return json({ ...service, status });
      case "/v1" + source + "/diff":
        return json({ has_changes: false, changes: [] });
      case "/v1" + source + "/prompts":
      case "/v1" + source + "/playground/sessions":
        return json([]);
      case "/v1" + source + "/data-scope":
        return json({ items: [], resolved_data_sources: [] });
      case "/v1" + source + "/publish-check":
        return json({ blockers: [], warnings: [] });
      case "/v1" + source + "/snapshots":
        return json(snapshots);
      case "/v1/subjects/quality":
        return json(subject);
      case "/v1/subjects/quality/published-services":
        return json([service]);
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
  test(`MCP release contents can scroll independently of the section tabs at ${width}px`, async (t) => {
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
  for (const [width, height] of [
    [1440, 615],
    [1024, 476],
  ]) {
    test(`horizontal section tabs stay fixed above the only scrolling pane at ${width} × ${height}`, async (t) => {
      const f = await fixture(t, { width, height });
      await f.open(release);
      await f.page.getByText("Synthetic quality release 32", { exact: true }).waitFor();
      const nav = f.page.getByRole("navigation", { name: f.labels.mcpService.sectionsLabel });
      const primary = f.page.locator(".app-sidebar");
      const previous = await nav.boundingBox();
      assert.equal(await f.page.locator("[data-section-navigation-tabs]").count(), 1);
      assert.equal(await nav.getByRole("button").count(), 0);
      assert.equal(await nav.getByRole("link").count(), 11);
      assert.equal(await primary.getByRole("link").count(), 7);
      await f.capture(`short-${height}-top`);

      await wheel(f.page, await f.content.boundingBox(), 280);
      await waitScrolled(f.page, f.content, 120);
      const rightTop = await scrollOf(f.content);
      const moved = await nav.boundingBox();
      assert.ok(Math.abs(moved.y - previous.y) <= 1, JSON.stringify({ previous, moved }));
      await wheel(
        f.page,
        await primary.locator(".primary-navigation-scroll-body").boundingBox(),
        260,
      );
      assert.equal(await scrollOf(primary), 0);
      assert.equal(await scrollOf(f.main), 0);
      assert.equal(await docScroll(f.page), 0);
      assert.equal(await scrollOf(f.content), rightTop);

      // A tab past the visible edge reveals itself inside the strip without moving the page.
      const lastTab = nav.getByRole("link", { name: f.labels.mcpService.tab.qaLogs });
      await lastTab.focus();
      assert.equal(await lastTab.evaluate((element) => document.activeElement === element), true);
      const strip = await nav.boundingBox();
      const tab = await lastTab.boundingBox();
      assert.ok(
        tab.x >= strip.x - 1 && tab.x + tab.width <= strip.x + strip.width + 1,
        JSON.stringify({ strip, tab }),
      );
      assert.ok(Math.abs((await nav.boundingBox()).y - previous.y) <= 1);
      assert.equal(
        await f.page
          .locator("#main-content")
          .evaluate((el) => el.scrollWidth <= el.clientWidth + 1),
        true,
      );
      t.diagnostic(
        `tabs y ${previous.y}px; inner scroll ${await scrollOf(f.content)}; content scroll ${rightTop}`,
      );
      await f.capture(`short-${height}-scrolled`);
      f.check();
    });
  }

  test("a keyboard history link focuses its anchor and Back keeps the proper workspace", async (t) => {
    const f = await fixture(t, { width: 1440, height: 720, status: "DISABLED" });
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
      const initial = source + "/connect" + query + connectionHash;
      await f.open(initial);
      const connection = f.page
        .locator(connectionHash)
        .getByRole("heading", { name: f.labels.mcpService.connect.keyStep, exact: true });
      await f.page.waitForFunction(
        (el) => document.activeElement === el,
        await connection.elementHandle(),
      );
      const nav = f.page.getByRole("navigation", { name: f.labels.mcpService.sectionsLabel });
      const version = { name: f.labels.mcpService.tab.version, exact: true };
      if (width === 390) {
        await nav.getByRole("button").press("Enter");
        await f.page.getByRole("dialog").getByRole("link", version).press("Enter");
      } else {
        await nav.getByRole("link", version).press("Enter");
      }
      await f.page.waitForURL((url) => url.pathname === release);
      await f.page.getByText("Synthetic quality release 32", { exact: true }).waitFor();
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
      const body = f.page.locator("[data-catalog-content]");
      const footer = f.page.locator(".data-table-footer");
      const footerY = (await footer.boundingBox()).y;
      await wheel(f.page, await body.boundingBox(), 450);
      await waitScrolled(f.page, body, 100);
      assert.equal((await footer.boundingBox()).y, footerY);
      assert.equal(await f.content.count(), 0);
      const after = await nav.boundingBox();
      assert.ok(Math.abs(before.y - after.y) <= 1);
      assert.equal(await scrollOf(f.main), 0);
      assert.equal(await docScroll(f.page), 0);
    }
    f.check();
  });

  test("short section directories fill the section and dock pagination at the bottom", async (t) => {
    const f = await fixture(t, { width: 1366, height: 768 });
    const few = terms.slice(0, 2);
    await f.page.route(/\/v1\/subjects\/quality\/terms(\?.*)?$/, (route) =>
      route.fulfill({ json: paged(few) }),
    );
    await f.open(subjectRoute);
    await f.page.getByText(few[0].name, { exact: true }).waitFor();
    const box = await f.page.evaluate(() => {
      const rect = (el) => el.getBoundingClientRect();
      const table = rect(document.querySelector(".data-table-shell"));
      const footer = rect(document.querySelector(".data-table-footer"));
      const lastRow = rect([...document.querySelectorAll(".ep-table__body tbody tr")].at(-1));
      const section = rect(document.querySelector(".section-workspace-content"));
      return {
        footerTop: footer.top,
        footerBottom: footer.bottom,
        tableBottom: table.bottom,
        lastRowBottom: lastRow.bottom,
        sectionBottom: section.bottom,
      };
    });
    assert.ok(box.footerTop >= box.lastRowBottom - 1, "pagination starts below the last row");
    assert.ok(box.footerTop - box.lastRowBottom > 40, "short table body fills the remaining space");
    assert.ok(Math.abs(box.footerBottom - box.tableBottom) <= 1);
    assert.ok(box.sectionBottom - box.footerBottom <= 10, "pagination docks at the section bottom");
    f.check();
  });

  test("390px remains one primary scroll area with functional section menu and Escape", async (t) => {
    const f = await fixture(t, { width: 390, height: 820, locale: "zh" });
    await f.open(release + query);
    await f.page.getByText("Synthetic quality release 32", { exact: true }).waitFor();
    assert.equal(await f.content.count(), 1);
    const nav = f.page.getByRole("navigation", { name: f.labels.mcpService.sectionsLabel });
    const menuTrigger = nav.getByRole("button");
    await menuTrigger.tap();
    const sheet = f.page.locator("[data-section-navigation-sheet]");
    await sheet.getByRole("link", { name: f.labels.mcpService.tab.basic, exact: true }).waitFor();
    assert.equal(await sheet.getByRole("link").count(), 11);
    const sheetBounds = await sheet.boundingBox();
    assert.ok(sheetBounds.width >= 388 && sheetBounds.height >= 818, JSON.stringify(sheetBounds));
    await f.capture("mobile-fullheight-navigation");
    await f.page.keyboard.press("Escape");
    await sheet.waitFor({ state: "hidden" });
    assert.equal(await menuTrigger.evaluate((el) => document.activeElement === el), true);
    const before = await nav.boundingBox();
    await wheel(f.page, await f.content.boundingBox(), 475);
    await waitScrolled(f.page, f.content);
    assert.equal(await scrollOf(f.main), 0);
    assert.equal(await docScroll(f.page), 0);
    assert.equal((await nav.boundingBox()).y, before.y);
    await f.capture("mobile");
    f.check();
  });

  for (const [width, height] of [
    [1440, 615],
    [1024, 476],
    [390, 820],
  ]) {
    test(`assistant pane at ${width} × ${height} keeps controls fixed and only the active content can scroll`, async (t) => {
      const f = await fixture(t, { width, height });
      await f.open(release);
      await f.page.getByText("Synthetic quality release 32", { exact: true }).waitFor();
      await wheel(f.page, await f.content.boundingBox(), 260);
      await waitScrolled(f.page, f.content, 100);
      const assistantToggle = f.page.getByRole("button", {
        name: f.labels.assistantChat.platformTitle,
      });
      await assistantToggle.press("Enter");
      const dock = f.page.locator("#platform-assistant");
      const header = dock.locator(".chat-header");
      await header.waitFor();
      const controlY = (await header.boundingBox()).y;
      const log = dock.getByRole("log", { name: f.labels.assistantChat.platformTitle });
      if (width > 390) {
        assert.equal(await log.count(), 0);
        assert.equal(await f.main.evaluate((node) => node.hasAttribute("inert")), false);
        await dock
          .getByRole("button", { name: f.labels.assistantChat.readConversation })
          .press("Enter");
        await log.waitFor();
        assert.equal(await f.main.evaluate((node) => node.hasAttribute("inert")), true);
        assert.equal(await log.evaluate((node) => document.activeElement === node), true);
        await dock
          .getByRole("button", { name: f.labels.assistantChat.returnToWorkspace })
          .press("Enter");
        assert.equal(await log.count(), 0);
      }
      const backgroundTop = await scrollOf(f.content);

      await dock
        .getByRole("button", { name: f.labels.assistantChat.history, exact: true })
        .press("Enter");
      const history = dock.locator(".history-panel");
      await history.getByText("Synthetic conversation 1", { exact: true }).waitFor();
      await wheel(f.page, await history.boundingBox(), 400);
      assert.equal(await scrollOf(history), 0);
      assert.equal(await scrollOf(dock), 0);
      const next = history.getByRole("button", { name: f.labels.assistantChat.nextHistoryPage });
      const last = history.getByRole("button", { name: "Synthetic conversation 31", exact: true });
      for (let attempt = 0; attempt < 31 && !(await last.count()); attempt++) {
        await next.press("Enter");
      }
      await last.press("Enter");
      await log.getByText("Synthetic question 18", { exact: true }).waitFor();
      await log
        .getByText(assistantTurns.at(-1).reply.trim(), { exact: true })
        .nth(assistantTurns.length - 1)
        .waitFor();
      await f.page.evaluate(() => document.fonts.ready);
      assert.equal(await f.main.evaluate((node) => node.hasAttribute("inert")), true);
      assert.equal(await f.content.evaluate((node) => getComputedStyle(node).overflowY), "hidden");
      await waitScrolled(f.page, log, 100);
      await log.focus();
      const previous = await scrollOf(log);
      assert.ok(previous > 100);
      await f.page.keyboard.press("PageUp");
      const handle = await log.elementHandle();
      await f.page.waitForFunction(({ el, previous }) => el.scrollTop < previous - 50, {
        el: handle,
        previous,
      });
      assert.equal((await header.boundingBox()).y, controlY);
      assert.equal(await scrollOf(dock), 0);
      await f.capture(`assistant-${height}-reading`);
      assert.equal(await scrollOf(f.main), 0);
      assert.equal(await docScroll(f.page), 0);
      if (width > 390) {
        await dock
          .getByRole("button", { name: f.labels.assistantChat.returnToWorkspace })
          .press("Enter");
        assert.equal(await f.main.evaluate((node) => node.hasAttribute("inert")), false);
        assert.equal(await log.count(), 0);
        assert.ok(Math.abs((await scrollOf(f.content)) - backgroundTop) <= 1);
      } else {
        await dock
          .getByRole("button", { name: f.labels.assistantChat.close, exact: true })
          .press("Enter");
        await dock.waitFor({ state: "hidden" });
        assert.equal(
          await assistantToggle.evaluate((element) => document.activeElement === element),
          true,
        );
      }
      f.check();
    });
  }
}

for (const locale of ["en", "zh"]) {
  test(`metadata candidate stays editable until confirmed (${locale})`, async (t) => {
    const { page, open, check, capture, labels } = await fixture(t, {
      width: 1366,
      height: 768,
      locale,
    });
    const table = {
      id: "products",
      name: "DimProduct",
      schema: "retail_dw",
      description: "Retail product",
      datasource_id: "factory",
    };
    await page.route("**/v1/subjects/quality/tables?**", (r) =>
      r.fulfill({ json: paged([table]) }),
    );
    for (const resource of ["relations", "concept-relations"])
      await page.route("**/v1/subjects/quality/" + resource + "?**", (r) =>
        r.fulfill({ json: paged() }),
      );
    await page.route("**/tables/products/relation-columns", (r) =>
      r.fulfill({ json: [{ name: "product_key", primary_key: true }] }),
    );
    await open("/subjects/quality/concepts");
    async function choose() {
      await page.getByRole("combobox", { name: labels.ontology.reviewCandidates }).click();
      await page.getByRole("option", { name: "retail_dw.DimProduct" }).click();
      await page.getByText(labels.ontology.keyEvidence.replace("{key}", "product_key")).waitFor();
    }
    await choose();
    assert.equal(await page.getByText(labels.common.unsavedChanges, { exact: true }).count(), 0);
    await capture("candidate-" + locale);
    await page
      .getByRole("dialog")
      .getByRole("button", { name: labels.common.cancel })
      .last()
      .click();
    check();
    await choose();
    const dialog = page.getByRole("dialog");
    await dialog.getByLabel(labels.common.name, { exact: true }).fill("Discard this edit");
    await page.keyboard.press("Escape");
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: labels.common.discard })
      .click();
    await dialog.waitFor({ state: "hidden" });
    check();
    await choose();
    assert.equal(
      await dialog.getByLabel(labels.common.name, { exact: true }).inputValue(),
      "DimProduct",
    );
    const saved = [];
    await page.route("**/v1/subjects/quality/concepts", (r) => {
      saved.push(r.request().postDataJSON());
      return r.fulfill({ json: { id: "concept-product" } });
    });
    await page.getByRole("dialog").getByLabel(labels.common.name, { exact: true }).fill("Product");
    await page.keyboard.press("Escape");
    const discard = page.getByRole("alertdialog");
    await discard.getByRole("button", { name: labels.common.cancel }).click();
    assert.equal(
      await page.getByRole("dialog").getByLabel(labels.common.name, { exact: true }).inputValue(),
      "Product",
    );
    assert.equal(saved.length, 0);
    await page.getByRole("dialog").getByRole("button", { name: labels.common.save }).click();
    await page.getByRole("dialog").waitFor({ state: "hidden" });
    assert.equal(saved.length, 1);
    assert.equal(saved[0].table_id, "products");
    assert.equal(saved[0].primary_key_column, "product_key");
    assert.equal(saved[0].name, "Product");
    check();
  });
}

test("concepts use the available desktop height with separate list and detail scrolling", async (t) => {
  const { page, open, check } = await fixture(t, { width: 1366, height: 768 });
  const concepts = Array.from({ length: 35 }, (_, i) => ({
    id: "concept-" + i,
    code: "repair_" + i,
    name: "Equipment repair " + i,
    definition: "Maintenance record details.\n".repeat(45),
    synonyms: [],
    table_id: "repairs",
    primary_key_column: "id",
  }));
  await page.route("**/v1/subjects/quality/concepts?**", (r) =>
    r.fulfill({ json: paged(concepts) }),
  );
  for (const resource of ["relations", "concept-relations"]) {
    await page.route("**/v1/subjects/quality/" + resource + "?**", (r) =>
      r.fulfill({ json: paged() }),
    );
  }
  await page.route("**/tables/repairs/relation-columns", (r) => r.fulfill({ json: [] }));
  await open("/subjects/quality/concepts");
  const catalog = page.locator('[data-master-detail-body="list"]');
  await catalog.getByRole("button").first().waitFor();
  const detail = page.locator('[data-master-detail-body="detail"]');
  await page.waitForFunction(() => {
    const box = (selector) => document.querySelector(selector)?.getBoundingClientRect();
    const list = box('[data-master-detail-pane="list"]');
    const detail = box('[data-master-detail-pane="detail"]');
    const bar = box(".concept-view-bar");
    const content = box("[data-section-bounded-content]");
    return (
      bar &&
      list &&
      Math.abs(list.bottom - detail.bottom) <= 1 &&
      Math.abs(list.top - bar.bottom) < 16 &&
      Math.abs(detail.bottom - content.bottom) < 16
    );
  });
  await catalog.evaluate((el) => (el.scrollTop = 100));
  assert.ok((await scrollOf(catalog)) > 0);
  assert.equal(await scrollOf(detail), 0);
  await detail.evaluate((el) => (el.scrollTop = 120));
  assert.ok((await scrollOf(detail)) > 0);
  assert.equal(await scrollOf(page.locator("[data-section-bounded-content]")), 0);
  await page.getByRole("tab", { name: en.ontology.graph }).click();
  const canvas = page.locator(".concept-canvas");
  await canvas.locator(".vue-flow__node").first().waitFor();
  const small = await canvas.boundingBox();
  await page.setViewportSize({ width: 1864, height: 983 });
  await page.waitForFunction((oldHeight) => {
    const graph = document.querySelector(".concept-canvas").getBoundingClientRect();
    const tabs = document.querySelector(".concept-view-bar").getBoundingClientRect();
    const lane = document.querySelector(".section-workspace-content").getBoundingClientRect();
    return (
      graph.height > oldHeight + 150 &&
      Math.abs(graph.top - tabs.bottom) < 16 &&
      Math.abs(graph.bottom - lane.bottom) < 16
    );
  }, small.height);
  check();
});

test("concept and concept relation links open the named object", async (t) => {
  const { page, open, capture, check } = await fixture(t, { width: 1366, height: 768 });
  const concepts = ["Equipment", "Repair", "Line"].map((name) => ({
    id: "concept-" + name.toLowerCase(),
    name,
    code: name.toLowerCase(),
    table_id: "repairs",
    definition: (name + " record details.\n").repeat(20),
    synonyms: [],
    primary_key_column: "id",
  }));
  const relations = Array.from({ length: 12 }, (_, i) => ({
    id: "link " + i,
    subject_id: "quality",
    name: "Line relation " + i,
    from_concept_id: "concept-line",
    to_concept_id: "concept-equipment",
    cardinality: "MANY_TO_ONE",
    definition: "Synthetic relation between line and equipment.",
    table_relation_id: "join-" + i,
  }));
  await page.route("**/v1/subjects/quality/concepts?**", (r) =>
    r.fulfill({ json: paged(concepts) }),
  );
  await page.route("**/v1/subjects/quality/concept-relations?**", (r) =>
    r.fulfill({ json: paged(relations) }),
  );
  await page.route("**/v1/subjects/quality/relations?**", (r) => r.fulfill({ json: paged() }));
  await page.route("**/tables/repairs/relation-columns", (r) => r.fulfill({ json: [] }));
  const catalog = page.locator('[data-master-detail-body="list"]');
  const detail = page.locator('[data-master-detail-body="detail"]');
  const heading = (name) => detail.getByRole("heading", { level: 3, name, exact: true });
  const current = () => catalog.locator('[aria-current="true"]').innerText();

  await open("/subjects/quality/concepts?concept_relation=" + encodeURIComponent("link 11"));
  await heading("Line").waitFor();
  assert.match(await current(), /^Line/);
  const row = detail.locator('[data-concept-relation="link 11"]');
  assert.equal(await row.getAttribute("aria-current"), "true");
  assert.equal(await detail.locator('li[aria-current="true"]').count(), 1);
  await page.waitForFunction(() => {
    const pane = document.querySelector('[data-master-detail-body="detail"]');
    const item = pane?.querySelector('[data-concept-relation="link 11"]');
    if (!pane || !item || pane.scrollTop === 0) return false;
    const box = item.getBoundingClientRect();
    const view = pane.getBoundingClientRect();
    return box.top >= view.top - 1 && box.bottom <= view.bottom + 1;
  });
  await capture("concept-relation-link");

  await open("/subjects/quality/concepts?concept=concept-repair");
  await heading("Repair").waitFor();
  assert.match(await current(), /^Repair/);

  await open("/subjects/quality/concepts?concept=missing&concept_relation=missing");
  await heading("Equipment").waitFor();
  assert.match(await current(), /^Equipment/);
  check();
});

test("compact concepts preserve the filter and keyboard focus when returning from detail", async (t) => {
  const { page, open, check } = await fixture(t, { width: 390, height: 844 });
  const concepts = ["Equipment", "Repair"].map((name) => ({
    id: name,
    name,
    code: name.toLowerCase(),
    table_id: "repairs",
    definition: name,
    synonyms: [],
    primary_key_column: "id",
  }));
  await page.route("**/v1/subjects/quality/concepts?**", (r) =>
    r.fulfill({ json: paged(concepts) }),
  );
  for (const path of ["relations", "concept-relations"])
    await page.route("**/v1/subjects/quality/" + path + "?**", (r) => r.fulfill({ json: paged() }));
  await page.route("**/tables/repairs/relation-columns", (r) => r.fulfill({ json: [] }));
  await open("/subjects/quality/concepts");
  const filter = page.getByPlaceholder(en.ontology.filter);
  await filter.fill("repair");
  const item = page
    .locator("[data-master-detail-body=list]")
    .getByRole("button", { name: /Repair/i });
  await item.press("Enter");
  const back = page.getByRole("button", { name: en.ontology.backToList });
  await page.waitForFunction(
    (label) => document.activeElement?.textContent?.trim() === label,
    en.ontology.backToList,
  );
  await back.press("Enter");
  await item.waitFor();
  assert.equal(await filter.inputValue(), "repair");
  assert.ok(await item.evaluate((el) => el === document.activeElement));
  check();
});

test("API key list recovers locally and cancel leaves the listed key intact", async (t) => {
  const { page, open, check } = await fixture(t, { width: 1366, height: 768 });
  let reads = 0;
  await page.route("**/v1/auth/api-keys", (route) => {
    assert.equal(route.request().method(), "GET");
    return ++reads === 1
      ? route.fulfill({ status: 503, json: {} })
      : route.fulfill({ json: [apiKeys[0]] });
  });
  await open(settingsRoute);
  const error = page.getByRole("status").filter({ hasText: en.common.loadFailed });
  await error.getByRole("button", { name: en.common.refresh }).click();
  const row = page.getByRole("row").filter({ hasText: apiKeys[0].name });
  await row.getByRole("button", { name: en.common.delete }).press("Enter");
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: en.common.cancel })
    .press("Enter");
  await row.waitFor();
  assert.equal(reads, 2);
  assert.equal(await page.getByText(en.common.operationFailed, { exact: true }).count(), 0);
  check();
});

for (const viewport of [
  { width: 1366, height: 768 },
  { width: 390, height: 844, locale: "zh" },
]) {
  for (const resource of ["providers", "models"]) {
    for (const valid of [false, true]) {
      test(`keyboard submit: ${resource}, ${valid ? "valid" : "empty"} at ${viewport.width}px`, async (t) => {
        const { page, open, labels, check } = await fixture(t, viewport);
        const provider = {
          id: "fixture-provider",
          name: "Fixture provider",
          base_url: "https://fixture.example/v1",
          api_key_masked: "",
          enabled: true,
          description: "",
        };
        const isProvider = resource === "providers";
        const writes = [];
        const gate = Promise.withResolvers();
        t.after(() => gate.resolve());
        await page.route(/\/v1\/assistant\/admin\/(providers|models)$/, async (route) => {
          const path = new URL(route.request().url()).pathname;
          if (route.request().method() === "GET")
            return route.fulfill({
              json: path.endsWith("/providers") && !isProvider ? [provider] : [],
            });
          assert.equal(route.request().method(), "POST");
          assert.equal(path, "/v1/assistant/admin/" + resource);
          writes.push(route.request().postDataJSON());
          await gate.promise;
          return route.fulfill({ json: { id: isProvider ? provider.id : "fixture-model" } });
        });
        await open("/settings/assistant/providers");
        const title = isProvider
          ? labels.assistantSettings.addProvider
          : labels.assistantSettings.addModel;
        await page.getByRole("button", { name: title, exact: true }).click();
        const dialog = page.getByRole("dialog", { name: title });
        const label = isProvider
          ? labels.assistantSettings.providerName
          : labels.assistantSettings.modelName;
        const field = dialog.getByRole("textbox", { name: label });
        if (!valid) {
          await field.press("Enter");
          await dialog
            .getByText(labels.common.required.replace("{name}", label), { exact: true })
            .waitFor({ timeout: 3000 });
          assert.equal(await field.evaluate((el) => document.activeElement === el), true);
          assert.deepEqual(writes, []);
        } else {
          await field.fill(isProvider ? provider.name : "sample-model");
          if (isProvider)
            await dialog.getByPlaceholder("https://api.example.com/v1").fill(provider.base_url);
          await Promise.all([
            page.waitForRequest(
              (r) =>
                r.method() === "POST" &&
                new URL(r.url()).pathname === "/v1/assistant/admin/" + resource,
              { timeout: 3000 },
            ),
            field.press("Enter"),
          ]);
          const save = dialog.getByRole("button", { name: labels.common.save, exact: true });
          assert.equal(await save.isDisabled(), true);
          await page.keyboard.press("Enter");
          assert.equal(writes.length, 1);
          gate.resolve();
          await dialog.waitFor({ state: "hidden" });
          assert.deepEqual(writes, [
            isProvider
              ? { name: provider.name, base_url: provider.base_url, description: "", api_key: "" }
              : { provider_id: provider.id, model_name: "sample-model" },
          ]);
        }
        check();
      });
    }
  }
}

test("network settings recover from a failed read and discard the address draft", async (t) => {
  const { page, open, check } = await fixture(t, { width: 390, height: 844 });
  let reads = 0;
  await page.route("**/v1/system/network-access", (route) => {
    assert.equal(route.request().method(), "GET");
    return ++reads === 1
      ? route.fulfill({ status: 503, json: {} })
      : route.fulfill({
          json: {
            public_base_url: "https://service.example",
            access_scope: "LOCAL",
            listen_address: "127.0.0.1",
            listen_port: 8085,
            interfaces: [],
          },
        });
  });
  await open("/settings/network-access");
  await page.getByRole("button", { name: en.common.refresh, exact: true }).click();
  const address = page.getByLabel(en.networkAccess.baseUrl, { exact: true });
  await address.fill("https://draft.example");
  const beforeUnload = await page.evaluate(
    () => !window.dispatchEvent(new Event("beforeunload", { cancelable: true })),
  );
  assert.equal(beforeUnload, true);
  await page.getByRole("button", { name: en.common.discard, exact: true }).click();
  assert.equal(await address.inputValue(), "https://service.example");
  assert.equal(
    await page.evaluate(() =>
      window.dispatchEvent(new Event("beforeunload", { cancelable: true })),
    ),
    true,
  );
  assert.equal(reads, 2);
  check();
});

test("dictionary suggestions belong to the selected file and current instructions", async (t) => {
  const { page, open, check } = await fixture(t, { width: 390, height: 844 });
  const resume = Promise.withResolvers();
  t.after(() => resume.resolve());
  let reads = 0;
  await page.route("**/v1/subjects/quality/semantic-assistant/preview", async (route) => {
    const guidance = route.request().postDataJSON().instructions;
    if (++reads === 1) {
      await resume.promise;
    }
    await route.fulfill({
      json: {
        llm_configured: true,
        unmatched_rows: [
          {
            sheet: "Dictionary",
            row_number: 7,
            table_name: "orders",
            column_name: "amuont",
            reason: "COLUMN_NOT_FOUND",
          },
        ],
        items: [
          {
            type: "column_description",
            target_key: "orders.amount",
            target: {},
            field: "description",
            current_value: "",
            suggested_value: guidance,
            evidence: null,
            question: null,
            status: "ready",
            issues: [],
          },
        ],
      },
    });
  });
  await open("/subjects/quality/dictionary");
  await page
    .getByRole("tab", { name: en.semanticWorkbook.dictionary.aiDictionary, exact: true })
    .click();
  const input = page.getByRole("textbox").last();
  const generate = page.getByRole("button", { name: en.assistant.generate });
  await input.fill("Original wording");
  await Promise.all([page.waitForRequest("**/semantic-assistant/preview"), generate.click()]);
  await input.fill("Updated wording");
  resume.resolve();
  await page.locator(".dictionary-form button[type=submit]:enabled:not(.is-loading)").waitFor();
  assert.equal(
    await page.getByRole("button", { name: en.assistant.apply, exact: true }).count(),
    0,
  );
  await generate.click();
  await page.getByText("Updated wording", { exact: true }).last().waitFor();
  const unmatched = page.getByText(en.assistant.unmatched.reasons.COLUMN_NOT_FOUND, {
    exact: true,
  });
  assert.ok(await unmatched.isVisible());
  assert.equal(await page.getByText("Original wording", { exact: true }).count(), 0);
  await input.fill("Third wording");
  assert.equal(await unmatched.count(), 0);
  assert.equal(
    await page.getByRole("button", { name: en.assistant.apply, exact: true }).count(),
    0,
  );
  const file = page.locator("input[type=file]");
  await file.setInputFiles({ name: "wrong.txt", mimeType: "text/plain", buffer: Buffer.from("x") });
  await page.getByText(en.assistant.invalidDictionary, { exact: true }).waitFor();
  assert.ok(await generate.isDisabled());
  await page.getByRole("button", { name: en.common.remove, exact: true }).click();
  assert.ok(await generate.isEnabled());
  check();
});

test("term search survives reload and Back; a failed filter can be retried in place", async (t) => {
  const f = await fixture(t, { width: 1366, height: 768 });
  let refuse = true;
  await f.page.route("**/v1/subjects/quality/terms?**", (route) => {
    const q = new URL(route.request().url()).searchParams.get("keyword");
    if (q === "inspection" && refuse) {
      refuse = false;
      return route.fulfill({ status: 503, json: { message: "Temporary term read failure" } });
    }
    return route.fulfill({ json: paged(q ? [terms[1]] : terms) });
  });
  await f.open(subjectRoute);
  const input = f.page.getByPlaceholder(en.common.search, { exact: true });
  await input.fill("inspection");
  await input.press("Enter");
  await f.page.waitForURL((u) => u.searchParams.get("term_q") === "inspection");
  await f.page
    .getByRole("status")
    .filter({ hasText: "Temporary term read failure" })
    .getByRole("button")
    .click();
  await f.page.getByText(terms[1].name, { exact: true }).waitFor();
  await f.page.reload();
  await f.page.getByText(terms[1].name, { exact: true }).waitFor();
  assert.equal(await input.inputValue(), "inspection");
  await f.page.goBack();
  await f.page.getByText(terms[0].name, { exact: true }).waitFor();
  assert.equal(await input.inputValue(), "");
  f.check();
});

test("cancel navigation preserves a network draft and discard opens the selected section", async (t) => {
  const { page, open } = await fixture(t, { width: 1366, height: 768 });
  await page.route("**/v1/system/network-access", (route) =>
    route.fulfill({
      json: {
        public_base_url: "https://saved.example",
        access_scope: "LOCAL",
        listen_address: "127.0.0.1",
        listen_port: 8085,
        interfaces: [],
      },
    }),
  );
  await open("/settings/network-access");
  const address = page.getByLabel(en.networkAccess.baseUrl, { exact: true });
  await address.fill("https://draft.example");
  const keys = page.locator('.section-nav a[href$="/api-keys"]').first();
  await keys.click();
  const box = page.getByRole("alertdialog");
  await box.getByRole("button", { name: en.common.cancel, exact: true }).click();
  assert.equal(await address.inputValue(), "https://draft.example");
  await keys.click();
  await box.getByRole("button", { name: en.common.discard, exact: true }).click();
  await page.waitForURL((u) => u.pathname.endsWith("/api-keys"));
});

test("sign-out keeps the session and form draft until discard is confirmed", async (t) => {
  const { page, open } = await fixture(t, { width: 1366, height: 768 });
  await page.route("**/v1/system/network-access", (route) =>
    route.fulfill({
      json: {
        public_base_url: "https://saved.example",
        access_scope: "LOCAL",
        listen_address: "127.0.0.1",
        listen_port: 8085,
        interfaces: [],
      },
    }),
  );
  await open("/settings/network-access");
  const address = page.getByLabel(en.networkAccess.baseUrl, { exact: true });
  await address.fill("https://draft.example");
  async function signOut() {
    await page.getByRole("button", { name: en.layout.header.accountMenu }).click();
    await page.getByRole("menuitem", { name: en.auth.logout }).click();
  }
  await signOut();
  const box = page.getByRole("alertdialog");
  await box.getByRole("button", { name: en.common.cancel, exact: true }).click();
  assert.equal(await address.inputValue(), "https://draft.example");
  assert.ok(await page.evaluate(() => Boolean(localStorage.getItem("access_token"))));
  await signOut();
  await box.getByRole("button", { name: en.common.discard, exact: true }).click();
  await page.waitForURL((u) => u.pathname === "/login");
  assert.equal(await page.evaluate(() => localStorage.getItem("access_token")), null);
});

test("a slow next term page keeps its footer and never edits a previous-page row", async (t) => {
  const { page, open } = await fixture(t, { width: 1366, height: 768 });
  const gate = Promise.withResolvers();
  t.after(gate.resolve);
  await page.route("**/v1/subjects/quality/terms?**", async (route) => {
    const params = new URL(route.request().url()).searchParams;
    const second = params.get("page") === "2";
    if (second) await gate.promise;
    return route.fulfill({
      json: {
        data: second ? terms.slice(10) : terms.slice(0, 10),
        total: terms.length,
        total_pages: 2,
      },
    });
  });
  await open(subjectRoute);
  const footer = page.locator(".data-table-footer"),
    next = footer.locator(".btn-next");
  await next.waitFor();
  const before = await footer.boundingBox();
  await Promise.all([
    page.waitForRequest(
      (r) => r.url().includes("/terms?") && new URL(r.url()).searchParams.get("page") === "2",
    ),
    next.click(),
  ]);
  await page.locator(".section-catalog .ep-table[inert]").waitFor();
  assert.equal((await footer.boundingBox()).y, before.y);
  gate.resolve();
  await page.getByText(terms[10].name, { exact: true }).waitFor();
  assert.equal(await page.locator(".section-catalog .ep-table[inert]").count(), 0);
});

test("a failed term page keeps navigation back to the loaded page", async (t) => {
  const { page, open } = await fixture(t, { width: 1366, height: 768 });
  await page.route("**/v1/subjects/quality/terms?**", (route) => {
    if (new URL(route.request().url()).searchParams.get("page") === "2")
      return route.fulfill({ status: 503, json: { message: "Page unavailable" } });
    return route.fulfill({
      json: { data: terms.slice(0, 10), total: terms.length, total_pages: 2 },
    });
  });
  await open(subjectRoute);
  const footer = page.locator(".data-table-footer");
  await footer.locator(".btn-next").click();
  await page.getByRole("status").filter({ hasText: "Page unavailable" }).waitFor();
  await footer.locator(".btn-prev").click();
  await page.getByText(terms[0].name, { exact: true }).waitFor();
});

test("a failed concept read offers recovery before reporting an empty subject", async (t) => {
  const { page, open, check, capture, labels } = await fixture(t, { width: 1366, height: 768 });
  let failed = true;
  await page.route("**/v1/subjects/quality/concepts?**", (r) => {
    const count = new URL(r.request().url()).searchParams.get("size") === "1";
    return failed && !count ? r.fulfill({ status: 503, json: {} }) : r.fulfill({ json: paged() });
  });
  for (const resource of ["relations", "concept-relations"]) {
    await page.route("**/v1/subjects/quality/" + resource + "?**", (r) =>
      r.fulfill({ json: paged() }),
    );
  }
  await open("/subjects/quality/concepts");
  await page.getByRole("heading", { name: labels.ontology.loadFailed, exact: true }).waitFor();
  assert.equal(await page.getByText(labels.ontology.empty, { exact: true }).count(), 0);
  assert.equal(await page.locator(".ontology-body [aria-busy=true]").count(), 0);
  assert.equal(await page.locator("[data-sonner-toast]").count(), 0);
  await capture("concepts-load-failed");
  failed = false;
  await page.getByRole("button", { name: labels.ontology.retry, exact: true }).click();
  await page.getByText(labels.ontology.empty, { exact: true }).waitFor();
  check();
});

const sameNamedTables = [
  { id: "sales-orders", name: "orders", schema: "sales", datasource_id: "factory" },
  { id: "archive-orders", name: "orders", schema: "archive", datasource_id: "factory" },
  { id: "plants", name: "plants", schema: "sales", datasource_id: "factory" },
];

test("concept mappings name the schema, link to the table and field, and keep unregistered values", async (t) => {
  const { page, open, check, capture } = await fixture(t, { width: 1366, height: 768 });
  const concept = (id, name, table_id, extra = {}) => ({
    id,
    name,
    code: id,
    table_id,
    definition: name + " records.",
    synonyms: [],
    primary_key_column: "id",
    ...extra,
  });
  const concepts = [
    concept("order", "Order", "archive-orders", {
      primary_key_column: "order_id",
      display_column: "legacy_label",
    }),
    concept("ghost", "Ghost", "dropped-table"),
    concept("plant", "Plant", "plants"),
  ];
  await page.route("**/v1/subjects/quality/concepts?**", (r) =>
    r.fulfill({ json: paged(concepts) }),
  );
  await page.route("**/v1/subjects/quality/tables?**", (r) =>
    r.fulfill({ json: paged(sameNamedTables) }),
  );
  for (const resource of ["relations", "concept-relations"])
    await page.route("**/v1/subjects/quality/" + resource + "?**", (r) =>
      r.fulfill({ json: paged() }),
    );
  await page.route("**/tables/archive-orders/relation-columns", (r) =>
    r.fulfill({ json: [{ name: "order_id", primary_key: true }] }),
  );
  let plantColumnsFail = true;
  await page.route("**/tables/plants/relation-columns", (r) =>
    plantColumnsFail
      ? r.fulfill({ status: 503, json: {} })
      : r.fulfill({ json: [{ name: "plant_id", primary_key: true }] }),
  );
  let droppedColumnReads = 0;
  await page.route("**/tables/dropped-table/relation-columns", (r) => {
    droppedColumnReads += 1;
    return r.fulfill({
      status: 400,
      json: { code: "SM003", message: "Table dropped-table does not belong to subject quality" },
    });
  });
  await open("/subjects/quality/concepts");
  const detail = page.locator('[data-master-detail-body="detail"]');
  const catalog = page.locator('[data-master-detail-body="list"]');
  const tableLink = detail.getByRole("link", { name: "archive.orders", exact: true });
  await tableLink.waitFor();
  assert.equal(
    await tableLink.getAttribute("href"),
    "/datasources/factory/tables?table=archive-orders",
  );
  assert.equal(
    await detail.getByRole("link", { name: "order_id", exact: true }).getAttribute("href"),
    "/datasources/factory/tables?table=archive-orders&column=order_id",
  );
  await detail.getByText(en.ontology.missingColumn, { exact: true }).waitFor();
  assert.equal(await detail.getByRole("link", { name: "legacy_label" }).count(), 0);
  await capture("concept-mapping-links");

  await detail.getByRole("button", { name: en.common.edit, exact: true }).first().click();
  const dialog = page.getByRole("dialog");
  await dialog
    .getByText(en.ontology.unlisted.replace("{name}", "legacy_label"), { exact: true })
    .first()
    .waitFor();
  await dialog.getByText("archive.orders", { exact: true }).first().waitFor();
  await capture("concept-mapping-unregistered");
  await dialog.getByLabel(en.ontology.mappedTable, { exact: true }).click();
  await page.getByRole("option", { name: "sales.orders", exact: true }).waitFor();
  await page.getByRole("option", { name: "archive.orders", exact: true }).click();
  await dialog.getByRole("button", { name: en.common.cancel, exact: true }).last().click();
  await dialog.waitFor({ state: "hidden" });

  await catalog.getByRole("button", { name: /Ghost/ }).click();
  await detail.getByRole("heading", { level: 3, name: "Ghost", exact: true }).waitFor();
  await detail.getByText(en.ontology.unlistedTable, { exact: true }).waitFor();
  assert.equal(await detail.getByText("dropped-table").count(), 0);
  assert.equal(await detail.getByRole("link", { name: en.ontology.unlistedTable }).count(), 0);
  await detail.getByRole("button", { name: en.common.edit, exact: true }).first().click();
  await dialog.getByText(en.ontology.unlistedTable, { exact: true }).first().waitFor();
  assert.equal(await dialog.getByText("dropped-table").count(), 0);
  await dialog.getByLabel(en.common.name, { exact: true }).fill("Ghost record");
  await dialog.getByRole("button", { name: en.common.save, exact: true }).click();
  await dialog.getByText(en.ontology.tableUnavailable, { exact: true }).waitFor();
  assert.equal(await dialog.getByText(en.ontology.columnsLoadFailed).count(), 0);
  assert.equal(await page.locator("[data-sonner-toast]").count(), 0);
  assert.equal(droppedColumnReads, 0);
  await dialog.getByRole("button", { name: en.common.cancel, exact: true }).last().click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: en.common.discard, exact: true })
    .click();
  await dialog.waitFor({ state: "hidden" });

  await catalog.getByRole("button", { name: /Plant/ }).click();
  await detail.getByRole("heading", { level: 3, name: "Plant", exact: true }).waitFor();
  await detail.getByRole("button", { name: en.common.edit, exact: true }).first().click();
  const failure = dialog.getByRole("alert").filter({ hasText: en.ontology.columnsLoadFailed });
  await failure.waitFor();
  assert.ok(await dialog.getByRole("button", { name: en.common.save, exact: true }).isDisabled());
  assert.equal(await page.locator("[data-sonner-toast]").count(), 0);
  await capture("concept-columns-failed");
  plantColumnsFail = false;
  await failure.getByRole("button", { name: en.ontology.retry, exact: true }).click();
  await failure.waitFor({ state: "detached" });
  await dialog.getByLabel(en.ontology.primaryKey, { exact: true }).click();
  await page.getByRole("option", { name: "plant_id", exact: true }).waitFor();
  check();
});

test("a failed concept relation read keeps the loaded concepts and retries in place", async (t) => {
  const { page, open, check, capture } = await fixture(t, { width: 1366, height: 768 });
  const plant = {
    id: "plant",
    name: "Plant",
    code: "plant",
    table_id: "plants",
    definition: "Plant records.",
    synonyms: [],
    primary_key_column: "plant_id",
  };
  await page.route("**/v1/subjects/quality/concepts?**", (r) =>
    r.fulfill({ json: paged([plant]) }),
  );
  await page.route("**/v1/subjects/quality/tables?**", (r) =>
    r.fulfill({ json: paged(sameNamedTables) }),
  );
  await page.route("**/v1/subjects/quality/relations?**", (r) => r.fulfill({ json: paged() }));
  let relationsFail = true;
  await page.route("**/v1/subjects/quality/concept-relations?**", (r) =>
    relationsFail ? r.fulfill({ status: 503, json: {} }) : r.fulfill({ json: paged() }),
  );
  await page.route("**/tables/plants/relation-columns", (r) =>
    r.fulfill({ json: [{ name: "plant_id", primary_key: true }] }),
  );
  await open("/subjects/quality/concepts");
  const detail = page.locator('[data-master-detail-body="detail"]');
  const notice = page.getByRole("alert").filter({ hasText: en.ontology.loadFailedHint });
  await notice.waitFor();
  await detail.getByRole("heading", { level: 3, name: "Plant", exact: true }).waitFor();
  await detail.getByRole("link", { name: "sales.plants", exact: true }).waitFor();
  assert.equal(
    await page.getByRole("heading", { name: en.ontology.loadFailed, exact: true }).count(),
    0,
  );
  assert.equal(await page.locator("[data-sonner-toast]").count(), 0);
  await capture("concepts-partial-load-failed");
  relationsFail = false;
  await notice.getByRole("button", { name: en.ontology.retry, exact: true }).click();
  await notice.waitFor({ state: "detached" });
  await detail.getByRole("heading", { level: 3, name: "Plant", exact: true }).waitFor();
  check();
});

test("term relations name the schema and link to the table and field; failed fields can be reloaded", async (t) => {
  const { page, open, check, capture } = await fixture(t, { width: 1366, height: 768 });
  const term = {
    ...terms[0],
    relations: [
      {
        id: "rel-field",
        term_id: terms[0].id,
        entity_type: "FIELD",
        table_id: "sales-orders",
        table_name: "orders",
        schema: "sales",
        field_name: "order_id",
      },
      {
        id: "rel-table",
        term_id: terms[0].id,
        entity_type: "TABLE",
        table_id: "archive-orders",
        table_name: "orders",
        schema: "archive",
      },
    ],
  };
  await page.route("**/v1/subjects/quality/terms?**", (r) => r.fulfill({ json: paged([term]) }));
  await page.route("**/v1/subjects/quality/tables?**", (r) => {
    const keyword = new URL(r.request().url()).searchParams.get("keyword") ?? "";
    const tables = sameNamedTables.slice(0, 2).filter(({ schema }) => schema.includes(keyword));
    return r.fulfill({ json: paged(tables) });
  });
  let columnsFail = true;
  await page.route("**/v1/data-sources/factory/tables/*/columns?**", (r) => {
    const sales = r.request().url().includes("/sales-orders/");
    if (sales && columnsFail) return r.fulfill({ status: 503, json: {} });
    return r.fulfill({ json: paged(sales ? [{ id: "c1", name: "order_id" }] : []) });
  });
  await open(subjectRoute);
  const row = page.getByRole("row").filter({ hasText: term.name });
  const fieldLink = row.getByRole("link", { name: "sales.orders.order_id", exact: true });
  await fieldLink.waitFor();
  assert.equal(
    await fieldLink.getAttribute("href"),
    "/datasources/factory/tables?table=sales-orders&column=order_id",
  );
  await row
    .getByRole("button", { name: `+1 ${en.subject.linkedEntities} ${term.name}`, exact: true })
    .click();
  const tableLink = page.getByRole("link", { name: "archive.orders", exact: true });
  await tableLink.waitFor();
  assert.equal(
    await tableLink.getAttribute("href"),
    "/datasources/factory/tables?table=archive-orders",
  );
  await page
    .locator(".chip-detail-card")
    .getByRole("button", { name: en.subject.addRelation, exact: true })
    .click();
  const dialog = page.getByRole("dialog", { name: en.subject.addRelation });
  for (const schema of ["sales", "archive"])
    await dialog.getByRole("row").filter({ hasText: schema }).click();
  for (const name of ["sales.orders", "archive.orders"])
    await dialog.getByRole("tab", { name: new RegExp("^" + name.replace(".", "\\.")) }).waitFor();
  const failure = dialog.getByRole("alert").filter({ hasText: en.subject.fieldsLoadFailed });
  await failure.waitFor();
  assert.equal(await dialog.getByText(en.subject.noFieldsInTable, { exact: true }).count(), 0);
  await capture("term-fields-failed");
  const search = dialog.getByPlaceholder(en.subject.searchTable, { exact: true });
  await search.fill("archive");
  await search.press("Enter");
  await dialog.getByRole("row").filter({ hasText: "sales" }).waitFor({ state: "detached" });
  columnsFail = false;
  await failure.getByRole("button", { name: en.subject.retryFields, exact: true }).click();
  await dialog.getByRole("checkbox", { name: "order_id", exact: true }).waitFor();
  check();
});

for (const size of [
  { width: 1366, height: 768, locale: "en" },
  { width: 390, height: 844, locale: "zh" },
]) {
  test(`the network form stays usable while its service picker recovers at ${size.width}px`, async (t) => {
    const { page, open, labels, capture, check } = await fixture(t, size);
    let settingReads = 0;
    let serviceReads = 0;
    const pending = Promise.withResolvers();
    t.after(() => pending.resolve());
    await page.route("**/v1/system/network-access", (route) => {
      assert.equal(route.request().method(), "GET");
      settingReads++;
      return route.fulfill({
        json: {
          public_base_url: "https://service.example",
          access_scope: "LOCAL",
          listen_address: "127.0.0.1",
          listen_port: 8085,
          interfaces: [],
        },
      });
    });
    await page.route("**/v1/mcp-services?**", async (route) => {
      if (++serviceReads === 1) {
        await pending.promise;
        return route.fulfill({ status: 503, json: {} });
      }
      return route.fulfill({ json: paged([service]) });
    });
    await open("/settings/network-access");
    const address = page.getByLabel(labels.networkAccess.baseUrl, { exact: true });
    try {
      await address.fill("https://draft.example", { timeout: 3500 });
    } finally {
      pending.resolve();
    }
    const retry = page.getByRole("button", { name: labels.common.refresh, exact: true });
    await retry.waitFor();
    assert.equal(await address.inputValue(), "https://draft.example");
    await capture("network-service-retry");
    await retry.click();
    await page.getByRole("combobox", { name: labels.networkAccess.service }).waitFor();
    assert.equal(
      await page
        .getByRole("button", { name: labels.networkAccess.check, exact: true })
        .isDisabled(),
      true,
    );
    assert.equal(await address.inputValue(), "https://draft.example");
    await page.getByRole("button", { name: labels.common.discard, exact: true }).click();
    assert.equal(
      await page.getByRole("button", { name: labels.networkAccess.check, exact: true }).isEnabled(),
      true,
    );
    assert.equal(settingReads, 1);
    assert.equal(serviceReads, 2);
    check();
  });
}

test("non-administrators are redirected away from network configuration before it is requested", async (t) => {
  const { page, open, check } = await fixture(t, { width: 1366, height: 768 });
  const reads = [];
  await page.route("**/v1/auth/me", (route) =>
    route.fulfill({ json: { id: "viewer", name: "Viewer", role: "USER" } }),
  );
  await page.route("**/v1/system/network-access**", (route) => {
    reads.push(route.request().url());
    return route.abort();
  });
  await open("/settings/network-access");
  await page.waitForURL(new URL("/", origin).href);
  assert.equal(await page.getByLabel(en.networkAccess.baseUrl, { exact: true }).count(), 0);
  assert.deepEqual(reads, []);
  check();
});

for (const viewport of [
  { width: 1366, height: 768 },
  { width: 390, height: 844, locale: "zh" },
]) {
  test(`provider and model forms submit once from the keyboard at ${viewport.width}px`, async (t) => {
    const { page, open, labels, capture, check } = await fixture(t, viewport);
    const provider = {
      id: "fixture-provider",
      name: "Fixture provider",
      base_url: "https://fixture.example/v1",
      api_key_masked: "",
      enabled: true,
      description: "",
    };
    let stored = [];
    const writes = [];
    const gates = { providers: Promise.withResolvers(), models: Promise.withResolvers() };
    t.after(() => {
      gates.providers.resolve();
      gates.models.resolve();
    });
    await page.route(/\/v1\/assistant\/admin\/(providers|models)$/, async (route) => {
      const resource = new URL(route.request().url()).pathname.split("/").at(-1);
      if (route.request().method() === "GET")
        return route.fulfill({ json: resource === "providers" ? stored : [] });
      assert.equal(route.request().method(), "POST");
      writes.push(route.request().postDataJSON());
      await gates[resource].promise;
      if (resource === "providers") stored = [provider];
      return route.fulfill({
        json: { id: resource === "providers" ? provider.id : "fixture-model" },
      });
    });
    await open("/settings/assistant/providers");
    for (const type of ["providers", "models"]) {
      const isProvider = type === "providers";
      const title = isProvider
        ? labels.assistantSettings.addProvider
        : labels.assistantSettings.addModel;
      await page.getByRole("button", { name: title, exact: true }).click();
      const dialog = page.getByRole("dialog", { name: title });
      const field = dialog.getByRole("textbox", {
        name: isProvider
          ? labels.assistantSettings.providerName
          : labels.assistantSettings.modelName,
      });
      await field.press("Enter");
      const label = isProvider
        ? labels.assistantSettings.providerName
        : labels.assistantSettings.modelName;
      await dialog
        .getByText(labels.common.required.replace("{name}", label), { exact: true })
        .waitFor({ timeout: 3000 });
      assert.equal(writes.length, isProvider ? 0 : 1);
      assert.equal(await field.evaluate((el) => el === document.activeElement), true);
      if (shots && !isProvider)
        await page
          .getByText(labels.common.saveSuccess, { exact: true })
          .waitFor({ state: "hidden" });
      await capture(isProvider ? "provider-validation" : "model-validation");
      await field.fill(isProvider ? provider.name : "sample-model");
      if (isProvider)
        await dialog.getByPlaceholder("https://api.example.com/v1").fill(provider.base_url);
      const submitted = page.waitForRequest(
        (request) =>
          request.method() === "POST" &&
          new URL(request.url()).pathname === "/v1/assistant/admin/" + type,
      );
      await field.press("Enter");
      await submitted;
      const save = dialog.getByRole("button", { name: labels.common.save, exact: true });
      assert.equal(await save.isDisabled(), true);
      await save.evaluate((el) => el.click());
      gates[type].resolve();
      await dialog.waitFor({ state: "hidden" });
      assert.equal(writes.length, isProvider ? 1 : 2);
    }
    assert.deepEqual(writes, [
      { name: provider.name, base_url: provider.base_url, description: "", api_key: "" },
      { provider_id: provider.id, model_name: "sample-model" },
    ]);
    check();
  });
}

test("key creation trims the name, resets expiry and removes the once-only value on close", async (t) => {
  const { page, open, check } = await fixture(t, { width: 1366, height: 768 });
  const posts = [];
  await page.route("**/v1/auth/api-keys", (route) => {
    const request = route.request();
    if (request.method() !== "POST") return route.fallback();
    posts.push(request.postDataJSON());
    return route.fulfill({ json: { key: "synthetic-copy-only" } });
  });
  await open(settingsRoute);
  await page.getByText(apiKeys[0].name, { exact: true }).waitFor();
  const create = page.getByRole("button", { name: en.apiKeys.create, exact: true });
  await create.click();
  const dialog = page.getByRole("dialog", { name: en.apiKeys.create, exact: true });
  const field = dialog.getByRole("textbox");
  await field.fill("  ");
  await field.press("Enter");
  await dialog
    .getByText(en.common.required.replace("{name}", en.apiKeys.name), { exact: true })
    .waitFor();
  assert.equal(posts.length, 0);
  assert.equal(await field.evaluate((el) => el === document.activeElement), true);
  await field.fill("  Review  ");
  await dialog.getByRole("combobox").click();
  await page.getByRole("option", { name: en.apiKeys.days30, exact: true }).click();
  await field.press("Enter");
  const result = page.getByRole("dialog", { name: en.apiKeys.createdTitle, exact: true });
  await result.getByRole("button", { name: en.common.copy, exact: true }).waitFor();
  assert.equal(await result.getByRole("textbox").inputValue(), "synthetic-copy-only");
  assert.deepEqual(posts, [{ name: "Review", expires_in_days: 30 }]);
  await result.getByRole("button", { name: en.common.confirm }).click();
  await result.waitFor({ state: "detached" });
  assert.equal(await page.locator("#created-api-key").count(), 0);
  await create.click();
  await dialog.getByRole("combobox").getByText(en.apiKeys.never, { exact: true }).waitFor();
  assert.equal(await field.inputValue(), "");
  await dialog.getByRole("button", { name: en.common.cancel }).click();
  check();
});

test("compact term actions return keyboard focus to the menu trigger on cancel", async (t) => {
  const { page, open, check } = await fixture(t, { width: 1100, height: 768 });
  await open(subjectRoute);
  const row = page.getByRole("row").filter({ has: page.getByText(terms[0].name, { exact: true }) });
  const trigger = row.getByRole("button", { name: en.common.actions, exact: true });
  await trigger.press("Enter");
  await page.getByRole("menuitem", { name: en.common.edit, exact: true }).press("Enter");
  const dialog = page.getByRole("dialog");
  await dialog.getByRole("button", { name: en.common.cancel, exact: true }).click();
  await dialog.waitFor({ state: "detached" });
  await page.waitForFunction((el) => document.activeElement === el, await trigger.elementHandle());
  check();
});

test("a pending network save protects the address draft through a failed request", async (t) => {
  const { page, open, check } = await fixture(t, { width: 1366, height: 768 });
  const release = Promise.withResolvers();
  const started = Promise.withResolvers();
  t.after(() => release.resolve());
  await page.route("**/v1/system/network-access", async (route) => {
    if (route.request().method() === "GET")
      return route.fulfill({
        json: {
          public_base_url: "https://service.example",
          access_scope: "LOCAL",
          listen_address: "127.0.0.1",
          listen_port: 8085,
          interfaces: [],
        },
      });
    started.resolve();
    await release.promise;
    return route.fulfill({ status: 503, json: {} });
  });
  await open("/settings/network-access");
  const address = page.getByLabel(en.networkAccess.baseUrl, { exact: true });
  await address.fill("https://draft.example");
  const discard = page.getByRole("button", { name: en.common.discard, exact: true });
  await page.getByRole("button", { name: en.common.save, exact: true }).click();
  await started.promise;
  assert.equal(await discard.isDisabled(), true);
  release.resolve();
  await page.waitForFunction((el) => !el.disabled, await discard.elementHandle());
  assert.equal(await address.inputValue(), "https://draft.example");
  await discard.click();
  assert.equal(await address.inputValue(), "https://service.example");
  check();
});

test("a disabled fix action cannot open another log row during triage", async (t) => {
  const { page, open, check } = await fixture(t, { width: 1440, height: 900 });
  const gate = Promise.withResolvers();
  t.after(() => gate.resolve());
  const rows = ["RESOLVED", "OPEN"].map((triage_status, i) => ({
    id: "log-" + i,
    service_id: service.id,
    question: "Fixture question " + i,
    answer_summary: "Fixture summary " + i,
    triage_status,
    created_at: timestamp,
    updated_at: timestamp,
  }));
  const path = "/v1" + source + "/qa-logs";
  await page.route("**" + path + "?**", (route) => route.fulfill({ json: paged(rows) }));
  await page.route("**" + path + "/triage", async (route) => {
    await gate.promise;
    return route.fulfill({ status: 503, json: {} });
  });
  await open(source + "/qa-logs");
  const row = (i) => page.getByRole("row").filter({ hasText: rows[i].question });
  await row(0).getByRole("button", { name: en.common.detail, exact: true }).click();
  const detail = page.getByRole("dialog");
  await Promise.all([
    page.waitForRequest("**" + path + "/triage"),
    detail.getByRole("button", { name: en.mcpService.qaLogs.reopen, exact: true }).click(),
  ]);
  await page.keyboard.press("Escape");
  await detail.waitFor({ state: "hidden" });
  const fix = row(1).getByRole("button", {
    name: en.mcpService.qaLogs.fixWithAssistant,
    exact: true,
  });
  assert.ok(await fix.isDisabled());
  const rect = await fix.boundingBox();
  await page.mouse.click(rect.x + rect.width / 2, rect.y + rect.height / 2);
  await page.evaluate(
    () => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve))),
  );
  assert.equal(await detail.isVisible(), false);
  gate.resolve();
  await page.waitForFunction((el) => !el.disabled, await fix.elementHandle());
  check();
});
