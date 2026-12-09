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
    failList = false,
    failColumns = false,
    failSave = false,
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
  const rows = [{ ...existing }];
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
    if (pathname === "/v1/auth/me") return json({ id: "test", name: "Tester" });
    if (pathname === "/v1/subjects/quality") return json(topic);
    if (pathname === "/v1/acls/SUBJECT/quality" && method === "HEAD") {
      return route.fulfill({ status: viewer ? 403 : 200, contentType: "application/json" });
    }
    if (pathname === "/v1/subjects/quality/relations/recommendations") return json([]);
    if (pathname === "/v1/subjects/quality/relations" && method === "GET") {
      const size = Number(url.searchParams.get("size")) || 20;
      if (size === 20 && failList) {
        failList = false;
        return route.fulfill({ status: 503, json: {} });
      }
      return json(responsePage(rows, size));
    }
    if (pathname === "/v1/subjects/quality/tables") {
      return json(responsePage(tables, Number(url.searchParams.get("size")) || 100));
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

async function setOption(dialog, label, option) {
  const control = dialog.getByRole("combobox", { name: label, exact: true });
  const id = await control.getAttribute("id");
  await dialog.page().waitForFunction((key) => {
    const input = document.getElementById(key);
    return (
      input && !input.hasAttribute("disabled") && input.getAttribute("aria-disabled") !== "true"
    );
  }, id);
  await control.press("ArrowDown");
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
    const fact = editor.getByRole("combobox", { name: locale.relation.factColumn, exact: true });
    await fact.press("ArrowDown");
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
