// Run: node --test src/components/workbench/__tests__/workbench.browser.mjs (loopback Vite preview)
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.WORKBENCH_ORIGIN);

let browser;
before(async () => {
  browser = await chromium.launch({ args: ["--disable-dev-shm-usage"] });
});
after(() => browser?.close());

const json = (route, body, status = 200) => route.fulfill({ status, json: body });
const subjectPage = (items) => ({
  data: items,
  total: items.length,
  page: 1,
  size: 100,
  total_pages: items.length ? 1 : 0,
});

const subjects = [
  {
    id: "quality",
    name: "Quality management",
    description: "Incoming inspection and supplier quality",
  },
  { id: "production", name: "Production execution", description: "" },
];
const sessions = [
  { id: "older", title: "Older question", updated_at: "2026-12-24T08:00:00Z", mode: "chat" },
  { id: "latest", title: "Latest question", updated_at: "2026-12-26T08:00:00Z", mode: "chat" },
  { id: "untitled", title: null, updated_at: "2026-12-25T08:00:00Z", mode: "chat" },
];
const member = {
  id: "u-member",
  name: "zhoumin",
  display_name: "Zhou Min",
  role: "USER",
  password_change_required: false,
};

async function context(t, { token = "synthetic" } = {}) {
  const browserContext = await browser.newContext({
    viewport: { width: 1366, height: 768 },
    reducedMotion: "reduce",
    locale: "en-US",
  });
  t.after(() => browserContext.close());
  const page = await browserContext.newPage();
  page.setDefaultTimeout(12000);
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript((accessToken) => {
    localStorage.setItem("locale", "en");
    if (localStorage.getItem("b13b-token-seeded")) return;
    localStorage.setItem("b13b-token-seeded", "1");
    if (accessToken) localStorage.setItem("access_token", accessToken);
  }, token);
  return { page, context: browserContext, errors };
}

function watchApi(page) {
  const requests = [];
  const responses = [];
  page.on("request", (request) => {
    const url = new URL(request.url());
    if (!url.pathname.startsWith("/v1/")) return;
    requests.push({
      method: request.method(),
      path: url.pathname,
      query: url.search,
      authorization: request.headers()["authorization"] ?? "",
    });
  });
  page.on("response", (response) => {
    const url = new URL(response.url());
    if (!url.pathname.startsWith("/v1/")) return;
    responses.push({
      method: response.request().method(),
      path: url.pathname,
      status: response.status(),
    });
  });
  return { requests, responses };
}

const bearer = (entry) => entry.authorization.replace(/^Bearer\s+/i, "");

test("a regular user's home shows the member workbench and requests only the subject and session lists", async (t) => {
  const { page, errors } = await context(t, { token: "member-token" });
  const { requests, responses } = watchApi(page);
  await page.route("**/v1/**", (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const method = request.method();
    if (method === "GET" && url.pathname === "/v1/auth/me") return json(route, member);
    if (method === "GET" && url.pathname === "/v1/system/config") return json(route, {});
    if (method === "GET" && url.pathname === "/v1/subjects") {
      assert.equal(url.searchParams.get("page"), "1");
      assert.equal(url.searchParams.get("size"), "100");
      return json(route, subjectPage(subjects));
    }
    if (method === "GET" && url.pathname === "/v1/assistant/sessions") {
      assert.equal(url.searchParams.get("mode"), "chat");
      return json(route, sessions);
    }
    return json(
      route,
      { code: "TEST_UNEXPECTED", message: `Unexpected ${method} ${url.pathname}` },
      403,
    );
  });

  await page.goto(new URL("/", origin).href, { waitUntil: "domcontentloaded" });
  await page.getByRole("heading", { level: 1, name: en.workbench.title }).waitFor();
  const workbench = page.locator(".member-workbench");
  await workbench.waitFor();
  assert.equal(await page.locator(".workbench-facts").count(), 0);

  const start = workbench.getByRole("link", { name: en.workbench.member.start, exact: true });
  assert.equal(await start.getAttribute("href"), "/chat");

  const subjectLinks = workbench.locator(".member-list").first().getByRole("link");
  await subjectLinks.first().waitFor();
  assert.equal(await subjectLinks.count(), 2);
  assert.equal(await subjectLinks.nth(0).getAttribute("href"), "/subjects/quality");
  assert.match(await subjectLinks.nth(0).innerText(), /Quality management/);
  assert.match(await subjectLinks.nth(0).innerText(), /Incoming inspection and supplier quality/);
  assert.equal(await subjectLinks.nth(1).getAttribute("href"), "/subjects/production");

  const sessionLinks = workbench.locator(".member-list").nth(1).getByRole("link");
  await sessionLinks.first().waitFor();
  assert.equal(await sessionLinks.count(), 3);
  assert.match(await sessionLinks.nth(0).innerText(), /Latest question/);
  assert.equal(await sessionLinks.nth(0).getAttribute("href"), "/chat?c=latest");
  assert.match(
    await sessionLinks.nth(1).innerText(),
    new RegExp(en.workbench.member.untitledSession),
  );
  assert.equal(await sessionLinks.nth(1).getAttribute("href"), "/chat?c=untitled");
  assert.match(await sessionLinks.nth(2).innerText(), /Older question/);

  assert.deepEqual(requests.map((entry) => `${entry.method} ${entry.path}`).sort(), [
    "GET /v1/assistant/sessions",
    "GET /v1/auth/me",
    "GET /v1/subjects",
    "GET /v1/system/config",
  ]);
  assert.deepEqual(
    responses.filter((entry) => entry.status >= 400),
    [],
  );
  assert.deepEqual(errors, []);

  for (const width of [1366, 1280]) {
    await page.setViewportSize({ width, height: 768 });
    await page.waitForTimeout(100);
    const layout = await page.evaluate(() => ({
      cards: [...document.querySelectorAll(".member-card")].map((element) => {
        const box = element.getBoundingClientRect();
        return {
          x: Math.round(box.x),
          y: Math.round(box.y),
          bottom: Math.round(box.bottom),
        };
      }),
      overflowX: document.documentElement.scrollWidth - document.documentElement.clientWidth,
      mainOverflow:
        document.querySelector("main").scrollWidth - document.querySelector("main").clientWidth,
    }));
    assert.equal(layout.cards.length, 2);
    assert.equal(layout.cards[0].y, layout.cards[1].y);
    assert.ok(layout.cards[0].x < layout.cards[1].x);
    assert.ok(Math.abs(layout.cards[0].bottom - layout.cards[1].bottom) <= 1);
    assert.equal(layout.overflowX, 0);
    assert.equal(layout.mainOverflow, 0);
  }
});

test("a regular user with no subjects sees the contact-administrator hint", async (t) => {
  const { page, errors } = await context(t);
  await page.route("**/v1/**", (route) => {
    const url = new URL(route.request().url());
    if (url.pathname === "/v1/auth/me") return json(route, member);
    if (url.pathname === "/v1/system/config") return json(route, {});
    if (url.pathname === "/v1/subjects") return json(route, subjectPage([]));
    if (url.pathname === "/v1/assistant/sessions") return json(route, []);
    return json(route, { code: "TEST_UNEXPECTED", message: url.pathname }, 403);
  });

  await page.goto(new URL("/", origin).href, { waitUntil: "domcontentloaded" });
  await page.getByRole("heading", { level: 1, name: en.workbench.title }).waitFor();
  await page.getByText(en.workbench.member.subjectsEmpty, { exact: true }).waitFor();
  await page.getByText(en.workbench.member.subjectsEmptyHint, { exact: true }).waitFor();
  await page.getByText(en.workbench.member.sessionsEmpty, { exact: true }).waitFor();
  assert.equal(await page.locator(".member-row").count(), 0);
  assert.deepEqual(errors, []);
});

test("an admin can retry failed runtime data while recent releases stay available", async (t) => {
  const { page, errors } = await context(t);
  const service = { id: "qa", name: "Quality", status: "PUBLISHED", active_version_number: 1 };
  const stats = Promise.withResolvers();
  let recovered = false;
  await page.route("**/v1/**", async (route) => {
    switch (new URL(route.request().url()).pathname) {
      case "/v1/auth/me":
        return json(route, { ...member, role: "ADMIN" });
      case "/v1/system/config":
        return json(route, {});
      case "/v1/dashboard/overview":
        return json(route, {
          data_sources: { total: 1 },
          subjects: { total: 1 },
          mcp_services: { total: 1 },
        });
      case "/v1/mcp-services":
        return json(route, subjectPage([service]));
      case "/v1/mcp-services/qa/diff":
        return json(route, { has_changes: false });
      case "/v1/mcp-services/qa/snapshots":
        return json(route, [{ version_number: 1, created_at: "2026-12-24T08:00:00Z" }]);
      case "/v1/mcp-services/qa/stats":
        await stats.promise;
        return recovered
          ? json(route, { today_calls: 42, daily_trend: [] })
          : json(route, { message: "Stats unavailable" }, 503);
      default:
        return json(route, subjectPage([]));
    }
  });
  await page.goto(new URL("/", origin).href);
  const runtime = page.locator(".object-card").filter({ hasText: en.workbench.runtime.title });
  await runtime.locator('[data-slot="skeleton"]').waitFor();
  stats.resolve();
  await runtime.getByText(en.workbench.cardFailed).waitFor();
  const release = page.locator('a[href="/mcp-services/qa/version"]');
  await release.waitFor();
  recovered = true;
  await runtime.getByRole("button", { name: en.common.refresh }).click();
  await runtime.getByRole("cell", { name: "42" }).waitFor();
  assert.equal(await runtime.getByText(en.workbench.cardFailed).count(), 0);
  assert.equal(await release.isVisible(), true);
  assert.deepEqual(errors, []);
});

test("an administrator's home keeps the admin workbench", async (t) => {
  const { page, errors } = await context(t);
  await page.route("**/v1/**", (route) => {
    const url = new URL(route.request().url());
    const path = url.pathname;
    if (path === "/v1/auth/me") {
      return json(route, {
        id: "admin",
        name: "admin",
        display_name: "Administrator",
        role: "ADMIN",
        password_change_required: false,
      });
    }
    if (path === "/v1/system/config") return json(route, {});
    if (path === "/v1/dashboard/overview") {
      return json(route, {
        data_sources: { total: 1 },
        subjects: { total: 1 },
        mcp_services: { total: 1 },
      });
    }
    if (path === "/v1/data-sources") {
      return json(route, {
        data: [{ id: "ds", name: "Factory warehouse", type: "MYSQL", status: "ACTIVE" }],
        total: 1,
        total_pages: 1,
      });
    }
    if (path === "/v1/subjects") {
      return json(route, {
        data: [{ id: "quality", name: "Quality", data_source_id: "ds" }],
        total: 1,
        total_pages: 1,
      });
    }
    if (path === "/v1/subjects/quality/publish-check") {
      return json(route, { blockers: [], warnings: [] });
    }
    return json(route, { data: [], total: 0, total_pages: 0 });
  });

  await page.goto(new URL("/", origin).href, { waitUntil: "domcontentloaded" });
  await page.getByRole("heading", { level: 1, name: en.workbench.title }).waitFor();
  assert.equal(await page.locator(".workbench-facts").count(), 1);
  assert.equal(await page.locator(".member-workbench").count(), 0);
  await page.getByText(en.workbench.attention.title, { exact: true }).waitFor();
  await page.locator(".attention-panel").waitFor();
  assert.deepEqual(errors, []);
});

test("a user who must change the password is sent to the change-password page and enters the workbench after changing it", async (t) => {
  const { page, errors } = await context(t, { token: "initial-token" });
  const { requests, responses } = watchApi(page);
  const passwordPayloads = [];
  const user = (required) => ({ ...member, password_change_required: required });
  await page.route("**/v1/**", (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    const token = bearer({
      authorization: request.headers()["authorization"] ?? "",
    });
    if (request.method() === "PUT" && path === "/v1/auth/password") {
      const body = request.postDataJSON();
      passwordPayloads.push(body);
      if (body.current_password !== "initial-pass") {
        return route.fulfill({
          status: 400,
          json: { code: "AUTH011", message: "Current password is incorrect" },
        });
      }
      return json(route, { token: "rotated-token" });
    }
    if (token === "initial-token") {
      if (path === "/v1/auth/me") return json(route, user(true));
      return route.fulfill({
        status: 403,
        json: { code: "AUTH010", message: "Change your password before using this feature" },
      });
    }
    if (token === "rotated-token") {
      if (path === "/v1/auth/me") return json(route, user(false));
      if (path === "/v1/system/config") return json(route, {});
      if (path === "/v1/subjects") return json(route, subjectPage(subjects));
      if (path === "/v1/assistant/sessions") return json(route, sessions);
      return json(route, { data: [], total: 0, total_pages: 0 });
    }
    return route.fulfill({ status: 401, json: { code: "AUTH002", message: "Invalid token" } });
  });

  await page.goto(new URL("/settings/account", origin).href, { waitUntil: "domcontentloaded" });
  await page.waitForURL((url) => url.pathname === "/change-password");
  await page.getByRole("heading", { level: 1, name: en.account.changePage.title }).waitFor();
  assert.equal(await page.locator("[data-app-shell], .app-sidebar, #main-content").count(), 0);
  assert.equal(await page.getByText(en.error.systemConfigLoadFailed, { exact: true }).count(), 0);
  assert.deepEqual(
    requests.map((entry) => `${entry.method} ${entry.path}`),
    ["GET /v1/auth/me"],
  );
  assert.deepEqual(
    responses.filter((entry) => entry.status >= 400),
    [],
  );

  const current = page.getByLabel(en.account.password.current, { exact: true });
  const next = page.getByLabel(en.account.password.new, { exact: true });
  const confirm = page.getByLabel(en.account.password.confirm, { exact: true });
  const submit = page.getByRole("button", {
    name: en.account.password.submit,
    exact: true,
  });

  await current.fill("initial-pass");
  await next.fill("short");
  await confirm.fill("short");
  await submit.click();
  await page
    .getByText(en.account.password.tooShort.replace("{min}", "8"), { exact: true })
    .waitFor();
  assert.equal(passwordPayloads.length, 0);

  await current.fill("wrong-pass");
  await next.fill("new-secret-123");
  await confirm.fill("new-secret-123");
  await submit.click();
  await page.getByRole("alert").filter({ hasText: "Current password is incorrect" }).waitFor();
  assert.equal(await page.evaluate(() => localStorage.getItem("access_token")), "initial-token");
  assert.equal(new URL(page.url()).pathname, "/change-password");
  assert.equal(passwordPayloads.length, 1);
  assert.deepEqual(passwordPayloads[0], {
    current_password: "wrong-pass",
    new_password: "new-secret-123",
  });

  await current.fill("initial-pass");
  await submit.click();
  await page.waitForURL((url) => url.pathname === "/");
  await page.getByRole("heading", { level: 1, name: en.workbench.title }).waitFor();
  await page.locator(".member-row").first().waitFor();
  assert.equal(await page.evaluate(() => localStorage.getItem("access_token")), "rotated-token");
  assert.equal(new URL(page.url()).pathname, "/");
  assert.equal(passwordPayloads.length, 2);
  assert.deepEqual(passwordPayloads[1], {
    current_password: "initial-pass",
    new_password: "new-secret-123",
  });
  assert.deepEqual([...new Set(requests.map((entry) => `${entry.method} ${entry.path}`))].sort(), [
    "GET /v1/assistant/sessions",
    "GET /v1/auth/me",
    "GET /v1/subjects",
    "GET /v1/system/config",
    "PUT /v1/auth/password",
  ]);
  for (const entry of requests) {
    if (entry.path.startsWith("/v1/auth/")) continue;
    assert.equal(bearer(entry), "rotated-token");
  }
  assert.deepEqual(
    responses.filter((entry) => entry.status >= 400 && entry.path !== "/v1/auth/password"),
    [],
  );
  assert.deepEqual(errors, []);
});

test("a signed-in user who does not need a password change opening the change-password page lands on the account page", async (t) => {
  const { page, errors } = await context(t, { token: "account-token" });
  await page.route("**/v1/**", (route) => {
    const url = new URL(route.request().url());
    if (url.pathname === "/v1/auth/me") {
      return json(route, {
        id: "u2",
        name: "alice",
        display_name: "Alice Chen",
        role: "USER",
        password_change_required: false,
      });
    }
    if (url.pathname === "/v1/system/config") return json(route, {});
    if (url.pathname === "/v1/auth/api-keys") return json(route, []);
    return json(route, { data: [], total: 0, total_pages: 0 });
  });

  await page.goto(new URL("/change-password", origin).href, { waitUntil: "domcontentloaded" });
  await page.waitForURL((url) => url.pathname === "/settings/account");
  await page.getByRole("heading", { level: 2, name: en.account.info.title }).waitFor();
  assert.equal(await page.getByText(en.account.changePage.description, { exact: true }).count(), 0);
  assert.deepEqual(errors, []);
});

test("the account page shows the signed-in user and keeps the session after a password change", async (t) => {
  const { page, errors } = await context(t, { token: "account-token" });
  const passwordPayloads = [];
  await page.route("**/v1/**", (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    if (request.method() === "PUT" && path === "/v1/auth/password") {
      const body = request.postDataJSON();
      passwordPayloads.push(body);
      if (body.current_password !== "account-pass") {
        return route.fulfill({
          status: 400,
          json: { code: "AUTH011", message: "Current password is incorrect" },
        });
      }
      return json(route, { token: "rotated-account-token" });
    }
    if (path === "/v1/auth/me") {
      return json(route, {
        id: "u2",
        name: "alice",
        display_name: "Alice Chen",
        role: "USER",
        password_change_required: false,
      });
    }
    if (path === "/v1/system/config") return json(route, {});
    if (path === "/v1/auth/api-keys") return json(route, []);
    return json(route, { data: [], total: 0, total_pages: 0 });
  });

  await page.goto(new URL("/settings", origin).href, { waitUntil: "domcontentloaded" });
  await page.waitForURL((url) => url.pathname === "/settings/account");
  await page.getByRole("heading", { level: 2, name: en.account.info.title }).waitFor();
  const info = await page.locator(".info-list").innerText();
  assert.match(info, /Alice Chen/);
  assert.match(info, /alice/);
  assert.match(info, /Regular user/);

  const settingsNav = page.getByRole("navigation", {
    name: en.settings.nav.title,
    exact: true,
  });
  assert.deepEqual(
    await settingsNav
      .getByRole("link")
      .evaluateAll((nodes) => nodes.map((node) => node.textContent.trim())),
    [en.settings.nav.account, en.settings.nav.apiKeys],
  );

  const current = page.getByLabel(en.account.password.current, { exact: true });
  const next = page.getByLabel(en.account.password.new, { exact: true });
  const confirm = page.getByLabel(en.account.password.confirm, { exact: true });
  const submit = page.getByRole("button", {
    name: en.account.password.submit,
    exact: true,
  });
  await current.fill("wrong-pass");
  await next.fill("new-account-pass-123");
  await confirm.fill("new-account-pass-123");
  await submit.click();
  await page.getByRole("alert").filter({ hasText: "Current password is incorrect" }).waitFor();
  assert.equal(await page.evaluate(() => localStorage.getItem("access_token")), "account-token");
  assert.equal(new URL(page.url()).pathname, "/settings/account");

  await current.fill("account-pass");
  await submit.click();
  await page.getByText(en.account.password.success, { exact: true }).waitFor();
  await page.waitForFunction(
    () => localStorage.getItem("access_token") === "rotated-account-token",
  );
  assert.equal(new URL(page.url()).pathname, "/settings/account");
  assert.equal(await current.inputValue(), "");
  assert.equal(await next.inputValue(), "");
  assert.equal(await confirm.inputValue(), "");
  assert.equal(passwordPayloads.length, 2);
  assert.deepEqual(passwordPayloads[1], {
    current_password: "account-pass",
    new_password: "new-account-pass-123",
  });
  assert.deepEqual(errors, []);
});

test("signing out is disabled while a password change is in flight", async (t) => {
  const { page, errors } = await context(t, { token: "initial-token" });
  const pending = Promise.withResolvers();
  let reached = false;
  const user = (required) => ({ ...member, password_change_required: required });
  await page.route("**/v1/**", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    if (request.method() === "PUT" && path === "/v1/auth/password") {
      reached = true;
      await pending.promise;
      return json(route, { token: "rotated-token" });
    }
    const token = bearer({ authorization: request.headers()["authorization"] ?? "" });
    if (token === "initial-token") {
      if (path === "/v1/auth/me") return json(route, user(true));
      return route.fulfill({
        status: 403,
        json: { code: "AUTH010", message: "Change your password before using this feature" },
      });
    }
    if (token === "rotated-token") {
      if (path === "/v1/auth/me") return json(route, user(false));
      if (path === "/v1/system/config") return json(route, {});
      if (path === "/v1/subjects") return json(route, subjectPage(subjects));
      if (path === "/v1/assistant/sessions") return json(route, sessions);
      return json(route, { data: [], total: 0, total_pages: 0 });
    }
    return route.fulfill({ status: 401, json: { code: "AUTH002", message: "Invalid token" } });
  });

  await page.goto(new URL("/change-password", origin).href, { waitUntil: "domcontentloaded" });
  await page.getByRole("heading", { level: 1, name: en.account.changePage.title }).waitFor();
  const current = page.getByLabel(en.account.password.current, { exact: true });
  const next = page.getByLabel(en.account.password.new, { exact: true });
  const confirm = page.getByLabel(en.account.password.confirm, { exact: true });
  const submit = page.getByRole("button", { name: en.account.password.submit, exact: true });
  const signOut = page.getByRole("button", { name: en.auth.logout, exact: true });

  await current.fill("initial-pass");
  await next.fill("new-secret-123");
  await confirm.fill("new-secret-123");
  await submit.click();
  for (let i = 0; i < 100 && !reached; i += 1) await page.waitForTimeout(50);
  assert.equal(reached, true, "the password change request should be held in flight");
  assert.equal(
    await signOut.isDisabled(),
    true,
    "sign-out should be disabled while the password change is in flight",
  );

  pending.resolve();
  await page.waitForURL((url) => url.pathname === "/");
  await page.getByRole("heading", { level: 1, name: en.workbench.title }).waitFor();
  await page.locator(".member-row").first().waitFor();
  assert.equal(await page.evaluate(() => localStorage.getItem("access_token")), "rotated-token");
  assert.deepEqual(errors, []);
});

test("a session that ends while a password change is in flight stays signed out", async (t) => {
  const { page, errors } = await context(t, { token: "account-token" });
  const pending = Promise.withResolvers();
  let reached = false;
  await page.route("**/v1/**", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    if (request.method() === "PUT" && path === "/v1/auth/password") {
      reached = true;
      await pending.promise;
      return json(route, { token: "rotated-account-token" });
    }
    if (path === "/v1/auth/me") {
      return json(route, {
        id: "u2",
        name: "alice",
        display_name: "Alice Chen",
        role: "USER",
        password_change_required: false,
      });
    }
    if (path === "/v1/system/config") return json(route, {});
    if (path === "/v1/auth/api-keys") return json(route, []);
    return json(route, { data: [], total: 0, total_pages: 0 });
  });

  await page.goto(new URL("/settings/account", origin).href, { waitUntil: "domcontentloaded" });
  await page.getByRole("heading", { level: 2, name: en.account.info.title }).waitFor();
  const current = page.getByLabel(en.account.password.current, { exact: true });
  const next = page.getByLabel(en.account.password.new, { exact: true });
  const confirm = page.getByLabel(en.account.password.confirm, { exact: true });
  const submit = page.getByRole("button", { name: en.account.password.submit, exact: true });
  await current.fill("account-pass");
  await next.fill("new-account-pass-123");
  await confirm.fill("new-account-pass-123");
  const answered = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname === "/v1/auth/password" &&
      response.request().method() === "PUT",
  );
  await submit.click();
  for (let i = 0; i < 100 && !reached; i += 1) await page.waitForTimeout(50);
  assert.equal(reached, true, "the password change request should be held in flight");

  await page.getByRole("button", { name: en.layout.header.accountMenu }).click();
  await page.getByRole("menuitem", { name: en.auth.logout }).click();
  await page.waitForURL((url) => url.pathname === "/login");
  await page.getByRole("heading", { level: 1, name: en.auth.loginTitle }).waitFor();
  assert.equal(await page.evaluate(() => localStorage.getItem("access_token")), null);

  pending.resolve();
  await answered;
  await page.waitForTimeout(300);
  assert.equal(new URL(page.url()).pathname, "/login");
  assert.equal(await page.evaluate(() => localStorage.getItem("access_token")), null);
  assert.equal(await page.getByRole("heading", { level: 1, name: en.auth.loginTitle }).count(), 1);
  assert.deepEqual(errors, []);
});

test("a disabled account's open page returns to the login page on its next request", async (t) => {
  const { page, errors } = await context(t, { token: "member-token" });
  let disabled = false;
  await page.route("**/v1/**", (route) => {
    const url = new URL(route.request().url());
    if (disabled) {
      return route.fulfill({
        status: 401,
        json: { code: "AUTH002", message: "Account is disabled" },
      });
    }
    if (url.pathname === "/v1/auth/me") return json(route, member);
    if (url.pathname === "/v1/system/config") return json(route, {});
    if (url.pathname === "/v1/subjects") return json(route, subjectPage(subjects));
    if (url.pathname === "/v1/assistant/sessions") return json(route, sessions);
    return json(route, { data: [], total: 0, total_pages: 0 });
  });

  await page.goto(new URL("/", origin).href, { waitUntil: "domcontentloaded" });
  await page.getByRole("heading", { level: 1, name: en.workbench.title }).waitFor();
  const subjectLink = page.locator(".member-row").first();
  await subjectLink.waitFor();
  assert.equal(new URL(page.url()).pathname, "/");

  disabled = true;
  await subjectLink.click();
  await page.waitForURL((url) => url.pathname === "/login", { timeout: 10000 });
  await page.getByRole("heading", { level: 1, name: en.auth.loginTitle }).waitFor();
  assert.equal(await page.evaluate(() => localStorage.getItem("access_token")), null);
  assert.equal(await page.locator("[data-app-shell], .app-sidebar, #main-content").count(), 0);
  assert.deepEqual(errors, []);
});

test("a 403 AUTH010 failure reloads the page into the change-password page", async (t) => {
  const { page, errors } = await context(t, { token: "member-token" });
  const consoleErrors = [];
  page.on("console", (message) => {
    if (message.type() !== "error") return;
    // The rejected system config request logs its 403 resource failure before the reload.
    if (message.text().includes("Failed to load resource")) return;
    consoleErrors.push(message.text());
  });
  await page.addInitScript(() => {
    const loads = Number(sessionStorage.getItem("b14g-loads") || 0) + 1;
    sessionStorage.setItem("b14g-loads", String(loads));
  });
  let meCalls = 0;
  let configCalls = 0;
  await page.route("**/v1/**", (route) => {
    const url = new URL(route.request().url());
    if (url.pathname === "/v1/auth/me") {
      meCalls += 1;
      return json(route, { ...member, password_change_required: meCalls > 1 });
    }
    if (url.pathname === "/v1/system/config") {
      configCalls += 1;
      return json(
        route,
        { code: "AUTH010", message: "Change your password before continuing" },
        403,
      );
    }
    if (url.pathname === "/v1/subjects") return json(route, subjectPage(subjects));
    if (url.pathname === "/v1/assistant/sessions") return json(route, sessions);
    return json(route, { code: "TEST_UNEXPECTED", message: url.pathname }, 403);
  });

  await page.goto(new URL("/", origin).href, { waitUntil: "domcontentloaded" });
  await page.waitForURL((url) => url.pathname === "/change-password", { timeout: 10000 });
  await page.getByRole("heading", { level: 1, name: en.account.changePage.title }).waitFor();
  assert.equal(await page.locator("[data-app-shell]").count(), 0);
  assert.equal(await page.getByText(en.error.systemConfigLoadFailed, { exact: true }).count(), 0);
  assert.equal(meCalls, 2);
  assert.equal(configCalls, 1);
  assert.equal(await page.evaluate(() => sessionStorage.getItem("b14g-loads")), "2");
  assert.deepEqual(errors, []);
  assert.deepEqual(consoleErrors, []);
});
