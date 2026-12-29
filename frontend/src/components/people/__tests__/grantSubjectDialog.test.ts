/* eslint-disable vue/one-component-per-file */
import { beforeEach, describe, expect, it, vi } from "vitest";
import { ref } from "vue";
import { toast } from "vue-sonner";
import { batchGrantSubjects } from "~/api/people";
import { notifyError } from "~/api/http";
import GrantSubjectDialog from "../GrantSubjectDialog.vue";
import { renderSsr } from "./testSupport";

const { useQueryMock } = vi.hoisted(() => ({ useQueryMock: vi.fn() }));
const { checkboxPlan, checkboxCursor, renderedChecked, clickLabels, subjectsFixture } = vi.hoisted(
  () => ({
    checkboxPlan: [] as Array<boolean | undefined>,
    checkboxCursor: { index: 0 },
    renderedChecked: [] as boolean[],
    clickLabels: new Set<string>(),
    subjectsFixture: [
      { id: "s1", name: "Alpha", datasource_name: "ERP-East" },
      { id: "s2", name: "Beta", datasource_name: "WMS-South" },
      { id: "s3", name: "Gamma", datasource_name: "MES-Main" },
    ],
  }),
);

vi.mock("@tanstack/vue-query", () => ({ useQuery: useQueryMock }));
vi.mock("vue-sonner", () => ({
  toast: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
}));
vi.mock("~/api/http", () => ({
  notifyError: vi.fn(),
  allPages: vi.fn(async () => subjectsFixture),
}));
vi.mock("~/api/people", () => ({
  ALL_USERS_GROUP_ID: "ALL_USERS",
  batchGrantSubjects: vi.fn(async () => ({ granted: 2, revoked: 1 })),
}));
vi.mock("~/api/subject", () => ({ listSubjects: vi.fn(async () => ({})) }));
vi.mock("~/components/common/SegmentedTabs.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "SegmentedTabsStub",
      props: {
        tabs: { type: Array, required: true },
        modelValue: { type: String, default: "" },
      },
      setup(props) {
        return () =>
          h(
            "div",
            { class: "segmented-tabs-stub" },
            (props.tabs as Array<{ key: string; label: string }>).map((tab) =>
              h("button", { type: "button", "data-key": tab.key }, tab.label),
            ),
          );
      },
    }),
  };
});
vi.mock("~/components/ui/checkbox", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    Checkbox: defineComponent({
      name: "PlannedCheckboxStub",
      props: { modelValue: Boolean, disabled: Boolean },
      emits: ["update:modelValue"],
      setup(props, { emit, attrs }) {
        const index = checkboxCursor.index++;
        renderedChecked.push(props.modelValue);
        const planned = checkboxPlan[index];
        if (planned !== undefined && !props.disabled) {
          emit("update:modelValue", planned);
        }
        return () =>
          h("input", {
            ...attrs,
            type: "checkbox",
            checked: props.modelValue,
            disabled: props.disabled,
          });
      },
    }),
  };
});
vi.mock("~/components/ui/button", async () => {
  const { defineComponent, h, mergeProps } = await import("vue");
  const nodeText = (node: unknown): string => {
    if (typeof node === "string") return node;
    if (Array.isArray(node)) return node.map(nodeText).join("");
    if (node && typeof node === "object") {
      const children = (node as { children?: unknown }).children;
      if (typeof children === "string") return children;
      if (Array.isArray(children)) return children.map(nodeText).join("");
    }
    return "";
  };
  return {
    Button: defineComponent({
      name: "ActionButtonStub",
      props: { disabled: Boolean, type: { type: String, default: "button" } },
      setup(props, { attrs, slots }) {
        const text = nodeText(slots.default?.() ?? []);
        if (
          !props.disabled &&
          typeof attrs.onClick === "function" &&
          [...clickLabels].some((label) => text.includes(label))
        ) {
          (attrs.onClick as () => void)();
        }
        return () =>
          h(
            "button",
            mergeProps(attrs, { type: props.type, disabled: props.disabled }),
            slots.default?.(),
          );
      },
    }),
  };
});
vi.mock("~/components/ui/dialog", async () => (await import("./testSupport")).dialogStubs);
vi.mock("~/components/ui/input", async () => (await import("./testSupport")).inputStubs);
vi.mock("~/components/ui/skeleton", async () => (await import("./testSupport")).skeletonStubs);

describe("grant subject dialog batch submission", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    checkboxPlan.length = 0;
    checkboxCursor.index = 0;
    renderedChecked.length = 0;
    clickLabels.clear();
    useQueryMock.mockReset();
    useQueryMock.mockImplementation(() => ({
      data: ref(subjectsFixture),
      isPending: ref(false),
      isError: ref(false),
      isFetching: ref(false),
      refetch: vi.fn(),
    }));
    vi.mocked(batchGrantSubjects).mockResolvedValue({ granted: 2, revoked: 1 });
  });

  it("sends one batch request with the exact grant and revoke diff and closes on success", async () => {
    checkboxPlan.push(false, true, true);
    clickLabels.add("保存授权");
    const emitted: Array<[string, unknown]> = [];

    const html = await renderSsr(
      GrantSubjectDialog,
      {
        modelValue: true,
        groupId: "g1",
        groupName: "质量组",
        grantedSubjectIds: ["s1"],
      },
      {
        "onUpdate:modelValue": (value: unknown) => emitted.push(["update:modelValue", value]),
        onGranted: () => emitted.push(["granted", undefined]),
      },
    );

    expect(renderedChecked).toEqual([true, false, false]);
    expect(html).toContain("为 质量组 授权主题");
    expect(html).toContain("ERP-East");
    expect(html).toContain("WMS-South");
    expect(html).not.toContain("<select");
    expect(html).toContain("已选 2 个主题");
    expect(html).toContain("新增 2，收回 1");
    await vi.waitFor(() => expect(batchGrantSubjects).toHaveBeenCalledTimes(1));
    expect(batchGrantSubjects).toHaveBeenCalledWith({
      resource_type: "SUBJECT",
      principal_type: "GROUP",
      principal_id: "g1",
      grant_subject_ids: ["s2", "s3"],
      revoke_subject_ids: ["s1"],
    });
    expect(toast.success).toHaveBeenCalledWith("授权已保存");
    expect(emitted).toContainEqual(["granted", undefined]);
    expect(emitted).toContainEqual(["update:modelValue", false]);
  });

  it("keeps the dialog open with selections intact when the batch request fails", async () => {
    checkboxPlan.push(true, true, false);
    clickLabels.add("保存授权");
    vi.mocked(batchGrantSubjects).mockRejectedValueOnce(new Error("network down"));
    const emitted: Array<[string, unknown]> = [];

    await renderSsr(
      GrantSubjectDialog,
      {
        modelValue: true,
        groupId: "g2",
        groupName: "仓储组",
        grantedSubjectIds: ["s1"],
      },
      {
        "onUpdate:modelValue": (value: unknown) => emitted.push(["update:modelValue", value]),
        onGranted: () => emitted.push(["granted", undefined]),
      },
    );

    await vi.waitFor(() => expect(notifyError).toHaveBeenCalledTimes(1));
    expect(batchGrantSubjects).toHaveBeenCalledTimes(1);
    expect(batchGrantSubjects).toHaveBeenCalledWith({
      resource_type: "SUBJECT",
      principal_type: "GROUP",
      principal_id: "g2",
      grant_subject_ids: ["s2"],
      revoke_subject_ids: [],
    });
    expect(toast.success).not.toHaveBeenCalled();
    expect(emitted).not.toContainEqual(["granted", undefined]);
    expect(emitted).not.toContainEqual(["update:modelValue", false]);
  });

  it("does not submit when selection matches the granted baseline", async () => {
    clickLabels.add("保存授权");

    await renderSsr(GrantSubjectDialog, {
      modelValue: true,
      groupId: "g1",
      groupName: "质量组",
      grantedSubjectIds: ["s1", "s3"],
    });

    expect(batchGrantSubjects).not.toHaveBeenCalled();
    expect(toast.success).not.toHaveBeenCalled();
  });

  it("blocks saving when one side of the diff exceeds the batch limit of 500", async () => {
    const many = Array.from({ length: 501 }, (_, index) => ({
      id: `subject-${index}`,
      name: `Subject ${index}`,
      datasource_name: "ERP",
    }));
    useQueryMock.mockReturnValue({
      data: ref(many),
      isPending: ref(false),
      isError: ref(false),
      isFetching: ref(false),
      refetch: vi.fn(),
    });
    checkboxPlan.push(...many.map(() => true));
    clickLabels.add("保存授权");

    const html = await renderSsr(GrantSubjectDialog, {
      modelValue: true,
      groupId: "g1",
      groupName: "质量组",
      grantedSubjectIds: [],
    });

    expect(html).toContain("单次最多调整 500 个主题");
    expect(html).toContain("已选 501 个主题");
    expect(batchGrantSubjects).not.toHaveBeenCalled();
  });
});
