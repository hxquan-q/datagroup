import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createMemoryHistory, createRouter } from "vue-router";
import ResourceCard from "../ResourceCard.vue";
import ResourceCardGrid from "../ResourceCardGrid.vue";

const strip = (html: string) => html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, "");

async function renderCard() {
  const app = createSSRApp(() =>
    h(
      ResourceCard,
      { to: "/subjects/1" },
      {
        icon: () => h("svg", { "aria-hidden": "true" }),
        default: () => h("h3", { class: "card-name" }, "生产执行"),
      },
    ),
  );
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/:pathMatch(.*)*", component: { render: () => null } }],
  });
  app.use(router);
  await router.push("/subjects");
  await router.isReady();
  return strip(await renderToString(app));
}

interface GridProps {
  count: number;
  empty?: string;
}

async function renderGrid(props: GridProps, slots: Record<string, () => unknown>) {
  const app = createSSRApp(() => h(ResourceCardGrid, props, slots));
  app.component("ElEmpty", {
    props: { description: { type: String, default: "" } },
    setup: (p: { description?: string }) => () => h("div", { class: "el-empty" }, p.description),
  });
  return strip(await renderToString(app));
}

describe("ResourceCard", () => {
  it("makes the whole card a link to the object", async () => {
    const html = await renderCard();
    expect(html).toContain("<a ");
    expect(html).toContain('class="resource-card"');
    expect(html).toContain('href="/subjects/1"');
    expect(html).not.toContain('role="button"');
    expect(html).toContain('<h3 class="card-name">生产执行</h3>');
  });
});

describe("ResourceCardGrid", () => {
  it("renders the cards in the shared grid", async () => {
    const html = await renderGrid({ count: 2 }, { default: () => h("p", "Card") });
    expect(html).toContain('<div class="resource-card-grid">');
    expect(html).toContain("<p>Card</p>");
  });

  it("replaces the grid with the empty state", async () => {
    const html = await renderGrid({ count: 0, empty: "暂无数据" }, {});
    expect(html).toContain("暂无数据");
    expect(html).not.toContain("resource-card-grid");
  });
});
