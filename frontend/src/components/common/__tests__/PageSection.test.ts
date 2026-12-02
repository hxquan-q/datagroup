import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import PageSection from "../PageSection.vue";

function render(props: Record<string, unknown>, slots: Record<string, () => unknown>) {
  return renderToString(createSSRApp(() => h(PageSection, props, slots))).then((html) =>
    html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, ""),
  );
}

describe("PageSection", () => {
  it("labels the section with its heading and places actions beside it", async () => {
    const html = await render(
      { title: "Listener", description: "Bound address", level: 3 },
      { actions: () => h("button", "Refresh"), default: () => h("table") },
    );
    const id = html.match(/aria-labelledby="([^"]+)"/)?.[1];
    expect(id).toBeTruthy();
    expect(html).toContain(`<h3 id="${id}" class="page-section-title">`);
    expect(html).toContain('<p class="page-section-description">Bound address</p>');
    expect(html).toMatch(
      /page-section-actions[^>]*><button>Refresh<\/button><\/div><\/header><table>/,
    );
  });

  it("renders only the content when there is no heading or action", async () => {
    const html = await render({}, { default: () => h("p", "Body") });
    expect(html).not.toContain("aria-labelledby");
    expect(html).not.toContain("<header");
    expect(html).toContain("<p>Body</p>");
  });
});
