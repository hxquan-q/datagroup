import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import { browserOrigin } from "../../../../scripts/browser-origin.mjs";
import en from "../../../locales/en.ts";

const origin = browserOrigin(process.env.SETTINGS_ORIGIN);
let browser;
before(async () => {
  browser = await chromium.launch({ args: ["--disable-dev-shm-usage"] });
});
after(() => browser?.close());

async function settingsPage(t) {
  const page = await browser.newPage({
    viewport: { width: 1366, height: 768 },
    reducedMotion: "reduce",
    locale: "en-US",
  });
  t.after(() => page.close());
  page.setDefaultTimeout(8000);
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "settings-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", (route) => {
    switch (new URL(route.request().url()).pathname) {
      case "/v1/auth/me":
        return route.fulfill({ json: { id: "admin", name: "Admin", role: "ADMIN" } });
      case "/v1/system/config":
        return route.fulfill({ json: {} });
      case "/v1/assistant/capabilities":
        return route.fulfill({ json: { mcp_enabled: false, models: [] } });
      case "/v1/auth/api-keys":
        return route.fulfill({ json: [] });
      default:
        return route.fulfill({ status: 404, json: { message: "Unexpected request" } });
    }
  });
  return page;
}

test("clearing an unmatched API key search restores results and focus", async (t) => {
  const page = await settingsPage(t);
  await page.goto(new URL("/settings/api-keys", origin).href);
  const empty = page.getByText(en.apiKeys.emptyList);
  await empty.waitFor();
  assert.equal(await page.getByRole("button", { name: en.apiKeys.create }).count(), 2);
  await page.route("**/v1/auth/api-keys", (route) =>
    route.fulfill({
      json: [
        {
          id: "qa",
          name: "Quality",
          created_at: "2026-01-01T00:00:00Z",
          key_mask: "qa***",
          expires_at: null,
        },
      ],
    }),
  );
  await page.reload();
  const key = page.getByText("Quality", { exact: true });
  await key.waitFor();
  const input = page.getByPlaceholder(en.apiKeys.searchPlaceholder);
  await input.fill("unmatched");
  await input.press("Enter");
  const feedback = page.locator(".collection-feedback");
  await feedback.getByRole("button", { name: en.common.clearSearch }).press("Enter");
  await key.waitFor();
  assert.equal(new URL(page.url()).searchParams.has("q"), false);
  assert.equal(await input.inputValue(), "");
  assert.equal(await input.evaluate((el) => el === document.activeElement), true);
});

test("only the active model action spins and compact menus respect the same lock", async (t) => {
  const page = await settingsPage(t);
  const change = Promise.withResolvers();
  const provider = { id: "p", name: "Provider", enabled: true, base_url: "https://example.org" };
  const model = {
    id: "m",
    provider_id: "p",
    model_name: "Fixture model",
    enabled: true,
    chat_capable: false,
    is_default: false,
    reasoning_efforts: [],
  };
  await page.route("**/v1/assistant/admin/providers", (route) =>
    route.fulfill({ json: [provider] }),
  );
  await page.route("**/v1/assistant/admin/models", (route) => route.fulfill({ json: [model] }));
  await page.route("**/v1/assistant/admin/models/m/default", async (route) => {
    await change.promise;
    model.is_default = true;
    await route.fulfill({ json: { id: model.id } });
  });
  await page.goto(new URL("/settings/assistant/providers", origin).href);
  const row = page.getByRole("listitem").filter({ hasText: model.model_name });
  const makeDefault = row.getByRole("button", { name: en.assistantSettings.makeDefault });
  await makeDefault.click();
  await makeDefault.locator(".animate-spin").waitFor();
  assert.equal(await row.locator(".animate-spin").count(), 1);
  assert.equal(await row.locator("button:enabled").count(), 0);
  await page.setViewportSize({ width: 1100, height: 768 });
  const menu = row.getByRole("button", { name: en.common.actions });
  await menu.click();
  const disable = page.getByRole("menuitem", { name: en.assistantSettings.disable });
  await disable.waitFor();
  assert.equal(await disable.isDisabled(), true);
  await page.keyboard.press("Escape");
  change.resolve();
  await row.getByText(en.assistantSettings.defaultModel, { exact: true }).waitFor();
  await menu.click();
  await disable.waitFor();
  assert.equal(await disable.isEnabled(), true);
});

test("assistant history waits for the latest read, reports failure and retries", async (t) => {
  const page = await settingsPage(t);
  const sessions = "**/v1/assistant/sessions?*";
  const stale = Promise.withResolvers();
  const failure = Promise.withResolvers();
  let reads = 0;
  await page.route(sessions, async (route) => {
    if (++reads === 1) {
      await stale.promise;
      return route.fulfill({ json: [{ id: "old", title: "Old result" }] });
    }
    if (reads === 2) {
      await failure.promise;
      return route.fulfill({ status: 503, json: { message: "History unavailable" } });
    }
    return route.fulfill({ json: [] });
  });
  await page.goto(new URL("/settings/api-keys", origin).href);
  const initial = page.waitForRequest(sessions);
  await page.locator("#assistant-dock-trigger").click();
  await initial;
  const dock = page.locator("#platform-assistant");
  await dock.getByRole("button", { name: en.assistantChat.history, exact: true }).click();
  const history = dock.locator(".history-panel");
  await history.locator('[data-slot="skeleton"]').first().waitFor();
  assert.equal(await history.getByText(en.assistantChat.noSessions).count(), 0);
  failure.resolve();
  await history.getByText("History unavailable").waitFor();
  await history.getByRole("button", { name: en.common.refresh }).click();
  const empty = history.getByText(en.assistantChat.noSessions);
  await empty.waitFor();
  const response = page.waitForResponse(sessions);
  stale.resolve();
  await (await response).finished();
  await page.evaluate(() => new Promise((resolve) => requestAnimationFrame(resolve)));
  assert.equal(await empty.isVisible(), true);
  assert.equal(await history.getByText("Old result").count(), 0);
});
