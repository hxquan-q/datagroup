import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.MCP_PROMPT_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const base = "/mcp-services/fixture-prompts";
const api = "/v1" + base;
const fixture = {
  id: "quality",
  service_id: "fixture-prompts",
  name: "manufacturing_quality_inspection_and_operational_traceability_month_end_events_with_reference_parameters",
  description: "Synthetic quality summary",
  content: "Summarize {{team}} checks",
  enabled: true,
  parameters: [{ name: "team", required: true }],
};
let browser;

before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_PROMPT_CHROMIUM });
});
after(() => browser?.close());

async function open(
  t,
  {
    width = 1440,
    height = 900,
    lang = "en",
    acl = 200,
    replies = [],
    rows = [fixture],
    query = "",
    allowEdit = false,
  } = {},
) {
  const context = await browser.newContext({
    viewport: { width, height },
    colorScheme: lang === "zh" ? "dark" : "light",
    hasTouch: width < 768,
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(6500);
  const errors = [];
  const refusals = [];
  const edits = [];
  const state = { reads: 0 };
  let entries = structuredClone(rows);
  page.on("pageerror", (e) => errors.push(e.message));
  await page.addInitScript((locale) => {
    localStorage.setItem("access_token", "fixture-token");
    localStorage.setItem("locale", locale);
  }, lang);
  await context.route("**/*", async (interception) => {
    const request = interception.request();
    const url = new URL(request.url());
    const method = request.method();
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) {
      refusals.push(method + " " + url.pathname);
      return interception.abort();
    }
    if (!["GET", "HEAD"].includes(method)) {
      if (allowEdit && method === "PUT" && url.pathname === api + "/prompts/" + fixture.id) {
        const body = request.postDataJSON();
        edits.push(body);
        // Like the existing endpoint, apply only non-null draft fields present in the request.
        const patch = Object.fromEntries(Object.entries(body).filter(([, value]) => value != null));
        entries = entries.map((entry) =>
          entry.id === fixture.id ? { ...entry, ...patch } : entry,
        );
        return interception.fulfill({ json: { id: fixture.id } });
      }
      refusals.push(method + " " + url.pathname);
      return interception.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return interception.continue();
    if (url.pathname === "/v1/acls/MCP_SERVICE/fixture-prompts") {
      return interception.fulfill({ status: acl, json: [] });
    }
    if (url.pathname === api + "/prompts") {
      const reply = replies[state.reads++];
      if (reply?.wait) await reply.wait;
      if (reply?.status)
        return interception.fulfill({
          status: reply.status,
          json: { message: "Synthetic read unavailable" },
        });
      return interception.fulfill({ json: reply?.data ?? entries });
    }
    const fixtures = {
      "/v1/auth/me": { id: "tester", name: "Tester", role: "ADMIN" },
      "/v1/system/config": {},
      "/v1/assistant/access": { admin: false },
      [api]: {
        id: "fixture-prompts",
        name: "Synthetic prompt service",
        code: "synthetic_prompt_service",
        status: "PUBLISHED",
        active_version_number: 4,
        endpoint_path: "/synthetic_prompt_service/mcp",
      },
      [api + "/diff"]: { has_changes: false, changes: [] },
    };
    return interception.fulfill({ json: fixtures[url.pathname] ?? {} });
  });
  await page.goto(new URL(base + "/prompts" + query, origin).href);
  await page.getByRole("heading", { name: "Synthetic prompt service" }).waitFor();
  t.after(() => {
    assert.deepEqual(errors, []);
    assert.deepEqual(refusals, []);
  });
  return {
    page,
    i18n: lang === "zh" ? zh : en,
    state,
    edits,
    applyAnotherEdit(next) {
      entries = entries.map((entry) => (entry.id === next.id ? structuredClone(next) : entry));
    },
    savedPrompt() {
      return structuredClone(entries.find((entry) => entry.id === fixture.id));
    },
  };
}

for (const [width, height, lang] of [
  [1440, 900, "en"],
  [1024, 476, "en"],
  [390, 820, "zh"],
]) {
  test(`one confirmed read backs the prompt page, and Retry recovers ${width} × ${height} ${lang}`, async (t) => {
    let release;
    const wait = new Promise((resolve) => {
      release = resolve;
    });
    t.after(() => release());
    const { page, i18n, state, edits } = await open(t, {
      width,
      height,
      lang,
      acl: 403,
      query: "?prompt_q=Synthetic",
      replies: [{ status: 503, wait }],
    });
    const labels = i18n.mcpService.prompt;
    await page.getByRole("status").filter({ hasText: labels.loading }).waitFor({ timeout: 3000 });
    assert.equal(state.reads, 1);
    assert.equal(await page.getByRole("link", { name: labels.addPrompt }).count(), 0);
    assert.equal(await page.getByText(labels.emptySearch, { exact: true }).count(), 0);
    release();
    const area = page.getByRole("region", { name: labels.title });
    await area.getByRole("heading", { name: labels.failed, exact: true }).waitFor();
    assert.equal(
      await area.getByText(labels.totalCount.replace("{count}", "0"), { exact: true }).count(),
      0,
    );
    assert.equal(await area.getByText(labels.empty, { exact: true }).count(), 0);
    await area.getByRole("button", { name: labels.retry }).press("Enter");
    await area.getByText(fixture.name, { exact: true }).waitFor();
    assert.equal(state.reads, 2);
    assert.equal(
      await area.getByRole("searchbox", { name: labels.searchLabel }).inputValue(),
      "Synthetic",
    );
    assert.equal(await area.getByText(labels.readOnly, { exact: true }).isVisible(), true);
    assert.equal(await area.getByRole("link", { name: labels.addPrompt }).count(), 0);
    assert.equal(await area.getByRole("switch").count(), 0);
    assert.equal(await area.evaluate((el) => el.contains(document.activeElement)), true);
    assert.equal(await area.evaluate((el) => el.scrollWidth - el.clientWidth), 0);
    assert.deepEqual(edits, []);
  });
}

test("true empty, denied and a malformed directory are not interchangeable", async (t) => {
  for (const [options, kind] of [
    [{ rows: [] }, "empty"],
    [{ replies: [{ status: 403 }] }, "inaccessible"],
    [{ replies: [{ data: { items: [] } }] }, "failed"],
  ]) {
    const { page, i18n, state, edits } = await open(t, options);
    const labels = i18n.mcpService.prompt;
    const area = page.getByRole("region", { name: labels.title });
    await area.getByRole("heading", { name: labels[kind], exact: true }).waitFor();
    assert.equal(
      await area.getByRole("button", { name: labels.retry }).count(),
      kind === "failed" ? 1 : 0,
    );
    assert.equal(
      await area.getByText(labels.totalCount.replace("{count}", "0"), { exact: true }).count(),
      kind === "empty" ? 1 : 0,
    );
    assert.equal(state.reads, 1);
    assert.deepEqual(edits, []);
  }
});

test("an editor can filter, navigate, cancel deletion and toggle the existing draft", async (t) => {
  const { page, i18n, state, edits } = await open(t, {
    width: 390,
    query: "?prompt_q=NoMatch",
    allowEdit: true,
  });
  const labels = i18n.mcpService.prompt;
  const area = page.getByRole("region", { name: labels.title });
  await area.getByRole("heading", { name: labels.emptySearch, exact: true }).waitFor();
  await area.getByRole("button", { name: i18n.common.clearSearch }).press("Enter");
  const search = area.getByRole("searchbox", { name: labels.searchLabel });
  await area.getByText(fixture.name, { exact: true }).waitFor();
  assert.equal(await search.evaluate((el) => el === document.activeElement), true);
  assert.equal(await area.evaluate((el) => el.scrollWidth - el.clientWidth), 0);
  await search.fill("Synthetic");
  await page.waitForURL((url) => url.searchParams.get("prompt_q") === "Synthetic");
  const add = area.getByRole("link", { name: labels.addPrompt });
  const contrast = await add.evaluate((el) => {
    const luminance = (rgb) =>
      rgb
        .match(/[\d.]+/g)
        .slice(0, 3)
        .map(Number)
        .reduce((sum, channel, i) => {
          const v = channel / 255;
          return (
            sum +
            [0.2126, 0.7152, 0.0722][i] * (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4)
          );
        }, 0);
    const style = getComputedStyle(el);
    const a = luminance(style.color),
      b = luminance(style.backgroundColor);
    return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
  });
  assert.ok(contrast >= 4.5, `Create prompt contrast: ${contrast}`);
  await add.press("Enter");
  await page.waitForURL(
    (url) =>
      url.pathname.endsWith("/prompts/new") && url.searchParams.get("prompt_q") === "Synthetic",
  );
  await page.goBack();
  const link = area.getByRole("link", { name: fixture.name });
  await link.press("Enter");
  await page.waitForURL(
    (url) =>
      url.pathname.endsWith("/prompts/" + fixture.id) &&
      url.searchParams.get("prompt_q") === "Synthetic",
  );
  await page.goBack();
  const remove = area.getByRole("button", {
    name: labels.deleteNamed.replace("{name}", fixture.name),
  });
  await remove.press("Enter");
  const dialog = page.getByRole("alertdialog");
  await dialog.getByRole("button", { name: i18n.common.cancel }).press("Escape");
  await dialog.waitFor({ state: "hidden" });
  assert.equal(await remove.evaluate((el) => el === document.activeElement), true);
  assert.deepEqual(edits, []);
  const toggle = area.getByRole("switch", {
    name: labels.toggleNamed.replace("{name}", fixture.name),
  });
  assert.equal(await toggle.getAttribute("aria-checked"), "true");
  await toggle.press("Space");
  await area.getByText(labels.disabled, { exact: true }).waitFor();
  assert.equal(await toggle.getAttribute("aria-checked"), "false");
  assert.equal(edits.length, 1);
  assert.equal(edits[0].enabled, false);
  assert.ok(state.reads >= 2);
});

for (const [width, height, lang] of [
  [1440, 820, "en"],
  [390, 700, "zh"],
]) {
  test(`prompt activation does not overwrite a later template edit on ${width}px`, async (t) => {
    const { page, i18n, edits, state, applyAnotherEdit, savedPrompt } = await open(t, {
      width,
      height,
      lang,
      allowEdit: true,
    });
    const labels = i18n.mcpService.prompt;
    const area = page.getByRole("region", { name: labels.title });
    const toggle = area.getByRole("switch", {
      name: labels.toggleNamed.replace("{name}", fixture.name),
    });
    await toggle.waitFor();
    assert.equal(await toggle.getAttribute("aria-checked"), "true");

    const latest = {
      ...fixture,
      name: "updated_handoff_summary",
      description: "Updated by an editor while the catalog is already open.",
      content: "Read the approved {{shift}} inspection handoff.",
      parameters: [{ name: "shift", required: true }],
    };
    applyAnotherEdit(latest);

    await toggle.press("Space");
    await area.getByText(labels.disabled, { exact: true }).waitFor();
    assert.deepEqual(edits, [{ enabled: false }]);
    assert.deepEqual(savedPrompt(), { ...latest, enabled: false });
    await area.getByRole("link", { name: latest.name, exact: true }).waitFor();
    assert.ok(state.reads >= 2);
  });
}

for (const [width, height, lang] of [
  [1366, 768, "en"],
  [390, 844, "zh"],
]) {
  test(`prompt previews accept static text and server variables without custom parameters at ${width}px`, async (t) => {
    const { page, i18n } = await open(t, { width, height, lang });
    const requests = [];
    await page.route("**/v1/template/preview", (route) => {
      const request = route.request().postDataJSON();
      requests.push(request);
      return route.fulfill({
        json: {
          rendered: request.template
            .replaceAll("{{#if ctx}}Note{{/if}}", "")
            .replaceAll("{{_date}}", "2026-12-10")
            .replaceAll("{{line}}", request.values.line ?? ""),
        },
      });
    });
    await page.goto(new URL(base + "/prompts/new", origin).href);
    const text = page.getByRole("textbox", { name: i18n.mcpService.prompt.content, exact: true });
    const preview = page.getByRole("button", {
      name: i18n.mcpService.prompt.previewRender,
      exact: true,
    });
    const dialog = page.getByRole("dialog", {
      name: i18n.mcpService.tool.previewTitle,
      exact: true,
    });
    const run = dialog.getByRole("button", { name: i18n.mcpService.tool.previewRun, exact: true });
    await text.waitFor();
    assert.equal(await preview.isDisabled(), true);
    for (const body of ["Inspection summary", "Inspection date: {{_date}}"]) {
      await text.fill(body);
      await page.waitForFunction((el) => el.textContent.length > 0, await text.elementHandle());
      assert.equal(await preview.isEnabled(), true);
      await preview.click();
      if (width === 390) assert.equal(Math.round((await dialog.boundingBox()).width), width);
      await run.press("Enter");
      await dialog
        .locator("pre")
        .getByText(body.replaceAll("{{_date}}", "2026-12-10"), { exact: true })
        .waitFor();
      assert.deepEqual(requests.at(-1), { template: body, mode: "TEXT", values: {} });
      if (process.env.MCP_PREVIEW_SHOTS && body.includes("{{_date}}"))
        await page.screenshot({
          path: process.env.MCP_PREVIEW_SHOTS + "/prompt-" + width + ".png",
          animations: "disabled",
        });
      await dialog.getByRole("button", { name: i18n.common.cancel, exact: true }).click();
      await dialog.waitFor({ state: "hidden" });
    }
    await text.fill("{{#if ctx}}Note{{/if}}");
    await preview.click();
    const emptyResult = dialog.getByText(i18n.mcpService.tool.previewEmptyResult, { exact: true });
    assert.equal(await emptyResult.count(), 0);
    await run.click();
    await emptyResult.waitFor();
    assert.deepEqual(requests.at(-1).values, {});
    await dialog.getByRole("button", { name: i18n.common.cancel, exact: true }).click();
    await text.fill("Line: {{line}}");
    await page.getByRole("button", { name: i18n.mcpService.tool.addParam, exact: true }).click();
    await page.getByRole("textbox", { name: i18n.common.name, exact: true }).last().fill("line");
    await preview.click();
    await run.click();
    await page.getByText(i18n.mcpService.tool.previewEmptyValues, { exact: true }).waitFor();
    assert.equal(requests.length, 3);
    await dialog.getByPlaceholder(i18n.mcpService.tool.previewParamPlaceholder).fill("A1");
    await run.click();
    await dialog.locator("pre").getByText("Line: A1", { exact: true }).waitFor();
    assert.deepEqual(requests.at(-1), {
      mode: "TEXT",
      template: "Line: {{line}}",
      values: { line: "A1" },
    });
    await dialog.getByRole("button", { name: i18n.common.cancel, exact: true }).click();
    await text.fill("  ");
    assert.equal(await preview.isDisabled(), true);
  });
}

test("a parameter scan invalidates an in-flight preview and retains entered values", async (t) => {
  const { page, i18n } = await open(t, {});
  await page.goto(new URL(base + "/prompts/new", origin).href);
  const scan = Promise.withResolvers();
  const render = Promise.withResolvers();
  const released = Promise.withResolvers();
  t.after(() => {
    scan.resolve();
    render.resolve();
  });
  const requests = [];
  await page.route("**/v1/template/extract", async (route) => {
    await scan.promise;
    await route.fulfill({ json: { variables: ["line", "station"] } });
  });
  await page.route("**/v1/template/preview", async (route) => {
    requests.push(route.request().postDataJSON());
    if (requests.length === 1) {
      await render.promise;
      await route.fulfill({ json: { rendered: "Stale preview" } });
      released.resolve();
    } else {
      await route.fulfill({ json: { rendered: "Updated preview" } });
    }
  });
  await page
    .getByRole("textbox", { name: i18n.mcpService.prompt.content, exact: true })
    .fill("{{line}} / {{station}}");
  await page.getByRole("button", { name: i18n.mcpService.tool.addParam, exact: true }).click();
  await page.getByRole("textbox", { name: i18n.common.name, exact: true }).last().fill("line");
  const scanning = page.waitForRequest((r) => new URL(r.url()).pathname === "/v1/template/extract");
  await page.getByRole("button", { name: i18n.mcpService.tool.scanParams, exact: true }).click();
  await scanning;
  await page
    .getByRole("button", { name: i18n.mcpService.prompt.previewRender, exact: true })
    .click();
  const dialog = page.getByRole("dialog", { name: i18n.mcpService.tool.previewTitle, exact: true });
  const run = dialog.getByRole("button", { name: i18n.mcpService.tool.previewRun, exact: true });
  await dialog.getByRole("textbox", { name: "line", exact: true }).fill("A1");
  const rendering = page.waitForRequest(
    (r) => new URL(r.url()).pathname === "/v1/template/preview",
  );
  await run.click();
  await rendering;
  scan.resolve();
  await dialog.getByRole("textbox", { name: "station", exact: true }).waitFor();
  assert.equal(await dialog.getByRole("textbox", { name: "line", exact: true }).inputValue(), "A1");
  await run.click();
  await dialog.getByText("Updated preview", { exact: true }).waitFor();
  render.resolve();
  await released.promise;
  await page.evaluate(
    () => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))),
  );
  assert.equal(await dialog.locator("pre").innerText(), "Updated preview");
  assert.deepEqual(requests[1].values, { line: "A1", station: null });
});
