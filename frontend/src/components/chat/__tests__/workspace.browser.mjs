// Start the frontend on loopback, then run: node --test src/components/chat/__tests__/workspace.browser.mjs
import assert from "node:assert/strict";
import { mkdir, readFile } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.CHAT_TEST_ORIGIN);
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
    catalogResponse,
    sessionDetail,
    sessionList,
    serviceLink,
    subjectLink,
    subjectResponse,
    recordChartLabels = false,
    readOnly = false,
    answer = {},
  } = {},
) {
  const context = await browser.newContext({ viewport, colorScheme: dark ? "dark" : "light" });
  t.after(() => context.close());
  const page = await context.newPage();
  if (recordChartLabels) {
    await page.addInitScript(() => {
      const draw = CanvasRenderingContext2D.prototype.fillText;
      window.chartLabels = [];
      CanvasRenderingContext2D.prototype.fillText = function (text, ...coordinates) {
        window.chartLabels.push(text);
        return draw.call(this, text, ...coordinates);
      };
    });
  }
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
        return json({ id: "tester", name: "Tester", role: subjectLink ? "USER" : "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/assistant/capabilities":
        return json({ models, commands_enabled: true, mcp_enabled: true });
      case "/v1/mcp-services":
        if (catalogResponse) return route.fulfill(await catalogResponse(url));
        return json({ total: services.length, data: services });
      case "/v1/subjects/quality":
        if (subjectResponse) return route.fulfill(await subjectResponse());
        return json({ id: "quality", name: locale === "zh" ? "质量管理" : "Quality" });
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
            id: requests.length === 1 ? "turn" : "turn-" + requests.length,
            message: request.message,
            reply: "Answer received.",
            status: "SUCCEEDED",
            proposals: [],
            artifacts: { sources: [], results: [], queries: [] },
            ...answer,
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
      sessionDetail
        ? "/chat?c=qa-session"
        : subjectLink
          ? "/chat?subject=" + subjectLink
          : serviceLink
            ? "/chat?service=" + serviceLink
            : "/chat",
      origin,
    ).href,
    {
      waitUntil: "domcontentloaded",
    },
  );
  if (!serviceLink && !subjectLink)
    await page
      .getByRole("button", {
        name: new RegExp("^" + (locale === "zh" ? zh : en).assistantChat.model),
      })
      .waitFor();
  return { page, requests, errors, blockedWrites };
}

test("a subject link selects the only published match and retains the subject through follow-ups", async (t) => {
  const catalog = [];
  const { page, requests, errors } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      locale: "zh",
      subjectLink: "quality",
      catalogResponse: (url) => {
        catalog.push(url.searchParams.get("subject_id"));
        return { json: { total: 1, data: [{ id: "inspection", name: "质检数据服务" }] } };
      },
    },
  );
  const input = page.locator('textarea[name="message"]');
  const submit = page.getByRole("button", { name: zh.assistantChat.send, exact: true });
  await page.getByRole("button", { name: /质检数据服务/ }).waitFor();
  assert.ok(catalog.length && catalog.every((id) => id === "quality"));
  await page.getByRole("heading", { name: "质量管理", exact: true }).waitFor();
  assert.equal(
    await page.getByText(zh.assistantChat.serviceSuggestion, { exact: true }).count(),
    0,
  );
  if (shots) await page.screenshot({ path: path.join(shots, "subject-sole.png") });
  await page.locator(".starter-question").first().click();
  assert.ok((await input.inputValue()).trim());
  assert.deepEqual(requests, []);
  await input.fill("质量管理中可以查询哪些指标？");
  await submit.click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  await page.waitForURL((url) => url.search === "?c=qa-session");
  await page.locator('a[href="/subjects/quality"]').waitFor();
  if (shots) await page.screenshot({ path: path.join(shots, "subject-followup.png") });
  await input.fill("按月对比。");
  await submit.click();
  await page.getByText("Answer received.", { exact: true }).nth(1).waitFor();
  const context = { subject_id: "quality", mcp_service_id: "inspection" };
  assert.deepEqual(
    requests.map((item) => item.context),
    [context, context],
  );
  await page.getByRole("button", { name: zh.assistantChat.newChat, exact: true }).click();
  await page.waitForURL((url) => !url.search);
  await input.fill("现在可以问什么？");
  await submit.click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.equal(requests[2].context, undefined);
  assert.deepEqual(errors, []);
});

test("a subject link checks every page and lets the user choose a service", async (t) => {
  const catalog = [];
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      dark: true,
      locale: "zh",
      subjectLink: "quality",
      catalogResponse: (url) => {
        const params = url.searchParams;
        catalog.push([params.get("subject_id"), params.get("status"), params.get("page")]);
        const item =
          params.get("page") === "1"
            ? { id: "inspection", name: "成品检验" }
            : { id: "material", name: "来料质量" };
        return { json: { total: 2, total_pages: 2, data: [item] } };
      },
    },
  );
  await page.getByRole("button", { name: new RegExp(zh.assistantChat.chooseService) }).click();
  assert.deepEqual(catalog, [
    ["quality", "PUBLISHED", "1"],
    ["quality", "PUBLISHED", "2"],
  ]);
  const choice = page.getByRole("option", { name: "来料质量" });
  await choice.waitFor();
  if (shots) await page.screenshot({ path: path.join(shots, "subject-many.png") });
  await choice.click();
  await page.locator('textarea[name="message"]').fill("来料质量有哪些指标？");
  await page.getByRole("button", { name: zh.assistantChat.send, exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[0].context, { subject_id: "quality", mcp_service_id: "material" });
});

test("a subject without a published service still scopes definitions and terms", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 390, height: 844 },
    {
      subjectLink: "quality",
      services: [],
      dark: true,
    },
  );
  await page.getByText(en.assistantChat.subjectDefinitions, { exact: true }).waitFor();
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
  if (shots) await page.screenshot({ path: path.join(shots, "subject-empty.png") });
  await page.locator(".starter-question").last().click();
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[0].context, { subject_id: "quality" });
});

test("a failed history selection keeps the subject and the unsent question on Back", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    { subjectLink: "quality" },
  );
  const message = page.locator('textarea[name="message"]');
  const choice = page.getByRole("button", { name: /MCP query service.*Sales service/ });
  await choice.waitFor();
  await message.fill("Show my subject only");
  await page.locator(".history-title").click();
  await page.getByText(en.assistantChat.unavailable, { exact: true }).waitFor();
  await page.goBack();
  assert.equal(await message.inputValue(), "Show my subject only");
  assert.equal(await page.locator('a[href="/subjects/quality"]').count(), 1);
  await choice.waitFor();
  await message.press("Enter");
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[0].context, { subject_id: "quality", mcp_service_id: "sales" });
});

test("a subject draft remembers opting out of the only service when the user returns", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    { subjectLink: "quality" },
  );
  const message = page.locator('textarea[name="message"]');
  await page.getByRole("button", { name: /MCP query service.*Sales service/ }).click();
  await page.getByRole("option", { name: en.assistantChat.noServiceSelected }).click();
  await message.fill("Keep my subject draft");
  await page.getByRole("button", { name: en.assistantChat.newChat, exact: true }).click();
  await page.waitForURL((url) => !url.search);
  assert.equal(await message.inputValue(), "");
  await message.fill("My separate draft");
  await page.goBack();
  await page.getByRole("button", { name: /Select data service/ }).waitFor();
  assert.equal(await message.inputValue(), "Keep my subject draft");
  await message.press("Enter");
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[0].context, { subject_id: "quality" });
  await page.getByRole("button", { name: en.assistantChat.newChat, exact: true }).click();
  await page.waitForURL((url) => !url.search);
  assert.equal(await message.inputValue(), "My separate draft");
});

test("a subject conversation rechecks the saved service without silently changing it", async (t) => {
  const catalog = [];
  let published = true;
  const scope = { subject_id: "quality", mcp_service_id: "inspection" };
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      subjectLink: "quality",
      sessionDetail: (conversation) => ({
        conversation,
        scope,
        turns: [
          {
            id: "first",
            message: "What counts as an inspection?",
            reply: "An inspection checks a batch.",
            status: "SUCCEEDED",
            proposals: [],
            artifacts: { sources: [], results: [], queries: [] },
          },
        ],
      }),
      catalogResponse: (url) => {
        catalog.push(url.searchParams.get("subject_id"));
        const data = [{ id: "material", name: "Material service" }];
        if (published) data.push({ id: "inspection", name: "Inspection service" });
        return { json: { total: data.length, data } };
      },
    },
  );
  const selected = page.getByRole("button", { name: /MCP query service.*Inspection service/ });
  await selected.waitFor();
  await page.locator('textarea[name="message"]').fill("How many?");
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[0].context, scope);
  published = false;
  await page.reload();
  await page.getByText(en.assistantChat.requestedServiceUnavailable).waitFor();
  await page.getByText("An inspection checks a batch.", { exact: true }).waitFor();
  assert.equal(await page.locator('textarea[name="message"]').count(), 0);
  assert.ok(
    await page.getByRole("button", { name: en.assistantChat.editTurn, exact: true }).isDisabled(),
  );
  assert.ok(
    await page.getByRole("button", { name: en.assistantChat.retryTurn, exact: true }).isDisabled(),
  );
  assert.ok(catalog.length >= 2 && catalog.every((id) => id === "quality"));
  await page.getByRole("button", { name: en.assistantChat.continueWithoutService }).click();
  await page.getByRole("button", { name: /Select data service/ }).waitFor();
  await page.locator('textarea[name="message"]').fill("Explain the definition");
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[1].context, { subject_id: "quality" });
});

test("a subject link distinguishes denied access and a failed service list from an empty list", async (t) => {
  let allowed = false;
  let attempts = 0;
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      subjectLink: "quality",
      subjectResponse: () =>
        allowed ? { json: { id: "quality", name: "Quality" } } : { status: 403, json: {} },
      catalogResponse: () =>
        !attempts++
          ? { status: 503, json: {} }
          : { json: { total: 1, data: [{ id: "inspection", name: "Inspection service" }] } },
    },
  );
  await page.getByText(en.assistantChat.subjectUnavailable, { exact: true }).waitFor();
  assert.equal(await page.locator('textarea[name="message"]').count(), 0);
  assert.equal(attempts, 0);
  allowed = true;
  await page.getByRole("button", { name: en.common.refresh, exact: true }).click();
  const retry = page.locator(".retry-trigger");
  await retry.waitFor();
  const input = page.locator('textarea[name="message"]');
  await input.fill("Retain this question");
  await input.press("Enter");
  assert.equal(await page.getByRole("button", { name: "Send", exact: true }).isDisabled(), true);
  assert.equal(
    await page.getByText(en.assistantChat.subjectDefinitions, { exact: true }).count(),
    0,
  );
  await retry.click();
  await page.getByRole("button", { name: /MCP query service.*Inspection service/ }).waitFor();
  assert.equal(await input.inputValue(), "Retain this question");
  assert.deepEqual(requests, []);
  await input.press("Enter");
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[0].context, { subject_id: "quality", mcp_service_id: "inspection" });
});

test("a subject draft still selects the only service if its first catalog request failed", async (t) => {
  let available = false;
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      subjectLink: "quality",
      catalogResponse: () =>
        available
          ? { json: { total: 1, data: [{ id: "inspection", name: "Inspection service" }] } }
          : { status: 503, json: {} },
    },
  );
  await page.locator(".retry-trigger").waitFor();
  const input = page.locator('textarea[name="message"]');
  await input.fill("Check the new batch");
  await page.getByRole("button", { name: en.assistantChat.newChat, exact: true }).click();
  await page.waitForURL((url) => !url.search);
  available = true;
  await page.goBack();
  await page.getByRole("button", { name: /MCP query service.*Inspection service/ }).waitFor();
  assert.equal(await input.inputValue(), "Check the new batch");
  assert.deepEqual(requests, []);
});

test("a published service link scopes the first request without submitting automatically", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    { serviceLink: "sales" },
  );
  await page.getByRole("button", { name: /MCP query service.*Sales service/ }).waitFor();
  assert.equal(new URL(page.url()).searchParams.get("service"), "sales");
  await page.reload();
  await page.getByRole("button", { name: /MCP query service.*Sales service/ }).waitFor();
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
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: en.common.delete, exact: true })
    .click();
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
  await page.getByRole("button", { name: /MCP query service.*Sales service/ }).waitFor();
  await page.getByRole("button", { name: en.assistantChat.newChat, exact: true }).click();
  await page.waitForURL((url) => !url.search);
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

test("a draft and its service survive navigation, and sending clears the draft", async (t) => {
  const { page, requests, errors } = await workspace(t, { width: 1366, height: 768 });
  const message = page.locator('textarea[name="message"]');
  await page.getByRole("button", { name: /Select data service/ }).click();
  await page.getByRole("option", { name: "Sales service" }).click();
  await page.getByRole("button", { name: /Compare first pass yield by line/ }).click();
  const prompt = await message.inputValue();
  assert.ok(prompt.length > 0);
  await page.locator('.app-sidebar a[href="/mcp-services"]').click();
  await page.waitForURL("**/mcp-services");
  await page.goBack();
  await page.getByRole("button", { name: /MCP query service.*Sales service/ }).waitFor();
  assert.equal(await message.inputValue(), prompt);
  assert.equal(requests.length, 0);
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.deepEqual(requests[0].context, { mcp_service_id: "sales" });
  await page
    .locator("#chat-history")
    .getByRole("button", { name: en.assistantChat.newChat })
    .click();
  await page.waitForURL((url) => url.pathname === "/chat" && !url.search);
  assert.equal(await message.inputValue(), "");
  assert.deepEqual(errors, []);
});

test("a withdrawn draft service requires an explicit choice and preserves the question", async (t) => {
  const { page, requests } = await workspace(t, { width: 1366, height: 768 });
  const message = page.locator('textarea[name="message"]');
  await message.fill("@");
  await page.getByRole("option", { name: "Sales service" }).click();
  await message.fill("Compare sales");
  await page.locator('.app-sidebar a[href="/mcp-services"]').click();
  await page.waitForURL("**/mcp-services");
  await page.route("**/v1/mcp-services?**", (route) =>
    route.fulfill({ json: { total: 0, data: [] } }),
  );
  await page.locator('.app-sidebar a[href="/chat"]').click();
  await page.getByText(en.assistantChat.requestedServiceUnavailable).waitFor();
  assert.equal(await message.count(), 0);
  await page.getByRole("button", { name: en.assistantChat.continueWithoutService }).click();
  assert.equal(await message.inputValue(), "Compare sales");
  assert.equal(requests.length, 0);
});

test("a saved conversation and the new question keep distinct drafts", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    { sessionDetail: (conversation) => ({ conversation, turns: [] }) },
  );
  const message = page.locator('textarea[name="message"]');
  const fresh = page
    .locator("#chat-history")
    .getByRole("button", { name: en.assistantChat.newChat });
  await message.fill("Follow-up draft");
  await fresh.click();
  await page.waitForURL((url) => !url.search);
  await message.fill("New draft");
  await page.locator(".history-title").first().click();
  await page.locator(".history-item.is-current").waitFor();
  await page.waitForFunction(() => document.querySelector("textarea")?.value === "Follow-up draft");
  await fresh.click();
  await page.waitForURL((url) => !url.search);
  assert.equal(await message.inputValue(), "New draft");
  assert.equal(requests.length, 0);
});

test("switching history keeps a linked draft separate from an unscoped follow-up", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    { serviceLink: "sales" },
  );
  await page.route("**/v1/assistant/sessions/qa-session", (route) =>
    route.fulfill({
      json: { conversation: { id: "qa-session", title: "Quarterly review" }, turns: [] },
    }),
  );
  const input = page.locator('textarea[name="message"]');
  const scoped = page.getByRole("button", { name: /MCP query service.*Sales service/ });
  await scoped.waitFor();
  await input.fill("Compare sales");
  await page.locator(".history-title").click();
  await page.locator(".history-item.is-current").waitFor();
  await input.fill("Follow-up question");
  await page.goBack();
  await scoped.waitFor();
  assert.equal(await input.inputValue(), "Compare sales");
  await page.goForward();
  await page.waitForFunction(
    () => document.querySelector("textarea")?.value === "Follow-up question",
  );
  await page.getByRole("button", { name: "Send", exact: true }).click();
  await page.getByText("Answer received.", { exact: true }).waitFor();
  assert.equal(requests[0].context, undefined);
});

test("clearing the draft after a failed history load does not bring it back", async (t) => {
  const { page } = await workspace(t, { width: 1366, height: 768 });
  const input = page.locator('textarea[name="message"]');
  await input.fill("Discard this");
  await page.locator(".history-title").click();
  await page.getByText(en.assistantChat.unavailable, { exact: true }).waitFor();
  await page.goBack();
  assert.equal(await input.inputValue(), "Discard this");
  await input.fill("");
  await page.locator('.app-sidebar a[href="/mcp-services"]').click();
  await page.waitForURL("**/mcp-services");
  await page.goBack();
  assert.equal(await input.inputValue(), "");
});

test("Back and Forward separate a service link from a manually scoped draft", async (t) => {
  const { page, requests } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      serviceLink: "sales",
      services: [
        { id: "sales", name: "Sales service" },
        { id: "factory", name: "Factory service" },
      ],
    },
  );
  const input = page.locator('textarea[name="message"]');
  const sales = page.getByRole("button", { name: /MCP query service.*Sales service/ });
  await sales.waitFor();
  await input.fill("Compare sales");
  await page.getByRole("button", { name: en.assistantChat.newChat, exact: true }).click();
  await page.getByRole("button", { name: /Select data service/ }).click();
  await page.getByRole("option", { name: "Factory service" }).click();
  await input.fill("Inspect production");
  await page.goBack();
  await sales.waitFor();
  assert.equal(await input.inputValue(), "Compare sales");
  await page.goForward();
  await page.getByRole("button", { name: /MCP query service.*Factory service/ }).waitFor();
  assert.equal(await input.inputValue(), "Inspect production");
  await page.goBack();
  await sales.waitFor();
  await input.fill("");
  await sales.click();
  await page.getByRole("option", { name: "Factory service" }).click();
  await page.waitForURL((url) => !url.search);
  await page.getByRole("button", { name: /MCP query service.*Factory service/ }).waitFor();
  assert.equal(await input.inputValue(), "Inspect production");
  assert.deepEqual(requests, []);
});

test("deleting the active conversation restores the unsent new question", async (t) => {
  const { page } = await workspace(t, { width: 1366, height: 768 });
  await page.route("**/v1/assistant/sessions/qa-session", (route) =>
    route.request().method() === "DELETE"
      ? route.fulfill({ status: 204 })
      : route.fulfill({
          json: { conversation: { id: "qa-session", title: "Quarterly review" }, turns: [] },
        }),
  );
  const input = page.locator('textarea[name="message"]');
  await input.fill("Keep this new draft");
  await page.locator(".history-title").click();
  await page.locator(".history-item.is-current").hover();
  await page.getByRole("button", { name: en.assistantChat.delete, exact: true }).click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: en.common.delete, exact: true })
    .click();
  await page.waitForURL((url) => !url.search);
  assert.equal(await input.inputValue(), "Keep this new draft");
});

test("keyboard focus follows a successful service retry and stays put while waiting", async (t) => {
  let attempt = 0;
  let release;
  const wait = new Promise((resolve) => {
    release = resolve;
  });
  const { page } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      catalogResponse: async () => {
        if (!attempt++) return { status: 503, json: {} };
        await wait;
        return { json: { total: 1, data: [{ id: "sales", name: "Sales service" }] } };
      },
    },
  );
  const retry = page.locator(".retry-trigger");
  await retry.press("Enter");
  await page.locator('.retry-trigger[aria-busy="true"]').waitFor();
  assert.ok(await retry.evaluate((el) => el === document.activeElement));
  release();
  const selector = page.getByRole("button", { name: /Select data service/ });
  await selector.waitFor();
  assert.ok(await selector.evaluate((el) => el === document.activeElement));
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
  const search = page.getByRole("searchbox", { name: en.assistantChat.search });
  assert.equal(await search.evaluate((el) => el === document.activeElement), true);
  await search.press("Escape");
  // Closing the history pane moves focus back to the toggle after the next render.
  const historyToggle = await toggle.elementHandle();
  assert.ok(historyToggle);
  try {
    await page.waitForFunction((el) => document.activeElement === el, historyToggle);
  } finally {
    await historyToggle.dispose();
  }
  assert.equal(await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth), true);
  if (shots) await page.screenshot({ path: path.join(shots, "ask-mobile-dark.png") });
  const options = page.getByRole("button", { name: /^MCP query service/ });
  await options.click();
  const bounds = await page.getByRole("dialog", { name: "MCP query service" }).boundingBox();
  assert.ok(bounds && bounds.x >= 0 && bounds.x + bounds.width <= 390);
  assert.deepEqual(errors, []);
});

test("welcome commands clear the input controls in a short workspace", async (t) => {
  const services = Array.from({ length: 8 }, (_, i) => ({ id: String(i), name: `Service ${i}` }));
  const { page, requests } = await workspace(t, { width: 1024, height: 540 }, { services });
  const message = page.locator('textarea[name="message"]');
  await message.fill("/");
  const options = page.getByRole("listbox");
  await options.waitFor();
  const menu = await options.boundingBox();
  const send = await page.getByRole("button", { name: "Send", exact: true }).boundingBox();
  assert.ok(menu.y >= send.y + send.height);
  assert.ok(menu.y + menu.height <= page.viewportSize().height);
  await message.press("Escape");
  await options.waitFor({ state: "hidden" });
  await message.fill("Question\n".repeat(12) + "@");
  await options.waitFor();
  assert.equal(await options.getByRole("option").count(), 8);
  const serviceMenu = await options.boundingBox();
  assert.ok(serviceMenu.y + serviceMenu.height <= page.viewportSize().height);
  for (let i = 1; i < services.length; i++) await message.press("ArrowDown");
  await message.press("s");
  const active = options.getByRole("option", { selected: true });
  assert.equal(await active.innerText(), services[0].name);
  assert.ok((await active.boundingBox()).y >= (await options.boundingBox()).y);
  await message.press("Escape");
  assert.deepEqual(requests, []);
});

test("only similar history titles get visible and distinct timestamps", async (t) => {
  const { page } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      sessionList: (item) => ({
        json: [
          item,
          { ...item, id: "repeat", updated_at: "2025-01-01T12:00:24Z" },
          { ...item, id: "other", title: "Throughput" },
        ],
      }),
    },
  );
  const dates = page.locator(".history-title time");
  await dates.nth(1).waitFor();
  assert.equal(await dates.count(), 2);
  assert.notEqual(await dates.first().innerText(), await dates.last().innerText());
  const title = await page.locator(".history-title").first().boundingBox();
  const date = await dates.first().boundingBox();
  assert.ok(date.y >= title.y + title.height / 2);
});

for (const [width, dark] of [
  [1366, false],
  [1024, true],
  [390, false],
]) {
  test(`history finds a later question and opens its turn at ${width}px`, async (t) => {
    const title = "生产日报";
    const questions = {
      "ZX_21%": { turn_id: "turn-5", excerpt: "核对工单 ZX_21% 的夜班产量" },
      B07: { turn_id: "turn-12", excerpt: "查找 B07 产线的异常记录" },
    };
    const { page, errors, blockedWrites } = await workspace(
      t,
      { width, height: 768 },
      {
        locale: "zh",
        dark,
        readOnly: true,
        sessionList: (session, url) => {
          const keyword = url.searchParams.get("keyword");
          if (!keyword)
            return {
              json: Array.from({ length: 30 }, (_, i) => ({
                ...session,
                id: i ? "old-" + i : session.id,
                title,
              })),
            };
          const match = questions[keyword];
          return { json: match ? [{ ...session, title, match }] : [] };
        },
      },
    );
    let reads = 0;
    await page.route("**/v1/assistant/sessions/qa-session", (route) => {
      reads++;
      const detail = longConversation({ id: "qa-session", title, mode: "chat" });
      for (const [index, turn] of detail.turns.entries()) {
        turn.message = `第 ${index + 1} 次生产记录核对`;
        turn.reply = "本次统计包含白班和夜班的已完成工单。\n\n".repeat(3);
      }
      for (const match of Object.values(questions)) {
        detail.turns.find((turn) => turn.id === match.turn_id).message = match.excerpt;
      }
      return route.fulfill({ json: detail });
    });
    const rail = page.locator("#chat-history");
    const input = rail.getByRole("searchbox", { name: zh.assistantChat.search });
    const open = async () => {
      if (width === 390)
        await page.getByRole("button", { name: zh.assistantChat.history, exact: true }).click();
    };
    await open();
    await rail.locator(".history-title").last().waitFor();
    assert.equal(await rail.locator(".history-title").count(), 30);
    for (const [keyword, match] of Object.entries(questions)) {
      await input.fill(keyword);
      const hit = rail.locator(".history-title").filter({ hasText: match.excerpt });
      await hit.locator("mark").waitFor();
      assert.equal(await hit.locator("mark").textContent(), keyword);
      assert.equal(await rail.locator(".history-title").count(), 1);
      if (shots && width === 390)
        await page.screenshot({ path: path.join(shots, "history-search-mobile.png") });
      await hit.press("Enter");
      const selected = page.locator(`[data-chat-turn-id="${match.turn_id}"] mark`);
      await selected.waitFor();
      assert.equal(await selected.textContent(), keyword);
      await page.waitForFunction((id) => {
        const log = document.querySelector('.chat-viewport [role="log"]');
        const row = document.querySelector(`[data-chat-turn-id="${id}"]`);
        const offset = row.getBoundingClientRect().top - log.getBoundingClientRect().top;
        return offset >= 0 && offset < 32;
      }, match.turn_id);
      assert.equal(new URL(page.url()).search, "?c=qa-session");
      assert.equal(reads, 1);
      if (shots) await page.screenshot({ path: path.join(shots, `history-hit-${width}.png`) });
      await open();
    }
    await input.fill("no match");
    await rail.getByText(zh.assistantChat.noMatches).waitFor();
    await input.press("Escape");
    await rail.locator(".history-title").last().waitFor();
    assert.equal(await input.inputValue(), "");
    assert.equal(await page.locator(".chat-turn mark").count(), 0);
    assert.equal(await rail.locator(".history-title").count(), 30);
    assert.deepEqual(blockedWrites, []);
    assert.deepEqual(errors, []);
  });
}

test("a failed history selection retries from the same search result", async (t) => {
  const match = { turn_id: "turn-7", excerpt: "Manufacturing question 8" };
  const { page, errors } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      readOnly: true,
      sessionList: (item, url) => ({
        json: url.searchParams.has("keyword") ? [{ ...item, match }] : [item],
      }),
    },
  );
  let attempts = 0;
  await page.route("**/v1/assistant/sessions/qa-session", (route) => {
    if (++attempts === 1) return route.fulfill({ status: 503, json: {} });
    return route.fulfill({
      json: longConversation({ id: "qa-session", title: "Quarterly review" }),
    });
  });
  const row = page.locator(".history-title");
  await page.getByRole("searchbox", { name: en.assistantChat.search }).fill("question 8");
  await row.locator("mark").waitFor();
  await row.click();
  await page.getByText(en.assistantChat.unavailable, { exact: true }).waitFor();
  assert.equal(await row.getAttribute("aria-current"), null);
  await row.click();
  const selected = page.locator('[data-chat-turn-id="turn-7"] mark');
  await selected.waitFor();
  assert.equal(await selected.textContent(), "question 8");
  assert.equal(await row.getAttribute("aria-current"), "true");
  assert.equal(attempts, 2);
  const log = page.locator('.chat-viewport [role="log"]');
  await log.evaluate((node) => (node.style.overflowAnchor = "none"));
  const offset = async () => (await selected.boundingBox()).y - (await log.boundingBox()).y;
  const above = page.locator('[data-chat-turn-id="turn-2"]');
  await above.evaluate((el) => (el.style.paddingBottom = "480px"));
  await page.evaluate(
    () => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve))),
  );
  assert.ok(Math.abs(await offset()) < 75, "a late answer above the selection moved the question");
  await wheelAt(page, log, 360);
  await above.evaluate((el) => (el.style.paddingBottom = "560px"));
  await page.evaluate(
    () => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve))),
  );
  assert.ok((await offset()) < -80, "a late answer interrupted manual scrolling");
  assert.deepEqual(errors, []);
});

test("a new question in the active conversation refreshes once and keeps the draft", async (t) => {
  let reads = 0;
  const match = { turn_id: "new-turn", excerpt: "Newly added question" };
  const { page, errors, blockedWrites } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      readOnly: true,
      sessionList: (item, url) => ({
        json: url.searchParams.has("keyword") ? [{ ...item, match }] : [item],
      }),
      sessionDetail: (conversation) => {
        const detail = longConversation(conversation);
        if (++reads > 1)
          detail.turns.push({ ...detail.turns[0], id: match.turn_id, message: match.excerpt });
        return detail;
      },
    },
  );
  const composer = page.locator('textarea[name="message"]');
  await composer.fill("Keep my draft");
  await page.getByRole("searchbox", { name: en.assistantChat.search }).fill("newly");
  await page.locator(".history-title mark").click();
  await page.locator('[data-chat-turn-id="new-turn"] mark').waitFor({ timeout: 5000 });
  assert.equal(await composer.inputValue(), "Keep my draft");
  assert.equal(reads, 2);
  assert.deepEqual(blockedWrites, []);
  assert.deepEqual(errors, []);
});

test("matching long titles keep the keyword visible without repeating the question", async (t) => {
  const { page } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      sessionList: (item, url) => ({
        json: ["2001", "2002"].map((id) => {
          const title = "Equipment report for the same production line " + id;
          const match = url.searchParams.has("keyword")
            ? { turn_id: id, excerpt: title }
            : undefined;
          return { ...item, id, title, match };
        }),
      }),
    },
  );
  await page.getByRole("searchbox", { name: en.assistantChat.search }).fill("line");
  const row = page.locator(".history-title").first();
  await row.locator("mark").waitFor({ timeout: 5000 });
  await row.hover();
  const hit = await row.locator("mark").boundingBox();
  const actions = await page.locator(".history-actions").first().boundingBox();
  assert.ok(hit.x + hit.width <= actions.x);
  assert.equal(await row.locator("mark").count(), 1);
  await page.getByRole("searchbox", { name: en.assistantChat.search }).fill("Equipment");
  await row.locator("mark").filter({ hasText: "Equipment" }).waitFor();
  await row.hover();
  const suffix = await row.getByText(/2001$/).last().boundingBox();
  const keyword = await row.locator("mark").boundingBox();
  assert.ok(keyword.x + keyword.width <= suffix.x && suffix.x + suffix.width <= actions.x);
});

test("long matching history prefixes keep the identifying suffix visible", async (t) => {
  const { page } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      sessionList: (item) => ({
        json: ["318542", "938015"].map((id) => ({
          ...item,
          id,
          title: "Equipment report for the same production line " + id,
        })),
      }),
    },
  );
  const row = page.locator(".history-title").first();
  await row.hover();
  const suffix = await row.getByText("318542", { exact: true }).boundingBox();
  const actions = await page.locator(".history-actions").first().boundingBox();
  assert.ok(suffix.x + suffix.width <= actions.x);
});

test("the Chinese workspace handles long session names and an empty published service list", async (t) => {
  const { page, errors } = await workspace(
    t,
    { width: 1366, height: 768 },
    { locale: "zh", services: [] },
  );
  await page.getByRole("heading", { name: zh.assistantChat.welcome, exact: true }).waitFor();
  const title = page.locator(".history-title");
  assert.equal(await title.evaluate((el) => el.scrollWidth > el.clientWidth), true);
  if (shots) await page.screenshot({ path: path.join(shots, "ask-desktop-zh.png") });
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
  await page.locator("#chat-history").waitFor();
  assert.equal(await page.locator(".app-sidebar #chat-history").count(), 0);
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
                  row_filtered: false,
                  kind: "metric",
                  sql_evidence: null,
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

test("a revoked subject closes the open report while refreshed history is pending", async (t) => {
  const query = {
    id: "q",
    kind: "metric",
    service_id: "sales",
    subject_id: "quality",
    arguments: { metric: "units" },
  };
  let revoked = false;
  const pending = Promise.withResolvers();
  const { page, errors } = await workspace(
    t,
    { width: 1440, height: 900 },
    {
      subjectResponse: () =>
        revoked
          ? { status: 403, json: { code: "PM001" } }
          : { json: { id: "quality", name: "Quality" } },
      sessionDetail: async (conversation) => {
        if (revoked) await pending.promise;
        return {
          conversation,
          scope: { subject_id: "quality", mcp_service_id: "sales" },
          turns: [
            {
              id: "first",
              message: "Show an inspection report",
              reply_id: "reply",
              reply: revoked
                ? "Answer unavailable"
                : "\x60\x60\x60html\n<div>Inspection results</div>\n\x60\x60\x60",
              status: "SUCCEEDED",
              proposals: [],
              artifacts: { sources: [], results: [], queries: [query] },
            },
          ],
        };
      },
    },
  );
  await page.route("**/v1/assistant/sessions/qa-session/turns/first/queries/q", (route) => {
    revoked = true;
    return route.fulfill({ status: 403, json: { code: "PM001", message: "Denied" } });
  });
  await page.getByRole("button", { name: "Preview", exact: true }).click();
  const report = page.locator(".chat-preview iframe");
  await report.waitFor();
  try {
    await page.getByRole("button", { name: en.assistantChat.rerunQuery, exact: true }).click();
    await report.waitFor({ state: "detached" });
    assert.equal(await page.getByText(/Inspection results/).count(), 0);
  } finally {
    pending.resolve();
  }
  await page.getByText("Answer unavailable", { exact: true }).waitFor();
  await page.getByText(en.assistantChat.rerunPermissionDenied, { exact: true }).waitFor();
  await page.getByText(en.assistantChat.subjectUnavailable, { exact: true }).waitFor();
  assert.equal(await page.locator('textarea[name="message"]').count(), 0);
  assert.equal(
    await page.getByRole("button", { name: en.assistantChat.rerunQuery, exact: true }).count(),
    0,
  );
  assert.deepEqual(errors, []);
});

for (const locale of ["en", "zh"]) {
  test(`${locale}: results shaped by data permissions say so, and a refused re-run explains why`, async (t) => {
    const copy = (locale === "zh" ? zh : en).assistantChat;
    const { page, errors } = await workspace(
      t,
      { width: 1366, height: 768 },
      {
        locale,
        sessionDetail: (conversation) => ({
          conversation,
          turns: [
            {
              id: "lines",
              message: "Yield by line",
              reply: "Line yield.\n<!-- query_result:1 -->\nOther lines.\n<!-- query_result:2 -->",
              status: "SUCCEEDED",
              proposals: [],
              artifacts: {
                sources: [],
                queries: [
                  {
                    id: "q1",
                    kind: "metric",
                    service_id: "sales",
                    subject_id: "production",
                    arguments: { metric: "yield" },
                  },
                ],
                results: [
                  {
                    columns: ["line", "yield"],
                    rows: [["L1", 0.97]],
                    truncated: false,
                    row_filtered: true,
                    kind: "metric",
                    evidence: null,
                    sql_evidence: null,
                  },
                  {
                    columns: ["line", "yield"],
                    rows: [],
                    truncated: false,
                    row_filtered: true,
                    kind: "metric",
                    evidence: null,
                    sql_evidence: null,
                  },
                ],
              },
            },
          ],
        }),
      },
    );
    const reruns = [];
    await page.route("**/v1/assistant/sessions/qa-session/turns/lines/queries/q1", (route) => {
      reruns.push(route.request().method());
      return route.fulfill({
        status: 403,
        json: { code: "MS030", message: "Access denied: no permitted values for dimension line" },
      });
    });
    const results = page.locator(".query-result");
    await results.first().getByText(copy.rowFiltered, { exact: true }).waitFor();
    await results.nth(1).getByText(copy.emptyResultRowFiltered, { exact: true }).waitFor();
    assert.equal(await page.getByText(copy.emptyResult, { exact: true }).count(), 0);

    await page.getByRole("button", { name: copy.rerunQuery }).click();
    await page.getByText(copy.rerunPermissionDenied, { exact: true }).waitFor();
    assert.deepEqual(reruns, ["POST"]);
    assert.equal(await page.locator("[data-sonner-toast]").count(), 0);
    assert.equal(await page.getByText("Access denied", { exact: false }).count(), 0);
    if (shots) await page.screenshot({ path: path.join(shots, `ask-permission-${locale}.png`) });
    assert.deepEqual(errors, []);
  });
}

const outputSql =
  "SELECT l.name AS line, SUM(o.quantity) AS output FROM production_output o JOIN line_info l ON l.id = o.line_id GROUP BY l.name";
function originAnswer(joinCheck) {
  const table = {
    columns: ["line", "output"],
    rows: [
      ["L1", 120],
      ["L2", 95],
    ],
    truncated: false,
    row_filtered: false,
  };
  const sqlResult = {
    ...table,
    kind: "sql",
    evidence: null,
    sql_evidence: {
      sql: outputSql,
      data_source_name: "MES production",
      tables: ["production_output", "line_info"],
      executed_at: "2026-01-02T03:04:05Z",
      row_limit: 200,
      service_version: 4,
      join_check: joinCheck,
    },
  };
  const reference = { service_id: "sales", subject_id: "production" };
  return {
    sqlResult,
    turn: {
      id: "origin",
      message: "Compare output by line",
      reply: "Metric.\n<!-- query_result:1 -->\nAd hoc.\n<!-- query_result:2 -->",
      status: "SUCCEEDED",
      proposals: [],
      trace: {
        reasoning: null,
        tools: ["query_metric", "search_tables", "get_table_schema", "execute_sql"].map(
          (name, index) => ({ id: `tool-${index}`, name, status: "succeeded", duration_ms: 20 }),
        ),
      },
      artifacts: {
        sources: [],
        queries: [
          { ...reference, id: "m1", kind: "metric", arguments: { metric: "output" } },
          { ...reference, id: "s1", kind: "sql", arguments: {} },
        ],
        results: [
          {
            ...table,
            kind: "metric",
            sql_evidence: null,
            evidence: { name: "Output", code: "output", dimensions: ["line"], filters: {} },
          },
          sqlResult,
        ],
      },
    },
  };
}

for (const { locale, dark, viewport } of [
  { locale: "zh", dark: false, viewport: { width: 1366, height: 768 } },
  { locale: "zh", dark: true, viewport: { width: 1366, height: 768 } },
  { locale: "en", dark: false, viewport: { width: 390, height: 844 } },
  { locale: "zh", dark: true, viewport: { width: 390, height: 844 } },
]) {
  const name = `${locale}-${dark ? "dark" : "light"}-${viewport.width}`;
  test(`${name}: history and re-runs tell metric figures from ad hoc queries`, async (t) => {
    const copy = (locale === "zh" ? zh : en).assistantChat;
    const { turn, sqlResult } = originAnswer("unverified");
    const { page, errors } = await workspace(t, viewport, {
      locale,
      dark,
      sessionDetail: (conversation) => ({ conversation, turns: [turn] }),
    });
    await page.route("**/v1/assistant/sessions/qa-session/turns/origin/queries/s1", (route) =>
      route.fulfill({ json: [sqlResult] }),
    );
    const results = page.locator(".query-result");
    const [metric, sql] = [results.nth(0), results.nth(1)];
    await metric.getByText(copy.governedMetric, { exact: true }).waitFor();
    assert.equal(await metric.getByText(copy.adHocQuery, { exact: true }).count(), 0);
    await sql.getByText(copy.adHocQuery, { exact: true }).waitFor();
    assert.equal(await sql.getByText(copy.governedMetric, { exact: true }).count(), 0);
    await sql.getByText(copy.adHocNotice, { exact: true }).waitFor();
    await sql.getByText(copy.joinUnverified, { exact: true }).waitFor();
    await sql.getByText("MES production").waitFor();
    await sql.getByText("production_output, line_info").waitFor();
    assert.doesNotMatch(await sql.innerText(), /[·•]/);
    assert.doesNotMatch(await sql.locator("figcaption").innerText(), /2\s*\/\s*2/);
    assert.equal(await sql.getByRole("heading", { name: copy.adHocQuery, exact: true }).count(), 1);
    const time = sql.locator("time");
    assert.equal(
      await time.textContent(),
      await page.evaluate(
        (lang) =>
          new Date("2026-01-02T03:04:05Z").toLocaleString(lang, {
            year: "numeric",
            month: "2-digit",
            day: "2-digit",
            hour: "2-digit",
            minute: "2-digit",
          }),
        locale,
      ),
    );

    for (const [result, file] of [
      [metric, "metric-query"],
      [sql, "ad-hoc-query"],
    ]) {
      for (const [button, pattern] of [
        [copy.exportCsv, new RegExp(`^${file}-\\d.*\\.csv$`)],
        [copy.exportChart, new RegExp(`^${file}-chart-\\d.*\\.png$`)],
      ]) {
        const download = page.waitForEvent("download");
        await result.getByRole("button", { name: button }).click();
        assert.match((await download).suggestedFilename(), pattern);
      }
    }

    const toggle = sql.getByRole("button", { name: copy.viewSql });
    assert.equal(await toggle.getAttribute("aria-expanded"), "false");
    assert.equal(await sql.locator(".sql-viewer").count(), 0);
    if (shots) {
      await sql.scrollIntoViewIfNeeded();
      await page.screenshot({ path: path.join(shots, `${name}-collapsed.png`) });
    }
    await toggle.focus();
    await page.keyboard.press("Enter");
    await sql.locator(".sql-viewer .cm-content").waitFor();
    assert.equal(await toggle.getAttribute("aria-expanded"), "true");
    await page.keyboard.press("Tab");
    const copyButton = sql.getByRole("button", { name: copy.copySql });
    assert.equal(await copyButton.evaluate((node) => node === document.activeElement), true);
    await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
    await page.keyboard.press("Enter");
    await sql.locator(".copy-button[data-copied]").waitFor();
    assert.equal(await page.evaluate(() => navigator.clipboard.readText()), outputSql);
    const viewer = sql.locator(".sql-viewer .cm-content");
    const source = await viewer.textContent();
    assert.equal(await viewer.getAttribute("contenteditable"), "false");
    await viewer.press("Control+z");
    await viewer.press("Backspace");
    assert.equal(await viewer.textContent(), source);
    if (shots) {
      await toggle.scrollIntoViewIfNeeded();
      await page.screenshot({ path: path.join(shots, `${name}-expanded.png`) });
    }
    await toggle.focus();
    await page.keyboard.press("Space");
    await sql.locator(".sql-viewer").waitFor({ state: "detached" });

    await page.getByRole("button", { name: copy.rerunAdHocQuery, exact: true }).click();
    const rerun = results.nth(2);
    await rerun.getByText(copy.adHocQuery, { exact: true }).waitFor();
    await rerun.getByText(copy.joinUnverified, { exact: true }).waitFor();
    if (shots) {
      await rerun.scrollIntoViewIfNeeded();
      await page.screenshot({ path: path.join(shots, `${name}-rerun.png`) });
    }
    for (const result of await results.all()) {
      assert.equal(await result.evaluate((node) => node.scrollWidth <= node.clientWidth), true);
    }
    assert.equal(
      await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),
      true,
    );
    assert.deepEqual(errors, []);
  });
}

test("a live answer names its tools and tells metric figures from ad hoc queries", async (t) => {
  const copy = en.assistantChat;
  const { turn } = originAnswer("verified");
  const { page, errors } = await workspace(
    t,
    { width: 1366, height: 768 },
    { answer: { reply: turn.reply, trace: turn.trace, artifacts: turn.artifacts } },
  );
  const message = page.locator('textarea[name="message"]');
  await message.fill(turn.message);
  await message.press("Enter");
  const results = page.locator(".query-result");
  await results.nth(0).getByText(copy.governedMetric, { exact: true }).waitFor();
  await results.nth(1).getByText(copy.adHocQuery, { exact: true }).waitFor();
  assert.equal(await page.getByText(copy.joinUnverified, { exact: true }).count(), 0);
  const label = page.getByText(copy.toolNames.execute_sql, { exact: true });
  if (!(await label.isVisible())) {
    await page.getByRole("button", { name: copy.process }).click();
  }
  for (const { name } of turn.trace.tools) {
    await page.getByText(copy.toolNames[name], { exact: true }).waitFor();
    assert.equal(await page.getByText(name, { exact: true }).count(), 0);
  }
  if (shots) {
    await label.scrollIntoViewIfNeeded();
    await page.screenshot({ path: path.join(shots, "en-light-1366-live-tools.png") });
  }
  assert.deepEqual(errors, []);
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

for (const viewport of [
  { width: 1024, height: 768 },
  { width: 1280, height: 768 },
]) {
  test(`the artifact preview ${viewport.width < 1280 ? "covers" : "leaves"} the code-block toolbar at ${viewport.width}px`, async (t) => {
    const { page, blockedWrites, errors } = await workspace(t, viewport, {
      sessionDetail: longConversation,
      readOnly: true,
    });
    const trigger = page.getByRole("button", { name: "Preview", exact: true });
    await trigger.waitFor();
    await trigger.scrollIntoViewIfNeeded();
    const preview = page.getByRole("complementary", { name: en.assistantChat.artifactPreview });
    const toolbarHit = async () => {
      const box = await trigger.boundingBox();
      return trigger.evaluate(
        (node, point) => {
          // An inert conversation is skipped by hit-testing even when it paints above the
          // preview, so clear it to measure the actual stacking order.
          const main = document.querySelector(".chat-main");
          main?.removeAttribute("inert");
          if (main && "inert" in main) main.inert = false;
          const top = document.elementsFromPoint(point.x, point.y)[0] ?? null;
          return {
            inPreview: Boolean(top?.closest(".chat-preview")),
            hitsTrigger: top === node || node.contains(top),
          };
        },
        { x: box.x + box.width / 2, y: box.y + box.height / 2 },
      );
    };

    assert.equal((await toolbarHit()).hitsTrigger, true);
    await trigger.click();
    await preview.waitFor();
    await preview.locator("iframe").waitFor();

    const covered = await toolbarHit();
    if (viewport.width < 1280) {
      assert.equal(covered.inPreview, true);
      assert.equal(covered.hitsTrigger, false);
      await assert.rejects(() => trigger.click({ trial: true, timeout: 1500 }));
      await preview.getByRole("button", { name: "Close preview", exact: true }).click();
      await preview.waitFor({ state: "hidden" });
      await trigger.scrollIntoViewIfNeeded();
      const restored = await toolbarHit();
      assert.equal(restored.inPreview, false);
      assert.equal(restored.hitsTrigger, true);
      await trigger.click({ timeout: 3000 });
      await preview.waitFor();
    } else {
      await trigger.scrollIntoViewIfNeeded();
      const sideBySide = await toolbarHit();
      assert.equal(sideBySide.inPreview, false);
      assert.equal(sideBySide.hitsTrigger, true);
      await trigger.click({ timeout: 3000 });
      await preview.waitFor();
    }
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

test("renaming a conversation validates, cancels and submits the trimmed title once", async (t) => {
  const { page } = await workspace(t, { width: 1366, height: 768 });
  const titles = [];
  await page.route("**/v1/assistant/sessions/qa-session", (route) => {
    if (route.request().method() !== "PATCH") return route.fallback();
    const { title } = route.request().postDataJSON();
    titles.push(title);
    return route.fulfill({ json: { id: "qa-session", title } });
  });
  const rename = async () => {
    await page.locator(".history-item").first().hover();
    await page.getByRole("button", { name: en.assistantChat.rename, exact: true }).click();
  };
  const dialog = page.getByRole("alertdialog");
  const input = dialog.getByRole("textbox");
  await rename();
  await input.waitFor();
  assert.equal(await input.evaluate((el) => el === document.activeElement), true);
  await input.fill("   ");
  await dialog.getByRole("alert").waitFor();
  await input.press("Escape");
  await dialog.waitFor({ state: "hidden" });
  assert.deepEqual(titles, []);
  await rename();
  assert.equal(await input.inputValue(), "Quarterly review");
  await input.fill("  Monthly review  ");
  await Promise.all([
    page.waitForResponse((response) => response.request().method() === "PATCH"),
    input.press("Enter"),
  ]);
  assert.deepEqual(titles, ["Monthly review"]);
});

const tableColumns = ["order_id", "line", "work_date", "output", "total_amount", "year", "note"];
function tableTurn({ count = 20, truncated = true } = {}) {
  const rows = Array.from({ length: count }, (_, index) => [
    String(index + 1).padStart(5, "0"),
    `Line ${index + 1}`,
    `2026-${String(12 - (index % 12)).padStart(2, "0")}-01`,
    ((index * 7) % count) * 1000,
    index === 1 ? JSON.rawJSON("9007199254740993.10") : `${(count - index) * 1234}.50`,
    2026,
    index < 4 ? ["a\tb", "", null, "=1+1"][index] : "ok",
  ]);
  return {
    id: "table",
    message: "Output by order",
    reply: "Orders.\n<!-- query_result:1 -->",
    status: "SUCCEEDED",
    proposals: [],
    artifacts: {
      sources: [],
      queries: [],
      results: [
        {
          columns: tableColumns,
          rows,
          truncated,
          row_filtered: false,
          kind: "metric",
          evidence: null,
          sql_evidence: null,
        },
      ],
    },
  };
}

for (const { locale, dark, viewport } of [
  { locale: "zh", dark: false, viewport: { width: 1366, height: 768 } },
  { locale: "zh", dark: true, viewport: { width: 1366, height: 768 } },
  { locale: "zh", dark: false, viewport: { width: 390, height: 844 } },
  { locale: "en", dark: true, viewport: { width: 390, height: 844 } },
]) {
  const name = `${locale}-${dark ? "dark" : "light"}-${viewport.width}`;
  test(`${name}: a result table sorts by keyboard, copies and exports what it shows`, async (t) => {
    const copy = (locale === "zh" ? zh : en).assistantChat;
    const { page, errors } = await workspace(t, viewport, {
      locale,
      dark,
      sessionDetail: (conversation) => ({ conversation, turns: [tableTurn()] }),
    });
    const result = page.locator(".query-result");
    const region = result.locator(".result-table");
    const cells = (column) => region.locator(`tbody td:nth-child(${column})`).allTextContents();
    const shot = async (suffix) => {
      if (shots) await page.screenshot({ path: path.join(shots, `${name}-table-${suffix}.png`) });
    };
    await result.getByText(copy.truncated).waitFor();
    await result.getByText(locale === "zh" ? "返回 20 行" : "20 rows returned").waitFor();
    const requests = [];
    page.on("request", (request) => {
      const { pathname } = new URL(request.url());
      if (pathname.startsWith("/v1/")) requests.push(pathname);
    });
    assert.equal((await cells(1))[0], "00001");
    assert.equal((await cells(5))[1], "9,007,199,254,740,993.10");
    assert.deepEqual([...new Set(await cells(6))], ["2026"]);
    assert.deepEqual((await cells(7)).slice(1, 3), [copy.cellEmpty, "—"]);
    assert.equal(
      await region.locator("tbody tr:nth-child(2) td:nth-child(5)").getAttribute("title"),
      "9007199254740993.10",
    );
    const align = (column) =>
      region
        .locator(`tbody tr:first-child td:nth-child(${column})`)
        .evaluate((node) => getComputedStyle(node).textAlign);
    assert.deepEqual([await align(1), await align(4)], ["left", "right"]);
    await result.scrollIntoViewIfNeeded();
    await shot("original");

    const header = region.getByRole("columnheader", { name: "output" });
    const sorting = header.getByRole("button");
    const original = await cells(1);
    await sorting.focus();
    await page.keyboard.press("Enter");
    assert.equal(await header.getAttribute("aria-sort"), "ascending");
    assert.deepEqual((await cells(4)).slice(0, 3), ["0", "1,000", "2,000"]);
    await page.keyboard.press("Space");
    assert.equal(await header.getAttribute("aria-sort"), "descending");
    assert.deepEqual((await cells(4)).slice(0, 2), ["19,000", "18,000"]);
    assert.equal(await sorting.evaluate((node) => node === document.activeElement), true);
    await shot("sorted");

    await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
    await result.getByRole("button", { name: copy.copyTable, exact: true }).click();
    await page.locator("[data-sonner-toast]").first().waitFor();
    const copied = await page.evaluate(() => navigator.clipboard.readText());
    const [heading, ...lines] = copied.split("\n");
    assert.equal(heading, tableColumns.join("\t"));
    assert.deepEqual(
      lines.map((line) => line.split("\t")[0]),
      await cells(1),
    );
    assert.equal(lines[0].split("\t")[3], "19000");
    assert.ok(copied.includes('"a\tb"') && copied.includes("'=1+1"));
    const download = page.waitForEvent("download");
    await result.getByRole("button", { name: copy.exportCsv }).click();
    const csv = await readFile(await (await download).path(), "utf8");
    assert.deepEqual(
      csv
        .split("\r\n")
        .slice(1)
        .map((line) => line.split(",")[0]),
      await cells(1),
    );

    const search = result.getByRole("searchbox", { name: copy.filterRows });
    const copyButton = result.getByRole("button", { name: copy.copyTable, exact: true });
    const exportButton = result.getByRole("button", { name: copy.exportCsv });
    await search.fill(" lINe 1 ");
    await search.press("Enter");
    const matches = lines.filter((line) => line.split("\t")[1].startsWith("Line 1"));
    await result
      .getByRole("status")
      .getByText(/11.*20/)
      .waitFor();
    assert.deepEqual(
      await cells(1),
      matches.map((line) => line.split("\t")[0]),
    );
    await result.getByText(copy.truncated).waitFor();
    await shot("matched");
    await copyButton.click();
    assert.equal(
      await page.evaluate(() => navigator.clipboard.readText()),
      [heading, ...matches].join("\n"),
    );
    const filteredDownload = page.waitForEvent("download");
    await exportButton.click();
    const filteredCsv = await readFile(await (await filteredDownload).path(), "utf8");
    assert.deepEqual(
      filteredCsv
        .split("\r\n")
        .slice(1)
        .map((row) => row.split(",")[0]),
      await cells(1),
    );
    await search.fill("9,007,199,254,740,993.10");
    await region.getByText("00002").waitFor();
    assert.deepEqual(await cells(1), ["00002"]);
    await copyButton.click();
    const amount = await page.evaluate(() => navigator.clipboard.readText());
    assert.equal(amount.split("\n")[1].split("\t")[4], "9007199254740993.10");
    const exactDownload = page.waitForEvent("download");
    await exportButton.click();
    const exactCsv = await readFile(await (await exactDownload).path(), "utf8");
    assert.equal(exactCsv.split("\r\n")[1].split(",")[4], "9007199254740993.10");
    await search.fill("Line not here");
    await result.getByText(copy.noMatchingRows).waitFor();
    assert.ok(await copyButton.isDisabled());
    assert.ok(await exportButton.isDisabled());
    await shot("no-match");
    const clear = result.getByRole("button", {
      name: (locale === "zh" ? zh : en).common.clearSearch,
    });
    await clear.click();
    assert.ok(await search.evaluate((el) => document.activeElement === el));
    assert.equal(await header.getAttribute("aria-sort"), "descending");
    assert.equal((await cells(1)).length, 20);

    await sorting.focus();
    await page.keyboard.press("Enter");
    assert.equal(await header.getAttribute("aria-sort"), "none");
    assert.deepEqual(await cells(1), original);

    const overflow = () =>
      region.evaluate((node) => ({
        x: node.scrollWidth - node.clientWidth,
        y: node.scrollHeight - node.clientHeight,
        height: node.clientHeight,
      }));
    const limited = await overflow();
    assert.ok(limited.y > 0 && limited.height > 192, JSON.stringify(limited));
    const top = (await region.boundingBox()).y;
    await region.evaluate((node) => (node.scrollTop = 120));
    assert.ok(Math.abs((await region.locator("thead").boundingBox()).y - top) <= 1);
    const toggle = result.locator("button[aria-controls][aria-expanded]").last();
    await toggle.focus();
    await page.keyboard.press("Enter");
    assert.equal(await toggle.getAttribute("aria-expanded"), "true");
    assert.ok((await overflow()).y <= 1);
    await shot("expanded");
    await page.keyboard.press("Enter");
    assert.equal(await toggle.getAttribute("aria-expanded"), "false");
    assert.ok((await overflow()).y > 0);
    if (viewport.width === 390) {
      const date = region.locator("tbody tr:first-child td:nth-child(3)");
      assert.ok((await date.boundingBox()).height < 40, "a date stays on one line");
      assert.ok(limited.x > 0, "a wide table scrolls inside its own area");
      await region.evaluate((node) => node.scrollTo(node.scrollWidth, 0));
      await shot("scrolled");
      await region.getByRole("columnheader", { name: "note" }).getByRole("button").click();
      assert.equal((await cells(7))[19], "—");
    }
    assert.deepEqual(requests, []);
    assert.equal(
      await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),
      true,
    );
    assert.deepEqual(errors, []);
  });
}

for (const [width, dark] of [
  [1366, false],
  [1024, true],
  [390, false],
]) {
  test(`a share chart uses the named count and keeps its source values at ${width}px`, async (t) => {
    const turn = tableTurn({ count: 2, truncated: false });
    turn.message = "各产线合格数占比是多少？";
    turn.reply = "二线合格数占 75%，一线占 25%。\n<!-- query_result:1 -->";
    const result = turn.artifacts.results[0];
    result.columns = ["产线", "合格率", "合格数", "投入数"];
    result.rows = [
      ["一线", 0.8, 8, 10],
      ["二线", 0.8, 24, 30],
    ];
    const { page, errors, blockedWrites } = await workspace(
      t,
      { width, height: width === 390 ? 844 : 768 },
      {
        locale: "zh",
        dark,
        readOnly: true,
        recordChartLabels: true,
        sessionList: (conversation) => ({ json: [{ ...conversation, title: turn.message }] }),
        sessionDetail: (conversation) => ({
          conversation: { ...conversation, title: turn.message },
          turns: [turn],
        }),
      },
    );
    if (width === 390)
      await page.addStyleTag({ content: '[role="log"] { scrollbar-width: none }' });
    const table = page.locator(".query-result");
    await table.locator("figcaption").getByText("按 产线 查看 合格数", { exact: true }).waitFor();
    await table.locator("canvas").waitFor();
    await page.waitForFunction(() =>
      ["25%", "75%"].every((percent) =>
        window.chartLabels.some((label) => label.startsWith(percent)),
      ),
    );
    assert.deepEqual(await table.locator("tbody td:nth-child(3)").allTextContents(), ["8", "24"]);
    await table.scrollIntoViewIfNeeded();
    const latest = page.getByRole("button", { name: zh.assistantChat.scrollToLatest });
    await latest.waitFor();
    const button = await latest.boundingBox();
    const data = await table.locator(".result-table").boundingBox();
    assert.ok(button.x >= data.x + data.width - 1, JSON.stringify({ button, data }));
    if (shots) await page.screenshot({ path: path.join(shots, `share-${width}.png`) });
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    assert.deepEqual(errors, []);
    assert.deepEqual(blockedWrites, []);
  });
}

test("a single metric total copies every digit without separators and still exports its raw field", async (t) => {
  const turn = tableTurn({ count: 1, truncated: false });
  const raw = "9007199254740993.10";
  const result = turn.artifacts.results[0];
  result.columns = ["metric_value"];
  result.rows = [[JSON.rawJSON(raw)]];
  result.evidence = {
    name: "Inspected units",
    code: "inspected_units",
    dimensions: [],
    filters: {},
  };
  const { page, errors } = await workspace(
    t,
    { width: 390, height: 844 },
    {
      readOnly: true,
      dark: true,
      sessionDetail: (conversation) => ({ conversation, turns: [turn] }),
    },
  );
  const card = page.locator(".query-result");
  await card.getByText("9,007,199,254,740,993.10", { exact: true }).waitFor();
  assert.equal(await card.locator("table").count(), 0);
  await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
  const copy = card.getByRole("button", { name: en.assistantChat.copyMetricValue, exact: true });
  await copy.press("Enter");
  await card.locator('[data-copied="true"]').waitFor();
  assert.equal(await page.evaluate(() => navigator.clipboard.readText()), raw);
  const download = page.waitForEvent("download");
  await card.getByRole("button", { name: en.assistantChat.exportCsv }).click();
  assert.equal(
    await readFile(await (await download).path(), "utf8"),
    "\uFEFFmetric_value\r\n" + raw,
  );
  assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  assert.deepEqual(errors, []);
});

test("metric trend labels match across the table and chart while exports keep the source fields", async (t) => {
  const turn = tableTurn({ count: 3, truncated: false });
  turn.message = "近三天的送检数量趋势如何？";
  turn.reply = "送检数量逐日增加。\n<!-- query_result:1 -->";
  const result = turn.artifacts.results[0];
  result.columns = ["bucket_start", "metric_value"];
  result.rows = [
    ["2026-12-17", 17],
    ["2026-12-18", 20],
    ["2026-12-19", 31],
  ];
  result.evidence = {
    name: "送检数量",
    code: "inspected_units",
    dimensions: [],
    time_grain: "day",
    time_zone: "Asia/Shanghai",
    filters: { start_time: "2026-12-17", end_time: "2026-12-20" },
    revision: 1,
    service_version: 2,
  };
  const { page, errors } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      locale: "zh",
      readOnly: true,
      recordChartLabels: true,
      sessionList: (conversation) => ({ json: [{ ...conversation, title: turn.message }] }),
      sessionDetail: (conversation) => ({
        conversation: { ...conversation, title: turn.message },
        turns: [turn],
      }),
    },
  );
  const table = page.locator(".query-result");
  await table.locator("figcaption").getByText("送检数量变化趋势", { exact: true }).waitFor();
  await table.getByText("按日统计", { exact: true }).waitFor();
  await table.getByText("2026-12-17（含）至 2026-12-20（不含）", { exact: true }).waitFor();
  await page.waitForFunction(() => window.chartLabels.includes("送检数量"));
  const period = table.getByRole("columnheader", { name: "日期", exact: true });
  const metric = table.getByRole("columnheader", { name: "送检数量", exact: true });
  assert.equal(await period.getByRole("button").getAttribute("title"), "bucket_start");
  const sorter = metric.getByRole("button");
  assert.equal(await sorter.getAttribute("title"), "metric_value");
  await table.scrollIntoViewIfNeeded();
  if (shots) await page.screenshot({ path: path.join(shots, "metric-trend.png") });
  await sorter.press("Enter");
  await sorter.press("Enter");
  assert.equal(await metric.getAttribute("aria-sort"), "descending");
  await page.context().grantPermissions(["clipboard-read", "clipboard-write"]);
  await table.getByRole("button", { name: zh.assistantChat.copyTable, exact: true }).click();
  await page.locator("[data-sonner-toast]").first().waitFor();
  const copied = await page.evaluate(() => navigator.clipboard.readText());
  assert.ok(copied.startsWith("bucket_start\tmetric_value\n2026-12-19\t31\n"));
  await table.getByRole("searchbox", { name: zh.assistantChat.filterRows }).fill("2026-12-17");
  const saved = page.waitForEvent("download");
  await table.getByRole("button", { name: zh.assistantChat.exportCsv }).click();
  assert.equal(
    await readFile(await (await saved).path(), "utf8"),
    "\uFEFFbucket_start,metric_value\r\n2026-12-17,17",
  );
  assert.deepEqual(errors, []);
});

test("a metric grouped by numeric production lines shows one series per line and exports only observed rows", async (t) => {
  const turn = tableTurn({ count: 3, truncated: false });
  turn.message = "两条产线每天送检多少件？";
  turn.reply = "按产线统计如下。\n<!-- query_result:1 -->";
  const result = turn.artifacts.results[0];
  result.columns = ["bucket_start", "产线", "metric_value"];
  result.rows = [
    ["2026-12-17", 1001, 10],
    ["2026-12-17", 1002, 7],
    ["2026-12-18", 1001, 11],
  ];
  result.evidence = {
    name: "送检数量",
    code: "inspected_units",
    dimensions: ["产线"],
    time_grain: "day",
    filters: { start_time: "2026-12-17", end_time: "2026-12-19" },
  };
  const { page, errors } = await workspace(
    t,
    { width: 1366, height: 768 },
    {
      locale: "zh",
      readOnly: true,
      dark: true,
      recordChartLabels: true,
      sessionDetail: (conversation) => ({ conversation, turns: [turn] }),
    },
  );
  const table = page.locator(".query-result");
  await table
    .locator("figcaption")
    .getByText("送检数量变化趋势（按产线）", { exact: true })
    .waitFor();
  await page.waitForFunction(() =>
    ["送检数量", "1001", "1002", "2026-12-17", "2026-12-18"].every((label) =>
      window.chartLabels.includes(label),
    ),
  );
  assert.equal(await table.locator("tbody tr").count(), 3);
  if (shots) {
    await table.scrollIntoViewIfNeeded();
    await page.screenshot({ path: path.join(shots, "grouped-metric-dark.png") });
  }
  await table.getByRole("searchbox", { name: zh.assistantChat.filterRows }).fill("1002");
  const download = page.waitForEvent("download");
  await table.getByRole("button", { name: zh.assistantChat.exportCsv }).click();
  assert.equal(
    await readFile(await (await download).path(), "utf8"),
    "\uFEFFbucket_start,产线,metric_value\r\n2026-12-17,1002,7",
  );
  assert.deepEqual(errors, []);
});

test("sorting the table leaves the chart alone and a short result needs no expansion", async (t) => {
  const { turn } = originAnswer("verified");
  const { page } = await workspace(
    t,
    { width: 1366, height: 768 },
    { sessionDetail: (conversation) => ({ conversation, turns: [turn] }) },
  );
  const result = page.locator(".query-result").first();
  const canvas = result.locator("canvas");
  await canvas.waitFor();
  const paint = () => canvas.evaluate((node) => node.toDataURL());
  await page.waitForTimeout(500);
  const before = await paint();
  await result.getByRole("columnheader", { name: "output" }).getByRole("button").click();
  assert.deepEqual(await result.locator("tbody td:first-child").allTextContents(), ["L2", "L1"]);
  await page.waitForTimeout(300);
  assert.equal(await paint(), before);
  assert.equal(await result.locator("button[aria-expanded]").count(), 0);
  const filter = result.getByRole("searchbox", { name: en.assistantChat.filterRows });
  await filter.fill("L1");
  assert.deepEqual(await result.locator("tbody td:first-child").allTextContents(), ["L1"]);
  assert.equal(await page.locator(".query-result").nth(1).locator("tbody tr").count(), 2);
  assert.equal(await paint(), before);
  await filter.press("Escape");
  assert.deepEqual(await result.locator("tbody td:first-child").allTextContents(), ["L2", "L1"]);
});

const failedTurn = (id, message) => ({
  id,
  message,
  reply: null,
  status: "FAILED",
  proposals: [],
  artifacts: { sources: [], results: [], queries: [] },
});
const internals = "internal_schema.secret_table refused";
const failures = [
  ["timeout", (copy) => copy.failure.timeout, { status: 504, code: "SM011" }],
  ["permission", (copy) => copy.failure.permission, { status: 403, code: "MS030" }],
  ["model", (copy) => copy.failure.model, { status: 502, code: "SM011" }],
  ["configuration", (copy) => copy.notConfigured, { status: 400, code: "SM012" }],
  ["service", (copy) => copy.failure.service, { status: 409, code: "MS025" }],
  ["network", (copy) => copy.failure.network, undefined],
  ["unknown", (copy) => copy.turnFailed, { status: 500, code: "CM003" }],
];
const failChat = (page, turns) =>
  page.route("**/v1/assistant/chat", (route) => {
    const { message } = route.request().postDataJSON();
    const failure = failures.find(([id]) => id === message)[2];
    turns.push(failedTurn(message, message));
    if (!failure) return route.abort("connectionreset");
    return route.fulfill({
      contentType: "text/event-stream",
      body:
        'event: ready\ndata: {"attempt_id":"a"}\n\nevent: failed\ndata: ' +
        JSON.stringify({ ...failure, message: internals }) +
        "\n\n",
    });
  });

for (const { locale, dark, viewport } of [
  { locale: "zh", dark: false, viewport: { width: 1366, height: 768 } },
  { locale: "en", dark: true, viewport: { width: 390, height: 844 } },
]) {
  const name = `${locale}-${dark ? "dark" : "light"}-${viewport.width}`;
  test(`${name}: each failed question keeps its own cause until the page reloads`, async (t) => {
    const copy = (locale === "zh" ? zh : en).assistantChat;
    const turns = [];
    const { page, errors } = await workspace(t, viewport, {
      locale,
      dark,
      sessionDetail: (conversation) => ({ conversation, turns }),
    });
    await failChat(page, turns);
    const message = page.locator('textarea[name="message"]');
    const notices = page.locator(".turn-failed-notice");
    for (const [index, [id, text]] of failures.entries()) {
      await message.fill(id);
      await message.press("Enter");
      await notices.nth(index).waitFor();
      assert.equal((await notices.nth(index).textContent()).trim(), text(copy));
    }
    assert.deepEqual(
      (await notices.allTextContents()).map((text) => text.trim()),
      failures.map(([, text]) => text(copy)),
    );
    const log = await page.getByRole("log").textContent();
    for (const hidden of ["SM0", "MS0", "CM0", "secret_table"]) assert.ok(!log.includes(hidden));
    assert.equal(await page.getByRole("button", { name: copy.retryTurn }).count(), 7);
    assert.equal(await page.getByRole("button", { name: copy.editTurn }).count(), 7);
    if (shots) {
      await page.screenshot({ path: path.join(shots, `${name}-failures.png`) });
      await page.getByRole("log").evaluate((node) => (node.scrollTop = 0));
      await page.screenshot({ path: path.join(shots, `${name}-failures-top.png`) });
    }

    await page.reload();
    await notices.nth(6).waitFor();
    assert.deepEqual(
      [...new Set((await notices.allTextContents()).map((text) => text.trim()))],
      [copy.turnFailed],
    );
    assert.deepEqual(errors, []);
  });
}

test("the platform assistant explains a failure in the same words", async (t) => {
  const turns = [];
  const { page } = await workspace(
    t,
    { width: 1366, height: 768 },
    { locale: "zh", sessionDetail: (conversation) => ({ conversation, turns }) },
  );
  await failChat(page, turns);
  await page.goto(new URL("/mcp-services", origin).href);
  await page.locator("#assistant-dock-trigger").click();
  const dock = page.locator("#platform-assistant");
  const message = dock.locator("textarea");
  await message.fill("model");
  await message.press("Enter");
  const notice = dock.locator(".turn-failed-notice");
  const read = dock.getByRole("button", { name: zh.assistantChat.readConversation });
  await notice.or(read).first().waitFor();
  if (await read.isVisible()) await read.click();
  await notice.waitFor();
  assert.equal((await notice.textContent()).trim(), zh.assistantChat.failure.model);
  await dock.getByRole("button", { name: zh.assistantChat.retry }).waitFor();
  if (shots) await page.screenshot({ path: path.join(shots, "zh-light-1366-dock-failure.png") });
});

for (const { locale, dark, viewport, completion } of [
  {
    locale: "zh",
    dark: true,
    viewport: { width: 1366, height: 768 },
    completion: "rounds_exhausted",
  },
  { locale: "zh", dark: false, viewport: { width: 390, height: 844 }, completion: "timeout" },
]) {
  const name = `${locale}-${dark ? "dark" : "light"}-${viewport.width}`;
  test(`${name}: an incomplete answer says so live and in history, and failed steps give a reason`, async (t) => {
    const copy = zh.assistantChat;
    const steps = [
      ["execute_sql", "failed", "JOIN_REPEATS_VALUES"],
      ["execute_sql", "succeeded", null],
      ["query_metric", "failed", "MS_QUERY_PERMISSION_DENIED"],
      ["get_table_schema", "failed", undefined],
    ];
    const answer = {
      ...failedTurn("turn", "Compare output"),
      reply: "Partial figures.",
      status: "SUCCEEDED",
      trace: {
        reasoning: null,
        completion,
        tools: steps.map(([tool, status, error_code], index) => ({
          id: `step-${index}`,
          name: tool,
          status,
          error_code,
          duration_ms: 20,
          output: status === "failed" ? `{"error":"${internals}"}` : null,
        })),
      },
    };
    const turns = [];
    const { page, errors } = await workspace(t, viewport, {
      locale,
      dark,
      answer,
      sessionDetail: (conversation) => ({ conversation, turns }),
    });
    const message = page.locator('textarea[name="message"]');
    await message.fill(answer.message);
    await message.press("Enter");
    const check = async () => {
      await page.getByText(copy.incomplete[completion], { exact: true }).waitFor();
      assert.equal(await page.locator(".turn-failed-notice").count(), 0);
      const joined = page.getByText(copy.toolFailure.joinRepeats);
      if (!(await joined.isVisible())) {
        await page.getByRole("button", { name: copy.process }).click();
      }
      await joined.waitFor();
      const recovered = page
        .getByRole("group", { name: copy.toolNames.execute_sql, exact: true })
        .filter({ has: joined });
      await recovered.getByText(copy.toolRecovered, { exact: true }).waitFor();
      assert.equal(await page.getByText(copy.toolRecovered, { exact: true }).count(), 1);
      await page.getByText(copy.toolFailure.permission).waitFor();
      await page.getByText(copy.toolFailure.general).waitFor();
      const log = await page.getByRole("log").textContent();
      for (const hidden of ["secret_table", "JOIN_REPEATS", "MS_QUERY"]) {
        assert.ok(!log.includes(hidden));
      }
    };
    await check();
    turns.push(answer);
    await page.reload();
    await check();
    if (shots) {
      // Let the process block finish its opening animation.
      await page.waitForTimeout(600);
      await page.screenshot({ path: path.join(shots, `${name}-incomplete.png`) });
    }
    assert.deepEqual(errors, []);
  });
}
