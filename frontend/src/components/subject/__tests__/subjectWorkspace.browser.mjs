// Run against a loopback preview with node --test.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.SUBJECT_WORKSPACE_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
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
