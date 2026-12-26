// Run against a local production preview with node --test.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { chromium } from "playwright";
import en from "../../../locales/en.ts";

const origin = new URL(process.env.DATASOURCE_SAVE_ORIGIN || "http://127.0.0.1:5173");
assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname));
const root = "/v1/data-sources";
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.DATASOURCE_SAVE_CHROMIUM });
});
after(() => browser?.close());

async function fixture(t, { firstSucceeds }) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  t.after(() => context.close());
  const page = await context.newPage();
  const release = Promise.withResolvers();
  const firstSaved = Promise.withResolvers();
  const refreshed = Promise.withResolvers();
  t.after(() => release.resolve());
  const saves = [];
  let firstReturned = false;
  const sources = ["a", "b"].map((id) => ({
    id,
    name: `Source ${id.toUpperCase()}`,
    type: "MYSQL",
    username: `user_${id}`,
    jdbc_url: `jdbc:mysql://127.0.0.1:3306/source_${id}`,
    default_schema: "sample",
    updated_at: "2026-12-01T01:00:00Z",
  }));
  await page.addInitScript(() => {
    localStorage.setItem("access_token", "saving-browser-fixture");
    localStorage.setItem("locale", "en");
    localStorage.setItem("xiaoai.datasources.view", "table");
  });
  await page.route("**/v1/**", async (route) => {
    const request = route.request();
    const { pathname } = new URL(request.url());
    const json = (data) => route.fulfill({ json: data });
    if (pathname === "/v1/auth/me") return json({ id: "editor", name: "Editor", role: "ADMIN" });
    if (pathname === "/v1/system/config")
      return json({ supported_database_types: [{ type: "MYSQL", label: "MySQL" }] });
    if (pathname === root && request.method() === "GET") {
      if (firstReturned) refreshed.resolve();
      return json({ data: sources, total: sources.length });
    }
    if (request.method() === "PUT" && /^\/v1\/data-sources\/[ab]$/.test(pathname)) {
      const id = pathname.split("/").at(-1);
      const payload = request.postDataJSON();
      saves.push({ id, name: payload.name, username: payload.username });
      if (id === "a") {
        firstSaved.resolve();
        await release.promise;
        firstReturned = true;
        if (!firstSucceeds)
          return route.fulfill({ status: 400, json: { message: "Old save failed" } });
      }
      Object.assign(
        sources.find((source) => source.id === id),
        payload,
      );
      return json({ id });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(new URL("/datasources", origin).href);
  const dialog = page.getByRole("dialog", { name: en.datasource.editTitle });
  const name = dialog.getByPlaceholder(en.common.placeholder.name);
  const user = dialog.getByPlaceholder(en.common.username, { exact: true });
  const update = dialog.getByRole("button", { name: en.common.update, exact: true });
  async function open(title) {
    await page
      .getByRole("button", {
        name: en.datasource.catalog.rowActions.replace("{name}", title),
        exact: true,
      })
      .click();
    await page.getByRole("menuitem", { name: en.common.edit, exact: true }).click();
    await dialog.waitFor();
  }
  await open("Source A");
  await name.fill("Revised A");
  await update.click();
  await firstSaved.promise;
  await dialog.getByRole("button", { name: en.common.cancel, exact: true }).click();
  await dialog.waitFor({ state: "hidden" });
  await open("Source B");
  await name.fill("Revised B");
  return { dialog, name, page, refreshed, release, saves, update, user };
}

test("a completed save refreshes the list without closing or changing a different edit", async (t) => {
  const { dialog, name, page, refreshed, release, saves, update, user } = await fixture(t, {
    firstSucceeds: true,
  });
  release.resolve();
  await refreshed.promise;
  await page.getByText("Revised A", { exact: true }).waitFor();
  assert.equal(await dialog.isVisible(), true, "the newer dialog remains open");
  assert.equal(await name.inputValue(), "Revised B");
  assert.equal(await user.inputValue(), "user_b");
  assert.equal(await page.getByText(en.common.saveSuccess, { exact: true }).count(), 0);

  await update.click();
  await dialog.waitFor({ state: "hidden" });
  await page.getByText("Revised B", { exact: true }).waitFor();
  assert.deepEqual(saves, [
    { id: "a", name: "Revised A", username: "user_a" },
    { id: "b", name: "Revised B", username: "user_b" },
  ]);
});

test("a failed old save cannot appear as the newly opened source's error", async (t) => {
  const { dialog, name, page, release, saves, update, user } = await fixture(t, {
    firstSucceeds: false,
  });
  const replied = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname === `${root}/a` && response.request().method() === "PUT",
  );
  release.resolve();
  await replied;
  // The old implementation disables this button until the previous request's catch/finally.
  await update.evaluate(
    (button) =>
      new Promise((resolve) => {
        const poll = () =>
          button.disabled ? requestAnimationFrame(poll) : requestAnimationFrame(resolve);
        poll();
      }),
  );
  assert.equal(await dialog.getByRole("alert").count(), 0);
  assert.equal(await name.inputValue(), "Revised B");
  assert.equal(await user.inputValue(), "user_b");
  await update.click();
  await dialog.waitFor({ state: "hidden" });
  assert.deepEqual(
    saves.map(({ id }) => id),
    ["a", "b"],
  );
});
