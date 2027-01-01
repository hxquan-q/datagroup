// Run against a loopback preview with node --test.
// A regular user opens the five shared subject sections and one unauthorized subject.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.SUBJECT_REGULAR_ORIGIN);
const labels = zh;
const subject = {
  id: "quality",
  name: "质量管理",
  description: "质量检验、异常与改进。",
  datasource_id: "ds1",
  datasource_name: "制造数据库",
};
const table = {
  id: "t1",
  name: "orders",
  schema: "sales",
  datasource_id: "ds1",
  description: "销售订单",
  aliases: ["销售单"],
};
const metric = {
  id: "m1",
  subject_id: subject.id,
  code: "first_pass_yield",
  name: "一次通过率",
  description: "Good units divided by total units.",
  fact_schema: "mfg",
  fact_table_name: "units",
  time_field: "captured_at",
  time_zone: "Asia/Shanghai",
  allowed_dimensions: [],
  dimension_mappings: [],
  numerator_expression: "SUM(passed)",
  denominator_expression: "COUNT(*)",
  revision: 1,
};
const term = {
  id: "term1",
  subject_id: subject.id,
  name: "订单",
  aliases: ["销售单"],
  description: "一笔销售订单。",
  relations: [
    {
      id: "rel1",
      term_id: "term1",
      entity_type: "TABLE",
      table_id: "t1",
      table_name: "orders",
      schema: "sales",
    },
  ],
  updated_at: "2026-12-01T08:00:00Z",
};
const concept = {
  id: "concept1",
  subject_id: subject.id,
  name: "订单",
  code: "order",
  definition: "客户下达的一次购买。",
  table_id: "t1",
  primary_key_column: "id",
  display_column: "",
  synonyms: ["销售单"],
};
const pageOf = (data = [], total = data.length) => ({
  data,
  total,
  page: 1,
  size: 20,
  total_pages: total ? 1 : 0,
});
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.SUBJECT_REGULAR_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, { emptyConcepts = false, emptySubjects = false } = {}) {
  const context = await browser.newContext({
    viewport: { width: 1366, height: 768 },
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const errors = [];
  const forbidden = [];
  const responses = [];
  page.on("pageerror", (error) => errors.push(error.message));
  page.on("response", (response) => {
    const url = new URL(response.url());
    if (url.pathname.startsWith("/v1/")) {
      responses.push({
        method: response.request().method(),
        path: url.pathname,
        status: response.status(),
      });
      if (response.status() === 403)
        forbidden.push(`${response.request().method()} ${url.pathname}`);
    }
  });
  await page.addInitScript((locale) => {
    localStorage.setItem("access_token", "regular-fixture");
    localStorage.setItem("locale", locale);
  }, "zh");
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const json = (data, status = 200) => route.fulfill({ status, json: data });
    const size = Number(url.searchParams.get("size")) || 100;
    if (request.method() !== "GET") {
      // No write may be attempted while a regular user browses the shared sections.
      return json({ code: "PM001", message: "forbidden" }, 403);
    }
    if (url.pathname === "/v1/auth/me")
      return json({ id: "employee", name: "employee", display_name: "员工", role: "USER" });
    if (url.pathname === "/v1/system/config") return json({});
    if (url.pathname === "/v1/subjects") return json(pageOf(emptySubjects ? [] : [subject]));
    if (url.pathname === "/v1/subjects/quality") return json(subject);
    if (url.pathname === "/v1/subjects/secret")
      return json({ code: "PM001", message: "forbidden" }, 403);
    if (url.pathname === "/v1/subjects/quality/tables") {
      if (size === 1) return json(pageOf([], 3));
      return json(pageOf([table]));
    }
    if (url.pathname === "/v1/subjects/quality/metrics") {
      if (size === 1) return json(pageOf([], 2));
      return json(pageOf([metric]));
    }
    if (url.pathname === "/v1/metrics/m1") return json(metric);
    if (url.pathname === "/v1/subjects/quality/terms") {
      if (size === 1) return json(pageOf([], 1));
      return json(pageOf([term]));
    }
    if (url.pathname === "/v1/subjects/quality/concepts") {
      if (emptyConcepts) return json(pageOf([]));
      if (size === 1) return json(pageOf([], 1));
      return json(pageOf([concept]));
    }
    if (url.pathname === "/v1/subjects/quality/tables/t1/relation-columns")
      return json([{ name: "id" }, { name: "customer_id" }]);
    if (
      url.pathname === "/v1/subjects/quality/concept-relations" ||
      url.pathname === "/v1/subjects/quality/relations"
    )
      return json(pageOf([]));
    if (url.pathname === "/v1/data-sources/ds1/tables/t1/columns")
      return json(pageOf([{ id: "c1", name: "id", column_type: "bigint", primary_key: true }]));
    if (url.pathname === "/v1/data-sources/ds1/tables/t1/columns/c1/values")
      return json(pageOf([{ id: "v1", value: "ORDER-1", synonyms: [] }]));
    // Restricted endpoints answer 403 if the page ever asks for them.
    if (
      /^\/v1\/validation-cases/.test(url.pathname) ||
      url.pathname.endsWith("/publish-check") ||
      url.pathname === "/v1/mcp-services" ||
      /\/diff$/.test(url.pathname) ||
      /\/data-scope$/.test(url.pathname) ||
      url.pathname.startsWith("/v1/acls/")
    )
      return json({ code: "PM001", message: "forbidden" }, 403);
    return json(pageOf([]));
  });
  return {
    page,
    errors,
    forbidden,
    responses,
    open: (path) => page.goto(new URL(path, origin).href),
  };
}

test("a regular user reads the five shared subject sections without write controls or forbidden requests", async (t) => {
  const f = await fixture(t);
  const { page } = f;

  await f.open("/subjects/quality");
  await page.getByRole("heading", { name: subject.name }).waitFor();
  const sidebar = page.locator(".app-sidebar");
  assert.equal(await sidebar.locator('a[href="/datasources"]').count(), 0);
  assert.equal(await sidebar.locator('a[href="/mcp-services"]').count(), 1);
  assert.equal(await sidebar.locator('a[href="/people"]').count(), 0);
  assert.equal(await sidebar.locator(".is-disabled, [aria-disabled='true']").count(), 0);
  assert.equal(
    await sidebar
      .getByRole("link", { name: labels.layout.side.askableSubjects, exact: true })
      .count(),
    1,
  );
  assert.equal(
    await sidebar.getByRole("link", { name: labels.layout.side.subjects, exact: true }).count(),
    0,
  );
  const startLink = page
    .getByRole("link", { name: labels.workbench.member.start, exact: true })
    .first();
  await startLink.waitFor();
  const destination = new URL(await startLink.getAttribute("href"), origin);
  assert.equal(destination.pathname, "/chat");
  assert.equal(destination.searchParams.get("subject"), subject.id);
  const headerTrail = page
    .getByRole("navigation", { name: labels.common.breadcrumbs })
    .filter({ visible: true })
    .first();
  const breadcrumbRoot = headerTrail.getByRole("link", {
    name: labels.subject.regularTitle,
    exact: true,
  });
  await breadcrumbRoot.waitFor();
  assert.equal(new URL(await breadcrumbRoot.getAttribute("href"), origin).pathname, "/subjects");
  assert.equal(await headerTrail.getByText(labels.subject.title, { exact: true }).count(), 0);
  const nav = page.getByRole("navigation", { name: labels.subjectWorkspace.sectionsLabel });
  assert.deepEqual(
    await nav
      .getByRole("link")
      .evaluateAll((nodes) => nodes.map((node) => node.textContent.trim())),
    [
      labels.subjectWorkspace.tabs.overview,
      labels.subjectWorkspace.assets.tables,
      labels.subjectWorkspace.assets.metrics,
      labels.subjectWorkspace.assets.terms,
      labels.subjectWorkspace.assets.concepts,
    ],
  );
  await page.locator(".asset-stat-value").first().waitFor();
  assert.deepEqual(await page.locator(".asset-stat-value").allTextContents(), ["3", "2", "1", "1"]);
  assert.equal(
    await page.getByText(labels.subjectWorkspace.impact.servicesTitle, { exact: true }).count(),
    0,
  );
  assert.equal(
    await page.getByText(labels.subjectWorkspace.tabs.validation, { exact: true }).count(),
    0,
  );
  assert.equal(
    await page
      .getByRole("button", { name: labels.subjectWorkspace.runValidation, exact: true })
      .count(),
    0,
  );

  await f.open("/subjects/quality/tables");
  const tableName = page.getByRole("button", { name: table.name, exact: true });
  await tableName.waitFor();
  assert.equal(
    await page.getByRole("button", { name: labels.subject.addTable, exact: true }).count(),
    0,
  );
  assert.equal(
    await page
      .getByRole("button", {
        name: labels.subject.linkedTables.removeNamed.replace("{name}", table.name),
        exact: true,
      })
      .count(),
    0,
  );
  await tableName.click();
  const columnsSheet = page.getByRole("dialog", { name: table.name, exact: true });
  await columnsSheet.waitFor();
  await columnsSheet
    .getByText(labels.subject.tableColumns.rowPolicyNote, { exact: true })
    .waitFor();
  await columnsSheet.getByText("id", { exact: true }).first().waitFor();
  await columnsSheet
    .getByRole("button", { name: labels.subject.tableColumns.viewValues, exact: true })
    .click();
  await columnsSheet.getByText("ORDER-1", { exact: true }).waitFor();
  await page.keyboard.press("Escape");

  await f.open("/subjects/quality/metrics");
  await page.getByText(metric.name, { exact: true }).first().waitFor();
  await page.getByRole("heading", { name: metric.name, exact: true }).waitFor();
  await page.getByText(metric.description, { exact: true }).waitFor();
  assert.equal(
    await page
      .getByRole("tab", { name: labels.subjectWorkspace.metrics.evidenceView, exact: true })
      .count(),
    0,
  );
  assert.equal(
    await page.getByRole("button", { name: labels.metric.createButton, exact: true }).count(),
    0,
  );
  assert.equal(
    await page
      .getByRole("button", { name: labels.subjectWorkspace.metrics.dbtImport, exact: true })
      .count(),
    0,
  );

  await f.open("/subjects/quality/terms");
  await page.getByText(term.name, { exact: true }).first().waitFor();
  await page.getByText("sales.orders", { exact: true }).first().waitFor();
  assert.equal(
    await page.getByRole("button", { name: labels.subject.addTerm, exact: true }).count(),
    0,
  );
  assert.equal(
    await page.locator('a[href*="/datasources/ds1/tables"]').count(),
    0,
    "regular users see datasource links as plain text",
  );
  assert.equal(
    await page.getByRole("button", { name: labels.common.edit, exact: true }).count(),
    0,
  );
  assert.equal(
    await page.getByRole("button", { name: labels.common.delete, exact: true }).count(),
    0,
  );

  await f.open("/subjects/quality/concepts");
  await page.getByText(concept.name, { exact: true }).first().waitFor();
  await page.getByText("sales.orders", { exact: true }).first().waitFor();
  assert.equal(
    await page.getByRole("button", { name: labels.ontology.addConcept, exact: true }).count(),
    0,
  );
  assert.equal(
    await page.getByRole("button", { name: labels.ontology.template.title, exact: true }).count(),
    0,
  );
  assert.equal(
    await page.locator('a[href*="/datasources/ds1/tables"]').count(),
    0,
    "concept table names stay plain text",
  );
  assert.equal(
    await page.locator(`a[href*="/subjects/quality/relations"]`).count(),
    0,
    "concept relation links stay plain text",
  );
  assert.equal(
    await page.getByRole("button", { name: labels.common.edit, exact: true }).count(),
    0,
  );
  assert.equal(
    await page.getByRole("button", { name: labels.common.delete, exact: true }).count(),
    0,
  );

  assert.equal(
    await page.getByRole("button", { name: labels.assistantChat.platformTitle }).count(),
    0,
    "the assistant dock entry is hidden for regular users",
  );
  assert.deepEqual(f.forbidden, [], JSON.stringify(f.responses));
  assert.ok(
    f.responses.every((entry) => entry.status < 400),
    JSON.stringify(f.responses),
  );
  assert.deepEqual(f.errors, []);
});

test("a regular user's subject directory shows askable subject copy and contact-admin empty state", async (t) => {
  const f = await fixture(t, { emptySubjects: true });
  const { page } = f;

  await f.open("/subjects");
  await page.getByRole("heading", { level: 1, name: labels.subject.regularTitle }).waitFor();
  await page.getByText(labels.subject.regularNoSubject, { exact: true }).first().waitFor();
  await page.getByText(labels.subject.directory.regularEmptyHint, { exact: true }).waitFor();
  assert.equal(
    await page.getByRole("heading", { level: 1, name: labels.subject.title }).count(),
    0,
  );
  assert.equal(await page.getByText(labels.subject.noSubject, { exact: true }).count(), 0);
  assert.equal(
    await page.getByText(labels.subject.directory.emptyHint, { exact: true }).count(),
    0,
  );
  assert.equal(await page.getByRole("button", { name: labels.subject.createButton }).count(), 0);
  assert.equal(await page.getByPlaceholder(labels.subject.regularSearchPlaceholder).count(), 1);
  assert.equal(
    await page
      .locator(".app-sidebar")
      .getByRole("link", { name: labels.layout.side.askableSubjects, exact: true })
      .count(),
    1,
  );

  assert.deepEqual(
    f.responses.filter((entry) => entry.method !== "GET"),
    [],
  );
  assert.deepEqual(f.forbidden, [], JSON.stringify(f.responses));
  assert.ok(
    f.responses.every((entry) => entry.status < 400),
    JSON.stringify(f.responses),
  );
  assert.deepEqual(f.errors, []);
});

test("a regular user sees a read-only empty state when a subject has no concepts", async (t) => {
  const f = await fixture(t, { emptyConcepts: true });
  await f.open("/subjects/quality/concepts");
  await f.page.getByText(labels.ontology.emptyViewer, { exact: true }).waitFor();
  assert.equal(await f.page.getByText(labels.ontology.empty, { exact: true }).count(), 0);
  assert.equal(
    await f.page.getByRole("button", { name: labels.ontology.addConcept, exact: true }).count(),
    0,
  );
  assert.deepEqual(f.forbidden, []);
  assert.deepEqual(f.errors, []);
});

test("a regular user opening an unauthorized subject sees the unavailable state", async (t) => {
  const f = await fixture(t);
  await f.open("/subjects/secret");
  await f.page.getByRole("heading", { name: labels.subjectWorkspace.detail.unavailable }).waitFor();
  await f.page.getByText(labels.subjectWorkspace.detail.unavailableHint, { exact: true }).waitFor();
  assert.equal(
    await f.page.getByRole("navigation", { name: labels.subjectWorkspace.sectionsLabel }).count(),
    0,
  );
  assert.deepEqual(
    f.responses.filter((entry) => entry.method !== "GET"),
    [],
  );
  assert.deepEqual(
    f.responses.filter((entry) => entry.status === 403).map((entry) => entry.path),
    ["/v1/subjects/secret"],
  );
  assert.deepEqual(f.errors, []);
});
