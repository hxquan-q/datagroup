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
  it("defaults to a neutral badge without a dot", async () => {
    const html = await render({});
    expect(html).toContain('data-tone="neutral"');
    expect(html).not.toContain("status-badge-dot");
  });

  it("renders the tone and a decorative dot before the label", async () => {
    const html = await render({ tone: "success", dot: true });
    expect(html).toMatch(
      /data-tone="success"[^>]*><span class="status-badge-dot"[^>]*aria-hidden="true"[^>]*><\/span>Published/,
    );
  });
});
