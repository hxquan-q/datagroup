import { describe, expect, it } from "vitest";
import { createSSRApp, h, type Component } from "vue";
import { renderToString } from "vue/server-renderer";
import PageSection from "../PageSection.vue";
import WorkSurface from "../WorkSurface.vue";

function render(
  props: Record<string, unknown>,
  slots: Record<string, () => unknown>,
  component: Component = WorkSurface,
) {
  return renderToString(createSSRApp(() => h(component, props, slots))).then((html) =>
    html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, ""),
  );
}

describe("WorkSurface", () => {
  it("frames a titled panel and places actions beside the heading", async () => {
    const html = await render(
      { title: "Release check", description: "Gate results", level: 3 },
      {
        actions: () => h("span", "Pass"),
        default: () => h("table"),
      },
    );
    const id = html.match(/aria-labelledby="([^"]+)"/)?.[1];
    expect(html).toMatch(/^<div class="work-surface"><section class="page-section"/);
    expect(id).toBeTruthy();
    expect(html).toContain(`<h3 id="${id}" class="page-section-title">Release check</h3>`);
    expect(html).toContain('<p class="page-section-description">Gate results</p>');
    expect(html).toContain('<div class="page-section-actions"><span>Pass</span></div>');
  });

  it("stacks the content of a headed panel in one body under the heading", async () => {
    const html = await render(
      { title: "Changes" },
      { default: () => [h("p", "No changes"), h("label", "Release note")] },
    );
    expect(html).toContain(
      '</header><div class="work-surface-body"><p>No changes</p><label>Release note</label></div>',
    );
  });

  it("keeps the PageSection as the only section of a headed panel", async () => {
    const html = await render({ title: "History", as: "section" }, { default: () => h("table") });
    expect(html.match(/<section\b/g)).toHaveLength(1);
    expect(html).toMatch(/^<div class="work-surface">/);
  });

  it("renders the head of a panel that has only a description", async () => {
    const html = await render({ description: "Gate results" }, { default: () => h("table") });
    expect(html).toContain(
      '<header class="page-section-header"><div class="page-section-heading"><p class="page-section-description">Gate results</p></div></header>',
    );
    expect(html).not.toContain("aria-labelledby");
    expect(html).toContain('<div class="work-surface-body"><table></table></div>');
  });

  it("frames content that brings its own head", async () => {
    const html = await render(
      { as: "div", variant: "card" },
      { default: () => h("h2", { id: "own" }, "Own head") },
    );
    expect(html).toMatch(/^<div class="object-card">/);
    expect(html).not.toContain("page-section");
    expect(html).not.toContain("work-surface-body");
    expect(html).toContain('<h2 id="own">Own head</h2>');
  });

  it("keeps a headless panel a section by default", async () => {
    const html = await render({}, { default: () => h("p", "Body") });
    expect(html).toBe('<section class="work-surface"><p>Body</p></section>');
  });
});

describe("PageSection", () => {
  it("renders a head that has only a description", async () => {
    const html = await render(
      { description: "Bound address" },
      { default: () => h("table") },
      PageSection,
    );
    expect(html).toBe(
      '<section class="page-section"><header class="page-section-header"><div class="page-section-heading"><p class="page-section-description">Bound address</p></div></header><table></table></section>',
    );
  });
});
