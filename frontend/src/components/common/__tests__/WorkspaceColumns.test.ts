import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import WorkspaceColumns from "../WorkspaceColumns.vue";

interface ColumnProps {
  columns: string[];
  collapse?: 640 | 680 | 900 | 1024 | 1040;
  stacked?: string[];
  gap?: "16" | "24";
}

function render(props: ColumnProps, slots: Record<string, () => unknown>) {
  return renderToString(createSSRApp(() => h(WorkspaceColumns, props, slots))).then((html) =>
    html.replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, ""),
  );
}

describe("WorkspaceColumns", () => {
  it("puts the declared tracks on the grid and exposes the collapse width", async () => {
    const html = await render(
      {
        columns: ["minmax(0, 2fr)", "minmax(0, 1fr)"],
        stacked: ["220px", "minmax(0, 1fr)"],
        collapse: 1040,
        gap: "16",
      },
      { default: () => h("p", "Panel") },
    );

    expect(html).toContain('data-collapse="1040"');
    expect(html).toContain("--workspace-columns:minmax(0, 2fr) minmax(0, 1fr)");
    expect(html).toContain("--workspace-columns-stacked:220px minmax(0, 1fr)");
    expect(html).toContain("--workspace-columns-gap:16px");
    expect(html).toMatch(/<div class="workspace-columns-grid"><p>Panel<\/p><\/div>/);
  });

  it("defaults to one stacked column and keeps child span markers", async () => {
    const html = await render(
      { columns: ["minmax(0, 1fr)"] },
      {
        default: () => [
          h("div", { "data-span": "full" }, "Wide"),
          h("div", { "data-span": "rest" }, "Rest"),
        ],
      },
    );

    expect(html).toContain('data-collapse="1024"');
    expect(html).toContain("--workspace-columns-stacked:minmax(0, 1fr)");
    expect(html).toContain("--workspace-columns-gap:24px");
    expect(html).toContain('<div data-span="full">Wide</div>');
    expect(html).toContain('<div data-span="rest">Rest</div>');
  });
});
