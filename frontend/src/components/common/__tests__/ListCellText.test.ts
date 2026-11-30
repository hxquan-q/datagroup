import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import ListCellText from "../ListCellText.vue";

function render(value: unknown, mono = false) {
  return renderToString(createSSRApp(() => h(ListCellText, { value, mono })));
}

describe("ListCellText", () => {
  it("keeps the complete escaped value in the native title of a truncatable code", async () => {
    const html = await render('warehouse.orders["completed"]', true);
    expect(html).toContain('class="block min-w-0 truncate font-mono text-xs"');
    expect(html).toContain('title="warehouse.orders[&quot;completed&quot;]"');
    expect(html).toContain(">warehouse.orders[&quot;completed&quot;]</span>");
  });

  it("shows a dash only for nullish values", async () => {
    expect(await render(null)).toContain('title="—"');
    expect(await render(0)).toContain('title="0"');
    expect(await render(false)).toContain('title="false"');
  });
});
