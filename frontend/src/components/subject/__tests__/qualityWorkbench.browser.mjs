// Run using node --test against a loopback Vite preview.
import assert from "node:assert/strict";
import path from "node:path";
import { mkdir } from "node:fs/promises";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.QUALITY_ORIGIN);
const baseline = Boolean(process.env.QUALITY_BEFORE);
const shots = process.env.QUALITY_SHOTS;
const preflightBefore = Boolean(process.env.PREFLIGHT_BEFORE);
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
  sql_template: "SELECT 1",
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
const DANGLING_MESSAGE =
  "Table relation rejects.line_code → lines.code references a table or column outside the subject";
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
    blank = false,
    failed = false,
    runFailure = false,
    tableFailure = false,
    tableDenied = false,
    redacted = false,
    preflight = false,
    preflightFailure = false,
    preflightWarnings = false,
    danglingRelation = false,
    typedPreflight = false,
    qualityDenied = false,
    qualityOffline = false,
    disabledService = false,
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
  let savedMetric = { ...metric };
  if (typedPreflight)
    rows.push({
      ...baseCase,
      id: "foreign-case",
      subject_id: "different",
      name: "Other subject fixture",
    });
  if (redacted)
    rows[0].last_evidence = {
      ...rows[0].last_evidence,
      sample_rows_redacted: true,
      sample_rows: [["NEVER_DISPLAY_SYNTHETIC_SAMPLE", 3]],
    };
  const errors = [],
    reads = [],
    writes = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/*", async (route) => {
    const req = route.request(),
      url = new URL(req.url()),
      method = req.method();
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const json = (data) => route.fulfill({ json: data });
    if (url.pathname === "/v1/auth/me")
      return json({ id: "tester", name: "Tester", role: "ADMIN" });
    if (url.pathname === "/v1/subjects/quality") return json(topic);
    if (url.pathname === "/v1/subjects/quality/published-services")
      return json([
        {
          id: "qc-review",
          name: "Production Quality Review for International Pilot Lines",
          code: "quality-review",
          status: disabledService ? "DISABLED" : "PUBLISHED",
          active_version_number: 2,
        },
      ]);
    if (url.pathname === "/v1/subjects/quality/publish-check") {
      reads.push(url.pathname);
      if (preflightFailure)
        return route.fulfill({ status: 503, json: { message: "Synthetic preflight unavailable" } });
      if (danglingRelation)
        return json({
          blockers: [
            { code: "DANGLING_RELATION", resource_id: "join a", message: DANGLING_MESSAGE },
          ],
          warnings: [],
        });
      if (preflightWarnings)
        return json({
          blockers: [],
          warnings: [{ code: "TIME_WINDOW_MISSING", message: "One optional check" }],
        });
      if (typedPreflight) {
        const issue = (code, resource_id) => ({
          code,
          resource_id,
          message: "Do not inspect message text",
        });
        return json({
          blockers: [
            ...(rows[0]?.last_status === "PASS" ? [] : [issue("VALIDATION_FAILED", "rejects")]),
            issue("VALIDATION_STALE", "pass"),
            issue("VALIDATION_NOT_RUN", "pending"),
            issue("VALIDATION_FAILED", "restricted"),
            issue("VALIDATION_FAILED", "foreign-case"),
            issue("VALIDATION_FAILED", "missing-case"),
            issue("VALIDATION_ACCESS_REQUIRED", null),
          ],
          warnings: [],
        });
      }
      if (!preflight) return json({ blockers: [], warnings: [] });
      return json({
        blockers: [
          ...(rows[0]?.last_status === "PASS"
            ? []
            : [
                {
                  code: "VALIDATION_FAILED",
                  resource_id: null,
                  message: "rejects: latest validation did not pass",
                },
              ]),
          {
            code: "VALIDATION_STALE",
            resource_id: null,
            message: "shipped: metric changed after validation",
          },
          {
            code: "VALIDATION_NOT_RUN",
            resource_id: null,
            message: "pilot: validation has not run",
          },
          {
            code: "VALIDATION_ACCESS_REQUIRED",
            resource_id: null,
            message: "A validation requires access to its metric data source",
          },
        ],
        warnings: [],
      });
    }
    if (url.pathname === "/v1/mcp-services")
      return json(
        responsePage(
          [
            {
              id: "qc-review",
              name: "Production Quality Review for International Pilot Lines",
              code: "quality-review",
              status: disabledService ? "DISABLED" : "PUBLISHED",
              active_version_number: 2,
            },
          ],
          100,
        ),
      );
    if (url.pathname === "/v1/mcp-services/qc-review/data-scope")
      return json({ items: [{ scope_type: "SUBJECT", reference_id: "quality" }] });
    if (url.pathname === "/v1/mcp-services/qc-review/diff")
      return json({
        active_version_number: 2,
        changes: [
          {
            object_type: "METRIC",
            object_name: "reject_count",
            action: "MODIFIED",
            before: { code: "reject_count" },
            after: { code: "reject_count" },
          },
        ],
      });
    if (url.pathname === "/v1/subjects/quality/validation-cases" && method === "GET") {
      await new Promise((r) => setTimeout(r, 110));
      if (qualityOffline)
        return route.fulfill({
          status: 503,
          json: { message: "Synthetic quality connection unavailable" },
        });
      if (qualityDenied)
        return route.fulfill({
          status: 403,
          json: { message: "Synthetic validation list denied" },
        });
      if (failed)
        return route.fulfill({ status: 503, json: { message: "Synthetic offline quality query" } });
      // The server flags a pass recorded against an older metric revision as stale.
      const listed = rows.map((row) => ({
        ...row,
        stale: Boolean(
          row.last_status === "PASS" &&
          row.last_metric_revision &&
          row.metric_id === savedMetric.id &&
          row.last_metric_revision < savedMetric.revision,
        ),
      }));
      return json(responsePage(listed, Number(url.searchParams.get("size")) || 20));
    }
    if (url.pathname === "/v1/subjects/quality/metrics")
      return json(responsePage([savedMetric], 100));
    if (url.pathname === "/v1/metrics/m1" && method === "GET") return json(savedMetric);
    if (url.pathname === "/v1/metrics/m1" && method === "PUT") {
      const patch = req.postDataJSON();
      writes.push(["PUT", url.pathname, patch]);
      savedMetric = { ...savedMetric, ...patch, revision: savedMetric.revision + 1 };
      return json({ id: "m1" });
    }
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
        last_metric_revision: savedMetric.revision,
        last_run_at: "2026-12-08T17:00:00Z",
        last_evidence: { ...row.last_evidence, returned_rows: 0, sample_rows: [] },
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
    reads,
    allowPreflight: () => {
      preflightFailure = false;
    },
    openImpact: (query = "") => page.goto(new URL("/subjects/quality/impact" + query, origin).href),
    allowReads: () => {
      failed = false;
      qualityOffline = false;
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

test("validation assertion errors keep the edited draft until discard is confirmed", async (t) => {
  const { page, open, locale, writes } = await fixture(t);
  const labels = locale.validation;
  await page.route("**/v1/validation-cases/rejects", (route) => route.fulfill({ json: baseCase }));
  await open("/rejects");
  const footer = page.locator(".editor-footer");
  const save = footer.getByRole("button", { name: locale.common.save });
  const cancel = footer.getByRole("button", { name: locale.common.cancel });
  const assertion = page.getByRole("combobox", { name: labels.assertionType });
  await assertion.waitFor();
  assert.ok(await save.isDisabled());
  await page.getByRole("button", { name: labels.advancedMode }).click();
  const args = page.getByRole("textbox", { name: labels.argumentsJson });
  await args.fill("{");
  await save.click();
  await page.getByText(labels.argumentsInvalid, { exact: true }).waitFor();
  assert.ok(await args.evaluate((el) => el === document.activeElement));
  await args.fill('{"line":"final"}');
  await assertion.press("Enter");
  await page.getByRole("option", { name: labels.metricValueAssertion, exact: true }).click();
  await save.click();
  await page.getByText(labels.metricValueRequired).waitFor();
  const expected = page.getByRole("textbox", { name: labels.expectedValue });
  assert.ok(await expected.evaluate((el) => el === document.activeElement));
  await assertion.press("Enter");
  await page.getByRole("option", { name: labels.reconciliationAssertion }).click();
  await save.click();
  await page.getByText(labels.baselineMetricRequired).waitFor();
  const baselineMetric = page.getByRole("combobox", { name: labels.baselineMetric });
  assert.ok(await baselineMetric.evaluate((el) => el === document.activeElement));
  await cancel.click();
  const confirm = page.getByRole("alertdialog", { name: locale.common.unsavedChanges });
  await confirm.waitFor();
  await page.keyboard.press("Escape");
  await confirm.waitFor({ state: "hidden" });
  assert.equal(await args.inputValue(), '{"line":"final"}');
  assert.ok(await footer.getByText(locale.common.unsavedChanges).isVisible());
  await cancel.click();
  await confirm.getByRole("button", { name: locale.common.discard }).click();
  await page.waitForURL(/\/subjects\/quality\/validation$/);
  assert.deepEqual(writes, []);
});

test("validation editor focuses the first invalid field and retains the draft until saved", async (t) => {
  const { page, open, locale, writes } = await fixture(t);
  let submitted;
  await page.route("**/v1/subjects/quality/validation-cases", (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    submitted = route.request().postDataJSON();
    return route.fulfill({ json: { id: "saved" } });
  });
  await open("/new");
  const name = page.getByRole("textbox", { name: locale.common.name });
  const question = page.getByRole("textbox", { name: locale.validation.question });
  const picker = page.getByRole("combobox", { name: locale.validation.metric });
  const footer = page.locator(".editor-footer");
  const save = footer.getByRole("button", { name: locale.common.save });
  const unsaved = footer.getByText(locale.common.unsavedChanges);
  await question.fill(baseCase.question);
  await page.getByRole("button", { name: locale.validation.advancedMode }).click();
  const args = page.getByRole("textbox", { name: locale.validation.argumentsJson });
  await args.fill('{"line":"pilot"}');
  await unsaved.waitFor();
  await save.click();
  assert.ok(await name.evaluate((el) => el === document.activeElement));
  await name.fill(baseCase.name);
  await save.click();
  assert.ok(await picker.evaluate((el) => el === document.activeElement));
  await picker.click();
  await page.getByRole("option", { name: metric.name + " (" + metric.code + ")" }).click();
  await question.fill(" ");
  await save.click();
  assert.ok(await question.evaluate((el) => el === document.activeElement));
  assert.equal(await name.inputValue(), baseCase.name);
  assert.ok(await unsaved.isVisible());
  assert.equal(submitted, undefined);
  assert.deepEqual(writes, []);
  await question.fill(baseCase.question);
  await save.click();
  await page.waitForURL(/\/subjects\/quality\/validation$/);
  assert.equal(submitted.name, baseCase.name);
  assert.equal(submitted.question, baseCase.question);
  assert.equal(submitted.metric_id, metric.id);
  assert.deepEqual(submitted.arguments, { line: "pilot" });
});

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
    const run = panel.getByRole("button", {
      name: locale.validation.recheck.runAgain,
      exact: true,
    });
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

  test("initial API failures are retryable and an empty list does not imply success", async (t) => {
    const f = await fixture(t, { failed: true, blank: true });
    const l = f.locale.validation.workbench;
    await f.open();
    await f.page.getByRole("heading", { name: l.loadFailed }).waitFor();
    f.allowReads();
    await f.page.getByRole("button", { name: l.retry, exact: true }).click();
    await f.page.getByRole("heading", { name: f.locale.validation.emptyList }).waitFor();
    assert.equal(
      await f.page
        .getByRole("button", { name: f.locale.validation.createButton, exact: true })
        .count(),
      1,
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

if (!baseline) {
  for (const mobile of [false, true]) {
    test(`fail → keyboard edit → discard or save → manual retry and pass at ${mobile ? 390 : 1440}px`, async (t) => {
      const f = await fixture(t, { mobile, runFailure: true });
      const { page, sheet, locale } = f;
      const copy = locale.validation.recheck;
      const detail = sheet();
      const edit = detail.getByRole("link", { name: copy.editMetric, exact: true });
      const openEditor = async () => {
        await edit.press("Enter");
        await page.waitForURL("**/subjects/quality/metrics/m1?**");
        await page.getByText(copy.returnHint, { exact: true }).waitFor();
        const input = page.getByLabel(locale.common.name, { exact: true });
        await input.waitFor();
        return input;
      };
      function checkQuery() {
        assert.deepEqual(Object.fromEntries(new URL(page.url()).searchParams), {
          case_status: "ISSUES",
          case_q: "reject",
          case_selected: "rejects",
          case_size: "20",
          q: "topics",
        });
      }
      await f.open("?case_status=ISSUES&case_q=reject&case_selected=rejects&case_size=20&q=topics");
      await detail.getByText(baseCase.last_message, { exact: true }).waitFor();
      const name = await openEditor();
      await name.fill("Unsaved synthetic edit");
      await page.getByRole("button", { name: locale.common.cancel, exact: true }).press("Enter");
      const confirm = page.getByRole("alertdialog", { name: locale.common.unsavedChanges });
      await confirm.waitFor();
      await page.keyboard.press("Escape");
      await confirm.waitFor({ state: "hidden" });
      assert.equal(await name.inputValue(), "Unsaved synthetic edit");
      await page.getByRole("button", { name: locale.common.cancel, exact: true }).press("Enter");
      await confirm
        .getByRole("button", { name: locale.common.discard, exact: true })
        .press("Enter");
      await detail.waitFor();
      checkQuery();
      assert.deepEqual(f.writes, []);

      await openEditor();
      await page
        .getByRole("tab", { name: locale.metric.editor.calculationTab, exact: true })
        .press("Enter");
      const measure = page.locator("#metric-field-measure");
      await measure.fill("COUNT(defect_id)");
      await capture(page, `recheck-editor-${mobile ? 390 : 1440}`);
      await page.getByRole("button", { name: locale.common.save, exact: true }).press("Enter");
      await detail.waitFor();
      checkQuery();
      await detail.getByText(copy.changed, { exact: true }).waitFor();
      await detail.getByText(baseCase.last_message, { exact: true }).waitFor();
      assert.equal(f.writes.length, 1);
      assert.deepEqual(f.writes[0].slice(0, 2), ["PUT", "/v1/metrics/m1"]);
      assert.equal(f.writes[0][2].measure_expression, "COUNT(defect_id)");
      const rerun = detail.getByRole("button", { name: copy.runAgain, exact: true });
      assert.equal(
        await detail
          .getByRole("heading", { name: baseCase.name, exact: true })
          .evaluate((el) => el.contains(document.activeElement)),
        true,
      );
      await page.keyboard.press("Tab");
      assert.equal(await rerun.evaluate((el) => document.activeElement === el), true);
      await page.keyboard.press("Enter");
      await detail.getByText("Temporary synthetic failure", { exact: true }).waitFor();
      await detail.getByText(baseCase.last_message, { exact: true }).waitFor();
      await rerun.press("Enter");
      await detail.getByText(locale.validation.workbench.filters.PASS, { exact: true }).waitFor();
      await detail
        .getByText(locale.validation.evidenceView.returned.replace("{count}", "0"), { exact: true })
        .waitFor();
      await detail.getByText(copy.changed, { exact: true }).waitFor({ state: "hidden" });
      await capture(page, `recheck-passed-${mobile ? 390 : 1440}`);
      checkQuery();
      assert.equal(await detail.evaluate((el) => el.scrollWidth <= el.clientWidth), true);
      assert.deepEqual(f.writes.slice(1), [
        ["POST", "/v1/validation-cases/rejects/run"],
        ["POST", "/v1/validation-cases/rejects/run"],
      ]);
      assert.deepEqual(f.errors, []);
    });
  }

  test("administrators can edit the metric and rerun the check from the evidence sheet", async (t) => {
    const f = await fixture(t);
    const labels = f.locale.validation;
    await f.open("?case_selected=rejects");
    const detail = f.sheet();
    await detail.waitFor();
    await detail.getByRole("link", { name: labels.evidenceView.openMetric, exact: true }).waitFor();
    const editMetric = detail.getByRole("link", {
      name: labels.recheck.editMetric,
      exact: true,
    });
    const runAgain = detail.getByRole("button", { name: labels.recheck.runAgain, exact: true });
    await editMetric.waitFor();
    await runAgain.waitFor();
    assert.equal(await editMetric.count(), 1);
    assert.equal(await runAgain.count(), 1);
    assert.deepEqual(f.writes, []);
  });
}

for (const mobile of [false, true]) {
  test(`release preflight distinguishes causes and returns from the authorized quality list at ${mobile ? 390 : 1440}px`, async (t) => {
    const f = await fixture(t, { mobile, preflight: true });
    const { page, locale } = f;
    const impact = locale.subjectWorkspace.impact;
    const action = impact.preflight;
    await f.openImpact("?q=topic-catalog&case_selected=rejects&case_status=PASS");
    const service = page.getByRole("link", {
      name: "Production Quality Review for International Pilot Lines",
      exact: true,
    });
    await service.waitFor();
    if (preflightBefore) {
      await capture(page, `preflight-before-${mobile ? 390 : 1440}`);
      return;
    }
    const stale = page.getByRole("button", { name: new RegExp(action.reasons.outdated.title) });
    await stale.press("Enter");
    await page.getByText(action.reasons.outdated.description, { exact: true }).waitFor();
    await page.getByRole("button", { name: new RegExp(action.reasons.notPassing.title) }).waitFor();
    await page.getByRole("button", { name: new RegExp(action.reasons.notRun.title) }).waitFor();
    await page
      .getByRole("button", { name: new RegExp(action.reasons.accessRequired.title) })
      .waitFor();
    await capture(page, `release-preflight-${mobile ? 390 : 1440}`);
    await page.getByRole("link", { name: action.openQuality, exact: true }).press("Enter");
    await f.row().waitFor();
    assert.equal(new URL(page.url()).searchParams.get("case_selected"), null);
    assert.equal(new URL(page.url()).searchParams.get("case_status"), null);
    assert.equal(await f.sheet().count(), 0);
    await page.getByRole("link", { name: action.back, exact: true }).press("Enter");
    await page.getByText(action.reasons.outdated.description, { exact: true }).waitFor();
    assert.equal(await stale.getAttribute("aria-expanded"), "true");
    assert.equal(new URL(page.url()).searchParams.get("q"), "topic-catalog");
    assert.equal(new URL(page.url()).searchParams.get("quality_from"), null);
    assert.equal(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      true,
    );
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
  });
}

if (!preflightBefore) {
  test("release preflight never guesses a case; permission or failed preflight cannot act as verified success", async (t) => {
    const f = await fixture(t, { preflight: true, preflightFailure: true, qualityDenied: true });
    const action = f.locale.subjectWorkspace.impact.preflight;
    await f.openImpact();
    const retry = f.page.getByRole("button", { name: action.retry, exact: true });
    await retry.waitFor();
    assert.equal(
      await f.page.getByRole("link", { name: action.openQuality, exact: true }).count(),
      0,
    );
    f.allowPreflight();
    await retry.press("Enter");
    await f.page.getByText(action.qualityUnavailable, { exact: true }).waitFor();
    assert.equal(
      await f.page.getByRole("link", { name: action.openQuality, exact: true }).count(),
      0,
    );
    assert.deepEqual(f.writes, []);
  });

  test("warning-only release checks are not labeled clear and use an explicit read-only refresh", async (t) => {
    const f = await fixture(t, { preflightWarnings: true });
    const action = f.locale.subjectWorkspace.impact.preflight;
    await f.openImpact();
    await f.page.getByText(action.withWarnings, { exact: true }).waitFor();
    const prev = f.reads.length;
    await Promise.all([
      f.page.waitForResponse((response) => response.url().includes("/publish-check")),
      f.page.getByRole("button", { name: action.refresh, exact: true }).press("Enter"),
    ]);
    assert.equal(f.reads.length, prev + 1);
    assert.deepEqual(f.writes, []);
  });
}

for (const mobile of [false, true]) {
  test(`release preflight opens only the verified case from a typed report at ${mobile ? 390 : 1440}px`, async (t) => {
    const f = await fixture(t, { mobile, typedPreflight: true });
    const { page, locale } = f;
    const action = locale.subjectWorkspace.impact.preflight;
    await f.openImpact("?q=topic-catalog");
    const visible = page.getByRole("link", {
      name: action.openCase.replace("{name}", baseCase.name),
      exact: true,
    });
    await visible.waitFor();
    assert.equal(
      await page
        .locator(
          "a[href*='case_selected=restricted'], a[href*='case_selected=foreign-case'], a[href*='case_selected=missing-case']",
        )
        .count(),
      0,
    );
    assert.equal(
      await page.getByRole("link", { name: action.openQuality, exact: true }).count(),
      1,
    );
    const stale = page.getByRole("button", { name: new RegExp(action.reasons.outdated.title) });
    await stale.press("Enter");
    const staleLink = page.getByRole("link", {
      name: action.openCase.replace("{name}", "Shipped units within limits"),
      exact: true,
    });
    await staleLink.waitFor();
    assert.ok((await staleLink.getAttribute("href")).includes("case_selected=pass"));
    await page
      .getByRole("button", { name: new RegExp(action.reasons.notRun.title) })
      .press("Enter");
    const notRunLink = page.getByRole("link", {
      name: action.openCase.replace("{name}", "New pilot-line check"),
      exact: true,
    });
    await notRunLink.waitFor();
    assert.ok((await notRunLink.getAttribute("href")).includes("case_selected=pending"));
    await capture(page, `release-typed-${mobile ? 390 : 1440}`);
    await page
      .getByRole("button", { name: new RegExp(action.reasons.notPassing.title) })
      .press("Enter");
    await visible.press("Enter");
    const detail = f.sheet();
    await detail.getByText(baseCase.last_message, { exact: true }).waitFor();
    assert.equal(new URL(page.url()).searchParams.get("case_selected"), "rejects");
    await detail
      .getByRole("link", { name: locale.validation.recheck.editMetric, exact: true })
      .waitFor();
    await page.keyboard.press("Escape");
    await detail.waitFor({ state: "hidden" });
    assert.equal(await page.getByText("Other subject fixture", { exact: true }).count(), 0);
    await page.getByRole("link", { name: action.back, exact: true }).press("Enter");
    await visible.waitFor();
    assert.equal(new URL(page.url()).searchParams.get("case_selected"), null);
    assert.deepEqual(f.writes, []);
  });
}

test("release preflight restores exact evidence links only after a transient subject-list read recovers", async (t) => {
  const f = await fixture(t, { typedPreflight: true, qualityOffline: true });
  const copy = f.locale.subjectWorkspace.impact.preflight;
  await f.openImpact();
  const retry = f.page.getByRole("button", { name: copy.retryQuality, exact: true });
  await retry.waitFor();
  assert.equal(await f.page.locator("a[href*='case_selected=']").count(), 0);
  f.allowReads();
  await retry.press("Enter");
  await f.page
    .getByRole("link", { name: copy.openCase.replace("{name}", baseCase.name), exact: true })
    .waitFor();
  assert.deepEqual(f.writes, []);
});

for (const mobile of [false, true]) {
  test(`release → verified evidence → save → explicit retry → refreshed release at ${mobile ? 390 : 1440}px`, async (t) => {
    const f = await fixture(t, { mobile, typedPreflight: true, runFailure: true });
    const { page, locale } = f;
    const impact = locale.subjectWorkspace.impact.preflight;
    const recheck = locale.validation.recheck;
    const issueLink = page.getByRole("link", {
      name: impact.openCase.replace("{name}", baseCase.name),
      exact: true,
    });
    const reason = page.getByRole("button", { name: new RegExp(impact.reasons.notPassing.title) });
    const otherReason = page.getByRole("button", {
      name: new RegExp(impact.reasons.outdated.title),
    });
    await f.openImpact("?q=topic-catalog&impact_reason=notPassing");
    await issueLink.waitFor();
    const initialReports = f.reads.length;
    await issueLink.press("Enter");
    const detail = f.sheet();
    await detail.getByText(baseCase.last_message, { exact: true }).waitFor();
    await detail.getByRole("link", { name: recheck.editMetric, exact: true }).press("Enter");
    await page.getByText(recheck.returnHint, { exact: true }).waitFor();
    await page
      .getByRole("tab", { name: locale.metric.editor.calculationTab, exact: true })
      .press("Enter");
    await page.locator("#metric-field-measure").fill("COUNT(failed_defect_id)");
    await page.getByRole("button", { name: locale.common.save, exact: true }).press("Enter");
    await detail.getByText(recheck.changed, { exact: true }).waitFor();
    await detail.getByText(baseCase.last_message, { exact: true }).waitFor();
    assert.equal(f.writes.length, 1);
    assert.equal(f.writes[0][2].measure_expression, "COUNT(failed_defect_id)");
    const rerun = detail.getByRole("button", { name: recheck.runAgain, exact: true });
    await rerun.press("Enter");
    await detail.getByText("Temporary synthetic failure", { exact: true }).waitFor();
    await detail.getByText(baseCase.last_message, { exact: true }).waitFor();
    await rerun.press("Enter");
    await detail.getByText(locale.validation.workbench.filters.PASS, { exact: true }).waitFor();
    const beforeReturn = f.reads.length;
    assert.equal(beforeReturn, initialReports);
    const back = detail.getByRole("link", { name: impact.back, exact: true });
    await back.press("Enter");
    await page.waitForFunction(
      () => document.activeElement?.getAttribute("data-preflight-selected") === "true",
    );
    await page
      .getByText(locale.mcpService.release.blockers.replace("{count}", "6"), { exact: true })
      .waitFor();
    assert.equal(await reason.getAttribute("aria-expanded"), "true");
    assert.equal(await otherReason.getAttribute("aria-expanded"), "false");
    assert.equal(await reason.evaluate((element) => element === document.activeElement), true);
    assert.equal(await issueLink.count(), 0);
    assert.ok(f.reads.length > beforeReturn);
    assert.deepEqual(Object.fromEntries(new URL(page.url()).searchParams), {
      q: "topic-catalog",
      impact_reason: "notPassing",
    });
    assert.equal(new URL(page.url()).hash, "#release-quality");
    assert.deepEqual(
      f.writes.map((entry) => entry.slice(0, 2)),
      [
        ["PUT", "/v1/metrics/m1"],
        ["POST", "/v1/validation-cases/rejects/run"],
        ["POST", "/v1/validation-cases/rejects/run"],
      ],
    );
    await capture(page, `release-refreshed-${mobile ? 390 : 1440}`);
    assert.equal(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      true,
    );
    assert.deepEqual(f.errors, []);
  });
}

test("release preflight lists a dangling table relation by name and opens that relation", async (t) => {
  const f = await fixture(t, { danglingRelation: true });
  await f.openImpact("?q=topic-catalog");
  const line = f.page.locator(".check-lines li").filter({ hasText: DANGLING_MESSAGE });
  await line.waitFor();
  const fix = line.getByRole("link", { name: f.locale.mcpService.release.fix, exact: true });
  const href = new URL(await fix.getAttribute("href"), origin);
  assert.equal(href.pathname, "/subjects/quality/relations");
  assert.deepEqual(Object.fromEntries(href.searchParams), {
    q: "topic-catalog",
    table_relation: "join a",
  });
  assert.deepEqual(f.writes, []);
  assert.deepEqual(f.errors, []);
});

test("release impact links into verified evidence and back, with run controls for administrators", async (t) => {
  const f = await fixture(t, { typedPreflight: true });
  const { page, locale } = f;
  const impact = locale.subjectWorkspace.impact.preflight;
  await f.openImpact();
  const runAll = page.getByRole("button", {
    name: locale.subjectWorkspace.runValidation,
    exact: true,
  });
  const evidence = page.getByRole("link", {
    name: impact.openCase.replace("{name}", baseCase.name),
    exact: true,
  });
  await evidence.waitFor();
  await runAll.waitFor();
  await evidence.press("Enter");
  const detail = f.sheet();
  await detail.getByRole("link", { name: impact.back, exact: true }).waitFor();
  assert.equal(
    await detail
      .getByRole("button", { name: locale.validation.recheck.runAgain, exact: true })
      .count(),
    1,
  );
  await detail.getByRole("link", { name: impact.back, exact: true }).press("Enter");
  await evidence.waitFor();
  await runAll.waitFor();
  assert.equal(await runAll.count(), 1);
  assert.deepEqual(f.writes, []);
});

test("never-run checks count as needing work and a disabled service is listed without a version", async (t) => {
  const f = await fixture(t, { disabledService: true });
  const { page, locale } = f;
  const filters = locale.validation.workbench.filters;
  await f.open();
  await f.row().waitFor();
  const issues = page
    .locator(".quality-summary > div")
    .filter({ has: page.getByText(filters.ISSUES, { exact: true }) })
    .locator("dd");
  assert.equal(await issues.textContent(), "4");
  await f.open("?case_status=ISSUES");
  await page.getByRole("button", { name: "New pilot-line check", exact: true }).waitFor();

  await f.openImpact();
  const impactService = page
    .locator(".impact-services > li")
    .filter({ hasText: "Production Quality Review for International Pilot Lines" });
  await impactService.getByText(locale.mcpService.status.disabled, { exact: true }).waitFor();
  assert.equal(await impactService.getByText(/\bv\d+/).count(), 0);

  await page.goto(new URL("/subjects/quality/metrics?metric=m1&metric_view=evidence", origin).href);
  const caseLabel = (name) =>
    page.locator(".case-line").filter({ hasText: name }).locator(".case-line-head > span");
  await caseLabel("Shipped units within limits")
    .getByText(filters.STALE, { exact: true })
    .waitFor();
  assert.equal(await caseLabel("New pilot-line check").textContent(), filters.PENDING);
  assert.equal(await caseLabel(restricted.name).textContent(), filters.RESTRICTED);
  // A disabled service reports its status even when the metric is modified in its draft.
  await page
    .locator(".service-list")
    .getByText(locale.mcpService.status.disabled, { exact: true })
    .waitFor();
  assert.deepEqual(f.writes, []);
  assert.deepEqual(f.errors, []);
});

test("subject work surfaces fill a large desktop lane and impact panels share a content-height edge", async (t) => {
  const { page, open, openImpact, row } = await fixture(t);
  await page.setViewportSize({ width: 1864, height: 983 });
  const lane = page.locator(".section-workspace-content");
  async function expectAtBottom(selector) {
    const bounds = await lane.boundingBox();
    const box = await page.locator(selector).boundingBox();
    assert.ok(box && Math.abs(box.y + box.height - bounds.y - bounds.height) <= 12, selector);
    return box;
  }
  await open();
  await row().waitFor();
  await expectAtBottom(".data-table-footer");
  await openImpact();
  const panels = page.locator(".impact-workspace .workspace-columns-grid > *");
  await panels.nth(1).waitFor();
  await page.locator(".impact-check-content").waitFor();
  await page.waitForFunction(
    () => !document.querySelector(".impact-workspace .surface-placeholder"),
  );
  const first = await panels.nth(0).boundingBox();
  const second = await panels.nth(1).boundingBox();
  assert.ok(first && second);
  assert.ok(Math.abs(first.y - second.y) <= 1);
  assert.ok(Math.abs(first.y + first.height - (second.y + second.height)) <= 1);
  const bounds = await lane.boundingBox();
  assert.ok(bounds && first.y + first.height < bounds.y + bounds.height - 40);
  await page.goto(new URL("/subjects/quality/settings", origin).href);
  await page.locator(".settings-column input").first().waitFor();
  const form = await expectAtBottom(".settings-column");
  assert.ok((await lane.boundingBox()).width - form.width <= 16);
});

test("a long validation page scrolls independently above its pagination", async (t) => {
  const { page, open } = await fixture(t);
  const dense = Array.from({ length: 51 }, (_, index) => ({
    ...baseCase,
    id: "case-" + index,
    name: "Inspection " + index,
  }));
  await page.route("**/v1/subjects/quality/validation-cases?**", (route) =>
    route.fulfill({ json: responsePage(dense, dense.length) }),
  );
  await open("?case_size=50");
  const body = page.locator(".quality-results [data-catalog-content]");
  await body.getByText("Inspection 0", { exact: true }).waitFor();
  const footer = page.locator(".quality-results .data-table-footer");
  const start = await footer.boundingBox();
  await body.evaluate((el) => {
    el.scrollTop = el.scrollHeight;
  });
  assert.ok(await body.evaluate((el) => el.scrollTop > 0));
  assert.equal((await footer.boundingBox()).y, start.y);
  await footer.locator(".btn-next").click();
  await body.getByText("Inspection 50", { exact: true }).waitFor();
  assert.equal(await body.evaluate((el) => el.scrollTop), 0);
  assert.equal((await footer.boundingBox()).y, start.y);
});
