// Run against a loopback production preview using node --test.
import assert from "node:assert/strict";
import path from "node:path";
import { mkdir } from "node:fs/promises";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.SUBJECT_DIRECTORY_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const shots = process.env.SUBJECT_DIRECTORY_SHOTS;
const baseline = Boolean(process.env.SUBJECT_DIRECTORY_BEFORE);
const inspection = {
  id: "topic-inspection",
  name: "Production inspection",
  aliases: ["First-pass quality", "FPY", "long alternate name for the quality inspection domain"],
  datasource_id: "source-a",
  datasource_name: "Manufacturing analytics",
  table_count: 8,
  description: "Inspection runs, pass rates and station-level measurements.",
  created_user_name: "Quality Engineering",
  updated_at: "2026-11-26T08:20:00Z",
};
const stock = {
  ...inspection,
  id: "topic-stock",
  name: "Supplier stock",
  aliases: ["Inventory availability"],
  table_count: 0,
  description: "Open inventory and supplier lead times.",
};
const routine = {
  ...stock,
  id: "topic-routine",
  name: "Assembly routines",
  table_count: null,
  aliases: ["Line processes"],
};
const subjects = [
  inspection,
  stock,
  routine,
  ...Array.from({ length: 9 }, (_, index) => ({
    ...inspection,
    id: `topic-${index + 4}`,
    name:
      index === 0
        ? "这是用于检查手机表格裁切的很长的主题名称与更多供应链信息"
        : `Business topic ${index + 4}`,
    table_count: index,
    aliases: index % 2 ? ["Industry alias"] : [],
  })),
];

let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.SUBJECT_DIRECTORY_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, { width = 1440, mobile = false, blank = false, fail = false } = {}) {
  const context = await browser.newContext({
    viewport: { width, height: mobile ? 844 : 900 },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(13000);
  const messages = mobile ? zh : en;
  const queries = [];
  const permissions = [];
  const writes = [];
  const errors = [];
  const removed = new Set();
  let failNext = fail;
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("locale", lang);
      localStorage.setItem("access_token", "synthetic");
    },
    mobile ? "zh" : "en",
  );
  page.on("pageerror", (error) => errors.push(error.message));

  await page.route("**/*", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const method = req.method();
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const json = (data) => route.fulfill({ json: data });
    if (!["GET", "HEAD"].includes(method)) writes.push([method, url.pathname]);
    if (url.pathname === "/v1/subjects" && method === "GET") {
      const q = url.searchParams.get("keyword") ?? "";
      const p = Number(url.searchParams.get("page")) || 1;
      const size = Number(url.searchParams.get("size")) || 10;
      queries.push({ q, p, size });
      await new Promise((resolve) => setTimeout(resolve, q ? 480 : 95));
      if (failNext) {
        failNext = false;
        return route.fulfill({ status: 503, json: {} });
      }
      const results = blank
        ? []
        : subjects.filter(
            (entry) =>
              !removed.has(entry.id) &&
              (entry.id.toLowerCase().startsWith(q.toLowerCase()) ||
                [entry.name, ...entry.aliases].some((text) =>
                  text.toLowerCase().includes(q.toLowerCase()),
                )),
          );
      return json({
        data: results.slice((p - 1) * size, p * size),
        total: results.length,
        page: p,
        size,
      });
    }
    if (url.pathname.startsWith("/v1/acls/SUBJECT/")) {
      const id = url.pathname.split("/").at(-1);
      permissions.push([method, id]);
      if (method === "HEAD") {
        await new Promise((resolve) => setTimeout(resolve, 100));
        if (id === stock.id) return route.fulfill({ status: 403, contentType: "application/json" });
        if (id === routine.id) return route.fulfill({ status: 200, contentType: "text/html" });
        return route.fulfill({ status: 200, contentType: "application/json" });
      }
      return json([]);
    }
    if (method === "DELETE" && url.pathname === "/v1/subjects/" + inspection.id) {
      removed.add(inspection.id);
      return json({ id: inspection.id });
    }
    if (url.pathname === "/v1/subjects/" + inspection.id) return json(inspection);
    if (url.pathname === "/v1/auth/me")
      return json({ id: "tester", name: "Tester", role: "ADMIN" });
    if (url.pathname === "/v1/data-sources") {
      return json({ data: [{ id: "source-a", name: "Manufacturing analytics" }], total: 1 });
    }
    if (url.pathname.endsWith("/tables") || url.pathname.endsWith("/metrics")) {
      return json({ data: [], total: 0 });
    }
    return json({});
  });

  return {
    page,
    queries,
    permissions,
    writes,
    errors,
    messages,
    forceFailure: () => {
      failNext = true;
    },
    open: (query = "") => page.goto(new URL("/subjects" + query, origin).href),
    topic: (row = inspection) => page.getByRole("link", { name: row.name, exact: true }),
    menu: (row = inspection) =>
      page.getByRole("button", {
        name: messages.subject.directory.rowActions.replace("{name}", row.name),
        exact: true,
      }),
  };
}

async function capture(page, name) {
  if (!shots) return;
  await page.locator(".ep-loading-mask:visible").first().waitFor({ state: "hidden" });
  await page.screenshot({
    path: path.join(shots, `subject-directory-${baseline ? "before" : "after"}-${name}.png`),
    animations: "disabled",
  });
}

for (const config of [{ width: 1440 }, { width: 1024 }, { width: 390, mobile: true }]) {
  test(`topic layout and native links at ${config.width}px`, async (t) => {
    const { page, open, topic, menu, messages, permissions, errors, writes } = await fixture(
      t,
      config,
    );
    await open();
    await page.getByText(inspection.name, { exact: true }).first().waitFor();
    await capture(page, String(config.width));
    if (baseline) return;
    assert.equal(await topic().getAttribute("href"), "/subjects/topic-inspection");
    assert.equal(
      await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
      true,
    );
    assert.equal(
      await page.locator("html").evaluate((el) => el.classList.contains("dark")),
      Boolean(config.mobile),
    );
    assert.deepEqual(permissions, []);
    if (config.mobile) {
      assert.equal(await page.getByRole("table").count(), 0);
      await page.getByText(messages.subject.directory.countUnknown, { exact: true }).waitFor();
      assert.ok((await menu().boundingBox()).height >= 44);
      await page.getByRole("button", { name: messages.subject.createButton }).click();
      const dialog = page.getByRole("dialog", { name: messages.subject.createTitle });
      await dialog.waitFor();
      assert.ok((await dialog.boundingBox()).width >= 330);
      await page.keyboard.press("Escape");
      await dialog.waitFor({ state: "hidden" });
    } else {
      await page
        .getByRole("columnheader", { name: messages.subject.directory.linkedTables })
        .waitFor();
      assert.equal(
        await page.getByRole("columnheader", { name: messages.common.createdBy }).count(),
        config.width >= 1440 ? 1 : 0,
      );
    }
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

if (!baseline) {
  test("server alias search and pagination persist through topic navigation", async (t) => {
    const { page, open, topic, queries, messages } = await fixture(t);
    await open("?page=500");
    await page.waitForURL((url) => url.searchParams.get("page") === "2");
    await page.getByRole("link", { name: "Business topic 12" }).waitFor();
    const pager = page.locator(".ep-pager");
    await pager.getByText("1", { exact: true }).click();
    await topic().waitFor();
    await page.goBack();
    await page.getByRole("link", { name: "Business topic 12" }).waitFor();
    const search = page.getByRole("searchbox", { name: messages.subject.searchPlaceholder });
    await search.fill("missing");
    await search.press("Enter");
    await page.getByRole("status", { name: messages.subject.directory.loading }).waitFor();
    assert.equal(await topic().count(), 0);
    await search.fill("First-pass quality");
    await search.press("Enter");
    await topic().waitFor();
    assert.deepEqual(queries.at(-1), { q: "First-pass quality", p: 1, size: 10 });
    await search.fill("unsubmitted draft");
    assert.equal(
      new URL(await topic().getAttribute("href"), origin).searchParams.get("q"),
      "First-pass quality",
    );
    await topic().click();
    await page.getByRole("heading", { name: inspection.name }).waitFor();
    await page
      .getByRole("navigation", { name: messages.common.breadcrumbs })
      .getByRole("link", { name: messages.subject.title, exact: true })
      .click();
    await topic().waitFor();
    assert.equal(await search.inputValue(), "First-pass quality");
    await search.fill("missing");
    await search.press("Enter");
    await page.getByRole("heading", { name: messages.common.noSearchResults }).waitFor();
    await page.getByRole("button", { name: messages.common.clearSearch }).last().click();
    await topic().waitFor();
    assert.equal(new URL(page.url()).search, "");
  });

  test("only server-confirmed edit access exposes actions, including in cards", async (t) => {
    const { page, open, topic, menu, messages, permissions, writes } = await fixture(t);
    await open();
    await topic().waitFor();
    await menu(stock).press("Enter");
    await page.getByText(messages.subject.directory.access.denied, { exact: true }).waitFor();
    assert.equal(await page.getByRole("menuitem", { name: messages.common.edit }).count(), 0);
    await page.keyboard.press("Escape");
    // The dropdown's exit animation delays returning focus to the menu button.
    const stockMenu = await menu(stock).elementHandle();
    assert.ok(stockMenu);
    try {
      await page.waitForFunction((el) => document.activeElement === el, stockMenu);
    } finally {
      await stockMenu.dispose();
    }
    await menu(routine).click();
    await page.getByText(messages.subject.directory.access.error, { exact: true }).waitFor();
    assert.equal(await page.getByRole("menuitem", { name: messages.common.delete }).count(), 0);
    await page.keyboard.press("Escape");
    await page.getByRole("radio", { name: messages.common.viewCards }).click();
    await topic().waitFor();
    const card = page.getByRole("article").filter({ has: topic() });
    await card.waitFor();
    await card.getByText("8 linked tables", { exact: true }).waitFor();
    await capture(page, "cards-1440");
    await menu().click();
    await page.getByRole("menuitem", { name: messages.common.edit }).click();
    const edit = page.getByRole("dialog", { name: messages.subject.editTitle });
    await edit.waitFor();
    assert.equal(await edit.getByRole("textbox").first().inputValue(), inspection.name);
    await page.keyboard.press("Escape");
    await edit.waitFor({ state: "hidden" });
    await menu().click();
    await page.getByRole("menuitem", { name: messages.permission.button }).click();
    const auth = page.getByRole("dialog", { name: messages.permission.title });
    await auth.waitFor();
    await auth.getByText(messages.permission.empty, { exact: true }).waitFor();
    assert.deepEqual(permissions.slice(0, 5), [
      ["HEAD", stock.id],
      ["HEAD", routine.id],
      ["HEAD", inspection.id],
      ["HEAD", inspection.id],
      ["GET", inspection.id],
    ]);
    await page.keyboard.press("Escape");
    await auth.waitFor({ state: "hidden" });
    await menu().click();
    await page.getByRole("menuitem", { name: messages.common.delete }).click();
    const confirm = page.getByRole("alertdialog", { name: messages.subject.directory.deleteTitle });
    await confirm.getByRole("button", { name: messages.common.cancel }).click();
    assert.deepEqual(writes, []);
    await menu().click();
    await page.getByRole("menuitem", { name: messages.common.delete }).click();
    await confirm.getByRole("button", { name: messages.common.delete }).click();
    await topic().waitFor({ state: "hidden" });
    assert.deepEqual(writes, [["DELETE", "/v1/subjects/" + inspection.id]]);
  });

  test("initial failure, stale refresh and genuine empty are distinct", async (t) => {
    const failed = await fixture(t, { fail: true });
    await failed.open();
    const labels = failed.messages.subject.directory;
    await failed.page.getByRole("heading", { name: labels.loadFailed }).waitFor();
    await failed.page.getByRole("button", { name: labels.retry }).click();
    await failed.topic().waitFor();
    failed.forceFailure();
    await failed.page
      .getByRole("button", { name: failed.messages.common.refresh, exact: true })
      .click();
    await failed.page.getByText(labels.stale, { exact: true }).waitFor();
    await failed.topic().waitFor();
    await failed.page.getByRole("button", { name: labels.retry }).click();
    await failed.page.getByText(labels.stale, { exact: true }).waitFor({ state: "hidden" });
    const empty = await fixture(t, { blank: true });
    await empty.open();
    await empty.page
      .getByRole("heading", { name: empty.messages.subject.noSubject, exact: true })
      .waitFor();
    assert.equal(
      await empty.page.getByText(empty.messages.common.noSearchResults, { exact: true }).count(),
      0,
    );
    await capture(empty.page, "empty-1440");
  });

  for (const config of [{ width: 1366 }, { width: 390, mobile: true }]) {
    test(`Escape discards only the pending creation alias at ${config.width}px`, async (t) => {
      const { page, open, menu, messages, writes, errors } = await fixture(t, config);
      const draft = {
        name: "Fixture assembly",
        description: "First pass yield",
        datasource_id: "source-a",
        aliases: ["FPY"],
      };
      const posts = [];
      let stored;
      await page.route(/\/v1\/subjects(?:\?|$)/, (route) => {
        const request = route.request();
        if (request.method() === "POST") {
          const body = request.postDataJSON();
          posts.push(body);
          stored = { ...inspection, ...body, id: "created-topic" };
          return route.fulfill({ json: { id: stored.id } });
        }
        if (request.method() === "GET" && stored) {
          return route.fulfill({ json: { data: [stored], total: 1, page: 1, size: 10 } });
        }
        return route.fallback();
      });
      await open();
      const create = page.getByRole("button", { name: messages.subject.createButton, exact: true });
      await create.click();
      const dialog = page.getByRole("dialog", { name: messages.subject.createTitle });
      const name = dialog.getByPlaceholder(messages.common.placeholder.name, { exact: true });
      const description = dialog.getByPlaceholder(messages.common.placeholder.description, {
        exact: true,
      });
      await name.fill(draft.name);
      await description.fill(draft.description);
      await dialog.getByRole("combobox").click();
      await page.getByRole("option", { name: "Manufacturing analytics" }).click();
      const add = dialog.getByRole("button", {
        name: "+ " + messages.common.addAlias,
        exact: true,
      });
      const entry = dialog.getByRole("textbox", { name: messages.common.addAlias, exact: true });
      await add.click();
      await entry.fill("FPY");
      await entry.press("Enter");
      await dialog.getByText("FPY", { exact: true }).waitFor();
      assert.equal(posts.length, 0);
      await add.click();
      await entry.fill("Scratch");
      await entry.press("Escape");
      await page.waitForFunction((el) => document.activeElement === el, await add.elementHandle());
      assert.equal(await entry.count(), 0);
      assert.equal(await name.inputValue(), draft.name);
      assert.equal(await description.inputValue(), draft.description);
      assert.equal(
        await dialog.getByText("Manufacturing analytics", { exact: true }).isVisible(),
        true,
      );
      assert.equal(await dialog.getByText("FPY", { exact: true }).isVisible(), true);
      assert.equal(await dialog.getByText("Scratch", { exact: true }).count(), 0);
      assert.equal(posts.length, 0);

      await dialog.getByRole("button", { name: messages.common.create, exact: true }).click();
      await dialog.waitFor({ state: "hidden" });
      assert.deepEqual(posts, [draft]);
      const [read] = await Promise.all([
        page.waitForResponse(
          (r) =>
            new URL(r.url()).pathname === "/v1/subjects" &&
            r.request().method() === "GET" &&
            r.ok(),
        ),
        page.reload(),
      ]);
      assert.deepEqual((await read.json()).data[0].aliases, draft.aliases);
      await menu(stored).click();
      await page.getByRole("menuitem", { name: messages.common.edit }).click();
      const edit = page.getByRole("dialog", { name: messages.subject.editTitle });
      await edit.getByText("FPY", { exact: true }).waitFor();
      await edit.getByRole("button", { name: messages.common.cancel, exact: true }).click();
      await edit.waitFor({ state: "hidden" });
      await create.click();
      await name.press("Escape");
      await dialog.waitFor({ state: "hidden" });
      assert.deepEqual(posts, [draft]);
      assert.deepEqual(writes, []);
      assert.deepEqual(errors, []);
    });
  }
}

for (const config of [{ width: 1366 }, { width: 390, mobile: true }]) {
  test(`subject data source search keeps only the latest results at ${config.width}px`, async (t) => {
    const { page, open, messages, errors, writes } = await fixture(t, config);
    const slow = Promise.withResolvers();
    t.after(() => slow.resolve());
    await page.route("**/v1/data-sources?**", async (route) => {
      assert.equal(route.request().method(), "GET");
      const term = new URL(route.request().url()).searchParams.get("keyword");
      if (term === "old") await slow.promise;
      await route.fulfill({
        json: {
          total: 1,
          total_pages: 1,
          data: [
            {
              id: term || "initial",
              name:
                term === "old"
                  ? "Old warehouse"
                  : term === "new"
                    ? "New warehouse"
                    : "Initial warehouse",
            },
          ],
        },
      });
    });
    await open();
    await page.getByRole("button", { name: messages.subject.createButton }).click();
    const dialog = page.getByRole("dialog", { name: messages.subject.createTitle });
    const picker = dialog.getByRole("combobox");
    await picker.click();
    const first = page.waitForRequest(
      (req) => new URL(req.url()).searchParams.get("keyword") === "old",
    );
    await picker.fill("old");
    const previousRequest = await first;
    const cancelled = page.waitForEvent("requestfailed", {
      predicate: (request) => request === previousRequest,
    });
    await picker.fill("new");
    const current = page.getByRole("option", { name: "New warehouse", exact: true });
    try {
      await current.waitFor();
    } finally {
      slow.resolve();
    }
    await cancelled;
    await page.evaluate(
      () => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))),
    );
    assert.equal(await picker.inputValue(), "new");
    assert.equal(await current.isVisible(), true);
    assert.equal(await page.getByRole("option", { name: "Old warehouse", exact: true }).count(), 0);
    await capture(page, "source-search-latest-" + config.width);
    await current.click();
    assert.equal(await dialog.getByText("New warehouse", { exact: true }).isVisible(), true);
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });

  test(`a single subject data source search selects its result at ${config.width}px`, async (t) => {
    const { page, open, messages, writes, errors } = await fixture(t, config);
    const terms = [];
    await page.route("**/v1/data-sources?**", (route) => {
      assert.equal(route.request().method(), "GET");
      const keyword = new URL(route.request().url()).searchParams.get("keyword");
      if (keyword) terms.push(keyword);
      const data = keyword === "ledger" ? [{ id: "ledger-id", name: "Ledger warehouse" }] : [];
      return route.fulfill({ json: { data, total: data.length, total_pages: 1 } });
    });
    await open();
    await page.getByRole("button", { name: messages.subject.createButton }).click();
    const dialog = page.getByRole("dialog", { name: messages.subject.createTitle });
    const picker = dialog.getByRole("combobox");
    await picker.click();
    await picker.fill("ledger");
    await page.getByRole("option", { name: "Ledger warehouse", exact: true }).click();
    await dialog.getByText("Ledger warehouse", { exact: true }).waitFor();
    assert.deepEqual(terms, ["ledger"]);
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

test("a failed data source lookup retries the same search without losing the topic draft", async (t) => {
  const { page, open, menu, messages, errors, writes } = await fixture(t, {
    width: 390,
    mobile: true,
  });
  let attempts = 0;
  const reads = [];
  await page.route("**/v1/data-sources?**", (route) => {
    assert.equal(route.request().method(), "GET");
    const term = new URL(route.request().url()).searchParams.get("keyword");
    reads.push(term);
    if (term === "ledger" && ++attempts <= 2) return route.fulfill({ status: 503, json: {} });
    const data = term
      ? [{ id: "ledger-id", name: "Ledger warehouse" }]
      : [{ id: "seed", name: "Initial warehouse" }];
    return route.fulfill({ json: { data, total: 1, total_pages: 1 } });
  });
  await open();
  await page.getByRole("button", { name: messages.subject.createButton }).click();
  const dialog = page.getByRole("dialog", { name: messages.subject.createTitle });
  const name = dialog.getByPlaceholder(messages.common.placeholder.name);
  await name.fill("Quarterly ledger");
  const picker = dialog.getByRole("combobox");
  await picker.click();
  await page.getByRole("option", { name: "Initial warehouse" }).waitFor();
  await picker.fill("ledger");
  const retry = page
    .getByRole("status")
    .filter({ hasText: messages.datasource.catalog.loadFailed })
    .getByRole("button", { name: messages.common.refresh, exact: true });
  await retry.waitFor();
  assert.equal(await page.getByRole("option").count(), 0);
  assert.equal(await picker.inputValue(), "ledger");
  const repeated = page.waitForResponse(
    (r) => new URL(r.url()).searchParams.get("keyword") === "ledger" && r.status() === 503,
  );
  await picker.press("Enter");
  await repeated;
  await retry.waitFor();
  await capture(page, "source-search-retry");
  await retry.click();
  await page.getByRole("option", { name: "Ledger warehouse" }).click();
  assert.equal(await name.inputValue(), "Quarterly ledger");
  assert.equal(attempts, 3);
  await dialog.getByRole("button", { name: messages.common.cancel, exact: true }).click();
  await dialog.waitFor({ state: "hidden" });
  const beforeEdit = reads.length;
  await menu().click();
  await page.getByRole("menuitem", { name: messages.common.edit }).click();
  const edit = page.getByRole("dialog", { name: messages.subject.editTitle });
  await edit.getByText(inspection.datasource_name, { exact: true }).waitFor();
  assert.equal(await edit.getByRole("combobox").isDisabled(), true);
  assert.equal(reads.length, beforeEdit);
  assert.deepEqual(reads.filter(Boolean), ["ledger", "ledger", "ledger"]);
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

for (const config of [{ width: 1366 }, { width: 390, mobile: true }]) {
  test(`directory alias editing keeps Escape local and removes the named alias at ${config.width}px`, async (t) => {
    const { page, open, menu, messages, writes, errors } = await fixture(t, config);
    await open();
    await page.getByRole("button", { name: messages.subject.createButton }).click();
    const create = page.getByRole("dialog", { name: messages.subject.createTitle });
    const add = create.getByRole("button", { name: messages.common.addAlias });
    await add.press("Enter");
    const entry = create.getByRole("textbox", { name: messages.common.addAlias, exact: true });
    await entry.fill("Uncommitted alias");
    await entry.press("Escape");
    assert.ok(await create.isVisible());
    assert.equal(await create.getByText("Uncommitted alias", { exact: true }).count(), 0);
    // Cancelling the alias editor focuses the add-alias button after the next render.
    const addAlias = await add.elementHandle();
    assert.ok(addAlias);
    try {
      await page.waitForFunction((el) => el === document.activeElement, addAlias);
    } finally {
      await addAlias.dispose();
    }
    await add.press("Enter");
    await entry.fill("Inspection");
    await entry.press("Enter");
    await create.getByText("Inspection", { exact: true }).waitFor();
    await page.keyboard.press("Escape");
    await create.waitFor({ state: "hidden" });
    await menu().click();
    await page.getByRole("menuitem", { name: messages.common.edit }).click();
    const edit = page.getByRole("dialog", { name: messages.subject.editTitle });
    await edit.waitFor();
    assert.equal(await edit.getByText("Inspection", { exact: true }).count(), 0);
    const remove = (alias) =>
      edit.getByRole("button", {
        name: messages.common.removeAlias.replace("{alias}", alias),
        exact: true,
      });
    await remove(inspection.aliases[0]).press("Space");
    assert.ok(await remove(inspection.aliases[1]).evaluate((el) => el === document.activeElement));
    await capture(page, "editing-aliases-" + config.width);
    let payload;
    await page.route("**/v1/subjects/topic-inspection", (route) => {
      if (route.request().method() !== "PUT") return route.fallback();
      payload = route.request().postDataJSON();
      return route.fulfill({ json: { id: inspection.id } });
    });
    await edit.getByRole("button", { name: messages.common.update, exact: true }).click();
    await edit.waitFor({ state: "hidden" });
    assert.deepEqual(payload.aliases, inspection.aliases.slice(1));
    assert.deepEqual(writes, []);
    assert.deepEqual(errors, []);
  });
}

test("creating a subject keeps composed aliases and retries the same draft", async (t) => {
  const { page, open, messages, errors } = await fixture(t, { mobile: true, width: 390 });
  const gate = Promise.withResolvers();
  t.after(() => gate.resolve());
  const bodies = [];
  await page.route("**/v1/data-sources?**", (route) =>
    route.fulfill({
      json: { total: 1, total_pages: 1, data: [{ id: "qa", name: "Fixture warehouse" }] },
    }),
  );
  await page.route("**/v1/subjects", async (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    bodies.push(route.request().postDataJSON());
    if (bodies.length === 1) {
      await gate.promise;
      return route.fulfill({ status: 503, json: {} });
    }
    return route.fulfill({ json: { id: "fixture-created" } });
  });
  await open();
  await page.getByRole("button", { name: messages.subject.createButton }).click();
  const dialog = page.getByRole("dialog", { name: messages.subject.createTitle });
  const name = dialog.getByPlaceholder(messages.common.placeholder.name);
  await name.fill("Fixture topic");
  await dialog.getByRole("combobox").click();
  await page.getByRole("option", { name: "Fixture warehouse" }).click();
  const add = dialog.getByRole("button", { name: messages.common.addAlias });
  await add.press("Enter");
  const entry = dialog.getByRole("textbox", { name: messages.common.addAlias, exact: true });
  await page.waitForFunction((el) => el === document.activeElement, await entry.elementHandle());
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Input.imeSetComposition", { text: "质检", selectionStart: 2, selectionEnd: 2 });
  await page.keyboard.press("Escape");
  assert.ok(await dialog.isVisible());
  assert.ok(await entry.isVisible());
  await cdp.send("Input.imeSetComposition", { text: "质检", selectionStart: 2, selectionEnd: 2 });
  await page.keyboard.press("Enter");
  assert.ok(await entry.isVisible());
  assert.deepEqual(bodies, []);
  await cdp.send("Input.insertText", { text: "质检" });
  await entry.press("Enter");
  await dialog.getByText("质检", { exact: true }).waitFor();
  const req = page.waitForRequest(
    (r) => r.method() === "POST" && new URL(r.url()).pathname === "/v1/subjects",
  );
  await name.press("Enter");
  await req;
  try {
    assert.ok(await add.isDisabled());
    assert.ok(await name.isDisabled());
    await page.keyboard.press("Escape");
    assert.ok(await dialog.isVisible());
  } finally {
    gate.resolve();
  }
  await page.waitForFunction((el) => !el.matches(":disabled"), await add.elementHandle());
  assert.equal(await name.inputValue(), "Fixture topic");
  await dialog.getByText("质检", { exact: true }).waitFor();
  await dialog.getByRole("button", { name: messages.common.create, exact: true }).click();
  await dialog.waitFor({ state: "hidden" });
  assert.equal(bodies.length, 2);
  assert.deepEqual(bodies[0], bodies[1]);
  assert.deepEqual(bodies[0].aliases, ["质检"]);
  assert.equal(bodies[0].datasource_id, "qa");
  assert.deepEqual(errors, []);
});
