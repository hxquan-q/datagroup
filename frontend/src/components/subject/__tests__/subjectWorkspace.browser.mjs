// Run against a loopback preview with node --test.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.SUBJECT_WORKSPACE_ORIGIN);
const shots = process.env.SUBJECT_WORKSPACE_SHOTS;
const beforeFix = Boolean(process.env.SUBJECT_WORKSPACE_BEFORE);
const subject = {
  id: "quality",
  name: "Quality engineering for manufacturing operations and production reporting",
  description: "Author and review the semantic definitions used for quality reporting.",
  datasource_id: "warehouse",
  datasource_name: "Manufacturing warehouse",
};
const contextQuery = "?q=engineering&page=2&size=10";
const paged = (data = []) => ({ data, total: data.length, total_pages: 1 });
let browser;

before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.SUBJECT_WORKSPACE_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, { width, locale = "en", responses = [200] }) {
  const session = await browser.newContext({
    viewport: { width, height: 844 },
    colorScheme: locale === "zh" ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => session.close());
  const page = await session.newPage();
  await page.addInitScript((language) => {
    localStorage.setItem("access_token", "synthetic");
    localStorage.setItem("locale", language);
  }, locale);
  const reads = [];
  const writes = [];
  const errors = [];
  let detail = 0;
  let released = false;
  let release;
  const held = new Promise((resolve) => {
    release = () => {
      released = true;
      resolve();
    };
  });
  t.after(release);
  page.on("pageerror", (error) => errors.push(error.message));
  page.on("console", (message) => {
    if (message.type() === "error" && !message.text().includes("Failed to load resource")) {
      errors.push(message.text());
    }
  });
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const method = request.method();
    if (!["GET", "HEAD"].includes(method)) {
      writes.push([method, url.pathname]);
      return route.abort();
    }
    const json = (data) => route.fulfill({ json: data });
    if (url.pathname === "/v1/auth/me")
      return json({ id: "tester", name: "Tester", role: "ADMIN" });
    if (url.pathname === "/v1/subjects/quality") {
      const code = responses[Math.min(detail++, responses.length - 1)];
      reads.push("detail:start");
      if (!released) await held;
      reads.push(`detail:${code}`);
      return route.fulfill({ status: code, json: code === 200 ? subject : {} });
    }
    if (url.pathname.startsWith("/v1/acls/")) {
      reads.push("acl-probe");
      return route.fulfill({ status: 403, contentType: "application/json" });
    }
    if (url.pathname.startsWith("/v1/subjects/quality/")) {
      reads.push(url.pathname.split("/").at(-1));
      return json(paged());
    }
    if (url.pathname === "/v1/mcp-services") {
      reads.push("services");
      return json(paged());
    }
    if (url.pathname === "/v1/subjects") return json(paged([subject]));
    if (url.pathname === "/v1/system/config") return json({});
    return json(paged());
  });
  return {
    page,
    reads,
    writes,
    errors,
    i18n: locale === "zh" ? zh : en,
    release,
    open: (section = "") =>
      page.goto(new URL(`/subjects/quality${section}${contextQuery}`, origin).href),
  };
}

async function capture(page, name) {
  if (!shots) return;
  await page.screenshot({
    path: path.join(shots, `subject-workspace-${beforeFix ? "before" : "after"}-${name}.png`),
    animations: "disabled",
  });
}

function noOverflow(page) {
  return page.locator("#main-content").evaluate((main) => main.scrollWidth <= main.clientWidth + 1);
}

test("modeling and settings keep one primary action with runnable validations", async (t) => {
  const { page, open, release, i18n } = await fixture(t, { width: 1366 });
  release();
  await page.route("**/v1/subjects/quality/validation-cases**", (route) =>
    route.fulfill({ json: paged([{ id: "sample", subject_id: subject.id, enabled: true }]) }),
  );
  const run = page.getByRole("button", { name: i18n.subjectWorkspace.runValidation });
  const primary = page.locator("main button.bg-primary:visible:enabled");
  async function checkPrimary(label) {
    await run.waitFor();
    await page.waitForFunction((el) => !el.disabled, await run.elementHandle());
    await page.getByRole("button", { name: label, exact: true }).waitFor();
    assert.deepEqual(
      (await primary.allTextContents()).map((text) => text.trim()),
      [label],
    );
  }
  await open("/tables");
  await page.getByText(i18n.subject.noTables, { exact: true }).waitFor();
  await checkPrimary(i18n.subject.addTable);
  await page.route("**/v1/subjects/quality/tables**", (route) =>
    route.fulfill({ json: paged([{ id: "jobs", name: "jobs", schema: "prod" }]) }),
  );
  await page.reload();
  await page.getByText("jobs", { exact: true }).first().waitFor();
  await checkPrimary(i18n.subject.addTable);
  await open("/relations");
  await checkPrimary(i18n.relation.createButton);
  await open("/settings");
  await page.getByPlaceholder(i18n.common.placeholder.name).fill("Quality draft");
  await checkPrimary(i18n.common.save);
});

for (const [width, locale, code] of [
  [1440, "en", 503],
  [1024, "en", 404],
  [390, "zh", 403],
]) {
  test(`subject route handles ${code} at ${width}px`, async (t) => {
    const f = await fixture(t, { width, locale, responses: [code, 200] });
    const nav = f.page.getByRole("navigation", { name: f.i18n.subjectWorkspace.sectionsLabel });
    const problem = f.page.locator("main").getByRole("alert");
    const destination = new URL("/subjects" + contextQuery, origin);
    const text = f.i18n.subjectWorkspace.detail;
    await f.open();
    if (beforeFix) {
      await nav.waitFor();
      await f.page.waitForTimeout(900);
      f.release();
      await f.page.waitForTimeout(350);
      assert.ok(
        f.reads.some((entry) => !entry.startsWith("detail:")),
        JSON.stringify(f.reads),
      );
      assert.equal(await nav.isVisible(), true);
      await capture(f.page, `${width}-${code}`);
      return;
    }

    await f.page.getByRole("status", { name: text.loading }).waitFor();
    await t.waitFor(() => assert.ok(f.reads.length > 0));
    assert.equal(await nav.count(), 0);
    assert.deepEqual(f.reads, ["detail:start"]);
    f.release();
    await problem.waitFor();
    await capture(f.page, `${width}-${code}`);
    assert.deepEqual(f.reads, ["detail:start", `detail:${code}`]);
    assert.equal(await nav.count(), 0);
    assert.equal(await noOverflow(f.page), true);

    if (code === 503) {
      const retry = f.page.getByRole("button", { name: text.retry });
      await retry.focus();
      await f.page.keyboard.press("Enter");
      await f.page.getByRole("heading", { name: subject.name }).waitFor();
      await nav.waitFor();
      await f.page.getByText(subject.description, { exact: true }).waitFor();
      await capture(f.page, `${width}-recovered`);
      assert.equal(f.reads.filter((entry) => entry === "detail:start").length, 2);
      assert.equal(f.reads.includes("acl-probe"), false, JSON.stringify(f.reads));
      assert.ok(
        f.reads.indexOf("detail:200") < f.reads.indexOf("services"),
        JSON.stringify(f.reads),
      );
      await f.page.waitForFunction(
        (name) =>
          document.activeElement?.tagName === "H1" &&
          document.activeElement.textContent?.trim() === name,
        subject.name,
      );
    } else {
      assert.equal(await f.page.getByRole("button", { name: text.retry }).count(), 0);
      const back = f.page.getByRole("link", { name: text.back });
      await back.focus();
      await f.page.keyboard.press("Enter");
      await f.page.waitForURL(destination.href);
      await f.page.getByRole("heading", { name: f.i18n.subject.title }).waitFor();
    }

    assert.deepEqual(f.errors, []);
    assert.deepEqual(f.writes, []);
  });
}

const memberFixture = {
  longDisplayName: "质量管理部超长姓名测试用户姓名十八字",
  longLoginName: "b14i-quality-assurance-long-login-name-0001",
  longDeptDisplayName: "B14i 长部门用户",
  longDeptOrg: "质量管理部供应链质量管理与检验检测中心",
  longDeptDept: "质量检验与试验检测管理科",
  longGroupName: "质量管理与生产制造全流程数据治理联合巡检专项用户组",
};

async function membersFixture(t, width = 390) {
  const session = await browser.newContext({
    viewport: { width, height: 844 },
    locale: "zh-CN",
    reducedMotion: "reduce",
  });
  t.after(() => session.close());
  const page = await session.newPage();
  page.setDefaultTimeout(12000);
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "synthetic");
    localStorage.setItem("locale", "zh");
  });
  const errors = [];
  const writes = [];
  page.on("pageerror", (error) => errors.push(error.message));
  const longUser = {
    id: "u-long",
    name: memberFixture.longLoginName,
    display_name: memberFixture.longDisplayName,
    role: "USER",
    status: "ACTIVE",
    org: "质量部",
    dept: "质量部",
  };
  const longDeptUser = {
    id: "u-long-dept",
    name: "b14i-long-dept-user",
    display_name: memberFixture.longDeptDisplayName,
    role: "USER",
    status: "ACTIVE",
    org: memberFixture.longDeptOrg,
    dept: memberFixture.longDeptDept,
  };
  const users = [
    longUser,
    longDeptUser,
    ...Array.from({ length: 6 }, (_, index) => ({
      id: `u-${index + 1}`,
      name: `b14i-user-${index + 1}`,
      display_name: `成员用户 ${index + 1}`,
      role: "USER",
      status: "ACTIVE",
      org: "质量部",
      dept: "质量科",
    })),
  ];
  const groups = [
    { id: "ALL_USERS", name: "ALL_USERS", built_in: true, member_count: 4 },
    { id: "g-long", name: memberFixture.longGroupName, member_count: 3 },
  ];
  const pageOf = (data) => ({ data, total: data.length, page: 1, size: 100, total_pages: 1 });
  await page.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    if (request.method() !== "GET") {
      writes.push([request.method(), url.pathname]);
      return route.fulfill({ status: 403, json: { code: "PM001", message: "forbidden" } });
    }
    const json = (data) => route.fulfill({ json: data });
    if (url.pathname === "/v1/auth/me")
      return json({ id: "admin", name: "admin", display_name: "管理员", role: "ADMIN" });
    if (url.pathname === "/v1/system/config") return json({});
    if (url.pathname === "/v1/subjects/quality") return json(subject);
    if (url.pathname === "/v1/subjects/quality/published-services")
      return json([{ id: "svc", name: "质量问数服务" }]);
    if (url.pathname === "/v1/acls/SUBJECT/quality")
      return json([
        {
          id: "acl-long-dept",
          principal_type: "USER",
          principal_id: longDeptUser.id,
          principal_name: longDeptUser.display_name,
          login_name: longDeptUser.name,
          created_by_name: "admin",
          created_at: "2026-12-26T06:00:00Z",
        },
      ]);
    if (url.pathname === "/v1/users") {
      const keyword = (url.searchParams.get("keyword") || "").trim().toLowerCase();
      if (keyword === "outside-directory") {
        return json(
          pageOf([{ ...longUser, id: "outside", name: keyword, display_name: "远程用户" }]),
        );
      }
      const matched = keyword
        ? users.filter((user) =>
            [user.name, user.display_name].some((text) => text.toLowerCase().includes(keyword)),
          )
        : users;
      return json(pageOf(matched));
    }
    if (url.pathname === "/v1/user-groups") return json(groups);
    if (url.pathname === "/v1/assistant/capabilities")
      return json({ mcp_enabled: false, models: [] });
    return json(pageOf([]));
  });
  return { page, errors, writes };
}

test("the first remote selection keeps its label outside the default directory", async (t) => {
  const labels = zh.subjectWorkspace.members;
  const { page, errors, writes } = await membersFixture(t);
  await page.goto(new URL("/subjects/quality/members", origin).href);
  await page.getByRole("button", { name: labels.add, exact: true }).click();
  const dialog = page.getByRole("dialog");
  const picker = dialog.getByRole("combobox");
  await picker.click();
  await picker.fill("outside-directory");
  await page.getByRole("option", { name: /远程用户/ }).click();
  await page
    .getByRole("option", { name: new RegExp(labels.allUsers) })
    .first()
    .waitFor();
  assert.equal(await picker.inputValue(), "");
  assert.equal(
    await dialog.locator('[data-slot="tags-input-item"]').innerText(),
    "远程用户（outside-directory）",
  );
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});

async function memberOptionGeometry(option, description) {
  const name = option.getByText(memberFixture.longDeptDisplayName, { exact: false });
  const meta = option.getByText(description, { exact: true });
  const [rowBox, nameBox, metaBox] = await Promise.all([
    option.boundingBox(),
    name.boundingBox(),
    meta.boundingBox(),
  ]);
  assert.ok(rowBox && nameBox && metaBox);
  return {
    nameWidth: nameBox.width,
    metaRight: metaBox.x + metaBox.width,
    optionRight: rowBox.x + rowBox.width,
  };
}

test("the members page keeps long names and departments readable at 390px", async (t) => {
  const labels = zh.subjectWorkspace.members;
  const { page, errors, writes } = await membersFixture(t);
  await page.goto(new URL("/subjects/quality/members", origin).href);
  await page.locator(".members-workspace").waitFor();

  const picker = page.getByRole("combobox", { name: labels.permissionPerson });
  await picker.click();
  await picker.fill("b14i");
  const listbox = page.getByRole("listbox");
  const deptOption = listbox.getByRole("option", {
    name: new RegExp(memberFixture.longDeptDisplayName),
  });
  await deptOption.waitFor();
  const controls = await picker.getAttribute("aria-controls");
  assert.ok(controls);
  assert.equal(await listbox.getAttribute("id"), controls);
  assert.equal(
    await page.evaluate(() => document.documentElement.scrollWidth <= 390),
    true,
    "the permission dropdown fits the 390px viewport",
  );
  const popper = await listbox.boundingBox();
  assert.ok(popper && popper.x >= 0 && popper.x + popper.width <= 390);
  const queryGeometry = await memberOptionGeometry(
    deptOption,
    `${memberFixture.longDeptOrg} / ${memberFixture.longDeptDept}`,
  );
  assert.ok(
    queryGeometry.nameWidth >= 48,
    `the long department leaves room for the name: ${queryGeometry.nameWidth}`,
  );
  assert.ok(
    queryGeometry.metaRight <= queryGeometry.optionRight + 1,
    "the long department stays inside its option",
  );

  await page.locator(".members-workspace").getByText(labels.title, { exact: true }).first().click();
  await listbox.waitFor({ state: "hidden" });

  await page.getByRole("button", { name: labels.add, exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog.getByRole("combobox").click();
  const addDeptOption = page
    .getByRole("option", { name: new RegExp(memberFixture.longDeptDisplayName) })
    .first();
  await addDeptOption.waitFor();
  const addGeometry = await memberOptionGeometry(addDeptOption, labels.addAlready);
  assert.ok(
    addGeometry.nameWidth >= 48,
    `the add-option name keeps a readable width: ${addGeometry.nameWidth}`,
  );
  assert.ok(
    addGeometry.metaRight <= addGeometry.optionRight + 1,
    "the add-option department stays inside its option",
  );

  await page
    .getByRole("option", { name: new RegExp(memberFixture.longGroupName) })
    .first()
    .click();
  const searched = page.waitForResponse(
    (r) => new URL(r.url()).searchParams.get("keyword") === memberFixture.longLoginName,
  );
  await dialog.getByRole("combobox").fill(memberFixture.longLoginName);
  await searched;
  const tags = dialog.locator('[data-slot="tags-input-item"]');
  assert.equal(await tags.first().innerText(), memberFixture.longGroupName);
  await page
    .getByRole("option", { name: new RegExp(memberFixture.longDisplayName) })
    .first()
    .click();
  await dialog.getByText(labels.addTitle, { exact: true }).click();
  await tags.nth(1).waitFor();
  assert.equal(await tags.count(), 2, "both selected members appear as tags");
  assert.deepEqual(
    await tags.evaluateAll((nodes) =>
      nodes.map(
        (tag) => tag.getAttribute("title") ?? tag.querySelector("[title]")?.getAttribute("title"),
      ),
    ),
    [
      memberFixture.longGroupName,
      `${memberFixture.longDisplayName}（${memberFixture.longLoginName}）`,
    ],
  );
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= 390), true);
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
});
