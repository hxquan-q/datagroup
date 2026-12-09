// Run using node --test against a loopback Vite preview.
import assert from "node:assert/strict";
import path from "node:path";
import { mkdir } from "node:fs/promises";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.QUALITY_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const baseline = Boolean(process.env.QUALITY_BEFORE);
const shots = process.env.QUALITY_SHOTS;
const topic = {
  id: "quality",
  name: "Production quality",
  datasource_id: "factory",
  datasource_name: "Operations warehouse",
};
const metric = {
  id: "m1",
  subject_id: "quality",
  name: "Reject count",
  code: "reject_count",
  data_source_id: "factory",
  revision: 4,
  fact_schema: "prod",
  fact_table_name: "rejects",
  time_field: "rejected_at",
  measure_expression: "COUNT(*)",
  dimension_mappings: [
    { name: "line", table_name: "rejects", column: "line_code" },
    { name: "plant", schema: "ref", table_name: "plants", column: "plant_id" },
    { name: "missing", schema: "ref", table_name: "retired_line_map", column: "id" },
  ],
};
const tables = [
  { id: "default-table", name: "an_unrelated_table", schema: "prod", datasource_id: "factory" },
  { id: "reject-table", name: "rejects", schema: "prod", datasource_id: "factory" },
  { id: "archive-table", name: "rejects", schema: "archive", datasource_id: "factory" },
  { id: "plants-table", name: "plants", schema: "ref", datasource_id: "factory" },
];
const baseCase = {
  id: "rejects",
  subject_id: "quality",
  name: "Reject count matches target",
  owner: "Quality engineering",
  metric_id: "m1",
  question: "How many rejects occurred on the pilot line this week?",
  enabled: true,
  assertion_type: "ROW_COUNT",
  last_status: "FAIL",
  last_message: "Expected 0 rows; got 3",
  last_run_at: "2026-12-07T14:00:00Z",
  last_duration_ms: 195,
  last_metric_revision: 3,
  expected_value: "0",
  arguments: { line: "pilot" },
  last_evidence: {
    returned_rows: 3,
    truncated: false,
    columns: ["plant", "reject_count"],
    sample_rows: [["pilot", 3]],
    sql_fingerprint: "c10a",
  },
};
const restricted = {
  ...baseCase,
  id: "restricted",
  name: "Restricted pass-rate sample",
  last_status: "FAIL",
  last_message: "RESTRICTED_SYNTHETIC_VALUE",
  last_evidence: { result_redacted: true, sample_rows: ["NEVER_DISPLAY_SYNTHETIC_SAMPLE"] },
};
const records = [
  baseCase,
  {
    ...baseCase,
    id: "runtime",
    name: "Upstream source availability",
    last_status: "ERROR",
    last_message: "Quality source unavailable",
    last_evidence: { error: "Quality source unavailable" },
  },
  {
    ...baseCase,
    id: "pass",
    name: "Shipped units within limits",
    last_status: "PASS",
    last_message: "Expected count matched",
  },
  {
    ...baseCase,
    id: "pending",
    name: "New pilot-line check",
    last_status: null,
    last_message: null,
    last_evidence: null,
  },
  restricted,
  {
    ...baseCase,
    id: "disabled",
    name: "Retired check",
    enabled: false,
    last_status: "FAIL",
    last_message: "Old scenario",
  },
];
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.QUALITY_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

const responsePage = (data, size) => ({
  data: data.slice(0, size),
  total: data.length,
  total_pages: Math.ceil(data.length / size),
  page: 1,
  size,
});
async function fixture(
  t,
  {
    mobile = false,
    viewer = false,
    blank = false,
    failed = false,
    runFailure = false,
    tableFailure = false,
    tableDenied = false,
    redacted = false,
  } = {},
) {
  const context = await browser.newContext({
    viewport: { width: mobile ? 390 : 1440, height: mobile ? 844 : 900 },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12500);
  const locale = mobile ? zh : en;
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("locale", lang);
      localStorage.setItem("access_token", "fixture");
    },
    mobile ? "zh" : "en",
  );
  const rows = blank ? [] : records.map((row) => ({ ...row }));
  if (redacted)
    rows[0].last_evidence = {
      ...rows[0].last_evidence,
      sample_rows_redacted: true,
      sample_rows: [["NEVER_DISPLAY_SYNTHETIC_SAMPLE", 3]],
    };
  const errors = [],
    writes = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/*", async (route) => {
    const req = route.request(),
      url = new URL(req.url()),
      method = req.method();
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const json = (data) => route.fulfill({ json: data });
    if (url.pathname === "/v1/auth/me") return json({ id: "tester", name: "Tester" });
    if (url.pathname === "/v1/subjects/quality") return json(topic);
    if (url.pathname === "/v1/acls/SUBJECT/quality" && method === "HEAD")
      return route.fulfill({ status: viewer ? 403 : 200, contentType: "application/json" });
    if (url.pathname === "/v1/subjects/quality/validation-cases" && method === "GET") {
      await new Promise((r) => setTimeout(r, 110));
      if (failed)
        return route.fulfill({ status: 503, json: { message: "Synthetic offline quality query" } });
      return json(responsePage(rows, Number(url.searchParams.get("size")) || 20));
    }
    if (url.pathname === "/v1/subjects/quality/metrics") return json(responsePage([metric], 100));
    if (url.pathname === "/v1/metrics/m1") return json(metric);
    if (url.pathname === "/v1/data-sources/factory")
      return json({
        id: "factory",
        name: "Operations warehouse",
        type: "MYSQL",
        default_schema: "prod",
      });
    if (url.pathname === "/v1/data-sources/factory/tables") {
      if (tableDenied)
        return route.fulfill({ status: 403, json: { message: "Fixture table catalog denied" } });
      if (tableFailure) {
        tableFailure = false;
        return route.fulfill({ status: 503, json: { message: "Temporary table outage" } });
      }
      return json(responsePage(tables, 100));
    }
    if (url.pathname === "/v1/data-sources/factory/tables/reject-table/columns")
      return json(
        responsePage([{ id: "source-date", name: "rejected_at", column_type: "TIMESTAMP" }], 100),
      );
    if (url.pathname === "/v1/validation-cases/rejects/run" && method === "POST") {
      writes.push(["POST", url.pathname]);
      if (runFailure) {
        runFailure = false;
        return route.fulfill({ status: 503, json: { message: "Temporary synthetic failure" } });
      }
      const row = rows.find((entry) => entry.id === "rejects");
      Object.assign(row, {
        last_status: "PASS",
        last_message: "Expected 0 rows; got 0",
        last_metric_revision: 4,
      });
      return json(row);
    }
    if (method !== "GET" && method !== "HEAD") writes.push([method, url.pathname]);
    return json({ data: [], total: 0 });
  });
  return {
    page,
    locale,
    errors,
    writes,
    allowReads: () => {
      failed = false;
    },
    open: (query = "") => page.goto(new URL("/subjects/quality/validation" + query, origin).href),
    row: (item = baseCase) => page.getByRole("button", { name: item.name, exact: true }),
    sheet: (item = baseCase) => page.getByRole("dialog", { name: item.name, exact: true }),
  };
}

async function capture(page, name) {
  if (!shots) return;
  await page.locator(".ep-loading-mask:visible").first().waitFor({ state: "hidden" });
  await page.screenshot({
    path: path.join(shots, `quality-${baseline ? "before" : "after"}-${name}.png`),
    animations: "disabled",
  });
}
for (const mobile of [false, true]) {
  test(`quality list and evidence at ${mobile ? 390 : 1440}px`, async (t) => {
    const f = await fixture(t, { mobile });
    const { page, row, sheet, locale } = f;
    await f.open();
    await row().waitFor();
    await capture(page, `list-${mobile ? 390 : 1440}`);
    await row().press("Enter");
    await sheet().waitFor();
    if (!baseline)
      await sheet()
        .getByRole("link", {
          name: locale.validation.evidenceView.openTableNamed.replace("{name}", "prod.rejects"),
        })
        .waitFor();
    await capture(page, `detail-${mobile ? 390 : 1440}`);
    if (baseline) return;
    assert.equal(await sheet().evaluate((el) => el.scrollWidth <= el.clientWidth), true);
    await sheet().getByText(baseCase.last_message, { exact: true }).waitFor();
    await page.keyboard.press("Escape");
    await sheet().waitFor({ state: "hidden" });
    assert.equal(await row().evaluate((el) => document.activeElement === el), true);
    await row(restricted).click();
    await sheet(restricted).waitFor();
    await sheet(restricted)
      .getByText(locale.validation.workbench.filters.RESTRICTED, { exact: true })
      .waitFor();
    assert.equal(
      await page.getByText(/RESTRICTED_SYNTHETIC_VALUE|NEVER_DISPLAY_SYNTHETIC_SAMPLE/).count(),
      0,
    );
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
  });
}
if (!baseline) {
  test("failed rerun retains previous evidence; successful retry updates it without dropping the issue filter", async (t) => {
    const f = await fixture(t, { runFailure: true });
    const { page, locale, row, sheet } = f;
    await f.open("?case_status=ISSUES&q=topic-index");
    await row().click();
    const panel = sheet();
    await panel.waitFor();
    const run = panel.getByRole("button", { name: locale.validation.run, exact: true });
    await run.click();
    await panel.getByText("Temporary synthetic failure", { exact: true }).waitFor();
    await panel.getByText(baseCase.last_message, { exact: true }).waitFor();
    await run.click();
    await panel.getByText("Expected 0 rows; got 0", { exact: true }).waitFor();
    await panel.getByText(locale.validation.workbench.filters.PASS, { exact: true }).waitFor();
    const query = new URL(page.url()).searchParams;
    assert.equal(query.get("case_status"), "ISSUES");
    assert.equal(query.get("case_selected"), "rejects");
    assert.equal(query.get("q"), "topic-index");
    await page.keyboard.press("Escape");
    await panel.waitFor({ state: "hidden" });
    assert.equal(await row().count(), 0);
    assert.equal(f.writes.length, 2);
  });

  test("initial API failures are retryable and empty/viewer states do not imply success or write access", async (t) => {
    const f = await fixture(t, { viewer: true, failed: true, blank: true });
    const l = f.locale.validation.workbench;
    await f.open();
    await f.page.getByRole("heading", { name: l.loadFailed }).waitFor();
    f.allowReads();
    await f.page.getByRole("button", { name: l.retry, exact: true }).click();
    await f.page.getByRole("heading", { name: f.locale.validation.emptyList }).waitFor();
    await f.page.getByText(f.locale.subject.linkedTables.readOnly, { exact: true }).waitFor();
    assert.equal(
      await f.page
        .getByRole("button", { name: f.locale.validation.createButton, exact: true })
        .count(),
      0,
    );
    assert.deepEqual(f.writes, []);
  });
}

if (!baseline) {
  for (const mobile of [false, true]) {
    test(`source mapping and result columns remain distinct at ${mobile ? 390 : 1440}px; return restores filters and evidence`, async (t) => {
      const f = await fixture(t, { mobile });
      const { page, sheet, locale } = f;
      const labels = locale.validation.evidenceView;
      await f.open("?case_status=ISSUES&case_q=reject&case_selected=rejects&q=topics");
      const panel = sheet();
      const output = panel.getByRole("region", { name: labels.output, exact: true });
      const source = panel.getByRole("region", { name: labels.sources, exact: true });
      await output.getByRole("columnheader", { name: "reject_count", exact: true }).waitFor();
      await source.getByText("rejected_at", { exact: true }).waitFor();
      await source.getByText("plant_id", { exact: true }).waitFor();
      await source
        .getByText(labels.revised.replace("{run}", "3").replace("{current}", "4"))
        .waitFor();
      assert.equal(await output.getByText("rejected_at").count(), 0);
      assert.equal(await source.getByRole("link", { name: /retired_line_map/ }).count(), 0);
      const link = source.getByRole("link", {
        name: labels.openTableNamed.replace("{name}", "prod.rejects"),
      });
      await link.press("Enter");
      await page.waitForURL("**/datasources/factory/tables?table=reject-table");
      await page.getByText("rejected_at", { exact: true }).waitFor();
      await page.goBack();
      await panel.waitFor();
      assert.deepEqual(Object.fromEntries(new URL(page.url()).searchParams), {
        case_status: "ISSUES",
        case_q: "reject",
        case_selected: "rejects",
        q: "topics",
      });
      assert.equal(
        await panel.evaluate((element) => element.scrollWidth <= element.clientWidth),
        true,
      );
      assert.deepEqual(f.errors, []);
    });
  }

  test("table link retry is genuine and redacted samples stay absent from raw evidence", async (t) => {
    const f = await fixture(t, { tableFailure: true, redacted: true });
    const labels = f.locale.validation.evidenceView;
    await f.open("?case_selected=rejects");
    const panel = f.sheet();
    await panel.getByText(labels.redacted, { exact: true }).waitFor();
    await panel.getByText(labels.raw, { exact: true }).click();
    assert.equal(await panel.getByText(/NEVER_DISPLAY_SYNTHETIC_SAMPLE/).count(), 0);
    assert.equal(
      await panel
        .getByRole("link", { name: labels.openTableNamed.replace("{name}", "prod.rejects") })
        .count(),
      0,
    );
    await panel.getByRole("button", { name: labels.retryTables, exact: true }).click();
    await panel
      .getByRole("link", { name: labels.openTableNamed.replace("{name}", "prod.rejects") })
      .waitFor();
  });

  test("metadata denial keeps declared fields but never claims a reachable table link", async (t) => {
    const f = await fixture(t, { tableDenied: true });
    const labels = f.locale.validation.evidenceView;
    await f.open("?case_selected=rejects");
    const panel = f.sheet();
    await panel.getByText(labels.tableUnavailable, { exact: true }).waitFor();
    await panel.getByText("rejected_at", { exact: true }).waitFor();
    assert.equal(
      await panel
        .getByRole("link", { name: labels.openTableNamed.replace("{name}", "prod.rejects") })
        .count(),
      0,
    );
  });
}
