import { beforeEach, describe, expect, it, vi } from "vitest";
import { ref } from "vue";
import GrantSubjectDialog from "../GrantSubjectDialog.vue";
import GroupTable from "../GroupTable.vue";
import UserDetailPanel from "../UserDetailPanel.vue";
import UserEditForm from "../UserEditForm.vue";
import UserGroupDetailPanel from "../UserGroupDetailPanel.vue";
import { renderSsr } from "./testSupport";

const { useQueryMock, useQueryClientMock } = vi.hoisted(() => ({
  useQueryMock: vi.fn(),
  useQueryClientMock: vi.fn(),
}));
const { useFormMock } = vi.hoisted(() => ({ useFormMock: vi.fn() }));

vi.mock("vee-validate", () => ({ useForm: useFormMock }));
vi.mock("@tanstack/vue-query", () => ({
  useQuery: useQueryMock,
  useQueryClient: useQueryClientMock,
}));
vi.mock("vue-sonner", () => ({
  toast: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
}));
vi.mock("~/composables/confirm", () => ({ confirm: vi.fn(async () => false) }));
vi.mock("@vueuse/core", async (importOriginal) => {
  const { ref: vueRef } = await import("vue");
  return {
    ...(await importOriginal<typeof import("@vueuse/core")>()),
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
  grantAcl: vi.fn(),
  listPrincipalAcls: vi.fn(),
  listUserGroupMembers: vi.fn(),
  removeUserGroupMember: vi.fn(),
  revokeAcl: vi.fn(),
  deleteUserGroup: vi.fn(),
  listUserSubjects: vi.fn(),
  updateUserStatus: vi.fn(),
  updateUser: vi.fn(),
  resetUserPassword: vi.fn(),
}));
vi.mock("~/api/subject", () => ({ listSubjects: vi.fn(async () => []) }));
vi.mock("~/api/user", () => ({ searchUsers: vi.fn(async () => []) }));
vi.mock("~/components/ui/dialog", async () => (await import("./testSupport")).dialogStubs);
vi.mock("~/components/ui/button", async () => (await import("./testSupport")).buttonStubs);
vi.mock("~/components/ui/input", async () => (await import("./testSupport")).inputStubs);
vi.mock("~/components/ui/textarea", async () => (await import("./testSupport")).textareaStubs);
vi.mock("~/components/ui/label", async () => (await import("./testSupport")).labelStubs);
vi.mock("~/components/ui/checkbox", async () => (await import("./testSupport")).checkboxStubs);
vi.mock("~/components/ui/select", async () => (await import("./testSupport")).selectStubs);
vi.mock("~/components/ui/form", async () => (await import("./testSupport")).formStubs);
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
    : (((queryKey as { value?: unknown } | undefined)?.value as unknown[] | undefined) ?? []);
  return value.map(String).join("/");
}

function installQueries() {
  useQueryMock.mockImplementation((options: { queryKey?: unknown }) => {
    const key = queryKeyText(options.queryKey);
    if (key.includes("/members/")) return queryResult([]);
    if (key.includes("/acls/"))
      return queryResult([
        { id: "acl1", resource_id: "s1", resource_name: "生产执行", permission: "VIEW" },
      ]);
    return queryResult([]);
  });
}

function installForm() {
  useFormMock.mockReturnValue({
    handleSubmit: () => async () => undefined,
    isSubmitting: ref(false),
    resetForm: vi.fn(),
  });
}

const allUsersGroup = {
  id: "ALL_USERS",
  name: "ALL_USERS",
  description: null,
  member_count: 15,
  built_in: true,
};

const qualityGroup = {
  id: "g1",
  name: "B13质量一组",
  description: "负责来料检验与过程质量",
  member_count: 4,
  built_in: false,
};

const selfUser = {
  id: "u1",
  name: "admin",
  display_name: "管理员",
  role: "ADMIN" as const,
  status: "ACTIVE" as const,
  org: "集团",
  dept: "信息部",
};

describe("people group display", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useQueryMock.mockReset();
    useQueryClientMock.mockReturnValue({ invalidateQueries: vi.fn() });
    installQueries();
    installForm();
  });

  it("shows the built-in group first as 全员 in the group list", async () => {
    const html = await renderSsr(GroupTable, {
      items: [
        { group: allUsersGroup, subjects: ["生产执行"] },
        { group: qualityGroup, subjects: [] },
      ],
      selectedId: "ALL_USERS",
    });

    const bodyStart = html.indexOf("<tbody>");
    const firstRow = html.slice(bodyStart, html.indexOf("</tr>", bodyStart));
    expect(firstRow).toContain("全员");
    expect(firstRow).not.toContain("ALL_USERS");
    expect(html).toContain('<span class="group-name">全员</span>');
    expect(html).toContain('<span class="group-name">B13质量一组</span>');
  });

  it("shows 全员 as the built-in group detail heading", async () => {
    const html = await renderSsr(UserGroupDetailPanel, { group: allUsersGroup });

    expect(html).toMatch(/<h2[^>]*title="全员"[^>]*>全员<\/h2>/);
    expect(html).not.toContain("ALL_USERS");
  });

  it("shows 全员 in the grant dialog title", async () => {
    const html = await renderSsr(GrantSubjectDialog, {
      modelValue: true,
      groupId: "ALL_USERS",
      groupName: "全员",
      grantedSubjectIds: [],
    });

    expect(html).toContain("为 全员 授权主题");
  });
});

describe("people self protection", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useQueryMock.mockReset();
    useQueryClientMock.mockReturnValue({ invalidateQueries: vi.fn() });
    installQueries();
    installForm();
  });

  it("disables self-disable with an explanation for the signed-in account", async () => {
    const html = await renderSsr(UserDetailPanel, { user: selfUser, currentUserId: "u1" });

    expect(html).toContain("当前登录账号不能修改自己的角色，也不能停用自己。");
    expect(html).toContain('title="不能停用当前登录账号。"');
    const disableButton = html.match(/<button[^>]*title="不能停用当前登录账号。"[^>]*>/)?.[0] ?? "";
    expect(disableButton).toContain("disabled");
  });

  it("keeps disable available for another account", async () => {
    const html = await renderSsr(UserDetailPanel, { user: selfUser, currentUserId: "u2" });

    expect(html).not.toContain("当前登录账号不能修改自己的角色，也不能停用自己。");
    expect(html).not.toContain("不能停用当前登录账号。");
    const disableButton = html.match(/<button[^>]*>停用<\/button>/)?.[0] ?? "";
    expect(disableButton).not.toContain("disabled");
  });

  it("locks the role selector when editing the signed-in account", async () => {
    const html = await renderSsr(UserEditForm, { user: selfUser, roleLocked: true });

    const select = html.match(/<select[^>]*>/)?.[0] ?? "";
    expect(select).toContain("disabled");
    expect(html).toContain("不能修改自己的角色。");
  });
});
