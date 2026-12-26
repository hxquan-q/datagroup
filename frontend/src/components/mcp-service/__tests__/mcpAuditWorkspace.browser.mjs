import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.MCP_AUDIT_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const base = "/mcp-services/fixture-audit";
const api = "/v1" + base;
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_AUDIT_CHROMIUM });
});
after(() => browser?.close());

async function open(
  t,
  {
    width,
    height,
    lang = "en",
    count = 25,
    fail = false,
    secondPageErrors = [],
    external = false,
    statsRead,
    rows,
  } = {},
) {
  const context = await browser.newContext({
    viewport: { width, height },
    colorScheme: lang === "zh" ? "dark" : "light",
    hasTouch: width < 768,
    timezoneId: "UTC",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(7500);
  const reads = [];
  const pageErrors = [];
  const refusals = [];
  page.on("pageerror", (error) => pageErrors.push(error.message));
  await page.addInitScript((locale) => {
    localStorage.setItem("access_token", "fixture-token");
    localStorage.setItem("locale", locale);
  }, lang);
  await context.route("**/*", async (interception) => {
    const request = interception.request();
    const url = new URL(request.url());
    const method = request.method();
    if (
      url.origin !== origin.origin ||
      url.pathname.endsWith("/mcp") ||
      !["GET", "HEAD"].includes(method)
    ) {
      refusals.push(method + " " + url.pathname);
      return interception.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return interception.continue();
    if (url.pathname === api + (external ? "/invocation-logs" : "/audit-logs")) {
      const query = Object.fromEntries(url.searchParams);
      reads.push(query);
      const errorStatus = query.page === "2" ? secondPageErrors.shift() : undefined;
      if ((fail && reads.length === 1) || errorStatus) {
        return interception.fulfill({
          status: errorStatus ?? 503,
          json: { message: "Synthetic unavailable audit store" },
        });
      }
      const source =
        rows ??
        Array.from({ length: count }, (_, i) => ({
          id: "fixture-" + (i + 1),
          created_at: "2026-12-08T09:00:00Z",
          tool_name: "fixture_tool_" + (i + 1),
          status: i % 2 ? "ERROR" : "SUCCESS",
          channel: i % 2 ? "WEB_CHAT" : "MCP_HTTP",
          principal_id: "fixture-reader",
          principal_type: "USER",
          duration_ms: 5 + i,
          success: i % 2 === 0,
          caller_name: "Fixture caller",
          method: "tools/call",
          arguments: "{}",
          generated_sql: "SELECT " + (i + 1) + " AS fixture_value",
        }));
      const records = source.filter(
        (x) =>
          (!query.tool_name || x.tool_name.includes(query.tool_name)) &&
          (!query.status || query.status === x.status),
      );
      const index = (Number(query.page) - 1) * 10;
      return interception.fulfill({
        json: { data: records.slice(index, index + 10), total: records.length },
      });
    }
    if (url.pathname === api + "/stats" && statsRead)
      return interception.fulfill(await statsRead());
    const fixtures = {
      "/v1/auth/me": { id: "tester", name: "Tester", role: "ADMIN" },
      "/v1/system/config": {},
      "/v1/assistant/capabilities": { mcp_enabled: false, models: [] },
      "/v1/acls/MCP_SERVICE/fixture-audit": [],
      [api]: {
        id: "fixture-audit",
        name: "Synthetic audit service",
        code: "audit_fixture",
        status: "PUBLISHED",
        active_version_number: 4,
        created_by: "tester",
        endpoint_path: "/audit_fixture/mcp",
      },
      [api + "/diff"]: { has_changes: false },
      [api + "/prompts"]: [],
      [api + "/playground/sessions"]: [],
      [api + "/stats"]: { total_calls: 4, daily_trend: [], tool_distribution: [] },
    };
    return interception.fulfill({ json: fixtures[url.pathname] ?? {} });
  });
  const pathname = base + (external ? "/stats" : "/stats?view=audit");
  await page.goto(new URL(pathname, origin).href);
  await page.getByRole("heading", { name: "Synthetic audit service" }).waitFor();
  t.after(() => {
    assert.deepEqual(pageErrors, []);
    assert.deepEqual(refusals, []);
  });
  return { page, labels: lang === "zh" ? zh.mcpService : en.mcpService, reads };
}

async function filtersAreInBounds(toolbar) {
  assert.equal(await toolbar.evaluate((el) => el.scrollWidth <= el.clientWidth + 1), true);
  const bounds = await toolbar.evaluate((el) => {
    const parent = el.getBoundingClientRect();
    return [...el.querySelectorAll("input, [role='combobox']")].map((item) => {
      const child = item.getBoundingClientRect();
      return { width: child.width, fits: child.left >= parent.left && child.right <= parent.right };
    });
  });
  assert.ok(
    bounds.length >= 4 && bounds.every(({ width, fits }) => width >= 40 && fits),
    JSON.stringify(bounds),
  );
}

for (const [width, height, lang, bounded] of [
  [1440, 900, "en", true],
  [1024, 615, "en", true],
  [1024, 476, "en", false],
  [390, 820, "zh", false],
]) {
  test(`audit filters stay visible and pagination remains reachable at ${width} × ${height}`, async (t) => {
    const { page, labels, reads } = await open(t, { width, height, lang });
    const audit = labels.audit;
    const table = page.locator(".data-table-shell");
    await table.getByText("fixture_tool_1", { exact: true }).waitFor();
    await filtersAreInBounds(table.locator(".data-table-toolbar"));
    if (width === 1440) {
      const overflow = await table
        .locator(".ep-table__body-wrapper .ep-scrollbar__wrap")
        .evaluate((el) => el.scrollWidth - el.clientWidth);
      assert.ok(overflow <= 1, "audit columns fit without horizontal scrolling: " + overflow);
    }
    if (width === 390) {
      assert.equal(await table.locator(".ep-table").count(), 0);
      const records = table.getByRole("list", { name: audit.recordsLabel });
      assert.equal(await records.getByRole("listitem").count(), 10);
      assert.equal(await records.evaluate((el) => el.scrollWidth <= el.clientWidth), true);
    }
    const start = table.getByRole("combobox", { name: audit.from, exact: true });
    const end = table.getByRole("combobox", { name: audit.to, exact: true });
    assert.ok((await start.isVisible()) && (await end.isVisible()));
    await start.click();
    const currentPicker = page.locator(".ep-date-range-picker:visible");
    await currentPicker.waitFor({ state: "visible" });
    const popup = await currentPicker.boundingBox();
    assert.ok(popup && popup.x >= 0 && popup.x + popup.width <= width + 1, JSON.stringify(popup));
    if (width === 390)
      assert.equal(await currentPicker.locator(".ep-date-range-picker__content").count(), 1);
    await page.keyboard.press("Escape");

    const body = table.locator(".data-table-body");
    const footer = table.locator(".data-table-footer");
    const workspace = page.locator(".section-workspace-content");
    if (bounded) {
      const footerBounds = await footer.boundingBox();
      const workspaceBounds = await workspace.boundingBox();
      assert.ok(footerBounds && workspaceBounds);
      assert.ok(
        Math.abs(
          footerBounds.y + footerBounds.height - workspaceBounds.y - workspaceBounds.height,
        ) <= 10,
      );
      const geometry = await body.evaluate((el) => ({
        bounded: el.style.overflow === "auto" || getComputedStyle(el).overflow === "auto",
        last: el.getBoundingClientRect().bottom,
        footer: el.nextElementSibling.getBoundingClientRect().top,
      }));
      assert.ok(geometry.bounded && geometry.last <= geometry.footer);
      assert.equal(
        await workspace.evaluate((el) => el.getAttribute("data-section-bounded-content")),
        "true",
      );
      await body.evaluate((el) => {
        el.scrollTop = el.scrollHeight;
      });
    } else {
      assert.equal(await workspace.evaluate((el) => el.hasAttribute("data-section-scroll")), true);
      await footer.scrollIntoViewIfNeeded();
    }
    await footer.getByRole("listitem").filter({ hasText: /^2$/ }).first().press("Enter");
    await table.getByText("fixture_tool_11", { exact: true }).waitFor();
    assert.equal(reads.at(-1).page, "2");
    if (bounded) assert.equal(await body.evaluate((el) => el.scrollTop), 0);

    const input = table.getByRole("searchbox", { name: audit.tool, exact: true });
    await input.fill("fixture_tool_2");
    await input.press("Enter");
    await table.getByText("fixture_tool_2", { exact: true }).waitFor();
    assert.equal(reads.at(-1).page, "1");
    assert.equal(reads.at(-1).tool_name, "fixture_tool_2");

    const status = table.getByRole("combobox", { name: audit.status, exact: true });
    await status.press("Space");
    await page.getByRole("option", { name: audit.ERROR, exact: true }).click();
    await table.getByText("fixture_tool_2", { exact: true }).waitFor();
    assert.equal(reads.at(-1).status, "ERROR");
    assert.equal(reads.at(-1).tool_name, "fixture_tool_2");

    if (width === 390) {
      await start.fill("2026-12-01 08:00:00");
      await end.fill("2026-12-08 14:00:00");
      await Promise.all([
        page.waitForRequest((request) => {
          const params = new URL(request.url()).searchParams;
          return (
            params.get("from") === "2026-12-01T08:00:00.000Z" &&
            params.get("to") === "2026-12-08T14:00:00.000Z"
          );
        }),
        end.press("Enter"),
      ]);
      await table.getByText("fixture_tool_2", { exact: true }).waitFor();
      assert.equal(reads.at(-1).status, "ERROR");
      assert.equal(reads.at(-1).page, "1");
    }
    await input.fill("does_not_exist");
    await input.press("Enter");
    await table.getByRole("heading", { name: audit.empty, exact: true }).waitFor();
  });
}

for (const [width, height, lang] of [
  [1366, 768, "en"],
  [390, 844, "zh"],
]) {
  test(`an audit record shows its generated SQL from its details at ${width}px`, async (t) => {
    const { page, labels } = await open(t, { width, height, lang });
    const detail = (lang === "zh" ? zh : en).common.detail;
    const table = page.locator(".data-table-shell");
    await table.getByText("fixture_tool_1", { exact: true }).waitFor();
    let details;
    if (width < 768) {
      const summaries = table.locator("summary");
      const names = await summaries.evaluateAll((items) =>
        items.map((item) => item.textContent.replace(/\s+/g, " ").trim()),
      );
      assert.equal(names.length, 10);
      assert.equal(new Set(names).size, 10, JSON.stringify(names));
      assert.match(names[0], new RegExp(`^${detail} fixture_tool_1 2026`));
      await summaries.first().click();
      details = table.locator("details").first();
    } else {
      assert.equal(await table.getByRole("columnheader", { name: detail, exact: true }).count(), 1);
      await table.locator(".ep-table__expand-icon").first().click();
      details = table.locator(".audit-row-details");
    }
    await details.getByRole("button", { name: labels.audit.viewSql }).click();
    const viewer = page.getByRole("dialog").getByRole("textbox", { name: "SQL" });
    assert.equal(await viewer.innerText(), "SELECT 1 AS fixture_value");
  });
}

test("an unauthenticated audit call shows its translated caller type without an empty id", async (t) => {
  for (const lang of ["en", "zh"]) {
    const labels = (lang === "zh" ? zh : en).mcpService;
    const { page } = await open(t, {
      width: 1366,
      height: 768,
      lang,
      rows: [
        {
          id: "fixture-1",
          created_at: "2026-12-08T09:00:00Z",
          tool_name: "fixture_tool_1",
          status: "ERROR",
          channel: "MCP_HTTP",
          principal_id: null,
          principal_type: "UNAUTHENTICATED",
          duration_ms: 5,
          success: false,
          arguments: "{}",
        },
        {
          id: "fixture-2",
          created_at: "2026-12-08T09:00:01Z",
          tool_name: "fixture_tool_2",
          status: "SUCCESS",
          channel: "MCP_HTTP",
          principal_id: "fixture-reader",
          principal_type: "USER_JWT",
          duration_ms: 6,
          success: true,
          arguments: "{}",
        },
      ],
    });
    const table = page.locator(".data-table-shell");
    await table.getByText("fixture_tool_1", { exact: true }).waitFor();
    await table.locator(".ep-table__expand-icon").first().click();
    const details = table.locator(".audit-row-details").first();
    await details.waitFor();
    const caller = details.locator(".info-list-item").filter({ hasText: labels.audit.caller });
    assert.equal(
      (await caller.locator("dd").innerText()).trim(),
      labels.audit.principals.UNAUTHENTICATED,
    );
    assert.ok(!(await caller.innerText()).includes("— ·"));

    await table.locator(".ep-table__expand-icon").nth(1).click();
    const secondDetails = table.locator(".audit-row-details").nth(1);
    await secondDetails.waitFor();
    const secondCaller = secondDetails
      .locator(".info-list-item")
      .filter({ hasText: labels.audit.caller });
    assert.equal(
      (await secondCaller.locator("dd").innerText()).trim(),
      `fixture-reader · ${labels.audit.principals.USER_JWT}`,
    );
  }
});

test("audit load failure is not an empty result, and Enter retry keeps context", async (t) => {
  const { page, labels, reads } = await open(t, {
    width: 390,
    height: 820,
    lang: "zh",
    count: 0,
    fail: true,
  });
  const audit = labels.audit;
  const table = page.locator(".data-table-shell");
  await table.getByRole("heading", { name: audit.loadError, exact: true }).waitFor();
  assert.equal(await table.getByText(audit.noRecords, { exact: true }).count(), 0);
  await table.getByRole("button", { name: audit.retry }).press("Enter");
  await table.getByRole("heading", { name: audit.noRecords, exact: true }).waitFor();
  assert.equal(reads.length, 2);
  assert.equal(await table.evaluate((el) => el.contains(document.activeElement)), true);
  assert.equal(await page.getByText(audit.scopeNote, { exact: true }).isVisible(), true);
});

for (const [width, height] of [
  [1440, 900],
  [1024, 476],
  [390, 820],
]) {
  test(`external invocation log failures stay separate from all-channel audit at ${width} × ${height}`, async (t) => {
    const { page, labels, reads } = await open(t, {
      width,
      height,
      count: 5,
      fail: true,
      external: true,
    });
    const stats = labels.stats;
    const list = page.getByRole("region", { name: stats.logsTitle, exact: true });
    if (process.env.MCP_EXTERNAL_LOG_BASELINE === "1") {
      await list.getByText(stats.emptyLogs, { exact: true }).waitFor();
      assert.equal(reads.length, 1);
      assert.equal(await list.getByRole("button", { name: /retry/i }).count(), 0);
      return;
    }
    await list.getByRole("heading", { name: stats.logLoadError, exact: true }).waitFor();
    assert.equal(await list.getByText(stats.emptyLogs, { exact: true }).count(), 0);
    await list.getByRole("button", { name: stats.retryLogs }).press("Enter");
    await list.getByText("fixture_tool_1", { exact: true }).waitFor();
    assert.equal(reads.length, 2);
    assert.equal(await list.evaluate((el) => el.contains(document.activeElement)), true);
    assert.equal(await page.getByText(stats.scopeNote, { exact: true }).isVisible(), true);
    const search = list.getByRole("searchbox", { name: stats.toolFilterPlaceholder });
    await search.fill("fixture_tool_2");
    await Promise.all([
      page.waitForResponse(
        (response) => new URL(response.url()).searchParams.get("tool_name") === "fixture_tool_2",
      ),
      search.press("Enter"),
    ]);
    await list.getByText("fixture_tool_2", { exact: true }).waitFor();
    assert.equal(reads.at(-1).tool_name, "fixture_tool_2");
    const toolbar = list.locator(".data-table-toolbar");
    assert.equal(await toolbar.evaluate((el) => el.scrollWidth - el.clientWidth), 0);
  });
}

for (const width of [1366, 390]) {
  test(`usage refresh labels the last result until recovery at ${width}px`, async (t) => {
    const responses = [17, 503, 29, 403, 503];
    let attempts = 0;
    const { page, labels, reads } = await open(t, {
      width,
      height: width === 390 ? 844 : 768,
      lang: width === 390 ? "zh" : "en",
      external: true,
      statsRead: () => {
        const value = responses[attempts++];
        if (value === 503 || value === 403) return { status: value, json: {} };
        return {
          json: {
            total_calls: value,
            today_calls: value === 17 ? 4 : 9,
            success_rate: value === 17 ? 94 : 97,
            avg_duration_ms: value === 17 ? 37 : 52,
            daily_trend: [],
            tool_distribution: [],
          },
        };
      },
    });
    const logs = page.getByRole("region", { name: labels.stats.logsTitle, exact: true });
    const record = logs.getByText("fixture_tool_1", { exact: true });
    const refresh = logs.getByRole("button", { name: labels.stats.refresh, exact: true });
    const retry = page.getByRole("button", { name: labels.stats.retryStats, exact: true });
    const stale = page.getByText(labels.stats.staleStats, { exact: true });
    const metrics = page.locator(".metric-value");
    const values = async () =>
      (await metrics.allInnerTexts()).map((text) => text.replace(/\s+/g, ""));
    const previous = [
      "17" + labels.stats.times,
      "4" + labels.stats.times,
      "94%",
      "37" + labels.stats.ms,
    ];
    await record.waitFor();
    await metrics.first().waitFor();
    assert.deepEqual(await values(), previous);
    await refresh.click();
    await stale.waitFor();
    assert.deepEqual(await values(), previous);
    await record.waitFor();
    assert.deepEqual([attempts, reads.length], [2, 2]);
    await retry.click();
    await stale.waitFor({ state: "hidden" });
    assert.deepEqual(await values(), [
      "29" + labels.stats.times,
      "9" + labels.stats.times,
      "97%",
      "52" + labels.stats.ms,
    ]);
    assert.deepEqual([attempts, reads.length], [3, 2]);
    await refresh.click();
    const failed = page.getByText(labels.stats.statsLoadError, { exact: true });
    await failed.waitFor();
    assert.equal(await metrics.count(), 0);
    await Promise.all([
      page.waitForResponse(
        (r) => new URL(r.url()).pathname === api + "/stats" && r.status() === 503,
      ),
      retry.click(),
    ]);
    await failed.waitFor();
    assert.equal(await stale.count(), 0);
    assert.equal(await metrics.count(), 0);
    assert.deepEqual([attempts, reads.length], [5, 3]);
  });
}

for (const width of [1366, 390]) {
  for (const total of [0, 17]) {
    test(`usage statistics recover to ${total} without reloading logs at ${width}px`, async (t) => {
      const pending = Promise.withResolvers();
      t.after(() => pending.resolve());
      let statsReads = 0;
      const { page, labels, reads } = await open(t, {
        width,
        height: width === 390 ? 844 : 768,
        lang: width === 390 ? "zh" : "en",
        external: true,
        statsRead: async () => {
          if (++statsReads === 1) {
            await pending.promise;
            return { status: 503, json: {} };
          }
          return {
            json: {
              total_calls: total,
              today_calls: total,
              success_rate: total ? 100 : 0,
              avg_duration_ms: 0,
              daily_trend: [],
              tool_distribution: [],
            },
          };
        },
      });
      const log = page.getByText("fixture_tool_1", { exact: true });
      const metrics = page.locator(".metric-value");
      const emptyCharts = page.getByText(labels.stats.emptyStats, { exact: true });
      try {
        await log.waitFor();
        assert.equal(await metrics.count(), 0);
        assert.equal(await emptyCharts.count(), 0);
        await page.getByText(labels.directory.loadingUsage, { exact: true }).waitFor();
      } finally {
        pending.resolve();
      }
      const retry = page.getByRole("button", { name: labels.stats.retryStats, exact: true });
      await retry.waitFor();
      assert.equal(await log.isVisible(), true);
      assert.equal(await metrics.count(), 0);
      assert.equal(await emptyCharts.count(), 0);
      assert.deepEqual([statsReads, reads.length], [1, 1]);
      await retry.press("Enter");
      await metrics.first().waitFor();
      assert.equal(
        (await metrics.first().innerText()).replace(/\s/g, ""),
        total + labels.stats.times,
      );
      assert.equal(await log.isVisible(), true);
      assert.deepEqual([statsReads, reads.length], [2, 1]);
    });
  }
}

for (const [width, height, lang] of [
  [1366, 768, "en"],
  [390, 844, "zh"],
]) {
  for (const action of ["back", "retry"]) {
    test(`audit page two 503: ${action} at ${width}px`, async (t) => {
      const { page, labels, reads } = await open(t, {
        width,
        height,
        lang,
        count: 18,
        secondPageErrors: [503],
      });
      const table = page.locator(".data-table-shell");
      const footer = table.locator(".data-table-footer");
      const rows = table.getByText(/^fixture_tool_\d+$/);
      const checkRows = async (start, count) => {
        await table.getByText("fixture_tool_" + start, { exact: true }).waitFor();
        assert.deepEqual(
          await rows.allTextContents(),
          Array.from({ length: count }, (_, i) => "fixture_tool_" + (start + i)),
        );
      };
      await checkRows(1, 10);
      await footer.getByRole("listitem").filter({ hasText: /^2$/ }).press("Enter");
      await table.getByRole("heading", { name: labels.audit.loadError, exact: true }).waitFor();
      assert.equal(await rows.count(), 0);
      assert.deepEqual(
        reads.map((r) => r.page),
        ["1", "2"],
      );
      if (action === "back") {
        const prev = footer.getByRole("button", {
          name: lang === "zh" ? "上一页" : "Go to previous page",
          exact: true,
        });
        assert.equal(await prev.isVisible(), true);
        await prev.press("Enter");
        await checkRows(1, 10);
        assert.deepEqual(
          reads.map((r) => r.page),
          ["1", "2"],
        );
      } else {
        await table.getByRole("button", { name: labels.audit.retry }).press("Enter");
        await checkRows(11, 8);
        assert.deepEqual(
          reads.map((r) => r.page),
          ["1", "2", "2"],
        );
      }
    });
  }
}

test("audit page two cannot recover a forbidden count from a placeholder", async (t) => {
  const { page, labels, reads } = await open(t, {
    width: 1366,
    height: 768,
    count: 18,
    secondPageErrors: [403, 503],
  });
  const table = page.locator(".data-table-shell");
  const footer = table.locator(".data-table-footer");
  await table.getByText("fixture_tool_1", { exact: true }).waitFor();
  await footer.getByRole("listitem").filter({ hasText: /^2$/ }).press("Enter");
  const retry = table.getByRole("button", { name: labels.audit.retry });
  await retry.waitFor();
  assert.equal(await footer.count(), 0);
  await Promise.all([
    page.waitForResponse(
      (r) => new URL(r.url()).pathname === api + "/audit-logs" && r.status() === 503,
    ),
    retry.press("Enter"),
  ]);
  await retry.waitFor();
  assert.equal(await footer.count(), 0);
  assert.deepEqual(
    reads.map((r) => r.page),
    ["1", "2", "2"],
  );
});

for (const [width, lang] of [
  [1366, "en"],
  [390, "zh"],
]) {
  test(`statistics distinguish loading, failure, stale totals and genuine zero at ${width}px`, async (t) => {
    const pending = Promise.withResolvers();
    t.after(() => pending.resolve());
    let attempts = 0;
    const { page, labels, reads } = await open(t, {
      width,
      height: width === 390 ? 844 : 768,
      lang,
      external: true,
      statsRead: async () => {
        attempts++;
        if (attempts === 1) await pending.promise;
        if ([1, 3, 6].includes(attempts)) return { status: 503, json: {} };
        if (attempts === 5) return { status: 403, json: {} };
        const total = attempts === 4 ? 0 : 17;
        return {
          json: {
            total_calls: total,
            today_calls: total,
            success_rate: total ? 100 : 0,
            avg_duration_ms: total ? 12 : 0,
            daily_trend: total
              ? [
                  {
                    date: "2026-12-09",
                    total_calls: total,
                    success_calls: total,
                    failed_calls: 0,
                    success_rate: 100,
                    avg_duration_ms: 12,
                  },
                ]
              : [],
            tool_distribution: total
              ? [
                  {
                    tool_name: "inspect_orders",
                    call_count: total,
                    success_rate: 100,
                    percentage: 100,
                  },
                ]
              : [],
          },
        };
      },
    });
    const logs = page.getByRole("region", { name: labels.stats.logsTitle, exact: true });
    await logs.getByText("fixture_tool_1", { exact: true }).waitFor();
    try {
      assert.equal(await page.locator(".metric-value").count(), 0);
      assert.equal(await page.getByText(labels.stats.emptyStats, { exact: true }).count(), 0);
    } finally {
      pending.resolve();
    }
    const retry = page.getByRole("button", { name: labels.stats.retryStats, exact: true });
    await retry.waitFor();
    assert.equal(await page.locator(".metric-value").count(), 0);
    assert.equal(await page.getByText(labels.stats.emptyStats, { exact: true }).count(), 0);
    if (width === 390) assert.ok((await retry.boundingBox()).height >= 44);
    const readsBefore = reads.length;
    await retry.press("Enter");
    const total = page.locator(".metric-value").first();
    await total.waitFor();
    assert.match(await total.innerText(), /17/);
    const successRate = page.locator(".metric-value").nth(2);
    assert.equal((await successRate.innerText()).trim(), "100%");
    assert.equal(reads.length, readsBefore);
    await logs.getByRole("button", { name: labels.stats.refresh, exact: true }).click();
    await page.getByText(labels.stats.staleStats, { exact: true }).waitFor();
    assert.match(await total.innerText(), /17/);
    await page
      .getByText(labels.stats.scopeNote, { exact: true })
      .evaluate((el) => el.scrollIntoView({ block: "start" }));
    if (process.env.MCP_STATS_SCREENSHOTS)
      await page.screenshot({
        path: process.env.MCP_STATS_SCREENSHOTS + "/usage-" + width + ".png",
        animations: "disabled",
      });
    await retry.press("Enter");
    await retry.waitFor({ state: "hidden" });
    assert.match(await total.innerText(), /^0/);
    assert.equal((await successRate.innerText()).trim(), "—");
    assert.equal(await page.getByText(labels.stats.emptyStats, { exact: true }).count(), 2);
    assert.equal(attempts, 4);
    await logs.getByRole("button", { name: labels.stats.refresh, exact: true }).click();
    await page.getByText(labels.stats.statsLoadError, { exact: true }).waitFor();
    assert.equal(await total.count(), 0);
    assert.equal(await page.getByText(labels.stats.emptyStats, { exact: true }).count(), 0);
    const transientFailure = page.waitForResponse(
      (r) => new URL(r.url()).pathname === api + "/stats" && r.status() === 503,
    );
    await retry.press("Enter");
    await transientFailure;
    await page.getByText(labels.stats.statsLoadError, { exact: true }).waitFor();
    assert.equal(await total.count(), 0);
    await retry.press("Enter");
    await total.waitFor();
    assert.match(await total.innerText(), /17/);
    assert.equal((await successRate.innerText()).trim(), "100%");
    assert.equal(attempts, 7);
  });
}

for (const [width, height, lang] of [
  [1366, 768, "en"],
  [390, 844, "zh"],
]) {
  test(`audit pagination preserves a way back when the next page fails at ${width}px`, async (t) => {
    const { page, labels } = await open(t, { width, height, lang });
    const table = page.locator(".data-table-shell");
    const footer = table.locator(".data-table-footer");
    const record = table.getByText("fixture_tool_1", { exact: true });
    await record.waitFor();
    const pending = Promise.withResolvers();
    t.after(() => pending.resolve());
    await page.route("**" + api + "/audit-logs?**", async (route) => {
      if (new URL(route.request().url()).searchParams.get("page") !== "2") return route.fallback();
      await pending.promise;
      return route.fulfill({ status: 503, json: {} });
    });
    const request = page.waitForRequest(
      (r) =>
        new URL(r.url()).pathname === api + "/audit-logs" &&
        new URL(r.url()).searchParams.get("page") === "2",
    );
    await footer.getByRole("listitem").filter({ hasText: /^2$/ }).press("Enter");
    await request;
    try {
      assert.equal(await record.count(), 0, "Page one rows must not be labelled as page two");
    } finally {
      pending.resolve();
    }
    await table.getByRole("heading", { name: labels.audit.loadError, exact: true }).waitFor();
    assert.equal(await record.count(), 0);
    assert.equal(await footer.isVisible(), true);
    assert.equal(
      await footer.locator(".total-text").innerText(),
      (lang === "zh" ? zh : en).common.total.replace("{total}", "25"),
    );
    if (process.env.AUDIT_PAGER_SHOTS)
      await page.screenshot({
        path: process.env.AUDIT_PAGER_SHOTS + "/audit-" + width + ".png",
        animations: "disabled",
      });
    await footer
      .getByRole("button", { name: lang === "zh" ? "上一页" : "Go to previous page", exact: true })
      .press("Enter");
    await record.waitFor();
    assert.equal(
      await table.getByRole("heading", { name: labels.audit.loadError, exact: true }).count(),
      0,
    );
  });
}

test("audit pagination forgets the previous count when filters or read access change", async (t) => {
  const { page, labels } = await open(t, { width: 1366, height: 768 });
  const table = page.locator(".data-table-shell");
  const footer = table.locator(".data-table-footer");
  const search = table.getByRole("searchbox", { name: labels.audit.tool, exact: true });
  await table.getByText("fixture_tool_1", { exact: true }).waitFor();
  await page.route("**" + api + "/audit-logs?**", (route) => {
    const params = new URL(route.request().url()).searchParams;
    if (params.get("tool_name") === "new scope") return route.fulfill({ status: 503, json: {} });
    if (params.get("page") === "2") return route.fulfill({ status: 403, json: {} });
    return route.fallback();
  });
  await search.fill("new scope");
  await search.press("Enter");
  const failure = table.getByRole("heading", { name: labels.audit.loadError, exact: true });
  await failure.waitFor();
  assert.equal(await footer.count(), 0);
  await table.getByRole("button", { name: labels.audit.clearFilters }).click();
  await table.getByText("fixture_tool_1", { exact: true }).waitFor();
  await footer.getByRole("listitem").filter({ hasText: /^2$/ }).press("Enter");
  await failure.waitFor();
  assert.equal(await footer.count(), 0);
  await page.route("**" + api + "/audit-logs?**", (route) =>
    route.fulfill({ status: 503, json: {} }),
  );
  const nav = page.getByRole("navigation", { name: labels.sectionsLabel });
  await nav.getByRole("link", { name: labels.tab.overview, exact: true }).click();
  await page.waitForURL((url) => url.pathname === base);
  await nav.getByRole("link", { name: labels.tab.usageStats, exact: true }).click();
  await page.waitForURL((url) => url.pathname === base + "/stats");
  assert.equal(new URL(page.url()).searchParams.has("view"), false);
  await page.getByRole("tab", { name: labels.tab.audit, exact: true }).click();
  await page.waitForURL(
    (url) => url.pathname === base + "/stats" && url.searchParams.get("view") === "audit",
  );
  await failure.waitFor();
  assert.equal(await footer.count(), 0);
  assert.equal(await table.getByText("fixture_tool_1", { exact: true }).count(), 0);
});

test("a cached audit filter retains its own count after refresh fails", async (t) => {
  const { page, labels } = await open(t, { width: 1366, height: 768 });
  const table = page.locator(".data-table-shell");
  const search = table.getByRole("searchbox", { name: labels.audit.tool, exact: true });
  await table.getByText("fixture_tool_1", { exact: true }).waitFor();
  await search.fill("fixture_tool_2");
  await search.press("Enter");
  await table.getByText("fixture_tool_20", { exact: true }).waitFor();
  await page.clock.setFixedTime(new Date(Date.now() + 60000));
  await page.route("**" + api + "/audit-logs?**", (route) =>
    new URL(route.request().url()).searchParams.has("tool_name")
      ? route.fallback()
      : route.fulfill({ status: 503, json: {} }),
  );
  await table.getByRole("button", { name: labels.audit.clearFilters }).click();
  await table.getByRole("heading", { name: labels.audit.loadError, exact: true }).waitFor();
  assert.equal(await table.locator(".total-text").innerText(), "Total 25");
  assert.equal(await table.getByText("fixture_tool_20", { exact: true }).count(), 0);
  await search.fill("fixture_tool_2");
  await search.press("Enter");
  await table.getByText("fixture_tool_20", { exact: true }).waitFor();
  await table.getByRole("button", { name: labels.audit.clearFilters }).click();
  await table.getByRole("heading", { name: labels.audit.loadError, exact: true }).waitFor();
  assert.equal(await table.locator(".total-text").innerText(), "Total 25");
});
