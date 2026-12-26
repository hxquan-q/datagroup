// Run against a loopback preview: node --test src/components/subject/__tests__/metricEditor.browser.mjs
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.DG_EDITOR_URL || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const beforeRedesign = Boolean(process.env.DG_EDITOR_BEFORE);
const screenshots = process.env.DG_EDITOR_SHOTS;
const subject = { id: "quality", name: "Quality engineering", data_source_id: "warehouse" };
const metric = {
  id: "fpy",
  code: "first_pass_yield",
  subject_id: subject.id,
  concept_id: "concept-quality",
  data_source_id: "warehouse",
  name: "First pass yield",
  description: "Passed without rework divided by all units.",
  aliases: ["FPY", "first pass"],
  owner: "Quality team",
  grain: "day",
  time_field: "inspected_at",
  time_zone: "Europe/Berlin",
  fact_schema: "manufacturing",
  fact_table_name: "production_samples",
  numerator_expression: "SUM(passed_without_rework)",
  denominator_expression: "COUNT(*)",
  first_pass_dedup: { partition_columns: ["serial_number"], order_columns: ["inspected_at"] },
  allowed_dimensions: ["plant", "production_line"],
  permission_dimension: "plant",
  dimension_mappings: [
    {
      name: "plant",
      schema: "reference",
      table_name: "factories",
      column: "code",
      description: "Data grant key",
    },
    { name: "production_line", schema: "reference", table_name: "lines", column: "code" },
  ],
  sql_template: "SELECT count(*) FROM manufacturing.production_samples",
  parameters: [{ name: "shift", type: "string", required: true, default_value: "day" }],
  timeout: 95,
  max_rows: 2710,
};
const results = (data) => ({ data, total: data.length, total_pages: 1 });
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.DG_EDITOR_CHROMIUM });
  if (screenshots) await mkdir(screenshots, { recursive: true });
});
after(() => browser?.close());

async function visit(
  t,
  { mobile = false, creating = false, foreign = false, failFirstSave = false } = {},
) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1366, height: 900 },
    colorScheme: mobile ? "dark" : "light",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const i18n = mobile ? zh : en;
  const writes = [];
  const errors = [];
  let saved = { ...metric };
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(
    (locale) => {
      localStorage.setItem("access_token", "local-fixture");
      localStorage.setItem("locale", locale);
    },
    mobile ? "zh" : "en",
  );
  await page.route("**/v1/**", async (route) => {
    const req = route.request();
    const name = new URL(req.url()).pathname;
    const json = (data) => route.fulfill({ json: data });
    if (
      ["POST", "PUT"].includes(req.method()) &&
      /^\/v1\/(subjects\/quality\/metrics|metrics\/fpy)$/.test(name)
    ) {
      const payload = req.postDataJSON();
      writes.push({ method: req.method(), payload });
      if (failFirstSave && writes.length === 1) {
        return route.fulfill({ status: 409, json: { message: "Metric code already in use." } });
      }
      saved = { ...saved, ...payload };
      return json({ id: metric.id });
    }
    switch (name) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester", role: "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/subjects/quality":
        return json(subject);
      case "/v1/subjects/quality/ontology/concepts":
      case "/v1/subjects/quality/concepts":
        return json(results([{ id: "concept-quality", code: "quality", name: "Quality" }]));
      case "/v1/subjects/quality/metrics":
        return json(results([saved]));
      case "/v1/metrics/fpy":
        return json(foreign ? { ...saved, subject_id: "another" } : saved);
      case "/v1/subjects/quality/publish-check":
        return json({ blockers: [], warnings: [] });
      case "/v1/subjects/quality/tables":
        return json(
          results([
            { id: "t-factories", name: "factories", schema: "reference" },
            { id: "t-plant-factories", name: "factories", schema: "manufacturing" },
            { id: "t-plants", name: "plants", schema: "reference" },
          ]),
        );
      case "/v1/subjects/quality/tables/t-factories/relation-columns":
        return json([
          { name: "code", column_type: "varchar", foreign_key: false },
          { name: "region", column_type: "varchar", foreign_key: false },
        ]);
      case "/v1/subjects/quality/tables/t-plant-factories/relation-columns":
        return json([{ name: "site_code", column_type: "varchar", foreign_key: false }]);
      default:
        return json(results([]));
    }
  });
  await page.goto(
    new URL(`/subjects/quality/metrics/${creating ? "new" : metric.id}`, origin).href,
    { waitUntil: "domcontentloaded" },
  );
  await page
    .getByRole("heading", {
      level: 1,
      name: creating ? i18n.metric.createTitle : foreign ? i18n.metric.editTitle : metric.name,
    })
    .waitFor();
  return { page, i18n, writes, errors };
}

async function shot(page, file) {
  if (!screenshots) return;
  await page.locator(".el-loading-mask:visible").waitFor({ state: "hidden", timeout: 3000 });
  await page.screenshot({ path: path.join(screenshots, file), animations: "disabled" });
}

for (const mobile of [false, true]) {
  const mode = mobile ? "mobile" : "desktop";
  test(`${mode} rendering and edit round trip`, async (t) => {
    const { page, i18n, writes, errors } = await visit(t, { mobile });
    await page.getByPlaceholder(i18n.metric.namePlaceholder).waitFor();
    if (beforeRedesign) {
      await shot(page, `metric-editor-before-${mode}.png`);
      return;
    }
    const save = page.getByRole("button", { name: i18n.common.save, exact: true });
    assert.equal(await save.isVisible(), true);
    assert.equal(await save.isDisabled(), true);
    assert.equal(
      await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
      true,
    );
    await shot(page, `metric-editor-after-${mode}.png`);
    const panel = page.getByRole("tab", { name: i18n.metric.editor.dimensionsTab });
    await panel.click();
    await page.getByLabel(i18n.metric.dimensionName, { exact: true }).first().waitFor();
    assert.equal(
      await page.getByLabel(i18n.metric.dimensionName, { exact: true }).first().inputValue(),
      "plant",
    );
    await shot(page, `metric-editor-dimensions-${mode}.png`);
    await page.getByRole("tab", { name: i18n.metric.editor.identityTab }).click();
    await page
      .getByRole("textbox", { name: i18n.common.name, exact: true })
      .fill("First pass yield revised");
    await save.click();
    await page.waitForURL(/\/subjects\/quality\/metrics\?metric=fpy/);
    assert.equal(writes.length, 1);
    assert.equal(writes[0].method, "PUT");
    assert.equal(writes[0].payload.code, undefined);
    for (const key of [
      "aliases",
      "time_zone",
      "timeout",
      "max_rows",
      "allowed_dimensions",
      "dimension_mappings",
      "first_pass_dedup",
      "permission_dimension",
      "concept_id",
      "parameters",
      "sql_template",
    ]) {
      assert.deepEqual(writes[0].payload[key], metric[key], key);
    }
    assert.deepEqual(errors, []);
  });
}

if (!beforeRedesign) {
  test("new metric validation switches tabs, focuses the field and keeps a failed submission", async (t) => {
    const { page, i18n, writes } = await visit(t, { creating: true, failFirstSave: true });
    const save = page.getByRole("button", { name: i18n.common.save, exact: true });
    await save.click();
    const code = page.getByRole("textbox", { name: i18n.metric.code, exact: true });
    assert.ok(await code.evaluate((element) => element === document.activeElement));
    assert.equal(await code.getAttribute("aria-invalid"), "true");
    await code.fill("new_quality");
    await page
      .getByRole("textbox", { name: i18n.common.name, exact: true })
      .fill("New quality metric");
    await save.click();
    const measure = page.getByRole("textbox", { name: i18n.metric.measureExpression, exact: true });
    await measure.waitFor();
    assert.ok(await measure.evaluate((element) => element === document.activeElement));
    await measure.fill("COUNT(*)");
    await page
      .getByRole("textbox", { name: i18n.metric.factTable, exact: true })
      .fill("production_samples");
    await page.getByRole("tab", { name: i18n.metric.editor.executionTab }).click();
    const parameters = page.getByRole("textbox", { name: i18n.metric.parametersJson, exact: true });
    await parameters.fill("{}");
    await save.click();
    assert.ok(await parameters.evaluate((element) => element === document.activeElement));
    assert.equal(writes.length, 0);
    await parameters.fill('[{"name":"shift","type":"string"}]');
    await save.click();
    await page.getByText("Metric code already in use.", { exact: true }).first().waitFor();
    assert.equal(await parameters.inputValue(), '[{"name":"shift","type":"string"}]');
    await save.click();
    await page.waitForURL(/\/subjects\/quality\/metrics\?metric=fpy/);
    assert.equal(writes.length, 2);
    assert.equal(writes[1].method, "POST");
  });

  test("mapping columns come from registered metadata and unlisted values stay unchanged", async (t) => {
    const { page, i18n, writes, errors } = await visit(t);
    await page.getByRole("tab", { name: i18n.metric.editor.dimensionsTab }).click();
    const column = page.locator("#metric-mapping-0-column");
    await column.click();
    await page
      .locator(".ep-select-dropdown__item:visible", { hasText: "region · varchar" })
      .click();
    const rows = page.locator(".mapping-row");
    const unlisted = i18n.metric.editor.mappingUnlisted.replace("{name}", "lines");
    await rows.nth(1).getByText(unlisted, { exact: true }).waitFor();
    assert.equal(await rows.nth(0).getByText("reference.factories", { exact: true }).count(), 1);
    await page.getByRole("button", { name: i18n.common.save, exact: true }).click();
    await page.waitForURL(/\/subjects\/quality\/metrics\?metric=fpy/);
    assert.equal(writes.length, 1);
    assert.deepEqual(writes[0].payload.dimension_mappings, [
      { ...metric.dimension_mappings[0], column: "region" },
      metric.dimension_mappings[1],
    ]);
    assert.deepEqual(errors, []);
  });

  test("a typed table name resolves same-name tables through the fact schema", async (t) => {
    const { page, i18n, writes, errors } = await visit(t);
    await page.getByRole("tab", { name: i18n.metric.editor.dimensionsTab }).click();
    await page.locator("#metric-mapping-add").click();
    await page.locator("#metric-mapping-2-name").fill("site");
    const table = page.locator("#metric-mapping-2-table_name");
    await table.click();
    await table.fill("factories");
    await table.press("Enter");
    const row = page.locator(".mapping-row").nth(2);
    await row.getByText("manufacturing.factories", { exact: true }).waitFor();
    await page.locator("#metric-mapping-2-column").click();
    await page
      .locator(".ep-select-dropdown__item:visible", { hasText: "site_code · varchar" })
      .click();
    await page.getByRole("button", { name: i18n.common.save, exact: true }).click();
    await page.waitForURL(/\/subjects\/quality\/metrics\?metric=fpy/);
    assert.deepEqual(writes[0].payload.dimension_mappings, [
      ...metric.dimension_mappings,
      {
        name: "site",
        schema: "manufacturing",
        table_name: "factories",
        column: "site_code",
        description: "",
      },
    ]);
    assert.deepEqual(errors, []);
  });

  test("a typed table name keeps the schema already typed in its row", async (t) => {
    const { page, i18n, writes, errors } = await visit(t);
    await page.getByRole("tab", { name: i18n.metric.editor.dimensionsTab }).click();
    await page.locator("#metric-mapping-add").click();
    await page.locator("#metric-mapping-2-name").fill("plant_name");
    await page.locator("#metric-mapping-2-schema").fill("staging");
    const table = page.locator("#metric-mapping-2-table_name");
    await table.click();
    await table.fill("plants");
    await table.press("Enter");
    const row = page.locator(".mapping-row").nth(2);
    const unlisted = i18n.metric.editor.mappingUnlisted.replace("{name}", "plants");
    await row.getByText(unlisted, { exact: true }).waitFor();
    assert.equal(await page.locator("#metric-mapping-2-schema").inputValue(), "staging");
    await page.locator("#metric-mapping-2-column").fill("name");
    await page.getByRole("button", { name: i18n.common.save, exact: true }).click();
    await page.waitForURL(/\/subjects\/quality\/metrics\?metric=fpy/);
    assert.deepEqual(writes[0].payload.dimension_mappings, [
      ...metric.dimension_mappings,
      {
        name: "plant_name",
        schema: "staging",
        table_name: "plants",
        column: "name",
        description: "",
      },
    ]);
    assert.deepEqual(errors, []);
  });

  test("an incomplete mapping focuses its table picker and accepts typed values", async (t) => {
    const { page, i18n, writes } = await visit(t, { creating: true });
    await page.getByRole("textbox", { name: i18n.metric.code, exact: true }).fill("shift_total");
    await page.getByRole("textbox", { name: i18n.common.name, exact: true }).fill("Shift total");
    await page.getByRole("tab", { name: i18n.metric.editor.calculationTab }).click();
    await page
      .getByRole("textbox", { name: i18n.metric.measureExpression, exact: true })
      .fill("COUNT(*)");
    await page
      .getByRole("textbox", { name: i18n.metric.factTable, exact: true })
      .fill("production_samples");
    await page.getByRole("tab", { name: i18n.metric.editor.dimensionsTab }).click();
    await page.locator("#metric-mapping-add").click();
    await page.locator("#metric-mapping-0-name").fill("shift");
    const save = page.getByRole("button", { name: i18n.common.save, exact: true });
    await save.click();
    const table = page.locator("#metric-mapping-0-table_name");
    assert.ok(await table.evaluate((element) => element === document.activeElement));
    assert.equal(writes.length, 0);
    await table.fill("shift_calendar");
    await table.press("Enter");
    await page.locator("#metric-mapping-0-column").fill("shift_code");
    await save.click();
    await page.waitForURL(/\/subjects\/quality\/metrics\?metric=fpy/);
    assert.equal(writes.length, 1);
    assert.deepEqual(writes[0].payload.dimension_mappings, [
      {
        name: "shift",
        schema: "",
        table_name: "shift_calendar",
        column: "shift_code",
        description: "",
      },
    ]);
  });

  test("a cross-subject metric cannot be edited through a deep link", async (t) => {
    const { page, i18n, writes } = await visit(t, { foreign: true }).catch(async () => {
      throw new Error("The editor did not leave the foreign metric hidden");
    });
    assert.equal(
      await page.getByRole("button", { name: i18n.common.save, exact: true }).isDisabled(),
      true,
    );
    assert.equal(writes.length, 0);
  });
}
