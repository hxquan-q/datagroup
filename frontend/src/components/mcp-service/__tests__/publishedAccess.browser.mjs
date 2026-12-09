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

async function overview(t, { mobile = false, service: patch = {} } = {}) {
  const context = await browser.newContext({
    viewport: mobile ? { width: 390, height: 844 } : { width: 1366, height: 900 },
    colorScheme: mobile ? "dark" : "light",
    permissions: ["clipboard-read", "clipboard-write"],
  });
  t.after(() => context.close());
  const page = await context.newPage();
  page.setDefaultTimeout(30000);
  const events = { errors: [], writes: [], external: [] };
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
  await page.route("**/*", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    if (url.origin !== origin.origin) {
      events.external.push(url.hostname);
      return route.abort();
    }
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    if (req.method() !== "GET") events.writes.push(url.pathname);
    const data = {
      "/v1/auth/me": { id: "tester", name: "Tester" },
      "/v1/system/config": {},
      "/v1/assistant/access": { admin: false },
      "/v1/mcp-services/qa-service": service,
      "/v1/mcp-services/qa-service/diff": { has_changes: true, modified_components: ["TOOLS"] },
      "/v1/mcp-services/qa-service/prompts": [],
    };
    return route.fulfill({ json: data[url.pathname] || {} });
  });
  await page.goto(new URL("/mcp-services/qa-service", origin).href);
  await page.getByRole("heading", { name: labels.title }).waitFor();
  return { page, events, labels };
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
    await input.fill("http://remote.example.test");
    assert.equal(await input.getAttribute("aria-invalid"), "true");
    assert.equal(await download.count(), 0);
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
