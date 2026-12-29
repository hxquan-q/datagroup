// Start Datagroup on loopback; node --test src/components/subject/__tests__/metricWorkbench.browser.mjs.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";
import { assertJoinPlan, joinPlan } from "./metricJoinFixture.mjs";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.DG_METRIC_URL);
const shots = process.env.DG_METRIC_SHOTS;
const first = {
  id: "fpy",
  subject_id: "quality",
  code: "first_pass_yield",
  name: "First pass yield",
  aliases: ["FPY", "First time yield"],
  description: "Good units divided by total units.",
  fact_schema: "mfg",
  fact_table_name: "units",
  time_field: "captured_at",
  time_zone: "Asia/Shanghai",
  allowed_dimensions: ["production_line", "long_custom_legacy_dimension_description"],
  dimension_mappings: [
    {
      name: "production_line",
      schema: "mfg",
      table_name: "line",
      column: "code",
      description: "Factory line code",
    },
  ],
  numerator_expression: "SUM(passed)",
  denominator_expression: "COUNT(*)",
};
const second = {
  ...first,
  id: "rework",
  name: "Rework rate",
  code: "rework_rate",
  description: "Worked again.",
  fact_schema: null,
  fact_table_name: null,
  time_field: null,
  grain: null,
  allowed_dimensions: [],
  dimension_mappings: [],
};
const results = (data) => ({ data, total: data.length, total_pages: 1 });
const dbtItem = (id, kind, name, status, changes) => ({
  id,
  kind,
  name,
  status,
  existing_id: status === "UPDATE" ? id : null,
  existing_revision: status === "UPDATE" ? 3 : null,
  bindings: [],
  issues: [],
  changes,
});
const dbtPreview = {
  token: "fixture-preview",
  items: [
    dbtItem("metric:first_pass_yield", "METRIC", "First pass yield", "UPDATE", [
      { field: "time_field", before: "inspected_at", after: "checked_at" },
      { field: "description", before: "Passed without rework.", after: null },
    ]),
    dbtItem("metric:scrap", "METRIC", "Scrap", "NEW", []),
    dbtItem("relation:units:line:line", "RELATION", "units → line (line)", "UPDATE", []),
  ],
};
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.DG_METRIC_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());
async function fixture(
  t,
  {
    mobile = false,
    width = mobile ? 390 : 1440,
    height = mobile ? 844 : 900,
    extra = "",
    issueInitiallyFails = false,
    plan = { join_paths: [], join_rejections: [] },
    count = 2,
    dimensions = false,
  } = {},
) {
  const context = await browser.newContext({
    viewport: { width, height },
    reducedMotion: "reduce",
    colorScheme: mobile ? "dark" : "light",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const hits = [];
  const errors = [];
  const writes = [];
  const large = {
    ...first,
    allowed_dimensions: Array.from(
      { length: 32 },
      (_, i) => "Dimension " + String(i + 1).padStart(2, "0"),
    ),
  };
  const rows = [
    dimensions ? large : first,
    second,
    ...Array.from({ length: Math.max(0, count - 2) }, (_, i) => ({
      ...first,
      id: "sample-" + (i + 3),
      code: "sample_" + (i + 3),
      name: "Synthetic metric " + String(i + 3).padStart(2, "0"),
    })),
  ].slice(0, count);
  let fail = issueInitiallyFails;
  const locale = mobile ? zh : en;
  await page.addInitScript(
    (language) => {
      localStorage.setItem("locale", language);
      localStorage.setItem("access_token", "fixture-only");
    },
    mobile ? "zh" : "en",
  );
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const json = (data) => route.fulfill({ json: data });
    hits.push(url.pathname + url.search);
    if (url.pathname === "/v1/subjects/quality/metrics/dbt-import/preview") {
      return json(dbtPreview);
    }
    if (!["GET", "HEAD"].includes(request.method())) {
      writes.push([request.method(), url.pathname]);
      return route.fulfill({ status: 405, json: {} });
    }
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester", role: "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/subjects/quality":
        return json({
          id: "quality",
          name: "Quality engineering",
          data_source_id: "shop",
          data_source_name: "Factory",
        });
      case "/v1/subjects/quality/tables":
      case "/v1/subjects/quality/terms":
      case "/v1/subjects/quality/validation-cases":
      case "/v1/mcp-services":
        return json(results([]));
      case "/v1/subjects/quality/metrics": {
        const kw = url.searchParams.get("keyword");
        await new Promise((resolve) => setTimeout(resolve, 180));
        const page = Number(url.searchParams.get("page")) || 1;
        const size = Number(url.searchParams.get("size")) || 20;
        const found = rows.filter(
          (metric) => !kw || metric.name.toLowerCase().includes(kw.toLowerCase()),
        );
        return json({
          data: found.slice((page - 1) * size, page * size),
          total: found.length,
          total_pages: Math.ceil(found.length / size),
        });
      }
      case "/v1/metrics/fpy":
        return json(dimensions ? large : first);
      case "/v1/metrics/rework":
        await new Promise((resolve) => setTimeout(resolve, 500));
        return json(second);
      case "/v1/metrics/deleted":
        return route.fulfill({ status: 404, json: {} });
      case "/v1/metrics/unrelated":
        return json({ ...first, id: "unrelated", subject_id: "other", name: "Foreign object" });
      case "/v1/metrics/fpy/join-plan":
        return json(plan);
      case "/v1/metrics/rework/join-plan":
        return json({ join_paths: [], join_rejections: [] });
      case "/v1/subjects/quality/publish-check":
        if (fail) {
          fail = false;
          return route.fulfill({ status: 503, json: {} });
        }
        return json({
          blockers: [
            {
              resource_id: "fpy",
              code: "METRIC_COLUMN_MISSING",
              message: "Column line.station_code is missing.",
            },
          ],
          warnings: [],
        });
      default: {
        const sample = rows.find((row) => url.pathname === "/v1/metrics/" + row.id);
        return json(sample ?? {});
      }
    }
  });
  await page.goto(new URL("/subjects/quality/metrics" + extra, origin).href, {
    waitUntil: "domcontentloaded",
  });
  await page.locator("[data-master-detail-workspace]").waitFor();
  return { page, errors, hits, locale, writes };
}

test("metric planning keeps ordered steps and competing routes separate across selections", async (t) => {
  const { page, locale, errors } = await fixture(t, { width: 1366, height: 768, plan: joinPlan });
  const open = page.getByRole("button", { name: locale.metric.joinPlan });
  await open.click();
  const dialog = page.getByRole("dialog");
  await assertJoinPlan(dialog);
  await page.keyboard.press("Escape");
  await dialog.waitFor({ state: "hidden" });
  await page.emulateMedia({ colorScheme: "dark" });
  await page.setViewportSize({ width: 1024, height: 768 });
  await page.locator("html.dark").waitFor();
  await page.route(
    "**/metrics/fpy/join-plan",
    (route) => route.fulfill({ status: 503, json: {} }),
    { times: 1 },
  );
  await open.click();
  await dialog.getByText(locale.common.loadFailed, { exact: true }).waitFor();
  assert.equal(await dialog.locator("[data-join-path]").count(), 0);
  await dialog.getByRole("button", { name: locale.subjectWorkspace.metrics.retry }).click();
  await assertJoinPlan(dialog);
  await page.keyboard.press("Escape");
  await dialog.waitFor({ state: "hidden" });
  await page.getByRole("button", { name: /Rework rate/ }).click();
  await page.getByRole("heading", { name: second.name }).waitFor();
  await open.click();
  await dialog.getByText(locale.metric.joinNone).waitFor();
  assert.equal(await dialog.locator("[data-join-path]").count(), 0);
  assert.deepEqual(errors, []);
});

test("desktop: a metric's actual dimension mappings and scoped publish evidence are distinct", async (t) => {
  const { page, errors, locale } = await fixture(t, { issueInitiallyFails: true });
  const labels = locale.subjectWorkspace.metrics;
  await page.getByRole("heading", { name: first.name }).waitFor();
  await page.getByText("mfg.line.code", { exact: true }).waitFor();
  const mapping = page.locator(".metric-definition-body");
  await mapping.getByText(locale.metric.timeZone, { exact: true }).waitFor();
  await mapping.getByText(first.time_zone, { exact: true }).waitFor();
  await mapping.getByText(first.time_field, { exact: true }).waitFor();
  await mapping
    .getByText(first.aliases.join(locale.common.listSeparator), { exact: true })
    .waitFor();
  await page.getByText(labels.unmappedDimension).waitFor();
  assert.ok(await page.getByRole("button", { name: labels.moreActions }).isVisible());
  await page.getByRole("button", { name: locale.metric.joinPlan }).click();
  await page.getByRole("dialog").waitFor();
  await page.keyboard.press("Escape");
  await page.getByRole("dialog").waitFor({ state: "hidden" });
  if (shots) await page.screenshot({ path: path.join(shots, "metric-definition-desktop.png") });
  const header = page.locator("[data-master-detail-pane='detail'] [data-master-detail-header]");
  const definitionTab = header.getByRole("tab", { name: labels.definitionView });
  const evidenceTab = header.getByRole("tab", { name: labels.evidenceView });
  await definitionTab.focus();
  await page.keyboard.press("ArrowRight");
  await page.getByText(locale.mcpService.release.checkFailed).waitFor();
  assert.equal(await evidenceTab.getAttribute("aria-selected"), "true");
  assert.equal(
    await evidenceTab.getAttribute("aria-controls"),
    await page.getByRole("tabpanel").getAttribute("id"),
  );
  await page.getByRole("button", { name: labels.retry }).click();
  await page.getByText("Column line.station_code is missing.", { exact: true }).waitFor();
  if (shots) await page.screenshot({ path: path.join(shots, "metric-evidence-desktop.png") });
  await page.getByRole("tab", { name: labels.definitionView }).click();
  await page.getByRole("button", { name: /Rework rate/ }).click();
  await page.getByRole("status", { name: labels.loadingDetail }).waitFor();
  assert.equal(
    await page.getByRole("button", { name: locale.common.edit, exact: true }).count(),
    0,
  );
  await page.getByRole("heading", { name: second.name }).waitFor();
  const listFooter = page.locator("[data-master-detail-pane='list'] [data-master-detail-footer]");
  await listFooter.getByRole("button", { name: labels.dbtImport }).click();
  const importDialog = page.getByRole("dialog", { name: locale.dbtImport.title });
  await importDialog.waitFor();
  await importDialog.getByRole("textbox").fill("metrics: []");
  await importDialog.getByRole("button", { name: locale.dbtImport.preview, exact: true }).click();
  const changes = importDialog.getByRole("list", { name: locale.dbtImport.changes });
  await changes.waitFor();
  assert.deepEqual(
    (await changes.getByRole("listitem").allInnerTexts()).map((text) => text.replace(/\s+/g, " ")),
    [
      `${locale.metric.timeField}: inspected_at → checked_at`,
      `${locale.common.description}: Passed without rework. → ${locale.dbtImport.emptyValue}`,
    ],
  );
  await importDialog.getByText(locale.dbtImport.noChanges, { exact: true }).waitFor();
  if (shots) await page.screenshot({ path: path.join(shots, "dbt-import-changes-desktop.png") });
  await page.keyboard.press("Escape");
  await importDialog.waitFor({ state: "hidden" });
  assert.deepEqual(errors, []);
});

test("mobile: search stays in the list, detail opens intentionally, and Back restores the selected row", async (t) => {
  const { page, hits, errors, locale, writes } = await fixture(t, { mobile: true });
  const labels = locale.subjectWorkspace.metrics;
  const list = page.getByRole("region", { name: labels.listLabel, exact: true });
  await list.getByRole("button", { name: /First pass yield/ }).waitFor();
  assert.equal(
    await page.getByRole("region", { name: labels.detailLabel, exact: true }).count(),
    0,
  );
  const input = page.getByRole("searchbox", { name: locale.metric.searchPlaceholder, exact: true });
  await input.fill("NoSuchMetric");
  await input.press("Enter");
  await page.getByText(locale.subjectWorkspace.noMatches, { exact: true }).waitFor();
  await input.fill("rew");
  await input.press("Enter");
  const choice = list.getByRole("button", { name: /Rework rate/ });
  await choice.waitFor();
  assert.ok(hits.some((hit) => hit.includes("keyword=rew")));
  assert.equal(new URL(page.url()).searchParams.get("metric"), null);
  await choice.press("Enter");
  await page.getByRole("heading", { name: second.name }).waitFor();
  assert.equal(new URL(page.url()).searchParams.get("metric"), "rework");
  assert.equal(await list.count(), 0);
  const back = page.getByRole("button", { name: labels.backToList });
  assert.ok(await back.evaluate((el) => el === document.activeElement));
  const panel = page.getByRole("region", { name: labels.detailLabel, exact: true });
  const footer = page.locator("[data-master-detail-pane='detail'] [data-master-detail-footer]");
  const panelRect = await panel.boundingBox();
  const footerRect = await footer.boundingBox();
  assert.ok(panelRect.y + panelRect.height <= footerRect.y + 1);
  assert.ok(footerRect.y + footerRect.height <= 844);
  if (shots) await page.screenshot({ path: path.join(shots, "metric-definition-mobile.png") });

  await back.press("Enter");
  await choice.waitFor();
  assert.equal(new URL(page.url()).searchParams.get("metric"), null);
  assert.equal(await input.inputValue(), "rew");
  await page.waitForFunction(
    (node) => node === document.activeElement,
    await choice.elementHandle(),
  );
  await choice.press("Enter");
  await page.getByRole("heading", { name: second.name }).waitFor();
  await page.goBack();
  await choice.waitFor();
  assert.equal(await input.inputValue(), "rew");
  assert.equal(await page.locator("html").evaluate((el) => el.classList.contains("dark")), true);
  assert.equal(await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth), true);
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

test("deleted and cross-subject deep links do not expose actions or show foreign data", async (t) => {
  for (const id of ["unrelated", "deleted"]) {
    const { page, locale } = await fixture(t, { extra: "?metric=" + id });
    await page.getByText(locale.subjectWorkspace.metrics.notFound, { exact: true }).waitFor();
    assert.equal(await page.getByRole("heading", { name: "Foreign object" }).count(), 0);
    assert.equal(await page.getByRole("button", { name: locale.common.edit }).count(), 0);
  }
});

async function measurePanes(page) {
  return await page.evaluate(() => {
    const roots = ["list", "detail"].map((name) => {
      const pane = document.querySelector(`[data-master-detail-pane="${name}"]`);
      const body = pane.querySelector("[data-master-detail-body]");
      const footer = pane.querySelector("[data-master-detail-footer]");
      return {
        visible: Boolean(pane.getClientRects().length),
        bodyTop: Math.round(body.getBoundingClientRect().top),
        bodyBottom: Math.round(body.getBoundingClientRect().bottom),
        footerTop: footer ? Math.round(footer.getBoundingClientRect().top) : null,
        footerBottom: footer ? Math.round(footer.getBoundingClientRect().bottom) : null,
        scrollRange: body.scrollHeight - body.clientHeight,
        scrollTop: body.scrollTop,
      };
    });
    const main = document.querySelector(".app-main");
    const section = document.querySelector("[data-section-bounded-content]");
    return {
      roots,
      mainRange: main.scrollHeight - main.clientHeight,
      sectionRange: section.scrollHeight - section.clientHeight,
      widthOverflow: main.scrollWidth - main.clientWidth,
    };
  });
}

for (const dims of [
  { width: 1440, height: 900 },
  { width: 1024, height: 780 },
  { width: 1440, height: 565 },
  { width: 390, height: 844, mobile: true },
]) {
  test(`bounded metric list, definition, and detail tabs at ${dims.width}×${dims.height}`, async (t) => {
    const marks = [];
    for (const count of [0, 5, 35]) {
      const { page, locale, errors, writes } = await fixture(t, {
        ...dims,
        count,
        dimensions: count === 35,
      });
      const labels = locale.subjectWorkspace.metrics;
      const list = page.getByRole("region", { name: labels.listLabel, exact: true });
      const detail = page.getByRole("region", { name: labels.detailLabel, exact: true });
      const listFooter = page.locator(
        "[data-master-detail-pane='list'] [data-master-detail-footer]",
      );
      await listFooter.getByRole("button", { name: locale.metric.createButton }).waitFor();
      if (count === 0) {
        await list.getByText(locale.metric.emptyList, { exact: true }).waitFor();
        assert.equal(await page.getByRole("tab").count(), 0);
      } else {
        await list.getByRole("button", { name: /First pass yield/ }).waitFor();
        if (!dims.mobile) await page.getByRole("heading", { name: first.name }).waitFor();
      }
      const initial = await measurePanes(page);
      marks.push(initial);
      assert.equal(initial.mainRange, 0);
      assert.equal(initial.sectionRange, 0);
      assert.equal(initial.widthOverflow, 0);
      const [listBox, detailBox] = initial.roots;
      assert.ok(listBox.visible);
      assert.equal(detailBox.visible, !dims.mobile);
      assert.ok(listBox.bodyBottom <= listBox.footerTop + 1);
      assert.ok(listBox.footerBottom <= dims.height);
      if (count <= 5) {
        if (count === 0 || dims.height >= 700) assert.equal(listBox.scrollRange, 0);
        else if (listBox.scrollRange > 0) {
          const last = await list
            .getByRole("button", { name: /Synthetic metric 05/ })
            .boundingBox();
          assert.ok(
            last.y + last.height > listBox.bodyBottom,
            "short windows scroll only when rows need more space",
          );
        }
      } else {
        assert.ok(listBox.scrollRange > 0);
        await list.focus();
        await list.evaluate((node) => {
          node.addEventListener(
            "scrollend",
            () => {
              node.dataset.scrollComplete = "true";
            },
            { once: true },
          );
        });
        await page.keyboard.press("End");
        await page.waitForFunction(() => {
          const pane = document.querySelector("[data-master-detail-body='list']");
          return (
            pane.dataset.scrollComplete === "true" &&
            pane.scrollHeight - pane.clientHeight - pane.scrollTop <= 2
          );
        });
        const scrolled = await measurePanes(page);
        assert.equal(scrolled.roots[0].footerTop, listBox.footerTop);
        assert.equal(scrolled.roots[1].scrollTop, 0, "list scrolling does not move detail");
        if (dims.mobile) {
          const selection = list.getByRole("button", { name: /Synthetic metric 20/ });
          await selection.click();
          await page.getByRole("heading", { name: "Synthetic metric 20", exact: true }).waitFor();
          await page.getByRole("button", { name: labels.backToList }).click();
          await selection.waitFor();
          assert.ok((await measurePanes(page)).roots[0].scrollTop > 0);
          assert.ok(await selection.evaluate((el) => el === document.activeElement));
          await list.getByRole("button", { name: /First pass yield/ }).click();
        }
        await page.getByText("Dimension 32", { exact: true }).waitFor();
        const tabs = page.locator("[data-master-detail-pane='detail'] [data-master-detail-header]");
        await tabs.getByRole("tab", { name: labels.definitionView }).waitFor();
        const both = await measurePanes(page);
        if (!dims.mobile) assert.ok(both.roots[0].scrollTop > 0);
        assert.ok(both.roots[1].scrollRange > 0);
        assert.ok(both.roots[1].footerBottom <= dims.height);
        assert.ok(both.roots[1].bodyBottom <= both.roots[1].footerTop + 1);
        await detail.focus();
        await page.keyboard.press("End");
        await page.waitForFunction(() => {
          const pane = document.querySelector("[data-master-detail-body='detail']");
          return pane.scrollHeight - pane.clientHeight - pane.scrollTop <= 2;
        });
        const detailEnd = await measurePanes(page);
        assert.equal(detailEnd.roots[1].footerTop, both.roots[1].footerTop);
        assert.ok(Math.abs(detailEnd.roots[0].scrollTop - both.roots[0].scrollTop) <= 1);
        const last = await page.getByText("Dimension 32", { exact: true }).boundingBox();
        assert.ok(last.y + last.height <= detailEnd.roots[1].footerTop + 1);
        if (shots)
          await page.screenshot({
            path: path.join(shots, `metric-pane-${dims.width}x${dims.height}-overflow.png`),
          });
      }
      assert.deepEqual(errors, []);
      assert.deepEqual(writes, []);
    }
    assert.equal(marks[1].roots[0].footerBottom, marks[2].roots[0].footerBottom);
  });
}

test("unconfigured metric fields expand on demand and stay scoped to the selection", async (t) => {
  const { page, locale } = await fixture(t);
  await page.getByRole("button", { name: /Rework rate/ }).click();
  const detail = page.locator("[data-master-detail-pane='detail']");
  await detail.getByRole("heading", { name: second.name }).waitFor();
  const label = locale.subjectWorkspace.metrics.unconfiguredFields.replace("{count}", "4");
  const trigger = detail.getByRole("button", { name: label, exact: true });
  assert.equal(await trigger.getAttribute("aria-expanded"), "false");
  await trigger.press("Enter");
  for (const field of [
    locale.metric.factTable,
    locale.metric.timeField,
    locale.metric.grain,
    locale.metric.allowedDimensions,
  ]) {
    await detail.getByText(field, { exact: true }).waitFor();
  }
  await trigger.press("Space");
  assert.equal(await trigger.getAttribute("aria-expanded"), "false");
  await page.getByRole("button", { name: new RegExp(first.name) }).click();
  await detail.getByRole("heading", { name: first.name }).waitFor();
  assert.equal(await trigger.count(), 0);
  await detail.getByText("mfg.units", { exact: true }).waitFor();
});

test("metric identifiers and mapped fields copy the exact displayed values", async (t) => {
  const { page, locale } = await fixture(t, { width: 1366, height: 768 });
  await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
  for (const [label, text] of [
    [locale.metric.code, first.code],
    ["mfg.line.code", "mfg.line.code"],
  ]) {
    const button = page.getByRole("button", {
      name: locale.common.copyNamed.replace("{name}", label),
      exact: true,
    });
    await button.press("Enter");
    await button.and(page.locator('[data-copied="true"]')).waitFor();
    await page.waitForFunction(
      async (value) => (await navigator.clipboard.readText()) === value,
      text,
    );
  }
});

test("resizing across the compact breakpoint preserves an explicit metric", async (t) => {
  const { page, writes } = await fixture(t, { width: 960, height: 768 });
  await page.getByRole("button", { name: /Rework rate/ }).click();
  const heading = page.getByRole("heading", { name: second.name });
  await heading.waitFor();
  const url = page.url();
  await page.locator(".master-detail:not(.master-detail--compact)").waitFor();
  await page.setViewportSize({ width: 780, height: 768 });
  await page.locator(".master-detail--compact").waitFor();
  await heading.waitFor();
  assert.equal(await heading.isVisible(), true);
  assert.equal(page.url(), url);
  await page.setViewportSize({ width: 960, height: 768 });
  await page.locator(".master-detail:not(.master-detail--compact)").waitFor();
  await heading.waitFor();
  assert.equal(await heading.isVisible(), true);
  assert.equal(page.url(), url);
  assert.deepEqual(writes, []);
});

test("landscape keeps a full catalog row reachable above the footer", async (t) => {
  const { page, locale } = await fixture(t, { width: 844, height: 390, count: 35 });
  const list = page.getByRole("region", {
    name: locale.subjectWorkspace.metrics.listLabel,
    exact: true,
  });
  const item = list.getByRole("button").first();
  await item.waitFor();
  const region = await list.boundingBox();
  const row = await item.boundingBox();
  assert.ok(region && row && region.height >= row.height);
});
