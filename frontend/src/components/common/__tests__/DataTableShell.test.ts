import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import en from "~/locales/en";
import DataTableShell from "../DataTableShell.vue";

function render(props: Record<string, unknown>) {
  const app = createSSRApp(() =>
    h(DataTableShell, props, {
      default: () => h("div", { class: "marker-row" }, "ROW_CONTENT"),
    }),
  );
  app.use(createI18n({ legacy: false, locale: "en", messages: { en } }));
  app.directive("loading", {});
  return renderToString(app).then((html) =>
    html.replaceAll(/<!--.*?-->| data-v-[\da-f]+(?:="")?/g, ""),
  );
}

describe("DataTableShell", () => {
  it("renders slot content when no skeleton is requested", async () => {
    const html = await render({});

    expect(html).toContain("ROW_CONTENT");
    expect(html).not.toContain("data-table-skeleton");
  });

  it("replaces slot content with an accessible skeleton while loading", async () => {
    const html = await render({ skeleton: true, loading: true, viewportLabel: "Directory" });

    expect(html).toContain('class="data-table-skeleton"');
    expect(html).toContain('aria-busy="true"');
    expect(html).not.toContain("ROW_CONTENT");
  });

  it("shows a header and multiple placeholder rows in the skeleton", async () => {
    const html = await render({ skeleton: true, loading: true, viewportLabel: "Directory" });
    const rows = html.match(/data-table-skeleton-row/g) ?? [];

    expect(html).toContain("data-table-skeleton-header");
    expect(rows.length).toBeGreaterThanOrEqual(5);
  });
});
