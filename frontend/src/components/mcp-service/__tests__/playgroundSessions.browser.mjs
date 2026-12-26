// Run against a loopback frontend preview with node --test.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.PLAYGROUND_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const root = "/v1/mcp-services/qa/playground";
const wait = () => Promise.withResolvers();
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.PLAYGROUND_TEST_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, handlers) {
  const context = await browser.newContext({ viewport: { width: 1366, height: 900 } });
  t.after(() => context.close());
  const page = await context.newPage();
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "playground-browser-fixture");
    localStorage.setItem("locale", "en");
  });
  await page.route("**/v1/**", async (route) => {
    const request = route.request();
    const { pathname } = new URL(request.url());
    const json = (data) => route.fulfill({ json: data });
    switch (pathname) {
      case "/v1/auth/me":
        return json({ id: "tester", name: "Tester", role: "ADMIN" });
      case "/v1/system/config":
        return json({});
      case "/v1/assistant/capabilities":
        return json({ models: [], commands_enabled: false, mcp_enabled: true });
      case "/v1/mcp-services/qa":
        return json({ id: "qa", name: "Sample MCP", status: "PUBLISHED" });
      case "/v1/mcp-services/qa/prompts":
        return json([]);
      case "/v1/mcp-services/qa/version/diff":
        return json({ has_changes: false });
      case `${root}/chat/stream`: {
        const body = request.postDataJSON();
        return route.fulfill({
          headers: { "content-type": "text/event-stream" },
          body:
            "event: done\ndata: " +
            JSON.stringify({ reply: `Reply: ${body.message}`, tool_calls: [] }) +
            "\n\n",
        });
      }
      case `${root}/sessions`:
        return request.method() === "POST"
          ? handlers.save(json, request.postDataJSON())
          : handlers.list(json);
      default:
        if (pathname.startsWith(`${root}/sessions/`))
          return handlers.read(json, pathname.split("/").at(-1));
        return route.fulfill({ status: 404, json: {} });
    }
  });
  await page.goto(new URL("/mcp-services/qa/playground", origin).href);
  const prompt = page.getByPlaceholder(en.playground.placeholder);
  await prompt.waitFor();
  async function send(message) {
    await prompt.fill(message);
    await prompt.press("Enter");
    await page.getByText(`Reply: ${message}`, { exact: true }).waitFor();
  }
  return { page, send };
}

test("saving an earlier draft never assigns its id to the newly opened playground session", async (t) => {
  const first = wait();
  const receivedFirst = wait();
  const receivedSecond = wait();
  const refreshed = wait();
  const receivedThird = wait();
  const saves = [];
  let firstReturned = false;
  t.after(() => first.resolve());
  const { page, send } = await fixture(t, {
    async save(json, body) {
      saves.push(body);
      if (saves.length === 1) {
        receivedFirst.resolve();
        await first.promise;
        firstReturned = true;
        return json({ id: "draft-a" });
      }
      if (saves.length === 2) receivedSecond.resolve();
      if (saves.length === 3) receivedThird.resolve();
      return json({ id: "draft-b" });
    },
    list(json) {
      if (firstReturned) refreshed.resolve();
      return json([]);
    },
  });
  await send("Draft one");
  await receivedFirst.promise;
  await page.getByRole("button", { name: en.playground.reset, exact: true }).click();
  await send("Draft two");
  await receivedSecond.promise;
  first.resolve();
  await refreshed.promise;
  await send("Continue draft two");
  await receivedThird.promise;
  assert.deepEqual(
    saves.map((body) => body.session_id),
    [undefined, undefined, "draft-b"],
  );
  assert.deepEqual(
    JSON.parse(saves[2].transcript).map((turn) => turn.content),
    ["Draft two", "Reply: Draft two", "Continue draft two", "Reply: Continue draft two"],
  );
});

test("two completed turns in one unsaved draft create one history record", async (t) => {
  const first = wait();
  const firstReceived = wait();
  const secondReceived = wait();
  t.after(() => first.resolve());
  const saves = [];
  const { send } = await fixture(t, {
    async save(json, body) {
      saves.push(body);
      if (saves.length === 1) {
        firstReceived.resolve();
        await first.promise;
      } else secondReceived.resolve();
      return json({ id: "draft-a" });
    },
    list: (json) => json([]),
  });
  await send("Question one");
  await firstReceived.promise;
  await send("Question two");
  first.resolve();
  await secondReceived.promise;
  assert.deepEqual(
    saves.map((body) => body.session_id),
    [undefined, "draft-a"],
  );
  assert.equal(JSON.parse(saves[1].transcript).length, 4);
});

test("a slow history load cannot replace a more recently selected session", async (t) => {
  const slow = wait();
  const started = wait();
  const finished = wait();
  const latestSave = wait();
  t.after(() => slow.resolve());
  const { page, send } = await fixture(t, {
    save(json, body) {
      latestSave.resolve(body);
      return json({ id: "recent" });
    },
    list: (json) =>
      json([
        { id: "old", title: "Old saved draft" },
        { id: "recent", title: "Recent saved draft" },
      ]),
    async read(json, id) {
      const body = {
        id,
        transcript: JSON.stringify([{ role: "assistant", content: `Loaded ${id}` }]),
      };
      if (id === "old") {
        started.resolve();
        await slow.promise;
        try {
          await json(body);
        } catch {
          /* The old request may have been cancelled. */
        } finally {
          finished.resolve();
        }
      } else return json(body);
    },
  });
  await page.getByRole("button", { name: en.playground.history, exact: true }).click();
  await page.getByRole("button", { name: "Old saved draft", exact: true }).press("Enter");
  await started.promise;
  await page.getByRole("button", { name: "Recent saved draft", exact: true }).press("Enter");
  await page.getByText("Loaded recent", { exact: true }).waitFor();
  slow.resolve();
  await finished.promise;
  await send("Continue recent");
  const body = await latestSave.promise;
  assert.equal(body.session_id, "recent");
  assert.equal(JSON.parse(body.transcript)[0].content, "Loaded recent");
});

test("canceling deletion keeps the named session available to restore", async (t) => {
  const { page } = await fixture(t, {
    list: (json) => json([{ id: "saved", title: "Saved draft" }]),
    read: (json) =>
      json({
        id: "saved",
        transcript: JSON.stringify([{ role: "assistant", content: "Retained answer" }]),
      }),
  });
  let deletes = 0;
  page.on("request", (request) => {
    if (request.method() === "DELETE") deletes++;
  });
  await page.getByRole("button", { name: en.playground.history, exact: true }).click();
  await page
    .getByRole("button", { name: en.playground.deleteNamed.replace("{name}", "Saved draft") })
    .click();
  const confirm = page.getByRole("alertdialog");
  await confirm.getByRole("button", { name: en.common.cancel }).press("Enter");
  await confirm.waitFor({ state: "hidden" });
  const restore = page.getByRole("button", { name: "Saved draft", exact: true });
  if (!(await restore.isVisible()))
    await page.getByRole("button", { name: en.playground.history, exact: true }).click();
  await restore.press("Enter");
  await page.getByText("Retained answer", { exact: true }).waitFor();
  assert.equal(deletes, 0);
});
