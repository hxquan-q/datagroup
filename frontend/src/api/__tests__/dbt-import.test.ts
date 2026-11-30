import { expect, it, vi } from "vitest";
import { applyDbtImport, previewDbtImport } from "../dbt-import";
import { http } from "../http";

it("previews unchanged YAML and applies only explicitly selected items with the preview token", async () => {
  const request = vi
    .spyOn(http, "post")
    .mockResolvedValueOnce({ token: "preview-token", items: [] })
    .mockResolvedValueOnce({ items: ["metric:sales"] });
  try {
    const yaml = "semantic_models: []\nmetrics: []\n";
    const preview = await previewDbtImport("subject/a", yaml);
    expect(await applyDbtImport("subject/a", yaml, preview.token, ["metric:sales"])).toEqual({
      items: ["metric:sales"],
    });
    expect(request.mock.calls.map(([url, body]) => [url, body])).toEqual([
      ["/v1/subjects/subject%2Fa/metrics/dbt-import/preview", { yaml }],
      [
        "/v1/subjects/subject%2Fa/metrics/dbt-import/apply",
        { yaml, token: "preview-token", selected_ids: ["metric:sales"] },
      ],
    ]);
  } finally {
    request.mockRestore();
  }
});
