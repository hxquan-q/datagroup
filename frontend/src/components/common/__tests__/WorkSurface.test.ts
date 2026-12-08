import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import WorkSurface from "../WorkSurface.vue";

function render(props: Record<string, unknown>, slots: Record<string, () => unknown>) {
  return renderToString(createSSRApp(() => h(WorkSurface, props, slots))).then((html) =>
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
    expect(html).toMatch(/^<section class="work-surface">/);
    expect(id).toBeTruthy();
    expect(html).toContain(`<h3 id="${id}" class="page-section-title">Release check</h3>`);
    expect(html).toContain('<p class="page-section-description">Gate results</p>');
    expect(html).toContain('<div class="page-section-actions"><span>Pass</span></div>');
    expect(html).toContain("</header><table></table>");
  });

  it("frames content that brings its own head", async () => {
    const html = await render(
      { as: "div", variant: "card" },
      { default: () => h("h2", { id: "own" }, "Own head") },
    );
    expect(html).toMatch(/^<div class="object-card">/);
    expect(html).not.toContain("page-section");
    expect(html).toContain('<h2 id="own">Own head</h2>');
  });
});
