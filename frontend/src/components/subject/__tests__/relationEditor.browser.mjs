// Run with node --test against the loopback preview built for this revision.
import assert from "node:assert/strict";
import path from "node:path";
import { mkdir } from "node:fs/promises";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.RELATION_EDITOR_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const baseline = Boolean(process.env.RELATION_EDITOR_BEFORE);
const graphBaseline = process.env.RELATION_GRAPH_BEFORE === "1";
const shots = process.env.RELATION_EDITOR_SHOTS;
const topic = {
  id: "quality",
  name: "Production analytics",
  datasource_id: "factory",
  datasource_name: "Warehouse",
};
const tables = [
  { id: "orders-old", name: "orders_archive", schema: "archive" },
  { id: "orders", name: "orders", schema: "production" },
  {
    id: "parts",
    name: "production_component_inventory_with_very_long_table_identifier",
    schema: "production",
  },
  { id: "customers", name: "customers", schema: "reference" },
].map((table) => ({ ...table, datasource_id: topic.datasource_id }));
const existing = {
  id: "order-customer",
  name: "customer_id -> id",
  subject_id: topic.id,
  fact_table_id: "orders",
  fact_table_name: "orders",
  fact_column: "customer_id",
  dimension_table_id: "customers",
  dimension_table_name: "customers",
  dimension_column: "id",
  cardinality: "MANY_TO_ONE",
  owner: "Modeling team",
  description: "Master customer key",
  revision: 2,
};
const metadata = {
  "orders-old": [{ name: "archive_key", column_type: "bigint" }],
  orders: [
    { name: "customer_id", column_type: "bigint" },
    { name: "alternate_id", column_type: "bigint" },
  ],
  parts: [{ name: "supplier_id", column_type: "bigint" }],
  customers: [
    { name: "id", column_type: "bigint" },
    { name: "alternate_key", column_type: "text" },
  ],
};
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.RELATION_EDITOR_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

function responsePage(rows, size) {
  return {
    data: rows.slice(0, size),
    total: rows.length,
    page: 1,
    size,
    total_pages: Math.ceil(rows.length / size),
  };
}

async function fixture(
  t,
  {
    width = 1440,
    mobile = false,
    viewer = false,
    waitForAccess,
    waitForRecommendations,
    failList = false,
    failColumns = false,
    failSave = false,
    failRecommendations = false,
    extraTables = [],
    extraRelations = [],
    recommendations = [],
  } = {},
) {
  const context = await browser.newContext({
    viewport: { width, height: mobile ? 844 : 900 },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12500);
  const locale = mobile ? zh : en;
  const errors = [];
  const calls = [];
  const writes = [];
  const recommendationReads = [];
  let canEdit = !viewer;
  const rows = [{ ...existing }, ...extraRelations];
  const subjectTables = [...tables, ...extraTables];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("locale", lang);
      localStorage.setItem("access_token", "synthetic");
    },
    mobile ? "zh" : "en",
  );
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const pathname = url.pathname;
    const method = request.method();
    if (url.origin !== origin.origin) return route.abort();
    if (!pathname.startsWith("/v1/")) return route.continue();
    const json = (data) => route.fulfill({ json: data });
    if (pathname === "/v1/auth/me") return json({ id: "test", name: "Tester", role: "ADMIN" });
    if (pathname === "/v1/subjects/quality") return json(topic);
    if (pathname === "/v1/acls/SUBJECT/quality" && method === "HEAD") {
      if (waitForAccess) await waitForAccess;
      return route.fulfill({ status: canEdit ? 200 : 403, contentType: "application/json" });
    }
    if (pathname === "/v1/subjects/quality/relations/recommendations") {
      const authorized = canEdit;
      recommendationReads.push({ authorized });
      if (waitForRecommendations) await waitForRecommendations;
      if (failRecommendations) {
        failRecommendations = false;
        return route.fulfill({ status: 503, json: {} });
      }
      return authorized ? json(recommendations) : route.fulfill({ status: 403, json: {} });
    }
    if (pathname === "/v1/subjects/quality/relations" && method === "GET") {
      const size = Number(url.searchParams.get("size")) || 20;
      if (size === 20 && failList) {
        failList = false;
        return route.fulfill({ status: 503, json: {} });
      }
      return json(responsePage(rows, size));
    }
    if (pathname === "/v1/subjects/quality/tables") {
      return json(responsePage(subjectTables, Number(url.searchParams.get("size")) || 100));
    }
    if (pathname.endsWith("/relation-columns")) {
      const id = pathname.split("/").at(-2);
      calls.push(id);
      if (id === "orders-old") await new Promise((r) => setTimeout(r, 750));
      if (id === "customers" && failColumns) {
        failColumns = false;
        return route.fulfill({ status: 503, json: {} });
      }
      return json(metadata[id] ?? []);
    }
    if (pathname === "/v1/subjects/quality/relations" && method === "POST") {
      const body = request.postDataJSON();
      writes.push(["POST", body]);
      if (viewer) return route.fulfill({ status: 403, json: {} });
      if (failSave) {
        failSave = false;
        return route.fulfill({
          status: 400,
          json: { message: "A synthetic duplicate relation was rejected." },
        });
      }
      rows.push({ ...existing, ...body, id: "saved-new" });
      return json({ id: "saved-new" });
    }
    if (pathname === "/v1/relations/order-customer" && method === "PUT") {
      const body = request.postDataJSON();
      writes.push(["PUT", body]);
      Object.assign(rows[0], body, { revision: 3 });
      return json({ id: "order-customer" });
    }
    if (pathname === "/v1/system/config") return json({});
    return json({ data: [], total: 0 });
  });
  return {
    page,
    locale,
    errors,
    calls,
    writes,
    recommendationReads,
    revokeEdit: () => {
      canEdit = false;
    },
    open: () =>
      page.goto(new URL("/subjects/quality/relations?relation_view=table&q=kept", origin).href),
    dialog: (edit = false) =>
      page.getByRole("dialog", {
        name: edit ? locale.relation.editTitle : locale.relation.createTitle,
      }),
    create: () => page.getByRole("button", { name: locale.relation.createButton, exact: true }),
  };
}

async function capture(page, name) {
  if (!shots) return;
  await page.locator(".ep-loading-mask:visible").first().waitFor({ state: "hidden" });
  await page.screenshot({
    path: path.join(shots, `relation-editor-${baseline ? "before" : "after"}-${name}.png`),
    animations: "disabled",
  });
}

for (const config of [{ width: 1440 }, { width: 1024 }, { width: 390, mobile: true }]) {
  test(`relation workspace and editor at ${config.width}px`, async (t) => {
    const f = await fixture(t, config);
    const { page, locale } = f;
    await f.open();
    if (baseline)
      await page.locator(".ep-radio-button").filter({ hasText: locale.relation.tableView }).click();
    await page.getByText("customer_id", { exact: true }).first().waitFor();
    await capture(page, `list-${config.width}`);
    await f.create().click();
    const editor = f.dialog();
    await editor.waitFor();
    await capture(page, `editor-${config.width}`);
    if (baseline) return;
    const { x, width } = await editor.boundingBox();
    assert.ok(x >= 0 && x + width <= config.width);
    assert.equal(await editor.evaluate((el) => el.scrollWidth <= el.clientWidth), true);
    const save = editor.getByRole("button", { name: locale.common.save, exact: true });
    const saveRect = await save.boundingBox();
    assert.ok(saveRect.y >= 0 && saveRect.y + saveRect.height <= (config.mobile ? 844 : 900));
    await save.click();
    const first = editor.getByRole("combobox", { name: locale.relation.factTable, exact: true });
    assert.equal(await first.evaluate((el) => document.activeElement === el), true);
    await first.press("ArrowDown");
    await editor.getByRole("option", { name: "production.orders", exact: true }).waitFor();
    await page.keyboard.press("Escape");
    await editor
      .getByRole("option", { name: "production.orders", exact: true })
      .waitFor({ state: "hidden" });
    await editor.waitFor();
    await page.keyboard.press("Escape");
    await editor.waitFor({ state: "hidden" });
    assert.equal(await f.create().evaluate((el) => document.activeElement === el), true);
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
  });
}

async function openOptions(dialog, label) {
  const control = dialog.getByRole("combobox", { name: label, exact: true });
  const id = await control.getAttribute("id");
  await dialog.page().waitForFunction((key) => {
    const input = document.getElementById(key);
    return (
      input && !input.hasAttribute("disabled") && input.getAttribute("aria-disabled") !== "true"
    );
  }, id);
  await control.press("ArrowDown");
}

async function setOption(dialog, label, option) {
  await openOptions(dialog, label);
  await dialog.getByRole("option", { name: option }).click();
}

if (!baseline) {
  test("late columns stay scoped, field errors retry independently, server failure preserves the draft", async (t) => {
    const f = await fixture(t, { failColumns: true, failSave: true });
    const { page, locale, calls, writes } = f;
    await f.open();
    await f.create().click();
    const editor = f.dialog();
    await setOption(editor, locale.relation.dimensionTable, "reference.customers");
    await editor.getByText(locale.relation.editor.columnsFailed, { exact: true }).waitFor();
    await editor.getByRole("button", { name: locale.relation.editor.retry, exact: true }).click();
    const dim = editor.getByRole("combobox", {
      name: locale.relation.dimensionColumn,
      exact: true,
    });
    await dim.waitFor();
    await setOption(editor, locale.relation.dimensionColumn, /^id · bigint$/);
    await setOption(editor, locale.relation.factTable, "archive.orders_archive");
    await setOption(editor, locale.relation.factTable, "production.orders");
    await openOptions(editor, locale.relation.factColumn);
    const field = editor.getByRole("option", { name: "customer_id · bigint", exact: true });
    await field.waitFor();
    await page.waitForTimeout(850);
    assert.equal(await editor.getByRole("option", { name: /archive_key/ }).count(), 0);
    await field.click();
    await editor.getByText("reference.customers.id", { exact: true }).waitFor();
    await editor.getByText("production.orders.customer_id", { exact: true }).waitFor();
    await editor
      .getByText(locale.relation.editor.cardinalities.MANY_TO_ONE, { exact: true })
      .waitFor();
    await capture(page, "selected-1440");
    await editor.getByRole("button", { name: locale.common.save, exact: true }).click();
    await editor
      .getByText("A synthetic duplicate relation was rejected.", { exact: true })
      .waitFor();
    assert.equal(writes.length, 1);
    await editor.getByText("reference.customers.id", { exact: true }).waitFor();
    await editor.getByRole("button", { name: locale.common.save, exact: true }).click();
    await editor.waitFor({ state: "hidden" });
    assert.ok(calls.includes("orders-old") && calls.includes("orders"));
    assert.deepEqual(
      writes.map(([, body]) => body),
      Array(2).fill({
        cardinality: "MANY_TO_ONE",
        dimension_table_id: "customers",
        dimension_column: "id",
        fact_table_id: "orders",
        fact_column: "customer_id",
      }),
    );
  });

  test("edit keeps table identities locked and only submits supported patch fields", async (t) => {
    const f = await fixture(t);
    const { page, locale, writes } = f;
    await f.open();
    await page.getByRole("button", { name: locale.common.edit, exact: true }).click();
    const editor = f.dialog(true);
    await editor.waitFor();
    assert.equal(
      await editor.getByRole("combobox", { name: locale.relation.factTable, exact: true }).count(),
      0,
    );
    await editor.getByText("production.orders", { exact: true }).waitFor();
    await editor.getByText("reference.customers", { exact: true }).waitFor();
    const owner = editor.getByRole("textbox", { name: locale.relation.owner, exact: true });
    assert.equal(await owner.inputValue(), "Modeling team");
    await owner.fill("Quality engineering");
    await editor.getByRole("button", { name: locale.common.save, exact: true }).click();
    await editor.waitFor({ state: "hidden" });
    assert.deepEqual(writes, [
      [
        "PUT",
        {
          cardinality: "MANY_TO_ONE",
          owner: "Quality engineering",
          description: "Master customer key",
          fact_column: "customer_id",
          dimension_column: "id",
        },
      ],
    ]);
  });

  test("mobile can use both field menus while preserving the visible save action", async (t) => {
    const f = await fixture(t, { width: 390, mobile: true });
    const { locale } = f;
    await f.open();
    await f.create().click();
    const editor = f.dialog();
    await setOption(editor, locale.relation.factTable, "production.orders");
    await setOption(editor, locale.relation.factColumn, "customer_id · bigint");
    await setOption(editor, locale.relation.dimensionTable, "reference.customers");
    await setOption(editor, locale.relation.dimensionColumn, "id · bigint");
    const save = editor.getByRole("button", { name: locale.common.save, exact: true });
    const rect = await save.boundingBox();
    assert.ok(rect.y >= 0 && rect.y + rect.height <= 844);
    await capture(f.page, "selected-390");
    await save.click();
    await editor.waitFor({ state: "hidden" });
    assert.equal(f.writes.length, 1);
  });

  test("relation list can retry and a viewer can browse without edit controls", async (t) => {
    const f = await fixture(t, { viewer: true, failList: true });
    const { page, locale } = f;
    await f.open();
    await page.getByRole("heading", { name: locale.relation.editor.listFailed }).waitFor();
    await page.getByRole("button", { name: locale.relation.editor.retry, exact: true }).click();
    await page.getByText("customer_id", { exact: true }).first().waitFor();
    await page.getByText(locale.subject.linkedTables.readOnly, { exact: true }).waitFor();
    assert.equal(await f.create().count(), 0);
    assert.equal(
      await page.getByRole("button", { name: locale.common.edit, exact: true }).count(),
      0,
    );
    await page.getByRole("tab", { name: locale.relation.graphView, exact: true }).click();
    await page.getByText(locale.relation.inspector, { exact: true }).waitFor();
    assert.equal(new URL(page.url()).searchParams.get("q"), "kept");
  });
}

test("graph legend hides one edge kind and a column search keeps only edges on that column", async (t) => {
  const { page, locale } = await fixture(t, {
    extraRelations: [
      {
        ...existing,
        id: "order-part",
        name: "part_id -> id",
        fact_column: "part_id",
        dimension_table_id: "parts",
        dimension_table_name: "production_component_inventory_with_very_long_table_identifier",
      },
    ],
    recommendations: [
      {
        fact_table_id: "orders",
        fact_table_name: "orders",
        fact_column: "alternate_id",
        dimension_table_id: "customers",
        dimension_table_name: "customers",
        dimension_column: "alternate_key",
        cardinality: "MANY_TO_ONE",
        source: "FOREIGN_KEY",
      },
    ],
  });
  await page.goto(new URL("/subjects/quality/relations?relation_view=graph", origin).href);
  const canvas = page.locator(".relation-canvas");
  const edges = canvas.locator(".vue-flow__edge");
  const node = (id) => canvas.locator(`.vue-flow__node-table[data-id="${id}"]`);
  const stats = (n) => canvas.getByText(`${n}/4 ${locale.relation.graphTables}`, { exact: true });
  const kind = (key, count) =>
    page.getByRole("button", { name: `${locale.relation.graphKind[key]} ${count}`, exact: true });
  await kind("physical", 1).waitFor();
  await stats(4).waitFor();

  const search = page.getByPlaceholder(locale.relation.searchTables, { exact: true });
  await search.fill("part_id");
  await stats(2).waitFor();
  await node("parts").waitFor();
  await node("customers").waitFor({ state: "detached" });
  await search.fill("");
  await stats(4).waitFor();

  await node("customers").locator(".table-node-header").click();
  await canvas.getByRole("button", { name: /^reference\.customers ×$/ }).waitFor();
  const confirmed = kind("confirmed", 2);
  await confirmed.press("Enter");
  assert.equal(await confirmed.getAttribute("aria-pressed"), "false");
  assert.equal(await kind("physical", 1).getAttribute("aria-pressed"), "true");
  await canvas
    .getByRole("button", { name: /^reference\.customers ×$/ })
    .waitFor({ state: "detached" });
  await page.waitForFunction(
    () => document.querySelectorAll(".relation-canvas .vue-flow__edge").length === 1,
  );
  await confirmed.press("Enter");
  await page.waitForFunction(
    () => document.querySelectorAll(".relation-canvas .vue-flow__edge").length >= 2,
  );
  assert.equal(await confirmed.getAttribute("aria-pressed"), "true");
  assert.ok((await edges.count()) >= 2);
});

for (const mobile of [false, true]) {
  test(`readonly relation graph uses current search and node focus on ${mobile ? 390 : 1440}px`, async (t) => {
    const { page, locale, calls, writes, errors, recommendationReads } = await fixture(t, {
      width: mobile ? 390 : 1440,
      mobile,
      viewer: true,
    });
    const width = mobile ? 390 : 1440;
    const forbiddenRead = graphBaseline
      ? page.waitForResponse((response) => response.url().includes("/relations/recommendations"))
      : undefined;
    await page.goto(new URL("/subjects/quality/relations?relation_view=graph", origin).href);
    await page.getByText(locale.subject.linkedTables.readOnly, { exact: true }).waitFor();
    if (forbiddenRead) assert.equal((await forbiddenRead).status(), 403);
    const recommend = page.getByRole("button", {
      name: locale.relation.recommendButton,
      exact: true,
    });
    assert.equal(await recommend.count(), graphBaseline ? 1 : 0);
    const canvas = page.locator(".relation-canvas");
    const allNodes = canvas.locator(".vue-flow__node-table");
    const order = canvas.locator('.vue-flow__node-table[data-id="orders"]');
    const archived = canvas.locator('.vue-flow__node-table[data-id="orders-old"]');
    const stats = (n) => canvas.getByText(`${n}/4 ${locale.relation.graphTables}`, { exact: true });
    await order.waitFor();
    await stats(4).waitFor();
    await canvas.locator(".vue-flow__edge").first().waitFor();
    assert.equal(await allNodes.count(), 4);
    const search = page.getByPlaceholder(locale.relation.searchTables, { exact: true });
    await search.fill("orders_archive");
    await stats(1).waitFor();
    await order.waitFor({ state: "detached" });
    await archived.waitFor();
    assert.equal(await allNodes.count(), 1);
    assert.equal(await canvas.locator(".vue-flow__edge").count(), 0);

    await search.fill("");
    await stats(4).waitFor();
    await order.waitFor();
    const focus = canvas.getByRole("button", { name: /^production\.orders ×$/ });
    const column = order.locator(".table-column-row", { hasText: "customer_id" });
    await order.locator(".table-node-header").click();
    await focus.waitFor();
    await column.waitFor();
    assert.ok((await order.getAttribute("class")).includes("relation-node-focused"));
    assert.equal(await order.locator(".table-column-row").count(), 1);
    await focus.press("Enter");
    await focus.waitFor({ state: "hidden" });
    await order.press("Enter");
    await focus.waitFor();
    await column.waitFor();
    assert.equal(
      await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
      true,
    );
    assert.ok(calls.every((id) => id === "orders" || id === "customers"));
    assert.deepEqual(recommendationReads, graphBaseline ? [{ authorized: false }] : []);
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
    if (shots) await capture(page, "relation-graph-readonly-" + width);
  });
}

if (!graphBaseline) {
  test("editor graph recommendations start only after EDIT is confirmed and cancel on revocation", async (t) => {
    const access = Promise.withResolvers();
    const items = Promise.withResolvers();
    t.after(() => {
      access.resolve();
      items.resolve();
    });
    const { page, locale, recommendationReads, revokeEdit, writes, errors } = await fixture(t, {
      waitForAccess: access.promise,
      waitForRecommendations: items.promise,
    });
    await page.goto(new URL("/subjects/quality/relations?relation_view=graph", origin).href);
    const graph = page.locator(".relation-canvas");
    await graph.locator(".vue-flow__edge").first().waitFor();
    assert.deepEqual(recommendationReads, []);
    const recommend = page.getByRole("button", {
      name: locale.relation.recommendButton,
      exact: true,
    });
    assert.equal(await recommend.count(), 0);

    const started = page.waitForRequest((request) =>
      request.url().includes("/relations/recommendations"),
    );
    access.resolve();
    await started;
    await recommend.waitFor();

    const aborted = page.waitForEvent("requestfailed", {
      predicate: (request) => request.url().includes("/relations/recommendations"),
    });
    revokeEdit();
    await page.getByRole("button", { name: locale.common.refresh, exact: true }).click();
    await page.getByText(locale.subject.linkedTables.readOnly, { exact: true }).waitFor();
    await aborted;
    assert.equal(await recommend.count(), 0);
    assert.deepEqual(recommendationReads, [{ authorized: true }]);
    items.resolve();
    await graph.locator(".vue-flow__edge").first().waitFor();
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });

  test("editor table recommendations load only after opening them", async (t) => {
    const { page, locale, open, recommendationReads, writes, errors } = await fixture(t);
    await open();
    const recommend = page.getByRole("button", {
      name: locale.relation.recommendButton,
      exact: true,
    });
    await recommend.waitFor();
    assert.deepEqual(recommendationReads, []);
    const sent = page.waitForResponse((response) =>
      response.url().includes("/relations/recommendations"),
    );
    await recommend.press("Enter");
    assert.equal((await sent).status(), 200);
    await page.getByRole("dialog", { name: locale.relation.recommendTitle }).waitFor();
    assert.deepEqual(recommendationReads, [{ authorized: true }]);
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

test("same-named tables in different schemas stay distinct and link to their exact column", async (t) => {
  const { page, locale, errors } = await fixture(t, {
    extraTables: [
      { id: "orders-staging", name: "orders", schema: "staging", datasource_id: "factory" },
    ],
    extraRelations: [
      {
        ...existing,
        id: "staging-customer",
        fact_table_id: "orders-staging",
        fact_column: "buyer_id",
      },
    ],
  });
  await page.goto(new URL("/subjects/quality/relations?relation_view=table", origin).href);
  const staging = page.getByRole("link", { name: "staging.orders", exact: true });
  await staging.waitFor();
  assert.equal(
    await staging.getAttribute("href"),
    "/datasources/factory/tables?table=orders-staging&column=buyer_id",
  );
  const production = page.getByRole("link", { name: "production.orders", exact: true });
  assert.equal(
    await production.getAttribute("href"),
    "/datasources/factory/tables?table=orders&column=customer_id",
  );
  assert.equal(await page.getByRole("link", { name: "orders", exact: true }).count(), 0);

  await page.getByRole("tab", { name: locale.relation.graphView, exact: true }).click();
  const canvas = page.locator(".relation-canvas");
  const stats = (n) => canvas.getByText(`${n}/5 ${locale.relation.graphTables}`, { exact: true });
  await stats(5).waitFor();
  const header = (id) =>
    canvas.locator(`.vue-flow__node-table[data-id="${id}"] .table-name`).textContent();
  assert.equal((await header("orders-staging")).trim(), "staging.orders");
  assert.equal((await header("orders")).trim(), "production.orders");

  await page.getByPlaceholder(locale.relation.searchTables, { exact: true }).fill("staging.");
  await stats(2).waitFor();
  await page.waitForFunction(
    () => document.querySelectorAll(".relation-canvas .vue-flow__edge").length === 1,
  );
  await canvas.locator(".vue-flow__edge").first().dispatchEvent("click");
  const fact = page.getByRole("link", { name: "staging.orders", exact: true });
  await fact.waitFor();
  assert.equal(
    await fact.getAttribute("href"),
    "/datasources/factory/tables?table=orders-staging&column=buyer_id",
  );
  assert.equal(
    await page.getByRole("link", { name: "reference.customers", exact: true }).getAttribute("href"),
    "/datasources/factory/tables?table=customers&column=id",
  );
  await capture(page, "graph-inspector-links-1440");
  assert.deepEqual(errors, []);
});

if (!graphBaseline) {
  test("a failed recommendation load shows an error with retry instead of an empty list", async (t) => {
    const { page, locale, open, recommendationReads, errors } = await fixture(t, {
      failRecommendations: true,
      recommendations: [
        {
          fact_table_id: "orders",
          fact_table_name: "orders",
          fact_column: "alternate_id",
          dimension_table_id: "customers",
          dimension_table_name: "customers",
          dimension_column: "alternate_key",
          cardinality: "MANY_TO_ONE",
          source: "FOREIGN_KEY",
        },
      ],
    });
    await open();
    await page.getByRole("button", { name: locale.relation.recommendButton, exact: true }).click();
    const dialog = page.getByRole("dialog", { name: locale.relation.recommendTitle });
    await dialog.getByRole("heading", { name: locale.relation.recommendationsFailed }).waitFor();
    assert.equal(await dialog.getByText(locale.relation.emptyRecommendations).count(), 0);
    assert.equal(await page.locator("[data-sonner-toast]").count(), 0);
    await capture(page, "recommendations-failed-1440");
    await dialog.getByRole("button", { name: locale.relation.editor.retry, exact: true }).click();
    await dialog.getByText("alternate_id", { exact: true }).waitFor();
    await dialog.getByText("production.orders", { exact: true }).waitFor();
    await dialog.getByText("reference.customers", { exact: true }).waitFor();
    assert.equal(
      await dialog.getByRole("heading", { name: locale.relation.recommendationsFailed }).count(),
      0,
    );
    assert.equal(recommendationReads.length, 2);
    assert.deepEqual(errors, []);
  });
}
