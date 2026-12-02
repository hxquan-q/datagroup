import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import en from "~/locales/en";
import ListIdentityCell from "../ListIdentityCell.vue";

function render(
  props: { label: string; identifier?: string },
  slots: Record<string, () => unknown> = {},
) {
  const app = createSSRApp(() => h(ListIdentityCell, props, slots));
  app.use(createI18n({ legacy: false, locale: "en", messages: { en } }));
  app.component("ElButton", (_, { slots: buttonSlots }) => h("button", buttonSlots.default?.()));
  return renderToString(app).then((html) => html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, ""));
}

describe("ListIdentityCell", () => {
  it("puts the identifier on its own copyable line under the name", async () => {
    const html = await render({ label: "MES backup", identifier: "3296f0c2-8a1e" });
    expect(html).toMatch(
      /<button[^>]*><span class="block truncate">MES backup<\/span><\/button><\/div><div class="identity-meta"><span[^>]*title="3296f0c2-8a1e">3296f0c2-8a1e<\/span><button[^>]*class="copy-button"/,
    );
  });

  it("renders meta content before the identifier and nothing below a bare name", async () => {
    const withMeta = await render(
      { label: "orders", identifier: "t_1" },
      { meta: () => h("code", "public") },
    );
    expect(withMeta).toMatch(/identity-meta[^>]*><code>public<\/code><span/);
    expect(await render({ label: "orders" })).not.toContain("identity-meta");
  });
});
