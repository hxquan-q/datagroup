// Start the frontend on loopback before running this test with node --test.
import assert from "node:assert/strict";
import { mkdir, readFile } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

const origin = new URL(process.env.MCP_TEST_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const shots = process.env.MCP_TEST_SCREENSHOTS;
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_TEST_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function overview(
  t,
  {
    mobile = false,
    service: patch = {},
    serviceResponses = [],
    query = "",
    denyClipboard = false,
  } = {},
) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
    colorScheme: mobile ? "dark" : "light",
    permissions: ["clipboard-read", "clipboard-write"],
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(30000);
  const events = { errors: [], writes: [], external: [] };
  let serviceReads = 0;
  let draftScopeReads = 0;
  const service = {
    id: "qa-service",
    name: "Manufacturing analytics",
    code: "production_qa",
    status: "PUBLISHED",
    endpoint_path: "/production_qa/mcp",
    active_version_number: 4,
    tool_count: 8,
    ...patch,
  };
  const locale = mobile ? zh : en;
  const labels = locale.mcpService.accessConfig;
  page.on("pageerror", (error) => events.errors.push(error.message));
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("access_token", "browser-fixture");
      localStorage.setItem("locale", lang);
    },
    mobile ? "zh" : "en",
  );
  if (denyClipboard) {
    await page.addInitScript(() => {
      Object.defineProperty(navigator.clipboard, "writeText", {
        value: async () => {
          throw new DOMException("Fixture clipboard denied", "NotAllowedError");
        },
      });
      document.execCommand = () => {
        throw new DOMException("Fixture fallback denied", "NotAllowedError");
      };
    });
  }
  await context.route("**/*", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    if (url.origin !== origin.origin) {
      events.external.push(url.hostname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    if (!["GET", "HEAD"].includes(req.method())) events.writes.push(url.pathname);
    if (url.pathname === "/v1/mcp-services/qa-service/data-scope") draftScopeReads++;
    if (url.pathname === "/v1/mcp-services/qa-service") {
      const response = serviceResponses[serviceReads++];
      if (response?.wait) await response.wait;
      if (response?.status) {
        return route.fulfill({
          status: response.status,
          json: { message: "Synthetic load failure" },
        });
      }
    }
    const data = {
      "/v1/auth/me": { id: "tester", name: "Tester" },
      "/v1/auth/api-keys": [],
      "/v1/system/config": {},
      "/v1/assistant/access": { admin: false },
      "/v1/mcp-services/qa-service/data-scope": { items: [], resolved_data_sources: [] },
      "/v1/mcp-services/qa-service": service,
      "/v1/mcp-services/qa-service/diff": { has_changes: true, modified_components: ["TOOLS"] },
      "/v1/mcp-services/qa-service/prompts": [],
    };
    return route.fulfill({ json: data[url.pathname] || {} });
  });
  await page.goto(new URL("/mcp-services/qa-service" + query, origin).href);
  await page.getByRole("heading", { name: labels.title }).waitFor();
  return {
    page,
    events,
    labels,
    serviceReads: () => serviceReads,
    draftScopeReads: () => draftScopeReads,
  };
}

for (const mobile of [false, true]) {
  test(`published handoff, ${mobile ? "mobile Chinese dark" : "desktop English light"}`, async (t) => {
    const { page, labels, events } = await overview(t, { mobile });
    const config = page.getByRole("tab", { name: labels.configureTab });
    const verify = page.getByRole("tab", { name: labels.verifyTab });
    await config.focus();
    await page.keyboard.press("ArrowRight");
    assert.equal(await verify.getAttribute("aria-selected"), "true");
    const download = page.getByRole("link", { name: labels.downloadVerifier });
    assert.equal(await download.count(), 0);
    const input = page.getByRole("textbox", { name: labels.externalOrigin });
    await input.fill("https://bridge.example.test");
    await download.waitFor();
    const command =
      'python3 datagroup-verify.py --endpoint "https://bridge.example.test/production_qa/mcp" --service production_qa --version 4';
    await page.getByText(command, { exact: true }).waitFor();
    await page.getByRole("button", { name: labels.copyCommand }).click();
    assert.equal(await page.evaluate(() => navigator.clipboard.readText()), command);
    const file = page.waitForEvent("download");
    await download.click();
    const result = await file;
    assert.equal(result.suggestedFilename(), "datagroup-verify.py");
    assert.match(await readFile(await result.path(), "utf8"), /^#!\/usr\/bin\/env python3/);
    assert.equal(
      await page.locator("html").evaluate((el) => el.classList.contains("dark")),
      mobile,
    );
    assert.equal(
      await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
      true,
    );
    await page
      .getByRole("heading", { name: labels.title })
      .evaluate((el) => el.scrollIntoView({ block: "start" }));
    if (shots)
      await page.screenshot({
        path: path.join(
          shots,
          mobile ? "published-access-mobile.png" : "published-access-desktop.png",
        ),
      });
    const ask = page.getByRole("link", { name: (mobile ? zh : en).assistantChat.askWithService });
    assert.equal(await ask.getAttribute("href"), "/chat?service=qa-service");
    await input.fill("http://remote.example.test");
    await page.getByText(labels.verifyHttpHint, { exact: true }).waitFor();
    await download.waitFor();
    await input.fill("https://bridge.example.test");
    await config.click();
    await page.getByRole("tab", { name: "Claude Code" }).click();
    await page.getByText(".mcp.json", { exact: true }).waitFor();
    assert.deepEqual(events, { errors: [], writes: [], external: [] });
  });
}

test("draft and missing-version states never provide a runnable check", async (t) => {
  for (const patch of [{ status: "DRAFT" }, { active_version_number: null }]) {
    const { page, labels } = await overview(t, { service: patch });
    if (patch.status === "DRAFT") {
      await page.getByText(labels.publishBeforeUse, { exact: true }).waitFor();
    } else {
      await page.getByRole("tab", { name: labels.verifyTab }).click();
      await page
        .getByRole("textbox", { name: labels.externalOrigin })
        .fill("https://bridge.example.test");
      await page.getByText(labels.needsVersion, { exact: true }).waitFor();
    }
    assert.equal(await page.getByRole("button", { name: labels.copyCommand }).count(), 0);
    assert.equal(await page.getByRole("link", { name: labels.downloadVerifier }).count(), 0);
  }
});

const statesBefore = process.env.MCP_CONNECTION_STATES_BEFORE === "1";

async function connectionScreenshot(page, key, mobile) {
  if (!shots) return;
  await page
    .locator(".work-surface")
    .filter({
      has: page.getByRole("heading", {
        name: (mobile ? zh : en).mcpService.accessConfig.title,
      }),
    })
    .evaluate((el) => el.scrollIntoView({ block: "start" }));
  await page.screenshot({
    path: path.join(
      shots,
      `mcp-connection-${statesBefore ? "before" : "after"}-${key}-${mobile ? "390" : "1440"}.png`,
    ),
  });
}

for (const mobile of [false, true]) {
  const viewport = mobile ? "390 Chinese dark" : "1440 English light";
  test(`connection states and truthful scope guidance, ${viewport}`, async (t) => {
    for (const status of ["DRAFT", "DISABLED"]) {
      const { page, labels, events } = await overview(t, {
        mobile,
        service: { status, active_version_number: status === "DRAFT" ? null : 4 },
        query: "?q=manufacturing&page=3",
      });
      await page
        .getByText(status === "DRAFT" ? labels.publishBeforeUse : labels.enableBeforeUse, {
          exact: true,
        })
        .waitFor();
      assert.equal(await page.getByRole("button", { name: labels.copyEndpoint }).count(), 0);
      assert.equal(await page.getByRole("button", { name: labels.copyConfig }).count(), 0);
      assert.equal(
        await page.getByRole("link", { name: labels.manageApiKeys }).count(),
        statesBefore ? 1 : 0,
      );
      assert.equal(
        await page
          .getByRole("link", { name: (mobile ? zh : en).assistantChat.askWithService })
          .count(),
        0,
      );
      if (status === "DRAFT" && !statesBefore) {
        const link = page.getByRole("link", { name: labels.viewReleases });
        assert.equal(
          await link.getAttribute("href"),
          "/mcp-services/qa-service/version?q=manufacturing&page=3",
        );
      }
      await connectionScreenshot(page, status.toLowerCase(), mobile);
      assert.deepEqual(events.writes, []);
    }

    const { page, labels, events, draftScopeReads } = await overview(t, {
      mobile,
      service: { endpoint_path: "https://bridge.example.test/production_qa/mcp" },
    });
    await page.getByRole("button", { name: labels.copyConfig }).waitFor();
    if (!statesBefore) await page.getByText(labels.scopeHint, { exact: true }).waitFor();
    assert.equal(draftScopeReads(), 0);
    await connectionScreenshot(page, "scope", mobile);
    assert.equal(
      await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
      true,
    );
    assert.deepEqual(events, { errors: [], writes: [], external: [] });
  });

  test(`detail read failure has a local retry, ${viewport}`, async (t) => {
    let finish;
    const wait = new Promise((resolve) => {
      finish = resolve;
    });
    const { page, labels, events, serviceReads } = await overview(t, {
      mobile,
      serviceResponses: [{ wait, status: 503 }],
    });
    if (statesBefore) {
      finish();
      await page.getByText(labels.unavailable, { exact: true }).waitFor();
      await page.locator(".el-loading-mask").first().waitFor({ state: "hidden" });
      assert.equal(await page.getByRole("link", { name: labels.manageApiKeys }).count(), 1);
      await connectionScreenshot(page, "failed", mobile);
      return;
    }
    await page.getByText(labels.loadingDetails, { exact: true }).waitFor();
    assert.equal(await page.getByRole("button", { name: labels.copyConfig }).count(), 0);
    assert.equal(await page.getByRole("link", { name: labels.manageApiKeys }).count(), 0);
    finish();
    const failed = page.getByRole("alert").filter({ hasText: labels.loadFailed });
    await failed.waitFor();
    await connectionScreenshot(page, "failed", mobile);
    const retry = page.getByRole("button", {
      name: labels.retryDetails,
    });
    await retry.focus();
    await retry.press("Enter");
    await page.getByRole("textbox", { name: labels.externalOrigin }).waitFor();
    assert.equal(
      await page
        .getByRole("region", { name: labels.title })
        .evaluate((element) => element.contains(document.activeElement)),
      true,
    );
    assert.equal(serviceReads(), 2);
    assert.deepEqual(events, { errors: [], writes: [], external: [] });
  });
}

test(
  "an inaccessible detail read offers only the original scoped directory path",
  { skip: statesBefore },
  async (t) => {
    const { page, labels, events, serviceReads } = await overview(t, {
      query: "?q=manufacturing&status=PUBLISHED&page=3&manage=1",
      serviceResponses: [{ status: 403 }],
    });
    await page.route("**/v1/mcp-services?**", (route) =>
      route.fulfill({
        json: {
          total: 21,
          data: [{ id: "last", code: "last", name: "Manufacturing", status: "PUBLISHED" }],
        },
      }),
    );
    await page.getByText(labels.inaccessible, { exact: true }).waitFor();
    assert.equal(await page.getByRole("button", { name: labels.retryDetails }).count(), 0);
    assert.equal(await page.getByRole("link", { name: labels.manageApiKeys }).count(), 0);
    assert.equal(await page.getByRole("tab", { name: labels.configureTab }).count(), 0);
    const back = page.getByRole("link", { name: labels.backToServices });
    await back.focus();
    await back.press("Enter");
    await page.waitForURL((url) => url.pathname === "/mcp-services");
    const url = new URL(page.url());
    assert.equal(url.pathname, "/mcp-services");
    assert.deepEqual(Object.fromEntries(url.searchParams), {
      q: "manufacturing",
      status: "PUBLISHED",
      page: "3",
      manage: "1",
    });
    assert.equal(serviceReads(), 1);
    assert.deepEqual(events, { errors: [], writes: [], external: [] });
  },
);

const copyBefore = process.env.MCP_CONNECTION_COPY_BEFORE === "1";

test("an endpoint rejected by exporter is never disclosed in header metadata", async (t) => {
  const marker = "fixture-only-address-marker";
  const { page, labels, events } = await overview(t, {
    service: {
      endpoint_path: "https://bridge.example.test/production_qa/mcp?unexpected=" + marker,
    },
  });
  await page.getByText(labels.unavailable, { exact: true }).waitFor();
  const header = page.locator(".header-facts");
  assert.equal((await header.innerText()).includes(marker), copyBefore);
  const facts = await header.locator("[title]").evaluateAll((items) => items.map((el) => el.title));
  assert.equal(
    facts.some((value) => value.includes(marker)),
    copyBefore,
  );
  assert.equal(await page.getByRole("button", { name: labels.copyEndpoint }).count(), 0);
  assert.equal(await page.getByRole("button", { name: labels.copyConfig }).count(), 0);
  assert.equal(await page.getByRole("link", { name: labels.downloadVerifier }).count(), 0);
  assert.deepEqual(events, { errors: [], writes: [], external: [] });
});

for (const mobile of [false, true]) {
  test(
    "copies the exact exported URL and client formats at " + (mobile ? 390 : 1440),
    async (t) => {
      const endpoint = "https://edge.example.test:8443/gateway/zone-1/production_qa/mcp";
      const { page, labels, events } = await overview(t, {
        mobile,
        service: { endpoint_path: endpoint },
      });
      const clipboard = () => page.evaluate(() => navigator.clipboard.readText());
      const copyEndpoint = page.getByRole("button", { name: labels.copyEndpoint });
      await copyEndpoint.focus();
      await copyEndpoint.press("Enter");
      const success = (mobile ? zh : en).common.copySuccess;
      if (copyBefore) await page.locator(".copy-button[data-copied]").waitFor();
      else await page.getByRole("status").filter({ hasText: success }).waitFor();
      assert.equal(await clipboard(), endpoint);
      const copyConfig = page.getByRole("button", { name: labels.copyConfig });
      await copyConfig.press("Enter");
      await copyConfig.and(page.locator("[data-copied]")).waitFor();
      assert.equal(
        await clipboard(),
        [
          "[mcp_servers.production_qa]",
          'url = "' + endpoint + '"',
          'bearer_token_env_var = "DATAGROUP_MCP_API_KEY"',
        ].join("\n"),
      );

      await page.getByRole("tab", { name: "Codex" }).focus();
      await page.keyboard.press("ArrowRight");
      await page.getByRole("tab", { name: "Claude Code", selected: true }).waitFor();
      if (!copyBefore) {
        assert.equal(await copyConfig.getAttribute("data-copied"), null);
        assert.equal(await page.getByRole("status").filter({ hasText: success }).count(), 0);
      }
      await copyConfig.press("Enter");
      await copyConfig.and(page.locator("[data-copied]")).waitFor();
      assert.deepEqual(JSON.parse(await clipboard()), {
        mcpServers: {
          production_qa: {
            type: "http",
            url: endpoint,
            headers: { Authorization: "Bearer " + "$" + "{DATAGROUP_MCP_API_KEY}" },
          },
        },
      });
      assert.deepEqual(events, { errors: [], writes: [], external: [] });
    },
  );

  test(
    "blocked clipboard explains manual copy and retains keyboard focus at " + (mobile ? 390 : 1440),
    async (t) => {
      const { page, labels, events } = await overview(t, {
        mobile,
        denyClipboard: true,
        service: { endpoint_path: "https://bridge.example.test/production_qa/mcp" },
      });
      const button = page.getByRole("button", { name: labels.copyConfig });
      await button.press("Enter");
      if (copyBefore) {
        await page.getByText((mobile ? zh : en).common.copyFailed, { exact: true }).waitFor();
      } else {
        const feedback = page.getByRole("status").filter({ hasText: labels.copyFailedManual });
        await feedback.waitFor();
        const contrast = await feedback.evaluate((el) => {
          const context = document
            .createElement("canvas")
            .getContext("2d", { willReadFrequently: true });
          const relativeLuminance = (value) => {
            context.clearRect(0, 0, 1, 1);
            context.fillStyle = value;
            context.fillRect(0, 0, 1, 1);
            return Array.from(context.getImageData(0, 0, 1, 1).data)
              .slice(0, 3)
              .map((channel) => channel / 255)
              .map((channel) =>
                channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4,
              )
              .reduce(
                (sum, component, index) => sum + component * [0.2126, 0.7152, 0.0722][index],
                0,
              );
          };
          const fg = relativeLuminance(getComputedStyle(el).color);
          const bg = relativeLuminance(
            getComputedStyle(el.closest(".access-file")).backgroundColor,
          );
          return (Math.max(fg, bg) + 0.05) / (Math.min(fg, bg) + 0.05);
        });
        assert.ok(contrast >= 4.5, "Copy feedback contrast " + contrast.toFixed(2) + ":1");
      }
      assert.equal(await button.getAttribute("data-copied"), null);
      assert.equal(
        await button.evaluate((element) => element === document.activeElement),
        !copyBefore,
      );
      assert.equal(await page.locator("textarea[aria-hidden=true]").count(), copyBefore ? 1 : 0);
      await page
        .locator("pre")
        .getByText(/bearer_token_env_var/)
        .waitFor();
      if (!copyBefore && shots) {
        await page.screenshot({
          path: path.join(shots, "mcp-connection-copy-failed-" + (mobile ? 390 : 1440) + ".png"),
        });
      }
      assert.deepEqual(events, { errors: [], writes: [], external: [] });
    },
  );
}

const navigateBefore = process.env.MCP_CONNECTION_HOP_BEFORE === "1";

for (const mobile of [false, true]) {
  test(
    "key management keeps the draft connection handoff at " + (mobile ? 390 : 1440),
    async (t) => {
      const fixture = await overview(t, { mobile, query: "?q=manufacturing&page=2" });
      const { page, labels, events, serviceReads } = fixture;
      const originalUrl = page.url();
      const originValue = "http://localhost:8085";
      const input = page.getByRole("textbox", { name: labels.externalOrigin });
      await input.fill(originValue);
      await page.getByRole("tab", { name: "Codex" }).focus();
      await page.keyboard.press("ArrowRight");
      await page.getByRole("tab", { name: "Claude Code", selected: true }).waitFor();
      const keyPage = page.getByRole("link", { name: labels.manageApiKeys });
      const createLabel = (mobile ? zh : en).apiKeys.create;
      if (navigateBefore) {
        await keyPage.press("Enter");
        await page.waitForURL((url) => url.pathname === "/settings/api-keys");
        await page.getByRole("button", { name: createLabel }).waitFor();
        await page.goBack();
        await input.waitFor();
        assert.equal(await input.inputValue(), "");
        assert.equal(
          await page.getByRole("tab", { name: "Claude Code", selected: true }).count(),
          0,
        );
      } else {
        await keyPage.focus();
        const opening = page.context().waitForEvent("page");
        await keyPage.press("Enter");
        const keyTab = await opening;
        await keyTab.waitForURL((url) => url.pathname === "/settings/api-keys");
        await keyTab.getByRole("button", { name: createLabel }).waitFor();
        assert.equal(await keyTab.evaluate(() => window.opener === null), true);
        assert.equal(await keyTab.evaluate(() => location.search), "");
        await keyTab.close();
        await page.bringToFront();
        assert.equal(page.url(), originalUrl);
        assert.equal(await input.inputValue(), originValue);
        await page.getByRole("tab", { name: "Claude Code", selected: true }).waitFor();
        assert.equal(await keyPage.evaluate((element) => document.activeElement === element), true);
        await page.getByRole("button", { name: labels.copyConfig }).press("Enter");
        const config = page
          .getByRole("button", { name: labels.copyConfig })
          .and(page.locator("[data-copied]"));
        await config.waitFor();
        const copied = await page.evaluate(() => navigator.clipboard.readText());
        assert.equal(
          JSON.parse(copied).mcpServers.production_qa.url,
          originValue + "/production_qa/mcp",
        );
        assert.equal(serviceReads(), 1);
        assert.equal(
          await page.evaluate(
            (address) =>
              [localStorage, sessionStorage].some((storage) =>
                Object.values(storage).some((value) => value.includes(address)),
              ),
            originValue,
          ),
          false,
        );
        assert.equal(
          await page.locator("main").evaluate((el) => el.scrollWidth <= el.clientWidth),
          true,
        );
        if (shots)
          await page.screenshot({
            path: path.join(shots, "mcp-connection-keys-return-" + (mobile ? 390 : 1440) + ".png"),
          });
      }
      assert.deepEqual(events, { errors: [], writes: [], external: [] });
    },
  );
}

test("a published public HTTP endpoint exports both client formats without sending a credential", async (t) => {
  const endpoint = "http://192.0.2.10:8087/production_qa/mcp";
  const { page, labels, events } = await overview(t, { service: { endpoint_path: endpoint } });
  const panel = page.locator("#mcp-service-client-setup");
  await panel.getByText(endpoint, { exact: true }).waitFor();
  await panel.getByText(labels.httpHint, { exact: true }).waitFor();
  assert.ok((await panel.locator("pre").innerText()).includes(endpoint));
  await panel.getByRole("tab", { name: "Claude Code" }).click();
  assert.equal(
    JSON.parse(await panel.locator("pre").innerText()).mcpServers.production_qa.url,
    endpoint,
  );
  await panel.getByRole("tab", { name: labels.verifyTab }).click();
  await panel.getByText(labels.verifyHttpHint, { exact: true }).waitFor();
  assert.match(await panel.locator("pre").innerText(), / --probe-only$/);
  await panel.getByRole("tab", { name: labels.authenticateHttp, exact: true }).click();
  assert.match(await panel.locator("pre").innerText(), / --allow-plaintext-http$/);
  await panel.getByRole("tab", { name: labels.configureTab }).click();
  await panel.getByRole("tab", { name: labels.verifyTab }).click();
  assert.match(await panel.locator("pre").innerText(), / --probe-only$/);
  assert.deepEqual(events, { errors: [], writes: [], external: [] });
});
