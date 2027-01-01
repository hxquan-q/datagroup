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
  assert.equal(await page.getByRole("button", { name: en.apiKeys.create }).count(), 1);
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

async function platformHistory(t, width = 1366) {
  const page = await settingsPage(t);
  await page.setViewportSize({ width, height: width === 1024 ? 476 : 768 });
  const sessions = Array.from({ length: 31 }, (_, i) => ({
    id: "session-" + i,
    title: "Check the dictionary " + (i + 1),
    mode: "platform",
    updated_at: "2026-12-25T12:10:00Z",
  }));
  const match = { turn_id: "turn-2", excerpt: "Check column ZX_21% for missing notes" };
  const errors = [];
  const queries = [];
  const writes = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/v1/assistant/sessions**", (route) => {
    const request = route.request();
    if (request.method() !== "GET") {
      writes.push(request.method());
      return route.abort();
    }
    const url = new URL(request.url());
    if (url.pathname.endsWith("/sessions")) {
      const term = url.searchParams.get("keyword");
      queries.push([url.searchParams.get("mode"), term]);
      return route.fulfill({
        json:
          !term || term === "dictionary"
            ? sessions
            : term === "ZX_21%"
              ? [{ ...sessions[30], match }]
              : [],
      });
    }
    const conversation = sessions.find((item) => url.pathname.endsWith("/" + item.id));
    if (!conversation) return route.fulfill({ status: 404, json: {} });
    const turns = Array.from({ length: 16 }, (_, i) => ({
      id: "turn-" + i,
      message: i === 2 ? match.excerpt : "Show metadata for table " + i,
      reply: "The column descriptions for this table are available in the metadata view.",
      status: "SUCCEEDED",
      proposals: [],
      artifacts: { sources: [], results: [], queries: [] },
    }));
    return route.fulfill({ json: { conversation, turns } });
  });
  await page.goto(new URL("/settings/api-keys", origin).href);
  const trigger = page.locator("#assistant-dock-trigger");
  await trigger.click();
  const dock = page.locator("#platform-assistant");
  const button = (name) => dock.getByRole("button", { name, exact: true });
  const history = button(en.assistantChat.history);
  const composer = dock.locator('textarea[name="message"]');
  await composer.waitFor();
  return { page, dock, trigger, button, composer, history, errors, writes, queries };
}

test("platform drafts survive history, closing the dock and switching conversations", async (t) => {
  const { dock, trigger, button, history, composer, writes, errors } = await platformHistory(t);
  await composer.fill("Draft for a new session");
  assert.equal(await dock.locator(".dock-suggestions").count(), 0);
  await history.click();
  await dock.locator(".history-row").first().waitFor();
  await history.click();
  assert.equal(await composer.inputValue(), "Draft for a new session");
  await button(en.assistantChat.close).click();
  await dock.waitFor({ state: "hidden" });
  await trigger.click();
  assert.equal(await composer.inputValue(), "Draft for a new session");
  const open = async (id) => {
    await history.click();
    await button("Check the dictionary " + id).click();
    await composer.waitFor();
  };
  await open(1);
  assert.equal(await composer.inputValue(), "");
  await composer.fill("Notes for session one");
  await open(2);
  assert.equal(await composer.inputValue(), "");
  await composer.fill("Notes for session two");
  await open(1);
  assert.equal(await composer.inputValue(), "Notes for session one");
  await button(en.assistantChat.newChat).click();
  assert.equal(await composer.inputValue(), "Draft for a new session");
  await open(2);
  assert.equal(await composer.inputValue(), "Notes for session two");
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

test("a platform draft stays in this tab across Ask Data and is cleared after sending", async (t) => {
  const { page, dock, trigger, composer, history, errors } = await platformHistory(t);
  await composer.fill("Unsent metadata request");
  await page.locator('a[href="/chat"]').first().click();
  await page.waitForURL((url) => url.pathname === "/chat");
  const ask = page.locator('textarea[name="message"]');
  await ask.waitFor();
  assert.equal(await ask.inputValue(), "");
  await ask.fill("Ask Data question");
  await page.goBack();
  await trigger.click();
  await composer.waitFor();
  assert.equal(await composer.inputValue(), "Unsent metadata request");
  await history.click();
  const stale = Promise.withResolvers();
  t.after(() => stale.resolve());
  await page.route("**/v1/assistant/sessions/session-0", async (route) => {
    await stale.promise;
    await route.fallback();
  });
  const detail = page.waitForRequest("**/v1/assistant/sessions/session-0");
  await dock.locator(".history-row").first().locator("button").first().click();
  await detail;
  await dock.getByRole("searchbox").fill("ZX_21%");
  stale.resolve();
  await dock.locator(".history-row mark").waitFor();
  await history.click();
  const submitted = [];
  await page.route("**/v1/assistant/sessions", (route) =>
    route.fulfill({ json: { id: "new", title: null, mode: "platform" } }),
  );
  await page.route("**/v1/assistant/chat", (route) => {
    const { message } = route.request().postDataJSON();
    submitted.push(message);
    const turn = {
      id: "asked",
      message,
      reply: "Done.",
      status: "SUCCEEDED",
      proposals: [],
      artifacts: { sources: [], results: [], queries: [] },
    };
    return route.fulfill({
      contentType: "text/event-stream",
      body: "event: done\ndata: " + JSON.stringify({ llm_configured: true, turn }) + "\n\n",
    });
  });
  await composer.press("Enter");
  await dock.getByText("Done.", { exact: true }).waitFor();
  await history.click();
  await history.click();
  assert.equal(await composer.inputValue(), "");
  await dock.getByRole("button", { name: en.assistantChat.newChat, exact: true }).click();
  assert.equal(await composer.inputValue(), "");
  assert.deepEqual(submitted, ["Unsent metadata request"]);
  assert.deepEqual(errors, []);
});

test("reopening the platform assistant checks for a new running turn before enabling send", async (t) => {
  const { page, dock, history, button, composer, trigger, errors, writes } =
    await platformHistory(t);
  await history.click();
  await button("Check the dictionary 1").click();
  await composer.fill("Keep this question");
  await button(en.assistantChat.close).click();
  await dock.waitFor({ state: "hidden" });
  await page.route("**/v1/assistant/sessions/session-0", (route) =>
    route.fulfill({
      json: {
        conversation: { id: "session-0", title: "Check the dictionary 1", mode: "platform" },
        turns: [
          {
            id: "from-elsewhere",
            message: "Started elsewhere",
            status: "RUNNING",
            reply: null,
            proposals: [],
            artifacts: { sources: [], results: [], queries: [] },
          },
        ],
      },
    }),
  );
  await trigger.click();
  await dock.getByText(en.assistantChat.busyElsewhere, { exact: true }).waitFor({ timeout: 3000 });
  assert.equal(await button(en.assistantChat.send).isDisabled(), true);
  assert.equal(await composer.inputValue(), "Keep this question");
  await button(en.assistantChat.readConversation).click();
  await dock.getByText("Started elsewhere", { exact: true }).waitFor();
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

test("a failed refresh on reopen leaves the platform draft available for retry", async (t) => {
  const { page, dock, history, button, composer, trigger, errors, writes } =
    await platformHistory(t);
  await history.click();
  await button("Check the dictionary 1").click();
  await composer.fill("A draft before closing");
  await button(en.assistantChat.close).click();
  await dock.waitFor({ state: "hidden" });
  await page.route(
    "**/v1/assistant/sessions/session-0",
    (route) => route.fulfill({ status: 503, json: { message: "History temporarily unavailable" } }),
    { times: 1 },
  );
  await trigger.click();
  const refresh = button(en.common.refresh);
  await refresh.waitFor();
  assert.equal(await composer.inputValue(), "A draft before closing");
  assert.equal(await button(en.assistantChat.send).isDisabled(), true);
  await composer.fill("Revised while unavailable");
  await refresh.click();
  await dock.locator(".chat-submit:enabled").waitFor();
  assert.equal(await composer.inputValue(), "Revised while unavailable");
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

test("a platform conversation running in another tab settles without submitting the draft", async (t) => {
  const { page, dock, composer, history, button, errors, writes } = await platformHistory(t);
  let reads = 0;
  await page.route("**/v1/assistant/sessions/session-0", (route) => {
    reads++;
    if (reads === 2) return route.fulfill({ status: 503, json: {} });
    return route.fulfill({
      json: {
        conversation: { id: "session-0", title: "Check the dictionary 1", mode: "platform" },
        turns: [
          {
            id: "pending",
            message: "Check names",
            status: reads === 1 ? "RUNNING" : "SUCCEEDED",
            reply: reads === 1 ? null : "Column check finished.",
            proposals: [],
            artifacts: { sources: [], results: [], queries: [] },
          },
        ],
      },
    });
  });
  await history.click();
  await button("Check the dictionary 1").click();
  await dock.getByText("Check names", { exact: true }).waitFor();
  await composer.fill("Keep this follow-up");
  const send = button(en.assistantChat.send);
  assert.equal(await send.isDisabled(), true);
  await dock.getByText(en.assistantChat.busyElsewhere, { exact: true }).waitFor();
  await composer.press("Enter");
  await dock.getByText(en.common.loadFailed, { exact: false }).waitFor();
  await button(en.common.refresh).click();
  await dock.getByText("Column check finished.", { exact: true }).waitFor();
  assert.equal(await send.isEnabled(), true);
  assert.equal(await composer.inputValue(), "Keep this follow-up");
  assert.equal(reads, 3);
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

test("a completed background read clears a failed refresh on reopening a running conversation", async (t) => {
  const { page, dock, trigger, composer, button, history, errors, writes } =
    await platformHistory(t);
  let reads = 0;
  await page.route("**/v1/assistant/sessions/session-0", (route) => {
    if (++reads === 2)
      return route.fulfill({ status: 503, json: { message: "Temporary read failure" } });
    return route.fulfill({
      json: {
        conversation: { id: "session-0", title: "Check the dictionary 1", mode: "platform" },
        turns: [
          {
            id: "pending",
            message: "Check progress",
            status: reads === 1 ? "RUNNING" : "SUCCEEDED",
            reply: reads === 1 ? null : "Background check finished.",
            proposals: [],
            artifacts: { sources: [], results: [], queries: [] },
          },
        ],
      },
    });
  });
  await history.click();
  await button("Check the dictionary 1").click();
  await dock.getByText("Check progress", { exact: true }).waitFor();
  await composer.fill("Keep the next request");
  await button(en.assistantChat.close).click();
  await dock.waitFor({ state: "hidden" });
  await trigger.click();
  await button(en.common.refresh).waitFor();
  await button(en.assistantChat.readConversation).click();
  await dock.getByText("Background check finished.", { exact: true }).waitFor();
  assert.equal(await button(en.assistantChat.send).isEnabled(), true);
  assert.equal(await button(en.common.refresh).count(), 0);
  assert.equal(await composer.inputValue(), "Keep the next request");
  assert.equal(reads, 3);
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

for (const leavePage of [false, true]) {
  test(`a stale platform detail cannot take a draft after ${leavePage ? "leaving the page" : "another search"}`, async (t) => {
    const { page, dock, history, button, composer, trigger, errors } = await platformHistory(t);
    await history.click();
    await button("Check the dictionary 1").click();
    await composer.fill("Only in the first conversation");
    await button(en.assistantChat.newChat).click();
    await composer.fill("Keep the new draft");
    await history.click();
    const slow = Promise.withResolvers();
    t.after(() => slow.resolve());
    await page.route(
      "**/v1/assistant/sessions/session-0",
      async (route) => {
        await slow.promise;
        await route.fallback();
      },
      { times: 1 },
    );
    const detail = page.waitForRequest("**/v1/assistant/sessions/session-0");
    await button("Check the dictionary 1").click();
    await detail;
    if (leavePage) {
      await page.locator('a[href="/chat"]').first().click();
      await page.waitForURL((url) => url.pathname === "/chat");
      await dock.waitFor({ state: "hidden" });
      slow.resolve();
      await page.goBack();
      await trigger.click();
    } else {
      const search = dock.getByRole("searchbox", { name: en.assistantChat.search });
      await search.fill("ZX_21%");
      slow.resolve();
      await dock.locator(".history-row mark").waitFor();
      assert.equal(await search.inputValue(), "ZX_21%");
      await history.click();
    }
    assert.equal(await composer.inputValue(), "Keep the new draft");
    await history.click();
    await button("Check the dictionary 1").click();
    assert.equal(await composer.inputValue(), "Only in the first conversation");
    assert.deepEqual(errors, []);
  });
}

for (const width of [1366, 1024, 390]) {
  test(`platform history filters all pages and opens the matching question at ${width}px`, async (t) => {
    const { page, dock, button, history, queries, errors, writes } = await platformHistory(
      t,
      width,
    );
    await history.click();
    const panel = dock.locator(".history-panel");
    const search = panel.getByRole("searchbox", { name: en.assistantChat.search });
    await search.waitFor();
    await button(en.assistantChat.nextHistoryPage).click();
    await search.fill("unmatched");
    await search.press("Enter");
    await panel.getByText(en.assistantChat.noMatches).waitFor();
    await search.fill("ZX_21%");
    const hit = panel.locator(".history-row").filter({ hasText: "Check the dictionary 31" });
    await hit.locator("mark").waitFor({ timeout: 3000 });
    if (process.env.CHAT_TEST_SCREENSHOTS) {
      await page.screenshot({
        path: process.env.CHAT_TEST_SCREENSHOTS + `/dock-search-${width}.png`,
      });
    }
    assert.equal(await panel.locator(".history-row").count(), 1);
    assert.equal(await panel.evaluate((el) => el.scrollHeight <= el.clientHeight + 1), true);
    await hit.locator("button").first().press("Enter");
    const log = dock.getByRole("log");
    await log.locator('[data-chat-turn-id="turn-2"] mark').waitFor();
    const question = log.locator('[data-chat-turn-id="turn-2"]');
    const y = (await question.boundingBox()).y - (await log.boundingBox()).y;
    assert.ok(y >= 0 && y < 40, String(y));
    await history.click();
    const current = panel.locator('button[aria-current="true"]');
    await current.waitFor();
    assert.ok((await current.textContent()).includes("31"));
    await search.fill("dictionary");
    await search.press("Enter");
    await panel.locator('button[aria-current="true"] mark').waitFor();
    assert.ok((await current.textContent()).includes("31"));
    await panel.getByRole("button", { name: en.common.clearSearch }).click();
    await current.waitFor();
    assert.equal(await search.inputValue(), "");
    assert.ok(await search.evaluate((el) => el === document.activeElement));
    assert.ok(queries.every(([mode]) => mode === "platform"));
    assert.ok(queries.some(([, term]) => term === "ZX_21%"));
    assert.equal(new URL(page.url()).search, "");
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}
