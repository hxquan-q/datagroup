import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { describe, expect, it } from "vitest";
import type { AssistantTrace } from "~/api/assistantChat";
import en from "~/locales/en";
import zh from "~/locales/zh";
import ChatProcess from "../ChatProcess.vue";

type Props = {
  reasoning: string | null;
  tools: AssistantTrace["tools"];
  active?: boolean;
  defaultOpen?: boolean;
};

async function renderProcess(props: Props): Promise<string> {
  const app = createSSRApp({ render: () => h(ChatProcess, props) });
  app.use(
    createI18n({
      legacy: false,
      locale: "zh",
      fallbackLocale: "zh",
      messages: { zh },
    }),
  );
  return renderToString(app);
}

const runningTool: AssistantTrace["tools"][number] = {
  id: "tool-1",
  name: "search_metrics",
  arguments: '{"keyword":"FPY"}',
  status: "succeeded",
  duration_ms: 0,
};

const doneTool: AssistantTrace["tools"][number] = {
  ...runningTool,
  status: "succeeded",
  duration_ms: 120,
};

describe("ChatProcess tool labels", () => {
  it("names every tool in both languages", () => {
    expect(Object.keys(en.assistantChat.toolNames)).toEqual(
      Object.keys(zh.assistantChat.toolNames),
    );
  });

  it.each(["search_tables", "get_table_schema", "execute_sql", "query_metric"] as const)(
    "shows a readable label instead of %s",
    async (name) => {
      const html = await renderProcess({
        reasoning: null,
        tools: [{ ...doneTool, name }],
        defaultOpen: true,
      });
      expect(html).toContain(zh.assistantChat.toolNames[name]);
      expect(html).not.toContain(name);
    },
  );

  it("still identifies a tool that has no label", async () => {
    const html = await renderProcess({
      reasoning: null,
      tools: [{ ...doneTool, name: "future_tool" }],
      defaultOpen: true,
    });
    expect(html).toContain("其他工具（future_tool）");
  });
});

describe("ChatProcess trace disclosure", () => {
  it("omits the empty process shell and completed-analysis banner for a finished reasoning-only trace", async () => {
    const html = await renderProcess({ reasoning: "model thought", tools: [], active: false });
    expect(html).not.toContain("已分析请求");
    expect(html).not.toContain(zh.assistantChat.process);
  });

  it("keeps live analysis feedback while reasoning is active and no tool has started", async () => {
    const html = await renderProcess({ reasoning: "model thought", tools: [], active: true });
    expect(html).toContain(zh.assistantChat.reasoningProgress);
  });

  it("shows tool steps without stacking a redundant analysis banner above them", async () => {
    const html = await renderProcess({
      reasoning: "model thought",
      tools: [runningTool],
      active: true,
    });
    expect(html).toContain(zh.assistantChat.toolNames.search_metrics);
    expect(html).not.toContain(zh.assistantChat.reasoningProgress);
    expect(html).not.toContain("已分析请求");
  });

  it("renders completed tool steps without the completed-analysis banner", async () => {
    const html = await renderProcess({
      reasoning: null,
      tools: [doneTool],
      active: false,
      defaultOpen: true,
    });
    expect(html).toContain(zh.assistantChat.toolNames.search_metrics);
    expect(html).not.toContain("已分析请求");
  });
});

describe("ChatProcess failed steps", () => {
  const failed = (error_code?: string | null): AssistantTrace["tools"][number] => ({
    ...doneTool,
    name: "execute_sql",
    status: "failed",
    output: '{"error":"internal_table is restricted"}',
    error_code,
  });
  const render = (tools: AssistantTrace["tools"]) =>
    renderProcess({ reasoning: null, tools, defaultOpen: true });

  it.each([
    ["MS_QUERY_PERMISSION_DENIED", "permission"],
    ["SENSITIVE_COLUMN", "sensitive"],
    ["JOIN_REPEATS_VALUES", "joinRepeats"],
    ["COLUMN_UNRESOLVED", "notFound"],
    ["DATA_SOURCE_UNAVAILABLE", "sourceUnavailable"],
    ["SCAN_LIMIT_EXCEEDED", "tooLarge"],
    ["FUTURE_CODE", "general"],
    [undefined, "general"],
  ] as const)("explains %s in plain words", async (code, reason) => {
    const html = await render([failed(code)]);
    expect(html).toContain(zh.assistantChat.toolFailure[reason]);
    expect(html).not.toContain("internal_table");
    if (code) expect(html).not.toContain(code);
  });

  it("marks a failed step quietly once a later attempt succeeds", async () => {
    const retried = await render([
      failed("COLUMN_UNRESOLVED"),
      { ...doneTool, id: "tool-2", name: "execute_sql" },
    ]);
    expect(retried).toContain(zh.assistantChat.toolRecovered);
    expect(retried).not.toContain("text-destructive");
    const final = await render([
      { ...doneTool, id: "tool-0", name: "execute_sql" },
      failed("COLUMN_UNRESOLVED"),
    ]);
    expect(final).not.toContain(zh.assistantChat.toolRecovered);
    expect(final).toContain("text-destructive");
  });
});
