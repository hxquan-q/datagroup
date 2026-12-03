import { describe, expect, it, vi } from "vitest";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { getSubjectPublishCheck } from "~/api/validation-case";
import zh from "~/locales/zh";
import PublishHealthCheck from "../PublishHealthCheck.vue";

vi.mock("vue", async (importOriginal) => {
  const vue = await importOriginal<typeof import("vue")>();
  return { ...vue, onMounted: vue.onServerPrefetch };
});

vi.mock("~/api/mcp-service", () => ({
  getDataScope: async () => ({
    items: [
      { scope_type: "SUBJECT", reference_id: "production", access_mode: "IMPORTED_TABLES" },
      { scope_type: "DATA_SOURCE", reference_id: "backup", access_mode: "IMPORTED_TABLES" },
    ],
  }),
}));
vi.mock("~/api/mcp-tool", () => ({ listTools: async () => ({ prebuilt: [] }) }));
vi.mock("~/api/metric", () => ({ listMetrics: async () => ({ data: [] }) }));
vi.mock("~/api/validation-case", () => ({
  getSubjectPublishCheck: vi.fn(),
  listValidationCases: async () => ({ data: [] }),
}));
vi.mock("~/api/http", () => ({ notifyError: vi.fn() }));

function render() {
  const app = createSSRApp(() => h(PublishHealthCheck, { serviceId: "mes_prod" }));
  app.use(createI18n({ legacy: false, locale: "zh", messages: { zh } }));
  app.directive("loading", {});
  app.component("ElButton", (_, { slots }) => h("button", slots.default?.()));
  return renderToString(app);
}

describe("MCP publish relation check", () => {
  it("passes when a subject and a backup source have no relation blockers", async () => {
    vi.mocked(getSubjectPublishCheck).mockResolvedValue({
      blockers: [],
      warnings: [{ code: "ONTOLOGY_DIMENSION_UNMAPPED", message: "No concept maps a dimension" }],
    });

    const html = await render();

    expect(getSubjectPublishCheck).toHaveBeenCalledWith("production");
    expect(html).toContain("没有关系阻止发布。");
    expect(html).not.toContain('data-status="error"');
  });

  it("shows a blocking error for a relation with a missing endpoint", async () => {
    vi.mocked(getSubjectPublishCheck).mockResolvedValue({
      blockers: [
        { code: "DANGLING_RELATION", message: "Relation references a missing column" },
        { code: "METRIC_TABLE_OUT_OF_SCOPE", message: "Metric references another table" },
      ],
      warnings: [],
    });

    const html = await render();

    expect(html).toContain("1 条关系引用了主题外的表或缺失字段。");
    expect(html).toContain('data-status="error"');
  });
});
