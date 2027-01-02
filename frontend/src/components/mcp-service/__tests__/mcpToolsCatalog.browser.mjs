import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";
import { assertJoinPlan, joinPlan } from "../../subject/__tests__/metricJoinFixture.mjs";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.MCP_CATALOG_ORIGIN);
const beforeChanges = process.env.MCP_TOOL_CATALOG_BEFORE === "1";
const shots = process.env.MCP_CATALOG_SHOTS;
const base = "/mcp-services/qa-tools";
let browser;

before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_CATALOG_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

const boardTool = {
  id: "tool-warehouse",
  tool_type: "PARAMETERIZED_SQL",
  name: "read_fixture_inventory",
  title: "Fixture inventory reader",
  description: "Synthetic catalog description",
  enabled: false,
  config: null,
};

async function toolCatalog(
  t,
  {
    mobile,
    width = mobile ? 390 : 1440,
    height = 900,
    replies = [],
    service: servicePatch = {},
    suffix = "/tools?kind=custom&tool_q=Inventory",
  },
) {
  const context = await browser.newContext({
    viewport: { width, height },
    colorScheme: mobile ? "dark" : "light",
    permissions: ["clipboard-read", "clipboard-write"],
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(10000);
  const locale = mobile ? zh : en;
  const effects = { catalogReads: 0, protocol: [], external: [], writes: [], errors: [] };
  page.on("pageerror", (error) => effects.errors.push(error.message));
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("access_token", "browser-fixture");
      localStorage.setItem("locale", lang);
    },
    mobile ? "zh" : "en",
  );

  await context.route("**/*", async (route) => {
    const url = new URL(route.request().url());
    if (url.origin !== origin.origin) {
      effects.external.push(url.origin);
      return route.abort();
    }
    const method = route.request().method();
    if (url.pathname.endsWith("/mcp")) {
      effects.protocol.push(method + " " + url.pathname);
      return route.abort();
    }
    if (!["GET", "HEAD"].includes(method)) {
      effects.writes.push(method + " " + url.pathname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const api = "/v1" + base;
    if (url.pathname === api + "/tools") {
      const reply = replies[effects.catalogReads++];
      if (reply?.wait) await reply.wait;
      if (reply?.status)
        return route.fulfill({
          status: reply.status,
          json: { message: "Synthetic tool read failure" },
        });
      return route.fulfill({ json: reply?.data ?? { prebuilt: [], custom: [boardTool] } });
    }
    const data = {
      "/v1/auth/me": { id: "tester", name: "Tester", role: "ADMIN" },
      "/v1/system/config": {},
      [api]: {
        id: "qa-tools",
        name: "Fixture warehouse",
        code: "warehouse_demo",
        status: "PUBLISHED",
        active_version_number: 4,
        tool_count: replies[0]?.data
          ? replies[0].data.prebuilt.length + replies[0].data.custom.length
          : 1,
        endpoint_path: "/warehouse_demo/mcp",
        ...servicePatch,
      },
      [api + "/diff"]: {
        has_changes: true,
        changes: [{ object_type: "TOOL", object_name: "list_tasks", action: "MODIFIED" }],
      },
      [api + "/prompts"]: [],
      [api + "/data-scope"]: { items: [], resolved_data_sources: [] },
    };
    return route.fulfill({ json: data[url.pathname] ?? {} });
  });
  await page.goto(new URL(base + suffix, origin).href);
  await page.getByRole("heading", { name: "Fixture warehouse" }).waitFor();
  return { page, locale, effects };
}

function checkEffects(effects, count) {
  assert.deepEqual(effects, {
    catalogReads: count,
    protocol: [],
    external: [],
    writes: [],
    errors: [],
  });
}

for (const mobile of [false, true]) {
  const viewport = mobile ? "390 Chinese dark" : "1440 English light";

  test(
    "tool availability is distinct from loading and recovered draft entries at " + viewport,
    async (t) => {
      let release;
      const wait = new Promise((resolve) => {
        release = resolve;
      });
      const { page, locale, effects } = await toolCatalog(t, {
        mobile,
        replies: [{ status: 503, wait }],
      });
      const labels = locale.mcpService.tool;
      const search = page.getByPlaceholder(labels.searchPlaceholder);
      if (beforeChanges) {
        release();
        await page.getByText(labels.emptySearch, { exact: true }).waitFor();
        await page.locator(".el-loading-mask").first().waitFor({ state: "hidden" });
        assert.equal(await page.getByRole("button", { name: labels.addCustom }).count(), 1);
      } else {
        const state = labels.catalog;
        await page.getByRole("status").filter({ hasText: state.loading }).waitFor();
        assert.equal(await page.getByText(labels.emptySearch, { exact: true }).count(), 0);
        assert.equal(await page.getByRole("button", { name: labels.addCustom }).count(), 0);
        release();
        await page.getByRole("heading", { name: state.failed }).waitFor();
        assert.equal(await page.getByText(labels.emptySearch, { exact: true }).count(), 0);
      }
      if (shots)
        await page.screenshot({
          path: path.join(
            shots,
            `mcp-tool-catalog-${beforeChanges ? "before" : "after"}-failure-${mobile ? "390" : "1440"}.png`,
          ),
        });
      if (beforeChanges) return checkEffects(effects, 1);

      const retry = page.getByRole("button", { name: labels.catalog.retry });
      await retry.press("Enter");
      await page.getByText(boardTool.title, { exact: true }).waitFor();
      assert.equal(await search.inputValue(), "Inventory");
      assert.equal(new URL(page.url()).searchParams.get("kind"), "custom");
      assert.equal(new URL(page.url()).searchParams.get("tool_q"), "Inventory");
      assert.ok(
        await page
          .getByRole("region", { name: labels.catalog.title })
          .evaluate((el) => el.contains(document.activeElement)),
      );
      assert.equal(
        await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
        true,
      );
      checkEffects(effects, 2);
    },
  );

  test(
    "successful empty results never invent a published tool or a subject assignment at " + viewport,
    { skip: beforeChanges },
    async (t) => {
      const { page, locale, effects } = await toolCatalog(t, {
        mobile,
        suffix: "/tools",
        replies: [{ data: { prebuilt: [], custom: [] } }],
      });
      const state = locale.mcpService.tool.catalog;
      await page.getByRole("heading", { name: state.emptyPrebuilt }).waitFor();
      assert.equal(await page.getByRole("link", { name: state.viewScope }).count(), 1);
      assert.equal(await page.getByRole("button", { name: state.retry }).count(), 0);
      assert.equal(
        await page.getByRole("button", { name: locale.mcpService.tool.readOnlyPreset }).count(),
        0,
      );
      if (shots)
        await page.screenshot({
          path: path.join(shots, `mcp-tool-catalog-after-empty-${mobile ? "390" : "1440"}.png`),
        });
      checkEffects(effects, 1);
    },
  );
}

test(
  "successful empty custom configuration remains actionable without pretending to be a failure",
  { skip: beforeChanges },
  async (t) => {
    const { page, locale, effects } = await toolCatalog(t, {
      mobile: true,
      suffix: "/tools?kind=custom",
      replies: [
        {
          data: {
            prebuilt: [
              {
                ...boardTool,
                id: "LIST_TABLES",
                tool_type: "LIST_TABLES",
                name: "list_tables_and_terms",
              },
            ],
            custom: [],
          },
        },
      ],
    });
    const labels = locale.mcpService.tool;
    await page.getByText(labels.emptyCustom, { exact: true }).waitFor();
    assert.equal(await page.getByRole("button", { name: labels.catalog.retry }).count(), 0);
    assert.equal(await page.getByRole("button", { name: labels.addCustom }).count(), 1);
    checkEffects(effects, 1);
  },
);

test(
  "unavailable directory offers no mutation or automatic retries after denied read",
  { skip: beforeChanges },
  async (t) => {
    const { page, locale, effects } = await toolCatalog(t, {
      mobile: false,
      replies: [{ status: 403 }],
    });
    const labels = locale.mcpService.tool;
    await page.getByRole("heading", { name: labels.catalog.inaccessible }).waitFor();
    assert.equal(await page.getByRole("button", { name: labels.catalog.retry }).count(), 0);
    assert.equal(await page.getByRole("button", { name: labels.addCustom }).count(), 0);
    assert.equal(await page.getByText(labels.emptySearch, { exact: true }).count(), 0);
    checkEffects(effects, 1);
  },
);

for (const mobile of [false, true]) {
  test(
    "the initial live discovery example copies metadata-only JSON without sending it at " +
      (mobile ? 390 : 1440),
    async (t) => {
      const { page, locale, effects } = await toolCatalog(t, { mobile });
      const guide = locale.mcpService.tool.discovery;
      const toggle = page.getByRole("button", { name: guide.show });
      await toggle.waitFor();
      assert.equal(await toggle.getAttribute("aria-expanded"), "false");
      assert.equal(await page.getByRole("button", { name: guide.copy }).count(), 0);
      await toggle.press("Enter");
      assert.equal(
        await page.getByRole("button", { name: guide.hide }).getAttribute("aria-expanded"),
        "true",
      );
      const code = page.locator("pre").filter({ hasText: "tools/list" });
      const expected = { jsonrpc: "2.0", id: 1, method: "tools/list" };
      assert.deepEqual(JSON.parse(await code.innerText()), expected);
      const copy = page.getByRole("button", { name: guide.copy });
      await copy.press("Enter");
      await page.getByRole("status").filter({ hasText: locale.common.copySuccess }).waitFor();
      const clipboard = await page.evaluate(() => navigator.clipboard.readText());
      assert.deepEqual(JSON.parse(clipboard), expected);
      assert.equal(clipboard.includes(boardTool.name), false);
      assert.equal(await code.evaluate((node) => node.scrollWidth <= node.clientWidth), true);
      assert.equal(
        await page.locator("main").evaluate((node) => node.scrollWidth <= node.clientWidth),
        true,
      );
      if (shots)
        await page.screenshot({
          path: path.join(shots, "mcp-tool-discovery-" + (mobile ? 390 : 1440) + ".png"),
        });
      checkEffects(effects, 1);
    },
  );
}

test("the laptop catalog keeps the scope link and discovery beside the tool list", async (t) => {
  const { page, locale, effects } = await toolCatalog(t, {
    mobile: false,
    width: 1366,
    height: 768,
    suffix: "/tools?kind=custom",
    replies: [{ data: { prebuilt: [], custom: [boardTool] } }],
  });
  const tool = page.getByText(boardTool.title, { exact: true }).first();
  await tool.waitFor();
  const context = page.locator(".tool-catalog-context");
  const scope = context.getByRole("link", { name: locale.mcpService.tool.catalog.viewScope });
  const guide = context.getByRole("button", { name: locale.mcpService.tool.discovery.show });
  for (const control of [scope, guide]) {
    const box = await control.boundingBox();
    assert.ok(box.y < (await tool.boundingBox()).y);
  }
  assert.ok((await tool.boundingBox()).y < 768);
  await guide.press("Enter");
  await page.getByText(locale.mcpService.tool.discovery.description, { exact: true }).waitFor();
  await page.getByRole("button", { name: locale.mcpService.tool.discovery.hide }).press("Space");
  await guide.waitFor();
  checkEffects(effects, 1);
});

test("draft and disabled services have no generated live discovery example", async (t) => {
  for (const service of [{ status: "DRAFT" }, { status: "DISABLED" }]) {
    const { page, locale, effects } = await toolCatalog(t, { mobile: false, service });
    await page.getByText(boardTool.title, { exact: true }).waitFor();
    assert.equal(
      await page.getByRole("button", { name: locale.mcpService.tool.discovery.show }).count(),
      0,
    );
    assert.equal(
      await page.getByRole("button", { name: locale.mcpService.tool.discovery.copy }).count(),
      0,
    );
    checkEffects(effects, 1);
  }
});

const beforeHandoff = process.env.MCP_TOOL_CATALOG_HANDOFF_BEFORE === "1";

for (const mobile of [false, true]) {
  test(
    "connection failure can return to the same filtered discovery guide at " +
      (mobile ? 390 : 1440),
    async (t) => {
      const { page, locale, effects } = await toolCatalog(t, {
        mobile,
        suffix: "/tools?kind=custom&tool_q=Inventory&q=Warehouse&page=2",
      });
      const guide = locale.mcpService.tool.discovery;
      const access = locale.mcpService.accessConfig;
      await page.getByRole("button", { name: guide.show }).press("Enter");
      await page.getByRole("link", { name: guide.connectionLink }).press("Enter");
      await page.waitForURL((url) => url.pathname === base + "/connect");
      const input = page.getByRole("textbox", { name: access.externalOrigin });
      await input.fill("http://untrusted.example.test/?token=invalid");
      assert.equal(await input.getAttribute("aria-invalid"), "true");
      assert.equal(await page.getByRole("button", { name: access.copyConfig }).count(), 0);

      if (beforeHandoff) {
        assert.equal(await page.getByRole("button", { name: guide.hide }).count(), 0);
        await page.goBack();
        await page.getByRole("button", { name: guide.show }).waitFor();
      } else {
        const back = page.getByRole("link", { name: access.backToToolGuide });
        await back.waitFor();
        if (mobile) assert.ok((await back.boundingBox()).height >= 40);
        if (shots)
          await page.screenshot({
            path: path.join(
              shots,
              "mcp-tool-discovery-invalid-address-" + (mobile ? 390 : 1440) + ".png",
            ),
          });
        await back.press("Enter");
        await page.waitForURL(
          (url) => url.pathname === base + "/tools" && url.hash === "#mcp-tool-discovery",
        );
        const toggle = page.getByRole("button", { name: guide.hide });
        await toggle.waitFor();
        await page.waitForFunction(
          (name) => document.activeElement?.textContent.trim() === name,
          guide.hide,
        );
        assert.equal(await toggle.getAttribute("aria-expanded"), "true");
        const sample = page.locator("pre").filter({ hasText: "tools/list" });
        await sample.waitFor();
        assert.doesNotMatch(page.url(), /untrusted|connection_from/);
        if (shots)
          await page.screenshot({
            path: path.join(shots, "mcp-tool-discovery-return-" + (mobile ? 390 : 1440) + ".png"),
          });
      }

      await page.getByText(boardTool.title, { exact: true }).waitFor();
      assert.equal(
        await page.getByPlaceholder(locale.mcpService.tool.searchPlaceholder).inputValue(),
        "Inventory",
      );
      const url = new URL(page.url());
      assert.equal(url.searchParams.get("kind"), "custom");
      assert.equal(url.searchParams.get("tool_q"), "Inventory");
      assert.equal(url.searchParams.get("q"), "Warehouse");
      assert.equal(url.searchParams.get("page"), "2");
      assert.equal(
        await page.locator("main").evaluate((node) => node.scrollWidth <= node.clientWidth),
        true,
      );
      checkEffects(effects, 2);
    },
  );
}

const beforeCards = process.env.MCP_TOOL_CARD_BEFORE === "1";
const customLongName = "read_fixture_inventory_by_warehouse_" + "long_field_".repeat(8);
const customLongTitle = "物流仓储作业项目跨部门批次库存周转预警集中查询与运营分析汇总";
const customLongTool = {
  ...boardTool,
  id: "tool-stock-long",
  title: customLongTitle,
  name: customLongName,
};
const prebuiltInventory = {
  ...boardTool,
  id: "LIST_TABLES",
  tool_type: "LIST_TABLES",
  name: "list_tables_and_terms",
  enabled: true,
};

for (const [width, mobile] of [
  [1440, false],
  [1024, false],
  [390, true],
]) {
  test("a long tool identity separates business and technical names at " + width, async (t) => {
    const { page, effects } = await toolCatalog(t, {
      mobile,
      width,
      suffix: "/tools?kind=custom",
      replies: [{ data: { prebuilt: [prebuiltInventory], custom: [customLongTool] } }],
    });
    const card = page.locator(".console-card").filter({ hasText: customLongTitle });
    const title = card.getByText(customLongTitle, { exact: true });
    const technical = card.getByText(customLongName, { exact: true });
    await title.waitFor();
    const business = await title.boundingBox();
    const identifier = await technical.boundingBox();
    const cardBox = await card.boundingBox();
    if (beforeCards) {
      assert.ok(Math.abs(business.y - identifier.y) <= 4);
      assert.ok(await title.evaluate((node) => node.scrollWidth > node.clientWidth));
      assert.ok(await technical.evaluate((node) => node.scrollWidth > node.clientWidth));
    } else {
      assert.ok(identifier.y > business.y + business.height - 1);
      assert.ok(business.width >= cardBox.width * 0.75);
      assert.ok(identifier.width >= cardBox.width * 0.75);
      assert.ok(await technical.evaluate((node) => node.scrollWidth <= node.clientWidth));
      assert.equal(await technical.getAttribute("title"), customLongName);
      assert.equal(await card.getByRole("heading", { name: customLongTitle }).count(), 1);
      const draftSwitch = card.getByRole("switch");
      await draftSwitch.waitFor();
      assert.equal(await draftSwitch.getAttribute("aria-checked"), "false");
    }
    assert.equal(
      await page.locator("main").evaluate((node) => node.scrollWidth <= node.clientWidth),
      true,
    );
    if (shots)
      await page.screenshot({
        path: path.join(
          shots,
          "mcp-tool-card-" + (beforeCards ? "before-" : "after-") + width + ".png",
        ),
      });
    checkEffects(effects, 1);
  });
}

test(
  "built-in and custom cards retain their actual identifiers and draft state",
  { skip: beforeCards },
  async (t) => {
    const { page, effects } = await toolCatalog(t, {
      mobile: true,
      suffix: "/tools",
      replies: [{ data: { prebuilt: [prebuiltInventory], custom: [customLongTool] } }],
    });
    const card = page.locator(".console-card").filter({ hasText: prebuiltInventory.name });
    await card.getByText(prebuiltInventory.name, { exact: true }).waitFor();
    const draftSwitch = card.getByRole("switch");
    await draftSwitch.waitFor();
    assert.equal(await draftSwitch.getAttribute("aria-checked"), "true");
    checkEffects(effects, 1);
  },
);

const beforeCardActions = process.env.MCP_TOOL_CARD_ACTIONS_BEFORE === "1";
const toolTitle = (pattern, name) => pattern.replace("{name}", name);

for (const [width, mobile] of [
  [1440, false],
  [1024, false],
  [390, true],
]) {
  test("draft testing is explained and only opens the existing dialog at " + width, async (t) => {
    const { page, locale, effects } = await toolCatalog(t, {
      mobile,
      width,
      suffix: "/tools",
      replies: [{ data: { prebuilt: [prebuiltInventory], custom: [customLongTool] } }],
    });
    const labels = locale.mcpService.tool;
    const builtIn = page.getByRole("article", { name: labels.type.LIST_TABLES });
    await builtIn.waitFor();
    const testAction = beforeCardActions
      ? builtIn.getByRole("button", { name: locale.common.test })
      : builtIn.getByRole("button", {
          name: toolTitle(labels.actions.testNamed, labels.type.LIST_TABLES),
        });
    if (beforeCardActions) {
      assert.equal(await builtIn.getByRole("switch").getAttribute("aria-label"), null);
    } else {
      assert.equal(
        await builtIn
          .getByRole("switch", {
            name: toolTitle(labels.actions.toggleNamed, labels.type.LIST_TABLES),
          })
          .count(),
        1,
      );
      assert.match(await testAction.innerText(), new RegExp(labels.actions.test));
      if (mobile) assert.ok((await testAction.boundingBox()).height >= 40);
    }
    await testAction.press("Enter");
    const dialog = page.getByRole("dialog");
    await dialog.getByText(locale.mcpService.toolTest.draftNotice, { exact: true }).waitFor();
    assert.equal(effects.protocol.length, 0);
    assert.equal(effects.writes.length, 0);
    await page.keyboard.press("Escape");
    await dialog.waitFor({ state: "hidden" });
    await page.getByRole("tab", { name: labels.customTitle }).press("Enter");
    const disabled = page.getByRole("article", { name: customLongTitle });
    await disabled.waitFor();
    if (beforeCardActions) {
      assert.equal(
        await disabled.getByRole("button", { name: locale.common.test }).isDisabled(),
        true,
      );
      assert.equal(await disabled.getByRole("button", { name: locale.common.edit }).count(), 1);
    } else {
      await disabled.getByText(labels.actions.testDisabled, { exact: true }).waitFor();
      assert.equal(
        await disabled
          .getByRole("button", { name: toolTitle(labels.actions.testNamed, customLongTitle) })
          .count(),
        0,
      );
      assert.equal(
        await disabled
          .getByRole("button", { name: toolTitle(labels.actions.editNamed, customLongTitle) })
          .count(),
        1,
      );
      assert.equal(
        await disabled
          .getByRole("button", { name: toolTitle(labels.actions.deleteNamed, customLongTitle) })
          .count(),
        1,
      );
    }
    if (shots && !beforeCardActions) {
      await disabled.evaluate((el) => el.scrollIntoView({ block: "center" }));
      await page.screenshot({
        path: path.join(shots, "mcp-tool-actions-disabled-" + width + ".png"),
      });
    }
    checkEffects(effects, 1);
  });
}

test("administrators keep edit-only test and mutation controls on the tool catalog", async (t) => {
  const { page, locale, effects } = await toolCatalog(t, {
    mobile: false,
    suffix: "/tools",
    replies: [{ data: { prebuilt: [prebuiltInventory], custom: [customLongTool] } }],
  });
  const labels = locale.mcpService.tool;
  const card = page.getByRole("article", { name: labels.type.LIST_TABLES });
  await card.waitFor();
  assert.equal(await card.getByRole("button", { name: locale.common.test }).count(), 1);
  assert.equal(await card.getByRole("switch").count(), 1);
  assert.equal(await page.getByRole("button", { name: labels.readOnlyPreset }).count(), 1);
  await page.getByRole("tab", { name: labels.customTitle }).press("Enter");
  await page.getByRole("article", { name: customLongTitle }).waitFor();
  assert.equal(await page.getByRole("button", { name: labels.addCustom }).count(), 1);
  checkEffects(effects, 1);
});

test("metric results label null group keys without changing null measures", async (t) => {
  const query = {
    ...prebuiltInventory,
    id: "QUERY_METRIC",
    tool_type: "QUERY_METRIC",
    name: "query_metric",
  };
  const { page, locale, effects } = await toolCatalog(t, {
    mobile: false,
    suffix: "/tools",
    replies: [{ data: { prebuilt: [query], custom: [] } }],
  });
  const labels = locale.mcpService.tool;
  const detail = locale.mcpService.toolTest;
  await page.route("**/tools/QUERY_METRIC/test", (route) =>
    route.fulfill({
      json: {
        success: true,
        execution_time_ms: 1,
        data: {
          type: "METRIC_EXECUTION",
          metric: {
            metric_id: "sales",
            subject_id: "dw",
            code: "sales",
            name: "Sales",
            revision: 1,
          },
          dimensions: ["category"],
          parameters: {},
          execution: {
            executed_sql: "SELECT 1",
            results: [
              {
                success: true,
                type: "SELECT",
                columns: ["CATEGORY", "metric_value"],
                rows: [
                  [null, 25],
                  ["Bikes", null],
                ],
                returned_rows: 2,
                truncated: false,
              },
            ],
          },
        },
      },
    }),
  );
  await page
    .getByRole("button", { name: toolTitle(labels.actions.testNamed, labels.type.QUERY_METRIC) })
    .click();
  const dialog = page.getByRole("dialog");
  await dialog.getByPlaceholder(detail.metricPlaceholder).fill("sales");
  const dimensions = dialog.getByPlaceholder(detail.dimensionsPlaceholder);
  await dimensions.fill("category");
  await dimensions.press("Enter");
  await dialog.getByRole("button", { name: detail.runTest }).click();
  await dialog.getByRole("tab", { name: detail.metricDataTab }).click();
  await dialog.getByText(locale.metric.unclassified, { exact: true }).waitFor();
  assert.equal(await dialog.getByText(locale.metric.unclassified, { exact: true }).count(), 1);
  await dialog.getByText("25", { exact: true }).waitFor();
  assert.deepEqual(effects.errors, []);
});

test("metric details survive omitted and null query examples and show a restored example", async (t) => {
  const inspect = {
    ...prebuiltInventory,
    id: "INSPECT_METRIC",
    tool_type: "INSPECT_METRIC",
    name: "inspect_metric",
  };
  const { page, locale, effects } = await toolCatalog(t, {
    mobile: false,
    width: 1366,
    height: 768,
    suffix: "/tools",
    replies: [{ data: { prebuilt: [inspect], custom: [] } }],
  });
  const labels = locale.mcpService.tool;
  const detail = locale.mcpService.toolTest;
  const example = { tool: "query_metric", arguments: { metric: "yield" } };
  const variants = [{ example, ...joinPlan }, { example: null }, {}, { example, ...joinPlan }];
  let reads = 0;
  await page.route("**/tools/INSPECT_METRIC/test", (route) => {
    assert.deepEqual(route.request().postDataJSON(), { arguments: { metric: "yield" } });
    return route.fulfill({
      json: {
        success: true,
        execution_time_ms: 1,
        data: {
          type: "METRIC_INSPECTION",
          metric: {
            metric_id: "yield",
            subject_id: "factory",
            name: "First pass yield",
            code: "FPY",
            structured: true,
          },
          available_grains: ["day"],
          filterable_fields: ["station_id"],
          dimensions: [{ name: "Station", table_name: "stations", column: "id" }],
          parameters: [{ name: "start_time", type: "String", required: true }],
          join_paths: [],
          join_rejections: [],
          ...variants[reads++],
        },
      },
    });
  });
  await page
    .getByRole("button", { name: toolTitle(labels.actions.testNamed, labels.type.INSPECT_METRIC) })
    .click();
  const dialog = page.getByRole("dialog");
  await dialog.getByPlaceholder(detail.metricPlaceholder).fill("yield");
  for (const variant of variants) {
    if (variant === variants.at(-1)) {
      await page.emulateMedia({ colorScheme: "dark" });
      await page.setViewportSize({ width: 960, height: 768 });
      await page.locator("html.dark").waitFor();
    }
    const response = page.waitForResponse((r) => r.url().endsWith("/tools/INSPECT_METRIC/test"));
    await dialog.getByRole("button", { name: detail.runTest }).click();
    await response;
    await dialog.getByText("First pass yield", { exact: true }).waitFor();
    await dialog.getByText("Station", { exact: true }).waitFor();
    await dialog.getByText("start_time", { exact: true }).waitFor();
    if (variant.join_paths) await assertJoinPlan(dialog);
    else assert.equal(await dialog.locator("[data-join-path]").count(), 0);
    const caption = dialog.getByText(detail.exampleInvocation, { exact: true });
    if (variant.example) {
      await caption.waitFor();
      assert.deepEqual(
        JSON.parse(await dialog.locator(".example-pre").innerText()),
        example.arguments,
      );
    } else {
      assert.equal(await caption.count(), 0);
      assert.equal(await dialog.locator(".example-pre").count(), 0);
    }
  }
  assert.equal(reads, variants.length);
  assert.deepEqual(effects.errors, []);
});

for (const mobile of [false, true]) {
  test(
    `SQL tool preview preserves false and distinguishes it from unset at ${mobile ? 390 : 1366}px`,
    { skip: beforeChanges },
    async (t) => {
      const template = "SELECT {{active}}, {{quantity}}, {{note}}";
      const parameters = [
        { name: "active", type: "Boolean" },
        { name: "quantity", type: "Number" },
        { name: "note", type: "String" },
      ];
      const { page, locale, effects } = await toolCatalog(t, {
        mobile,
        width: mobile ? 390 : 1366,
        height: mobile ? 844 : 768,
      });
      await page.route("**/v1" + base + "/tools", (route) => {
        assert.equal(route.request().method(), "GET");
        return route.fulfill({
          json: {
            prebuilt: [],
            custom: [{ ...boardTool, config: { sql_template: template, parameters } }],
          },
        });
      });
      await page.goto(new URL(base + "/tools/" + boardTool.id, origin).href);
      const requests = [];
      await page.route("**/v1/template/preview", (route) => {
        assert.equal(route.request().method(), "POST");
        requests.push(route.request().postDataJSON());
        return route.fulfill({ json: { rendered: "Fixture preview " + requests.length } });
      });
      const labels = locale.mcpService.tool;
      await page.getByRole("button", { name: labels.previewRender, exact: true }).click();
      const dialog = page.getByRole("dialog", { name: labels.previewTitle });
      await dialog.getByRole("spinbutton").fill("0");
      const group = dialog.getByRole("radiogroup", { name: "active" });
      const run = dialog.getByRole("button", { name: labels.previewRun, exact: true });
      const states = [
        [labels.annotationUnset, null],
        [labels.annotationYes, true],
        [labels.annotationNo, false],
        [labels.annotationUnset, null],
      ];
      for (const [index, [label, active]] of states.entries()) {
        const choice = group.getByRole("radio", { name: label, exact: true });
        if (index) await choice.press("Space");
        assert.equal(await choice.isChecked(), true);
        await run.click();
        await dialog
          .locator("pre")
          .getByText("Fixture preview " + (index + 1), { exact: true })
          .waitFor();
        assert.deepEqual(requests[index], {
          mode: "SQL",
          template,
          values: { active, quantity: "0", note: null },
        });
      }
      await dialog.getByRole("spinbutton").fill("");
      await run.click();
      await page.getByText(labels.previewEmptyValues, { exact: true }).waitFor();
      assert.equal(requests.length, states.length);
      await group.getByRole("radio", { name: labels.annotationNo, exact: true }).press("Space");
      await run.click();
      await dialog.locator("pre").getByText("Fixture preview 5", { exact: true }).waitFor();
      assert.deepEqual(requests.at(-1).values, { active: false, quantity: null, note: null });
      for (const quantity of ["9007199254740993", "0.125"]) {
        await dialog.getByRole("spinbutton").fill(quantity);
        const responseNumber = requests.length + 1;
        await run.click();
        await dialog
          .locator("pre")
          .getByText("Fixture preview " + responseNumber, { exact: true })
          .waitFor();
        assert.deepEqual(requests.at(-1).values, { active: false, quantity, note: null });
      }
      assert.deepEqual(effects.writes, []);
      assert.deepEqual(effects.protocol, []);
      assert.deepEqual(effects.errors, []);
    },
  );
}

for (const mobile of [false, true]) {
  test(`SQL preview distinguishes false, zero and unset at ${mobile ? 390 : 1366}px`, async (t) => {
    const { page, locale, effects } = await toolCatalog(t, {
      mobile,
      width: mobile ? 390 : 1366,
      height: mobile ? 844 : 768,
    });
    const template = "SELECT {{active}}, {{quantity}}, {{note}}";
    const parameters = [
      { name: "active", type: "Boolean" },
      { name: "quantity", type: "Number" },
      { name: "note", type: "String" },
    ];
    await page.route("**/v1" + base + "/tools", (route) =>
      route.fulfill({
        json: {
          prebuilt: [],
          custom: [{ ...boardTool, config: { sql_template: template, parameters } }],
        },
      }),
    );
    const requests = [];
    const pending = Promise.withResolvers();
    const released = Promise.withResolvers();
    t.after(() => pending.resolve());
    await page.route("**/v1/template/preview", async (route) => {
      requests.push(route.request().postDataJSON());
      const delayed = requests.length === 4;
      if (delayed) await pending.promise;
      const value = route.request().postDataJSON().values;
      await route.fulfill({
        json: { rendered: `SELECT ${value.active ?? "NULL"}, ${value.quantity ?? "NULL"}, NULL` },
      });
      if (delayed) released.resolve();
    });
    await page.goto(new URL(base + "/tools/" + boardTool.id, origin).href);
    await page
      .getByRole("button", { name: locale.mcpService.tool.previewRender, exact: true })
      .click();
    const dialog = page.getByRole("dialog", {
      name: locale.mcpService.tool.previewTitle,
      exact: true,
    });
    const number = dialog.getByRole("spinbutton");
    const run = dialog.getByRole("button", {
      name: locale.mcpService.tool.previewRun,
      exact: true,
    });
    await number.fill("0");
    const choose = async (label) => {
      const radio = dialog.getByRole("radio", { name: label, exact: true });
      await radio.press("Space");
      assert.equal(await radio.isChecked(), true);
    };
    assert.equal(
      await dialog
        .getByRole("radio", { name: locale.mcpService.tool.annotationUnset, exact: true })
        .isChecked(),
      true,
    );
    await choose(locale.mcpService.tool.annotationNo);
    await run.click();
    await dialog.getByText("SELECT false, 0, NULL", { exact: true }).waitFor();
    assert.deepEqual(requests[0], {
      template,
      mode: "SQL",
      values: { active: false, quantity: "0", note: null },
    });
    if (shots)
      await page.screenshot({
        path: path.join(shots, `sql-values-${mobile ? 390 : 1366}.png`),
        animations: "disabled",
      });
    await choose(locale.mcpService.tool.annotationYes);
    await run.click();
    await dialog.getByText("SELECT true, 0, NULL", { exact: true }).waitFor();
    assert.equal(requests[1].values.active, true);
    await choose(locale.mcpService.tool.annotationUnset);
    await run.click();
    await dialog.getByText("SELECT NULL, 0, NULL", { exact: true }).waitFor();
    assert.equal(requests[2].values.active, null);
    await number.fill("");
    assert.equal(await dialog.locator("pre").count(), 0);
    await run.click();
    await page.getByText(locale.mcpService.tool.previewEmptyValues, { exact: true }).waitFor();
    assert.equal(requests.length, 3);
    await choose(locale.mcpService.tool.annotationNo);
    const started = page.waitForRequest(
      (r) => new URL(r.url()).pathname === "/v1/template/preview",
    );
    await run.click();
    await started;
    try {
      await choose(locale.mcpService.tool.annotationYes);
      await run.click();
      await dialog.getByText("SELECT true, NULL, NULL", { exact: true }).waitFor();
    } finally {
      pending.resolve();
    }
    await released.promise;
    await page.evaluate(
      () => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))),
    );
    assert.equal(await dialog.locator("pre").innerText(), "SELECT true, NULL, NULL");
    assert.deepEqual(effects.protocol, []);
    assert.deepEqual(effects.writes, []);
    assert.deepEqual(effects.errors, []);
  });
}

test("SQL editor restores deleted lines and keeps paste and undo local to the draft", async (t) => {
  const { page, locale, effects } = await toolCatalog(t, { mobile: false });
  const original = "SELECT production_line\nFROM inspections\nWHERE shift_no = {{shift}}";
  const config = { sql_template: original, parameters: [{ name: "shift", type: "Number" }] };
  await page.route("**/v1" + base + "/tools", (route) =>
    route.fulfill({ json: { prebuilt: [], custom: [{ ...boardTool, config }] } }),
  );
  await page.goto(new URL(base + "/tools/" + boardTool.id, origin).href);
  const editor = page.getByRole("textbox", {
    name: locale.mcpService.tool.sqlTemplate,
    exact: true,
  });
  const read = async () => (await editor.locator(".cm-line").allTextContents()).join("\n");
  await editor.press("Control+a");
  await editor.press("Backspace");
  await editor.locator(".cm-placeholder").waitFor();
  assert.equal(await editor.locator(".cm-line").count(), 1);
  await editor.press("Control+z");
  assert.equal(await read(), original);
  const replacement = "SELECT shift_no\nFROM inspections";
  await page.evaluate((value) => navigator.clipboard.writeText(value), replacement);
  await editor.press("Control+a");
  await editor.press("Control+v");
  await page.waitForFunction(
    () => document.querySelector(".cm-line")?.textContent === "SELECT shift_no",
  );
  assert.equal(await read(), replacement);
  await editor.press("Control+z");
  assert.equal(await read(), original);
  assert.deepEqual(effects.writes, []);
  assert.deepEqual(effects.errors, []);
});

test("SQL defaults match the visible tags, switch and numeric literal", async (t) => {
  const parameters = [
    { name: "sites", type: "Array", default_value: " A, , B " },
    { name: "active", type: "Boolean", default_value: "FALSE" },
    { name: "quantity", type: "Number", default_value: "9007199254740993" },
  ];
  const tool = {
    ...boardTool,
    enabled: true,
    config: { parameters, data_source_id: "db", sql_template: "SELECT 1" },
  };
  const { page, locale, effects } = await toolCatalog(t, {
    mobile: false,
    replies: [{ data: { prebuilt: [], custom: [tool] } }],
  });
  const labels = locale.mcpService.tool;
  const requests = [];
  await page.route("**/tools/" + tool.id + "/test", (route) => {
    requests.push(route.request().postDataJSON().arguments);
    return route.fulfill({
      json: { success: true, execution_time_ms: 1, data: { type: "TABLE_METADATA", tables: [] } },
    });
  });
  await page.getByRole("button", { name: toolTitle(labels.actions.testNamed, tool.title) }).click();
  const dialog = page.getByRole("dialog");
  const tags = dialog.locator('[data-slot="tags-input-item"]');
  await tags.nth(1).waitFor();
  assert.deepEqual(await tags.allTextContents(), ["A", "B"]);
  assert.equal(await dialog.getByRole("switch", { name: "active" }).isChecked(), false);
  assert.equal(await dialog.getByRole("spinbutton").inputValue(), "9007199254740993");
  const done = page.waitForResponse((r) => r.url().endsWith("/tools/" + tool.id + "/test"));
  await dialog.getByRole("button", { name: locale.mcpService.toolTest.runTest }).click();
  await done;
  assert.deepEqual(requests, [{ sites: ["A", "B"], active: false, quantity: "9007199254740993" }]);
  checkEffects(effects, 1);
});

async function openFixtureTool(t, type, data) {
  const tool = { ...prebuiltInventory, id: type, tool_type: type, name: type.toLowerCase() };
  const { page, locale, effects } = await toolCatalog(t, {
    mobile: false,
    suffix: "/tools",
    replies: [{ data: { prebuilt: [tool], custom: [] } }],
  });
  const requests = [];
  const labels = locale.mcpService.tool;
  const detail = locale.mcpService.toolTest;
  await page.route("**/data-scope", (route) =>
    route.fulfill({
      json: { items: [], resolved_data_sources: [{ id: "db", name: "Warehouse" }] },
    }),
  );
  await page.route("**/data-sources/db/tables?**", (route) =>
    route.fulfill({
      json: {
        data: [
          { id: "stock", name: "stock", schema: "public" },
          { id: "history", name: "history", schema: "archive" },
        ],
        total: 2,
        total_pages: 1,
      },
    }),
  );
  await page.route("**/tables/stock/columns?**", (route) =>
    route.fulfill({
      json: { data: [{ name: "sku", description: "Product code" }], total: 1, total_pages: 1 },
    }),
  );
  await page.route("**/tools/" + type + "/test", (route) => {
    requests.push(route.request().postDataJSON().arguments);
    return route.fulfill({ json: { success: true, execution_time_ms: 1, data } });
  });
  await page
    .getByRole("button", { name: toolTitle(labels.actions.testNamed, labels.type[type]) })
    .click();
  const dialog = page.getByRole("dialog");
  const run = dialog.getByRole("button", { name: detail.runTest });
  t.after(() => checkEffects(effects, 1));
  return { page, dialog, run, requests, detail };
}

async function choose(page, control, value) {
  await control.click();
  await page.getByRole("option", { name: value, exact: true }).click();
}

test("failed batch step reveals its complete SQL without repeating the request", async (t) => {
  const sql = "SELECT " + "long_column_name, ".repeat(12) + "tail_marker FROM fixture";
  const { page, dialog, detail, run, requests } = await openFixtureTool(t, "EXECUTE_QUERY_BATCH", {
    type: "BATCH_EXECUTION",
    steps: [{ success: false, sql, error: "Synthetic SQL error" }],
  });
  await choose(page, dialog.getByRole("combobox").first(), "Warehouse");
  await dialog.getByPlaceholder(detail.batchStatementsPlaceholder).fill(sql);
  await run.press("Enter");
  await dialog.getByText("Synthetic SQL error").waitFor();
  const name = detail.stepSql.replace("{index}", "1");
  const viewer = dialog.getByRole("textbox", { name });
  assert.equal(await viewer.count(), 0);
  await dialog.getByRole("button", { name }).press("Enter");
  await viewer.waitFor();
  assert.equal(await viewer.textContent(), sql);
  assert.equal(requests.length, 1);
});

test("table lookup failure offers retry without running the tool", async (t) => {
  const { page, dialog, run, requests } = await openFixtureTool(t, "GET_TABLE_INFO", {
    type: "TABLE_METADATA",
    tables: [],
  });
  await page.route(
    "**/data-sources/db/tables?**",
    (route) => route.fulfill({ status: 503, json: {} }),
    { times: 1 },
  );
  const controls = dialog.getByRole("combobox");
  await choose(page, controls.first(), "Warehouse");
  await controls.nth(2).click();
  await page.getByRole("listbox").getByRole("button", { name: en.common.refresh }).click();
  await page.getByRole("option", { name: "public.stock", exact: true }).click();
  assert.equal(requests.length, 0);
  const done = page.waitForResponse((r) => r.url().endsWith("/tools/GET_TABLE_INFO/test"));
  await run.click();
  await done;
  assert.deepEqual(requests, [
    { tables: [{ data_source_id: "db", schema: "public", table: "stock" }] },
  ]);
});

for (const type of ["GET_TABLE_INFO", "UPDATE_TABLE_INFO", "UPDATE_COLUMN_INFO"]) {
  test(type + " labels, validates and submits the remaining row after removal", async (t) => {
    const { page, dialog, detail, run, requests } = await openFixtureTool(t, type, {
      type: "TABLE_METADATA",
      tables: [],
    });
    const groups = dialog.locator("fieldset");
    await run.press("Enter");
    const message = detail.requiredHint.replace("{name}", en.common.dataSource);
    await groups.first().getByText(message, { exact: true }).waitFor();
    const first = groups.first().getByRole("combobox").first();
    assert.ok(await first.evaluate((el) => el === document.activeElement));
    assert.equal(requests.length, 0);
    for (let index = 0; index < 2; index++) {
      if (index) await dialog.getByRole("button", { name: detail.addRow }).press("Enter");
      const group = groups.nth(index);
      const controls = group.getByRole("combobox");
      await choose(page, controls.nth(0), "Warehouse");
      await choose(page, controls.nth(1), "public");
      await choose(page, controls.nth(2), "stock");
      if (type === "UPDATE_COLUMN_INFO") {
        await choose(page, controls.nth(3), "sku");
        const description = group.getByLabel(en.common.description, { exact: true });
        await description.fill("Item " + index);
        await choose(page, controls.nth(2), "stock");
        assert.equal(await description.inputValue(), "Item " + index);
        if (index === 0) {
          await choose(page, controls.nth(1), "archive");
          assert.equal(await description.inputValue(), "");
          assert.equal(await controls.nth(3).isDisabled(), true);
          await run.press("Enter");
          await group
            .getByText(detail.requiredHint.replace("{name}", detail.fieldTable), { exact: true })
            .waitFor();
          assert.equal(requests.length, 0);
          await choose(page, controls.nth(1), "public");
          await choose(page, controls.nth(2), "stock");
          await choose(page, controls.nth(3), "sku");
        }
      }
    }
    for (const group of await groups.all()) {
      for (const label of [en.common.dataSource, detail.objectSchema, detail.fieldTable]) {
        await group.getByText(label, { exact: true }).waitFor();
        await group.getByLabel(label, { exact: true }).waitFor();
      }
      if (type === "UPDATE_COLUMN_INFO") await group.getByLabel(detail.fieldColumn).waitFor();
    }
    await groups.first().getByRole("button", { name: en.common.delete }).press("Enter");
    const submitted = page.waitForResponse((r) => r.url().endsWith("/tools/" + type + "/test"));
    await run.press("Enter");
    await submitted;
    const table = { data_source_id: "db", schema: "public", table: "stock" };
    assert.deepEqual(requests, [
      type === "UPDATE_COLUMN_INFO"
        ? { columns: [{ ...table, column: "sku", description: "Item 1" }] }
        : { tables: [table] },
    ]);
  });
}

for (const type of ["TABLE_METADATA", "SEARCH_HIT"]) {
  test(type + " keeps aliases on one line and opens all values from the keyboard", async (t) => {
    const aliases = ["SKU", "Product".repeat(18), "Code", "Last alias"];
    const tables = [
      {
        table: "stock",
        columns: [
          { name: "sku", aliases, sample_values: ["A, B"] },
          { name: "zone", aliases: [], sample_values: ["A", "B"] },
        ],
      },
    ];
    const { dialog, run, page, detail } = await openFixtureTool(
      t,
      "SEARCH_METADATA",
      type === "TABLE_METADATA"
        ? { type, tables }
        : { type, data_sources: [{ id: "db", name: "Warehouse", tables }] },
    );
    const keywords = dialog.getByPlaceholder(detail.keywordsPlaceholder);
    await keywords.fill("stock");
    await keywords.press("Enter");
    await run.press("Enter");
    const row = dialog.getByRole("row").filter({ hasText: "SKU" });
    const more = row.getByRole("button", { name: /^\+\d+$/ });
    await more.waitFor();
    assert.ok((await row.boundingBox()).height <= 44);
    await more.press("Enter");
    const popover = page.locator(".chip-detail-card");
    for (const alias of aliases) await popover.getByText(alias, { exact: true }).waitFor();
    await page.keyboard.press("Escape");
    await popover.waitFor({ state: "hidden" });
    assert.ok(await more.evaluate((el) => el === document.activeElement));
    const sample = row.getByRole("cell").last();
    const pair = dialog.getByRole("row").filter({ hasText: "zone" }).getByRole("cell").last();
    assert.notEqual(await sample.innerText(), await pair.innerText());
    await sample.getByRole("button", { name: en.common.detail }).press("Enter");
    assert.deepEqual(await popover.getByRole("listitem").allTextContents(), ["A, B"]);
    await page.keyboard.press("Escape");
    await popover.waitFor({ state: "hidden" });
  });
}
