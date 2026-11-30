import { describe, expect, it } from "vitest";
import { createSSRApp, defineComponent, h } from "vue";
import { createI18n } from "vue-i18n";
import { renderToString } from "vue/server-renderer";
import en from "~/locales/en";
import SubjectObjectTree from "../SubjectObjectTree.vue";

describe("SubjectObjectTree", () => {
  it("marks the active route in desktop navigation and keeps all objects available on mobile", async () => {
    const app = createSSRApp(() =>
      h(SubjectObjectTree, {
        nodes: [
          { key: "basic", label: "Overview" },
          { key: "tables", label: "Tables", count: 0 },
          { key: "terms", label: "Terms", count: 12 },
        ],
        active: "terms",
      }),
    );
    app.use(
      createI18n({
        legacy: false,
        locale: "en",
        messages: { en },
      }),
    );
    app.component("ElInput", defineComponent({ render: () => h("input") }));
    const html = (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
    expect(html).toContain('aria-expanded="true"');
    expect(html).toMatch(/aria-current="page"[^>]*><span[^>]*>Terms<\/span><span[^>]*>12<\/span>/);
    expect(html).toMatch(/<option value="tables"[^>]*>Tables \(0\)<\/option>/);
    expect(html).toMatch(/<option value="terms"[^>]*selected[^>]*>Terms \(12\)<\/option>/);
  });
});
