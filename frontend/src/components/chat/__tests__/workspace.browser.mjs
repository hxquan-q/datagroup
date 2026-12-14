// Start the frontend on loopback, then run: node --test src/components/chat/__tests__/workspace.browser.mjs
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.CHAT_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const shots = process.env.CHAT_TEST_SCREENSHOTS;
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.CHAT_TEST_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function workspace(
  t,
  viewport,
  {
    dark = false,
    locale = "en",
    services = [{ id: "sales", name: "Sales service" }],
    sessionDetail,
    sessionList,
    serviceLink,
    readOnly = false,
  } = {},
) {
  const context = await browser.newContext({ viewport, colorScheme: dark ? "dark" : "light" });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(30000);
  page.setDefaultNavigationTimeout(60000);
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  const requests = [];
  const blockedWrites = [];
  const session = {
    id: "qa-session",
    title: locale === "zh" ? zh.assistantChat.serviceSuggestion.repeat(3) : "Quarterly review",
    updated_at: "2025-01-01T12:00:00Z",
  };
  const models = [
    {
      id: "default",
      name: "Default model",
      provider_name: "Local",
      is_default: true,
      reasoning_efforts: [],
      default_reasoning_effort: null,
    },
    {
      id: "analyst",
      name: "Analyst model",
      provider_name: "Test provider",
      is_default: false,
      reasoning_efforts: ["low", "high"],
      default_reasoning_effort: "low",
    },
  ];
  await page.addInitScript((lang) => {
    if (window !== window.top) return;
    localStorage.setItem("access_token", "browser-fixture");
    localStorage.setItem("locale", lang);
  }, locale);
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return route.abort();
    const { pathname } = url;
    if (!pathname.startsWith("/v1/")) return route.continue();
    if (readOnly && request.method() !== "GET") {
      blockedWrites.push([request.method(), pathname]);
      return route.abort();
    }
    const json = (data) => route.fulfill({ json: data });
    switch (pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester" });
      case "/v1/system/config":
        return json({});
      case "/v1/assistant/capabilities":
        return json({ models, commands_enabled: true, mcp_enabled: true });
      case "/v1/mcp-services":
        return json({ total: services.length, data: services });
      case "/v1/assistant/sessions":
        if (sessionList && request.method() === "GET") {
          return route.fulfill(await sessionList(session, url));
        }
        return json(request.method() === "POST" ? session : [session]);
      case "/v1/assistant/sessions/qa-session":
        return sessionDetail
          ? json(await sessionDetail(session))
          : route.fulfill({ status: 404, json: {} });
      case "/v1/assistant/chat": {
        const request = route.request().postDataJSON();
        requests.push(request);
        const result = {
          llm_configured: true,
          turn: {
            id: "turn",
            message: request.message,
            reply: "Answer received.",
            status: "SUCCEEDED",
            proposals: [],
            artifacts: { sources: [], results: [], queries: [] },
          },
        };
        return route.fulfill({
          contentType: "text/event-stream",
          body: "event: done\ndata: " + JSON.stringify(result) + "\n\n",
        });
      }
      default:
        return route.fulfill({ status: 404, json: {} });
    }
  });
  await page.goto(
    new URL(
      sessionDetail ? "/chat?c=qa-session" : serviceLink ? "/chat?service=" + serviceLink : "/chat",
      origin,
    ).href,
    {
      waitUntil: "domcontentloaded",
    },
  );
  if (!serviceLink)
    await page
      .getByRole("button", {
        name: locale === "zh" ? zh.assistantChat.requestOptions : "Request options",
      })
      .waitFor();
  return { page, requests, errors, blockedWrites };
}

test("a published service link scopes the first request without submitting automatically", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    { serviceLink: "sales" },
  );
  await page.getByRole("button", { name: /Request options.*Service: Sales service/ }).waitFor();
  assert.equal(new URL(page.url()).searchParams.get("service"), "sales");
  await page.reload();
  await page.getByRole("button", { name: /Request options.*Service: Sales service/ }).waitFor();
  if (shots) await page.screenshot({ path: path.join(shots, "ask-linked-service.png") });
  assert.deepEqual(requests, []);
  await page.locator('textarea[name="message"]').fill("Compare sales.");
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[0].context, { mcp_service_id: "sales" });
  await page.route("**/v1/assistant/sessions/qa-session", (route) =>
    route.request().method() === "DELETE" ? route.fulfill({ status: 204 }) : route.fallback(),
  );
  await page.locator(".history-item.is-current").hover();
  await page.getByRole("button", { name: en.assistantChat.delete, exact: true }).click();
  await page.locator(".el-message-box__btns button, .ep-message-box__btns button").last().click();
  await page.waitForURL((url) => url.pathname === "/chat" && !url.search);
  await page.locator('textarea[name="message"]').fill("Start another question.");
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.equal(requests.length, 2);
  assert.equal(requests[1].context, undefined);
});

test("returning to a service link checks current availability and clears the previous choice on recovery", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    { serviceLink: "sales" },
  );
  const options = page.getByRole("button", { name: /Request options/ });
  await page.getByRole("button", { name: /Service: Sales service/ }).waitFor();
  await page.getByRole("button", { name: en.assistantChat.newChat, exact: true }).click();
  await page.waitForURL((url) => !url.search);
  await options.click();
  await page.getByRole("button", { name: /^MCP query service/ }).click();
  await page.getByRole("option", { name: "Sales service" }).click();
  await page.keyboard.press("Escape");
  await page.route("**/v1/mcp-services?**", (route) =>
    route.fulfill({ json: { total: 0, data: [] } }),
  );
  await page.goBack();
  await page.getByText(en.assistantChat.requestedServiceUnavailable).waitFor();
  await page.getByRole("button", { name: en.assistantChat.continueWithoutService }).click();
  await page.locator('textarea[name="message"]').fill("What can I ask?");
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.equal(requests[0].context, undefined);
});

test("an unavailable linked service requires an explicit choice to continue", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 390, height: 844 },
    { dark: true, serviceLink: "unpublished" },
  );
  await page.getByText(en.assistantChat.requestedServiceUnavailable).waitFor();
  assert.equal(await page.locator('textarea[name="message"]').count(), 0);
  await page.getByRole("button", { name: en.assistantChat.continueWithoutService }).click();
  await page.locator('textarea[name="message"]').waitFor();
  assert.equal(new URL(page.url()).search, "");
  await page.locator('textarea[name="message"]').fill("Which services are available?");
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.equal(requests[0].context, undefined);
});

test("first question is editable; applied options reach the streamed request and the composer docks", async (t) => {
  const { page, requests, errors } = await workspace(t, { width: 1366, height: 768 });
  const message = page.locator('textarea[name="message"]');
  const send = page.getByRole("button", { name: "Send", exact: true });
  assert.equal(await send.isDisabled(), true);
  assert.equal(await page.locator("#chat-history").isVisible(), true);
  if (shots) await page.screenshot({ path: path.join(shots, "ask-desktop.png") });
  await page.getByRole("button", { name: "How is first pass yield calculated?" }).click();
  assert.equal(await message.inputValue(), "How is first pass yield calculated?");
  assert.equal(await message.evaluate((el) => el === document.activeElement), true);
  assert.deepEqual(requests, []);
  await message.fill("Compare first pass yield by line.");
  const options = page.getByRole("button", { name: "Request options" });
  await options.click();
  await page.getByRole("button", { name: /^Model/ }).click();
  await page.getByPlaceholder("Filter options").fill("Analyst");
  await page.getByRole("option", { name: /Analyst model/ }).click();
  await page.getByRole("button", { name: /^Reasoning effort/ }).click();
  await page.getByRole("option", { name: "High" }).click();
  await page.getByRole("button", { name: /^MCP query service/ }).click();
  await page.getByRole("option", { name: "Sales service" }).click();
  await page.keyboard.press("Escape");
  await send.click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests, [
    {
      conversation_id: "qa-session",
      message: "Compare first pass yield by line.",
      context: { mcp_service_id: "sales" },
      model_id: "analyst",
      reasoning_effort: "high",
    },
  ]);
  assert.equal(await page.getByText("Try a question").count(), 0);
  const form = await message.boundingBox();
  assert.ok(form.y > 768 * 0.65);
  assert.deepEqual(errors, []);
});

test("compact dark workspace keeps history reachable without horizontal overflow", async (t) => {
  const { page, errors } = await workspace(t, { width: 390, height: 844 }, { dark: true });
  assert.equal(await page.locator("html").evaluate((el) => el.classList.contains("dark")), true);
  assert.equal(await page.locator("#chat-history").isVisible(), false);
  const toggle = page.getByRole("button", { name: "History", exact: true });
  await toggle.click();
  const search = page.getByRole("searchbox", { name: "Search history" });
  assert.equal(await search.evaluate((el) => el === document.activeElement), true);
  await search.press("Escape");
  assert.equal(await toggle.evaluate((el) => el === document.activeElement), true);
  assert.equal(await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth), true);
  if (shots) await page.screenshot({ path: path.join(shots, "ask-mobile-dark.png") });
  const options = page.getByRole("button", { name: "Request options" });
  await options.click();
  const bounds = await page.getByRole("dialog", { name: "Request options" }).boundingBox();
  assert.ok(bounds && bounds.x >= 0 && bounds.x + bounds.width <= 390);
  assert.deepEqual(errors, []);
});

test("the Chinese workspace handles long session names and an empty published service list", async (t) => {
  const { page, errors } = await workspace(
    t,
    { width: 1366, height: 768 },
    { locale: "zh", services: [] },
  );
  await page.getByText(zh.assistantChat.welcomeDetailWithoutMcp, { exact: true }).waitFor();
  const title = page.locator(".history-title");
  assert.equal(await title.evaluate((el) => el.scrollWidth > el.clientWidth), true);
  if (shots) await page.screenshot({ path: path.join(shots, "ask-desktop-zh.png") });
  const options = page.getByRole("button", { name: zh.assistantChat.requestOptions });
  await options.click();
  const emptyServices = page.getByRole("button", { name: new RegExp(zh.assistantChat.noServices) });
  await emptyServices.waitFor();
  assert.equal(await emptyServices.isDisabled(), true);
  await page.keyboard.press("Escape");
  await page.setViewportSize({ width: 390, height: 844 });
  await page.emulateMedia({ colorScheme: "dark" });
  await page.locator("html.dark").waitFor();
  await page.locator("#chat-history").waitFor({ state: "hidden" });
  if (shots) await page.screenshot({ path: path.join(shots, "ask-mobile-zh.png") });
  const input = page.locator('textarea[name="message"]');
  await input.fill("Keep my draft");
  await page.setViewportSize({ width: 1366, height: 768 });
  await page.locator(".app-sidebar #chat-history").waitFor();
  await page.locator(".app-header #chat-title").waitFor();
  assert.equal(await page.locator("header header").count(), 0);
  assert.equal(await input.inputValue(), "Keep my draft");
  assert.deepEqual(errors, []);
});

test("a running conversation reopened from another tab recovers without submitting or losing the next question", async (t) => {
  let finished = false;
  let reads = 0;
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      sessionDetail: (conversation) => {
        reads++;
        return {
          conversation,
          turns: [
            {
              id: "turn",
              message: "Check the latest published metric.",
              reply: finished ? "Finished in the other tab." : null,
              status: finished ? "SUCCEEDED" : "RUNNING",
              proposals: [],
              artifacts: { sources: [], results: [], queries: [] },
            },
          ],
        };
      },
    },
  );
  await page.getByText("Check the latest published metric.", { exact: true }).waitFor();
  const message = page.locator('textarea[name="message"]');
  await message.fill("Compare it with last quarter.");
  const send = page.getByRole("button", { name: "Send", exact: true });
  assert.equal(await send.isDisabled(), true, "the server cannot accept a second turn yet");
  await message.press("Enter");
  assert.equal(await message.inputValue(), "Compare it with last quarter.");
  assert.deepEqual(requests, []);
  assert.equal(await page.getByRole("button", { name: "Stop", exact: true }).count(), 0);
  finished = true;
  await page.getByText("Finished in the other tab.", { exact: true }).waitFor({ timeout: 10000 });
  assert.equal(await send.isEnabled(), true);
  assert.equal(await message.inputValue(), "Compare it with last quarter.");
  assert.ok(reads >= 2);
});

test("question history shows the metric and release used for that answer", async (t) => {
  const { page } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      readOnly: true,
      sessionDetail: (conversation) => ({
        conversation,
        turns: [
          {
            id: "year",
            message: "Which category had the highest AOV last year?",
            reply: "Category B.\n<!-- query_result:1 -->",
            status: "SUCCEEDED",
            proposals: [],
            artifacts: {
              sources: [],
              queries: [],
              results: [
                {
                  columns: ["category", "aov"],
                  rows: [
                    ["A", 75],
                    ["B", 80],
                  ],
                  truncated: false,
                  evidence: {
                    name: "Average order value",
                    code: "aov",
                    revision: 3,
                    service_version: 12,
                    time_zone: "UTC",
                    dimensions: ["category"],
                    filters: { start_time: "2025-01-01", end_time: "2026-01-01" },
                  },
                },
              ],
            },
          },
        ],
      }),
    },
  );
  const result = page.locator(".query-result");
  for (const value of [
    "Average order value (aov)",
    "Metric revision 3",
    "Service release v12",
    "start_time = 2025-01-01",
    "end_time = 2026-01-01",
  ]) {
    await result.getByText(value, { exact: true }).waitFor();
  }
});

function longConversation(conversation) {
  const fence = String.fromCharCode(96).repeat(3);
  const svg =
    '<svg xmlns="http://www.w3.org/2000/svg" width="320" height="96"><title>Example report</title><rect width="120" height="58" fill="#5468a0"/></svg>';
  return {
    conversation,
    turns: Array.from({ length: 20 }, (_, index) => ({
      id: `turn-${index}`,
      message: `Manufacturing question ${index + 1}`,
      reply:
        index === 19
          ? `## Inspection distribution

${fence}svg
${svg}
${fence}`
          : `Batch ${index + 1} summary: **measurement detail**.

`.repeat(4),
      status: "SUCCEEDED",
      proposals: [],
      artifacts: { sources: [], results: [], queries: [] },
    })),
  };
}

async function wheelAt(page, target, delta) {
  const { x, y, width, height } = await target.boundingBox();
  await page.mouse.move(x + width / 2, y + height / 2);
  await page.mouse.wheel(0, delta);
  await page.evaluate(
    () => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))),
  );
}

for (const viewport of [
  { width: 1440, height: 476 },
  { width: 1024, height: 476 },
  { width: 390, height: 430 },
]) {
  test(`long Ask Data conversation keeps its title and composer docked at ${viewport.width}×${viewport.height}`, async (t) => {
    const { page, errors, blockedWrites } = await workspace(t, viewport, {
      sessionDetail: longConversation,
      readOnly: true,
      dark: viewport.width === 390,
    });
    await page.getByRole("heading", { name: "Inspection distribution" }).waitFor();
    const app = page.locator("#main-content");
    const frame = page.locator("[data-conversation-workspace].ep-container");
    const toolbar = viewport.width > 960 ? page.locator(".app-header") : frame;
    const title = toolbar.getByRole("heading", { name: "Quarterly review", exact: true });
    const composer = frame.locator('textarea[name="message"]');
    const transcript = frame.getByRole("log");
    const titleY = (await title.boundingBox()).y;
    const composerY = (await composer.boundingBox()).y;

    // Put the actual inner transcript at the newest reply first. The wheel over the header is
    // deliberately outside that reader; it must never move the workspace frame itself.
    await transcript.evaluate((node) => (node.scrollTop = node.scrollHeight));
    await wheelAt(page, title, 220);
    assert.equal(await app.evaluate((node) => node.scrollTop), 0);
    assert.equal(await app.evaluate((node) => node.scrollHeight - node.clientHeight), 0);
    assert.equal((await title.boundingBox()).y, titleY);
    assert.equal((await composer.boundingBox()).y, composerY);

    const before = await transcript.evaluate((node) => node.scrollTop);
    await wheelAt(page, transcript, -250);
    await page.waitForFunction(
      (offset) => document.querySelector("[role=log]").scrollTop < offset - 100,
      before,
    );
    assert.equal(await app.evaluate((node) => node.scrollTop), 0);
    assert.equal((await composer.boundingBox()).y, composerY);
    assert.equal(new URL(page.url()).searchParams.get("c"), "qa-session");
    assert.deepEqual(blockedWrites, []);
    assert.deepEqual(errors, []);
  });
}

for (const height of [430, 350]) {
  test(`390×${height} keeps both sandboxed artifact content and its explanation inside the preview`, async (t) => {
    const { page, blockedWrites, errors } = await workspace(
      t,
      { width: 390, height },
      {
        sessionDetail: longConversation,
        readOnly: true,
        dark: true,
      },
    );
    const trigger = page.getByRole("button", { name: "Preview", exact: true });
    await trigger.waitFor();
    await trigger.focus();
    await page.keyboard.press("Enter");
    const preview = page.getByRole("complementary", { name: en.assistantChat.artifactPreview });
    const iframe = preview.locator('iframe[title="SVG artifact"]');
    await iframe.waitFor();
    const note = preview.getByText("Scripts and external resources are blocked in the preview.");
    const frame = await preview.boundingBox();
    const rendered = await iframe.boundingBox();
    const noteBox = await note.boundingBox();
    assert.ok(rendered.height > 80 && rendered.y + rendered.height <= noteBox.y);
    assert.ok(
      noteBox.y + noteBox.height <= frame.y + frame.height && frame.y + frame.height <= height,
    );
    assert.equal(await iframe.getAttribute("sandbox"), "");
    assert.equal(await iframe.getAttribute("referrerpolicy"), "no-referrer");
    await preview.focus();
    await page.keyboard.press("Escape");
    await preview.waitFor({ state: "hidden" });
    assert.equal(await trigger.evaluate((node) => document.activeElement === node), true);
    assert.equal(new URL(page.url()).searchParams.get("c"), "qa-session");
    assert.deepEqual(blockedWrites, []);
    assert.deepEqual(errors, []);
  });
}

function deferred() {
  let release;
  const pending = new Promise((resolve) => (release = resolve));
  return { pending, release };
}

for (const viewport of [
  { width: 1440, height: 476 },
  { width: 390, height: 430 },
]) {
  test(`keyboard history retry remains focused and returns to search at ${viewport.width}×${viewport.height}`, async (t) => {
    const retryResult = deferred();
    const retries = [];
    const { page, blockedWrites, errors } = await workspace(t, viewport, {
      sessionDetail: longConversation,
      readOnly: true,
      sessionList: async (session, url) => {
        retries.push(url.searchParams.get("keyword"));
        if (retries.length === 1) return { status: 503, json: {} };
        await retryResult.pending;
        return { json: [session] };
      },
    });
    t.after(retryResult.release);
    if (viewport.width === 390) {
      const history = page.getByRole("button", { name: en.assistantChat.history, exact: true });
      await history.focus();
      await page.keyboard.press("Enter");
    }
    const rail = page.locator("#chat-history");
    const retry = rail.getByRole("button", { name: en.common.refresh });
    await retry.waitFor();
    await retry.focus();
    await page.keyboard.press("Enter");
    await rail.getByRole("status").getByText(en.common.loading).waitFor();
    assert.equal(await retry.evaluate((node) => document.activeElement === node), true);
    assert.equal(await retry.getAttribute("aria-disabled"), "true");
    await page.keyboard.press("Enter");

    retryResult.release();
    await rail.getByRole("button", { name: "Quarterly review", exact: true }).waitFor();
    const search = rail.getByRole("searchbox", { name: en.assistantChat.search });
    await search.waitFor();
    assert.equal(await search.evaluate((node) => document.activeElement === node), true);
    assert.deepEqual(retries, [null, null]);
    assert.deepEqual(blockedWrites, []);
    assert.deepEqual(errors, []);
  });
}

test("a history retry never takes focus away from the conversation composer", async (t) => {
  const retryResult = deferred();
  let reads = 0;
  const { page, blockedWrites, errors } = await workspace(
    t,
    { width: 1440, height: 476 },
    {
      sessionDetail: longConversation,
      readOnly: true,
      sessionList: async (session) => {
        if (++reads === 1) return { status: 503, json: {} };
        await retryResult.pending;
        return { json: [session] };
      },
    },
  );
  t.after(retryResult.release);
  const rail = page.locator("#chat-history");
  const retry = rail.getByRole("button", { name: en.common.refresh });
  await retry.focus();
  await page.keyboard.press("Enter");
  await rail.getByRole("status").getByText(en.common.loading).waitFor();
  const composer = page.locator('textarea[name="message"]');
  await composer.fill("Keep the next question.");
  retryResult.release();
  await rail.getByRole("button", { name: "Quarterly review", exact: true }).waitFor();
  assert.equal(await composer.evaluate((node) => document.activeElement === node), true);
  assert.equal(await composer.inputValue(), "Keep the next question.");
  assert.equal(new URL(page.url()).searchParams.get("c"), "qa-session");
  assert.equal(reads, 2);
  assert.deepEqual(blockedWrites, []);
  assert.deepEqual(errors, []);
});
