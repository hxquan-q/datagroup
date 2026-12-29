import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { describe, expect, it } from "vitest";
import type { AssistantTurn } from "~/api/assistantChat";
import en from "~/locales/en";
import zh from "~/locales/zh";
import ChatTurn from "../ChatTurn.vue";

const turn = (patch: Partial<AssistantTurn> = {}): AssistantTurn => ({
  id: "turn",
  message: "Question",
  reply: null,
  status: "FAILED",
  proposals: [],
  artifacts: { sources: [], results: [], queries: [] },
  ...patch,
});
async function render(props: Record<string, unknown>, locale: "zh" | "en" = "zh") {
  const app = createSSRApp({
    render: () =>
      h(ChatTurn, {
        turn: turn(),
        showFailure: true,
        rerunning: new Set<string>(),
        rerunResults: {},
        ...props,
      }),
  });
  app.use(createI18n({ legacy: false, locale, messages: { zh, en } }));
  return (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
}

describe.each([
  ["zh", zh.assistantChat],
  ["en", en.assistantChat],
] as const)("failure text in %s", (locale, copy) => {
  const messages = {
    "failure.timeout": copy.failure.timeout,
    "failure.permission": copy.failure.permission,
    "failure.model": copy.failure.model,
    "failure.service": copy.failure.service,
    "failure.network": copy.failure.network,
    notConfigured: copy.notConfigured,
  };

  it("explains every cause with its own message", async () => {
    expect(new Set([...Object.values(messages), copy.turnFailed]).size).toBe(7);
    for (const [failure, text] of Object.entries(messages)) {
      const html = await render({ failure }, locale);
      expect(html).toContain(text);
      expect(html).not.toContain(copy.turnFailed);
    }
  });

  it("uses the generic text when the cause is unknown", async () => {
    expect(await render({}, locale)).toContain(copy.turnFailed);
  });
});

it("says that the earlier answer was kept when regenerating failed", async () => {
  const html = await render({
    turn: turn({ status: "SUCCEEDED", reply: "Old answer" }),
    failure: "failure.timeout",
  });
  expect(html).toContain(zh.assistantChat.failure.timeout);
  expect(html).toContain(zh.assistantChat.previousAnswerKept);
});

it.each(["timeout", "rounds_exhausted"] as const)(
  "notes that an answer ended by %s may be incomplete",
  async (completion) => {
    const answered = turn({
      status: "SUCCEEDED",
      reply: "Partial",
      trace: { reasoning: null, tools: [], completion },
    });
    for (const fullPage of [true, false]) {
      expect(await render({ turn: answered, fullPage })).toContain(
        zh.assistantChat.incomplete[completion],
      );
    }
  },
);

it("adds no note to a complete or older answer", async () => {
  for (const trace of [undefined, { reasoning: null, tools: [], completion: null }]) {
    const html = await render({ turn: turn({ status: "SUCCEEDED", reply: "Done", trace }) });
    for (const note of Object.values(zh.assistantChat.incomplete)) expect(html).not.toContain(note);
  }
});
