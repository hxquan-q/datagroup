import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import ListPageShell from "../ListPageShell.vue";

const clean = (html: string) => html.replaceAll(/<!--.*?-->| data-v-[\da-f]+(?:="")?/g, "");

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

    const html = clean(await renderToString(app));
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

    const html = clean(await renderToString(app));
    expect(html).toContain("<header>Resource details</header><table>");
    expect(html).not.toContain("Default heading");
    expect(html).not.toContain("data-catalog-page");
  });

  it("opts dedicated directories into the catalog viewport without changing the heading", async () => {
    const app = createSSRApp(() => h(ListPageShell, { title: "Catalog", fillAvailable: true }));
    const html = clean(await renderToString(app));
    expect(html).toMatch(/data-catalog-page(?:="")?(?:\s|>)/);
    expect(html).toContain("<h1>Catalog</h1>");
  });
});
