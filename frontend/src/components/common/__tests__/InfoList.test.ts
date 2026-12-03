import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import en from "~/locales/en";
import InfoList, { type InfoListItem } from "../InfoList.vue";

function render(items: InfoListItem[], slots: Record<string, () => unknown> = {}) {
  const app = createSSRApp(() => h(InfoList, { items, layout: "inline" }, slots));
  app.use(createI18n({ legacy: false, locale: "en", messages: { en } }));
  return renderToString(app).then((html) => html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, ""));
}

describe("InfoList", () => {
  it("shows monospace values with a named copy action", async () => {
    const html = await render([
      { key: "id", label: "Service ID", value: "5604e51b", mono: true, copyable: true },
    ]);
    expect(html).toContain('data-layout="inline"');
    expect(html).toContain("<dt>Service ID</dt>");
    expect(html).toMatch(/class="[^"]*font-mono[^"]*" title="5604e51b"/);
    expect(html).toContain('aria-label="Copy Service ID"');
  });

  it("shows a dash and no copy action for an empty value", async () => {
    const html = await render([{ key: "path", label: "Path", value: null, copyable: true }]);
    expect(html).toContain('title="—"');
    expect(html).not.toContain("copy-button");
  });

  it("lets a slot named after the item key replace the value", async () => {
    const html = await render([{ key: "status", label: "Status", value: "PUBLISHED" }], {
      status: () => h("strong", "Published"),
    });
    expect(html).toContain("<dd><strong>Published</strong></dd>");
  });
});
