import { renderToString } from "vue/server-renderer";
import { createSSRApp, h } from "vue";
import { describe, expect, it } from "vitest";
import MasterDetailWorkspace from "../MasterDetailWorkspace.vue";

describe("MasterDetailWorkspace", () => {
  it("separates fixed controls from both named reading regions without a third reading region", async () => {
    const app = createSSRApp(() =>
      h(
        MasterDetailWorkspace,
        { detailOpen: false, listLabel: "Metric list", detailLabel: "Metric definition" },
        {
          "list-header": () => h("h2", "List heading"),
          "list-body": () => h("p", "Row one"),
          "list-footer": () => h("button", "Next metrics"),
          "detail-header": () => h("h2", "Detail heading"),
          "detail-body": () => h("p", "Record definition"),
          "detail-footer": () => h("button", "Save record"),
        },
      ),
    );
    const html = (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
    expect(html.match(/role="region"/g)).toHaveLength(2);
    expect(html).toMatch(
      /data-master-detail-header[^>]*><h2[^>]*>List heading.*aria-label="Metric list"[^>]*data-master-detail-body="list"[^>]*><p[^>]*>Row one.*data-master-detail-footer[^>]*><button[^>]*>Next metrics/,
    );
    expect(html).toMatch(
      /data-master-detail-header[^>]*><h2[^>]*>Detail heading.*aria-label="Metric definition"[^>]*data-master-detail-body="detail"[^>]*><p[^>]*>Record definition.*data-master-detail-footer[^>]*><button[^>]*>Save record/,
    );
  });
});
