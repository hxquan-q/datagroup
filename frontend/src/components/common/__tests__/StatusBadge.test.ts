import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import StatusBadge from "../StatusBadge.vue";

function render(props: Record<string, unknown>) {
  return renderToString(createSSRApp(() => h(StatusBadge, props, () => "Published"))).then((html) =>
    html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, ""),
  );
}

describe("StatusBadge", () => {
  it("defaults to a status indicator with a dot and tone", async () => {
    const html = await render({});
    expect(html).toContain('data-tone="neutral"');
    expect(html).toContain('class="status-badge-dot" aria-hidden="true"');
  });

  it("renders the semantic tone on the status indicator", async () => {
    const html = await render({ tone: "danger" });
    expect(html).toContain('data-tone="danger"');
    expect(html).toMatch(/status-badge-dot[^>]*><\/span>Published/);
  });

  it("keeps the readable status exactly once when the dot is decorative", async () => {
    const html = await render({ tone: "success" });
    expect(html.replace(/<[^>]*>/g, "")).toBe("Published");
  });
});
