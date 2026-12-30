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
      {
        id: "u3",
        name: "store_user03",
        display_name: "仓储员丙",
        role: "USER",
        status: "ACTIVE",
        dept: null,
        org: "一厂",
        groups: [],
      },
      {
        id: "u4",
        name: "floating_user04",
        display_name: "未分配员丁",
        role: "USER",
        status: "ACTIVE",
        dept: null,
        org: null,
        groups: [],
      },
    ],
    groups: [
      {
        id: "ALL_USERS",
        name: "ALL_USERS",
        description: null,
        member_count: 5,
        built_in: true,
      },
      { id: "g1", name: "质量组", description: "质量", member_count: 1, built_in: false },
      { id: "g2", name: "仓储组", description: "仓储", member_count: 0, built_in: false },
    ],
    members: {
      g1: [{ id: "u1", name: "b13_user01", display_name: "质量员甲" }],
    },
    acls: {
      ALL_USERS: [
        { id: "acl-all", resource_id: "s1", resource_name: "生产执行", permission: "VIEW" },
      ],
      g1: [],
      g2: [],
    },
    subjects: [
      { id: "s1", name: "生产执行", datasource_name: "制造MES", datasource_id: "ds-mes" },
      { id: "s2", name: "销售分析", datasource_name: "销售数仓", datasource_id: "ds-sales" },
      { id: "s3", name: "客户分析", datasource_name: "客户CRM", datasource_id: "ds-crm" },
      { id: "s4", name: "仓储库存", datasource_name: "华东ERP", datasource_id: "ds-east" },
      { id: "s5", name: "仓储库存", datasource_name: "华南WMS", datasource_id: "ds-south" },
    ],
  };
  const fail = new Set(options.fail ?? []);
  const writes = [];
  const batchGrantRequests = [];
  const principalAclRequests = [];
  const userQueries = [];

  function pageOf(data) {
    return { data, total: data.length, total_pages: 1, page: 1, size: 100 };
  }

  function hasText(value) {
    return typeof value === "string" && value.trim().length > 0;
  }

  function departmentTree() {
    const counts = new Map();
    for (const user of state.users) {
      const org = hasText(user.org) ? user.org : null;
      const dept = hasText(user.dept) ? user.dept : null;
      const key = JSON.stringify([org, dept]);
      const entry = counts.get(key) ?? { org, dept, user_count: 0 };
      entry.user_count += 1;
      counts.set(key, entry);
    }
    return [...counts.values()].sort((left, right) => {
      if (left.org === null && right.org !== null) return 1;
      if (left.org !== null && right.org === null) return -1;
      if (left.org !== right.org) return left.org < right.org ? -1 : 1;
      if (left.dept === null && right.dept !== null) return 1;
      if (left.dept !== null && right.dept === null) return -1;
      if (left.dept === right.dept) return 0;
      return left.dept < right.dept ? -1 : 1;
    });
  }

  function userPage(url) {
    const params = url.searchParams;
    userQueries.push(Object.fromEntries(params.entries()));
    const keyword = (params.get("keyword") ?? "").trim().toLowerCase();
    const org = params.get("org") ?? "";
    const dept = params.get("dept") ?? "";
    const unassignedOrg = params.get("unassigned_org") === "true";
    const unassignedDept = params.get("unassigned_dept") === "true";
    const filtered = state.users.filter((user) => {
      if (keyword && !`${user.name} ${user.display_name ?? ""}`.toLowerCase().includes(keyword)) {
        return false;
      }
      if (unassignedOrg && hasText(user.org)) return false;
      if (!unassignedOrg && org && user.org !== org) return false;
      if (unassignedDept && hasText(user.dept)) return false;
      if (!unassignedDept && dept && user.dept !== dept) return false;
      return true;
    });
    const page = Number(params.get("page")) || 1;
    const size = Number(params.get("size")) || 10;
    const data = filtered.slice((page - 1) * size, page * size);
    return {
      data,
      total: filtered.length,
      total_pages: Math.max(1, Math.ceil(filtered.length / size)),
      page,
      size,
    };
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
      if (pathname === "/v1/users") return json(userPage(url));
      if (pathname === "/v1/users/department-tree") return json(departmentTree());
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
        principalAclRequests.push(principalId);
        return json(state.acls[principalId] ?? []);
      }
      if (pathname === "/v1/subjects") return json(pageOf(state.subjects));
      return json(pageOf([]));
    }

    if (method === "POST" && pathname === "/v1/acls/batch") {
      const body = request.postDataJSON();
      batchGrantRequests.push(body);
      const principalId = body.principal_id;
      const list = [...(state.acls[principalId] ?? [])];
      let granted = 0;
      let revoked = 0;
      for (const subjectId of body.revoke_subject_ids ?? []) {
        const index = list.findIndex((acl) => acl.resource_id === subjectId);
        if (index >= 0) {
          list.splice(index, 1);
          revoked += 1;
        }
      }
      for (const subjectId of body.grant_subject_ids ?? []) {
        if (list.some((acl) => acl.resource_id === subjectId)) continue;
        const subject = state.subjects.find((item) => item.id === subjectId);
        list.push({
          id: `acl-${principalId}-${subjectId}`,
          resource_id: subjectId,
          resource_name: subject?.name ?? subjectId,
          permission: "VIEW",
        });
        granted += 1;
      }
      state.acls[principalId] = list;
      return json({ granted, revoked });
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

  return {
    state,
    fail,
    writes,
    batchGrantRequests,
    principalAclRequests,
    userQueries,
    handle,
  };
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
    const tabs = await page.locator("[data-section-navigation-tabs]").boundingBox();
    assert.equal(detail.x + detail.width, tabs.x + tabs.width);
    assert.equal(list.y + list.height, detail.y + detail.height);
    const columns = await page
      .locator(".people-list-panel th")
      .evaluateAll((nodes) => nodes.map((node) => node.getBoundingClientRect().width));
    if (path === "/people") {
      const tree = await page.locator(".dept-tree-panel").boundingBox();
      assert.equal(tree.x, tabs.x);
      assert.equal(tree.y, list.y);
      assert.equal(tree.y + tree.height, detail.y + detail.height);
      assert.ok(tree.width <= 240, `tree width ${tree.width}`);
      assert.ok(list.x >= tree.x + tree.width, JSON.stringify({ tree, list }));
      assert.ok(columns[0] <= list.width / 2, JSON.stringify(columns));
      assert.ok(columns[1] >= 160);
      const footer = await page.locator(".people-list-panel .data-table-footer").boundingBox();
      assert.ok(footer.height <= 44);
    } else {
      assert.equal(list.x, tabs.x);
      assert.ok(list.width >= 240 && list.width <= 300, `group list width ${list.width}`);
      assert.ok(detail.width >= list.width * 2, JSON.stringify({ list, detail }));
      assert.equal(columns.length, 2);
      assert.ok(columns[0] > columns[1], JSON.stringify(columns));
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
  const { header, sidebar, title, strip, tree, list, right, links } = await page.evaluate(
    async (path) => {
      await new Promise(requestAnimationFrame);
      const rect = (selector) => document.querySelector(selector).getBoundingClientRect().toJSON();
      const directory = path === "/people" || path === "/people/groups";
      const list = rect(directory ? ".people-list-panel" : ".people-log-shell");
      return {
        header: rect(".app-header"),
        sidebar: rect(".app-sidebar"),
        title: rect(".detail-shell h1"),
        strip: rect("[data-section-navigation-tabs]"),
        tree: path === "/people" ? rect(".dept-tree-panel") : null,
        list,
        right: directory ? rect(".people-detail") : list,
        links: Array.from(
          document.querySelectorAll("[data-section-navigation-tabs] a"),
          (link) => link.getBoundingClientRect().y,
        ),
      };
    },
    path,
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
  if (tree) {
    assert.ok(Math.abs(tree.x - strip.x) <= 1, `${path} tree x`);
    assert.ok(Math.abs(tree.y - (strip.y + strip.height + 12)) <= 1, `${path} tree y`);
    assert.ok(Math.abs(tree.x + tree.width + 16 - list.x) <= 1, `${path} list offset`);
  } else {
    assert.ok(Math.abs(list.x - strip.x) <= 1, `${path} list x`);
  }
  assert.ok(Math.abs(list.y - (strip.y + strip.height + 12)) <= 1, `${path} list y`);
  const tableGap = await page.locator("[data-catalog-content]").evaluate((body) => {
    const table = body.querySelector("table").getBoundingClientRect();
    return Math.max(
      Math.abs(table.left - body.getBoundingClientRect().left),
      Math.abs(table.width - body.clientWidth),
    );
  });
  assert.ok(tableGap <= 1, `${path} table inset or missing width: ${tableGap}px`);
  assert.equal(right.y, list.y);
  assert.ok(Math.abs(right.x + right.width - (strip.x + strip.width)) <= 1, path);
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

function grantOptionRow(dialog, subjectName) {
  return dialog.locator(".grant-option-list li").filter({ hasText: subjectName });
}

async function toggleSubjectInGrantDialog(page, subjectName) {
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await grantOptionRow(dialog, subjectName).getByRole("checkbox").click();
}

test("group grant dialog opens from the keyboard without changing the selected group", async (t) => {
  const { page, goto, backend } = await openPage(t);
  const permissions = Promise.withResolvers();
  t.after(() => permissions.resolve());
  await page.route("**/v1/acls?**", async (route) => {
    if (new URL(route.request().url()).searchParams.get("principal_id") === "g1") {
      await permissions.promise;
    }
    return route.fallback();
  });
  await goto("/people/groups");
  await page.locator(".people-list-panel tbody tr").first().waitFor();
  const row = page.getByRole("row").filter({ hasText: "质量组" });
  await row
    .getByRole("button", { name: /质量组/ })
    .first()
    .click();
  await page.locator(".people-detail-head h2", { hasText: "质量组" }).waitFor();

  const grantButton = page
    .locator(".people-detail")
    .getByRole("button", { name: "授权主题", exact: true });
  assert.equal(await grantButton.isDisabled(), true);
  permissions.resolve();
  await grantButton.and(page.locator("button:enabled")).press("Enter");
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  assert.ok((await dialog.innerText()).includes("为 质量组 授权主题"));
  await dialog.getByRole("checkbox").first().waitFor();
  assert.equal(await dialog.getByRole("checkbox").count(), backend.state.subjects.length);

  await page.keyboard.press("Escape");
  await dialog.waitFor({ state: "hidden" });
  assert.equal((await page.locator(".people-detail-head h2").innerText()).trim(), "质量组");
  assert.deepEqual(backend.batchGrantRequests, []);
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

  await page
    .locator(".people-detail")
    .getByRole("button", { name: "授权主题", exact: true })
    .click();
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
  const role = page.locator(".people-detail").getByRole("combobox", { name: "角色", exact: true });
  await role.waitFor();
  assert.equal(await role.isDisabled(), true);
  const orgSelect = page
    .locator(".people-detail")
    .getByRole("combobox", { name: "组织", exact: true });
  assert.equal(await orgSelect.isDisabled(), false);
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
  await page
    .locator(".people-detail")
    .getByRole("button", { name: "添加成员", exact: true })
    .click();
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
  await page
    .locator(".people-detail")
    .getByRole("button", { name: "添加成员", exact: true })
    .click();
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

test("grant dialog closes after one batch request and refreshes detail subjects", async (t) => {
  const { page, backend } = await openPage(t);
  await openGroups(page);
  await page
    .locator(".people-detail")
    .getByRole("button", { name: "授权主题", exact: true })
    .click();
  await toggleSubjectInGrantDialog(page, "销售分析");
  await toggleSubjectInGrantDialog(page, "客户分析");

  await waitForWrite(
    page,
    page.getByRole("dialog").getByRole("button", { name: "保存授权", exact: true }),
    "POST",
    "/v1/acls/batch",
  );

  await waitForDialogClosed(page);
  assert.equal(backend.batchGrantRequests.length, 1);
  const body = backend.batchGrantRequests[0];
  assert.equal(body.resource_type, "SUBJECT");
  assert.equal(body.principal_type, "GROUP");
  assert.equal(body.principal_id, "g1");
  assert.deepEqual([...body.grant_subject_ids].sort(), ["s2", "s3"]);
  assert.deepEqual(body.revoke_subject_ids, []);
  await page.waitForFunction(() =>
    document.querySelector(".people-detail .subject-list")?.textContent?.includes("客户分析"),
  );
});

test("grant button stays disabled until post-save ACL refetch finishes before reopening", async (t) => {
  const { page, backend } = await openPage(t);
  page.setDefaultTimeout(10000);
  backend.state.acls.g1 = [
    { id: "acl-g1-s1", resource_id: "s1", resource_name: "生产执行", permission: "VIEW" },
  ];
  await openGroups(page);
  await page.locator(".people-detail .subject-list li").first().waitFor();

  const grantButton = page
    .locator(".people-detail")
    .getByRole("button", { name: "授权主题", exact: true });
  let releaseRefetch;
  const refetchGate = new Promise((resolve) => {
    releaseRefetch = resolve;
  });
  await page.route("**/v1/acls**", async (route) => {
    const url = new URL(route.request().url());
    if (route.request().method() === "GET" && url.searchParams.get("principal_id") === "g1") {
      await refetchGate;
    }
    return route.fallback();
  });

  await grantButton.click();
  await toggleSubjectInGrantDialog(page, "客户分析");
  await waitForWrite(
    page,
    page.getByRole("dialog").getByRole("button", { name: "保存授权", exact: true }),
    "POST",
    "/v1/acls/batch",
  );
  await waitForDialogClosed(page);

  await page.waitForFunction(() => {
    const buttons = [...document.querySelectorAll(".people-detail button")];
    const button = buttons.find((item) => item.textContent?.trim() === "授权主题");
    return button?.disabled === true;
  });
  await grantButton.click({ force: true });
  assert.equal(
    await page.getByRole("dialog").count(),
    0,
    "dialog must not open from stale ACL baseline",
  );

  releaseRefetch();
  await page.waitForFunction(() => {
    const buttons = [...document.querySelectorAll(".people-detail button")];
    const button = buttons.find((item) => item.textContent?.trim() === "授权主题");
    return button && !button.disabled;
  });
  await page.waitForFunction(() =>
    document.querySelector(".people-detail .subject-list")?.textContent?.includes("客户分析"),
  );

  await grantButton.click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  const reopenedRow = grantOptionRow(dialog, "客户分析");
  await reopenedRow.waitFor();
  assert.equal(await reopenedRow.getByRole("checkbox").getAttribute("data-state"), "checked");
  assert.ok((await reopenedRow.innerText()).includes("已授权"));
  assert.ok(await dialog.getByRole("button", { name: "保存授权", exact: true }).isDisabled());
});

test("grant dialog stays open on failure", async (t) => {
  const { page } = await openPage(t, { fail: ["POST"] });
  await openGroups(page);
  await page
    .locator(".people-detail")
    .getByRole("button", { name: "授权主题", exact: true })
    .click();
  await toggleSubjectInGrantDialog(page, "客户分析");

  await waitForWrite(
    page,
    page.getByRole("dialog").getByRole("button", { name: "保存授权", exact: true }),
    "POST",
    "/v1/acls/batch",
  );

  assert.equal(await isDialogVisible(page), true, "grant dialog should stay open on failure");
  const dialog = page.getByRole("dialog");
  assert.equal(
    await grantOptionRow(dialog, "客户分析").getByRole("checkbox").getAttribute("data-state"),
    "checked",
  );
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

test("people tree filters users by org and dept with URL sync and no overflow at 1366px", async (t) => {
  const { page, goto, backend, errors } = await openPage(t, {
    viewport: { width: 1366, height: 768 },
  });
  page.setDefaultTimeout(10000);
  await goto("/people");
  const tree = page.locator(".dept-tree-panel");
  await tree.locator("button.dept-tree-child", { hasText: "质量部" }).waitFor();
  await page.locator(".people-list-panel tbody tr").first().waitFor();
  await page.locator(".people-detail-head h2").waitFor();

  const treeBox = await tree.boundingBox();
  const listBox = await page.locator(".people-list-panel").boundingBox();
  const detailBox = await page.locator(".people-detail").boundingBox();
  assert.ok(treeBox.width <= 230, `tree width ${treeBox.width}`);
  assert.ok(listBox.x >= treeBox.x + treeBox.width, JSON.stringify({ treeBox, listBox }));
  assert.ok(detailBox.width >= 280 && detailBox.x >= listBox.x + listBox.width);

  await tree.locator("button.dept-tree-child", { hasText: "质量部" }).click();
  await page.waitForURL((url) => url.searchParams.get("dept") === "质量部");
  await page.waitForFunction(() => {
    const rows = [...document.querySelectorAll(".people-list-panel tbody tr")];
    return (
      rows.length === 2 &&
      rows.some((row) => row.textContent.includes("质量员甲")) &&
      rows.some((row) => row.textContent.includes("质量员乙"))
    );
  });
  let url = new URL(page.url());
  assert.equal(url.searchParams.get("org"), "一厂");
  assert.equal(url.searchParams.get("dept"), "质量部");
  assert.ok(backend.userQueries.some((q) => q.org === "一厂" && q.dept === "质量部"));

  const orgGroupItem = (label) =>
    tree
      .locator("li")
      .filter({ has: page.locator(":scope > .dept-tree-group-row", { hasText: label }) })
      .first();

  await orgGroupItem("一厂").locator("button.dept-tree-child", { hasText: "未分配部门" }).click();
  await page.waitForURL(
    (next) =>
      next.searchParams.get("unassigned_dept") === "true" &&
      next.searchParams.get("org") === "一厂",
  );
  await page.waitForFunction(() => {
    const rows = [...document.querySelectorAll(".people-list-panel tbody tr")];
    return rows.length === 1 && rows[0].textContent.includes("仓储员丙");
  });
  url = new URL(page.url());
  assert.equal(url.searchParams.get("dept"), null);
  assert.equal(url.searchParams.get("unassigned_org"), null);
  const unassignedQuery = backend.userQueries.filter((q) => q.unassigned_dept === "true").at(-1);
  assert.equal(unassignedQuery.org, "一厂");
  assert.equal(unassignedQuery.dept, undefined);

  await orgGroupItem("未分配组织")
    .locator(":scope > .dept-tree-group-row button.dept-tree-node")
    .click();
  await page.waitForURL((next) => next.searchParams.get("unassigned_org") === "true");
  await page.waitForFunction(() => {
    const rows = [...document.querySelectorAll(".people-list-panel tbody tr")];
    return rows.length === 1 && rows[0].textContent.includes("未分配员丁");
  });

  await orgGroupItem("未分配组织")
    .locator("button.dept-tree-child", { hasText: "未分配部门" })
    .click();
  await page.waitForURL(
    (next) =>
      next.searchParams.get("unassigned_org") === "true" &&
      next.searchParams.get("unassigned_dept") === "true",
  );
  url = new URL(page.url());
  assert.equal(url.searchParams.get("org"), null);
  assert.equal(url.searchParams.get("dept"), null);
  await page.waitForFunction(() => {
    const rows = [...document.querySelectorAll(".people-list-panel tbody tr")];
    return rows.length === 1 && rows[0].textContent.includes("未分配员丁");
  });

  await tree.locator("button.dept-tree-all").click();
  await page.waitForURL((next) => next.pathname === "/people" && !next.search);
  await page.waitForFunction(
    () => document.querySelectorAll(".people-list-panel tbody tr").length === 5,
  );
  assert.equal(await tree.locator("button.dept-tree-all").getAttribute("aria-pressed"), "true");

  const overflow = await page.evaluate(() => ({
    doc: document.documentElement.scrollWidth - window.innerWidth,
    main: (document.querySelector(".app-main")?.scrollWidth ?? 0) - window.innerWidth,
  }));
  assert.ok(overflow.doc <= 0, `document horizontal overflow ${JSON.stringify(overflow)}`);
  assert.deepEqual(errors, []);
});

test("create-person dialog offers org before dept selectors with hints and submits chosen values", async (t) => {
  const { page, backend, goto, errors } = await openPage(t);
  page.setDefaultTimeout(10000);
  await goto("/people");
  await page.locator(".people-list-panel tbody tr").first().waitFor();
  await page.getByRole("button", { name: "新建人员", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();

  const orgInput = dialog.getByRole("combobox", { name: "组织", exact: true });
  const deptInput = dialog.getByRole("combobox", { name: "部门", exact: true });
  await orgInput.waitFor();
  await deptInput.waitFor();

  const orgHint = dialog.getByText("一级组织，如事业部或子公司；也可用于行级数据权限。");
  const deptHint = dialog.getByText("二级部门，如质量部、仓储部；也可用于行级数据权限。");
  await orgHint.waitFor();
  await deptHint.waitFor();
  const orgHintBox = await orgHint.boundingBox();
  const deptHintBox = await deptHint.boundingBox();
  assert.ok(orgHintBox.y < deptHintBox.y, JSON.stringify({ orgHintBox, deptHintBox }));

  await orgInput.click();
  await page.getByRole("option", { name: "一厂", exact: true }).waitFor();
  await page.getByRole("option", { name: "一厂", exact: true }).click();

  await deptInput.click();
  await page.getByRole("option", { name: "质量部", exact: true }).waitFor();
  await page.getByRole("option", { name: "质量部", exact: true }).click();

  const orgItem = dialog
    .locator('[data-slot="form-item"]')
    .filter({ hasText: "一级组织，如事业部或子公司" });
  const deptItem = dialog
    .locator('[data-slot="form-item"]')
    .filter({ hasText: "二级部门，如质量部" });
  assert.equal((await orgItem.locator("[data-selected-label]").innerText()).trim(), "一厂");
  assert.equal((await deptItem.locator("[data-selected-label]").innerText()).trim(), "质量部");

  await dialog.getByLabel("姓名").fill("选择员工");
  await dialog.getByLabel("登录名").fill("SelectUser01");
  await dialog.getByLabel("初始密码").fill("TestPass123");

  await waitForWrite(
    page,
    dialog.getByRole("button", { name: "新建", exact: true }),
    "POST",
    "/v1/users",
  );
  await waitForDialogClosed(page);

  const createWrite = backend.writes.find(
    ([method, path]) => method === "POST" && path === "/v1/users",
  );
  assert.ok(createWrite, "create user request recorded");
  assert.equal(createWrite[2].org, "一厂");
  assert.equal(createWrite[2].dept, "质量部");
  assert.deepEqual(errors, []);
});

test("group batch grant dialog shows inline multi-select with disambiguation and submits one diff", async (t) => {
  const { page, backend, errors } = await openPage(t);
  page.setDefaultTimeout(10000);
  backend.state.acls.g1 = [
    { id: "acl-g1-s1", resource_id: "s1", resource_name: "生产执行", permission: "VIEW" },
  ];
  await openGroups(page);
  await page.locator(".people-detail .subject-list li", { hasText: "生产执行" }).waitFor();
  assert.ok(
    !backend.principalAclRequests.includes("g2"),
    `list fanned out per-group ACL reads: ${JSON.stringify(backend.principalAclRequests)}`,
  );

  await page
    .locator(".people-detail")
    .getByRole("button", { name: "授权主题", exact: true })
    .click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.locator(".grant-option-list li").first().waitFor();

  assert.equal(await dialog.getByRole("combobox").count(), 0, "no dropdown trigger inside dialog");
  assert.equal(await dialog.getByRole("checkbox").count(), backend.state.subjects.length);
  await dialog.getByRole("group", { name: "主题授权列表" }).waitFor();

  const duplicateRows = dialog.locator(".grant-option-list li").filter({ hasText: "仓储库存" });
  assert.equal(await duplicateRows.count(), 2);
  const duplicateTexts = await duplicateRows.allInnerTexts();
  assert.ok(duplicateTexts.some((text) => text.includes("华东ERP")));
  assert.ok(duplicateTexts.some((text) => text.includes("华南WMS")));

  const availableCount = backend.state.subjects.length - 1;
  await dialog.getByRole("tab", { name: "未授权", exact: true }).click();
  await page.waitForFunction(
    (expected) => document.querySelectorAll(".grant-option-list li").length === expected,
    availableCount,
  );
  await dialog.getByRole("button", { name: "全选当前结果", exact: true }).click();
  await page.waitForFunction(
    (expected) =>
      document.querySelectorAll(".grant-option-list li").length === expected &&
      document.querySelectorAll('.grant-option-list [role="checkbox"][data-state="checked"]')
        .length === expected,
    availableCount,
  );
  await dialog.getByRole("button", { name: "取消当前结果勾选", exact: true }).click();
  await page.waitForFunction(
    (expected) =>
      document.querySelectorAll(".grant-option-list li").length === expected &&
      document.querySelectorAll('.grant-option-list [role="checkbox"][data-state="checked"]')
        .length === 0,
    availableCount,
  );
  await dialog.getByRole("tab", { name: "全部", exact: true }).click();
  await page.waitForFunction(
    (expected) => document.querySelectorAll(".grant-option-list li").length === expected,
    backend.state.subjects.length,
  );

  const grantedRow = grantOptionRow(dialog, "生产执行");
  assert.equal(await grantedRow.getByRole("checkbox").getAttribute("data-state"), "checked");
  await grantedRow.locator("label.grant-option").click();
  await page.waitForFunction(() => {
    const rows = [...document.querySelectorAll(".grant-option-list li")];
    const row = rows.find((item) => item.textContent?.includes("生产执行"));
    return row?.querySelector('[role="checkbox"]')?.getAttribute("data-state") === "unchecked";
  });
  await duplicateRows.nth(0).getByRole("checkbox").click();
  await duplicateRows.nth(1).getByRole("checkbox").click();

  const statusLine = dialog.locator("span[role='status']");
  await statusLine.filter({ hasText: "已选 2 个主题" }).waitFor();
  await statusLine.filter({ hasText: "新增 2，收回 1" }).waitFor();

  await dialog.getByRole("tab", { name: "已授权", exact: true }).click();
  await page.waitForFunction(() => document.querySelectorAll(".grant-option-list li").length === 1);
  assert.ok((await dialog.locator(".grant-option-list").innerText()).includes("生产执行"));
  assert.ok(
    (await dialog.locator(".grant-option-list").innerText()).includes("已授权"),
    "granted tab filters by baseline and shows the granted tag",
  );
  await dialog.getByRole("tab", { name: "全部", exact: true }).click();
  await page.waitForFunction(
    (expected) => document.querySelectorAll(".grant-option-list li").length === expected,
    backend.state.subjects.length,
  );

  const dialogBox = await dialog.boundingBox();
  const listBox = await dialog.locator(".grant-option-list").boundingBox();
  const saveButton = dialog.getByRole("button", { name: "保存授权", exact: true });
  const saveBox = await saveButton.boundingBox();
  assert.ok(
    listBox.x >= dialogBox.x &&
      listBox.x + listBox.width <= dialogBox.x + dialogBox.width &&
      listBox.y >= dialogBox.y &&
      listBox.y + listBox.height <= dialogBox.y + dialogBox.height,
    JSON.stringify({ dialogBox, listBox }),
  );
  assert.ok(saveBox.y + saveBox.height <= dialogBox.y + dialogBox.height);
  assert.ok(saveBox.y + saveBox.height <= page.viewportSize().height);

  await waitForWrite(page, saveButton, "POST", "/v1/acls/batch");
  await waitForDialogClosed(page);

  assert.equal(backend.batchGrantRequests.length, 1);
  const batch = backend.batchGrantRequests[0];
  assert.equal(batch.resource_type, "SUBJECT");
  assert.equal(batch.principal_type, "GROUP");
  assert.equal(batch.principal_id, "g1");
  assert.deepEqual([...batch.grant_subject_ids].sort(), ["s4", "s5"]);
  assert.deepEqual(batch.revoke_subject_ids, ["s1"]);
  const singleGrants = backend.writes.filter(
    ([method, path]) => method === "POST" && path.startsWith("/v1/acls/SUBJECT/"),
  );
  assert.deepEqual(singleGrants, []);

  await page.locator("[data-sonner-toast]").filter({ hasText: "授权已保存" }).waitFor();
  await page.waitForFunction(() => {
    const list = document.querySelector(".people-detail .subject-list");
    if (!list) return false;
    const items = [...list.querySelectorAll("li")];
    return (
      items.length === 2 &&
      items.every((item) => item.textContent.includes("仓储库存")) &&
      !list.textContent.includes("生产执行")
    );
  });
  assert.ok(!backend.state.acls.g1.some((acl) => acl.resource_id === "s1"));
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth - window.innerWidth,
  );
  assert.ok(overflow <= 0, `horizontal overflow ${overflow}`);
  assert.deepEqual(errors, []);
});
