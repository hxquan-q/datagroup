/* eslint-disable vue/one-component-per-file */
import { computed, defineComponent, h, inject, provide } from "vue";
import { createSSRApp } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { beforeEach, describe, expect, it, vi } from "vitest";
import en from "~/locales/en";
import zh from "~/locales/zh";
import type { AclEntry } from "~/api/types";
import type { UserAccountVO, UserGroupVO, UserSubjectVO } from "~/api/people";
import MembersPage, {
  invalidateMemberQueries,
  isAllUsers,
  parsePrincipalKey,
  principalKey,
  sourceKind,
} from "../members.vue";
import { peopleKeys, subjectKeys } from "~/api/query-keys";

const state = vi.hoisted(() => ({
  members: [] as AclEntry[],
  membersError: false,
  published: [] as unknown[],
  users: [] as UserAccountVO[],
  groups: [] as UserGroupVO[],
  personSubjects: [] as UserSubjectVO[],
}));

vi.mock("~/stores/auth", () => ({
  useAuthStore: () => ({ isAdmin: true }),
}));

vi.mock("~/composables/useSubjectWorkbench", async () => {
  const { computed: ref } = await import("vue");
  return {
    useSubjectPublishedServices: () => ({
      data: ref(() => state.published),
      isSuccess: ref(() => !state.membersError),
      isError: ref(() => false),
      isPending: ref(() => false),
      refetch: vi.fn(),
    }),
  };
});

vi.mock("element-plus", () => ({
  ElMessage: { success: vi.fn(), warning: vi.fn(), error: vi.fn() },
}));

vi.mock("@tanstack/vue-query", async () => {
  const { computed } = await import("vue");
  return {
    useQuery: (options: { queryKey?: { value?: unknown } }) => {
      const raw = options?.queryKey?.value;
      const key = Array.isArray(raw) ? raw.map(String) : [];
      const data = computed(() => {
        if (key.includes("acls")) return state.members;
        if (key.includes("published-services")) return state.published;
        if (key[0] === "people" && key[1] === "groups" && key[2] === "options") return state.groups;
        if (key[0] === "people" && key[1] === "users" && key[2] === "subjects")
          return state.personSubjects;
        if (key[0] === "people" && key[1] === "users" && key[2] === "list") {
          return { data: state.users, total: state.users.length, total_pages: 1 };
        }
        return undefined;
      });
      const isError = computed(() => key.includes("acls") && state.membersError);
      return {
        data,
        isPending: computed(() => false),
        isFetching: computed(() => false),
        isSuccess: computed(() => true),
        isError,
        error: computed(() => null),
        refetch: vi.fn(),
      };
    },
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
  };
});

vi.mock("~/components/ui/button", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    Button: defineComponent({
      name: "MockButton",
      props: { disabled: Boolean, variant: { type: String, default: "" } },
      setup(props, { slots, attrs }) {
        return () =>
          h("button", { type: "button", disabled: props.disabled, ...attrs }, slots.default?.());
      },
    }),
  };
});

vi.mock("~/components/ui/dialog", async () => {
  const { defineComponent, h } = await import("vue");
  const host = (name: string) =>
    defineComponent({
      name: `Mock${name}`,
      inheritAttrs: false,
      props: { open: { type: Boolean, default: undefined } },
      setup(props, { slots }) {
        return () => (props.open === false ? null : h("div", slots.default?.()));
      },
    });
  return {
    Dialog: host("Dialog"),
    DialogContent: host("DialogContent"),
    DialogDescription: host("DialogDescription"),
    DialogFooter: host("DialogFooter"),
    DialogHeader: host("DialogHeader"),
    DialogTitle: host("DialogTitle"),
  };
});

const slotHost = (name: string) =>
  defineComponent({
    name: `Mock${name}`,
    inheritAttrs: false,
    props: {
      title: { type: String, default: "" },
      description: { type: String, default: "" },
      label: { type: String, default: "" },
      identifier: { type: String, default: "" },
      value: { type: [String, Number], default: "" },
    },
    setup(props, { slots }) {
      return () =>
        h("div", { "data-stub": name }, [
          props.title || props.label
            ? h("span", { class: "stub-title" }, props.title || props.label)
            : null,
          props.description ? h("span", { class: "stub-description" }, props.description) : null,
          props.identifier ? h("span", { class: "stub-identifier" }, props.identifier) : null,
          props.value !== "" ? h("span", { class: "stub-value" }, String(props.value)) : null,
          slots.actions?.(),
          slots.default?.(),
        ]);
    },
  });

const ElTable = defineComponent({
  name: "ElTable",
  props: { data: { type: Array, default: () => [] } },
  setup(props, { slots }) {
    provide(
      "stubTableRows",
      computed(() => props.data as unknown[]),
    );
    return () => h("table", slots.default?.());
  },
});

const ElTableColumn = defineComponent({
  name: "ElTableColumn",
  props: { label: { type: String, default: "" } },
  setup(props, { slots }) {
    const rows = inject(
      "stubTableRows",
      computed<unknown[]>(() => []),
    );
    return () =>
      h("div", { class: "stub-column", "data-label": props.label }, [
        h("span", { class: "stub-column-label" }, props.label),
        ...rows.value.flatMap((row) => {
          const nodes = slots.default?.({ row });
          return Array.isArray(nodes) ? nodes : nodes ? [nodes] : [];
        }),
      ]);
  },
});

const ElSelect = defineComponent({
  name: "ElSelect",
  props: { modelValue: { type: [String, Array], default: "" }, placeholder: String },
  setup(props, { slots, attrs }) {
    return () =>
      h(
        "div",
        { ...attrs, class: "stub-select", "data-placeholder": props.placeholder },
        slots.default?.(),
      );
  },
});
const ElOption = defineComponent({
  name: "ElOption",
  props: {
    label: { type: String, default: "" },
    value: { type: String, default: "" },
    disabled: Boolean,
  },
  setup(props, { slots }) {
    return () =>
      h(
        "div",
        {
          class: "stub-option",
          "data-value": props.value,
          "aria-disabled": props.disabled || undefined,
        },
        [slots.default?.() ?? props.label],
      );
  },
});
const ElOptionGroup = defineComponent({
  name: "ElOptionGroup",
  props: { label: { type: String, default: "" } },
  setup(props, { slots }) {
    return () =>
      h("div", { class: "stub-option-group", "data-label": props.label }, slots.default?.());
  },
});
const ElButton = defineComponent({
  name: "ElButton",
  props: { disabled: Boolean },
  setup(props, { slots, attrs }) {
    return () =>
      h("button", { type: "button", disabled: props.disabled, ...attrs }, slots.default?.());
  },
});
const ElInput = defineComponent({
  name: "ElInput",
  props: { modelValue: { type: String, default: "" }, placeholder: String },
  setup(props, { slots, attrs }) {
    return () =>
      h("div", { class: "stub-input", ...attrs }, [
        slots.prefix?.(),
        h("input", { value: props.modelValue, placeholder: props.placeholder, readOnly: true }),
      ]);
  },
});

function acl(
  overrides: Partial<AclEntry> & Pick<AclEntry, "id" | "principal_type" | "principal_id">,
): AclEntry {
  return {
    permission: "VIEW",
    principal_name: overrides.principal_id,
    created_by: "admin",
    created_by_name: "Admin",
    created_at: "2026-12-01T08:00:00Z",
    ...overrides,
  };
}

async function renderPage(locale: "en" | "zh" = "en") {
  const app = createSSRApp(() => h(MembersPage, { subjectId: "sub-1" }));
  app.config.warnHandler = () => {};
  app.use(
    createI18n({
      legacy: false,
      locale,
      messages: { en, zh },
      missingWarn: false,
      fallbackWarn: false,
    }),
  );
  for (const name of [
    "WorkspaceColumns",
    "WorkSurface",
    "CollectionFeedback",
    "ListIdentityCell",
    "ListCellText",
  ]) {
    app.component(name, slotHost(name));
  }
  app.component("StatusBadge", slotHost("StatusBadge"));
  app.component("el-table", ElTable);
  app.component("el-table-column", ElTableColumn);
  app.component("el-select", ElSelect);
  app.component("el-option", ElOption);
  app.component("el-option-group", ElOptionGroup);
  app.component("el-button", ElButton);
  app.component("el-input", ElInput);
  return (await renderToString(app)).replaceAll(/<!--.*?-->| data-v-[\da-f]+(?:="")?/g, "");
}

beforeEach(() => {
  state.members = [];
  state.membersError = false;
  state.published = [{ id: "svc-1" }];
  state.users = [];
  state.groups = [];
  state.personSubjects = [];
});

describe("subject member principals", () => {
  it("round-trips principal keys", () => {
    expect(principalKey("USER", "u-1")).toBe("USER:u-1");
    expect(parsePrincipalKey("USER:u-1")).toEqual({ principal_type: "USER", principal_id: "u-1" });
    expect(parsePrincipalKey("GROUP:ALL_USERS")).toEqual({
      principal_type: "GROUP",
      principal_id: "ALL_USERS",
    });
  });

  it("recognises the built-in all-users group and ask sources", () => {
    expect(isAllUsers({ principal_type: "GROUP", principal_id: "ALL_USERS" })).toBe(true);
    expect(isAllUsers({ principal_type: "GROUP", principal_id: "g-1" })).toBe(false);
    expect(isAllUsers({ principal_type: "USER", principal_id: "ALL_USERS" })).toBe(false);
    expect(sourceKind({ principal_type: "USER", principal_id: "u-1" })).toBe("USER");
    expect(sourceKind({ principal_type: "GROUP", principal_id: "ALL_USERS" })).toBe("ALL");
    expect(sourceKind({ principal_type: "GROUP", principal_id: "g-1" })).toBe("GROUP");
  });
});

describe("subject members page", () => {
  it("lists users, groups and all users with their grantor", async () => {
    state.members = [
      acl({
        id: "a-1",
        principal_type: "GROUP",
        principal_id: "ALL_USERS",
        principal_name: "ALL_USERS",
        member_count: 12,
      }),
      acl({
        id: "a-2",
        principal_type: "USER",
        principal_id: "u-1",
        principal_name: "Zhao Qian",
        login_name: "zhaoqian",
      }),
      acl({
        id: "a-3",
        principal_type: "GROUP",
        principal_id: "g-1",
        principal_name: "Quality",
        member_count: 4,
      }),
    ];
    const html = await renderPage();
    expect(html).toContain("All users");
    expect(html).toContain("Zhao Qian");
    expect(html).toContain("zhaoqian");
    expect(html).toContain("Quality");
    expect(html).toContain("4 members");
    expect(html).toContain("12 members");
    expect(html).toContain("Granted by");
    expect(html).toContain("Admin");
    expect(html).toContain("Add members");
    expect(html).not.toContain("No published services yet");
  });

  it("shows the no-published-services state when the subject is in no published service", async () => {
    state.published = [];
    state.members = [
      acl({ id: "a-1", principal_type: "USER", principal_id: "u-1", principal_name: "Zhao Qian" }),
    ];
    const html = await renderPage();
    expect(html).toContain("No published services yet");
    expect(html).toContain("This subject is not part of any published MCP service yet");
    expect(html).toContain("Zhao Qian");
  });

  it("shows the empty member state and the permission query", async () => {
    const html = await renderPage();
    expect(html).toContain("No members yet");
    expect(html).toContain("Check access");
    expect(html).toContain("Select a person to see whether they can ask this subject and why.");
  });

  it("reports a member list failure instead of showing an empty list", async () => {
    state.membersError = true;
    const html = await renderPage();
    expect(html).toContain("Couldn’t load members");
    expect(html).not.toContain("No members yet");
  });

  it("localises the members tab content in Chinese", async () => {
    state.members = [
      acl({
        id: "a-1",
        principal_type: "GROUP",
        principal_id: "ALL_USERS",
        principal_name: "ALL_USERS",
        member_count: 2,
      }),
    ];
    const html = await renderPage("zh");
    expect(html).toContain("成员与权限");
    expect(html).toContain("全员");
    expect(html).toContain("添加成员");
    expect(html).toContain("权限查询");
  });
});

describe("subject member cache invalidation", () => {
  it("invalidates the subject member list and people reads after a grant", async () => {
    const invalidateQueries = vi.fn(() => Promise.resolve());

    await invalidateMemberQueries({ invalidateQueries }, "sub-1");

    expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: subjectKeys.acls("sub-1") });
    expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: peopleKeys.all });
    expect(invalidateQueries).toHaveBeenCalledTimes(2);
  });
});
