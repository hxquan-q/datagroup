// Run with node --test against a loopback Vite preview.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.PEOPLE_ORIGIN);

let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.PEOPLE_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
});
after(() => browser?.close());

function createBackend(options = {}) {
  const state = {
    users: [
      {
        id: "admin-id",
        name: "admin",
        display_name: "管理员",
        role: "ADMIN",
        status: "ACTIVE",
        dept: "信息部",
        org: "集团",
        groups: [],
      },
      {
        id: "u1",
        name: "b13_user01",
        display_name: "质量员甲",
        role: "USER",
        status: "ACTIVE",
        dept: "质量部",
        org: "一厂",
        groups: [{ id: "g1", name: "质量组" }],
      },
      {
        id: "u2",
        name: "b13_user02",
        display_name: "质量员乙",
        role: "USER",
        status: "ACTIVE",
        dept: "质量部",
        org: "一厂",
        groups: [],
      },
    ],
    groups: [
      {
        id: "ALL_USERS",
        name: "ALL_USERS",
        description: null,
        member_count: 3,
        built_in: true,
      },
      { id: "g1", name: "质量组", description: "质量", member_count: 1, built_in: false },
    ],
    members: {
      g1: [{ id: "u1", name: "b13_user01", display_name: "质量员甲" }],
    },
    acls: {
      ALL_USERS: [
        { id: "acl-all", resource_id: "s1", resource_name: "生产执行", permission: "VIEW" },
      ],
      g1: [],
    },
    subjects: [
      { id: "s1", name: "生产执行" },
      { id: "s2", name: "销售分析" },
      { id: "s3", name: "客户分析" },
    ],
  };
  const fail = new Set(options.fail ?? []);
  const writes = [];

  function pageOf(data) {
    return { data, total: data.length, total_pages: 1, page: 1, size: 100 };
  }

  function logPage(url, login) {
    const page = Number(url.searchParams.get("page"));
    const size = Number(url.searchParams.get("size"));
    const keyword = url.searchParams.get("keyword") ?? "";
    const names = Array.from({ length: 22 }, (_, i) => (i ? `team_${i}` : "admin"));
    const matches = names.filter((name) => name.includes(keyword));
    const data = matches.slice((page - 1) * size, page * size).map((name) => ({
      id: name,
      created_at: "2026-01-01T08:00:00Z",
      ...(login
        ? { login_name: name, result: "SUCCESS" }
        : { target_type: "USER", target_key: name, action: "CREATE", operator_name: "operator" }),
    }));
    const total = matches.length;
    return { data, total, total_pages: Math.ceil(total / size), page, size };
  }

  async function handle(route) {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const method = request.method();
    const pathname = url.pathname;
    const json = (body, status = 200) =>
      route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });

    if (!["GET", "HEAD"].includes(method)) {
      let body = null;
      try {
        body = request.postDataJSON();
      } catch {
        body = null;
      }
      writes.push([method, pathname, body]);
      if (fail.has(method)) return json({ code: "CM001", message: "模拟失败" }, 500);
    }

    if (method === "GET" || method === "HEAD") {
      if (pathname === "/v1/auth/me") {
        return json({
          id: "admin-id",
          name: "admin",
          display_name: "管理员",
          role: "ADMIN",
          status: "ACTIVE",
        });
      }
      if (pathname === "/v1/auth/api-keys") return json([]);
      if (pathname === "/v1/system/config") return json({});
      if (pathname === "/v1/assistant/capabilities") {
        return json({ mcp_enabled: false, models: [] });
      }
      if (pathname === "/v1/login-logs") return json(logPage(url, true));
      if (pathname === "/v1/admin-audit-logs") return json(logPage(url, false));
      if (pathname === "/v1/users") return json(pageOf(state.users));
      if (pathname === "/v1/users/search") {
        const keyword = (url.searchParams.get("keyword") || "").trim().toLowerCase();
        return json(
          state.users
            .filter((user) => `${user.name} ${user.display_name}`.toLowerCase().includes(keyword))
            .map((user) => ({ id: user.id, name: user.name, display_name: user.display_name })),
        );
      }
      if (/^\/v1\/users\/[^/]+\/subjects$/.test(pathname)) return json([]);
      if (pathname === "/v1/user-groups") {
        const keyword = (url.searchParams.get("keyword") || "").trim().toLowerCase();
        return json(
          state.groups.filter((group) =>
            `${group.name} ${group.description ?? ""}`.toLowerCase().includes(keyword),
          ),
        );
      }
      const membersMatch = pathname.match(/^\/v1\/user-groups\/([^/]+)\/members$/);
      if (membersMatch) return json(state.members[decodeURIComponent(membersMatch[1])] ?? []);
      if (pathname === "/v1/acls") {
        const principalId = url.searchParams.get("principal_id") || "";
        return json(state.acls[principalId] ?? []);
      }
      if (pathname === "/v1/subjects") return json(pageOf(state.subjects));
      return json(pageOf([]));
    }

    if (method === "POST" && pathname === "/v1/users/import/preview") {
      return json({
        total: 2,
        valid: 2,
        invalid: 0,
        initial_status: "ACTIVE",
        password_change_required: true,
        notice: "导入的账号首次登录须改密",
        rows: [
          {
            row_number: 2,
            name: "imported_user_a",
            display_name: "批量甲",
            role: "USER",
            org: "",
            dept: "质量部",
            groups: [],
            errors: [],
          },
          {
            row_number: 3,
            name: "imported_user_b",
            display_name: "批量乙",
            role: "USER",
            org: "",
            dept: "生产部",
            groups: [],
            errors: [],
          },
        ],
      });
    }
    if (method === "POST" && pathname === "/v1/users/import") {
      return json({
        created: 2,
        initial_status: "ACTIVE",
        password_change_required: true,
        message: "已导入 2 个账号；导入的账号首次登录须改密。",
      });
    }
    if (method === "POST" && pathname === "/v1/users") {
      const body = request.postDataJSON();
      state.users.push({
        id: "u-new",
        name: body.name,
        display_name: body.display_name,
        role: body.role ?? "USER",
        status: "ACTIVE",
        dept: body.dept ?? null,
        org: body.org ?? null,
        groups: [],
      });
      return json({ id: "u-new" });
    }
    if (method === "POST" && pathname === "/v1/user-groups") {
      const body = request.postDataJSON();
      state.groups.push({
        id: "g-new",
        name: body.name,
        description: body.description ?? null,
        member_count: 0,
        built_in: false,
      });
      return json({ id: "g-new" });
    }
    const groupMatch = pathname.match(/^\/v1\/user-groups\/([^/]+)$/);
    if (method === "PUT" && groupMatch) {
      const group = state.groups.find((item) => item.id === decodeURIComponent(groupMatch[1]));
      const body = request.postDataJSON();
      if (group) {
        group.name = body.name ?? group.name;
        group.description = body.description ?? group.description;
      }
      return json({ id: groupMatch[1] });
    }
    if (method === "POST" && membersMatchPath(pathname)) {
      const groupId = decodeURIComponent(pathname.split("/")[3]);
      const body = request.postDataJSON();
      const added = state.users
        .filter((user) => (body.user_ids ?? []).includes(user.id))
        .map((user) => ({ id: user.id, name: user.name, display_name: user.display_name }));
      state.members[groupId] = [...(state.members[groupId] ?? []), ...added];
      return json({ id: groupId });
    }
    const grantMatch = pathname.match(/^\/v1\/acls\/SUBJECT\/([^/]+)$/);
    if (method === "POST" && grantMatch) {
      const body = request.postDataJSON();
      const subject = state.subjects.find((item) => item.id === decodeURIComponent(grantMatch[1]));
      const list = state.acls[body.principal_id] ?? [];
      list.push({
        id: `acl-${subject?.id ?? "new"}`,
        resource_id: subject?.id ?? "new",
        resource_name: subject?.name ?? "主题",
        permission: "VIEW",
      });
      state.acls[body.principal_id] = list;
      return json({ id: list.at(-1).id });
    }
    const passwordMatch = pathname.match(/^\/v1\/users\/([^/]+)\/password$/);
    if (method === "PUT" && passwordMatch)
      return json({ id: decodeURIComponent(passwordMatch[1]) });
    return json({ code: "NOT_FOUND", message: "not mocked" }, 404);
  }

  function membersMatchPath(pathname) {
    return /^\/v1\/user-groups\/[^/]+\/members$/.test(pathname);
  }

  return { state, fail, writes, handle };
}

async function openPage(t, options = {}) {
  const context = await browser.newContext({
    viewport: options.viewport ?? { width: 1366, height: 768 },
    locale: "zh-CN",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  const backend = createBackend(options);
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "people-browser-test");
    localStorage.setItem("locale", "zh");
  });
  await page.route("**/*", async (route) => {
    if (!route.request().url().includes("/v1/")) return route.continue();
    await backend.handle(route);
  });
  return {
    page,
    backend,
    errors,
    goto: (path) => page.goto(new URL(path, origin).href),
  };
}

test("a compact directory distinguishes accounts with the same display name", async (t) => {
  const { page, goto, backend } = await openPage(t, { viewport: { width: 1222, height: 768 } });
  const accounts = backend.state.users.slice(1);
  for (const user of accounts) {
    user.display_name = "质量员";
    user.name = "inspection_team_" + user.id;
  }
  await goto("/people");
  for (const user of accounts) {
    const login = page.locator(".person-login", { hasText: user.name });
    await login.waitFor();
    assert.ok(await login.evaluate((el) => el.scrollWidth <= el.clientWidth));
  }
});

test("wide people directories share the workspace and distribute column space", async (t) => {
  const { page, goto } = await openPage(t, { viewport: { width: 1847, height: 974 } });
  for (const path of ["/people", "/people/groups"]) {
    await goto(path);
    await page.locator(".people-list-panel tbody tr").first().waitFor();
    const list = await page.locator(".people-list-panel").boundingBox();
    const detail = await page.locator(".people-detail").boundingBox();
    const tabs = await page.locator(".section-tabs").boundingBox();
    assert.equal(list.x, tabs.x);
    assert.equal(detail.x + detail.width, tabs.x + tabs.width);
    assert.equal(list.y + list.height, detail.y + detail.height);
    const columns = await page
      .locator(".people-list-panel th")
      .evaluateAll((nodes) => nodes.map((node) => node.getBoundingClientRect().width));
    assert.ok(columns[0] <= list.width / 2, JSON.stringify(columns));
    if (path === "/people") {
      assert.ok(columns[1] >= 160);
      const footer = await page.locator(".people-list-panel .data-table-footer").boundingBox();
      assert.ok(footer.height <= 44);
    }
  }
});

async function peopleLayout(page, path) {
  const { width, height } = page.viewportSize();
  const directory = path === "/people" || path === "/people/groups";
  const tabs = page.locator("[data-section-navigation-tabs]");
  await tabs.locator(`a[aria-current="page"][href="${path}"]`).waitFor();
  await page
    .locator("[data-section-bounded-content] [data-catalog-content] tbody tr")
    .first()
    .waitFor();
  if (directory) await page.locator(".people-detail-head h2").waitFor();

  const box = (selector) => page.locator(selector).boundingBox();
  // Measure both panes in the same frame after Vue mounts the directory and its viewport.
  const { header, sidebar, title, strip, list, right, links } = await page.evaluate(
    async (directory) => {
      await new Promise(requestAnimationFrame);
      const rect = (selector) => document.querySelector(selector).getBoundingClientRect().toJSON();
      const list = rect(directory ? ".people-list-panel" : ".people-log-shell");
      return {
        header: rect(".app-header"),
        sidebar: rect(".app-sidebar"),
        title: rect(".detail-shell h1"),
        strip: rect("[data-section-navigation-tabs]"),
        list,
        right: directory ? rect(".people-detail") : list,
        links: Array.from(
          document.querySelectorAll("[data-section-navigation-tabs] a"),
          (link) => link.getBoundingClientRect().y,
        ),
      };
    },
    directory,
  );
  assert.deepEqual(links, Array(4).fill(links[0]), path);
  assert.equal(header.y, 0);
  assert.equal(header.height, 52);
  assert.equal(sidebar.x, 0);
  assert.equal(sidebar.width, 216);
  assert.equal(sidebar.y, header.height);
  assert.equal(strip.x, sidebar.width + 24);
  assert.equal(strip.x + strip.width, width - 24);
  assert.equal(title.x, strip.x);
  assert.equal(list.x, strip.x);
  assert.equal(list.y, strip.y + strip.height + 12);
  const tableGap = await page.locator("[data-catalog-content]").evaluate((body) => {
    const table = body.querySelector("table").getBoundingClientRect();
    return Math.max(
      Math.abs(table.left - body.getBoundingClientRect().left),
      Math.abs(table.width - body.clientWidth),
    );
  });
  assert.ok(tableGap <= 1, `${path} table inset or missing width: ${tableGap}px`);
  assert.equal(right.y, list.y);
  assert.equal(right.x + right.width, strip.x + strip.width);
  assert.equal(right.height, list.height, path);
  const bottom = list.y + list.height;
  assert.ok(bottom <= height && bottom >= height - 12, `${path} bottom: ${bottom}`);
  if (path !== "/people/groups") {
    const footer = await box(".data-table-footer");
    assert.ok(Math.abs(footer.y + footer.height - bottom) <= 1, path);
  }
  return { header, sidebar, titleY: title.y, strip, top: list.y, bottom };
}

async function exerciseLogCatalog(page, path, layout) {
  const shell = page.locator(".people-log-shell");
  const input = shell.getByRole("searchbox");
  const rows = shell.locator("tbody tr");
  const next = shell.locator(".data-table-pagination .btn-next");
  async function expectResults(q, number, first, count) {
    await rows.first().getByText(first, { exact: true }).waitFor();
    assert.equal(await rows.count(), count);
    const url = new URL(page.url());
    assert.equal(url.pathname, path);
    assert.equal(url.searchParams.get("size"), "20");
    assert.equal(url.searchParams.get("q"), q || null);
    assert.equal(url.searchParams.get("page"), number === 1 ? null : String(number));
    assert.equal(await input.inputValue(), q);
    assert.equal(await shell.locator(".ep-pager .is-active").innerText(), String(number));
  }

  await shell.getByRole("combobox", { name: "每页条数" }).press("Enter");
  await page.getByRole("option", { name: "20 条/页", exact: true }).click();
  await rows.nth(19).waitFor();
  await expectResults("", 1, "admin", 20);
  const scrolled = await shell.locator("[data-catalog-content]").evaluate((body) => {
    body.scrollTop = body.scrollHeight;
    return body.scrollTop;
  });
  assert.ok(scrolled > 0, path);
  assert.deepEqual(await peopleLayout(page, path), layout);

  await next.click();
  await expectResults("", 2, "team_20", 2);
  await input.fill("  team  ");
  await input.press("Enter");
  await expectResults("team", 1, "team_1", 20);
  await next.click();
  await expectResults("team", 2, "team_21", 1);
  assert.deepEqual(await peopleLayout(page, path), layout);

  await shell.getByRole("button", { name: "清除搜索" }).click();
  await expectResults("", 1, "admin", 20);
  await page.goBack();
  await expectResults("team", 2, "team_21", 1);
  await page.goBack();
  await expectResults("team", 1, "team_1", 20);
}

for (const viewport of [
  { width: 1848, height: 974 },
  { width: 1366, height: 768 },
]) {
  const size = `${viewport.width} × ${viewport.height}`;
  test(`people tabs retain workspace bounds and log history at ${size}`, async (t) => {
    const { page, goto, errors } = await openPage(t, { viewport });
    page.setDefaultTimeout(5000);
    await goto("/people");
    await page.locator(".person-login").first().waitFor();
    await page.evaluate(() => document.fonts.ready.then(() => undefined));
    const layout = await peopleLayout(page, "/people");
    const tabs = page.locator("[data-section-navigation-tabs]");
    for (const [name, path] of [
      ["用户组", "/people/groups"],
      ["登录日志", "/people/login-logs"],
      ["变更记录", "/people/audit-logs"],
      ["人员", "/people"],
    ]) {
      await tabs.getByRole("link", { name, exact: true }).click();
      await page.waitForURL((url) => url.pathname === path && !url.search);
      assert.deepEqual(await peopleLayout(page, path), layout, path);
      if (path.endsWith("-logs")) await exerciseLogCatalog(page, path, layout);
    }
    assert.deepEqual(errors, []);
  });
}

async function waitForWrite(page, button, method, pathPart) {
  const response = page.waitForResponse(
    (res) => res.url().includes(pathPart) && res.request().method() === method,
    { timeout: 10000 },
  );
  await button.click();
  await response;
  await page.waitForTimeout(500);
}

async function isDialogVisible(page) {
  const dialog = page.getByRole("dialog");
  return (await dialog.count()) > 0 && (await dialog.first().isVisible());
}

async function waitForDialogClosed(page) {
  const closed = await page
    .getByRole("dialog")
    .first()
    .waitFor({ state: "hidden", timeout: 5000 })
    .then(() => true)
    .catch(() => false);
  assert.equal(closed, true, "dialog should close after a successful request");
}

async function openImportDialog(t, options = {}) {
  const opened = await openPage(t, options);
  const { page, goto } = opened;
  await goto("/people");
  await page.locator(".people-list-panel tbody tr").first().waitFor({ timeout: 10000 });
  await page.getByRole("button", { name: "导入", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.locator('input[type="file"]').setInputFiles({
    name: "b14e-import.xlsx",
    mimeType: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    buffer: Buffer.from("PK-b14e-import-fixture"),
  });
  await dialog.locator(".import-summary").waitFor({ timeout: 10000 });
  return { ...opened, dialog };
}

async function openGroups(page, rowText = "质量组") {
  await page.goto(new URL("/people/groups", origin).href);
  await page.locator(".people-list-panel tbody tr").first().waitFor({ timeout: 10000 });
  if (rowText) await page.locator(".people-list-panel tbody tr", { hasText: rowText }).click();
  await page.locator(".people-detail-head h2").waitFor({ timeout: 10000 });
}

async function selectSubjectInGrantDialog(page, subjectName) {
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByRole("combobox").click();
  await page.getByRole("option", { name: subjectName, exact: true }).click();
}

test("group grants open from the keyboard without changing the selected group", async (t) => {
  const { page, goto, backend } = await openPage(t);
  backend.state.acls.g1 = backend.state.subjects.map(({ id, name }) => ({
    id: `grant-${id}`,
    resource_id: id,
    resource_name: name,
    permission: "VIEW",
  }));
  await goto("/people/groups");
  const row = page.getByRole("row").filter({ hasText: "质量组" });
  const select = row.getByRole("button", { name: /质量组/ }).first();
  const more = row.getByRole("button", { name: /可问主题/ });
  await more.waitFor();
  await select.focus();
  await page.keyboard.press("Tab");
  assert.equal(await more.evaluate((el) => el === document.activeElement), true);
  await page.keyboard.press("Enter");
  const detail = page.getByRole("dialog", { name: "可问主题" });
  for (const { name } of backend.state.subjects) {
    await detail.getByText(name, { exact: true }).waitFor();
  }
  await page.keyboard.press("Escape");
  await detail.waitFor({ state: "hidden" });
  await page.waitForFunction((el) => el === document.activeElement, await more.elementHandle());
  assert.equal(await select.getAttribute("aria-pressed"), "false");
});

test("all-users group shows 全员 in list, detail, revoke confirm and grant title", async (t) => {
  const { page, goto } = await openPage(t);
  await goto("/people/groups");
  await page.locator(".people-list-panel tbody tr").first().waitFor({ timeout: 10000 });

  const firstRow = await page.locator(".people-list-panel tbody tr").first().innerText();
  assert.ok(firstRow.includes("全员"), firstRow);
  assert.ok(!firstRow.includes("ALL_USERS"), firstRow);
  assert.equal((await page.locator(".people-detail-head h2").innerText()).trim(), "全员");

  await page.locator(".people-detail").getByRole("button", { name: "收回", exact: true }).click();
  const alert = page.getByRole("alertdialog");
  await alert.waitFor();
  assert.ok(
    (await alert.innerText()).includes("收回「全员」的「生产执行」主题授权？"),
    await alert.innerText(),
  );
  await alert.getByRole("button", { name: "取消", exact: true }).click();
  await alert.waitFor({ state: "hidden" });

  await page.locator(".people-detail").getByRole("button", { name: "授权", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  assert.ok((await dialog.innerText()).includes("为 全员 授权主题"));
});

test("self protection disables own disable and role changes", async (t) => {
  const { page, goto } = await openPage(t);
  await goto("/people");
  await page.locator(".people-list-panel tbody tr").first().waitFor({ timeout: 10000 });
  await page.locator(".people-detail-head h2").waitFor();

  const stop = page
    .locator(".people-detail-actions")
    .getByRole("button", { name: "停用", exact: true });
  assert.equal(await stop.isDisabled(), true);
  assert.equal(await stop.getAttribute("title"), "不能停用当前登录账号。");
  assert.ok(
    (await page.locator("#people-self-note").innerText()).includes(
      "当前登录账号不能修改自己的角色，也不能停用自己。",
    ),
  );

  await page.locator(".people-detail").getByRole("button", { name: "编辑", exact: true }).click();
  const role = page.locator(".people-detail [role=combobox]").first();
  await role.waitFor();
  assert.equal(await role.isDisabled(), true);
  assert.ok((await page.locator(".people-detail").innerText()).includes("不能修改自己的角色。"));
});

test("create-person dialog closes after success", async (t) => {
  const { page, backend, goto } = await openPage(t);
  await goto("/people");
  await page.locator(".people-list-panel tbody tr").first().waitFor({ timeout: 10000 });
  await page.getByRole("button", { name: "新建人员", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByLabel("姓名").fill("新建员工");
  await dialog.getByLabel("登录名").fill("NewUser01");
  await dialog.getByLabel("初始密码").fill("TestPass123");

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "新建", exact: true }),
    "POST",
    "/v1/users",
  );

  await waitForDialogClosed(page);
  assert.ok(
    backend.writes.some(([method, path]) => method === "POST" && path === "/v1/users"),
    "create user request was sent",
  );
});

test("create-person dialog stays open on failure", async (t) => {
  const { page, goto } = await openPage(t, { fail: ["POST"] });
  await goto("/people");
  await page.locator(".people-list-panel tbody tr").first().waitFor({ timeout: 10000 });
  await page.getByRole("button", { name: "新建人员", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByLabel("姓名").fill("新建员工");
  await dialog.getByLabel("登录名").fill("NewUser01");
  await dialog.getByLabel("初始密码").fill("TestPass123");

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "新建", exact: true }),
    "POST",
    "/v1/users",
  );

  assert.equal(
    await isDialogVisible(page),
    true,
    "create-person dialog should stay open on failure",
  );
});

test("create-group dialog closes after success", async (t) => {
  const { page } = await openPage(t);
  await openGroups(page, null);
  await page.getByRole("button", { name: "新建用户组", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByLabel("用户组").fill("新建质量组");

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "创建", exact: true }),
    "POST",
    "/v1/user-groups",
  );

  await waitForDialogClosed(page);
});

test("edit-group dialog closes after success", async (t) => {
  const { page } = await openPage(t);
  await openGroups(page);
  await page.locator(".people-detail").getByRole("button", { name: "编辑", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByLabel("用户组").fill("质量组改");

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "保存", exact: true }),
    "PUT",
    "/v1/user-groups/g1",
  );

  await waitForDialogClosed(page);
});

test("group dialog stays open on failure", async (t) => {
  const { page } = await openPage(t, { fail: ["POST"] });
  await openGroups(page, null);
  await page.getByRole("button", { name: "新建用户组", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByLabel("用户组").fill("新建质量组");

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "创建", exact: true }),
    "POST",
    "/v1/user-groups",
  );

  assert.equal(await isDialogVisible(page), true, "group dialog should stay open on failure");
});

test("add-members dialog closes after success", async (t) => {
  const { page } = await openPage(t);
  await openGroups(page);
  await page.locator(".people-detail").getByRole("button", { name: "添加", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByPlaceholder("搜索姓名或登录名").fill("质量员乙");
  await dialog.locator("li", { hasText: "质量员乙" }).waitFor({ timeout: 5000 });
  await dialog.locator("li", { hasText: "质量员乙" }).getByRole("checkbox").click();

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "添加", exact: true }),
    "POST",
    "/v1/user-groups/g1/members",
  );

  await waitForDialogClosed(page);
});

test("add-members dialog stays open on failure", async (t) => {
  const { page } = await openPage(t, { fail: ["POST"] });
  await openGroups(page);
  await page.locator(".people-detail").getByRole("button", { name: "添加", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByPlaceholder("搜索姓名或登录名").fill("质量员乙");
  await dialog.locator("li", { hasText: "质量员乙" }).waitFor({ timeout: 5000 });
  await dialog.locator("li", { hasText: "质量员乙" }).getByRole("checkbox").click();

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "添加", exact: true }),
    "POST",
    "/v1/user-groups/g1/members",
  );

  assert.equal(await isDialogVisible(page), true, "add-members dialog should stay open on failure");
});

test("grant dialog closes after success", async (t) => {
  const { page } = await openPage(t);
  await openGroups(page, null);
  await page.locator(".people-detail").getByRole("button", { name: "授权", exact: true }).click();
  await selectSubjectInGrantDialog(page, "销售分析");

  await waitForWrite(
    page,
    page.getByRole("dialog").getByRole("button", { name: "授权", exact: true }),
    "POST",
    "/v1/acls/SUBJECT/s2",
  );

  await waitForDialogClosed(page);
});

test("grant dialog stays open on failure", async (t) => {
  const { page } = await openPage(t, { fail: ["POST"] });
  await openGroups(page, null);
  await page.locator(".people-detail").getByRole("button", { name: "授权", exact: true }).click();
  await selectSubjectInGrantDialog(page, "客户分析");

  await waitForWrite(
    page,
    page.getByRole("dialog").getByRole("button", { name: "授权", exact: true }),
    "POST",
    "/v1/acls/SUBJECT/s3",
  );

  assert.equal(await isDialogVisible(page), true, "grant dialog should stay open on failure");
});

test("reset-password dialog closes after success", async (t) => {
  const { page, goto } = await openPage(t);
  await goto("/people");
  await page.locator(".people-list-panel tbody tr").first().waitFor({ timeout: 10000 });
  await page.locator(".people-list-panel tbody tr", { hasText: "质量员甲" }).click();
  await page.locator(".people-detail-head h2").waitFor();
  await page.locator(".people-detail-actions").getByRole("button", { name: "重置密码" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByLabel("新密码", { exact: true }).fill("NewPass123");
  await dialog.getByLabel("确认新密码", { exact: true }).fill("NewPass123");

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "重置密码", exact: true }),
    "PUT",
    "/v1/users/u1/password",
  );

  await waitForDialogClosed(page);
});

test("reset-password dialog stays open on failure", async (t) => {
  const { page, goto } = await openPage(t, { fail: ["PUT"] });
  await goto("/people");
  await page.locator(".people-list-panel tbody tr").first().waitFor({ timeout: 10000 });
  await page.locator(".people-list-panel tbody tr", { hasText: "质量员甲" }).click();
  await page.locator(".people-detail-head h2").waitFor();
  await page.locator(".people-detail-actions").getByRole("button", { name: "重置密码" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByLabel("新密码", { exact: true }).fill("NewPass123");
  await dialog.getByLabel("确认新密码", { exact: true }).fill("NewPass123");

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "重置密码", exact: true }),
    "PUT",
    "/v1/users/u1/password",
  );

  assert.equal(
    await isDialogVisible(page),
    true,
    "reset-password dialog should stay open on failure",
  );
});

test("import dialog closes after a successful import", async (t) => {
  const { page, backend, dialog } = await openImportDialog(t);
  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "确认导入", exact: true }),
    "POST",
    "/v1/users/import",
  );
  await waitForDialogClosed(page);
  await page.locator("[data-sonner-toast]").filter({ hasText: "已导入 2 个账号" }).waitFor();
  assert.ok(
    backend.writes.some(([method, path]) => method === "POST" && path === "/v1/users/import"),
    "import request was sent",
  );
});

test("import dialog stays open when the user tries to dismiss it during import", async (t) => {
  const { page, dialog } = await openImportDialog(t);
  const gate = Promise.withResolvers();
  let reached = false;
  const handler = async (route) => {
    const request = route.request();
    if (
      !reached &&
      request.method() === "POST" &&
      new URL(request.url()).pathname === "/v1/users/import"
    ) {
      reached = true;
      await gate.promise;
    }
    await route.fallback();
  };
  await page.route("**/v1/users/import", handler);
  try {
    await dialog.getByRole("button", { name: "确认导入", exact: true }).click();
    for (let i = 0; i < 100 && !reached; i += 1) await page.waitForTimeout(50);
    assert.equal(reached, true, "import request should be held while the dialog is busy");
    await page.waitForFunction(() => {
      const dialog = document.querySelector('[role="dialog"]');
      const close = [...(dialog?.querySelectorAll("button") ?? [])].find(
        (button) => button.textContent?.trim() === "关闭",
      );
      return Boolean(close?.disabled);
    });

    const closeButton = dialog.getByRole("button", { name: "关闭", exact: true });
    assert.equal(await closeButton.isDisabled(), true, "the close button is disabled while busy");
    await closeButton.click({ force: true, timeout: 1000 }).catch(() => {});
    assert.equal(await isDialogVisible(page), true, "the close button must not close the dialog");

    await page.keyboard.press("Escape");
    await page.waitForTimeout(200);
    assert.equal(await isDialogVisible(page), true, "Escape must not close the dialog");

    await page.mouse.click(6, 6);
    await page.waitForTimeout(200);
    assert.equal(await isDialogVisible(page), true, "the overlay must not close the dialog");

    const closeIcon = dialog.getByRole("button", { name: "Close", exact: true });
    assert.equal(await closeIcon.count(), 1);
    await closeIcon.click({ timeout: 1000 }).catch(() => {});
    await page.waitForTimeout(200);
    assert.equal(await isDialogVisible(page), true, "the close icon must not close the dialog");
  } finally {
    gate.resolve();
  }
  await waitForDialogClosed(page);
});

test("a mobile toast leaves the dialog close control hittable at 390px", async (t) => {
  const { page, errors } = await openPage(t, {
    viewport: { width: 390, height: 844 },
    fail: ["POST"],
  });
  await page.goto(new URL("/people", origin).href);
  const importButton = page.getByRole("button", { name: "导入", exact: true });
  await importButton.waitFor({ timeout: 10000 });
  await importButton.click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.locator('input[type="file"]').setInputFiles({
    name: "b14i-import.xlsx",
    mimeType: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    buffer: Buffer.from("PK-b14i-import-fixture"),
  });
  await page.locator("[data-sonner-toast]").first().waitFor({ timeout: 10000 });

  const closeIcon = dialog.getByRole("button", { name: "Close", exact: true });
  assert.equal(await closeIcon.count(), 1);
  const hit = await closeIcon.evaluate((element) => {
    const rect = element.getBoundingClientRect();
    const toastRect = document.querySelector("[data-sonner-toast]")?.getBoundingClientRect();
    const receives = (x, y) => {
      const top = document.elementsFromPoint(x, y)[0];
      return Boolean(top && (top === element || element.contains(top)));
    };
    return {
      center: receives(rect.left + rect.width / 2, rect.top + rect.height / 2),
      bottom: receives(rect.left + rect.width / 2, rect.bottom - 2),
      overlapsToast:
        Boolean(toastRect) &&
        toastRect.left < rect.right &&
        toastRect.right > rect.left &&
        toastRect.top < rect.bottom &&
        toastRect.bottom > rect.top,
    };
  });
  assert.equal(hit.center, true, "the close control center receives the hit at 390px");
  assert.equal(hit.bottom, true, "the close control keeps its lower hit area at 390px");
  assert.equal(hit.overlapsToast, false, "the toast stays clear of the dialog close control");
  await closeIcon.click();
  await waitForDialogClosed(page);
  assert.deepEqual(errors, []);
});
