import { describe, expect, it } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import ConsoleToolbar from "../ConsoleToolbar.vue";

describe("ConsoleToolbar", () => {
  it("keeps all actions together in a group separate from the controls", async () => {
    const app = createSSRApp(() =>
      h(ConsoleToolbar, null, {
        default: () => h("input"),
        actions: () => [h("button", "Import"), h("button", "Create")],
      }),
    );
    const html = (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
    expect(html).toMatch(/console-toolbar-controls[^>]*><input[^>]*><\/div>/);
    expect(html).toMatch(
      /console-toolbar-actions[^>]*><button[^>]*>Import<\/button><button[^>]*>Create<\/button><\/div>/,
    );
  });
});
