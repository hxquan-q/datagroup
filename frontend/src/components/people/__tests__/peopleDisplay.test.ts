import { beforeEach, describe, expect, it, vi } from "vitest";
import { ref } from "vue";
import DepartmentTreePanel from "../DepartmentTreePanel.vue";
import GrantSubjectDialog from "../GrantSubjectDialog.vue";
import GroupTable from "../GroupTable.vue";
import UserDetailPanel from "../UserDetailPanel.vue";
import UserEditForm from "../UserEditForm.vue";
import UserFormDialog from "../UserFormDialog.vue";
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
  allPages: vi.fn(async () => [
    { id: "s1", name: "仓储库存", datasource_name: "华东ERP" },
    { id: "s2", name: "仓储库存", datasource_name: "华南WMS" },
    { id: "s3", name: "生产执行", datasource_name: "制造MES" },
  ]),
}));
vi.mock("~/api/people", () => ({
  ALL_USERS_GROUP_ID: "ALL_USERS",
  addUserGroupMembers: vi.fn(),
  batchGrantSubjects: vi.fn(),
  createUser: vi.fn(),
  grantAcl: vi.fn(),
  listDepartmentTree: vi.fn(async () => []),
  listPrincipalAcls: vi.fn(),
  listUserGroups: vi.fn(async () => []),
  listUserGroupMembers: vi.fn(),
  listUsers: vi.fn(),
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
vi.mock("~/components/common/SearchSelect.vue", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    default: defineComponent({
      name: "SearchSelectStub",
      inheritAttrs: false,
      props: {
        modelValue: { type: String, default: "" },
        options: { type: Array, default: () => [] },
        placeholder: { type: String, default: "" },
      },
      setup(props, { attrs }) {
        return () =>
          h("div", { class: "search-select-stub" }, [
            h("input", {
              ...attrs,
              class: "search-select-input",
              value: props.modelValue,
              placeholder: props.placeholder,
            }),
            h(
              "ul",
              { class: "search-select-options" },
              props.options.map((option) =>
                h("li", { class: "search-select-option" }, String(option)),
              ),
            ),
          ]);
      },
    }),
  };
});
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
    if (key.includes("department-tree"))
      return queryResult([
        { org: "一厂", dept: "质量部", user_count: 2 },
        { org: "一厂", dept: "生产部", user_count: 1 },
        { org: "二厂", dept: "仓储部", user_count: 3 },
      ]);
    if (key.includes("subject-options"))
      return queryResult([
        { id: "s1", name: "仓储库存", datasource_name: "华东ERP" },
        { id: "s2", name: "仓储库存", datasource_name: "华南WMS" },
        { id: "s3", name: "生产执行", datasource_name: "制造MES" },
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

  it("shows the built-in group first as 全员 in the group list without a subject column", async () => {
    const html = await renderSsr(GroupTable, {
      items: [{ group: allUsersGroup }, { group: qualityGroup }],
      selectedId: "ALL_USERS",
    });

    const bodyStart = html.indexOf("<tbody>");
    const firstRow = html.slice(bodyStart, html.indexOf("</tr>", bodyStart));
    expect(firstRow).toContain("全员");
    expect(firstRow).not.toContain("ALL_USERS");
    expect(html).toContain('<span class="group-name">全员</span>');
    expect(html).toContain('<span class="group-name">B13质量一组</span>');
    expect(html).not.toContain("col-subjects");
    expect(html.match(/<th /g)).toHaveLength(2);
  });

  it("shows 全员 as the built-in group detail heading and outline section actions", async () => {
    const html = await renderSsr(UserGroupDetailPanel, { group: qualityGroup });

    expect(html).toMatch(/<h2[^>]*title="B13质量一组"[^>]*>B13质量一组<\/h2>/);
    expect(html).toContain("授权主题");
    expect(html).toContain("添加成员");
  });

  it("shows 全员 as the built-in group detail heading", async () => {
    const html = await renderSsr(UserGroupDetailPanel, { group: allUsersGroup });

    expect(html).toMatch(/<h2[^>]*title="全员"[^>]*>全员<\/h2>/);
    expect(html.match(/全[部体]账号/g)).toHaveLength(1);
    expect(html).not.toContain("ALL_USERS");
  });

  it("renders the grant dialog as an in-dialog multi-select list with datasource disambiguation", async () => {
    const html = await renderSsr(GrantSubjectDialog, {
      modelValue: true,
      groupId: "ALL_USERS",
      groupName: "全员",
      grantedSubjectIds: ["s1"],
    });

    expect(html).toContain("为 全员 授权主题");
    expect(html).toContain('role="group"');
    expect(html).toContain('aria-label="主题授权列表"');
    expect(html).not.toContain("<select");
    expect(html).toContain('type="checkbox"');
    expect(html.match(/仓储库存/g)?.length).toBeGreaterThanOrEqual(2);
    expect(html).toContain("华东ERP");
    expect(html).toContain("华南WMS");
    expect(html).toContain("已授权");
    expect(html).toContain("保存授权");
    expect(html).toContain("已选 1 个主题");
  });
});

describe("people org and dept selectors", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useQueryMock.mockReset();
    useQueryClientMock.mockReturnValue({ invalidateQueries: vi.fn() });
    installQueries();
    installForm();
  });

  it("renders org before dept as SearchSelect fields with shared tree options in create dialog", async () => {
    const html = await renderSsr(UserFormDialog, { modelValue: true });

    const orgPos = html.indexOf('aria-label="组织"');
    const deptPos = html.indexOf('aria-label="部门"');
    expect(orgPos).toBeGreaterThan(-1);
    expect(deptPos).toBeGreaterThan(orgPos);
    expect(html.indexOf("一级组织，如事业部或子公司")).toBeLessThan(
      html.indexOf("二级部门，如质量部"),
    );
    expect(html).toContain('placeholder="选择或输入组织"');
    expect(html).toContain('placeholder="选择或输入部门"');
    const stubBlock = html.slice(orgPos, deptPos);
    for (const org of ["一厂", "二厂"]) expect(stubBlock).toContain(org);
    const deptBlock = html.slice(deptPos);
    for (const dept of ["质量部", "生产部", "仓储部"]) expect(deptBlock).toContain(dept);
  });

  it("renders org before dept as SearchSelect fields in the edit form", async () => {
    const html = await renderSsr(UserEditForm, { user: selfUser, roleLocked: false });

    const orgPos = html.indexOf('aria-label="组织"');
    const deptPos = html.indexOf('aria-label="部门"');
    expect(orgPos).toBeGreaterThan(-1);
    expect(deptPos).toBeGreaterThan(orgPos);
    expect(html).toContain("一级组织，如事业部或子公司");
    expect(html).toContain("二级部门，如质量部");
    expect(html).toContain("仓储部");
  });

  it("renders expanded org groups, unassigned nodes and selected department in the tree panel", async () => {
    const html = await renderSsr(DepartmentTreePanel, {
      rows: [
        { org: "一厂", dept: "质量部", user_count: 2 },
        { org: "一厂", dept: null, user_count: 1 },
        { org: null, dept: null, user_count: 3 },
      ],
      selected: { kind: "dept", org: "一厂", dept: "质量部" },
    });

    expect(html).toContain("组织与部门");
    expect(html).toContain("全部人员");
    expect(html).toContain("一厂");
    expect(html).toContain("质量部");
    expect(html).toContain("未分配组织");
    expect(html).toContain("未分配部门");
    expect(html.match(/aria-pressed="true"/g)).toHaveLength(1);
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

  it("lists org facts before dept facts in user detail", async () => {
    const html = await renderSsr(UserDetailPanel, { user: selfUser, currentUserId: "u1" });
    const bodyStart = html.indexOf("<h2");
    const factsBlock = html.slice(bodyStart, html.indexOf("可问主题", bodyStart));
    expect(factsBlock.indexOf("组织")).toBeGreaterThan(-1);
    expect(factsBlock.indexOf("组织")).toBeLessThan(factsBlock.indexOf("部门"));
  });
});
