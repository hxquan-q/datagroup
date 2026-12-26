import { beforeEach, describe, expect, it, vi } from "vitest";
import { ref } from "vue";
import { peopleKeys, subjectKeys } from "~/api/query-keys";
import { confirm } from "~/composables/confirm";
import UserDetailPanel from "../UserDetailPanel.vue";
import UserGroupDetailPanel, { invalidateGrantQueries } from "../UserGroupDetailPanel.vue";
import { renderSsr } from "./testSupport";

type InvalidateFn = (filters: unknown) => Promise<void>;

const {
  useQueryMock,
  useQueryClientMock,
  invalidateQueriesMock,
  grantDialog,
  clickLabels,
  editRef,
} = vi.hoisted(() => ({
  useQueryMock: vi.fn(),
  useQueryClientMock: vi.fn(),
  invalidateQueriesMock: vi.fn<InvalidateFn>(() => Promise.resolve()),
  grantDialog: { emitOnSetup: false },
  clickLabels: new Set<string>(),
  editRef: { armed: false },
}));

vi.mock("vue", async (importOriginal) => {
  const actual = await importOriginal<typeof import("vue")>();
  return {
    ...actual,
    ref: ((value?: unknown) => {
      if (editRef.armed && value === false) {
        editRef.armed = false;
        return actual.ref(true);
      }
      return actual.ref(value);
    }) as typeof actual.ref,
  };
});
vi.mock("@tanstack/vue-query", () => ({
  useQuery: useQueryMock,
  useQueryClient: useQueryClientMock,
}));
vi.mock("../GrantSubjectDialog.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "GrantSubjectDialogStub",
      emits: ["granted", "update:modelValue"],
      setup(_, { emit }) {
        if (grantDialog.emitOnSetup) emit("granted");
        return () => h("div", { "data-stub": "grant-dialog" });
      },
    }),
  };
});
vi.mock("../UserEditForm.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "UserEditFormStub",
      emits: ["saved", "cancel"],
      setup(_, { emit }) {
        emit("saved");
        return () => h("div", { "data-stub": "user-edit-form" });
      },
    }),
  };
});
vi.mock("../ResetPasswordDialog.vue", async () => {
  const { defineComponent } = await import("vue");
  return {
    default: defineComponent({
      name: "ResetPasswordDialogStub",
      props: { modelValue: Boolean, user: Object },
      emits: ["update:modelValue", "success"],
      setup: () => () => null,
    }),
  };
});
vi.mock("vue-sonner", () => ({
  toast: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
}));
vi.mock("~/composables/confirm", () => ({ confirm: vi.fn(async () => false) }));
vi.mock("@vueuse/core", async () => {
  const { ref: vueRef } = await import("vue");
  return {
    useMediaQuery: () => vueRef(false),
    refDebounced: (value: unknown) => value,
  };
});
vi.mock("~/api/http", () => ({
  notifyError: vi.fn(),
  allPages: vi.fn(async () => []),
}));
vi.mock("~/api/people", () => ({
  ALL_USERS_GROUP_ID: "ALL_USERS",
  addUserGroupMembers: vi.fn(),
  deleteUserGroup: vi.fn(),
  grantAcl: vi.fn(),
  listPrincipalAcls: vi.fn(),
  listUserGroupMembers: vi.fn(),
  listUserSubjects: vi.fn(async () => []),
  removeUserGroupMember: vi.fn(),
  resetUserPassword: vi.fn(),
  revokeAcl: vi.fn(),
  updateUser: vi.fn(),
  updateUserStatus: vi.fn(),
}));
vi.mock("~/api/user", () => ({ searchUsers: vi.fn(async () => []) }));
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
      name: "ClickableButtonStub",
      props: {
        disabled: Boolean,
        type: { type: String, default: "button" },
      },
      setup(props, { attrs, slots }) {
        const text = nodeText(slots.default?.() ?? []);
        if (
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
vi.mock("~/components/ui/checkbox", async () => (await import("./testSupport")).checkboxStubs);
vi.mock("~/components/ui/input", async () => (await import("./testSupport")).inputStubs);
vi.mock("~/components/ui/label", async () => (await import("./testSupport")).labelStubs);
vi.mock("~/components/ui/select", async () => (await import("./testSupport")).selectStubs);
vi.mock("~/components/ui/skeleton", async () => (await import("./testSupport")).skeletonStubs);

function queryResult(data: unknown) {
  return {
    data: ref(data),
    isPending: ref(false),
    isError: ref(false),
    isFetching: ref(false),
    refetch: vi.fn(),
  };
}

function queryKeyText(queryKey: unknown): string {
  const value = Array.isArray(queryKey)
    ? queryKey
    : ((queryKey as { value?: unknown } | undefined)?.value ?? []);
  return Array.isArray(value) ? value.map(String).join("/") : "";
}

const qualityGroup = {
  id: "g1",
  name: "质量组",
  description: "负责来料检验",
  member_count: 1,
  built_in: false,
};

const qualityMember = { id: "u1", name: "quality01", display_name: "质检员甲" };

const otherUser = {
  id: "u2",
  name: "zhangsan",
  display_name: "张三",
  role: "USER",
  status: "ACTIVE",
  org: "质量部",
  dept: "来料检验",
  groups: [],
  last_login_at: null,
};

type InvalidateFilters = {
  queryKey?: readonly unknown[];
  predicate?: (query: { queryKey: readonly unknown[] }) => boolean;
};

function findSubjectAclFilters(calls: unknown[]): InvalidateFilters | undefined {
  return calls.find(
    (filters) =>
      typeof filters === "object" &&
      filters !== null &&
      (filters as InvalidateFilters).queryKey === subjectKeys.all,
  ) as InvalidateFilters | undefined;
}

function invalidatedFilters(): unknown[] {
  return invalidateQueriesMock.mock.calls.map(([filters]) => filters);
}

async function expectSubjectMemberListsInvalidated() {
  await vi.waitFor(() => {
    expect(findSubjectAclFilters(invalidatedFilters())).toBeDefined();
  });
  const calls = invalidatedFilters();
  expect(calls).toContainEqual({ queryKey: peopleKeys.groups() });
  expect(calls).toContainEqual({ queryKey: peopleKeys.users() });
  const subjectAcls = findSubjectAclFilters(calls);
  expect(subjectAcls?.predicate?.({ queryKey: subjectKeys.acls("s1") })).toBe(true);
  expect(subjectAcls?.predicate?.({ queryKey: subjectKeys.detail("s1") })).toBe(false);
}

describe("people grant cache invalidation", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    invalidateQueriesMock.mockReset();
    invalidateQueriesMock.mockImplementation(() => Promise.resolve());
    grantDialog.emitOnSetup = false;
    clickLabels.clear();
    editRef.armed = false;
    vi.mocked(confirm).mockResolvedValue(false);
    useQueryMock.mockReset();
    useQueryMock.mockImplementation(() => queryResult([]));
    useQueryClientMock.mockReset();
    useQueryClientMock.mockReturnValue({ invalidateQueries: invalidateQueriesMock });
  });

  it("invalidates people lists and subject member lists after a value change", async () => {
    const invalidateQueries = vi.fn<InvalidateFn>(() => Promise.resolve());

    await invalidateGrantQueries({ invalidateQueries });

    const calls = invalidateQueries.mock.calls.map(([filters]) => filters);
    expect(calls).toContainEqual({ queryKey: peopleKeys.groups() });
    expect(calls).toContainEqual({ queryKey: peopleKeys.users() });
    const subjectAcls = findSubjectAclFilters(calls);
    expect(subjectAcls).toBeDefined();
    expect(subjectAcls?.predicate?.({ queryKey: subjectKeys.acls("s1") })).toBe(true);
    expect(subjectAcls?.predicate?.({ queryKey: subjectKeys.detail("s1") })).toBe(false);
  });

  it("invalidates subject member lists after the group page reports a successful grant", async () => {
    grantDialog.emitOnSetup = true;

    await renderSsr(UserGroupDetailPanel, { group: qualityGroup });

    const calls = invalidateQueriesMock.mock.calls.map(([filters]) => filters);
    expect(calls).toContainEqual({ queryKey: peopleKeys.groups() });
    expect(calls).toContainEqual({ queryKey: peopleKeys.users() });
    const subjectAcls = findSubjectAclFilters(calls);
    expect(subjectAcls).toBeDefined();
    expect(subjectAcls?.predicate?.({ queryKey: subjectKeys.acls("s1") })).toBe(true);
    expect(subjectAcls?.predicate?.({ queryKey: subjectKeys.detail("s1") })).toBe(false);
  });

  it("invalidates subject member lists after removing a group member", async () => {
    vi.mocked(confirm).mockResolvedValue(true);
    useQueryMock.mockImplementation((options: { queryKey?: unknown }) => {
      if (queryKeyText(options.queryKey) === "people/groups/members/g1") {
        return queryResult([qualityMember]);
      }
      return queryResult([]);
    });
    clickLabels.add("移出");

    const html = await renderSsr(UserGroupDetailPanel, { group: qualityGroup });

    expect(html).toContain("质检员甲");
    await expectSubjectMemberListsInvalidated();
  });

  it("invalidates subject member lists after deleting a group from its detail panel", async () => {
    vi.mocked(confirm).mockResolvedValue(true);
    clickLabels.add("删除");

    await renderSsr(UserGroupDetailPanel, { group: qualityGroup });

    await expectSubjectMemberListsInvalidated();
  });

  it("invalidates subject member lists after saving an edited account", async () => {
    editRef.armed = true;

    const html = await renderSsr(UserDetailPanel, { user: otherUser, currentUserId: "u-admin" });

    expect(html).toContain('data-stub="user-edit-form"');
    await expectSubjectMemberListsInvalidated();
  });
});
