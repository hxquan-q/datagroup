import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { createMemoryHistory, createRouter } from "vue-router";
import en from "~/locales/en";
import ListIdentityCell from "../ListIdentityCell.vue";

type CellProps = {
  label: string;
  identifier?: string;
  to?: string | { path: string; query: Record<string, string> };
  current?: boolean;
  onOpen?: () => void;
};

async function renderCells(cells: CellProps[], slots: Record<string, () => unknown> = {}) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/:pathMatch(.*)*", component: { render: () => null } }],
  });
  await router.push("/subjects/s1?tab=metrics&metric=m1");
  await router.isReady();
  const app = createSSRApp(() => cells.map((props) => h(ListIdentityCell, props, slots)));
  app.use(router);
  app.use(createI18n({ legacy: false, locale: "en", messages: { en } }));
  const html = await renderToString(app);
  return html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, "");
}

const render = (props: CellProps, slots?: Record<string, () => unknown>) =>
  renderCells([props], slots);

describe("ListIdentityCell", () => {
  it("shows a repeated code once and keeps its copy action beside the name", async () => {
    const html = await render({ label: "warehouse", identifier: "warehouse", to: "/warehouse" });
    expect(html.match(/>warehouse</g)).toHaveLength(1);
    expect(html.match(/class="copy-button/g)).toHaveLength(1);
    expect(html).not.toContain("identity-meta");
  });

  it("puts the identifier on its own copyable line under the name", async () => {
    const html = await render({
      label: "MES backup",
      identifier: "3296f0c2-8a1e",
      onOpen: () => {},
    });
    expect(html).toMatch(
      /<button[^>]*><span class="block truncate">MES backup<\/span><\/button><\/div><div class="identity-meta"><span[^>]*title="3296f0c2-8a1e">3296f0c2-8a1e<\/span><button[^>]*class="copy-button"/,
    );
  });

  it("renders a link for a route target and plain text without any action", async () => {
    expect(await render({ label: "orders", to: "/datasources/d1/tables/t1/columns" })).toMatch(
      /<a href="\/datasources\/d1\/tables\/t1\/columns"[^>]*>\s*orders\s*<\/a>/,
    );
    const plain = await render({ label: "orders" });
    expect(plain).toMatch(
      /<span class="identity-label[^"]*"[^>]*title="orders">\s*orders\s*<\/span>/,
    );
    expect(plain).not.toContain("<button");
  });

  it("marks only the current link when links differ by query alone", async () => {
    const query = (metric: string) => ({ path: "/subjects/s1", query: { tab: "metrics", metric } });
    const html = await renderCells([
      { label: "Revenue", to: query("m1"), current: true },
      { label: "Orders", to: query("m2"), current: false },
    ]);
    const anchors = html.match(/<a [^>]*>/g) ?? [];
    expect(anchors).toHaveLength(2);
    expect(anchors[0]).toContain('aria-current="true"');
    expect(anchors[1]).not.toContain("aria-current");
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
