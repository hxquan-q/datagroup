import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium } from "playwright";
import { browserOrigin } from "../../../../scripts/browser-origin.mjs";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = browserOrigin();
const template = { key: "orders", name: "Order tracking", concept_count: 6, relation_count: 3 };
const orders = { table_id: "current", schema: "sales", name: "orders" };
const archive = { table_id: "old", schema: "archive", name: "orders" };
const scans = { table_id: "events", schema: "factory", name: "scans" };
const local = { table_id: "local", schema: null, name: "scans" };
const relation = { from_code: "order", to_code: "scan", name: "Order scans" };
const existing = { from_code: "product", to_code: "batch", name: "Saved links" };
const single = { ...existing, name: "Current batch" };
const products = { table_id: "p", schema: "sales", name: "products" };
const batches = { table_id: "b", schema: "factory", name: "batches" };

function join(id, fact, column, dimension) {
  return {
    id,
    name: "Order reference",
    fact_table_id: fact.table_id,
    fact_schema: fact.schema,
    fact_table_name: fact.name,
    fact_column: column,
    dimension_table_id: dimension.table_id,
    dimension_schema: dimension.schema,
    dimension_table_name: dimension.name,
    dimension_column: "id",
  };
}

const preview = {
  ...template,
  concepts: [
    {
      code: "order",
      name: "Order",
      table_name: "orders",
      primary_key_column: "id",
      display_column: "number",
      status: "AMBIGUOUS_TABLE",
      candidates: [orders, archive],
    },
    {
      code: "scan",
      name: "Scan",
      table_name: "scans",
      primary_key_column: "id",
      status: "AMBIGUOUS_TABLE",
      candidates: [scans, local],
    },
    {
      code: "vendor",
      name: "Vendor",
      table_name: "vendors",
      primary_key_column: "id",
      status: "EXISTING",
      candidates: [],
    },
    {
      code: "customer",
      name: "Customer",
      table_id: "customers",
      table_name: "customers",
      schema: "legacy",
      primary_key_column: "former_id",
      status: "EXISTING",
      candidates: [],
    },
    ...[
      ["product", products],
      ["batch", batches],
    ].map(([code, table]) => ({
      code,
      name: table.name,
      schema: table.schema,
      table_id: table.table_id,
      table_name: table.name,
      primary_key_column: "id",
      display_column: code === "product" ? "removed_name" : null,
      status: "EXISTING",
      candidates: code === "product" ? [] : [table],
    })),
  ],
  relations: [
    {
      ...relation,
      cardinality: "ONE_TO_MANY",
      status: "BLOCKED",
      candidates: [
        join("primary", scans, "order_id", orders),
        join("return", scans, "return_order_id", orders),
        join("archive", archive, "scan_id", local),
      ],
    },
    {
      ...existing,
      status: "EXISTING",
      cardinality: "ONE_TO_MANY",
      candidates: [
        join("main", batches, "product_id", products),
        join("fallback", batches, "replacement_id", products),
      ],
    },
    {
      ...single,
      status: "EXISTING",
      cardinality: "ONE_TO_MANY",
      table_relation_id: "saved",
      candidates: [join("saved", batches, "current_id", products)],
    },
  ],
};

for (const [locale, labels, colorScheme] of [
  ["zh", zh, "light"],
  ["en", en, "dark"],
]) {
  test(`template joins follow both selected tables in one preview (${locale})`, async (t) => {
    const browser = await chromium.launch();
    t.after(() => browser.close());
    const page = await browser.newPage({
      viewport: { width: 1366, height: 768 },
      colorScheme,
      reducedMotion: "reduce",
    });
    page.setDefaultTimeout(10000);
    await page.addInitScript((language) => {
      localStorage.setItem("locale", language);
      localStorage.setItem("access_token", "template-fixture");
    }, locale);
    const errors = [];
    const requests = [];
    page.on("pageerror", (error) => errors.push(error.message));
    await page.route("**/*", (route) => {
      const request = route.request();
      const url = new URL(request.url());
      if (url.origin !== origin.origin) return route.abort();
      if (!url.pathname.startsWith("/v1/")) return route.continue();
      const json = (value) => route.fulfill({ json: value });
      if (request.method() !== "GET") requests.push([url.pathname, request.postDataJSON()]);
      switch (url.pathname) {
        case "/v1/auth/me":
          return json({ id: "tester", name: "Tester", role: "ADMIN" });
        case "/v1/system/config":
          return json({});
        case "/v1/subjects/quality":
          return json({ id: "quality", name: "Quality", datasource_id: "factory" });
        case "/v1/subjects/quality/ontology/templates":
          return json([template]);
        case "/v1/subjects/quality/ontology/templates/orders/preview":
          return json(preview);
        case "/v1/subjects/quality/ontology/templates/orders/import":
          return json({
            items: [{ kind: "CONCEPT", code: "order", name: "Order", status: "CREATED" }],
          });
        default:
          return json({ data: [], total: 0, total_pages: 0 });
      }
    });

    const wording = labels.ontology.template;
    await page.goto(new URL("/subjects/quality/concepts", origin).href);
    await page.getByRole("button", { name: wording.title }).click();
    const drawer = page.getByRole("dialog");
    await drawer.getByRole("button", { name: /Order tracking/ }).click();
    await drawer.getByRole("button", { name: wording.preview }).click();
    const group = (name) => drawer.getByRole("group", { name, exact: true });
    const row = group(relation.name);
    const choose = async (name, option) => {
      await group(name).getByRole("combobox").click();
      await page.getByRole("option", { name: option, exact: true }).click();
    };
    const submit = (count) =>
      drawer.getByRole("button", { name: wording.import.replace("{count}", count) });
    await row.getByText(wording.status.BLOCKED).waitFor();
    await group("Vendor").getByText(labels.ontology.unlistedTable).waitFor();
    await group("Customer").getByText(labels.ontology.missingColumn).waitFor();
    await group("Customer").getByText("legacy.customers", { exact: true }).waitFor();
    await group("products").getByText(labels.ontology.missingColumn).waitFor();
    for (const column of ["product_id", "replacement_id"]) {
      await group(existing.name)
        .getByText(`factory.batches.${column} → sales.products.id`, { exact: true })
        .waitFor();
    }
    assert.equal(await group(existing.name).getByRole("combobox").count(), 0);
    await group(single.name).getByText("factory.batches.current_id → sales.products.id").waitFor();
    assert.equal(await submit(0).isDisabled(), true);
    await choose("Order", "sales.orders");
    await choose("Scan", "factory.scans");
    await row.getByText(wording.status.AMBIGUOUS_TABLE_RELATION).waitFor();
    await submit(2).waitFor();
    const selectedPath = "factory.scans.return_order_id → sales.orders.id";
    const selectJoin = async () => {
      await row.getByRole("combobox").click();
      const options = page.getByRole("option");
      await options.filter({ hasText: selectedPath }).waitFor();
      assert.equal(await options.count(), 2);
      await options.filter({ hasText: selectedPath }).click();
      await row.getByText(selectedPath, { exact: true }).waitFor();
      await submit(3).waitFor();
    };
    await selectJoin();
    if (process.env.DG_TEMPLATE_SHOTS) {
      await page.screenshot({
        path: `${process.env.DG_TEMPLATE_SHOTS}/${colorScheme}.png`,
        animations: "disabled",
      });
    }
    await choose("Order", "archive.orders");
    await row.getByText(wording.status.MISSING_TABLE_RELATION).waitFor();
    assert.equal(await row.getByRole("combobox").count(), 0);
    await submit(2).waitFor();
    await choose("Scan", "scans");
    await row.getByText("archive.orders.scan_id → scans.id").waitFor();
    await row.getByRole("button", { name: labels.common.clear }).click();
    await submit(2).waitFor();
    await choose("Order", "sales.orders");
    await choose("Scan", "factory.scans");
    await row.getByText(wording.status.AMBIGUOUS_TABLE_RELATION).waitFor();
    assert.equal(await row.getByText(selectedPath).count(), 0);
    if (locale === "zh") await selectJoin();
    await submit(locale === "zh" ? 3 : 2).click();
    await drawer.getByText(wording.result.CREATED).waitFor();
    assert.deepEqual(requests, [
      ["/v1/subjects/quality/ontology/templates/orders/preview", {}],
      [
        "/v1/subjects/quality/ontology/templates/orders/import",
        {
          concepts: [
            { code: "order", table_id: "current" },
            { code: "scan", table_id: "events" },
            { code: "vendor", table_id: null },
            { code: "customer", table_id: null },
            { code: "product", table_id: null },
            { code: "batch", table_id: null },
          ],
          relations: [
            { ...relation, table_relation_id: locale === "zh" ? "return" : null },
            { ...existing, table_relation_id: null },
            { ...single, table_relation_id: null },
          ],
        },
      ],
    ]);
    assert.deepEqual(errors, []);
  });
}
