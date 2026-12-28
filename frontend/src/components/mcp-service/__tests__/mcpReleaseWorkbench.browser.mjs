// Serve a production Vite build on loopback before running this fixture.
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";
import zh from "../../../locales/zh.ts";

import { browserOrigin } from "../../../../scripts/browser-origin.mjs";

const origin = browserOrigin(process.env.MCP_RELEASE_ORIGIN);
const beforeChanges = Boolean(process.env.MCP_RELEASE_BEFORE);
const scaleBefore = Boolean(process.env.MCP_RELEASE_SCALE_BEFORE);
const coverageBefore = Boolean(process.env.MCP_RELEASE_COVERAGE_BEFORE);
const shots = process.env.MCP_RELEASE_SHOTS;
let browser;
const service = {
  id: "multi",
  code: "multi-release",
  name: "Multi-subject manufacturing agent",
  status: "PUBLISHED",
  active_version_number: 7,
  endpoint_path: "/multi-release/mcp",
};
const assembly = {
  id: "assembly",
  name: "Assembly production across multiple workshops",
  datasource_id: "factory",
  datasource_name: "Operations warehouse",
};
const returns = {
  id: "returns",
  name: "Returns quality",
  datasource_id: "factory",
  datasource_name: "Operations warehouse",
};
const metric = {
  id: "metric-returned",
  subject_id: "returns",
  name: "Returned units",
  code: "returned_qty",
  data_source_id: "factory",
  revision: 3,
  fact_schema: "prod",
  fact_table_name: "returns",
  time_field: "received_at",
  measure_expression: "COUNT(*)",
};
const checkCase = {
  id: "returns-case",
  subject_id: "returns",
  name: "Count matches plan",
  metric_id: metric.id,
  question: "Count returned units",
  enabled: true,
  assertion_type: "ROW_COUNT",
  last_status: "FAIL",
  last_message: "Synthetic count did not match",
  last_run_at: "2026-12-08T09:00:00Z",
  last_metric_revision: 3,
  last_evidence: { returned_rows: 2, columns: ["rows"], sample_rows: [[2]] },
};
const resultPage = (data) => ({
  data,
  total: data.length,
  total_pages: data.length ? 1 : 0,
  page: 1,
  size: 100,
});
const issue = (code, resource_id = null) => ({
  code,
  resource_id,
  message: "Same server message does not identify a subject or case",
});

before(async () => {
  browser = await chromium.launch({ executablePath: process.env.MCP_RELEASE_CHROMIUM });
  if (shots) await mkdir(shots, { recursive: true });
});
after(() => browser?.close());

async function fixture(
  t,
  {
    mobile = false,
    sourceFailed = false,
    blocked = true,
    denied = false,
    typed = false,
    qualityDenied = false,
    runFailure = false,
    scopeDelay = 0,
    extraSubjects = 0,
    rateLimitCapacity = Infinity,
    serviceWarnings = [],
  } = {},
) {
  const context = await browser.newContext({
    viewport: { width: mobile ? 390 : 1440, height: mobile ? 844 : 900 },
    colorScheme: mobile ? "dark" : "light",
    reducedMotion: "reduce",
  });
  t.after(() => context.close());
  const page = await context.newPage();
  const locale = mobile ? zh : en;
  page.setDefaultTimeout(12000);
  await page.addInitScript(
    (lang) => {
      localStorage.setItem("locale", lang);
      localStorage.setItem("access_token", "synthetic-fixture");
    },
    mobile ? "zh" : "en",
  );
  const writes = [];
  const reads = [];
  const errors = [];
  let draftMetric = { ...metric };
  let qualityCase = { ...checkCase };
  let activeScopeReads = 0;
  let peakScopeReads = 0;
  let overBudget = 0;
  const scopeReadPaths = [];
  const waitForRequestCount = async (predicate) => {
    for (let i = 0; i < 150; i++) {
      if (predicate()) return;
      await new Promise((resolve) => setTimeout(resolve, 20));
    }
    throw new Error("Timed out waiting for the fixture request state");
  };
  const extra = Array.from({ length: extraSubjects }, (_, i) => ({
    id: `extra-${i + 1}`,
    name: `Workshop quality ${i + 1}`,
  }));
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/*", async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const method = req.method();
    if (url.origin !== origin.origin) return route.abort();
    if (!url.pathname.startsWith("/v1/")) return route.continue();
    const send = (data) => route.fulfill({ json: data });
    const fail = (status) =>
      route.fulfill({ status, json: { message: "Synthetic access or connection error" } });
    if (method !== "GET" && method !== "HEAD") writes.push([method, url.pathname, req.postData()]);
    else reads.push([method, url.pathname]);
    if (/^\/v1\/subjects\/[^/]+\/publish-check$/.test(url.pathname)) {
      scopeReadPaths.push(url.pathname);
      peakScopeReads = Math.max(peakScopeReads, ++activeScopeReads);
      const admitted = activeScopeReads <= rateLimitCapacity;
      if (!admitted) overBudget++;
      if (scopeDelay) await new Promise((resolve) => setTimeout(resolve, scopeDelay));
      activeScopeReads--;
      if (!admitted) return fail(429);
      if (url.pathname.includes("/extra-")) return send({ blockers: [], warnings: [] });
    }
    if (url.pathname === "/v1/auth/me") return send({ id: "test", name: "Tester", role: "ADMIN" });
    if (url.pathname === "/v1/mcp-services/multi") return send(service);
    if (url.pathname === "/v1/mcp-services/multi/publish-check")
      return send({
        blockers: [],
        warnings: serviceWarnings.map((code) => ({
          code,
          resource_id: "multi",
          message: "Service-level warning",
        })),
      });
    if (url.pathname === "/v1/mcp-services/multi/diff")
      return send({
        has_changes: true,
        active_version_number: 7,
        changes: [
          {
            object_type: "METRIC",
            object_name: "returned_qty",
            action: "MODIFIED",
            modified_by: "u-1",
            modified_by_name: "Alice",
            modified_at: "2026-12-06T02:03:00Z",
            before: { code: "returned_qty", measure_expression: "COUNT(*)", description: "Old" },
            after: { code: "returned_qty", measure_expression: "SUM(qty)", description: "Old" },
          },
        ],
      });
    if (url.pathname === "/v1/mcp-services/multi/snapshots")
      return send([
        {
          id: "s7",
          service_id: "multi",
          version_number: 7,
          release_note: "Fixture release",
          created_at: "2026-12-06T02:00:00Z",
        },
        {
          id: "s6",
          service_id: "multi",
          version_number: 6,
          release_note: "Prior release",
          created_at: "2026-12-02T02:00:00Z",
        },
      ]);
    if (url.pathname === "/v1/mcp-services/multi/data-scope") {
      if (sourceFailed) return fail(503);
      return send({
        items: [
          { scope_type: "SUBJECT", reference_id: assembly.id, reference_name: assembly.name },
          { scope_type: "SUBJECT", reference_id: returns.id, reference_name: returns.name },
          {
            scope_type: "DATA_SOURCE",
            reference_id: "direct",
            reference_name: "Supplier telemetry (direct scope)",
          },
          ...extra.map((subject) => ({
            scope_type: "SUBJECT",
            reference_id: subject.id,
            reference_name: subject.name,
          })),
        ],
        resolved_data_sources: [{ id: "factory", name: "Operations warehouse" }],
      });
    }
    if (url.pathname === "/v1/mcp-services/multi/tools") return send({ prebuilt: [], custom: [] });
    if (url.pathname === "/v1/mcp-services/multi/prompts") return send([]);
    if (url.pathname === "/v1/subjects/assembly/publish-check")
      return send({
        blockers: blocked ? [issue("VALIDATION_FAILED", typed ? "assembly-case" : null)] : [],
        warnings: [],
      });
    if (url.pathname === "/v1/subjects/returns/publish-check")
      return denied
        ? fail(403)
        : send({
            blockers: blocked
              ? [
                  ...(qualityCase.last_status === "PASS"
                    ? []
                    : [issue("VALIDATION_FAILED", typed ? "returns-case" : null)]),
                  ...(typed
                    ? [
                        issue("VALIDATION_FAILED", "assembly-case"),
                        issue("VALIDATION_FAILED", "redacted-case"),
                        issue("VALIDATION_FAILED", "missing-case"),
                      ]
                    : []),
                ]
              : [],
            warnings: [],
          });
    if (url.pathname === "/v1/subjects/returns") return send(returns);
    if (url.pathname === "/v1/subjects/assembly") return send(assembly);
    if (url.pathname === "/v1/subjects/assembly/validation-cases")
      return send(resultPage([{ ...checkCase, id: "assembly-case", subject_id: "assembly" }]));
    if (url.pathname === "/v1/subjects/returns/validation-cases") {
      if (qualityDenied) return fail(403);
      return send(
        resultPage([
          {
            ...qualityCase,
            stale: Boolean(
              qualityCase.last_status === "PASS" &&
              qualityCase.last_metric_revision &&
              qualityCase.last_metric_revision < draftMetric.revision,
            ),
          },
          ...(typed
            ? [
                {
                  ...checkCase,
                  id: "assembly-case",
                  name: "Wrong topic fixture",
                  subject_id: "assembly",
                },
                {
                  ...checkCase,
                  id: "redacted-case",
                  name: "Restricted fixture",
                  last_evidence: { result_redacted: true },
                },
              ]
            : []),
        ]),
      );
    }
    if (url.pathname === "/v1/subjects/returns/metrics") return send(resultPage([draftMetric]));
    if (url.pathname === "/v1/metrics/metric-returned" && method === "GET")
      return send(draftMetric);
    if (url.pathname === "/v1/metrics/metric-returned" && method === "PUT") {
      draftMetric = { ...draftMetric, ...req.postDataJSON(), revision: draftMetric.revision + 1 };
      return send({ id: draftMetric.id });
    }
    if (url.pathname === "/v1/validation-cases/returns-case/run" && method === "POST") {
      if (runFailure) {
        runFailure = false;
        return fail(503);
      }
      qualityCase = {
        ...qualityCase,
        last_status: "PASS",
        last_message: "Synthetic result now passes",
        last_metric_revision: draftMetric.revision,
        last_evidence: { returned_rows: 0, columns: ["rows"] },
      };
      return send(qualityCase);
    }
    if (url.pathname === "/v1/mcp-services") return send(resultPage([]));
    return send(resultPage([]));
  });
  return {
    page,
    locale,
    reads,
    writes,
    errors,
    scopeReadPaths,
    getPeakScopeReads: () => peakScopeReads,
    getOverBudgetReads: () => overBudget,
    waitForScopeReads: (count) => waitForRequestCount(() => scopeReadPaths.length >= count),
    waitForIdleScopes: () => waitForRequestCount(() => activeScopeReads === 0),
    failChecks: () => {
      sourceFailed = true;
    },
    allowChecks: () => {
      denied = false;
      sourceFailed = false;
    },
    open: (query = "") => page.goto(new URL("/mcp-services/multi/version" + query, origin).href),
  };
}

async function capture(page, label) {
  if (!shots) return;
  await page.locator(".ep-loading-mask:visible").first().waitFor({ state: "hidden" });
  await page.screenshot({
    path: path.join(shots, `mcp-release-${beforeChanges ? "before" : "after"}-${label}.png`),
    animations: "disabled",
  });
}

for (const mobile of [false, true]) {
  test(`service preflight shows distinct subjects and direct scopes at ${mobile ? 390 : 1440}px`, async (t) => {
    const f = await fixture(t, { mobile });
    const { page, locale } = f;
    const workbench = locale.mcpService.release.workbench ?? en.mcpService.release.workbench;
    await f.open();
    await page
      .getByRole("heading", { name: locale.mcpService.release.checkTitle, exact: true })
      .waitFor();
    if (beforeChanges) {
      await page
        .getByText(locale.mcpService.release.blockers.replace("{count}", "2"), { exact: true })
        .first()
        .waitFor();
      await capture(page, `scope-${mobile ? 390 : 1440}`);
      return;
    }
    const topicOne = page.getByRole("button", { name: new RegExp(assembly.name) });
    const topicTwo = page.getByRole("button", { name: new RegExp(returns.name) });
    const linkOne = page.getByRole("link", {
      name: workbench.subjectQualityNamed.replace("{name}", assembly.name),
      exact: true,
    });
    const linkTwo = page.getByRole("link", {
      name: workbench.subjectQualityNamed.replace("{name}", returns.name),
      exact: true,
    });
    await topicOne.waitFor();
    await topicTwo.waitFor();
    await page.getByText("Supplier telemetry (direct scope)", { exact: true }).waitFor();
    await linkOne.waitFor();
    assert.equal(
      new URL(await linkOne.getAttribute("href"), origin).pathname,
      "/subjects/assembly/validation",
    );
    await topicTwo.press("Enter");
    await linkTwo.waitFor();
    assert.equal(
      new URL(await linkTwo.getAttribute("href"), origin).pathname,
      "/subjects/returns/validation",
    );
    await capture(page, `scope-${mobile ? 390 : 1440}`);
    const publish = page.getByRole("button", {
      name: locale.mcpService.release.publishNew,
      exact: true,
    });
    assert.equal(await publish.isDisabled(), true);
    assert.equal(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      true,
    );
    await linkTwo.press("Enter");
    await page.getByRole("button", { name: checkCase.name, exact: true }).waitFor();
    assert.deepEqual(f.errors, []);
    assert.deepEqual(f.writes, []);
  });
}

if (!beforeChanges) {
  test("a partial report preserves readable subjects and blocks publish until a confirmed refresh", async (t) => {
    const f = await fixture(t, { blocked: false, denied: true });
    const { page, locale } = f;
    const workbench = locale.mcpService.release.workbench;
    await f.open();
    await page.getByText(workbench.partial, { exact: true }).waitFor();
    await page.getByRole("button", { name: new RegExp(assembly.name) }).waitFor();
    const deniedTitle = page.getByRole("button", { name: new RegExp(returns.name) });
    assert.match(await deniedTitle.innerText(), new RegExp(workbench.subjectUnknown));
    assert.equal(await page.locator("a[href^='/subjects/returns/']").count(), 0);
    const publish = page.getByRole("button", {
      name: locale.mcpService.release.publishNew,
      exact: true,
    });
    assert.equal(await publish.isDisabled(), true);
    f.allowChecks();
    await page.getByRole("button", { name: workbench.refresh, exact: true }).press("Enter");
    await page.waitForFunction(
      (label) =>
        Array.from(document.querySelectorAll("button")).some(
          (btn) => btn.textContent.trim() === label && !btn.disabled,
        ),
      locale.mcpService.release.publishNew,
    );
    assert.deepEqual(f.writes, []);
  });

  test("total preflight failure cannot re-enable publishing or pretend an existing snapshot is gone", async (t) => {
    const f = await fixture(t, { sourceFailed: true });
    const { page, locale } = f;
    const workbench = locale.mcpService.release.workbench;
    await f.open();
    await page.getByText(workbench.checkFailed, { exact: true }).waitFor();
    await page.getByText("Fixture release", { exact: true }).waitFor();
    assert.equal(
      await page
        .getByRole("button", { name: locale.mcpService.release.publishNew, exact: true })
        .isDisabled(),
      true,
    );
    f.allowChecks();
    await page.getByRole("button", { name: workbench.retry, exact: true }).press("Enter");
    await page.getByRole("button", { name: new RegExp(returns.name) }).waitFor();
    assert.deepEqual(f.writes, []);
  });

  test("a complete clean report offers publish controls to administrators", async (t) => {
    const f = await fixture(t, { blocked: false });
    await f.open();
    await f.page.getByRole("button", { name: new RegExp(returns.name) }).waitFor();
    assert.equal(
      await f.page
        .getByRole("button", { name: f.locale.mcpService.release.publishNew, exact: true })
        .count(),
      1,
    );
    assert.equal(
      await f.page.getByText(f.locale.mcpService.release.workbench.noEdit, { exact: true }).count(),
      0,
    );
    assert.deepEqual(f.writes, []);
  });
}

if (!beforeChanges) {
  for (const mobile of [false, true]) {
    test(`exact service evidence is scoped to the confirmed case and returns to the same service at ${mobile ? 390 : 1440}px`, async (t) => {
      const f = await fixture(t, { mobile, typed: true });
      const { page, locale } = f;
      const copy = locale.mcpService.release.workbench;
      const evidence = page.getByRole("link", {
        name: copy.subjectCase.replace("{name}", checkCase.name),
        exact: true,
      });
      await f.open("?mcp_q=operations");
      await evidence.waitFor();
      assert.equal(
        new URL(await evidence.getAttribute("href"), origin).searchParams.get("case_selected"),
        "assembly-case",
      );
      const wrong = page.locator(
        "a[href*='case_selected=redacted-case'], a[href*='case_selected=missing-case']",
      );
      const returnsGroup = page.getByRole("button", { name: new RegExp(returns.name) });
      await returnsGroup.press("Enter");
      await page.waitForURL((url) => url.searchParams.get("mcp_release_subject") === "returns");
      await evidence.waitFor();
      assert.equal(
        new URL(await evidence.getAttribute("href"), origin).searchParams.get("case_selected"),
        "returns-case",
      );
      assert.equal(await wrong.count(), 0);
      assert.equal(await page.getByRole("link", { name: /Wrong topic fixture/ }).count(), 0);
      await capture(page, `evidence-${mobile ? 390 : 1440}`);
      await evidence.press("Enter");
      const drawer = page.getByRole("dialog", { name: checkCase.name, exact: true });
      await drawer.getByText(checkCase.last_message, { exact: true }).waitFor();
      const editMetric = drawer.getByRole("link", {
        name: locale.validation.recheck.editMetric,
        exact: true,
      });
      await editMetric.waitFor();
      assert.equal(await editMetric.count(), 1);
      await drawer.getByRole("link", { name: copy.backToService, exact: true }).press("Enter");
      await returnsGroup.waitFor();
      assert.equal(await returnsGroup.getAttribute("aria-expanded"), "true");
      assert.equal(new URL(page.url()).pathname, "/mcp-services/multi/version");
      assert.equal(new URL(page.url()).searchParams.get("mcp_q"), "operations");
      assert.equal(new URL(page.url()).searchParams.get("case_selected"), null);
      assert.deepEqual(f.writes, []);
    });
  }

  test("a denied case list never offers a subject quality link just from a reported case ID", async (t) => {
    const f = await fixture(t, { typed: true, qualityDenied: true });
    const { page, locale } = f;
    const copy = locale.mcpService.release.workbench;
    await f.open("?mcp_release_subject=returns");
    await page.getByText(copy.qualityUnverified, { exact: true }).waitFor();
    assert.equal(await page.locator("a[href^='/subjects/returns/validation']").count(), 0);
    assert.deepEqual(f.writes, []);
  });
}

if (!beforeChanges) {
  for (const mobile of [false, true]) {
    test(`service release → saved correction → manual retry → fresh preflight and focus at ${mobile ? 390 : 1440}px`, async (t) => {
      const f = await fixture(t, { mobile, typed: true, runFailure: true });
      const { page, locale } = f;
      const copy = locale.mcpService.release.workbench;
      await f.open("?mcp_q=operations&mcp_release_subject=returns");
      const topic = page.getByRole("button", { name: new RegExp(returns.name) });
      const exactEvidence = page.getByRole("link", {
        name: copy.subjectCase.replace("{name}", checkCase.name),
        exact: true,
      });
      await exactEvidence.press("Enter");
      const drawer = page.getByRole("dialog", { name: checkCase.name, exact: true });
      await drawer.getByText(checkCase.last_message, { exact: true }).waitFor();
      await drawer
        .getByRole("link", { name: locale.validation.recheck.editMetric, exact: true })
        .press("Enter");
      await page
        .getByRole("tab", { name: locale.metric.editor.calculationTab, exact: true })
        .press("Enter");
      await page.locator("#metric-field-measure").fill("COUNT(defect_id)");
      await page.getByRole("button", { name: locale.common.save, exact: true }).press("Enter");
      await drawer.getByText(locale.validation.recheck.changed, { exact: true }).waitFor();
      assert.deepEqual(
        f.writes.map(([method, url]) => [method, url]),
        [["PUT", "/v1/metrics/metric-returned"]],
      );
      assert.equal(JSON.parse(f.writes[0][2]).measure_expression, "COUNT(defect_id)");

      const rerun = drawer.getByRole("button", {
        name: locale.validation.recheck.runAgain,
        exact: true,
      });
      await rerun.press("Enter");
      await drawer.getByText("Synthetic access or connection error", { exact: true }).waitFor();
      await drawer.getByText(checkCase.last_message, { exact: true }).waitFor();
      await rerun.press("Enter");
      await drawer.getByText("Synthetic result now passes", { exact: true }).waitFor();
      const previousReads = f.reads.filter(
        ([, url]) => url === "/v1/subjects/returns/publish-check",
      ).length;
      await drawer.getByRole("link", { name: copy.backToService, exact: true }).press("Enter");
      await page.waitForFunction(
        () => document.activeElement?.getAttribute("data-release-selected") === "true",
      );
      assert.equal(await topic.evaluate((element) => element === document.activeElement), true);
      assert.equal(new URL(page.url()).hash, "#mcp-release-preflight");
      assert.equal(new URL(page.url()).searchParams.get("mcp_q"), "operations");
      assert.ok(
        f.reads.filter(([, url]) => url === "/v1/subjects/returns/publish-check").length >
          previousReads,
      );
      assert.equal(await exactEvidence.count(), 0);
      await page
        .getByText(locale.mcpService.release.blockers.replace("{count}", "4"), { exact: true })
        .waitFor();
      await page.getByText("Fixture release", { exact: true }).waitFor();
      await capture(page, `recheck-${mobile ? 390 : 1440}`);
      assert.equal(
        await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
        true,
      );
      assert.deepEqual(
        f.writes.map(([method, url]) => [method, url]),
        [
          ["PUT", "/v1/metrics/metric-returned"],
          ["POST", "/v1/validation-cases/returns-case/run"],
          ["POST", "/v1/validation-cases/returns-case/run"],
        ],
      );
      assert.deepEqual(f.errors, []);
    });
  }

  test("cached report becomes a read-only snapshot after refresh fails, and explicit retry restores scope", async (t) => {
    const f = await fixture(t, { typed: true });
    const { page, locale } = f;
    const copy = locale.mcpService.release.workbench;
    const evidence = page.getByRole("link", {
      name: copy.subjectCase.replace("{name}", checkCase.name),
      exact: true,
    });
    await f.open("?mcp_release_subject=returns");
    await evidence.waitFor();
    f.failChecks();
    await page.getByRole("button", { name: copy.refresh, exact: true }).press("Enter");
    await page.getByText(copy.previous, { exact: true }).waitFor();
    await page.getByRole("button", { name: new RegExp(returns.name) }).waitFor();
    assert.equal(await evidence.count(), 0);
    assert.equal(
      await page
        .getByRole("button", { name: locale.mcpService.release.publishNew, exact: true })
        .isDisabled(),
      true,
    );
    f.allowChecks();
    await page.getByRole("button", { name: copy.retry, exact: true }).press("Enter");
    await evidence.waitFor();
    assert.equal(new URL(page.url()).searchParams.get("mcp_release_subject"), "returns");
    assert.deepEqual(f.writes, []);
  });

  test("administrators can read stable versions, refresh and keep publish and rollback controls", async (t) => {
    const f = await fixture(t, { typed: true });
    const { page, locale } = f;
    const copy = locale.mcpService.release.workbench;
    await f.open();
    await page.getByText(copy.noEdit, { exact: true }).waitFor({ state: "hidden" });
    await page.getByText("Prior release", { exact: true }).waitFor();
    await page.getByRole("button", { name: /s6/ }).waitFor();
    assert.equal(
      await page
        .getByRole("button", { name: locale.mcpService.release.publishNew, exact: true })
        .count(),
      1,
    );
    const recent = f.reads.length;
    await page.getByRole("button", { name: copy.refresh, exact: true }).press("Enter");
    await page
      .getByRole("link", { name: copy.subjectCase.replace("{name}", checkCase.name), exact: true })
      .waitFor();
    assert.ok(f.reads.length > recent);
    assert.deepEqual(f.writes, []);
  });
}

test("multi-subject partial retry baseline or scoped retry preserves healthy evidence and never publishes", async (t) => {
  const f = await fixture(t, { typed: true, denied: true, scopeDelay: 350, extraSubjects: 4 });
  const { page, locale } = f;
  const copy = locale.mcpService.release.workbench;
  await f.open();
  await page.getByText(copy.partial, { exact: true }).waitFor();
  const healthy = page.getByRole("link", {
    name: copy.subjectCase.replace("{name}", checkCase.name),
    exact: true,
  });
  await healthy.waitFor();
  const before = f.scopeReadPaths.length;
  const scopeReadsBefore = f.reads.filter(([, key]) =>
    key.includes("/mcp-services/multi/data-scope"),
  ).length;
  f.allowChecks();
  const retry = page.getByRole("button", {
    name: scaleBefore ? copy.refresh : copy.retryFailed.replace("{count}", "1"),
    exact: true,
  });
  await retry.press("Enter");
  await page.waitForFunction(() => Boolean(document.querySelector('[role="status"]')?.textContent));
  if (scaleBefore) {
    await healthy.waitFor({ state: "hidden" });
    await healthy.waitFor();
    assert.equal(f.scopeReadPaths.length - before, 6);
    assert.equal(
      f.reads.filter(([, key]) => key.includes("/mcp-services/multi/data-scope")).length -
        scopeReadsBefore,
      1,
    );
    t.diagnostic(
      "Baseline refresh fetched 6 subject reports + service scope, temporarily hiding healthy evidence.",
    );
  } else {
    await healthy.waitFor();
    await page
      .getByRole("status")
      .getByText(copy.retrySucceeded, { exact: true })
      .first()
      .waitFor();
    assert.deepEqual(f.scopeReadPaths.slice(before), ["/v1/subjects/returns/publish-check"]);
    assert.equal(
      f.reads.filter(([, key]) => key.includes("/mcp-services/multi/data-scope")).length -
        scopeReadsBefore,
      0,
    );
    assert.equal(
      await page
        .getByRole("button", { name: locale.mcpService.release.publishNew, exact: true })
        .isDisabled(),
      true,
    );
  }
  assert.deepEqual(f.writes, []);
});

test("multi-subject initial preflight measures actual maximum simultaneous subject reads", async (t) => {
  const f = await fixture(t, { extraSubjects: 12, scopeDelay: 220 });
  await f.open();
  await f.page.getByRole("button", { name: /Workshop quality 12/ }).waitFor();
  assert.equal(f.scopeReadPaths.length, 14);
  const peak = f.getPeakScopeReads();
  t.diagnostic(`observed peak: ${peak} of 14 subject GETs`);
  if (scaleBefore) assert.ok(peak > 4);
  else assert.equal(peak, 4);
  assert.deepEqual(f.writes, []);
});

if (!scaleBefore) {
  test("recovering the last failed subject restores focus but requires one explicit complete refresh to publish", async (t) => {
    const f = await fixture(t, { blocked: false, denied: true, extraSubjects: 2, scopeDelay: 150 });
    const { page, locale } = f;
    const copy = locale.mcpService.release.workbench;
    await f.open();
    const failedGroup = page.getByRole("button", { name: new RegExp(returns.name) });
    await failedGroup.waitFor();
    assert.equal(await failedGroup.getAttribute("aria-expanded"), "true");
    const publish = page.getByRole("button", {
      name: locale.mcpService.release.publishNew,
      exact: true,
    });
    const refresh = page.getByRole("button", { name: copy.refresh, exact: true });
    f.allowChecks();
    await page
      .getByRole("button", { name: copy.retryFailed.replace("{count}", "1"), exact: true })
      .press("Enter");
    await page.getByText(copy.needsCompletePreflight, { exact: true }).waitFor();
    assert.equal(await failedGroup.getAttribute("aria-expanded"), "true");
    assert.equal(await publish.isDisabled(), true);
    assert.equal(await refresh.evaluate((control) => document.activeElement === control), true);
    const previous = f.scopeReadPaths.length;
    await page.keyboard.press("Enter");
    await page.waitForFunction(
      (label) =>
        Array.from(document.querySelectorAll("button")).some(
          (control) => control.textContent.trim() === label && !control.disabled,
        ),
      locale.mcpService.release.publishNew,
    );
    assert.equal(f.scopeReadPaths.length - previous, 4);
    assert.deepEqual(f.writes, []);
  });
}

test("large-scope capacity model verifies a limited GET budget prevents spurious incomplete reports", async (t) => {
  const f = await fixture(t, {
    blocked: false,
    extraSubjects: 12,
    scopeDelay: 130,
    rateLimitCapacity: 4,
  });
  const copy = f.locale.mcpService.release.workbench;
  await f.open();
  await f.page.getByRole("button", { name: /Workshop quality 12/ }).waitFor();
  assert.equal(f.scopeReadPaths.length, 14);
  if (scaleBefore) {
    await f.page.getByText(copy.partial, { exact: true }).waitFor();
    assert.equal(f.getOverBudgetReads(), 10);
    t.diagnostic(
      "Capacity-four synthetic service: 10 of 14 concurrent reads exceeded the budget and produced 429s.",
    );
  } else {
    await f.page.getByRole("status").getByText(copy.noBlockers, { exact: true }).waitFor();
    assert.equal(f.getPeakScopeReads(), 4);
    assert.equal(f.getOverBudgetReads(), 0);
  }
  assert.deepEqual(f.writes, []);
});

if (!scaleBefore) {
  test("leaving the release view cancels unstarted subject reads and never paints the old report", async (t) => {
    const f = await fixture(t, { extraSubjects: 12, scopeDelay: 720 });
    await f.open();
    await f.waitForScopeReads(4);
    const progress = f.locale.mcpService.release.workbench.subjectReads
      .replace("{done}", "0")
      .replace("{total}", "14");
    await f.page.getByRole("status").getByText(progress, { exact: true }).waitFor();
    await f.page
      .getByRole("link", { name: f.locale.mcpService.tab.overview, exact: true })
      .press("Enter");
    await f.page.waitForURL("**/mcp-services/multi");
    await f.waitForIdleScopes();
    assert.equal(f.scopeReadPaths.length, 4);
    assert.equal(await f.page.locator("#mcp-release-preflight").count(), 0);
    assert.deepEqual(f.writes, []);
  });
}

test("pending changes list type, object, action, actor and time and open a before/after comparison", async (t) => {
  const f = await fixture(t, { blocked: false });
  const { page, locale } = f;
  const copy = locale.mcpService.release;
  await f.open();
  await page.getByRole("heading", { name: copy.changesTitle, exact: true }).waitFor();
  const row = page.locator("[data-release-card='changes'] tbody tr").first();
  await row.waitFor();
  const cells = (await row.locator("td").allInnerTexts()).map((text) => text.trim());
  assert.equal(cells[0], copy.components.METRICS);
  assert.equal(cells[1], "returned_qty");
  assert.equal(cells[2], copy.kinds.modified);
  assert.equal(cells[3], "Alice");
  assert.ok(cells[4].length > 0);
  assert.equal(cells[5], copy.showCompare);
  const toggle = row.getByRole("button", { name: copy.showCompare, exact: true });
  assert.equal(await toggle.getAttribute("aria-expanded"), "false");
  await toggle.press("Enter");
  const hide = page.getByRole("button", { name: copy.hideCompare, exact: true });
  await hide.waitFor();
  assert.equal(await hide.getAttribute("aria-expanded"), "true");
  const detail = page.locator("[data-release-card='changes'] .release-diff");
  await detail.waitFor();
  assert.equal(await detail.getByText(copy.fields.measure_expression, { exact: true }).count(), 1);
  assert.equal(await detail.getByText(copy.fields.description, { exact: true }).count(), 0);
  assert.equal(await detail.getByText("COUNT(*)", { exact: true }).count(), 1);
  assert.equal(await detail.getByText("SUM(qty)", { exact: true }).count(), 1);
  assert.equal(await detail.getByText(copy.before, { exact: true }).count(), 1);
  assert.equal(await detail.getByText(copy.after, { exact: true }).count(), 1);
  await hide.press("Enter");
  await detail.waitFor({ state: "hidden" });
  assert.deepEqual(f.errors, []);
  assert.deepEqual(f.writes, []);
});

test("service-level release checks come from the service publish-check endpoint", async (t) => {
  const f = await fixture(t, {
    blocked: false,
    serviceWarnings: ["WRITE_TOOLS_ENABLED", "PERMISSION_DIMENSION_SQL_BYPASS"],
  });
  const { page, locale } = f;
  const copy = locale.mcpService.release;
  await f.open();
  await page.getByText(copy.codes.WRITE_TOOLS_ENABLED, { exact: true }).waitFor();
  await page.getByText(copy.codes.PERMISSION_DIMENSION_SQL_BYPASS, { exact: true }).waitFor();
  const links = page.locator("[data-release-card='preflight'] .check-fix");
  assert.equal(await links.count(), 2);
  for (const link of await links.all()) {
    assert.equal(
      new URL(await link.getAttribute("href"), origin).pathname,
      "/mcp-services/multi/tools",
    );
  }
  assert.equal(
    f.reads.some(([, url]) => url === "/v1/mcp-services/multi/tools"),
    false,
  );
  assert.equal(
    f.reads.filter(([, url]) => url === "/v1/mcp-services/multi/publish-check").length > 0,
    true,
  );
  assert.deepEqual(f.errors, []);
  assert.deepEqual(f.writes, []);
});

for (const mobile of [false, true]) {
  test(`large-scope coverage keeps exact evidence and keyboard return at ${mobile ? 390 : 1440}px`, async (t) => {
    const f = await fixture(t, {
      mobile,
      typed: true,
      extraSubjects: 12,
      scopeDelay: 90,
    });
    const { page, locale } = f;
    const copy = locale.mcpService.release.workbench;
    await f.open("?mcp_q=wide+scope&mcp_release_subject=returns");
    const target = page.getByRole("link", {
      name: copy.subjectCase.replace("{name}", checkCase.name),
      exact: true,
    });
    await target.waitFor();
    const coverage = copy.subjectCoverage.replace("{available}", "14").replace("{total}", "14");
    const label = `large-${coverageBefore ? "before" : "after"}-${mobile ? 390 : 1440}`;
    if (coverageBefore) {
      assert.equal(await page.getByText(coverage, { exact: true }).count(), 0);
      await capture(page, label);
      return;
    }
    await f.waitForScopeReads(14);
    await f.waitForIdleScopes();
    await page.locator("[data-release-refresh]:not([disabled])").waitFor();
    assert.equal(f.scopeReadPaths.length, 14);
    assert.equal(f.getPeakScopeReads(), 4);
    await target.press("Enter");
    const evidence = page.getByRole("dialog", { name: checkCase.name, exact: true });
    await evidence.getByText(checkCase.last_message, { exact: true }).waitFor();
    assert.equal(new URL(page.url()).searchParams.get("case_selected"), checkCase.id);
    await evidence.getByRole("link", { name: copy.backToService, exact: true }).press("Enter");
    const chosen = page.getByRole("button", { name: new RegExp(returns.name) });
    await page.waitForFunction(
      () => document.activeElement?.getAttribute("data-release-selected") === "true",
    );
    await f.waitForScopeReads(28);
    await f.waitForIdleScopes();
    await page.locator("[data-release-refresh]:not([disabled])").waitFor();
    assert.equal(await chosen.evaluate((el) => el === document.activeElement), true);
    assert.equal(new URL(page.url()).searchParams.get("mcp_q"), "wide scope");
    assert.equal(f.scopeReadPaths.length, 28);
    assert.equal(f.getPeakScopeReads(), 4);
    await capture(page, label);
    assert.equal(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      true,
    );
    assert.deepEqual(f.writes, []);
  });

  test(`targeted partial retry at ${mobile ? 390 : 1440}px preserves the active healthy evidence and only refetches one subject`, async (t) => {
    const f = await fixture(t, {
      mobile,
      typed: true,
      denied: true,
      extraSubjects: 12,
      scopeDelay: 230,
    });
    const { page, locale } = f;
    const copy = locale.mcpService.release.workbench;
    await f.open("?mcp_release_subject=assembly");
    const healthy = page.getByRole("link", {
      name: copy.subjectCase.replace("{name}", checkCase.name),
      exact: true,
    });
    await healthy.waitFor();
    assert.equal(f.scopeReadPaths.length, 14);
    await page
      .getByText(copy.subjectCoverage.replace("{available}", "13").replace("{total}", "14"), {
        exact: true,
      })
      .waitFor();
    const linkNode = await healthy.elementHandle();
    const oldServiceReads = f.reads.filter(
      ([, url]) => url === "/v1/mcp-services/multi/data-scope",
    ).length;
    f.allowChecks();
    await page
      .getByRole("button", { name: copy.retryFailed.replace("{count}", "1"), exact: true })
      .press("Enter");
    await healthy.focus();
    await page
      .getByRole("button", { name: copy.retryFailed.replace("{count}", "1"), exact: true })
      .waitFor({ state: "detached" });
    await f.waitForScopeReads(15);
    await f.waitForIdleScopes();
    assert.equal(
      await linkNode.evaluate((el) => el.isConnected && document.activeElement === el),
      true,
    );
    assert.equal(new URL(page.url()).searchParams.get("mcp_release_subject"), "assembly");
    assert.deepEqual(f.scopeReadPaths.slice(14), ["/v1/subjects/returns/publish-check"]);
    assert.equal(
      f.reads.filter(([, url]) => url === "/v1/mcp-services/multi/data-scope").length,
      oldServiceReads,
    );
    assert.deepEqual(f.writes, []);
    assert.equal(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      true,
    );
  });
}
