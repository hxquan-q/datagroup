// Start Datagroup on loopback; node --test src/components/subject/__tests__/metricWorkbench.browser.mjs.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.DG_METRIC_URL || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const shots = process.env.DG_METRIC_SHOTS;
const first = {
  id: "fpy",
  subject_id: "quality",
  code: "first_pass_yield",
  name: "First pass yield",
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
};
const results = (data) => ({ data, total: data.length, total_pages: 1 });
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.DG_METRIC_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());
async function fixture(t, { mobile = false, extra = "", issueInitiallyFails = false } = {}) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1366, height: 900 },
    colorScheme: mobile ? "dark" : "light",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const hits = [];
  const errors = [];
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
  await page.route("**/v1/**", async (route) => {
    const url = new URL(route.request().url());
    const json = (data) => route.fulfill({ json: data });
    hits.push(url.pathname + url.search);
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester" });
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
        return json(
          results(
            [first, second].filter(
              (metric) => !kw || metric.name.toLowerCase().includes(kw.toLowerCase()),
            ),
          ),
        );
      }
      case "/v1/metrics/fpy":
        return json(first);
      case "/v1/metrics/rework":
        await new Promise((resolve) => setTimeout(resolve, 500));
        return json(second);
      case "/v1/metrics/deleted":
        return route.fulfill({ status: 404, json: {} });
      case "/v1/metrics/unrelated":
        return json({ ...first, id: "unrelated", subject_id: "other", name: "Foreign object" });
      case "/v1/metrics/fpy/join-plan":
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
      default:
        return json({});
    }
  });
  await page.goto(new URL("/subjects/quality/metrics" + extra, origin).href, {
    waitUntil: "domcontentloaded",
  });
  await page.getByRole("region", { name: locale.subjectWorkspace.metrics.detailLabel }).waitFor();
  return { page, errors, hits, locale };
}

test("desktop: a metric's actual dimension mappings and scoped publish evidence are distinct", async (t) => {
  const { page, errors, locale } = await fixture(t, { issueInitiallyFails: true });
  const labels = locale.subjectWorkspace.metrics;
  await page.getByRole("heading", { name: first.name }).waitFor();
  await page.getByText("mfg.line.code", { exact: true }).waitFor();
  await page.getByText(labels.unmappedDimension).waitFor();
  assert.ok(await page.getByRole("button", { name: labels.moreActions }).isVisible());
  await page.getByRole("button", { name: locale.metric.joinPlan }).click();
  await page.getByRole("dialog").waitFor();
  await page.keyboard.press("Escape");
  assert.equal(await page.getByRole("dialog").count(), 0);
  if (shots) await page.screenshot({ path: path.join(shots, "metric-definition-desktop.png") });
  await page.getByRole("tab", { name: labels.evidenceView }).click();
  await page.getByText(locale.mcpService.release.checkFailed).waitFor();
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
  assert.deepEqual(errors, []);
});

test("mobile: search updates the server and offers a fast jump to the selected detail", async (t) => {
  const { page, hits, errors, locale } = await fixture(t, { mobile: true });
  const labels = locale.subjectWorkspace.metrics;
  await page.getByRole("heading", { name: first.name }).waitFor();
  const input = page.getByRole("searchbox", { name: locale.metric.searchPlaceholder, exact: true });
  await input.fill("NoSuchMetric");
  await input.press("Enter");
  await page.getByText(locale.subjectWorkspace.noMatches, { exact: true }).waitFor();
  assert.equal(await page.getByRole("heading", { name: first.name }).count(), 0);
  await input.fill("rew");
  await input.press("Enter");
  await page.getByRole("heading", { name: second.name }).waitFor();
  assert.ok(hits.some((hit) => hit.includes("keyword=rew")));
  assert.equal(new URL(page.url()).searchParams.get("metric"), "rework");
  await page.getByRole("button", { name: labels.jumpToDetail }).click();
  assert.equal(
    await page
      .getByRole("region", { name: labels.detailLabel })
      .evaluate((element) => element === document.activeElement),
    true,
  );
  assert.equal(await page.locator("html").evaluate((el) => el.classList.contains("dark")), true);
  assert.equal(await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth), true);
  if (shots) await page.screenshot({ path: path.join(shots, "metric-definition-mobile.png") });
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
