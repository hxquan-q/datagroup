import { ElConfigProvider, ElContainer, ElMain } from "element-plus";
import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import AppShell from "../AppShell.vue";

async function renderShell(contentPaused = false) {
  const app = createSSRApp(() =>
    h(
      ElConfigProvider,
      { namespace: "ep" },
      {
        default: () =>
          h(
            AppShell,
            { contentPaused },
            {
              header: () => h("header", { id: "fixture-header" }, "Header"),
              navigation: () => h("nav", { id: "fixture-navigation" }, "Navigation"),
              default: () => h("article", { id: "fixture-content" }, "Route content"),
              auxiliary: () => h("aside", { id: "fixture-auxiliary" }, "Optional auxiliary"),
            },
          ),
      },
    ),
  );
  app.component("ElContainer", ElContainer);
  app.component("ElMain", ElMain);
  return (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
}

describe("AppShell", () => {
  it("mounts fixed application slots around a single real Element Plus main landmark", async () => {
    const html = await renderShell();
    expect(html.match(/<main\b/g)).toHaveLength(1);
    expect(html).toMatch(/class="[^"]*ep-container[^"]*"[^>]*data-app-shell/);
    expect(html).toMatch(
      /fixture-header.*fixture-navigation.*<main[^>]*id="main-content"[^>]*><article[^>]*id="fixture-content"[^>]*>.*<\/main>.*fixture-auxiliary/,
    );
    expect(html).not.toMatch(/<main[^>]*\binert\b/);
  });

  it("disables only the main reading area while the auxiliary content is active", async () => {
    const html = await renderShell(true);
    expect(html).toMatch(/<main[^>]*id="main-content"[^>]*\binert\b/);
    expect(html).not.toMatch(/<aside[^>]*\binert\b/);
  });

  it("has a single fixed shell state with no rail toggle", async () => {
    const html = await renderShell();
    expect(html).not.toMatch(/console-rail/);
    expect(html).not.toMatch(/\brail=/);
    expect(html).not.toMatch(/sidebar-toggle/);
  });
});
