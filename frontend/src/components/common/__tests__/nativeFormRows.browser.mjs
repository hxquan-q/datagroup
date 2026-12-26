// Exercise the installed Element Plus forms on the real app routes with loopback fixtures only.
import assert from "node:assert/strict";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.NATIVE_FORM_ORIGIN ?? "http://127.0.0.1:5188");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const shots = process.env.NATIVE_FORM_SHOTS;
const olderLayout = process.env.NATIVE_FORM_BEFORE === "1";
const settingsPage = "/settings/assistant/behavior";
const servicePath = "/mcp-services/native-form";
const serviceApi = "/v1" + servicePath;
const assistantApi = "/v1/assistant/admin/settings";
const service = {
  id: "native-form",
  name: "Synthetic inspection assistant",
  code: "synthetic_inspection",
  description: "A local fixture with no external service.",
  status: "PUBLISHED",
  active_version_number: 7,
  endpoint_path: "/synthetic_inspection/mcp",
  tool_count: 3,
  updated_at: "2026-12-08T09:00:00Z",
};
const settings = {
  system_prompt: "Synthetic console instruction",
  timeout_seconds: 120,
  commands_enabled: true,
  mcp_enabled: true,
};
let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.NATIVE_FORM_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, width, { readOnly = false, fail = false } = {}) {
  const mobile = width === 390;
  const context = await browser.newContext({
    viewport: { width, height: mobile ? 844 : 900 },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  const ui = mobile ? zh : en;
  const writes = [];
  const errors = [];
  let failRead = fail;
  let current = { ...service };
  const scoped = {
    chat: { ...settings },
    platform: { ...settings, system_prompt: "Synthetic platform scope" },
  };
  await page.addInitScript(
    (language) => {
      localStorage.setItem("locale", language);
      localStorage.setItem("access_token", "synthetic-native-form-fixture");
    },
    mobile ? "zh" : "en",
  );
  page.setDefaultTimeout(9000);
  page.on("pageerror", (err) => errors.push(err.message));
  await page.route("**/*", (route) => {
    const req = route.request();
    const url = new URL(req.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const json = (data) => route.fulfill({ json: data });
    const scope = url.searchParams.get("scope") === "platform" ? "platform" : "chat";
    if (req.method() === "PUT") {
      const body = req.postDataJSON();
      writes.push([url.pathname, scope, body]);
      if (url.pathname === assistantApi) {
        scoped[scope] = { ...scoped[scope], ...body };
        return json(scoped[scope]);
      }
      if (url.pathname === serviceApi && !readOnly) {
        current = { ...current, ...body };
        return json({ id: service.id });
      }
    }
    if (!["GET", "HEAD"].includes(req.method())) return route.fulfill({ status: 405, json: {} });
    switch (url.pathname) {
      case "/v1/auth/me":
        return json({ id: "fixture", name: "Local reviewer", role: "ADMIN" });
      case "/v1/assistant/admin/access":
        return json({ admin: !readOnly });
      case "/v1/assistant/capabilities":
        return json({ models: [], commands_enabled: false, mcp_enabled: false });
      case "/v1/assistant/admin/settings":
        if (scope === "chat" && failRead) {
          failRead = false;
          return route.fulfill({ status: 503, json: {} });
        }
        return json(scoped[scope]);
      case "/v1/acls/MCP_SERVICE/native-form":
        return route.fulfill({ status: readOnly ? 403 : 200, contentType: "application/json" });
      case "/v1/mcp-services":
        return json({ data: [current], total: 1, total_pages: 1 });
      case serviceApi:
        return json(current);
      case serviceApi + "/diff":
        return json({ has_changes: false, changes: [], active_version_number: 7 });
      case serviceApi + "/stats":
        return json({ total_calls: 2, success_rate: 100, daily_trend: [] });
      default:
        return json({});
    }
  });
  const open = (target) => page.goto(new URL(target, origin).href);
  return { page, ui, open, errors, writes };
}

async function formGeometry(page) {
  return await page.locator("form.ep-form:visible").evaluate((form) => {
    const items = [...form.querySelectorAll(".ep-form-item")];
    const positions = items.map((item) => {
      const textLabel = item.querySelector(".ep-form-item__label");
      const label = textLabel.getBoundingClientRect();
      const text = document.createRange();
      text.selectNodeContents(textLabel);
      const textBottom = text.getBoundingClientRect().bottom;
      const input = item.querySelector(".ep-form-item__content").getBoundingClientRect();
      const row = item.getBoundingClientRect();
      return {
        className: item.className,
        x: Math.round(input.x),
        labelBottom: Math.round(label.bottom),
        labelTextBottom: Math.round(textBottom),
        contentTop: Math.round(input.top),
        labelRight: Math.round(label.right),
        top: Math.round(row.top),
        bottom: Math.round(row.bottom),
      };
    });
    const host = form.querySelector(".form-field-rows");
    const main = document.querySelector(".app-main");
    return {
      positions,
      width: host?.clientWidth ?? form.clientWidth,
      wrapperCount: form.querySelectorAll(".form-field-rows--element-plus").length,
      overflow: main.scrollWidth - main.clientWidth,
      buttons: form.querySelectorAll('button[type="submit"]').length,
    };
  });
}

for (const width of [1440, 1024, 390])
  test("shared native form rows at " + width, async (t) => {
    const { page, open, writes, errors, ui } = await fixture(t, width);
    const pages = {};
    for (const [name, target, expectedRows] of [
      ["assistant", settingsPage, 4],
      ["mcp", servicePath + "/basic", 2],
    ]) {
      await open(target);
      const form = page.locator("form.ep-form:visible");
      await form.getByRole("button", { name: ui.common.save, exact: true }).waitFor();
      if (!olderLayout) {
        await form.locator(".form-field-rows--element-plus").waitFor();
        await page.waitForFunction(() => {
          const stack = document.querySelector(".form-field-rows--element-plus");
          const first = stack.querySelector(".ep-form-item");
          return (
            stack.clientWidth < 512 ||
            first.querySelector(".ep-form-item__label").getBoundingClientRect().right <=
              first.querySelector(".ep-form-item__content").getBoundingClientRect().left + 1
          );
        });
      }
      const box = await formGeometry(page);
      pages[name] = box;
      if (shots)
        await page.screenshot({
          path: path.join(shots, `${name}-${width}.png`),
          animations: "disabled",
        });
      if (olderLayout) continue;
      assert.equal(box.wrapperCount, 1);
      assert.equal(box.positions.length, expectedRows);
      assert.equal(box.buttons, 1);
      assert.equal(box.overflow, 0);
      assert.ok(
        box.positions.every((row) => row.labelTextBottom <= row.bottom + 1),
        "wrapped label text stays wholly inside its own row",
      );
      assert.ok(box.positions.every((row) => row.x === box.positions[0].x));
      assert.ok(
        box.positions.slice(1).every((row, index) => row.top >= box.positions[index].bottom - 1),
      );
      if (box.width >= 512) assert.ok(box.positions.every((row) => row.x + 1 >= row.labelRight));
      else assert.ok(box.positions.every((row) => row.contentTop >= row.labelBottom - 1));
    }
    if (shots)
      await writeFile(path.join(shots, `${width}-geometry.json`), JSON.stringify(pages, null, 2));
    assert.deepEqual(errors, []);
    assert.deepEqual(writes, []);
  });

for (const width of [1440, 390])
  test("assistant native retry, validation, scope cancel and exact save at " + width, async (t) => {
    if (olderLayout) return;
    const { page, ui, open, errors, writes } = await fixture(t, width, { fail: true });
    await open(settingsPage);
    await page.getByText(ui.common.loadFailed, { exact: true }).last().waitFor();
    await page.getByRole("button", { name: ui.common.refresh, exact: true }).click();
    const form = page.locator("form.ep-form:visible");
    const prompt = form.getByRole("textbox", {
      name: ui.assistantSettings.systemPrompt,
      exact: true,
    });
    await prompt.waitFor();
    const names =
      width === 390
        ? { command: "命令菜单", chat: "业务问数", platform: "平台助手" }
        : { command: "Command menu", chat: "Ask Data", platform: "Platform Assistant" };
    const commands = form.getByRole("switch", { name: names.command, exact: true });
    assert.equal(await commands.getAttribute("aria-describedby"), "assistant-commands-help");
    const hints = await form.locator(".behavior-hint").evaluateAll((elements) => {
      const canvas = document.createElement("canvas");
      canvas.width = canvas.height = 1;
      const context = canvas.getContext("2d", { willReadFrequently: true });
      const pixel = (css) => {
        context.clearRect(0, 0, 1, 1);
        context.fillStyle = css;
        context.fillRect(0, 0, 1, 1);
        return context.getImageData(0, 0, 1, 1).data;
      };
      const luminance = (rgba) =>
        [0.2126, 0.7152, 0.0722].reduce((total, factor, index) => {
          const channel = rgba[index] / 255;
          const intensity =
            channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
          return total + factor * intensity;
        }, 0);
      return elements.map((el) => {
        const foreground = luminance(pixel(getComputedStyle(el).color));
        let background;
        for (let parent = el; parent && !background; parent = parent.parentElement) {
          const value = pixel(getComputedStyle(parent).backgroundColor);
          if (value[3] === 255) background = value;
        }
        const bg = background ? luminance(background) : 1;
        return {
          ratio: (Math.max(bg, foreground) + 0.05) / (Math.min(bg, foreground) + 0.05),
          wraps: el.scrollWidth <= el.clientWidth,
        };
      });
    });
    assert.ok(hints.every((hint) => hint.ratio >= 4.5 && hint.wraps));
    const timeout = form.getByRole("spinbutton");
    await prompt.fill("Revised synthetic instruction");
    await timeout.fill("");
    const save = form.getByRole("button", { name: ui.common.save, exact: true });
    await save.click();
    const error = form.locator(".ep-form-item__error");
    await error.waitFor();
    assert.deepEqual(writes, []);
    assert.equal(await error.evaluate((el) => getComputedStyle(el).position), "static");
    assert.ok(await timeout.evaluate((el) => document.activeElement === el));

    await timeout.fill("180");
    await timeout.press("Tab");
    await commands.press("Space");
    assert.equal(await commands.getAttribute("aria-checked"), "false");
    const scope = page.getByRole("radiogroup", { name: ui.assistantSettings.tab_behavior });
    const chat = scope.getByRole("radio", { name: names.chat, exact: true });
    const platform = scope.getByRole("radio", { name: names.platform, exact: true });
    assert.ok(await chat.isChecked());
    await scope.getByText(names.platform, { exact: true }).click();
    await page.getByText(ui.common.discardChanges, { exact: true }).waitFor();
    await page.getByRole("button", { name: ui.common.cancel, exact: true }).click();
    assert.equal(await prompt.inputValue(), "Revised synthetic instruction");
    assert.ok(
      await chat.isChecked(),
      "a cancelled scope switch restores the radio's actual selection",
    );
    assert.equal(await platform.isChecked(), false);
    await page.waitForFunction(
      (el) => el === document.activeElement,
      await platform.elementHandle(),
    );
    await page.keyboard.press("Tab");
    assert.ok(
      await form.evaluate((el) => el.contains(document.activeElement)),
      "Tab stays in the local form after cancelling the scope change",
    );

    await Promise.all([
      page.waitForResponse(
        (response) =>
          new URL(response.url()).pathname === assistantApi &&
          response.request().method() === "PUT" &&
          response.ok(),
      ),
      save.click(),
    ]);
    await page.waitForFunction((button) => button.disabled, await save.elementHandle());
    assert.deepEqual(writes, [
      [
        assistantApi,
        "chat",
        {
          ...settings,
          system_prompt: "Revised synthetic instruction",
          timeout_seconds: 180,
          commands_enabled: false,
        },
      ],
    ]);
    await scope.getByText(names.platform, { exact: true }).click();
    await page.waitForFunction(
      (el) => el.value === "Synthetic platform scope",
      await prompt.elementHandle(),
    );
    assert.ok(await platform.isChecked());
    assert.equal(await commands.count(), 0);
    assert.equal(writes.length, 1);
    assert.deepEqual(errors, []);
  });

test("MCP edit and read-only views preserve their original access and payload", async (t) => {
  if (olderLayout) return;
  const a = await fixture(t, 390);
  await a.open(servicePath + "/basic");
  await a.page
    .getByRole("textbox", { name: a.ui.common.name, exact: true })
    .fill("Reviewed synthetic service");
  await a.page.getByRole("button", { name: a.ui.common.save, exact: true }).click();
  await a.page.getByRole("heading", { name: "Reviewed synthetic service" }).waitFor();
  assert.deepEqual(a.writes, [
    [serviceApi, "chat", { name: "Reviewed synthetic service", description: service.description }],
  ]);
  const b = await fixture(t, 1024, { readOnly: true });
  await b.open(servicePath + "/basic");
  await b.page.getByRole("heading", { name: b.ui.mcpService.tab.basic, exact: true }).waitFor();
  assert.equal(
    await b.page.getByRole("textbox", { name: b.ui.common.name, exact: true }).count(),
    0,
  );
  await b.open(settingsPage);
  await b.page.getByText(b.ui.common.noPermission, { exact: true }).waitFor();
  assert.deepEqual(b.writes, []);
  assert.deepEqual([...a.errors, ...b.errors], []);
});

for (const width of [1366, 390]) {
  for (const state of ["pending", "failed", "ready"]) {
    test(`behavior scope navigation while Ask Data is ${state} at ${width}px`, async (t) => {
      const { page, ui, open, writes, errors } = await fixture(t, width);
      const release = Promise.withResolvers();
      t.after(() => release.resolve());
      let reads = 0;
      await page.route("**" + assistantApi + "?scope=chat", async (route) => {
        if (route.request().method() !== "GET") return route.fallback();
        reads++;
        if (reads === 1 && state !== "ready") {
          if (state === "pending") await release.promise;
          return route.fulfill({ status: 503, json: {} });
        }
        return route.fallback();
      });

      await Promise.all([
        page.waitForRequest("**" + assistantApi + "?scope=chat"),
        open(settingsPage),
      ]);
      const retry = page.getByRole("button", { name: ui.common.refresh, exact: true });
      const prompt = page.getByRole("textbox", {
        name: ui.assistantSettings.systemPrompt,
        exact: true,
      });
      if (state === "failed") await retry.waitFor();
      if (state === "ready") {
        await prompt.waitFor();
        assert.equal(await prompt.inputValue(), settings.system_prompt);
      }

      const scopes = page.getByRole("radiogroup", { name: ui.assistantSettings.tab_behavior });
      try {
        await scopes
          .getByText(width === 390 ? "平台助手" : "Platform Assistant", { exact: true })
          .click({ timeout: 3000 });
        await prompt.waitFor();
        assert.equal(await prompt.inputValue(), "Synthetic platform scope");
      } finally {
        release.resolve();
      }
      await scopes.getByText(width === 390 ? "业务问数" : "Ask Data", { exact: true }).click();
      if (state !== "ready") {
        await retry.click();
      }
      await prompt.waitFor();
      assert.equal(await prompt.inputValue(), settings.system_prompt);
      assert.equal(reads, state === "ready" ? 1 : 2);
      assert.deepEqual(writes, []);
      assert.deepEqual(errors, []);
    });
  }
}

for (const width of [1366, 390]) {
  test(`an unavailable Ask Data scope keeps Platform Assistant reachable at ${width}px`, async (t) => {
    const { page, ui, open, writes, errors } = await fixture(t, width);
    const pending = Promise.withResolvers();
    t.after(() => pending.resolve());
    let chatReads = 0;
    await page.route("**" + assistantApi + "?scope=chat", async (route) => {
      assert.equal(route.request().method(), "GET");
      if (++chatReads === 1) {
        await pending.promise;
        return route.fulfill({ status: 503, json: {} });
      }
      return route.fulfill({ json: settings });
    });
    await open(settingsPage);
    const scopes = page.getByRole("radiogroup", { name: ui.assistantSettings.tab_behavior });
    const chat = scopes.getByRole("radio", {
      name: width === 390 ? "业务问数" : "Ask Data",
      exact: true,
    });
    const platform = scopes.getByRole("radio", {
      name: width === 390 ? "平台助手" : "Platform Assistant",
      exact: true,
    });
    const prompt = page.getByRole("textbox", {
      name: ui.assistantSettings.systemPrompt,
      exact: true,
    });
    try {
      await platform.waitFor({ timeout: 3000 });
      if (width === 390) {
        const target = scopes.getByText("平台助手", { exact: true });
        assert.ok((await target.boundingBox()).height >= 44);
      }
      await chat.focus();
      await page.keyboard.press("ArrowRight");
      await prompt.waitFor();
      assert.equal(await prompt.inputValue(), "Synthetic platform scope");
      await prompt.fill("Unsubmitted platform draft");
    } finally {
      pending.resolve();
    }
    await scopes.getByText(width === 390 ? "业务问数" : "Ask Data", { exact: true }).click();
    const confirm = page.getByRole("alertdialog");
    await confirm.getByRole("button", { name: ui.common.cancel, exact: true }).click();
    assert.equal(await prompt.inputValue(), "Unsubmitted platform draft");
    assert.equal(await platform.isChecked(), true);
    await scopes.getByText(width === 390 ? "业务问数" : "Ask Data", { exact: true }).click();
    await confirm.getByRole("button", { name: ui.common.discard, exact: true }).click();
    await page.getByText(ui.common.loadFailed, { exact: true }).last().waitFor();
    assert.equal(await chat.isChecked(), true);
    assert.equal(await prompt.count(), 0);
    if (shots)
      await page.screenshot({
        path: path.join(shots, `behavior-scope-retry-${width}.png`),
        animations: "disabled",
      });
    await page.getByRole("button", { name: ui.common.refresh, exact: true }).click();
    await prompt.waitFor();
    assert.equal(await prompt.inputValue(), settings.system_prompt);
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

test("a failed behavior save retains the draft and discard restores the current scope", async (t) => {
  const { page, ui, open, writes, errors } = await fixture(t, 1366);
  let attempts = 0;
  await page.route("**" + assistantApi + "?scope=chat", (route) => {
    if (route.request().method() !== "PUT") return route.fallback();
    attempts++;
    return route.fulfill({ status: 503, json: {} });
  });
  await open(settingsPage);
  const prompt = page.getByRole("textbox", {
    name: ui.assistantSettings.systemPrompt,
    exact: true,
  });
  await prompt.fill("Unsubmitted changes");
  const save = page.getByRole("button", { name: ui.common.save, exact: true });
  const failed = page.waitForResponse(
    (response) => response.request().method() === "PUT" && response.status() === 503,
  );
  await save.click();
  await failed;
  assert.equal(await prompt.inputValue(), "Unsubmitted changes");
  const discard = page.getByRole("button", { name: ui.common.discard, exact: true });
  await discard.focus();
  await discard.press("Enter");
  assert.equal(
    await page
      .getByRole("radio", { checked: true })
      .evaluate((el) => el === document.activeElement),
    true,
  );
  assert.equal(await prompt.inputValue(), settings.system_prompt);
  assert.equal(await save.isDisabled(), true);
  assert.equal(attempts, 1);
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});
