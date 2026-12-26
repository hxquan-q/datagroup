import assert from "node:assert/strict";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.MCP_DENSITY_ORIGIN || "http://127.0.0.1:5188");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const captures = process.env.MCP_DENSITY_SHOTS;
const beforeChanges = process.env.MCP_DENSITY_BEFORE === "1";
const base = "/mcp-services/density";
const api = "/v1" + base;
const subject = {
  id: "assembly",
  name: "Assembly quality tracking and incoming inspection indicators",
  description: "A synthetic workspace for line operators and quality engineers.",
  aliases: ["Assembly", "Quality report"],
  datasource_id: "source-1",
  datasource_name: "Synthetic Factory",
  updated_at: "2026-12-08T09:00:00Z",
};
const service = {
  id: "density",
  code: "manufacturing_quality_inspection_and_traceability",
  name: "Manufacturing quality inspection and traceability",
  description: "A synthetic service for assembly inspection trends and quality checks.",
  status: "PUBLISHED",
  active_version_number: 7,
  endpoint_path:
    "https://mcp.example.invalid/assembly/reports/manufacturing_quality_inspection_and_traceability/mcp",
  tool_count: 3,
  updated_at: "2026-12-08T09:00:00Z",
};
const listed = (data) => ({ data, total: data.length, total_pages: 1 });
const routes = {
  basics: [base + "/basic", en.mcpService.tab.basic],
  access: [base + "/connect", en.mcpService.tab.connect],
  scope: [base + "/scope", subject.name],
  release: [base + "/version", en.mcpService.release.changesTitle],
  history: [base + "/version", en.mcpService.release.historyTitle],
  playground: [base + "/playground", en.playground.placeholder],
  subject: ["/subjects/assembly/settings", en.subject.nameAliasesDescription],
  network: ["/settings/network-access", en.networkAccess.advertisedAddress],
};
let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.MCP_DENSITY_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
  if (captures) await mkdir(captures, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, width, { changes = true, relative = false, locale = "en" } = {}) {
  const context = await browser.newContext({
    viewport: { width, height: 844 },
    colorScheme: width === 390 ? "dark" : "light",
    reducedMotion: "reduce",
    hasTouch: width === 390,
    permissions: ["clipboard-read", "clipboard-write"],
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const errors = [];
  const writes = [];
  let current = {
    ...service,
    endpoint_path: relative ? "/" + service.code + "/mcp" : service.endpoint_path,
  };
  let currentSubject = { ...subject };
  let network = {
    access_scope: "LOCAL",
    public_base_url: "",
    listen_address: "127.0.0.1",
    listen_port: 8085,
    interfaces: [{ name: "loopback", address: "127.0.0.1", family: "IPv4", kind: "LOOPBACK" }],
  };
  await page.addInitScript((locale) => {
    localStorage.setItem("access_token", "local-browser-fixture");
    localStorage.setItem("locale", locale);
  }, locale);
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const method = request.method();
    const requestPath = url.pathname;
    const json = (data) => route.fulfill({ json: data });
    if (method === "PUT") {
      const body = request.postDataJSON();
      writes.push([requestPath, body]);
      if (requestPath === api) {
        current = { ...current, ...body };
        return json({ id: current.id });
      }
      if (requestPath === "/v1/subjects/assembly") {
        currentSubject = { ...currentSubject, ...body };
        return json({ id: currentSubject.id });
      }
      if (requestPath === "/v1/system/network-access") {
        network = { ...network, ...body };
        return json(network);
      }
    }
    if (!["GET", "HEAD"].includes(method)) return route.fulfill({ status: 405, json: {} });
    if (
      /^\/v1\/subjects\/assembly\/(tables|metrics|terms|concepts|validation-cases)$/.test(
        requestPath,
      )
    )
      return json(listed([]));
    if (requestPath.endsWith("/publish-check")) return json({ blockers: [], warnings: [] });
    if (requestPath.endsWith("/access") && requestPath !== api + "/access")
      return json({ admin: true });
    if (requestPath.startsWith("/v1/acls/")) return json([]);
    if (requestPath.endsWith("/stats"))
      return json({ total_calls: 2, success_rate: 100, daily_trend: [] });
    switch (requestPath) {
      case "/v1/auth/me":
        return json({ id: "editor", name: "Local editor", role: "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/system/network-access":
        return json(network);
      case "/v1/assistant/capabilities":
        return json({ models: [], commands_enabled: false, mcp_enabled: true });
      case "/v1/mcp-services":
        return json(listed([current]));
      case "/v1/subjects":
        return json(listed([currentSubject]));
      case "/v1/subjects/assembly":
        return json(currentSubject);
      case api:
        return json(current);
      case api + "/diff":
        return json({
          has_changes: changes,
          active_version_number: 7,
          changes: changes
            ? [{ object_type: "BASIC_INFO", object_name: "Assembly line", action: "MODIFIED" }]
            : [],
        });
      case api + "/data-scope":
        return json({
          items: [
            {
              id: "fixture-scope",
              scope_type: "SUBJECT",
              reference_id: "assembly",
              reference_name: subject.name,
            },
          ],
          resolved_data_sources: [],
        });
      case api + "/snapshots":
        return json([
          {
            id: "v7",
            service_id: "density",
            version_number: 7,
            release_note: "Published verified inspection scope",
            created_at: "2026-12-08T09:00:00Z",
          },
          {
            id: "v6",
            service_id: "density",
            version_number: 6,
            release_note: "",
            created_at: "2026-12-07T09:00:00Z",
          },
        ]);
      case api + "/tools":
        return json({ prebuilt: [], custom: [] });
      case api + "/access":
        return json({ access_key: "fixture-key", ip_allowlist: [], call_timeout_seconds: null });
      case api + "/prompts":
      case api + "/playground/sessions":
        return json([]);
      default:
        return route.fulfill({ status: 404, json: {} });
    }
  });
  return { page, errors, writes };
}

for (const width of [1440, 1024, 390]) {
  test("inspects local content surfaces at " + width, { timeout: 130000 }, async (t) => {
    const { page, errors, writes } = await fixture(t, width);
    const boxes = {};
    const destinations = process.env.MCP_DENSITY_ROUTES?.split(",") ?? Object.keys(routes);
    for (const key of destinations) {
      const [url, anchor] = routes[key];
      await page.goto(new URL(url, origin).href);
      const marker =
        key === "playground"
          ? page.getByPlaceholder(anchor)
          : key === "scope"
            ? page.getByText(anchor, { exact: true }).last()
            : page.getByRole("heading", { name: anchor, exact: true }).last();
      await marker.waitFor();
      if (key === "access")
        await page.getByText(service.endpoint_path, { exact: true }).first().waitFor();
      if (key === "release" || key === "history")
        await page.getByText("Published verified inspection scope", { exact: true }).waitFor();
      if (!beforeChanges && key === "playground" && width === 390) {
        const composer = await marker.boundingBox();
        assert.ok(
          composer && composer.y + composer.height <= 844,
          "the empty playground keeps the composer in view",
        );
      }
      if (["history", "access"].includes(key)) await marker.scrollIntoViewIfNeeded();
      if (captures)
        await page.screenshot({
          path: path.join(captures, width + "-" + key + ".png"),
          animations: "disabled",
        });

      boxes[key] = await page.evaluate(() => {
        const round = Math.round;
        const list = (s) =>
          [...document.querySelectorAll(s)]
            .filter((el) => el.getClientRects().length)
            .slice(0, 12)
            .map((el) => {
              const rect = el.getBoundingClientRect();
              const css = getComputedStyle(el);
              return {
                label: (el.innerText ?? "").trim().replace(/\s+/g, " ").slice(0, 42),
                w: round(rect.width),
                h: round(rect.height),
                top: round(rect.top),
                pad: css.paddingBlockStart,
                min: css.minHeight,
              };
            });
        return {
          pageWidth: document.documentElement.clientWidth,
          scrollWidth: document.documentElement.scrollWidth,
          mainWidth: document.querySelector(".app-main")?.clientWidth ?? 0,
          mainScrollWidth: document.querySelector(".app-main")?.scrollWidth ?? 0,
          headings: list(".app-main h2, .app-main h3"),
          frames: list(".app-main .work-surface, .app-main .scope-panel"),
          settings: list(".app-main .page-section"),
          inputs: list(".app-main input, .app-main textarea, .app-main [contenteditable]"),
        };
      });
      assert.ok(boxes[key].scrollWidth <= boxes[key].pageWidth + 1, "document overflow at " + key);
      if (!beforeChanges)
        assert.ok(
          boxes[key].mainScrollWidth <= boxes[key].mainWidth + 1,
          "workspace overflow at " + key,
        );
    }
    assert.deepEqual(errors, []);
    assert.deepEqual(writes, [], "capture never changes data");
    if (captures)
      await writeFile(path.join(captures, width + "-dom.json"), JSON.stringify(boxes, null, 2));
  });
}

test(
  "the compact basics form still saves the same draft payload",
  { skip: beforeChanges },
  async (t) => {
    const { page, errors, writes } = await fixture(t, 390);
    await page.goto(new URL(base + "/basic", origin).href);
    const name = page.getByRole("textbox", { name: en.common.name, exact: true });
    await name.fill("Reviewed inspection service");
    await page.getByRole("button", { name: en.common.save, exact: true }).click();
    await page.getByRole("heading", { name: "Reviewed inspection service", exact: true }).waitFor();
    assert.deepEqual(writes, [
      [
        api,
        {
          name: "Reviewed inspection service",
          description: service.description,
        },
      ],
    ]);
    assert.deepEqual(errors, []);
  },
);

test(
  "empty release controls compact without changing draft actions",
  { skip: beforeChanges },
  async (t) => {
    const { page, errors, writes } = await fixture(t, 390, { changes: false, relative: true });
    await page.goto(new URL(base + "/version", origin).href);
    const comparison = page.getByText(en.mcpService.release.noChanges.replace("{version}", "7"), {
      exact: true,
    });
    await comparison.waitFor();
    assert.equal(await page.getByPlaceholder(en.mcpService.releaseNotePlaceholder).count(), 0);
    assert.ok(
      await page.getByRole("button", { name: en.mcpService.release.publishNew }).isDisabled(),
    );

    await page.goto(new URL(base + "/connect#mcp-service-client-setup", origin).href);
    const address = page.getByLabel(en.mcpService.accessConfig.externalOrigin);
    await address.waitFor();
    const main = page.locator(".app-main");
    assert.equal(await main.evaluate((el) => el.scrollWidth - el.clientWidth), 0);
    await address.fill("https://mcp.example.invalid");
    await page
      .getByRole("button", { name: en.mcpService.accessConfig.copyCommand, exact: true })
      .waitFor();
    assert.equal(await main.evaluate((el) => el.scrollWidth - el.clientWidth), 0);
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  },
);

test("compact subject settings preserve aliases, save and the permissions action", async (t) => {
  const { page, errors, writes } = await fixture(t, 390);
  await page.goto(new URL("/subjects/assembly/settings", origin).href);
  const settings = page.locator(".app-main .settings-column");
  const editor = settings.getByRole("region", { name: en.subject.nameAliasesDescription });
  const save = editor.getByRole("button", { name: en.common.save, exact: true });
  await editor.getByText("Quality report", { exact: true }).waitFor();
  assert.equal(
    await settings.locator(".work-surface").count(),
    0,
    "only one frame groups the settings",
  );
  assert.equal(await settings.getByRole("region").count(), 3);
  assert.ok(await save.isDisabled());

  await editor.getByRole("button", { name: en.common.addAlias }).click();
  const aliasInput = editor.getByRole("textbox", { name: en.common.addAlias, exact: true });
  await aliasInput.fill("Inspection summary");
  await aliasInput.press("Enter");
  await editor.getByText("Inspection summary", { exact: true }).waitFor();
  await editor
    .getByRole("textbox", { name: en.common.name, exact: true })
    .fill("Reviewed assembly");
  await save.click();
  await page.getByRole("heading", { name: "Reviewed assembly", exact: true }).waitFor();
  assert.ok(await save.isDisabled());

  await settings.getByRole("button", { name: en.permission.button, exact: true }).click();
  const dialog = page.getByRole("dialog", { name: en.permission.title, exact: true });
  await dialog.getByText(en.permission.empty, { exact: true }).waitFor();
  await page.keyboard.press("Escape");
  await dialog.waitFor({ state: "hidden" });

  assert.deepEqual(writes, [
    [
      "/v1/subjects/assembly",
      {
        name: "Reviewed assembly",
        description: subject.description,
        aliases: [...subject.aliases, "Inspection summary"],
      },
    ],
  ]);
  assert.deepEqual(errors, []);
});

for (const { width, locale, messages } of [
  { width: 1440, locale: "en", messages: en },
  { width: 1024, locale: "en", messages: en },
  { width: 390, locale: "zh", messages: zh },
]) {
  test("continuous labelled subject form, validation and alias focus at " + width, async (t) => {
    const { page, errors, writes } = await fixture(t, width, { locale });
    await page.goto(new URL("/subjects/assembly/settings", origin).href);
    const editor = page.getByRole("region", { name: messages.subject.nameAliasesDescription });
    const name = editor.getByRole("textbox", { name: messages.common.name, exact: true });
    const description = editor.getByRole("textbox", {
      name: messages.common.description,
      exact: true,
    });
    const aliases = editor.getByRole("group", { name: messages.common.aliases, exact: true });
    const add = aliases.getByRole("button", { name: messages.common.addAlias });
    await editor.getByText("Quality report", { exact: true }).waitFor();
    assert.equal(await editor.locator(".form-field-rows > .form-field-row").count(), 3);

    const layout = await editor.locator(".form-field-row").evaluateAll((rows) =>
      rows.map((row) => {
        const label = row.firstElementChild.getBoundingClientRect();
        const content = row.lastElementChild.getBoundingClientRect();
        return {
          labelLeft: label.left,
          labelBottom: label.bottom,
          controlLeft: content.left,
          controlTop: content.top,
        };
      }),
    );
    if (width >= 768) {
      assert.ok(layout[0].controlLeft > layout[0].labelLeft);
      assert.ok(layout.every((row) => row.controlLeft === layout[0].controlLeft));
    } else {
      assert.ok(
        layout.every(
          (row) => row.controlTop >= row.labelBottom && row.controlLeft === row.labelLeft,
        ),
      );
    }

    assert.ok(await description.isVisible());
    assert.notEqual(await description.getAttribute("id"), await name.getAttribute("id"));
    assert.equal(await name.getAttribute("required"), "");
    await name.fill(" ");
    await editor.getByRole("button", { name: messages.common.save, exact: true }).click();
    const message = await editor.getByRole("alert").innerText();
    assert.equal(message, messages.common.required.replace("{name}", messages.common.name));
    assert.equal(await name.getAttribute("aria-invalid"), "true");
    const errId = await editor.getByRole("alert").getAttribute("id");
    assert.equal(await name.getAttribute("aria-describedby"), errId);
    assert.ok(await name.evaluate((el) => document.activeElement === el));
    assert.deepEqual(writes, []);

    await add.press("Enter");
    const aliasInput = aliases.getByRole("textbox", {
      name: messages.common.addAlias,
      exact: true,
    });
    await aliasInput.waitFor();
    assert.ok(await aliasInput.evaluate((el) => document.activeElement === el));
    await aliasInput.fill("Cancel this alias");
    await aliasInput.press("Escape");
    await add.waitFor();
    assert.equal(await aliases.getByText("Cancel this alias", { exact: true }).count(), 0);
    // Cancelling the alias editor focuses the add-alias button after the next render.
    const addAlias = await add.elementHandle();
    assert.ok(addAlias);
    try {
      await page.waitForFunction((el) => document.activeElement === el, addAlias);
    } finally {
      await addAlias.dispose();
    }
    await add.press("Enter");
    await aliasInput.fill("Accepted keyboard alias");
    await aliasInput.press("Enter");
    await aliases.getByText("Accepted keyboard alias", { exact: true }).waitFor();
    assert.ok(await add.evaluate((el) => document.activeElement === el));

    await name.fill("Confirmed keyboard subject");
    await name.press("Enter");
    await page.getByRole("heading", { name: "Confirmed keyboard subject", exact: true }).waitFor();
    assert.deepEqual(writes, [
      [
        "/v1/subjects/assembly",
        {
          name: "Confirmed keyboard subject",
          description: subject.description,
          aliases: [...subject.aliases, "Accepted keyboard alias"],
        },
      ],
    ]);
    assert.equal(await editor.getByRole("alert").count(), 0);
    assert.deepEqual(errors, []);
    if (captures)
      await page.screenshot({
        path: path.join(captures, width + "-subject-field-rows.png"),
        animations: "disabled",
      });
  });
}

test("composing Chinese text does not submit or dismiss an alias", async (t) => {
  const { page, errors, writes } = await fixture(t, 390, { locale: "zh" });
  await page.goto(new URL("/subjects/assembly/settings", origin).href);
  const aliases = page.getByRole("group", { name: zh.common.aliases, exact: true });
  const add = aliases.getByRole("button", { name: zh.common.addAlias });
  await add.press("Enter");
  const input = aliases.getByRole("textbox", { name: zh.common.addAlias, exact: true });
  await page.waitForFunction((el) => el === document.activeElement, await input.elementHandle());

  await input.evaluate((el) => {
    el.addEventListener("keydown", (event) => {
      if (event.key === "Enter" && event.isComposing) document.body.dataset.composingEnter = "true";
    });
  });
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Input.imeSetComposition", { text: "质检", selectionStart: 2, selectionEnd: 2 });
  await page.keyboard.press("Enter");
  assert.equal(await page.locator("body").getAttribute("data-composing-enter"), "true");
  assert.ok(await input.isVisible());
  assert.ok(await input.evaluate((el) => el === document.activeElement));

  await cdp.send("Input.insertText", { text: "质检" });
  assert.equal(await input.inputValue(), "质检");
  await input.press("Enter");
  const tag = aliases.getByText("质检", { exact: true });
  await tag.waitFor();
  assert.equal(await tag.count(), 1);
  await page.waitForFunction((el) => el === document.activeElement, await add.elementHandle());
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});

for (const [width, locale, labels] of [
  [1366, "en", en],
  [390, "zh", zh],
]) {
  test(`alias removal names its target and continues keyboard editing at ${width}px`, async (t) => {
    const { page, errors, writes } = await fixture(t, width, { locale });
    await page.goto(new URL(routes.subject[0], origin).href);
    const editor = page.getByRole("region", { name: labels.subject.nameAliasesDescription });
    const aliases = editor.getByRole("group", { name: labels.common.aliases, exact: true });
    const add = aliases.getByRole("button", { name: labels.common.addAlias });
    const remove = (alias) =>
      aliases.getByRole("button", {
        name: labels.common.removeAlias.replace("{alias}", alias),
        exact: true,
      });
    const focused = async (button) =>
      assert.equal(await button.evaluate((el) => document.activeElement === el), true);
    const addValue = async (text) => {
      await add.press("Enter");
      const input = aliases.getByRole("textbox", { name: labels.common.addAlias, exact: true });
      await input.fill(text);
      await input.press("Enter");
    };

    await addValue("Shift Quality");
    await editor.getByRole("textbox", { name: labels.common.name, exact: true }).focus();
    await page.keyboard.press("Tab");
    await focused(remove("Assembly"));
    await page.keyboard.press("Tab");
    await focused(remove("Quality report"));
    await page.keyboard.press("Enter");
    await focused(remove("Shift Quality"));
    await page.keyboard.press("Space");
    await focused(remove("Assembly"));
    await page.keyboard.press("Enter");
    await focused(add);
    assert.equal(await aliases.getByRole("button").count(), 1);
    assert.deepEqual(writes, []);

    await addValue("Saved alias");
    assert.deepEqual(writes, []);
    const save = editor.getByRole("button", { name: labels.common.save, exact: true });
    await save.click();
    await page.waitForFunction(
      (el) => el.disabled && el.getAttribute("aria-busy") === "false",
      await save.elementHandle(),
    );
    const read = page.waitForResponse(
      (r) =>
        r.request().method() === "GET" &&
        new URL(r.url()).pathname === "/v1/subjects/assembly" &&
        r.ok(),
    );
    await page.reload();
    assert.deepEqual((await (await read).json()).aliases, ["Saved alias"]);
    await remove("Saved alias").waitFor();
    assert.equal(await aliases.getByRole("button").count(), 2);
    assert.deepEqual(writes, [
      [
        "/v1/subjects/assembly",
        { name: subject.name, description: subject.description, aliases: ["Saved alias"] },
      ],
    ]);
    assert.deepEqual(errors, []);
  });
}

for (const [width, locale, labels] of [
  [1366, "en", en],
  [390, "zh", zh],
]) {
  test(`keyboard alias removal preserves focus and is saved once at ${width}px`, async (t) => {
    const { page, errors, writes } = await fixture(t, width, { locale });
    await page.goto(new URL("/subjects/assembly/settings", origin).href);
    const editor = page.getByRole("region", {
      name: labels.subject.nameAliasesDescription,
      exact: true,
    });
    const group = editor.getByRole("group", { name: labels.common.aliases, exact: true });
    const remove = (alias) =>
      group.getByRole("button", {
        name: labels.common.removeAlias.replace("{alias}", alias),
        exact: true,
      });
    const add = group.getByRole("button", { name: labels.common.addAlias });
    let attempts = 0;
    const pending = Promise.withResolvers();
    t.after(() => pending.resolve());
    await page.route("**/v1/subjects/assembly", async (route) => {
      if (route.request().method() === "PUT" && ++attempts === 1) {
        await pending.promise;
        return route.fulfill({ status: 503, json: {} });
      }
      return route.fallback();
    });
    await group.getByText("Assembly", { exact: true }).waitFor();
    assert.equal(await remove("Assembly").count(), 1);
    if (captures)
      await page.screenshot({
        path: path.join(captures, `subject-aliases-${width}.png`),
        animations: "disabled",
      });
    await remove("Assembly").press("Enter");
    assert.equal(
      await remove("Quality report").evaluate((el) => el === document.activeElement),
      true,
    );
    await page.keyboard.press("Space");
    assert.equal(await add.evaluate((el) => el === document.activeElement), true);
    assert.deepEqual(writes, []);
    const requested = page.waitForRequest(
      (r) => r.method() === "PUT" && new URL(r.url()).pathname === "/v1/subjects/assembly",
    );
    const save = editor.getByRole("button", { name: labels.common.save, exact: true });
    await save.click();
    await requested;
    try {
      assert.equal(await add.isDisabled(), true);
      assert.equal(
        await editor.getByRole("textbox", { name: labels.common.name, exact: true }).isDisabled(),
        true,
      );
    } finally {
      pending.resolve();
    }
    await page.waitForFunction((el) => !el.matches(":disabled"), await add.elementHandle());
    assert.equal(await save.isEnabled(), true);
    assert.equal(await remove("Assembly").count(), 0);
    assert.equal(await remove("Quality report").count(), 0);
    await save.click();
    await page.waitForFunction(
      (el) => el.disabled && el.getAttribute("aria-busy") === "false",
      await save.elementHandle(),
    );
    assert.equal(attempts, 2);
    assert.equal(writes.length, 1);
    assert.deepEqual(writes[0][1].aliases, []);
    assert.equal(await save.isDisabled(), true);
    assert.deepEqual(errors, []);
  });
}
