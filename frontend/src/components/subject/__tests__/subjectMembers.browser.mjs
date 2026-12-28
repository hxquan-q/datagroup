// Run against a loopback preview with node --test.
// An administrator looks up whether a person can ask, grants all users, then removes that grant.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.SUBJECT_MEMBERS_ORIGIN);
const labels = zh.subjectWorkspace.members;
const subject = {
  id: "quality",
  name: "质量管理",
  description: "质量检验、异常与改进。",
  datasource_id: "ds1",
  datasource_name: "制造数据库",
};
const service = {
  id: "reporting",
  code: "reporting",
  name: "质量问数服务",
  description: "已发布的质量主题服务。",
  status: "PUBLISHED",
  endpoint_path: "/reporting/mcp",
  active_version_number: 1,
  tool_count: 0,
};
const longDisplayName = "质量管理部超长姓名测试用户姓名十八字";
const longLoginName = "b12-quality-assurance-long-login-name-0001";
const longUser = {
  id: "u-long",
  name: longLoginName,
  display_name: longDisplayName,
  role: "USER",
  status: "ACTIVE",
  org: "质量部",
  dept: "质量部",
};
const regularUsers = Array.from({ length: 21 }, (_, index) => ({
  id: `u-regular-${index + 1}`,
  name: `regular-user-${String(index + 1).padStart(2, "0")}`,
  display_name: `普通用户 ${index + 1}`,
  role: "USER",
  status: "ACTIVE",
  org: "质量部",
  dept: index % 2 ? "检验科" : "质量科",
}));
const users = [
  longUser,
  { id: "u1", name: "admin", display_name: "管理员", role: "ADMIN", status: "ACTIVE" },
  {
    id: "u2",
    name: "b12-employee",
    display_name: "B12 员工",
    role: "USER",
    status: "ACTIVE",
    org: "质量部",
    dept: "质量部",
  },
  ...regularUsers,
];
const groups = [
  { id: "ALL_USERS", name: "ALL_USERS", built_in: true, member_count: 2 },
  { id: "g1", name: "质量组", member_count: 2 },
  { id: "g2", name: "生产组", member_count: 3 },
];
const pageOf = (data = [], total = data.length) => ({
  data,
  total,
  page: 1,
  size: 20,
  total_pages: total ? 1 : 0,
});
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.SUBJECT_MEMBERS_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, { width = 1366, height = 768 } = {}) {
  const context = await browser.newContext({
    viewport: { width, height },
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const errors = [];
  const writes = [];
  let members = [
    {
      id: "acl-user",
      principal_type: "USER",
      principal_id: "u2",
      principal_name: "B12 员工",
      login_name: "b12-employee",
      member_count: null,
      created_by_name: "admin",
      created_at: "2026-12-26T06:32:05.430712Z",
    },
  ];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "admin-fixture");
    localStorage.setItem("locale", "zh");
  });
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const json = (data, status = 200) => route.fulfill({ status, json: data });
    if (request.method() === "POST" && url.pathname === "/v1/acls/SUBJECT/quality") {
      const body = request.postDataJSON();
      writes.push(["POST", url.pathname, body]);
      members = [
        ...members,
        {
          id: "acl-all",
          principal_type: body.principal_type,
          principal_id: body.principal_id,
          principal_name: body.principal_id,
          login_name: null,
          member_count: 2,
          created_by_name: "admin",
          created_at: "2026-12-26T06:35:00.000000Z",
        },
      ];
      return json({ id: "acl-all" });
    }
    if (
      request.method() === "DELETE" &&
      url.pathname === "/v1/acls/SUBJECT/quality/GROUP/ALL_USERS"
    ) {
      writes.push(["DELETE", url.pathname]);
      members = members.filter(
        (entry) => !(entry.principal_type === "GROUP" && entry.principal_id === "ALL_USERS"),
      );
      return json({ id: "acl-all" });
    }
    if (request.method() !== "GET") {
      writes.push([request.method(), url.pathname]);
      return json({ code: "PM001", message: "forbidden" }, 403);
    }
    if (url.pathname === "/v1/auth/me")
      return json({ id: "u1", name: "admin", display_name: "管理员", role: "ADMIN" });
    if (url.pathname === "/v1/system/config") return json({});
    if (url.pathname === "/v1/subjects/quality") return json(subject);
    if (url.pathname === "/v1/subjects/quality/published-services") return json([service]);
    if (url.pathname === "/v1/acls/SUBJECT/quality") return json(members);
    if (url.pathname === "/v1/users") {
      const keyword = (url.searchParams.get("keyword") || "").trim().toLowerCase();
      const matched = keyword
        ? users.filter((user) =>
            [user.name, user.display_name].some((text) => text.toLowerCase().includes(keyword)),
          )
        : users;
      return json(pageOf(matched));
    }
    if (url.pathname === "/v1/user-groups") return json(groups);
    if (url.pathname === "/v1/users/u2/subjects")
      return json([
        {
          subject_id: "quality",
          subject_name: subject.name,
          sources: [{ principal_type: "USER", principal_id: "u2", principal_name: "B12 员工" }],
        },
      ]);
    if (url.pathname === "/v1/assistant/capabilities")
      return json({ mcp_enabled: false, models: [] });
    return json(pageOf([]));
  });
  return {
    page,
    errors,
    writes,
    open: (path) => page.goto(new URL(path, origin).href),
  };
}

test("permission lookup and member search recover in place without stale results", async (t) => {
  const { page, open, writes, errors } = await fixture(t);
  let failed = true;
  const external = { ...longUser, id: "outside", name: "outside-user", display_name: "外部员工" };
  await page.route("**/v1/users?**", (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const keyword = new URL(route.request().url()).searchParams.get("keyword");
    if (!failed && keyword === external.name) return route.fulfill({ json: pageOf([external]) });
    if (!keyword || !failed) return route.fallback();
    return route.fulfill({ status: 503, json: {} });
  });
  await open("/subjects/quality/members");
  const list = page.getByRole("listbox");
  const person = page.locator("#member-permission-person");
  await person.click();
  await person.fill(external.name);
  const retry = list.getByRole("button", { name: zh.common.refresh });
  await retry.waitFor();
  assert.equal(await page.getByText(zh.common.noSearchResults).count(), 0);
  failed = false;
  await person.press("Enter");
  const read = page.waitForRequest(
    (r) => r.method() === "GET" && new URL(r.url()).pathname === "/v1/users/outside/subjects",
  );
  await page.route("**/v1/users/outside/subjects", (route) =>
    route.request().method() === "GET" ? route.fulfill({ json: [] }) : route.fallback(),
  );
  await list.getByRole("option", { name: /outside-user/ }).click();
  await read;
  await page.locator(".permission-query").getByText(labels.permissionCannotAsk).waitFor();
  await page
    .locator(".permission-query")
    .getByText("外部员工（outside-user）", { exact: true })
    .waitFor();
  await person.click();
  await person.fill("absent-person");
  await list.getByText(zh.common.noSearchResults).waitFor();
  assert.equal(await list.getByRole("option").count(), 0);
  await person.press("Escape");
  await page
    .locator(".permission-query")
    .getByRole("button", { name: zh.common.clear, exact: true })
    .click();
  await page.getByText(labels.permissionHint, { exact: true }).waitFor();
  assert.equal(await person.evaluate((el) => el === document.activeElement), true);
  await page.getByRole("button", { name: labels.add, exact: true }).click();
  const dialog = page.getByRole("dialog");
  const picker = dialog.getByRole("combobox");
  await picker.click();
  await list
    .getByRole("option", { name: new RegExp(labels.allUsers) })
    .first()
    .click();
  failed = true;
  await picker.fill("regular-user-01");
  await retry.waitFor();
  await list.getByText(labels.permissionSearchFailed).waitFor();
  assert.equal(await page.getByText(zh.common.noSearchResults).count(), 0);
  failed = false;
  await retry.click();
  await list.getByRole("option", { name: /regular-user-01/ }).waitFor();
  assert.equal(await picker.inputValue(), "regular-user-01");
  assert.equal(await dialog.locator('[data-slot="tags-input-item"]').innerText(), labels.allUsers);
  await picker.press("Escape");
  await dialog.getByRole("button", { name: zh.common.cancel }).click();
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});

test("failed groups can retry without hiding available people", async (t) => {
  const { page, open, writes } = await fixture(t);
  const pending = Promise.withResolvers();
  t.after(() => pending.resolve());
  let attempts = 0;
  await page.route("**/v1/user-groups**", async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    if (++attempts === 1) return route.fulfill({ status: 503, json: {} });
    await pending.promise;
    await route.fallback();
  });
  await open("/subjects/quality/members");
  await page.getByRole("button", { name: labels.add, exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByRole("combobox").click();
  const list = dialog.getByRole("listbox");
  await list.getByRole("option", { name: /regular-user-01/ }).waitFor();
  await list.getByText(zh.people.groups.loadFailed).waitFor();
  await list.getByRole("button", { name: zh.common.refresh }).click();
  await list.getByText(zh.common.loading).waitFor();
  await list.getByRole("option", { name: /regular-user-01/ }).click();
  assert.ok(
    (await dialog.locator('[data-slot="tags-input-item"]').innerText()).includes("regular-user-01"),
  );
  pending.resolve();
  await list
    .getByRole("option", { name: new RegExp(labels.allUsers) })
    .first()
    .waitFor();
  assert.deepEqual(writes, []);
  await dialog.getByRole("combobox").press("Escape");
  await dialog.getByRole("button", { name: labels.addConfirm, exact: true }).click();
  await dialog.waitFor({ state: "hidden" });
  assert.deepEqual(writes, [
    ["POST", "/v1/acls/SUBJECT/quality", { principal_type: "USER", principal_id: "u-regular-1" }],
  ]);
});

test("an administrator grants all users, removes the grant and checks who can ask", async (t) => {
  const f = await fixture(t);
  const { page } = f;

  await f.open("/subjects/quality/members");
  await page.getByText(labels.title, { exact: true }).first().waitFor();
  const workspace = page.locator(".members-workspace");
  const employeeRow = workspace.locator("tr").filter({ hasText: "B12 员工" }).first();
  await employeeRow.waitFor();
  await employeeRow.getByText("b12-employee", { exact: true }).waitFor();
  assert.deepEqual(f.writes, []);

  // Permission query: the employee is an individual grantee of this subject.
  const query = page.locator(".permission-query");
  const personPicker = query.getByRole("combobox", { name: labels.permissionPerson });
  await personPicker.click();
  const searched = page.waitForResponse(
    (response) => new URL(response.url()).searchParams.get("keyword") === "B12",
  );
  await personPicker.fill("B12");
  await searched;
  const personOption = page.getByRole("option", { name: /B12 员工/ }).first();
  await personOption.waitFor();
  await personOption.click();
  await query.getByText(labels.permissionCanAsk, { exact: true }).waitFor();
  await query.getByText(labels.permissionSourceUser, { exact: true }).waitFor();

  // Grant all users: the option list opens inside the dialog and its options are clickable.
  await page.getByRole("button", { name: labels.add, exact: true }).click();
  const dialog = page.getByRole("dialog", { name: labels.addTitle, exact: true });
  await dialog.waitFor();
  await dialog.getByRole("combobox").click();
  const allOption = page.getByRole("option", { name: new RegExp(labels.allUsers) }).first();
  await allOption.waitFor();
  const existing = page.getByRole("option", { name: /B12 员工/ });
  assert.equal(await existing.isDisabled(), true);
  assert.ok((await existing.innerText()).includes(labels.addAlready));
  await allOption.click();
  await dialog.getByText(labels.addTitle, { exact: true }).click();
  await dialog.getByRole("button", { name: labels.addConfirm, exact: true }).click();
  await dialog.waitFor({ state: "hidden" });
  const allRow = workspace.locator("tr").filter({ hasText: labels.allUsers }).first();
  await allRow.waitFor();
  await allRow.getByText(labels.memberCount.replace("{count}", "2"), { exact: true }).waitFor();
  assert.deepEqual(f.writes, [
    ["POST", "/v1/acls/SUBJECT/quality", { principal_type: "GROUP", principal_id: "ALL_USERS" }],
  ]);

  // Remove the grant again through the confirmation dialog.
  await allRow
    .getByRole("button", {
      name: labels.removeNamed.replace("{name}", labels.allUsers),
      exact: true,
    })
    .click();
  const confirmDialog = page.getByRole("alertdialog", { name: labels.removeTitle, exact: true });
  await confirmDialog.getByText(labels.removeDescriptionAll, { exact: true }).waitFor();
  await confirmDialog.getByRole("button", { name: labels.remove, exact: true }).click();
  await allRow.waitFor({ state: "detached" });
  assert.deepEqual(f.writes, [
    ["POST", "/v1/acls/SUBJECT/quality", { principal_type: "GROUP", principal_id: "ALL_USERS" }],
    ["DELETE", "/v1/acls/SUBJECT/quality/GROUP/ALL_USERS"],
  ]);
  assert.equal(
    await workspace.locator("tr").filter({ hasText: labels.allUsers }).count(),
    0,
    "the all-users grant is gone",
  );
  assert.equal(
    await workspace
      .getByRole("button", { name: labels.removeNamed.replace("{name}", "B12 员工"), exact: true })
      .count(),
    1,
  );
  assert.deepEqual(f.errors, []);
});

function dropdownGeometry(dialog) {
  return dialog.evaluate((node) => {
    const box = (element) => {
      const rect = element.getBoundingClientRect();
      return {
        top: rect.top,
        right: rect.right,
        bottom: rect.bottom,
        left: rect.left,
        width: rect.width,
        height: rect.height,
      };
    };
    const controls = node.querySelector('[role="combobox"]').getAttribute("aria-controls");
    const popper = node.ownerDocument.querySelector(
      `[role="listbox"][id="${CSS.escape(controls)}"]`,
    );
    const option = popper?.querySelector('[role="option"]');
    const optionBox = option ? box(option) : undefined;
    const hitPoint = optionBox
      ? document.elementFromPoint(
          optionBox.left + Math.min(optionBox.width, 16) / 2,
          optionBox.top + optionBox.height / 2,
        )
      : null;
    return {
      dialog: box(node),
      clientWidth: node.clientWidth,
      scrollWidth: node.scrollWidth,
      popper: popper ? box(popper) : undefined,
      option: optionBox,
      scrollTop: node.scrollTop,
      viewport: { width: window.innerWidth, height: window.innerHeight },
      hit: Boolean(option && hitPoint && option.contains(hitPoint)),
    };
  });
}

function assertDropdownFits(geometry, stage) {
  const detail = `${stage}: ${JSON.stringify(geometry)}`;
  assert.equal(geometry.scrollTop, 0, `the dialog did not scroll to reveal the option (${detail})`);
  assert.ok(
    geometry.scrollWidth <= geometry.clientWidth,
    `the dialog content overflows horizontally (${detail})`,
  );
  assert.ok(geometry.popper, `the dropdown panel is missing (${detail})`);
  assert.ok(geometry.option, `the first option is missing (${detail})`);
  assert.ok(
    geometry.popper.right <= geometry.dialog.right,
    `the dropdown panel extends past the dialog (${detail})`,
  );
  assert.ok(
    geometry.option.right <= geometry.dialog.right,
    `the first option extends past the dialog (${detail})`,
  );
  assert.ok(
    geometry.popper.right <= geometry.viewport.width,
    `the dropdown panel extends past the viewport (${detail})`,
  );
  assert.ok(
    geometry.option.right <= geometry.viewport.width,
    `the first option extends past the viewport (${detail})`,
  );
  assert.ok(
    geometry.option.top >= geometry.dialog.top &&
      geometry.option.bottom <= geometry.dialog.bottom &&
      geometry.option.left >= geometry.dialog.left &&
      geometry.option.right <= geometry.dialog.right,
    `the first option is outside the dialog (${detail})`,
  );
  assert.equal(geometry.hit, true, `the first option is not hittable (${detail})`);
}

for (const [width, height] of [
  [1366, 768],
  [1280, 800],
  [1024, 768],
  [390, 844],
]) {
  test(`the add-member dropdown stays inside the dialog at ${width}px`, async (t) => {
    const f = await fixture(t, { width, height });
    const { page } = f;

    await f.open("/subjects/quality/members");
    await page.getByText(labels.title, { exact: true }).first().waitFor();
    await page.getByRole("button", { name: labels.add, exact: true }).click();
    const dialog = page.getByRole("dialog", { name: labels.addTitle, exact: true });
    await dialog.waitFor();
    await dialog.getByRole("combobox").click();
    const firstOption = page.getByRole("option").first();
    await page
      .getByRole("option", { name: new RegExp(labels.allUsers) })
      .first()
      .waitFor();
    assert.match(await firstOption.innerText(), new RegExp(labels.allUsers));
    assertDropdownFits(await dropdownGeometry(dialog), "initial");

    const longOption = page.getByRole("option", { name: new RegExp(longDisplayName) });
    await longOption.waitFor();
    assert.equal(
      await longOption.getAttribute("title"),
      `${longDisplayName}（${longLoginName}）`,
      "the long option keeps its full label in the title attribute",
    );

    for (let index = 0; index < 4; index += 1) {
      await page.getByRole("option").nth(index).click();
    }
    const tags = dialog.locator('[data-slot="tags-input-item"]');
    await tags.nth(3).waitFor();
    assert.equal(await tags.count(), 4, "four members are selected");
    assert.equal(
      await tags.nth(3).innerText(),
      `${longDisplayName}（${longLoginName}）`,
      "the long member is selected as a tag",
    );
    assertDropdownFits(await dropdownGeometry(dialog), "after selecting four members");

    assert.deepEqual(f.writes, []);
    assert.deepEqual(f.errors, []);
  });
}
