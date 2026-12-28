import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { describe, expect, it } from "vitest";
import type { AssistantTrace } from "~/api/assistantChat";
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
  name: "search_semantics",
  arguments: '{"query":"FPY"}',
  status: "succeeded",
  duration_ms: 0,
};

const doneTool: AssistantTrace["tools"][number] = {
  ...runningTool,
  status: "succeeded",
  duration_ms: 120,
};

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
    expect(html).toContain("search_semantics");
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
    expect(html).toContain("search_semantics");
    expect(html).not.toContain("已分析请求");
  });
});
