import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.MCP_OVERVIEW_ORIGIN);
const beforeChanges = process.env.MCP_OVERVIEW_BEFORE === "1";
const shots = process.env.MCP_OVERVIEW_SHOTS;
const servicePath = "/mcp-services/qa-overview";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_OVERVIEW_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function openOverview(
  t,
  { mobile, status = "PUBLISHED", readError, diffError, wait, servicePatch = {} },
) {
  const context = await browser.newContext({
    viewport: { width: mobile ? 390 : 1440, height: 900 },
    colorScheme: mobile ? "dark" : "light",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(10000);
  const locale = mobile ? zh : en;
  const events = {
    overview: 0,
    scope: 0,
    snapshots: 0,
    subject: 0,
    writes: [],
    protocol: [],
    external: [],
    errors: [],
  };
  page.on("pageerror", (error) => events.errors.push(error.message));
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("access_token", "browser-fixture");
      localStorage.setItem("locale", lang);
    },
    mobile ? "zh" : "en",
  );
  await context.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) {
      events.external.push(url.hostname);
      return route.abort();
    }
    if (url.pathname.endsWith("/mcp")) {
      events.protocol.push(url.pathname);
      return route.abort();
    }
    if (!["GET", "HEAD"].includes(request.method())) {
      events.writes.push(request.method() + " " + url.pathname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const api = "/v1" + servicePath;
    if (url.pathname === api) {
      events.overview++;
      if (wait) await wait;
      if (readError && events.overview === 1)
        return route.fulfill({
          status: readError,
          json: { message: "Synthetic service read failed" },
        });
    }
    if (url.pathname === api + "/diff" && diffError)
      return route.fulfill({ status: 503, json: { message: "Synthetic diff read failed" } });
    if (url.pathname === api + "/data-scope") events.scope++;
    if (url.pathname === api + "/snapshots") events.snapshots++;
    if (url.pathname.startsWith("/v1/subjects/")) {
      events.subject++;
      return route.fulfill({ status: 403, json: { code: "fixture-denied" } });
    }
    const service = {
      id: "qa-overview",
      name: "Fixture manufacturing service",
      code: "fixture_overview",
      status,
      active_version_number: status === "DRAFT" ? null : 4,
      endpoint_path: "/fixture_overview/mcp",
      tool_count: 1,
      ...servicePatch,
    };
    const rows = {
      "/v1/auth/me": { id: "tester", name: "Tester", role: "ADMIN" },
      "/v1/system/config": {},
      [api]: service,
      [api + "/diff"]: {
        has_changes: status === "DRAFT",
        changes: [],
      },
      [api + "/prompts"]: [],
      [api + "/tools"]: { prebuilt: [], custom: [] },
      [api + "/data-scope"]: { items: [], resolved_data_sources: [] },
      [api + "/publish-check"]: { blockers: [], warnings: [] },
      [api + "/stats"]: {
        total_calls: 0,
        today_calls: 0,
        success_rate: 100,
        avg_duration_ms: 0,
        daily_trend: [],
        tool_distribution: [],
      },
      [api + "/invocation-logs"]: { data: [], total: 0, total_pages: 0 },
      [api + "/access"]: {
        access_key: "fixture-key",
        ip_allowlist: [],
        call_timeout_seconds: null,
      },
      [api + "/snapshots"]: service.active_version_number
        ? [
            {
              id: "fixture-history",
              version_number: 4,
              release_note: "Fixture release note",
              created_at: "2026-12-07T00:00:00Z",
            },
          ]
        : [],
    };
    return route.fulfill({ json: rows[url.pathname] ?? {} });
  });
  await page.goto(new URL(servicePath + "?q=manufacturing&page=3", origin).href);
  return { page, locale, events };
}

function noWrites(events) {
  assert.deepEqual(events.writes, []);
  assert.deepEqual(events.protocol, []);
  assert.deepEqual(events.external, []);
  assert.deepEqual(events.errors, []);
}

for (const mobile of [false, true]) {
  const width = mobile ? 390 : 1440;
  for (const status of ["DRAFT", "PUBLISHED", "DISABLED"]) {
    test("overview purpose for " + status + " at " + width, async (t) => {
      const { page, locale, events } = await openOverview(t, { mobile, status });
      const mcp = locale.mcpService;
      await page.getByRole("heading", { name: "Fixture manufacturing service" }).waitFor();
      const oldLink = page.getByRole("link", {
        name: status === "DRAFT" ? mcp.release.firstRelease : mcp.noDraftChanges,
        exact: true,
      });
      if (beforeChanges) {
        await oldLink.waitFor();
        assert.equal(await oldLink.getAttribute("href"), servicePath + "/version");
        assert.equal(
          await page.getByRole("heading", { name: mobile ? "下一步" : "Next step" }).count(),
          0,
        );
      } else if (status === "PUBLISHED") {
        const runtime = page.getByRole("region", { name: mcp.runtime.title });
        const connect = runtime.getByRole("link", { name: mcp.tab.connect, exact: true });
        await connect.waitFor();
        assert.equal(await page.getByRole("region", { name: mcp.overviewGuide.title }).count(), 0);
        assert.equal(
          await connect.getAttribute("href"),
          servicePath + "/connect?q=manufacturing&page=3",
        );
        if (shots)
          await page.screenshot({
            path: path.join(shots, "mcp-overview-after-published-" + width + ".png"),
          });
        await connect.press("Enter");
        await page.waitForURL((url) => url.pathname === servicePath + "/connect");
        await page.getByRole("heading", { name: mcp.connect.keyStep, exact: true }).waitFor();
        assert.equal(events.scope, 0);
        assert.equal(events.snapshots, 0);
      } else {
        const labels = mcp.overviewGuide;
        const guide = page.getByRole("region", { name: labels.title });
        const linkName = status === "DRAFT" ? labels.check : labels.history;
        const primary = guide.getByRole("link", { name: linkName, exact: true });
        await primary.waitFor();
        assert.equal(await guide.getByRole("button").count(), 0);
        assert.equal(
          await guide.getByRole("link").first().getAttribute("href"),
          await primary.getAttribute("href"),
        );
        if (mobile) {
          const rect = await primary.boundingBox();
          assert.ok(rect.y + rect.height < 660 && rect.height >= 40);
        }
        const links = await guide.getByRole("link").all();
        assert.equal(links.length, status === "DRAFT" ? 1 : 2);
        for (const link of links)
          assert.match(await link.getAttribute("href"), /q=manufacturing&page=3/);
        assert.equal(events.scope, 0);
        assert.equal(events.snapshots, 0);
        assert.equal(events.subject, 0);
        if (shots)
          await page.screenshot({
            path: path.join(
              shots,
              "mcp-overview-after-" + status.toLowerCase() + "-" + width + ".png",
            ),
          });
        await primary.press("Enter");
        const target = status === "DRAFT" ? mcp.release.checkTitle : mcp.release.historyTitle;
        await page.getByRole("heading", { name: target, exact: true }).waitFor();
        await page.waitForFunction(
          (name) => document.activeElement?.textContent.trim() === name,
          target,
        );
        await page.waitForFunction(() => location.pathname.endsWith("/version"));
        assert.equal(new URL(page.url()).searchParams.get("page"), "3");
      }
      if (beforeChanges && shots)
        await page.screenshot({
          path: path.join(
            shots,
            "mcp-overview-before-" + status.toLowerCase() + "-" + width + ".png",
          ),
        });
      noWrites(events);
    });
  }

  test("overview does not infer state from a failed detail read at " + width, async (t) => {
    const { page, locale, events } = await openOverview(t, { mobile, readError: 503 });
    const mcp = locale.mcpService;
    await page.getByRole("heading", { name: "qa-overview", exact: true }).waitFor();
    if (beforeChanges) {
      await page.getByText("Synthetic service read failed", { exact: true }).waitFor();
      assert.ok((await page.getByText(mcp.notPublished, { exact: true }).count()) > 0);
    } else {
      const retry = page.getByRole("button", { name: mcp.accessConfig.retryDetails });
      await retry.waitFor();
      const nav = page.getByRole("navigation", { name: mcp.sectionsLabel });
      assert.equal(await nav.count(), 0);
      await retry.press("Enter");
      await page.getByRole("region", { name: mcp.runtime.title }).waitFor();
      await nav.waitFor();
      if (!mobile) assert.equal(await nav.getByRole("link").count(), 11);
      assert.equal(events.overview, 2);
      assert.equal(new URL(page.url()).search, "?q=manufacturing&page=3");
    }
    assert.equal(events.scope + events.snapshots + events.subject, 0);
    noWrites(events);
  });
}

if (!beforeChanges) {
  for (const mobile of [false, true]) {
    const width = mobile ? 390 : 1440;
    test("overview waits for service confirmation at " + width, async (t) => {
      let finishRead;
      const wait = new Promise((resolve) => {
        finishRead = resolve;
      });
      t.after(finishRead);
      const { page, locale, events } = await openOverview(t, { mobile, wait });
      const { overviewGuide: labels, runtime, tab } = locale.mcpService;
      const guide = page.getByRole("region", { name: labels.title });
      await page
        .getByRole("status", { name: locale.mcpService.accessConfig.loadingDetails })
        .waitFor();
      assert.equal(
        await page.getByRole("navigation", { name: locale.mcpService.sectionsLabel }).count(),
        0,
      );
      assert.equal(await page.getByRole("region", { name: runtime.title }).count(), 0);
      finishRead();
      await page
        .getByRole("region", { name: runtime.title })
        .getByRole("link", { name: tab.connect, exact: true })
        .waitFor();
      assert.equal(await guide.count(), 0);
      assert.equal(events.overview, 1);
      assert.equal(events.scope + events.snapshots + events.subject, 0);
      noWrites(events);
    });

    test("an unavailable diff is not a known clean draft at " + width, async (t) => {
      const { page, locale, events } = await openOverview(t, {
        mobile,
        status: "DISABLED",
        diffError: true,
      });
      const labels = locale.mcpService.overviewGuide;
      const guide = page.getByRole("region", { name: labels.title });
      await guide.getByText(labels.diffUnknown, { exact: true }).waitFor();
      assert.equal(
        await guide
          .getByRole("link")
          .first()
          .textContent()
          .then((text) => text.trim()),
        labels.history,
      );
      assert.equal(events.scope + events.snapshots + events.subject, 0);
      noWrites(events);
    });

    test(
      "a published status is offered as live without a version number at " + width,
      async (t) => {
        const { page, locale, events } = await openOverview(t, {
          mobile,
          servicePatch: { active_version_number: null },
        });
        const mcp = locale.mcpService;
        const runtime = page.getByRole("region", { name: mcp.runtime.title });
        const connect = runtime.getByRole("link", { name: mcp.tab.connect, exact: true });
        await connect.waitFor();
        assert.equal(await page.getByRole("region", { name: mcp.overviewGuide.title }).count(), 0);
        assert.equal(events.scope + events.snapshots + events.subject, 0);
        noWrites(events);
      },
    );

    test("a denied overview cannot disclose details or release evidence at " + width, async (t) => {
      const { page, locale, events } = await openOverview(t, { mobile, readError: 403 });
      const mcp = locale.mcpService;
      await page.getByText(mcp.accessConfig.inaccessible, { exact: true }).waitFor();
      const back = page.getByRole("link", { name: mcp.accessConfig.backToServices });
      assert.equal(await back.getAttribute("href"), "/mcp-services?q=manufacturing&page=3");
      assert.equal(await page.getByRole("navigation", { name: mcp.sectionsLabel }).count(), 0);
      assert.equal(
        await page.getByRole("button", { name: mcp.accessConfig.retryDetails }).count(),
        0,
      );
      assert.equal(await page.getByRole("heading", { name: mcp.serviceInfo }).count(), 0);
      assert.equal(await page.getByRole("region", { name: mcp.runtime.title }).count(), 0);
      assert.equal(
        await page.getByRole("button", { name: mcp.accessConfig.copyEndpoint }).count(),
        0,
      );
      assert.equal(await page.getByText("Fixture release note", { exact: true }).count(), 0);
      assert.equal(events.scope + events.snapshots + events.subject, 0);
      noWrites(events);
    });
  }
}
