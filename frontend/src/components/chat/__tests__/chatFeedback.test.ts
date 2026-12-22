/* eslint-disable vue/one-component-per-file */
import { createSSRApp, defineComponent, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { expect, it, vi } from "vitest";
import en from "~/locales/en";
import zh from "~/locales/zh";
import type { AssistantTurn } from "~/api/assistantChat";
import ChatFeedbackDialog, { buildChatFeedbackSubmission } from "../ChatFeedbackDialog.vue";
import ChatTurn from "../ChatTurn.vue";

vi.mock("vue-router", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    RouterLink: defineComponent({
      name: "MockRouterLink",
      props: { to: { type: [String, Object], default: "" } },
      setup(_, { slots }) {
        return () => h("a", slots.default?.());
      },
    }),
  };
});

vi.mock("~/components/ui/dialog", async () => {
  const { defineComponent, h } = await import("vue");
  const host = (name: string) =>
    defineComponent({
      name: `Mock${name}`,
      setup(_, { slots, attrs }) {
        return () => h("div", attrs, slots.default?.());
      },
    });
  return {
    Dialog: host("Dialog"),
    DialogContent: host("DialogContent"),
    DialogHeader: host("DialogHeader"),
    DialogTitle: host("DialogTitle"),
    DialogDescription: host("DialogDescription"),
    DialogFooter: host("DialogFooter"),
  };
});

vi.mock("~/components/ui/select", async () => {
  const { defineComponent, h } = await import("vue");
  const host = (name: string) =>
    defineComponent({
      name,
      inheritAttrs: false,
      setup(_, { slots, attrs }) {
        return () => h("div", attrs, slots.default?.());
      },
    });
  return {
    Select: defineComponent({
      name: "MockSelect",
      props: { modelValue: { type: String, default: undefined }, disabled: Boolean },
      setup(props, { slots }) {
        return () =>
          h("div", { "data-disabled": props.disabled ? "true" : undefined }, slots.default?.());
      },
    }),
    SelectTrigger: host("SelectTrigger"),
    SelectValue: defineComponent({
      name: "MockSelectValue",
      props: { placeholder: { type: String, default: "" } },
      setup(props) {
        return () => h("span", props.placeholder);
      },
    }),
    SelectContent: host("SelectContent"),
    SelectItem: host("SelectItem"),
  };
});

vi.mock("~/components/ui/checkbox", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    Checkbox: defineComponent({
      name: "MockCheckbox",
      inheritAttrs: false,
      props: {
        id: { type: String, default: "" },
        modelValue: { type: Boolean, default: false },
        disabled: Boolean,
      },
      setup(props, { attrs }) {
        return () =>
          h("input", {
            ...attrs,
            id: props.id,
            type: "checkbox",
            checked: props.modelValue,
            disabled: props.disabled,
          });
      },
    }),
  };
});

vi.mock("~/components/ui/textarea", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    Textarea: defineComponent({
      name: "MockTextarea",
      inheritAttrs: false,
      props: {
        modelValue: { type: String, default: "" },
        disabled: Boolean,
      },
      setup(props, { attrs }) {
        return () =>
          h("textarea", {
            ...attrs,
            value: props.modelValue,
            disabled: props.disabled,
          });
      },
    }),
  };
});

vi.mock("~/components/ui/button", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    Button: defineComponent({
      name: "MockButton",
      inheritAttrs: false,
      props: {
        disabled: Boolean,
        type: { type: String, default: "button" },
        variant: { type: String, default: "" },
        size: { type: String, default: "" },
      },
      setup(props, { slots, attrs }) {
        return () =>
          h("button", { ...attrs, type: props.type, disabled: props.disabled }, slots.default?.());
      },
    }),
  };
});

vi.mock("~/components/ui/label", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    Label: defineComponent({
      name: "MockLabel",
      setup(_, { slots, attrs }) {
        return () => h("label", attrs, slots.default?.());
      },
    }),
  };
});

vi.mock("~/components/ai-elements/message/Message.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "MockMessage",
      setup(_, { slots, attrs }) {
        return () => h("div", attrs, slots.default?.());
      },
    }),
  };
});

vi.mock("~/components/ai-elements/message/MessageContent.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "MockMessageContent",
      setup(_, { slots, attrs }) {
        return () => h("div", attrs, slots.default?.());
      },
    }),
  };
});

vi.mock("~/components/ai-elements/message/MessageActions.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "MockMessageActions",
      setup(_, { slots, attrs }) {
        return () => h("div", attrs, slots.default?.());
      },
    }),
  };
});

vi.mock("~/components/ai-elements/message/MessageAction.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "MockMessageAction",
      props: {
        tooltip: { type: String, default: "" },
        disabled: Boolean,
        ariaPressed: { type: [Boolean, String], default: undefined },
      },
      setup(props, { slots, attrs }) {
        return () =>
          h(
            "button",
            {
              ...attrs,
              type: "button",
              disabled: props.disabled,
              "data-tooltip": props.tooltip,
              "aria-pressed": props.ariaPressed,
            },
            [slots.default?.(), h("span", { class: "sr-only" }, props.tooltip)],
          );
      },
    }),
  };
});

vi.mock("../ChatReportAnswer.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "MockChatReportAnswer",
      setup(_, { attrs }) {
        return () => h("div", attrs);
      },
    }),
  };
});

async function render(component: unknown, props: Record<string, unknown>, locale: "zh" | "en") {
  const app = createSSRApp({ render: () => h(component as never, props) });
  app.use(createI18n({ legacy: false, locale, messages: { zh, en } }));
  app.component(
    "ElButton",
    defineComponent({
      name: "MockElButton",
      setup(_, { slots, attrs }) {
        return () => h("button", attrs, slots.default?.());
      },
    }),
  );
  return (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
}

function turn(patch: Partial<AssistantTurn> = {}): AssistantTurn {
  return {
    id: "turn-1",
    message: "question",
    reply: "answer",
    reply_id: "reply-1",
    status: "SUCCEEDED",
    feedback: null,
    gap_reportable: true,
    proposals: [],
    artifacts: { sources: [], results: [], queries: [] },
    ...patch,
  };
}

it("renders the thumbs-down dialog unchecked with score-only copy and no hidden report fields", async () => {
  const chinese = await render(ChatFeedbackDialog, { modelValue: true, mode: "feedback" }, "zh");
  expect(chinese).toContain("点踩并反馈问题");
  expect(chinese).toContain("点踩后仅记录评分");
  expect(chinese).toContain("同时上报本次回答的问题");
  expect(chinese).toContain(
    "不上报提问、分类或补充说明；勾选上报后仅对持有该服务编辑权限的人员可见。",
  );
  expect(chinese).not.toContain("平台管理员");
  expect(chinese).not.toContain("问题分类");
  expect(chinese).not.toContain("补充说明（可选）");
  expect(chinese).not.toContain("上报范围");
  expect(chinese).toContain("取消");
  expect(chinese).toContain("提交点踩");
  expect(chinese).toContain('type="checkbox"');
  expect(chinese).not.toMatch(/type="checkbox"[^>]*checked/);
  expect(chinese).not.toContain('data-disabled="true"');

  const english = await render(ChatFeedbackDialog, { modelValue: true, mode: "feedback" }, "en");
  expect(english).toContain("Dislike and report an issue");
  expect(english).toContain("Record a dislike rating");
  expect(english).toContain("Also report an issue with this answer");
  expect(english).toContain(
    "No question, category, or details are reported. If you opt in, only people who can edit the service can view the report.",
  );
  expect(english).not.toContain("platform administrators");
  expect(english).not.toContain("Issue category");
  expect(english).not.toContain("Additional details (optional)");
  expect(english).toContain("Submit dislike");
});

it("renders the failed-question report dialog without the opt-in checkbox", async () => {
  const chinese = await render(ChatFeedbackDialog, { modelValue: true, mode: "gap" }, "zh");
  expect(chinese).toContain("上报本次问数失败");
  expect(chinese).toContain("上报范围");
  expect(chinese).toContain("本次提问、所选分类和可选说明。");
  expect(chinese).toContain("可见人员");
  expect(chinese).toContain("持有该服务编辑权限的人员");
  expect(chinese).toContain("上报问题");
  expect(chinese).toContain("问题分类");
  expect(chinese).toContain("补充说明（可选）");
  expect(chinese).not.toContain("平台管理员");
  expect(chinese).not.toContain('type="checkbox"');
  expect(chinese).not.toContain('data-disabled="true"');

  const english = await render(ChatFeedbackDialog, { modelValue: true, mode: "gap" }, "en");
  expect(english).toContain("Report a failed question");
  expect(english).toContain("Report scope");
  expect(english).toContain("This question, the selected category, and optional details.");
  expect(english).toContain("Visible to");
  expect(english).toContain("People who can edit the service");
  expect(english).toContain("Report issue");
  expect(english).toContain("Issue category");
  expect(english).toContain("Additional details (optional)");
  expect(english).not.toContain("platform administrators");
  expect(english).not.toContain('type="checkbox"');
});

it("requires a category only when reporting and keeps the note optional and trimmed", () => {
  expect(buildChatFeedbackSubmission("feedback", false, undefined, "ignored")).toEqual({
    reportGap: false,
  });
  expect(buildChatFeedbackSubmission("feedback", true, undefined, "detail")).toBeNull();
  expect(buildChatFeedbackSubmission("gap", false, undefined, "detail")).toBeNull();
  expect(buildChatFeedbackSubmission("feedback", true, "MISSING_KNOWLEDGE", "  ")).toEqual({
    reportGap: true,
    category: "MISSING_KNOWLEDGE",
  });
  expect(buildChatFeedbackSubmission("gap", false, "QUERY_FAILED", "  timed out  ")).toEqual({
    reportGap: true,
    category: "QUERY_FAILED",
    description: "timed out",
  });
});

it("keeps rating actions for original replies and adds failure reporting only when eligible", async () => {
  const baseProps = {
    showFailure: true,
    rerunning: new Set<string>(),
    rerunResults: {},
    fullPage: true,
    busy: false,
    feedbackPending: false,
  };

  const normal = await render(ChatTurn, { ...baseProps, turn: turn() }, "zh");
  expect(normal).toContain('data-tooltip="点赞"');
  expect(normal).toContain('data-tooltip="点踩"');
  expect(normal).not.toContain('data-tooltip="上报问数失败"');

  const failed = turn({
    status: "FAILED",
    reply: null,
    reply_id: null,
    feedback: null,
    gap_reportable: true,
  });
  const reportable = await render(ChatTurn, { ...baseProps, turn: failed }, "zh");
  expect(reportable).toContain('data-tooltip="上报问数失败"');
  expect(reportable).not.toContain('data-tooltip="点赞"');

  const notReportable = await render(
    ChatTurn,
    { ...baseProps, turn: { ...failed, gap_reportable: false } },
    "zh",
  );
  expect(notReportable).not.toContain('data-tooltip="上报问数失败"');

  const withReplyId = await render(
    ChatTurn,
    { ...baseProps, turn: { ...failed, reply_id: "reply-1" } },
    "zh",
  );
  expect(withReplyId).not.toContain('data-tooltip="上报问数失败"');

  const reported = await render(ChatTurn, { ...baseProps, turn: failed, gapReported: true }, "en");
  expect(reported).toContain("Reported");
  expect(reported).not.toContain('data-tooltip="Report failed question"');
});
