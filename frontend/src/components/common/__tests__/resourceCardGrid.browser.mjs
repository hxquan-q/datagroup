// Drive the shared card grid through the three real catalog routes and the live dock UI.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.RESOURCE_GRID_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const baseline = Boolean(process.env.RESOURCE_GRID_BEFORE);
const shots = process.env.RESOURCE_GRID_SHOTS;
const produced = [
  { id: "inspection", name: "Manufacturing quality and extended inspection report" },
  { id: "parts", name: "Materials reporting" },
  { id: "returns", name: "Returns reporting" },
  { id: "safety", name: "Station reporting" },
];
const services = produced.map((row, i) => ({
  ...row,
  code: i ? "fixture_" + row.id : "synthetic_manufacturing_traceability_and_inspection_reporting",
  status: i ? "DRAFT" : "PUBLISHED",
  active_version_number: i ? null : 7,
  tool_count: 2,
  endpoint_path: "/fixture_" + row.id + "/mcp",
}));
const subjects = produced.map((row, i) => ({
  ...row,
  datasource_id: "warehouse",
  datasource_name: "Fixture warehouse",
  description: i
    ? ""
    : "Synthetic models for inspecting floor quality and grouping results across manufacturing stations.",
  table_count: i + 1,
}));
const datasources = produced.map((row, i) => ({
  ...row,
  type: "POSTGRESQL",
  table_count: i + 1,
  jdbc_url: "jdbc:postgresql://example.invalid/warehouse",
  default_schema: "fixture",
}));
const paged = (data) => ({ data, total: data.length, total_pages: 1 });
let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.RESOURCE_GRID_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, width) {
  const context = await browser.newContext({
    viewport: { width, height: 820 },
    colorScheme: width === 390 ? "dark" : "light",
    reducedMotion: "reduce",
    hasTouch: width === 390,
  });
  t.after(() => context.close());
  const page = await context.newPage();
  const errors = [];
  const writes = [];
  const outside = [];
  await page.addInitScript(
    (locale) => {
      localStorage.setItem("access_token", "synthetic");
      localStorage.setItem("locale", locale);
      localStorage.setItem("xiaoai.assistant.dockWidth", "600");
      for (const root of ["mcpServices", "subjects", "datasources"])
        localStorage.setItem(`xiaoai.${root}.view`, "cards");
    },
    width === 390 ? "zh" : "en",
  );
  page.on("pageerror", (error) => errors.push(error.message));
  page.on("console", (message) => {
    if (message.type() === "error" && !message.text().includes("Failed to load resource"))
      errors.push(message.text());
  });
  await page.route("**/*", (intercept) => {
    const request = intercept.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) {
      outside.push(url.pathname);
      return intercept.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return intercept.continue();
    if (!["GET", "HEAD"].includes(request.method())) {
      writes.push([request.method(), url.pathname]);
      return intercept.abort();
    }
    const json = (data) => intercept.fulfill({ json: data });
    if (url.pathname.endsWith("/stats")) {
      return json({ total_calls: 30, success_rate: 98, daily_trend: [] });
    }
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "operator", name: "Tester", role: "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/mcp-services":
        return json(paged(services));
      case "/v1/subjects":
        return json(paged(subjects));
      case "/v1/data-sources":
        return json(paged(datasources));
      case "/v1/assistant/admin/access":
        return json({ admin: false });
      case "/v1/assistant/capabilities":
        return json({ models: [], configured: false, llm_configured: false });
      case "/v1/assistant/sessions":
        return json([]);
      default:
        return intercept.fulfill({ status: 404, json: {} });
    }
  });
  const open = (route) => page.goto(new URL(route, origin).href);
  const capture = (name) =>
    shots
      ? page.screenshot({
          path: path.join(
            shots,
            `resource-grid-${baseline ? "before" : "after"}-${width}-${name}.png`,
          ),
          animations: "disabled",
        })
      : Promise.resolve();
  return {
    page,
    open,
    capture,
    grid: page.locator(".resource-card-grid"),
    t: width === 390 ? zh : en,
    done() {
      assert.deepEqual(outside, []);
      assert.deepEqual(writes, []);
      assert.deepEqual(errors, []);
    },
  };
}

const sizes = (grid) =>
  grid.evaluate((node) => ({
    width: node.clientWidth,
    tracks: getComputedStyle(node).gridTemplateColumns.split(" "),
    rowAlignment: getComputedStyle(node).alignItems,
    cards: [...node.children].map((item) => item.getBoundingClientRect().toJSON()),
  }));

test("actual assistant dock width determines how many service cards fit", async (t) => {
  const f = await fixture(t, 1440);
  await f.open("/mcp-services");
  await f.page.getByRole("link", { name: produced[0].name }).waitFor();
  assert.equal((await sizes(f.grid)).tracks.length, 3);
  await f.capture("wide");
  const trigger = f.page.getByRole("button", { name: f.t.assistantChat.platformTitle });
  await trigger.focus();
  await f.page.keyboard.press("Control+k");
  await f.page.locator("#platform-assistant").waitFor();
  assert.equal(await trigger.getAttribute("aria-expanded"), "true");
  const split = await sizes(f.grid);
  t.diagnostic(JSON.stringify({ width: split.width, tracks: split.tracks }));
  assert.ok(split.width < 640 && split.width > 500, JSON.stringify(split));
  assert.equal(split.tracks.length, baseline ? 3 : 1);
  assert.ok(split.cards.every((card) => card.width > (baseline ? 150 : 500)));
  await f.capture("dock-open");
  await f.page.keyboard.press("Control+k");
  await f.page.locator("#platform-assistant").waitFor({ state: "hidden" });
  assert.equal((await sizes(f.grid)).tracks.length, 3);
  f.done();
});

if (!baseline) {
  for (const [width, route, tracks] of [
    [1440, "/subjects", 3],
    [1024, "/subjects", 2],
    [1024, "/datasources", 2],
    [390, "/datasources", 1],
    [390, "/mcp-services", 1],
  ]) {
    test(`the same card-width rules fit ${route} at ${width}px`, async (t) => {
      const f = await fixture(t, width);
      await f.open(route);
      await f.page.getByText(produced[0].name, { exact: true }).waitFor();
      const result = await sizes(f.grid);
      assert.equal(result.tracks.length, tracks);
      assert.equal(result.rowAlignment, "start");
      const background = f.page.locator("#main-content");
      assert.equal(await background.evaluate((el) => el.scrollWidth <= el.clientWidth + 1), true);
      await f.capture(route.slice(1));
      f.done();
    });
  }
}
