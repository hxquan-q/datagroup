// Run with Node against a loopback preview. No live data source or MCP requests are made.
import assert from "node:assert/strict";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.CATALOG_VIEWPORT_ORIGIN ?? "http://127.0.0.1:5188");
assert.ok(["localhost", "127.0.0.1", "[::1]"].includes(origin.hostname));
const shots = process.env.CATALOG_VIEWPORT_SHOTS;
const beforeLayout = process.env.CATALOG_VIEWPORT_BEFORE === "1";
const catalogs = {
  subjects: {
    api: "/v1/subjects",
    labels: (m) => [m.subject.title, m.subject.noSubject],
    group: (m) => m.layout.side.groups.data,
    description: (m) => m.subject.subtitle,
    create: (m) => m.subject.createButton,
  },
  datasources: {
    api: "/v1/data-sources",
    labels: (m) => [m.datasource.title, m.datasource.emptyList],
    group: (m) => m.layout.side.groups.data,
    description: (m) => m.datasource.subtitle,
    create: (m) => m.datasource.createButton,
  },
  "mcp-services": {
    api: "/v1/mcp-services",
    labels: (m) => [m.mcpService.title, m.mcpService.emptyList],
    group: (m) => m.layout.side.groups.delivery,
    description: (m) => m.mcpService.listSubtitle,
    create: (m) => m.mcpService.createButton,
  },
};
const name = (n) => "Synthetic catalog row " + String(n).padStart(2, "0");

let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.CATALOG_VIEWPORT_CHROMIUM,
    args: ["--disable-dev-shm-usage"],
  });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(t, width, height) {
  const context = await browser.newContext({
    viewport: { width, height },
    colorScheme: width < 768 ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(10000);
  const errors = [];
  const writes = [];
  const queries = [];
  let total = 0;
  let failNext = false;
  const mobile = width < 768;
  await page.addInitScript(
    (locale) => {
      localStorage.setItem("locale", locale);
      localStorage.setItem("access_token", "synthetic-catalog-fixture");
    },
    mobile ? "zh" : "en",
  );
  page.on("pageerror", (err) => errors.push(err.message));
  await page.route("**/*", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    if (url.origin !== origin.origin || url.pathname.endsWith("/mcp")) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    if (!["GET", "HEAD"].includes(req.method())) {
      writes.push(req.method() + " " + url.pathname);
      return route.fulfill({ status: 405, json: {} });
    }
    if (Object.values(catalogs).some(({ api }) => api === url.pathname)) {
      const p = Number(url.searchParams.get("page")) || 1;
      const size = Number(url.searchParams.get("size")) || 10;
      const q = url.searchParams.get("keyword") ?? "";
      queries.push({ api: url.pathname, p, size, q });
      if (failNext) {
        failNext = false;
        return route.fulfill({ status: 503, json: {} });
      }
      const assigned = Array.from({ length: total }, (_, i) => ({
        id: "sample-" + (i + 1),
        code: "sample_" + (i + 1),
        name: name(i + 1),
        description: "Synthetic record for a local catalog layout regression.",
        datasource_id: "synthetic-source",
        datasource_name: "Synthetic source",
        type: "POSTGRESQL",
        table_count: i,
        tool_count: i,
        status: "PUBLISHED",
        active_version_number: 1,
        created_user_name: "Fixture editor",
        editable: true,
        updated_at: "2026-01-01T09:00:00Z",
      })).filter((row) => row.name.toLowerCase().includes(q.toLowerCase()));
      return route.fulfill({
        json: {
          data: assigned.slice((p - 1) * size, p * size),
          total: assigned.length,
          total_pages: Math.ceil(assigned.length / size),
        },
      });
    }
    const json =
      url.pathname === "/v1/auth/me"
        ? { id: "fixture-user", name: "Fixture user", role: "ADMIN" }
        : url.pathname === "/v1/assistant/capabilities"
          ? { models: [], commands_enabled: false, mcp_enabled: false }
          : {};
    return route.fulfill({ json });
  });

  return {
    page,
    errors,
    writes,
    queries,
    locale: mobile ? zh : en,
    open: async (key, count, { fail = false } = {}) => {
      total = count;
      failNext = fail;
      await page.goto(new URL("/" + key + "?size=20", origin).href);
    },
  };
}

async function geometry(page) {
  return await page.evaluate(() => {
    const find = (selector) => document.querySelector(selector);
    const main = find(".app-main");
    const pageRoot = find(".list-page");
    const body = find(".data-table-body");
    const footer = find(".data-table-footer");
    const shell = find(".data-table-shell");
    const toolbar = find(".data-table-toolbar");
    const firstCell = find(".data-table-body th .cell");
    const actualRows = [...body.querySelectorAll(".ep-table__body tbody tr")];
    const rect = (el) => {
      if (!el) return null;
      const { top, bottom, height } = el.getBoundingClientRect();
      return { top, bottom, height };
    };
    const amount = (el) => el.scrollHeight - el.clientHeight;
    const verticalOwners = [...main.querySelectorAll("*")]
      .filter((el) => ["auto", "scroll"].includes(getComputedStyle(el).overflowY) && amount(el) > 1)
      .map((el) => el.getAttribute("data-catalog-content") !== null);
    return {
      viewportHeight: main.getBoundingClientRect().bottom,
      page: rect(pageRoot),
      table: rect(find(".data-table-shell")),
      body: rect(body),
      headerTop: firstCell ? rect(find(".data-table-body thead tr")).top : null,
      footer: rect(footer),
      rowHeights: actualRows.map((row) => row.getBoundingClientRect().height),
      containerOverflow: main.scrollWidth - main.clientWidth,
      mainRange: amount(main),
      innerRange: amount(body),
      verticalOwners,
      footerPosition: footer ? getComputedStyle(footer).position : null,
      flatSurface:
        shell && toolbar && firstCell
          ? {
              border: parseFloat(getComputedStyle(shell).borderTopWidth),
              background: getComputedStyle(shell).backgroundColor,
              toolbarInset: parseFloat(getComputedStyle(toolbar).paddingLeft),
              firstCellInset: parseFloat(getComputedStyle(firstCell).paddingLeft),
            }
          : null,
      scrollTop: body.scrollTop,
    };
  });
}

function checkDocked(box) {
  assert.ok(box.footer, "only positive result sets have visible pagination");
  assert.ok(box.footer.bottom <= box.viewportHeight + 1);
  assert.ok(
    Math.abs(box.footer.bottom - box.table.bottom) <= 1,
    "footer stays in its own table track",
  );
  assert.ok(box.body.bottom <= box.footer.top + 1, "pagination does not cover any row area");
  assert.equal(box.footerPosition, "static");
  assert.ok(box.flatSurface, "positive result sets render the table surface");
  assert.equal(
    box.flatSurface.border,
    1,
    "directory table renders inside a 1px elevated card surface",
  );
  assert.notEqual(box.flatSurface.background, "rgba(0, 0, 0, 0)");
  assert.equal(box.flatSurface.toolbarInset, 16, "toolbar uses card horizontal padding");
  assert.equal(box.flatSurface.firstCellInset, 16, "first column aligns with the toolbar");
  assert.equal(box.mainRange, 0, "the app main has no additional desktop vertical scrolling");
  assert.equal(box.containerOverflow, 0);
}

for (const { width, height } of [
  { width: 1864, height: 983 },
  { width: 1440, height: 844 },
  { width: 1024, height: 780 },
  { width: 390, height: 844 },
]) {
  test("real catalog pagination geometry at " + width, { timeout: 95000 }, async (t) => {
    const f = await fixture(t, width, height);
    const { page } = f;
    const states = {};
    for (const [key, { labels, group, description, create }] of Object.entries(catalogs)) {
      if (width === 1864 && key !== "subjects") continue;
      states[key] = {};
      for (const count of [0, 5, 25]) {
        await f.open(key, count);
        const [title, empty] = labels(f.locale);
        const crumbText = group(f.locale);
        await page.getByRole("heading", { name: title, exact: true }).waitFor();
        const header = page.locator(".list-page > .detail-shell");
        assert.equal(await header.locator("h1").textContent(), title);
        assert.equal(
          (await header.locator(".detail-shell-description-text").textContent()).trim(),
          description(f.locale),
        );
        assert.equal(
          await header
            .locator(".detail-shell-actions")
            .getByRole("button", { name: create(f.locale), exact: true })
            .isVisible(),
          true,
        );
        const crumbs =
          width >= 960
            ? page.locator("#workspace-title nav")
            : page.locator(".list-page > .detail-shell nav.detail-shell-breadcrumb");
        const crumbLabel = await crumbs.textContent();
        assert.ok(crumbLabel.includes(crumbText), "directory breadcrumb names the group");
        assert.ok(crumbLabel.includes(title), "directory breadcrumb names the page");
        assert.equal(await crumbs.locator('[aria-current="page"]').count(), 1);
        if (count === 0) {
          await page.getByRole("heading", { name: empty, exact: true }).waitFor();
          assert.equal(await page.locator(".data-table-footer").count(), 0);
        } else {
          await page.getByRole("link", { name: name(1), exact: true }).waitFor();
        }
        const box = await geometry(page);
        states[key][count] = box;
        if (shots)
          await page.screenshot({
            path: path.join(shots, `${width}-${key}-${count}.png`),
            animations: "disabled",
          });
        if (beforeLayout || count === 0) continue;
        const body = page.locator("[data-catalog-content]");
        if (width >= 768) {
          checkDocked(box);
          assert.equal(box.rowHeights.length, Math.min(20, count), "no fabricated filler rows");
          const row = box.rowHeights[0];
          assert.ok(row <= 72);
          if (count === 5) {
            assert.equal(box.innerRange, 0);
            assert.deepEqual(box.verticalOwners, []);
            assert.ok(
              Math.abs(box.page.bottom - 20 - box.footer.bottom) <= 1,
              "short catalog pagination docks at the bottom of the content area",
            );
            assert.ok(
              box.body.height - box.rowHeights.reduce((sum, value) => sum + value, 0) > 100,
              "short catalog table body absorbs the spare height",
            );
          } else {
            assert.deepEqual(box.rowHeights.slice(0, 5), states[key][5].rowHeights);
            assert.ok(box.innerRange > 1);
            assert.deepEqual(box.verticalOwners, [true]);
            const region = page.getByRole("region", { name: title, exact: true });
            await region.focus();
            await page.keyboard.press("End");
            await page.waitForFunction(() => {
              const node = document.querySelector("[data-catalog-content]");
              return node.scrollHeight - node.clientHeight - node.scrollTop <= 2;
            });
            const end = await geometry(page);
            assert.ok(end.scrollTop > 0);
            assert.equal(end.footer.top, box.footer.top, "footer does not follow scrolled rows");
            assert.ok(
              Math.abs(end.headerTop - box.headerTop) <= 1,
              "table header stays pinned while rows scroll",
            );
            const last = await page
              .getByRole("link", { name: name(20), exact: true })
              .boundingBox();
            assert.ok(last.y + last.height <= end.footer.top + 1, "the last row remains readable");
            await page.locator(".ep-pager").getByText("2", { exact: true }).click();
            await page.getByRole("link", { name: name(21), exact: true }).waitFor();
            await page.waitForFunction(
              () => document.querySelector("[data-catalog-content]").scrollTop === 0,
            );
            assert.equal(f.queries.at(-1).p, 2);
          }
        } else {
          assert.equal(await body.getAttribute("tabindex"), null);
          assert.equal(box.innerRange, 0, "on phones the app content, not the catalog, scrolls");
          assert.equal(box.containerOverflow, 0);
          assert.ok(box.footer.top >= box.body.bottom - 1);
        }
      }
    }
    if (shots)
      await writeFile(path.join(shots, `${width}-geometry.json`), JSON.stringify(states, null, 2));
    assert.deepEqual(f.errors, []);
    assert.deepEqual(f.writes, []);
  });
}

test("filtered, failed and recovered states never claim nonexistent pages", async (t) => {
  if (beforeLayout) return;
  const { page, open, errors, writes } = await fixture(t, 1024, 780);
  await open("subjects", 5, { fail: true });
  await page.getByRole("heading", { name: en.subject.directory.loadFailed, exact: true }).waitFor();
  assert.equal(await page.locator(".data-table-footer").count(), 0);
  await page.getByRole("button", { name: en.subject.directory.retry }).click();
  await page.getByRole("link", { name: name(1), exact: true }).waitFor();
  checkDocked(await geometry(page));
  const search = page.getByRole("searchbox", { name: en.subject.searchPlaceholder });
  await search.fill("not present");
  await search.press("Enter");
  await page.getByRole("heading", { name: en.common.noSearchResults, exact: true }).waitFor();
  assert.equal(await page.locator(".data-table-footer").count(), 0);
  await page.getByRole("button", { name: en.common.clearSearch, exact: true }).last().click();
  await page.getByRole("link", { name: name(1), exact: true }).waitFor();
  checkDocked(await geometry(page));
  assert.deepEqual(errors, []);
  assert.deepEqual(writes, []);
});

test("page size can be selected by its accessible name and resets the directory to the first page", async (t) => {
  const f = await fixture(t, 1366, 768);
  await f.open("subjects", 70);
  await f.page.locator(".ep-pager").getByText("2", { exact: true }).click();
  await f.page.getByRole("link", { name: name(21), exact: true }).waitFor();
  assert.equal(f.queries.at(-1).p, 2);
  const size = f.page.getByRole("combobox", { name: en.common.rowsPerPage, exact: true });
  await size.press("Enter");
  const option = en.common.pageSizeOption.replace("{size}", "50");
  await f.page.getByRole("option", { name: option, exact: true }).click();
  await f.page.waitForURL((u) => u.searchParams.get("size") === "50");
  await f.page.getByText(name(50), { exact: true }).first().waitFor({ state: "attached" });
  assert.equal(f.queries.at(-1).size, 50);
  assert.equal(f.queries.at(-1).p, 1);
});
