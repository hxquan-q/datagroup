import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import en from "~/locales/en";
import FormActionBar from "../FormActionBar.vue";

function render(props: Record<string, unknown>) {
  const app = createSSRApp(() => h(FormActionBar, props, () => h("button", "Save")));
  app.use(createI18n({ legacy: false, locale: "en", messages: { en } }));
  return renderToString(app).then((html) => html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, ""));
}

describe("FormActionBar", () => {
  it("keeps the unsaved hint beside the actions and the timestamp at the end", async () => {
    const html = await render({ dirty: true, updatedAt: null });
    expect(html).toMatch(
      /form-action-bar-main[^>]*><button>Save<\/button><span class="form-action-bar-dirty" role="status">/,
    );
    expect(html).toContain("Unsaved changes");
    expect(html).toContain("Last modified: -");
  });

  it("omits the hint and timestamp when neither applies", async () => {
    const html = await render({});
    expect(html).not.toContain("form-action-bar-dirty");
    expect(html).not.toContain("form-action-bar-meta");
  });
});
