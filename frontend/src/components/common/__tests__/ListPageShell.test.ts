import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import ListPageShell from "../ListPageShell.vue";

describe("ListPageShell", () => {
  it("groups list actions in the page heading before the table", async () => {
    const app = createSSRApp(() =>
      h(
        ListPageShell,
        { title: "Data Sources", description: "Manage connections" },
        {
          actions: () => h("button", "Create"),
          default: () => h("table"),
        },
      ),
    );

    const html = (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
    expect(html).toContain('class="list-page table-page"');
    expect(html).toMatch(
      /<header[^>]*><div><h1>Data Sources<\/h1><p>Manage connections<\/p><\/div><div[^>]*><button>Create<\/button><\/div><\/header><table>/,
    );
  });

  it("allows detail pages to supply their own breadcrumb heading", async () => {
    const app = createSSRApp(() =>
      h(
        ListPageShell,
        { title: "Default heading" },
        {
          heading: () => h("header", "Resource details"),
          default: () => h("table"),
        },
      ),
    );

    const html = (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
    expect(html).toContain("<header>Resource details</header><table>");
    expect(html).not.toContain("Default heading");
  });
});
