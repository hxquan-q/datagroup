// Run against a loopback preview with node --test.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.LINKED_TABLES_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const base = Boolean(process.env.LINKED_TABLES_BEFORE);
const shots = process.env.LINKED_TABLES_SHOTS;
const subject = {
  id: "quality",
  name: "Quality engineering",
  datasource_id: "factory",
  datasource_name: "Manufacturing warehouse",
};
const longName = "manufacturing_inspection_assembly_records_with_very_long_table_identifier";
const fixtureRows = [
  {
    id: "existing",
    name: longName,
    schema: "production",
    description: "Measurements by station and product family.",
    aliases: ["inspection checks", "first pass"],
  },
  {
    id: "reading",
    name: "readings",
    schema: "production",
    description: "Equipment measurements and notes.",
  },
  {
    id: "calibration",
    name: "readings",
    schema: "quality_ref",
    description: "Calibration readings for test fixtures.",
  },
  {
    id: "parts",
    name: "material_parts",
    schema: "quality_ref",
    description: "Imported part reference.",
  },
];
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.LINKED_TABLES_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, options = {}) {
  const {
    vw = 1440,
    mobile = false,
    sourceDenied = false,
    firstListError = false,
    empty = false,
    partial = false,
  } = options;
  const context = await browser.newContext({
    viewport: { width: vw, height: mobile ? 844 : 900 },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12500);
  const requests = [];
  const writes = [];
  const errors = [];
  const aclProbes = [];
  const linked = new Set(empty ? [] : ["existing"]);
  let failList = firstListError;
  let failCalibration = partial;
  let failQualityRef = partial;
  await page.addInitScript(
    (locale) => {
      localStorage.setItem("locale", locale);
      localStorage.setItem("access_token", "synthetic");
    },
    mobile ? "zh" : "en",
  );
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const reqPath = url.pathname;
    const method = request.method();
    if (url.origin !== origin.origin) return route.abort();
    if (!reqPath.startsWith("/v1/")) return route.continue();
    const json = (data) => route.fulfill({ json: data });
    if (reqPath === "/v1/auth/me") return json({ id: "tester", name: "Tester", role: "ADMIN" });
    if (reqPath.startsWith("/v1/acls/")) {
      aclProbes.push([method, reqPath]);
      return route.fulfill({ status: 404, json: {} });
    }
    if (reqPath === "/v1/data-sources/factory/schemas") {
      if (sourceDenied) return route.fulfill({ status: 403, json: {} });
      return json(["production", "quality_ref"]);
    }
    if (reqPath === "/v1/subjects/quality") return json(subject);
    if (reqPath === "/v1/subjects/quality/available-tables") {
      const schema = url.searchParams.get("schema");
      requests.push(["schema", schema]);
      await new Promise((r) => setTimeout(r, schema === "production" ? 220 : 80));
      if (schema === "quality_ref" && failQualityRef) {
        failQualityRef = false;
        return route.fulfill({ status: 503, json: {} });
      }
      return json(
        fixtureRows
          .filter((row) => row.schema === schema && !linked.has(row.id))
          .map((row) => ({
            table_id: row.id,
            table_name: row.name,
            schema: row.schema,
            description: row.description,
          })),
      );
    }
    if (reqPath === "/v1/subjects/quality/tables" && method === "POST") {
      const id = request.postDataJSON().table_id;
      writes.push(["POST", id]);
      if (id === "calibration" && failCalibration) {
        failCalibration = false;
        return route.fulfill({ status: 503, json: { message: "Synthetic write failure" } });
      }
      if (linked.has(id)) return route.fulfill({ status: 400, json: { code: "SM005" } });
      linked.add(id);
      return json({ id });
    }
    if (reqPath.startsWith("/v1/subjects/quality/tables/") && method === "DELETE") {
      const id = reqPath.split("/").at(-1);
      writes.push(["DELETE", id]);
      linked.delete(id);
      return json({ id });
    }
    if (reqPath === "/v1/subjects/quality/tables") {
      const size = Number(url.searchParams.get("size")) || 10;
      const q = url.searchParams.get("keyword") ?? "";
      if (size > 1) {
        requests.push(["list", q]);
        await new Promise((r) => setTimeout(r, q ? 300 : 100));
        if (failList) {
          failList = false;
          return route.fulfill({ status: 503, json: {} });
        }
      }
      const rows = fixtureRows.filter(
        (row) =>
          linked.has(row.id) &&
          [row.name, ...(row.aliases ?? [])].some((entry) =>
            entry.toLowerCase().includes(q.toLowerCase()),
          ),
      );
      return json({ data: rows.slice(0, size), total: rows.length });
    }
    if (reqPath === "/v1/data-sources/factory/tables/existing/columns")
      return json({
        data: [
          {
            id: "col-1",
            name: "station_id",
            column_type: "varchar",
            primary_key: true,
            description: "Inspection station",
            aliases: ["station"],
          },
        ],
        total: 1,
        total_pages: 1,
      });
    if (reqPath === "/v1/data-sources/factory/tables/existing/columns/col-1/values")
      return json({
        data: [{ id: "value-1", value: "PACK-01", synonyms: ["pack line"] }],
        total: 1,
        total_pages: 1,
      });
    if (reqPath === "/v1/system/config") return json({});
    return json({ data: [], total: 0 });
  });
  const i18n = mobile ? zh : en;
  return {
    page,
    i18n,
    requests,
    writes,
    errors,
    aclProbes,
    retryListFailure() {
      failList = true;
    },
    open: (query = "") => page.goto(new URL("/subjects/quality/tables" + query, origin).href),
    openPicker: () =>
      page.getByRole("button", { name: i18n.subject.addTable, exact: true }).click(),
    picker: () => page.getByRole("dialog", { name: i18n.subject.addTable }),
  };
}

async function capture(page, name) {
  if (!shots) return;
  await page.locator(".ep-loading-mask:visible").first().waitFor({ state: "hidden" });
  await page.screenshot({
    path: path.join(shots, `linked-tables-${base ? "before" : "after"}-${name}.png`),
    animations: "disabled",
  });
}

for (const config of [{ vw: 1440 }, { vw: 1024 }, { vw: 390, mobile: true }]) {
  test(`linked tables layout at ${config.vw}px`, async (t) => {
    const f = await fixture(t, config);
    await f.open();
    await f.page.getByText(longName, { exact: true }).first().waitFor();
    await capture(f.page, `list-${config.vw}`);
    await f.openPicker();
    const dialog = f.picker();
    await dialog.waitFor();
    if (base) {
      await dialog.locator(".ep-select__wrapper").click();
      await f.page.getByRole("option", { name: "production", exact: true }).click();
      await dialog.getByText("readings", { exact: true }).first().waitFor();
      await capture(f.page, `picker-${config.vw}`);
      return;
    }
    await dialog.getByRole("checkbox", { name: "readings", exact: true }).waitFor();
    const box = await dialog.boundingBox();
    assert.ok(box.x >= 0 && box.x + box.width <= config.vw);
    assert.equal(await dialog.evaluate((el) => el.scrollWidth <= el.clientWidth), true);
    await capture(f.page, `picker-${config.vw}`);
    await f.page.keyboard.press("Escape");
    await dialog.waitFor({ state: "hidden" });
    const add = f.page.getByRole("button", { name: f.i18n.subject.addTable, exact: true });
    assert.equal(await add.evaluate((el) => document.activeElement === el), true);
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
  });
}

if (!base) {
  test("selection survives schema switching, retries only unfinished links, then removes the identified row", async (t) => {
    const f = await fixture(t, { partial: true });
    const { page, i18n } = f;
    await f.open();
    await f.openPicker();
    const dialog = f.picker();
    const first = dialog.getByRole("checkbox", { name: "readings", exact: true });
    await first.click();
    await dialog.getByRole("combobox", { name: i18n.common.schema }).click();
    await page.getByRole("option", { name: "quality_ref", exact: true }).click();
    await dialog.getByText(i18n.tableInfo.sourceTablesFailed, { exact: true }).waitFor();
    await dialog.getByRole("button", { name: i18n.common.refresh, exact: true }).click();
    const search = dialog.getByRole("searchbox", { name: i18n.tableInfo.searchPlaceholder });
    await search.fill("material");
    await dialog.getByRole("checkbox", { name: "material_parts", exact: true }).waitFor();
    assert.equal(await dialog.getByRole("checkbox", { name: "readings", exact: true }).count(), 0);
    await search.fill("");
    await dialog.getByRole("checkbox", { name: "readings", exact: true }).click();
    await dialog.getByText("production.readings", { exact: true }).waitFor();
    await dialog.getByText("quality_ref.readings", { exact: true }).waitFor();
    await capture(page, "cross-schema-1440");
    const add = (count) =>
      dialog.getByRole("button", {
        name: i18n.tableInfo.addSelectedCount.replace("{count}", count),
        exact: true,
      });
    await add(2).click();
    await dialog
      .getByText(i18n.subject.linkedTables.result.replace("{added}", "1").replace("{skipped}", "0"))
      .waitFor();
    assert.deepEqual(f.writes, [
      ["POST", "reading"],
      ["POST", "calibration"],
    ]);
    assert.equal(await dialog.getByText("production.readings", { exact: true }).count(), 0);
    await dialog.getByText("quality_ref.readings", { exact: true }).waitFor();
    await add(1).click();
    await dialog.waitFor({ state: "hidden" });
    assert.deepEqual(f.writes, [
      ["POST", "reading"],
      ["POST", "calibration"],
      ["POST", "calibration"],
    ]);
    const remove = page.getByRole("button", {
      name: i18n.subject.linkedTables.removeNamed.replace("{name}", longName),
      exact: true,
    });
    await remove.click();
    const confirm = page.getByRole("alertdialog", { name: i18n.subject.linkedTables.removeTitle });
    await confirm.getByRole("button", { name: i18n.common.cancel, exact: true }).click();
    assert.equal(f.writes.length, 3);
    await remove.click();
    await confirm.getByRole("button", { name: i18n.common.remove, exact: true }).click();
    await remove.waitFor({ state: "hidden" });
    assert.deepEqual(f.writes.at(-1), ["DELETE", "existing"]);
  });

  test("source browsing needs its own permission", async (t) => {
    const f = await fixture(t, { sourceDenied: true });
    await f.open();
    const labels = f.i18n.subject.linkedTables;
    await f.page.getByText(longName, { exact: true }).first().waitFor();
    await f.openPicker();
    await f.picker().getByText(labels.sourceDenied, { exact: true }).waitFor();
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.aclProbes, []);
  });

  test("clicking a linked table opens its field list, values and row-policy note", async (t) => {
    const f = await fixture(t);
    const { page, i18n } = f;
    const labels = i18n.subject.tableColumns;
    await f.open();
    await page.getByRole("button", { name: longName, exact: true }).click();
    const sheet = page.getByRole("dialog", { name: longName, exact: true });
    await sheet.waitFor();
    await sheet.getByText("station_id", { exact: true }).waitFor();
    await sheet.getByText("Inspection station", { exact: true }).waitFor();
    await sheet.getByText(labels.rowPolicyNote, { exact: true }).waitFor();
    await sheet.getByRole("button", { name: labels.viewValues, exact: true }).click();
    await sheet.getByText("PACK-01", { exact: true }).waitFor();
    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.aclProbes, []);
    assert.deepEqual(f.errors, []);
  });

  test("linked list retries, searches aliases and preserves independent directory query", async (t) => {
    const f = await fixture(t, { firstListError: true });
    const { page, i18n } = f;
    const labels = i18n.subject.linkedTables;
    await f.open("?q=subject-catalog&page=2");
    await page.getByRole("heading", { name: labels.loadFailed }).waitFor();
    await page.getByRole("button", { name: i18n.subject.directory.retry, exact: true }).click();
    await page.getByText(longName, { exact: true }).first().waitFor();
    f.retryListFailure();
    await page
      .getByRole("region", { name: labels.title, exact: true })
      .getByRole("button", { name: i18n.common.refresh })
      .click();
    await page.getByText(labels.stale, { exact: true }).waitFor();
    await page.getByRole("button", { name: i18n.subject.directory.retry, exact: true }).click();
    await page.getByText(labels.stale, { exact: true }).waitFor({ state: "hidden" });
    const search = page.getByRole("searchbox", { name: labels.search });
    await search.fill("first pass");
    await search.press("Enter");
    await page.waitForURL((url) => url.searchParams.get("table_q") === "first pass");
    await page.getByText(longName, { exact: true }).first().waitFor();
    const query = new URL(page.url()).searchParams;
    assert.equal(query.get("q"), "subject-catalog");
    assert.equal(query.get("page"), "2");
    assert.ok(f.requests.some((request) => request[1] === "first pass"));
    await search.fill("no such table");
    await search.press("Enter");
    await page.getByRole("heading", { name: i18n.common.noSearchResults }).waitFor();
    await page.getByRole("button", { name: i18n.common.clearSearch, exact: true }).last().click();
    await page.getByText(longName, { exact: true }).first().waitFor();
    assert.deepEqual(f.writes, []);
  });
}
