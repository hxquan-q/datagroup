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
    expect(html).toMatch(/class="status-badge" data-variant="status" data-tone="neutral"/);
    expect(html).toContain('class="status-badge-dot"');
  });

  it("renders the semantic tone on the status indicator", async () => {
    const html = await render({ tone: "danger" });
    expect(html).toContain('data-tone="danger"');
    expect(html).toMatch(/status-badge-dot[^>]*><\/span>Published/);
  });

  it("renders tag variant without a dot for neutral categories", async () => {
    const html = await render({ variant: "tag", tone: "success" });
    expect(html).toContain('data-variant="tag"');
    expect(html).not.toContain("status-badge-dot");
  });
});
