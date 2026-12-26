// Run with node --test against a local frontend preview; all API responses are fixtures.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.MCP_HISTORY_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const screenshots = process.env.MCP_HISTORY_SCREENSHOTS;
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_HISTORY_CHROMIUM });
  if (screenshots) await mkdir(screenshots, { recursive: true });
});
after(() => browser?.close());

const ACTIVE = "9a100000-4122-4100-8000-000000000011";
const OTHER = "9a100000-4122-4100-8000-000000000012";
const UNIQUE = "b0000000-4321-4100-8000-000000000001";
const NEW = "c0000000-5555-4100-8000-000000000003";
const THIRD = "d0000000-5555-4100-8000-000000000004";
const trace = (name) => "/mcp-services/" + name + "/version";
const row = (service_id, id, version_number, release_note, extra = {}) => ({
  service_id,
  id,
  version_number,
  release_note,
  created_at: "2026-12-08T02:40:00Z",
  ...extra,
});

async function setup(t, { mobile = false, response, disabled = false } = {}) {
  const messages = mobile ? zh : en;
  const labels = messages.mcpService.release;
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1366, height: 768 },
    colorScheme: mobile ? "dark" : "light",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  const requests = [];
  const errors = [];
  const outside = [];
  const services = new Map();
  const histories = new Map();
  for (const id of ["quality", "planning"]) {
    services.set(id, {
      id,
      name: id === "quality" ? "Quality metrics" : "Planning metrics",
      code: id,
      created_by: "operator",
      status: disabled ? "DISABLED" : "PUBLISHED",
      endpoint_path: "/" + id + "/mcp",
      active_version_number: 2,
      active_version_id: ACTIVE,
      tool_count: 3,
    });
    histories.set(id, [
      row(id, ACTIVE, 2, "Current reconstruction", {
        publisher_name: "Alice",
        change_summary: {
          first_release: false,
          items: [
            { object_type: "METRIC", action: "ADDED", count: 2 },
            { object_type: "TOOL", action: "MODIFIED", count: 1 },
          ],
        },
      }),
      row(id, OTHER, 2, "Approved shift breakdown"),
      row(id, UNIQUE, 1, "Baseline result"),
    ]);
  }
  const activate = (id, snapshotId, version, note) => {
    const service = services.get(id);
    service.active_version_number = version;
    service.active_version_id = snapshotId;
    histories.get(id).unshift(row(id, snapshotId, version, note));
  };
  page.on("pageerror", (error) => errors.push(error.message));
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("access_token", "local-browser-fixture");
      localStorage.setItem("locale", lang);
    },
    mobile ? "zh" : "en",
  );
  await page.route("**/*", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    if (url.origin !== origin.origin) {
      outside.push(url.hostname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const match = url.pathname.match(/^\/v1\/mcp-services\/([^/]+)(?:\/(.*))?$/);
    if (match) {
      const [, id, tail] = match;
      if (!tail) return route.fulfill({ json: services.get(id) });
      if (tail === "rollback") {
        const body = req.postDataJSON();
        requests.push({ id, body });
        if (response) {
          const reply = await response({ id, body, requests, activate, histories });
          if (reply) return route.fulfill(reply);
        }
        activate(id, THIRD, 4, "Restored historical entry");
        return route.fulfill({ json: { id: THIRD } });
      }
      const data = {
        snapshots: histories.get(id),
        diff: { has_changes: false, changes: [] },
        prompts: [],
        tools: { prebuilt: [], custom: [] },
        "data-scope": { items: [], resolved_data_sources: [] },
        "publish-check": { blockers: [], warnings: [] },
      };
      return route.fulfill({ json: data[tail] ?? {} });
    }
    const data = {
      "/v1/auth/me": { id: "operator", name: "Operator", role: "ADMIN" },
      "/v1/system/config": {},
    };
    return route.fulfill({ json: data[url.pathname] ?? {} });
  });
  await page.goto(new URL(trace("quality"), origin).href);
  const item = (id) => page.locator(`[data-snapshot-id="${id}"]`);
  const dialog = page.getByRole("alertdialog");
  await item(ACTIVE).getByText(labels.historyActive, { exact: true }).waitFor();
  return { page, requests, errors, outside, labels, messages, item, dialog };
}

for (const mobile of [false, true]) {
  test(`exact duplicate recovery with fresh retry, ${mobile ? "390px Chinese" : "desktop English"}`, async (t) => {
    const { page, requests, errors, outside, labels, messages, item, dialog } = await setup(t, {
      mobile,
      disabled: mobile,
      response({ requests, activate, id }) {
        if (requests.length !== 1) return undefined;
        activate(id, NEW, 3, "A newer release arrived");
        return { status: 409, json: { code: "MS026", message: "Refresh fixture conflict" } };
      },
    });
    const open = item(OTHER).getByRole("button");
    assert.equal(await item(ACTIVE).getByRole("button").count(), 0);
    assert.equal(await item(OTHER).getByText(labels.historyActive, { exact: true }).count(), 0);
    await page.getByText(labels.historyDuplicate).waitFor();
    await open.click();
    await dialog.getByText("Approved shift breakdown", { exact: true }).waitFor();
    await dialog.getByText(OTHER, { exact: true }).waitFor();
    await dialog
      .getByText(mobile ? labels.historyRestoreDisabled : labels.historyRestoreDescription)
      .waitFor();
    assert.equal(requests.length, 0);
    await dialog.getByRole("button", { name: messages.common.cancel }).click();
    await dialog.waitFor({ state: "hidden" });
    assert.equal(await open.evaluate((el) => el === document.activeElement), true);
    await open.click();
    await dialog.getByRole("button", { name: labels.historyRestoreAction }).click();
    await dialog.getByText("Refresh fixture conflict").waitFor();
    assert.equal(
      await dialog.getByRole("button", { name: labels.historyRestoreAction }).isDisabled(),
      true,
    );
    assert.equal(requests.length, 1);
    await dialog.getByRole("button", { name: labels.historyRefresh, exact: true }).click();
    await item(NEW).getByText(labels.historyActive, { exact: true }).waitFor();
    await dialog.getByText(OTHER, { exact: true }).waitFor();
    assert.equal(requests.length, 1);
    assert.equal(
      await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
      true,
    );
    const bounds = await dialog.boundingBox();
    assert.ok(bounds && bounds.x >= 0 && bounds.x + bounds.width <= (mobile ? 390 : 1366));
    if (screenshots) {
      await page.screenshot({
        path: path.join(
          screenshots,
          mobile ? "snapshot-retry-390.png" : "snapshot-retry-desktop.png",
        ),
      });
    }
    await dialog.getByRole("button", { name: labels.historyRestoreAction }).click();
    await item(THIRD).getByText(labels.historyActive, { exact: true }).waitFor();
    assert.deepEqual(
      requests.map(({ body }) => body),
      [
        { target_version_number: 2, target_snapshot_id: OTHER },
        { target_version_number: 2, target_snapshot_id: OTHER },
      ],
    );
    assert.deepEqual(errors, []);
    assert.deepEqual(outside, []);
  });
}

test("versions show their change summary and publisher while old entries show only the release note", async (t) => {
  const { labels, item, errors } = await setup(t);
  const summaryPart = (action, count, type) =>
    labels.summaryItem
      .replace("{action}", action)
      .replace("{count}", count)
      .replace("{type}", type);
  const summary = [
    summaryPart(labels.summaryActions.added, "2", labels.summaryTypes.METRIC),
    summaryPart(labels.summaryActions.modified, "1", labels.summaryTypeOne.TOOL),
  ].join(labels.summarySeparator);
  const active = item(ACTIVE);
  await active.getByText(summary, { exact: true }).waitFor();
  await active
    .getByText(labels.historyPublisher.replace("{name}", "Alice"), { exact: true })
    .waitFor();
  const old = item(UNIQUE);
  assert.equal(await old.locator("[data-release-summary]").count(), 0);
  assert.equal(
    await old.getByText(labels.historyPublisher.replace("{name}", "—"), { exact: true }).count(),
    1,
  );
  await old.getByText("Baseline result", { exact: true }).waitFor();
  assert.deepEqual(errors, []);
});

test("no silent fallback by version if the chosen snapshot disappears on refresh", async (t) => {
  const { requests, labels, item, dialog } = await setup(t, {
    response({ id, histories }) {
      histories.set(
        id,
        histories.get(id).filter((snapshot) => snapshot.id !== OTHER),
      );
      return { status: 404, json: { code: "MS017", message: "Snapshot disappeared" } };
    },
  });
  await item(OTHER).getByRole("button").click();
  await dialog.getByRole("button", { name: labels.historyRestoreAction }).click();
  await dialog.getByText("Snapshot disappeared").waitFor();
  await dialog.getByRole("button", { name: labels.historyRefresh, exact: true }).click();
  await dialog.getByText(labels.historyMissing).waitFor();
  assert.equal(
    await dialog.getByRole("button", { name: labels.historyRestoreAction }).isDisabled(),
    true,
  );
  assert.equal(requests.length, 1);
});

test("a delayed success from another service leaves the current exact choice intact", async (t) => {
  const gate = Promise.withResolvers();
  const started = Promise.withResolvers();
  const { page, requests, labels, item, dialog, errors } = await setup(t, {
    async response({ id }) {
      if (id !== "quality") return undefined;
      started.resolve();
      await gate.promise;
      return { json: { id: NEW } };
    },
  });
  t.after(() => gate.resolve());
  await item(OTHER).getByRole("button").click();
  await dialog.getByRole("button", { name: labels.historyRestoreAction }).click();
  await started.promise;
  await page.evaluate((url) => {
    history.pushState(history.state, "", url);
    window.dispatchEvent(new PopStateEvent("popstate", { state: history.state }));
  }, trace("planning"));
  await page.getByText("Planning metrics", { exact: true }).first().waitFor();
  await dialog.waitFor({ state: "hidden" });
  await item(UNIQUE).getByRole("button").click();
  await dialog.getByText(UNIQUE, { exact: true }).waitFor();
  const returned = page.waitForResponse((response) => response.url().endsWith("/quality/rollback"));
  gate.resolve();
  await returned;
  await dialog.getByRole("button", { name: labels.historyRestoreAction }).click();
  await item(THIRD).getByText(labels.historyActive, { exact: true }).waitFor();
  assert.deepEqual(requests, [
    { id: "quality", body: { target_version_number: 2, target_snapshot_id: OTHER } },
    { id: "planning", body: { target_version_number: 1, target_snapshot_id: UNIQUE } },
  ]);
  assert.deepEqual(errors, []);
});
